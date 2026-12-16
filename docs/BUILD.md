# SimDisguise 编译与验证

## 兼容性与签名

- Android 17 上的国家码设置依赖临时电话权限和部分系统内部接口。厂商系统可能拒绝调用，系统更新也可能使它失效。若提示拒绝，先确认卡片状态，请勿反复尝试。
- 本机 ADB 使用自签名证书。应用只连接回环地址，校验单张证书的 RSA 公钥长度和自签名，首次配对由系统配对码认证。后续连接未固定系统端证书，自签名校验本身无法证明端口一定属于系统服务。请只填本机无线调试页面刚显示的端口，不使用他人提供的数值。
- 安装和启动测试不涵盖真机配对、双卡写入及还原。请在目标设备上按[双卡检查表](DEVICE-CHECK.md)验证。
- 预览 APK 使用测试签名。若日后更换签名，需先用现有版本还原各卡，再卸载并更换安装包。若保留正式签名用于持续更新，请自行安全托管，勿将私钥或密码上传到仓库。

## 编译

需要 JDK 17、Android SDK 35、Build Tools 35.0.0、NDK 28.2.13676358、CMake 3.22.1。项目使用 Gradle Wrapper 8.11.1，支持 Android 12 及以上的 arm64-v8a 和 x86_64。安装条件不代表所有固件都支持修改。

在项目根目录的 macOS 或 Linux 终端运行以下命令。

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

- 测试安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。使用本机测试签名，禁止应用调试。不同设备或 CI 运行产生的测试证书可能不同。
- 正式构建位于 `app/build/outputs/apk/release/app-release-unsigned.apk`。请用自行保管的长期证书签名。仓库不包含私钥或密码。
- GitHub Actions 「Android preview」执行构建和单元测试，提供测试安装包和 SHA-256 文件。工作流没有向仓库写入内容或创建公开发行版的权限。

在 Actions 里手动运行「Android preview」可额外检查 Android 17 模拟器上的安装和启动。工作流会校验 APK 的 SHA-256、检查主界面是否进入前台并保存首屏截图。提交消息中包含 `[smoke]` 的主分支构建也会执行这项检查。

## 许可文件

[LICENSE](../LICENSE)、[NOTICE](../NOTICE) 和 [licenses](../licenses/) 随源码和安装包一起分发。安装包中的对应文件位于 `assets/`。
