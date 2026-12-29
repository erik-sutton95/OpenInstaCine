package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.appkit.MotionProgramSession
import com.opencapture.opencine.cameracontrols.TeachRepeatCamera
import com.opencapture.opencine.core.MonotonicInstant
import com.opencapture.opencine.core.ObservedValue
import com.opencapture.opencine.insta360.luna.LunaMotionService
import com.opencapture.opencine.motion.GimbalWaypoint
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.round
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Keep GET_ANGLE off the steering loop. Allow a lost reply and a retry inside the 300 ms freshness window. */
internal suspend fun pollLunaAngles(active: () -> Boolean, read: suspend CoroutineScope.() -> Unit) {
    while (currentCoroutineContext().isActive) {
        withTimeoutOrNull(100L, read)
        delay(if (active()) 10L else 100L)
    }
}

/** One connection and epoch. Only replay streams SET_ANGLE, without duration or zoom. */
internal class LunaTeachCamera(
    override val key: String,
    private val source: MotionProgramSession.Source,
    private val scope: CoroutineScope,
    teaching: Boolean,
    private val eligible: () -> Boolean,
    private val pose: () -> ObservedValue<GimbalWaypoint>,
    private val rejected: () -> Unit,
    private val now: () -> MonotonicInstant = MonotonicInstant::now,
) : TeachRepeatCamera {
    private val pending = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val steering = if (teaching) LunaHeadTrackSteering(now()) else null
    private var held = false
    private var sequence = 0
    private var accepted = 0
    override val capabilities = source.motion.capabilities
    override val intervalMs = LunaMotionService.PROGRAM_TIMING.targetInterval.inWholeMilliseconds
    override val current get() = pending.isActive && source.isCurrent() && eligible()
    override suspend fun feedback() = if (current) capabilities.feedback(pose(), now()) else null

    override suspend fun aim(target: GimbalWaypoint, zoom: Double?): Boolean {
        if (!current || zoom != null || target.zoom != 1.0) return false
        val point = capabilities.target(target) ?: return false
        val reading = pose()
        val time = now()
        val live = capabilities.feedback(reading, time) ?: return false
        if (steering != null) {
            val (pan, tilt) = steering.step(target, live, reading.observedAt ?: return false, time)
            if (pan == 0.0 && tilt == 0.0) release()
            else {
                // A held MOVE waits for its reply before sending again. Replace it each tick
                // without releasing, so a dropped reply cannot prevent a reversal.
                if (held) (source.motion as? LunaMotionService)?.endHold()
                held = true
                if (!source.motion.stick(pan, tilt)) return false
            }
            return current
        }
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

    private fun release() {
        if (!held) return
        held = false
        // End the held stream before manual takeover. Send zero on the bound epoch outside the cancelled take.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { source.motion.stop() }
    }

    override fun stop() {
        pending.cancel()
        release()
    }
}

/** Kotlin counterpart of Swift LunaHeadTrackSteering for the shared controller's bounded phone targets. */
private class LunaHeadTrackSteering(private var last: MonotonicInstant) {
    private var previous: GimbalWaypoint? = null
    private var yawRate = 0.0
    private var pitchRate = 0.0

    fun step(
        target: GimbalWaypoint, live: GimbalWaypoint, requestedAt: MonotonicInstant, now: MonotonicInstant,
    ): Pair<Double, Double> {
        // GET_ANGLE is stamped on request. Estimate the measurement half a round trip later.
        val age = ((now - requestedAt) / 1.seconds - 0.015).coerceAtLeast(0.0)
        val dt = (now - last) / 1.seconds
        val from = previous?.takeIf { dt > 0 }
        val panFeed = if (from != null) (target.yawDeg - from.yawDeg) / dt else 0.0
        val tiltFeed = if (from != null) (target.pitchDeg - from.pitchDeg) / dt else 0.0
        previous = target
        var pan = round((panFeed + 4 * (target.yawDeg - live.yawDeg - yawRate * age)) / 0.75).coerceIn(-99.0, 99.0)
        var tilt = round((tiltFeed + 4 * (target.pitchDeg - live.pitchDeg - pitchRate * age)) / 0.64).coerceIn(-99.0, 99.0)
        // Keep the correction and feed-forward together inside the shared 45 deg/s slew limit.
        val rate = hypot(pan * 0.75, tilt * 0.64)
        if (rate > 45.0) {
            val scale = 45.0 / rate
            pan = (pan * scale).toInt().toDouble()
            tilt = (tilt * scale).toInt().toDouble()
        }
        val k = 1 - exp(-dt / 0.23)
        last = now
        yawRate += (pan * 0.75 - yawRate) * k
        pitchRate += (tilt * 0.64 - pitchRate) * k
        return pan / 99.0 to tilt / 99.0
    }
}
