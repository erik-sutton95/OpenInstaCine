package com.opencapture.openinstacine.monitor.session

import android.os.SystemClock
import android.view.Surface
import com.opencapture.opencine.decoder.HevcDecoder
import com.opencapture.opencine.insta360.luna.LunaBackend
import com.opencapture.opencine.insta360.shell.CameraBackend
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * One serial executor owns every input, probe, surface change and reset. The main thread
 * retires a source immediately, even when the previous input is inside MediaCodec.
 */
internal class LunaDecoderOwner(
    private val backend: CameraBackend,
    private val decoder: HevcDecoder,
    private val admitPacket: () -> Boolean,
    private val received: (Long) -> Unit,
    private val enqueued: () -> Unit,
) {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private class Source(val generation: Long?, var prepared: Boolean = true) {
        val admission = LunaFrameAdmission()
        val picture = AtomicReference<LunaPicture?>()
    }
    private val source = AtomicReference<Source?>(Source(backend.frameConnectionGeneration))
    @Volatile private var closed = false

    private fun current(owner: Source) = !closed && source.get() === owner &&
        owner.generation == backend.frameConnectionGeneration

    fun start() {
        worker.launch {
            backend.frames.forDecoder().collect { unit ->
                val frame = unit.frame
                if (frame.connectionGeneration != backend.frameConnectionGeneration) return@collect
                var owner = source.get() ?: return@collect
                // The Multiview coordinator can replace its own connection outside this session.
                if (frame.connectionGeneration != owner.generation) {
                    val replacement = Source(frame.connectionGeneration)
                    if (!source.compareAndSet(owner, replacement)) return@collect
                    owner = replacement
                    decoder.prepareAfterForeground()
                }
                if (!owner.prepared || !admitPacket() || !current(owner)) return@collect
                val start = owner.picture.get()?.startedAt ?: decoder.beginPresentationProbe()
                if (!current(owner)) return@collect
                val now = SystemClock.elapsedRealtime()
                owner.picture.set(LunaPicture(owner.generation, start, now))
                received(frame.timestampMicros)
                val success = owner.admission.admit(unit, discontinuity = {
                    decoder.noteReferenceDiscontinuity()
                    requestKeyframe(owner)
                    owner.picture.set(LunaPicture(owner.generation, decoder.beginPresentationProbe(), now))
                }, decode = decoder::decode)
                if (success && current(owner)) enqueued()
                yield()
            }
        }
    }

    /** Codec output and render completion can advance even after the last input. These clocks
     * are volatile or presentation-only. None acquires the codec lock. */
    fun snapshot(): LunaPicture? {
        val owner = source.get() ?: return null
        val input = owner.picture.get() ?: return null
        val result = input.copy(
            acceptedAt = decoder.lastDecoderAcceptedAt, outputAt = decoder.lastDecoderOutputAt,
            outputExpected = decoder.decoderOutputExpected, presentedAt = decoder.lastPresentedAt,
        )
        return result.takeIf { current(owner) }
    }

    fun replace(keepSurface: Boolean) {
        val owner = Source(backend.frameConnectionGeneration, prepared = false)
        source.set(owner)
        worker.launch {
            if (!current(owner)) return@launch
            if (keepSurface) decoder.prepareAfterForeground() else decoder.reset()
            owner.picture.set(LunaPicture(owner.generation, decoder.beginPresentationProbe()))
            owner.prepared = true
        }
    }

    private fun requestKeyframe(owner: Source) {
        val generation = owner.generation ?: return
        if (current(owner)) (backend as? LunaBackend)?.requestKeyframe(generation)
    }

    fun repair() {
        val owner = source.get() ?: return
        worker.launch {
            if (current(owner) && snapshot()?.fresh(owner.generation, 0, SystemClock.elapsedRealtime()) != true) {
                decoder.rebuildPresentation()
                requestKeyframe(owner)
            }
        }
    }

    fun attach(surface: Surface?) { worker.launch { decoder.attachSurface(surface) } }
    fun detach(surface: Surface) { worker.launch { decoder.detachSurface(surface) } }

    fun retire() { source.set(null) }
    fun reset() {
        retire()
        worker.launch { decoder.reset() }
    }

    fun close() {
        closed = true
        retire()
        worker.launch {
            try { decoder.reset() } finally { worker.cancel() }
        }
    }
}
