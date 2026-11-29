package io.github.junyoungwon.adsdk.internal

import io.github.junyoungwon.adsdk.BannerAdError
import io.github.junyoungwon.adsdk.BannerAdLoadListener
import io.github.junyoungwon.adsdk.BannerAdRequest
import io.github.junyoungwon.adsdk.BannerAdShowError
import io.github.junyoungwon.adsdk.BannerAdShowError.Code
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * 광고 데이터 처리나 이미지 준비의 예상한 실패를 [BannerLoadSession]까지 전달하는 내부 예외입니다.
 * 세션이 [error]를 로드 실패 콜백과 이후 광고 반영 오류에 연결합니다. 취소나 호스트 콜백의 예외와 구분합니다.
 */
internal class BannerLoadException(val error: BannerAdError) : Exception(error.message)

/**
 * 한 배너의 최신 로드 작업과 로드 완료된 광고를 관리합니다. 모든 메서드는 메인 스레드에서 호출합니다.
 *
 * 새 [load]는 이전 job을 취소하고 보관한 광고를 비웁니다. 취소 확인과 요청 세대 비교로 이전 작업의
 * 늦게 도착한 성공 또는 실패 콜백을 차단합니다. 최신 작업이 완료되면 광고를 보관한 뒤 로드 리스너를 호출합니다.
 *
 * [bindPrepared]는 보관한 광고를 호출자에게 전달할 뿐 Android View에 직접 반영하지 않습니다.
 * 이미 View에 반영된 광고는 호출자가 별도로 참조하므로 재로드로 이 세션의 보관값을 비워도 유지할 수 있습니다.
 * 전달한 광고를 소비하거나 자동 해제하지 않으므로 같은 광고를 여러 번 반영할 수 있습니다.
 *
 * @param scope 소유자가 공급하는 메인 스레드 scope입니다. 세션은 자신의 로드 job만 취소하고 scope 전체는 취소하지 않습니다.
 * @param prepare 광고 요청과 이미지 준비를 수행해 광고를 반환하는 함수입니다. 실행은 scope에서 시작하며
 * 세션이 별도 dispatcher로 전환하지 않습니다. 실패는 [BannerLoadException]으로 전달하고 취소는 전파합니다.
 * @param T 호출자가 보관과 View 반영에 사용하는 로드 완료 광고의 타입입니다. 이미지 등 자원의 최종 정리는 호출자 책임입니다.
 */
internal class BannerLoadSession<T : Any>(
    private val scope: CoroutineScope,
    private val prepare: suspend (BannerAdRequest) -> T
) {
    private var generation = 0L
    private var job: Job? = null
    private var prepared: T? = null
    private var destroyed = false
    private var unavailable = BannerAdShowError(Code.NOT_LOADED, "광고를 먼저 로드해주세요.")

    /**
     * 최신 광고의 로드를 시작합니다. 이전 작업과 보관값을 무효화하되 호출자가 표시 중인 광고는 건드리지 않습니다.
     * 완료 뒤 최신 요청임을 확인하고 광고 보관 또는 사용 불가 상태를 갱신한 후 리스너를 호출합니다.
     * 새 요청으로 교체하거나 해제로 취소한 작업의 콜백은 전달하지 않습니다. 해제 뒤의 load 호출도 무시합니다.
     * 리스너의 예외를 로드 실패로 변환하지 않습니다.
     */
    fun load(request: BannerAdRequest, listener: BannerAdLoadListener) {
        if (destroyed) return

        val current = ++generation
        job?.cancel()
        prepared = null
        unavailable = BannerAdShowError(Code.LOADING, "최신 광고를 준비하고 있습니다.")

        // 콜백에서 load나 destroy로 재진입할 수 있으므로 job을 보관한 뒤 실행한다.
        val next = scope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                prepare(request)
            } catch (failure: BannerLoadException) {
                ensureActive()
                if (!destroyed && current == generation) {
                    unavailable = BannerAdShowError(Code.LOAD_FAILED, "최신 광고 로드가 실패했습니다.", failure.error)
                    listener.onFailed(failure.error)
                }
                return@launch
            }
            ensureActive()
            if (destroyed || current != generation) return@launch
            prepared = result
            listener.onLoaded()
        }
        job = next
        next.start()
    }

    /**
     * 최신 로드 완료 광고가 있으면 render, 없으면 onUnavailable을 호출 안에서 한 번 실행합니다.
     * 새 로드를 시작하거나 광고를 소비하지 않습니다. 호출자 콜백의 예외는 그대로 전파합니다.
     *
     * @param render 보관한 광고를 실제 View에 반영할 호출자의 처리입니다.
     * @param onUnavailable 아직 로드하지 않았거나 로드 중인 상태, 로드 실패 또는 최종 해제를 전달받는 처리입니다.
     */
    fun bindPrepared(render: (T) -> Unit, onUnavailable: (BannerAdShowError) -> Unit) {
        val banner = prepared
        if (banner == null) {
            onUnavailable(unavailable)
            return
        }
        render(banner)
    }

    /**
     * 자신의 job을 취소하고 보관 광고 참조를 비우는 최종 해제입니다. 반복 호출은 안전합니다.
     * 이후 load는 무시하고 bindPrepared는 DESTROYED를 전달합니다.
     * 공급받은 scope는 호출자가 취소합니다. 이미 반영한 광고와 HTTP 클라이언트, 이미지 로더도 호출자가 정리합니다.
     */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        generation++
        job?.cancel()
        job = null
        prepared = null
        unavailable = BannerAdShowError(Code.DESTROYED, "해제한 배너는 표시할 수 없습니다.")
    }
}
