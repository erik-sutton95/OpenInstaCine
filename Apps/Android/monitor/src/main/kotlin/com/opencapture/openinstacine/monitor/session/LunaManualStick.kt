package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.core.CameraSession
import com.opencapture.opencine.core.ConnectionState
import com.opencapture.opencine.core.ControlAuthority
import com.opencapture.opencine.insta360.luna.LunaCameraSession
import com.opencapture.opencine.insta360.luna.LunaMotionService
import com.opencapture.opencine.insta360.shell.CameraBackend
import com.opencapture.opencine.insta360.shell.CameraControls
import com.opencapture.opencine.insta360.shell.ConnectionPhase
import com.opencapture.opencine.insta360.shell.CoreSessionSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** One manual MOVE stream on the session's main dispatcher. Only new operator input can start one. */
internal class LunaManualStick(
    private val scope: CoroutineScope,
    private val backend: CameraBackend,
    private val session: () -> CameraSession?,
    private val canDrive: () -> Boolean,
) {
    private class Hold(val motion: LunaMotionService, val ownsConnection: () -> Boolean)
    private var held: Hold? = null
    val isHeld: Boolean get() = held?.motion?.isHeld == true

    private fun bind(): Hold? {
        val camera = backend.connected.value?.id ?: return null
        val generation = backend.frameConnectionGeneration
        val common = session()
        val epoch = common?.snapshots?.value?.epoch
        fun ownsConnection(): Boolean {
            if (backend.phase.value != ConnectionPhase.LIVE || backend.connected.value?.id != camera ||
                backend.frameConnectionGeneration != generation || session() !== common) return false
            val snapshot = common?.snapshots?.value ?: return true
            return snapshot.session == common.id && snapshot.epoch == epoch &&
                snapshot.connection == ConnectionState.Ready && snapshot.authority == ControlAuthority.Owner
        }
        if (!ownsConnection()) return null
        val motion = when {
            common is LunaCameraSession -> LunaMotionService.boundTo(common, scope) ?: return null
            // A session-backed camera must never fall back to the reusable control link while unbound.
            backend is CoreSessionSource -> return null
            else -> {
                val controls = backend as? CameraControls ?: return null
                // A shell-only backend may replace its frame source without publishing a phase.
                LunaMotionService({
                    if (ownsConnection()) controls else {
                        revalidate()
                        null
                    }
                }, scope)
            }
        }
        return Hold(motion, ::ownsConnection)
    }

    fun hold(pan: Double, tilt: Double) {
        if (!canDrive()) return end()
        val current = held
        if (current != null && !current.ownsConnection()) end()
        val target = held ?: bind()?.also { held = it } ?: return
        target.motion.hold(pan, tilt)
    }

    fun revalidate() {
        val current = held ?: return
        if (!current.ownsConnection() || !canDrive()) end()
    }

    fun end() {
        val current = held ?: return
        held = null
        current.motion.endHold()
        // Enter the original link before disconnect/close can replace it. The bound
        // service also checks the epoch at dispatch. Never queue a release for a successor.
        if (current.ownsConnection()) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            current.motion.release()
        }
    }
}
