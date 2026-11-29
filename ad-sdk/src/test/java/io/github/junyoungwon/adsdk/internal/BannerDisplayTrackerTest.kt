package io.github.junyoungwon.adsdk.internal

import io.github.junyoungwon.adsdk.BannerAdInfo
import org.junit.Assert.*
import org.junit.Test

/** 가시 조건을 입력해 광고 정보 또는 null 반환을 검증합니다. 실제 View 관찰과 콜백은 기기 테스트에서 확인합니다. */
class BannerDisplayTrackerTest {
    private val adA = BannerAdInfo("A", "banner")
    private val adB = BannerAdInfo("B", "banner")

    @Test
    fun 광고가_없으면_가시_조건을_충족해도_null을_반환한다() {
        val tracker = BannerDisplayTracker()
        assertNull(tracker.observe(adInfo = null, visible = true))
    }

    @Test
    fun 가시_조건을_충족하지_않다가_처음_충족하면_광고_정보를_반환한다() {
        val tracker = BannerDisplayTracker()
        assertNull(tracker.observe(adA, visible = false))
        // 시간 입력이나 대기 없이 첫 가시 조건 충족으로 반환한다.
        assertEquals(adA, tracker.observe(adA, visible = true))
    }

    @Test
    fun 같은_adId는_객체와_placementId가_달라도_다시_반환하지_않는다() {
        val tracker = BannerDisplayTracker()
        assertEquals(adA, tracker.observe(adA, visible = true))
        assertNull(tracker.observe(adA.copy(placementId = "other"), visible = true))
    }

    @Test
    fun 숨겼다_다시_보여도_같은_adId의_정보는_null을_반환한다() {
        val tracker = BannerDisplayTracker()
        assertEquals(adA, tracker.observe(adA, visible = true))
        assertNull(tracker.observe(adA, visible = false))
        assertNull(tracker.observe(adA, visible = true))
    }

    @Test
    fun A와_B를_각각_반환한_후_A로_돌아오면_null을_반환한다() {
        val tracker = BannerDisplayTracker()
        assertEquals(adA, tracker.observe(adA, visible = true))
        assertEquals(adB, tracker.observe(adB, visible = true))
        assertNull(tracker.observe(adA.copy(), visible = true))
    }

    @Test
    fun destroy_후에는_처음_보이는_광고도_null을_반환한다() {
        val tracker = BannerDisplayTracker()
        tracker.destroy()
        tracker.destroy()
        assertNull(tracker.observe(adA, visible = true))
    }
}
