package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.appkit.MotionProgramSession
import com.opencapture.opencine.cameracontrols.TeachRepeatCamera
import com.opencapture.opencine.insta360.luna.LunaMotionService
import com.opencapture.opencine.motion.GimbalWaypoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One connection and epoch. Luna accepts streamed SET_ANGLE targets without duration or zoom. */
internal class LunaTeachCamera(
    override val key: String,
    private val source: MotionProgramSession.Source,
    scope: CoroutineScope,
    private val eligible: () -> Boolean,
    private val pose: () -> GimbalWaypoint?,
    private val rejected: () -> Unit,
) : TeachRepeatCamera {
    private val pending = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private var sequence = 0
    private var accepted = 0
    override val capabilities = source.motion.capabilities
    override val intervalMs = LunaMotionService.PROGRAM_TIMING.targetInterval.inWholeMilliseconds
    override val current get() = pending.isActive && source.isCurrent() && eligible()
    override suspend fun feedback() = if (current) pose() else null

    override suspend fun aim(target: GimbalWaypoint, zoom: Double?): Boolean {
        if (zoom != null || target.zoom != 1.0 || feedback() == null) return false
        val point = capabilities.target(target) ?: return false
        val id = ++sequence
        // Keep the cadence through dropped replies, as with the A/B/C player. Only a
        // newer accepted SET can supersede an earlier failure.
        pending.launch(start = CoroutineStart.UNDISPATCHED) {
            val sent = source.motion.move(point, null)
            if (!isActive || !current) return@launch
            if (sent) accepted = maxOf(accepted, id)
            else if (accepted < id) rejected()
        }
        return current
    }

    override fun stop() { pending.cancel() }
}
