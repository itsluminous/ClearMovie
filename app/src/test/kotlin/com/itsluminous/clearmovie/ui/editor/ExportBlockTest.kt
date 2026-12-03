package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.media.MediaStatus
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.closingMessage
import com.itsluminous.clearmovie.ui.export.ExportBlock
import org.junit.Test

/** What the export sheet says stops an export (cm-music-access): music or a sound has no Replace, so its message differs. */
class ExportBlockTest {
    private val project = Fixtures.richProject()

    private fun block(vararg missing: String) =
        exportBlock(EditorUi(project = project, missing = missing.associate { ClipId(it) to MediaStatus.MISSING }))

    @Test
    fun `nothing missing blocks nothing`() {
        assertThat(block()).isNull()
    }

    @Test
    fun `only music or a sound missing says so, without Replace`() {
        assertThat(block("hello")).isEqualTo(ExportBlock.MISSING_SOUND)
    }

    @Test
    fun `a photo or video missing, with a sound or without, keeps the Replace message`() {
        assertThat(block("photo1")).isEqualTo(ExportBlock.MISSING_MEDIA)
        assertThat(block("photo1", "hello")).isEqualTo(ExportBlock.MISSING_MEDIA)
    }

    @Test
    fun `items that open again with full photo access say so instead of moved or deleted`() {
        val ui =
            EditorUi(
                project = project,
                missing = mapOf(ClipId("photo1") to MediaStatus.NO_ACCESS, ClipId("hello") to MediaStatus.MISSING),
                noAccess = NoAccessNote(1, openSettings = false),
            )
        assertThat(exportBlock(ui)).isEqualTo(ExportBlock.NO_ACCESS)
        // A broken preset file is still said first; nothing missing at all blocks nothing.
        assertThat(exportBlock(ui.copy(presetNeedsRepair = true))).isEqualTo(ExportBlock.PRESET_BROKEN)
        assertThat(exportBlock(ui.copy(missing = emptyMap(), noAccess = null))).isNull()
    }

    @Test
    fun `the closing message has Replace, so it keeps the Replace message`() {
        val closing = requireNotNull(project.closingMessage()).id
        assertThat(block(closing.value)).isEqualTo(ExportBlock.MISSING_MEDIA)
    }
}
