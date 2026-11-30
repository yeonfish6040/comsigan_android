package com.yftech.comsigan.data

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.URL

/** 컴시간은 평문 HTTP + 응답에 NUL이 섞여 있어서 바이트로 받아 직접 정리한다. */
object Http {
    private const val TIMEOUT_MS = 15_000
    // /st에서 발급한 세션을 검색·시간표 요청에도 보낸다. 전역 CookieHandler는 변경하지 않는다.
    private val cookies = CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)

    fun getBytes(url: String): ByteArray = request(url, "GET")

    fun postBytes(url: String, body: ByteArray, headers: Map<String, String> = emptyMap()): ByteArray =
        request(url, "POST", body, headers)

    private fun request(
        url: String,
        method: String,
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
    ): ByteArray {
        val target = URL(url)
        val uri = target.toURI()
        val connection = (target.openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = method
            useCaches = false
            for ((name, values) in cookies.get(uri, emptyMap())) {
                setRequestProperty(name, values.joinToString("; "))
            }
            headers.forEach(::setRequestProperty)
            if (body != null) {
                doOutput = true
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            cookies.put(uri, connection.headerFields.filterKeys { it != null })
            if (status !in 200..299) throw ComciException("서버 응답 오류 ($status)")
            val buffer = ByteArrayOutputStream()
            connection.inputStream.use { it.copyTo(buffer) }
            return buffer.toByteArray()
        } catch (error: IOException) {
            val endedBeforeResponse = generateSequence<Throwable>(error) { it.cause }.take(16).any { cause ->
                val message = cause.message.orEmpty().lowercase()
                cause is EOFException || "unexpected end of stream" in message || "unexpected end of file" in message
            }
            val message = if (endedBeforeResponse) {
                "시간표 서버가 응답 전에 연결을 종료했습니다. 잠시 후 다시 시도해 주세요."
            } else {
                "시간표 서버에 연결하지 못했습니다. 잠시 후 다시 시도해 주세요."
            }
            throw ComciException(message, error)
        } finally {
            connection.disconnect()
        }
    }

    fun getString(url: String, charset: String = "UTF-8"): String =
        String(getBytes(url), charset(charset))

    /** NUL을 걷어내고 마지막 '}' 뒤의 잡음을 잘라낸다(열람 페이지도 같은 처리를 한다). */
    fun sanitizedJson(bytes: ByteArray): String {
        val text = String(bytes.filter { it.toInt() != 0 }.toByteArray(), Charsets.UTF_8)
        val end = text.lastIndexOf('}')
        return if (end >= 0) text.substring(0, end + 1) else text
    }
}
