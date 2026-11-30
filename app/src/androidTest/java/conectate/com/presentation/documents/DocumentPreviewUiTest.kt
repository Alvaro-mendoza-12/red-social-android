package conectate.com.presentation.documents

import android.net.Uri
import android.view.View
import android.webkit.WebView
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import conectate.com.presentation.components.DocumentSharePreviewDialog
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.hamcrest.Matcher
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentPreviewUiTest {
    @get:Rule val compose = createComposeRule()

    private fun writeWord(file: File) {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
                <w:p><w:r><w:t>Texto original</w:t></w:r></w:p></w:body></w:document>""".trimIndent().toByteArray())
            zip.closeEntry()
        }
    }

    private fun documentWebView(): WebView {
        lateinit var web: WebView
        onView(isAssignableFrom(WebView::class.java)).perform(object : ViewAction {
            override fun getConstraints(): Matcher<View> = isAssignableFrom(WebView::class.java)
            override fun getDescription() = "Ubicar el contenido del documento"
            override fun perform(controller: UiController, view: View) { web = view as WebView }
        })
        compose.waitUntil(15_000) { compose.runOnIdle { web.progress == 100 && web.contentHeight > 0 } }
        return web
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun documentRemainsOpenAfterAndroidTerminatesItsContentRenderer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = File.createTempFile("word-renderizador-", ".docx", context.cacheDir)
        try {
            writeWord(original)
            val sourceBytes = original.readBytes()
            compose.setContent {
                MaterialTheme { InternalDocumentDialog(Uri.fromFile(original), onDismiss = {}) }
            }
            compose.waitUntil(15_000) { compose.onAllNodesWithText("Contenido").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Contenido").performClick()
            val first = documentWebView()
            compose.runOnIdle { assertTrue(first.webViewRenderProcess?.terminate() == true) }

            val retry = "Volver a abrir contenido"
            compose.waitUntil(15_000) { compose.onAllNodesWithText(retry).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Diseño").assertIsDisplayed()
            compose.onNodeWithText(retry).assertIsDisplayed().performClick()
            assertNotSame(first, documentWebView())
            compose.onNodeWithText("Editar Word como copia").assertIsDisplayed()
            assertArrayEquals(sourceBytes, original.readBytes())
        } finally {
            original.delete()
        }
    }

    @Test fun wordEditorSendsStyledDocxCopyAndKeepsSourceUnchanged() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = File.createTempFile("word-vista-previa-", ".docx", context.cacheDir)
        val sent = AtomicReference<Uri?>()
        try {
            writeWord(original)
            val sourceBytes = original.readBytes()
            compose.setContent {
                MaterialTheme {
                    DocumentSharePreviewDialog(Uri.fromFile(original), onDismiss = {}, onConfirmDocument = sent::set)
                }
            }
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("Editar Word como copia").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Editar Word como copia").assertIsDisplayed()
            compose.onAllNodes(isToggleable()).assertCountEquals(1).onFirst().performClick()
            compose.onNodeWithText("Párrafo 1").assertIsDisplayed()
            compose.onNodeWithText("Negrita").assertIsNotSelected()
            compose.onNodeWithText("Negrita").performClick()
            compose.onNodeWithText("Negrita").assertIsSelected()
            compose.onAllNodes(hasSetTextAction()).assertCountEquals(1).onFirst().performTextReplacement("Texto guardado")
            compose.onNodeWithText("Negrita").assertIsSelected()
            compose.onNodeWithText("Enviar copia DOCX").performClick()
            compose.waitUntil(15_000) { sent.get() != null }

            val copy = File(requireNotNull(sent.get()?.path))
            assertNotEquals(original.absolutePath, copy.absolutePath)
            val edited = copy.inputStream().use { DocumentContentParser.parseOffice(it) }
            assertEquals("Texto guardado", edited.wordParagraphs.single().text)
            assertEquals(true, edited.wordParagraphs.single().bold)
            assertArrayEquals("El archivo elegido debe seguir intacto", sourceBytes, original.readBytes())
            copy.delete()
        } finally {
            sent.get()?.path?.let(::File)?.delete()
            original.delete()
        }
    }

    @Test fun internalPreviewSendsTheEditedCopyWithoutChangingTheOriginal() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = File.createTempFile("vista-previa-", ".txt", context.cacheDir)
        val sent = AtomicReference<Uri?>()
        try {
            original.writeText("Texto original")
            compose.setContent {
                MaterialTheme {
                    DocumentSharePreviewDialog(Uri.fromFile(original), onDismiss = {}, onConfirmDocument = sent::set)
                }
            }
            compose.waitUntil(15_000) { compose.onAllNodesWithText("Editar como texto").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Texto original").assertIsDisplayed()
            compose.onNode(isToggleable()).performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("Copia editada para enviar")
            compose.onNodeWithText("Enviar copia editada").performClick()
            compose.waitUntil(15_000) { sent.get() != null }
            val copy = File(requireNotNull(sent.get()?.path))
            assertNotEquals(original.absolutePath, copy.absolutePath)
            assertEquals("Copia editada para enviar", copy.readText())
            assertEquals("Texto original", original.readText())
        } finally {
            sent.get()?.path?.let(::File)?.delete()
            original.delete()
        }
    }
}
