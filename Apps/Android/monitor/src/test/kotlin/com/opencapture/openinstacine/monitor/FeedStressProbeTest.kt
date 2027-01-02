package com.opencapture.openinstacine.monitor

import com.opencapture.opencine.appkit.MonitorControlModel
import com.opencapture.opencine.core.SettingKey
import com.opencapture.opencine.core.testing.FakeCameraSession
import com.opencapture.opencine.core.testing.FeedStressFault
import com.opencapture.opencine.core.testing.lunaLike
import com.opencapture.opencine.insta360.shell.EncodedVideoFrame
import com.opencapture.opencine.media.LivePipelineCadence
import com.opencapture.opencine.media.LivePipelineCadence.Stage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class FeedStressProbeTest {
    private fun frame(index: Long, generation: Long? = 1L) = EncodedVideoFrame(byteArrayOf(1), index, generation)

    @Test fun everyProfileActuallyWithholdsAccessUnitsAndDisarmingRestoresDelivery() = runTest {
        val frames = (1L..100).map { frame(it) }
        for (profile in FeedStressFault.PROFILES) {
            val loss = FeedStressLoss(401) { 0L }
            val output = loss.filter(frames.asFlow()) { 1L }
            assertEquals(frames, output.toList())
            loss.arm(profile)
            val admitted = output.toList()
            assertTrue(admitted.size in 1 until frames.size, profile)
            assertEquals((frames.size - admitted.size).toLong(), loss.dropped)
            loss.disarm()
            assertEquals(frames, output.toList())
        }
    }

    @Test fun onlyCurrentFramesCanProveOverlapAndLossExpires() = runTest {
        var now = 0L
        val loss = FeedStressLoss(401) { now }
        var generation = 2L
        val frames = loss.filter(flowOf(frame(1, null), frame(2), frame(3, 2))) { generation }
        loss.arm("burst")
        assertTrue(frames.toList().isEmpty())
        assertEquals(1L, loss.dropped)
        now = 8_000
        generation = 1L
        assertEquals(listOf(2L), frames.toList().map { it.timestampMicros })
        assertEquals(1L, loss.dropped)
    }

    @Test fun recoveryNeedsNewSubmissionAndPresentationWithOutputWhenExpected() {
        var now = 0L
        val cadence = LivePipelineCadence { now }
        val baseline = cadence.snapshot()
        now++
        cadence.note(Stage.SUBMIT)
        assertFalse(cadence.snapshot().advancedSince(baseline, outputExpected = false))
        cadence.notePresented(now)
        assertTrue(cadence.snapshot().advancedSince(baseline, outputExpected = false))
        assertFalse(cadence.snapshot().advancedSince(baseline, outputExpected = true))
        cadence.noteOutput(now)
        assertTrue(cadence.snapshot().advancedSince(baseline, outputExpected = true))
        val previous = cadence.snapshot()
        cadence.notePresented(++now)
        assertFalse(cadence.snapshot().advancedSince(previous, outputExpected = false))
    }

    @Test fun isoWaitsForReadbackAndRestoresTheDiagnosticObserver() = runTest {
        val camera = FakeCameraSession.lunaLike()
        camera.cameraReportsStatus()
        val control = MonitorControlModel(backgroundScope, coalescingMs = 0)
        control.bind(camera)
        var logged = 0
        control.onWriteFinished = { _, _ -> logged++ }
        val previous = control.onWriteFinished
        FeedStressIso(control).use { writes ->
            writes.offer()
            runCurrent()
            writes.offer()
            assertEquals(1, writes.offered)
            assertEquals(listOf("set ${camera.current.value(SettingKey.ISO).value}"), camera.wire)
            assertFalse(writes.settled)
            assertEquals(0, writes.confirmed)
            camera.advance(3.seconds)
            runCurrent()
            assertTrue(writes.settled)
            assertEquals(1, writes.confirmed)
            camera.refuseNextCommand()
            writes.offer()
            runCurrent()
            assertFalse(writes.settled)
            assertEquals(1, writes.failed)
            assertEquals(2, logged)
        }
        assertSame(previous, control.onWriteFinished)
    }

    @Test fun recordingAndUnknownRecordingBlockIsoWrites() = runTest {
        val camera = FakeCameraSession.lunaLike()
        val control = MonitorControlModel(backgroundScope)
        control.bind(camera)
        FeedStressIso(control).use { writes ->
            for (recording in listOf(true, null)) {
                camera.cameraReportsRecording(recording)
                runCurrent()
                assertFailsWith<IllegalStateException> { writes.offer() }
            }
            assertEquals(0, writes.offered)
        }
    }

    @Test fun clearingPendingOnReplacementAndALateReceiptCannotProveRecovery() = runTest {
        val camera = FakeCameraSession.lunaLike()
        camera.cameraReportsStatus()
        val control = MonitorControlModel(backgroundScope, coalescingMs = 0)
        control.bind(camera)
        FeedStressIso(control).use { writes ->
            writes.offer()
            runCurrent()
            control.bind(FakeCameraSession.lunaLike())
            assertTrue(control.state.value.pending.isEmpty())
            camera.advance(3.seconds)
            runCurrent()
            assertEquals(0, writes.confirmed)
            assertFalse(writes.settled)
        }
    }
}
