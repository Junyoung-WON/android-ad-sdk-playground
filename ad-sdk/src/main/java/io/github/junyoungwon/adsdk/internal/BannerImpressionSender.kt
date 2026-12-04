package io.github.junyoungwon.adsdk.internal

import io.github.junyoungwon.adsdk.BannerAdInfo
import java.io.IOException
import java.net.ProtocolException
import java.net.UnknownServiceException
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

/** 노출 판정 시점의 광고 정보와 전송 주소입니다. View나 이미지 자원을 포함하지 않습니다. */
internal data class BannerImpressionEvent(val adInfo: BannerAdInfo, val url: HttpUrl)

/** 서버 응답을 확인한 결과입니다. 실패가 서버에 기록되지 않았다는 뜻은 아닙니다. */
internal sealed interface BannerImpressionSendResult {
    val attempts: Int

    /** 서버가 최초 기록 또는 중복 수신을 확인했습니다. 최종 과금 결과가 아닙니다. */
    data class Received(val duplicate: Boolean, override val attempts: Int) : BannerImpressionSendResult

    /** 제한된 전송 시도에서 확인 응답을 얻지 못했습니다. */
    data class Failed(
        val reason: Reason,
        override val attempts: Int,
        val httpStatus: Int? = null
    ) : BannerImpressionSendResult

    enum class Reason { NETWORK, HTTP_STATUS, INVALID_RESPONSE, TIME_LIMIT }
}

/**
 * 이미 발생한 노출 이벤트를 보내고 일시 실패에 한 번만 재시도합니다.
 * 같은 이벤트의 본문을 유지하며 HTTP 라이브러리의 연결 복구와 리다이렉트는 별도로 허용하지 않습니다.
 * 요청에 Connection: close를 지정해 종료된 HTTP/1.x 연결을 다음 시도에서 재사용하지 않습니다.
 * 화면 관찰이나 호스트 콜백을 수행하지 않으며, 공급받은 클라이언트의 최종 정리는 호출자 책임입니다.
 *
 * @param client 전송 전용 클라이언트입니다. 소유자가 내부 연결 복구와 리다이렉트를 끄고 호출 제한 시간을 설정합니다.
 * @param totalTimeoutMillis 전송과 재시도 대기를 합한 제한 시간입니다.
 * @param retryDelayMillis 재시도 전 대기 시간입니다.
 * @param onAttempt HTTP Call 생성 전에 SDK 시도 번호를 전달하는 내부 진단 처리입니다. 서버 수신 여부를 뜻하지 않습니다.
 */
internal class BannerImpressionSender(
    private val client: OkHttpClient,
    private val totalTimeoutMillis: Long = 5_000,
    private val retryDelayMillis: Long = 250,
    private val onAttempt: (Int) -> Unit = {}
) {
    /**
     * 최초 호출과 최대 한 번의 재시도 결과를 반환합니다. 호출자의 취소는 전파하고 자체 시간 초과만 결과로 반환합니다.
     * HTTP 408, 500, 502, 503, 504와 일시 통신 실패에 재시도합니다.
     * TLS 또는 프로토콜 오류와 HTTP 4xx의 나머지 상태, 잘못된 확인 응답은 반복하지 않습니다.
     * Retry-After가 0 이외의 대기를 지시하면 이번 시도에서 자동 재시도하지 않습니다.
     */
    suspend fun send(event: BannerImpressionEvent): BannerImpressionSendResult {
        var attempts = 0
        val payload = buildJsonObject {
            put("adId", event.adInfo.adId)
            put("placementId", event.adInfo.placementId)
            put("type", "impression")
        }.toString()
        return withTimeoutOrNull<BannerImpressionSendResult>(totalTimeoutMillis) {
            for (attempt in 1..2) {
                attempts = attempt
                onAttempt(attempt)
                val content = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
                // 같은 Call 안의 자동 후속 요청을 막고 SDK 시도마다 새 본문을 만듭니다.
                val body = object : RequestBody() {
                    override fun contentType() = content.contentType()
                    override fun contentLength() = content.contentLength()
                    override fun writeTo(sink: BufferedSink) = content.writeTo(sink)
                    override fun isOneShot() = true
                }
                val request = Request.Builder().url(event.url).header("Connection", "close").post(body).build()
                try {
                    val receipt = client.newCall(request).readReceipt(event.adInfo.adId)
                    if (receipt.status == 200) {
                        return@withTimeoutOrNull when (receipt.result) {
                            "recorded" -> BannerImpressionSendResult.Received(false, attempts)
                            "duplicate" -> BannerImpressionSendResult.Received(true, attempts)
                            else -> BannerImpressionSendResult.Failed(
                                BannerImpressionSendResult.Reason.INVALID_RESPONSE, attempts, receipt.status
                            )
                        }
                    }
                    if (attempt == 2 || receipt.status !in RETRYABLE_STATUS ||
                        (receipt.retryAfter != null && receipt.retryAfter.trim() != "0")) {
                        return@withTimeoutOrNull BannerImpressionSendResult.Failed(
                            BannerImpressionSendResult.Reason.HTTP_STATUS, attempts, receipt.status
                        )
                    }
                } catch (failure: IOException) {
                    val permanent = failure is SSLException || failure is ProtocolException || failure is UnknownServiceException
                    if (attempt == 2 || permanent) {
                        return@withTimeoutOrNull BannerImpressionSendResult.Failed(
                            BannerImpressionSendResult.Reason.NETWORK, attempts
                        )
                    }
                }
                delay(retryDelayMillis)
            }
            error("두 번째 시도는 항상 결과를 반환합니다")
        } ?: BannerImpressionSendResult.Failed(BannerImpressionSendResult.Reason.TIME_LIMIT, attempts)
    }

    private data class Receipt(val status: Int, val result: String? = null, val retryAfter: String? = null)

    /** 취소를 Call.cancel에 연결하고 정상 및 오류 응답을 모두 닫습니다. */
    private suspend fun Call.readReceipt(adId: String): Receipt = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val receipt = response.use {
                        if (!continuation.isActive) return
                        if (it.code != 200) return@use Receipt(it.code, retryAfter = it.header("Retry-After"))
                        val source = it.body?.source() ?: return@use Receipt(200)
                        source.request(MAX_ACK_BYTES + 1)
                        if (source.buffer.size > MAX_ACK_BYTES) return@use Receipt(200)
                        Receipt(200, parseAcknowledgement(source.readUtf8(), adId))
                    }
                    if (continuation.isActive) continuation.resume(receipt)
                } catch (failure: IOException) {
                    onFailure(call, failure)
                }
            }
        })
    }

    /** HTTP 200의 본문에서 요청한 adId와 서버의 처리 결과가 일치하는지 확인합니다. */
    private fun parseAcknowledgement(body: String, adId: String): String? {
        val json = try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return null
        fun string(name: String): String? = (json[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (string("adId") != adId) return null
        return string("result")?.takeIf { it == "recorded" || it == "duplicate" }
    }

    private companion object {
        const val MAX_ACK_BYTES = 4L * 1024
        val RETRYABLE_STATUS = setOf(408, 500, 502, 503, 504)
    }
}
