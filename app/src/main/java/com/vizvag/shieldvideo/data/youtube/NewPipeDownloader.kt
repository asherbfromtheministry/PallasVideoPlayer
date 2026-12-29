package com.vizvag.shieldvideo.data.youtube

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

class NewPipeDownloader private constructor(
    private val client: OkHttpClient,
) : Downloader() {
    override fun execute(request: Request): Response {
        val requestBody = request.dataToSend()?.toRequestBody()
        val builder = okhttp3.Request.Builder()
            .method(request.httpMethod(), requestBody)
            .url(request.url())
            .header("User-Agent", USER_AGENT)
        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }
        return runBlocking {
            client.newCall(builder.build()).awaitYoutubeResponse { response ->
                if (response.code == 429) {
                    throw ReCaptchaException("reCaptcha Challenge requested", request.url())
                }
                Response(
                    response.code,
                    response.message,
                    response.headers.toMultimap(),
                    response.body?.string(),
                    response.request.url.toString(),
                )
            }
        }
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

        @Volatile
        private var instance: NewPipeDownloader? = null

        fun init(): NewPipeDownloader {
            val created = NewPipeDownloader(
                OkHttpClient.Builder()
                    .callTimeout(8, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .build(),
            )
            instance = created
            return created
        }

        fun getInstance(): NewPipeDownloader =
            instance ?: init()
    }
}

internal suspend fun <T> Call.awaitYoutubeResponse(read: (okhttp3.Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: okhttp3.Response) {
                continuation.resumeWith(runCatching { response.use(read) })
            }
        })
    }
