package com.itsluminous.clearmovie.data.record

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.projection.MediaProjection
import androidx.core.content.ContextCompat
import kotlin.math.abs

/** A sound source that also says how loud the loudest sample it read was (0 to 32768), so a clip that heard nothing is told apart. */
interface CaptureSource : MicSource {
    val loudest: Int
}

/**
 * Sound other apps play, through Android's audio playback capture
 * (cm-record-other-app): only what [projection], the screen-share session the
 * user agreed to, allows. Android hands over only sound played as media,
 * games or of no stated kind, from apps that allow it; an assistant's speech
 * (the Gemini app's read-aloud), calls and notifications are never in it.
 * Opened only when the user taps Record during that session.
 *
 * [loudest] is the loudest sample read, so the caller can tell a recording
 * that heard nothing.
 */
class PlaybackCaptureMic(
    private val context: Context,
    private val projection: MediaProjection,
) : CaptureSource {
    override val sampleRate: Int = AudioRecordMic.SAMPLE_RATE
    private var record: AudioRecord? = null
    private val stamp = AudioTimestamp()

    /** Capture is never silenced by a call the way the microphone is: the sound simply stops. */
    override val silenced: Boolean = false

    @Volatile
    override var loudest: Int = 0
        private set

    override fun start(): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val r =
            try {
                val config =
                    AudioPlaybackCaptureConfiguration
                        .Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()
                AudioRecord
                    .Builder()
                    .setAudioFormat(
                        AudioFormat
                            .Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build(),
                    ).setBufferSizeInBytes(maxOf(min * 4, sampleRate))
                    .setAudioPlaybackCaptureConfig(config)
                    .build()
            } catch (e: IllegalArgumentException) {
                return false
            } catch (e: UnsupportedOperationException) {
                return false
            } catch (e: SecurityException) {
                return false
            } catch (e: IllegalStateException) {
                // The session ended a moment ago.
                return false
            }
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            return false
        }
        record = r
        try {
            r.startRecording()
        } catch (e: IllegalStateException) {
            release()
            return false
        }
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            release()
            return false
        }
        return true
    }

    override fun read(buffer: ShortArray): Int {
        val n = record?.read(buffer, 0, buffer.size) ?: return -1
        var peak = loudest
        for (i in 0 until n) {
            val v = abs(buffer[i].toInt())
            if (v > peak) peak = v
        }
        loudest = peak
        return n
    }

    override fun timestamp(): Pair<Long, Long>? {
        val r = record ?: return null
        return if (r.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
            stamp.framePosition to stamp.nanoTime
        } else {
            null
        }
    }

    override fun release() {
        record?.let {
            runCatching { it.stop() }
            it.release()
        }
        record = null
    }
}
