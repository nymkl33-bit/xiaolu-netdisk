# 小鹿网盘

TG 私密频道「小鹿网盘」的 Android 客户端，v2 起 App 内登录 Telegram 直连频道实时同步。

- 频道一条消息 = 一个文件夹（封面 + 标题 + 标签）
- 留言区资源 = 文件夹下的文件，点文件下载后在 App 内播放，右边 TG 按钮跳 Telegram 边下边看
- 标签 = 分类，底部三页：文件夹 / 分类 / 设置
- 登录：手机号 + 验证码（+ 两步验证密码），凭证只存在手机本地
- 连不上时在设置里填 SOCKS5 代理，或开代理软件 VPN 模式

## TDLib

官方 tdlib/td 源码本地编译 arm64-v8a 原生库（`libtdjni.so`），
Java 接口 `org.drinkless.tdlib` 由 td 官方生成器生成。
构建脚本见 `tools/build_tdlib.sh`（改编自 td/example/android 官方脚本，
跳过 php 注解和 javadoc 步骤）。

## 更新

App 启动和设置页「检查更新」查仓库根目录 `version.json`，
按 `parts` 分片下载 `xiaolu-netdisk.apk.b64.part*` 拼接解码安装。

当前版本 v2.2.0（Muse App 风格界面，底部四标签：聊天/联系人/发现/设置）。
