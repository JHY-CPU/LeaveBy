package com.aidaily.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * 云端抽取的唯一网络入口。只发送调用方传入的所选文字，不接收图片、附件或完整聊天记录。
 * 默认先走本地服务；401 时自动申请短期会话令牌并重试一次。
 */
class ExtractionClient(
    baseUrl: String,
    enableBasicLogging: Boolean = false,
) {
    private val normalizedBaseUrl: String = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        isLenient = false
    }

    private val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .apply {
            if (enableBasicLogging) {
                addInterceptor(HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC })
            }
        }
        .build()

    private val api: ExtractionApi = Retrofit.Builder()
        .baseUrl(normalizedBaseUrl)
        .client(okHttp)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(ExtractionApi::class.java)

    @Volatile
    private var sessionToken: String? = null

    suspend fun extractTask(request: ExtractionRequest): ExtractionResult {
        return try {
            var response = api.extractTask(sessionToken?.let { "Bearer $it" }, request)
            if (response.code() == 401) {
                sessionToken = runCatching { api.createSession().token }.getOrNull()
                if (sessionToken != null) {
                    response = api.extractTask("Bearer $sessionToken", request)
                }
            }
            if (response.isSuccessful) {
                val body = response.body() ?: return ExtractionResult.Failure(
                    code = "EMPTY_RESPONSE",
                    message = "服务没有返回候选，请稍后重试或手动成单。",
                    retryable = true,
                    httpStatus = response.code(),
                )
                ExtractionResult.Success(body, response.headers()["X-Extraction-Provider"])
            } else {
                val error = parseError(response.errorBody()?.string(), response.code())
                ExtractionResult.Failure(
                    code = error.code,
                    message = error.message,
                    retryable = error.retryable,
                    httpStatus = response.code(),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            ExtractionResult.Failure("MODEL_TIMEOUT", "AI 整理超时了，文字和你的修改都还在，可稍后重试或手动成单。", true)
        } catch (e: IOException) {
            ExtractionResult.Failure("NETWORK_UNAVAILABLE", "网络不可用，已保留本地草稿。可稍后重试，或手动成单。", true)
        } catch (e: Exception) {
            ExtractionResult.Failure("CLIENT_ERROR", "这次整理没有成功，已保留文字和修改。可稍后重试或手动成单。", false)
        }
    }

    suspend fun healthCheck(): Boolean = try {
        api.health().isSuccessful
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private fun parseError(rawBody: String?, status: Int): ApiErrorBody {
        val parsed = rawBody?.let {
            runCatching { json.decodeFromString<ApiErrorEnvelope>(it).error }.getOrNull()
        }
        if (parsed != null) return parsed
        return when (status) {
            401 -> ApiErrorBody("UNAUTHORIZED", "需要重新获取会话令牌。", false)
            429 -> ApiErrorBody("RATE_LIMITED", "请求太频繁了，请稍后再试。", true)
            413, 422 -> ApiErrorBody("INVALID_REQUEST", "所选文字无法整理，请检查后重试或手动填写。", false)
            504 -> ApiErrorBody("MODEL_TIMEOUT", "AI 整理超时，可稍后重试或手动成单。", true)
            else -> ApiErrorBody("HTTP_$status", "AI 暂时不可用，可稍后重试或手动成单。", status >= 500)
        }
    }
}
