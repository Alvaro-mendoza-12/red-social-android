package conectate.com.presentation.common

import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle

internal fun recoveryClipboardText(label: String, text: String): ClipData =
    ClipData.newPlainText(label, text).apply {
        description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
