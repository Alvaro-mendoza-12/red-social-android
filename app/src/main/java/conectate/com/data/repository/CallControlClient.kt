package conectate.com.data.repository

import conectate.com.data.localfallback.RuntimeBackendEndpoint
import conectate.com.data.supabase.AuthService
import conectate.com.data.supabase.AuthSessionLease
import conectate.com.data.supabase.SupabaseConfig
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/** Server permission records are created before notifications or media joins. */
@Singleton
class CallControlClient @Inject constructor(
    private val supabaseConfig: SupabaseConfig,
    private val authService: AuthService,
) {
    private suspend fun post(token: String, path: String, payload: JsonObject): HttpResponse {
        val base = RuntimeBackendEndpoint.baseUrl.trimEnd('/')
        return supabaseConfig.httpClient.post("$base/v1/data/calls/$path") {
            header("Authorization", "Bearer ${token.trim()}")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
    }

    private suspend fun requireSuccess(response: HttpResponse) {
        if (response.status.isSuccess()) return
        val body = response.bodyAsText()
        val code = runCatching {
            Json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        val message = when (code) {
            "CALL_ANSWERED_ELSEWHERE" -> "Llamada respondida en otro dispositivo."
            "CALL_ACCOUNT_BUSY" -> "Ya hay otra llamada activa."
            "CALL_PARTICIPANT_LIMIT_REACHED" -> "La llamada ya está llena."
            "CALL_INVITE_EXPIRED" -> "La invitación venció. Pide que te inviten de nuevo."
            "CALL_REQUEST_INVALID" -> "Revisa los participantes de la llamada."
            else -> "Esta llamada no está disponible. Intenta nuevamente."
        }
        throw IllegalStateException(message)
    }

    private suspend fun request(
        account: AuthSessionLease,
        path: String,
        payload: JsonObject,
    ): Result<Unit> {
        val result = withTimeoutOrNull(5_000L) {
            accountScopedCall(account, authService::getAccessTokenForAccountAwait) { _, token ->
                requireSuccess(post(token, path, payload))
                Result.success(Unit)
            }
        }
        if (result != null) return result
        account.requireCurrent()
        return Result.failure(IllegalStateException("No se pudo confirmar la llamada. Intenta nuevamente."))
    }

    internal suspend fun prepare(
        account: AuthSessionLease,
        callId: String,
        contextType: String,
        contextId: String?,
        inviteeIds: List<String>,
    ): Result<Unit> =
        request(account, "prepare", buildJsonObject {
            put("callId", callId)
            put("contextType", contextType)
            put("contextId", contextId.orEmpty())
            put("inviteeIds", JsonArray(inviteeIds.map(::JsonPrimitive)))
        })

    internal suspend fun accept(account: AuthSessionLease, callId: String): Result<Unit> =
        request(account, "$callId/accept", buildJsonObject {})

    internal suspend fun invite(
        account: AuthSessionLease,
        callId: String,
        inviteeId: String,
    ): Result<Unit> =
        request(account, "$callId/invite", buildJsonObject {
            put("inviteeIds", JsonArray(listOf(JsonPrimitive(inviteeId))))
        })

    internal suspend fun leave(account: AuthSessionLease, callId: String, action: String = "end"): Result<Unit> =
        request(account, "$callId/leave", buildJsonObject { put("action", action) })

    /** The same stored session must authorize both the decline and the caller notification. */
    internal suspend fun declineStoredAccount(
        callId: String,
        accessToken: String,
        renewStoredToken: suspend () -> String,
    ): String {
        val path = "$callId/leave"
        val payload = buildJsonObject { put("action", "decline") }
        var token = accessToken
        var response = post(token, path, payload)
        if (response.status == HttpStatusCode.Unauthorized) {
            response.bodyAsText()
            token = renewStoredToken()
            response = post(token, path, payload)
        }
        requireSuccess(response)
        return token
    }
}
