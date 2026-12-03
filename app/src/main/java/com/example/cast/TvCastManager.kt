package com.example.cast

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.example.ui.i18n.HorizonStrings
import com.example.ui.i18n.stringsForLanguage
import com.example.vision.DetectedFaceBox
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
data class TvCastEvent(
    val type: String, // ACCEPTED, ALREADY_CHECKED_IN, UNKNOWN, TEST, STREAM_STATUS
    val displayName: String = "",
    val className: String = "",
    val gender: String = "F",
    val timeFormatted: String = "",
    val presentCount: Int = 0,
    val remainingCount: Int = 0,
    val timestampMillis: Long = System.currentTimeMillis(),
    val profilePhotoUri: String? = null,
    val liveStreamUrl: String? = null
)

enum class CastDeviceTransport {
    GOOGLE_CAST,
    LOCAL_ANDROID_TV
}

data class DiscoveredTvDevice(
    val id: String,
    val name: String,
    val transport: CastDeviceTransport,
    val hostAddress: String? = null,
    val port: Int = LOCAL_TV_PORT,
    val mediaRouteId: String? = null
)

data class CastConnectionState(
    val isScanning: Boolean = false,
    val discoveredDevices: List<DiscoveredTvDevice> = emptyList(),
    val connectedDevice: DiscoveredTvDevice? = null,
    val googleCastAvailable: Boolean = false,
    val googleCastStatusNote: String = "",
    val lastBroadcastSummary: String? = null
)

const val LOCAL_TV_SERVICE_TYPE = "_ecolehorizon._tcp."
const val LOCAL_TV_SERVICE_NAME = "TV Cantine - École"
const val LOCAL_TV_PORT = 8942

class TvCastManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val json = Json { ignoreUnknownKeys = true }

    private val httpServer = TvCastHttpServer()
    private val frameRenderer = TvFrameRenderer(context)

    private val _state = MutableStateFlow(CastConnectionState())
    val state: StateFlow<CastConnectionState> = _state.asStateFlow()

    private val nsdManager: NsdManager? by lazy {
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }

    private var castContext: CastContext? = null
    private var mediaRouter: MediaRouter? = null
    private var routeSelector: MediaRouteSelector? = null
    private var activeCastSession: CastSession? = null
    private var nsdDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var activeRouteCallback: MediaRouter.Callback? = null

    private var currentLanguage: String = "FR"
    private fun strings(): HorizonStrings = stringsForLanguage(currentLanguage)

    @Volatile
    private var latestSnapshot: TvDisplaySnapshot = TvDisplaySnapshot(languageCode = currentLanguage)

    @Volatile
    private var isCameraLiveStreaming: Boolean = false

    @Volatile
    private var googleCastStreamLoaded: Boolean = false

    private val isEncodingLiveFrame = AtomicBoolean(false)

    private var castRenderJob: Job? = null
    private var castSdkInitState: String = "NONE" // GMS_MISSING, READY, UNAVAILABLE

    private val castRoutes = linkedMapOf<String, MediaRouter.RouteInfo>()
    private val nsdDevices = linkedMapOf<String, DiscoveredTvDevice>()

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {}
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            onGoogleCastSessionReady(session, sessionId)
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            activeCastSession = null
            googleCastStreamLoaded = false
            httpServer.stop()
            _state.value = _state.value.copy(
                connectedDevice = null,
                googleCastStatusNote = String.format(strings().castStatusFailedFmt, error)
            )
        }

        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionEnded(session: CastSession, error: Int) {
            activeCastSession = null
            googleCastStreamLoaded = false
            httpServer.stop()
            if (_state.value.connectedDevice?.transport == CastDeviceTransport.GOOGLE_CAST) {
                _state.value = _state.value.copy(
                    connectedDevice = null,
                    lastBroadcastSummary = null
                )
            }
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            onGoogleCastSessionReady(session, session.sessionId ?: "resumed")
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            activeCastSession = null
            googleCastStreamLoaded = false
            httpServer.stop()
        }

        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    init {
        initGoogleCastSdk()
    }

    fun isAnyTvConnected(): Boolean = _state.value.connectedDevice != null

    fun setCameraStreamingActive(active: Boolean) {
        if (isCameraLiveStreaming == active) return
        isCameraLiveStreaming = active
        val device = _state.value.connectedDevice ?: return
        if (!active) {
            // Seamlessly revert Google Cast MJPEG stream to the welcome dashboard without reloading
            if (device.transport == CastDeviceTransport.GOOGLE_CAST) {
                pushSnapshotToGoogleCast(latestSnapshot, retryOnFailure = false, forceReload = false)
            } else {
                sendStreamStatusToLocalTv(device, active = false)
            }
        } else {
            if (device.transport == CastDeviceTransport.LOCAL_ANDROID_TV) {
                sendStreamStatusToLocalTv(device, active = true)
            }
        }
    }

    fun pushLiveCameraFrame(
        cameraBitmap: Bitmap,
        mirror: Boolean,
        snapshot: TvDisplaySnapshot,
        faceBoxes: List<DetectedFaceBox>
    ) {
        if (!isCameraLiveStreaming || _state.value.connectedDevice == null) {
            cameraBitmap.recycle()
            return
        }
        if (!isEncodingLiveFrame.compareAndSet(false, true)) {
            cameraBitmap.recycle()
            return
        }
        scope.launch(Dispatchers.Default) {
            try {
                httpServer.ensureStarted()
                val jpegBytes = frameRenderer.renderLiveCameraOverlayJpeg(
                    cameraBitmap = cameraBitmap,
                    mirror = mirror,
                    snapshot = snapshot,
                    faceBoxes = faceBoxes
                )
                httpServer.updateFrame(jpegBytes)
            } catch (err: Throwable) {
                Log.w("TvCastManager", "Live frame encode failed: ${err.message}")
            } finally {
                runCatching { cameraBitmap.recycle() }
                isEncodingLiveFrame.set(false)
            }
        }
    }

    private fun onGoogleCastSessionReady(session: CastSession, sessionId: String) {
        activeCastSession = session
        googleCastStreamLoaded = false
        val deviceName = session.castDevice?.friendlyName ?: "Google Cast TV"
        _state.value = _state.value.copy(
            connectedDevice = DiscoveredTvDevice(
                id = "cast-${session.castDevice?.deviceId ?: sessionId}",
                name = deviceName,
                transport = CastDeviceTransport.GOOGLE_CAST
            ),
            googleCastStatusNote = String.format(strings().castStatusConnectedFmt, deviceName)
        )
        // Immediately render and load the live MJPEG stream so the TV shows the canteen display
        // immediately and transitions cleanly to 13+ FPS live camera video when scanning starts.
        pushSnapshotToGoogleCast(latestSnapshot, retryOnFailure = true, forceReload = true)
    }

    fun updateLanguage(languageCode: String) {
        if (currentLanguage.equals(languageCode, ignoreCase = true)) return
        currentLanguage = languageCode
        latestSnapshot = latestSnapshot.copy(languageCode = languageCode)
        val s = strings()
        val refreshedNote = when {
            _state.value.connectedDevice?.transport == CastDeviceTransport.GOOGLE_CAST ->
                String.format(s.castStatusConnectedFmt, _state.value.connectedDevice?.name ?: "")
            castSdkInitState == "GMS_MISSING" -> s.castStatusGmsMissing
            castSdkInitState == "READY" -> s.castStatusReady
            castSdkInitState == "UNAVAILABLE" -> s.castStatusUnavailable
            else -> _state.value.googleCastStatusNote
        }
        _state.value = _state.value.copy(googleCastStatusNote = refreshedNote)
    }

    fun updateTvSnapshot(snapshot: TvDisplaySnapshot, pushToActiveCast: Boolean = false) {
        latestSnapshot = snapshot
        if (pushToActiveCast && _state.value.connectedDevice?.transport == CastDeviceTransport.GOOGLE_CAST) {
            val session = activeCastSession ?: castContext?.sessionManager?.currentCastSession
            if (session != null && session.isConnected) {
                pushSnapshotToGoogleCast(snapshot, retryOnFailure = false, forceReload = !googleCastStreamLoaded)
            }
        }
    }

    private fun initGoogleCastSdk() {
        mainHandler.post {
            val gmsStatus = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
            if (gmsStatus != ConnectionResult.SUCCESS) {
                castSdkInitState = "GMS_MISSING"
                _state.value = _state.value.copy(
                    googleCastAvailable = false,
                    googleCastStatusNote = strings().castStatusGmsMissing
                )
                return@post
            }

            runCatching {
                val ctx = CastContext.getSharedInstance(context)
                castContext = ctx
                ctx.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
                mediaRouter = MediaRouter.getInstance(context)
                routeSelector = MediaRouteSelector.Builder()
                    .addControlCategory(
                        CastMediaControlIntent.categoryForCast(HorizonCastOptionsProvider.DEFAULT_CAST_APP_ID)
                    )
                    .build()
                castSdkInitState = "READY"
                _state.value = _state.value.copy(
                    googleCastAvailable = true,
                    googleCastStatusNote = strings().castStatusReady
                )

                val existingSession = ctx.sessionManager.currentCastSession
                if (existingSession != null && existingSession.isConnected) {
                    onGoogleCastSessionReady(existingSession, existingSession.sessionId ?: "active")
                }
            }.onFailure { err ->
                Log.w("TvCastManager", "Google Cast init unavailable", err)
                castSdkInitState = "UNAVAILABLE"
                _state.value = _state.value.copy(
                    googleCastAvailable = false,
                    googleCastStatusNote = strings().castStatusUnavailable
                )
            }
        }
    }

    fun startDiscovery() {
        _state.value = _state.value.copy(isScanning = true)

        // 1. Google Cast MediaRouter discovery
        mainHandler.post {
            val router = mediaRouter
            val selector = routeSelector
            if (router != null && selector != null) {
                if (activeRouteCallback == null) {
                    activeRouteCallback = object : MediaRouter.Callback() {
                        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) {
                            castRoutes[route.id] = route
                            publishDeviceList()
                        }

                        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) {
                            castRoutes.remove(route.id)
                            publishDeviceList()
                        }

                        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) {
                            castRoutes[route.id] = route
                            publishDeviceList()
                        }
                    }
                }
                router.addCallback(
                    selector,
                    activeRouteCallback!!,
                    MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY
                )
                router.routes.filter { it.matchesSelector(selector) && !it.isDefault }.forEach {
                    castRoutes[it.id] = it
                }
                publishDeviceList()
            }
        }

        // 2. Local Android TV NSD discovery (works 100% without Internet!)
        startNsdDiscovery()
    }

    fun stopDiscovery() {
        _state.value = _state.value.copy(isScanning = false)
        mainHandler.post {
            activeRouteCallback?.let { cb ->
                mediaRouter?.removeCallback(cb)
            }
        }
        stopNsdDiscovery()
    }

    private fun startNsdDiscovery() {
        stopNsdDiscovery()
        val manager = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains("ecolehorizon")) {
                    @Suppress("DEPRECATION")
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = serviceInfo.host?.hostAddress ?: return
                            val device = DiscoveredTvDevice(
                                id = "local-$host:${serviceInfo.port}",
                                name = serviceInfo.serviceName.ifBlank { LOCAL_TV_SERVICE_NAME },
                                transport = CastDeviceTransport.LOCAL_ANDROID_TV,
                                hostAddress = host,
                                port = serviceInfo.port
                            )
                            nsdDevices[device.id] = device
                            publishDeviceList()
                        }
                    })
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                nsdDevices.entries.removeIf { it.value.name == service.serviceName }
                publishDeviceList()
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w("TvCastManager", "NSD start failed: $errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        nsdDiscoveryListener = listener
        runCatching {
            manager.discoverServices(LOCAL_TV_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun stopNsdDiscovery() {
        val listener = nsdDiscoveryListener ?: return
        nsdDiscoveryListener = null
        runCatching { nsdManager?.stopServiceDiscovery(listener) }
    }

    private fun publishDeviceList() {
        val castList = castRoutes.values.map { r ->
            DiscoveredTvDevice(
                id = "cast-${r.id}",
                name = r.name,
                transport = CastDeviceTransport.GOOGLE_CAST,
                mediaRouteId = r.id
            )
        }
        val combined = (castList + nsdDevices.values.toList()).distinctBy { it.id }
        _state.value = _state.value.copy(discoveredDevices = combined)
    }

    fun connectToDevice(device: DiscoveredTvDevice) {
        when (device.transport) {
            CastDeviceTransport.GOOGLE_CAST -> {
                mainHandler.post {
                    val route = castRoutes[device.mediaRouteId]
                    if (route != null) {
                        mediaRouter?.selectRoute(route)
                        _state.value = _state.value.copy(connectedDevice = device)
                        val existingSession = activeCastSession ?: castContext?.sessionManager?.currentCastSession
                        if (route.isSelected && existingSession != null && existingSession.isConnected) {
                            onGoogleCastSessionReady(existingSession, existingSession.sessionId ?: "active")
                        }
                    }
                }
            }
            CastDeviceTransport.LOCAL_ANDROID_TV -> {
                _state.value = _state.value.copy(
                    connectedDevice = device,
                    lastBroadcastSummary = String.format(strings().castLocalConnectedFmt, device.name)
                )
                if (isCameraLiveStreaming) {
                    sendStreamStatusToLocalTv(device, active = true)
                }
            }
        }
    }

    fun connectDirectLocalIp(ipAddress: String, port: Int = LOCAL_TV_PORT) {
        val cleanIp = ipAddress.trim()
        if (cleanIp.isEmpty()) return
        val device = DiscoveredTvDevice(
            id = "local-$cleanIp:$port",
            name = "Android TV ($cleanIp)",
            transport = CastDeviceTransport.LOCAL_ANDROID_TV,
            hostAddress = cleanIp,
            port = port
        )
        nsdDevices[device.id] = device
        publishDeviceList()
        connectToDevice(device)
    }

    fun disconnect() {
        val current = _state.value.connectedDevice
        googleCastStreamLoaded = false
        httpServer.stop()
        if (current?.transport == CastDeviceTransport.GOOGLE_CAST) {
            mainHandler.post {
                runCatching {
                    castContext?.sessionManager?.endCurrentSession(true)
                    mediaRouter?.defaultRoute?.let { mediaRouter?.selectRoute(it) }
                }
            }
        } else if (current?.transport == CastDeviceTransport.LOCAL_ANDROID_TV) {
            sendStreamStatusToLocalTv(current, active = false)
        }
        _state.value = _state.value.copy(
            connectedDevice = null,
            lastBroadcastSummary = null
        )
    }

    private fun sendStreamStatusToLocalTv(device: DiscoveredTvDevice, active: Boolean) {
        val host = device.hostAddress ?: return
        scope.launch {
            val localIp = resolveWifiLanIpv4Address(context)
            val streamUrl = if (active && !localIp.isNullOrBlank()) {
                httpServer.ensureStarted()
                httpServer.buildLiveStreamUrl(localIp)
            } else {
                null
            }
            val payload = json.encodeToString(
                TvCastEvent(
                    type = "STREAM_STATUS",
                    liveStreamUrl = streamUrl
                )
            )
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, device.port), 1500)
                    val writer = PrintWriter(socket.getOutputStream(), true)
                    writer.println(payload)
                    writer.flush()
                }
            }
        }
    }

    fun sendCheckInEvent(event: TvCastEvent, snapshot: TvDisplaySnapshot? = null) {
        val mergedSnapshot = (snapshot ?: latestSnapshot).copy(activeEvent = event)
        latestSnapshot = mergedSnapshot

        val device = _state.value.connectedDevice ?: return

        when (device.transport) {
            CastDeviceTransport.GOOGLE_CAST -> {
                val payload = json.encodeToString(event)
                mainHandler.post {
                    val session = activeCastSession ?: castContext?.sessionManager?.currentCastSession
                    if (session != null && session.isConnected) {
                        runCatching {
                            session.sendMessage(HorizonCastOptionsProvider.HORIZON_CAST_NAMESPACE, payload)
                        }
                    }
                }
                pushSnapshotToGoogleCast(mergedSnapshot, retryOnFailure = false, forceReload = !googleCastStreamLoaded)
            }
            CastDeviceTransport.LOCAL_ANDROID_TV -> {
                val host = device.hostAddress ?: return
                scope.launch {
                    val localIp = resolveWifiLanIpv4Address(context)
                    val streamUrl = if (isCameraLiveStreaming && !localIp.isNullOrBlank()) {
                        httpServer.ensureStarted()
                        httpServer.buildLiveStreamUrl(localIp)
                    } else {
                        null
                    }
                    val enrichedEvent = event.copy(liveStreamUrl = streamUrl)
                    val payload = json.encodeToString(enrichedEvent)
                    runCatching {
                        Socket().use { socket ->
                            socket.connect(InetSocketAddress(host, device.port), 1500)
                            val writer = PrintWriter(socket.getOutputStream(), true)
                            writer.println(payload)
                            writer.flush()
                        }
                        _state.value = _state.value.copy(
                            lastBroadcastSummary = String.format(
                                strings().castBroadcastLocalFmt,
                                event.displayName.ifEmpty { event.type }
                            )
                        )
                    }.onFailure { err ->
                        Log.w("TvCastManager", "Local TV send failed", err)
                        _state.value = _state.value.copy(
                            lastBroadcastSummary = String.format(
                                strings().castBroadcastUnreachableFmt,
                                host,
                                device.port
                            )
                        )
                    }
                }
            }
        }
    }

    private fun pushSnapshotToGoogleCast(
        snapshot: TvDisplaySnapshot,
        retryOnFailure: Boolean,
        forceReload: Boolean = false
    ) {
        castRenderJob?.cancel()
        castRenderJob = scope.launch(Dispatchers.Default) {
            val localIp = resolveWifiLanIpv4Address(context)
            if (localIp.isNullOrBlank()) {
                _state.value = _state.value.copy(
                    lastBroadcastSummary = "Wi-Fi LAN IP indisponible pour Google Cast"
                )
                return@launch
            }

            runCatching { httpServer.ensureStarted() }.getOrElse { err ->
                Log.w("TvCastManager", "Failed to start HTTP frame server", err)
                return@launch
            }

            if (!isCameraLiveStreaming || snapshot.activeEvent != null || !googleCastStreamLoaded) {
                val jpegBytes = runCatching { frameRenderer.renderJpegFrame(snapshot) }.getOrNull() ?: return@launch
                httpServer.updateFrame(jpegBytes)
            }

            if (googleCastStreamLoaded && !forceReload) {
                val summaryLabel = snapshot.activeEvent?.let { ev ->
                    ev.displayName.ifEmpty { ev.type }
                } ?: strings().tvScreenDesc
                _state.value = _state.value.copy(
                    lastBroadcastSummary = String.format(strings().castBroadcastGoogleFmt, summaryLabel)
                )
                return@launch
            }

            val streamUrl = httpServer.buildLiveStreamUrl(localIp)

            mainHandler.post {
                loadStreamOnRemoteMediaClient(
                    streamUrl = streamUrl,
                    snapshot = snapshot,
                    remainingRetries = if (retryOnFailure) 2 else 1
                )
            }
        }
    }

    private fun loadStreamOnRemoteMediaClient(
        streamUrl: String,
        snapshot: TvDisplaySnapshot,
        remainingRetries: Int
    ) {
        val session = activeCastSession ?: castContext?.sessionManager?.currentCastSession
        if (session == null || !session.isConnected) return

        val remoteMediaClient = session.remoteMediaClient
        if (remoteMediaClient == null) {
            if (remainingRetries > 0) {
                mainHandler.postDelayed(
                    { loadStreamOnRemoteMediaClient(streamUrl, snapshot, remainingRetries - 1) },
                    600L
                )
            }
            return
        }

        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_PHOTO).apply {
            putString(MediaMetadata.KEY_TITLE, snapshot.schoolName.ifBlank { strings().appName })
        }
        val mediaInfo = MediaInfo.Builder(streamUrl)
            .setStreamType(MediaInfo.STREAM_TYPE_NONE)
            .setContentType("image/jpeg")
            .setContentUrl(streamUrl)
            .setMetadata(metadata)
            .build()

        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(mediaInfo)
            .setAutoplay(true)
            .build()

        remoteMediaClient.load(request).setResultCallback { result ->
            if (result.status.isSuccess) {
                googleCastStreamLoaded = true
                val summaryLabel = snapshot.activeEvent?.let { ev ->
                    ev.displayName.ifEmpty { ev.type }
                } ?: strings().tvScreenDesc
                _state.value = _state.value.copy(
                    lastBroadcastSummary = String.format(strings().castBroadcastGoogleFmt, summaryLabel)
                )
            } else {
                Log.w(
                    "TvCastManager",
                    "RemoteMediaClient.load failed (${result.status.statusCode}): ${result.status.statusMessage}"
                )
                if (remainingRetries > 0) {
                    mainHandler.postDelayed(
                        { loadStreamOnRemoteMediaClient(streamUrl, snapshot, remainingRetries - 1) },
                        700L
                    )
                }
            }
        }
    }

    fun release() {
        stopDiscovery()
        castRenderJob?.cancel()
        httpServer.stop()
        mainHandler.post {
            runCatching {
                castContext?.sessionManager?.removeSessionManagerListener(
                    sessionListener,
                    CastSession::class.java
                )
            }
        }
    }

    companion object {
        /**
         * Resolves the active Wi-Fi / LAN IPv4 address reachable by Google Cast & Android TV devices,
         * avoiding cellular (rmnet) or VPN (tun) interfaces.
         */
        fun resolveWifiLanIpv4Address(context: Context): String? {
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                if (cm != null) {
                    @Suppress("DEPRECATION")
                    val networks = cm.allNetworks
                    val wifiIp = networks.firstNotNullOfOrNull { network ->
                        val caps = cm.getNetworkCapabilities(network) ?: return@firstNotNullOfOrNull null
                        val isLan = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                        if (!isLan) return@firstNotNullOfOrNull null
                        val linkProps = cm.getLinkProperties(network) ?: return@firstNotNullOfOrNull null
                        linkProps.linkAddresses
                            .mapNotNull { it.address as? Inet4Address }
                            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                            ?.hostAddress
                    }
                    if (!wifiIp.isNullOrBlank()) return wifiIp
                }
            }

            return runCatching {
                val candidates = mutableListOf<Pair<Int, String>>()
                val interfaces = NetworkInterface.getNetworkInterfaces()
                while (interfaces.hasMoreElements()) {
                    val iface = interfaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val name = iface.name.lowercase()
                    val priority = when {
                        name.startsWith("wlan") || name.startsWith("eth") -> 0
                        name.startsWith("ap") || name.startsWith("softap") -> 1
                        name.startsWith("rmnet") || name.startsWith("tun") || name.startsWith("ppp") -> 9
                        else -> 3
                    }
                    val addresses = iface.inetAddresses
                    while (addresses.hasMoreElements()) {
                        val addr = addresses.nextElement()
                        if (!addr.isLoopbackAddress && addr is Inet4Address && addr.isSiteLocalAddress) {
                            addr.hostAddress?.let { candidates.add(priority to it) }
                        }
                    }
                }
                candidates.minByOrNull { it.first }?.second
            }.getOrNull()
        }
    }
}

/**
 * Lightweight local Android TV Receiver server (NSD + TCP socket on port 8942)
 * allowing an Android TV running École Horizon to receive check-in events completely offline.
 */
class HorizonTvReceiverServer(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _incomingEvents = MutableSharedFlow<TvCastEvent>(extraBufferCapacity = 16)
    val incomingEvents: SharedFlow<TvCastEvent> = _incomingEvents.asSharedFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private var serverJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    private val nsdManager: NsdManager? by lazy {
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }

    fun start() {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch {
            runCatching {
                val ss = ServerSocket(LOCAL_TV_PORT)
                serverSocket = ss
                _isListening.value = true
                registerNsdService(ss.localPort)

                while (isActive && !ss.isClosed) {
                    val client = ss.accept()
                    launch {
                        runCatching {
                            client.use { sock ->
                                sock.soTimeout = 3000
                                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                                val line = reader.readLine() ?: return@use
                                val event = json.decodeFromString<TvCastEvent>(line)
                                _incomingEvents.emit(event)
                            }
                        }
                    }
                }
            }.onFailure {
                _isListening.value = false
            }
        }
    }

    private fun registerNsdService(port: Int) {
        val manager = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = LOCAL_TV_SERVICE_NAME
            serviceType = LOCAL_TV_SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(nsdServiceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stop() {
        _isListening.value = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        serverJob?.cancel()
        serverJob = null
        registrationListener?.let { listener ->
            runCatching { nsdManager?.unregisterService(listener) }
        }
        registrationListener = null
    }
}
