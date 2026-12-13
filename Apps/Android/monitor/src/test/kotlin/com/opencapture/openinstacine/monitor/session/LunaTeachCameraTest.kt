package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.appkit.MotionProgramSession
import com.opencapture.opencine.insta360.luna.LunaMotionService
import com.opencapture.opencine.motion.GimbalWaypoint
import com.opencapture.opencine.motion.MotionService
import com.opencapture.opencine.motion.MotionTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest

class LunaTeachCameraTest {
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
        var live: GimbalWaypoint? = null
        val source = MotionProgramSession.Source(service) { current }
        val camera = LunaTeachCamera("camera", source, this, eligible = { true }, pose = { live },
            rejected = { error("A missed response was superseded by a newer SET") })
        assertFalse(camera.aim(pose, null))
        live = pose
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
