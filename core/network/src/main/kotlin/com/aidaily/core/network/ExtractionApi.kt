package com.aidaily.core.network

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

interface ExtractionApi {
    @GET("healthz")
    suspend fun health(): Response<Unit>

    @POST("api/v1/session")
    suspend fun createSession(@Body request: SessionRequest = SessionRequest()): SessionResponse

    @POST("api/v1/ai/extract-task")
    suspend fun extractTask(
        @Header("Authorization") authorization: String?,
        @Body request: ExtractionRequest,
    ): Response<ExtractionResponse>
}
