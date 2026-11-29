package io.github.junyoungwon.adsdk

/**
 * 이번 show 호출의 광고 표시 성공 또는 실패를 메인 스레드에서 전달받습니다.
 * 콜백은 show가 반환되기 전에 한 번 호출됩니다. SDK는 이 리스너를 멤버 변수에 저장하거나
 * 이후의 화면 표시나 노출 이벤트 구독자로 등록하지 않습니다. 다음 show 호출에도 리스너를 전달해야 합니다.
 *
 * 새 코드에서는 [BannerAdApplyResult]로 반영 결과를 처리합니다. [BannerAdDisplayListener]는
 * 이후의 최초 화면 표시 조건을 관찰하므로 onShowSuccess와 시점과 의미가 같은 대체 콜백이 아닙니다.
 */
@Deprecated("View 반영 결과는 BannerAdView.show()의 반환값으로 확인하고 최초 화면 표시는 setDisplayListener로 구독하세요.")
public interface BannerAdShowListener {
    /** 마지막 load에서 로드 완료된 광고의 이미지를 View에 반영했습니다. 실제 가시성이나 노출을 보장하지 않습니다. */
    public fun onShowSuccess(adInfo: BannerAdInfo)

    /** 이번 호출에서 가장 최근에 로드 완료된 광고를 반영하지 못했습니다. 기존 광고 표시는 유지합니다. */
    public fun onShowFailed(error: BannerAdShowError)
}
