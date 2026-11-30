package com.itsluminous.clearmovie.ui.editor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.voice.GeminiSpeech
import com.itsluminous.clearmovie.data.voice.VoiceFailure
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.util.TimeZone

/** A used-up Gemini day says when it resets, today or tomorrow in the phone's own time (cm-gemini-rate-limit). */
@RunWith(RobolectricTestRunner::class)
class VoiceTroubleTextTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val zone: TimeZone = TimeZone.getDefault()

    @After
    fun tearDown() = TimeZone.setDefault(zone)

    private fun said(
        now: String,
        tz: String,
    ): String {
        TimeZone.setDefault(TimeZone.getTimeZone(tz))
        val nowMs = Instant.parse(now).toEpochMilli()
        return VoiceTrouble(null, false, VoiceFailure.Reason.GEMINI_QUOTA, GeminiSpeech.dailyResetMs(nowMs)).text(context, nowMs)
    }

    private fun today(time: String) = context.getString(R.string.voice_gemini_quota_today, time)

    private fun tomorrow(time: String) = context.getString(R.string.voice_gemini_quota_tomorrow, time)

    @Test
    fun `in India, before half past one it resets today, after it tomorrow`() {
        // Pacific midnight is 13:30 in India in winter (PST).
        assertThat(said("2026-12-01T03:00:00Z", "Asia/Kolkata")).isEqualTo(today("1:30 PM"))
        assertThat(said("2026-11-30T17:40:00Z", "Asia/Kolkata")).isEqualTo(tomorrow("1:30 PM"))
        // 12:30 in summer (PDT).
        assertThat(said("2026-07-01T03:00:00Z", "Asia/Kolkata")).isEqualTo(today("12:30 PM"))
    }

    @Test
    fun `in California it always resets at midnight tomorrow`() {
        assertThat(said("2026-12-01T03:00:00Z", "America/Los_Angeles")).isEqualTo(tomorrow("12:00 AM"))
        assertThat(said("2026-07-01T20:00:00Z", "America/Los_Angeles")).isEqualTo(tomorrow("12:00 AM"))
    }

    @Test
    fun `any other failure has its plain message`() {
        val busy = VoiceTrouble(null, false, VoiceFailure.Reason.GEMINI_BUSY)
        assertThat(busy.text(context, 0)).isEqualTo(context.getString(R.string.voice_gemini_busy))
    }
}
