package com.itsluminous.clearmovie.domain.record

/**
 * One recording with its pauses (cm-record-pauses), from Record voice to
 * Stop, on the picture's clock: which voice items it makes, where each
 * starts on the video, and where the sound of each is cut. Pure Kotlin, so
 * the splits and the offsets are tested on the JVM; the editor's recording
 * controller does what it says with the microphone and the preview.
 *
 * - Pause voice: the microphone stops and the video plays on. The item
 *   being recorded ends then, and Resume voice starts a new one where the
 *   picture is at that moment, so the gap between them is no item at all.
 * - Pause both: the microphone and the video stop. The item is held: its
 *   sound is cut at the tap ([pauseBoth]), and Resume carries the same item
 *   on from where the picture was held when it moves again, so it plays as
 *   one item with no gap. Cut at the tap, nothing said before it is lost; the
 *   editor holds the picture where the voice is ([voiceAtUs]; moving a
 *   preview that fell behind), so what follows lines up. Held anywhere else,
 *   the difference is counted in [behindUs]. Paused while the voice was paused,
 *   Resume plays the video on with the voice still paused, as it was: the
 *   microphone stays off until Resume voice.
 *
 * The take starts at [startUs] of the video, recording, and waiting for the
 * picture to be seen moving ([moved]).
 */
class RecordingTake(
    val startUs: Long,
) {
    enum class Mode {
        /** The microphone records while the video plays. */
        VOICE,

        /** Pause voice: the video plays, the microphone is off. */
        VIDEO_ONLY,

        /** Pause both: the video and the microphone are stopped. */
        PAUSED,
    }

    /** What the sound of the item being recorded does when the picture is seen moving. */
    enum class Sound {
        /** A new item: its file starts with the sound captured then. */
        BEGINS,

        /** The item held by Pause both: its file goes on with the sound captured then. */
        CONTINUES,
    }

    var mode: Mode = Mode.VOICE
        private set

    /** The picture's steady playback since it was seen to start; null until then, and while paused. */
    var run: RecordingSync.Run? = null
        private set

    /** Where on the video the next run starts: the take's start, then wherever Pause both held the picture. */
    var runFromUs: Long = startUs
        private set

    /** Where on the video each item starts, in the order they were made (the first is the take's start). */
    val itemStartsUs: List<Long> get() = starts

    private val starts = mutableListOf(startUs)

    /**
     * How far the voice was ahead of the held picture at each Pause both, added up: the held item
     * keeps what was said in that time, so what follows plays that much later than its picture, as
     * after any hold-up. The next run counts it as already behind ([RecordingSync.leftTheRecording]
     * then ends the recording past the usual limit). Held where the voice is, nothing is added.
     */
    var behindUs: Long = 0
        private set

    /** Where on the video the item Pause voice ended ends: the next item starts after it. */
    private var voiceEndUs: Long = Long.MIN_VALUE

    /** Whether the item that Pause both held goes on at Resume (it was recording when paused). */
    private var held = false

    /** Whether the voice is being recorded now, so the item's sound is waiting for the picture or running. */
    private var itemOpen = true

    /** Pause voice, Pause both and Resume voice wait until the picture has been seen moving. */
    val canPause: Boolean get() = run != null && mode != Mode.PAUSED

    /**
     * The picture was seen to start moving from [runFromUs] at [startNs]. Returns what the item
     * being recorded does then, or null when the voice is paused (no item is being recorded; the
     * run still counts, so Resume voice can find where the picture is).
     */
    fun moved(startNs: Long): Sound? {
        if (run != null || mode == Mode.PAUSED) return null
        run = RecordingSync.Run(startNs, runFromUs)
        if (mode != Mode.VOICE || !itemOpen) return null
        return if (held) {
            held = false
            Sound.CONTINUES
        } else {
            Sound.BEGINS
        }
    }

    /**
     * Pause voice at [nowNs]: the item being recorded ends then, at [itemEndUs] on the video (where
     * its voice reaches, [voiceAtUs]; by default where steady playback is). False when it cannot
     * pause now.
     */
    fun pauseVoice(
        nowNs: Long,
        itemEndUs: Long? = null,
    ): Boolean {
        val r = run ?: return false
        if (mode != Mode.VOICE || nowNs < r.startNs) return false
        mode = Mode.VIDEO_ONLY
        itemOpen = false
        voiceEndUs = itemEndUs ?: r.positionUs(nowNs)
        return true
    }

    /**
     * Resume voice: the microphone is capturing from [nowNs]. A new item starts where the picture
     * is then: [pictureUs] when the preview was read at that moment (so a hold-up while the voice
     * was off counts), else where steady playback would be; never before the item Pause voice
     * ended ends ([TAIL_US] after it, its last frames), so the two never overlap. Returns that
     * place on the video, or null when the voice is not paused.
     */
    fun resumeVoice(
        nowNs: Long,
        pictureUs: Long? = null,
    ): Long? {
        val r = run ?: return null
        if (mode != Mode.VIDEO_ONLY) return null
        val floor = if (voiceEndUs == Long.MIN_VALUE) r.startUs else maxOf(r.startUs, voiceEndUs + TAIL_US)
        val at = (pictureUs ?: r.positionUs(nowNs)).coerceAtLeast(floor)
        starts += at
        mode = Mode.VOICE
        itemOpen = true
        return at
    }

    /**
     * Pause both at [nowNs], with the picture held at [heldUs] and the voice of the item being
     * recorded reaching [voiceUs] ([voiceAtUs]; null: where steady playback is). Returns the moment
     * the item is cut (the tap, never before the run started), or null when the voice was already
     * paused. Null too when it cannot pause now ([canPause]).
     */
    fun pauseBoth(
        heldUs: Long,
        nowNs: Long,
        voiceUs: Long? = null,
    ): Long? {
        val r = run ?: return null
        if (mode == Mode.PAUSED) return null
        val recording = mode == Mode.VOICE
        mode = Mode.PAUSED
        run = null
        runFromUs = heldUs.coerceAtLeast(r.startUs)
        // Only a held item carries the voice on ahead of its picture; with the voice paused nothing does.
        if (recording) behindUs += ((voiceUs ?: r.positionUs(nowNs)) - runFromUs).coerceAtLeast(0)
        // A new run: where the last item ended no longer bounds the next one (it starts at the run).
        voiceEndUs = Long.MIN_VALUE
        held = recording
        itemOpen = recording
        return if (recording) nowNs.coerceAtLeast(r.startNs) else null
    }

    /**
     * Resume after Pause both: what ran before it runs again from where the picture was held.
     * True when the voice was recording, so the held item carries on; false when the voice had
     * been paused first, so the video plays on with the voice still paused (the user's choice is
     * kept: the microphone stays off). Null when it was not paused.
     */
    fun resume(): Boolean? {
        if (mode != Mode.PAUSED) return null
        val continues = held
        mode = if (continues) Mode.VOICE else Mode.VIDEO_ONLY
        return continues
    }

    companion object {
        /** An item's file goes on a little after Pause voice (the encoder's priming, 46 ms): the next one starts after it. */
        const val TAIL_US = 50_000L

        /**
         * Where on the video the voice of an item reaches at [nowNs]: the item starts at [itemStartUs],
         * holds [voicedNs] of voice from before (the parts before each Pause both), and has been
         * recording since [sinceNs] (null: it is not now). A voice goes where it was said in time, so
         * this is where its file is, whatever the preview did meanwhile.
         */
        fun voiceAtUs(
            itemStartUs: Long,
            voicedNs: Long,
            sinceNs: Long?,
            nowNs: Long,
        ): Long = itemStartUs + (voicedNs + (sinceNs?.let { (nowNs - it).coerceAtLeast(0) } ?: 0)) / 1000
    }
}
