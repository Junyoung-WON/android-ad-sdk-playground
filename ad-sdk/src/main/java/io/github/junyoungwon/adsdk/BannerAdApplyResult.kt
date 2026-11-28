package io.github.junyoungwon.adsdk

/**
 * [BannerAdView.show]가 동기적으로 반환하는 최신 로드 완료 광고의 View 반영 결과다.
 * 화면 표시와 노출 조건 충족은 각각 별도 리스너에서 전달한다.
 * View나 Activity, 이미지 자원을 포함하지 않으므로 호스트는 데이터만 상태 관리 계층에 전달할 수 있다.
 */
public sealed interface BannerAdApplyResult {
    /** 이미지와 광고 정보를 View에 반영했다. 미부착 또는 숨김 상태에서도 이 결과를 반환할 수 있다. */
    public data class Applied(val adInfo: BannerAdInfo) : BannerAdApplyResult

    /** 최신 로드 완료 광고를 반영하지 못했다. 이미 반영한 광고가 있다면 유지한다. */
    public data class Failed(val error: BannerAdShowError) : BannerAdApplyResult
}
