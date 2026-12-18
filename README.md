# 小鹿网盘

TG 私密频道「小鹿网盘」的 Android 客户端。

- 频道一条消息 = 一个文件夹（封面 + 标题 + 标签）
- 留言区资源 = 文件夹下的文件，点文件跳 Telegram 播放
- 标签 = 分类，底部三页：文件夹 / 分类 / 设置

## 数据同步

`tools/sync_index.py` 用 telethon 读频道，生成 `data/index.json` 和 `data/covers/`。
App 启动拉取 `data/index.json`，断网用本地缓存/内置索引。

## 更新

App 设置页「检查更新」查 GitHub Releases；无 APK 附件时走仓库根目录
`version.json` + `xiaolu-netdisk.apk.b64` 下载解码安装。

当前版本 v1.0.0。
