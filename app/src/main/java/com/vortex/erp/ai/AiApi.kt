package com.vortex.erp.ai

import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** API REST ligera en Python/Flask (ver carpeta ai-server del proyecto). */
interface AiApi {
    @GET("health")
    suspend fun health(): Map<String, Any>

    @POST("analyze")
    suspend fun analyze(@Body body: AnalyzeRequest): AnalyzeResponse

    @POST("chat")
    suspend fun chat(@Body body: ChatRequest): ChatResponse

    companion object {
        fun create(baseUrl: String): AiApi {
            val url = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
            val client = OkHttpClient.Builder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
            return Retrofit.Builder()
                .baseUrl(url)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(AiApi::class.java)
        }
    }
}
