package io.github.junyoungwon.adsdk

/**
 * 기존 연동 코드에서 한 번의 광고 로드 결과를 전달받는 리스너입니다.
 * 새 코드에서는 역할이 이름에 드러나는 [BannerAdLoadListener]를 사용합니다.
 *
 * 기존 메서드와 콜백의 의미는 유지합니다. 이 리스너도 새 로드 리스너의 계약을 따르며,
 * 이미지 준비까지 완료해야 성공하고 요청이 교체되거나 해제되면 늦은 결과를 전달하지 않습니다.
 * 인터페이스 이름을 이전해도 onLoaded와 onFailed의 구현은 그대로 사용할 수 있습니다.
 */
@Deprecated(
    message = "로드 결과는 BannerAdLoadListener로 받으세요. 콜백 메서드와 동작은 동일합니다.",
    replaceWith = ReplaceWith("BannerAdLoadListener", "io.github.junyoungwon.adsdk.BannerAdLoadListener"),
    level = DeprecationLevel.WARNING
)
public interface BannerAdListener : BannerAdLoadListener {
    /** 이미지 준비까지 완료했습니다. 광고를 표시하려면 [BannerAdView.show]를 별도로 호출합니다. */
    public override fun onLoaded()

    /** 이번 요청의 로드 실패를 전달합니다. 이미 View에 반영한 광고는 유지합니다. */
    public override fun onFailed(error: BannerAdError)
}
