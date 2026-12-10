package io.github.junyoungwon.adsdk.internal

import android.util.Log
import io.github.junyoungwon.adsdk.BannerAdInfo
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * 이미 발생한 이벤트의 전송 자원을 View와 독립적으로 관리합니다.
 * 이벤트마다 자체 scope와 클라이언트를 만들고 전송이 끝나면 정리하므로 별도의 전역 종료 API는 없습니다.
 * 광고 정보와 주소만 참조하며 View, Activity와 Drawable을 보관하지 않습니다.
 * 프로세스 종료 후 복구하거나 디스크에 저장하지 않습니다.
 */
internal object BannerImpressionDelivery {
    /**
     * 주소가 없으면 생략하고, 제공된 주소가 잘못되면 전송 실패를 기록합니다. 로드나 호스트 콜백을 변경하지 않습니다.
     * 네트워크 작업은 별도 scope에서 실행하므로 View가 해제되거나 광고가 교체돼도 발생한 이벤트를 유지합니다.
     *
     * @param adInfo 노출 조건을 충족한 시점의 광고 정보입니다.
     * @param destination 서버가 제공한 전송 주소 문자열입니다. 검증은 이미지 준비와 분리해 여기서 수행합니다.
     */
    fun enqueue(adInfo: BannerAdInfo, destination: String?) {
        if (destination == null) {
            Log.d(TAG, "전송 생략: adId=${adInfo.adId} 이유=주소_없음")
            return
        }
        val url = destination.toHttpUrlOrNull()
        if (url == null) {
            Log.w(TAG, "전송 실패: adId=${adInfo.adId} 이유=잘못된_주소 시도=0")
            return
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            var client: OkHttpClient? = null
            try {
                val ownedClient = OkHttpClient.Builder()
                    .callTimeout(2, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(false)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .eventListener(object : EventListener() {
                        override fun callFailed(call: Call, ioe: IOException) {
                            Log.w(TAG, "HTTP 호출 실패: adId=${adInfo.adId} 예외=${ioe.javaClass.simpleName} 원인=${ioe.message}")
                        }
                    })
                    .build()
                client = ownedClient
                val result = BannerImpressionSender(ownedClient, onAttempt = { attempt ->
                    Log.d(TAG, "전송 시도: adId=${adInfo.adId} 시도=$attempt")
                }).send(BannerImpressionEvent(adInfo, url))
                Log.d(TAG, "전송 결과: adId=${adInfo.adId} 결과=$result")
            } finally {
                client?.dispatcher?.cancelAll()
                client?.connectionPool?.evictAll()
                client?.dispatcher?.executorService?.shutdown()
                scope.cancel()
            }
        }
    }

    private const val TAG = "BannerTracking"
}
