package io.github.junyoungwon.adsdk

/**
 * [BannerAdView.load]에 전달하는 한 번의 이미지 배너 광고 요청입니다.
 * 이 객체를 생성하는 것만으로 통신하지 않으며, 입력 검증은 로드 과정에서 수행합니다.
 *
 * SDK는 [serverUrl]의 placementId 쿼리를 [placementId]로 설정하고 나머지 쿼리는 유지합니다.
 * 빈 지면 ID나 절대 HTTP(S) 주소가 아닌 URL은 [BannerAdError.Code.INVALID_REQUEST]로 전달합니다.
 *
 * @property placementId 광고를 요청하는 앱 내 지면의 ID입니다. 서버가 응답에 발급하는 광고 adId와 다릅니다.
 * @property serverUrl 광고 데이터 응답을 받는 완전한 HTTP(S) 주소입니다. 이미지 파일의 주소가 아닙니다.
 */
public data class BannerAdRequest(
    val placementId: String,
    val serverUrl: String
)
