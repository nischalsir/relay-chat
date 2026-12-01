package com.talkora.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = context.getSharedPreferences("secure", Context.MODE_PRIVATE)

    @After
    fun clean() = runBlocking { KeystoreSecureStore(context).clear() }

    @Test
    fun valuesSurviveAndAreEncrypted() = runBlocking {
        KeystoreSecureStore(context).put("session", "top secret ✓")
        assertEquals("top secret ✓", KeystoreSecureStore(context).get("session"))
        assertFalse(prefs.all.values.any { "secret" in it.toString() })
        KeystoreSecureStore(context).clear()
        assertNull(KeystoreSecureStore(context).get("session"))
    }

    @Test
    fun tamperedOrMovedValuesAreForgotten() = runBlocking {
        val store = KeystoreSecureStore(context)
        store.put("a", "value")
        prefs.edit().putString("b", prefs.getString("a", null)).putString("c", "not base64 !").putString("d", "AAAA").commit()
        assertNull(store.get("b"))
        assertNull(store.get("c"))
        assertNull(store.get("d"))
        assertEquals("value", store.get("a"))
    }

    @Test
    fun aLostKeyMeansSigningInAgainNotACrash() = runBlocking {
        val store = KeystoreSecureStore(context)
        store.put("a", "value")
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("talkora.secure")
        assertNull(store.get("a"))
        store.put("a", "again")
        assertEquals("again", store.get("a"))
    }

    @Test
    fun photosBecomeSmallUprightSquaresWithoutMetadata() = runBlocking {
        val file = File(context.cacheDir, "photo.jpg")
        val source = Bitmap.createBitmap(3000, 2000, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.RED)
        // Left half of the centre square is blue; a 90 degree turn moves it to the top.
        for (x in 500 until 1500) for (y in 0 until 2000 step 1) source.setPixel(x, y, Color.BLUE)
        file.outputStream().use { source.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "27/1,0/1,0/1")
            saveAttributes()
        }
        val bytes = (BitmapPhotoEncoder(context).encode(Uri.fromFile(file)) as AppResult.Success).value
        val out = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(512, out.width)
        assertEquals(512, out.height)
        assertTrue(Color.blue(out.getPixel(256, 60)) > 200)
        assertTrue(Color.red(out.getPixel(256, 450)) > 200)
        assertEquals("WEBP", String(bytes, 8, 4))
        assertFalse("EXIF" in String(bytes, Charsets.ISO_8859_1))
    }

    @Test
    fun smallPhotosAreNotEnlargedAndBadFilesAreRejected() = runBlocking {
        val small = File(context.cacheDir, "small.png")
        small.outputStream().use { Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val bytes = (BitmapPhotoEncoder(context).encode(Uri.fromFile(small)) as AppResult.Success).value
        assertEquals(30, BitmapFactory.decodeByteArray(bytes, 0, bytes.size).width)

        val bad = File(context.cacheDir, "bad.jpg").apply { writeText("not an image") }
        val result = BitmapPhotoEncoder(context).encode(Uri.fromFile(bad))
        assertTrue((result as AppResult.Failure).error is AppError.UnsupportedType)
        assertEquals(fail(AppError.NotFound), BitmapPhotoEncoder(context).encode(Uri.fromFile(File("/nope.jpg"))))
    }
}
