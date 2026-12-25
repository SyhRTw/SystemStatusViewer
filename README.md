# SystemInspector

一个只读的 Android 系统信息查看器，使用 Kotlin 和 Android 公共 API 编写，界面为 Material 3。

## 能查看什么

- **设备信息**：设备名称（优先 `Settings.Global.DEVICE_NAME`，回退到 `Build.MODEL`）、品牌、型号、设备代号、产品名、SoC、主板、ABI、设备形态。
- **系统版本**：Android 版本与 API、增量版本、安全补丁、构建号、构建时间、基带、Bootloader、内核、构建指纹。
- **厂商 UI 版本**：HyperOS / MIUI、ColorOS / realme UI / OxygenOS、OriginOS / vivo 系统 UI、HarmonyOS / EMUI、MagicOS、Flyme、One UI，并显示读取到的 `ro.*` 属性来源。
- **屏幕**：分辨率、物理尺寸、DPI、刷新率与支持模式、方向、广色域、HDR 类型（Dolby Vision / HDR10 / HLG / HDR10+）、HDR 亮度声明值及当前 HDR 模式。
- **系统开关**：飞行模式、Wi-Fi、蓝牙、移动数据（系统设置）、NFC、定位、自动旋转、自动亮度、亮度、省电模式、勿扰模式、铃声模式、媒体音量、自动日期与时间、自动时区、自动同步、深色模式、开发者选项、USB 调试、锁屏安全。
- **网络 / 电池 / 运行环境**：当前网络、计费网络、VPN、电量、充电状态、电池温度与健康、语言、时区、开机时长、模拟器特征检测。

点右上角刷新按钮可重新读取；工具栏副标题会显示最近一次读取时间。

## 边界与限制

- **屏幕厂商没有公共 API**。应用会额外尝试读取名称带 `panel`/`lcd` 的可读系统属性；找不到时显示“不提供”，不会猜测厂商名。
- Wi-Fi 热点开关、按 SIM 的移动数据状态、Wi-Fi SSID 等对普通第三方应用不开放，因此没有列在界面里。
- 厂商 UI 版本依赖自家的 `ro.*` 属性，不同机型、系统版本可能缺失。
- Android 12 及以上读取蓝牙开关需要“附近设备”权限，首次打开会请求一次；拒绝后该项显示为未知。
- 系统属性通过 `getprop` 尽力读取，只对应用可见的属性有效。
- 移动数据开关读取的是系统设置键 `mobile_data`，多 SIM 或部分厂商系统可能不准确。

## 构建

环境要求：

- JDK 17
- Android SDK Platform 35、Build Tools 35.0.0
- Gradle 8.9（由 AGP 8.7.3 要求）
- 最低支持 Android 8.0（minSdk 26），目标 Android 15（targetSdk 35）

工程包含 Gradle 8.9 wrapper。命令行：

```bash
./gradlew assembleDebug
```

编译产物位于 `app/build/outputs/apk/debug/app-debug.apk`。也可以直接用 Android Studio 打开工程根目录同步构建。

> Linux ARM64 主机提示：AGP 从 Maven 获取的 Linux 版 `aapt2` 只有 x86_64 版本。如果在 ARM64 手机上本地构建，需要自行提供 aarch64 版 `aapt2`，并在用户级 `~/.gradle/gradle.properties` 中写入
> `android.aapt2FromMavenOverride=/path/to/aapt2`。GitHub Actions 使用 x86_64 runner，不需要这一步。

## GitHub Actions

`.github/workflows/build.yml` 会在 push、提交 pull request 或手动触发时：

1. 安装 JDK 17 与 Android SDK 35；
2. 运行 `assembleDebug`；
3. 把 APK 上传为 artifact `SystemInspector-debug`。

## 目录

```
SystemInspector/
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── java/com/yourname/systeminspector/
│   │   ├── MainActivity.kt            # 界面、线程调度、权限请求
│   │   ├── DisplayInfoProvider.kt     # 屏幕 / HDR / 刷新率
│   │   ├── SystemInfoProvider.kt      # 设备、版本、开关、网络、电池
│   │   ├── SystemPropertiesReader.kt  # getprop 属性读取
│   │   └── InfoModels.kt              # 信息行与分区模型
│   └── res/                           # 布局、菜单、颜色、主题、图标
├── app/build.gradle.kts
├── build.gradle.kts
├── settings.gradle.kts
├── gradle/wrapper/                    # Gradle 8.9 wrapper
├── gradlew
└── .github/workflows/build.yml
```

## 扩展入口

- 加开关：在 `SystemInfoProvider.switchSection()` 中调用 `row("名称") { ... }`，返回 `值 to InfoTone`。
- 加屏幕字段：在 `DisplayInfoProvider.collect()` 中添加 `InfoRow`。
- 加厂商 UI 识别：在 `SystemInfoProvider.detectUi()` 中追加属性到厂商的映射。
- 修改包名：同步修改 `app/build.gradle.kts` 的 `namespace` / `applicationId` 以及 `java` 目录与 Kotlin package 声明。

## 隐私

工程没有申请 `INTERNET` 权限；所有读取都在本机完成，不包含上传逻辑。
