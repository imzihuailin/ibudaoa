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

## 要求
- 手机上需要安装并步道乐跑 APP 并登录
- 需要准备自己的高德地图 SDK Key
- 安装在本机生成的 CA 证书（用于读取账号信息，私钥保存在本地）

## 安装
[下载最新发行版](https://github.com/imzihuailin/ibudaoa/releases/latest)

## 手动源码构建（开发者）

需要 JDK 17、Android SDK 36、Build Tools 35.0.0；使用仓库中的 Gradle Wrapper。
在不入库的 `local.properties` 中配置 `sdk.dir`、`amap.android.key` 和 `project.repository.url`。
地图 Key 应绑定构建使用的包名及签名。
当前构建脚本读取 `.local/signing/debug.keystore`，该名称为历史遗留；需自行准备兼容脚本签名配置的本地密钥。请安全保管自己的签名密钥。

```sh
./gradlew :app:testReleaseUnitTest :app:assembleRelease :app:lintRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`。项目仅维护不可调试的 release 变体。

## 许可

项目原创代码采用 [GPL-3.0-only](LICENSE)。第三方组件遵循各自许可，详见 [第三方说明](THIRD_PARTY_NOTICES.md)。GPL 不授予第三方平台或地图服务的使用授权。
