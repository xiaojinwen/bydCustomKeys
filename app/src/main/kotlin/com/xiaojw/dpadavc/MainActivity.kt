package com.xiaojw.dpadavc

import android.content.Intent
import android.database.ContentObserver
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileWriter
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 配置界面（Compose 版 v3.0.0）：状态 / 按键列表 / 按键编辑 / 学习 / 测试 / 日志。
 * 页面栈对应旧版 Page stack；弹窗统一走 SheetSpec（Compose Dialog + 全屏遮罩）。
 */
class MainActivity : ComponentActivity(), KeyBus.Listener {

    lateinit var cfg: KeyConfig

    /** cfg 变更计数：服务层 Java 对象没有 observable，靠它驱动重组 */
    val tick = mutableIntStateOf(0)
    val dark = mutableStateOf(true)
    val stack = mutableStateListOf<Screen>()
    /** 页面切换方向：1=进下一级（右滑入），-1=返回（左滑入） */
    val navDir = mutableIntStateOf(1)
    val inLearn = mutableStateOf(false)
    val inTest = mutableStateOf(false)
    var learnForMid = false
    val testRows = mutableStateListOf<Int>()
    /** 测试页：出现过重复事件（repeat>0）的键 —— 说明这个键靠 repeat 上报长按；没有的则是 LP 键值车型 */
    val testLong = mutableStateListOf<Int>()
    /** 当前弹出的 sheet；null = 无弹窗 */
    var sheet by mutableStateOf<SheetSpec?>(null)
    /** 应用清单缓存 */
    var appLauncherCache: List<Array<String>>? = null
    var appAllCache: List<Array<String>>? = null
    private var nightObserver: ContentObserver? = null

    companion object {
        /** Compose 层拿不到外部类引用，全局持一份 Activity（学习/编辑页要读写 cfg） */
        var instance: MainActivity? = null
    }

    // ---------------- 生命周期 ----------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        cfg = KeyConfig.load(this)
        dark.value = App.darkNow(this)
        stack.add(HomeScreen())
        setContent { Root() }
        overridePendingTransition(R.anim.app_in, 0)
        uiLog("ui start v" + App.versionName(this) + " (" + App.versionCode(this) + "), keys=" + cfg.rules.size)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** 复制一段文字到剪贴板（车控功能清单里复制常量名用） */
    fun copyText(label: String, text: String) {
        try {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        } catch (t: Throwable) {
            uiLog("copyText failed: " + t)
        }
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        syncTheme()
    }

    override fun onResume() {
        super.onResume()
        KeyBus.listener = this
        cfg = KeyConfig.load(this)
        // onPause 会把拦截模式清掉；回到前台时如果还停在 学习/测试 页，得接回来，
        // 否则页面看着还在、按键却不再被拦截（也会漏给系统）
        when (val top = stack.lastOrNull()) {
            is LearnScreen -> {
                KeyBus.learnMode = true
                inLearn.value = true
                learnForMid = top.forMid
                DpadAvcService.resetKeys()
            }
            is TestScreen -> {
                KeyBus.testMode = true
                inTest.value = true
                DpadAvcService.resetKeys()
            }
            else -> Unit
        }
        tick.intValue++
        watchNight()
        syncTheme()
    }

    override fun onPause() {
        super.onPause()
        unwatchNight()
        KeyBus.listener = null
        KeyBus.learnMode = false
        KeyBus.testMode = false
        inLearn.value = false
        inTest.value = false
    }

    /** 跟随系统时把配色对齐到车机当前日夜 */
    fun syncTheme() {
        if (App.themeMode(this) != App.THEME_SYSTEM) return
        val want = App.darkNow(this)
        if (want != dark.value) dark.value = want
    }

    private fun watchNight() {
        if (nightObserver != null) return
        try {
            nightObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    App.dropNightCache()
                    syncTheme()
                }
            }
            contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI, true, nightObserver!!
            )
        } catch (t: Throwable) {
            nightObserver = null
        }
    }

    private fun unwatchNight() {
        val o = nightObserver ?: return
        try {
            contentResolver.unregisterContentObserver(o)
        } catch (_: Throwable) {
        }
        nightObserver = null
    }

    // ---------------- 导航 ----------------

    fun push(s: Screen) {
        navDir.intValue = 1
        stack.add(s)
    }

    fun replaceTop(s: Screen) {
        navDir.intValue = 1
        if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
        stack.add(s)
    }

    fun pop() {
        if (stack.size > 1) {
            navDir.intValue = -1
            stack.removeAt(stack.size - 1)
        } else {
            exitApp()
        }
    }

    fun popRoot() {
        navDir.intValue = -1
        while (stack.size > 1) stack.removeAt(stack.size - 1)
    }

    fun popTo(target: Screen) {
        navDir.intValue = -1
        while (stack.size > 1 && stack.last() !== target) {
            stack.removeAt(stack.size - 1)
        }
    }

    private fun exitApp() {
        try {
            overridePendingTransition(0, R.anim.app_out)
        } catch (_: Throwable) {
        }
        finish()
    }

    override fun onBackPressed() {
        pop()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if ((inLearn.value || inTest.value) && !DpadAvcService.running()
            && event.keyCode != KeyEvent.KEYCODE_BACK
        ) {
            KeyBus.emit(event.keyCode, event.action, event.repeatCount)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------- 按键事件回调 ----------------

    override fun onKey(code: Int, action: Int, repeat: Int) {
        if (inLearn.value && action == KeyEvent.ACTION_DOWN && repeat == 0) {
            KeyBus.learnMode = false
            inLearn.value = false
            KeyBus.swallowRest(code)
            if (learnForMid) {
                learnForMid = false
                cfg.midKey = code
                KeyConfig.save(this, cfg)
                uiLog("mid key learned -> $code (" + Keys.nameOf(code) + ")")
                DpadAvcService.toast("中间键已绑定：" + Keys.nameOf(code) + "（" + code + "）")
                tick.intValue++
                pop()
                return
            }
            // 只进编辑页，不落盘：用户点了「保存」才真正创建映射
            uiLog("key learned -> $code")
            replaceTop(KeyEditScreen(code))
            return
        }
        if (inTest.value && action == KeyEvent.ACTION_DOWN) {
            if (!testRows.contains(code)) {
                testRows.add(code)
                while (testRows.size > 14) testRows.removeAt(0)
            }
            if (repeat > 0 && !testLong.contains(code)) testLong.add(code)
        }
    }

    // ---------------- 弹窗 ----------------

    fun showSheet(
        title: String,
        cancel: String = "取消",
        content: @Composable ColumnScope.() -> Unit
    ) {
        sheet = SheetSpec(title, cancel, true, content)
    }

    fun closeSheet() {
        sheet = null
    }

    fun confirm(title: String, msg: String, okText: String, onOk: Runnable) {
        showSheet(title) {
            Text(
                msg, fontSize = 13.sp, lineHeight = 19.sp,
                color = LocalPal.current.sub.c(),
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            DpButton(okText, false, Modifier.padding(top = 12.dp), textColor = LocalPal.current.warn) {
                closeSheet()
                onOk.run()
            }
        }
    }

    fun notice(title: String, msg: String) {
        showSheet(title, "知道了") {
            Text(
                msg, fontSize = 13.sp, lineHeight = 19.sp,
                color = LocalPal.current.sub.c(),
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }

    // ---------------- 备份导入导出 ----------------

    private val reqExport = 0x5E01
    private val reqImport = 0x5E02
    private val fallbackFile = "dpadavc-keys.json"

    fun exportConfig() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(
                Intent.EXTRA_TITLE,
                "dpadavc-keys-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".json"
            )
        }
        val handled = try {
            i.resolveActivity(packageManager) != null
        } catch (_: Throwable) {
            false
        }
        if (handled) {
            try {
                startActivityForResult(i, reqExport)
                return
            } catch (_: Throwable) {
            }
        }
        exportToDownload()
    }

    private fun exportToDownload() {
        val json = KeyConfig.exportJson(this, cfg)
        try {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            File(dir, fallbackFile).writeText(json, Charsets.UTF_8)
            uiLog("config exported to Download/$fallbackFile")
            DpadAvcService.toast(
                "已导出到 Download/$fallbackFile（" + cfg.rules.size + " 个按键、"
                    + CmdBook.load(this).size + " 个指令集）"
            )
        } catch (t: Throwable) {
            uiLog("config export failed: $t")
            DpadAvcService.toast("导出失败：$t")
        }
    }

    fun pickImport() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/json", "text/plain", "application/octet-stream")
            )
        }
        val handled = try {
            i.resolveActivity(packageManager) != null
        } catch (_: Throwable) {
            false
        }
        if (handled) {
            try {
                startActivityForResult(i, reqImport)
                return
            } catch (_: Throwable) {
            }
        }
        importFromDownload()
    }

    private fun importFromDownload() {
        try {
            val f = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                fallbackFile
            )
            if (!f.exists()) {
                uiLog("import fallback missing Download/$fallbackFile")
                notice(
                    "没有找到文件",
                    "Download/$fallbackFile 不存在。\n" +
                        "把这台车导出的备份放到这个路径，或者安装一个文件管理器再导入。"
                )
                return
            }
            handleImportText(f.readText())
        } catch (t: Throwable) {
            notice("读取失败", t.toString())
        }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        if (req == reqExportLog) {
            try {
                val os: OutputStream? = contentResolver.openOutputStream(uri, "wt")
                if (os == null) throw java.io.IOException("打不开目标文件")
                os.use {
                    it.write(buildLogReport().toByteArray(Charsets.UTF_8))
                    it.flush()
                }
                uiLog("log exported via SAF")
                DpadAvcService.toast("日志已导出")
            } catch (t: Throwable) {
                uiLog("log export failed: $t")
                DpadAvcService.toast("导出失败：$t")
            }
            return
        }
        if (req == reqExport) {
            try {
                val os: OutputStream? = contentResolver.openOutputStream(uri, "wt")
                if (os == null) throw java.io.IOException("打不开目标文件")
                os.use {
                    it.write(KeyConfig.exportJson(this, cfg).toByteArray(Charsets.UTF_8))
                    it.flush()
                }
                uiLog("config exported via SAF, keys=" + cfg.rules.size)
                DpadAvcService.toast(
                    "已导出 " + cfg.rules.size + " 个按键、"
                        + CmdBook.load(this).size + " 个指令集"
                )
            } catch (t: Throwable) {
                DpadAvcService.toast("导出失败：$t")
            }
            return
        }
        if (req == reqImport) {
            try {
                val bo = ByteArrayOutputStream()
                val ins: InputStream? = contentResolver.openInputStream(uri)
                if (ins == null) throw java.io.IOException("打不开该文件")
                ins.use { bo.write(it.readBytes()) }
                handleImportText(String(bo.toByteArray(), Charsets.UTF_8))
            } catch (t: Throwable) {
                notice("读取失败", t.toString())
            }
        }
    }

    fun handleImportText(text: String) {
        val im = KeyConfig.parseImport(text)
        if (!im.ok()) {
            uiLog("import rejected: " + im.error)
            notice("无法导入", im.error)
            return
        }
        uiLog("import parsed: " + im.count + " keys, skipped " + im.skipped + ", schema v" + im.schema)
        val sb = StringBuilder()
        sb.append("文件里有 ").append(im.count).append(" 个按键")
        if (im.skipped > 0) sb.append("，另外 ").append(im.skipped).append(" 条无效已忽略")
        if (im.cmdSets.isNotEmpty()) sb.append("、").append(im.cmdSets.size).append(" 个指令集")
        sb.append("。\n格式 v").append(im.schema)
        if (im.appVersion.isNotEmpty()) sb.append("，导出自 v").append(im.appVersion)
        sb.append("。\n当前配置有 ").append(cfg.rules.size).append(" 个按键、")
            .append(CmdBook.load(this).size).append(" 个指令集。")
        if (im.warn.isNotEmpty()) sb.append("\n").append(im.warn).append("。")
        sb.append("\n\n两种导入方式：替换会连开关一起改成文件里的设置；合并只补按键，开关保持不动。")
        showSheet("导入配置") {
            Text(
                sb.toString(), fontSize = 13.sp, lineHeight = 19.sp,
                color = LocalPal.current.sub.c()
            )
            OptionRow("替换全部（共 " + im.count + " 个）") {
                closeSheet(); applyImport(im, true)
            }
            OptionRow("合并（同键位用文件里的覆盖）") {
                closeSheet(); applyImport(im, false)
            }
        }
    }

    fun applyImport(im: KeyConfig.Imported, replace: Boolean) {
        val before = cfg.rules.size
        if (replace) {
            cfg.rules.clear()
            cfg.enabled = im.cfg.enabled
            cfg.doubleMs = im.cfg.doubleMs
            cfg.longMs = im.cfg.longMs
            cfg.avcDefault = im.cfg.avcDefault
            cfg.acKnob = im.cfg.acKnob
            cfg.speakOn = im.cfg.speakOn
            cfg.midPlay = im.cfg.midPlay
            cfg.midKey = im.cfg.midKey
            cfg.rules.putAll(im.cfg.rules)
        } else {
            cfg.mergeFrom(im.cfg)
        }
        KeyConfig.save(this, cfg)
        // 指令集也要落盘：替换=整表换成文件里的；合并=同名覆盖、其余保留；
        // 老备份没带指令集时（cmdSets 为空）一律不动本机指令集。
        if (im.cmdSets.isNotEmpty()) {
            val sets = if (replace) im.cmdSets else CmdBook.merge(CmdBook.load(this), im.cmdSets)
            CmdBook.save(this, sets)
        }
        uiLog("config imported (replace=$replace), $before -> " + cfg.rules.size + " keys, schema v" + im.schema)
        if (replace) {
            DpadAvcService.toast(
                "已替换为 " + cfg.rules.size + " 个按键、"
                    + CmdBook.load(this).size + " 个指令集"
            )
        } else {
            val now = cfg.rules.size
            DpadAvcService.toast(
                if (now > before) "已合并，按键从 $before 个增至 $now 个"
                else "已合并，现在 $now 个按键"
            )
        }
        tick.intValue++
    }

    /**
     * 打开系统无障碍设置。
     * DiLink 上这个入口时常被裁掉或点了没反应，所以按「标准 action → 车机设置 → 显式组件」逐级兜底，
     * 全都打不开时提示改用一键启用（root）。
     */
    fun openAccessibility() {
        val intents = listOf(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent("android.settings.ACCESSIBILITY_SETTINGS"),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (i in intents) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(i)
                return
            } catch (_: Throwable) {
            }
        }
        val comps = listOf(
            "com.android.settings/.Settings\$AccessibilitySettingsActivity",
            "com.android.settings/.accessibility.AccessibilitySettings",
            "com.android.settings/.Settings",
            "com.byd.carsettings/.MainActivity"
        )
        for (c in comps) {
            val cn = android.content.ComponentName.unflattenFromString(c) ?: continue
            try {
                startActivity(Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Throwable) {
            }
        }
        uiLog("openAccessibility failed")
        DpadAvcService.toast("打不开系统设置页，用「一键启用」试试")
    }

    /** root 一键启用无障碍（模块自带 su），结果用 toast 回显 */
    fun enableA11yByRoot() {
        if (DpadAvcService.running()) {
            DpadAvcService.toast("无障碍已经在运行了")
            return
        }
        DpadAvcService.toast("正在申请 root 授权…")
        Thread {
            val err = A11y.enableByRoot()
            runOnUiThread {
                uiLog("a11y root enable -> " + (err ?: "ok"))
                DpadAvcService.toast(
                    if (err == null) "已启用无障碍，2 秒后自动生效" else err
                )
                tick.intValue++
            }
        }.start()
    }

    // ---------------- 应用清单（应用选择器数据源） ----------------

    // 包名 -> 应用名 的索引。以前 pkgLabel() 是线性扫 allApps()，
    // 首页每条按键规则要查 4 个包名，规则一多就是 O(规则数 × 应用数) 的字符串比较。
    private var pkgLabelSrc: List<Array<String>>? = null
    private var pkgLabelMap: HashMap<String, String>? = null

    /** O(1) 查应用名；查不到返回包名本身 */
    fun labelOfPkg(pkg: String): String {
        val apps = allApps(true)
        if (pkgLabelMap == null || pkgLabelSrc !== apps) {
            val m = HashMap<String, String>(apps.size * 2)
            for (a in apps) m[a[1]] = a[0]
            pkgLabelMap = m
            pkgLabelSrc = apps
        }
        return pkgLabelMap!![pkg] ?: pkg
    }

    fun allApps(withHidden: Boolean): List<Array<String>> {
        if (!withHidden && appLauncherCache != null) return appLauncherCache!!
        if (withHidden && appAllCache != null) return appAllCache!!
        val out = ArrayList<Array<String>>()
        val seen = HashSet<String>()
        try {
            val pm = packageManager
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            for (ri in pm.queryIntentActivities(i, 0)) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == packageName || seen.contains(pkg)) continue
                seen.add(pkg)
                val label = try {
                    ri.loadLabel(pm)?.toString() ?: pkg
                } catch (_: Throwable) {
                    pkg
                }
                out.add(arrayOf(label, pkg))
            }
            if (withHidden) {
                for (ai in pm.getInstalledApplications(0)) {
                    val pkg = ai.packageName ?: continue
                    if (pkg == packageName || seen.contains(pkg)) continue
                    seen.add(pkg)
                    val label = try {
                        pm.getApplicationLabel(ai)?.toString() ?: pkg
                    } catch (_: Throwable) {
                        pkg
                    }
                    out.add(arrayOf(label, pkg))
                }
            }
            out.sortWith(Comparator { a, b ->
                val r = a[0].compareTo(b[0], ignoreCase = true)
                if (r != 0) r else a[1].compareTo(b[1], ignoreCase = true)
            })
        } catch (_: Throwable) {
        }
        if (withHidden) appAllCache = out else appLauncherCache = out
        return out
    }

    // ---------------- 动作应用（跨页回填） ----------------

    fun applyAction(edit: KeyEditScreen, gesture: Int, action: String) {
        when (gesture) {
            1 -> edit.draft.single = action
            2 -> edit.draft.dbl = action
            else -> edit.draft.lng = action
        }
        popTo(edit)
    }

    fun tailLog(lines: Int): String {
        val f = File(filesDir, "dpadavc.log")
        if (!f.exists() || f.length() == 0L) return "（暂无日志）"
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val len = raf.length()
                val start = Math.max(0L, len - 8192)
                raf.seek(start)
                val buf = ByteArray((len - start).toInt())
                raf.readFully(buf)
                val all = String(buf, Charsets.UTF_8).split("\n")
                val from = Math.max(0, all.size - lines)
                StringBuilder().apply {
                    for (i in from until all.size) append(all[i]).append('\n')
                }.toString()
            }
        } catch (t: Throwable) {
            "读取失败: $t"
        }
    }

    /** UI 侧写同一份日志文件（带 [ui] 标记），服务未连接时也能留痕 */
    fun uiLog(msg: String) {
        try {
            val f = File(filesDir, "dpadavc.log")
            val ts = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            FileWriter(f, true).use { it.write("$ts [ui] $msg\n") }
        } catch (_: Throwable) {
        }
    }

    // ---------------- 日志导出 ----------------

    private val reqExportLog = 0x5E03
    private val fallbackLogFile = "dpadavc-log.txt"

    /** 完整排障报告：环境头 + 全量运行日志 + 当前配置（便于复现） */
    fun buildLogReport(): String {
        val sb = StringBuilder()
        sb.append("==== 按键助手 日志导出 ====\n")
        sb.append("version: v").append(App.versionName(this))
            .append(" (").append(App.versionCode(this)).append(")\n")
        sb.append("device: ").append(android.os.Build.MANUFACTURER).append(" ")
            .append(android.os.Build.MODEL).append(" / Android ")
            .append(android.os.Build.VERSION.RELEASE).append("\n")
        sb.append("time: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())).append("\n")
        sb.append("config: enabled=").append(cfg.enabled)
            .append(" keys=").append(cfg.rules.size).append("\n")
        sb.append("\n---- 运行日志 ----\n")
        val f = File(filesDir, "dpadavc.log")
        if (f.exists() && f.length() > 0L) {
            try {
                sb.append(f.readText())
            } catch (t: Throwable) {
                sb.append("（读取失败 $t）\n")
            }
        } else {
            sb.append("（暂无日志）\n")
        }
        sb.append("\n---- 当前配置 ----\n")
        try {
            sb.append(KeyConfig.exportJson(this, cfg))
        } catch (t: Throwable) {
            sb.append("（序列化失败 $t）")
        }
        return sb.toString()
    }

    fun exportLog() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(
                Intent.EXTRA_TITLE,
                "dpadavc-log-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".txt"
            )
        }
        val handled = try {
            i.resolveActivity(packageManager) != null
        } catch (_: Throwable) {
            false
        }
        if (handled) {
            try {
                startActivityForResult(i, reqExportLog)
                return
            } catch (t: Throwable) {
                uiLog("log export SAF open failed: $t")
            }
        }
        exportLogToDownload()
    }

    private fun exportLogToDownload() {
        try {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            File(dir, fallbackLogFile).writeText(buildLogReport(), Charsets.UTF_8)
            uiLog("log exported to Download/$fallbackLogFile")
            DpadAvcService.toast("已导出到 Download/$fallbackLogFile")
        } catch (t: Throwable) {
            uiLog("log export failed: $t")
            DpadAvcService.toast("导出失败：$t")
        }
    }

    // ---------------- 根视图 ----------------

    @Composable
    fun Root() {
        val pal = remember(dark.value) { Pal(dark.value) }
        // ★ v3.2.0：包一层 MiuixTheme，miuix 组件（Switch/Slider 等）取到正确的日夜配色
        val scheme = if (pal.dark) {
            top.yukonga.miuix.kmp.theme.darkColorScheme()
        } else {
            top.yukonga.miuix.kmp.theme.lightColorScheme()
        }
        top.yukonga.miuix.kmp.theme.MiuixTheme(colors = scheme) {
            CompositionLocalProvider(LocalPal provides pal) {
            // 状态栏 / 导航栏跟主题走（对应 paintChrome）
            DisposableEffect(pal.dark) {
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.bg.toInt()))
                window.statusBarColor = pal.bg.toInt()
                window.navigationBarColor = pal.bg.toInt()
                val ctl = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                ctl.isAppearanceLightStatusBars = !pal.dark
                ctl.isAppearanceLightNavigationBars = !pal.dark
                onDispose { }
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .background(pal.bg.c())
            ) {
                Header()
                val top = stack.lastOrNull()
                AnimatedContent(
                    targetState = top,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        val fwd = navDir.intValue >= 0
                        (
                            slideInHorizontally(
                                tween(210, easing = CubicBezierEasing(0f, 0f, 0.2f, 1f))
                            ) { w -> if (fwd) (w * 0.20f).toInt() else -(w * 0.14f).toInt() } +
                                fadeIn(tween(210), initialAlpha = 0.35f)
                        ) togetherWith (
                            slideOutHorizontally(
                                tween(150, easing = CubicBezierEasing(0.4f, 0f, 1f, 1f))
                            ) { w -> (w * 0.22f).toInt() } +
                                fadeOut(tween(150), targetAlpha = 0.25f)
                        )
                    },
                    label = "page"
                ) { t ->
                    if (t != null) ScreenHost(t)
                }
            }
            DialogHost()
        }
        }
    }

    @Composable
    fun Header() {
        val pal = LocalPal.current
        val top = stack.lastOrNull()
        val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        Row(
            Modifier
                .fillMaxWidth()
                .background(pal.bg.c())
                .padding(start = 6.dp, end = 16.dp, top = statusBar + 8.dp, bottom = 4.dp)
                // 内容行固定最小 44dp（加在 padding 之后，约束内容本身）：
                // 首页没有返回按钮时也和二级页等高，切换页面版本号不跳动
                .heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (stack.size > 1) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { pop() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("←", fontSize = 20.sp, color = pal.text.c())
                }
            }
            Text(
                top?.title ?: "按键助手",
                modifier = Modifier
                    .padding(start = if (stack.size > 1) 4.dp else 26.dp)
                    .weight(1f),
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = pal.text.c()
            )
            Text("v" + App.versionName(this@MainActivity), fontSize = 12.sp, color = pal.sub.c())
            // 外观切换入口：右上角图标，点击在 跟随系统→浅色→深色 间循环
            // 读 tick 保证任何主题变更后图标即时刷新（即使 dark 值不变）
            Box(
                Modifier
                    .padding(start = 2.dp)
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { cycleTheme() },
                contentAlignment = Alignment.Center
            ) {
                Text(themeGlyph(tick.intValue), fontSize = 17.sp, color = pal.text.c())
            }
        }
    }

    /** 右上角外观图标：跟随系统 ◐ / 浅色 ☀ / 深色 ☾ */
    private fun themeGlyph(t: Int): String = when (App.themeMode(this)) {
        App.THEME_LIGHT -> "☀"
        App.THEME_DARK -> "☾"
        else -> "◐"
    }

    /** 循环切换外观模式并同步配色 */
    fun cycleTheme() {
        val next = (App.themeMode(this) + 1) % 3
        App.setThemeMode(this, next)
        dark.value = App.darkNow(this)
        tick.intValue++
        val tip = when (next) {
            App.THEME_LIGHT -> "外观：浅色（不受车机日夜间影响）"
            App.THEME_DARK -> "外观：深色（不受车机日夜间影响）"
            else -> "外观：跟随系统（当前判为" + (if (App.darkNow(this)) "夜间" else "日间") + "）"
        }
        DpadAvcService.toast(tip)
    }

    /** 单个页面宿主：滚动位置记忆 + 学习/测试模式的进出设置 */
    @Composable
    fun ScreenHost(s: Screen) {
        BackHandler { pop() }
        // 学习/测试模式跟页面进出走。注意 onDispose 必须只清自己页面的标志：
        // AnimatedContent 转场里旧页面的 dispose 晚于新页面的 effect，无条件
        // 重置会把新页面刚设好的 learnMode/testMode 清掉（按键监听失效的根因）。
        DisposableEffect(s) {
            if (s is LearnScreen) {
                KeyBus.learnMode = true
                inLearn.value = true
                learnForMid = s.forMid
                DpadAvcService.resetKeys()
            } else if (s is TestScreen) {
                KeyBus.testMode = true
                inTest.value = true
                DpadAvcService.resetKeys()
            }
            onDispose {
                if (s is LearnScreen) {
                    KeyBus.learnMode = false
                    inLearn.value = false
                } else if (s is TestScreen) {
                    KeyBus.testMode = false
                    inTest.value = false
                }
            }
        }
        val sc = remember(s) { ScrollState(s.scrollY) }
        DisposableEffect(s) {
            onDispose { s.scrollY = sc.value }
        }
        val navPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        if (s.scrollPage) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(sc)
                    .imePadding()
                    .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 24.dp + navPad)
            ) {
                ScreenBody(s)
            }
        } else {
            // 自带长列表的页面（选应用）：不能套 verticalScroll —— 外层无限高约束会让
            // LazyColumn 的 weight 失效，键盘一弹列表就被顶到屏幕外/压成一条缝。
            Column(
                Modifier
                    .fillMaxSize()
                    .imePadding()
                    .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp + navPad)
            ) {
                ScreenBody(s)
            }
        }
    }

    @Composable
    fun ScreenBody(s: Screen) {
        when (s) {
            is HomeScreen -> HomeScreenUi(s)
            is SettingsScreen -> SettingsScreenUi(s)
            is BackupScreen -> BackupScreenUi(s)
            is AddKeyScreen -> AddKeyScreenUi(s)
            is LearnScreen -> LearnScreenUi(s)
            is TestScreen -> TestScreenUi(s)
            is LogScreen -> LogScreenUi(s)
            is SdkScreen -> SdkScreenUi(s)
            is CarTestScreen -> CarTestUi(s)
            is KeyTriggerScreen -> KeyTriggerUi(s)
            is FeatureListScreen -> FeatureListScreenUi(s)
            is ProbeScreen -> ProbeScreenUi(s)
            is TapPickScreen -> TapPickScreenUi(s)
            is KeyEditScreen -> KeyEditScreenUi(s)
            is ActionPickerScreen -> ActionPickerUi(s)
            is ViewPickerScreen -> ViewPickerUi(s)
            is GlobalPickerScreen -> GlobalPickerUi(s)
            is PkgPickerScreen -> PkgPickerUi(s)
            is InputScreen -> InputScreenUi(s)
            is CmdBuildScreen -> CmdBuildScreenUi(s)
            is PairScreen -> PairScreenUi(s)
            is CmdListScreen -> CmdListScreenUi(s)
            is CmdSetListScreen -> CmdSetListScreenUi(s)
        }
    }
}

/** 弹窗描述：标题 + 底部按钮文字 + 内容 */
class SheetSpec(
    val title: String,
    val cancel: String,
    /**
     * true：内容放在 verticalScroll 里（普通文字/表单弹窗）。
     * false：内容自带滚动（列表型，如选应用弹窗的 LazyColumn）——
     * 嵌套同轴滚动会把子项约束变成无限，LazyColumn/weight 会失效。
     */
    val scroll: Boolean = true,
    val content: @Composable ColumnScope.() -> Unit
)

// ---------------- 页面定义（对应旧版 Page 内部类） ----------------

open class Screen {
    open val title: String = "按键助手"
    /**
     * true=宿主给整页套 verticalScroll（普通表单页）。
     * 页面自己有 LazyColumn / 需要占满剩余高度时置 false，否则列表高度约束会失效，
     * 软键盘弹出后列表被压成一条缝。
     */
    open val scrollPage: Boolean = true
    var scrollY: Int = 0
}

class HomeScreen : Screen()

class SettingsScreen : Screen() {
    override val title = "设置"
}

class BackupScreen : Screen() {
    override val title = "配置备份"
}

class AddKeyScreen : Screen() {
    override val title = "添加按键"
}

class LearnScreen(val forMid: Boolean) : Screen() {
    override val title = if (forMid) "学习中间键" else "学习按键"
}

class TestScreen : Screen() {
    override val title = "按键测试"
}

class LogScreen : Screen() {
    override val title = "运行日志"
}

class SdkScreen : Screen() {
    override val title = "车控能力探测"
}

class CarTestScreen : Screen() {
    override val title = "通道验证"
}

class KeyTriggerScreen : Screen() {
    override val title = "按键注入"
}

class FeatureListScreen : Screen() {
    override val title = "车控功能清单"
}

/** 车机探针：App 内版的 tools/car_probe.sh */
class ProbeScreen : Screen() {
    override val title = "车机探针"
}

/** 触摸取点：点屏幕选坐标，也可以分别填 X / Y */
class TapPickScreen(val list: CmdListScreen) : Screen() {
    override val title = "点击坐标"
    var x by mutableStateOf(1080 / 2)
    var y by mutableStateOf(1920 / 2)
}

class KeyEditScreen(val code: Int) : Screen() {
    override val title = "按键 $code"
    /**
     * 编辑草稿**不写进 cfg**：ensure() 会顺手把规则塞进 map，
     * 结果就是「进了编辑页没保存也留下一条空映射」。只有点「保存」才落盘。
     */
    val draft: KeyConfig.Rule = run {
        val exist = MainActivity.instance?.cfg?.rule(code)
        if (exist != null) exist.copy()
        else KeyConfig.Rule(code).also { it.name = Keys.nameOf(code) }
    }
}

class ActionPickerScreen(val edit: KeyEditScreen, val gesture: Int) : Screen() {
    override val title =
        if (gesture == 1) "单击动作" else (if (gesture == 2) "双击动作" else "长按动作")
}

class ViewPickerScreen(val edit: KeyEditScreen, val gesture: Int) : Screen() {
    override val title = "选择视角"
}

class GlobalPickerScreen(val edit: KeyEditScreen, val gesture: Int) : Screen() {
    override val title = "全局动作"
}

/** 生效应用多选页：从已安装应用里挑「指定应用生效」的名单 */
class PkgPickerScreen(val edit: KeyEditScreen) : Screen() {
    override val title = "生效应用"
    override val scrollPage = false
    val sel = mutableStateListOf<String>()

    init {
        sel.addAll(edit.draft.pkgs)
    }
}

class InputScreen(
    val edit: KeyEditScreen,
    val gesture: Int,
    override val title: String,
    val prefix: String,
    val hint: String,
    val pickPkg: Boolean
) : Screen() {
    var text by mutableStateOf("")
}

/** 指令构建页：子类决定保存到哪里 */
abstract class CmdBuildScreen(pageTitle: String) : Screen(), CmdSink {
    override val title: String = pageTitle
    var draft by mutableStateOf("")
    var manualOpen by mutableStateOf(false)

    open fun allowEmpty(): Boolean = false
    open fun precheck(): Boolean = true
    abstract fun onSave(act: MainActivity, cmd: String)

    /** 追加一条（对应 Java append）：自动补分隔 */
    override fun insert(cmd: String) {
        if (cmd.isEmpty()) return
        val cur = draft
        draft = if (cur.isNotEmpty() && !cur.endsWith("\n") && !cur.endsWith("▶") &&
            !cur.endsWith("@")
        ) "$cur\n$cmd" else cur + cmd
    }

    fun steps(): List<String> {
        val out = ArrayList<String>()
        for (part in draft.trim().replace("▶", "\n").split("\n")) {
            val t = part.trim()
            if (t.isNotEmpty()) out.add(t)
        }
        return out
    }

    fun setSteps(list: List<String>) {
        draft = list.joinToString("\n")
    }
}

class KeyCmdScreen(val edit: KeyEditScreen, val gesture: Int, value: String) :
    CmdBuildScreen(if (gesture == 1) "单击指令" else (if (gesture == 2) "双击指令" else "长按指令")) {
    init {
        draft = value
    }

    override fun allowEmpty(): Boolean = true // 清空 = 取消这个手势的指令

    override fun onSave(act: MainActivity, cmd: String) {
        act.applyAction(edit, gesture, if (cmd.isEmpty()) "" else "cmd:$cmd")
    }
}

class SubCmdScreen(pageTitle: String, value: String, val out: CmdSink) :
    CmdBuildScreen(pageTitle) {
    init {
        draft = value
    }

    override fun onSave(act: MainActivity, cmd: String) {
        out.insert(cmd)
        act.pop()
    }
}

/** 双指令切换：A ⇄ B 轮流 */
class PairScreen(val owner: CmdBuildScreen) : Screen() {
    override val title = "双指令切换"
    var a by mutableStateOf("")
    var b by mutableStateOf("")

    init {
        val cur = owner.draft.trim()
        val i = cur.indexOf('@')
        if (i > 0 && i < cur.length - 1) {
            a = cur.substring(0, i).trim()
            b = cur.substring(i + 1).trim()
        }
    }
}

class CmdListScreen(
    val sink: CmdSink?,
    val edit: KeyEditScreen?,
    val gesture: Int
) : Screen() {
    override val title = if (sink == null && edit == null) "指令速查" else "选择指令"
    var groupIdx by mutableStateOf(0)

    fun readOnly() = sink == null && edit == null
}

class CmdSetListScreen(val sink: CmdSink?) : Screen() {
    override val title = if (sink == null) "指令集" else "引用指令集"
}

class SetCmdScreen(val orig: CmdBook.Set?) :
    CmdBuildScreen(if (orig == null) "新建指令集" else "编辑指令集") {
    var nameDraft by mutableStateOf(orig?.name ?: "")

    init {
        // 编辑已有指令集时必须把内容读回草稿，否则页面是空的（之前就是漏了这句）
        draft = orig?.body ?: ""
    }

    override fun precheck(): Boolean {
        if (nameDraft.trim().isEmpty()) {
            DpadAvcService.toast("先给指令集起个名字")
            return false
        }
        return true
    }

    override fun onSave(act: MainActivity, cmd: String) {
        val n = nameDraft.trim()
        val all = CmdBook.load(act).toMutableList()
        val oldName = orig?.name
        var replaced = false
        for (i in all.indices) {
            val old = all[i].name
            // 先按「新名字」命中，再按「原名」命中：改名时替换到原位置，不新增、不移到末尾
            if (old == n || (oldName != null && old == oldName)) {
                all[i] = CmdBook.Set(n, cmd)
                replaced = true
                break
            }
        }
        if (!replaced) all.add(CmdBook.Set(n, cmd))
        // 改名后把所有引用一起换掉：按键动作串里的「指令集:旧名」，以及其它指令集正文里的引用。
        // 不换的话，改个名字就会让所有引用指向一个不存在的指令集。
        if (oldName != null && oldName != n) {
            val from = "指令集:" + oldName
            val to = "指令集:" + n
            var touched = 0
            for (s in all) {
                val b = s.body ?: ""
                if (b.contains(from)) {
                    s.body = b.replace(from, to)
                    touched++
                }
            }
            val cfgNow = KeyConfig.load(act)
            for (r in cfgNow.rules.values) {
                r.single = swapRef(r.single, from, to) ?: r.single
                r.dbl = swapRef(r.dbl, from, to) ?: r.dbl
                r.lng = swapRef(r.lng, from, to) ?: r.lng
            }
            KeyConfig.save(act, cfgNow)
            if (touched > 0) DpadAvcService.toast("已同步更新 " + touched + " 个指令集里的引用")
        }
        CmdBook.save(act, all)
        act.tick.intValue++   // 列表要立刻刷新（否则改名后还显示旧名字）
        DpadAvcService.toast("已保存「$n」")
        act.pop()
    }

    /** 引用替换：没命中返回 null，命中返回新串 */
    private fun swapRef(s: String?, from: String, to: String): String? {
        if (s == null || !s.contains(from)) return null
        return s.replace(from, to)
    }
}

fun interface CmdSink {
    fun insert(cmd: String)
    /** 构建页实现追加语义，其余默认就是 insert */
    fun append(cmd: String) = insert(cmd)
}
