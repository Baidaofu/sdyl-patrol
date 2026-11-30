package com.sdyl.patrol.feature.patrol

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * 简化巡检的时间排布与校验（纯函数，便于单测）。
 *
 * 规则（和 [TimeRules] 一致，但这里额外负责「生成」）：
 * ```
 * 计划开始 < 实际开始 < 巡检点1 < … < 巡检点n < 实际结束 <= 计划结束
 * 实际开始 → 点1、点n → 实际结束 各留 ≥1 分钟
 * 任意两个巡检点之间 ≥2 分钟
 * ```
 *
 * 随机取值的取向（用户要求「不要极端」）：
 *  - 实际开始/实际结束都不贴计划边界（至少内缩 [MIN_BOUNDARY_INSET]，且不小于窗口的 10%）；
 *  - 实际跨度不超过窗口的 85%，避免「开始贴着计划开始、结束贴着计划结束」；
 *  - 跨度也不小于窗口的 40%（计划窗口足够时），避免全挤在中间一小段。
 */
object ScheduleRules {

    /** 巡检点之间至少 2 分钟（用户要求：120 秒以上） */
    const val MIN_POINT_GAP = 2 * 60_000L

    /** 实际开始→点1、点n→实际结束 至少 1 分钟 */
    const val MIN_EDGE = 60_000L

    /** 实际开始/结束距计划边界至少 1 分钟 */
    const val MIN_BOUNDARY_INSET = 60_000L

    /** 随机重试次数 */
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
            if (start > 0L && t - start < MIN_EDGE) {
                badPoints += index
                if (index == 0) startBad = true
                issues += "$name（${clock(t)}）距实际开始时间不足 1 分钟"
            }
            if (end > 0L && end - t < MIN_EDGE) {
                badPoints += index
                if (index == points.lastIndex) endBad = true
                issues += "$name（${clock(t)}）距实际结束时间不足 1 分钟"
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
     * 生成一组合理的时间。
     *
     * [fixedStart]/[fixedEnd]/[fixedPoints] 是用户「锁住」的值：锁住的保持不变，其余随机。
     * 如果锁住的组合本身排不下（比如两个固定值只隔 1 分钟），返回失败并给出人话说明。
     */
    fun generate(
        planStart: Long,
        planEnd: Long,
        count: Int,
        fixedStart: Long? = null,
        fixedEnd: Long? = null,
        fixedPoints: Map<Int, Long> = emptyMap(),
        random: Random = Random.Default,
    ): Result<Times> {
        if (planStart <= 0L || planEnd <= planStart) {
            return failure("这个任务没有计划时间，先联网获取任务")
        }
        if (count < 0) return failure("巡检点数量不对")
        if (count == 0) {
            val s = fixedStart ?: (planStart + boundaryInset(planStart, planEnd))
            val e = fixedEnd ?: (planEnd - boundaryInset(planStart, planEnd))
            if (e <= s) return failure("固定的实际开始时间必须早于实际结束时间")
            return Result.success(Times(s, emptyList(), e))
        }

        val window = planEnd - planStart
        val need = MIN_EDGE * 2 + MIN_POINT_GAP * (count - 1)
        val minWindow = MIN_BOUNDARY_INSET * 2 + need
        if (window < minWindow) {
            return failure(
                "计划窗口只有 ${minutes(window)} 分钟，排不下 $count 个巡检点" +
                    "（至少需要 ${minutes(minWindow)} 分钟）",
            )
        }

        // 固定值本身的合法性先查，免得反复随机后给出莫名其妙的报错
        fixedStart?.let { s ->
            if (s <= planStart) return failure("固定的实际开始时间（${clock(s)}）必须晚于计划开始时间（${clock(planStart)}）")
            if (s >= planEnd) return failure("固定的实际开始时间（${clock(s)}）必须早于计划结束时间（${clock(planEnd)}）")
        }
        fixedEnd?.let { e ->
            if (e > planEnd) return failure("固定的实际结束时间（${clock(e)}）不能晚于计划结束时间（${clock(planEnd)}）")
            if (e <= planStart) return failure("固定的实际结束时间（${clock(e)}）必须晚于计划开始时间（${clock(planStart)}）")
        }

        if (fixedStart != null && fixedEnd != null) {
            checkFixedRange(fixedStart, fixedEnd, count)?.let { return failure(it) }
        }
        // 固定点的排序/间隔问题
        fixedPointsIssues(fixedPoints)?.let { return failure(it) }

        var lastError: String? = null
        repeat(ATTEMPTS) {
            val pair = pickWindow(planStart, planEnd, need, count, fixedStart, fixedEnd, random)
            if (pair == null) {
                lastError = fixedRangeMessage(fixedStart, fixedEnd, planStart, planEnd, count)
                return@repeat
            }
            val (start, end) = pair
            val points = placePoints(start, end, count, fixedPoints, random)
            if (points == null) {
                lastError = "固定的时间放不下 $count 个巡检点（相邻至少 2 分钟）"
                return@repeat
            }
            return Result.success(Times(start, points, end))
        }
        return failure(lastError ?: "排不出合适的时间，请调整固定值或计划窗口")
    }

    /* ------------------------------ 内部实现 ------------------------------ */

    private fun failure(message: String): Result<Times> =
        Result.failure(ScheduleException(message))

    private fun boundaryInset(planStart: Long, planEnd: Long): Long =
        maxOf(MIN_BOUNDARY_INSET, (planEnd - planStart) / 10)

    /** 两端都固定时，直接判断中间放不放得下 */
    private fun checkFixedRange(start: Long, end: Long, count: Int): String? {
        if (end <= start) return "固定的实际开始时间必须早于实际结束时间"
        val capacity = end - start - MIN_EDGE * 2
        val required = MIN_POINT_GAP * (count - 1)
        if (capacity < required) {
            return "固定的实际开始 ${clock(start)} 与结束 ${clock(end)} 之间只有 ${duration(end - start)}，" +
                "放不下 $count 个巡检点（相邻至少 2 分钟，共需 ${duration(required + MIN_EDGE * 2)}）"
        }
        return null
    }

    private fun fixedRangeMessage(
        fixedStart: Long?,
        fixedEnd: Long?,
        planStart: Long,
        planEnd: Long,
        count: Int,
    ): String = when {
        fixedStart != null && fixedEnd != null ->
            checkFixedRange(fixedStart, fixedEnd, count)
                ?: "固定的开始/结束时间放不下 $count 个巡检点（相邻至少 2 分钟）"
        fixedStart != null ->
            "固定的实际开始（${clock(fixedStart)}）之后，到计划结束（${clock(planEnd)}）之间" +
                "放不下 $count 个巡检点（相邻至少 2 分钟）"
        fixedEnd != null ->
            "计划开始（${clock(planStart)}）到固定的实际结束（${clock(fixedEnd)}）之间" +
                "放不下 $count 个巡检点（相邻至少 2 分钟）"
        else -> "计划窗口太窄，放不下 $count 个巡检点（相邻至少 2 分钟）"
    }

    /** 固定的巡检点之间也必须满足间隔与先后 */
    private fun fixedPointsIssues(fixed: Map<Int, Long>): String? {
        if (fixed.isEmpty()) return null
        val sorted = fixed.entries.sortedBy { it.key }
        sorted.zipWithNext().forEach { (a, b) ->
            if (b.value - a.value < MIN_POINT_GAP) {
                return "固定的巡检点${a.key + 1}（${clock(a.value)}）与巡检点${b.key + 1}" +
                    "（${clock(b.value)}）间隔不足 2 分钟"
            }
        }
        return null
    }

    /**
     * 选实际开始/结束：内缩边界、跨度限制在窗口的 40%~85%，避免贴着计划开始/结束。
     * 有固定值时只随机另一端。
     */
    private fun pickWindow(
        planStart: Long,
        planEnd: Long,
        need: Long,
        count: Int,
        fixedStart: Long?,
        fixedEnd: Long?,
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

        return when {
            fixedStart != null -> {
                val hi = minOf(usableEnd, planEnd - MIN_BOUNDARY_INSET)
                val maxEnd = minOf(hi, fixedStart + maxSpan)
                val minEnd = maxOf(fixedStart + minSpan, fixedStart + need)
                if (maxEnd < minEnd) null else {
                    val end = randomSpan(minEnd, maxEnd)
                    fixedStart to end
                }
            }
            fixedEnd != null -> {
                val lo = maxOf(usableStart, planStart + MIN_BOUNDARY_INSET)
                val minStart = maxOf(lo, fixedEnd - maxSpan)
                val maxStart = minOf(fixedEnd - minSpan, fixedEnd - need)
                if (maxStart < minStart) null else {
                    val start = randomSpan(minStart, maxStart)
                    start to fixedEnd
                }
            }
            else -> {
                val span = randomSpan(minSpan, maxSpan)
                val latestStart = usableEnd - span
                if (latestStart < usableStart) null else {
                    val start = randomSpan(usableStart, latestStart)
                    start to (start + span)
                }
            }
        }
    }

    /**
     * 在 [start] 与 [end] 之间放 [count] 个巡检点：
     * 固定点原样落位，其余随机；放不下返回 null。
     */
    private fun placePoints(
        start: Long,
        end: Long,
        count: Int,
        fixed: Map<Int, Long>,
        random: Random,
    ): List<Long>? {
        if (count == 0) return emptyList()
        val earliest = start + MIN_EDGE
        val latest = end - MIN_EDGE
        val out = LongArray(count)
        var cursor = earliest
        for (i in 0 until count) {
            val remaining = count - 1 - i
            val cap = latest - MIN_POINT_GAP * remaining
            val fixedTime = fixed[i]
            if (fixedTime != null) {
                if (fixedTime < cursor || fixedTime > cap) return null
                out[i] = fixedTime
            } else {
                if (cap < cursor) return null
                out[i] = if (cap == cursor) cursor else cursor + random.nextLong(cap - cursor + 1)
            }
            cursor = out[i] + MIN_POINT_GAP
        }
        return out.toList()
    }

    private fun clock(millis: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date(millis))

    private fun minutes(millis: Long): Long = (millis + 59_999L) / 60_000L

    private fun duration(millis: Long): String {
        val totalSeconds = millis / 1000L
        val m = totalSeconds / 60
        val s = totalSeconds % 60
        return if (m > 0) "${m} 分 ${s} 秒" else "${s} 秒"
    }
}
