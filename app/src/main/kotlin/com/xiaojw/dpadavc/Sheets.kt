package com.xiaojw.dpadavc

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/**
 * 弹窗宿主：Compose Dialog + 全屏遮罩。
 * 保留 v2.12.1 的「只有一个遮罩」效果：窗口盖到系统栏底下、系统 dim 关掉、
 * 导航栏填合成色；键盘让位由 imePadding 处理（替代旧版 250ms 轮询）。
 */
@Composable
fun MainActivity.DialogHost() {
    val spec = sheet ?: return
    val pal = LocalPal.current
    Dialog(
        onDismissRequest = { closeSheet() },
        // ★ decorFitsSystemWindows=false：让弹窗窗口延伸到状态栏底下（遮罩盖住全屏）。
        //   仅靠 SideEffect 里手动 setDecorFitsSystemWindows(false) 不生效（window 已
        //   按 fits 布局），必须在 Properties 里声明。
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val view = LocalView.current
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window
        androidx.compose.runtime.SideEffect {
            val w = dialogWindow ?: return@SideEffect
            try {
                w.setDimAmount(0f)
                w.setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                )
                w.setStatusBarColor(android.graphics.Color.TRANSPARENT)
                val sa = (android.graphics.Color.alpha(pal.scrim.toInt()) and 0xFF) / 255f
                w.setNavigationBarColor(
                    blend(
                        pal.bg.toInt() or 0xFF000000.toInt(),
                        pal.scrim.toInt() or 0xFF000000.toInt(), sa
                    ) or 0xFF000000.toInt()
                )
                w.setDecorFitsSystemWindows(false)
            } catch (_: Throwable) {
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(pal.scrim.c())
                // IME 留白放在最外层：先缩可用区域，再按缩完的高度算弹窗上限。
                // 以前是在弹窗 Column 里算 0.82×整屏高、又叠一层 imePadding，
                // 键盘一弹内容区只剩「0.82H − 键盘高」，搜索列表被压成一两行。
                .imePadding()
                .clickable { closeSheet() },
            contentAlignment = Alignment.Center
        ) {
            // 注意 contentAlignment：BoxWithConstraints 默认是 TopStart，
            // 少写这一行弹窗就跑到左上角去了（之前就是这么错的）。
            BoxWithConstraints(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                // 上限取「整屏 90%」和「键盘让位后的可用高度」里更小的那个：
                // 键盘弹出来时弹窗缩到刚好占满可用空间（列表还能滚动），
                // 键盘收起时又不会长得比 0.9 屏还高。
                val fullH = LocalConfiguration.current.screenHeightDp.dp * 0.9f
                val maxH = if (maxHeight == Dp.Infinity) fullH else minOf(fullH, maxHeight - 8.dp)
                Column(
                    Modifier
                        .widthIn(max = 920.dp)
                        .fillMaxWidth(0.92f)
                        .heightIn(max = maxH)
                        .navigationBarsPadding()
                        .clip(RoundedCornerShape(18.dp))
                        .background(pal.card.c())
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { }
                        .padding(start = 4.dp, top = 6.dp, end = 4.dp, bottom = 6.dp)
                ) {
                    SectionText(spec.title)
                    if (spec.scroll) {
                        Column(
                            Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState())
                                .padding(start = 4.dp, end = 4.dp, bottom = 6.dp)
                        ) {
                            spec.content(this)
                        }
                    } else {
                        // 列表型内容（选应用）：不能套 verticalScroll —— 那会把子项的
                        // 高度约束变成无限，LazyColumn/weight 直接失效甚至崩（同轴嵌套滚动）。
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(start = 4.dp, end = 4.dp, bottom = 6.dp)
                        ) {
                            spec.content(this)
                        }
                    }
                    AppDivider()
                    DpButton(spec.cancel, false, Modifier.padding(top = 10.dp), textColor = pal.sub) {
                        closeSheet()
                    }
                }
            }
        }
    }
}

// ---------------- 应用选择器（对应 appChooser + fillAppRows） ----------------

fun MainActivity.showAppChooser(
    title: String,
    withHidden: Boolean,
    onPick: (String, String) -> Unit
) {
    sheet = SheetSpec(title, "取消", scroll = false) { AppChooserContent(withHidden, onPick) }
}

@Composable
private fun ColumnScope.AppChooserContent(withHidden: Boolean, onPick: (String, String) -> Unit) {
    val act = MainActivity.instance ?: return
    var query by remember { mutableStateOf("") }
    val apps = remember(withHidden) { act.allApps(withHidden) }
    val q = query.trim().lowercase()
    val matched = if (q.isEmpty()) apps else apps.filter {
        it[0].lowercase().contains(q) || it[1].lowercase().contains(q)
    }
    // 搜索框固定、列表吃满剩余高度（LazyColumn）：键盘弹出后只是列表变矮 + 内部滚动，
    // 不会再出现「列表被压成一条」或者整块被顶到弹窗外面。
    AppInput(
        "搜索应用名或包名", query, { query = it },
        Modifier.padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 6.dp)
    )
    if (matched.isEmpty()) {
        Text(
            if (q.isEmpty()) "没有找到已安装应用" else "没有匹配「$query」的应用",
            modifier = Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
            fontSize = 13.sp, color = LocalPal.current.muted.c()
        )
    } else {
        val shown = matched.take(40)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // weight 需要父约束有界；上面 Column 已被 heightIn(max) 收住，这里才有真实高度
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(shown) { i, app ->
                    if (i > 0) AppDivider()
                    RowItem(onClick = {
                        MainActivity.instance?.closeSheet()
                        onPick(app[1], app[0])
                    }) {
                        Column(Modifier.weight(1f)) {
                            Text(app[0], fontSize = 15.sp, color = LocalPal.current.text.c())
                            Text(app[1], fontSize = 12.sp, color = LocalPal.current.muted.c())
                        }
                        Text("›", fontSize = 18.sp, color = LocalPal.current.muted2.c())
                    }
                }
                if (matched.size > 40) {
                    item {
                        Text(
                            "还有 " + (matched.size - 40) + " 个，输入关键词缩小范围",
                            modifier = Modifier.padding(start = 10.dp, top = 10.dp),
                            fontSize = 12.sp, color = LocalPal.current.muted.c()
                        )
                    }
                }
            }
        }
    }
}

// ---------------- 数值选择（对应 pickNumber） ----------------

fun MainActivity.showNumberSheet(title: String, item: CmdLib.Item, onDone: (Int) -> Unit) {
    sheet = SheetSpec(title, "取消") { NumberContent(item, onDone) }
}

@Composable
private fun NumberContent(item: CmdLib.Item, onDone: (Int) -> Unit) {
    val step = Math.max(1, item.step)
    val steps = Math.max(1, (item.max - item.min) / step)
    var progress by remember { mutableStateOf((item.def - item.min) / step) }
    SliderValue((item.min + progress * step).toString() + item.unit, progress, steps) {
        progress = it
    }
    DpButton("添加", true, Modifier.padding(top = 8.dp)) {
        MainActivity.instance?.closeSheet()
        onDone(item.min + progress * step)
    }
}

// ---------------- 延迟插入（对应 pickDelay） ----------------

fun MainActivity.showDelaySheet(onDone: (Int) -> Unit) {
    sheet = SheetSpec("等几秒", "取消") { DelayContent(onDone) }
}

@Composable
private fun DelayContent(onDone: (Int) -> Unit) {
    var progress by remember { mutableStateOf(0) }
    SliderValue((progress + 1).toString() + " 秒", progress, 29) { progress = it }
    DpButton("插入", true, Modifier.padding(top = 8.dp)) {
        MainActivity.instance?.closeSheet()
        onDone(progress + 1)
    }
}

// ---------------- 文本参数（对应 pickText 非应用分支） ----------------

fun MainActivity.showTextSheet(prefix: String, sample: String, onDone: (String) -> Unit) {
    sheet = SheetSpec(prefix, "取消") { TextContent(sample, onDone) }
}

@Composable
private fun TextContent(sample: String, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AppInput("在这里填写", text, { text = it }, Modifier.padding(top = 4.dp))
    Text(
        "示例：$sample",
        modifier = Modifier.padding(start = 6.dp, top = 6.dp),
        fontSize = 12.sp, color = LocalPal.current.sub.c()
    )
    DpButton("添加", true, Modifier.padding(top = 8.dp)) {
        val v = text.trim()
        if (v.isEmpty()) {
            DpadAvcService.toast("先填写内容")
            return@DpButton
        }
        MainActivity.instance?.closeSheet()
        onDone(v)
    }
}

// ---------------- 枚举选择（对应 pickEnum） ----------------

fun MainActivity.showEnumSheet(title: String, opts: List<String>, onPick: (String) -> Unit) {
    sheet = SheetSpec(title, "取消") {
        opts.forEach { o ->
            OptionRow(o) {
                MainActivity.instance?.closeSheet()
                onPick(o)
            }
        }
    }
}

// ---------------- 车控开关两连弹（对应 pickSwitch + pickSwitchValue） ----------------

fun MainActivity.showSwitchSheet(onPick: (String) -> Unit) {
    sheet = SheetSpec("选择车控开关", "取消") {
        for (sw in BydCar.SET_SWITCH) {
            val name = sw[0]
            OptionRow(name) {
                MainActivity.instance?.closeSheet()
                sheet = SheetSpec(name, "取消") {
                    OptionRow("开") {
                        MainActivity.instance?.closeSheet()
                        onPick("车控:$name=开")
                    }
                    OptionRow("关") {
                        MainActivity.instance?.closeSheet()
                        onPick("车控:$name=关")
                    }
                }
            }
        }
    }
}
