package com.itsluminous.clearmovie.record

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.itsluminous.clearmovie.ui.editor.RECORD_OPTION
import com.itsluminous.clearmovie.ui.editor.VOICE_PICK_CONTINUE_TAG
import com.itsluminous.clearmovie.ui.editor.insertOptionTag

/**
 * Taps Record voice in a voice row's open sheet and, where Settings' Change voice is on, Continue
 * in the voice sheet it opens first (cm-voice-pick-sheet), with the language and voice it starts
 * at; the recording (or the microphone question) follows as before.
 */
fun ComposeTestRule.tapRecordVoice(scroll: Boolean = true) {
    val record = onNodeWithTag(insertOptionTag(RECORD_OPTION))
    (if (scroll) record.performScrollTo() else record).performClick()
    waitForIdle()
    if (onAllNodes(hasTestTag(VOICE_PICK_CONTINUE_TAG)).fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithTag(VOICE_PICK_CONTINUE_TAG).performScrollTo().performClick()
    }
}
