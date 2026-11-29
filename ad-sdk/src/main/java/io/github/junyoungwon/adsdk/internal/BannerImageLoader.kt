package io.github.junyoungwon.adsdk.internal

import android.content.Context
import android.graphics.drawable.Drawable
import coil.ImageLoader
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import io.github.junyoungwon.adsdk.BannerAdError

/**
 * 광고 이미지의 다운로드와 디코딩을 Coil에 위임하고 View에 반영할 Drawable을 반환한다.
 * Android View에 이미지를 설정하거나 화면 가시성과 노출 조건을 판정하지 않는다.
 *
 * @param context 요청에는 이 Context의 applicationContext만 보관해 사용한다.
 * @param imageLoader 소유자가 공급하고 최종 해제할 Coil 로더. 이 클래스는 요청 실행에 사용한다.
 */
internal class BannerImageLoader(
    context: Context,
    private val imageLoader: ImageLoader
) {
    private val appContext = context.applicationContext

    /**
     * 검증한 이미지 주소로 요청하고 비율을 유지해 640×200 픽셀을 목표로 크기를 조정한다.
     * 성공 시 광고 정보와 함께 보관할 Drawable을 반환하며, Coil의 실패 결과는 IMAGE_LOAD로 변환한다.
     * 취소 예외를 잡아 로드 실패로 변환하는 처리는 하지 않는다.
     *
     * @param creative 광고 데이터 응답에서 검증한 adId와 이미지 주소.
     * @throws BannerLoadException 이미지 요청 또는 디코딩 실패.
     */
    suspend fun prepare(creative: BannerCreative): Drawable {
        val request = ImageRequest.Builder(appContext)
            .data(creative.imageUrl.toString())
            .size(640, 200)
            .scale(Scale.FIT)
            .allowHardware(false)
            .build()

        return when (val result = imageLoader.execute(request)) {
            is SuccessResult -> result.drawable
            is ErrorResult -> throw BannerLoadException(
                BannerAdError(
                    BannerAdError.Code.IMAGE_LOAD,
                    "Image preparation failed: ${result.throwable.message ?: result.throwable.javaClass.simpleName}"
                )
            )
        }
    }
}
