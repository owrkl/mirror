package com.example.mirror

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Base64
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Native TCP client that decodes incoming H.264 frames onto a SurfaceView Surface
 * and streams 44.1 kHz stereo PCM audio directly to AudioTrack.
 */
class MirrorReceiverClient(
    private val host: String,
    private val port: Int
) {
    private val _state = MutableStateFlow<ReceiverStreamState>(
        ReceiverStreamState.Connecting(host, port)
    )
    val state: StateFlow<ReceiverStreamState> = _state.asStateFlow()

    private val closing = AtomicBoolean(false)
    private val codecLock = Any()

    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var decoder: MediaCodec? = null
    @Volatile
    private var audioTrack: AudioTrack? = null
    @Volatile
    private var currentSurface: Surface? = null
    @Volatile
    private var width = 0
    @Volatile
    private var height = 0
    @Volatile
    private var csd0: ByteArray? = null
    @Volatile
    private var csd1: ByteArray? = null
    @Volatile
    private var hasAudioFrames = false
    @Volatile
    private var hasVideoFrames = false
    private var presentationTimeUs = 0L

    fun start() {
        thread(name = "lanmirror-receiver-socket") {
            receiveLoop()
        }
    }

    fun attachSurface(surface: Surface) {
        synchronized(codecLock) {
            currentSurface = surface
            val activeCodec = decoder
            if (activeCodec != null) {
                try {
                    activeCodec.setOutputSurface(surface)
                } catch (_: Throwable) {
                }
            } else {
                createDecoderIfReadyLocked(surface)
            }
        }
    }

    fun detachSurface() {
        synchronized(codecLock) {
            currentSurface = null
        }
    }

    private fun receiveLoop() {
        try {
            val connection = Socket()
            socket = connection
            connection.tcpNoDelay = true
            connection.connect(InetSocketAddress(host, port), 8_000)
            _state.value = ReceiverStreamState.Connected(
                host = host,
                port = port,
                videoActive = false,
                audioActive = false
            )

            val input = DataInputStream(BufferedInputStream(connection.getInputStream()))
            while (!closing.get()) {
                val type = input.readUnsignedByte()
                val length = input.readInt()
                require(length in 0..MirrorProtocol.MAX_FRAME_BYTES) { "إطار غير صالح" }
                val payload = ByteArray(length)
                input.readFully(payload)

                when (type) {
                    MirrorProtocol.TYPE_VIDEO_CONFIG -> {
                        configureFrom(JSONObject(String(payload, Charsets.UTF_8)))
                    }
                    MirrorProtocol.TYPE_VIDEO -> {
                        decodeVideo(payload)
                        if (!hasVideoFrames) {
                            hasVideoFrames = true
                            _state.value = ReceiverStreamState.Connected(
                                host = host,
                                port = port,
                                videoActive = true,
                                audioActive = hasAudioFrames
                            )
                        }
                    }
                    MirrorProtocol.TYPE_AUDIO_PCM -> {
                        playPcm(payload)
                        if (!hasAudioFrames) {
                            hasAudioFrames = true
                            _state.value = ReceiverStreamState.Connected(
                                host = host,
                                port = port,
                                videoActive = hasVideoFrames,
                                audioActive = true
                            )
                        }
                    }
                }
            }
        } catch (error: Throwable) {
            if (!closing.get()) {
                _state.value = ReceiverStreamState.Disconnected(
                    error.localizedMessage ?: "خطأ شبكة"
                )
            }
        }
    }

    private fun configureFrom(config: JSONObject) {
        synchronized(codecLock) {
            width = config.getInt("width")
            height = config.getInt("height")
            csd0 = Base64.decode(config.optString("csd0"), Base64.DEFAULT)
            csd1 = Base64.decode(config.optString("csd1"), Base64.DEFAULT).takeIf { it.isNotEmpty() }
            currentSurface?.let { createDecoderIfReadyLocked(it) }
        }
    }

    private fun createDecoderIfReadyLocked(surface: Surface) {
        if (decoder != null || width < 2 || height < 2 || csd0 == null || closing.get()) return
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(csd0))
            csd1?.let { format.setByteBuffer("csd-1", ByteBuffer.wrap(it)) }
            decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
                it.configure(format, surface, null, 0)
                it.start()
            }
        } catch (error: Throwable) {
            _state.value = ReceiverStreamState.Disconnected(
                error.localizedMessage ?: "تعذر تشغيل مفكك ترميز الفيديو"
            )
        }
    }

    private fun decodeVideo(bytes: ByteArray) {
        val codec = synchronized(codecLock) { decoder } ?: return
        try {
            val inputIndex = codec.dequeueInputBuffer(10_000)
            if (inputIndex >= 0) {
                val input = codec.getInputBuffer(inputIndex)
                if (input != null && bytes.size <= input.capacity()) {
                    input.clear()
                    input.put(bytes)
                    codec.queueInputBuffer(inputIndex, 0, bytes.size, presentationTimeUs, 0)
                    presentationTimeUs += 50_000L
                } else {
                    codec.queueInputBuffer(inputIndex, 0, 0, presentationTimeUs, 0)
                }
            }
            val info = MediaCodec.BufferInfo()
            var outputIndex = codec.dequeueOutputBuffer(info, 0)
            while (outputIndex >= 0) {
                codec.releaseOutputBuffer(outputIndex, true)
                outputIndex = codec.dequeueOutputBuffer(info, 0)
            }
        } catch (_: Throwable) {
        }
    }

    private fun playPcm(bytes: ByteArray) {
        var track = audioTrack
        if (track == null) {
            val minimum = AudioTrack.getMinBufferSize(
                MirrorProtocol.AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(MirrorProtocol.AUDIO_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minimum * 2, 16_384))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack = track
            track.play()
        }
        var offset = 0
        while (offset < bytes.size && !closing.get()) {
            val written = track.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) break
            offset += written
        }
    }

    fun stop() {
        closing.set(true)
        try { socket?.close() } catch (_: Throwable) {}
        synchronized(codecLock) {
            try { decoder?.stop(); decoder?.release() } catch (_: Throwable) {}
            decoder = null
        }
        try { audioTrack?.pause(); audioTrack?.flush(); audioTrack?.release() } catch (_: Throwable) {}
        audioTrack = null
        socket = null
    }
}
