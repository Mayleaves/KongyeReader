package com.kongye.reader

import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.kongye.reader.data.BookContent
import com.kongye.reader.data.Bookmark
import com.kongye.reader.data.Chapter
import com.kongye.reader.data.Importer
import com.kongye.reader.data.Library
import com.kongye.reader.data.TxtParser
import com.kongye.reader.ui.reader.Geo
import com.kongye.reader.ui.reader.PageSpec
import com.kongye.reader.ui.reader.Paginator
import com.kongye.reader.ui.reader.ReaderState
import com.kongye.reader.ui.reader.ScrollReader
import com.kongye.reader.ui.reader.StatusInfo
import com.kongye.reader.ui.theme.LightPalette
import com.kongye.reader.ui.theme.LocalPalette
import com.kongye.reader.ui.theme.Papers
import java.io.File

/** 仅在独立调试包中使用合成样本。直接渲染滚动组件，不产生阅读会话。 */
internal class ReaderRegressionChecks(private val test: Instrumentation) {
    fun run() {
        check(test.targetContext.packageName.endsWith(".debug"))
        sections()
        repair()
        scroll(singleScreen = false)
        scroll(singleScreen = true)
    }

    private fun sections() {
        val heading = TxtParser.parse("第一章 春日\n风吹过院子。")
        check(heading.chapters.single().title == "第一章 春日")
        check(heading.content == "风吹过院子。")
        val section = TxtParser.parse("第 1 节\n正文只有一节。")
        check(TxtParser.reparse(BookContent(section.content, section.chapters)).chapters.single().title == "第 1 节")
        val named = TxtParser.parse("第 1 节\n甲\n第 2 节\n乙")
        for (toc in listOf(named.chapters, named.chapters.map { it.copy(automaticTitle = null) })) {
            val again = TxtParser.reparse(BookContent(named.content, toc))
            check(again.chapters.map { it.title } == listOf("第 1 节", "第 2 节") && again.content == "甲\n乙")
        }
        val long = "甲".repeat(10000) + "界" + "乙".repeat(10000)
        val titled = TxtParser.parse("第一章 春日\n$long")
        check(titled.chapters.size > 1 && titled.chapters.first().title == "第一章 春日")
        val reparsed = TxtParser.reparse(BookContent(titled.content, titled.chapters))
        check(reparsed.content == long && reparsed.chapters == titled.chapters)
        for (source in listOf(long, "甲".repeat(9999) + "📖" + long, long + "\n尾行", "甲".repeat(10000) + "\n" + long)) {
            val p = TxtParser.parse(source)
            val book = BookContent(p.content, p.chapters)
            check(book.chapters.indices.joinToString("") { book.body(it) } == source.replace("\n", ""))
            check(book.chapters.none { source[it.start].isLowSurrogate() || source[it.end - 1].isHighSurrogate() })
            check(TxtParser.reparse(book).content == source)
        }
        // 旧目录跳过了 10000 处的“界”，且第二个断点恰好在书尾前一个字。
        val original = long + "尾"
        val legacy = listOf(Chapter("第 1 节", 0, 10000), Chapter("第 2 节", 10001, 20001))
        val fixed = BookContent(original, TxtParser.recoverSections(original, legacy))
        check(fixed.body(0) + fixed.body(1) == original)
        check(TxtParser.reparse(BookContent(original, legacy)).content == original)
    }

    private fun until(label: String, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < deadline) {
            var ok = false
            test.runOnMainSync { ok = predicate() }
            if (ok) return
            SystemClock.sleep(70)
        }
        error("Timeout: $label")
    }

    private fun repair() {
        val input = File.createTempFile("reader-repair-", ".txt", test.targetContext.filesDir)
        val text = "PK赛规则 " + input.name + "\n第一章 开场\n今天是比赛日，所有选手都到了。"
        input.writeText(text)
        fun importFile() {
            test.runOnMainSync {
                Importer.failure = null
                Importer.start(listOf(Uri.fromFile(input)), false)
            }
            until("import") { Importer.busy == null }
            check(Importer.failure == null) { "Import failed: ${Importer.failure}" }
        }
        try {
            importFile()
            val id = Library.books.value.single { it.sourceName == input.name }.id
            val mark = Bookmark(1, 3, "比赛日", 1L)
            Library.update(id) { it.copy(title = "保留名称", chapter = 1, offset = 3, progress = 0.75f, bookmarks = listOf(mark)) }
            val initial = Library.loadContent(id)!!
            check(initial.text.startsWith("PK赛规则") && initial.chapters.size == 2)
            val dir = Library.dir(id)
            for (file in listOf("content.txt", "toc.json")) {
                if (file == "content.txt") check(File(dir, file).delete())
                else File(dir, file).writeText("""[{"title":"越界","start":0,"end":9000000}]""")
                check(Library.loadContent(id) == null)
                importFile()
                val restored = Library.books.value.single { it.sourceName == input.name }
                check(restored.id == id && restored.title == "保留名称" && restored.chapter == 1 && restored.offset == 3)
                check(restored.progress == 0.75f && restored.bookmarks == listOf(mark))
                check(Library.loadContent(id)?.text == initial.text)
            }
            check(Library.saveChapter(id, 1, "保留修改", "导入后手动编辑。"))
            importFile()
            check(Library.loadContent(id)?.body(1) == "导入后手动编辑。")
            // 正文已换而目录尚未提交时模拟进程退出，重新读书应使用完整旧版。
            val body = File(dir, "content.txt")
            val toc = File(dir, "toc.json")
            check(body.renameTo(File(dir, "content.txt.previous")))
            body.writeText("未提交")
            File(dir, "toc.json.pending").writeText("[]")
            check(Library.loadContent(id)?.body(1) == "导入后手动编辑。")
            // 读目录遇到 I/O 错误，不能当作目录损坏并用原书覆盖编辑。
            val tmp = File(dir, "hold.json")
            check(toc.renameTo(tmp) && toc.mkdir())
            try {
                val error = runCatching { Library.needsRepair(Library.get(id)!!) }.exceptionOrNull()
                check(error is java.io.IOException) { "Unexpected I/O classification: $error" }
            } finally {
                check(toc.delete() && tmp.renameTo(toc))
            }
            check(Library.loadContent(id)?.body(1) == "导入后手动编辑。")
            // 目录明确损坏时应能重导，同时留下改过的旧正文。
            toc.writeText("{")
            importFile()
            check(Library.loadContent(id)?.text == initial.text)
            check(File(dir, "recovery").listFiles()?.any { it.readText().contains("导入后手动编辑。") } == true)
        } finally {
            Library.books.value.singleOrNull { it.sourceName == input.name }?.let { Library.remove(it.id) }
            input.delete()
        }
    }

    private fun scroll(singleScreen: Boolean) {
        val count = if (singleScreen) 3 else 27
        val parsed = TxtParser.parse((1..count).joinToString("\n") { n ->
            "第" + n + "章\n" + when {
                singleScreen -> "短章$n"
                n == 1 -> "甲".repeat(5999) + "📖" + "乙".repeat(2000)
                n == 25 -> "这是用于滚动测试的长段落。".repeat(90)
                else -> "短章$n"
            }
        })
        check(parsed.chapters.size == count)
        val content = BookContent(parsed.content, parsed.chapters)
        val state = ReaderState(content, 0, 0)
        val activity = test.startActivitySync(Intent(test.targetContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }) as MainActivity
        // 测试线程可能在首次重组前轮询。先创建列表状态，等真实布局完成再断言。
        val list = LazyListState()
        try {
            test.runOnMainSync {
                activity.setContent {
                    val density = LocalDensity.current
                    val measurer = rememberTextMeasurer(cacheSize = 0)
                    val spec = with(density) {
                        PageSpec(300.dp.roundToPx(), 420.dp.roundToPx(), 15f, 1.5f, 0.4f, 2f, 0, this.density, fontScale)
                    }
                    val pg = remember(spec) { Paginator(content, spec, measurer) }
                    LaunchedEffect(pg, state.chapter) {
                        state.paginator = pg
                        state.prepareWindow(pg, spec.height)
                    }
                    CompositionLocalProvider(LocalPalette provides LightPalette) {
                        ScrollReader(state, content, Papers[0],
                            Geo(0, 0, 300.dp, 420.dp, 0.dp, 0.dp, 0.dp),
                            StatusInfo("", -1), false, list, null, Modifier) { ch, page, _ ->
                            state.chapter = ch
                            state.page = page
                        }
                    }
                }
            }
            fun jumpNearEnd() {
                val target = state.last - 1
                test.runOnMainSync { state.jump(target, 1) }
                until("seek to penultimate short chapter") {
                    state.anchor == 1 && !list.canScrollForward &&
                        list.layoutInfo.visibleItemsInfo.lastOrNull()?.let { (it.key as Long) shr 32 == state.last.toLong() } == true
                }
                test.waitForIdleSync()
                test.runOnMainSync { check(state.chapter == target && state.anchor == 1) }
            }
            if (singleScreen) {
                until("whole book fits") { list.layoutInfo.visibleItemsInfo.size == count && !list.canScrollForward }
                jumpNearEnd()
                return
            }
            until("first screen") { state.layouts.containsKey(3) && list.canScrollForward }
            test.runOnMainSync {
                val chunks = state.layouts.getValue(0).layouts.map { it.layoutInput.text.text }
                check(chunks.size > 1 && chunks.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
            }
            until("short chapters to final chapter") {
                if (state.chapter == state.last && !list.canScrollForward) true
                else { list.dispatchRawDelta(100000f); false }
            }
            test.runOnMainSync { state.jump(12, 0) }
            until("jump to chapter 13") {
                state.layouts.containsKey(12) && list.layoutInfo.visibleItemsInfo.firstOrNull()?.let { (it.key as Long) shr 32 == 12L } == true
            }
            check(state.layouts.size < content.chapters.size)
            until("backward through short chapters") {
                if (state.chapter == 0 && !list.canScrollBackward) true
                else { list.dispatchRawDelta(-100000f); false }
            }
            jumpNearEnd()
            test.runOnMainSync { state.jump(state.last) }
            until("jump to short final chapter") {
                state.chapter == state.last && state.anchor == 0 && list.layoutInfo.visibleItemsInfo.lastOrNull()?.let { (it.key as Long) shr 32 == state.last.toLong() } == true
            }
        } finally {
            test.runOnMainSync { activity.finish() }
        }
    }
}
