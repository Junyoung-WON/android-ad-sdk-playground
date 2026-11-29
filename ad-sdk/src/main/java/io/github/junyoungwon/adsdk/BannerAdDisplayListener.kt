package io.github.junyoungwon.adsdk

/**
 * [BannerAdView.setDisplayListener]에 등록해 최초 화면 표시 이벤트를 받습니다.
 * View 부착과 가시성, 창 포커스를 만족하고 이미지 영역이 일부라도 보이면 시간 대기 없이 판정합니다.
 * 한 View의 수명 동안 adId별 최초 한 번이며, 재등장이나 현재 가시 상태를 계속 전달하는 리스너가 아닙니다.
 *
 * 콜백은 show가 반환된 뒤 메인 스레드에서 전달합니다. 기존 show(listener)의 결과 콜백 안에서도 호출하지 않습니다.
 * 리스너가 없어도 판정 이력을 기록하며 나중에 등록한 리스너에 과거 이벤트를 소급하지 않습니다.
 * 광고 교체 후에도 등록을 유지하고 null 등록 또는 destroy로 해제합니다.
 * 최종 픽셀 출력, 다른 View의 임의 가림, 실제 시청이나 서버 집계는 보장하지 않습니다.
 */
public fun interface BannerAdDisplayListener {
    /**
     * 이 View에서 해당 adId의 광고가 최초 화면 표시 조건을 충족했을 때 호출합니다.
     *
     * @param adInfo 조건을 충족한 광고 정보입니다. onImpression의 50%와 연속 1초 조건 충족을 뜻하지 않습니다.
     */
    public fun onAdDisplayed(adInfo: BannerAdInfo)
}
