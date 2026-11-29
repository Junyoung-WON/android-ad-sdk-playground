package io.github.junyoungwon.adsdk

/**
 * 한 번의 [BannerAdView.load]가 완료되지 못한 원인을 담는 로드 전용 오류입니다.
 * 잘못된 입력과 광고 데이터 요청의 실패를 구분하고, 이미지를 다운로드하거나 디코딩하다 실패한 경우도 담습니다.
 * 이미지 준비가 실패하면 광고 데이터 요청이 성공했어도 로드는 실패입니다.
 *
 * [BannerAdLoadListener.onFailed]로 전달하며, 이후 광고 반영도 실패하면
 * [BannerAdShowError.loadError]에서 같은 로드 실패 원인을 확인할 수 있습니다.
 * 새 로드의 실패가 이전에 View에 반영한 광고의 제거를 뜻하지는 않습니다.
 * 요청 교체나 destroy에 의한 취소 자체는 이 오류의 콜백으로 전달하지 않습니다.
 *
 * @property code 실패가 발생한 단계와 원인입니다. 호스트의 오류별 처리는 이 값으로 구분합니다.
 * @property message 원인을 설명하는 문자열입니다.
 */
public data class BannerAdError(val code: Code, val message: String) {
    /** 광고 데이터 요청과 이미지 준비를 포함한 로드 과정의 실패 분류입니다. */
    public enum class Code {
        /** 지면 ID가 비어 있거나 광고 데이터 요청 주소가 올바른 절대 HTTP(S) 주소가 아닙니다. */
        INVALID_REQUEST,
        /** 광고 데이터 요청이 HTTP 204로 끝나 제공할 광고가 없습니다. 통신 장애와 구분합니다. */
        NO_FILL,
        /** 광고 데이터 요청에서 시간 초과로 분류되지 않은 I/O 통신 오류가 발생했습니다. */
        NETWORK,
        /** 광고 데이터 요청에서 시간 초과로 분류된 I/O 오류가 발생했습니다. 전체 로드 시간 제한을 뜻하지 않습니다. */
        TIMEOUT,
        /** 광고 데이터 요청의 최종 HTTP 상태가 200 또는 204가 아닙니다. */
        HTTP_ERROR,
        /** 광고 응답이 크기 제한을 넘거나 JSON과 필수 필드인 adId 또는 imageUrl을 검증하지 못했습니다. */
        INVALID_RESPONSE,
        /** 이미지 요청이나 디코딩이 실패했습니다. 이미지 요청의 HTTP 오류와 통신 오류도 이 코드에 포함합니다. */
        IMAGE_LOAD
    }
}
