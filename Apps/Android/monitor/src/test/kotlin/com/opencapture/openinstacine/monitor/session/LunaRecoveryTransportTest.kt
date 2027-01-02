package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.insta360.luna.LunaConnectPort
import com.opencapture.opencine.insta360.luna.LunaRoute
import com.opencapture.opencine.insta360.luna.LunaStationNetwork
import com.opencapture.opencine.insta360.shell.CameraBackend
import java.lang.reflect.Proxy
import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LunaRecoveryTransportTest {
    @Test fun everyRetryKeepsCameraNetworkAndItsOwnCancellationHandle() {
        val calls = mutableListOf<List<Any?>>()
        val jobs = mutableListOf<Job>()
        val backend = Proxy.newProxyInstance(javaClass.classLoader,
            arrayOf(CameraBackend::class.java, LunaConnectPort::class.java)) { _, method, args ->
            when (method.name) {
                "connect" -> {
                    calls += args.toList()
                    jobs += Job()
                    Unit
                }
                "getAttempt" -> jobs.last()
                "getFrameConnectionGeneration" -> jobs.size.toLong()
                else -> error(method.name)
            }
        } as CameraBackend
        for (route in listOf(
            LunaRoute.CameraWiFi(restoreAccessPoint = true),
            LunaRoute.Station(LunaStationNetwork("studio", "examplepass", false)),
            LunaRoute.Station(LunaStationNetwork("phone", "examplepass", true)),
        )) {
            val target = LunaRecoveryTarget("LUNA-A", route)
            val first = target.dial(backend)
            val second = target.dial(backend)
            assertEquals(first.generation!! + 1, second.generation)
            for (call in calls.takeLast(2)) {
                assertEquals(2, call.size)
                assertEquals("LUNA-A", call[0])
                assertSame(route, call[1])
            }
            first.retire()
            first.retire()
            assertFalse(first.active)
            assertTrue(jobs[jobs.lastIndex - 1].isCancelled)
            assertTrue(second.active)
            second.retire()
            assertTrue(jobs.last().isCancelled)
        }
    }
}
