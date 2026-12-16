package app.manyak.create.general.presentation.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GeneralImageCropperTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun transparentPngIsPreparedOnAWhiteBackground() {
        val source = File(context.cacheDir, "transparent-source.png")
        val transparent = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        transparent.eraseColor(Color.TRANSPARENT)
        source.outputStream().use { transparent.compress(Bitmap.CompressFormat.PNG, 100, it) }
        transparent.recycle()
        val prepared = runBlocking { GeneralImageCropper.prepare(context, Uri.fromFile(source)) }
        try {
            val decoded = checkNotNull(BitmapFactory.decodeFile(prepared))
            val pixel = decoded.getPixel(SIDE / 2, SIDE / 2)
            decoded.recycle()
            // JPEG 손실 압축으로 완전한 흰색이 아닐 수 있어 밝기만 본다.
            assertTrue(Color.red(pixel) > MIN_WHITE && Color.green(pixel) > MIN_WHITE && Color.blue(pixel) > MIN_WHITE)
        } finally {
            source.delete()
            File(prepared).delete()
        }
    }

    private companion object {
        const val SIDE = 32
        const val MIN_WHITE = 240
    }
}
