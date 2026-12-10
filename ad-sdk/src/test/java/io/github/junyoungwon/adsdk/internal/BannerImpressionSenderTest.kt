package io.github.junyoungwon.adsdk.internal

import io.github.junyoungwon.adsdk.BannerAdInfo
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** HTTP 전송과 재시도를 검증합니다. 화면의 노출 조건 판정과 호스트 콜백은 다루지 않습니다. */
class BannerImpressionSenderTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var event: BannerImpressionEvent
    private val networkFailures = LinkedBlockingQueue<String>()
    private val connections = LinkedBlockingQueue<Connection>()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        client = OkHttpClient.Builder().callTimeout(2, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
            .eventListener(object : EventListener() {
                override fun connectionAcquired(call: Call, connection: Connection) { connections.add(connection) }
                override fun callFailed(call: Call, ioe: IOException) { networkFailures.add(ioe.toString()) }
            }).build()
        // 응답 유실 검증을 DNS의 IPv4/IPv6 경로 선택과 분리하고 서버가 수신하는 주소로 고정합니다.
        val url = server.url("/events/impression").newBuilder().host("127.0.0.1").build()
        event = BannerImpressionEvent(BannerAdInfo("ad-A", "지면 & ?"), url)
    }

    @After
    fun tearDown() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
        server.shutdown()
    }

    private fun sender(total: Long = 5_000, retry: Long = 0, usedClient: OkHttpClient = client) =
        BannerImpressionSender(usedClient, total, retry)

    private fun ack(result: String = "recorded", adId: String = "ad-A") =
        MockResponse().setBody("""{"result":"$result","adId":"$adId"}""")

    @Test
    fun 광고_정보를_JSON으로_보내고_서버의_최초_기록_응답을_확인한다() = runBlocking {
        server.enqueue(ack())
        assertEquals(BannerImpressionSendResult.Received(false, 1), sender().send(event))
        val request = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/events/impression", request.path)
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(event.adInfo.adId, body["adId"]!!.jsonPrimitive.content)
        assertEquals(event.adInfo.placementId, body["placementId"]!!.jsonPrimitive.content)
        assertEquals("impression", body["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun 일시_실패_후에는_같은_이벤트_본문을_한_번_재전송한다() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(ack())
        assertEquals(BannerImpressionSendResult.Received(false, 2), sender().send(event))
        val first = server.takeRequest(2, TimeUnit.SECONDS)!!
        val second = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals(first.body.readUtf8(), second.body.readUtf8())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun HTTP10_서버가_503_응답후_연결을_닫아도_다음_요청에서_수신_확인을_받는다() = runBlocking {
        server.enqueue(http10Failure())
        server.enqueue(ack())
        val result = sender(retry = 250).send(event)
        assertEquals(transportDetails(), BannerImpressionSendResult.Received(false, 2), result)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun HTTP10_서버가_매번_연결을_닫아도_두_503_응답을_HTTP_실패로_반환한다() = runBlocking {
        repeat(2) { server.enqueue(http10Failure()) }
        val result = sender(retry = 250).send(event) as BannerImpressionSendResult.Failed
        assertEquals("$result ${transportDetails()}", BannerImpressionSendResult.Reason.HTTP_STATUS, result.reason)
        assertEquals(503, result.httpStatus)
        assertEquals(2, result.attempts)
        assertEquals(2, server.requestCount)
    }

    // Python BaseHTTPRequestHandler처럼 HTTP/1.0 응답에 Connection 헤더 없이 연결을 닫습니다.
    private fun http10Failure() = MockResponse().setStatus("HTTP/1.0 503 Service Unavailable")
        .setBody("""{"error":"temporary_failure"}""").setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)

    private fun transportDetails() = "서버 요청=${server.requestCount}, 연결 획득=${connections.size}, " +
        "서로 다른 연결=${connections.distinct().size}, 통신 실패=$networkFailures"

    @Test
    fun 요청_후_응답이_끊기면_재전송하고_중복_수신_응답도_성공으로_처리한다() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(ack("duplicate"))
        val errors = mutableListOf<String>()
        val observed = client.newBuilder().eventListener(object : EventListener() {
            override fun callFailed(call: Call, ioe: IOException) { errors.add(ioe.toString()) }
        }).build()
        val result = sender(usedClient = observed).send(event)
        assertEquals(errors.toString(), BannerImpressionSendResult.Received(true, 2), result)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun 서버가_기록한_첫_요청이_시간_초과해도_재시도는_성공하고_노출_기록은_한_건이다() = runBlocking {
        val recordedAdIds = ConcurrentHashMap.newKeySet<String>()
        val receivedBodies = LinkedBlockingQueue<String>()
        val receiptResults = LinkedBlockingQueue<String>()
        val failures = LinkedBlockingQueue<Pair<Call, IOException>>()
        val observed = client.newBuilder().eventListener(object : EventListener() {
            override fun callFailed(call: Call, ioe: IOException) { failures.add(call to ioe) }
        }).build()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                receivedBodies.add(body)
                val adId = Json.parseToJsonElement(body).jsonObject["adId"]!!.jsonPrimitive.content
                // 서버는 응답 전달 여부와 관계없이 adId별 최초 수신만 기록합니다.
                val firstReceipt = recordedAdIds.add(adId)
                val receipt = if (firstReceipt) "recorded" else "duplicate"
                receiptResults.add(receipt)
                return ack(receipt, adId).apply {
                    // 첫 응답의 헤더부터 늦춰 JSON 검증 실패가 아닌 실제 Call 시간 초과를 재현합니다.
                    if (firstReceipt) setHeadersDelay(6, TimeUnit.SECONDS)
                }
            }
        }

        // 전체 5초와 개별 Call 2초는 실제 전송 설정을 유지합니다.
        val result = sender(retry = 250, usedClient = observed).send(event)

        assertEquals(BannerImpressionSendResult.Received(true, 2), result)
        assertEquals(1, failures.size)
        val (timedOutCall, failure) = failures.single()
        assertTrue(failure.toString(), failure is InterruptedIOException)
        assertEquals("timeout", failure.message)
        assertTrue("시간 초과한 첫 Call은 취소되어야 합니다", timedOutCall.isCanceled())
        assertEquals(2, server.requestCount)
        assertEquals(2, receivedBodies.size)
        assertEquals(receivedBodies.first(), receivedBodies.last())
        assertEquals(setOf(event.adInfo.adId), recordedAdIds)
        assertEquals(listOf("recorded", "duplicate"), receiptResults.toList())
    }

    @Test
    fun 서버가_즉시_재시도를_허용해도_SDK의_명시적인_두_시도만_실행한다() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        server.enqueue(ack())
        assertEquals(BannerImpressionSendResult.Received(false, 2), sender().send(event))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun 서버가_추가_대기를_요구하면_고정_간격으로_재시도하지_않는다() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "60"))
        val result = sender().send(event) as BannerImpressionSendResult.Failed
        assertEquals(1, result.attempts)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun 일시_실패가_계속돼도_두_번을_넘겨_요청하지_않는다() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setResponseCode(503)) }
        val result = sender().send(event) as BannerImpressionSendResult.Failed
        assertEquals(BannerImpressionSendResult.Reason.HTTP_STATUS, result.reason)
        assertEquals(503, result.httpStatus)
        assertEquals(2, result.attempts)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun 잘못된_요청과_리다이렉트와_지원하지_않는_응답은_재시도하지_않는다() = runBlocking {
        for (code in listOf(400, 302, 429, 501)) {
            server.enqueue(MockResponse().setResponseCode(code).setHeader("Location", server.url("/other")))
            val result = sender().send(event) as BannerImpressionSendResult.Failed
            assertEquals(code, result.httpStatus)
            assertEquals(1, result.attempts)
        }
        assertEquals(4, server.requestCount)
    }

    @Test
    fun 다른_광고의_응답이나_잘못된_확인_본문은_성공으로_처리하지_않는다() = runBlocking {
        val responses = listOf(ack(adId = "other"), ack(result = "unknown"),
            MockResponse().setBody("not-json"), MockResponse().setBody("x".repeat(4097)))
        for (response in responses) {
            server.enqueue(response)
            val result = sender().send(event) as BannerImpressionSendResult.Failed
            assertEquals(BannerImpressionSendResult.Reason.INVALID_RESPONSE, result.reason)
            assertEquals(1, result.attempts)
        }
        assertEquals(responses.size, server.requestCount)
    }

    @Test
    fun 재시도_대기_중_전체_제한_시간이_끝나면_추가_요청을_보내지_않는다() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        val result = sender(total = 200, retry = 1_000).send(event) as BannerImpressionSendResult.Failed
        assertEquals(BannerImpressionSendResult.Reason.TIME_LIMIT, result.reason)
        assertEquals(1, result.attempts)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun 응답이_없어_전체_제한_시간이_끝나면_HTTP_호출도_취소한다() = runBlocking {
        val cancelled = CountDownLatch(1)
        val observed = client.newBuilder().callTimeout(0, TimeUnit.SECONDS).eventListener(object : EventListener() {
            override fun callFailed(call: Call, ioe: IOException) { cancelled.countDown() }
        }).build()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val result = sender(total = 200, usedClient = observed).send(event) as BannerImpressionSendResult.Failed
        assertEquals(BannerImpressionSendResult.Reason.TIME_LIMIT, result.reason)
        assertTrue(cancelled.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun 호출자의_취소는_전송_실패_결과로_바꾸지_않고_전파한다() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val sending = async { sender().send(event) }
        assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(2, TimeUnit.SECONDS) })
        sending.cancelAndJoin()
        assertTrue(sending.isCancelled)
    }

    @Test
    fun TLS_실패는_같은_설정으로_재시도하지_않는다() = runBlocking {
        val failing = client.newBuilder().addInterceptor { throw SSLHandshakeException("certificate") }.build()
        val result = sender(usedClient = failing).send(event) as BannerImpressionSendResult.Failed
        assertEquals(BannerImpressionSendResult.Reason.NETWORK, result.reason)
        assertEquals(1, result.attempts)
        assertEquals(0, server.requestCount)
    }
}
