package com.xiaojw.dpadavc

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 配色：从 Ui.java 的浅/深两套直接搬过来（字段一一对应）。
 * Compose 版不再用可变静态字段，切主题 = 换一个 Pal 实例往下发。
 */
class Pal(val dark: Boolean) {
    val bg: Long = if (dark) 0xFF0D0F12 else 0xFFF2F4F7
    val card: Long = if (dark) 0xFF171A1F else 0xFFFFFFFF
    val card2: Long = if (dark) 0xFF20262D else 0xFFEFF2F6
    val stroke: Long = if (dark) 0xFF2A3138 else 0xFFE1E6ED
    val line: Long = if (dark) 0xFF232A31 else 0xFFE8ECF1
    val text: Long = if (dark) 0xFFF2F4F7 else 0xFF171A1F
    val sub: Long = if (dark) 0xFF98A2AE else 0xFF5F6975
    val muted: Long = if (dark) 0xFF6B7683 else 0xFF7C8592
    val muted2: Long = if (dark) 0xFF5E6874 else 0xFFA3AAB4
    val ok: Long = if (dark) 0xFF33D69F else 0xFF0E9F6E
    val warn: Long = if (dark) 0xFFFF6B6B else 0xFFE5484D
    val scrim: Long = if (dark) 0xB3000000 else 0x66000000
    val accent: Long = 0xFF3482FF
    val onAccent: Long = 0xFFFFFFFF
}

fun Long.c(): Color = Color(this.toInt())

/**
 * Java 服务层的主题兼容入口（旧 Ui.java 只剩这两处被 App.java 引用；
 * Compose UI 的配色已改走 LocalPal，这里只维护 dark 标志位供日志文案用）
 */
object Ui {
    @JvmField var dark: Boolean = false

    @JvmStatic
    fun apply(dark: Boolean) {
        this.dark = dark
    }
}

/** 两色插值（含 alpha），对应 Ui.java 的 blend */
fun blend(a: Int, b: Int, t: Float): Int {
    fun ch(x: Int, s: Int): Int = (x shr s) and 0xFF
    val aa = (ch(a, 24) + (ch(b, 24) - ch(a, 24)) * t).toInt()
    val rr = (ch(a, 16) + (ch(b, 16) - ch(a, 16)) * t).toInt()
    val gg = (ch(a, 8) + (ch(b, 8) - ch(a, 8)) * t).toInt()
    val bb = (ch(a, 0) + (ch(b, 0) - ch(a, 0)) * t).toInt()
    return (aa shl 24) or (rr shl 16) or (gg shl 8) or bb
}

val LocalPal = androidx.compose.runtime.staticCompositionLocalOf { Pal(true) }

// ---------------- 按压反馈（替代 material ripple，不依赖任何主题） ----------------

/** 状态层式按压反馈：按下淡入、抬起淡出，颜色由调用方给（当前 Pal 的 sub） */
class PalRipple(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressNode(interactionSource, color)

    override fun equals(other: Any?): Boolean = other is PalRipple && other.color == color
    override fun hashCode(): Int = color.hashCode()
}

private class PressNode(
    private val src: InteractionSource,
    private val color: Color
) : androidx.compose.ui.Modifier.Node(), DrawModifierNode {
    private var alpha = 0f
    private var job: Job? = null

    override fun onAttach() {
        coroutineScope.launch {
            src.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> {
                        job?.cancel()
                        job = fade(0.10f)
                    }
                    is PressInteraction.Release -> {
                        job?.cancel()
                        job = fade(0f)
                    }
                    is PressInteraction.Cancel -> {
                        job?.cancel()
                        alpha = 0f
                        invalidateDraw()
                    }
                }
            }
        }
    }

    private fun fade(target: Float): Job = coroutineScope.launch {
        animate(alpha, target, animationSpec = tween(90)) { v, _ ->
            alpha = v
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (alpha > 0.005f) drawRect(color.copy(alpha = alpha))
    }
}

// ---------------- 基础组件（对应 Ui.java 的各个静态方法） ----------------

/** HyperOS 风格圆角卡片：卡片之间固定 8dp 间距（bottom 外边距） */
@Composable
fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val pal = LocalPal.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(pal.card.c())
            .border(1.dp, pal.stroke.c(), RoundedCornerShape(18.dp))
            .padding(start = 4.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
        content = content
    )
}

@Composable
fun SectionText(s: String, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    Text(
        s,
        modifier = modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 4.dp),
        fontSize = 12.sp,
        color = pal.sub.c(),
        letterSpacing = 0.6.sp
    )
}

/** 卡片内分割线（左右缩进 14dp） */
@Composable
fun AppDivider() {
    val pal = LocalPal.current
    Box(
        Modifier
            .padding(horizontal = 14.dp)
            .fillMaxWidth()
            .height(Dp(0.6f))
            .background(pal.line.c())
    )
}

/** 可点行：圆角 12 + 按压反馈（对应 Ui.rowItem），可选长按 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun RowItem(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val interaction = remember { MutableInteractionSource() }
    val pal = LocalPal.current
    val indication = remember(pal.dark) { PalRipple(pal.sub.c()) }
    val clickMod = when {
        onClick != null && onLongClick != null -> Modifier.combinedClickable(
            interactionSource = interaction,
            indication = indication,
            onClick = onClick,
            onLongClick = onLongClick
        )
        onClick != null -> Modifier.clickable(
            interactionSource = interaction,
            indication = indication,
            onClick = onClick
        )
        else -> Modifier
    }
    Row(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .then(clickMod)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** 普通行（不可点，垂直居中） */
@Composable
fun AppRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
fun DpText(s: String, size: Float, color: Long, bold: Boolean = false, modifier: Modifier = Modifier) {
    Text(
        s,
        modifier = modifier,
        fontSize = size.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        color = color.c()
    )
}

/** 主/次按钮（对应 Ui.button）：44dp 高、圆角 14、按压变色 */
@Composable
fun DpButton(
    s: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    textColor: Long? = null,
    onClick: () -> Unit
) {
    val pal = LocalPal.current
    val bg = if (primary) pal.accent else pal.card2
    val fg = textColor ?: if (primary) pal.onAccent else pal.text
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .then(if (!primary) Modifier.border(1.dp, pal.stroke.c(), RoundedCornerShape(14.dp)) else Modifier)
            .clickable(onClick = onClick)
            .background(bg.c())
            .padding(horizontal = 16.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(s, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = fg.c())
    }
}

/** 选中/未选中 chip（对应 Ui.chip） */
@Composable
fun DpChip(s: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val pal = LocalPal.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .clip(shape)
            .then(
                if (!selected) Modifier.border(1.dp, pal.stroke.c(), shape) else Modifier
            )
            .clickable(onClick = onClick)
            .background(if (selected) pal.accent.c() else pal.card2.c())
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            s,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = (if (selected) pal.onAccent else pal.sub).c()
        )
    }
}

/** 开关行：标题 + 说明 + Switch（对应 switchRow） */
@Composable
fun SwitchRow(title: String, sub: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    RowItem(onClick = { onChecked(!checked) }) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = LocalPal.current.text.c())
            Text(
                sub,
                modifier = Modifier.padding(top = 2.dp),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = LocalPal.current.sub.c()
            )
        }
        Switch(checked = checked, onCheckedChange = {
            android.util.Log.d("DpadAvcDbg", "Switch onCheckedChange: $title -> $it")
            onChecked(it)
        })
    }
}

/** 导航行：标题 + 说明 + ›（对应 navRow） */
@Composable
fun NavRow(title: String, sub: String, onClick: () -> Unit) {
    val pal = LocalPal.current
    RowItem(onClick = onClick) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = pal.text.c())
            Text(sub, fontSize = 12.sp, color = pal.sub.c())
        }
        Text("›", fontSize = 20.sp, color = pal.muted2.c())
    }
}

/** 键值行：左 key 右 value（对应 addKvRow） */
@Composable
fun KvRow(key: String, value: String, valueColor: Long) {
    val pal = LocalPal.current
    RowItem {
        Text(key, modifier = Modifier.weight(1f), fontSize = 15.sp, color = pal.text.c())
        Text(value, fontSize = 14.sp, color = valueColor.c())
    }
}

/** 数字步进行（对应 stepperRow） */
@Composable
fun StepperRow(name: String, value: Int, step: Int, min: Int, max: Int, onValue: (Int) -> Unit) {
    val pal = LocalPal.current
    RowItem {
        Text(name, modifier = Modifier.weight(1f), fontSize = 15.sp, color = pal.text.c())
        DpChip("−", false) { onValue(Math.max(min, value - step)) }
        Text(
            "$value ms",
            modifier = Modifier
                .padding(horizontal = 10.dp)
                .defaultMinSize(minWidth = 66.dp),
            fontSize = 14.sp,
            color = pal.sub.c()
        )
        DpChip("+", false) { onValue(Math.min(max, value + step)) }
    }
}

/** 单行输入（对应 Ui.input）：card2 底 + 描边圆角 */
@Composable
fun AppInput(
    hint: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1
) {
    val pal = LocalPal.current
    val shape = RoundedCornerShape(12.dp)
    BasicTextField(
        value = value,
        onValueChange = onValue,
        singleLine = singleLine,
        minLines = minLines,
        modifier = modifier,
        textStyle = TextStyle(fontSize = 14.sp, color = pal.text.c()),
        cursorBrush = SolidColor(pal.accent.c()),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .border(1.dp, pal.stroke.c(), shape)
                    .background(pal.card2.c())
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                if (value.isEmpty()) {
                    Text(hint, fontSize = 14.sp, color = pal.muted.c(), maxLines = 1)
                }
                inner()
            }
        }
    )
}

/** 弹窗选项行（对应 optionRow） */
@Composable
fun OptionRow(label: String, onClick: () -> Unit) {
    val pal = LocalPal.current
    RowItem(onClick = onClick) {
        Text(label, modifier = Modifier.weight(1f), fontSize = 15.sp, color = pal.text.c())
        Text("›", fontSize = 18.sp, color = pal.muted2.c())
    }
}

/** 选择行：标题 + 副标题 + ›（对应 pickRow） */
@Composable
fun PickRow(title: String, sub: String, onClick: () -> Unit) {
    val pal = LocalPal.current
    RowItem(onClick = onClick) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = pal.text.c())
            if (sub.isNotEmpty()) {
                Text(sub, fontSize = 12.sp, color = pal.sub.c())
            }
        }
        Text("›", fontSize = 20.sp, color = pal.muted2.c())
    }
}

/** 带说明的段落文字（各页 hint/tip 通用） */
@Composable
fun HintText(s: String, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    Text(
        s,
        modifier = modifier,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = pal.muted.c()
    )
}

/** 数值 + 滑杆（替代 SeekBar 弹窗里的组合） */
@Composable
fun SliderValue(
    label: String,
    progress: Int,
    steps: Int,
    onProgress: (Int) -> Unit
) {
    val pal = LocalPal.current
    Column {
        DpText(label, 20f, pal.accent, true,
            Modifier.padding(start = 6.dp, top = 6.dp, end = 6.dp))
        Slider(
            value = progress.toFloat(),
            onValueChange = { onProgress(it.toInt()) },
            valueRange = 0f..steps.toFloat()
        )
    }
}
