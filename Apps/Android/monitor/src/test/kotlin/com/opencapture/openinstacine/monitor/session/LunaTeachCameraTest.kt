package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.appkit.MotionProgramSession
import com.opencapture.opencine.core.MonotonicInstant
import com.opencapture.opencine.core.ObservationOrigin
import com.opencapture.opencine.core.ObservedValue
import com.opencapture.opencine.insta360.luna.LunaMotionService
import com.opencapture.opencine.insta360.shell.CameraControls
import com.opencapture.opencine.motion.GimbalWaypoint
import com.opencapture.opencine.motion.MotionService
import com.opencapture.opencine.motion.MotionTarget
import java.lang.reflect.Proxy
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class LunaTeachCameraTest {
    @Test fun phoneSteersWithTheStickAndReleasesOnNeutralAndTakeover() = runTest {
        val commands = mutableListOf<Pair<Double, Double>>()
        val service = object : MotionService by LunaMotionService({ null }, backgroundScope) {
            override suspend fun stick(pan: Double, tilt: Double): Boolean = commands.add(pan to tilt)
            override suspend fun stop(): Boolean = commands.add(0.0 to 0.0)
            override suspend fun move(target: MotionTarget, duration: Duration?): Boolean =
                error("A live phone target must not start a SET_ANGLE move")
        }
        var eligible = true
        val live = GimbalWaypoint(179.0, 0.0, 1.0)
        val source = MotionProgramSession.Source(service) { true }
        val camera = LunaTeachCamera("camera", source, this, teaching = true, eligible = { eligible },
            pose = { ObservedValue(live, ObservationOrigin.CAMERA_REPORTED, MonotonicInstant.ZERO) },
            rejected = { error("Unexpected rejection") }, now = { MonotonicInstant.ZERO })
        val target = live.copy(yawDeg = 183.0, pitchDeg = -4.0)
        assertTrue(camera.aim(target, null))
        assertTrue(commands.last().first in 0.01..1.0 && commands.last().second in -1.0..-0.01)
        assertEquals(live, camera.feedback())
        assertTrue(camera.aim(live, null))
        assertEquals(0.0 to 0.0, commands.last())
        assertTrue(camera.aim(live.copy(yawDeg = 194.0), null))
        assertTrue(commands.last().first in 0.01..(60.0 / 99))
        assertTrue(camera.aim(live.copy(pitchDeg = -15.0), null))
        assertTrue(commands.last().second in (-70.0 / 99)..-0.01)
        assertFalse(camera.aim(target.copy(pitchDeg = -100.0), null))
        eligible = false
        assertNull(camera.feedback())
        camera.stop()
        assertEquals(0.0 to 0.0, commands.last())
        eligible = true
        service.stick(0.5, 0.0)
        camera.stop()
        assertFalse(camera.aim(target, null))
        assertEquals(0.5 to 0.0, commands.last())
    }

    @Test fun movingPhoneLeadsTheCameraWithinTheCombinedSlewLimit() = runTest {
        var rate = 0.0
        val service = object : MotionService by LunaMotionService({ null }, backgroundScope) {
            override suspend fun stick(pan: Double, tilt: Double): Boolean {
                rate = hypot(pan * 99 * 0.75, tilt * 99 * 0.64)
                return true
            }
        }
        fun time() = MonotonicInstant(testScheduler.currentTime.milliseconds)
        val source = MotionProgramSession.Source(service) { true }
        val live = GimbalWaypoint(0.0, 0.0, 1.0)
        val camera = LunaTeachCamera("camera", source, this, teaching = true, eligible = { true },
            pose = { ObservedValue(live, ObservationOrigin.CAMERA_REPORTED, time()) },
            rejected = { error("Unexpected rejection") }, now = ::time)
        assertTrue(camera.aim(live, null))
        advanceTimeBy(100)
        assertTrue(camera.aim(live.copy(yawDeg = 3.0, pitchDeg = -3.0), null))
        assertTrue(rate in 40.0..45.0)
        camera.stop()
    }

    @Test fun missedStickReplyCannotBlockAReversalOrRelease() = runTest {
        val sent = mutableListOf<Double>()
        val type = CameraControls::class.java
        val unused = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            error("Unexpected camera command $method")
        } as CameraControls
        val controls = object : CameraControls by unused {
            override suspend fun gimbalStick(pan: Double, tilt: Double): Boolean {
                sent += pan
                if (pan > 0) awaitCancellation()
                return true
            }
        }
        val source = MotionProgramSession.Source(LunaMotionService({ controls }, backgroundScope)) { true }
        val live = GimbalWaypoint(0.0, 0.0, 1.0)
        val camera = LunaTeachCamera("camera", source, this, teaching = true, eligible = { true },
            pose = { ObservedValue(live, ObservationOrigin.CAMERA_REPORTED, MonotonicInstant.ZERO) },
            rejected = { error("Unexpected rejection") }, now = { MonotonicInstant(testScheduler.currentTime.milliseconds) })
        assertTrue(camera.aim(live.copy(yawDeg = 0.5), null))
        advanceTimeBy(camera.intervalMs)
        assertTrue(sent.last() > 0)
        assertTrue(camera.aim(live.copy(yawDeg = -0.5), null))
        testScheduler.runCurrent()
        assertTrue(sent.last() < 0, "A new target must reach the camera despite a missing MOVE reply")
        assertFalse(0.0 in sent, "A reversal must not release the stick in between")
        camera.stop()
        advanceTimeBy(200)
        assertEquals(0.0, sent.last())
    }

    @Test fun missedAngleOnActivationRecoversBeforeExpiryButSustainedLossStopsFeedback() = runTest {
        val source = MotionProgramSession.Source(LunaMotionService({ null }, backgroundScope)) { true }
        fun time() = MonotonicInstant(testScheduler.currentTime.milliseconds)
        val first = GimbalWaypoint(0.0, 0.0, 1.0)
        val next = first.copy(pitchDeg = 2.0)
        var pose: ObservedValue<GimbalWaypoint> = ObservedValue.unknown
        val camera = LunaTeachCamera("camera", source, this, teaching = true, eligible = { true },
            pose = { pose }, rejected = { error("Unexpected rejection") }, now = ::time)
        var active = false
        var miss = true
        backgroundScope.launch {
            pollLunaAngles(active = { active }) {
                val requested = time()
                if (active && miss) {
                    miss = false
                    awaitCancellation()
                }
                if (pose.value == next) awaitCancellation()
                delay(40)
                pose = ObservedValue(if (active) next else first, ObservationOrigin.CAMERA_REPORTED, requested)
            }
        }
        advanceTimeBy(100)
        active = true
        assertEquals(first, camera.feedback())
        advanceTimeBy(199)
        assertEquals(next, camera.feedback())
        advanceTimeBy(301)
        assertNull(camera.feedback())
        assertFalse(camera.aim(next, null))
        camera.stop()
    }

    @Test fun streamRequiresLivePoseAndNeverSendsZoomOrTimedMoves() = runTest {
        val commands = mutableListOf<GimbalWaypoint>()
        val late = CompletableDeferred<Boolean>()
        val service = object : MotionService by LunaMotionService({ null }, backgroundScope) {
            override suspend fun move(target: MotionTarget, duration: Duration?): Boolean {
                assertNull(duration)
                commands += target.pose
                return if (commands.size == 1) late.await() else true
            }
        }
        val pose = GimbalWaypoint(190.0, 5.0, 1.0)
        var current = true
        var live: ObservedValue<GimbalWaypoint> = ObservedValue.unknown
        val source = MotionProgramSession.Source(service) { current }
        val camera = LunaTeachCamera("camera", source, this, teaching = false, eligible = { true }, pose = { live },
            rejected = { error("A missed response was superseded by a newer SET") }, now = { MonotonicInstant.ZERO })
        assertFalse(camera.aim(pose, null))
        live = ObservedValue(pose, ObservationOrigin.CAMERA_REPORTED, MonotonicInstant.ZERO)
        assertFalse(camera.aim(pose, 2.0))
        assertFalse(camera.aim(pose.copy(zoom = 2.0), null))
        assertTrue(camera.aim(pose, null))
        val next = pose.copy(pitchDeg = 6.0)
        assertTrue(camera.aim(next, null))
        late.complete(false)
        testScheduler.runCurrent()
        current = false
        assertNull(camera.feedback())
        assertFalse(camera.aim(next, null))
        camera.stop()
        current = true
        assertFalse(camera.aim(pose, null))
        assertEquals(listOf(pose, next), commands)
    }
}
