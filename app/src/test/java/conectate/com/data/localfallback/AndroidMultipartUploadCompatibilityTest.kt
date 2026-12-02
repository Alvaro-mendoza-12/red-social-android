package conectate.com.data.localfallback

import conectate.com.data.supabase.StorageUploadHttpException
import conectate.com.data.supabase.SupabaseConfig
import conectate.com.test.UnitTestApplication
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.core.readText
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = UnitTestApplication::class)
class AndroidMultipartUploadCompatibilityTest {
    private val objectPath = "scope/photo.png"
    private val directPath = "/storage/v1/object/avatars/$objectPath"
    private val bytes = "synthetic file content".encodeToByteArray()
    private val oversized = HttpStatusCode.PayloadTooLarge
    private val rejection = """{"error":"PAYLOAD_TOO_LARGE"}"""
    private val missingRoute = """{"error":"NOT_FOUND","path":"$directPath"}"""
    private val guidance = "El archivo supera el tamaño permitido. Selecciona uno más pequeño."

    private data class Exchange(
        val calls: List<Pair<String, String>>,
        val body: String?,
        val failure: Throwable?,
    )

    private suspend fun upload(
        putStatus: HttpStatusCode,
        putBody: String,
        postStatus: HttpStatusCode = oversized,
        postBody: String = rejection,
    ): Exchange {
        val calls = mutableListOf<Pair<String, String>>()
        var multipart: String? = null
        val engine = MockEngine { request ->
            calls += request.method.value to request.url.encodedPath
            assertEquals("Bearer synthetic-token", request.headers[HttpHeaders.Authorization])
            if (request.method.value == "PUT") {
                respond(putBody, putStatus, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                val outgoing = request.body as OutgoingContent.WriteChannelContent
                multipart = coroutineScope {
                    val target = ByteChannel(autoFlush = true)
                    launch { try { outgoing.writeTo(target) } finally { target.close(null) } }
                    target.readRemaining().readText()
                }
                respond(postBody, postStatus, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val client = HttpClient(engine) { install(HttpTimeout) }
        mockkObject(RuntimeBackendEndpoint)
        try {
            every { RuntimeBackendEndpoint.baseUrl } returns "https://fixture.invalid"
            every { RuntimeBackendEndpoint.isConfigured } returns true
            val config = mockk<SupabaseConfig>()
            every { config.httpClient } returns client
            every { config.json } returns Json { ignoreUnknownKeys = true }
            val result = LocalFallbackApiClient(config).uploadFile(
                "synthetic-token", "avatars", objectPath, bytes, "image/png", "photo.png"
            )
            return Exchange(calls.toList(), multipart, result.exceptionOrNull())
        } finally {
            client.close()
            unmockkObject(RuntimeBackendEndpoint)
        }
    }

    @Test fun androidParsesTheMultipartFallbackWithBucketAndPathBeforeTheFile() = runBlocking {
        val reply = """{"object":{"id":"fixture","bucket":"avatars","path":"scope/photo.png","publicUrl":"https://fixture.invalid/media","contentType":"image/png","size":22}}"""
        val result = upload(HttpStatusCode.NotFound, missingRoute, HttpStatusCode.Created, reply)
        assertEquals(listOf("PUT" to directPath, "POST" to "/v1/storage/upload"), result.calls)
        val form = requireNotNull(result.body)
        val bucket = form.indexOf("name=bucket")
        val path = form.indexOf("name=path")
        val file = form.indexOf("name=\"file\"")
        assertTrue(form, bucket >= 0 && path > bucket && file > path)
        assertTrue(form.contains("avatars") && form.contains(objectPath) && form.contains(bytes.decodeToString()))
        assertNull(result.failure)
    }

    @Test fun directRejectionIsTerminalAndReadable() = runBlocking {
        val result = upload(oversized, rejection)
        assertEquals(listOf("PUT" to directPath), result.calls)
        assertEquals(guidance, result.failure?.message)
        assertEquals(413, (result.failure as StorageUploadHttpException).statusCode)
    }

    @Test fun multipartRejectionIsTerminalAndReadable() = runBlocking {
        val result = upload(HttpStatusCode.NotFound, missingRoute)
        assertEquals(listOf("PUT" to directPath, "POST" to "/v1/storage/upload"), result.calls)
        assertEquals(guidance, result.failure?.message)
        assertEquals(413, (result.failure as StorageUploadHttpException).statusCode)
    }

    @Test fun edgeRejectionDoesNotExposeItsResponseBody() = runBlocking {
        val result = upload(oversized, "<html>413 Request Entity Too Large</html>")
        assertEquals(listOf("PUT" to directPath), result.calls)
        assertEquals(guidance, result.failure?.message)
        assertEquals(413, (result.failure as StorageUploadHttpException).statusCode)
    }
}
