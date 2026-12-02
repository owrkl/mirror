package com.example.mirror

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Single-session, LAN-only screen and playback-audio sender.
 * Wire framing: [type:byte][length:int32][payload].
 */
class LanMirrorStreamService : Service() {

    @Volatile
    private var stopped = false
    private val running = AtomicBoolean(false)
    private val writeLock = Any()
    private val lifecycleLock = Any()

    @Volatile
    private var server: ServerSocket? = null
    @Volatile
    private var peer: Socket? = null
    @Volatile
    private var streamOutput: DataOutputStream? = null
    @Volatile
    private var projection: MediaProjection? = null
    @Volatile
    private var display: VirtualDisplay? = null
    @Volatile
    private var encoder: MediaCodec? = null
    @Volatile
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var nsdManager: NsdManager? = null
    @Volatile
    private var registrationListener: NsdManager.RegistrationListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (running.compareAndSet(false, true)) {
            val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                ?: Activity.RESULT_CANCELED
            val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(EXTRA_RESULT_DATA)
            }

            if (resultCode != Activity.RESULT_OK || data == null) {
                MirrorSessionBus.updateSenderState(
                    SenderSessionState.Error(getString(R.string.status_projection_denied))
                )
                stopSelf()
                return START_NOT_STICKY
            }

            thread(name = "lanmirror-sender-init") {
                beginSession(resultCode, data)
            }
        }
        return START_NOT_STICKY
    }

    private fun beginSession(resultCode: Int, data: Intent) {
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mediaProjection = manager.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("تعذر إنشاء جلسة التقاط الشاشة من Android.")

            synchronized(lifecycleLock) {
                if (stopped) {
                    mediaProjection.stop()
                    return
                }
                projection = mediaProjection
                mediaProjection.registerCallback(
                    object : MediaProjection.Callback() {
                        override fun onStop() {
                            stopSelf()
                        }
                    },
                    Handler(Looper.getMainLooper())
                )
            }

            val localAddress = wifiIpv4Address()
            val listener = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(localAddress, 0), 1)
            }
            synchronized(lifecycleLock) {
                if (stopped) {
                    listener.close()
                    return
                }
                server = listener
            }

            val audioPermitted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            val serviceName = advertise(listener.localPort)
            MirrorSessionBus.updateSenderState(
                SenderSessionState.Advertising(
                    serviceName = serviceName,
                    host = localAddress.hostAddress ?: "",
                    port = listener.localPort,
                    audioEnabled = audioPermitted
                )
            )

            val socket = listener.accept()
            synchronized(lifecycleLock) {
                if (stopped) {
                    socket.close()
                    return
                }
                peer = socket
                streamOutput = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            }
            socket.tcpNoDelay = true
            listener.close()
            server = null

            val peerAddress = socket.inetAddress?.hostAddress ?: "LAN"
            MirrorSessionBus.updateSenderState(
                SenderSessionState.Streaming(
                    peerAddress = peerAddress,
                    audioEnabled = audioPermitted
                )
            )

            synchronized(lifecycleLock) {
                if (stopped) {
                    socket.close()
                    return
                }
                startCapture(mediaProjection)
            }
            startVideoPump()
            startAudioPump(mediaProjection)
        } catch (error: Throwable) {
            if (!stopped) {
                MirrorSessionBus.updateSenderState(
                    SenderSessionState.Error(
                        error.localizedMessage ?: "تعذّر بدء البث على الشبكة المحلية."
                    )
                )
            }
            stopSelf()
        }
    }

    private fun wifiIpv4Address(): Inet4Address {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wifiNetwork = connectivity.allNetworks.firstOrNull { network ->
            connectivity.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } ?: throw IllegalStateException("اتصل بشبكة Wi‑Fi قبل بدء البث.")

        return connectivity.getLinkProperties(wifiNetwork)?.linkAddresses
            ?.mapNotNull { it.address as? Inet4Address }
            ?.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?: throw IllegalStateException("لم يُعثر على عنوان IPv4 صالح لواجهة Wi‑Fi.")
    }

    private fun advertise(port: Int): String {
        val manager = getSystemService(Context.NSD_SERVICE) as NsdManager
        nsdManager = manager
        val modelTag = Build.MODEL.take(18).replace(Regex("[^A-Za-z0-9_-]"), "")
        val advertisedName = "LanMirror-${modelTag.ifEmpty { "Device" }}"
        val info = NsdServiceInfo().apply {
            serviceName = advertisedName
            serviceType = MirrorProtocol.SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                if (!stopped) {
                    MirrorSessionBus.updateSenderState(
                        SenderSessionState.Error("تعذّر الإعلان عن الخدمة عبر NSD/mDNS (رمز $errorCode).")
                    )
                }
                stopSelf()
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        synchronized(lifecycleLock) {
            if (stopped) return advertisedName
            registrationListener = listener
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
        return advertisedName
    }

    private fun startCapture(mediaProjection: MediaProjection) {
        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (rawWidth, rawHeight, density) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            val dpi = resources.displayMetrics.densityDpi
            Triple(bounds.width(), bounds.height(), dpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }

        val scale = minOf(1.0, 1280.0 / max(rawWidth, rawHeight))
        val width = (rawWidth * scale).roundToInt().coerceAtLeast(2).let { it - it % 2 }
        val height = (rawHeight * scale).roundToInt().coerceAtLeast(2).let { it - it % 2 }

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            setInteger(MediaFormat.KEY_BIT_RATE, 3_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 20)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder = codec
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()

        display = mediaProjection.createVirtualDisplay(
            "LanMirrorScreen",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            null
        )
    }

    private fun startVideoPump() {
        thread(name = "lanmirror-video-encoder") {
            val codec = encoder ?: return@thread
            val info = MediaCodec.BufferInfo()
            try {
                while (!stopped) {
                    when (val index = codec.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> sendCodecFormat(codec.outputFormat)
                        else -> if (index >= 0) {
                            val buffer = codec.getOutputBuffer(index)
                            if (buffer != null && info.size > 0) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size)
                                buffer.get(bytes)
                                sendFrame(MirrorProtocol.TYPE_VIDEO, bytes)
                            }
                            codec.releaseOutputBuffer(index, false)
                        }
                    }
                }
            } catch (_: Throwable) {
                stopSelf()
            }
        }
    }

    private fun sendCodecFormat(format: MediaFormat) {
        val csd0 = format.getByteBuffer("csd-0")?.let(::encodeBuffer).orEmpty()
        val csd1 = format.getByteBuffer("csd-1")?.let(::encodeBuffer).orEmpty()
        val width = format.getInteger(MediaFormat.KEY_WIDTH)
        val height = format.getInteger(MediaFormat.KEY_HEIGHT)
        val payload = "{\"width\":$width,\"height\":$height,\"csd0\":\"$csd0\",\"csd1\":\"$csd1\"}"
            .toByteArray(Charsets.UTF_8)
        sendFrame(MirrorProtocol.TYPE_VIDEO_CONFIG, payload)
    }

    private fun encodeBuffer(buffer: ByteBuffer): String {
        val duplicate = buffer.duplicate()
        val bytes = ByteArray(duplicate.remaining())
        duplicate.get(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /**
     * Android requires RECORD_AUDIO permission for AudioPlaybackCapture;
     * this records playback usages only, never microphone input.
     */
    private fun startAudioPump(mediaProjection: MediaProjection) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        thread(name = "lanmirror-audio-playback-capture") {
            var record: AudioRecord? = null
            try {
                if (stopped) return@thread
                val playbackConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()

                val audioFormat = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(MirrorProtocol.AUDIO_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()

                val bufferSize = max(
                    AudioRecord.getMinBufferSize(
                        MirrorProtocol.AUDIO_SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_STEREO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ),
                    8192
                )

                record = AudioRecord.Builder()
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(bufferSize)
                    .setAudioPlaybackCaptureConfig(playbackConfig)
                    .build()
                audioRecord = record
                record.startRecording()

                val buffer = ByteArray(4096)
                while (!stopped) {
                    val count = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (count > 0) {
                        val payload = if (count == buffer.size) {
                            buffer.copyOf()
                        } else {
                            buffer.copyOf(count)
                        }
                        sendFrame(MirrorProtocol.TYPE_AUDIO_PCM, payload)
                    }
                }
            } catch (_: Throwable) {
                // Screen video continues even if the OS or source app disallows playback capture.
            } finally {
                try {
                    record?.stop()
                } catch (_: Throwable) {
                }
                record?.release()
                if (audioRecord === record) audioRecord = null
            }
        }
    }

    private fun sendFrame(type: Int, payload: ByteArray) {
        if (stopped) return
        synchronized(writeLock) {
            val output = streamOutput ?: return
            try {
                output.writeByte(type)
                output.writeInt(payload.size)
                output.write(payload)
                output.flush()
            } catch (_: Throwable) {
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        synchronized(lifecycleLock) {
            stopped = true
            running.set(false)
            try { server?.close() } catch (_: Throwable) {}
            try { peer?.close() } catch (_: Throwable) {}
            try { registrationListener?.let { nsdManager?.unregisterService(it) } } catch (_: Throwable) {}
            try { audioRecord?.stop(); audioRecord?.release() } catch (_: Throwable) {}
            try { display?.release() } catch (_: Throwable) {}
            try { encoder?.stop(); encoder?.release() } catch (_: Throwable) {}
            try { projection?.stop() } catch (_: Throwable) {}
            projection = null
            display = null
            encoder = null
            peer = null
            streamOutput = null
            server = null
            registrationListener = null
        }
        if (MirrorSessionBus.senderState.value !is SenderSessionState.Error) {
            MirrorSessionBus.updateSenderState(SenderSessionState.Idle)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            3,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, LanMirrorStopReceiver::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getBroadcast(
            this,
            7,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cast)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(contentPending)
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.notification_action_stop),
                stopPending
            )
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.example.mirror.STOP"
        const val EXTRA_RESULT_CODE = "projectionResultCode"
        const val EXTRA_RESULT_DATA = "projectionResultData"
        private const val CHANNEL_ID = "lanmirror-cast"
        private const val NOTIFICATION_ID = 4821
    }
}

class LanMirrorStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        context.stopService(Intent(context, LanMirrorStreamService::class.java))
    }
}
