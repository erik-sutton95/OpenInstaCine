package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.insta360.luna.LunaConnectPort
import com.opencapture.opencine.insta360.luna.LunaRoute
import com.opencapture.opencine.insta360.shell.CameraBackend
import kotlinx.coroutines.Job

/** The destination is captured once, before the first dial. Only a new operator choice changes it. */
internal data class LunaRecoveryTarget(val camera: String, val route: LunaRoute?) {
    fun dial(backend: CameraBackend): LunaRecoveryAttempt {
        if (route != null) {
            require(backend is LunaConnectPort)
            backend.connect(camera, route)
        } else {
            // Replay and test sources do not implement a routed port.
            require(backend !is LunaConnectPort)
            backend.connect(camera)
        }
        return LunaRecoveryAttempt(backend.frameConnectionGeneration, (backend as? LunaConnectPort)?.attempt)
    }
}

/** Never cancel "the current job" by looking it up after a suspension. */
internal class LunaRecoveryAttempt(val generation: Long?, private val job: Job?) {
    var retired = false
        private set
    val active: Boolean get() = !retired && job?.isActive != false

    fun retire() {
        if (retired) return
        retired = true
        job?.cancel()
    }
}
