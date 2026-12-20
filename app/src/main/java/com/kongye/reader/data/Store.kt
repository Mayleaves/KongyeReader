package com.kongye.reader.data

import com.kongye.reader.ui.components.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** 应用私有目录里的 JSON 文件读写。写入先落临时文件再改名，进程被杀也不会留下半个文件 */
object Store {
    lateinit var root: File
        private set
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun init(dir: File) {
        Library.resumeRepair(dir)
        BackupArchive.recover(dir)
        root = dir
    }

    fun <T> read(name: String, ser: KSerializer<T>): T? = runCatching {
        val f = File(root, name)
        if (f.exists()) json.decodeFromString(ser, f.readText()) else null
    }.getOrNull()

    @Synchronized
    fun <T> write(name: String, ser: KSerializer<T>, value: T) {
        val f = File(root, name)
        val tmp = File(root, "$name.tmp")
        tmp.writeText(json.encodeToString(ser, value))
        // 两个文件位于同一目录。替换失败时保留原件，备份也不能继续使用旧文件。
        if (!tmp.renameTo(f)) throw IOException("保存 $name 失败，请检查可用空间")
    }
}

/** 合并短时间内的多次保存：翻页时进度一直在变，只在停下来后写一次盘 */
class Debounced(private val delayMs: Long, private val action: () -> Unit) {
    private var job: Job? = null

    private fun saveInBackground() {
        try {
            synchronized(Store) { action() }
        } catch (_: IOException) {
            Toast.show("数据保存失败，请检查可用空间")
        }
    }

    @Synchronized
    fun poke() {
        job?.cancel()
        job = Store.io.launch {
            delay(delayMs)
            saveInBackground()
        }
    }

    @Synchronized
    fun flush() {
        job?.cancel()
        job = Store.io.launch { saveInBackground() }
    }

    /** 只在备份的 IO 线程调用。与后台任务共用锁，读取状态和实际写盘不可分开。 */
    fun flushNow() = synchronized(Store) {
        synchronized(this) { job?.cancel() }
        action()
    }
}
