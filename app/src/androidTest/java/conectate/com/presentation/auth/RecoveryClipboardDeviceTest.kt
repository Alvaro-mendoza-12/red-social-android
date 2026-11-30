package conectate.com.presentation.auth

import android.content.ClipData
import android.content.ClipDescription
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import conectate.com.presentation.common.recoveryClipboardText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecoveryClipboardDeviceTest {
    @Test
    fun recoveryClipRetainsTextAndItsSensitiveFlagWhenMarshalled() {
        val label = "Código de prueba"
        val text = "Código ficticio\n000000"
        val clip = recoveryClipboardText(label, text)
        val parcel = Parcel.obtain()
        try {
            clip.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val restored = ClipData.CREATOR.createFromParcel(parcel)
            assertEquals(label, restored.description.label.toString())
            assertEquals(text, restored.getItemAt(0).text.toString())
            assertTrue(restored.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN))
            assertTrue(restored.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
        } finally {
            parcel.recycle()
        }
    }
}
