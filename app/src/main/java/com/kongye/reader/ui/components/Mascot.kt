package com.kongye.reader.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kongye.reader.data.Shop
import com.kongye.reader.ui.theme.K

/** 吉祥物黑猫的画稿，坐标系 200×200 */
object CatArt {
    val head by lazy { svgPath("M56 88C54 70 59 56 65 46L68 24C69 19 74 18 77 21L93 41C97 40 103 40 107 41L123 21C126 18 131 19 132 24L135 46C141 56 146 70 144 88C142 110 124 124 100 124C76 124 58 110 56 88Z") }
    val ears by lazy { svgPath("M71 30L76 40M129 30L124 40") }
    val hangBody by lazy { svgPath("M70 160C64 128 74 104 100 100C126 104 136 128 130 160C124 172 76 172 70 160Z") }
    val hangTail by lazy { svgPath("M104 158C98 172 106 182 100 194") }
    val hangLegs by lazy { svgPath("M82 160L80 178M118 160L120 178") }
    val hangArms by lazy { svgPath("M82 32L76 78M118 30L124 78") }
}

enum class CatPose { SIT, LOAF }

@Composable
fun CatMascot(
    modifier: Modifier = Modifier,
    size: Dp = 160.dp,
    color: Color = K.c.ink,
    eye: Color = K.c.eye,
    detail: Color? = null,
    accent: Boolean = false,
    shadow: Boolean = true,
    blink: Boolean = false,
    sleep: Boolean = false,
    pose: CatPose = CatPose.SIT,
    flip: Boolean = false,
    look: Float = 1f,
    /** 墨团（200x220 的画稿），取景和经典猫一样，同样大小一样大 */
    minimal: Boolean = false,
    /** 鎏金看板猫（猫园里也会趴着、睡觉；颜色是自己的） */
    gold: Boolean = false,
    /** 鎏金墨团：墨团的取景和姿势，颜色是自己的 */
    goldMin: Boolean = false,
    /** 只有猫园来客传入装扮，空状态、关于页等插画保持原样。 */
    outfit: Map<String, String> = emptyMap(),
) {
    val c = K.c
    val loaf = pose == CatPose.LOAF
    val time = if (blink || loaf) assetTime() else 0f
    val bodyColor = color.takeIf { it != c.ink }
    val eyeColor = eye.takeIf { bodyColor != null }
    val id = when {
        goldMin -> Shop.GOLDMIN
        minimal -> Shop.MINCAT
        gold -> Shop.GOLDCAT
        else -> Shop.MASCOT
    }
    val animal = if (outfit.isEmpty()) null else Shop.wearer(id)
    val pieces = if (animal == null) emptyList() else outfitPieces(animal, outfit)
    val ground = shadow && pieces.none { it.slot == "H" }
    val leaf = accent && pieces.none { it.slot == "A" }
    Canvas(modifier.size(size)) {
        val small = minimal || goldMin
        val scale = this.size.minDimension / (if (loaf) 200f else 210f)
        val (k, ox, oy) = when {
            loaf && small -> Triple(scale, -18f * scale, -15f * scale)
            loaf -> Triple(scale, -32f * scale, -55f * scale)
            small -> minimalFrame()
            else -> Triple(scale, (this.size.width - 240f * scale) / 2f, -35f * scale)
        }
        withTransform({ if (flip) scale(-1f, 1f, pivot = center) }) {
            fun dress(behind: Boolean) {
                if (animal != null) drawOutfit(animal, pieces, k, ox, oy, behind, seconds = time, sleeping = sleep, loaf = loaf)
            }
            dress(true)
            withTransform({ translate(ox, oy); scale(k, k, pivot = Offset.Zero) }) {
                when (id) {
                    Shop.GOLDMIN -> when {
                        loaf -> drawGoldMinLoaf(c.dark, time, ground)
                        sleep -> drawGoldMinSleep(c.dark, time, leaf, ground)
                        else -> drawGoldMinFocus(c.dark, time, leaf, shadow = ground)
                    }
                    Shop.MINCAT -> when {
                        loaf -> drawMinimalLoaf(c.dark, time, bodyColor, eyeColor, ground)
                        sleep -> drawMinimalSleep(c.dark, time, leaf, bodyColor, ground)
                        else -> drawMinimalFocus(c.dark, time, leaf, bodyColor = bodyColor, shadow = ground)
                    }
                    Shop.GOLDCAT -> when {
                        loaf -> drawGoldLoaf(c.dark, time, ground)
                        sleep -> drawGoldSleep(c.dark, time, leaf, ground)
                        else -> drawGoldFocus(c.dark, time, leaf, shadow = ground)
                    }
                    else -> when {
                        loaf -> drawImportedLoaf(c.dark, time, bodyColor, eyeColor, detail, ground)
                        sleep -> drawImportedSleep(c.dark, time, leaf, bodyColor, detail, ground)
                        else -> drawImportedFocus(c.dark, time, leaf, Offset.Zero, bodyColor, detail, ground)
                    }
                }
            }
            dress(false)
        }
    }
}

/** 抓着一根绳子吊着的猫，用在“完蛋，打不开”那类页面 */
@Composable
fun HangingCat(modifier: Modifier = Modifier, width: Dp = 190.dp) {
    val c = K.c
    val swing by rememberInfiniteTransition(label = "swing").animateFloat(
        initialValue = -3f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(tween(1700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "swing",
    )
    val detail = lerp(c.ink, c.eye, 0.3f)
    Canvas(modifier.size(width, width * 1.25f)) {
        val s = size.width / 200f
        scale(s, pivot = Offset.Zero) {
            drawLine(c.ink, Offset(-600f, 30f), Offset(800f, 20f), strokeWidth = 2f)
            rotate(swing, pivot = Offset(100f, 27f)) {
                drawPath(CatArt.hangArms, c.ink, style = Stroke(12f, cap = StrokeCap.Round))
                drawOval(c.ink, Offset(73f, 21f), Size(18f, 14f))
                drawOval(c.ink, Offset(109f, 19f), Size(18f, 14f))
                translate(0f, 40f) {
                    drawPath(CatArt.hangTail, c.ink, style = Stroke(8f, cap = StrokeCap.Round))
                    drawPath(CatArt.hangBody, c.ink)
                    drawPath(CatArt.hangLegs, c.ink, style = Stroke(9f, cap = StrokeCap.Round))
                    translate(0f, -6f) {
                        drawPath(CatArt.head, c.ink)
                        drawPath(CatArt.ears, detail, style = Stroke(3f, cap = StrokeCap.Round))
                        drawCircle(c.eye, 12f, Offset(82f, 84f))
                        drawCircle(c.eye, 12f, Offset(118f, 84f))
                        drawCircle(c.ink, 5.6f, Offset(82f, 79f))
                        drawCircle(c.ink, 5.6f, Offset(118f, 79f))
                        drawOval(detail, Offset(95f, 102f), Size(10f, 8f))
                    }
                }
            }
        }
    }
}
