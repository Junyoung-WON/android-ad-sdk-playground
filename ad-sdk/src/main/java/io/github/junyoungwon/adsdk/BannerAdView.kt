package io.github.junyoungwon.adsdk

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.MainThread
import coil.ImageLoader
import io.github.junyoungwon.adsdk.internal.BannerDisplayTracker
import io.github.junyoungwon.adsdk.internal.BannerHttpSource
import io.github.junyoungwon.adsdk.internal.BannerImageLoader
import io.github.junyoungwon.adsdk.internal.BannerImpressionTracker
import io.github.junyoungwon.adsdk.internal.BannerImpressionDelivery
import io.github.junyoungwon.adsdk.internal.BannerLoadSession
import io.github.junyoungwon.adsdk.internal.visibleImageFraction
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient

/**
 * 광고 로드와 광고 표시 시점을 분리해 사용하는 이미지 배너 View입니다.
 *
 * [load]는 광고 데이터와 이미지 준비를 완료하고, [show]는 로드 완료된 광고를 View에 반영합니다.
 * 로드 완료와 광고 표시 성공은 실제 화면 가시성이나 노출 조건 충족을 보장하지 않습니다.
 * 재로드 중에도 기존 광고를 유지하고, 새로 로드 완료된 광고를 show할 때 교체합니다.
 *
 * [show]의 반환값은 동기적인 View 반영 결과입니다. [setDisplayListener]는 이미지 영역이 일부라도
 * 보이는 최초 화면 표시 조건을 관찰해 adId별 한 번 onAdDisplayed를 호출합니다.
 *
 * [setImpressionListener]로 onImpression 콜백을 받을 리스너를 등록합니다. 창에 포커스가 있고 이미지 면적의 50% 이상이
 * 연속 1초 보이면 이 View에서 adId별로 onImpression 콜백을 한 번 호출합니다.
 * 같은 소재라도 새 adId로 제공된 광고는 별도로 판정하며, 같은 adId의 재로드나 반복 show로 콜백을 중복 호출하지 않습니다.
 * 면적은 사각형의 클리핑을 기준으로 하며,
 * 다른 View의 임의 가림이나 투명 픽셀까지 측정하는 공인 측정 구현은 아닙니다.
 * 서버가 impressionUrl을 제공하면 조건을 충족한 광고의 노출 이벤트를 별도로 전송합니다.
 * onImpression은 서버 응답을 기다리지 않으며 전송 실패가 광고 로드나 반영 실패로 바뀌지 않습니다.
 * 총 가시 시간 집계와 실제 과금은 제공하지 않습니다.
 *
 * 로드 상태와 시간 판정은 내부 객체에 위임하며, 이 View가 이미지 반영과 화면 상태 관찰,
 * 검사 예약과 콜백 순서를 연결합니다. 이 클래스가 제공하는 SDK 메서드와 리스너 콜백은 메인 스레드에서 사용합니다.
 * 메서드를 다른 스레드에서 호출하면 IllegalStateException을 던집니다.
 * 반환 결과의 [onAdApplied]와 [onAdApplyFailed]는 View 메서드가 아니며 호출한 스레드에서 동기 실행합니다.
 *
 * 호스트는 사용 종료 시 [destroy]를 호출합니다. 예를 들어 Activity.onDestroy에서 해제합니다.
 * 단순 detach나 백그라운드 전환은 최종 해제와 다르며 자동 재로드하지 않습니다.
 * 관찰이 중단되면 연속 시간은 초기화하지만 광고를 유지하고, 최초 화면 표시 이력과 노출 판정 이력도 유지합니다.
 * 이 View가 생성한 scope, HTTP client와 Coil ImageLoader의 최종 정리도 destroy에서 수행합니다.
 * 내부 Source와 Loader는 이 자원을 전달받아 사용하며, 로드 세션과 View가 같은 광고 객체를 함께 참조할 수 있습니다.
 * 이미 발생한 노출의 전송은 별도 송신자가 자원을 소유하므로 이 View를 해제해도 제한 시간까지 계속합니다.
 */
public class BannerAdView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = OkHttpClient.Builder()
        .callTimeout(5, TimeUnit.SECONDS)
        // 각 HTTP 호출의 제한 시간 안에서, 끊긴 풀 연결 등에 대한 OkHttp의 기본 복구를 허용한다.
        .retryOnConnectionFailure(true)
        .build()
    private val imageLoader = ImageLoader.Builder(context.applicationContext)
        .okHttpClient(client)
        .memoryCache(null)
        .diskCache(null)
        .build()
    // 광고 서버와 통신하고 응답을 검증한다.
    private val source = BannerHttpSource(client)
    // 이미지 다운로드와 디코딩을 담당한다.
    private val images = BannerImageLoader(context, imageLoader)
    // 최신 요청의 상태와 로드 완료된 광고를 보관한다. 현재 View의 광고와 수명이 다르다.
    private val session = BannerLoadSession<PreparedBanner>(scope) { request ->
        val creative = source.fetch(request)
        val drawable = images.prepare(creative)
        PreparedBanner(BannerAdInfo(creative.adId, request.placementId), drawable, creative.impressionUrl)
    }
    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.adsdk_banner_description)
    }
    private val badge = TextView(context).apply {
        text = context.getString(R.string.adsdk_ad_label)
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.DKGRAY)
        textSize = 12f
        val padding = (4 * resources.displayMetrics.density).toInt()
        setPadding(padding, 0, padding, 0)
        visibility = View.GONE
    }
    private var destroyed = false
    // 세션의 최신 로드 광고(B)와 별개로, 현재 View에 반영된 광고(A)를 관찰한다.
    private val impressions = BannerImpressionTracker(SystemClock::uptimeMillis)
    private val displays = BannerDisplayTracker()
    private var displayedAd: PreparedBanner? = null
    private var impressionListener: BannerAdImpressionListener? = null
    private var displayListener: BannerAdDisplayListener? = null
    private var trackingReady = false
    // 반영과 기존 결과 콜백 처리 중에는 화면 표시 및 노출 콜백을 중첩 호출하지 않는다.
    private var showCallbackDepth = 0
    private var displayCallbackDepth = 0
    private var observedTree: ViewTreeObserver? = null
    private val visibilityCheck = Runnable { checkVisibility() }
    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        checkVisibility()
        true
    }
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener { checkVisibility() }
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { checkVisibility() }

    init {
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(badge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        trackingReady = true
    }

    /**
     * 이 View의 광고가 노출 조건을 최초 충족했을 때 onImpression 콜백을 호출할 리스너를 등록하거나 교체합니다.
     * 광고 교체 후에도 유지하므로 load/show 전에 한 번 등록해 사용할 수 있습니다.
     *
     * 리스너가 없어도 노출 판정 이력은 유지합니다. 나중에 등록한 리스너에 과거 이벤트를
     * 소급하지 않으며, 등록 교체로 같은 adId의 onImpression 콜백을 다시 호출하지 않습니다.
     * [destroy] 이후 등록은 무시합니다.
     *
     * 판정 조건과 측정 범위는 [BannerAdImpressionListener]를 따릅니다.
     * 이 등록은 로드 결과를 받을 [BannerAdLoadListener]와 독립적입니다.
     *
     * @param listener 메인 스레드에서 호출할 노출 리스너입니다. null이면 SDK가 보관한 참조를 해제합니다.
     * @throws IllegalStateException 메인 스레드가 아닌 곳에서 호출하면 발생합니다.
     */
    @MainThread
    public fun setImpressionListener(listener: BannerAdImpressionListener?) {
        requireMainThread()
        if (destroyed) return
        impressionListener = listener
    }

    /**
     * [BannerAdDisplayListener]를 이 View에 등록하거나 교체합니다. load/show 전에 한 번 등록해 사용할 수 있습니다.
     * 이미지 일부가 보이는 최초 화면 표시 조건을 충족하면 메인 스레드에서 onAdDisplayed를 호출합니다.
     * View 반영 성공이나 [setImpressionListener]가 면적과 시간으로 판정하는 노출과는 별도 이벤트입니다.
     *
     * 광고 교체 후에도 등록을 유지합니다. 리스너 없이 이미 판정한 이벤트는 소급하지 않으며,
     * 같은 adId의 숨김 후 복귀나 반복 show로 추가 호출하지 않습니다. [destroy] 이후 등록은 무시합니다.
     *
     * @param listener 최초 화면 표시 이벤트를 받을 리스너입니다. null이면 SDK가 보관한 참조를 해제합니다.
     * @throws IllegalStateException 메인 스레드가 아닌 곳에서 호출하면 발생합니다.
     */
    @MainThread
    public fun setDisplayListener(listener: BannerAdDisplayListener?) {
        requireMainThread()
        if (destroyed) return
        displayListener = listener
    }

    /**
     * 최신 로드 완료 광고의 이미지와 정보를 View에 반영하고 결과를 동기적으로 반환합니다.
     * 반영 실패 시 기존 광고는 유지합니다. 미부착이나 숨김 상태의 반영도 가능합니다.
     * 반환값은 화면 표시나 노출 조건 충족을 보장하지 않습니다.
     * 최초 화면 표시는 [setDisplayListener], 노출 조건 충족은 [setImpressionListener]로 구독합니다.
     * 새 load 없이 반복 호출하면 같은 광고로 Applied를 다시 반환하지만,
     * 같은 adId의 화면 표시 및 노출 이력을 초기화하지 않습니다. 새 로드나 다운로드를 시작하지 않습니다.
     *
     * @return 반영에 성공하면 [BannerAdApplyResult.Applied]를 반환합니다. 최신 광고를 반영할 수 없으면
     * [BannerAdApplyResult.Failed]에 [BannerAdShowError.Code]로 구분한 원인을 담습니다.
     * @throws IllegalStateException 메인 스레드가 아닌 곳에서 호출하면 발생합니다. Failed 결과로 변환하지 않습니다.
     */
    @MainThread
    public fun show(): BannerAdApplyResult = runShowOperation { applyLatestBanner() }

    /**
     * 광고 데이터 요청과 이미지 다운로드, 디코딩을 시작합니다. 모두 완료하면 onLoaded 콜백을 호출합니다.
     * 로드 완료된 광고의 실제 View 반영은 [show]에서 수행합니다.
     *
     * 새 호출은 이전 작업을 취소하고 이전에 로드 완료된 광고를 무효화합니다.
     * 이미 View에 반영된 광고와 그 노출 관찰은 유지하며, 새 로드가 실패해도 제거하지 않습니다.
     * 교체나 해제로 취소된 요청의 늦은 결과 콜백은 전달하지 않습니다. [destroy] 이후 호출은 무시합니다.
     * 입력 검증 실패와 이미지 준비 실패를 포함한 원인은 [BannerAdLoadListener.onFailed]로 전달합니다.
     * 로드 작업이 완료를 기다리는 동안 리스너를 참조할 수 있지만, View의 지속적인 이벤트 리스너로 등록하지는 않습니다.
     *
     * @param request 광고 지면과 서버 주소를 담은 요청입니다.
     * @param listener 이번 요청의 로드 성공 또는 실패를 메인 스레드에서 전달받을 리스너입니다.
     * @throws IllegalStateException 메인 스레드가 아닌 곳에서 호출하면 발생합니다.
     */
    @MainThread
    public fun load(request: BannerAdRequest, listener: BannerAdLoadListener) {
        requireMainThread()
        if (destroyed) return
        session.load(request, listener)
    }

    /**
     * 기존 [BannerAdListener]를 받는 로드 경로입니다. 새 코드에서는 [BannerAdLoadListener]를 사용합니다.
     * 리스너를 새 타입으로 전달해 같은 로드 구현을 호출하며, 결과를 변환하거나 콜백을 추가하지 않습니다.
     * 요청 교체와 해제, 메인 스레드 검사도 새 load와 같은 계약을 따릅니다.
     */
    @Deprecated(
        message = "BannerAdLoadListener를 받는 load를 사용하세요. 리스너 선언을 새 타입으로 이전할 수 있습니다.",
        level = DeprecationLevel.WARNING
    )
    @Suppress("DEPRECATION")
    @MainThread
    public fun load(request: BannerAdRequest, listener: BannerAdListener) {
        load(request, listener as BannerAdLoadListener)
    }

    /**
     * 가장 최근에 로드 완료된 광고를 반영하고, 호출 안에서 결과 콜백 하나를 메인 스레드로 전달합니다.
     * 새 광고가 아직 로드 중이거나 로드에 실패했다면 onShowFailed 콜백을 호출하고 기존 광고를 유지합니다.
     * 새 load 없이 반복 호출하면 같은 광고를 반영하고 매번 onShowSuccess 콜백을 호출합니다.
     *
     * 성공은 이미지와 광고 라벨을 View에 설정했다는 의미입니다. 미부착 상태에서도 성공할 수 있으며,
     * 노출 조건 충족 여부는 별도로 관찰합니다. 같은 광고의 반복 show는 노출 시간을 초기화하거나
     * 이미 판정한 adId의 onImpression 콜백을 다시 호출하지 않습니다.
     * View 반영 결과는 인자 없는 show의 [BannerAdApplyResult]로 이전할 수 있습니다.
     * onShowSuccess를 onAdDisplayed로 단순 교체하면 동기 반영 결과를 이후의 관찰 이벤트로 바꾸므로 같은 동작이 아닙니다.
     *
     * @param listener 이번 호출의 광고 표시 결과를 받을 리스너입니다. SDK는 이후 이벤트를 위해 보관하지 않습니다.
     * @throws IllegalStateException 메인 스레드가 아닌 곳에서 호출하면 발생합니다.
     */
    @Deprecated(
        "View 반영 결과는 show()의 반환값으로 확인하고 최초 화면 표시는 setDisplayListener로 구독하세요.",
        level = DeprecationLevel.WARNING
    )
    @Suppress("DEPRECATION")
    @MainThread
    public fun show(listener: BannerAdShowListener) {
        runShowOperation {
            when (val result = applyLatestBanner()) {
                is BannerAdApplyResult.Applied -> listener.onShowSuccess(result.adInfo)
                is BannerAdApplyResult.Failed -> listener.onShowFailed(result.error)
            }
        }
    }

    /** 기존 동기 콜백과 새 반환 API가 동일한 반영 로직을 사용합니다. */
    private fun applyLatestBanner(): BannerAdApplyResult {
        // bindPrepared는 두 콜백 중 하나를 호출 안에서 정확히 한 번 실행한다.
        lateinit var result: BannerAdApplyResult
        session.bindPrepared(
            render = { prepared ->
                bindBanner(prepared)
                result = BannerAdApplyResult.Applied(prepared.info)
            },
            onUnavailable = { result = BannerAdApplyResult.Failed(it) }
        )
        return result
    }

    /** 반영과 기존 결과 콜백 처리가 끝난 후 화면 조건 검사를 예약합니다. */
    private inline fun <T> runShowOperation(block: () -> T): T {
        requireMainThread()
        showCallbackDepth++
        return try {
            block()
        } finally {
            showCallbackDepth--
            if (showCallbackDepth == 0 && !destroyed) post(visibilityCheck)
        }
    }

    /**
     * 이 View의 사용을 최종 종료합니다. 반복 호출은 안전하며 해제한 View는 재사용할 수 없습니다.
     * 로드 작업과 화면 관찰, 예약 검사를 중단합니다. Session과 View의 광고 참조, 이미지와 광고 라벨,
     * 최초 화면 표시 이력과 노출 판정 이력을 비우고 두 리스너의 참조를 정리합니다.
     * 소유한 scope를 취소하고 Coil ImageLoader를 종료합니다. HTTP client의 연결 풀을 정리하고 실행기를 종료합니다.
     * 이후 load와 리스너 등록은 무시하며 show는 [BannerAdShowError.Code.DESTROYED]를 전달합니다.
     * 이미 발생해 전송을 시작한 노출 이벤트는 별도 자원을 사용해 제한 시간까지 처리합니다. 새 노출 관찰은 중단합니다.
     * 참조 정리는 Bitmap 등의 메모리가 즉시 회수된다는 보장은 아닙니다.
     *
     * @throws IllegalStateException 메인 스레드가 아닌 곳에서 호출하면 발생합니다.
     */
    @MainThread
    public fun destroy() {
        requireMainThread()
        if (destroyed) return
        destroyed = true
        stopVisibilityObservation()
        impressions.destroy()
        displays.destroy()
        displayListener = null
        impressionListener = null
        displayedAd = null
        session.destroy()
        scope.cancel()
        clearImage()
        imageLoader.shutdown()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    /** 현재 광고 정보와 이미지, Tracker의 판정 대상을 함께 바꿉니다. 외부 콜백은 호출하지 않습니다. */
    private fun bindBanner(prepared: PreparedBanner) {
        displayedAd = prepared
        impressions.setAd(prepared.info)
        image.setImageDrawable(prepared.drawable)
        badge.visibility = View.VISIBLE
    }

    private fun clearImage() {
        image.setImageDrawable(null)
        badge.visibility = View.GONE
    }

    private fun requireMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "BannerAdView requires the main thread" }
    }

    /** 화면에 부착되면 관찰자를 등록하고 현재 광고의 조건을 확인합니다. 로드를 시작하지는 않습니다. */
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!trackingReady || destroyed) return
        observedTree = viewTreeObserver.also {
            it.addOnPreDrawListener(preDrawListener)
            it.addOnScrollChangedListener(scrollListener)
            it.addOnGlobalLayoutListener(layoutListener)
        }
        checkVisibility()
    }

    /** 관찰을 중단하되 광고와 노출 이력은 유지합니다. 재부착되면 연속 시간을 새로 측정합니다. */
    override fun onDetachedFromWindow() {
        if (trackingReady) {
            stopVisibilityObservation()
        }
        super.onDetachedFromWindow()
    }

    /** 포커스 상실과 복귀를 시간 판정에 반영합니다. */
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        checkVisibility()
    }

    /** 창이 숨겨지거나 다시 보이면 조건을 재확인합니다. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        checkVisibility()
    }

    /** 이 View나 상위 View의 가시성 변경을 반영합니다. */
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        checkVisibility()
    }

    /**
     * 화면 표시와 노출 조건을 각각 판정합니다. 최초 화면 표시 콜백이 있다면 먼저 전달하고,
     * 다음 검사에서 현재 광고와 가시 조건을 다시 읽어 노출 시간을 측정합니다.
     * show 처리나 화면 표시 콜백 안에는 관찰 콜백을 중첩하지 않습니다. 노출 콜백 뒤에는 상태를 쓰지 않습니다.
     */
    private fun checkVisibility() {
        // View 생성자에서 visibility 콜백이 올 수도 있으므로 필드 초기화 전에는 접근하지 않는다.
        if (!trackingReady || destroyed) return
        removeCallbacks(visibilityCheck)
        val fraction = image.visibleImageFraction()
        val eligible = displayedAd != null && fraction >= 0.5f
        if (showCallbackDepth > 0 || displayCallbackDepth > 0) {
            if (!eligible) impressions.stopObserving()
            return
        }
        val firstDisplayed = displays.observe(displayedAd?.info, fraction > 0f)
        val listener = displayListener
        if (firstDisplayed != null && listener != null) {
            // 검사 예약을 먼저 한다. 콜백에서 destroy하면 예약을 제거하고, 광고를 바꾸면 다음 검사에서 새 광고를 읽는다.
            post(visibilityCheck)
            displayCallbackDepth++
            try {
                listener.onAdDisplayed(firstDisplayed)
            } finally {
                displayCallbackDepth--
            }
            return
        }
        val qualifiedAd = impressions.observe(eligible)
        impressions.remainingMillis()?.let { postDelayed(visibilityCheck, it) }
        // 이후 상태를 덮어쓰지 않아 콜백 안에서 show/load/destroy할 수 있다.
        if (qualifiedAd != null) {
            // 호스트가 콜백 안에서 destroy하거나 다른 광고를 show하기 전에 현재 광고의 주소를 확보한다.
            BannerImpressionDelivery.enqueue(qualifiedAd, displayedAd?.impressionUrl)
            impressionListener?.onImpression(qualifiedAd)
        }
    }

    /** 화면 관찰과 예약 작업을 함께 중단합니다. 광고 정보와 이미 판정한 adId 이력은 보존합니다. */
    private fun stopVisibilityObservation() {
        removeVisibilityObservers()
        removeCallbacks(visibilityCheck)
        impressions.stopObserving()
    }

    /** 등록할 때 보관한 ViewTreeObserver에서 동일한 관찰자를 해제합니다. */
    private fun removeVisibilityObservers() {
        observedTree?.takeIf { it.isAlive }?.let {
            it.removeOnPreDrawListener(preDrawListener)
            it.removeOnScrollChangedListener(scrollListener)
            it.removeOnGlobalLayoutListener(layoutListener)
        }
        observedTree = null
    }

    /**
     * 같은 광고의 식별 정보와 이미지 및 노출 전송 주소가 함께 반영되도록 보관하는 묶음입니다.
     * 로드 완료 후 Session과 View가 함께 참조할 수 있으며 스스로 이미지 자원을 해제하지 않습니다.
     */
    private data class PreparedBanner(val info: BannerAdInfo, val drawable: Drawable, val impressionUrl: String?)
}
