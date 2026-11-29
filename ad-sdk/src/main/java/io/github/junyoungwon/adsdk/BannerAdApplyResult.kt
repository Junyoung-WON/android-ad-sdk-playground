package io.github.junyoungwon.adsdk

/**
 * [BannerAdView.show]가 동기적으로 반환하는 최신 로드 완료 광고의 View 반영 결과입니다.
 * 화면 표시와 노출 조건 충족은 각각 별도 리스너에서 전달합니다.
 * View나 Activity, 이미지 자원을 포함하지 않으므로 호스트는 데이터만 상태 관리 계층에 전달할 수 있습니다.
 * 결과별 처리는 when으로 분기하거나 [onAdApplied]와 [onAdApplyFailed]를 연결해 작성할 수 있습니다.
 */
public sealed interface BannerAdApplyResult {
    /** 이미지와 광고 정보를 View에 반영했습니다. 미부착 또는 숨김 상태에서도 이 결과를 반환할 수 있습니다. */
    public data class Applied(val adInfo: BannerAdInfo) : BannerAdApplyResult

    /** 최신 로드 완료 광고를 반영하지 못했습니다. 이미 반영한 광고가 있다면 유지합니다. */
    public data class Failed(val error: BannerAdShowError) : BannerAdApplyResult
}

/**
 * 이 결과가 [BannerAdApplyResult.Applied]이면 광고 정보를 [action]에 전달합니다.
 * [BannerAdApplyResult.Failed]이면 action을 실행하지 않고 결과를 그대로 반환합니다.
 *
 * 사용 예:
 * ```kotlin
 * banner.show()
 *     .onAdApplied { adInfo ->
 *         println("View 반영 완료: ${adInfo.adId}")
 *     }
 *     .onAdApplyFailed { error ->
 *         println("View 반영 실패: ${error.code}")
 *     }
 * ```
 *
 * 이미 반환된 반영 결과를 처리하는 함수입니다. 광고 로드나 View 반영을 다시 수행하거나
 * 이후의 이벤트를 구독하지 않으며, SDK가 action을 보관하지 않습니다.
 * action은 이 확장함수를 호출한 스레드에서 동기 실행합니다. show 직후 연결하면 메인 스레드에서
 * 실행되지만, 결과를 다른 스레드로 옮긴 뒤 호출하면 그 스레드에서 실행됩니다.
 *
 * 같은 결과에 이 함수를 여러 번 호출하면 호출마다 action을 실행합니다.
 * 이 횟수는 최초 화면 표시나 노출 횟수가 아니며, Applied도 실제 화면 가시성을 보장하지 않습니다.
 * 최초 화면 표시와 노출은 각각 [BannerAdDisplayListener]와 [BannerAdImpressionListener]에서 받습니다.
 *
 * action에서 발생한 예외는 그대로 전파합니다. 뒤에 연결한 [onAdApplyFailed]가 그 예외를 처리하거나
 * Failed 결과로 바꾸지 않습니다. action만 종료하려면 return@onAdApplied를 사용합니다.
 * inline 함수이므로 호출 문맥에 따라 비지역 return으로 바깥 함수를 종료할 수도 있습니다.
 *
 * action은 show가 반환된 뒤 실행되므로 기존 show(listener)의 콜백 중첩 차단 범위 밖입니다.
 * action 안에서 View의 가시성을 변경하면 onAdDisplayed 등의 관찰 콜백이 그 안에서 발생할 수 있습니다.
 * action 종료 후에만 관찰 콜백이 전달된다고 가정하지 않습니다.
 *
 * @param action View 반영에 성공한 경우 광고 정보를 받아 실행할 처리입니다. 이 함수 호출 한 번에 최대 한 번 실행합니다.
 * @return 처리 전과 동일한 결과 객체입니다. action의 반환값으로 결과를 변환하지 않습니다.
 * @throws Throwable action이 던진 예외를 잡지 않고 그대로 전파합니다.
 */
public inline fun BannerAdApplyResult.onAdApplied(action: (BannerAdInfo) -> Unit): BannerAdApplyResult =
    apply {
        if (this is BannerAdApplyResult.Applied) action(adInfo)
    }

/**
 * 이 결과가 [BannerAdApplyResult.Failed]이면 반영 실패 원인을 [action]에 전달합니다.
 * [BannerAdApplyResult.Applied]이면 action을 실행하지 않고 결과를 그대로 반환합니다.
 *
 * 사용 예:
 * ```kotlin
 * banner.show().onAdApplyFailed { error ->
 *     println("최신 광고를 반영하지 못했습니다: ${error.code}")
 *     // 이전에 반영한 광고는 남아 있을 수 있으므로 실패만으로 광고 영역을 숨기지 않습니다.
 * }
 * ```
 *
 * 현재 반환된 실패 결과를 처리하며 이후 로드나 반영 결과를 기다리는 리스너를 등록하지 않습니다.
 * SDK가 action을 보관하거나 스레드를 전환하지 않습니다. action은 이 확장함수를 호출한 스레드에서
 * 동기 실행하며, 같은 결과에 여러 번 호출하면 호출마다 실행합니다.
 *
 * 이 함수는 try/catch가 아닙니다. 앞선 [onAdApplied] 등의 처리에서 예외가 발생하면 이 호출까지
 * 도달하지 않습니다. 이 action에서 발생한 예외도 그대로 전파합니다.
 * action만 종료하려면 return@onAdApplyFailed를 사용합니다. inline 함수이므로 호출 문맥에 따라
 * 비지역 return으로 바깥 함수를 종료할 수도 있습니다.
 *
 * action은 show 처리 밖에서 실행되므로 View 상태를 변경하는 동안 관찰 콜백이 발생할 수 있습니다.
 * 기존 show(listener)의 콜백 중첩 차단과 같은 순서를 보장하지 않습니다.
 *
 * 두 확장함수 중 한쪽만 사용해도 컴파일됩니다. 성공과 실패를 모두 처리해야 한다면
 * [onAdApplied]와 함께 사용하거나 결과를 when으로 분기합니다.
 *
 * @param action 최신 광고를 반영하지 못한 경우 원인을 받아 실행할 처리입니다. 기존 광고의 제거를 뜻하지 않습니다.
 * @return 처리 전과 동일한 결과 객체입니다. 실패 원인을 소비하거나 다른 결과로 변환하지 않습니다.
 * @throws Throwable action이 던진 예외를 잡지 않고 그대로 전파합니다.
 */
public inline fun BannerAdApplyResult.onAdApplyFailed(action: (BannerAdShowError) -> Unit): BannerAdApplyResult =
    apply {
        if (this is BannerAdApplyResult.Failed) action(error)
    }
