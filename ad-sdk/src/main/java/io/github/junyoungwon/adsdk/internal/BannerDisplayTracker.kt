package io.github.junyoungwon.adsdk.internal

import io.github.junyoungwon.adsdk.BannerAdInfo

/**
 * 한 View에서 adId별 최초 화면 표시 조건 충족을 기록하고 해당 광고 정보를 한 번 반환한다.
 * View가 현재 광고와 가시 조건을 전달하며 이 클래스는 Android 상태 검사나 콜백 호출을 하지 않는다.
 * 시간 측정과 노출 판정은 BannerImpressionTracker의 책임이다. 모든 호출은 메인 스레드에서 수행한다.
 */
internal class BannerDisplayTracker {
    private val displayedAdIds = mutableSetOf<String>()
    private var destroyed = false

    /**
     * 현재 광고가 화면 표시 조건을 처음 충족하면 콜백 호출 전에 이력을 기록하고 정보를 반환한다.
     * 광고가 없거나 조건 미충족, 이미 판정한 adId 또는 해제 상태라면 null이다. null은 실패가 아니다.
     * 같은 adId의 객체나 placementId가 달라도 중복 반환하지 않는다.
     */
    fun observe(adInfo: BannerAdInfo?, visible: Boolean): BannerAdInfo? {
        if (destroyed || adInfo == null || !visible) return null
        return if (displayedAdIds.add(adInfo.adId)) adInfo else null
    }

    /** 최종 해제 후의 반환을 차단하고 이력을 정리한다. 반복 호출은 안전하다. */
    fun destroy() {
        destroyed = true
        displayedAdIds.clear()
    }
}
