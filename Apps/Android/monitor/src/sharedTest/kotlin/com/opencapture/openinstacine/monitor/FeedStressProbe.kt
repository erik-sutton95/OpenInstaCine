package com.opencapture.openinstacine.monitor

import com.opencapture.opencine.appkit.MonitorControlModel
import com.opencapture.opencine.core.CameraCommandIntent
import com.opencapture.opencine.core.CommandStage
import com.opencapture.opencine.core.ObservationValidity
import com.opencapture.opencine.core.RecordingState
import com.opencapture.opencine.core.SettingKey
import com.opencapture.opencine.core.SettingValue
import com.opencapture.opencine.core.testing.FeedStressFault
import com.opencapture.opencine.insta360.shell.EncodedVideoFrame
import com.opencapture.opencine.media.LivePipelineCadence
import com.opencapture.opencine.media.LivePipelineCadence.Stage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter

/** The test thread arms the fixture while the session collects on a decoder worker. */
internal class FeedStressLoss(seed: Long, nowMs: () -> Long) {
    private val fault = FeedStressFault(seed, nowMs)
    val dropped get() = fault.dropped

    @Synchronized fun arm(profile: String) = fault.arm(profile)
    @Synchronized fun disarm() = fault.disarm()

    fun filter(frames: Flow<EncodedVideoFrame>, generation: () -> Long): Flow<EncodedVideoFrame> =
        frames.filter { frame ->
            // A retired connection's queued frames cannot prove fault overlap.
            synchronized(this) { frame.connectionGeneration == generation() && fault.admit() }
        }
}

// Surface-only decoders can present a picture without ever reporting an output callback.
internal fun LivePipelineCadence.Snapshot.advancedSince(
    previous: LivePipelineCadence.Snapshot, outputExpected: Boolean,
): Boolean {
    fun advanced(stage: Stage) = counts.getValue(stage) > previous.counts.getValue(stage)
    return timeNs > previous.timeNs && advanced(Stage.SUBMIT) && advanced(Stage.PRESENT) &&
        (!outputExpected || advanced(Stage.OUTPUT))
}

/** Main-thread only. Allow one ISO operation at a time so every offer needs its own confirmation. */
internal class FeedStressIso(private val control: MonitorControlModel) : AutoCloseable {
    private val previous = control.onWriteFinished
    private val label = "Feed stress ISO"
    private var expected: CameraCommandIntent.Set? = null
    var offered = 0
        private set
    var confirmed = 0
        private set
    var failed = 0
        private set
    val settled get() = failed == 0 && confirmed == offered && SettingKey.ISO !in control.state.value.pending

    init {
        control.onWriteFinished = { name, receipt ->
            previous(name, receipt)
            if (name == label && receipt.intent == expected && receipt.session == control.state.value.session?.id) {
                expected = null
                if (receipt.stage == CommandStage.Confirmed) confirmed++ else failed++
            }
        }
    }

    fun offer() {
        val state = control.state.value
        val snapshot = checkNotNull(state.snapshot)
        check(snapshot.recording.value == RecordingState.IDLE && snapshot.recording.validity == ObservationValidity.Valid) {
            "Camera must report standby"
        }
        if (!settled) return
        val reported = snapshot.value(SettingKey.ISO)
        val iso = reported.value
        check(reported.validity == ObservationValidity.Valid && iso is SettingValue.Iso) { "Current ISO unavailable" }
        expected = CameraCommandIntent.Set(iso)
        offered++
        control.set(iso, label)
    }

    override fun close() { control.onWriteFinished = previous }
}
