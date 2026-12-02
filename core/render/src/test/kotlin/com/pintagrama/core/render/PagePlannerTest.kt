package com.pintagrama.core.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PagePlannerTest {
    @Test
    fun systemsFillPagesInOrder() {
        val plan = PagePlanner.plan(List(10) { 100f }, pageHeight = 400f, margin = 20f, headerHeight = 0f)
        assertEquals((0 until 10).toList(), plan.pages.flatten().map { it.system })
        assertTrue(plan.pages.all { page -> page.last().y + 100f <= 400f - 20f + 0.01f })
        assertEquals(20f, plan.pages[0][0].y)
        assertEquals(20f, plan.pages[1][0].y)
    }

    @Test
    fun headerTakesRoomOnTheFirstPageOnly() {
        val plan = PagePlanner.plan(List(6) { 100f }, pageHeight = 400f, margin = 20f, headerHeight = 80f)
        assertEquals(100f, plan.pages[0][0].y)
        assertEquals(2, plan.pages[0].size)          // 100..300 fits, a third system would end at 400 > 380
        assertEquals(20f, plan.pages[1][0].y)
    }

    @Test
    fun aSystemTallerThanAPageStillGetsPlaced() {
        val plan = PagePlanner.plan(listOf(900f, 100f), pageHeight = 400f, margin = 20f, headerHeight = 0f)
        assertEquals(2, plan.pages.size)
        assertEquals(listOf(0), plan.pages[0].map { it.system })
        assertEquals(listOf(1), plan.pages[1].map { it.system })
    }

    @Test
    fun noSystemsGivesOneEmptyPage() {
        val plan = PagePlanner.plan(emptyList(), 400f, 20f, 50f)
        assertEquals(1, plan.pages.size)
        assertTrue(plan.pages[0].isEmpty())
    }
}
