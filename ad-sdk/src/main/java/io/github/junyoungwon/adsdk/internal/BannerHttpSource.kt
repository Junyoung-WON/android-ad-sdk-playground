package io.github.junyoungwon.adsdk.internal

import android.util.Log
import io.github.junyoungwon.adsdk.BannerAdError
import io.github.junyoungwon.adsdk.BannerAdError.Code
import io.github.junyoungwon.adsdk.BannerAdRequest
import java.io.IOException
import java.io.InterruptedIOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * 광고 데이터 응답에서 검증한 광고 ID와 이미지 주소입니다. 디코딩된 이미지는 포함하지 않습니다.
 * adId는 소재 자체가 아니라 서버가 제공한 광고 응답의 고유 ID이며, 서버 전체의 유일성은 여기서 검증하지 않습니다.
 *
 * @property adId 비어 있지 않은 광고 응답 식별값입니다.
 * @property imageUrl 절대 HTTP(S) 이미지 주소입니다. 이미지를 다운로드하거나 디코딩할 수 있는지까지 검증한 값은 아닙니다.
 * @property impressionUrl 선택적인 노출 전송 주소입니다. 원문을 전달하고 전송 단계에서 검증하며 잘못된 값으로 로드를 실패시키지 않습니다.
 */
internal data class BannerCreative(val adId: String, val imageUrl: HttpUrl, val impressionUrl: String? = null)

/**
 * 광고 데이터의 HTTP 요청과 응답 검증을 담당합니다. 이미지 준비는 [BannerImageLoader]가 수행합니다.
 * 요청별 Call의 취소를 코루틴 취소에 연결하고, 수신한 Response는 사용 후 닫습니다.
 *
 * @param client 소유자에게서 전달받아 사용하는 클라이언트입니다. 요청 제한 시간과 연결 복구는 이 설정을 따르며,
 * 이 클래스가 공유 클라이언트의 풀이나 실행기를 최종 종료하지 않습니다.
 * @param parsingDispatcher 응답 JSON을 검증하는 dispatcher입니다. HTTP 요청은 OkHttp의 비동기 콜백을 사용합니다.
 */
internal class BannerHttpSource(
    private val client: OkHttpClient,
    private val parsingDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    /**
     * 지면과 서버 주소를 검증하고 placementId 쿼리를 설정해 광고 데이터를 요청합니다.
     * 다른 쿼리는 유지합니다. 응답은 최대 64 KiB로 제한하고 HTTP 204는 광고 없음,
     * 200과 204 외의 상태는 HTTP 오류로 처리합니다. 200 응답에서 JSON과 필수 필드를 검증해 반환합니다.
     *
     * @return 광고 응답의 adId와 imageUrl입니다. 이미지 준비와 View 반영은 아직 수행하지 않았습니다.
     * @throws BannerLoadException 입력이 잘못됐거나 광고가 없을 때, 통신 또는 응답 검증에 실패하면 발생합니다. 원인은 error에 담습니다.
     */
    suspend fun fetch(request: BannerAdRequest): BannerCreative {
        if (request.placementId.isBlank()) fail(Code.INVALID_REQUEST, "placementId must not be blank")
        val endpoint = request.serverUrl.toHttpUrlOrNull()
            ?: fail(Code.INVALID_REQUEST, "serverUrl must be an absolute HTTP(S) URL")
        val url = endpoint.newBuilder()
            .setQueryParameter("placementId", request.placementId)
            .build()
        val body = client.newCall(Request.Builder().url(url).build()).readAdBody()
        return withContext(parsingDispatcher) { parseCreative(body) }
    }

    /**
     * 광고 데이터 응답 본문을 읽고 Response를 닫습니다. 코루틴 취소 시 이 Call에 cancel을 요청합니다.
     * 취소된 요청의 늦은 콜백은 로드 결과로 사용하지 않으며 서버 처리 자체의 중단을 보장하지 않습니다.
     */
    private suspend fun Call.readAdBody(): String = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation {
            cancel()
            Log.d("BannerHttpSource", "코루틴 취소 요청 호출")
        }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val code = if (e is InterruptedIOException) Code.TIMEOUT else Code.NETWORK
                if (continuation.isActive) {
                    continuation.resumeWithException(
                        BannerLoadException(BannerAdError(code, "Ad request failed: ${e.message}"))
                    )
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val body = response.use {
                        if (!continuation.isActive) return
                        when {
                            it.code == 204 -> fail(Code.NO_FILL, "No ad available")
                            it.code != 200 -> fail(Code.HTTP_ERROR, "Ad server returned HTTP ${it.code}")
                        }
                        val source = it.body?.source()
                            ?: fail(Code.INVALID_RESPONSE, "Missing response body")
                        source.request(MAX_RESPONSE_BYTES + 1)
                        if (source.buffer.size > MAX_RESPONSE_BYTES) {
                            fail(Code.INVALID_RESPONSE, "Ad response exceeds 64 KiB")
                        }
                        source.readUtf8()
                    }
                    continuation.resume(body)
                } catch (failure: BannerLoadException) {
                    if (continuation.isActive) continuation.resumeWithException(failure)
                } catch (failure: IOException) {
                    onFailure(call, failure)
                }
            }
        })
    }

    /** 필수 광고 데이터를 검증하고 선택적인 impressionUrl은 전송 단계에서 확인하도록 원문으로 전달합니다. */
    private fun parseCreative(body: String): BannerCreative {
        val json = try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: fail(Code.INVALID_RESPONSE, "Expected a JSON object")
        fun requiredString(name: String): String {
            val value = (json[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
            return value?.takeIf { it.isNotBlank() }
                ?: fail(Code.INVALID_RESPONSE, "Missing or invalid $name")
        }
        val adId = requiredString("adId")
        val imageUrl = requiredString("imageUrl").toHttpUrlOrNull()
            ?: fail(Code.INVALID_RESPONSE, "imageUrl must be an absolute HTTP(S) URL")
        val tracking = json["impressionUrl"]
        val impressionUrl = when {
            tracking == null || tracking is JsonNull -> null
            tracking is JsonPrimitive && tracking.isString -> tracking.content
            else -> tracking.toString()
        }
        return BannerCreative(adId, imageUrl, impressionUrl)
    }

    private fun fail(code: Code, message: String): Nothing =
        throw BannerLoadException(BannerAdError(code, message))

    private companion object {
        const val MAX_RESPONSE_BYTES = 64L * 1024
    }
}
