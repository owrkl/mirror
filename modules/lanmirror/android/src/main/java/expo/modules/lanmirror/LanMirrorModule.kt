package expo.modules.lanmirror

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import expo.modules.kotlin.activityresult.AppContextActivityResultContract
import expo.modules.kotlin.activityresult.AppContextActivityResultLauncher
import expo.modules.kotlin.functions.Coroutine
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.io.Serializable

private data class ProjectionRequest(val nonce: Long) : Serializable
private data class ProjectionResult(val resultCode: Int, val data: Intent?)

private class ProjectionConsentContract : AppContextActivityResultContract<ProjectionRequest, ProjectionResult> {
  override fun createIntent(context: Context, input: ProjectionRequest): Intent {
    val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
    return manager.createScreenCaptureIntent()
  }
  override fun parseResult(input: ProjectionRequest, resultCode: Int, intent: Intent?) = ProjectionResult(resultCode, intent)
}

class LanMirrorModule : Module() {
  private lateinit var projectionConsentLauncher: AppContextActivityResultLauncher<ProjectionRequest, ProjectionResult>
  @Volatile private var approvedProjection: ProjectionResult? = null
  private var nsdManager: NsdManager? = null
  private var discoveryListener: NsdManager.DiscoveryListener? = null
  private var multicastLock: WifiManager.MulticastLock? = null

  override fun definition() = ModuleDefinition {
    Name("LanMirror")
    Events("onPeerFound", "onPeerLost", "onDiscoveryState")
    RegisterActivityContracts { projectionConsentLauncher = registerForActivityResult(ProjectionConsentContract()) }
    OnDestroy {
      stopDiscoveryInternal()
      approvedProjection = null
      appContext.reactContext?.stopService(Intent(appContext.reactContext, LanMirrorStreamService::class.java))
      LanMirrorReceiverHandle.finish()
    }
    Function("isStreamingReady") { true }
    AsyncFunction("requestScreenCaptureConsent") Coroutine {
      approvedProjection = null
      val result = projectionConsentLauncher.launch(ProjectionRequest(System.nanoTime()))
      if (result.resultCode != Activity.RESULT_OK || result.data == null) throw IllegalStateException("لم تتم الموافقة على تسجيل الشاشة.")
      approvedProjection = result
      mapOf("granted" to true, "message" to "موافقة Android لهذه الجلسة؛ ابدأ البث الآن.")
    }
    AsyncFunction("startCasting") Coroutine {
      val approval = approvedProjection ?: throw IllegalStateException("يلزم طلب موافقة MediaProjection جديدة قبل كل جلسة بث.")
      approvedProjection = null // MediaProjection consent is single-session, especially on Android 14+.
      val context = appContext.reactContext ?: throw IllegalStateException("تعذر الوصول إلى سياق Android.")
      val serviceIntent = Intent(context, LanMirrorStreamService::class.java)
        .putExtra(LanMirrorStreamService.EXTRA_RESULT_CODE, approval.resultCode)
        .putExtra(LanMirrorStreamService.EXTRA_RESULT_DATA, approval.data)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(serviceIntent) else context.startService(serviceIntent)
      mapOf("message" to "أُرسل طلب تشغيل المرسل؛ افتح وضع الاستقبال واكتشف هذا الجهاز. هذا ليس تأكيدًا على اتصال المستقبل.")
    }
    AsyncFunction("startDiscovery") {
      startDiscoveryInternal()
      mapOf("message" to "جارٍ اكتشاف أجهزة البث على الشبكة المحلية.")
    }
    AsyncFunction("stopDiscovery") { stopDiscoveryInternal() }
    AsyncFunction("startReceiver") { host: String, port: Int ->
      require(host.isNotBlank() && port in 1..65535) { "بيانات الجهاز المحلي غير صالحة." }
      val context = appContext.reactContext ?: throw IllegalStateException("تعذر الوصول إلى سياق Android.")
      context.startActivity(Intent(context, LanMirrorReceiverActivity::class.java)
        .putExtra(LanMirrorReceiverActivity.EXTRA_HOST, host)
        .putExtra(LanMirrorReceiverActivity.EXTRA_PORT, port)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      mapOf("message" to "فُتحت شاشة الاستقبال؛ يجري الآن محاولة الاتصال، ولم يؤكد الاتصال بعد.")
    }
    AsyncFunction("stopSession") {
      val context = appContext.reactContext
      stopDiscoveryInternal()
      context?.stopService(Intent(context, LanMirrorStreamService::class.java))
      LanMirrorReceiverHandle.finish()
      approvedProjection = null
    }
  }

  @Synchronized private fun startDiscoveryInternal() {
    if (discoveryListener != null) return
    val context = appContext.reactContext ?: throw IllegalStateException("تعذر الوصول إلى سياق Android.")
    val manager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    nsdManager = manager
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    multicastLock = wifi.createMulticastLock("lanmirror-nsd").apply { setReferenceCounted(false); acquire() }
    val listener = object : NsdManager.DiscoveryListener {
      override fun onDiscoveryStarted(serviceType: String) { sendEvent("onDiscoveryState", mapOf("active" to true)) }
      override fun onServiceFound(serviceInfo: NsdServiceInfo) {
        if (serviceInfo.serviceType.substringBefore(".") != LanMirrorStreamService.SERVICE_TYPE.substringBefore(".")) return
        try {
          manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) { }
            override fun onServiceResolved(info: NsdServiceInfo) {
              val host = info.host?.hostAddress ?: return
              sendEvent("onPeerFound", mapOf("name" to info.serviceName, "host" to host, "port" to info.port))
            }
          })
        } catch (_: IllegalArgumentException) { }
      }
      override fun onServiceLost(serviceInfo: NsdServiceInfo) { sendEvent("onPeerLost", mapOf("name" to serviceInfo.serviceName)) }
      override fun onDiscoveryStopped(serviceType: String) { sendEvent("onDiscoveryState", mapOf("active" to false)) }
      override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
        stopDiscoveryInternal()
        sendEvent("onDiscoveryState", mapOf("active" to false, "error" to errorCode))
      }
      override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
        try { manager.stopServiceDiscovery(this) } catch (_: Throwable) { }
      }
    }
    discoveryListener = listener
    manager.discoverServices(LanMirrorStreamService.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
  }

  @Synchronized private fun stopDiscoveryInternal() {
    val listener = discoveryListener
    discoveryListener = null
    try { if (listener != null) nsdManager?.stopServiceDiscovery(listener) } catch (_: Throwable) { }
    try { multicastLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) { }
    multicastLock = null
  }
}
