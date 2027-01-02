package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.insta360.shell.EncodedVideoFrame
import com.opencapture.openinstacine.monitor.session.LunaPictureWatchdog.Action
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LunaLiveFeedTest {
    private fun unit(sequence: Long, nal: Int = 1) = SequencedFrame(
        EncodedVideoFrame(byteArrayOf(0, 0, 0, 1, (nal shl 1).toByte(), 1, 0), sequence, 7L), sequence,
    )

    @Test fun stalledConsumerSeesTheLossEvenWhenPacketsKeepArriving() = runTest {
        val port = MutableSharedFlow<EncodedVideoFrame>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val blocked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val seen = mutableListOf<Long>()
        val collector = launch {
            port.forDecoder().collect {
                seen += it.sequence
                blocked.complete(Unit)
                release.await()
            }
        }
        testScheduler.runCurrent()
        port.emit(unit(0).frame)
        blocked.await()
        for (i in 1L..20L) port.emit(unit(i).frame)
        release.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(listOf(0L) + (13L..20L), seen)
        collector.cancel()
    }

    @Test fun anUpstreamBufferGapCannotBeRenumberedAway() = runTest {
        val first = unit(0).frame.copy(sequence = 0)
        val third = unit(2).frame.copy(sequence = 2)
        val arrived = flowOf(first, third).forDecoder().toList()
        assertEquals(listOf(0L, 2L), arrived.map { it.sequence })
        val gate = LunaFrameAdmission()
        var losses = 0
        assertTrue(gate.admit(arrived.first(), { losses++ }) { true })
        assertFalse(gate.admit(arrived.last(), { losses++ }) { true })
        assertEquals(1, losses)
    }

    @Test fun missingReferenceHoldsDependentsUntilAnIrapIsAccepted() {
        val gate = LunaFrameAdmission()
        var losses = 0
        val decoded = mutableListOf<Long>()
        fun send(index: Long, type: Int = 1, accepted: Boolean = true) =
            gate.admit(unit(index, type), { losses++ }) { decoded += index; accepted }
        assertTrue(send(0))
        assertFalse(send(2))
        assertFalse(send(3, 32)) // VPS alone
        assertFalse(send(4, 19, accepted = false))
        assertFalse(send(5))
        assertTrue(send(6, 21))
        assertTrue(send(7))
        assertEquals(1, losses)
        assertEquals(listOf(0L, 3L, 4L, 6L, 7L), decoded)
        assertTrue(send(10, 19))
        assertEquals(2, losses)
    }

    @Test fun anInitialLossDoesNotPassDependentPicturesBundledWithParameterSets() {
        val gate = LunaFrameAdmission()
        val dependent = unit(9)
        val mixed = dependent.frame.copy(annexB = unit(8, 33).frame.annexB + dependent.frame.annexB)
        var losses = 0
        assertFalse(gate.admit(SequencedFrame(mixed, 9), { losses++ }) { error("broken reference") })
        assertEquals(1, losses)
        assertTrue(gate.admit(unit(10, 19), { losses++ }) { true })
    }

    private val picture = LunaPicture(7, 100, 110, 125, 130, true, 140)

    @Test fun onlyThisProbesInputAndDecodedPresentationCanEstablishVideo() {
        assertTrue(picture.fresh(7, 100, 150))
        assertFalse(picture.fresh(8, 100, 150))
        assertFalse(picture.fresh(7, 120, 150))
        assertFalse(picture.copy(acceptedAt = null).fresh(7, 100, 150))
        assertFalse(picture.copy(outputAt = 90).fresh(7, 100, 150))
        assertFalse(picture.copy(presentedAt = null).fresh(7, 100, 150))
        assertFalse(picture.fresh(7, 100, 3_000))
        assertTrue(picture.copy(outputExpected = false, outputAt = null).fresh(7, 100, 150))
    }

    @Test fun noFirstPictureAndFrozenDisplayBothRepairThenEscalate() {
        val watch = LunaPictureWatchdog()
        assertEquals(Action.NONE, watch.tick(0, 7, null, true, false))
        assertEquals(Action.REBUILD, watch.tick(3_000, 7, null, true, false))
        assertEquals(Action.NONE, watch.tick(4_000, 7, null, true, false))
        assertEquals(Action.RECOVER, watch.tick(10_000, 7, null, true, false))
        watch.reset()
        assertEquals(Action.NONE, watch.tick(150, 7, picture, true, false))
        fun frozen(at: Long) = picture.copy(accessUnitAt = at, acceptedAt = at, outputAt = at)
        assertEquals(Action.REBUILD, watch.tick(3_200, 7, frozen(3_200), true, false))
        assertEquals(Action.NONE, watch.tick(10_200, 7, frozen(10_200), true, true))
        assertEquals(Action.RECOVER, watch.tick(10_300, 7, frozen(10_300), true, false))
        assertEquals(Action.NONE, watch.tick(10_400, 8, picture, true, false))
        assertEquals(Action.NONE, watch.tick(30_000, 8, null, false, false))
        assertEquals(Action.NONE, watch.tick(60_000, 8, null, true, false))
    }
}
