# TiebaPure-Android

[![Android CI](https://github.com/infinityf4p/TiebaPure-Android/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/infinityf4p/TiebaPure-Android/actions/workflows/ci.yml?query=branch%3Amain)
[![License](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)
[![Release](https://img.shields.io/github/v/release/infinityf4p/TiebaPure-Android)](https://github.com/infinityf4p/TiebaPure-Android/releases/latest)

基于 Kotlin 与 Jetpack Compose 的第三方百度贴吧客户端。与 [TiebaPure-iOS](https://github.com/infinityf4p/TiebaPure-iOS) 使用同一套最小 Protobuf 协议定义，导航、返回手势、媒体播放、存储和自适应布局遵循 Android 平台惯例。

## 截图

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/images/home-logged-out.png" width="100%" alt="未登录访客首页" /><br />
      <sub>未登录访客首页</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/thread-logged-out.png" width="100%" alt="未登录访客帖子详情" /><br />
      <sub>未登录访客帖子详情</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/favorites-logged-in.png" width="100%" alt="登录后的帖子收藏" /><br />
      <sub>登录后的帖子收藏</sub>
    </td>
  </tr>
</table>

## 功能

**浏览**（无需登录）

- 首页推荐、进吧、吧内列表，「最新 / 精华」分类，可按回复时间或发帖时间排序
- 搜索主题与回复，吧内搜索
- 帖子详情、楼中楼、官方网页链接分享、图片缩放与保存
- 视频默认显示完整画面，点右上角切换到裁剪填满。点画面可显示或隐藏控件，支持前后跳转 10 秒、拖动进度条和调整倍速
- 旋转屏幕时保留播放位置和暂停状态。切到后台后暂停，返回时点播放继续
- 正文里的贴吧帖子和吧页链接可在客户端内打开。链接带有效的楼层参数时，会尝试定位到对应回复
- 点击「查看全部回复」进入楼中楼。接口提供图片时，可点开查看大图

**登录方式**

在「我的 → 登录百度账号」里，默认打开百度的账号登录页，可按页面提示使用密码或短信验证码等方式。选择「扫码登录」后，用另一台设备上的百度 App 扫码并确认。二维码由[百度登录页](https://passport.baidu.com/v2/?login)提供。过期时可点「刷新二维码」，横屏空间不足时使用右侧刷新图标。如果百度未提供扫码入口或验证未完成，可以切回「账号登录」。

**登录后**

- 消息：回复我的、@我的
- 关注或取消关注用户、贴吧，查看关注与粉丝列表，以及关注用户发布的新帖子
- 收藏帖子，收藏保存在贴吧账号里，与官方客户端同步
- 贴吧签到：一键为关注的贴吧签到，也可以设置每天第一次打开时自动签到
- 主帖、楼层、楼中楼点赞
- 发布文字主题，回复帖子、楼层与楼中楼；回复支持图片、贴吧表情和本机草稿
- 编辑本人资料（昵称、简介和性别）

发帖和回帖默认关闭。进入一个吧，点「发帖」可以找到「允许发帖」开关。进入帖子后，点「前往设置开启回帖」可以找到「允许回帖」开关。两个开关也可以在「我的 → 设置」中分别设置。发布、回复和资料编辑使用非官方实验接口，可能导致内容被隐藏、删除或账号受限。

**本机功能**

- 关键词 / 用户 / 贴吧屏蔽
- 「我的 → 设置 → 阅读设置」可选「看图时自动加载原图」。列表仍用预览图，打开大图后加载当前原图，会增加流量消耗
- 浏览历史支持搜索、筛选和批量管理，上限 500 条；阅读位置自动恢复，上限 500 条
- 帖子本地保存与离线阅读，支持离线媒体、搜索、新回复检查和备份导入导出
- 手机、平板自适应布局，外观可跟随系统或手动选择浅色 / 深色，支持导入 TTF / OTF 阅读字体
- 深链接 `tiebapure://thread/...`、`tiebapure://forum/...`、`tiebapure://search/...`，以及 `https://tieba.baidu.com/p/...`

## 下载

[Releases](https://github.com/infinityf4p/TiebaPure-Android/releases/latest) 提供可直接安装的签名 APK，要求 Android 6.0（API 23）或更高版本。

下载同一版本的 APK 和校验文件后，可以在它们所在的目录核对安装包。以下命令以 1.2.0 为例。

```bash
shasum -a 256 -c TiebaPure-Android-v1.2.0.sha256
```

[1.2.0 版本说明和测试记录](docs/release-1.2.0.md)包括旧版升级、楼层定位、扫码登录和视频操作。

## 构建

已验证的开发环境为 JDK 17、Android SDK 36 和 Build Tools 36.0.0。

```bash
./gradlew assembleDebug
```

完整的测试、Release 构建、签名与项目结构说明见 [开发文档](docs/DEVELOPMENT.md)。

## 开源许可

TiebaPure-Android 以 [GPL-3.0-only](LICENSE) 发布，不提供任何担保。APK 和 AAB 内含项目 GPL、Apache License 2.0、Protocol Buffers BSD 3-Clause 以及 [第三方声明](THIRD_PARTY_NOTICES.md)。

## 声明

本项目与百度公司、百度贴吧官方无隶属、授权或认可关系。

“百度”“贴吧”及相关名称与标识归其各自权利人所有。

## 感谢

感谢 [TiebaLite](https://github.com/HuanCheng65/TiebaLite) 为项目早期开发提供参考，也感谢 [aiotieba](https://github.com/lumina37/aiotieba) 对贴吧协议的整理与开源实现。

感谢 [LINUX DO](https://linux.do/) 社区的支持。
