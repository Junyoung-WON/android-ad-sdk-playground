package io.github.junyoungwon.adsdk

/**
 * [BannerAdView.show]가 최신 load의 광고를 View에 반영하지 못한 이유다.
 * [BannerAdApplyResult.Failed]와 deprecated된 [BannerAdShowListener.onShowFailed]에서 사용한다.
 * 최초 화면 표시 조건이나 노출 조건을 충족하지 못했다는 오류는 아니다.
 * 기존 광고가 계속 표시 중이어도 새 광고를 반영할 수 없으면 이 오류를 전달한다.
 *
 * @property code show 호출 시 최신 광고를 반영할 수 없는 상태.
 * @property message 해당 상태를 설명하는 문자열.
 * @property loadError SDK가 LOAD_FAILED를 전달할 때 포함하는 원래 로드 실패 원인. 다른 상태에서는 null이다.
 */
public data class BannerAdShowError(
    val code: Code,
    val message: String,
    val loadError: BannerAdError? = null
) {
    /** 광고 반영 시점에 확인한 최신 로드와 View의 상태다. */
    public enum class Code {
        /** 아직 load를 호출하지 않았다. */
        NOT_LOADED,
        /** 최신 load가 진행 중이다. 이전 광고가 남아 있어도 최신 광고를 반영할 수 없다. */
        LOADING,
        /** 최신 load가 실패했다. [BannerAdShowError.loadError]에 원래 로드 실패 원인을 담는다. */
        LOAD_FAILED,
        /** View를 최종 해제했다. 다시 광고를 사용하려면 새 View가 필요하다. */
        DESTROYED
    }
}
