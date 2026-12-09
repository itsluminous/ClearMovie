package com.itsluminous.clearmovie.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Anim
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.AnimSlot
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.addCaptionFor
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rename
import com.itsluminous.clearmovie.domain.model.setAnimation
import com.itsluminous.clearmovie.domain.model.setShape
import com.itsluminous.clearmovie.export.ExportHarness
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Sets up a video for looking at the new animations by hand (cm-more-animations: screen recordings of the
 * picker, whose tiles move only outside a Compose test): three photos, the first long enough for a Repeat
 * round, the second with a Punch in caption, left open so the app reopens it in the editor at its next
 * launch. Runs only when asked (`-e moreanimsetup true`), so CI skips it. It deletes this app's videos and
 * drafts first: an emulator only.
 */
@RunWith(AndroidJUnit4::class)
class MoreAnimationsDemoSetup {
    @Test
    fun setUpTheDemoVideo() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("moreanimsetup") == "true")
        val h = ExportHarness()
        h.setUp()
        h.cleanUp()
        val photos = listOf(h.photo(11_000), h.photo(4_000, "fixtures/photo_blue.png"), h.photo(4_000))
        runBlocking {
            val p =
                ProjectFactory
                    .blank(ProjectId(RandomIds.next()))
                    .addToMain(photos)
                    .setShape(CanvasShape.LANDSCAPE)
                    .rename("Animations")
                    .addCaptionFor(photos[1].id, "Breaking news")
            val caption =
                p.tracks
                    .flatMap { it.clips }
                    .first { it is com.itsluminous.clearmovie.domain.model.TextClip }
                    .id
            val ready = p.setAnimation(caption, AnimSlot.START, Anim(AnimKind.PUNCH_IN))
            assertThat(h.app.projectRepository.createDraft(ready, inEditor = true)).isTrue()
        }
    }
}
