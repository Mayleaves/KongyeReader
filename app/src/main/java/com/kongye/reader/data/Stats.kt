package com.kongye.reader.data

import com.kongye.reader.KongyeReaderApp
import com.kongye.reader.widget.TodayWidget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.builtins.ListSerializer
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** 阅读记录：每次阅读一条 Session，统计、时间轴、猫园都从这里算 */
object Stats {
    private val _sessions = MutableStateFlow<List<Session>>(emptyList())
    val sessions: StateFlow<List<Session>> = _sessions

    private val saver = Debounced(300) {
        Store.write(FILE, ListSerializer(Session.serializer()), _sessions.value)
        TodayWidget.refresh(KongyeReaderApp.app)
    }

    internal fun flushNow() = saver.flushNow()

    fun load() {
        _sessions.value = Store.read(FILE, ListSerializer(Session.serializer())) ?: emptyList()
    }

    fun record(s: Session) {
        if (s.millis < 15_000 && !s.finished) return
        _sessions.update { list ->
            val last = list.lastOrNull()
            // 同一本书、隔了不到 3 分钟又接着读，算作同一次
            val merge=last != null && last.bookId == s.bookId && s.start - last.end < 3 * 60_000 && date(last.start) == date(s.start)
            val base = if (merge) mergeSessions(last, s) else s
            val old=if(merge) list.dropLast(1) else list
            val chars=maxOf(base.bookChars,Library.get(s.bookId)?.chars ?: 0)
            val animal=if(isCat(base) && base.gardenAnimal.isBlank()) {
                val pool=visitorPool(Profiles.value)
                val index=old.count { isCat(it) && monday(date(it.start))==monday(date(base.start)) }
                pool[index%pool.size]
            } else base.gardenAnimal
            old+base.copy(bookChars=chars,gardenAnimal=animal)
        }
        saver.poke()
    }

    /** 延续一次阅读，保留两段间的空档和第一次读完的时刻。 */
    internal fun mergeSessions(last: Session, next: Session) = last.copy(
        end = next.end,
        millis = last.millis + next.millis,
        pages = last.pages + next.pages,
        toChapter = next.toChapter.ifEmpty { last.toChapter },
        finished = last.finished || next.finished,
        bookChars = maxOf(last.bookChars, next.bookChars),
        activeSpans = last.spans() + next.spans(),
        finishedAt = last.completionTime ?: next.completionTime,
    )

    private fun visitorPool(profile: Profile)=profile.gardenAnimals.filter { Shop.wearer(it)!=null && profile.has(it) }.ifEmpty { listOf(Shop.MASCOT) }

    /** 旧记录依照升级前猫园的实际排列补齐；之后每次会话固定保存动物。 */
    fun bindAchievementHistory(profile: Profile) {
        if(_sessions.value.none { it.bookChars==0L || (isCat(it) && it.gardenAnimal.isBlank()) }) return
        val pool=visitorPool(profile)
        val indices=HashMap<LocalDate,Int>()
        _sessions.update { list -> list.map { s ->
            var animal=s.gardenAnimal
            if(isCat(s)) {
                val week=monday(date(s.start));val i=indices[week] ?: 0;indices[week]=i+1
                if(animal.isBlank()) animal=pool[i%pool.size]
            }
            s.copy(gardenAnimal=animal,bookChars=maxOf(s.bookChars,Library.get(s.bookId)?.chars ?: 0))
        } }
        saver.poke()
    }

    fun clear() {
        _sessions.value = emptyList()
        CatRest.reset()
        saver.flush()
    }

    private const val FILE = "sessions.json"

    // —— 下面是各页面共用的统计换算 ——

    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    fun today(): LocalDate = LocalDate.now(zone)

    fun monday(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun byDay(list: List<Session>): Map<LocalDate, Long> = ReadingCalendar(list).days

    /** 仅为图表和时间轴裁剪区间，跨日的一次阅读在同一统计周期内仍只有一条。 */
    fun inPeriod(list: List<Session>, first: LocalDate, last: LocalDate = first): List<Session> {
        val z = zone
        val from = first.atStartOfDay(z).toInstant().toEpochMilli()
        val until = last.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
        return list.mapNotNull { s ->
            if (s.end < from || s.start >= until) return@mapNotNull null
            if (s.start >= from && s.end < until) return@mapNotNull s
            val spans = s.spans().mapNotNull { it.clip(from, until) }
            val completion = s.completionTime?.takeIf { it >= from && it < until }
            val start = spans.firstOrNull()?.start ?: completion ?: return@mapNotNull null
            s.copy(
                start = start,
                end = spans.lastOrNull()?.end ?: start,
                millis = spans.sumOf { it.millis },
                pages = if (s.end <= until && spans.isNotEmpty()) s.pages else 0,
                finished = completion != null,
                finishedAt = completion,
                activeSpans = spans,
            )
        }
    }

    fun todayMillis(list: List<Session>): Long = inPeriod(list, today()).sumOf { it.millis }

    /** 连续阅读天数（今天没读的话从昨天往前数） */
    fun streak(list: List<Session>): Int {
        val days = byDay(list).keys
        var d = today()
        if (d !in days) d = d.minusDays(1)
        var n = 0
        while (d in days) {
            n++
            d = d.minusDays(1)
        }
        return n
    }

    /** 能在猫园里“领到一只猫”的阅读：至少 3 分钟 */
    fun isCat(s: Session) = s.millis >= 3 * 60_000 || s.finished
}
