package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.core.CameraCommand
import com.opencapture.opencine.core.CameraSession
import com.opencapture.opencine.core.CameraSessionID
import com.opencapture.opencine.core.CameraSnapshot
import com.opencapture.opencine.core.CommandReceipt
import com.opencapture.opencine.core.ConnectionState
import com.opencapture.opencine.core.ControlAuthority
import com.opencapture.opencine.core.OperationID
import com.opencapture.opencine.core.SessionCloseReason
import com.opencapture.opencine.insta360.shell.CameraBackend
import com.opencapture.opencine.insta360.shell.CameraControls
import com.opencapture.opencine.insta360.shell.CameraIdentity
import com.opencapture.opencine.insta360.shell.ConnectionPhase
import com.opencapture.opencine.insta360.shell.CoreSessionSource
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class LunaManualStickTest {
    private class Core : CameraSession {
        override val id = CameraSessionID()
        override val snapshots = MutableStateFlow(CameraSnapshot(id,
            connection = ConnectionState.Ready, authority = ControlAuthority.Owner))
        override suspend fun submit(command: CameraCommand): CommandReceipt = error("Unexpected command")
        override suspend fun outcome(operation: OperationID): CommandReceipt? = null
        override fun receipt(operation: OperationID): CommandReceipt? = null
        override suspend fun close(reason: SessionCloseReason) = Unit
        override fun closeNow(reason: SessionCloseReason) = Unit
    }

    private class Camera(scope: CoroutineScope, sessionBacked: Boolean = false) {
        var generation = 1L
        var core = Core()
        var bound = true
        var active = true
        val sent = mutableListOf<Pair<Long, Double>>()
        val phase = MutableStateFlow(ConnectionPhase.LIVE)
        val connected = MutableStateFlow(CameraIdentity("a", "Luna", "Luna"))
        private val interfaces = buildList {
            add(CameraBackend::class.java)
            add(CameraControls::class.java)
            if (sessionBacked) add(CoreSessionSource::class.java)
        }
        private val backend = Proxy.newProxyInstance(javaClass.classLoader, interfaces.toTypedArray()) { _, method, args ->
            when (method.name) {
                "getPhase" -> phase
                "getConnected" -> connected
                "getFrameConnectionGeneration" -> generation
                "gimbalStick" -> {
                    sent += generation to args[0] as Double
                    true
                }
                else -> error("Unexpected call: $method")
            }
        } as CameraBackend
        val stick = LunaManualStick(scope, backend, { core.takeIf { bound } }, { active })
    }

    @Test fun inactiveEndsTheStreamOnceAndResumeNeedsNewInput() = runTest {
        val camera = Camera(backgroundScope)
        camera.stick.hold(0.5, 0.0)
        advanceTimeBy(120)
        assertEquals(List(3) { 1L to 0.5 }, camera.sent)
        camera.active = false
        camera.stick.revalidate()
        camera.stick.hold(1.0, 0.0)
        assertFalse(camera.stick.isHeld)
        camera.active = true
        advanceTimeBy(300)
        camera.stick.end()
        assertEquals(List(3) { 1L to 0.5 } + (1L to 0.0), camera.sent)
        camera.stick.hold(-0.5, 0.0)
        advanceTimeBy(10)
        assertEquals(1L to -0.5, camera.sent.last())
    }

    @Test fun lossOfLiveRetiresInputBeforeSameCameraReentry() = runTest {
        for (phase in listOf(ConnectionPhase.FAILED, ConnectionPhase.IDLE, ConnectionPhase.CONNECTING_GATT)) {
            val camera = Camera(backgroundScope)
            camera.stick.hold(0.5, 0.0)
            advanceTimeBy(20)
            camera.phase.value = phase
            camera.stick.revalidate()
            camera.stick.hold(1.0, 0.0)
            camera.phase.value = ConnectionPhase.LIVE
            camera.generation++
            advanceTimeBy(200)
            assertFalse(camera.stick.isHeld)
            assertEquals(listOf(1L to 0.5), camera.sent)
        }
    }

    @Test fun aReplacedSourceReceivesNeitherTheQueuedMoveNorTheRelease() = runTest {
        for (replace in listOf<Camera.() -> Unit>(
            { generation++ },
            { connected.value = connected.value.copy(id = "b") },
            { core = Core() },
            { bound = false },
            { core.snapshots.value = core.snapshots.value.copy(epoch = core.snapshots.value.epoch.next()) },
        )) {
            val camera = Camera(backgroundScope)
            camera.stick.hold(1.0, 0.0)
            camera.replace()
            advanceTimeBy(100)
            assertFalse(camera.stick.isHeld)
            camera.stick.end()
            advanceTimeBy(100)
            assertTrue(camera.sent.isEmpty())
        }
    }

    @Test fun liveNativeBackendCannotDriveThroughReusableControlsWhileUnbound() = runTest {
        val camera = Camera(backgroundScope, sessionBacked = true)
        camera.bound = false
        camera.stick.hold(1.0, 0.0)
        advanceTimeBy(100)
        assertFalse(camera.stick.isHeld)
        assertTrue(camera.sent.isEmpty())
    }

    @Test fun releaseEntersTheOldConnectionBeforeImmediateReplacement() = runTest {
        val camera = Camera(backgroundScope)
        camera.stick.hold(0.5, 0.0)
        advanceTimeBy(20)
        camera.stick.end()
        camera.generation++
        camera.stick.hold(-0.75, 0.0)
        advanceTimeBy(100)
        assertEquals(listOf(1L to 0.5, 1L to 0.0, 2L to -0.75, 2L to -0.75), camera.sent)
    }

    @Test fun authorityLossRevokesTheHoldEvenIfOwnershipReturnsBeforeTheNextTick() = runTest {
        val camera = Camera(backgroundScope)
        camera.stick.hold(0.75, 0.0)
        advanceTimeBy(10)
        val snapshots = camera.core.snapshots
        val owner = snapshots.value
        snapshots.value = owner.copy(authority = ControlAuthority.ReadOnly)
        camera.stick.revalidate()
        camera.stick.hold(1.0, 0.0)
        snapshots.value = owner
        advanceTimeBy(500)
        assertEquals(listOf(1L to 0.75), camera.sent)
        assertFalse(camera.stick.isHeld)
    }
}
