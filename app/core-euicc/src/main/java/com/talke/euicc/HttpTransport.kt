package com.talke.euicc

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * the second thing lpac asks its host for: one https post per es9p step.
 *
 * doing it here instead of linking libcurl keeps the android build to one small
 * shared library, and means the sm-dp+ traffic goes through the same client the
 * rest of the app already trusts.
 */
interface HttpTransport {
    fun post(url: String, headers: List<String>, body: ByteArray): HttpResponse
}

data class HttpResponse(val status: Int, val body: ByteArray)

class OkHttpTransport(private val client: OkHttpClient = default()) : HttpTransport {

    override fun post(url: String, headers: List<String>, body: ByteArray): HttpResponse {
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json".toMediaType()))

        headers.forEach { header ->
            val separator = header.indexOf(':')
            if (separator > 0) {
                builder.header(header.substring(0, separator).trim(), header.substring(separator + 1).trim())
            }
        }

        client.newCall(builder.build()).execute().use { response ->
            return HttpResponse(response.code, response.body?.bytes() ?: ByteArray(0))
        }
    }

    companion object {
        /** the profile download is one long conversation with the sm-dp+ */
        fun default(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
            .build()
    }
}
