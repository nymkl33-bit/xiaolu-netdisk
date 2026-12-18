package com.xiaolu.netdisk

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class TgFile(val id: Int, val name: String, val size: Long, val duration: Int, val kind: String, val link: String)
data class Folder(val id: Int, val title: String, val tags: List<String>, val desc: String, val cover: String, val files: List<TgFile>)

class MainActivity : Activity() {
    private val repo = "nymkl33-bit/xiaolu-netdisk"
    private val indexUrl = "https://raw.githubusercontent.com/$repo/main/data/index.json"
    private val rawBase = "https://raw.githubusercontent.com/$repo/main/data/"
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private var folders: List<Folder> = emptyList()
    private var tab = 0
    private var filterTag: String? = null
    private lateinit var navBtns: List<Button>

    private val bg = Color.parseColor("#F4F5F7")
    private val card = Color.WHITE
    private val ink = Color.parseColor("#16181D")
    private val sub = Color.parseColor("#6B7280")
    private val accent = Color.parseColor("#2AABEE")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(6))
        }
        header.addView(TextView(this).apply {
            text = "小鹿网盘"; textSize = 24f; setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        header.addView(Button(this).apply {
            text = "刷新"; setTextColor(accent); background = pill(Color.parseColor("#E3F3FD"))
            setOnClickListener { loadIndex(true) }
        })
        root.addView(header)
        status = TextView(this).apply {
            textSize = 13f; setTextColor(sub); setPadding(dp(18), 0, dp(18), dp(8))
        }
        root.addView(status)
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(18))
        }
        scroll.addView(content)
        root.addView(scroll)
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(card)
            setPadding(dp(8), dp(8), dp(8), dp(12))
        }
        navBtns = listOf("文件夹", "分类", "设置").mapIndexed { i, label ->
            Button(this).apply {
                text = label; textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                setOnClickListener { tab = i; if (i == 0) filterTag = null; render() }
            }.also { nav.addView(it) }
        }
        root.addView(nav)
        setContentView(root)
        loadIndex(false)
        checkUpdate(false)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun pill(c: Int) = GradientDrawable().apply {
        setColor(c); cornerRadius = dp(16).toFloat()
    }
    private fun cardBg() = GradientDrawable().apply {
        setColor(card); cornerRadius = dp(14).toFloat()
    }

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 20000
        conn.setRequestProperty("User-Agent", "XiaoluNetdisk/${BuildConfig.VERSION_NAME}")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun loadIndex(manual: Boolean) {
        status.text = "正在同步频道索引…"
        Thread {
            var json: String? = null
            try { json = httpGet(indexUrl + "?t=" + System.currentTimeMillis()) } catch (e: Exception) { }
            if (json == null) {
                val cache = File(filesDir, "index.json")
                json = if (cache.exists()) cache.readText()
                       else assets.open("index.json").bufferedReader().use { it.readText() }
                ui.post { status.text = "网络不通，显示本地缓存" }
            } else {
                File(filesDir, "index.json").writeText(json)
                ui.post { status.text = "已同步 · ${folders.size} 个文件夹" }
            }
            try {
                folders = parseIndex(json)
                ui.post {
                    status.text = "小鹿网盘频道 · ${folders.size} 个文件夹"
                    render()
                    if (manual) toast("已刷新")
                }
            } catch (e: Exception) {
                ui.post { status.text = "索引解析失败：${e.message}" }
            }
        }.start()
    }

    private fun parseIndex(json: String): List<Folder> {
        val arr = JSONObject(json).getJSONArray("folders")
        val out = mutableListOf<Folder>()
        for (i in 0 until arr.length()) {
            val f = arr.getJSONObject(i)
            val tags = mutableListOf<String>()
            val ta = f.optJSONArray("tags")
            if (ta != null) for (j in 0 until ta.length()) tags.add(ta.getString(j))
            val files = mutableListOf<TgFile>()
            val fa = f.optJSONArray("files")
            if (fa != null) for (j in 0 until fa.length()) {
                val x = fa.getJSONObject(j)
                files.add(TgFile(x.optInt("id"), x.optString("name"), x.optLong("size"),
                    x.optInt("duration"), x.optString("kind"), x.optString("link")))
            }
            out.add(Folder(f.optInt("id"), f.optString("title"), tags,
                f.optString("desc"), f.optString("cover"), files))
        }
        return out
    }

    private fun render() {
        navBtns.forEachIndexed { i, b ->
            b.setTextColor(if (i == tab) Color.WHITE else sub)
            b.background = pill(if (i == tab) accent else Color.parseColor("#EEF0F3"))
        }
        content.removeAllViews()
        when (tab) {
            0 -> renderFolders()
            1 -> renderTags()
            else -> renderSettings()
        }
    }

    private fun renderFolders() {
        val list = if (filterTag == null) folders else folders.filter { filterTag in it.tags }
        if (filterTag != null) content.addView(TextView(this).apply {
            text = "分类：#$filterTag（${list.size}）"; textSize = 15f; setTextColor(sub)
            setPadding(dp(4), dp(2), 0, dp(10))
        })
        if (list.isEmpty()) {
            content.addView(emptyText("还没有文件夹\n去频道发一条封面+标题+标签，这里就会出现"))
            return
        }
        for (f in list) content.addView(folderCard(f))
    }

    private fun folderCard(f: Folder): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = cardBg()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            isClickable = true
            setOnClickListener { openFolder(f) }
        }
        val img = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(112))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = pill(Color.parseColor("#E3F3FD"))
        }
        row.addView(img)
        if (f.cover.isNotEmpty()) loadCover(f.cover, img)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(2), 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        col.addView(TextView(this).apply {
            text = f.title; textSize = 19f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
        })
        col.addView(TextView(this).apply {
            text = f.tags.joinToString("  ") { "#$it" }
            textSize = 14f; setTextColor(accent); setPadding(0, dp(6), 0, 0)
        })
        col.addView(TextView(this).apply {
            text = "${f.files.size} 个文件"; textSize = 14f; setTextColor(sub)
            setPadding(0, dp(8), 0, 0)
        })
        row.addView(col)
        return row
    }

    private fun loadCover(cover: String, img: ImageView) {
        Thread {
            try {
                val cache = File(cacheDir, "cover_" + cover.replace("/", "_"))
                if (!cache.exists()) {
                    val bytes = URL(rawBase + cover).openStream().use { it.readBytes() }
                    cache.writeBytes(bytes)
                }
                val bmp = BitmapFactory.decodeFile(cache.absolutePath)
                if (bmp != null) ui.post { img.setImageBitmap(bmp) }
            } catch (e: Exception) { }
        }.start()
    }

    private fun openFolder(f: Folder) {
        content.removeAllViews()
        val back = Button(this).apply {
            text = "‹ 返回文件夹"; setTextColor(accent); background = pill(Color.parseColor("#E3F3FD"))
            layoutParams = LinearLayout.LayoutParams(-2, dp(48)).apply { bottomMargin = dp(12) }
            setOnClickListener { render() }
        }
        content.addView(back)
        content.addView(TextView(this).apply {
            text = f.title; textSize = 22f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
        })
        content.addView(TextView(this).apply {
            text = f.tags.joinToString("  ") { "#$it" } + "   ·   ${f.files.size} 个文件"
            textSize = 14f; setTextColor(sub); setPadding(0, dp(4), 0, dp(14))
        })
        for ((idx, file) in f.files.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = cardBg(); setPadding(dp(14), dp(14), dp(14), dp(14))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                isClickable = true
                setOnClickListener { openLink(file.link) }
            }
            row.addView(TextView(this).apply {
                text = if (file.kind == "video") "▶" else "▣"
                textSize = 20f; setTextColor(accent); gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(40), -2)
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            col.addView(TextView(this).apply {
                text = file.name; textSize = 16f; setTextColor(ink)
            })
            col.addView(TextView(this).apply {
                text = listOf(fmtSize(file.size), fmtDur(file.duration))
                    .filter { it.isNotEmpty() }.joinToString("  ·  ")
                textSize = 13f; setTextColor(sub); setPadding(0, dp(3), 0, 0)
            })
            row.addView(col)
            row.addView(TextView(this).apply {
                text = "${idx + 1}"; textSize = 14f; setTextColor(sub)
            })
            content.addView(row)
        }
    }

    private fun renderTags() {
        val counts = linkedMapOf<String, Int>()
        for (f in folders) for (t in f.tags) counts[t] = (counts[t] ?: 0) + 1
        if (counts.isEmpty()) { content.addView(emptyText("还没有分类标签")); return }
        for ((tag, n) in counts) {
            content.addView(Button(this).apply {
                text = "#$tag    $n 个文件夹"; textSize = 17f; setTextColor(ink)
                background = cardBg(); gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dp(18), 0, dp(18), 0)
                layoutParams = LinearLayout.LayoutParams(-1, dp(60)).apply { bottomMargin = dp(10) }
                setOnClickListener { filterTag = tag; tab = 0; render() }
            })
        }
    }

    private fun renderSettings() {
        content.addView(infoCard("版本", "v${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）"))
        content.addView(infoCard("频道", "小鹿网盘 · 频道消息=文件夹，留言=文件"))
        content.addView(Button(this).apply {
            text = "检查更新（GitHub）"; textSize = 17f; setTextColor(Color.WHITE)
            background = pill(accent)
            layoutParams = LinearLayout.LayoutParams(-1, dp(56)).apply { bottomMargin = dp(12) }
            setOnClickListener { checkUpdate(true) }
        })
        content.addView(Button(this).apply {
            text = "同步频道索引"; textSize = 17f; setTextColor(ink)
            background = cardBg()
            layoutParams = LinearLayout.LayoutParams(-1, dp(56))
            setOnClickListener { loadIndex(true) }
        })
    }

    private fun infoCard(title: String, body: String): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = cardBg()
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        }
        col.addView(TextView(this).apply { text = title; textSize = 14f; setTextColor(sub) })
        col.addView(TextView(this).apply {
            text = body; textSize = 17f; setTextColor(ink); setPadding(0, dp(4), 0, 0)
        })
        return col
    }

    private fun emptyText(s: String) = TextView(this).apply {
        text = s; textSize = 16f; setTextColor(sub); gravity = Gravity.CENTER
        setPadding(dp(20), dp(60), dp(20), dp(20))
    }

    private fun fmtSize(bytes: Long): String {
        if (bytes <= 0) return ""
        val mb = bytes / 1048576.0
        return if (mb >= 1024) String.format("%.2f GB", mb / 1024) else String.format("%.0f MB", mb)
    }
    private fun fmtDur(sec: Int): String {
        if (sec <= 0) return ""
        return "%d:%02d".format(sec / 60, sec % 60)
    }

    private fun openLink(link: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        } catch (e: Exception) { toast("打不开链接，先装 Telegram") }
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ---- GitHub 更新：Releases 优先，无 APK 附件时走仓库 version.json + apk.b64 ----
    private fun checkUpdate(manual: Boolean) {
        if (manual) toast("正在检查更新…")
        Thread {
            var tag = ""; var apkUrl = ""
            try {
                val rel = JSONObject(httpGet("https://api.github.com/repos/$repo/releases/latest"))
                tag = rel.optString("tag_name").removePrefix("v")
                val assets = rel.optJSONArray("assets")
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) apkUrl = a.optString("browser_download_url")
                }
            } catch (e: Exception) { }
            if (apkUrl.isEmpty()) {
                try {
                    val v = JSONObject(httpGet("https://raw.githubusercontent.com/$repo/main/version.json?t=" + System.currentTimeMillis()))
                    tag = v.optString("version")
                    apkUrl = v.optString("apk")
                } catch (e: Exception) {
                    if (manual) ui.post { toast("检查更新失败：${e.message}") }
                    return@Thread
                }
            }
            ui.post {
                if (tag.isNotEmpty() && isNewer(tag, BuildConfig.VERSION_NAME) && apkUrl.isNotEmpty()) {
                    status.text = "有新版本 v$tag，点设置里检查更新下载"
                    if (manual) downloadAndInstall(apkUrl, tag) else toast("有新版本 v$tag")
                } else if (manual) toast("已是最新版 v${BuildConfig.VERSION_NAME}")
            }
        }.start()
    }

    private fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val l = local.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    private fun downloadAndInstall(url: String, tag: String) {
        toast("正在下载 v$tag…")
        Thread {
            try {
                val dir = File(cacheDir, "updates").apply { mkdirs() }
                val apk = File(dir, "xiaolu-netdisk-$tag.apk")
                val bytes = URL(url).openStream().use { it.readBytes() }
                if (url.endsWith(".b64")) {
                    apk.writeBytes(android.util.Base64.decode(String(bytes).trim(), android.util.Base64.DEFAULT))
                } else apk.writeBytes(bytes)
                ui.post {
                    val uri = FileProvider.getUriForFile(this, "com.xiaolu.netdisk.fileprovider", apk)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(intent)
                }
            } catch (e: Exception) {
                ui.post { toast("下载失败：${e.message}") }
            }
        }.start()
    }
}
