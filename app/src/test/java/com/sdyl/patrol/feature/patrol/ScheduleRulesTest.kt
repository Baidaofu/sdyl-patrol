package com.sdyl.patrol.feature.patrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * 简化巡检的时间规则（用户明确）：
 * ```
 * 实际开始 < 任意巡检点 < 实际结束
 * 任意两个巡检点间隔 ≥ 2 分钟
 * ```
 * 开始/结束与巡检点之间**只要求先后**，不要求留 1 分钟；
 * 随机取值不贴计划边界、跨度限制在计划窗口 40%~85%。
 */
class ScheduleRulesTest {

    private val minute = 60_000L

    /** 2026-12-01 04:00:00 ~ 06:00:00 */
    private val planStart = 1_796_068_800_000L
    private val planEnd = planStart + 120 * minute

    private fun assertSane(times: ScheduleRules.Times, count: Int) {
        assertTrue(times.start > planStart)
        assertTrue(times.end <= planEnd)
        assertEquals(count, times.points.size)
        assertEquals(times.points.sorted(), times.points)
        times.points.zipWithNext().forEach { (a, b) ->
            assertTrue("点位间隔应 ≥2 分钟：$a → $b", b - a >= ScheduleRules.MIN_POINT_GAP)
        }
        // 只要求先后顺序
        assertTrue(times.points.first() > times.start)
        assertTrue(times.end > times.points.last())
        times.points.forEach { assertTrue(it > planStart && it < planEnd) }
        ScheduleRules.validate(planStart, planEnd, times.start, times.points, times.end).let {
            assertFalse("生成结果应该通过校验：${it.issues}", it.anyBad)
        }
    }

    @Test
    fun `generated schedule is sane for every seed`() {
        repeat(50) { seed ->
            val r = ScheduleRules.generate(planStart, planEnd, 3, random = Random(seed))
            assertTrue("seed=$seed 生成失败：${r.exceptionOrNull()?.message}", r.isSuccess)
            assertSane(r.getOrThrow(), 3)
        }
    }

    /** 用户要求：不要极端到开始贴着计划开始、结束又贴着计划结束 */
    @Test
    fun `generated window stays away from plan boundaries`() {
        repeat(80) { seed ->
            val t = ScheduleRules.generate(planStart, planEnd, 3, random = Random(seed)).getOrThrow()
            assertTrue("开始太贴计划开始：${t.start - planStart}", t.start - planStart >= 12 * minute)
            assertTrue("结束太贴计划结束：${planEnd - t.end}", planEnd - t.end >= 12 * minute)
            val span = t.end - t.start
            assertTrue("跨度太小：$span", span >= 48 * minute)
            assertTrue("跨度太大：$span", span <= 102 * minute + 1)
        }
    }

    @Test
    fun `plan window too narrow fails`() {
        val r = ScheduleRules.generate(planStart, planStart + 5 * minute, 5)
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()?.message.orEmpty().contains("排不下"))
    }

    @Test
    fun `no plan time fails`() {
        val r = ScheduleRules.generate(0L, 0L, 2)
        assertTrue(r.isFailure)
    }

    @Test
    fun `validate flags start and end out of order`() {
        val v = ScheduleRules.validate(
            planStart = planStart,
            planEnd = planEnd,
            start = planStart + 40 * minute,
            points = listOf(planStart + 50 * minute),
            end = planStart + 30 * minute,
        )
        assertTrue(v.startBad)
        assertTrue(v.endBad)
        assertTrue(v.anyBad)
    }

    @Test
    fun `validate flags points with less than two minutes gap`() {
        val v = ScheduleRules.validate(
            planStart = planStart,
            planEnd = planEnd,
            start = planStart + 10 * minute,
            points = listOf(planStart + 20 * minute, planStart + 20 * minute + 30_000L),
            end = planStart + 60 * minute,
        )
        assertTrue(v.badPoints.containsAll(listOf(0, 1)))
        assertTrue(v.issues.any { it.contains("间隔不足 2 分钟") })
    }

    /**
     * 用户明确：开始/结束与巡检点之间**只要求先后**。
     * 以前「开始→点1 不足 1 分钟」会标红，现在不该再标。
     */
    @Test
    fun `start and end may be close to points as long as order is right`() {
        val v = ScheduleRules.validate(
            planStart = planStart,
            planEnd = planEnd,
            start = planStart + 10 * minute,
            points = listOf(planStart + 10 * minute + 30_000L, planStart + 12 * minute + 30_000L),
            end = planStart + 12 * minute + 40_000L,
        )
        assertFalse("开始与点1只差 30 秒不该标红：${v.issues}", v.startBad)
        assertFalse("点2与结束只差 10 秒不该标红：${v.issues}", v.endBad)
        assertTrue(v.badPoints.isEmpty())
        assertFalse(v.anyBad)
    }

    @Test
    fun `start must be earlier than first point`() {
        val v = ScheduleRules.validate(
            planStart = planStart,
            planEnd = planEnd,
            start = planStart + 20 * minute,
            points = listOf(planStart + 20 * minute),
            end = planStart + 60 * minute,
        )
        assertTrue(v.startBad)
        assertTrue(v.badPoints.contains(0))
    }

    @Test
    fun `end must be later than last point`() {
        val v = ScheduleRules.validate(
            planStart = planStart,
            planEnd = planEnd,
            start = planStart + 10 * minute,
            points = listOf(planStart + 60 * minute),
            end = planStart + 60 * minute,
        )
        assertTrue(v.endBad)
        assertTrue(v.badPoints.contains(0))
    }

    @Test
    fun `validate passes a sane schedule`() {
        val v = ScheduleRules.validate(
            planStart = planStart,
            planEnd = planEnd,
            start = planStart + 10 * minute,
            points = listOf(planStart + 20 * minute, planStart + 40 * minute),
            end = planStart + 60 * minute,
        )
        assertFalse(v.anyBad)
        assertTrue(v.issues.isEmpty())
    }

    @Test
    fun `empty values are flagged`() {
        val v = ScheduleRules.validate(planStart, planEnd, 0L, listOf(0L), 0L)
        assertTrue(v.startBad)
        assertTrue(v.endBad)
        assertTrue(v.badPoints.contains(0))
    }
}
