package io.github.junyoungwon.adsdk

/**
 * View 반영 결과와 화면 표시 또는 노출 콜백에서 전달하는 광고 식별 정보입니다.
 * 이 데이터 자체가 실제 화면 가시성이나 과금 결과를 뜻하지는 않습니다.
 *
 * [adId]는 서버가 광고 응답마다 발급하는 고유 식별값입니다. 소재가 같아도 새로 제공한 광고는 다른 값을 갖습니다.
 * SDK는 응답값을 그대로 사용하고 한 View에서 같은 adId의 최초 화면 표시와 노출 콜백 중복을 각각 억제합니다.
 *
 * View, Activity와 이미지 자원을 포함하지 않으므로 호스트의 상태 관리 계층에 전달할 수 있습니다.
 * 광고를 다시 표시할 수 있는 핸들이 아니며, 이 정보만으로 새 View에 이미지를 복원할 수는 없습니다.
 *
 * @property adId 서버가 제공한 광고 응답의 고유 ID입니다. 소재 자체의 ID나 SDK가 발급한 요청 번호가 아닙니다.
 * @property placementId 해당 광고를 로드할 때 [BannerAdRequest]에 전달한 앱 내 지면 ID입니다.
 */
data class BannerAdInfo(
    val adId: String,
    val placementId: String
)
