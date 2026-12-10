package io.github.junyoungwon.androidadsdkplayground

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 샘플 화면의 시나리오 선택부터 실제 SDK의 시간 초과와 재시도 결과까지 검증합니다. */
@RunWith(AndroidJUnit4::class)
class BannerTrackingTimeoutIntegrationTest {
    private lateinit var server: MockWebServer
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val adId = UUID.randomUUID().toString()
    private val adRequests = LinkedBlockingQueue<RecordedRequest>()
    private val events = LinkedBlockingQueue<RecordedRequest>()
    private val recordedAdIds = ConcurrentHashMap.newKeySet<String>()
    private val receiptResults = LinkedBlockingQueue<String>()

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
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/ads" -> {
                    adRequests.add(request)
                    MockResponse().setBody(
                        """{"adId":"$adId","imageUrl":"${url("/banner.png")}","impressionUrl":"${url("/events/impression")}"}"""
                    )
                }
                "/banner.png" -> MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(png))
                "/events/impression" -> {
                    events.add(request)
                    val id = JSONObject(request.body.clone().readUtf8()).getString("adId")
                    // 첫 수신을 기록한 뒤 응답만 지연합니다. 재시도는 같은 기록의 duplicate로 응답합니다.
                    val firstReceipt = recordedAdIds.add(id)
                    val receipt = if (firstReceipt) "recorded" else "duplicate"
                    receiptResults.add(receipt)
                    MockResponse().setBody("""{"adId":"$id","result":"$receipt"}""").apply {
                        if (firstReceipt) setHeadersDelay(6, TimeUnit.SECONDS)
                    }
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        scenario.close()
        server.shutdown()
    }

    @Test
    fun 샘플에서_첫_응답_시간_초과를_선택하면_재시도는_성공하고_노출_콜백과_기록은_한_번이다() {
        scenario.onActivity { activity ->
            activity.findViewById<EditText>(R.id.server_url).setText(url("/ads").toString())
            val selector = activity.findViewById<Spinner>(R.id.tracking_scenario)
            val position = activity.resources.getStringArray(R.array.tracking_scenarios)
                .indexOf("첫 응답 시간 초과 후 재시도 성공")
            assertTrue("샘플에서 첫 응답 시간 초과 시나리오를 선택할 수 있어야 합니다", position >= 0)
            selector.setSelection(position)
            activity.findViewById<Button>(R.id.load_banner).performClick()
        }
        val adRequest = adRequests.poll(4, TimeUnit.SECONDS)
        assertNotNull("샘플이 광고를 요청해야 합니다", adRequest)
        assertEquals("timeout-once", adRequest!!.requestUrl!!.queryParameter("trackingScenario"))
        awaitUi { it.findViewById<Button>(R.id.show_banner).isEnabled }
        scenario.onActivity { activity ->
            activity.findViewById<Button>(R.id.show_banner).performClick()
            val content = activity.findViewById<ScrollView>(R.id.sample_content)
            // 화면 구조를 바꾸지 않고 실제 샘플의 배너를 화면 안으로 스크롤합니다.
            content.post { content.fullScroll(View.FOCUS_DOWN) }
        }

        val first = events.poll(4, TimeUnit.SECONDS)
        assertNotNull("노출 조건을 충족하면 첫 이벤트를 전송해야 합니다", first)
        val second = events.poll(4, TimeUnit.SECONDS)
        assertNotNull("첫 Call의 시간 초과 후 같은 이벤트를 재전송해야 합니다", second)
        assertEquals("POST", first!!.method)
        assertEquals("POST", second!!.method)
        val firstBody = first.body.readUtf8()
        assertEquals(firstBody, second.body.readUtf8())
        val payload = JSONObject(firstBody)
        assertEquals(adId, payload.getString("adId"))
        assertEquals("demo-banner", payload.getString("placementId"))
        assertEquals("impression", payload.getString("type"))

        // 전송 결과용 공개 콜백은 없으므로 현재 계약의 진단 로그로 정상 응답 수신까지 확인합니다.
        val logs = awaitTrackingSuccess()
        assertTrue(logs, logs.lineSequence().any {
            it.contains("HTTP 호출 실패: adId=$adId") && it.contains("원인=timeout")
        })
        assertEquals(setOf(adId), recordedAdIds)
        assertEquals(listOf("recorded", "duplicate"), receiptResults.toList())
        scenario.onActivity { activity ->
            repeat(3) { activity.findViewById<Button>(R.id.show_banner).performClick() }
        }
        assertNull("반복 광고 표시로 새 노출 이벤트를 전송하면 안 됩니다", events.poll(1_250, TimeUnit.MILLISECONDS))
        scenario.onActivity { activity ->
            assertEquals(
                activity.getString(R.string.impression_detected, 1, adId),
                activity.findViewById<TextView>(R.id.impression_status).text.toString()
            )
        }
    }

    private fun awaitTrackingSuccess(): String {
        val expected = "전송 결과: adId=$adId 결과=Received(duplicate=true, attempts=2)"
        val deadline = SystemClock.uptimeMillis() + 4_000
        var logs: String
        do {
            val output = InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("logcat -d -s BannerTracking")
            logs = ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
            if (logs.contains(expected)) return logs
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("SDK가 중복 수신 응답을 확인해야 합니다: $expected\n$logs")
    }

    private fun awaitUi(condition: (MainActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000
        do {
            var ready = false
            scenario.onActivity { ready = condition(it) }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        fail("8초 안에 샘플이 광고 표시 가능한 상태가 되어야 합니다")
    }

    private fun url(path: String) = HttpUrl.Builder().scheme("http").host("127.0.0.1")
        .port(server.port).encodedPath(path).build()
}
