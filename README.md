# 噪停记录

免费、离线的 Android 环境噪声记录工具。全部录制、回放和导出功能都可以直接使用。无需登录，没有会员、积分、广告或云端服务。

**[下载 Android 安装包 · v1.0.0](https://github.com/lizubian/ZaoTing/releases/download/v1.0.0/ZaoTing-1.0.0.apk)**　[查看所有版本](https://github.com/lizubian/ZaoTing/releases)　[文件校验值](https://github.com/lizubian/ZaoTing/releases/download/v1.0.0/SHA256SUMS.txt)

适用于 Android 10 及以上版本。用手机或平板打开上面的安装包链接，下载完成后打开 `ZaoTing-1.0.0.apk`。如果只想使用应用，下载这一个文件就够了。

本项目参考了[小米应用商店](https://app.mi.com/details?id=com.zaoliting.app)和[应用宝](https://sj.qq.com/appdetail/com.zaoliting.app)上的公开界面与功能介绍。它采用独立的应用名、图标、包名和音频处理实现，与原应用的开发者无隶属关系。

<p>
  <img src="docs/home.png" width="30%" alt="首页">
  <img src="docs/recording.png" width="30%" alt="录制工作台">
  <img src="docs/history.png" width="30%" alt="录制历史">
</p>

截图来自 Android 15 模拟器。彩色测试图是模拟摄像头的输出，测试环境没有接入外部麦克风。

## 开始使用

1. 打开首页，点 **进入全时段录制工作台**。首次使用时允许相机和麦克风访问。
2. 选择前置或后置摄像头和噪音类型。位置水印默认关闭，可以手动输入“客厅”等备注。预览会使用相机和麦克风，只有开始录制后才会保存文件。
3. 点 **开始录制**。允许通知后，可以从通知栏返回工作台或停止。后台录制依靠系统前台服务，来电、其他应用占用设备、系统省电限制、过热或强制停止都可能中断录制。建议在自己的手机上先录一小段，试一下锁屏和回放。
4. 点 **停止录制**。在工作台下方或 **我的 → 录制历史** 查看原片。单独打开历史无需相机和麦克风权限。
5. **查看** 加载视频，红线表示噪点片段的起点。**下载** 把整段复制到系统相册。**切片** 可勾选多个噪点、定位回放，或者输入本段内的起止日期和时间。导出目录为 `Movies/ZaoTing`。为保留画质和可解码的首帧，片段起点会前移到附近的关键帧。分享前请回看导出内容。

## 录音与噪点判断

- H.264 竖屏视频目标尺寸 720 × 1280，AAC 单声道音频为 48 kHz。画面写入设备时间、估算分贝、手动选择的类型和可选位置，超过设定阈值时标红。工作台预览会居中裁切，成片保留竖屏构图。
- **录制放大** 影响保存的声音。低频增强使用两级低通提取低频再混入原信号，全频增强使用线性增益，高增益时使用软限幅。默认增益 0 dB。需要尽量保留现场原声时请关闭增强。
- **判断线放大** 单独作用于分贝估算、图表、噪点判断和水印。使用参考仪器校准时，先把这两项增益设成 0。用同一位置、相同稳定声源下的参考值减去手机读数，把差值填入 **校准偏移**。
- 应用根据麦克风采样计算近似 A 计权电平，默认将数字满量程参考设为 100 dB。不同手机的麦克风、自动增益及降噪会改变读数。数值仅供环境对比，无法代替经过校准的声级计。水印使用设备时钟，不提供可信时间戳或防篡改认证。
- 默认 06:00–22:00 按 55 dB 标记，其他时段按 45 dB 标记。这是可修改的应用参数。默认要求连续 10 毫秒达到阈值，可调整到 1–30 毫秒。每个触发点保留前后各约 2 秒，相邻区间会自动合并。

## 存储与隐私

应用不申请网络、定位或读取共享相册的权限。原始视频与噪点索引保存在应用私有目录中。卸载或清除应用数据会删除私有记录，请提前导出要保留的内容。相册中的副本由你管理。

长录制约每 10 分钟在关键帧处分段，历史列表按段展示。异常退出可能使尚未封装的当前段不可用。按目标码率连续录制每小时约占 1.2 GB，实际大小取决于设备与画面。

**循环清理默认关闭。** 可在 **我的 → 我的设置** 开启。剩余空间不足 200 MiB 时，开启后会从最早的完整段开始删除未检出噪点的记录，直至恢复空间。未开启或没有可清理记录时停止录制。未检出噪点的录制也可能包含你需要的内容，使用前请评估并备份。

## 构建

工程使用 Java 17、Android Gradle Plugin 8.10.0、Gradle Wrapper 8.11.1、Android SDK 35。建议用 JDK 21。运行时只使用 Android 平台 API。

用 Android Studio 打开包含 `settings.gradle` 的根目录，把 Gradle JDK 设为 JDK 21，等待同步后运行 `app`。命令行构建需配置好 `JAVA_HOME` 和 `ANDROID_HOME`，或者通过本机 `local.properties` 指定 SDK。

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

macOS 或 Linux 上可以使用 `sh gradlew testDebugUnitTest lintDebug assembleDebug`。调试包位于 `app/build/outputs/apk/debug/app-debug.apk`，包名带 `.debug`，可以和发行版共存。

### 发行与签名

正式包名为 `org.zaoting.recorder`。可以使用 Android Studio 的签名 APK 向导，或在 Windows 上运行项目自带的脚本。仅在初次为自己的发行版生成签名时使用 `-CreateKey`。

```powershell
.\scripts\build-release.ps1 -CreateKey
```

以后使用同一 Windows 用户运行 `.\scripts\build-release.ps1` 即可。脚本会运行测试和 Lint，生成 `dist/ZaoTing-1.0.0.apk`。打包新版本时同步更新版本号、版本代码和输出文件名。

脚本将私钥存储在当前用户的 `.android\zaoting-release\zaoting.p12` 中，密码保存在同目录的 `password.dpapi`，由当前 Windows 用户的 DPAPI 保护。请在原账户下安全备份私钥与可恢复的密码。仅复制 DPAPI 文件到新账户通常无法恢复密码。不要把私钥和密码放入仓库、源码包或公开下载目录。覆盖更新需要沿用原签名。

## 源码与测试

- `CaptureService` 管理相机、麦克风、通知及前台录制生命周期。
- `Renderer` 用 OpenGL ES 把相机帧和实时文字合成为视频帧。`Movie` 负责双轨编码、封装与分段。
- `Signal` 实现音频处理、频谱、分贝估算和噪点聚合。`Store` 管理本地索引。`Exports` 向系统相册写入完整文件或时间片段。
- `MainActivity`、`Workspace`、`Review`、`Tuning` 和 `Ui` 提供界面与交互。
- 测试范围及已知限制见 [验证记录](docs/TESTING.md)。

## 许可证

本项目应用源码以 [GNU GPL 第 3 版](LICENSE)（GPL-3.0-only）发布。分发本项目的 APK 时，请同时提供对应版本的完整源码及许可证。Gradle Wrapper 沿用其自身的[许可](gradle/wrapper/GRADLE-LICENSE)和[声明](gradle/wrapper/GRADLE-NOTICE)。
