package com.xiaojw.dpadavc

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import kotlin.math.abs
import java.io.RandomAccessFile
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ================= 首页 =================

/** 车控功能清单每页条数：这台车有 3000+ 常量，整页渲染会卡死，分页后每页只画这么多 */
private const val FEATURE_PAGE = 80

/** 动作选择器里的常用指令：点一下直接绑定，省掉「进构建器 → 选分类 → 填参数」 */
private val QUICK_CMDS = listOf(
    "静音", "解除静音", "空调开关", "空调模式切换",
    "360前视角", "360后视角", "360左视角", "360右视角", "上一曲", "下一曲"
)

@Composable
fun MainActivity.HomeScreenUi(s: HomeScreen) {
    val pal = LocalPal.current
    tick.value // 读一下：cfg 变更时整页刷新

    // ★ key(tick)：cfg 是普通 Java 字段（非 Compose 状态），下面的卡片是无参扩展
    //   Composable / 记忆化 lambda，会被强跳过（strong skipping 按 receiver 实例
    //   记忆化），导致改了 cfg 也不刷新；用 key 包住让 tick 变化时整棵卡片树强制重建。
    //   带开关动画的卡片（内置功能）在「设置」页，走参数化重组，不放 key 块里。
    key(tick.intValue) {
        AppCard {
            SectionText("运行状态")
            val on = accessibilityOn()
            KvRow("无障碍服务", if (on) "已连接" else "未启用", if (on) pal.ok else pal.warn)
            val off = cfg.rules.values.count { !it.enabled }
            KvRow(
                "按键映射",
                cfg.rules.size.toString() + " 个" +
                    (if (off > 0) " · 停用 $off 个" else "") +
                    (if (cfg.enabled) "" else " · 引擎已关"),
                if (cfg.enabled) pal.sub else pal.warn
            )
            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                if (on) {
                    DpButton("无障碍设置", false, Modifier.weight(1f)) { openAccessibility() }
                    DpButton("按键测试", false, Modifier
                        .weight(1f)
                        .padding(start = 10.dp)) { push(TestScreen()) }
                } else {
                    DpButton("去开启无障碍", true, Modifier.weight(1f)) { openAccessibility() }
                    DpButton("一键启用", false, Modifier
                        .weight(1f)
                        .padding(start = 10.dp)) { enableA11yByRoot() }
                }
            }
        }
        KeysCard()
        CommandCard()
        AppCard {
            NavRow("设置", "引擎参数 · 内置功能 · 工具 · 备份") { push(SettingsScreen()) }
        }
        FooterText()
    }
}

/** 设置页：把原来堆在首页的引擎参数、内置功能、工具都收进来 */
@Composable
fun MainActivity.SettingsScreenUi(s: SettingsScreen) {
    tick.value
    key(tick.intValue) {
        EngineCard()
    }
    // 内置功能卡走参数化重组（不放 key 块里），保住 miuix 开关的过渡动画
    BuiltinCard(
        cfg.avcDefault, cfg.avcMid3d, cfg.midPlay, cfg.acKnob, cfg.speakOn, cfg.midKey
    )
    key(tick.intValue) {
        ToolsCard()
        HintText(
            "这里的开关都是「不需要配置就生效」的增强，关掉即完全还给原车。" +
                "按键映射本身在首页，改完即时生效，不用重启。",
            Modifier.padding(start = 6.dp, top = 4.dp)
        )
    }
}

@Composable
private fun MainActivity.EngineCard() {
    AppCard {
        SectionText("引擎")
        SwitchRow("启用自定义按键", "关掉后所有按键都保持原车功能", cfg.enabled) {
            cfg.enabled = it
            KeyConfig.save(this@EngineCard, cfg)
            tick.value++
        }
        AppDivider()
        StepperRow("双击间隔", cfg.doubleMs, 20, 20, 800) {
            cfg.doubleMs = it
            KeyConfig.save(this@EngineCard, cfg)
            tick.value++
        }
        AppDivider()
        StepperRow("长按阈值", cfg.longMs, 20, 200, 2000) {
            cfg.longMs = it
            KeyConfig.save(this@EngineCard, cfg)
            tick.value++
        }
    }
}

@Composable
private fun MainActivity.accessibilityOn(): Boolean {
    if (DpadAvcService.running()) return true
    return try {
        val s = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        s != null && s.contains("com.xiaojw.bydCustomKeys/")
    } catch (t: Throwable) {
        false
    }
}

// ★ 全部值走参数传入：cfg 是普通 Java 字段（非 Compose 状态），无参卡片会被强跳过；
//   而整卡包 key(tick) 重建又会销毁 miuix Switch 的内部动画状态（开关没了过渡动效）。
//   参数变化只触发重组、组件身份保留，刷新和过渡动效两者兼得。
@Composable
private fun MainActivity.BuiltinCard(
    avcDefault: Boolean,
    avcMid3d: Boolean,
    midPlay: Boolean,
    acKnob: Boolean,
    speakOn: Boolean,
    midKey: Int
) {
    fun save() {
        KeyConfig.save(this, cfg)
        tick.value++
    }
    AppCard {
        SectionText("内置功能")
        SwitchRow(
            "360 影像切视角",
            "影像界面里按方向盘上/下循环前视·后视，左/右直切左视·右视；关闭后这两个方向键完全还给系统",
            avcDefault
        ) { cfg.avcDefault = it; save() }
        AppDivider()
        SwitchRow(
            "360 中间键切 3D / 2D",
            "影像在屏时按方向盘中间键切换 3D 与 2D 视角；关闭后中间键在这个界面里仍是播放/暂停",
            avcMid3d
        ) { cfg.avcMid3d = it; save() }
        AppDivider()
        SwitchRow(
            "中间键改为播放/暂停",
            "方向盘中间键（293，静音键 113/164 同样算）默认改成播放/暂停；关掉就保持原车功能。该键配了动作时以你的配置为准",
            midPlay
        ) { cfg.midPlay = it; save() }
        AppDivider()
        SwitchRow(
            "空调界面方向键调节",
            "空调界面生效：上/下 = 主驾温度 ±1℃，左/右 = 风量 ±1 档；关闭后方向键完全还给系统",
            acKnob
        ) { cfg.acKnob = it; save() }
        AppDivider()
        SwitchRow(
            "执行后语音播报",
            "调节或切换后用小迪语音播报结果：温度、风量、内外循环、空调开关等。" +
                "车机上系统 TTS 对小迪是不放行的，这里改走语音引擎的私有通道",
            speakOn
        ) { cfg.speakOn = it; save() }
        if (speakOn) {
            DpButton(
                "测试播报",
                false,
                Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 10.dp)
            ) {
                CmdRun.speak("语音播报测试")
                DpadAvcService.toast("已发送测试｜通道 " + BydTts.state())
            }
        }
        AppDivider()
        NavRow(
            "中间键：" + Keys.nameOf(midKey) + "（键值 " + midKey + "）",
            "出厂是 293（任务切换码）；113/164 静音键也算中间键。换了车或这个键不对时，点这里按一下重新学习"
        ) { push(LearnScreen(true)) }
        DpButton(
            "重置中间键：恢复到出厂 293",
            false,
            Modifier.padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 8.dp)
        ) {
            cfg.midKey = 293
            save()
            DpadAvcService.toast("中间键已重置为 293")
        }
    }
}

@Composable
private fun MainActivity.KeysCard() {
    val pal = LocalPal.current
    AppCard {
        SectionText("按键映射")
        if (cfg.rules.isEmpty()) {
            val hint = if (cfg.avcDefault)
                "还没有自定义按键。\n上/下/左/右方向键默认切换 360 视角，配置后以你的设置为准。"
            else
                "还没有自定义按键。\n360 方向键切换已关闭，所有按键保持系统原功能。"
            RowItem {
                Text(hint, fontSize = 13.sp, lineHeight = 18.sp, color = pal.sub.c())
            }
        } else {
            val list = cfg.orderedRules()
            list.forEachIndexed { i, r ->
                if (i > 0) AppDivider()
                RuleRow(r)
            }
        }
        AppDivider()
        RowItem(onClick = { push(AddKeyScreen()) }) {
            Text(
                "＋  添加按键", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                color = pal.accent.c()
            )
        }
    }
    if (!cfg.rules.isEmpty()) {
        HintText(
            "点一行进入编辑；长按一行弹出删除菜单，点删除立即生效。",
            Modifier.padding(start = 6.dp, top = 4.dp)
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MainActivity.RuleRow(r: KeyConfig.Rule) {
    val pal = LocalPal.current
    val label = if (r.name.isNullOrEmpty()) Keys.nameOf(r.code) else r.name!!
    // 注意：不能给整个 RowItem 加 onClick —— 那会把 Switch 的触摸也吃掉（点开关会跳进编辑页）。
    // 点击区只放在左半边文字上，开关自己独立响应。
    RowItem {
        Column(
            Modifier
                .weight(1f)
                .combinedClickable(
                    onClick = { push(KeyEditScreen(r.code)) },
                    // 长按弹删除菜单，点删除立即生效（不再二次确认）
                    onLongClick = {
                        showSheet("「" + label + "」") {
                            OptionRow("删除这条映射（立即生效）") {
                                closeSheet()
                                if (cfg.rules.remove(r.code) != null) {
                                    KeyConfig.save(this@RuleRow, cfg)
                                    tick.value++
                                    DpadAvcService.toast("已删除「" + label + "」")
                                }
                            }
                        }
                    }
                )
        ) {
            Row {
                Text(
                    label,
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    color = if (r.enabled) pal.text.c() else pal.muted.c()
                )
                Text("键值 " + r.code, fontSize = 11.sp, color = pal.muted2.c())
            }
            Text(
                summary(r), modifier = Modifier.padding(top = 2.dp),
                fontSize = 12.sp, lineHeight = 17.sp, color = pal.sub.c()
            )
        }
        // 行内直接开关这条映射：关掉不删配置，键回原车功能
        Switch(checked = r.enabled, onCheckedChange = {
            r.enabled = it
            KeyConfig.save(this@RuleRow, cfg)
            tick.value++
        })
    }
}

/** 与 KeyRouter.isMidKey 保持一致：当前键算不算中间键（含 113/164/293 互为别名） */
private fun MainActivity.isMidKeyCode(code: Int): Boolean =
    code == cfg.midKey || (Keys.isMidCode(cfg.midKey) && Keys.isMidCode(code))

private fun MainActivity.shortLabel(action: String): String {
    if (!KeyConfig.filled(action)) return "不接管"
    if (Actions.NONE == action) return "拦截"
    return Actions.label(action)
}

private fun MainActivity.summary(r: KeyConfig.Rule): String {
    val sb = StringBuilder()
    sb.append(if (r.enabled) "单击 " else "（已停用）单击 ")
    sb.append(shortLabel(r.single))
    // 中间键默认不判断双击，写“双击 指令:静音”会让人以为真能双击
    if (r.fast) sb.append("\n双击 不判断（按下即执行）")
    else sb.append("\n双击 ").append(shortLabel(r.dbl))
    sb.append("　长按 ").append(shortLabel(r.lng))
    if (KeyConfig.COND_AVC == r.cond) sb.append("\n仅 360 影像界面生效")
    if (KeyConfig.COND_PKG == r.cond && r.pkgs.isNotEmpty()) {
        val names = r.pkgs.take(4).map { pkgLabel(it) }
        var t = names.joinToString("、")
        if (r.pkgs.size > 4) t += " 等 " + r.pkgs.size + " 个应用"
        sb.append("\n仅 ").append(t).append(" 前台时生效")
    }
    return sb.toString()
}

/** 包名 → 应用名（allApps 缓存里找，找不到显示包名） */
fun MainActivity.pkgLabel(pkg: String): String {
    return labelOfPkg(pkg)
}

// ================= 生效应用多选 =================

@Composable
fun MainActivity.PkgPickerUi(s: PkgPickerScreen) {
    val pal = LocalPal.current
    var query by remember { mutableStateOf("") }
    val apps = remember { allApps(true) }
    val q = query.trim().lowercase()
    val matched = if (q.isEmpty()) apps else apps.filter {
        it[0].lowercase().contains(q) || it[1].lowercase().contains(q)
    }
    // 布局要点：搜索框固定在上，列表 weight(1f) 吃掉剩余高度（键盘弹出自动变矮、
    // 内部滚动），底部按钮常驻。整页不要再套 verticalScroll，否则 weight 会失效、
    // 键盘一弹列表就被顶到可视区外（就是「列表全折叠」的原因）。
    Column(Modifier.fillMaxSize()) {
        AppCard {
            SectionText("选择生效应用（点行勾选，可多选）")
            AppInput(
                "搜索应用名或包名", query, { query = it },
                Modifier.padding(start = 6.dp, end = 6.dp, bottom = 4.dp)
            )
        }
        if (matched.isEmpty()) {
            Text(
                if (q.isEmpty()) "没有找到已安装应用" else "没有匹配「$query」的应用",
                modifier = Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
                fontSize = 13.sp, color = pal.muted.c()
            )
        } else {
            AppCard(Modifier.weight(1f)) {
                val shown = matched.take(60)
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    itemsIndexed(shown) { i, app ->
                        if (i > 0) AppDivider()
                        val on = s.sel.contains(app[1])
                        RowItem(onClick = {
                            if (on) s.sel.remove(app[1]) else s.sel.add(app[1])
                        }) {
                            Column(Modifier.weight(1f)) {
                                Text(app[0], fontSize = 15.sp, color = pal.text.c())
                                Text(app[1], fontSize = 12.sp, color = pal.muted.c())
                            }
                            Text(
                                if (on) "✓" else "",
                                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = pal.ok.c()
                            )
                        }
                    }
                    if (matched.size > 60) {
                        item {
                            Text(
                                "还有 " + (matched.size - 60) + " 个，输入关键词缩小范围",
                                modifier = Modifier.padding(start = 10.dp, top = 10.dp, bottom = 8.dp),
                                fontSize = 12.sp, color = pal.muted.c()
                            )
                        }
                    }
                }
            }
        }
        HintText(
            "选中的应用在前台时按键才按配置执行，其他应用里保持系统原功能；一个都不选等同始终生效。",
            Modifier.padding(start = 6.dp, top = 2.dp)
        )
        DpButton("完成（已选 " + s.sel.size + " 个）", true, Modifier.padding(top = 6.dp)) {
            s.edit.draft.pkgs.clear()
            s.edit.draft.pkgs.addAll(s.sel)
            s.edit.draft.cond = KeyConfig.COND_PKG
            pop()
        }
    }
}

@Composable
private fun MainActivity.CommandCard() {
    AppCard {
        SectionText("指令")
        val n = CmdBook.load(this@CommandCard).size
        NavRow(
            "指令集",
            if (n == 0) "把一串指令存成名字，按键里一句话调用" else "已有 $n 个，点进去管理"
        ) { push(CmdSetListScreen(null)) }
        AppDivider()
        NavRow("指令速查表", "看看这台车能执行哪些指令、要哪些参数") {
            push(CmdListScreen(null, null, 0))
        }
    }
}

@Composable
private fun MainActivity.ToolsCard() {
    AppCard {
        SectionText("工具")
        NavRow("学习新按键", "按下车机按键自动识别键值") { push(LearnScreen(false)) }
        AppDivider()
        NavRow("运行日志", "查看最近按键与动作记录") { push(LogScreen()) }
        AppDivider()
        NavRow("车控能力探测", "列出这台车 BYD SDK 支持的车控接口") { push(SdkScreen()) }
        AppDivider()
        NavRow(
            "通道验证（可直接触发）",
            "每个车控点一下就执行并回读：天窗/遮阳帘/座椅/氛围灯/后备箱/锁车/保电/陡坡缓降/360…"
        ) { push(CarTestScreen()) }
        AppDivider()
        NavRow(
            "按键注入（独立工具）",
            "填键值或用常用键立刻注入一次，验证某个键值在这台车上有没有用；不写配置"
        ) { push(KeyTriggerScreen()) }
        AppDivider()
        NavRow("车控功能清单", "这台车能写的全部功能常量，点一下可试执行") { push(FeatureListScreen()) }
        AppDivider()
        NavRow("车机探针", "采集系统/语音白名单/无障碍/模块/TTS 日志，可复制或存 Download") { push(ProbeScreen()) }
        AppDivider()
        NavRow("配置备份与恢复", "导出 / 导入 .json，换车重装都不丢") { push(BackupScreen()) }
        AppDivider()
        NavRow("清空所有映射", "恢复默认（方向键切 360 视角）") {
            val n = cfg.rules.size
            if (n == 0) {
                DpadAvcService.toast("现在没有自定义映射")
                return@NavRow
            }
            confirm(
                "清空所有映射",
                "会删掉全部 $n 个自定义按键，恢复成默认（方向键在 360 界面切视角）。\n" +
                    "删掉之后没法撤回，要留的话先去「配置备份与恢复」导出一份。",
                "确认清空 $n 个"
            ) {
                cfg.rules.clear()
                KeyConfig.save(this@ToolsCard, cfg)
                DpadAvcService.toast("已清空，恢复默认")
                tick.value++
            }
        }
    }
}

@Composable
private fun MainActivity.FooterText() {
    val pal = LocalPal.current
    Text(
        "没配过的按键一律保持原车功能。\n" +
            "360 影像、空调方向键、中间键这些内置增强都在「设置」里，可以单独关掉。",
        modifier = Modifier.padding(start = 6.dp, top = 4.dp),
        fontSize = 12.sp, lineHeight = 17.sp, color = pal.muted.c()
    )
}

// ================= 备份 =================

@Composable
fun MainActivity.BackupScreenUi(s: BackupScreen) {
    val pal = LocalPal.current
    AppCard {
        SectionText("说明")
        Text(
            "备份文件把按键映射、手势指令串、命名指令集、内置功能开关和中间键一起打包成 .json。\n" +
                "换车、重装、分享给别人，导入就能恢复（指令集从本版开始一并导出；" +
                "导入更早版本的备份时只恢复按键，本机指令集保持不动）。",
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            fontSize = 13.sp, lineHeight = 19.sp, color = pal.sub.c()
        )
    }
    AppCard {
        SectionText("备份")
        NavRow(
            "导出到文件",
            "当前 " + cfg.rules.size + " 个按键 · 格式 v" + KeyConfig.API
        ) { exportConfig() }
        AppDivider()
        NavRow("从文件导入", "先核对格式版本，再决定替换还是合并") { pickImport() }
    }
    HintText(
        "导入时会检查文件头的格式版本：比当前模块（v" + KeyConfig.API +
            "）新的一律拒绝，避免老版本读到不认识的字段把配置搞乱。\n" +
            "没装文件选择器时，固定读写 Download/dpadavc-keys.json。",
        Modifier.padding(start = 6.dp, top = 4.dp)
    )
}

// ================= 添加按键 =================

@Composable
fun MainActivity.AddKeyScreenUi(s: AddKeyScreen) {
    val pal = LocalPal.current
    AppCard {
        SectionText("学习")
        NavRow("按下车机按键识别", "推荐：直接按一下要自定义的键") { push(LearnScreen(false)) }
    }
    AppCard {
        SectionText("从列表选择")
        Keys.presets().forEachIndexed { i, code ->
            if (i > 0) AppDivider()
            val used = cfg.rule(code) != null
            RowItem(onClick = {
                // 直接进编辑页，不预先建规则：保存了才算配置
                push(KeyEditScreen(code))
            }) {
                Column(Modifier.weight(1f)) {
                    Text(Keys.nameOf(code), fontSize = 15.sp, color = pal.text.c())
                    Text(
                        "键值 $code" + if (used) " · 已配置" else "",
                        fontSize = 12.sp,
                        color = if (used) pal.accent.c() else pal.sub.c()
                    )
                }
            }
        }
    }
}

// ================= 学习 / 测试 / 日志 / SDK =================

@Composable
fun MainActivity.LearnScreenUi(s: LearnScreen) {
    val pal = LocalPal.current
    AppCard {
        SectionText(if (s.forMid) "按下方向盘中间键" else "请按下按键")
        Text(
            if (s.forMid)
                "等待按键…\n\n按一下方向盘中间那个键（出厂是静音），识别到键值后绑定为播放/暂停。" +
                    "\n\n学习期间所有按键都被拦截，不会触发任何功能，只有返回键可用。"
            else
                "等待按键…\n\n按下车机上任意一个物理按键，" +
                    "识别到键值后即可设置单击 / 双击 / 长按。" +
                    "\n\n学习期间所有按键都被拦截，不会触发任何功能，只有返回键可用。",
            modifier = Modifier.padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 18.dp),
            fontSize = 15.sp, lineHeight = 23.sp, color = pal.text.c()
        )
    }
    DpButton("取消", false, Modifier.padding(top = 12.dp)) {
        KeyBus.learnMode = false
        pop()
    }
}

@Composable
fun MainActivity.TestScreenUi(s: TestScreen) {
    val pal = LocalPal.current
    tick.value
    AppCard {
        SectionText("实时键值")
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            Text(
                if (DpadAvcService.running()) "按下车机按键，这里会显示键值（测试期间按键全部拦截，不会触发任何功能）"
                else "无障碍服务未运行，仅能捕获应用内按键。",
                fontSize = 13.sp, color = pal.sub.c()
            )
            testRows.forEach { code ->
                Row(Modifier.padding(vertical = 5.dp)) {
                    Text(
                        code.toString(),
                        modifier = Modifier.defaultMinSize(minWidth = 52.dp),
                        fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        color = pal.accent.c()
                    )
                    Text(
                        Keys.nameOf(code) + if (testLong.contains(code)) "  ·  有重复上报" else "",
                        modifier = Modifier.padding(start = 10.dp),
                        fontSize = 14.sp, color = pal.text.c()
                    )
                }
            }
            Text(
                "带「有重复上报」的键是按住会持续上报，长按判定走计时器；" +
                    "没带的键长按多半改发另一个 LP 键值（如 268→269），已按基础键的长按动作自动接管。",
                modifier = Modifier.padding(top = 8.dp),
                fontSize = 11.sp, lineHeight = 16.sp, color = pal.muted.c()
            )
        }
    }
}

@Composable
fun MainActivity.LogScreenUi(s: LogScreen) {
    val pal = LocalPal.current
    var content by remember { mutableStateOf(tailLog(40)) }
    val logFile = remember { java.io.File(filesDir, "dpadavc.log") }
    AppCard {
        SectionText(
            "最近 40 行（全量日志 " + ((logFile.length() + 1023) / 1024) + " KB）"
        )
        SelectionContainer {
            Text(
                content,
                modifier = Modifier.padding(14.dp),
                fontSize = 11.sp, lineHeight = 15.sp,
                fontFamily = FontFamily.Monospace,
                color = pal.sub.c()
            )
        }
    }
    DpButton("导出日志（全量 + 设备信息 + 配置）", true, Modifier.padding(top = 12.dp)) {
        uiLog("log export requested")
        exportLog()
    }
    DpButton("刷新", false, Modifier.padding(top = 10.dp)) {
        content = tailLog(40)
    }
    DpButton("清空日志", false, Modifier.padding(top = 10.dp)) {
        try {
            RandomAccessFile(logFile, "rw").use {
                it.setLength(0)
            }
        } catch (_: Throwable) {
        }
        uiLog("log cleared")
        content = tailLog(40)
    }
    HintText(
        "导出内容包含：版本与设备信息、完整运行日志、当前按键配置。" +
            "遇到按键没反应时，先点刷新看有没有「blocked by cond」记录。",
        Modifier.padding(start = 6.dp, top = 4.dp)
    )
}

@Composable
fun MainActivity.SdkScreenUi(s: SdkScreen) {
    val pal = LocalPal.current
    var txt by remember { mutableStateOf("探测中…") }
    LaunchedEffect(Unit) {
        val t = try {
            BydCar.probe()
        } catch (t: Throwable) {
            "探测失败：$t"
        }
        txt = try {
            "$t\n\n" + App.nightProbeText(this@SdkScreenUi)
        } catch (t: Throwable) {
            "$t\n\n■ 日夜信号读取失败：$t"
        }
        DpadAvcService.logStatic("---- SDK PROBE ----\n$txt")
    }
    AppCard {
        SectionText("结果")
        SelectionContainer {
            Text(
                txt,
                modifier = Modifier.padding(12.dp),
                fontSize = 11.sp, lineHeight = 15.sp,
                fontFamily = FontFamily.Monospace,
                color = pal.sub.c()
            )
        }
    }
    HintText(
        "结果已同时写入运行日志。把日志发回即可按你的车型补齐车控指令。",
        Modifier.padding(start = 6.dp, top = 10.dp)
    )
}

// ================= 通道验证（可直接触发） =================

/**
 * 通道验证页：把每个车控做成「点一下就真的执行」的按钮，执行完立刻回读。
 *
 * <p>和「车控能力探测」互补：那边只读（验通道在不在），这边真下发（验按下去有没有用）。
 * 判断口径：`✅ 已下发` 只代表 SDK 收下了；后面「回读 X」才是车机当前状态 ——
 * 回读没变化 = 车机没执行（电源档位 / 钥匙 / 本车没这配置）。
 */
@Composable
fun MainActivity.CarTestUi(s: CarTestScreen) {
    val pal = LocalPal.current
    tick.value
    val items = CarTest.items()
    if (!BydCar.usable()) {
        AppCard {
            SectionText("注意：这台设备没有车控接口")
            Text(
                "没找到 android.hardware.bydauto 的空调设备类，说明当前不在车机上" +
                    "（手机 / 模拟器 / 非 BYD 车机）。在这里点任何通道都会失败，这是正常的——" +
                    "要验证请把模块刷到车上再进这一页。",
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                fontSize = 13.sp, lineHeight = 19.sp, color = pal.warn.c()
            )
        }
    }
    AppCard {
        SectionText("怎么用")
        Text(
            "点一下就真的动这台车。带 ⚠ 的会先确认一次。\n" +
                "「已下发」＝SDK 收下了；后面「回读」才是车机实际值，回读没变就是没执行。",
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            fontSize = 13.sp, lineHeight = 19.sp, color = pal.sub.c()
        )
        Text(
            "已试 " + (CarTest.okCount() + CarTest.badCount()) + " 次 ｜ 成功 "
                + CarTest.okCount() + " ｜ 失败 " + CarTest.badCount(),
            modifier = Modifier.padding(start = 14.dp, bottom = 8.dp),
            fontSize = 12.sp, color = pal.muted.c()
        )
        DpButton("清空结果", false, Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
            CarTest.clear()
            tick.intValue++
        }
    }
    items.groupBy { it.group }.forEach { (group, list) ->
        AppCard {
            SectionText(group)
            list.forEachIndexed { i, item ->
                if (i > 0) AppDivider()
                CarTestRow(item)
            }
        }
    }
    HintText(
        "想让某个通道变成按键动作，去首页「添加按键」→ 动作里搜同名指令即可（例如「陡坡缓降开」）。",
        Modifier.padding(start = 6.dp, top = 6.dp)
    )
}

@Composable
private fun MainActivity.CarTestRow(item: CarTest.Item) {
    val pal = LocalPal.current
    var v by remember(item.label) { mutableIntStateOf(item.def) }
    val last = CarTest.lastOf(item.label)
    // 布局：标题 + 通道名占一整行，控件另起一行并横向滚动。
    // 之前把控件塞在同一行里，DpButton 内部是 fillMaxWidth，会把左边的标签挤到只剩一个字的宽度
    // （截图上「主驾温度」竖排就是这样来的）。控件行能滚，多长的 chip 列表也不会再挤压文字。
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            item.label + (if (item.danger) "  ⚠" else ""),
            fontSize = 15.sp, color = pal.text.c()
        )
        Text(
            item.channel,
            modifier = Modifier.padding(top = 1.dp),
            fontSize = 11.sp, color = pal.muted2.c()
        )
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (item.kind) {
                "act" -> DpChip(if (item.danger) "执行 ⚠" else "执行", false) {
                    fireCarTest(item, item.def)
                }
                "sw" -> {
                    DpChip("关", v == 0) { v = 0; fireCarTest(item, 0) }
                    DpChip("开", v == 1, Modifier.padding(start = 8.dp)) {
                        v = 1
                        fireCarTest(item, 1)
                    }
                }
                else -> {
                    val span = item.max - item.min
                    if (span <= 6) {
                        for (x in item.min..item.max) {
                            DpChip(
                                x.toString(), v == x,
                                if (x == item.min) Modifier else Modifier.padding(start = 6.dp)
                            ) {
                                v = x
                                fireCarTest(item, x)
                            }
                        }
                    } else {
                        // 大范围给个步长，不然 0~100 要按 100 下
                        val step = when {
                            span >= 80 -> 10
                            span >= 40 -> 5
                            else -> 1
                        }
                        DpChip("−", false) {
                            if (v > item.min) v = (v - step).coerceAtLeast(item.min)
                        }
                        Text(
                            v.toString(),
                            Modifier.padding(horizontal = 12.dp),
                            fontSize = 16.sp, color = pal.text.c()
                        )
                        DpChip("+", false) {
                            if (v < item.max) v = (v + step).coerceAtMost(item.max)
                        }
                        DpChip("执行", true, Modifier.padding(start = 12.dp)) {
                            fireCarTest(item, v)
                        }
                    }
                }
            }
        }
        if (last.isNotEmpty()) {
            Text(
                last,
                modifier = Modifier.padding(top = 6.dp),
                fontSize = 12.sp, lineHeight = 16.sp,
                color = if (last.startsWith("✅")) pal.ok.c() else pal.warn.c()
            )
        }
    }
}

/** 执行一条通道；危险动作先确认 */
private fun MainActivity.fireCarTest(item: CarTest.Item, value: Int) {
    if (!item.danger) {
        execCarTest(item, value)
        return
    }
    confirm(
        "确认执行「" + item.label + "」",
        "这会真的动车上的「" + item.label + "」，确定试一下吗？",
        "确认执行"
    ) {
        execCarTest(item, value)
    }
}

private fun MainActivity.execCarTest(item: CarTest.Item, value: Int) {
    val ok = item.exec(value)
    tick.intValue++
    DpadAvcService.toast(item.label + if (ok) "：已下发" else "：失败（看日志）")
}

@Composable
fun MainActivity.ProbeScreenUi(s: ProbeScreen) {
    val pal = LocalPal.current
    var txt by remember { mutableStateOf("采集里…") }
    var seq by remember { mutableIntStateOf(0) }

    // 读白名单 dex + 若干 su 命令，放后台线程，别卡 UI
    LaunchedEffect(seq) {
        txt = "采集中（读白名单 dex 和 su 大概 1~2 秒）…"
        txt = try {
            withContext(Dispatchers.IO) { CarProbe.collect(this@ProbeScreenUi) }
        } catch (t: Throwable) {
            "采集失败：$t"
        }
    }

    AppCard {
        SectionText("操作")
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            DpButton("重新采集", true, Modifier.weight(1f)) { seq++ }
        }
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            DpButton("复制", false, Modifier.weight(1f)) {
                copyText("车机探针", txt)
                DpadAvcService.toast("已复制探针报告")
            }
            DpButton("存到 Download", false, Modifier.weight(1f).padding(start = 10.dp)) {
                try {
                    val dir = android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS
                    )
                    if (!dir.exists()) dir.mkdirs()
                    java.io.File(dir, "dpadavc-probe.txt").writeText(txt, Charsets.UTF_8)
                    DpadAvcService.toast("已保存到 Download/dpadavc-probe.txt")
                } catch (t: Throwable) {
                    DpadAvcService.toast("保存失败：$t")
                }
            }
        }
    }

    AppCard {
        SectionText("结果")
        SelectionContainer {
            Text(
                txt,
                modifier = Modifier.padding(12.dp),
                fontSize = 11.sp, lineHeight = 15.sp,
                fontFamily = FontFamily.Monospace,
                color = pal.sub.c()
            )
        }
    }
    HintText(
        "报告里是排查要依赖的事实：系统版本、语音引擎白名单是否还在、无障碍是否真连上、" +
            "模块脚本有没有被 CRLF 污染、TTS 转发日志与引擎侧报错。有异常直接把这段发回。",
        Modifier.padding(start = 6.dp, top = 8.dp)
    )
}

@Composable
fun MainActivity.FeatureListScreenUi(s: FeatureListScreen) {
    val pal = LocalPal.current
    // features() 内部已缓存，反复进出页面不会再去反射 3000 多个字段
    val all = remember { BydCar.features() }
    if (all.isEmpty()) {
        HintText(
            "这台车没提供 BYDAutoFeatureIds（或车控接口不可用），暂时列不出功能常量。\n" +
                "先去「车控能力探测」看一眼 SDK 是否正常。",
            Modifier.padding(start = 8.dp, top = 8.dp)
        )
        return
    }
    var q by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }

    // 只在关键词变化时重新过滤，翻页不用重复扫 3000 多条
    val shown = remember(q) {
        if (q.isBlank()) all else all.filter { it[0].contains(q, true) }
    }
    val pages = (shown.size + FEATURE_PAGE - 1) / FEATURE_PAGE
    val cur = if (pages <= 1) 0 else page.coerceIn(0, pages - 1)
    val start = cur * FEATURE_PAGE
    val end = minOf(start + FEATURE_PAGE, shown.size)

    AppCard {
        SectionText("搜索（共 " + all.size + " 个常量）")
        AppInput(
            "输入片段，如 WINDOW / LIGHT / SEAT / SOC", q,
            {
                q = it
                page = 0 // 换关键词回第一页，否则会停在越界页码上
            },
            Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp)
        )
    }
    AppCard {
        SectionText(
            "功能常量 " + shown.size + " 个" +
                (if (pages > 1) " · 第 " + (cur + 1) + "/" + pages + " 页" else "")
        )
        if (shown.isEmpty()) {
            Text("没有匹配的常量", modifier = Modifier.padding(14.dp),
                fontSize = 13.sp, color = pal.sub.c())
        } else {
            // 只渲染当前这一页：以前一次性 forEach 3000 多条，进页面必卡
            for (i in start until end) {
                if (i > start) AppDivider()
                val f = shown[i]
                val name = f[0]
                RowItem(onClick = {
                    showSheet("「" + name + "」") {
                        OptionRow("试执行一次（值 = 1）") {
                            closeSheet()
                            val ok = BydCar.featureStrict(name, 1)
                            DpadAvcService.toast(
                                if (ok) "已下发 " + name else "这台车不接受 " + name
                            )
                        }
                        OptionRow("复制常量名") {
                            closeSheet()
                            copyText("feature", name)
                            DpadAvcService.toast("已复制 " + name)
                        }
                    }
                }) {
                    Column(Modifier.weight(1f)) {
                        Text(name, fontSize = 13.sp, color = pal.text.c())
                        Text("常量值 " + f[1], fontSize = 11.sp, color = pal.muted2.c())
                    }
                    Text("›", fontSize = 17.sp, color = pal.muted2.c())
                }
            }
        }
        if (pages > 1) {
            AppDivider()
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DpButton("上一页", false, Modifier.weight(1f)) {
                    if (cur > 0) page = cur - 1
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        (cur + 1).toString() + " / " + pages,
                        fontSize = 13.sp, color = pal.sub.c()
                    )
                }
                DpButton("下一页", false, Modifier.weight(1f)) {
                    if (cur < pages - 1) page = cur + 1
                }
            }
        }
    }
    AppCard {
        SectionText("排查")
        Row(Modifier.padding(horizontal = 10.dp, vertical = 2.dp)) {
            DpButton("把全部常量写入日志", false, Modifier.weight(1f)) {
                // 3000 多行拼接 + 写文件，绝不能放主线程（这也是一进页面就卡的原因之一）
                Thread {
                    DpadAvcService.logStatic("---- FEATURES ----\n" +
                        all.joinToString("\n") { it[0] + "=" + it[1] })
                }.start()
                DpadAvcService.toast("已写入运行日志（" + all.size + " 条）")
            }
        }
    }
    HintText(
        "用法：在任意指令里写「车控:「 + 常量名 + 」=值」，比如 车控:" + all[0][0] + "=1。" +
            "值一般是 0/1 开关或 0~100 百分比，按功能不同。\n" +
            "条目多，先用搜索缩范围；翻页每次只渲染 " + FEATURE_PAGE + " 条，不用等整页。",
        Modifier.padding(start = 6.dp, top = 8.dp)
    )
}

// ================= 按键编辑 =================

@Composable
fun MainActivity.KeyEditScreenUi(s: KeyEditScreen) {
    val pal = LocalPal.current
    AppCard {
        SectionText("名称")
        AppInput(
            "例如 方向盘自定义键", s.draft.name ?: "",
            { s.draft.name = it },
            Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp)
        )
    }
    AppCard {
        // draft.enabled 是普通 Java 字段，靠本地 tick 驱动开关
        val onTick = remember { mutableIntStateOf(0) }
        onTick.intValue
        SwitchRow(
            "启用这个按键",
            "关掉后这个键完全不拦截（连内置的中间键 / 360 / 空调也不接管），配置保留随时能开回来；首页列表也能直接开关",
            s.draft.enabled
        ) {
            s.draft.enabled = it
            onTick.intValue++
        }
    }
    AppCard {
        SectionText("生效条件")
        // draft 是普通 Java 对象，改动不触发重组，靠本地 tick 驱动选中态刷新
        val condTick = remember { mutableIntStateOf(0) }
        condTick.intValue // 读一次：任何条件变更后本作用域重组
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            DpChip(
                "始终生效",
                KeyConfig.COND_AVC != s.draft.cond && KeyConfig.COND_PKG != s.draft.cond
            ) {
                s.draft.cond = KeyConfig.COND_ANY
                condTick.intValue++
            }
            DpChip(
                "仅 360 影像界面", KeyConfig.COND_AVC == s.draft.cond,
                Modifier.padding(start = 10.dp)
            ) {
                s.draft.cond = KeyConfig.COND_AVC
                condTick.intValue++
            }
        }
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            DpChip(
                if (s.draft.pkgs.isEmpty()) "指定应用"
                else "指定应用（已选 " + s.draft.pkgs.size + " 个）",
                KeyConfig.COND_PKG == s.draft.cond
            ) {
                s.draft.cond = KeyConfig.COND_PKG
                condTick.intValue++
            }
        }
        if (KeyConfig.COND_PKG == s.draft.cond) {
            Text(
                if (s.draft.pkgs.isEmpty()) "还没选应用：先点下方按钮挑选（不选等同始终生效）"
                else "仅这些应用前台时生效：" + s.draft.pkgs.joinToString("、") { pkgLabel(it) },
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 6.dp),
                fontSize = 12.sp, lineHeight = 17.sp, color = pal.sub.c()
            )
            DpButton("选择生效应用", false, Modifier.padding(start = 10.dp, bottom = 4.dp)) {
                push(PkgPickerScreen(s))
            }
        }
    }
    AppCard {
        SectionText("动作")
        GestureRow(s, "单击", s.draft.single, 1)
        AppDivider()
        GestureRow(s, "双击", s.draft.dbl, 2)
        AppDivider()
        GestureRow(s, "长按", s.draft.lng, 3)
        AppDivider()
        // 所有键都给开关：中间键只是「默认打开」，不是写死——之前中间键没开关，开了就关不掉
        val fastTick = remember { mutableIntStateOf(0) }
        fastTick.intValue
        SwitchRow(
            "单击立即触发",
            if (isMidKeyCode(s.code))
                "中间键默认打开（静音零延迟）；关掉后会重新等双击间隔，双击动作才会生效"
            else "打开后按下就执行单击动作，不再等双击间隔；适合静音、播放/暂停这类要跟手的键",
            s.draft.fast
        ) {
            s.draft.fast = it
            fastTick.intValue++
        }
    }
    HintText(
        "未设置的手势保持原功能：方向键在 360 影像界面里仍按默认逻辑切视角，其余键用 root 重放原键值。" +
            "双击需等待双击间隔；长按达到阈值立即执行，抬手不触发单击。",
        Modifier.padding(start = 6.dp, top = 4.dp)
    )
    DpButton("保存", true, Modifier.padding(top = 10.dp)) {
        cfg.rules[s.code] = s.draft
        KeyConfig.save(this@KeyEditScreenUi, cfg)
        tick.value++   // 首页按键列表在 key(tick) 里，不 tick 不会刷新
        popRoot()
    }
    DpButton("删除该按键", false, Modifier.padding(top = 10.dp), textColor = pal.warn) {
        val nm = if (s.draft.name.isNullOrEmpty()) Keys.nameOf(s.code) else s.draft.name!!
        confirm(
            "删除这个按键",
            "「$nm」的三个手势会一起删掉，之后这个键恢复原车功能。\n" +
                "要保留的话先点上面的「保存」再去导出备份。",
            "确认删除"
        ) {
            cfg.rules.remove(s.code)
            KeyConfig.save(this@KeyEditScreenUi, cfg)
            DpadAvcService.toast("已删除「$nm」")
            tick.value++
            popRoot()
        }
    }
}

@Composable
private fun MainActivity.GestureRow(s: KeyEditScreen, name: String, action: String, gesture: Int) {
    val pal = LocalPal.current
    val text = if (KeyConfig.filled(action)) {
        Actions.label(action)
    } else if (s.code == 87 || s.code == 88 || s.code == 291 || s.code == 292) {
        "未设置（360 界面仍切视角）"
    } else {
        Actions.label("")
    }
    RowItem(onClick = { push(ActionPickerScreen(s, gesture)) }) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 15.sp, color = pal.text.c())
            Text(
                text, fontSize = 12.sp,
                color = if (KeyConfig.filled(action) && Actions.NONE != action) pal.accent.c()
                else pal.sub.c()
            )
        }
        Text("›", fontSize = 20.sp, color = pal.muted2.c())
    }
}

// ================= 动作选择 =================

@Composable
fun MainActivity.ActionPickerUi(s: ActionPickerScreen) {
    val pal = LocalPal.current
    var q by remember { mutableStateOf("") }

    // 顶部搜索：名字太多时直接搜，不用一层层翻
    AppCard {
        AppInput("搜索：指令 / 指令集", q, { q = it }, Modifier.padding(6.dp))
    }
    if (q.isNotBlank()) {
        val hits = searchActions(q)
        AppCard {
            SectionText("搜索结果 " + hits.size)
            if (hits.isEmpty()) {
                Text(
                    "没找到。换个词试试，比如「温度」「360」「静音」「语音」。",
                    modifier = Modifier.padding(14.dp),
                    fontSize = 13.sp, lineHeight = 18.sp, color = pal.sub.c()
                )
            } else {
                hits.take(40).forEachIndexed { i, h ->
                    if (i > 0) AppDivider()
                    PickRow(h[0], h[1]) { applyAction(s.edit, s.gesture, h[2]) }
                }
            }
        }
        HintText("点一条就直接挂到这个手势上。", Modifier.padding(start = 6.dp, top = 6.dp))
        return
    }

    // 指令：能写成指令的一律走这里，配置界面不再重复摆一份
    AppCard {
        SectionText("指令")
        Text(
            "常用（点一下即绑定）",
            modifier = Modifier.padding(start = 14.dp, top = 2.dp),
            fontSize = 12.sp, color = pal.sub.c()
        )
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            QUICK_CMDS.forEachIndexed { i, c ->
                DpChip(c, false, if (i == 0) Modifier else Modifier.padding(start = 8.dp)) {
                    applyAction(s.edit, s.gesture, "cmd:$c")
                }
            }
        }
        AppDivider()
        PickRow("选一条指令", "带参数的直接选值，分类和搜索都在里面") {
            push(CmdListScreen(null, s.edit, s.gesture))
        }
        AppDivider()
        PickRow("引用指令集", "多步骤先在「指令集」里编排好（可拖动排序），这里只引用") {
            push(CmdSetListScreen { cmd -> applyAction(s.edit, s.gesture, "cmd:$cmd") })
        }
    }

    // 只有指令表达不了的动作才放在这里
    AppCard {
        SectionText("特殊动作")
        PickRow("不接管（原车照常响应）", "这个手势不掺和，事件直接交给系统") {
            applyAction(s.edit, s.gesture, "")
        }
        AppDivider()
        PickRow("强制原车功能（root 重放）", "先拦下再用 root 原样注入，连内置接管也跳过") {
            applyAction(s.edit, s.gesture, "orig")
        }
        AppDivider()
        PickRow("拦截（什么都不做）", "吞掉该手势，系统和原车都收不到") {
            applyAction(s.edit, s.gesture, Actions.NONE)
        }
    }
    HintText(
        "「不接管」和「强制原车功能」不一样：不接管只是我们不掺和，键可能先被内置功能吃掉" +
            "（中间键变成播放/暂停、360 界面的方向键切视角、空调界面的方向键调温度）；" +
            "强制原车功能是先把键拦下来再用 root 原样注入，保证原车自己处理，需要 root 权限。",
        Modifier.padding(start = 6.dp, top = 6.dp)
    )

    AppCard {
        SectionText("高级")
        PickRow("发送广播", "动作 | 额外参数=整数") {
            push(
                InputScreen(
                    s.edit, s.gesture, "发送广播", "bc:",
                    "android.intent.action.AUTO_VIDEO_BUTTON|android.intent.extra.KEY_EVENT=3001",
                    false
                )
            )
        }
        AppDivider()
        PickRow("注入按键", "键值（root）") {
            push(InputScreen(s.edit, s.gesture, "注入按键", "key:", "24", false))
        }
        AppDivider()
        PickRow("打开链接", "http:// 或 scheme") {
            push(InputScreen(s.edit, s.gesture, "打开链接", "url:", "https://", false))
        }
        AppDivider()
        PickRow("打开指定界面", "选包名，再补类名") {
            push(InputScreen(s.edit, s.gesture, "打开指定界面", "act:",
                "com.byd.avc/com.byd.avc.MainActivity", true))
        }
    }
}

// ================= 按键注入（独立页） =================

/**
 * 按键注入：**独立页**，不属于按键映射流程。
 *
 * <p>用途是「诊断/试键」：手输一个键值或点常用键，立刻用 root `input keyevent` 注入一次，
 * 和正式动作走同一条路（{@code Actions.run("key:NN")}）。适合验证：
 * <ul>
 *   <li>某个键值在这台车机上到底有没有用（车机自己会不会拦）；</li>
 *   <li>某个按键坏了？用注入代替实体键，确认是硬件还是映射问题。</li>
 * </ul>
 * 不写任何配置，退出即无痕。
 */
@Composable
fun MainActivity.KeyTriggerUi(s: KeyTriggerScreen) {
    val pal = LocalPal.current
    var keyText by remember { mutableStateOf("") }
    var lastAt by remember { mutableIntStateOf(0) }
    AppCard {
        SectionText("说明")
        Text(
            "这里只做「注入」：填键值按一下，模块就用 root input keyevent 发一次，" +
                "不写配置、不影响任何映射。\n" +
                "用途：确认某个键值在这台车机上到底有没有用、或者实体键坏了时当替身。",
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            fontSize = 13.sp, lineHeight = 19.sp, color = pal.sub.c()
        )
    }
    AppCard {
        SectionText("注入按键")
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 6.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f)) {
                AppInput("按键号，如 24 / 291 / 288", keyText, { keyText = it })
            }
            // 用 chip 而不是 DpButton：DpButton 内部是 fillMaxWidth，放进 Row 会抢满整行
            DpChip("注入", true, Modifier.padding(start = 8.dp)) {
                triggerKey(keyText) { lastAt++ }
            }
        }
        if (lastAt > 0) {
            Text(
                "已注入 " + keyText + "（" + Keys.nameOf(keyText.trim().toIntOrNull() ?: 0) + "）",
                modifier = Modifier.padding(start = 14.dp, top = 6.dp),
                fontSize = 12.sp, color = pal.ok.c()
            )
        }
    }
    AppCard {
        SectionText("常用键值（点一下立刻注入）")
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Keys.presets().forEachIndexed { i, c ->
                val code = c.toInt()
                DpChip(
                    Keys.nameOf(code), false,
                    if (i == 0) Modifier else Modifier.padding(start = 8.dp)
                ) {
                    keyText = code.toString()
                    lastAt++
                    Actions.run(this@KeyTriggerUi, "key:$code", code)
                    DpadAvcService.toast("已注入键值 " + code + "（" + Keys.nameOf(code) + "）")
                }
            }
        }
    }
    HintText(
        "注入需要 root（模块自带 su）。想把这个键变成动作，去首页「添加按键」里配映射，别在这页配。",
        Modifier.padding(start = 6.dp, top = 6.dp)
    )
}

/** 注入一次；输入非法时只提示，不执行 */
private fun MainActivity.triggerKey(text: String, onDone: () -> Unit) {
    val code = text.trim().toIntOrNull() ?: 0
    if (code <= 0) {
        DpadAvcService.toast("先填按键号，比如 24")
        return
    }
    Actions.run(this, "key:$code", code)
    onDone()
    DpadAvcService.toast("已注入键值 " + code + "（" + Keys.nameOf(code) + "）")
}

// ================= 视角 / 全局动作 =================

@Composable
fun MainActivity.ViewPickerUi(s: ViewPickerScreen) {
    AppCard {
        SectionText("360 视角")
        Keys.views().forEachIndexed { i, v ->
            if (i > 0) AppDivider()
            PickRow(v.label, "视角码 " + v.code) {
                applyAction(s.edit, s.gesture, "avc:" + v.code)
            }
        }
    }
    DpButton("自定义视角码", false, Modifier.padding(top = 12.dp)) {
        push(InputScreen(s.edit, s.gesture, "视角码", "avc:", "3001", false))
    }
}

@Composable
fun MainActivity.GlobalPickerUi(s: GlobalPickerScreen) {
    AppCard {
        SectionText("系统动作")
        Keys.GLOBAL.forEachIndexed { i, g ->
            if (i > 0) AppDivider()
            PickRow(g[1], "g:" + g[0]) {
                applyAction(s.edit, s.gesture, "g:" + g[0])
            }
        }
    }
}

// ================= 参数输入页 =================

@Composable
fun MainActivity.InputScreenUi(s: InputScreen) {
    AppCard {
        SectionText("参数")
        AppInput(
            s.hint, s.text, { s.text = it },
            Modifier.padding(start = 6.dp, end = 6.dp, bottom = 10.dp)
        )
        if (s.pickPkg) {
            PickRow("从已安装应用选择", "选完只填包名，类名在后面补 /类名") {
                showAppChooser("选择应用", true) { pkg, _ ->
                    s.text = "$pkg/"
                }
            }
        }
    }
    DpButton("确定", true, Modifier.padding(top = 12.dp)) {
        val v = s.text.trim()
        if (v.isNotEmpty()) applyAction(s.edit, s.gesture, s.prefix + v)
    }
    // 「先执行一次」：注入按键 / 视角码 / 广播 / 指令都能当场试，不写进配置
    if (s.prefix == "key:" || s.prefix == "avc:" || s.prefix == "bc:"
        || s.prefix == "cmd:" || s.prefix == "g:" || s.prefix == "url:"
    ) {
        DpButton("先执行一次（不保存）", false, Modifier.padding(top = 10.dp)) {
            val v = s.text.trim()
            if (v.isEmpty()) {
                DpadAvcService.toast("先填内容")
            } else {
                Actions.run(this@InputScreenUi, s.prefix + v, 0)
                DpadAvcService.toast("已执行 " + s.prefix + v)
            }
        }
    }
}

// ================= 指令构建页 =================

@Composable
fun MainActivity.CmdBuildScreenUi(s: CmdBuildScreen) {
    val pal = LocalPal.current
    // 子类自己的头部（指令集名称）
    if (s is SetCmdScreen) {
        AppCard {
            SectionText("名称")
            AppInput("比如「回家模式」", s.nameDraft, { s.nameDraft = it })
            HintText(
                "起个好记的名字，之后在任意按键的指令里点「引用指令集」就能一句话调用。",
                Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 12.dp)
            )
        }
    }

    AppCard {
        SectionText("执行顺序")
        val steps = s.steps()
        if (steps.isEmpty()) {
            Text(
                "还没有内容。点下面「＋ 添加指令」，从列表里挑，参数也都是选的，不用记语法。",
                modifier = Modifier.padding(14.dp),
                fontSize = 13.sp, lineHeight = 18.sp, color = pal.sub.c()
            )
        } else {
            // 行高表 + 拖动状态：拖动时在目标位置画一条插入线，抬手才真正换位
            val heights = remember { mutableStateMapOf<Int, Int>() }
            val dragFrom = remember { mutableIntStateOf(-1) }
            val insertAt = remember { mutableIntStateOf(-1) }
            steps.forEachIndexed { i, text ->
                if (i > 0) AppDivider()
                if (dragFrom.intValue >= 0 && insertAt.intValue == i) InsertLine()
                StepRow(s, i, text, heights, steps.size, dragFrom, insertAt)
            }
            if (dragFrom.intValue >= 0 && insertAt.intValue >= steps.size) InsertLine()
            Text(
                "按住左侧 ≡ 上下拖动：蓝线就是松手后的落点",
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 10.dp),
                fontSize = 11.sp, color = pal.muted2.c()
            )
        }
    }
    DpButton("＋ 添加指令", true, Modifier.padding(top = 10.dp, bottom = 12.dp)) {
        push(CmdListScreen(s, null, 0))
    }

    AppCard {
        SectionText("再加点花样")
        NavRow("双指令切换", "两段指令轮流执行，按一次换一个") { push(PairScreen(s)) }
        AppDivider()
        NavRow("引用指令集", "把存好的一串指令当一条用") { push(CmdSetListScreen(s)) }
        AppDivider()
        NavRow("插入延迟", "等一会再执行后面的指令") {
            showDelaySheet { sec -> s.insert("延迟:$sec") }
        }
        AppDivider()
        NavRow("清空重来", "把上面的内容全部去掉") {
            val n = s.steps().size
            if (n == 0) {
                DpadAvcService.toast("现在还没有指令")
                return@NavRow
            }
            confirm(
                "清空重来",
                "会把当前 $n 条指令全部去掉，从空白开始。\n" +
                    "只影响这一处编辑，不保存就还是原来的配置。",
                "确认清空 $n 条"
            ) {
                s.draft = ""
            }
        }
    }

    AppCard {
        RowItem(onClick = { s.manualOpen = !s.manualOpen }) {
            Text(
                "手动编辑（高级）", modifier = Modifier.weight(1f),
                fontSize = 15.sp,
                color = if (s.manualOpen) pal.text.c() else pal.sub.c()
            )
            Text(if (s.manualOpen) "收起" else "展开", fontSize = 13.sp, color = pal.accent.c())
        }
        if (s.manualOpen) {
            AppDivider()
            AppInput(
                "多条用 ▶ 或换行分隔", s.draft, { s.draft = it },
                Modifier.padding(6.dp), singleLine = false, minLines = 3
            )
            HintText(
                "▶ 依次执行；@ 前后两段轮流；延迟:2 停 2 秒；指令集:名称 引用命名指令集。",
                Modifier.padding(start = 6.dp, top = 8.dp, bottom = 8.dp)
            )
        }
    }

    Row(Modifier.padding(top = 12.dp)) {
        DpButton("试一下", false, Modifier.weight(1f)) {
            if (s.draft.trim().isEmpty()) {
                DpadAvcService.toast("还没有指令")
                return@DpButton
            }
            Cmd.run(this@CmdBuildScreenUi, s.draft)
            DpadAvcService.toast("已执行一次")
        }
        DpButton("保存", true, Modifier
            .weight(1f)
            .padding(start = 10.dp)) {
            val t = s.draft.trim()
            if (t.isEmpty() && !s.allowEmpty()) {
                DpadAvcService.toast("先添加一条指令")
                return@DpButton
            }
            if (!s.precheck()) return@DpButton
            s.onSave(this@CmdBuildScreenUi, t)
        }
    }
}

@Composable
private fun MainActivity.StepRow(
    s: CmdBuildScreen,
    idx: Int,
    text: String,
    heights: MutableMap<Int, Int>,
    total: Int,
    dragFrom: androidx.compose.runtime.MutableIntState,
    insertAt: androidx.compose.runtime.MutableIntState
) {
    val pal = LocalPal.current
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            kotlinx.coroutines.delay(2500)
            if (armed) armed = false
        }
    }
    // 拖动换位：拖动中只做位移 + 画插入线，抬手才真正换位置，避免中途列表身份变化导致手势丢失
    var dragY by remember { mutableStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val cardColor = LocalPal.current.card.c()

    RowItem(
        Modifier
            .onGloballyPositioned { heights[idx] = it.size.height }
            .graphicsLayer {
                translationY = if (dragging) dragY else 0f
                // 提起来：放大一点、投影、铺底，看起来"浮"在列表上
                val lift = if (dragging) 1f else 0f
                scaleX = 1f + 0.02f * lift
                scaleY = 1f + 0.02f * lift
                shadowElevation = 12.dp.toPx() * lift
                alpha = 1f - 0.06f * lift
            }
            .zIndex(if (dragging) 1f else 0f)
            .background(if (dragging) cardColor else androidx.compose.ui.graphics.Color.Transparent)
    ) {
        Text(
            "≡",
            modifier = Modifier
                .defaultMinSize(minWidth = 30.dp)
                .pointerInput(idx, text) {
                    detectDragGestures(
                        onDragStart = {
                            dragging = true
                            dragY = 0f
                            dragFrom.intValue = idx
                            insertAt.intValue = idx
                        },
                        onDragCancel = {
                            dragging = false
                            dragY = 0f
                            dragFrom.intValue = -1
                            insertAt.intValue = -1
                        },
                        onDragEnd = {
                            val ins = insertAt.intValue
                            dragging = false
                            dragY = 0f
                            dragFrom.intValue = -1
                            insertAt.intValue = -1
                            if (ins >= 0 && ins != idx && ins != idx + 1) {
                                val list = s.steps().toMutableList()
                                if (idx < list.size) {
                                    val item = list.removeAt(idx)
                                    val dest = (if (ins > idx) ins - 1 else ins)
                                        .coerceIn(0, list.size)
                                    list.add(dest, item)
                                    s.setSteps(list)
                                    DpadAvcService.toast("已移到第 " + (dest + 1) + " 位")
                                }
                            }
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            dragY += amount.y
                            insertAt.intValue = insertIndex(idx, dragY, heights, total)
                        }
                    )
                }
                .padding(vertical = 10.dp),
            fontSize = 17.sp, color = if (dragging) pal.accent.c() else pal.muted2.c()
        )
        Text(
            (idx + 1).toString(),
            modifier = Modifier.defaultMinSize(minWidth = 26.dp),
            fontSize = 13.sp, fontWeight = FontWeight.Bold, color = pal.accent.c()
        )
        Column(Modifier.weight(1f)) {
            val at = text.indexOf('@')
            if (at > 0 && at < text.length - 1) {
                Text(text.substring(0, at).trim(), fontSize = 15.sp, color = pal.text.c())
                Text(
                    "⇄ 轮流执行",
                    modifier = Modifier.padding(vertical = 2.dp),
                    fontSize = 12.sp, color = pal.accent.c()
                )
                Text(text.substring(at + 1).trim(), fontSize = 15.sp, color = pal.text.c())
            } else {
                Text(text, fontSize = 15.sp, color = pal.text.c())
            }
        }
        Text(
            if (armed) "确认" else "✕",
            modifier = Modifier
                .defaultMinSize(minWidth = 54.dp)
                .clickableNoRipple {
                    if (!armed) {
                        armed = true
                    } else {
                        val list = s.steps().toMutableList()
                        if (idx < list.size) {
                            list.removeAt(idx)
                            s.setSteps(list)
                        }
                    }
                }
                .padding(horizontal = 4.dp, vertical = 8.dp),
            fontSize = 15.sp,
            color = if (armed) pal.warn.c() else pal.muted.c()
        )
    }
}

/**
 * 松手后的插入位置（0..total，表示插到第 k 行之前）。
 * 从 from 往拖动方向逐行累加实际行高，越过半行就算跨过一行；双指令那种高行也能对得上。
 */
private fun insertIndex(from: Int, dragY: Float, heights: Map<Int, Int>, total: Int): Int {
    if (dragY == 0f) return from
    var pos = from
    var left = abs(dragY)
    if (dragY > 0) {
        while (pos < total - 1) {
            val h = (heights[pos + 1] ?: 96).toFloat()
            if (left < h * 0.5f) break
            left -= h
            pos++
        }
    } else {
        while (pos > 0) {
            val h = (heights[pos - 1] ?: 96).toFloat()
            if (left < h * 0.5f) break
            left -= h
            pos--
        }
    }
    return if (pos > from) pos + 1 else pos
}

/** 拖动时的落点指示线 */
@Composable
private fun InsertLine() {
    androidx.compose.foundation.layout.Box(
        Modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(LocalPal.current.accent.c())
    )
}

@Composable
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    return this.clickable(
        interactionSource = interaction,
        indication = null,
        onClick = onClick
    )
}

// ================= 双指令切换 =================

@Composable
fun MainActivity.PairScreenUi(s: PairScreen) {
    val pal = LocalPal.current
    HintText(
        "两段指令绑成一条：第一次执行上面那段，再执行就换下面那段，来回交替。",
        Modifier.padding(start = 6.dp, top = 2.dp, bottom = 8.dp)
    )
    SegCard("第一段", s.a) { s.a = it }
    SegCard("第二段", s.b) { s.b = it }
    AppCard {
        SectionText("效果")
        val ready = s.a.isNotEmpty() && s.b.isNotEmpty()
        Text(
            preview(s.a) + "\n\n⇄ 再按一次\n\n" + preview(s.b),
            modifier = Modifier.padding(start = 14.dp, top = 6.dp, end = 14.dp, bottom = 14.dp),
            fontSize = 14.sp, lineHeight = 21.sp,
            color = if (ready) pal.text.c() else pal.sub.c()
        )
    }
    DpButton("加入指令串", true, Modifier.padding(top = 12.dp)) {
        if (s.a.isEmpty() || s.b.isEmpty()) {
            DpadAvcService.toast("两段都要先选好")
            return@DpButton
        }
        s.owner.insert(s.a + "@" + s.b)
        pop()
    }
}

private fun preview(p: String) = if (p.isEmpty()) "（还没选）" else p.replace("\n", "  ▶  ")

@Composable
private fun MainActivity.SegCard(label: String, value: String, sink: (String) -> Unit) {
    val pal = LocalPal.current
    AppCard {
        SectionText(label)
        RowItem(onClick = {
            push(SubCmdScreen(label, value) { cmd -> sink(cmd) })
        }) {
            Column(Modifier.weight(1f)) {
                val empty = value.isEmpty()
                Text(
                    if (empty) "点这里选择这一段要执行的指令" else value.replace("\n", "  ▶  "),
                    fontSize = 15.sp,
                    color = if (empty) pal.sub.c() else pal.text.c()
                )
                if (!empty) {
                    Text("点一下重新选", fontSize = 12.sp, color = pal.muted.c())
                }
            }
            Text("›", fontSize = 20.sp, color = pal.muted2.c())
        }
    }
}

// ================= 指令速查 / 选择指令 =================

@Composable
fun MainActivity.CmdListScreenUi(s: CmdListScreen) {
    val pal = LocalPal.current
    val groups = CmdLib.groups().filter { it != "不可用" }
    if (groups.isEmpty()) return
    if (s.groupIdx < 0 || s.groupIdx >= groups.size) s.groupIdx = 0

    // 顶部搜索：指令一多，翻分类很累
    var q by remember { mutableStateOf("") }
    AppCard {
        AppInput("搜索指令（名称或说明）", q, { q = it }, Modifier.padding(6.dp))
    }
    if (q.isNotBlank()) {
        val hits = CmdLib.items().filter {
            it.ok && "不可用" != it.group &&
                (it.cmd.contains(q, true) || it.desc.contains(q, true))
        }
        AppCard {
            SectionText("搜索结果 " + hits.size)
            if (hits.isEmpty()) {
                Text(
                    "没找到。换个词，比如「车窗」「温度」「360」「静音」。",
                    modifier = Modifier.padding(14.dp),
                    fontSize = 13.sp, color = pal.sub.c()
                )
            } else {
                hits.forEachIndexed { i, it ->
                    if (i > 0) AppDivider()
                    RowItem(onClick = { pickCmdItem(s, it) }) {
                        Column(Modifier.weight(1f)) {
                            Text(it.cmd, fontSize = 15.sp, color = pal.text.c())
                            Text(it.group + " · " + it.desc, fontSize = 12.sp, color = pal.sub.c())
                        }
                        Text(
                            when {
                                s.readOnly() -> "查看"
                                it.kind == CmdLib.K_NUM -> "数值"
                                it.kind == CmdLib.K_ENUM -> "选值"
                                it.kind == CmdLib.K_TEXT ->
                                    if (CmdLib.isAppArg(it.prefix)) "选应用" else "填写"
                                it.kind == CmdLib.K_SWITCH -> "开关"
                                it.kind == CmdLib.K_TAP -> "选点"
                                else -> "添加"
                            },
                            fontSize = 12.sp, color = pal.accent.c()
                        )
                    }
                }
            }
        }
        return
    }

    // 分类 tab 吸顶（不随内容滚动）；切分类不重建页面，滚动位置自然保留
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 4.dp)
    ) {
        groups.forEachIndexed { idx, g ->
            DpChip(g, idx == s.groupIdx, Modifier.padding(end = 8.dp)) {
                if (idx != s.groupIdx) s.groupIdx = idx
            }
        }
    }

    val group = groups[s.groupIdx]
    AppCard {
        SectionText(group)
        CmdLib.byGroup(group).forEachIndexed { i, it ->
            if (i > 0) AppDivider()
            RowItem(onClick = { pickCmdItem(s, it) }) {
                Column(Modifier.weight(1f)) {
                    Text(
                        it.cmd, fontSize = 15.sp,
                        color = if (it.ok) pal.text.c() else pal.muted.c()
                    )
                    Text(it.desc, fontSize = 12.sp, color = pal.sub.c())
                }
                Text(
                    when {
                        s.readOnly() -> "查看"
                        !it.ok -> "不支持"
                        it.kind == CmdLib.K_NUM -> "数值"
                        it.kind == CmdLib.K_ENUM -> "选值"
                        it.kind == CmdLib.K_TEXT ->
                            if (CmdLib.isAppArg(it.prefix)) "选应用" else "填写"
                        it.kind == CmdLib.K_SWITCH -> "开关"
                        it.kind == CmdLib.K_TAP -> "选点"
                        else -> "添加"
                    },
                    fontSize = 12.sp,
                    color = if (it.ok) pal.accent.c() else pal.muted.c()
                )
            }
        }
    }

    if (s.sink != null) {
        DpButton("返回", false, Modifier.padding(top = 12.dp)) { pop() }
    }
    HintText(
        if (s.readOnly())
            "这里只是看这台车能执行哪些指令；标「数值 / 选值 / 填写 / 开关」的，选的时候会让你填参数。"
        else
            "点一条就加进去并返回上一页；要加好几条，回到上一页再点一次「＋ 添加指令」。",
        Modifier.padding(start = 6.dp, top = 10.dp)
    )
}

/** 配置界面的搜索：指令库 + 指令集，返回 {标题, 副标题, 动作} */
private fun MainActivity.searchActions(q: String): List<Array<String>> {
    val key = q.trim()
    val out = ArrayList<Array<String>>()
    if (key.isEmpty()) return out
    for (it in CmdLib.items()) {
        if (!it.ok || "不可用" == it.group) continue
        if (it.cmd.contains(key, true) || it.desc.contains(key, true)) {
            out.add(arrayOf(it.cmd, it.group + " · " + it.desc, "cmd:" + it.cmd))
        }
    }
    try {
        CmdBook.load(this).forEach { set ->
            if (set.name.contains(key, true)) {
                out.add(arrayOf("指令集:" + set.name, "引用这个指令集", "cmd:指令集:" + set.name))
            }
        }
    } catch (t: Throwable) {
        // 指令集读失败不影响搜索指令
    }
    return out
}

private fun MainActivity.pickCmdItem(s: CmdListScreen, it: CmdLib.Item) {
    if (!it.ok || s.readOnly()) {
        DpadAvcService.toast(it.desc)
        return
    }
    when (it.kind) {
        CmdLib.K_NONE -> deliverCmd(s, it.cmd)
        CmdLib.K_ENUM -> showEnumSheet(it.prefix.replace(":", "") + " 选一个", it.opts.toList()) { o ->
            deliverCmd(s, it.prefix + o)
        }
        CmdLib.K_NUM -> showNumberSheet(it.prefix.replace(":", "") + " 设多少", it) { v ->
            deliverCmd(s, it.prefix + v)
        }
        CmdLib.K_TEXT -> {
            if (CmdLib.isAppArg(it.prefix)) {
                val hidden = "禁用:" == it.prefix || "启用:" == it.prefix
                showAppChooser(it.prefix.replace(":", ""), hidden) { pkg, _ ->
                    deliverCmd(s, it.prefix + pkg)
                }
            } else {
                val sample =
                    if (it.cmd.length > it.prefix.length) it.cmd.substring(it.prefix.length) else ""
                showTextSheet(it.prefix, sample) { v -> deliverCmd(s, it.prefix + v) }
            }
        }
        CmdLib.K_SWITCH -> showSwitchSheet { cmd -> deliverCmd(s, cmd) }
        CmdLib.K_TAP -> push(TapPickScreen(s))
    }
}

private fun MainActivity.deliverCmd(s: CmdListScreen, cmd: String, extraPop: Int = 0) {
    val sink = s.sink
    if (sink != null) {
        sink.append(cmd)
        val brief = if (cmd.length > 18) cmd.substring(0, 18) + "…" else cmd
        DpadAvcService.toast("已加：$brief")
        // 中间多压了一层页面（选点页）时，要连着退回构建页
        repeat(1 + extraPop) { pop() }
    } else if (s.edit != null) {
        applyAction(s.edit, s.gesture, "cmd:$cmd")
    }
}

@Composable
fun MainActivity.TapPickScreenUi(s: TapPickScreen) {
    val pal = LocalPal.current
    var xText by remember { mutableStateOf(s.x.toString()) }
    var yText by remember { mutableStateOf(s.y.toString()) }
    var origin by remember { mutableStateOf(androidx.compose.ui.unit.IntOffset.Zero) }
    val marker = 11.dp
    val xi = xText.toIntOrNull() ?: -1
    val yi = yText.toIntOrNull() ?: -1

    AppCard {
        SectionText("点一下要点的位置")
        androidx.compose.foundation.layout.Box(
            Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .height(300.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                .background(pal.sub.c().copy(alpha = 0.08f))
                .onGloballyPositioned {
                    val p = it.localToWindow(androidx.compose.ui.geometry.Offset.Zero)
                    origin = androidx.compose.ui.unit.IntOffset(
                        p.x.toInt(), p.y.toInt()
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures { off ->
                        xText = (origin.x + off.x).toInt().toString()
                        yText = (origin.y + off.y).toInt().toString()
                    }
                }
        ) {
            if (xi >= 0 && yi >= 0) {
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .offset { androidx.compose.ui.unit.IntOffset(xi - origin.x, yi - origin.y) }
                        .size(marker)
                        .offset { androidx.compose.ui.unit.IntOffset(-marker.roundToPx() / 2, -marker.roundToPx() / 2) }
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(pal.accent.c())
                )
            }
            Text(
                if (xi >= 0 && yi >= 0) "X " + xi + "   Y " + yi else "点这里取坐标",
                modifier = Modifier.align(androidx.compose.ui.Alignment.TopStart).padding(10.dp),
                fontSize = 12.sp, color = pal.sub.c()
            )
        }
        HintText(
            "点一下上面那块区域，就会记下那一点的屏幕坐标（只是取值，不会真的点出去）。" +
                "也可以直接在下面分开填 X / Y。",
            Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
        )
    }

    AppCard {
        SectionText("坐标（屏幕像素）")
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Column(Modifier.weight(1f)) {
                Text("X", fontSize = 12.sp, color = pal.sub.c())
                AppInput("横坐标", xText, { xText = it.filter { c -> c.isDigit() } })
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Y", fontSize = 12.sp, color = pal.sub.c())
                AppInput("纵坐标", yText, { yText = it.filter { c -> c.isDigit() } })
            }
        }
    }

    DpButton("确定添加", true, Modifier.padding(top = 10.dp)) {
        val x = xText.toIntOrNull()
        val y = yText.toIntOrNull()
        if (x == null || y == null || x <= 0 || y <= 0) {
            DpadAvcService.toast("先点一下区域，或者把 X / Y 填好")
            return@DpButton
        }
        s.x = x
        s.y = y
        deliverCmd(s.list, "点击:" + x + "x" + y, 1)
    }
}

// ================= 指令集 =================

@Composable
fun MainActivity.CmdSetListScreenUi(s: CmdSetListScreen) {
    val pal = LocalPal.current
    tick.value
    val sets = CmdBook.load(this)
    if (s.sink == null) {
        DpButton("＋ 新建指令集", true, Modifier.padding(top = 12.dp, bottom = 12.dp)) {
            push(SetCmdScreen(null))
        }
    }
    AppCard {
        SectionText(if (s.sink == null) "已保存" else "点一个加进指令串")
        if (sets.isEmpty()) {
            Text(
                if (s.sink == null)
                    "还没有指令集。新建一个，把常用的几条指令打包，起个好记的名字。"
                else
                    "还没有指令集。先去首页「指令 → 指令集」建一个。",
                modifier = Modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 14.dp),
                fontSize = 13.sp, lineHeight = 18.sp, color = pal.sub.c()
            )
        } else {
            sets.forEachIndexed { i, st ->
                if (i > 0) AppDivider()
                var body = (st.body ?: "").trim().replace("\n", " ▶ ")
                if (body.length > 34) body = body.substring(0, 34) + "…"
                val name = st.name
                RowItem(
                    onClick = {
                        if (s.sink != null) {
                            s.sink.insert("指令集:$name")
                            // 引用完回上一级；如果 sink 自己跳了页（回编辑页）就不重复退
                            if (stack.isNotEmpty() && stack.last() === s) pop()
                        } else {
                            push(SetCmdScreen(st))
                        }
                    },
                    onLongClick = if (s.sink == null) {
                        {
                            confirm(
                                "删除指令集",
                                "「$name」里存的一串指令会一起删掉。\n" +
                                    "有按键引用了它的话，那些按键会变成未设置。",
                                "确认删除"
                            ) {
                                val all = CmdBook.load(this@CmdSetListScreenUi).toMutableList()
                                all.removeAll { it.name == name }
                                CmdBook.save(this@CmdSetListScreenUi, all)
                                DpadAvcService.toast("已删除「$name」")
                                tick.value++
                            }
                        }
                    } else null
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(st.name, fontSize = 15.sp, color = pal.text.c())
                        Text(
                            if (body.isEmpty()) "（空）" else body,
                            fontSize = 12.sp, color = pal.sub.c()
                        )
                    }
                    Text(
                        // 管理模式下明确写「编辑」：点行就是进编辑页，改完替换在原位置
                        if (s.sink == null) "编辑" else "引用",
                        fontSize = 15.sp,
                        color = if (s.sink == null) pal.muted2.c() else pal.accent.c()
                    )
                }
            }
        }
    }
    if (s.sink == null) {
        HintText("点进去可以改名称和内容，长按直接删除。", Modifier.padding(start = 6.dp, top = 10.dp))
    }
}
