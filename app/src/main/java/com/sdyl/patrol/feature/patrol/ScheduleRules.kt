package com.sdyl.patrol.feature.patrol

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * 简化巡检的时间排布与校验（纯函数，便于单测）。
 *
 * 业务规则（用户明确）：
 * ```
 * 实际开始时间 < 任意巡检点签到时间 < 实际结束时间
 * 任意两个巡检点的签到时间间隔 ≥ 2 分钟
 * ```
 * 也就是说：开始/结束与巡检点之间**只要求先后顺序**，不要求留出 1 分钟、
 * 也不要求贴着计划开始/结束；只有「巡检点之间」才需要 ≥2 分钟。
 *
 * 随机取值的取向（用户要求「不要极端」）：实际开始/结束不贴计划边界，
 * 跨度限制在计划窗口的 40%~85%，避免「开始贴着计划开始、结束又贴着计划结束」。
 */
object ScheduleRules {

    /** 巡检点之间至少 2 分钟（用户要求：120 秒以上） */
    const val MIN_POINT_GAP = 2 * 60_000L

    /** 生成时给开始→点1、点n→结束 留一点余量（**不是**校验规则，只是让随机结果更自然） */
    private const val GENERATE_EDGE = 60_000L

    /** 随机时实际开始/结束距计划边界至少 1 分钟 */
    private const val MIN_BOUNDARY_INSET = 60_000L

    private const val ATTEMPTS = 200

    /** 相对计划窗口的跨度上下限（百分比） */
    private const val SPAN_PERCENT_MIN = 40
    private const val SPAN_PERCENT_MAX = 85

    /** 生成结果 */
    data class Times(
        val start: Long,
        val points: List<Long>,
        val end: Long,
    )

    /** 校验结果：哪些字段要显示红框，以及给用户看的说明 */
    data class Validation(
        val startBad: Boolean,
        val endBad: Boolean,
        val badPoints: Set<Int>,
        val issues: List<String>,
    ) {
        val anyBad: Boolean get() = startBad || endBad || badPoints.isNotEmpty()
    }

    class ScheduleException(message: String) : IllegalArgumentException(message)

    /**
     * 校验一组时间；[points] 与界面上的巡检点顺序一一对应。
     * 参数为 0 表示「还没填」，按不合法处理（红框）。
     */
    fun validate(
        planStart: Long,
        planEnd: Long,
        start: Long,
        points: List<Long>,
        end: Long,
    ): Validation {
        val issues = mutableListOf<String>()
        var startBad = start <= 0L
        var endBad = end <= 0L
        val badPoints = mutableSetOf<Int>()

        val firstPoint = points.filter { it > 0L }.minOrNull()
        val lastPoint = points.filter { it > 0L }.maxOrNull()

        if (start <= 0L) {
            issues += "实际开始时间还没填"
        } else {
            if (planStart > 0L && start <= planStart) {
                startBad = true
                issues += "实际开始时间（${clock(start)}）必须晚于计划开始时间（${clock(planStart)}）"
            }
            if (planEnd > 0L && start >= planEnd) {
                startBad = true
                issues += "实际开始时间（${clock(start)}）必须早于计划结束时间（${clock(planEnd)}）"
            }
            if (end > 0L && end <= start) {
                startBad = true
                endBad = true
                issues += "实际结束时间（${clock(end)}）必须晚于实际开始时间（${clock(start)}）"
            }
            // 只要求「开始 < 巡检点」，不再要求留 1 分钟
            if (firstPoint != null && start >= firstPoint) {
                startBad = true
                issues += "实际开始时间（${clock(start)}）必须早于第一个巡检点（${clock(firstPoint)}）"
            }
        }

        if (end <= 0L) {
            issues += "实际结束时间还没填"
        } else {
            if (planStart > 0L && end <= planStart) {
                endBad = true
                issues += "实际结束时间（${clock(end)}）必须晚于计划开始时间（${clock(planStart)}）"
            }
            if (planEnd > 0L && end > planEnd) {
                endBad = true
                issues += "实际结束时间（${clock(end)}）不能晚于计划结束时间（${clock(planEnd)}）"
            }
            // 只要求「巡检点 < 结束」，不再要求留 1 分钟
            if (lastPoint != null && end <= lastPoint) {
                endBad = true
                issues += "实际结束时间（${clock(end)}）必须晚于最后一个巡检点（${clock(lastPoint)}）"
            }
        }

        points.forEachIndexed { index, t ->
            val name = "巡检点${index + 1}"
            if (t <= 0L) {
                badPoints += index
                issues += "$name 还没填"
                return@forEachIndexed
            }
            if (planStart > 0L && t <= planStart) {
                badPoints += index
                issues += "$name（${clock(t)}）必须晚于计划开始时间（${clock(planStart)}）"
            }
            if (planEnd > 0L && t >= planEnd) {
                badPoints += index
                issues += "$name（${clock(t)}）必须早于计划结束时间（${clock(planEnd)}）"
            }
            if (start > 0L && t <= start) {
                badPoints += index
                issues += "$name（${clock(t)}）必须晚于实际开始时间（${clock(start)}）"
            }
            if (end > 0L && t >= end) {
                badPoints += index
                issues += "$name（${clock(t)}）必须早于实际结束时间（${clock(end)}）"
            }
        }

        val effective = points.filter { it > 0L }.sorted()
        if (effective.size >= 2) {
            effective.zipWithNext().forEach { (a, b) ->
                if (b - a < MIN_POINT_GAP) {
                    points.forEachIndexed { index, t ->
                        if (t == a || t == b) badPoints += index
                    }
                    issues += "巡检点间隔不足 2 分钟：${clock(a)} → ${clock(b)}"
                }
            }
        }

        return Validation(startBad, endBad, badPoints, issues)
    }

    /**
     * 生成一组合理的时间：不贴计划边界，跨度在窗口的 40%~85%，
     * 巡检点之间 ≥2 分钟，且严格落在实际开始与实际结束之间。
     */
    fun generate(
        planStart: Long,
        planEnd: Long,
        count: Int,
        random: Random = Random.Default,
    ): Result<Times> {
        if (planStart <= 0L || planEnd <= planStart) {
            return failure("这个任务没有计划时间，先联网获取任务")
        }
        if (count < 0) return failure("巡检点数量不对")
        val window = planEnd - planStart
        val inset = boundaryInset(planStart, planEnd)

        if (count == 0) {
            val start = planStart + inset
            val end = minOf(planEnd - inset, planStart + window * SPAN_PERCENT_MAX / 100)
            if (end <= start) return failure("计划窗口太窄，排不出实际开始/结束时间")
            return Result.success(Times(start, emptyList(), end))
        }

        val need = GENERATE_EDGE * 2 + MIN_POINT_GAP * (count - 1)
        val minWindow = MIN_BOUNDARY_INSET * 2 + need
        if (window < minWindow) {
            return failure(
                "计划窗口只有 ${minutes(window)} 分钟，排不下 $count 个巡检点" +
                    "（至少需要 ${minutes(minWindow)} 分钟）",
            )
        }

        var lastError: String? = null
        repeat(ATTEMPTS) {
            val pair = pickWindow(planStart, planEnd, need, random)
            if (pair == null) {
                lastError = "计划窗口太窄，排不下 $count 个巡检点（相邻至少 2 分钟）"
                return@repeat
            }
            val (start, end) = pair
            val points = placePoints(start, end, count, random)
            if (points == null) {
                lastError = "计划窗口太窄，排不下 $count 个巡检点（相邻至少 2 分钟）"
                return@repeat
            }
            return Result.success(Times(start, points, end))
        }
        return failure(lastError ?: "排不出合适的时间，请调整计划窗口")
    }

    /* ------------------------------ 内部实现 ------------------------------ */

    private fun failure(message: String): Result<Times> =
        Result.failure(ScheduleException(message))

    private fun boundaryInset(planStart: Long, planEnd: Long): Long =
        maxOf(MIN_BOUNDARY_INSET, (planEnd - planStart) / 10)

    /**
     * 选实际开始/结束：内缩边界、跨度限制在窗口的 40%~85%，避免贴着计划开始/结束。
     */
    private fun pickWindow(
        planStart: Long,
        planEnd: Long,
        need: Long,
        random: Random,
    ): Pair<Long, Long>? {
        val window = planEnd - planStart
        val inset = boundaryInset(planStart, planEnd)
        val usableStart = planStart + inset
        val usableEnd = planEnd - inset
        if (usableEnd <= usableStart) return null

        val minSpan = maxOf(need, window * SPAN_PERCENT_MIN / 100)
        val maxSpan = minOf(usableEnd - usableStart, window * SPAN_PERCENT_MAX / 100)
        if (maxSpan < minSpan) return null

        fun randomSpan(lo: Long, hi: Long): Long =
            if (hi <= lo) lo else lo + random.nextLong(hi - lo + 1)

        val span = randomSpan(minSpan, maxSpan)
        val latestStart = usableEnd - span
        if (latestStart < usableStart) return null
        val start = randomSpan(usableStart, latestStart)
        return start to (start + span)
    }

    /** 在 [start] 与 [end] 之间放 [count] 个巡检点（间隔 ≥2 分钟），放不下返回 null */
    private fun placePoints(
        start: Long,
        end: Long,
        count: Int,
        random: Random,
    ): List<Long>? {
        if (count == 0) return emptyList()
        val earliest = start + GENERATE_EDGE
        val latest = end - GENERATE_EDGE
        val out = LongArray(count)
        var cursor = earliest
        for (i in 0 until count) {
            val remaining = count - 1 - i
            val cap = latest - MIN_POINT_GAP * remaining
            if (cap < cursor) return null
            out[i] = if (cap == cursor) cursor else cursor + random.nextLong(cap - cursor + 1)
            cursor = out[i] + MIN_POINT_GAP
        }
        return out.toList()
    }

    private fun clock(millis: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date(millis))

    private fun minutes(millis: Long): Long = (millis + 59_999L) / 60_000L
}
