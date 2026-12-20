package com.kongye.reader.data

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 一段连续有效阅读，时间区间左闭右开。旧记录可能只知道区间内的有效总毫秒数。 */
@Serializable
data class ReadingSpan(val start: Long, val end: Long, val millis: Long = end - start) {
    // 对旧记录按累计比例取整再相减，跨多个时段分摊也不会丢掉尾数。
    private fun before(time: Long): Long = when {
        time <= start -> 0
        time >= end -> millis
        millis == end - start -> time - start
        else -> ((time - start).toDouble() / (end - start) * millis).toLong()
    }

    internal fun clip(from: Long, until: Long): ReadingSpan? {
        if (end <= from || start >= until) return null
        if (start >= from && end <= until) return this
        val active = before(until) - before(from)
        return if (active > 0) ReadingSpan(maxOf(start, from), minOf(end, until), active) else null
    }

    /** 按本地日期和成就时段切分。日界线使用下一天的本地零点，兼容夏令时。 */
    internal inline fun forPeriods(zone: ZoneId, visit: (LocalDate, Int, Long) -> Unit) {
        var cursor = start
        while (cursor < end) {
            val local = Instant.ofEpochMilli(cursor).atZone(zone)
            val day = local.toLocalDate()
            val hour = local.hour
            val next = when {
                hour < 4 -> 4
                hour < 7 -> 7
                hour < 18 -> 18
                hour < 20 -> 20
                hour < 23 -> 23
                else -> 24
            }
            val boundary = if (next == 24) day.plusDays(1).atStartOfDay(zone) else day.atTime(next, 0).atZone(zone)
            val stop = minOf(end, boundary.toInstant().toEpochMilli())
            val active = before(stop) - before(cursor)
            if (active > 0) visit(day, hour, active)
            cursor = stop
        }
    }
}

internal val Session.completionTime: Long?
    get() = if (finished) finishedAt ?: end else null

internal fun Session.spans(): List<ReadingSpan> {
    if (millis <= 0) return emptyList()
    if (activeSpans.isNotEmpty()) return activeSpans
    // 老存档无活动明细。若时钟倒退或空档超过一整天，避免把一次阅读摊成多天打卡。
    val stop = if (end <= start || end - start - millis >= 86_400_000L) start + millis else end
    return listOf(ReadingSpan(start, stop, millis))
}

/** 统计与成就共用的日历投影，原始 Session 和猫园来访记录不拆分。 */
internal class ReadingCalendar(sessions: List<Session>) {
    val days = HashMap<LocalDate, Long>()
    val evenings = HashSet<LocalDate>()
    var nightMillis = 0L
    var lateNights = 0L
    var mornings = 0L

    init {
        val zone = ZoneId.systemDefault()
        for (s in sessions) {
            var morning = false
            var late = false
            for (span in s.spans()) span.forPeriods(zone) { day, hour, time ->
                days[day] = (days[day] ?: 0L) + time
                // 凌晨仍属于前一个晚上，跨午夜的一次阅读不能连点两个晚上。
                if (hour >= 18) evenings += day
                if (hour < 4) evenings += day.minusDays(1)
                if (hour >= 20 || hour < 4) nightMillis += time
                if (hour >= 23 || hour < 4) late = true
                if (hour in 4..6) morning = true
            }
            if (morning) mornings++
            if (late) lateNights++
        }
    }
}
