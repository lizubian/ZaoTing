# 噪停记录发布指南

[Android CI](https://github.com/lizubian/ZaoTing/actions/workflows/android.yml) 负责测试与构建。[正式发布](https://github.com/lizubian/ZaoTing/actions/workflows/publish.yml) 使用 main 上的校验程序。正式签名始终留在维护者自己的 Windows 设备上，两个工作流都不需要签名 Secrets。

## 普通开发

- 推送任意分支、提交 PR 或在 Actions 页面手动运行 Android CI，均会执行发布规则测试、Android 单元测试、Lint、Debug 和未签名 Release 构建。测试包和报告保留 14 天。失败时可查看已有的检查报告。
- Debug 包名为 `org.zaoting.recorder.debug`。不同运行器的临时签名可能不同，日常使用请安装正式版。
- CI 使用 JDK 21、SDK 35 和项目的 Gradle Wrapper。构建作业只有仓库读取权限。来自 PR 的代码不触发正式发布。

## 发布新版本

以下使用 v1.2.1 举例。先确认主分支的待发提交及工作流已审阅、CI 已通过，当前检出没有未提交的修改。保管好原发布密钥和可恢复的密码备份，禁止提交到 Git、上传到 Actions 或添加到发行附件。

### 第一步，手动推送标签

```powershell
git switch main
git pull --ff-only
git tag -a v1.2.1 -m "噪停记录 v1.2.1"
git push origin refs/tags/v1.2.1
```

仅接受 main 可达的正式版本标签 `v主版本.次版本.补丁号`，须比最新正式版大。次版本和补丁号不超过 999。标签直接提供版本名，版本代码按主版本 × 1,000,000 + 次版本 × 1,000 + 补丁号计算。v1.2.1 对应 1002001，大于旧版 v1.2.0 的 3。重新运行同一标签保持版本号不变。源码包可用 `./gradlew -PreleaseTag=v1.2.1 assembleRelease` 复现对应版本的未签名构建。

### 第二步，本机签名并提交核验

等待标签的 Android CI 成功，保持在同一个提交。使用保存原密钥的 Windows 用户运行一次命令。

```powershell
.\scripts\sign-release.ps1 -Tag v1.2.1
```

签名机需要 Android SDK Build-Tools 35.0.0、JDK 21、带 py 启动器的 Python 3.10+、Git 和 GitHub CLI。使用 `gh auth login` 登录有发布权限的 lizubian 账号，也支持本机已有的 Git Credential Manager 登录。脚本读取原有的 `%USERPROFILE%\.android\zaoting-release\zaoting.p12` 及同目录受 DPAPI 保护的 `password.dpapi`。不要重新生成密钥。请只在已审阅的代码和可信设备上执行签名命令。

脚本下载该标签成功运行的未签名 APK（保留 30 天），检查来源、散列、包名、版本和对齐。SDK 的 apksigner 在本机完成签名。脚本核对正式证书和包内文件后，仅把签好的 APK 上传到未发布的 GitHub 草稿，并请求 main 工作流复核。普通用户看不到草稿。

### 第三步，查看发布结果

发布工作流会独立下载同一次 CI 的原包和草稿 APK，核对签名证书及包内内容，通过后从标签对应的提交归档源码并生成 SHA256SUMS.txt。三个附件全部校验通过后，才会将草稿公开为最新正式版。

- 如果无法找到标签构建，请确认推送了标签、CI 已成功且产物未过期。过期后可重跑原标签对应的 CI。
- 如果发布中断，先查看工作流日志和草稿。只重试与已核验内容一致的附件。不同的既有附件会阻止继续，无自动覆盖。不要跳过核验手动公开失败草稿。
- 不应移动已发布的标签或重用版本号。已发布内容需要修复时使用新的版本号。
- 保管好 GitHub 账号和仓库写入权限。工作流能够验证来源和文件一致性，无法替代对待发源码的审查。签名证书的指纹见 [README](../README.md)。

## 独立分支与本地构建

其他开发者可使用自己的签名构建独立应用。原有 `scripts/build-release.ps1` 保留给 Windows 离线构建。仅在创建独立发行版时使用 `-CreateKey`，请勿将自行签名的包作为官方更新分发。
