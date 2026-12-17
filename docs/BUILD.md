# SimDisguise 编译与验证

## 兼容性与安装

- Android 17 上的 SIM 显示设置依赖临时电话权限和部分系统内部接口。厂商系统可能拒绝调用，系统更新也可能使它失效。若提示拒绝，先确认卡片状态，请勿反复尝试。
- 本机 ADB 使用自签名证书。无线调试连接只使用回环地址，校验单张证书的 RSA 公钥长度和自签名，首次配对由系统配对码认证。服务发现仅接受本机活动网卡地址上的唯一匹配项。后续连接未固定系统端证书，自签名校验本身无法证明对方一定是系统服务。请在可信网络中使用，操作后关闭无线调试。
- 模拟器的安装、启动和通知操作测试不涵盖真机配对、双卡写入及还原。请在目标设备上按[双卡检查表](DEVICE-CHECK.md)验证。
- 预览 APK 使用测试签名。若日后更换签名，需先用现有版本还原各卡，再卸载并更换安装包。若保留正式签名用于持续更新，请自行安全托管，勿将私钥或密码上传到仓库。

## 编译

需要 JDK 17、Android SDK 35、Build Tools 35.0.0、NDK 28.2.13676358、CMake 3.22.1。项目使用 Gradle Wrapper 8.11.1，支持 Android 12 及以上的 arm64-v8a 和 x86_64。安装条件不代表所有固件都支持修改。

在项目根目录的 macOS 或 Linux 终端运行以下命令。

```bash
./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug
```

- 测试安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。使用本机测试签名，禁止应用调试。不同设备或 CI 运行产生的测试证书可能不同。
- 正式构建位于 `app/build/outputs/apk/release/app-release-unsigned.apk`。请用自行保管的长期证书签名。仓库不包含私钥或密码。
- GitHub Actions 「Android preview」执行构建和单元测试，提供测试安装包和 SHA-256 文件。工作流没有向仓库写入内容或创建公开发行版的权限。

在 Actions 里手动运行「Android preview」可额外检查 Android 17 模拟器上的安装和启动。工作流会校验 APK 的 SHA-256、检查主界面是否进入前台并保存首屏截图。在隔离的模拟器上，还会验证应用内六位码按钮、查找超时与重试、通知入口、回复操作和取消清理。测试不会输入有效配对码或开启无线调试。提交消息中包含 `[smoke]` 的主分支构建也会执行这项检查。

## 0.3.0 验证范围

- 双卡操作应先校验每张卡的订阅、卡槽、运营商编码和当前设置，再按卡槽顺序执行。前一项未确认成功时应跳过后续项。部分成功后不会自动回滚。
- 失效判断应区分配置相符、确认不符、数据未知和没有目标。若选择保留当前名称，检查结果只取决于国家码。首次保存未应用的选择不应触发失效通知。
- 组件和提醒任务只读本机状态。系统可以延迟或合并周期任务，实际触发时机需在目标机上验证。使用设置中的语言选项切换中英文后，检查首页、配置、检测、设置和配对通知。
- 公网 IP 归属地和更新检查仅在用户主动操作时发起 HTTPS 请求。单元测试使用样例数据核对国家码、版本排序、下载地址和响应大小限制，无需连接外部服务。私有仓库的下载路径需在已登录且有访问权限的浏览器中验证。

## 发布新版

自 0.2.0 起，发行版的包名为 `io.github.draper002.simdisguise.mobile`。签名证书 SHA-256 为 `9c3b5c013e729af1947054d02098d0619cddc10da604d628165ec3f02dc9f58e`。测试包与发行包独立，发布用私钥和密码只在发布者保管的环境使用。

1. 递增 `versionCode` 与 `versionName`，将源码提交至 main。确认测试通过后在同一提交上构建 release。
2. 使用离线保存的发布密钥和 Android Build Tools 中的 apksigner 对 release APK 签名。将签名 APK 和更新说明放在项目外，切勿提交密钥或密码。
3. 在已登录 GitHub CLI 的本地终端运行下列命令。脚本会校验包名、版本、签名和源码提交，并准备发布清单。暂存的只有压缩后的已签名 APK 内容。

```bash
python3 scripts/prepare-release.py /path/to/SimDisguise.apk /path/to/notes.md
```

4. 检查并仅提交 `distribution/release.json` 到 main。发布流程会先校验签名和文件内容，在 Android 17 模拟器上安装上一版并覆盖安装、验证候选 APK。通过后才会创建版本标签和 Release、更新最新版并重新下载核验。普通源码提交与测试构建不会覆盖正式下载。若暂存对象在发布前已被清理，请重新执行准备步骤。
5. 首页固定使用 `releases/latest/download/SimDisguise.apk`，每次发布沿用同一附件名。已发布版本不覆盖，需修正时递增版本号。

## 许可文件

[LICENSE](../LICENSE)、[NOTICE](../NOTICE) 和 [licenses](../licenses/) 随源码和安装包一起分发。安装包中的对应文件位于 `assets/`。
