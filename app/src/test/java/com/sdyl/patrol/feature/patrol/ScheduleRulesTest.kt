package com.sdyl.patrol.feature.patrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * 简化巡检的时间排布规则（用户要求）：
 *  - 进入页面自动排的时间要合理，不能贴着计划开始/结束；
 *  - 固定的值在随机时不变；
 *  - 固定值本身排不下时要明确报错；
 *  - 不合理的时间要在界面上标红（[ScheduleRules.validate]）。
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
        // 点位递增，间隔 ≥ 2 分钟
        times.points.sorted().zipWithNext().forEach { (a, b) ->
            assertTrue("点位间隔应 ≥2 分钟：$a → $b", b - a >= ScheduleRules.MIN_POINT_GAP)
        }
        assertEquals(times.points.sorted(), times.points)
        // 开始→点1、点n→结束 各留 ≥1 分钟
        assertTrue(times.points.first() - times.start >= ScheduleRules.MIN_EDGE)
        assertTrue(times.end - times.points.last() >= ScheduleRules.MIN_EDGE)
        // 全部落在计划窗口内
        times.points.forEach {
            assertTrue(it > planStart && it < planEnd)
        }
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
            // 至少内缩 1 分钟（这里是 2 小时窗口，inset 取窗口 10% = 12 分钟）
            assertTrue("开始太贴计划开始：${t.start - planStart}", t.start - planStart >= 12 * minute)
            assertTrue("结束太贴计划结束：${planEnd - t.end}", planEnd - t.end >= 12 * minute)
            // 跨度不超过窗口 85%，也不少于 40%
            val span = t.end - t.start
            assertTrue("跨度太小：$span", span >= 48 * minute)
            assertTrue("跨度太大：$span", span <= 102 * minute + 1)
        }
    }

    @Test
    fun `fixed start is kept and others are rearranged`() {
        val fixed = planStart + 20 * minute
        repeat(20) { seed ->
            val t = ScheduleRules.generate(
                planStart, planEnd, 3,
                fixedStart = fixed,
                random = Random(seed),
            ).getOrThrow()
            assertEquals(fixed, t.start)
            assertSane(t, 3)
        }
    }

    @Test
    fun `fixed end is kept and others are rearranged`() {
        val fixed = planEnd - 15 * minute
        repeat(20) { seed ->
            val t = ScheduleRules.generate(
                planStart, planEnd, 3,
                fixedEnd = fixed,
                random = Random(seed),
            ).getOrThrow()
            assertEquals(fixed, t.end)
            assertSane(t, 3)
        }
    }

    @Test
    fun `fixed point is kept exactly`() {
        val fixedPoint = planStart + 60 * minute
        repeat(20) { seed ->
            val t = ScheduleRules.generate(
                planStart, planEnd, 3,
                fixedPoints = mapOf(1 to fixedPoint),
                random = Random(seed),
            ).getOrThrow()
            assertEquals(fixedPoint, t.points[1])
            assertSane(t, 3)
        }
    }

    /** 用户要求：两个固定值间隔不足 2 分钟时要提示 */
    @Test
    fun `two fixed points closer than two minutes fail with a message`() {
        val r = ScheduleRules.generate(
            planStart, planEnd, 3,
            fixedPoints = mapOf(0 to planStart + 30 * minute, 1 to planStart + 31 * minute),
        )
        assertTrue(r.isFailure)
        val msg = r.exceptionOrNull()?.message.orEmpty()
        assertTrue("提示里要说明间隔不足：$msg", msg.contains("间隔不足 2 分钟"))
    }

    /** 用户要求：固定的开始/结束之间太紧、放不下巡检点时要提示 */
    @Test
    fun `fixed start and end too close fail with a message`() {
        val start = planStart + 30 * minute
        val end = start + 3 * minute // 3 个巡检点至少需要 1+2+2+2+1 = 8 分钟
        val r = ScheduleRules.generate(
            planStart, planEnd, 3,
            fixedStart = start,
            fixedEnd = end,
        )
        assertTrue(r.isFailure)
        val msg = r.exceptionOrNull()?.message.orEmpty()
        assertTrue("提示里要说明放不下：$msg", msg.contains("放不下 3 个巡检点"))
    }

    @Test
    fun `fixed start after fixed end fails`() {
        val r = ScheduleRules.generate(
            planStart, planEnd, 2,
            fixedStart = planStart + 60 * minute,
            fixedEnd = planStart + 30 * minute,
        )
        assertTrue(r.isFailure)
        assertNotNull(r.exceptionOrNull()?.message)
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

    @Test
    fun `validate flags start too close to first point`() {
        val v = ScheduleRules.validate(
            planStart = planStart,
            planEnd = planEnd,
            start = planStart + 10 * minute,
            points = listOf(planStart + 10 * minute + 30_000L),
            end = planStart + 60 * minute,
        )
        assertTrue(v.startBad)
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
