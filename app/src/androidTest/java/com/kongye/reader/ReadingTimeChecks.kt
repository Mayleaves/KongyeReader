package com.kongye.reader

import com.kongye.reader.data.AchieveCtx
import com.kongye.reader.data.Achievements
import com.kongye.reader.data.Profile
import com.kongye.reader.data.ReadingSpan
import com.kongye.reader.data.Session
import com.kongye.reader.data.Stats
import com.kongye.reader.data.Store
import java.time.LocalDate
import java.time.ZoneId

/** 只使用合成记录，不改写设备上的书架、阅读历史或档案。 */
internal class ReadingTimeChecks {
    private val day = LocalDate.of(2025, 12, 31)
    private fun at(hour: Int, minute: Int) =
        day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun session(start: Long, ms: Long, done: Boolean = false) =
        Session("book", "test", start, start + ms, ms, finished = done)
    private fun context(vararg s: Session) = AchieveCtx(s.toList(), emptyList(), Profile(egg = false))
    private fun earned(id: String, ctx: AchieveCtx) =
        checkNotNull(Achievements.byId(id)).progress(ctx).let { it.first >= it.second }

    fun run() {
        val short = session(at(12, 0), 16_000)
        check(!earned("first_read", context(short)))
        check(!earned("first_read", context(session(at(12, 0), 59_999, true))))
        check(earned("first_read", context(session(at(12, 0), 60_000))))
        check(context(short.copy(finished = true)).focusCount == 0L)

        val midnight = session(at(23, 58), 300_000, true).copy(pages = 7)
        val next = day.plusDays(1)
        val history = listOf(midnight)
        check(Stats.byDay(history) == mapOf(day to 120_000L, next to 180_000L))
        check(context(midnight).longestStreak == 2)
        check(context(midnight).eveningStreak == 1L)
        val before = Stats.inPeriod(history, day).single()
        val after = Stats.inPeriod(history, next).single()
        check(before.millis == 120_000L && !before.finished && before.end == after.start)
        check(after.millis == 180_000L && after.finished && after.pages + before.pages == 7)
        check(Stats.inPeriod(history, day, next).single() == midnight)
        val boundary = Stats.today().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val recent = listOf(session(boundary - 120_000, 300_000))
        check(Stats.todayMillis(recent) == 180_000L && Stats.streak(recent) == 2)
        check(Stats.inPeriod(listOf(session(at(23, 58), 120_000)), next).isEmpty())

        val old = Store.json.decodeFromString(Session.serializer(),
            """{"bookId":"book","title":"test","start":${midnight.start},"end":${midnight.end},"millis":150001}""")
        check(Stats.byDay(listOf(old)) == mapOf(day to 60_000L, next to 90_001L))
        val gap = midnight.copy(millis = 60_000, activeSpans = listOf(
            ReadingSpan(midnight.start, midnight.start + 20_000),
            ReadingSpan(midnight.end - 40_000, midnight.end),
        ))
        check(Stats.byDay(listOf(gap)) == mapOf(day to 20_000L, next to 40_000L))
        check(context(session(at(19, 58), 300_000)).nightMinutes == 3L)
        val dawn = context(session(at(3, 58), 300_000))
        check(dawn.nightMinutes == 2L && dawn.mornings == 1L && dawn.lateNights == 1L)
        val first = session(at(19, 58), 60_000)
        val merged = Stats.mergeSessions(first, session(at(20, 1), 60_000))
        check(merged.millis == 120_000L && context(merged).nightMinutes == 1L)
        check(earned("first_read", context(Stats.mergeSessions(short, session(at(12, 1), 44_000)))))

        val late = session(at(22, 58), 300_000, true)
        check(context(late).lateFinished == 1L)
        check(context(late.copy(finishedAt = at(22, 59))).lateFinished == 0L)
        check(context(session(at(3, 58), 300_000, true)).lateFinished == 0L)
        check(context(*Array(5) { late }).lateFinished == 1L)
        check(earned("c17", context(*Array(5) { late.copy(bookId = "b$it") })))
        val earlier = Stats.mergeSessions(session(at(22, 58), 60_000, true), session(at(23, 1), 60_000))
        check(earlier.finishedAt == at(22, 59) && context(earlier).lateFinished == 0L)
        check(Store.json.decodeFromString(Session.serializer(),
            Store.json.encodeToString(Session.serializer(), earlier)) == earlier)

        val egg = Profile(egg = true)
        check(!earned("bg_3", AchieveCtx(emptyList(), emptyList(), egg)))
        val bought = egg.copy(owned = setOf("farmplus", "spring"))
        check(earned("bg_3", AchieveCtx(emptyList(), emptyList(), bought)))
    }
}
