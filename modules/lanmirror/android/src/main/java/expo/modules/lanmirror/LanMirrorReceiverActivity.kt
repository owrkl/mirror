package expo.modules.lanmirror

import android.app.Activity
import android.media.*
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Native-only receive screen: media bytes stay native and are never copied through the JS bridge. */
class LanMirrorReceiverActivity : Activity(), SurfaceHolder.Callback {
  private lateinit var status: TextView
  private lateinit var surfaceView: SurfaceView
  private val closing = AtomicBoolean(false)
  @Volatile private var socket: Socket? = null
  @Volatile private var decoder: MediaCodec? = null
  @Volatile private var audioTrack: AudioTrack? = null
  @Volatile private var surfaceReady = false
  @Volatile private var width = 0
  @Volatile private var height = 0
  @Volatile private var csd0: ByteArray? = null
  @Volatile private var csd1: ByteArray? = null
  private var presentationTimeUs = 0L

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    LanMirrorReceiverHandle.activity = this
    val host = intent.getStringExtra(EXTRA_HOST) ?: run { finish(); return }
    val port = intent.getIntExtra(EXTRA_PORT, -1)
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0D1B2A.toInt()) }
    status = TextView(this).apply {
      text = "جارٍ الاتصال بالجهاز داخل الشبكة المحلية…\n$host:$port"
      setTextColor(0xFFFFFFFF.toInt()); textSize = 15f; gravity = Gravity.CENTER
      setPadding(20, 18, 20, 18)
    }
    surfaceView = SurfaceView(this).apply { holder.addCallback(this@LanMirrorReceiverActivity) }
    root.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    root.addView(surfaceView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    setContentView(root)
    thread(name = "lanmirror-receiver-socket") { receive(host, port) }
  }

  override fun surfaceCreated(holder: SurfaceHolder) { surfaceReady = true; createDecoderIfReady(holder.surface) }
  override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { }
  override fun surfaceDestroyed(holder: SurfaceHolder) { surfaceReady = false }

  private fun receive(host: String, port: Int) {
    try {
      val connection = Socket()
      socket = connection
      connection.tcpNoDelay = true
      connection.connect(InetSocketAddress(host, port), 8_000)
      runOnUiThread { status.text = "متصل ببث محلي\nإذا لم تظهر صورة، فقد يكون الالتقاط محجوبًا من التطبيق المصدر." }
      val input = DataInputStream(BufferedInputStream(connection.getInputStream()))
      while (!closing.get()) {
        val type = input.readUnsignedByte()
        val length = input.readInt()
        require(length in 0..8_388_608) { "إطار غير صالح" }
        val payload = ByteArray(length)
        input.readFully(payload)
        when (type) {
          LanMirrorStreamService.TYPE_VIDEO_CONFIG -> configureFrom(JSONObject(String(payload, Charsets.UTF_8)))
          LanMirrorStreamService.TYPE_VIDEO -> decodeVideo(payload)
          LanMirrorStreamService.TYPE_AUDIO_PCM -> playPcm(payload)
        }
      }
    } catch (error: Throwable) {
      if (!closing.get()) runOnUiThread { status.text = "انقطع البث أو تعذر الاتصال: ${error.localizedMessage ?: "خطأ شبكة"}" }
    }
  }

  private fun configureFrom(config: JSONObject) {
    width = config.getInt("width")
    height = config.getInt("height")
    csd0 = Base64.decode(config.optString("csd0"), Base64.DEFAULT)
    csd1 = Base64.decode(config.optString("csd1"), Base64.DEFAULT).takeIf { it.isNotEmpty() }
    val surface = if (surfaceReady) surfaceView.holder.surface else null
    if (surface != null) createDecoderIfReady(surface)
  }

  @Synchronized private fun createDecoderIfReady(surface: Surface) {
    if (decoder != null || width < 2 || height < 2 || csd0 == null || closing.get()) return
    try {
      val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
      format.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(csd0))
      csd1?.let { format.setByteBuffer("csd-1", java.nio.ByteBuffer.wrap(it)) }
      decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
        it.configure(format, surface, null, 0)
        it.start()
      }
    } catch (error: Throwable) {
      runOnUiThread { status.text = "تعذر تشغيل مفكك ترميز الفيديو: ${error.localizedMessage ?: "غير مدعوم"}" }
    }
  }

  private fun decodeVideo(bytes: ByteArray) {
    val codec = decoder ?: return
    val inputIndex = codec.dequeueInputBuffer(10_000)
    if (inputIndex >= 0) {
      val input = codec.getInputBuffer(inputIndex)
      if (input != null && bytes.size <= input.capacity()) {
        input.clear(); input.put(bytes)
        codec.queueInputBuffer(inputIndex, 0, bytes.size, presentationTimeUs, 0)
        presentationTimeUs += 50_000L
      } else codec.queueInputBuffer(inputIndex, 0, 0, presentationTimeUs, 0)
    }
    val info = MediaCodec.BufferInfo()
    var outputIndex = codec.dequeueOutputBuffer(info, 0)
    while (outputIndex >= 0) {
      codec.releaseOutputBuffer(outputIndex, true)
      outputIndex = codec.dequeueOutputBuffer(info, 0)
    }
  }

  private fun playPcm(bytes: ByteArray) {
    var track = audioTrack
    if (track == null) {
      val minimum = AudioTrack.getMinBufferSize(44_100, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
      track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(44_100).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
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

  override fun onDestroy() {
    closing.set(true)
    if (LanMirrorReceiverHandle.activity === this) LanMirrorReceiverHandle.activity = null
    try { socket?.close() } catch (_: Throwable) { }
    try { decoder?.stop(); decoder?.release() } catch (_: Throwable) { }
    try { audioTrack?.pause(); audioTrack?.flush(); audioTrack?.release() } catch (_: Throwable) { }
    decoder = null
    audioTrack = null
    super.onDestroy()
  }

  companion object {
    const val EXTRA_HOST = "lanmirrorHost"
    const val EXTRA_PORT = "lanmirrorPort"
  }
}

internal object LanMirrorReceiverHandle {
  @Volatile var activity: LanMirrorReceiverActivity? = null
  fun finish() {
    activity?.let { receiver -> receiver.runOnUiThread { if (!receiver.isFinishing) receiver.finish() } }
  }
}
