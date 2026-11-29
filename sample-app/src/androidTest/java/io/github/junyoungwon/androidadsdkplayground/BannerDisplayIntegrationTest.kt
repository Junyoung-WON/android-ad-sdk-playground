package io.github.junyoungwon.androidadsdkplayground

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.junyoungwon.adsdk.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 실제 View와 HTTP 응답으로 반영 결과, 최초 화면 표시, 노출 콜백의 의미와 수명을 구분합니다. */
@RunWith(AndroidJUnit4::class)
class BannerDisplayIntegrationTest {
    private lateinit var server: MockWebServer
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var banner: BannerAdView
    private lateinit var viewport: FrameLayout
    private var dialog: Dialog? = null
    private val displays = LinkedBlockingQueue<BannerAdInfo>()
    private val impressions = LinkedBlockingQueue<BannerAdInfo>()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity ->
            val original = activity.findViewById<FrameLayout>(R.id.banner_container)
            banner = original.getChildAt(0) as BannerAdView
            original.removeView(banner)
            val root = FrameLayout(activity)
            viewport = FrameLayout(activity).apply { clipChildren = true }
            root.addView(viewport, FrameLayout.LayoutParams(dp(320), dp(100)))
            viewport.addView(banner, FrameLayout.LayoutParams(dp(320), dp(100)))
            activity.setContentView(root)
            listen()
            banner.setImpressionListener(object : BannerAdImpressionListener {
                override fun onImpression(adInfo: BannerAdInfo) { impressions.add(adInfo) }
            })
        }
        awaitUi { banner.hasWindowFocus() && banner.width > 0 }
    }

    @After
    fun tearDown() {
        scenario.onActivity { dialog?.dismiss() }
        scenario.close()
        server.shutdown()
    }

    @Test
    fun 로드만으로는_이벤트가_없고_이미지_일부가_보이면_show_반환후_최초_화면_표시를_전달한다() {
        // 이미지 높이의 10%만 보이므로 노출의 50% 기준은 만족하지 않는다.
        scenario.onActivity { viewport.layoutParams = viewport.layoutParams.apply { height = dp(10) } }
        load("partial")
        assertNoDisplay()
        var returned = false
        scenario.onActivity {
            banner.setDisplayListener { info ->
                assertTrue("show 반환 뒤에 관찰 이벤트를 전달해야 합니다", returned)
                assertSame(Looper.getMainLooper(), Looper.myLooper())
                displays.add(info)
            }
            assertEquals(BannerAdApplyResult.Applied(BannerAdInfo("partial", "demo-banner")), banner.show())
            assertTrue(displays.isEmpty())
            returned = true
        }
        assertEquals("partial", awaitDisplay().adId)
        assertNull("최초 화면 표시만으로 노출 조건을 충족하지 않습니다", impressions.poll(1_250, TimeUnit.MILLISECONDS))
    }

    @Test
    fun 미부착_show는_반영_성공을_반환하고_부착한_뒤_최초_화면_표시를_전달한다() {
        load("attach")
        scenario.onActivity {
            viewport.removeView(banner)
            assertTrue(banner.show() is BannerAdApplyResult.Applied)
        }
        assertNoDisplay()
        scenario.onActivity { viewport.addView(banner, FrameLayout.LayoutParams(dp(320), dp(100))) }
        assertEquals("attach", awaitDisplay().adId)
    }

    @Test
    fun 같은_adId는_반복_show와_숨김_복귀_재부착_리스너_교체로_다시_전달하지_않는다() {
        load("once")
        scenario.onActivity { banner.show() }
        assertEquals("once", awaitDisplay().adId)
        scenario.onActivity {
            repeat(5) { assertTrue(banner.show() is BannerAdApplyResult.Applied) }
            banner.visibility = View.INVISIBLE
            banner.visibility = View.VISIBLE
            viewport.removeView(banner)
            viewport.addView(banner, FrameLayout.LayoutParams(dp(320), dp(100)))
            listen()
        }
        assertNoDisplay()
        load("once")
        scenario.onActivity { banner.show() }
        assertNoDisplay()
        load("new-response")
        assertNoDisplay() // 로드 완료만으로 새 광고를 관찰하지 않는다.
        scenario.onActivity { banner.show() }
        assertEquals("new-response", awaitDisplay().adId)
    }

    @Test
    fun 숨김중_A를_B로_교체하면_복귀할_때_B의_최초_화면_표시만_전달한다() {
        scenario.onActivity { banner.visibility = View.INVISIBLE }
        load("A")
        scenario.onActivity { banner.show() }
        assertNoDisplay()
        load("B")
        scenario.onActivity { banner.show(); banner.visibility = View.VISIBLE }
        assertEquals("B", awaitDisplay().adId)
        assertNoDisplay()
    }

    @Test
    fun 창_포커스를_잃은_동안은_대기하고_복귀하면_최초_화면_표시를_전달한다() {
        load("focus")
        scenario.onActivity { activity ->
            dialog = Dialog(activity).apply { setContentView(TextView(activity)); show() }
        }
        awaitUi { !banner.hasWindowFocus() }
        scenario.onActivity { banner.show() }
        assertNoDisplay()
        scenario.onActivity { dialog!!.dismiss() }
        assertEquals("focus", awaitDisplay().adId)
    }

    @Test
    fun 최초_화면_표시_콜백에서_B를_show하면_B를_다시_관찰하고_A의_노출은_전달하지_않는다() {
        scenario.onActivity { banner.visibility = View.INVISIBLE }
        load("A")
        scenario.onActivity { banner.show() }
        load("B")
        var callbackRunning = false
        scenario.onActivity {
            banner.setDisplayListener { info ->
                assertFalse("관찰 콜백을 중첩하지 않습니다", callbackRunning)
                callbackRunning = true
                displays.add(info)
                if (info.adId == "A") assertTrue(banner.show() is BannerAdApplyResult.Applied)
                callbackRunning = false
            }
            banner.visibility = View.VISIBLE
        }
        assertEquals("A", awaitDisplay().adId)
        assertEquals("B", awaitDisplay().adId)
        assertEquals("B", impressions.poll(4, TimeUnit.SECONDS)?.adId)
        assertNull(impressions.poll(250, TimeUnit.MILLISECONDS))
    }

    @Test
    fun 최초_화면_표시_콜백에서_destroy하면_이후_노출과_표시_이벤트를_전달하지_않는다() {
        load("destroy-in-callback")
        scenario.onActivity {
            banner.setDisplayListener { info -> displays.add(info); banner.destroy() }
            banner.show()
        }
        assertEquals("destroy-in-callback", awaitDisplay().adId)
        assertNull(impressions.poll(1_250, TimeUnit.MILLISECONDS))
        scenario.onActivity { listen() }
        assertNoDisplay()
    }

    @Test
    fun 화면_표시_전_destroy하면_대기하던_이벤트를_전달하지_않는다() {
        scenario.onActivity { banner.visibility = View.INVISIBLE }
        load("cancel")
        scenario.onActivity { banner.show(); banner.destroy(); banner.visibility = View.VISIBLE }
        assertNoDisplay()
    }

    @Test
    fun 리스너없이_판정한_최초_화면_표시는_나중에_등록해도_소급하지_않는다() {
        load("late")
        val checked = CountDownLatch(1)
        scenario.onActivity {
            banner.setDisplayListener(null)
            banner.show()
            // show가 예약한 검사 뒤에 실행해 첫 가시 조건 검사를 기다린다.
            banner.post { checked.countDown() }
        }
        assertTrue(checked.await(4, TimeUnit.SECONDS))
        scenario.onActivity { listen(); banner.show() }
        assertNoDisplay()
    }

    @Test
    fun show는_미로드_로딩_로드실패_해제의_원인을_데이터로_반환한다() {
        scenario.onActivity { assertFailure(BannerAdShowError.Code.NOT_LOADED) }
        val failed = CountDownLatch(1)
        server.enqueue(MockResponse().setResponseCode(204).setHeadersDelay(500, TimeUnit.MILLISECONDS))
        scenario.onActivity {
            banner.load(request(), object : BannerAdLoadListener {
                override fun onLoaded() = fail("광고 없음 응답이어야 합니다")
                override fun onFailed(error: BannerAdError) { failed.countDown() }
            })
            assertFailure(BannerAdShowError.Code.LOADING)
        }
        assertTrue(failed.await(4, TimeUnit.SECONDS))
        scenario.onActivity {
            val result = assertFailure(BannerAdShowError.Code.LOAD_FAILED)
            assertEquals(BannerAdError.Code.NO_FILL, result.error.loadError?.code)
            banner.destroy()
            assertFailure(BannerAdShowError.Code.DESTROYED)
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun 기존_show_결과_콜백이_끝나기_전에는_최초_화면_표시를_중첩_전달하지_않는다() {
        load("legacy")
        var returned = false
        scenario.onActivity {
            banner.setDisplayListener { info -> assertTrue(returned); displays.add(info) }
            banner.show(object : BannerAdShowListener {
                override fun onShowSuccess(adInfo: BannerAdInfo) { assertTrue(displays.isEmpty()) }
                override fun onShowFailed(error: BannerAdShowError) = fail(error.toString())
            })
            returned = true
        }
        assertEquals("legacy", awaitDisplay().adId)
    }

    @Test
    fun B_로드가_실패해도_기존_A의_최초_화면_표시는_복귀후_관찰한다() {
        scenario.onActivity { banner.visibility = View.INVISIBLE }
        load("A")
        scenario.onActivity { banner.show() }
        val failed = CountDownLatch(1)
        server.enqueue(MockResponse().setResponseCode(204))
        scenario.onActivity {
            banner.load(request(), object : BannerAdLoadListener {
                override fun onLoaded() = fail("광고 없음 응답이어야 합니다")
                override fun onFailed(error: BannerAdError) { failed.countDown() }
            })
        }
        assertTrue(failed.await(4, TimeUnit.SECONDS))
        scenario.onActivity { assertFailure(BannerAdShowError.Code.LOAD_FAILED); banner.visibility = View.VISIBLE }
        assertEquals("A", awaitDisplay().adId)
    }

    private fun assertFailure(code: BannerAdShowError.Code): BannerAdApplyResult.Failed {
        val result = banner.show()
        assertTrue(result is BannerAdApplyResult.Failed)
        result as BannerAdApplyResult.Failed
        assertEquals(code, result.error.code)
        return result
    }

    private fun listen() { banner.setDisplayListener { info -> displays.add(info) } }
    private fun awaitDisplay(): BannerAdInfo = displays.poll(4, TimeUnit.SECONDS)
        ?: throw AssertionError("4초 안에 최초 화면 표시 콜백을 수신해야 합니다")
    private fun assertNoDisplay() { assertNull("최초 화면 표시 콜백이 없어야 합니다", displays.poll(250, TimeUnit.MILLISECONDS)) }

    private fun load(adId: String) {
        server.enqueue(MockResponse().setBody("""{"adId":"$adId","imageUrl":"${url("/banner.png")}"}"""))
        val bitmap = Bitmap.createBitmap(64, 20, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        val bytes = ByteArrayOutputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
        bitmap.recycle()
        server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(bytes)))
        val loaded = CountDownLatch(1)
        var loadError: BannerAdError? = null
        scenario.onActivity {
            banner.load(request(), object : BannerAdLoadListener {
                override fun onLoaded() { loaded.countDown() }
                override fun onFailed(error: BannerAdError) { loadError = error; loaded.countDown() }
            })
        }
        assertTrue(loaded.await(8, TimeUnit.SECONDS))
        assertNull(loadError)
    }

    private fun awaitUi(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 4_000
        do {
            var ready = false
            scenario.onActivity { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        fail("4초 안에 지정한 View 상태가 되어야 합니다")
    }

    private fun dp(value: Int): Int = (value * banner.resources.displayMetrics.density).toInt()
    private fun url(path: String) = HttpUrl.Builder().scheme("http").host("127.0.0.1").port(server.port).encodedPath(path).build()
    private fun request() = BannerAdRequest("demo-banner", url("/ads").toString())
}
