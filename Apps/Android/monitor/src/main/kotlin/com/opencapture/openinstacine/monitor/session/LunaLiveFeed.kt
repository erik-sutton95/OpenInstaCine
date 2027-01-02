package com.opencapture.openinstacine.monitor.session

import com.opencapture.opencine.insta360.shell.EncodedVideoFrame
import com.opencapture.opencine.media.Hevc
import com.opencapture.opencine.vocabulary.RecoveryPictureProof
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

internal data class SequencedFrame(val frame: EncodedVideoFrame, val sequence: Long)

/** Preserve the TCP receive sequence through both lossy buffers. Local replay supplies no
 * sequence, so stamp that source at the handoff to the decoder worker. */
internal fun Flow<EncodedVideoFrame>.forDecoder(): Flow<SequencedFrame> = flow {
    var generation: Long? = null
    var sequence = 0L
    collect { frame ->
        if (generation != frame.connectionGeneration) {
            generation = frame.connectionGeneration
            sequence = 0L
        }
        emit(SequencedFrame(frame, frame.sequence ?: sequence++))
    }
}.buffer(8, BufferOverflow.DROP_OLDEST).flowOn(Dispatchers.Unconfined)

/** One instance per decoder input source. An IRAP must actually enter the codec to end a hold. */
internal class LunaFrameAdmission {
    private var next = 0L
    private var awaitingIrap = false

    fun admit(unit: SequencedFrame, discontinuity: () -> Unit, decode: (ByteArray) -> Boolean): Boolean {
        if (unit.sequence != next) {
            awaitingIrap = true
            discontinuity()
        }
        next = unit.sequence + 1
        val bytes = unit.frame.annexB
        if (awaitingIrap) {
            val types = Hevc.nalHeaders(bytes).map(Hevc::nalType)
            if (types.none(Hevc::isIrap)) {
                // A separate parameter-set unit can configure the replacement decoder.
                // Never pass a dependent picture along with it or release the IRAP hold.
                if (types.none { it < Hevc.VPS } && types.any { it in Hevc.VPS..Hevc.PPS }) decode(bytes)
                return false
            }
        }
        return decode(bytes).also { accepted -> if (accepted) awaitingIrap = false }
    }
}

/** All timestamps are elapsed realtime milliseconds and belong to one presentation probe. */
internal data class LunaPicture(
    val generation: Long?,
    val startedAt: Long,
    val accessUnitAt: Long? = null,
    val acceptedAt: Long? = null,
    val outputAt: Long? = null,
    val outputExpected: Boolean = false,
    val presentedAt: Long? = null,
) {
    fun fresh(source: Long?, since: Long, now: Long): Boolean {
        if (source == null || source != generation) return false
        val minimum = maxOf(startedAt, since)
        fun current(time: Long?) = time != null && time >= minimum && now - time in 0 until 2_000
        return current(acceptedAt) && (!outputExpected || current(outputAt)) &&
            RecoveryPictureProof.isFresh(minimum, now, presentedAt, accessUnitAt)
    }
}

internal enum class LunaVideoState { CONTROL_READY, STARTING_VIDEO, PICTURE_READY }

/** Tracks presentation independently of packet flow. Hidden time never spends the deadline. */
internal class LunaPictureWatchdog {
    private var generation: Long? = null
    private var waitingSince: Long? = null
    private var repaired = false
    enum class Action { NONE, REBUILD, RECOVER }

    fun reset() {
        generation = null
        waitingSince = null
        repaired = false
    }

    fun tick(now: Long, source: Long?, picture: LunaPicture?, expected: Boolean, protectingTake: Boolean): Action {
        if (!expected || source == null || source != generation) {
            reset()
            if (!expected || source == null) return Action.NONE
            generation = source
        }
        if (picture?.fresh(source, 0, now) == true) {
            waitingSince = picture.presentedAt
            repaired = false
            return Action.NONE
        }
        val started = waitingSince ?: now.also { waitingSince = it }
        // The transport watchdog owns packet loss during a recording. A display-only fault
        // may rebuild a local decoder but must never interrupt the camera's take.
        if (now - started >= 10_000 && !protectingTake) return Action.RECOVER
        if (now - started >= 3_000 && !repaired) {
            repaired = true
            return Action.REBUILD
        }
        return Action.NONE
    }
}
