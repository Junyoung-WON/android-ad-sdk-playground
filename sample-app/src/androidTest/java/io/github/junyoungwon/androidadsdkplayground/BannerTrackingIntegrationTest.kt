package io.github.junyoungwon.androidadsdkplayground

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.junyoungwon.adsdk.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 실제 노출 관찰에서 생성한 HTTP 이벤트의 광고 정보와 View 종료 이후의 전송을 검증합니다. */
@RunWith(AndroidJUnit4::class)
class BannerTrackingIntegrationTest {
    private lateinit var server: MockWebServer
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var banner: BannerAdView
    private val events = LinkedBlockingQueue<Pair<String, String>>()
    private val impressions = LinkedBlockingQueue<BannerAdInfo>()
    private val attempts = AtomicInteger()
    private var retryFirst = false
    private var firstResponseDelayMillis = 0L
    private var http10Events = false
    private var alwaysFail = false

    @Before
    fun setUp() {
        val bitmap = Bitmap.createBitmap(64, 20, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        val png = ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            it.toByteArray()
        }
        bitmap.recycle()
        server = MockWebServer().apply { start() }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.requestUrl?.pathSegments?.firstOrNull()) {
                    "ads" -> {
                        val id = request.requestUrl!!.queryParameter("ad")!!
                        val destination = if (id == "invalid") "file:///invalid-tracking" else url("/events/impression/$id").toString()
                        MockResponse().setBody("""{"adId":"$id","imageUrl":"${url("/banner.png")}","impressionUrl":"$destination"}""")
                    }
                    "banner.png" -> MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(png))
                    "events" -> {
                        val body = request.body.readUtf8()
                        events.add(request.requestUrl!!.encodedPath to body)
                        val number = attempts.incrementAndGet()
                        val id = JSONObject(body).getString("adId")
                        val response = if (alwaysFail || (retryFirst && number == 1)) {
                            MockResponse().setResponseCode(503).setBody("""{"error":"temporary_failure"}""")
                        } else MockResponse().setBody("""{"adId":"$id","result":"recorded"}""")
                        if (number == 1) response.setHeadersDelay(firstResponseDelayMillis, TimeUnit.MILLISECONDS)
                        if (http10Events) {
                            response.setStatus(response.status.replace("HTTP/1.1", "HTTP/1.0"))
                                .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
                        }
                        response
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity ->
            val original = activity.findViewById<FrameLayout>(R.id.banner_container)
            banner = original.getChildAt(0) as BannerAdView
            original.removeView(banner)
            val root = FrameLayout(activity)
            root.addView(banner, FrameLayout.LayoutParams(dp(320), dp(100)))
            activity.setContentView(root)
            banner.setImpressionListener(object : BannerAdImpressionListener {
                override fun onImpression(adInfo: BannerAdInfo) { impressions.add(adInfo) }
            })
        }
        awaitUi { banner.hasWindowFocus() && banner.width > 0 }
    }

    @After
    fun tearDown() {
        scenario.close()
        server.shutdown()
    }

    @Test
    fun 리스너가_없어도_노출_이벤트를_전송하고_반복_show로_추가_전송하지_않는다() {
        load("once")
        scenario.onActivity { banner.setImpressionListener(null); banner.show() }
        val event = awaitEvent()
        assertEvent(event, "once")
        scenario.onActivity { repeat(5) { assertTrue(banner.show() is BannerAdApplyResult.Applied) } }
        assertNull(events.poll(1_250, TimeUnit.MILLISECONDS))
    }

    @Test
    fun onImpression에서_destroy해도_발생한_이벤트는_재시도하고_콜백을_다시_호출하지_않는다() {
        retryFirst = true
        firstResponseDelayMillis = 300
        load("destroy")
        scenario.onActivity {
            banner.setImpressionListener(object : BannerAdImpressionListener {
                override fun onImpression(adInfo: BannerAdInfo) {
                    banner.destroy()
                    impressions.add(adInfo)
                }
            })
            banner.show()
        }
        assertEquals("destroy", impressions.poll(4, TimeUnit.SECONDS)?.adId)
        val first = awaitEvent()
        assertEvent(first, "destroy")
        assertEquals(first, awaitEvent())
        assertNull(impressions.poll(300, TimeUnit.MILLISECONDS))
        assertNull(events.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun A의_노출_콜백에서_B를_show해도_전송중인_A의_정보를_유지한다() {
        firstResponseDelayMillis = 1_500
        scenario.onActivity { banner.visibility = View.INVISIBLE }
        load("A")
        scenario.onActivity { banner.show() }
        load("B")
        scenario.onActivity {
            banner.setImpressionListener(object : BannerAdImpressionListener {
                override fun onImpression(adInfo: BannerAdInfo) {
                    if (adInfo.adId == "A") assertTrue(banner.show() is BannerAdApplyResult.Applied)
                    impressions.add(adInfo)
                }
            })
            banner.visibility = View.VISIBLE
        }
        assertEquals("A", impressions.poll(4, TimeUnit.SECONDS)?.adId)
        assertEvent(awaitEvent(), "A")
        assertEquals("B", impressions.poll(4, TimeUnit.SECONDS)?.adId)
        assertEvent(awaitEvent(), "B")
        assertNull(events.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun 전송_주소가_잘못돼도_로드와_광고_표시와_onImpression은_성공한다() {
        load("invalid")
        scenario.onActivity { assertTrue(banner.show() is BannerAdApplyResult.Applied) }
        assertEquals("invalid", impressions.poll(4, TimeUnit.SECONDS)?.adId)
        assertNull(events.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun HTTP10_서버의_첫_503_이후에도_두번째_요청을_전송한다() {
        http10Events = true
        retryFirst = true
        load("http10-retry")
        scenario.onActivity { banner.show() }
        assertEquals("http10-retry", impressions.poll(4, TimeUnit.SECONDS)?.adId)
        val first = awaitEvent()
        assertEvent(first, "http10-retry")
        assertEquals(first, awaitEvent())
        assertNull(events.poll(300, TimeUnit.MILLISECONDS))
        assertNull(impressions.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun HTTP10_서버가_계속_503을_반환하면_두번만_전송하고_노출_콜백은_한번이다() {
        http10Events = true
        alwaysFail = true
        load("http10-fail")
        scenario.onActivity { banner.show() }
        assertEquals("http10-fail", impressions.poll(4, TimeUnit.SECONDS)?.adId)
        val first = awaitEvent()
        assertEvent(first, "http10-fail")
        assertEquals(first, awaitEvent())
        assertNull(events.poll(300, TimeUnit.MILLISECONDS))
        assertNull(impressions.poll(300, TimeUnit.MILLISECONDS))
    }

    private fun load(id: String) {
        val loaded = CountDownLatch(1)
        var loadError: BannerAdError? = null
        val request = BannerAdRequest("demo-banner", url("/ads").newBuilder().addQueryParameter("ad", id).build().toString())
        scenario.onActivity {
            banner.load(request, object : BannerAdLoadListener {
                override fun onLoaded() { loaded.countDown() }
                override fun onFailed(error: BannerAdError) { loadError = error; loaded.countDown() }
            })
        }
        assertTrue("8초 안에 로드를 완료해야 합니다", loaded.await(8, TimeUnit.SECONDS))
        assertNull(loadError)
    }

    private fun awaitEvent() = events.poll(4, TimeUnit.SECONDS)
        ?: throw AssertionError("4초 안에 노출 이벤트를 전송해야 합니다")

    private fun assertEvent(event: Pair<String, String>, id: String) {
        assertEquals("/events/impression/$id", event.first)
        val json = JSONObject(event.second)
        assertEquals(id, json.getString("adId"))
        assertEquals("demo-banner", json.getString("placementId"))
        assertEquals("impression", json.getString("type"))
    }

    private fun awaitUi(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 4_000
        do {
            var ready = false
            scenario.onActivity { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        fail("4초 안에 View가 관찰 가능한 상태가 되어야 합니다")
    }

    private fun dp(value: Int) = (value * banner.resources.displayMetrics.density).toInt()
    private fun url(path: String) = HttpUrl.Builder().scheme("http").host("127.0.0.1").port(server.port).encodedPath(path).build()
}
