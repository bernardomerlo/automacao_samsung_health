package com.seuapp.healthsync

import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Thrown when the remote server responds with a non-2xx HTTP status code.
 */
class HttpApiException(
    val statusCode: Int,
    val responseBody: String? = null
) : IOException(
    buildString {
        append("HTTP ")
        append(statusCode)
        if (!responseBody.isNullOrBlank()) {
            append(": ")
            append(responseBody)
        }
    }
)

/**
 * Thrown when the configured endpoint URL is missing or malformed.
 */
class InvalidEndpointException(message: String) : IllegalArgumentException(message)

/**
 * OkHttp client responsible for posting JSON sync batches to the configured REST endpoint.
 */
class ApiClient(
    private val httpClient: OkHttpClient = createDefaultHttpClient(),
    private val gson: Gson = Gson()
) {

    suspend fun postSyncBatch(
        endpointUrl: String,
        authHeader: String?,
        payload: SyncBatchPayload
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val parsedUrl = endpointUrl.trim().toHttpUrlOrNull()
            ?: return@withContext Result.failure(
                InvalidEndpointException("URL do endpoint inválida ou vazia.")
            )

        val jsonBody = gson.toJson(payload)
        val requestBody = jsonBody.toRequestBody(JSON_MEDIA_TYPE)

        val requestBuilder = Request.Builder()
            .url(parsedUrl)
            .post(requestBody)
            .header("Content-Type", "application/json")

        parseAuthHeader(authHeader)?.let { (name, value) ->
            requestBuilder.header(name, value)
        }

        try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success(Unit)
                } else {
                    val snippet = response.body?.string()?.trim()?.take(MAX_ERROR_BODY_CHARS)
                    Result.failure(HttpApiException(response.code, snippet))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        private const val TIMEOUT_SECONDS = 15L
        private const val MAX_ERROR_BODY_CHARS = 300
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun createDefaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        /**
         * Parses either `"Header-Name: value"` or a standalone Authorization value like `"Bearer token"`.
         */
        internal fun parseAuthHeader(rawHeader: String?): Pair<String, String>? {
            val trimmed = rawHeader?.trim().orEmpty()
            if (trimmed.isEmpty()) return null

            val colonIndex = trimmed.indexOf(':')
            if (colonIndex > 0) {
                val candidateName = trimmed.substring(0, colonIndex).trim()
                val candidateValue = trimmed.substring(colonIndex + 1).trim()
                val validHeaderName = candidateName.isNotEmpty() &&
                    candidateName.none { it.isWhitespace() }
                if (validHeaderName && candidateValue.isNotEmpty()) {
                    return candidateName to candidateValue
                }
            }
            return "Authorization" to trimmed
        }
    }
}
