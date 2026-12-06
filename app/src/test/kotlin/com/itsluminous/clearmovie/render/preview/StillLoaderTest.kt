package com.itsluminous.clearmovie.render.preview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.render.media3.MediaResolver
import com.itsluminous.clearmovie.render.plan.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * A picture decoded for a caller that was cancelled meanwhile (cm-trim-thumb-delay): the timeline's strips,
 * which start over each time a trim moves an item, keep it for the next request; the preview does not, so a
 * quick scrub never pushes the picture on screen out of its few.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StillLoaderTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun photo(): File {
        val file = File(context.cacheDir, "still-loader-test.png")
        val bitmap = Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    /** How often the file is opened for a request its caller cancelled mid-decode, then the same request again. */
    private fun opensForCancelledThenAgain(keepCancelled: Boolean): Int =
        runBlocking {
            val file = photo()
            val opens = AtomicInteger()
            val cancelled = CountDownLatch(1)
            // The first open waits until its caller has been cancelled, as a slow decode outlives a trim's next frame.
            val resolver =
                MediaResolver {
                    if (opens.incrementAndGet() == 1) cancelled.await()
                    Uri.fromFile(file)
                }
            val loader = StillLoader(context, dispatcher = Dispatchers.IO, keepCancelled = keepCancelled)
            val source = Source.Photo(Fixtures.media("p"))
            val first = launch(Dispatchers.Default) { loader.load(source, resolver) }
            while (opens.get() == 0) delay(5)
            first.cancel()
            cancelled.countDown()
            // The decode the cancelled caller started still runs to its end before the job completes.
            first.join()
            assertThat(loader.load(source, resolver)).isNotNull()
            opens.get()
        }

    @Test
    fun `the strips keep a picture whose caller was cancelled`() {
        assertThat(opensForCancelledThenAgain(keepCancelled = true)).isEqualTo(1)
    }

    @Test
    fun `the preview decodes it again rather than keep it`() {
        assertThat(opensForCancelledThenAgain(keepCancelled = false)).isEqualTo(2)
    }
}
