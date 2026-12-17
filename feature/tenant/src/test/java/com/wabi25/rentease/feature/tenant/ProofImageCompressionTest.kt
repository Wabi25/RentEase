package com.wabi25.rentease.feature.tenant

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProofImageCompressionTest {
    @Test
    fun pngIsResizedAndConvertedToJpegBelowTwoMiB() {
        val sourceBitmap = Bitmap.createBitmap(2400, 1800, Bitmap.Config.ARGB_8888)
        val sourceOutput = ByteArrayOutputStream()
        sourceBitmap.compress(Bitmap.CompressFormat.PNG, 100, sourceOutput)
        sourceBitmap.recycle()

        val result = compressProofImage(sourceOutput.toByteArray())
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(result, 0, result.size, bounds)

        assertEquals(1600, bounds.outWidth)
        assertEquals(1200, bounds.outHeight)
        assertTrue(result.size < 2 * 1024 * 1024)
        assertEquals(0xFF.toByte(), result[0])
        assertEquals(0xD8.toByte(), result[1])
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidImageIsRejected() {
        compressProofImage(byteArrayOf(1, 2, 3))
    }
}
