package com.freetts

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

@Serializable
data class VoicesResponse(
    val voices: List<String> = emptyList(),
    val hint: String? = null
)

@Serializable
data class ExtractResponse(
    val count: Int = 0,
    val segments: List<String> = emptyList()
)

@Serializable
data class PrepareResponse(
    val id: String = "",
    val chunks: Int = 0,
    val count: Int = 0,
    val segments: List<String> = emptyList()
)

@Serializable private data class SignupReq(val email: String, val password: String)
@Serializable private data class SigninReq(val email: String, val password: String)
@Serializable private data class VerifyEmailReq(val email: String, val code: String)

@Serializable
data class AuthResponse(
    val token: String? = null,
    val email: String = "",
    val expires_in: Long = 0,
    val needs_verification: Boolean = false,
    val dev_mode: Boolean = false,
    val code: String? = null,
)

/** Thrown on HTTP 401 so the UI can drop back to the login screen. */
class UnauthorizedException : Exception("Session expired. Sign in again.")

/** Thin blocking HTTP client for the Piper server. Call from a background dispatcher. */
class Api(baseUrl: String) {

    private val base = baseUrl.trim().trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json".toMediaType()
    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val b = chain.request().newBuilder()
            Auth.token?.let { b.header("Authorization", "Bearer $it") }
            chain.proceed(b.build())
        }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // ---- auth ----

    fun signup(email: String, password: String): AuthResponse {
        val body = json.encodeToString(SignupReq.serializer(), SignupReq(email, password))
        return json.decodeFromString(AuthResponse.serializer(), postJson("/api/auth/signup", body))
    }

    fun signin(email: String, password: String): AuthResponse {
        val body = json.encodeToString(SigninReq.serializer(), SigninReq(email, password))
        return json.decodeFromString(AuthResponse.serializer(), postJson("/api/auth/signin", body))
    }

    fun verifyEmail(email: String, code: String): AuthResponse {
        val body = json.encodeToString(VerifyEmailReq.serializer(), VerifyEmailReq(email, code))
        return json.decodeFromString(AuthResponse.serializer(), postJson("/api/auth/verify-email", body))
    }

    private fun postJson(path: String, bodyJson: String): String {
        val req = Request.Builder().url("$base$path")
            .post(bodyJson.toRequestBody(jsonMedia)).build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 401) throw UnauthorizedException()
            check(resp.isSuccessful) { "${path} HTTP ${resp.code}: $body" }
            return body
        }
    }

    fun voices(): VoicesResponse {
        val req = Request.Builder().url("$base/api/voices").get().build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 401) throw UnauthorizedException()
            check(resp.isSuccessful) { "voices HTTP ${resp.code}" }
            return json.decodeFromString(VoicesResponse.serializer(), body)
        }
    }

    fun extractText(text: String): ExtractResponse {
        val form = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("text", text)
            .build()
        return postExtract(form)
    }

    fun extractFile(name: String, mime: String, bytes: ByteArray): ExtractResponse {
        val fileBody = bytes.toRequestBody(mime.toMediaType())
        val form = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", name, fileBody)
            .build()
        return postExtract(form)
    }

    private fun postExtract(form: MultipartBody): ExtractResponse {
        val req = Request.Builder().url("$base/api/extract").post(form).build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            check(resp.isSuccessful) { "extract HTTP ${resp.code}: $body" }
            return json.decodeFromString(ExtractResponse.serializer(), body)
        }
    }

    /** Per-segment streaming URL handed straight to ExoPlayer. */
    fun ttsUrl(text: String, voice: String, lengthScale: Double): String {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        return "$base/api/tts?voice=${enc(voice)}&length_scale=$lengthScale&text=${enc(text)}"
    }

    // ---- streaming (single continuous connection) ----

    fun prepareText(text: String): PrepareResponse {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("text", text)
            .build()
        return postPrepare(form)
    }

    fun prepareFile(name: String, mime: String, bytes: ByteArray): PrepareResponse {
        val fileBody = bytes.toRequestBody(mime.toMediaType())
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", name, fileBody)
            .build()
        return postPrepare(form)
    }

    private fun postPrepare(form: MultipartBody): PrepareResponse {
        val req = Request.Builder().url("$base/api/prepare").post(form).build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 401) throw UnauthorizedException()
            check(resp.isSuccessful) { "prepare HTTP ${resp.code}: $body" }
            return json.decodeFromString(PrepareResponse.serializer(), body)
        }
    }

    /** Stream URL for one chunk of a prepared session — queued as a MediaItem. */
    fun streamUrl(id: String, chunk: Int, voice: String, lengthScale: Double): String {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        return "$base/api/stream?id=${enc(id)}&chunk=$chunk&voice=${enc(voice)}&length_scale=$lengthScale"
    }
}
