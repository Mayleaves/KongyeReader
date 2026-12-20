package com.kongye.reader

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import com.kongye.reader.data.*
import com.kongye.reader.ui.Nav
import com.kongye.reader.ui.Screen
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 在隔离的书库还原来访记录，验证首页、商城、猫园实际渲染的皇冠。 */
internal class GardenChecks(private val test: Instrumentation) {
    private fun mount(dir: File) = synchronized(Profiles) {
        synchronized(Store) {
            Store.init(dir)
            Library.load()
            Settings.load()
            Stats.load()
            CatRest.load()
            Profiles.load()
        }
    }

    fun run() {
        val context = test.targetContext
        check(context.packageName.endsWith(".debug"))
        val output = File(context.filesDir, "garden-fits").apply { mkdirs() }
        val original = Store.root
        val work = File(context.cacheDir, "garden-${System.nanoTime()}").apply { check(mkdirs()) }
        var current: MainActivity? = null
        try {
            mount(work)
            Settings.update { it.copy(theme = 1, resumeLast = false) }
            val ids = Shop.kongyeCats.toList() + "dog"
            val equipped = (ids + "pinkie").associateWith { mapOf("A" to "acc-A-crown") }
            Profiles.update { Profile(owned = equipped.keys + "acc-A-crown", outfits = equipped, egg = false, gardenAnimals = ids) }
            val base = Stats.today().atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            fun visit(i: Int, id: String) {
                val start = base + i * 600000L
                Stats.record(Session(id, id, start, start + 210000, 210000, gardenAnimal = id))
            }
            ids.forEachIndexed(::visit)
            val activity = test.startActivitySync(Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }) as MainActivity
            current = activity
            SystemClock.sleep(4200)

            fun capture(name: String): Int {
                val view = activity.window.decorView
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                val ready = CountDownLatch(1)
                var status = -1
                test.runOnMainSync {
                    PixelCopy.request(activity.window, bitmap, { status = it; ready.countDown() }, Handler(Looper.getMainLooper()))
                }
                check(ready.await(5, TimeUnit.SECONDS) && status == PixelCopy.SUCCESS)
                File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                // 皇冠上的红珠。用相对像素数对照裸装，避开右上角的计数和背景太阳。
                var count = 0
                for (y in view.height / 5 until view.height * 9 / 10) for (x in 0 until view.width) {
                    val pixel = bitmap.getPixel(x, y)
                    if (pixel shr 16 and 255 > 220 && pixel shr 8 and 255 < 100 && pixel and 255 < 110) count++
                }
                bitmap.recycle()
                return count
            }
            capture("home")
            test.runOnMainSync { Nav.push(Screen.Shop) }
            SystemClock.sleep(1800)
            capture("shop")
            test.runOnMainSync { Nav.home(); Nav.push(Screen.Garden) }
            SystemClock.sleep(1500)
            val all = capture("garden")
            for (id in Shop.kongyeCats) {
                test.runOnMainSync { Profiles.update { it.copy(outfits = equipped - id) } }
                SystemClock.sleep(400)
                val without = capture("without-$id")
                check(without < all - 5) { "$id crown missing in garden: $without vs $all" }
            }
            test.runOnMainSync {
                Stats.clear()
                Profiles.update { it.copy(gardenAnimals = listOf("pinkie"), outfits = equipped) }
                visit(0, "pinkie")
            }
            val archive = ByteArrayOutputStream().also { Backup.write(it) }.toByteArray()
            Backup.restore(archive.inputStream())
            SystemClock.sleep(1200)
            val rendered = capture("restored")
            check(rendered > 5 && Stats.sessions.value.single().gardenAnimal == "pinkie")
            check("pinkie" in Profiles.value.owned)
            File(output, "result.txt").writeText("PASS four crowns; restored visitor available=${Shop.wearer("pinkie") != null}, visible pixels=$rendered")
        } finally {
            test.runOnMainSync { current?.finish() }
            test.waitForIdleSync()
            mount(original)
            work.deleteRecursively()
        }
    }
}
