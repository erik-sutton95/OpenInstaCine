package com.opencapture.openinstacine.monitor

import com.opencapture.opencine.appkit.AndroidHeadTrackSensorBackend
import com.opencapture.opencine.appkit.HeadTrackCamera
import com.opencapture.opencine.appkit.HeadphoneMotionBridge
import com.opencapture.opencine.insta360.luna.LunaCameraSession
import com.opencapture.opencine.cameracontrols.MonitorLegalPage
import com.opencapture.opencine.appkit.MonitorOperatorSessionModel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.opencapture.opencine.appkit.MonitorCaptureField
import com.opencapture.opencine.appkit.MonitorCapturePreferences
import com.opencapture.opencine.appkit.captureField
import com.opencapture.opencine.cameracontrols.CaptureRefresh
import com.opencapture.opencine.cameracontrols.CaptureSheetHost
import com.opencapture.opencine.cameracontrols.CaptureAudioService
import com.opencapture.opencine.cameracontrols.CaptureWheelState
import com.opencapture.opencine.cameracontrols.GamepadHost
import com.opencapture.opencine.cameracontrols.OperatorSetupModel
import com.opencapture.opencine.cameracontrols.GimbalChromeHost
import com.opencapture.opencine.cameracontrols.GimbalGamepadDriver
import com.opencapture.opencine.cameracontrols.LiveGimbalPanel
import com.opencapture.opencine.cameracontrols.LiveSheet
import com.opencapture.opencine.motion.GimbalWaypointSlot
import com.opencapture.opencine.runtime.MonitorHDRDisplay
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.opencapture.opencine.vocabulary.CameraCommands
import com.opencapture.opencine.vocabulary.CameraStatus
import com.opencapture.opencine.vocabulary.CaptureSetting
import com.opencapture.opencine.vocabulary.GamepadOperatorAction
import com.opencapture.opencine.vocabulary.GimbalDoubleTap
import com.opencapture.opencine.vocabulary.GimbalMode
import com.opencapture.opencine.vocabulary.GimbalRamp
import com.opencapture.opencine.vocabulary.GimbalSpeed
import com.opencapture.opencine.vocabulary.VideoFormat
import com.opencapture.openinstacine.monitor.bridge.SwiftCore
import com.opencapture.openinstacine.monitor.feed.LiveFeed
import com.opencapture.openinstacine.monitor.feed.liveFeedIntegration
import com.opencapture.opencine.appkitnative.LiveStreamCoordinator
import com.opencapture.opencine.appkitnative.MonitorLiveFeedIntegration
import com.opencapture.opencine.runtime.MonitorCleanPictureTap
import com.opencapture.opencine.streaming.StreamingNative
import com.opencapture.opencine.insta360.shell.CameraRecordFormat
import com.opencapture.opencine.insta360.shell.ConnectionPhase
import com.opencapture.opencine.insta360.shell.label
import com.opencapture.opencine.insta360.shell.nativeRecordingColorDrum
import com.opencapture.opencine.insta360.shell.nativeRecordingColorProfiles
import com.opencapture.opencine.appkit.AppIntegration
import com.opencapture.opencine.appkit.BodyRecordsV0
import com.opencapture.opencine.appkit.CamerasModel
import com.opencapture.opencine.appkit.IntegrationSlots
import com.opencapture.opencine.appkit.NearbyCardCopy
import com.opencapture.opencine.core.NearbyCamera
import com.opencapture.opencine.appkit.SavedCamerasStore
import com.opencapture.opencine.appkit.ShellModel
import com.opencapture.opencine.appkit.StoredString
import com.opencapture.opencine.appkit.stored
import com.opencapture.opencine.core.SavedCamera
import com.opencapture.opencine.core.SessionCloseReason
import com.opencapture.opencine.insta360.luna.LunaFailures
import com.opencapture.opencine.insta360.luna.LunaIntegration
import com.opencapture.openinstacine.monitor.assists.LiveAssistState
import com.opencapture.openinstacine.monitor.assists.createLiveAssistState
import com.opencapture.openinstacine.monitor.diagnostics.DiagnosticCenter
import com.opencapture.openinstacine.monitor.pairing.addSetupFlow
import com.opencapture.openinstacine.monitor.session.PocketCameraSession
import com.opencapture.openinstacine.monitor.session.SHELL_WAYPOINT_WIDE_HFOV_DEG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.opencapture.monitorui.settings.MonitorSettingsTab
import com.opencapture.opencine.cameracontrols.PortraitFeedAspect

/**
 * [borrowing]: a Live View or settings model over a Multiview tile's session (Pocket Android
 * `AppModel(borrowing:)`, iOS `AppModel(session:)`). Such a model discovers and connects nothing,
 * keeps its saved cameras in memory, never retries a connect on resume, and never closes the
 * session it borrows: the stage owns it.
 */
class AppModel(
    context: Context,
    val reviewLaunch: com.opencapture.monitorui.ReviewLaunch? = null,
    borrowing: PocketCameraSession? = null,
) : GamepadHost, GimbalChromeHost, CaptureSheetHost, OperatorSetupModel, AutoCloseable {
    private val appContext = context.applicationContext
    init {
        DiagnosticCenter.install(appContext)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val session = borrowing ?: PocketCameraSession(context)
    /** This model borrows a Multiview tile's session (see the class comment). */
    val isBorrowed: Boolean = borrowing != null
    // Internal so the Debug review seed stages into the app's own storage registry.
    internal val mediaStorage = com.opencapture.opencine.appkit.MonitorMediaCacheStorage()
    // Keep the existing on-disk namespace; Settings and gallery share this declared parent.
    internal val mediaCacheParent = java.io.File(appContext.noBackupFilesDir, "OpenPocketCine/media")
    private val initialMedia = com.opencapture.openinstacine.monitor.media.createLunaMediaLibrary(appContext, session, mediaStorage, null, scope)
    var mediaLibrary by mutableStateOf(initialMedia.first)
        private set
    var mediaPlayback by mutableStateOf(initialMedia.second)
        private set
    private var mediaServiceID: com.opencapture.opencine.core.CameraSessionID? = null
    val scopeBus = com.opencapture.opencine.runtime.ScopeSampleBus()
    val inspectorPreview = com.opencapture.opencine.runtime.InspectorPreviewPipeline(scopeBus,
        { com.opencapture.opencine.runtime.NativeGlBackend.create(it) }, logTag = "OpcInspector")
    override val assist = createLiveAssistState(appContext)

    /**
     * Live streaming of the monitor camera: composed on the monitor's own model when the Swift
     * library (which exports the stream engine) loaded; never on a borrowed Multiview tile model.
     */
    private val streams = !isBorrowed && SwiftCore.isAvailable && StreamingNative.isAvailable
    /** The clean picture (LUT on, assists off) a live stream carries; this model owns and closes it. */
    private val cleanPicture: MonitorCleanPictureTap? = if (streams) MonitorCleanPictureTap(appContext) else null
    /** The Live View's feed wiring: the shared one, plus the clean picture tap when streaming is composed. */
    internal val liveFeed: MonitorLiveFeedIntegration = cleanPicture?.let(::liveFeedIntegration) ?: LiveFeed
    /** The Go live control, the stream and its settings values; `null` when streaming is not composed. */
    val liveStream: LiveStreamCoordinator? =
        cleanPicture?.let { LiveStreaming.coordinator(appContext, session, it, scope) }?.also { stream ->
            // Eligibility and quality follow the connection and the decoded picture.
            scope.launch {
                combine(session.phaseFlow, session.videoState, session.decoder.isVerticalPicture) { _, _, _ -> }
                    .collect { stream.refresh() }
            }
        }

    private val luna = if (isBorrowed) null else session.lunaPort?.let(::LunaIntegration)

    /**
     * Cameras and pairing through the shared OpenCine flow (SHELL-02): the Luna integration over
     * the session's port, with its nearby cards in this app's words and its Wi-Fi and hotspot
     * setups (Add setup). No integration for a backend that is not a Luna port (the debug local
     * replay starts itself on the first scan).
     */
    override val cameras = CamerasModel(
        listOfNotNull(
            luna?.let {
                AppIntegration(it, IntegrationSlots(
                    nearbyCard = Companion::nearbyCard,
                    addSetup = { camera, done -> addSetupFlow(this, camera, done) },
                ))
            },
        ),
        if (isBorrowed) camerasStore(MemoryString(), MemoryString()) else camerasStore(
            appContext.getSharedPreferences("openpocketcine.cameras", Context.MODE_PRIVATE).stored("document"),
            appContext.getSharedPreferences(LEGACY_CAMERAS, Context.MODE_PRIVATE).stored("records-json"),
        ),
        scope,
    ).also { model ->
        // A setup that moves the camera is remembered before it moves it (iOS parity).
        luna?.saveRecord = model::upsert
    }

    /**
     * The root over [cameras] (SHELL-03): cameras, pair or the monitor, its cover (Settings or
     * Media), the monitor camera's session lifetime and the shared common controls.
     */
    val shell = ShellModel(cameras, session.control).also { shell ->
        shell.onSceneActivity = { active ->
            if (!active) gimbalGamepad.noteBlocked(this)
            multiview?.tiles?.forEach { it.session.setMotionSceneActive(active) }
            // A borrowed tile session is the stage's; while the stage is open the monitor connects
            // nothing (its system Wi-Fi join prompt pauses and resumes this activity).
            if (resumesConnections) {
                if (active) {
                    session.noteSceneBecameActive()
                    // IA-320: returning to the app retries a failed saved connect as the baseline did,
                    // through the shared model so the card shows the attempt instead of the backend
                    // joining invisibly outside it.
                    if (!session.isFeedRecovering && !session.isSessionRecoveryRunning) cameras.retryCurrentFailures()
                } else {
                    session.noteSceneBecameInactive()
                }
            } else {
                session.setMotionSceneActive(active)
            }
        }
    }

    /**
     * The monitor camera's exposure and white balance presets (Settings, Controls tab). A recall
     * takes the Multiview tile's write gate, as every common setting write does.
     */
    val cameraPresets = com.opencapture.opencine.appkit.CameraSettingsPresetsModel(
        OperatorPrefs.cameraPresetStore(appContext), shell) { session.multiviewDispatchAdmission() }

    val savedCameras: List<SavedCamera> get() = cameras.state.value.saved
    /**
     * The problem report, owned by the app root (A2-24): the cameras page and Settings both open
     * it here, so a draft outlives the camera session ending and the Settings cover closing.
     */
    var problemReportOpen by mutableStateOf(false)
    /** Long-press on the tap-focus box locks it: feed taps no longer move focus. */
    var focusBoxLocked by mutableStateOf(false)
    var coreVersion by mutableStateOf<String?>(null)
    /** A legal document over the cameras page (product composition, not a shell cover). */
    var legal by mutableStateOf<MonitorLegalPage?>(null)
    internal val operatorSession = MonitorOperatorSessionModel(shell, assist, OperatorPrefs.displayPreferences(appContext), scope)
    override var operatorSettingsTab: MonitorSettingsTab
        get() = operatorSession.settingsTab
        set(value) { operatorSession.settingsTab = value }
    override val operatorSettingsScrollOffsets: Map<MonitorSettingsTab, Int> get() = operatorSession.settingsScrollOffsets
    override fun noteOperatorSettingsScroll(tab: MonitorSettingsTab, offset: Int): Unit =
        operatorSession.noteSettingsScroll(tab, offset)
    var chromeEditorMode: PocketDispMode?
        get() = operatorSession.editingMode
        set(value) { operatorSession.editingMode = value }
    override var chromeEditorReturnMode: PocketDispMode?
        get() = operatorSession.returnedMode
        set(value) { operatorSession.returnedMode = value }
    override val liveChromeInteractive: Boolean get() = operatorSession.interactive
    override var keepScreenAwake by mutableStateOf(OperatorPrefs.keepScreenAwake(appContext))
        private set
    override var hdrDisplay by mutableStateOf(OperatorPrefs.hdrDisplay(appContext))
        private set
    var screenCaptured by mutableStateOf(false)
    val hdrDisplayActive: Boolean
        get() = MonitorHDRDisplay.isEffective(hdrDisplay, screenCaptured)
    override var cacheFullResolution by mutableStateOf(OperatorPrefs.cacheFullResolution(appContext))
        private set
    override var recordConfirmationEnabled by mutableStateOf(OperatorPrefs.recordConfirmationEnabled(appContext))
        private set
    /** Volume and media presses toggle recording while the live view is in front (A2-32), as on OpenZCine. */
    override var remoteShutterEnabled: Boolean by mutableStateOf(OperatorPrefs.remoteShutterEnabled(appContext))
        private set
    override var hapticsEnabled by mutableStateOf(OperatorPrefs.hapticsEnabled(appContext))
        private set
    override var gimbalStickSensitivity by mutableIntStateOf(OperatorPrefs.gimbalStickSensitivity(appContext))
        private set
    override var virtualJoystickInvertPan by mutableStateOf(OperatorPrefs.virtualJoystickInvertPan(appContext))
        private set
    override var virtualJoystickInvertTilt by mutableStateOf(OperatorPrefs.virtualJoystickInvertTilt(appContext))
        private set
    override var virtualJoystickDeadzonePercent by mutableIntStateOf(
        OperatorPrefs.virtualJoystickDeadzonePercent(appContext),
    )
        private set
    override var virtualJoystickResponseCurve by mutableStateOf(
        OperatorPrefs.virtualJoystickResponseCurve(appContext),
    )
        private set
    override var virtualJoystickSize by mutableStateOf(OperatorPrefs.virtualJoystickSize(appContext))
        private set
    val virtualJoystickMapping: CameraCommands.VirtualJoystickMapping
        get() =
            CameraCommands.VirtualJoystickMapping(
                invertPan = virtualJoystickInvertPan,
                invertTilt = virtualJoystickInvertTilt,
                deadzone = CameraCommands.VirtualJoystickMapping.deadzoneFromPercent(
                    virtualJoystickDeadzonePercent,
                ),
                curve = virtualJoystickResponseCurve,
            )
    override var gimbalRamp by mutableStateOf(OperatorPrefs.gimbalRamp(appContext))
        private set
    override var gimbalDoubleTap by mutableStateOf(OperatorPrefs.gimbalDoubleTap(appContext))
        private set
    override var liveGimbalPanel by mutableStateOf(LiveGimbalPanel.NONE)
    /** Canvas-space centre of the programmed-move editor / Run pill. Null until first open or drag. */
    override var gimbalFloatCenter by mutableStateOf<Offset?>(null)
    var gimbalDebugCenter by mutableStateOf<Offset?>(null)

    init {
        session.gimbalRamp = gimbalRamp
        session.gimbalDoubleTap = gimbalDoubleTap
        if (!isBorrowed) session.teachControlsAvailable = ::canDriveGimbalPad
    }
    val dispLive: PocketDispChrome get() = operatorSession.live
    val dispClean: PocketDispChrome get() = operatorSession.clean
    var cleanViewPinnedTools by mutableStateOf(OperatorPrefs.cleanViewPinnedTools(appContext))
        private set
    var portraitFeedAspect by mutableStateOf(OperatorPrefs.portraitFeedAspect(appContext))
        private set
    var nativeISOHopEnabled by mutableStateOf(OperatorPrefs.nativeISOHopEnabled(appContext))
        private set
    var facePriorityExposureEnabled by mutableStateOf(OperatorPrefs.facePriorityExposureEnabled(appContext))
        private set
    var shutterUsesAngle by mutableStateOf(OperatorPrefs.shutterUsesAngle(appContext))
        private set
    override var lutSelection by mutableStateOf(OperatorPrefs.lutSelection(appContext))
        private set
    override val gimbalGamepad = GimbalGamepadDriver(OperatorPrefs::gimbalGamepadStick)
    override var gamepadConnected by mutableStateOf(false)

    val currentDispMode: PocketDispMode get() = operatorSession.mode
    val dispChrome: PocketDispChrome get() = operatorSession.chrome
    override val isEditingChrome: Boolean get() = operatorSession.isEditing
    override fun chrome(mode: PocketDispMode): PocketDispChrome = operatorSession.chrome(mode)
    fun chromeSectionMounts(section: PocketDispSection): Boolean = operatorSession.mounts(section)
    override fun toggleChrome(section: PocketDispSection, mode: PocketDispMode) = operatorSession.toggle(section, mode)

    override fun beginChromeEditing(mode: PocketDispMode) {
        liveGimbalPanel = LiveGimbalPanel.NONE
        operatorSession.beginEditing(mode)
    }

    fun endChromeEditing() = operatorSession.finishEditing()
    fun setDisplayMode(clean: Boolean) { operatorSession.select(if (clean) PocketDispMode.CLEAN else PocketDispMode.LIVE) }

    fun noteBecameLive() {
        operatorSession.synchronize(shell.state.value.monitor?.id)
    }

    override fun updateKeepScreenAwake(value: Boolean) {
        keepScreenAwake = value
        OperatorPrefs.setKeepScreenAwake(appContext, value)
    }

    override fun updateHdrDisplay(value: Boolean) {
        hdrDisplay = value
        OperatorPrefs.setHdrDisplay(appContext, value)
    }

    override fun updateCacheFullResolution(value: Boolean) {
        cacheFullResolution = value
        OperatorPrefs.setCacheFullResolution(appContext, value)
    }

    override fun updateRecordConfirmationEnabled(value: Boolean) {
        recordConfirmationEnabled = value
        OperatorPrefs.setRecordConfirmationEnabled(appContext, value)
    }

    override fun updateRemoteShutterEnabled(value: Boolean) {
        remoteShutterEnabled = value
        OperatorPrefs.setRemoteShutterEnabled(appContext, value)
    }

    override fun updateHapticsEnabled(value: Boolean) {
        hapticsEnabled = value
        OperatorPrefs.setHapticsEnabled(appContext, value)
    }

    override fun updateGimbalDoubleTap(value: GimbalDoubleTap) {
        gimbalDoubleTap = value
        OperatorPrefs.setGimbalDoubleTap(appContext, value)
        session.gimbalDoubleTap = value
    }

    override fun updateGimbalRamp(value: GimbalRamp) {
        gimbalRamp = value
        OperatorPrefs.setGimbalRamp(appContext, value)
        session.gimbalRamp = value
    }

    override fun updateGimbalStickSensitivity(value: Int) {
        val clamped = value.coerceIn(1, 5)
        gimbalStickSensitivity = clamped
        OperatorPrefs.setGimbalStickSensitivity(appContext, clamped)
    }

    override fun updateVirtualJoystickInvertPan(value: Boolean) {
        virtualJoystickInvertPan = value
        OperatorPrefs.setVirtualJoystickInvertPan(appContext, value)
    }

    override fun updateVirtualJoystickInvertTilt(value: Boolean) {
        virtualJoystickInvertTilt = value
        OperatorPrefs.setVirtualJoystickInvertTilt(appContext, value)
    }

    override fun updateVirtualJoystickDeadzonePercent(value: Int) {
        val clamped = CameraCommands.VirtualJoystickMapping.clampedDeadzonePercent(value)
        virtualJoystickDeadzonePercent = clamped
        OperatorPrefs.setVirtualJoystickDeadzonePercent(appContext, clamped)
    }

    override fun updateVirtualJoystickResponseCurve(value: CameraCommands.VirtualJoystickCurve) {
        virtualJoystickResponseCurve = value
        OperatorPrefs.setVirtualJoystickResponseCurve(appContext, value)
    }

    override fun updateVirtualJoystickSize(value: com.opencapture.monitorui.MonitorJoystickSize) {
        virtualJoystickSize = value
        OperatorPrefs.setVirtualJoystickSize(appContext, value)
    }

    fun updatePortraitFeedAspect(value: PortraitFeedAspect) {
        portraitFeedAspect = value
        OperatorPrefs.setPortraitFeedAspect(appContext, value)
    }

    fun updateNativeISOHopEnabled(value: Boolean) {
        nativeISOHopEnabled = value
        OperatorPrefs.setNativeISOHopEnabled(appContext, value)
    }

    fun updateFacePriorityExposureEnabled(value: Boolean) {
        facePriorityExposureEnabled = value
        OperatorPrefs.setFacePriorityExposureEnabled(appContext, value)
        session.setFacePriorityEnabled(value)
    }

    fun updateShutterUsesAngle(value: Boolean) {
        shutterUsesAngle = value
        OperatorPrefs.setShutterUsesAngle(appContext, value)
        session.configureShutterPresentation(value)
    }

    fun updateLutSelection(value: String) {
        lutSelection = value
        OperatorPrefs.setLutSelection(appContext, value)
    }

    override fun updateCleanViewPinnedTools(value: Set<String>) {
        cleanViewPinnedTools = value
        OperatorPrefs.setCleanViewPinnedTools(appContext, value)
    }

    fun pressRecord() = session.pressRecord()

    fun pressShutter() = session.pressShutter()

    fun setEv(thirds: Int) = session.setEv(thirds)

    fun setIsoLimit(raw: Int) = session.setIsoLimit(raw)

    fun setApertureStrategy(raw: Int) = session.setApertureStrategy(raw)

    fun refreshIsoLimit() = session.getIsoLimit()

    suspend fun refreshIsoLimitNow(): Boolean = session.refreshIsoLimit()

    fun setShootingMode(raw: Int) = session.setShootingMode(raw)

    fun setZoom(factor: Double) = session.setZoom(factor)

    fun setZoomLens(position: Int) = session.setZoomLens(position)

    fun setZoomSlew(value: Int) = session.setZoomSlew(value)

    fun setZoomStop() = session.setZoomStop()

    fun recenterGimbal() = session.recenterGimbal()

    fun flipGimbal() = session.flipGimbal()

    fun startTracking(x: Float, y: Float, width: Float = 0.2f, height: Float = 0.2f) =
        session.startTracking(x, y, width, height)

    fun cancelTracking() = session.cancelTracking()

    fun resetFocusPoint() {
        focusBoxLocked = false
        session.resetFocusPoint()
    }

    fun beginMediaBrowse() = session.beginMediaBrowse()

    fun endMediaBrowse() = session.endMediaBrowse()

    fun setIsoIndex(index: Int) = session.setIsoIndex(index)

    fun setShutterDenom(denom: Int) = session.setShutterDenom(denom)

    fun setExpoMode(mode: Int) = session.setExpoMode(mode)

    fun setWhiteBalanceAuto(tint: Int? = null) = session.setWhiteBalanceAuto(tint)

    fun setWhiteBalance(kelvin: Int, tint: Int) = session.setWhiteBalance(kelvin, tint)

    fun setFocusMode(continuous: Boolean) = session.setFocusMode(continuous)

    fun setFocusTrack(mode: Int) = session.setFocusTrack(mode)

    fun refreshFocusTrack() = session.refreshFocusTrack()

    fun setColorMode(mode: Int) = session.setColorMode(mode, nativeISOHopEnabled)

    fun setResolutionFps(res: Int, fpsIndex: Int) {
        val format = VideoFormat.parse(res, fpsIndex) ?: return
        setVideoFormat(format)
    }

    fun setVideoFormat(format: VideoFormat) {
        session.setVideoFormat(format)
    }






    fun tapFocus(x: Float, y: Float) = session.tapFocus(x, y)

    fun updateGimbalStick(x: Float, y: Float) {
        if (operatorSession.locked) return
        session.updateGimbalStick(
            x,
            y,
            gimbalStickSensitivity,
            assist.mirrorsHorizontally,
            mapping = virtualJoystickMapping,
        )
    }

    override fun updateGimbalPadStick(x: Float, y: Float) {
        if (operatorSession.locked) return
        session.updateGimbalStick(x, y, gimbalStickSensitivity, assist.mirrorsHorizontally)
    }

    override fun endGimbalStick() = session.endGimbalStick()

    val isLive: Boolean
        get() = shell.state.value.monitor != null

    internal val operatorCaptureSource by lazy { makeOperatorCaptureSource() }

    // CaptureSheetHost (camera-controls): the capture sheets read these values and commit through one typed entry.
    override val captureRouting = com.opencapture.opencine.cameracontrols.CaptureSheetRouting()
    private fun nativeRateChoices(): List<CameraRecordFormat> {
        val current = session.nativeFormat.value ?: return emptyList()
        return session.nativeFormats.value.filter { it.width == current.width && it.height == current.height }
            .distinctBy { com.opencapture.opencine.core.Rational.frameRate(it.fps) }
    }
    private fun nativeRateLabel(value: CameraRecordFormat): String? =
        com.opencapture.opencine.core.Rational.frameRate(value.fps)
            ?.let(com.opencapture.opencine.appkit.MonitorCapturePresentation::frameRate)?.plus("p")

    /** Video format and colour only: Photo keeps the shared fallback, as the native drawer does. */
    override fun nativeCaptureQuick(sheet: LiveSheet, status: CameraStatus): com.opencapture.monitorui.MonitorQuickControl? {
        if (status.isPhoto) return null
        val enabled = session.phase == ConnectionPhase.LIVE && !operatorSession.locked &&
            session.control.state.value.snapshot?.recording?.value == com.opencapture.opencine.core.RecordingState.IDLE
        return when (sheet) {
            LiveSheet.FORMAT -> session.nativeFormat.value?.let { current ->
                val values = nativeRateChoices()
                com.opencapture.monitorui.MonitorQuickControl(values.map { nativeRateLabel(it).orEmpty() },
                    nativeRateLabel(current).orEmpty(), enabled = enabled,
                    context = values.joinToString(":") { it.id.toString() } + "@" + current.id)
            }
            LiveSheet.COLOR -> session.nativeColor.value.let { current ->
                // The drum opens on the reported colour; commitNativeCaptureQuick sends only native choices.
                com.opencapture.monitorui.MonitorQuickControl(nativeRecordingColorDrum(current).map { it.label },
                    current?.label.orEmpty(),
                    enabled = enabled, context = current?.name ?: "unknown")
            }
            else -> null
        }
    }
    override fun commitNativeCaptureQuick(sheet: LiveSheet, selection: String) {
        when (sheet) {
            LiveSheet.FORMAT -> nativeRateChoices().firstOrNull { nativeRateLabel(it) == selection }
                ?.let(session::setNativeRecordingFormat)
            LiveSheet.COLOR -> nativeRecordingColorProfiles.firstOrNull { it.label == selection }
                ?.let(session::setNativeRecordingColor)
            else -> Unit
        }
    }

    /**
     * The one codec and colour popup. The Luna offers no codec choice, so it lists its native
     * recording colours only, the same ones its colour drum writes.
     */
    override fun recordingCodecColor(status: CameraStatus): com.opencapture.opencine.vocabulary.CaptureCodecColorChoices =
        com.opencapture.opencine.vocabulary.CaptureCodecColorChoices(
            colors = nativeRecordingColorProfiles.map {
                com.opencapture.opencine.vocabulary.CaptureCodecColorChoice(it.name, it.label)
            },
            selectedColor = session.nativeColor.value?.name,
        )

    @Composable override fun nativeCapturePanel(sheet: LiveSheet, enabled: Boolean): (@Composable () -> Unit)? {
        val status by session.status.collectAsState()
        return if (!status.isPhoto && (sheet == LiveSheet.FORMAT || sheet == LiveSheet.COLOR))
            ({ LunaNativeCapturePanel(this, sheet, enabled) }) else null
    }
    override val camera get() = session.connectedCamera?.model
    override val audioService: CaptureAudioService? get() = null
    override fun captureField(sheet: LiveSheet, expoMode: Int): MonitorCaptureField? =
        captureSettingKey(sheet)?.let { session.control.captureField(it) }
    @Composable override fun captureSessionState(status: CameraStatus) = observedCaptureSessionState(status)
    override val capturePreferences get() = MonitorCapturePreferences(nativeISOHopEnabled,
        facePriorityExposureEnabled, shutterUsesAngle, OperatorPrefs.shutterAngleDegrees(appContext))
    override fun updateCapturePreferences(value: MonitorCapturePreferences) {
        if (value.nativeIsoHop != nativeISOHopEnabled) updateNativeISOHopEnabled(value.nativeIsoHop)
        if (value.facePriorityExposure != facePriorityExposureEnabled) updateFacePriorityExposureEnabled(value.facePriorityExposure)
        if (value.shutterUsesAngle != shutterUsesAngle) updateShutterUsesAngle(value.shutterUsesAngle)
    }
    override fun commit(setting: CaptureSetting, field: MonitorCaptureField?, status: CameraStatus) =
        routeCaptureSetting(setting, field, status)
    override suspend fun refresh(what: CaptureRefresh) = refreshForCaptureSheet(what)
    @Composable override fun CommonDrum(sheet: LiveSheet, status: CameraStatus, field: MonitorCaptureField?,
        enabled: Boolean, wheel: CaptureWheelState) = InstaCommonDrum(sheet, status, field, enabled, wheel)

    // GimbalChromeHost (camera-controls): the gimbal chrome reads these host values and reaches the session through the rest.
    override val mirrorsHorizontally get() = assist.mirrorsHorizontally
    override val labelProfile get() = session.profile.labels
    override val waypointWideHFovDeg get() = SHELL_WAYPOINT_WIDE_HFOV_DEG
    override val connectedCameraId get() = session.connectedCamera?.id
    override val teachRepeat get() = session.teachRepeat.takeIf { !isBorrowed && session.hasGimbal }

    private val headBridge = HeadphoneMotionBridge(
        host = HeadTrackCamera(
            scope = scope,
            canDrive = {
                canDriveGimbalPad() && shell.state.value.sceneActive && liveChromeInteractive &&
                    liveGimbalPanel == LiveGimbalPanel.NONE && !gimbalMoveRunning.value &&
                    teachRepeat?.active != true && !session.isTrackingActive && session.hasRecoveryPicture(0L)
            },
            idlePose = { session.headTrackPose },
            acquire = session::beginHeadTrack,
            presentNote = session::presentControlNote,
        ),
        bounds = LunaCameraSession.MOTION.bounds,
        backend = AndroidHeadTrackSensorBackend(appContext),
    )
    override val headTracking get() = headBridge.takeIf { teachRepeat != null }

    override val phase get() = session.phase
    override val phaseFlow get() = session.phaseFlow
    override val gimbalMode get() = session.gimbalMode
    override val gimbalSpeed get() = session.gimbalSpeed
    override val gimbalProgram get() = session.gimbalProgram
    override val gimbalMoveRunning get() = session.gimbalMoveRunning
    override val gimbalMovePaused get() = session.gimbalMovePaused
    override val gimbalMoveCountdown get() = session.gimbalMoveCountdown
    override val gimbalPoseInvertPan get() = session.gimbalPoseInvertPan
    override val chromeStatus get() = session.chromeStatus
    override val canRunProgrammedMove get() = session.canRunProgrammedMove
    override fun predictedGimbalWaypoint(nowSeconds: Double) = session.predictedGimbalWaypoint(nowSeconds)
    override fun programmedZoomUnavailableReason(status: CameraStatus) = session.programmedZoomUnavailableReason(status)
    override fun setGimbalMode(mode: GimbalMode) = session.setGimbalMode(mode)
    override fun setGimbalSpeed(speed: GimbalSpeed) = session.setGimbalSpeed(speed)
    override fun setGimbalWaypoint(slot: GimbalWaypointSlot) = session.setGimbalWaypoint(slot)
    override fun clearGimbalWaypoint(slot: GimbalWaypointSlot) = session.clearGimbalWaypoint(slot)
    override fun setGimbalLegDuration(ab: Double?, bc: Double?) = session.setGimbalLegDuration(ab, bc)
    override fun setGimbalSmoothness(value: Double) = session.setGimbalSmoothness(value)
    override fun setGimbalLoop(enabled: Boolean) = session.setGimbalLoop(enabled)
    override fun clearGimbalProgram() = session.clearGimbalProgram()
    override fun runProgrammedMove() = session.runProgrammedMove()
    override fun restartProgrammedMove() = session.restartProgrammedMove()
    override fun pauseProgrammedMove() = session.pauseProgrammedMove()
    override fun resumeProgrammedMove() = session.resumeProgrammedMove()
    override fun cancelProgrammedMove() = session.cancelProgrammedMove()

    // GamepadHost (camera-controls): the gamepad driver reaches the session through these.
    override val lastGimbalLimitContact get() = session.lastGimbalLimitContact
    override val zoomReadout get() = session.zoomReadout.value
    override val zoomColorHopPending get() = session.zoomColorHopPending
    override fun presentControlNote(note: String) = session.presentControlNote(note)
    override fun zoomMax() = session.zoomMax()
    override fun updateZoomPinch(magnification: Double) = session.updateZoomPinch(magnification)
    override fun endZoomPinch() = session.endZoomPinch()
    override fun handleGamepadAction(action: GamepadOperatorAction) = session.handleGamepadAction(action)

    internal fun operatorFocusLost() {
        headBridge.onFocusLost()
        gimbalGamepad.noteBlocked(this)
        session.endGimbalStick()
        multiview?.tiles?.forEach { it.session.endGimbalStick() }
    }

    override fun canDriveGimbalPad(): Boolean =
        isLive && shell.state.value.sceneActive &&
            !operatorSession.locked &&
            shell.state.value.cover == null &&
            !isEditingChrome &&
            !session.browsingMedia

    fun prepareStartup() {
        coreVersion =
            if (SwiftCore.isAvailable) runCatching { SwiftCore.coreVersion() }.getOrNull() else null
        scope.launch {
            shell.state.map { it.monitor?.id }.distinctUntilChanged().collect {
                val connected = shell.state.value.monitor?.camera
                val service = connected?.services?.get<com.opencapture.opencine.media.CameraMediaService>()
                val key = session.connectedCamera?.id?.takeIf { it.isNotEmpty() }
                    ?: appContext.getSharedPreferences("openpocketcine.media", Context.MODE_PRIVATE).getString("opc.media.lastCameraID", null) ?: "unknown"
                if (key != mediaPlayback.cameraId) {
                    val retired = mediaLibrary; retired.close()
                    val next = com.opencapture.openinstacine.monitor.media.createLunaMediaLibrary(appContext, session, mediaStorage, service, scope)
                    mediaLibrary = next.first; mediaPlayback = next.second
                    scope.launch { retired.dispose() }
                } else if (mediaServiceID != service?.sessionID) mediaLibrary.bind(service)
                mediaServiceID = service?.sessionID
                if (connected != null) noteBecameLive() else operatorSession.close()
            }
        }
        scope.launch {
            shell.state.map { it.cover }.distinctUntilChanged().collect { cover ->
                session.presentationExpected = cover == null
                if (cover != null) session.endGimbalStick()
                if (cover != ShellModel.Cover.MEDIA) { mediaLibrary.close(); session.endMediaBrowse() }
            }
        }
        scope.launch { session.mediaCaptured.collect {
            if (mediaLibrary.state.value.browsing && !mediaLibrary.state.value.fetching) mediaLibrary.refresh()
        } }
        // The link ended (idle, or failed without recovery holding the picture): back to the cameras
        // page, as the old live switch did. Recovery while live stays the session's.
        scope.launch {
            session.phaseFlow.collect { phase ->
                val ended = phase == ConnectionPhase.IDLE || (phase == ConnectionPhase.FAILED && !session.holdsMonitor)
                if (ended && shell.state.value.monitor != null) shell.close()
            }
        }
    }

    override fun disconnect() {
        headBridge.close()
        session.endGimbalStick()
        focusBoxLocked = false
        // A borrowed Live View's way out is back to its stage; the connection is the stage's.
        multiviewExit?.let { return it() }
        shell.close()
        if (!isBorrowed) session.disconnect()
    }

    /** Set while this Live View borrows a Multiview tile: the grid icon returns to the stage. */
    var multiviewExit by mutableStateOf<(() -> Unit)?>(null)

    /**
     * A Multiview tile lends its session to this model's monitor (Pocket `borrowMonitor`): the shell
     * shows it as the monitor (volume-key record and every other monitor rule follow) and only
     * returns the loan when it closes.
     */
    fun borrowMonitor(camera: NearbyCamera, common: com.opencapture.opencine.core.CameraSession, release: () -> Unit) {
        shell.borrow(com.opencapture.opencine.core.ConnectedCamera(
            SavedCamera(camera.id, LunaFailures.INTEGRATION, advertisedName = camera.name, model = camera.model),
            common,
        ), release)
    }

    /** The borrowed Live View's LUT tool carries the tile's Auto LUT choice in and back out. */
    fun setBorrowedLut(enabled: Boolean) {
        if (assist.lutOn != enabled) assist.toggle(com.opencapture.monitorui.MonitorAssistTool.LUT)
    }

    fun borrowedLutEnabled(): Boolean = assist.lutOn

    /** Whether this model's monitor may connect on its own now: not borrowed, no stage open. */
    private val resumesConnections: Boolean get() = resumesConnections(isBorrowed, staged = multiview != null)

    /**
     * The open Multiview stage. Owned here, not by its screen, so whatever the root composes its
     * tiles live until [closeMultiview].
     */
    var multiview by mutableStateOf<com.opencapture.openinstacine.monitor.multiview.MultiviewSession?>(null)
        private set

    /** The Multiview stage covers the camera home until it closes. */
    val showsMultiview: Boolean get() = multiview != null

    /**
     * iOS `openMultiview`: the single-camera session hands the radio to the stage. Nothing opens
     * while a connect attempt runs (the attempt holds the radio), as on iOS and Pocket.
     */
    fun openMultiview() {
        if (!opensMultiview(MonitorConfiguration.offersMultiview, multiview != null, isBorrowed,
                cameras.state.value.attempts.size)) return
        disconnect()
        multiview = com.opencapture.openinstacine.monitor.multiview.MultiviewSession(
            appContext,
            makeBackend = { MonitorConfiguration.createMultiviewMember(appContext) },
            discover = { luna?.discover(com.opencapture.opencine.core.DiscoveryMode.PASSIVE) ?: kotlinx.coroutines.flow.emptyFlow() },
            path = MonitorConfiguration.stationPath(appContext),
        ).also {
            it.appModel = this
            it.recordConfirmation = { recordConfirmationEnabled }
            val store = com.opencapture.opencine.appkit.MultiviewStagePreferencesStore(
                appContext.getSharedPreferences("multiview-presentation", Context.MODE_PRIVATE), "stage",
            )
            it.coordinator.presentation.attachPersistence(store::load, store::save)
        }
    }

    /** Closes the stage (its members' connections, never a camera command) and resumes discovery. */
    fun closeMultiview() {
        multiview?.close()
        multiview = null
        session.startScan()
    }

    override fun close() {
        headBridge.close()
        session.endGimbalStick()
        // A running stream ends before its picture tap closes; neither touches the camera.
        liveStream?.stop()
        cleanPicture?.close()
        multiview?.close()
        multiview = null
        mediaLibrary.close()
        inspectorPreview.close()
        gimbalGamepad.stopListening()
        scope.cancel()
        if (isBorrowed) {
            // A borrowed monitor returns its loan; the tile's session stays the stage's.
            if (shell.state.value.monitor?.isBorrowed == true) shell.close()
            return
        }
        // The activity ends: its camera session ends with it, without restarting discovery.
        shell.state.value.monitor?.session?.closeNow(SessionCloseReason.REQUESTED)
        session.close()
    }

    companion object {
        /**
         * Whether a model's monitor connects on its own when the app returns to the foreground: never
         * a borrowed tile model, and never while a Multiview stage is open (the stage's system Wi-Fi
         * join prompt pauses and resumes the activity).
         */
        internal fun resumesConnections(borrowed: Boolean, staged: Boolean): Boolean = !borrowed && !staged

        /**
         * Whether Cameras › Multiview opens now: offered, not open yet, not from a borrowed model, and
         * no connect attempt running (it holds the radio), as on iOS and Pocket.
         */
        internal fun opensMultiview(offered: Boolean, open: Boolean, borrowed: Boolean, attempts: Int): Boolean =
            offered && !open && !borrowed && attempts == 0

        /** The records every earlier build reads, kept mirrored (SHELL-02 D11). */
        const val LEGACY_CAMERAS = "openpocketcine.saved-cameras"

        /** The saved-camera document over the legacy records, as this app stores them. */
        fun camerasStore(document: StoredString, legacy: StoredString) = SavedCamerasStore(
            document,
            SavedCamerasStore.Legacy(legacy, BodyRecordsV0(LunaFailures.INTEGRATION, BodyRecordsV0.Dates.EPOCH_MILLISECONDS), LEGACY_CAMERAS),
        )

        /** Saved cameras a borrowed model keeps in memory only. */
        private class MemoryString : StoredString {
            private var value: String? = null
            override fun read(): String? = value
            override fun write(value: String) { this.value = value }
        }

        /** A nearby Luna in this app's words (the iPhone app's subtitle, the status it has always shown). */
        fun nearbyCard(camera: NearbyCamera) = NearbyCardCopy(camera.name, "Insta360 · nearby", "Needs approval on the camera")
    }
}
