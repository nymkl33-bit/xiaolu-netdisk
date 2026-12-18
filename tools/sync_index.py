#!/usr/bin/env python3
import asyncio, json, os, re, sys
sys.path.insert(0, os.path.expanduser("~/workspace/telegram-user"))
from tg_common import client

CHANNEL_ID = -1005838467607
DISCUSSION_ID = -1005700081502
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, "data")
COVERS = os.path.join(DATA, "covers")

def parse_title(text):
    text = (text or "").strip()
    tags = re.findall(r"#([^\s#]+)", text)
    m = re.search(r"\u3010([^\u3011]+)\u3011", text)
    if m:
        title = m.group(1).strip()
    else:
        title = re.sub(r"#[^\s#]+", "", text).strip().split("\n")[0][:60] or "未命名"
    return title, tags

async def main():
    os.makedirs(COVERS, exist_ok=True)
    c = client(); await c.connect()
    if not await c.is_user_authorized():
        print("SESSION_INVALID"); return
    channel = await c.get_entity(CHANNEL_ID)
    folders = []
    async for post in c.iter_messages(channel, limit=200):
        if post.action:
            continue
        title, tags = parse_title(post.message)
        cover = ""
        if post.photo:
            path = os.path.join(COVERS, f"{post.id}.jpg")
            await c.download_media(post, file=path)
            if os.path.exists(path):
                cover = f"covers/{post.id}.jpg"
        files = []
        try:
            async for r in c.iter_messages(channel, reply_to=post.id, limit=500):
                if r.action:
                    continue
                name = ""
                if r.file and r.file.name:
                    name = r.file.name
                elif r.message:
                    name = r.message.strip().split("\n")[0][:80]
                if not name:
                    name = f"文件 {r.id}"
                files.append({
                    "id": r.id, "name": name,
                    "size": r.file.size if r.file else 0,
                    "duration": int(r.file.duration) if r.file and r.file.duration else 0,
                    "mime": r.file.mime_type if r.file else "",
                    "kind": "video" if r.video else ("photo" if r.photo else "file"),
                    "link": f"https://t.me/c/{abs(DISCUSSION_ID)-1000000000000}/{r.id}",
                })
        except Exception as e:
            print("comments err", post.id, e)
        files.sort(key=lambda f: f["id"])
        folders.append({"id": post.id, "title": title, "tags": tags,
                        "desc": (post.message or "").strip(), "cover": cover,
                        "date": post.date.isoformat(), "files": files})
        print(post.id, title, tags, len(files), "files")
    folders.sort(key=lambda f: f["id"], reverse=True)
    with open(os.path.join(DATA, "index.json"), "w", encoding="utf-8") as f:
        json.dump({"channel": "小鹿网盘", "folders": folders}, f, ensure_ascii=False, indent=1)
    print("folders", len(folders))
    await c.disconnect()

asyncio.run(main())
