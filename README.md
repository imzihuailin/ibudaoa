# ibudaoa

一个自动生成校园跑记录的 APP

<table>
  <tr>
    <td width="33%"><img src="pics/readme-running-ready.jpg" width="100%" alt="跑步页：生成运行计划" /></td>
    <td width="33%"><img src="pics/readme-running-active.jpg" width="100%" alt="跑步页：运行中的路线与进度" /></td>
    <td width="33%"><img src="pics/readme-settings.jpg" width="100%" alt="设置页：账号与检查更新" /></td>
  </tr>
</table>

## 功能
- 一键刷跑
- 自动规划路径
- 无需定位权限，即使人不再学校也可以开始
- 可切后台、熄屏

## 使用要求
- 手机上需要安装并步道乐跑 APP 并登录
- 需要准备自己的高德地图 SDK Key
- 安装在本机生成的 CA 证书（用于读取账号信息，私钥保存在本地）

## 安装
[下载最新发行版](https://github.com/imzihuailin/ibudaoa/releases/latest)

## 有 Bug ？
- 设置页打开“调试模式”
- 复现问题
- 设置页导出日志
- 开 issue 并把日志贴进去

## 手动源码构建

1. 安装 JDK 17、Android SDK Platform 36 和 Build Tools 35.0.0。项目自带 Gradle Wrapper，首次构建会下载 Gradle、依赖及高德 Lite 地图 SDK，并校验地图 SDK 压缩包的 SHA-256。
2. 在仓库根目录创建本地文件 `local.properties`，将 `sdk.dir` 指向 Android SDK 的实际路径。`project.repository.url` 可选，默认使用本项目的 GitHub 仓库地址。
3. 将兼容 Android 默认调试签名配置的本地密钥库放到 `.local/signing/debug.keystore`。路径中的 `debug` 是历史命名，生成的 APK 为不可调试的 release 变体。覆盖已安装的同包名版本时，必须使用原签名密钥。
4. 在仓库根目录运行以下命令，执行 release 单测、构建和 Lint：

```sh
./gradlew :app:testReleaseUnitTest :app:assembleRelease :app:lintRelease
```

APK 输出到 `app/build/outputs/apk/release/app-release.apk`，适用于 Android 10 及以上的 ARM64 设备。安装后在「设置 → 高德地图」填写 Android Key。申请 Key 时使用包名 `io.github.ibudaoa` 和该 APK 签名证书的 SHA-1。

## 许可

项目原创代码采用 [GPL-3.0-only](LICENSE)。第三方组件遵循各自许可，详见 [第三方说明](THIRD_PARTY_NOTICES.md)。
