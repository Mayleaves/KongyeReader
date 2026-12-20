package com.kongye.reader

import android.app.Instrumentation
import com.kongye.reader.data.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 只在调试包的独立临时目录中验证。既有云配置、书架和阅读记录不参与测试。 */
internal class LocalBackupChecks(private val test: Instrumentation) {
    private fun mount(dir: File) = synchronized(Profiles) {
        synchronized(Store) {
            Store.init(dir)
            Settings.load()
            Library.load()
            Stats.load()
            CatRest.load()
            Profiles.load()
        }
    }

    private fun archive(vararg files: Pair<String, String>): ByteArray =
        ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                for ((name, text) in listOf("kongye-reader-backup.txt" to "fixture") + files) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    fun run() {
        check(test.targetContext.packageName.endsWith(".debug"))
        val original = Store.root
        val dir = File(test.targetContext.cacheDir, "backup-test-${System.nanoTime()}")
        check(dir.mkdir())
        try {
            mount(dir)
            val cloud = CloudConfig("https://fixture.invalid", "fixture", "local")
            Backup.saveCloud(cloud)
            val book = Library.dir("a").apply { mkdirs() }
            val content = File(book, "content.txt").apply { writeText("abc") }
            val recovered = File(book, "recovery/123.txt").apply { parentFile!!.mkdirs(); writeText("older") }
            File(book, "toc.json").writeText("""[{"title":"one","start":0,"end":3}]""")
            Library.add(Book("a", "A", chars=3, chapterCount=1, metaScanned=true))
            Stats.record(Session("a", "A", 1000, 21000, 20000))
            CatRest.wake(20000)
            Profiles.count("test-saved")
            Settings.update { it.copy(fontSize=29) }
            // 不等延迟保存触发，直接备份。
            val snapshot = ByteArrayOutputStream().also { Backup.write(it) }.toByteArray()
            val empty = "library.json" to "[]"
            val legacy = archive(empty, "cloud.json" to "{}", "fonts/test" to "ignore")
            val second = (4..legacy.size-4).first { i ->
                legacy[i]==80.toByte() && legacy[i+1]==75.toByte() && legacy[i+2]==3.toByte() && legacy[i+3]==4.toByte()
            }
            val badCrc = legacy.copyOf()
            val central = (4..badCrc.size-20).first { i ->
                badCrc[i]==80.toByte() && badCrc[i+1]==75.toByte() && badCrc[i+2]==1.toByte() && badCrc[i+3]==2.toByte()
            }
            badCrc[central+16] = (badCrc[central+16].toInt() xor 1).toByte()
            val badBook = "library.json" to """[{"id":"broken","title":"B"}]"""
            val cases = mapOf(
                "truncated marker" to legacy.copyOf(30),
                "entry boundary" to legacy.copyOf(second),
                "missing central directory" to snapshot.copyOf(snapshot.size - 22),
                "invalid CRC" to badCrc,
                "marker only" to archive(),
                "missing library" to archive("settings.json" to "{}"),
                "invalid metadata" to archive(empty, "sessions.json" to "{"),
                "invalid library" to archive("library.json" to "{"),
                "unindexed book" to archive(empty, "books/orphan/content.txt" to "abc",
                    "books/orphan/toc.json" to """[{"title":"x","start":0,"end":3}]"""),
                "stale backup index" to archive("library.json" to """[{"id":"old","title":"A","chars":5}]""",
                    "books/old/content.txt" to "abc", "books/old/toc.json" to """[{"title":"x","start":0,"end":3}]"""),
                "missing text" to archive(badBook),
                "invalid chapters" to archive(badBook, "books/broken/content.txt" to "abc",
                    "books/broken/toc.json" to """[{"title":"x","start":0,"end":9}]"""),
                "bad path" to archive(empty, "../escape.txt" to "no"),
            )
            for ((label, bytes) in cases) {
                val error = runCatching { Backup.restore(bytes.inputStream()) }.exceptionOrNull() ?: error("Accepted $label")
                check(error.message?.contains("未替换当前书库")==true) { "Unexpected result for $label: $error" }
                if (label=="missing library") check(error.message?.contains("缺少书架索引")==true)
                check(content.readText()=="abc" && Library.get("a") != null && Settings.value.fontSize==29) { "Changed originals after $label" }
                check(Stats.sessions.value.single().millis==20000L && Backup.cloud()==cloud)
            }
            // 升级前的格式可无可选状态文件，正文按 UTF-16 编号，允许章节间隔一个换行。
            val text = "甲".repeat(16383) + "🍃\n乙"
            val earlier = archive(
                "library.json" to """[{"id":"old","title":"早期书籍","metaScanned":true}]""",
                "books/old/content.txt" to text,
                "books/old/toc.json" to """[{"title":"一","start":0,"end":16385},{"title":"二","start":16386,"end":16387}]""",
            )
            Backup.restore(earlier.inputStream())
            check(Library.loadContent("old")?.text==text)
            Backup.restore(legacy.inputStream())
            check(Library.books.value.isEmpty() && !book.exists())
            check(Stats.sessions.value.isEmpty() && Settings.value==AppSettings())
            check(CatRest.state.value==CatWakeMemory() && "test-saved" !in Profiles.value.counters)
            check(Backup.cloud()==cloud && !File(dir,"fonts/test").exists())
            Backup.restore(snapshot.inputStream())
            check(content.readText()=="abc" && Library.get("a")?.title=="A")
            check(recovered.readText()=="older")
            check(Stats.sessions.value.single().millis==20000L && Settings.value.fontSize==29)
            check(CatRest.state.value.readingMillis==20000L && Profiles.value.counters["test-saved"]==1)
            check(Backup.cloud()==cloud)
            // 本机索引损坏时拒绝导出，保留原始文件，仍允许用户明确恢复完好的书库。
            val index = File(dir, "library.json")
            for (bad in listOf("{", "[]")) {
                index.writeText(bad)
                mount(dir)
                check(runCatching { Backup.write(ByteArrayOutputStream()) }.isFailure)
                check(index.readText() == bad && content.readText() == "abc")
                Backup.restore(snapshot.inputStream())
                check(!Library.indexUnreadable && Library.get("a") != null)
            }
            // 编辑后的正文和目录都完整，旧书架的字数和章节数尚未落盘。
            Library.update("a") { it.copy(chars = 2, chapterCount = 2) }
            val updated = ByteArrayOutputStream().also { Backup.write(it) }.toByteArray()
            Backup.restore(updated.inputStream())
            check(Library.get("a")?.let { it.chars == 3L && it.chapterCount == 1 } == true)
            check(content.readText() == "abc")
            // 模拟修复导入在原书暂存后退出。
            val saved = Library.repairCopy(dir, "a")
            saved.parentFile?.mkdirs()
            check(book.renameTo(saved))
            mount(dir)
            check(content.readText() == "abc" && !saved.exists())
            // 模拟书籍已换入、进程在提交前终止。重启时必须放回整目录。
            val work = File(dir,".backup-restore")
            File(work,"old").mkdirs()
            File(work,"next").mkdirs()
            File(work,"pending").writeText("books\nlibrary.json\nsessions.json\nsettings.json\nprofile.json\ncat-rest.json")
            check(File(dir,"books").renameTo(File(work,"old/books")))
            check(File(dir,"books").mkdir())
            mount(dir)
            check(content.readText()=="abc" && !work.exists())
        } finally {
            mount(original)
            dir.deleteRecursively()
        }
    }
}
