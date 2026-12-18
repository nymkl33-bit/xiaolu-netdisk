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
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity(), TgClient.Callback {
    private val repo = "nymkl33-bit/xiaolu-netdisk"
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var refreshBtn: Button
    private var folders: List<Folder> = emptyList()
    private var tab = 0
    private var filterTag: String? = null
    private var openFolderId: Long? = null
    private lateinit var navBtns: List<Button>
    private lateinit var tg: TgClient
    private var authState = "STARTING"
    private var authHint = ""
    private var connState = "未连接"
    private var syncState = ""
    private var meName = ""

    private val bg = Color.parseColor("#F4F5F7")
    private val card = Color.WHITE
    private val ink = Color.parseColor("#16181D")
    private val sub = Color.parseColor("#6B7280")
    private val accent = Color.parseColor("#2AABEE")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        tg = TgClient(this, this)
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
        refreshBtn = Button(this).apply {
            text = "刷新"; setTextColor(accent); background = pill(Color.parseColor("#E3F3FD"))
            setOnClickListener {
                if (authState == "READY") { tg.pushNetworkType(); tg.loadFolders() }
                else toast("先登录 Telegram")
            }
        }
        header.addView(refreshBtn)
        root.addView(header)
        status = TextView(this).apply {
            textSize = 13f; setTextColor(sub); setPadding(dp(18), 0, dp(18), dp(8))
            text = "正在连接 Telegram…"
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
                setOnClickListener {
                    tab = i; openFolderId = null
                    if (i == 0) filterTag = null
                    render()
                }
            }.also { nav.addView(it) }
        }
        root.addView(nav)
        setContentView(root)
        render()
        try { tg.start() } catch (e: Throwable) {
            status.text = "Telegram 启动失败：${e.javaClass.simpleName} ${e.message}"
            logCrash(e)
        }
        lastCrash()?.let { status.text = "上次闪退：$it（详情在设置里）" }
        checkUpdate(false)
    }


    // ---------- 崩溃日志：写 filesDir/crash.log，下次打开在设置里可见 ----------
    private fun installCrashLogger() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { logCrash(e) } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }
    private fun logCrash(e: Throwable) {
        try {
            File(filesDir, "crash.log").writeText(
                java.util.Date().toString() + "\n" +
                android.util.Log.getStackTraceString(e).take(4000)
            )
        } catch (_: Throwable) {}
    }
    private fun crashLogText(): String? = try {
        File(filesDir, "crash.log").takeIf { it.exists() && it.length() > 0 }
            ?.readText()?.take(600)
    } catch (_: Throwable) { null }
    private fun lastCrash(): String? =
        crashLogText()?.lines()?.getOrNull(1)?.take(80)

    private fun updateStatus() {
        status.text = when {
            syncState.isNotBlank() -> syncState
            authState == "READY" ->
                "已登录${if (meName.isNotBlank()) " $meName" else ""} · 连接：$connState · 网络：${tg.networkDesc()}"
            authState == "WAIT_PHONE" -> "登录 Telegram 后直连频道 · 连接：$connState · 网络：${tg.networkDesc()}"
            authState == "WAIT_CODE" -> authHint.ifBlank { "请输入验证码" } + " · 连接：$connState"
            authState == "WAIT_PASSWORD" -> "请输入两步验证密码 · 连接：$connState"
            else -> "Telegram $authState · 连接：$connState · 网络：${tg.networkDesc()}"
        }
    }

    // ---------- TgClient.Callback ----------
    override fun onAuth(state: String, hint: String) {
        ui.post {
            authState = state
            if (state == "READY") meName = hint else authHint = hint
            updateStatus()
            if (state == "CLOSED") {
                folders = emptyList(); openFolderId = null
                tg.start()
            }
            render()
        }
    }

    override fun onFolders(folders: List<Folder>) {
        ui.post {
            this.folders = folders
            updateStatus()
            render()
        }
    }

    override fun onFiles(folder: Folder) {
        ui.post { render() }
    }

    override fun onSync(state: String) {
        ui.post {
            syncState = state
            updateStatus()
            if (tab == 2 || folders.isEmpty()) render()
        }
    }

    override fun onFile(fileId: Int, path: String, downloaded: Long, size: Long, completed: Boolean) {
        ui.post {
            var changed = false
            for (f in folders) {
                if (f.coverFileId == fileId && completed && path.isNotEmpty()) {
                    f.coverPath = path; changed = true
                }
                for (file in f.files) {
                    if (file.fileId == fileId) {
                        file.downloaded = downloaded
                        if (completed && path.isNotEmpty()) {
                            file.localPath = path; file.downloading = false
                        }
                        changed = true
                    }
                }
            }
            if (changed) render()
        }
    }

    override fun onError(msg: String) {
        ui.post {
            status.text = msg
            toast(msg)
        }
    }

    override fun onConnection(state: String) {
        ui.post {
            connState = state
            // 登录后也要显示连接状态，旧版这里藏了，一直同步中看不出是等网络还是断了
            updateStatus()
            if (tab == 2) render()
        }
    }

    // ---------- UI ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun pill(c: Int) = GradientDrawable().apply {
        setColor(c); cornerRadius = dp(16).toFloat()
    }
    private fun cardBg() = GradientDrawable().apply {
        setColor(card); cornerRadius = dp(14).toFloat()
    }

    private fun render() {
        if (!::content.isInitialized) return
        navBtns.forEachIndexed { i, b ->
            b.setTextColor(if (i == tab) Color.WHITE else sub)
            b.background = pill(if (i == tab) accent else Color.parseColor("#EEF0F3"))
        }
        content.removeAllViews()
        if (authState != "READY" && tab != 2) {
            renderLogin()
            return
        }
        val open = folders.firstOrNull { it.msgId == openFolderId }
        when {
            tab == 0 && open != null -> renderFolderDetail(open)
            tab == 0 -> renderFolders()
            tab == 1 -> renderTags()
            else -> renderSettings()
        }
    }

    private fun input(hint: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText =
        EditText(this).apply {
            this.hint = hint; textSize = 17f; setTextColor(ink)
            inputType = type; background = cardBg()
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        }

    private fun bigButton(text: String, primary: Boolean = true, onClick: () -> Unit) =
        Button(this).apply {
            this.text = text; textSize = 17f
            setTextColor(if (primary) Color.WHITE else ink)
            background = pill(if (primary) accent else Color.parseColor("#EEF0F3"))
            layoutParams = LinearLayout.LayoutParams(-1, dp(56)).apply { bottomMargin = dp(12) }
            setOnClickListener { onClick() }
        }

    private fun renderLogin() {
        content.addView(TextView(this).apply {
            text = "登录 Telegram"; textSize = 22f; setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD; setPadding(dp(4), dp(8), 0, dp(6))
        })
        content.addView(TextView(this).apply {
            text = "登录后直连「小鹿网盘」频道，频道发新文件夹这里实时出现。账号凭证只存在这台手机里。"
            textSize = 14f; setTextColor(sub); setPadding(dp(4), 0, dp(4), dp(16))
        })
        when (authState) {
            "WAIT_PHONE" -> {
                val phone = input("手机号，带区号如 +8613800000000", InputType.TYPE_CLASS_PHONE)
                content.addView(phone)
                content.addView(bigButton("发送验证码") {
                    val p = phone.text.toString().trim().replace(" ", "")
                    if (p.length < 8) toast("手机号不对，带上 +86")
                    else { status.text = "正在发送验证码…"; tg.setPhone(p) }
                })
            }
            "WAIT_CODE" -> {
                if (authHint.isNotBlank()) content.addView(TextView(this).apply {
                    text = authHint; textSize = 14f; setTextColor(accent)
                    setPadding(dp(4), 0, 0, dp(12))
                })
                val code = input("验证码", InputType.TYPE_CLASS_NUMBER)
                content.addView(code)
                content.addView(bigButton("登录") {
                    val c = code.text.toString().trim()
                    if (c.isBlank()) toast("填验证码") else tg.checkCode(c)
                })
                content.addView(bigButton("重新发送验证码", false) { tg.resendCode() })
            }
            "WAIT_PASSWORD" -> {
                val pw = input(
                    if (authHint.isNotBlank()) "两步验证密码（提示：$authHint）" else "两步验证密码",
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                )
                content.addView(pw)
                content.addView(bigButton("确认") { tg.checkPassword(pw.text.toString()) })
            }
            "WAIT_REGISTRATION" -> {
                val first = input("名字")
                val last = input("姓氏（可空）")
                content.addView(first); content.addView(last)
                content.addView(bigButton("完成注册") {
                    tg.register(first.text.toString().trim(), last.text.toString().trim())
                })
            }
            else -> {
                content.addView(emptyText(
                    if (authHint.isNotBlank()) authHint else "正在连接 Telegram…\n连不上就去设置里填代理"
                ))
            }
        }
        content.addView(TextView(this).apply {
            text = "连不上？点下面「设置」填 SOCKS5 代理，或者先开手机上的代理软件 VPN 模式。"
            textSize = 13f; setTextColor(sub); setPadding(dp(4), dp(10), dp(4), 0)
        })
    }

    private fun renderFolders() {
        val list = if (filterTag == null) folders else folders.filter { filterTag in it.tags }
        if (filterTag != null) content.addView(TextView(this).apply {
            text = "分类：#$filterTag（${list.size}）"; textSize = 15f; setTextColor(sub)
            setPadding(dp(4), dp(2), 0, dp(10))
        })
        if (list.isEmpty()) {
            content.addView(emptyText(
                if (syncState.isNotBlank()) syncState
                else "还没有文件夹\n去频道发一条封面+标题+标签，这里实时出现"
            ))
            content.addView(bigButton("重新同步") { tg.pushNetworkType(); tg.loadFolders() })
            content.addView(bigButton("连不上？去设置填代理", false) {
                tab = 2; openFolderId = null; render()
            })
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
            setOnClickListener {
                openFolderId = f.msgId
                tg.loadFiles(f)
                render()
            }
        }
        val img = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(112))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = pill(Color.parseColor("#E3F3FD"))
        }
        if (f.coverPath.isNotEmpty()) {
            BitmapFactory.decodeFile(f.coverPath)?.let { img.setImageBitmap(it) }
        }
        row.addView(img)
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
            text = if (f.filesLoaded) "${f.files.size} 个文件" else "读取留言中…"
            textSize = 14f; setTextColor(sub); setPadding(0, dp(8), 0, 0)
        })
        row.addView(col)
        return row
    }

    private fun renderFolderDetail(f: Folder) {
        content.addView(Button(this).apply {
            text = "‹ 返回文件夹"; setTextColor(accent)
            background = pill(Color.parseColor("#E3F3FD"))
            layoutParams = LinearLayout.LayoutParams(-2, dp(48)).apply { bottomMargin = dp(12) }
            setOnClickListener { openFolderId = null; render() }
        })
        content.addView(TextView(this).apply {
            text = f.title; textSize = 22f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
        })
        content.addView(TextView(this).apply {
            text = f.tags.joinToString("  ") { "#$it" } +
                "   ·   ${if (f.filesLoaded) "${f.files.size} 个文件" else "读取留言中…"}"
            textSize = 14f; setTextColor(sub); setPadding(0, dp(4), 0, dp(14))
        })
        if (f.filesLoaded && f.files.isEmpty()) {
            content.addView(emptyText("留言区还没有文件"))
            return
        }
        for ((idx, file) in f.files.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = cardBg(); setPadding(dp(14), dp(14), dp(14), dp(14))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                isClickable = true
                setOnClickListener { onFileTap(file) }
            }
            row.addView(TextView(this).apply {
                text = when (file.kind) {
                    "video" -> "▶"; "photo" -> "▣"; "audio" -> "♪"; "text" -> "≡"; else -> "▤"
                }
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
            val subText = when {
                file.localPath.isNotEmpty() -> "已下载 · 点开播放"
                file.downloading && file.size > 0 ->
                    "下载中 ${file.downloaded * 100 / file.size}% · ${fmtSize(file.downloaded)}/${fmtSize(file.size)}"
                file.downloading -> "下载中 ${fmtSize(file.downloaded)}"
                else -> listOf(fmtSize(file.size), fmtDur(file.duration))
                    .filter { it.isNotEmpty() }.joinToString("  ·  ")
            }
            col.addView(TextView(this).apply {
                text = subText; textSize = 13f; setTextColor(sub); setPadding(0, dp(3), 0, 0)
            })
            row.addView(col)
            row.addView(Button(this).apply {
                text = "TG"; textSize = 13f; setTextColor(accent)
                background = pill(Color.parseColor("#E3F3FD"))
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(40))
                setOnClickListener {
                    openLink("https://t.me/c/${-TgClient.DISCUSSION_ID - 1000000000000}/${file.msgId}")
                }
            })
            row.addView(TextView(this).apply {
                text = "${idx + 1}"; textSize = 14f; setTextColor(sub)
                setPadding(dp(8), 0, 0, 0)
            })
            content.addView(row)
        }
    }

    private fun onFileTap(file: TgFile) {
        when {
            file.kind == "text" || file.fileId == 0 ->
                openLink("https://t.me/c/${-TgClient.DISCUSSION_ID - 1000000000000}/${file.msgId}")
            file.localPath.isNotEmpty() && File(file.localPath).exists() -> playLocal(file)
            file.downloading -> {
                tg.cancelDownload(file.fileId)
                file.downloading = false
                toast("已暂停下载")
                render()
            }
            else -> {
                file.downloading = true
                toast("开始下载，下载完点开播放；想边下边看点右边 TG")
                tg.download(file.fileId)
                render()
            }
        }
    }

    private fun playLocal(file: TgFile) {
        try {
            val uri = XiaoluFileProvider.uriFor(File(file.localPath))
            val mime = when (file.kind) {
                "video" -> "video/*"; "audio" -> "audio/*"; "photo" -> "image/*"; else -> "*/*"
            }
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (e: Exception) {
            toast("打不开，点右边 TG 播放")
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
                setOnClickListener { filterTag = tag; tab = 0; openFolderId = null; render() }
            })
        }
    }

    private fun renderSettings() {
        content.addView(infoCard("版本", "v${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）"))
        crashLogText()?.let { content.addView(infoCard("上次闪退日志", it)) }
        content.addView(infoCard(
            "Telegram 账号",
            if (authState == "READY") "已登录 ${meName.ifBlank { "" }} · 直连频道实时同步"
            else "未登录（$authState）"
        ))
        content.addView(infoCard("频道", "小鹿网盘 · 频道消息=文件夹，留言=文件，标签=分类"))
        content.addView(infoCard(
            "连接状态",
            "Telegram：$connState\n手机网络：${tg.networkDesc()}\n代理：${tg.proxyDesc()}" +
                if (syncState.isNotBlank()) "\n同步：$syncState" else ""
        ))
        content.addView(bigButton("重新同步频道") {
            tg.pushNetworkType()
            if (authState == "READY") tg.loadFolders() else toast("先登录 Telegram")
        })
        // 代理
        val p = getSharedPreferences("proxy", MODE_PRIVATE)
        content.addView(TextView(this).apply {
            text = "SOCKS5 代理（连不上时填：地址 127.0.0.1，端口填代理软件的 SOCKS5 端口；或开 VPN 全局模式）"
            textSize = 15f; setTextColor(sub); setPadding(dp(4), dp(6), 0, dp(10))
        })
        val host = input("代理地址，如 127.0.0.1").apply {
            setText(p.getString("host", ""))
        }
        val port = input("端口，如 7890", InputType.TYPE_CLASS_NUMBER).apply {
            val v = p.getInt("port", 0); if (v > 0) setText(v.toString())
        }
        val user = input("用户名（可空）").apply { setText(p.getString("user", "")) }
        val pass = input(
            "密码（可空）",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ).apply { setText(p.getString("pass", "")) }
        content.addView(host); content.addView(port); content.addView(user); content.addView(pass)
        content.addView(bigButton("保存并启用代理") {
            val h = host.text.toString().trim()
            val pt = port.text.toString().trim().toIntOrNull() ?: 0
            if (h.isBlank() || pt <= 0) toast("代理地址和端口填完整")
            else {
                tg.saveProxy(true, h, pt, user.text.toString().trim(), pass.text.toString())
                toast("代理已启用")
            }
        })
        content.addView(bigButton("测试代理通不通", false) {
            val h = host.text.toString().trim()
            val pt = port.text.toString().trim().toIntOrNull() ?: 0
            if (h.isBlank() || pt <= 0) toast("先填代理地址和端口")
            else {
                tg.saveProxy(true, h, pt, user.text.toString().trim(), pass.text.toString())
                toast("正在测试代理…")
            }
        })
        content.addView(bigButton("停用代理", false) {
            tg.saveProxy(false, host.text.toString().trim(),
                port.text.toString().trim().toIntOrNull() ?: 0,
                user.text.toString().trim(), pass.text.toString())
            toast("代理已停用")
        })
        content.addView(infoCard("连接日志（卡同步时看这里）", tg.netLogText()))
        content.addView(bigButton("复制连接日志", false) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("netlog", tg.netLogText()))
            toast("日志已复制")
        })
        content.addView(bigButton("检查更新（GitHub）") { checkUpdate(true) })
        if (authState == "READY") {
            content.addView(bigButton("退出 Telegram 登录", false) {
                tg.logOut(); toast("正在退出…")
            })
        }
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

    // ---- GitHub 更新：version.json + apk.b64（可分片 parts）----
    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", "XiaoluNetdisk/${BuildConfig.VERSION_NAME}")
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun checkUpdate(manual: Boolean) {
        if (manual) toast("正在检查更新…")
        Thread {
            try {
                val v = JSONObject(
                    httpGet("https://raw.githubusercontent.com/$repo/main/version.json?t=" + System.currentTimeMillis())
                )
                val tag = v.optString("version")
                val parts = mutableListOf<String>()
                val arr = v.optJSONArray("parts")
                if (arr != null) for (i in 0 until arr.length()) parts.add(arr.getString(i))
                if (parts.isEmpty() && v.optString("apk").isNotEmpty()) parts.add(v.optString("apk"))
                ui.post {
                    if (tag.isNotEmpty() && isNewer(tag, BuildConfig.VERSION_NAME) && parts.isNotEmpty()) {
                        status.text = "有新版本 v$tag，点设置里检查更新下载"
                        if (manual) downloadAndInstall(parts, tag) else toast("有新版本 v$tag")
                    } else if (manual) toast("已是最新版 v${BuildConfig.VERSION_NAME}")
                }
            } catch (e: Exception) {
                if (manual) ui.post { toast("检查更新失败：${e.message}") }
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

    private fun downloadAndInstall(parts: List<String>, tag: String) {
        toast("正在下载 v$tag…")
        Thread {
            try {
                val dir = File(cacheDir, "updates").apply { mkdirs() }
                val apk = File(dir, "xiaolu-netdisk-$tag.apk")
                val sb = StringBuilder()
                for ((i, url) in parts.withIndex()) {
                    ui.post { status.text = "下载更新 ${i + 1}/${parts.size}…" }
                    sb.append(URL(url).openStream().bufferedReader().use { it.readText() }.trim())
                }
                apk.writeBytes(
                    android.util.Base64.decode(sb.toString(), android.util.Base64.DEFAULT)
                )
                ui.post {
                    status.text = "更新已下载，正在安装 v$tag"
                    val uri = XiaoluFileProvider.uriFor(apk)
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }
            } catch (e: Exception) {
                ui.post { toast("下载失败：${e.message}") }
            }
        }.start()
    }
}
