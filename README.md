# bydCustomKeys（方向盘按键助手）

BYD 车机的方向盘 / 中控物理按键自定义模块：Magisk 模块内置一个系统级无障碍 App，接管按键并按用户配置执行动作。

## 功能

- **按键自定义**：单击 / 双击 / 长按三个手势分别绑定动作（启动应用、媒体控制、车控、指令等），中间键可学习重绑任意键值。
- **内置增强**（均有独立开关）：
  - 360 影像界面：方向键切换前后左右视角（仅影像界面生效）；
  - 方向盘中间键：静音改为播放 / 暂停（293/113/164 互为别名，单击不判断双击、按下即执行）；
  - 空调界面：方向键调温度 / 风量（上/下 = 主驾温度 ±1℃，左/右 = 风量 ±1 档；空调 app 按包名 + 窗口标题识别）。
- **空调模式**：不进空调界面也能全局调温度 / 风量；可选执行后用小迪 TTS 播报结果（温度、风量、内外循环、驾驶模式等）。
- **指令引擎**：全程选择式配置（选分类 → 选参数，无需手敲语法），支持多指令串联（`▶`）、双指令切换（`@`）、延迟、命名指令集。
- **配置备份**：.json 导出 / 导入（文件头带格式版本）。
- **外观**：浅色 / 深色 / 跟随系统，UI 基于 [miuix](https://github.com/miuix-kotlin-multiplatform/miuix) 0.8.8（Jetpack Compose，HyperOS 风格）。

## 依赖

车机需具备 `com.byd.avc`（BYD 车控服务）。车控能力经 BYD 开放平台 SDK 与车机私有 feature 通道调用。

## 仓库结构

```
├── app/                  # Android 工程（Kotlin/Compose UI + Java 服务层混编）
├── module/               # Magisk 模块打包目录
│   ├── module.prop
│   ├── customize.sh / service.sh / uninstall.sh / post-fs-data.sh
│   ├── META-INF/         # Magisk 刷入脚本
│   └── system/priv-app/bydCustomKeys/bydCustomKeys.apk   # 打包前放入构建好的 APK（重命名）
└── README.md
```

## 构建

Windows 环境（JDK 21，如 `jbr-21.0.11`）：

```bash
JAVA_HOME="C:/Users/23123/.jdks/jbr-21.0.11" ./gradlew.bat :app:assembleDebug
```

产物：`app/build/outputs/apk/debug/DpadAvc.apk`

签名：`keystore.properties` 指向本地密钥库（不入库），debug/release 统一签名，可覆盖安装。

## 打包 Magisk 模块

**不要用右键「压缩到 zip」**：Windows 压缩工具 / git autocrlf 会把 `.sh`、`update-binary`
写成 CRLF，Magisk 用 sh 执行时会因为行尾 `\r` 直接失败，表现就是「刷入异常」或「刷完开机不自启」。

用仓库自带脚本（强制 LF 并自检）：

```bash
python tools/pack_module.py
```

产物：`../dpadavc-按键助手-vX.Y.Z.zip`（默认落在仓库上一级目录）。

脚本做的事：
1. 检查 `module/system/priv-app/bydCustomKeys/bydCustomKeys.apk` 存在；
2. 遍历 `module/`，文本文件统一转 LF，脚本给 0755、其余 0644；
3. 打 zip 后再读一遍校验：必需文件齐全、文本无 `\r`、`updater-script` 内容为 `#MAGISK`。

手工流程（等价）：构建 `DpadAvc.apk` → 重命名为 `bydCustomKeys.apk` 放进 `module/system/priv-app/bydCustomKeys/` → 用上面的脚本打包。

`.gitattributes` 已把 `*.sh` / `*.prop` / `META-INF/**` 固定为 `eol=lf`，避免换行被改回去。

安装后配置入口：应用抽屉「方向盘按键助手」，或无障碍设置里的齿轮。

## 注意

- 升级包名变更（如从 `com.xiaojw.dpadavc` 迁到 `com.xiaojw.bydCustomKeys`）后，旧配置目录会成孤儿，新包首启为全新配置，需用配置导入恢复。
- 模块 id 已改为 `bydcustomkeys`，与当前工程命名对应；旧 id `dpadavc` 用户需手动重刷新包（Magisk 会视为新模块）。
