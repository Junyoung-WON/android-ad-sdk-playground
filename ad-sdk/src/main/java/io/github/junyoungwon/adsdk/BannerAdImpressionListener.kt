package io.github.junyoungwon.adsdk

/**
 * [BannerAdView.setImpressionListener]에 등록한 View의 광고가 노출 조건을 처음 충족했을 때 호출하는 콜백을 정의합니다.
 * 콜백은 메인 스레드에서 호출하며, 같은 View에서 adId별로 한 번만 전달합니다.
 * 같은 소재라도 새 adId로 제공된 광고는 별도로 판정합니다. 같은 adId의 재로드로 콜백을 중복 호출하지 않습니다.
 *
 * 조건은 이미지 사각 영역의 50% 이상이 연속 1초 보이는 것입니다. View와 상위 View 및 창이 보이고
 * 창에 포커스가 있어야 합니다. FIT_CENTER 여백은 면적에서 제외하며 다른 View의 임의 가림이나
 * 이미지의 투명 픽셀은 계산하지 않습니다. 조건이 끊기면 이전 시간을 합산하지 않고 다시 측정합니다.
 * View나 상위 View의 alpha가 0이거나 회전이나 배율 변환이 있으면 관찰에서 제외합니다.
 * 메인 스레드 처리에 따라 콜백이 늦어질 수 있으므로 정확히 1초 시점의 전달을 보장하지 않습니다.
 *
 * 광고 교체 후에도 등록을 유지합니다. View에 null을 등록하거나 destroy하면 SDK의 참조를 정리합니다.
 * 리스너 없이 조건을 충족한 과거 이벤트는 나중에 등록해도 소급하지 않습니다.
 * onImpression 호출은 프로젝트의 가시 면적과 연속 시간 조건을 충족했다는 뜻이며 서버 집계나 과금 완료가 아닙니다.
 * 서버 전송은 이 리스너 등록과 독립적으로 실행하며, 전송 응답을 기다리거나 그 결과를 이 콜백으로 전달하지 않습니다.
 * 조건을 충족하지 않은 상태는 대기이며, 이 리스너는 노출 실패나 노출 종료 콜백을 제공하지 않습니다.
 */
public interface BannerAdImpressionListener {
    /**
     * 이 View에서 해당 adId의 광고가 노출 조건을 최초 충족했을 때 호출합니다.
     *
     * @param adInfo 노출 조건을 충족한 광고의 adId와 placementId입니다. 총 가시 시간은 포함하지 않습니다.
     */
    public fun onImpression(adInfo: BannerAdInfo)
}
