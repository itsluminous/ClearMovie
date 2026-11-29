package com.itsluminous.clearmovie.data.media

import android.media.MediaCodec
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowMediaCodec
import java.util.concurrent.atomic.AtomicInteger

/**
 * A `MediaCodec` that stops making progress, as the CI emulator's codec
 * service did when its configs failed (tag run 46246812458): it hands out
 * [inputsBeforeStall] input buffers, then none, and never returns an output
 * buffer. Each dequeue waits its timeout, like the platform's.
 */
@Implements(MediaCodec::class)
class StalledMediaCodec : ShadowMediaCodec() {
    private var inputsHandedOut = 0

    @Implementation
    override fun __constructor__(
        name: String,
        nameIsType: Boolean,
        encoder: Boolean,
    ) {
        super.__constructor__(name, nameIsType, encoder)
        created.incrementAndGet()
    }

    @Suppress("ktlint:standard:function-naming") // the platform method it shadows
    @Implementation
    protected fun native_release() {
        released.incrementAndGet()
    }

    @Implementation
    override fun native_dequeueInputBuffer(timeoutUs: Long): Int {
        if (inputsHandedOut < inputsBeforeStall) {
            val index = super.native_dequeueInputBuffer(timeoutUs)
            if (index >= 0) inputsHandedOut++
            return index
        }
        waitFor(timeoutUs)
        return MediaCodec.INFO_TRY_AGAIN_LATER
    }

    @Implementation
    override fun native_dequeueOutputBuffer(
        info: MediaCodec.BufferInfo,
        timeoutUs: Long,
    ): Int {
        waitFor(timeoutUs)
        return MediaCodec.INFO_TRY_AGAIN_LATER
    }

    private fun waitFor(timeoutUs: Long) {
        if (timeoutUs > 0) Thread.sleep(timeoutUs / 1000, ((timeoutUs % 1000) * 1000).toInt())
    }

    companion object {
        /** 0: the codec never hands out an input buffer; more: it takes that many, then stalls. */
        @JvmStatic
        @Volatile
        var inputsBeforeStall = 0

        /** Codecs made and released since the last [reset], to show a stalled one is still released. */
        val created =
            AtomicInteger()
        val released =
            AtomicInteger()

        fun reset() {
            inputsBeforeStall = 0
            created.set(0)
            released.set(0)
        }
    }
}
