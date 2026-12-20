package com.kongye.reader.data

import com.kongye.reader.KongyeReaderApp
import com.kongye.reader.widget.TodayWidget
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 只替换应用管理的书和状态。WebDAV 配置、字体、词典等本机文件不参与交换。 */
internal object BackupArchive {
    private const val MARKER = "kongye-reader-backup.txt"
    private const val WORK = ".backup-restore"
    private val metadata = listOf("library.json", "settings.json", "sessions.json", "profile.json", "cat-rest.json")
    private val managed = metadata + "books"
    private val bookFiles = listOf("content.txt", "toc.json", "cover", "recognized.json", "source.epub")
    private val recoveredText = Regex("[0-9]+[.]txt")

    private class InvalidData(message: String) : IOException(message)
    private fun invalid(): Nothing = throw InvalidData("备份文件不完整或已损坏")

    private fun validId(id: String) = id.isNotBlank() && id != "." && id != ".." &&
        '/' !in id && '\\' !in id && '\u0000' !in id

    private fun library(root: File): List<Book> {
        val file = File(root, "library.json")
        if (!file.isFile) throw InvalidData("备份缺少书架索引")
        val books = Store.json.decodeFromString(ListSerializer(Book.serializer()), file.readText())
        val seen = HashSet<String>()
        if (books.any { !validId(it.id) || !seen.add(it.id) }) invalid()
        return books
    }

    private fun validateBook(root: File, book: Book, exporting: Boolean = false): Book {
        val dir = File(root, "books/${book.id}")
        if (!File(dir, "content.txt").isFile || !File(dir, "toc.json").isFile) {
            throw InvalidData("《${book.title}》缺少正文或目录")
        }
        val raw = Store.json.decodeFromString(ListSerializer(Chapter.serializer()), File(dir, "toc.json").readText())
        // 目录用 UTF-16 偏移。按块计数，只保留各章边界以及旧版分节修复所需的下一个字符。
        val boundaries = HashMap<Int, Char>()
        val offsets = raw.flatMap { listOf(it.end, it.end + 1) }.sorted()
        var pos = 0
        var length = 0
        val buffer = CharArray(16384)
        InputStreamReader(File(dir, "content.txt").inputStream(), Charsets.UTF_8.newDecoder()).use { reader ->
            while (true) {
                val n = reader.read(buffer)
                if (n < 0) break
                if (length > Int.MAX_VALUE - n) invalid()
                while (pos < offsets.size && offsets[pos] < length + n) {
                    val offset = offsets[pos++]
                    if (offset >= length) boundaries[offset] = buffer[offset - length]
                }
                length += n
            }
        }
        val stale = (book.chars > 0 && length.toLong() != book.chars) ||
            (book.chapterCount > 0 && raw.size != book.chapterCount)
        if ((!exporting && stale) || (length == 0 && book.chars > 0) ||
            Library.checkedChapters(length, raw, boundaries::get) == null) {
            throw InvalidData("《${book.title}》的正文或目录不完整")
        }
        // 编辑提交后进程可能在书架落盘前被终止。只依据校验通过的正文和目录重建导出副本的派生值。
        return if (exporting) book.copy(chars = length.toLong(), chapterCount = raw.size) else book
    }

    private fun validate(root: File) {
        fun <T> optional(name: String, serializer: KSerializer<T>) {
            val f = File(root, name)
            if (f.isFile) Store.json.decodeFromString(serializer, f.readText())
        }
        optional("settings.json", AppSettings.serializer())
        optional("sessions.json", ListSerializer(Session.serializer()))
        optional("profile.json", Profile.serializer())
        optional("cat-rest.json", CatWakeMemory.serializer())
        val books = library(root)
        val ids = books.mapTo(HashSet()) { it.id }
        if (File(root, "books").listFiles()?.any { it.name !in ids } == true) {
            throw InvalidData("书架索引与备份中的书籍不一致")
        }
        for (book in books) validateBook(root, book)
    }

    private fun flush() {
        Settings.flushNow()
        // 明确恢复有效备份时保留损坏的原索引供回滚，不允许先把它清空。
        if (!Library.indexUnreadable) Library.flushNow()
        Stats.flushNow()
        Profiles.flushNow()
        CatRest.flushNow()
    }

    fun write(root: File, out: OutputStream) = synchronized(Library) {
        if (Library.indexUnreadable) throw IOException("当前书架索引无法读取，已停止备份以保护原数据")
        ZipOutputStream(out.buffered()).use { zip ->
            fun add(file: File) {
                zip.putNextEntry(ZipEntry(file.relativeTo(root).invariantSeparatorsPath))
                file.inputStream().use { it.copyTo(zip, 64 * 1024) }
                zip.closeEntry()
            }
            val books = synchronized(Store) {
                flush()
                metadata.filterNot { it == "library.json" }.forEach { add(File(root, it)) }
                library(root)
            }
            val index = ArrayList<Book>(books.size)
            for (book in books) {
                val dir = Library.dir(book.id)
                Library.recoverWrite(dir)
                index.add(validateBook(root, book, exporting = true))
                for (name in bookFiles) {
                    val file = File(dir, name)
                    if (name == "content.txt" || name == "toc.json" || file.exists()) add(file)
                }
                File(dir, "recovery").listFiles()?.forEach { file ->
                    if (file.isFile && recoveredText.matches(file.name)) add(file)
                }
            }
            zip.putNextEntry(ZipEntry("library.json"))
            zip.write(Store.json.encodeToString(ListSerializer(Book.serializer()), index).toByteArray())
            zip.closeEntry()
            // 完成所有文件后才写标记，导出中途失败时即使 ZIP 被正常关闭也不可恢复。
            zip.putNextEntry(ZipEntry(MARKER))
            zip.write("空叶阅读备份 ${Date()}".toByteArray())
            zip.closeEntry()
        }
    }

    /** ZipInputStream 校验每项的 CRC；还要核对中央目录，否则在条目边界截断也会正常结束。 */
    private fun extract(archive: File, dest: File) {
        val names = HashSet<String>()
        ZipFile(archive).use { index ->
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    val parts = name.removeSuffix("/").split('/')
                    if (!names.add(name) || !parts.all(::validId)) invalid()
                    val central = index.getEntry(name) ?: invalid()
                    val bookFile = parts[0] == "books" && (
                        (parts.size == 3 && parts[2] in bookFiles) ||
                        (parts.size == 4 && parts[2] == "recovery" && recoveredText.matches(parts[3])))
                    if (!entry.isDirectory && (name in metadata || bookFile)) {
                        val file = File(dest, name)
                        file.parentFile?.mkdirs()
                        file.outputStream().use { zip.copyTo(it, 64 * 1024) }
                    }
                    zip.closeEntry()
                    if (entry.crc != central.crc || entry.size != central.size ||
                        entry.compressedSize != central.compressedSize || entry.method != central.method) invalid()
                }
            }
            if (names.size != index.size() || MARKER !in names || index.getEntry(MARKER).size <= 0) invalid()
        }
        validate(dest)
    }

    private fun move(from: File, to: File) {
        if (!from.renameTo(to)) throw IOException("替换备份数据失败，请检查可用空间")
    }

    /** 中途退出时会留下 pending。先撤回已安装的部分，再逐项放回原件；重复执行仍然安全。 */
    private fun rollback(root: File, work: File) {
        val pending = File(work, "pending")
        if (!pending.isFile) return
        val original = pending.readLines().toSet()
        for (name in managed) {
            val old = File(work, "old/$name")
            val target = File(root, name)
            if (old.exists() || name !in original) {
                if (target.exists()) move(target, File(work, "next/$name"))
                if (old.exists()) move(old, target)
            }
        }
        if (!pending.delete()) throw IOException("未能结束备份回滚")
    }

    /** Store 初始化时先完成上次中断的回滚，之后才允许各模块读取文件。 */
    fun recover(root: File) {
        val work = File(root, WORK)
        if (work.exists()) {
            rollback(root, work)
            work.deleteRecursively()
        }
    }

    private fun reload() {
        Settings.load()
        Library.load()
        Stats.load()
        CatRest.load()
        Profiles.load()
        Stats.bindAchievementHistory(Profiles.value)
        Profiles.syncReading(Stats.sessions.value)
    }

    private fun install(root: File, work: File) {
        val old = File(work, "old")
        if (!old.mkdir()) throw IOException("无法暂存原有数据")
        val pending = File(work, "pending")
        val original = managed.filter { File(root, it).exists() }
        val journal = File(work, "original")
        journal.writeText(original.joinToString("\n"))
        move(journal, pending)
        try {
            for (name in original) move(File(root, name), File(old, name))
            for (name in managed) {
                val next = File(work, "next/$name")
                if (next.exists()) move(next, File(root, name))
            }
            reload()
            if (!pending.delete()) throw IOException("恢复数据失败")
        } catch (failure: Throwable) {
            rollback(root, work)
            reload()
            throw failure
        }
    }

    fun restore(root: File, input: InputStream) {
        recover(root)
        val work = File(root, WORK)
        val next = File(work, "next")
        if (!work.mkdir() || !next.mkdir()) throw IOException("可用空间不足或无法创建恢复目录，未替换当前书库")
        try {
            val archive = File(work, "backup.zip")
            try {
                archive.outputStream().use { input.copyTo(it, 64 * 1024) }
                extract(archive, next)
            } catch (e: Exception) {
                // 此阶段还未开始交换数据。安装或回滚故障不应显示“未替换”。
                val reason = when (e) {
                    is InvalidData -> e.message
                    is ZipException, is EOFException, is java.nio.charset.CharacterCodingException -> "备份文件不完整或已损坏"
                    is IllegalArgumentException -> "备份数据格式异常，请检查文件和应用版本"
                    is IOException -> "无法读取或暂存备份，请检查文件和可用空间"
                    else -> throw e
                }
                throw IOException("$reason，未替换当前书库", e)
            }
            archive.delete()
            // 只在落盘、同文件系统改名和重新载入期间锁定。解压和大文件校验在锁外进行。
            synchronized(Library) {
                synchronized(Profiles) {
                    synchronized(Store) {
                        flush()
                        install(root, work)
                    }
                }
            }
            runCatching { TodayWidget.refresh(KongyeReaderApp.app) }
        } finally {
            if (!File(work, "pending").exists()) work.deleteRecursively()
        }
    }
}
