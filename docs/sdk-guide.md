# SDK 사용 가이드

최종 내용 갱신일: 2026-12-01

호스트 앱에서 배너를 로드하고 광고 표시하며 사용을 마치는 방법을 설명합니다. 현재는 저장소 안의 모듈 의존 방식이며 외부 앱의 AAR 연동은 아직 검증하지 않았습니다. 샘플 실행은 [실행 가이드](getting-started.md), 동작 확인은 [테스트 가이드](testing.md), 정확한 계약은 [요구사항](requirements.md)을 참고합니다.

## 기본 연동

호스트 앱에서 `implementation(project(":ad-sdk"))`를 추가합니다. `BannerAdView`를 레이아웃에 배치하고, 아래처럼 메인 스레드에서 호출합니다. 샘플은 높이 100dp의 영역을 사용합니다.

```kotlin
// View 반영 후, 이미지 영역이 일부라도 보인 최초 시점을 관찰합니다.
banner.setDisplayListener { adInfo ->
    displayStatus.text = "최초 화면 표시: ${adInfo.adId}"
}
// 이 View의 모든 광고에 사용합니다. 광고 교체마다 다시 등록하지 않습니다.
banner.setImpressionListener(object : BannerAdImpressionListener {
    override fun onImpression(adInfo: BannerAdInfo) {
        impressionStatus.text = "노출 조건을 충족한 광고: ${adInfo.adId}"
        // 서버 집계나 과금 완료를 뜻하지 않습니다.
    }
})
banner.load(
    BannerAdRequest(
        placementId = "demo-banner",
        serverUrl = "http://127.0.0.1:8080/ads"
    ),
    object : BannerAdLoadListener {
        override fun onLoaded() {
            showButton.isEnabled = true // 이미지 준비 완료. 아직 View에 반영하지 않음.
        }

        override fun onFailed(error: BannerAdError) {
            showButton.isEnabled = false
            status.text = "${error.code}: ${error.message}"
        }
    }
)
showButton.setOnClickListener {
    when (val result = banner.show()) {
        is BannerAdApplyResult.Applied -> {
            status.text = "반영한 광고: ${result.adInfo.adId}"
        }
        is BannerAdApplyResult.Failed -> {
            status.text = "${result.error.code}: ${result.error.message}"
            // 실패해도 이전 광고가 표시 중일 수 있으므로 영역을 숨기지 않습니다.
        }
    }
}
```

## 호출과 수명

- `load()`를 다시 호출하면 이전 작업을 취소하고, 로드는 완료됐지만 아직 View에 반영하지 않은 광고를 버립니다. 이미 표시한 광고는 유지하고 가장 최근에 로드 완료된 광고를 `show()`할 때 교체합니다. 새 로드가 실패해도 기존 광고 표시는 유지합니다.
- `show()`는 마지막 load에서 로드 완료된 광고를 View에 반영하고 `BannerAdApplyResult.Applied(adInfo)` 또는 `Failed(error)`를 동기적으로 반환합니다. 반환값은 실제 가시성이나 노출을 보장하지 않습니다. 반복 show는 매번 반영 결과를 반환합니다.
- 사용을 마칠 때 `destroy()`를 호출합니다. 샘플의 `Activity.onDestroy()`처럼 호스트가 수명을 관리합니다. 반복 해제는 안전하며, 해제 후 `load()`는 무시하고 `show()`는 Failed에 DESTROYED 원인을 담아 반환합니다.
- BannerAdView의 API와 콜백은 메인 스레드에서 사용합니다. 반환 결과의 onAdApplied와 onAdApplyFailed는 호출한 스레드에서 동기 실행합니다. 단순 detach·백그라운드 전환으로 자동 해제·재로드하지 않습니다. 회전으로 Activity가 재생성되면 새 배너를 수동 로드합니다.
- 광고 데이터와 이미지 로드의 각 HTTP 호출은 제한 시간이 5초이며 전체 로드 5초 제한이 아닙니다. SDK의 자동 `load()` 재호출과 광고 캐시는 없습니다. 로드에서는 OkHttp의 기본 연결 복구를 허용하므로 끊긴 연결 등에서 GET이 재시도될 수 있습니다. 노출 전송의 시간 제한과 재시도는 [별도 계약](requirements.md#노출-이벤트-전송--적용)을 따릅니다.
- 응답 형식·오류 분류는 [현재 계약](requirements.md#첫-배너에-적용한-계약), 전체 연동 예시는 [MainActivity](../sample-app/src/main/java/io/github/junyoungwon/androidadsdkplayground/MainActivity.kt)를 참고합니다.

## 반영 결과 처리

광고 반영 오류는 `NOT_LOADED`, `LOADING`, `LOAD_FAILED`, `DESTROYED`로 구분합니다. LOAD_FAILED의 error.loadError에는 원래 로드 실패 원인이 담깁니다. 결과에는 View와 이미지 참조가 없어 Activity나 Fragment가 앱 이벤트로 변환해 ViewModel에 전달할 수 있습니다. 기존 API의 실제 제거와 지원 종료 버전은 아직 정하지 않았습니다.

when 분기 대신 `banner.show().onAdApplied { ... }.onAdApplyFailed { ... }`로 결과를 처리할 수도 있습니다. 이는 이미 반환된 결과를 처리하는 편의 함수이며 이벤트 리스너를 등록하지 않습니다. action의 예외는 그대로 전파하며 뒤의 실패 처리 함수가 잡지 않습니다. 사용 예와 실행 순서 주의사항은 [KDoc](../ad-sdk/src/main/java/io/github/junyoungwon/adsdk/BannerAdApplyResult.kt)을 참고합니다.

## 기존 API에서 이전하기

로드 결과는 `BannerAdLoadListener`로 받습니다. 기존 `BannerAdListener`와 이를 받는 `load`도 동작을 유지하며 WARNING deprecated 상태로 남겼습니다. 기존 리스너는 새 인터페이스를 상속하고, 기존 load는 새 load를 호출합니다. 별도 작업이나 콜백을 추가하지 않습니다.

이전할 때는 `object : BannerAdListener`를 `object : BannerAdLoadListener`로 바꾸고, 리스너를 변수나 클래스에 선언했다면 그 타입도 바꿉니다. `onLoaded()`와 `onFailed(error: BannerAdError)`의 구현은 그대로 사용할 수 있습니다. 오류 타입과 콜백 시점은 이번에 변경하지 않았으며 기존 API의 제거 버전도 정하지 않았습니다.

기존 `show(BannerAdShowListener)`와 `BannerAdShowListener`는 WARNING deprecated 상태로 유지합니다. 기존 코드는 호출 안에서 onShowSuccess 또는 onShowFailed를 전달받으며 의미와 동작은 바뀌지 않습니다. 새 코드는 show()의 반환값을 확인하고, 최초 화면 표시를 구독하려면 setDisplayListener를 등록합니다. onShowSuccess를 onAdDisplayed로 단순 치환하면 동기 반영 결과를 비동기 관찰 이벤트로 바꾸게 되므로 같은 이전 방식이 아닙니다.
