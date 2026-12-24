# 生活计时器

在健身及考试时苦于手机自带的定时器不能分段计时和提醒，特做了这个小程序

原生 Kotlin + Jetpack Compose，Android 8.0（API 26）以上。无需账号或网络，应用不申请联网、麦克风或整库读取权限。

## 备注

[下载生活计时器 2.4.1 APK](https://github.com/zhouyizhou/AndroidTimer/releases/download/v2.4.1/AndroidTimer-2.4.1-debug.apk)

这是私有仓库，请先登录有访问权限的 GitHub 账号。使用同一签名的旧版本可直接覆盖安装，保留方案、历史和设置。

## PC 上运行

1. 安装支持 AGP 8.7.3 的 Android Studio（Ladybug 或更新版）。SDK Manager 中安装 Android SDK Platform 35、Build-Tools 34.0.0、Platform-Tools 和 Android Emulator。
2. 在 Android Studio 选择 Open，打开包含 settings.gradle.kts 的目录。Gradle JDK 选择 17 或 21，使用随项目提供的 Gradle 8.9 Wrapper，等待同步。首次下载需要访问 Google Maven、Maven Central 和 Gradle 分发站点。
3. 在 Device Manager 创建 Pixel 虚拟设备，选择 API 35 x86_64 镜像（ARM 主机用对应镜像），启动后选择 app 并点击 Run。Windows 需启用硬件虚拟化和 Windows Hypervisor Platform。
4. 也可连接已授权 USB 调试的手机。在 PowerShell 中将 ANDROID_HOME 设置为 SDK 所在目录后执行以下命令。已有 Android Studio 生成的 local.properties 时，Gradle 也能从中读取 SDK 位置。

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
& "$env:ANDROID_HOME\build-tools\34.0.0\apksigner.bat" verify --verbose app\build\outputs\apk\debug\app-debug.apk
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
```

macOS / Linux 用 bash gradlew testDebugUnitTest assembleDebug。JUnit 报告在 app/build/reports/tests/testDebugUnitTest/index.html。GitHub Actions 工作流成功时将提供 AndroidTimer-debug 压缩包。debug APK 用于测试，分发正式版需自行配置签名。

## 2.4 首页与分段计时

选择正计时或倒计时，点首页数字修改首段时长。时、分、秒直接输入，清空只改草稿，关闭放弃修改。点分段可按段号切换，编辑时长、等待与提醒，最多 20 段。等待默认零，末段不等待。多段须逐段填写非零时长，末段结束时停止。运行显示 HH:mm:ss.SSS，等待显示剩余时间。暂停、继续、停止和取消同样适用于等待，历史总用时含等待、不含暂停。

缩短段长时，超过段长的提醒会调整到最大值。不足一分钟不提供每分提醒，不足一小时不提供每小时提醒，旧方案中不适用的周期改为一次。等待达到 3、5 或 10 秒时，可选择相应的末尾秒数，使用内置滴声或普通话读秒。默认关闭，遵循声音总开关和闹钟音量。正常完成时可另存本次方案，保存记录后历史显示关联名称。

每段可关闭提醒、响一次或每秒、每分、每小时重复。倒计时设置剩余时间，正计时设置已用时间。默认在目标时间响一次。例如 30 秒倒计时设置剩余 10 秒、每秒，首次在已过 20 秒时触发，直至归零。没有额外的结束铃，同一时间只触发一次。不限时正计时可指定首次提醒时间。后台可能受系统闹钟配额、休眠和通知限频影响，错过的重复提醒不逐条补播。

首页点「清空计时」可重置未保存设置，保留计时方向、已保存方案、历史和音频。点方案，输入名称后保存。列表可直接开始、载入、编辑、删除。编辑时可以改名及修改分段，点保存修改后更新原方案，取消不写入。历史保留执行时名称。声音和历史可从首页或运行中打开。方案与历史独立，重启后保留，旧版本无需清除数据。使用同一签名 APK 覆盖安装。

## 操作与数据

- 单段正计时从零开始。时、分、秒都为零时不限时，填写目标后到时只提醒一次并继续。倒计时必须大于零，归零后结束。小时 0–99，分秒 0–59。
- 暂停后可继续或停止。停止保留结果，取消直接丢弃。手动停止后点保存记录。正常完成自动回首页，可选择另存方案；点保存记录可保留本次用时，忽略或开始新计时会放弃未保存记录。列表显示日期、模式、实际用时及可选目标，最多 20 条，满后须先删除一条。
- 默认设置位于 app/src/main/assets/defaults.json。设置、记录、计时状态写入应用私有 files/timer.json，通过 AtomicFile 替换，无数据库。计时以 elapsedRealtime 为基准，包含休眠时间，界面刷新不参与累计。重启手机会清除运行中的计时，强制停止或系统撤销精确闹钟权限可能取消后台提醒，重新打开应用可重新调度。
- 开启提醒后，在 Android 13 及以上允许通知，在 Android 12 及以上按提示授予闹钟和提醒权限。拒绝通知时仍可计时，缺少精确闹钟权限时使用非精确调度，系统省电策略可能延后通知。
- 提示音默认跟随系统通知音。选择本机音频通过系统文件选择器保留读取授权，原文件需保持可访问。切换音频时使用独立通知渠道。系统静音、勿扰、音量或渠道设置可能影响声音。

## 复测清单

1. 正计时目标 5 秒，运行 2 秒后暂停并切后台，等待 5 秒再继续，核对暂停时间未计入、目标仅提醒一次且继续走时。
2. 设 10 秒倒计时，按 Home，等待通知后点击返回，检查首页确认框、保存记录及再次开始。重新打开应用核对记录和设置，删除后再次重开。
3. 关闭提醒，重复倒计时，检查无通知。开启后分别测试默认音和本机音频，重启应用确认仍可读取。撤销通知、精确闹钟权限后检查提示并重新授权。
4. 验证取消不保存，保存满 20 条不覆盖旧记录，删除后可继续保存。

## 等待倒数音频来源

滴声 · Kenney, Digital Audio, tone_1.ogg
https://kenney.nl/assets/digital-audio
镜像 https://github.com/Boyquotes/kenney-digital-audio-for-godot/tree/185a77e7c675341ad8d0805b3bbe4f20427c2481
CC0 1.0 https://creativecommons.org/publicdomain/zero/1.0/
截取单次提示音，转换为 PCM WAV。

普通话 · Wei Gao, Vion Nicolas
The Shtooka Project · Wikimedia Commons
CC BY 2.0 France https://creativecommons.org/licenses/by/2.0/fr/
逐条裁剪静音、调整电平和边缘淡入淡出，转换为 24 kHz 单声道 PCM WAV。九使用同音字“久”的发音。
1 https://commons.wikimedia.org/wiki/File:Zh-yī.ogg
2 https://commons.wikimedia.org/wiki/File:Zh-èr.ogg
3 https://commons.wikimedia.org/wiki/File:Zh-sān.ogg
4 https://commons.wikimedia.org/wiki/File:Zh-sì.ogg
5 https://commons.wikimedia.org/wiki/File:Zh-wǔ.ogg
6 https://commons.wikimedia.org/wiki/File:Zh-liù.ogg
7 https://commons.wikimedia.org/wiki/File:Zh-qī.ogg
8 https://commons.wikimedia.org/wiki/File:Zh-bā.ogg
9 https://commons.wikimedia.org/wiki/File:Zh-jiǔ.ogg
10 https://commons.wikimedia.org/wiki/File:Zh-shí.ogg
