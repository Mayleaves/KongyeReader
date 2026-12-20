package com.kongye.reader.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.kongye.reader.data.AccArt
import com.kongye.reader.data.Profiles
import com.kongye.reader.data.Shop
import com.kongye.reader.data.ShopAccessory
import com.kongye.reader.data.ShopAnimal
import com.kongye.reader.ui.theme.K

/** H 替换原阴影，位于身体下面；正脸猫的背包和翅膀在身后，披风与肩章在身前。 */
private val frontSlots = listOf("F", "G", "E", "B", "C", "D", "A")

/**
 * 商城里的动物，戴着身上的饰品。outfit 不给就用自己装扮过的；flip 让它朝另一边。
 * faceLeft：商城、装扮里的格子统一让头朝左（素材大多朝右，小马大多朝左）。
 * 饰品锚点在动物自己的 SVG 坐标里（tools/import_shop_assets.py 换算），这里按同样的缩放画上去。
 * 墨团的身体由 App 自己画，取景和看板猫一样（同样大小的格子里一样大）。
 */
@Composable
fun Creature(
    id: String,
    modifier: Modifier = Modifier,
    size: Dp? = null,
    outfit: Map<String, String>? = null,
    flip: Boolean = false,
    faceLeft: Boolean = false,
    shadow: Boolean = true,
    /** 鎏金看板猫换姿势：happy / sleep / loaf，不给就是坐着 */
    pose: String? = null,
    /**
     * 看板猫、墨团、鎏金看板猫头上的叶子：看板 HTML 里普通专注时的那片
     * （看板猫、墨团是墨色描边的空心叶，鎏金看板猫是自己的金叶）。商城、装扮里展示用
     */
    leaf: Boolean = false,
    /** 大图显式开启动画；商品格子、动物选择框默认静止，不创建动画时钟。 */
    animate: Boolean = false,
) {
    val animal = Shop.wearer(id) ?: return
    // 空叶的四只猫是正脸坐着的，不用“朝左”
    val native = id in Shop.kongyeCats
    val mirror = flip != (faceLeft && !animal.flip && !native)
    val pieces = outfitPieces(animal, outfit)
    val showGround = shadow && pieces.none { it.slot == "H" }
    val dark = K.c.dark
    val time = if (animate && native) assetTime() else 0f
    // 普通动物共用轻呼吸：仅在绘制时读取动画值，避免逐帧重组饰品和资源。
    // 四只原生猫仍然使用自己的原始动画。
    val breathing = if (animate && !native) {
        val transition = rememberInfiniteTransition(label = "animal breathing")
        val duration = remember(id) { 1800 + (id.hashCode() and 0x7fffffff) % 5 * 100 }
        transition.animateFloat(
            initialValue = 1f, targetValue = 1.018f,
            animationSpec = infiniteRepeatable(tween(duration, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "body height",
        )
    } else null
    val detailClock = if (animate && !native) animalPartTime(id) else null
    // 飞猪自带的光环与帽子互斥，小图也要按图层取舍，但时间仍停在零。
    val replaceHalo = id == "flypig" && pieces.any { it.slot == "A" }
    val layers = if ((animate && !native) || replaceHalo) animalLayers(id) else emptyList()
    val showLeaf = leaf && pieces.none { it.slot == "A" }
    val movingParts = remember(id, layers.map { it.part }) { layers.mapNotNull { it.part }.distinctBy { it.name } }
    val resource = pose?.let { animal.poses[it] } ?: animal.res
    val bodyLayer = if (native) 0 else Shop.drawable("${resource}_body")
    val body = if (native) null else painterResource(if (bodyLayer != 0) bodyLayer else Shop.drawable(resource))
    val ground = if (!native && showGround && bodyLayer != 0) painterResource(Shop.drawable("${resource}_shadow")) else null
    // 看板猫、鎏金看板猫同一套 240x260 坐标，取景也和看板猫一样
    val mascotFrame = id == Shop.GOLDCAT || id == Shop.MASCOT
    Canvas((if (size != null) modifier.size(size) else modifier).semantics { contentDescription = "动物预览：${animal.name}" }) {
        val vb = animal.vb
        val (k, ox, oy) = if (mascotFrame) {
            val s = this.size.minDimension / 210f
            Triple(s, (this.size.width - 240f * s) / 2f, -35f * s)
        } else if (body == null) minimalFrame() else {
            val k = minOf(this.size.width / vb[2], this.size.height / vb[3])
            Triple(k, (this.size.width - vb[2] * k) / 2, (this.size.height - vb[3] * k) / 2)
        }
        withTransform({ if (mirror) scale(-1f, 1f, pivot = center) }) {
            if (native && showGround) withTransform({ translate(ox, oy); scale(k, k, pivot = Offset.Zero) }) {
                drawCatGroundShadow(id, dark)
            }
            if (ground != null) translate(ox, oy) { with(ground) { draw(Size(vb[2] * k, vb[3] * k)) } }
            drawOutfit(animal, pieces, k, ox, oy, behind = true, seconds = time)
            // 以脚下锚点为支点，身体和身上饰品一起舒展；地面阴影及脚下饰品不动。
            val feet = animal.slots["H"]?.y ?: (vb[1] + vb[3] * 0.86f)
            withTransform({
                if (!native) scale(1f, breathing?.value ?: 1f, pivot = Offset(ox + vb[2] * k / 2f, oy + (feet - vb[1]) * k))
            }) {
                val seconds = detailClock?.value ?: time
                if (layers.isNotEmpty()) {
                    drawAnimalLayers(animal, layers, seconds, k, ox, oy, pieces)
                } else if (body != null) translate(ox, oy) { with(body) { draw(Size(vb[2] * k, vb[3] * k)) } }
                else withTransform({ translate(ox, oy); scale(k, k, pivot = Offset.Zero) }) {
                    when (id) {
                        Shop.MASCOT -> drawImportedFocus(dark, time, shadow = false, plainLeaf = showLeaf)
                        Shop.GOLDCAT -> drawGoldFocus(dark, time, showLeaf, shadow = false)
                        Shop.GOLDMIN -> drawGoldMinFocus(dark, time, showLeaf, shadow = false)
                        else -> drawMinimalFocus(dark, time, shadow = false, plainLeaf = showLeaf)
                    }
                }
                drawOutfit(animal, pieces, k, ox, oy, behind = false, parts = movingParts, seconds = seconds)
            }
        }
    }
}

/**
 * 墨团 200x220 坐标在画布上的位置：和看板猫（240x260，CatMascot/DashboardCat 的取景）对齐，
 * 一样大、脚踩在同一条线上。返回 (缩放, 左, 上)
 */
internal fun DrawScope.minimalFrame(): Triple<Float, Float, Float> {
    val s = size.minDimension / 210f
    return Triple(s, (size.width - 240f * s) / 2f + 20f * s, s)
}

internal class Piece(val slot: String, val acc: ShopAccessory, val art: AccArt, val painter: Painter)

/** 动物身上的饰品（outfit 不给就用自己装扮过的） */
@Composable
internal fun outfitPieces(animal: ShopAnimal, outfit: Map<String, String>? = null): List<Piece> {
    val profile by Profiles.state.collectAsState()
    val wear = outfit ?: profile.outfits[animal.id].orEmpty()
    return wear.mapNotNull { (slot, accId) ->
        val acc = Shop.accessory(accId) ?: return@mapNotNull null
        val art = if (slot == "C" && animal.dual && acc.dual != null) acc.dual else acc.main
        val res = Shop.drawable(art.res)
        if (res == 0) null else Piece(slot, acc, art, painterResource(res))
    }
}

/** 披风和肩章搭在肩前，避免被正脸猫的身体全部遮住。 */
private val frontDrapes = setOf("ach_c13", "acc-F-ingot-saddle")

/** 正脸猫的翅膀以背部锚点镜像一份。 */
private val pairedWings = setOf("acc-F-wings", "acc-F-batwings")

/**
 * behind：脚下（H）和正脸猫的背包、翅膀；披风、肩章在肩前。
 * 否则其余部位按次序盖在身体上
 */
internal fun DrawScope.drawOutfit(animal: ShopAnimal, pieces: List<Piece>, k: Float, ox: Float, oy: Float, behind: Boolean, parts: List<AnimalPart> = emptyList(), seconds: Float = 0f, sleeping: Boolean = false, loaf: Boolean = false) {
    val front = animal.id in Shop.kongyeCats
    val back = if (front) listOf("H", "F") else listOf("H")
    val slots = if (behind) back else frontSlots - back.toSet()
    if (front && !behind) for (p in pieces.filter { it.slot == "F" && it.acc.id in frontDrapes }) {
        drawPiece(animal, p, k, ox, oy, seconds, sleeping, loaf)
    }
    for (slot in slots) for (p in pieces.filter { it.slot == slot }) {
        if (front && slot == "F" && p.acc.id in frontDrapes) continue
        // 背包、披风和发条固定在躯干，只有翅膀类饰品跟着翅膀活动。
        val part = parts.firstOrNull { slot in it.attachments && (slot != "F" || p.acc.id in pairedWings) }
        withAnimalPart(animal, part, seconds, k, ox, oy) {
            drawPiece(animal, p, k, ox, oy, seconds, sleeping, loaf)
            if (front && p.acc.id in pairedWings) drawPiece(animal, p, k, ox, oy, seconds, sleeping, loaf, mirror = true)
        }
    }
}

private fun DrawScope.drawPiece(animal: ShopAnimal, p: Piece, k: Float, ox: Float, oy: Float, seconds: Float, sleeping: Boolean, loaf: Boolean, mirror: Boolean = false) {
    val base = animal.slots[p.slot] ?: return
    val a = base.items[p.acc.id] ?: base
    val vb = animal.vb
    // 金猪的脸饰按正脸校过，背饰仍需朝尾部延伸。
    val flipArt = if (p.slot == "F") animal.flip else animal.accFlip ?: animal.flip
    val dir = (if (flipArt) -1f else 1f) * (if (mirror) -1f else 1f)
    // SVG 里是 translate · scale(±s) · rotate；等比缩放和旋转可以交换，缩放直接放进画的尺寸里，
    // 矢量图按最终像素栅格化，不会先画小再放大发糊
    if (k <= 0f) return
    val f = a.s * k
    fun DrawScope.paint(x: Float, y: Float) {
        withTransform({
            translate(x, y)
            scale(dir, 1f, pivot = Offset.Zero)
            rotate(a.r, pivot = Offset.Zero)
        }) {
            translate(p.art.box[0] * f, p.art.box[1] * f) {
                with(p.painter) { draw(Size(p.art.box[2] * f, p.art.box[3] * f)) }
            }
        }
    }
    if (loaf) {
        val small = animal.id == Shop.MINCAT || animal.id == Shop.GOLDMIN
        // 趴姿的头部沿用坐姿原画，缩放、位移和动耳次序与 ImportedCatArt 一致。
        withTransform({ translate(ox, oy); scale(k, k, pivot = Offset.Zero) }) {
            fun DrawScope.place(x: Float, y: Float, factor: Float = 1f) {
                withTransform({ translate(x, y); scale(factor / k, factor / k, pivot = Offset.Zero) }) {
                    paint(0f, 0f)
                }
            }
            if (p.slot == "H") {
                if (small) place(118f, 192f, 1.25f) else place(132f, 235f, 1.2f)
                return@withTransform
            }
            val head = p.slot != "F" && p.slot != "G"
            val group = when {
                !small -> "svg-loaf-breathe"
                head -> "m-min-head-loaf-wrap"
                else -> "m-min-body-loaf"
            }
            assetGroup(group, seconds) {
                when (p.slot) {
                    "G" -> {
                        // 尾尖卷到前爪下方，气球从尾根向上伸，避开脸部。
                        val balloon = p.acc.id == "acc-G-balloon"
                        if (small) place(if (balloon) 173f else 117f, if (balloon) 184f else 196f, .78f)
                        else place(if (balloon) 198f else 126f, if (balloon) 225f else 241f, .78f)
                    }
                    "F" -> {
                        val front = p.acc.id in frontDrapes
                        val side = p.acc.id == "acc-F-backpack" || p.acc.id == "acc-F-windup"
                        when {
                            front && small -> place(91f, 158f, .8f)
                            front -> place(101f, 201f, .82f)
                            side && small -> place(153f, 145f, .82f)
                            side -> place(168f, 186f, .82f)
                            small -> place(124f, 150f, .82f)
                            else -> place(132f, 192f, .82f)
                        }
                    }
                    else -> withTransform({
                        if (small) {
                            translate(91f, 103f); scale(.78f, .78f, pivot = Offset.Zero); translate(-100f, -96f)
                        } else if (animal.id == Shop.GOLDCAT) {
                            translate(95f, 170f); scale(.7f, .7f, pivot = Offset.Zero); translate(-120f, -121f)
                        } else {
                            translate(103f, 161f); scale(.76f, .76f, pivot = Offset.Zero); translate(-120f, -121f)
                        }
                    }) {
                        if (!small && p.slot == "B") assetGroup("svg-ear-r", seconds) { place(a.x, a.y) }
                        else place(a.x, a.y)
                    }
                }
            }
        }
        return
    }
    if (animal.id !in Shop.kongyeCats || p.slot == "H") {
        paint(ox + (a.x - vb[0]) * k, oy + (a.y - vb[1]) * k)
        return
    }
    // 和 ImportedCatArt 用完全相同的原画坐标、嵌套顺序和时钟。睡姿的尾巴改为横放。
    val minimal = animal.id == Shop.MINCAT || animal.id == Shop.GOLDMIN
    withTransform({ translate(ox, oy); scale(k, k, pivot = Offset.Zero) }) {
        fun DrawScope.atAnchor() {
            val tail = sleeping && p.slot == "G"
            val x = if (!tail) a.x else if (minimal) 160f else 193f
            val y = if (!tail) a.y else if (minimal) 187f else 221f
            // 保留矢量画笔的最终栅格化尺寸。
            withTransform({ scale(1f / k, 1f / k, pivot = Offset.Zero) }) { paint(x * k, y * k) }
        }
        when {
            minimal && (p.slot == "F" || p.slot == "G") -> assetGroup("m-min-body", seconds) {
                if (p.slot == "G") assetGroup(if (sleeping) "m-min-tail-sleep" else "m-min-tail", seconds) { atAnchor() }
                else atAnchor()
            }
            minimal -> assetGroup("m-min-head", seconds) { atAnchor() }
            p.slot == "G" -> assetGroup(if (sleeping) "svg-cat-tail-sleep" else "svg-cat-tail", seconds) { atAnchor() }
            else -> assetGroup("svg-cat-breathe", seconds) {
                if (p.slot == "B") assetGroup("svg-ear-r", seconds) { atAnchor() }
                else atAnchor()
            }
        }
    }
}

/** 单件饰品的小图（商城、装扮页） */
@Composable
fun AccessoryArt(acc: ShopAccessory, modifier: Modifier = Modifier) {
    val res = Shop.drawable(acc.main.res)
    if (res != 0) Image(painterResource(res), acc.name, modifier, contentScale = ContentScale.Fit)
}
