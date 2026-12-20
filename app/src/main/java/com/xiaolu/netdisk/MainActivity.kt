package com.xiaolu.netdisk

import android.content.Context
import android.content.Intent
import androidx.appcompat.view.ContextThemeWrapper
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// Muse App 风格界面：暖白底、白卡片大圆角柔和阴影、近黑主色、
// 简洁排版、底部导航。底层仍用 Material Components 组件，
// 但配色/圆角/间距按 Muse 风调（非谷歌蓝 Material 默认观感）。
// 业务逻辑（TDLib 同步/下载/代理/更新）不变。
// 启动检查更新弹窗：同一进程同一版本只弹一次，旋转/重建不重复弹
private var updatePromptShownFor = ""

class MainActivity : AppCompatActivity(), TgClient.Callback {
    private val repo = "nymkl33-bit/xiaolu-netdisk"
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var content: LinearLayout
    private lateinit var pager: FrameLayout
    private lateinit var pageScroll: ScrollView
    // 聊天页是单独一页（独立覆盖层：自有顶栏/滚动区/输入框），主页面在底下
    // 保持原布局。旧版共用一个 ScrollView、底栏在导航胶囊和输入框之间切换，
    // 两者高度不一致，进出聊天时 pager 高度变化、整页重新布局跳动。
    // content/pageScroll/pager 指向当前显示的那一页（主页或聊天页）。
    private lateinit var mainRoot: LinearLayout
    private lateinit var chatRoot: LinearLayout
    private lateinit var mainContent: LinearLayout
    private lateinit var chatContent: LinearLayout
    private lateinit var mainPageScroll: ScrollView
    private lateinit var chatPageScroll: ScrollView
    private lateinit var mainPager: FrameLayout
    private lateinit var chatPager: FrameLayout
    private lateinit var chatTitle: TextView
    // 评论区单独页：频道帖点「评论」整页推入盖在聊天页之上，
    // 自有顶栏/滚动区/输入框，右滑返回频道消息，位置互不影响。
    private lateinit var threadRoot: LinearLayout
    private lateinit var threadContent: LinearLayout
    private lateinit var threadScroll: ScrollView
    private lateinit var threadPager: FrameLayout
    private lateinit var threadTitle: TextView
    private lateinit var threadInputEdit: EditText
    private lateinit var threadJumpBtn: FrameLayout
    private lateinit var threadJumpBadge: TextView
    private var openThreadChatId: Long? = null
    private var openThreadMsgId: Long? = null
    private var threadRootMsg: ChatMsg? = null
    private var threadMsgs: List<ChatMsg> = emptyList()
    private var threadLoading = false
    private var threadAtBottom = true
    private var threadScrollBottom = false
    private var threadPendingNew = 0
    // 评论区新消息分割线：看旧评论时新评论的第一条 id；箭头先定位它、再到底部。
    // 分割线在本页停留期间保留（滚到底只清角标/标记已消费），离开评论区清掉。
    private var threadNewDividerMsgId = 0L
    private var threadDividerConsumed = false
    // 进评论区那一刻频道页的精确位置（顶部可见消息 id + 距视口顶偏移，
    // 或当时在底部）：返回时按它恢复。旧版只靠 saveChatScroll 存锚点，
    // 返回 render 时切页逻辑先把聊天页 scrollTo(0,0)、又没把锚点设回
    // chatHoldAnchor，renderChatHistory 无锚可恢复，就停在第一条消息。
    private var threadReturnChatId: Long? = null
    private var threadReturnAnchor: ChatAnchor? = null
    private var threadReturnAtBottom = false
    private var swipeThreadBack = false
    private var swipeChatBack = false
    private var snapshotView: ImageView? = null
    private var snapshotBmp: android.graphics.Bitmap? = null
    private var pushAnimating = false
    // 推挤动画代次：旧动画被新动画取代时，旧的结束回调不许再动图层/位移，
    // 否则新页推到一半旧回调把底下那页拉回 0、摘掉硬件层，两页重叠闪一下。
    private var pushGen = 0
    // 最近一次滚动时间：滚动/惯性滑动中不全量重建气泡（头像/缩略图回调
    // 每 0.7 秒 removeAllViews 重建整页，滚动中重建就是气泡重叠闪烁）。
    private var lastScrollMs = 0L
    private var renderUrgent = false
    // 推挤/跟手拖动期间外部回调的 render 先延后：动画中途全量重建整页
    // （50 个气泡重新建+同步布局）主线程一卡，推挤就掉帧卡一下。
    // 过渡自己的 render（建新页）用 transitionRender 放行。
    private var transitionRender = false
    private var renderDeferred = false
    private var updateDialog: androidx.appcompat.app.AlertDialog? = null
    private var updatePromptChosen = false
    private var updateCheckRunning = false
    private var activityResumed = false
    // 推挤过渡期间顶栏/底栏先保持旧页的样子（截图只盖 pager 区，顶栏标题、
    // 导航胶囊、输入框在截图外）：状态一变就立刻换 chrome，旧页还没推出去
    // 底栏先变了，新旧重叠那一瞬就闪。动画结束再一次性换过来。
    private var chromeHoldTitle: String? = null
    private var chromeHoldInChat: Boolean? = null
    private var chromeHoldBack: Boolean? = null
    private var swipeDir = 0
    private var swipeToTab = -1
    private var savedTab = 0
    private var savedOpenFolderId: Long? = null
    private var savedContactsSection: String? = null
    private var savedShowFolders = false
    private var savedOpenChatId: Long? = null
    private var savedOpenChatName: String = ""
    private var savedFilterTag: String? = null
    private var savedSearchQuery: String = ""
    private var savedSearchOpen = false
    private var statusText: String = "正在连接 Telegram…"
    private lateinit var nav: LinearLayout
    private val navItems = mutableListOf<LinearLayout>()
    private lateinit var headerTitle: TextView
    private lateinit var headerBack: ImageButton
    private lateinit var rootView: View
    private var swipeBack = false
    private lateinit var searchBar: TextInputLayout
    private lateinit var headerSearchBtn: ImageButton
    private lateinit var headerAddBtn: ImageButton
    private lateinit var headerLeftSpacer: View
    private var searchQuery = ""
    // 全局搜索三段结果（未添加/已添加/聊天记录），query 对不上就是还在搜
    private var searchResultQuery = ""
    private var searchNotJoined: List<ContactEntry> = emptyList()
    private var searchJoined: List<ContactEntry> = emptyList()
    private var searchMessages: List<SearchMessageHit> = emptyList()
    private var searchError: String? = null
    private var searchDebounce: Runnable? = null
    private var contactGroups: List<ContactEntry> = emptyList()
    private var contactChannels: List<ContactEntry> = emptyList()
    private var contactBots: List<ContactEntry> = emptyList()
    private var contactPrivates: List<ContactEntry> = emptyList()
    private var contactsSection: String? = null
    // TG 聊天文件夹（联系人页中间）+ 点开后里面的会话
    private var chatFolders: List<ChatFolderEntry> = emptyList()
    private val chatFolderChats = mutableMapOf<Int, List<ContactEntry>>()
    private val chatFolderLoading = mutableSetOf<Int>()
    // 聊天页顶部「小鹿网盘」入口点开的文件夹子层级
    private var showFolders = false
    private var openChatId: Long? = null
    private var openChatName: String = ""
    private var chatMsgs: List<ChatMsg> = emptyList()
    // 每个会话上次加载的消息缓存（内存，封顶 8 个会话）：再进同一会话
    // 直接用缓存渲染到锚点位置，不等历史分批回来、先露最新一条再跳锚点。
    private val chatMsgCache = LinkedHashMap<Long, List<ChatMsg>>()
    private lateinit var chatInputBar: LinearLayout
    // 未加入频道/群组预览：先进页看消息，底部「加入」按钮，不弹窗先加入
    private lateinit var joinBar: LinearLayout
    private lateinit var joinBtn: TextView
    private var previewJoinChatId: Long? = null
    private var previewJoinKind: String = "频道"
    private var previewInviteLink: String = ""
    private var joiningPreview = false
    private lateinit var chatInputEdit: EditText
    private var chatInputChatId: Long? = null
    private var chatLoading = false
    private var scrollChatBottom = false
    // 聊天窗口不强制拉最新：每个会话记住上次停的位置，下次进来还在哪；
    // 不在底部时右下圆形下箭头按钮出现，带未读数角标，点它拉到最新。
    // 位置用消息锚点记（哪条消息 + 它距视口顶的偏移），不用裸 scrollY：
    // 历史分批前插旧消息、媒体下载改高度时，锚点消息在视口里的位置不变，
    // 不会因为首批只有一两条、恢复位置被钳到顶部误判「在底部」，
    // 然后后续批次一路把界面滚到最下面。
    private data class ChatAnchor(val msgId: Long, val offset: Int)
    private val chatAnchors = mutableMapOf<Long, ChatAnchor>()
    private val chatScrollPos = mutableMapOf<Long, Int>()
    private val chatLastSeenMsgId = mutableMapOf<Long, Long>()
    private var chatAtBottom = true
    private var pendingNewMsgs = 0
    // 新消息分割线：第一条未读/新消息的 id（chatNewDividerChatId 标明属于哪个会话，
    // 切会话不串）。进会话时按 TG 未读位置或本地上次看到的位置定；看旧消息时
    // 新消息进来也定。分割线在本次停留期间保留，滚到底清角标并标记已消费，
    // 之后箭头直达底部；离开会话时若还没看到底部，位置靠持久化 lastSeen 下次恢复。
    private var chatNewDividerMsgId = 0L
    private var chatNewDividerChatId: Long? = null
    private var chatDividerConsumed = false
    // 进会话那一刻捕获的 TG 未读（openChatHistory 会立即标已读，必须先捕获）
    private var chatEntryUnreadCount = 0
    private var chatEntryLastReadId = 0L
    private var chatEntryReadKnown = false
    private var prevChatMsgCount = 0
    // 历史分页前插旧消息时区分前插/尾部新消息，并补偿滚动位置不跳
    private var prevFirstMsgId = 0L
    private var pendingPrependAdjust = false
    private var preRenderContentHeight = 0
    private var historyLoadedForChatId: Long? = null
    private var preRenderScrollY = 0
    private var preRenderValid = false
    // 进会话后的初始历史加载期：锚住记住的那条消息（或首次进入锚住最新一条），
    // 分批前插时视口不动；加载完成或用户手指碰屏幕后解除锚定，交还用户。
    private var chatHistoryLoading = false
    private var chatHoldAnchor: ChatAnchor? = null
    private var chatHoldBottom = false
    // 每个页面单独记录滚动位置：聊天列表/联系人各分类/文件夹/发现/设置/单聊天
    // 各记各的。比如从联系人列表进群聊，在群聊里怎么翻消息，
    // 回到联系人列表还停在进去前的位置，不被消息页的滚动带偏。
    // displayedPageKey 是 ScrollView 里此刻真正显示的那一页；
    // 存位置、延迟滚动都必须与它对上，否则一律作废，绝不写到别的页上。
    private val pageScrollPos = mutableMapOf<String, Int>()
    // 列表位置也用锚点记（顶部那一行的 id + 偏移），不用裸 scrollY：
    // 进会话标已读/新消息会让聊天列表重排，裸 scrollY 回来就落在别的会话上，
    // 看着就是位置乱跳；锚住进去前顶部那个会话，回来还停在它那儿。
    private data class PageAnchor(val id: Long, val offset: Int)
    private val pageAnchors = mutableMapOf<String, PageAnchor>()
    private var preRenderAnchor: ChatAnchor? = null
    private var currentPageKey: String? = null
    private var displayedPageKey: String? = null
    private var scrollGen = 0
    private lateinit var navWrap: LinearLayout
    private lateinit var jumpLatestBtn: FrameLayout
    private lateinit var jumpLatestBadge: TextView
    private var suppressNav = false
    private var folders: List<Folder> = emptyList()
    private var tab = 0
    private var prevNavTab = 0
    // 左右滑切标签：顺序按底部胶囊视觉从左到右（聊天/联系人/设置/发现圆钮）
    private val tabOrder = listOf(0, 1, 3, 2)
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownMs = 0L
    private var swipeConsuming = false
    private var filterTag: String? = null
    private var openFolderId: Long? = null
    private lateinit var tg: TgClient
    private var authState = "STARTING"
    private var authHint = ""
    private var connState = "未连接"
    private var syncState = ""
    private var meName = ""
    private val coverCache = object : android.util.LruCache<String, android.graphics.Bitmap>(4 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.byteCount / 1024
    }
    private var lastFileRenderMs = 0L
    private var folderLimit = 30
    private var contactLimit = 100
    private var fileLimit = 60
    private var renderPending = false
    private var lastRenderMs = 0L
    private val requestedPhotos = mutableSetOf<Int>()
    // 内置图片查看器：全屏覆盖层，缩放拖动、左右滑看同会话图片、保存/分享
    private class ViewerItem(
        val fileId: Int, val caption: String, val mime: String, val name: String,
        val getPath: () -> String, val getThumb: () -> String,
        val isDownloading: () -> Boolean, val startDownload: () -> Unit,
        val thumbFileId: Int = 0
    )
    private var viewerOverlay: FrameLayout? = null
    private var viewerItems: List<ViewerItem> = emptyList()
    private var viewerIndex = 0
    private var viewerImg: ZoomImageView? = null
    private var viewerCounter: TextView? = null
    private var viewerCaption: View? = null
    private var viewerCaptionText: TextView? = null
    private var viewerCaptionScroll: ScrollView? = null
    private var viewerCaptionToggle: TextView? = null
    private var viewerCaptionExpanded = false
    private var viewerTopBar: View? = null
    private var viewerBmp: android.graphics.Bitmap? = null
    // 查看器解码缓存：当前图+前后邻图预取，滑过去直接显示不等解码；
    // 解码走后台线程，主线程只换图，翻图/缩放不再卡帧
    private val viewerCache = LinkedHashMap<String, android.graphics.Bitmap>()
    private var viewerGen = 0
    private var viewerShownPath = ""
    private val viewerDecodeExec =
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "viewer-decode").apply { isDaemon = true }
        }
    // 内置视频播放器：聊天/评论/文件夹视频全屏边下边播，不跳外部播放器
    private var videoOverlay: FrameLayout? = null
    private var videoView: VideoView? = null
    private var videoMp: android.media.MediaPlayer? = null
    private var videoTopBar: View? = null
    private var videoBottomBar: View? = null
    private var videoCenterBtn: ImageButton? = null
    private var videoPlayBtn: ImageButton? = null
    private var videoSeek: SeekBar? = null
    private var videoTimeTv: TextView? = null
    private var videoStatusTv: TextView? = null
    private var videoSpeedBtn: TextView? = null
    private var videoCoverImg: ImageView? = null
    private var videoTick: Runnable? = null
    private var videoFileId = 0
    private var videoSize = 0L
    private var videoTitle = ""
    private var videoGetPath: (() -> String)? = null
    private var videoLoop = false
    private var videoSpeed = 1f
    private var videoScrubbing = false
    private var videoPrepared = false
    private var videoCompleted = false
    private var videoError = false
    private var videoResumeOnShow = false
    private var videoWantPlaying = true
    private var dramaWantPlaying = true
    private var dramaResumeOnShow = false
    private var dramaWaitingFolderId = 0L
    private var dramaFinished = false
    private var updateDownloading = false
    private var searchTriggeredFor = ""
    private var pendingEnterChat: Triple<Long, String, Long>? = null
    // 返回栈：链接/@/搜索从一个会话跳到另一个会话、话题跳搜索、
    // 频道链接跳文件夹时，先把出发地压栈，返回先回出发地，
    // 不再一律落回聊天列表（返回层级不对的根源）。
    private data class NavPlace(
        val tab: Int, val contactsSection: String?, val showFolders: Boolean,
        val openFolderId: Long?, val filterTag: String?, val searchQuery: String,
        val chatId: Long?, val chatName: String,
        val threadRoot: ChatMsg?,
        // 出发地会话的精确锚点：链接跳走再返回，停回出发时那条消息，
        // 不靠可能已被新消息/别的会话覆盖的持久化锚点猜。
        val chatAnchorMsgId: Long = 0, val chatAnchorOffset: Int = 0,
        val chatAtBottom: Boolean = false
    )
    private val navStack = mutableListOf<NavPlace>()
    private var suppressNavPush = 0
    companion object { @Volatile private var crashLoggerInstalled = false }
    private var videoSeekOnPreparedMs = 0

    // 合并渲染 + 最小间隔：头像/缩略图/未读回调再密也至多约 0.7 秒全量重建一次。
    // 旧版每个文件下载完成都重建整页（50 个气泡重新解图、旧视图树与新树并存），
    // 进出会话几回堆就涨满、GC 跟不上。历史批次是用户正等的内容，走 urgent 不限速。
    private fun scheduleRender(delayMs: Long = 400, urgent: Boolean = false) {
        if (urgent) renderUrgent = true
        if (renderPending) return
        renderPending = true
        val wait = if (urgent) delayMs else maxOf(
            delayMs, lastRenderMs + 700 - System.currentTimeMillis())
        ui.postDelayed({ renderPending = false; render() }, wait)
    }

    private fun memSnapshot(): String {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()) / 1048576
        return "堆 max=${rt.maxMemory() / 1048576}MB used=${used}MB " +
            "native=${android.os.Debug.getNativeHeapAllocatedSize() / 1048576}MB " +
            "图片缓存=${coverCache.size() / 1024}MB 文件夹=${folders.size} " +
            "联系人=${contactGroups.size + contactChannels.size + contactBots.size}"
    }
    private fun logMem(stage: String) {
        try { tg.log("内存[$stage] " + memSnapshot()) } catch (_: Throwable) {}
    }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        coverCache.evictAll()
        logMem("trim$level")
    }
    override fun onLowMemory() {
        super.onLowMemory()
        coverCache.evictAll()
        logMem("lowMemory")
    }

    // 按显示尺寸采样解码 + LruCache。旧版头像也按封面 252x336 解、方图采样条件
    // 两个维度都要够导致 640 方图整张进内存（单张近 1MB），联系人一多就爆。
    private fun decodeCover(path: String, reqW: Int = 168, reqH: Int = 224): android.graphics.Bitmap? {
        val key = "$path@${reqW}x$reqH"
        coverCache.get(key)?.let { return it }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >=
                maxOf(reqW, reqH)) sample *= 2
            val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
            })
            // 大图不进缓存：一张就挤掉全部头像，之后每轮重建都要重解头像
            if (bmp != null && bmp.byteCount <= 512 * 1024) coverCache.put(key, bmp)
            bmp
        } catch (_: OutOfMemoryError) {
            coverCache.evictAll(); logMem("decodeOOM"); null
        } catch (_: Throwable) { null }
    }

    // 已下载视频的封面兜底：缩略图没下到/格式解不了时，从本地视频抽一帧。
    // 缩到显示尺寸再进缓存，不然整帧太大不进缓存、每次重建都重抽。
    private fun decodeVideoFrame(path: String, reqW: Int, reqH: Int): android.graphics.Bitmap? {
        if (path.isEmpty() || !java.io.File(path).exists()) return null
        val key = "$path@frame${reqW}x$reqH"
        coverCache.get(key)?.let { return it }
        var retriever: android.media.MediaMetadataRetriever? = null
        return try {
            retriever = android.media.MediaMetadataRetriever()
            retriever.setDataSource(path)
            val raw = retriever.getFrameAtTime(0,
                android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
            if (raw == null) null else {
                val scale = minOf(reqW.toFloat() / raw.width,
                    reqH.toFloat() / raw.height, 1f)
                val bmp = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(
                    raw, (raw.width * scale).toInt().coerceAtLeast(1),
                    (raw.height * scale).toInt().coerceAtLeast(1), true) else raw
                if (bmp !== raw) raw.recycle()
                if (bmp.byteCount <= 512 * 1024) coverCache.put(key, bmp)
                bmp
            }
        } catch (_: Throwable) { null } finally {
            try { retriever?.release() } catch (_: Throwable) {}
        }
    }

    // 气泡封面：视频/动图/视频消息的 localPath 是视频文件本身，
    // 拿它当图片解必然失败——旧版 localPath 非空就不再看 thumbPath，
    // 播放/下载完封面就变灰占位。按类型排候选、逐个试，解出哪个用哪个：
    // 图片/静态贴纸优先原图，其余优先缩略图，视频最后抽帧兜底。
    private fun mediaCoverBmp(m: ChatMsg, reqW: Int, reqH: Int): android.graphics.Bitmap? {
        val candidates = if (m.kind == "photo" ||
            (m.kind == "sticker" && m.mimeType == "image/webp"))
            listOf(m.localPath, m.thumbPath)
        else listOf(m.thumbPath, m.localPath)
        for (path in candidates.distinct()) {
            if (path.isEmpty()) continue
            decodeCover(path, reqW, reqH)?.let { return it }
        }
        if (m.kind in setOf("video", "animation", "videonote") ||
            (m.kind == "document" && m.mimeType.startsWith("video/")))
            return decodeVideoFrame(m.localPath, reqW, reqH)
        return null
    }

    private fun color(attr: Int, fallback: Int = Color.BLACK): Int =
        MaterialColors.getColor(this, attr, fallback)
    private val cPrimary get() = color(com.google.android.material.R.attr.colorPrimary)
    private val cOnPrimary get() = color(com.google.android.material.R.attr.colorOnPrimary, Color.WHITE)
    private val cOnPrimaryContainer get() = color(com.google.android.material.R.attr.colorOnPrimaryContainer)
    private val cPrimaryContainer get() = color(com.google.android.material.R.attr.colorPrimaryContainer)
    private val cSecondaryContainer get() = color(com.google.android.material.R.attr.colorSecondaryContainer)
    private val cOnSecondaryContainer get() = color(com.google.android.material.R.attr.colorOnSecondaryContainer)
    private val cSurface get() = color(com.google.android.material.R.attr.colorSurface, Color.WHITE)
    private val cOnSurface get() = color(com.google.android.material.R.attr.colorOnSurface)
    private val cOnSurfaceVariant get() = color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
    private val cOutlineVariant get() = color(com.google.android.material.R.attr.colorOutlineVariant, Color.LTGRAY)
    private val cSurfaceContainerLow get() = color(com.google.android.material.R.attr.colorSurfaceContainerLow, Color.WHITE)
    private val cSurfaceContainer get() = color(com.google.android.material.R.attr.colorSurfaceContainer, Color.WHITE)
    private val cError get() = color(com.google.android.material.R.attr.colorError, Color.rgb(179, 38, 30))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        // 系统导航栏与页面底色一致，避免胶囊下面横一条白条挡住胶囊；
        // 关掉系统给导航栏加的对比度衬底（手势条区域会被刷成另一块颜色）
        window.navigationBarColor = color(android.R.attr.colorBackground, Color.WHITE)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }
        onBackPressedDispatcher.addCallback(this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!goBack()) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            })
        tg = TgClient.obtain(this, this)
// Activity 重建时从单例恢复已有状态，别把已登录界面打回「登录/正在连接」
authState = tg.authState; meName = tg.meName; authHint = tg.lastAuthHint
connState = tg.connState; syncState = tg.syncState
folders = tg.currentFolders()
val (cg, cc, cbots) = tg.currentContacts()
contactGroups = cg; contactChannels = cc; contactBots = cbots
contactPrivates = tg.currentPrivates()
chatFolders = tg.currentChatFolders()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        }
        // 顶栏：标题居中，右侧搜索 + 添加图标按钮（Muse App 风格）
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(16), dp(12), dp(2))
        }
        headerBack = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            contentDescription = "返回"
            setBackgroundResource(android.R.drawable.list_selector_background)
            imageTintList = ColorStateList.valueOf(cOnSurface)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            visibility = View.INVISIBLE
            setOnClickListener { goBack() }
        }
        header.addView(headerBack)
        headerLeftSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        header.addView(headerLeftSpacer)
        headerTitle = TextView(this).apply {
            text = "聊天"
            gravity = Gravity.CENTER
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setTextColor(cOnSurface)
            // 顶部名字只显示一行，超出自动缩小字体（不换行、不截断撑高顶栏）
            maxLines = 1
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        fitTitleText(headerTitle)
        header.addView(headerTitle)
        fun iconBtn(res: Int, desc: String, onClick: () -> Unit) =
            ImageButton(this).apply {
                setImageResource(res)
                contentDescription = desc
                setBackgroundResource(android.R.drawable.list_selector_background)
                imageTintList = ColorStateList.valueOf(cOnSurface)
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                setOnClickListener { onClick() }
            }
        headerSearchBtn = iconBtn(R.drawable.ic_search, "搜索") {
            searchBar.visibility = if (searchBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (searchBar.visibility == View.GONE && searchQuery.isNotEmpty()) {
                searchBar.editText?.setText("")
                searchQuery = ""; render()
            }
        }
        header.addView(headerSearchBtn)
        // 加号：联系人页是新建群组/频道/聊天文件夹，其余页是添加文件夹说明；
        // 聊天页不显示加号（updateHeaderButtons 控制）
        headerAddBtn = iconBtn(R.drawable.ic_add, "添加") {
            if (tab == 1) {
                showCreateMenu()
            } else {
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("添加文件夹")
                    .setMessage("去 Telegram「小鹿网盘」频道发一条封面+标题+标签，资源发到留言区，这里实时同步出现。")
                    .setPositiveButton("打开频道") { _, _ ->
                        openLink("https://t.me/c/${-TgClient.CHANNEL_ID - 1000000000000}")
                    }
                    .setNegativeButton("知道了", null)
                    .show()
            }
        }
        header.addView(headerAddBtn)
        root.addView(header)
        // 搜索栏（默认隐藏，点搜索图标展开）
        val (searchLayout, searchEdit) = input("搜索账号或聊天记录")
        searchBar = searchLayout.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(18); rightMargin = dp(18); bottomMargin = dp(8)
            }
        }
        searchEdit.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) {
                searchQuery = e?.toString()?.trim() ?: ""
                openFolderId = null
                folderLimit = 30; contactLimit = 100
                // 聊天页搜索走全局三段（未添加/已添加/聊天记录），防抖 350ms
                searchDebounce?.let { ui.removeCallbacks(it) }
                if (tab == 0 && !showFolders && searchQuery.isNotEmpty()) {
                    val q = searchQuery
                    searchDebounce = Runnable { tg.searchGlobal(q) }
                    ui.postDelayed(searchDebounce!!, 350)
                }
                scheduleRender(250)
            }
            override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
        })
        root.addView(searchBar)
        mainPageScroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            isFillViewport = true
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        }
        mainContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 微信列表：行直接贴底色，左右边距由行自己控制（头像距左 16dp）
            setPadding(0, dp(4), 0, dp(24))
        }
        mainPageScroll.addView(mainContent)
        // pager 承载推挤翻页：旧页截图在上层跟手推出，新页在下层推入
        mainPager = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        }
        mainPager.addView(mainPageScroll)
        mainPageScroll.setOnScrollChangeListener { _, _, _, _, _ ->
            lastScrollMs = System.currentTimeMillis()
        }
        content = mainContent; pageScroll = mainPageScroll; pager = mainPager
        // 聊天页（单独一页）：自有顶栏（左返回+居中单行标题）、固定高状态行、
        // 自有滚动区、底部输入框；与主页面的导航胶囊互不影响高度。
        chatPageScroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            isFillViewport = true
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        }
        chatContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(24))
        }
        chatPageScroll.addView(chatContent)
        chatPager = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        }
        chatPager.addView(chatPageScroll)
        // 右下圆形下箭头：不在最新消息处时出现，未读数角标在右上角
        jumpLatestBadge = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minWidth = dp(20); minHeight = dp(20)
            setPadding(dp(5), 0, dp(5), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.rgb(250, 81, 81))
            }
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(-2, dp(20)).apply {
                gravity = Gravity.TOP or Gravity.END
            }
        }
        jumpLatestBtn = FrameLayout(this).apply {
            visibility = View.GONE
            elevation = dp(6).toFloat()
            layoutParams = FrameLayout.LayoutParams(dp(56), dp(56)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                rightMargin = dp(16); bottomMargin = dp(16)
            }
            addView(ImageButton(this@MainActivity).apply {
                setImageResource(R.drawable.ic_arrow_down)
                contentDescription = "拉到最新消息"
                imageTintList = ColorStateList.valueOf(cOnSurface)
                setPadding(dp(13), dp(13), dp(13), dp(13))
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(cSurface)
                    setStroke(maxOf(1, dp(1)), cOutlineVariant)
                }
                layoutParams = FrameLayout.LayoutParams(dp(50), dp(50)).apply {
                    gravity = Gravity.BOTTOM or Gravity.START
                }
                setOnClickListener {
                    val cid = openChatId ?: return@setOnClickListener
                    if (displayedPageKey != "chat:$cid") return@setOnClickListener
                    chatHoldAnchor = null; chatHoldBottom = false
                    val dividerTop = if (!chatDividerConsumed &&
                        chatNewDividerChatId == cid && chatNewDividerMsgId > 0)
                        newDividerTop(chatContent) else null
                    // 第一下：还在分割线上面就先定位到新消息分割线；
                    // 已到/过了分割线（或没有分割线、已消费）再点才到底部。
                    if (dividerTop != null &&
                        chatPageScroll.scrollY < dividerTop - dp(80)) {
                        val gen = scrollGen
                        chatPageScroll.post {
                            if (gen != scrollGen || openChatId != cid ||
                                displayedPageKey != "chat:$cid") return@post
                            val top = newDividerTop(chatContent) ?: return@post
                            chatPageScroll.smoothScrollTo(
                                0, maxOf(0, top - dp(12)))
                        }
                        updateJumpLatestBtn()
                        return@setOnClickListener
                    }
                    pendingNewMsgs = 0
                    markChatDividerConsumed()
                    chatAtBottom = true
                    val gen = scrollGen
                    pageScroll.post {
                        // 已离开这个会话就作废，别把上一级列表平滑滚到底
                        if (gen != scrollGen || displayedPageKey != "chat:$cid" ||
                            openChatId != cid) return@post
                        pageScroll.smoothScrollTo(0, content.height)
                        chatMsgs.maxOfOrNull { it.id }?.let {
                            persistChatLastSeen(cid, it)
                        }
                    }
                    updateJumpLatestBtn()
                }
            })
            addView(jumpLatestBadge)
        }
        chatPager.addView(jumpLatestBtn)
        chatPageScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            lastScrollMs = System.currentTimeMillis()
            val cid = openChatId
            // 只认当前真正显示的聊天页：切走后残余滚动事件不许改聊天状态，
            // 更不许把上一级列表的位置记成聊天位置。
            if (cid != null && displayedPageKey == "chat:$cid") {
                val maxY = maxOf(0, chatContent.height - chatPageScroll.height)
                // 初始加载期内容还没补齐，高度判断不可靠，底部状态由锚定模式决定
                if (!chatHistoryLoading) {
                    chatAtBottom = scrollY >= maxY - dp(48)
                }
                if (chatAtBottom && !chatHistoryLoading) {
                    if (pendingNewMsgs != 0) pendingNewMsgs = 0
                    // 真正滚到底才算看完新消息：分割线保留显示，
                    // 但箭头之后直达底部，不再先跳分割线
                    if (chatNewDividerChatId == cid) markChatDividerConsumed()
                    chatMsgs.maxOfOrNull { it.id }?.let { lastId ->
                        persistChatLastSeen(cid, lastId)
                    }
                }
                // 用户自己滚动时实时更新记住的锚点（内存），离开时再持久化；
                // 锚定期程序滚动不覆盖锚点。
                if (chatHoldAnchor == null && !chatHoldBottom) {
                    currentChatAnchor(cid)?.let { chatAnchors[cid] = it }
                }
                updateJumpLatestBtn()
            }
        }
        root.addView(mainPager)
        // 单聊天页输入框：放在底部导航胶囊上面，发送按钮在输入框里面右侧。
        // 输入框不在 content 里，消息刷新重建界面不会把正在打的字清掉。
        chatInputEdit = EditText(this).apply {
            hint = "发消息…"
            textSize = 16f
            setTextColor(cOnSurface)
            setHintTextColor(cOnSurfaceVariant)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 4
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setPadding(dp(18), dp(12), dp(58), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(cSurface)
                setStroke(maxOf(1, dp(1)), cOutlineVariant)
            }
            layoutParams = FrameLayout.LayoutParams(-1, -2)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                    sendChatText(); true
                } else false
            }
        }
        val sendBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_menu_send)
            contentDescription = "发送"
            setColorFilter(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(cPrimary)
            }
            setPadding(dp(9), dp(9), dp(9), dp(9))
            layoutParams = FrameLayout.LayoutParams(dp(40), dp(40)).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                rightMargin = dp(5)
            }
            setOnClickListener { sendChatText() }
        }
        val inputFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            addView(chatInputEdit)
            addView(sendBtn)
        }
        chatInputBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(14))
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
            addView(inputFrame)
        }
        // 未加入预览的底部加入按钮（替代输入框，加入成功后换回输入框/
        // 非管理员频道无输入框）
        joinBtn = TextView(this).apply {
            text = "加入频道"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(cPrimary)
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            isClickable = true; isFocusable = true
            setOnClickListener { onJoinPreview() }
        }
        joinBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(8), dp(14), dp(14))
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
            addView(joinBtn)
        }
        // 底部导航：Muse 悬浮胶囊白底，图标+文字，选中项灰色胶囊底
        // 单聊天页不显示导航胶囊，只留输入框（renderInternal 里切 visibility）
        navWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // 不裁剪子视图：胶囊阴影和选中跳动动画不被切掉
            clipChildren = false
            clipToPadding = false
            setPadding(dp(18), dp(10), dp(18), dp(16))
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        }
        nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(32).toFloat()
                setColor(cSurface)
            }
            elevation = dp(6).toFloat()
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val navDefs = listOf(
            Triple(R.drawable.ic_chat, "聊天", 0),
            Triple(R.drawable.ic_contacts, "联系人", 1),
            Triple(R.drawable.ic_settings, "设置", 3)
        )
        for ((iconRes, label, idx) in navDefs) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(7), dp(4), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                isClickable = true; isFocusable = true
                setOnClickListener {
                    val dir = tabOrder.indexOf(idx).compareTo(tabOrder.indexOf(tab))
                    switchTab(idx, dir)
                }
            }
            item.addView(ImageView(this).apply {
                setImageResource(iconRes)
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            })
            item.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
                setPadding(0, dp(2), 0, 0)
            })
            navItems.add(item)
            nav.addView(item)
        }
        navWrap.addView(nav)
        // 右侧独立圆形按钮：发现（像 Muse 灵感圆钮）
        val discoverBtn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                leftMargin = dp(12)
            }
            elevation = dp(6).toFloat()
            isClickable = true; isFocusable = true
            setOnClickListener {
                val dir = tabOrder.indexOf(2).compareTo(tabOrder.indexOf(tab))
                switchTab(2, dir)
            }
        }
        discoverBtn.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_discover)
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        })
        discoverBtn.addView(TextView(this).apply {
            text = "发现"
            gravity = Gravity.CENTER
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
            setPadding(0, dp(2), 0, 0)
        })
        navItems.add(discoverBtn)
        navWrap.addView(discoverBtn)
        root.addView(navWrap)
        mainRoot = root
        // 组装聊天单独页并盖在主页面之上（默认隐藏，进聊天整页推入）
        val chatHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(16), dp(12), dp(2))
        }
        chatHeader.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            contentDescription = "返回"
            setBackgroundResource(android.R.drawable.list_selector_background)
            imageTintList = ColorStateList.valueOf(cOnSurface)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener { goBack() }
        })
        chatTitle = TextView(this).apply {
            text = "消息"
            gravity = Gravity.CENTER
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setTextColor(cOnSurface)
            maxLines = 1
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        fitTitleText(chatTitle)
        chatHeader.addView(chatTitle)
        chatHeader.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        })
        chatRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            addView(chatHeader)
            addView(chatPager)
            addView(joinBar)
            addView(chatInputBar)
        }
        // 组装评论单独页并盖在聊天页之上（默认隐藏，点「评论」整页推入）
        threadScroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            isFillViewport = true
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        }
        threadContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(24))
        }
        threadScroll.addView(threadContent)
        threadPager = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        }
        threadPager.addView(threadScroll)
        // 评论页右下下箭头：不在最新评论处时出现，带新评论数角标
        threadJumpBadge = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minWidth = dp(20); minHeight = dp(20)
            setPadding(dp(5), 0, dp(5), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.rgb(250, 81, 81))
            }
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(-2, dp(20)).apply {
                gravity = Gravity.TOP or Gravity.END
            }
        }
        threadJumpBtn = FrameLayout(this).apply {
            visibility = View.GONE
            elevation = dp(6).toFloat()
            layoutParams = FrameLayout.LayoutParams(dp(56), dp(56)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                rightMargin = dp(16); bottomMargin = dp(16)
            }
            addView(ImageButton(this@MainActivity).apply {
                setImageResource(R.drawable.ic_arrow_down)
                contentDescription = "拉到最新评论"
                imageTintList = ColorStateList.valueOf(cOnSurface)
                setPadding(dp(13), dp(13), dp(13), dp(13))
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(cSurface)
                    setStroke(maxOf(1, dp(1)), cOutlineVariant)
                }
                layoutParams = FrameLayout.LayoutParams(dp(50), dp(50)).apply {
                    gravity = Gravity.BOTTOM or Gravity.START
                }
                setOnClickListener {
                    if (openThreadMsgId == null) return@setOnClickListener
                    val dividerTop = if (!threadDividerConsumed &&
                        threadNewDividerMsgId > 0)
                        newDividerTop(threadContent) else null
                    // 同聊天页：第一下先定位新评论分割线，再点到底部
                    if (dividerTop != null &&
                        threadScroll.scrollY < dividerTop - dp(80)) {
                        threadScroll.smoothScrollTo(
                            0, maxOf(0, dividerTop - dp(12)))
                        updateThreadJumpBtn()
                        return@setOnClickListener
                    }
                    threadPendingNew = 0
                    threadDividerConsumed = true
                    threadAtBottom = true
                    threadScroll.smoothScrollTo(0, threadContent.height)
                    updateThreadJumpBtn()
                }
            })
            addView(threadJumpBadge)
        }
        threadPager.addView(threadJumpBtn)
        threadScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            lastScrollMs = System.currentTimeMillis()
            if (openThreadMsgId != null &&
                displayedPageKey?.startsWith("thread:") == true) {
                val maxY = maxOf(0, threadContent.height - threadScroll.height)
                threadAtBottom = scrollY >= maxY - dp(48)
                if (threadAtBottom) {
                    threadPendingNew = 0
                    threadDividerConsumed = true
                }
                updateThreadJumpBtn()
            }
        }
        val threadHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(16), dp(12), dp(2))
        }
        threadHeader.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            contentDescription = "返回"
            setBackgroundResource(android.R.drawable.list_selector_background)
            imageTintList = ColorStateList.valueOf(cOnSurface)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener { goBack() }
        })
        threadTitle = TextView(this).apply {
            text = "评论"
            gravity = Gravity.CENTER
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setTextColor(cOnSurface)
            maxLines = 1
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        fitTitleText(threadTitle)
        threadHeader.addView(threadTitle)
        threadHeader.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        })
        // 评论输入框：发送按钮在框内右侧，和聊天页同款
        threadInputEdit = EditText(this).apply {
            hint = "发表评论…"
            textSize = 16f
            setTextColor(cOnSurface)
            setHintTextColor(cOnSurfaceVariant)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 4
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setPadding(dp(18), dp(12), dp(58), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(cSurface)
                setStroke(maxOf(1, dp(1)), cOutlineVariant)
            }
            layoutParams = FrameLayout.LayoutParams(-1, -2)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                    sendCommentText(); true
                } else false
            }
        }
        val threadSendBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_menu_send)
            contentDescription = "发送评论"
            setColorFilter(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(cPrimary)
            }
            setPadding(dp(9), dp(9), dp(9), dp(9))
            layoutParams = FrameLayout.LayoutParams(dp(40), dp(40)).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                rightMargin = dp(5)
            }
            setOnClickListener { sendCommentText() }
        }
        val threadInputFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            addView(threadInputEdit)
            addView(threadSendBtn)
        }
        val threadInputBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(14))
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
            addView(threadInputFrame)
        }
        threadRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            addView(threadHeader)
            addView(threadPager)
            addView(threadInputBar)
        }
        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
            addView(mainRoot, FrameLayout.LayoutParams(-1, -1))
            addView(chatRoot)
            addView(threadRoot)
        }
        rootView = rootFrame
        setContentView(rootFrame)
        render()
        try { tg.start() } catch (e: Throwable) {
            toast("Telegram 启动失败：${e.javaClass.simpleName} ${e.message}")
            logCrash(e)
        }
        lastCrash()?.let { toast("上次闪退，详情在设置里") }
        // 启动检查更新稍延迟：等界面落稳、窗口拿到焦点再弹，
        // 旧版 onCreate 里立刻查，弹窗刚出来就被重建/触摸带没了，闪一下就没。
        ui.postDelayed({ checkUpdate(false) }, 900)
    }

    // ---------- 崩溃日志：写 filesDir/crash.log，下次打开在设置里可见 ----------
    private fun installCrashLogger() {
        if (crashLoggerInstalled) return
        crashLoggerInstalled = true
        val appCtx = applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                File(appCtx.filesDir, "crash.log").writeText(
                    java.util.Date().toString() + "\n" +
                    android.util.Log.getStackTraceString(e).take(4000))
            } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }
    private fun logCrash(e: Throwable) {
        try {
            File(filesDir, "crash.log").writeText(
                java.util.Date().toString() + " " +
                try { memSnapshot() } catch (_: Throwable) { "" } + "\n" +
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

    // 顶部不再放连接/同步状态栏：文字长短和进度条显隐都会让整页重新布局，
    // 启动时还疑似把更新弹窗顶闪没。状态只存字段，设置页「连接状态」里看。
    private fun updateStatus() {
        statusText = when {
            syncState.isNotBlank() -> syncState
            authState == "READY" ->
                "已登录${if (meName.isNotBlank()) " $meName" else ""} · 连接：$connState · 网络：${tg.networkDesc()}"
            authState == "WAIT_PHONE" -> "登录 Telegram 后直连频道 · 连接：$connState · 网络：${tg.networkDesc()}"
            authState == "WAIT_CODE" -> authHint.ifBlank { "请输入验证码" } + " · 连接：$connState"
            authState == "WAIT_PASSWORD" -> "请输入两步验证密码 · 连接：$connState"
            else -> "Telegram $authState · 连接：$connState · 网络：${tg.networkDesc()}"
        }
        if (tab == 3 && openChatId == null) scheduleRender(800)
    }

    // ---------- TgClient.Callback ----------
    override fun onAuth(state: String, hint: String) {
        ui.post {
            authState = state
            if (state == "READY") { meName = hint; tg.loadContacts(); logMem("ready") } else authHint = hint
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
            logMem("folders")
            // 聊天/评论页盖在上面时文件夹同步不许重建气泡，返回时再刷
            if (openChatId == null && openThreadMsgId == null) scheduleRender(200)
        }
    }

    override fun onContacts(
        groups: List<ContactEntry>, channels: List<ContactEntry>,
        bots: List<ContactEntry>, privates: List<ContactEntry>
    ) {
        ui.post {
            contactGroups = groups; contactChannels = channels
            contactBots = bots; contactPrivates = privates
            logMem("contacts")
            if ((tab == 0 || tab == 1) && openChatId == null &&
                openThreadMsgId == null) scheduleRender()
        }
    }

    override fun onSearchResults(
        query: String, notJoined: List<ContactEntry>,
        joined: List<ContactEntry>, messages: List<SearchMessageHit>, error: String?
    ) {
        ui.post {
            if (query != searchQuery) return@post
            searchResultQuery = query
            searchNotJoined = notJoined
            searchJoined = joined
            searchMessages = messages
            searchError = error
            if (tab == 0 && openChatId == null) scheduleRender(60, urgent = true)
        }
    }

    override fun onCreated(kind: String, chatId: Long, name: String) {
        ui.post {
            toast("${kind}「$name」已创建")
            if (chatId != 0L) {
                tab = 0; contactsSection = null; showFolders = false
                openFolderId = null
                enterChat(chatId, name)
            } else {
                scheduleRender(300)
            }
        }
    }

    override fun onChatFolders(folders: List<ChatFolderEntry>) {
        ui.post {
            chatFolders = folders
            if (tab == 1 && openChatId == null && openThreadMsgId == null)
                scheduleRender()
        }
    }

    override fun onChatFolderChats(folderId: Int, entries: List<ContactEntry>) {
        ui.post {
            chatFolderChats[folderId] = entries
            chatFolderLoading.remove(folderId)
            if (tab == 1 && contactsSection == "chatfolder:$folderId" &&
                openChatId == null) scheduleRender()
        }
    }

    // 新消息实时更新：联系人页未读数/最后消息预览刷新（打开的历史页走 onChatHistory）
    override fun onChatUpdated(chatId: Long) {
        ui.post {
            if ((tab == 0 || tab == 1) && openChatId == null) scheduleRender(300)
            else if (openChatId == chatId) updateInputBarVisibility()
        }
    }

    override fun onChatHistory(chatId: Long, msgs: List<ChatMsg>, loadComplete: Boolean) {
        ui.post {
            if (openChatId != chatId) return@post
            if (openThreadMsgId != null) {
                // 正在看评论：频道新帖只更新缓存，返回时再显示，
                // 别把评论页的滚动/角标状态带乱
                chatMsgs = msgs
                chatMsgCache[chatId] = msgs
                resolveChatDivider(chatId, msgs, loadComplete)
                return@post
            }
            val initial = historyLoadedForChatId != chatId
            if (initial) {
                historyLoadedForChatId = chatId
                val savedAnchor = chatAnchorOf(chatId)
                if (savedAnchor != null) {
                    // 上次停哪这次还在哪，不强制拉最新；之后的新消息数进角标。
                    // 加载期锚住这条消息，分批前插旧消息时视口不动。
                    chatHoldAnchor = savedAnchor
                    chatHoldBottom = false
                    chatAtBottom = false
                } else {
                    // 从没看过这个会话：锚住最新一条在底部，历史往上补齐，
                    // 视口里的最新消息不动，不是一批批往下滚。
                    chatHoldAnchor = null
                    chatHoldBottom = true
                    chatAtBottom = true
                    pendingNewMsgs = 0
                }
            }
            chatHistoryLoading = !loadComplete
            if (!initial && chatHoldAnchor == null && !chatHoldBottom) {
                // 没锚定时（加载完成后，或用户碰屏幕接管了滚动）的新消息/编辑：
                // 历史分页是往前面插旧消息，不是尾部
                // 新消息，别误算未读角标；不在底部时靠高度差补偿滚动位置。
                // 加载期的批次不走这里，锚定逻辑负责保持视口不动，
                // 更不能拿首批一两条的高度判断「在不在底部」。
                val prepended = if (prevFirstMsgId != 0L)
                    msgs.indexOfFirst { it.id == prevFirstMsgId }.coerceAtLeast(0) else 0
                if (prepended > 0) {
                    if (chatAtBottom) scrollChatBottom = true
                    else pendingPrependAdjust = true
                }
                val delta = msgs.size - prevChatMsgCount - prepended
                if (delta > 0) {
                    val newOnes = msgs.takeLast(delta)
                    if (chatAtBottom || newOnes.any { it.outgoing }) {
                        // 在底部（或自己发的）才跟到最新
                        scrollChatBottom = true
                        pendingNewMsgs = 0
                        markChatDividerConsumed()
                    } else {
                        // 正在看旧消息：不打扰，角标计数，分割线定在
                        // 第一批新消息的第一条，箭头先定位它、再到底部
                        val firstNew = newOnes.firstOrNull { !it.outgoing }
                        if (firstNew != null &&
                            !(chatNewDividerChatId == chatId &&
                                chatNewDividerMsgId > 0 &&
                                !chatDividerConsumed)) {
                            chatNewDividerChatId = chatId
                            chatNewDividerMsgId = firstNew.id
                            storeChatDivider(chatId, firstNew.id)
                            chatDividerConsumed = false
                        }
                        pendingNewMsgs += newOnes.count { !it.outgoing }
                    }
                }
            }
            prevChatMsgCount = msgs.size
            prevFirstMsgId = msgs.firstOrNull()?.id ?: 0L
            chatMsgs = msgs
            chatMsgCache[chatId] = msgs
            resolveChatDivider(chatId, msgs, loadComplete)
            while (chatMsgCache.size > 8) {
                chatMsgCache.remove(chatMsgCache.keys.first())
            }
            chatLoading = false
            if (loadComplete && msgs.isEmpty()) {
                chatHoldAnchor = null; chatHoldBottom = false
            }
            scheduleRender(60, urgent = true)
        }
    }

    override fun onComments(
        chatId: Long, msgId: Long, msgs: List<ChatMsg>,
        loadComplete: Boolean, error: String?
    ) {
        ui.post {
            if (openThreadChatId != chatId || openThreadMsgId != msgId) return@post
            if (error != null) {
                // 延迟失败回调不许关掉已有评论/明明有评论数的页：
                // 评论拉到了过几秒又被弹退出就是这个竞态。
                if (threadMsgs.isNotEmpty() || (threadRootMsg?.replyCount ?: 0) > 0) {
                    toast(error)
                    threadLoading = false
                    scheduleRender(60, urgent = true)
                } else {
                    toast(error)
                    finishExitThread()
                }
                return@post
            }
            val delta = msgs.size - threadMsgs.size
            threadMsgs = msgs
            threadLoading = !loadComplete
            if (delta > 0) {
                val newOnes = msgs.takeLast(delta)
                if (threadAtBottom || newOnes.any { it.outgoing }) {
                    threadScrollBottom = true
                    threadPendingNew = 0
                    threadDividerConsumed = true
                } else {
                    // 正在看旧评论：不打扰，角标计数，分割线定在第一条
                    // 新评论，箭头先定位它、再到底部
                    val firstNew = newOnes.firstOrNull { !it.outgoing }
                    if (firstNew != null &&
                        !(threadNewDividerMsgId > 0 &&
                            !threadDividerConsumed)) {
                        threadNewDividerMsgId = firstNew.id
                        threadDividerConsumed = false
                    }
                    threadPendingNew += newOnes.count { !it.outgoing }
                }
            }
            scheduleRender(60, urgent = true)
        }
    }

    override fun onFiles(folder: Folder) {
        ui.post {
            if (dramaOverlay != null && folder.msgId == dramaFolderId &&
                dramaWaitingFolderId == folder.msgId) {
                dramaWaitingFolderId = 0
                playDrama(folder, resume = true)
            }
            if (openChatId == null && openThreadMsgId == null &&
                (openFolderId == folder.msgId || tab == 0 || tab == 2)) scheduleRender(600)
        }
    }

    override fun onSync(state: String) {
        ui.post {
            syncState = state
            updateStatus()
            if (state.startsWith("同步完成") || state.startsWith("同步失败") ||
                state.startsWith("同步超时")) {
                logMem("syncEnd")
                ui.postDelayed({
                    if (syncState == state) { syncState = ""; updateStatus() }
                }, 6000)
            }
            if (tab == 3 || folders.isEmpty()) scheduleRender()
        }
    }

    override fun onFile(fileId: Int, path: String, downloaded: Long, size: Long, completed: Boolean) {
        ui.post {
            // 只认当前真正显示的那一页：底下页面（聊天页下的联系人、
            // 评论页下的频道消息）的文件回调只更新数据，不许触发重建——
            // 旧版不管在哪页、哪个文件完成都全量重建当前气泡，
            // 滚动时头像/缩略图接连完成就是气泡一闪一闪重叠。
            var visibleChanged = false
            fun touchMsg(m: ChatMsg, visible: Boolean) {
                if (m.fileId == fileId) {
                    m.downloaded = downloaded
                    if (completed && path.isNotEmpty()) {
                        m.localPath = path; m.downloading = false
                    }
                    if (visible) visibleChanged = true
                }
                if (m.thumbFileId == fileId && completed && path.isNotEmpty()) {
                    m.thumbPath = path; if (visible) visibleChanged = true
                }
                if (m.senderPhotoFileId == fileId && completed && path.isNotEmpty()) {
                    m.senderPhotoPath = path; if (visible) visibleChanged = true
                }
            }
            val chatVisible = openThreadMsgId == null && openChatId != null
            for (m in chatMsgs) touchMsg(m, chatVisible)
            val threadVisible = openThreadMsgId != null
            threadRootMsg?.let { touchMsg(it, threadVisible) }
            for (m in threadMsgs) touchMsg(m, threadVisible)
            val mainVisible = openChatId == null && openThreadMsgId == null
            for (e in contactPrivates + contactGroups + contactChannels + contactBots) {
                if (e.photoFileId == fileId && completed && path.isNotEmpty()) {
                    e.photoPath = path
                    if (mainVisible && tab == 1) visibleChanged = true
                }
            }
            for (f in folders) {
                if (f.coverFileId == fileId && completed && path.isNotEmpty()) {
                    f.coverPath = path
                    if (mainVisible) visibleChanged = true
                }
                for (file in f.files) {
                    if (file.fileId == fileId) {
                        file.downloaded = downloaded
                        if (completed && path.isNotEmpty()) {
                            file.localPath = path; file.downloading = false
                        }
                        if (mainVisible && openFolderId == f.msgId) visibleChanged = true
                    }
                    if (file.thumbFileId == fileId && completed && path.isNotEmpty()) {
                        file.thumbPath = path
                        if (mainVisible && openFolderId == f.msgId) visibleChanged = true
                    }
                }
            }
            // 查看器正看的这张原图/缩略图下完了：立刻换上，
            // 旧版只认原图，缩略图后到时查看器一直黑屏等原图
            val viewing = viewerItems.getOrNull(viewerIndex)
            if (viewerOverlay != null && completed && path.isNotEmpty() &&
                viewing != null &&
                (viewing.fileId == fileId || viewing.thumbFileId == fileId)) {
                showViewerImage(preserveTransform = true)
            }
            if (visibleChanged) {
                val now = System.currentTimeMillis()
                if (completed || now - lastFileRenderMs > 800) {
                    lastFileRenderMs = now
                    scheduleRender(if (completed) 500 else 150)
                }
            }
        }
    }

    override fun onError(msg: String) {
        ui.post {
            toast(msg)
        }
    }

    override fun onConnection(state: String) {
        ui.post {
            connState = state
            updateStatus()
            if (tab == 3) scheduleRender(800)
        }
    }

    // ---------- Material 3 组件小工厂 ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, style: Int, colorInt: Int = cOnSurface): TextView =
        TextView(this).apply {
            text = s
            setTextAppearance(style)
            setTextColor(colorInt)
        }

    private fun card(onClick: (() -> Unit)? = null): MaterialCardView =
        MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            strokeWidth = dp(1)
            setStrokeColor(cOutlineVariant)
            setCardBackgroundColor(cSurface)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(14)
            }
            if (onClick != null) {
                isClickable = true; isFocusable = true
                setOnClickListener { onClick() }
            }
        }

    // 微信列表行：无白色卡片背景，行直接在底色上；行间一条很细的白线分隔，
    // 分隔线从标题处开始（左缩进 = 16 边距 + 48 头像 + 12 间距）
    private fun divider(): View = View(this).apply {
        setBackgroundColor(Color.WHITE)
        layoutParams = LinearLayout.LayoutParams(-1, maxOf(1, dp(1) / 2)).apply {
            leftMargin = dp(76)
        }
    }

    private fun rowCard(onClick: (() -> Unit)? = null): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            if (onClick != null) {
                isClickable = true; isFocusable = true
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { onClick() }
            }
        }

    private fun tagChips(tags: List<String>): ChipGroup = ChipGroup(this).apply {
        setPadding(dp(16), 0, dp(16), 0)
        chipSpacingHorizontal = dp(8)
        chipSpacingVertical = dp(4)
        for (t in tags) addView(Chip(this@MainActivity).apply {
            text = "#$t"
            isCheckable = false; isClickable = false
            chipStrokeWidth = 0f
            chipBackgroundColor = ColorStateList.valueOf(cSecondaryContainer)
            setTextColor(cOnSecondaryContainer)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
        })
    }

    private fun input(
        hint: String,
        type: Int = InputType.TYPE_CLASS_TEXT
    ): Pair<TextInputLayout, TextInputEditText> {
        val edit = TextInputEditText(this).apply { inputType = type }
        val layout = TextInputLayout(this).apply {
            this.hint = hint
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_FILLED
            boxBackgroundColor = cSurface
            val r = dp(14).toFloat()
            setBoxCornerRadii(r, r, r, r)
            if (type and InputType.TYPE_TEXT_VARIATION_PASSWORD != 0) {
                endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(14)
            }
            addView(edit)
        }
        return layout to edit
    }

    private enum class BtnKind { FILLED, TONAL, OUTLINED, TEXT }

    private fun buttonContext(kind: BtnKind): Context = when (kind) {
        BtnKind.FILLED -> this
        BtnKind.TONAL -> ContextThemeWrapper(
            this, com.google.android.material.R.style.Widget_Material3_Button_TonalButton)
        BtnKind.OUTLINED -> ContextThemeWrapper(
            this, com.google.android.material.R.style.Widget_Material3_Button_OutlinedButton)
        BtnKind.TEXT -> ContextThemeWrapper(
            this, com.google.android.material.R.style.Widget_Material3_Button_TextButton)
    }

    private fun bigButton(
        label: String,
        kind: BtnKind = BtnKind.FILLED,
        iconRes: Int = 0,
        onClick: () -> Unit
    ): MaterialButton {
        return MaterialButton(buttonContext(kind)).apply {
            text = label
            minHeight = dp(52)
            cornerRadius = dp(16)
            if (iconRes != 0) {
                setIconResource(iconRes)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(12)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun sectionTitle(s: String): TextView =
        text(s, com.google.android.material.R.style.TextAppearance_Material3_TitleMedium, cOnSurface).apply {
            setPadding(dp(16), dp(18), dp(16), dp(10))
        }

    private fun emptyState(iconRes: Int, s: String): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }
        col.addView(ImageView(this).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(cOnSurfaceVariant)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply { bottomMargin = dp(16) }
        })
        col.addView(text(
            s, com.google.android.material.R.style.TextAppearance_Material3_BodyLarge, cOnSurfaceVariant
        ).apply { gravity = Gravity.CENTER })
        return col
    }

    // ---------- 页面 ----------
    private fun render() {
        if (!::content.isInitialized) return
        // 同页重建先等滚动停稳：滚动中 removeAllViews 全量重建气泡，
        // 旧树摘掉、新树还没布局的那一帧与惯性滚动叠在一起，
        // 就是滚动时气泡重叠闪烁。urgent（历史批次/评论/新消息）
        // 也不许绕过——旧版 urgent 直接重建，滚动中历史批次和
        // 文件回调一到就闪；scheduleRender 里 urgent 标记还会
        // 污染已排队的普通渲染。切页（displayed 与目标不同）不等。
        if (!transitionRender && displayedPageKey != null &&
            displayedPageKey == pageKey() &&
            System.currentTimeMillis() - lastScrollMs < 260) {
            if (!renderDeferred) {
                renderDeferred = true
                ui.postDelayed({ renderDeferred = false; render() }, 140)
            }
            return
        }
        renderUrgent = false
        if (!transitionRender && (pushAnimating ||
                (swipeConsuming && swipeToTab != -1))) {
            if (!renderDeferred) {
                renderDeferred = true
                ui.postDelayed({ renderDeferred = false; render() }, 320)
            }
            return
        }
        try { renderInternal() } catch (_: OutOfMemoryError) {
            coverCache.evictAll()
            logMem("renderOOM")
            try {
                content.removeAllViews()
                content.addView(emptyState(R.drawable.ic_folder,
                    "内存不足，已清图片缓存。点底部标签重试，或在设置里看连接日志"))
            } catch (_: Throwable) {}
        }
    }

    // 切换标签时新选中项往前扑跳：上跳的同时放大（像朝屏幕扑过来），
    // 落下回缩带过冲；只在 tab 真变化时播，
    // render 因同步/头像回调频繁重跑不会反复跳
    private fun bounceNavItem(item: View) {
        item.animate().cancel()
        item.scaleX = 1f; item.scaleY = 1f; item.translationY = 0f
        val up = -dp(9).toFloat()
        val ty = android.animation.PropertyValuesHolder.ofKeyframe(
            "translationY",
            android.animation.Keyframe.ofFloat(0f, 0f),
            android.animation.Keyframe.ofFloat(0.4f, up),
            android.animation.Keyframe.ofFloat(0.75f, 0f),
            android.animation.Keyframe.ofFloat(1f, 0f)
        )
        val sx = android.animation.PropertyValuesHolder.ofKeyframe(
            "scaleX",
            android.animation.Keyframe.ofFloat(0f, 1f),
            android.animation.Keyframe.ofFloat(0.4f, 1.28f),
            android.animation.Keyframe.ofFloat(0.75f, 0.95f),
            android.animation.Keyframe.ofFloat(1f, 1f)
        )
        val sy = android.animation.PropertyValuesHolder.ofKeyframe(
            "scaleY",
            android.animation.Keyframe.ofFloat(0f, 1f),
            android.animation.Keyframe.ofFloat(0.4f, 1.28f),
            android.animation.Keyframe.ofFloat(0.75f, 0.95f),
            android.animation.Keyframe.ofFloat(1f, 1f)
        )
        android.animation.ObjectAnimator.ofPropertyValuesHolder(item, ty, sx, sy).apply {
            duration = 460
            interpolator = android.view.animation.OvershootInterpolator(1.6f)
            start()
        }
    }

    // ---------- 推挤翻页：一页推着一页走 ----------
    // 旧页截成图放上层，新页在下层；滑动时两页一起跟手，
    // 旧页被推出屏幕、新页被推入（不是淡入淡出）
    private fun renderForTransition() {
        transitionRender = true
        try { render() } finally { transitionRender = false }
    }

    // 顶部名字单行自适应：放得下用 22sp，超宽按比例缩小（下限 12sp），
    // 不换行、不省略号截断、顶栏高度不变。宽度变化时重新算。
    private fun fitTitleText(tv: TextView) {
        fun apply() {
            val avail = tv.width - tv.paddingLeft - tv.paddingRight
            if (avail <= 0 || tv.text.isNullOrEmpty()) return
            val paint = android.text.TextPaint(tv.paint)
            paint.textSize = 22f * resources.displayMetrics.scaledDensity
            val measured = paint.measureText(tv.text.toString())
            tv.textSize = if (measured > avail)
                maxOf(12f, 22f * avail / measured) else 22f
        }
        tv.addOnLayoutChangeListener { _, l, _, r, _, ol, _, orr, _ ->
            if (r - l != orr - ol) apply()
        }
        tv.post { apply() }
    }

    private fun setTitleText(tv: TextView, value: String) {
        if (tv.text.toString() == value) return
        tv.text = value
        // 文字变了重新按宽度缩放（post 等新文字量完）
        tv.post {
            val avail = tv.width - tv.paddingLeft - tv.paddingRight
            if (avail <= 0 || tv.text.isNullOrEmpty()) return@post
            val paint = android.text.TextPaint(tv.paint)
            paint.textSize = 22f * resources.displayMetrics.scaledDensity
            val measured = paint.measureText(tv.text.toString())
            tv.textSize = if (measured > avail)
                maxOf(12f, 22f * avail / measured) else 22f
        }
    }

    // 主页面顶栏标题（聊天页有自己的顶栏，不再借主页面的）
    private fun mainTitleText(): String = when {
        contactsSection != null -> when {
            contactsSection == "privates" -> "私聊"
            contactsSection == "groups" -> "群组"
            contactsSection == "channels" -> "频道"
            contactsSection!!.startsWith("chatfolder:") ->
                chatFolders.firstOrNull {
                    it.id == contactsSection!!.removePrefix("chatfolder:")
                        .toIntOrNull()
                }?.name ?: "聊天文件夹"
            else -> "Bot"
        }
        openFolderId != null ->
            folders.firstOrNull { it.msgId == openFolderId }?.title ?: "文件夹"
        showFolders -> "小鹿网盘"
        tab == 1 -> "联系人"
        tab == 2 -> "发现"
        tab == 3 -> "设置"
        else -> "聊天"
    }

    // 推挤结束只换顶栏/底栏，不全量重建整页：旧版动画落稳那一帧再
    // render() 建一遍列表/气泡，落点就卡一下。
    // 非管理员频道无发言权限：隐藏输入框（私聊/群组/Bot 照常显示）
    private fun updateInputBarVisibility() {
        if (!::chatInputBar.isInitialized) return
        val cid = openChatId
        // 未加入预览：底部是加入按钮，不给输入框
        val preview = cid != null && cid == previewJoinChatId
        if (::joinBar.isInitialized) {
            joinBar.visibility = if (preview) View.VISIBLE else View.GONE
            if (preview && !joiningPreview)
                joinBtn.text = "加入$previewJoinKind"
        }
        chatInputBar.visibility =
            if (!preview && (cid == null || !::tg.isInitialized ||
                    tg.canPostIn(cid))) View.VISIBLE else View.GONE
    }

    // 点底部加入按钮才真正加入；成功后按钮消失（群组换输入框，
    // 非管理员频道按原规则无输入框），失败留在预览页可重试
    private fun onJoinPreview() {
        val cid = previewJoinChatId ?: return
        if (joiningPreview) return
        joiningPreview = true
        joinBtn.text = "加入中…"
        val done = { ok: Boolean, msg: String? ->
            ui.post {
                joiningPreview = false
                if (isFinishing || isDestroyed) return@post
                if (ok) {
                    if (previewJoinChatId == cid) {
                        previewJoinChatId = null
                        previewInviteLink = ""
                    }
                    toast("已加入「$openChatName」")
                } else if (msg != null) toast(msg)
                updateInputBarVisibility()
            }
        }
        if (previewInviteLink.isNotEmpty()) {
            tg.joinByInviteLink(previewInviteLink) { _, status ->
                done(status == "success", when (status) {
                    "success" -> null
                    "request" -> "申请已发送，等管理员批准"
                    "declined" -> "加入被拒绝"
                    "guard" -> "需要先通过验证机器人，暂不支持"
                    else -> "加入失败，链接可能已过期"
                })
            }
        } else {
            tg.joinChat(cid) { ok ->
                done(ok, if (ok) null else "加入失败，可能需要邀请链接或管理员批准")
            }
        }
    }

    // 顶栏按钮按页：聊天页不要加号、搜索靠右贴边；联系人页不要搜索、
    // 加号是新建；设置页不要加号、留搜索（搜设置名字）。
    // 左边占位宽度跟着右边按钮数走，标题始终居中不偏。
    private fun updateHeaderButtons() {
        if (!::headerSearchBtn.isInitialized) return
        val chatListPage = tab == 0 && !showFolders && openFolderId == null
        val noAdd = chatListPage || tab == 3 || tab == 2
        headerSearchBtn.visibility =
            if (tab == 1 || tab == 2) View.INVISIBLE else View.VISIBLE
        headerAddBtn.visibility =
            if (noAdd) View.GONE else View.VISIBLE
        if (::headerLeftSpacer.isInitialized) {
            // 右边占几个按钮位，左边就补几个（返回箭头占一个）
            val rightSlots = if (noAdd) 1 else 2
            headerLeftSpacer.layoutParams =
                LinearLayout.LayoutParams(dp(44 * (rightSlots - 1)), dp(44))
        }
        if (::searchBar.isInitialized) {
            if (tab == 1 || tab == 2) searchBar.visibility = View.GONE
            else if (searchQuery.isNotEmpty()) searchBar.visibility = View.VISIBLE
            searchBar.hint = when {
                chatListPage -> "搜索账号或聊天记录"
                tab == 3 -> "搜索设置"
                else -> "搜索文件夹或标签"
            }
        }
    }

    private fun applyChromeOnly() {
        updateHeaderButtons()
        if (::headerBack.isInitialized) {
            // 主页面返回箭头只管主页面的子层级；聊天页有自己的返回按钮
            headerBack.visibility = if (contactsSection != null ||
                openFolderId != null || showFolders) View.VISIBLE else View.INVISIBLE
        }
        if (::headerTitle.isInitialized) setTitleText(headerTitle, mainTitleText())
        if (::chatTitle.isInitialized) {
            setTitleText(chatTitle, openChatName.ifBlank { "消息" })
        }
        // 导航胶囊常驻主页面、输入框常驻聊天页，两页高度互不影响，
        // 不再靠切换 visibility 换底栏（那正是重新布局跳动的根源）
        if (::navWrap.isInitialized) navWrap.visibility = View.VISIBLE
        updateInputBarVisibility()
        if (openChatId == null && !pushAnimating && ::chatRoot.isInitialized) {
            chatRoot.visibility = View.GONE
            chatRoot.translationX = 0f
            if (::mainRoot.isInitialized) {
                mainRoot.visibility = View.VISIBLE
                mainRoot.translationX = 0f
            }
        }
        if (openThreadMsgId == null && !pushAnimating && ::threadRoot.isInitialized) {
            threadRoot.visibility = View.GONE
            threadRoot.translationX = 0f
        }
        updateJumpLatestBtn()
    }

    private fun takeSnapshot(): Boolean {
        // 截图推挤只用于主页面内部（切标签/子层级返回）；聊天页整页推入推出
        if (!::mainPager.isInitialized) return false
        val w = mainPager.width; val h = mainPager.height
        if (w <= 0 || h <= 0) return false
        // 上一张截图还没清（动画被打断）先回收，别让全屏 Bitmap 一张张累积
        clearSnapshot()
        return try {
            // 半分辨率截图：推挤动画一闪而过看不出差别，内存只有全屏的 1/4
            // （全屏 RGB_565 约 5MB，进出会话反复滑就是反复分配大块）
            val bmp = android.graphics.Bitmap.createBitmap(
                maxOf(1, w / 2), maxOf(1, h / 2), android.graphics.Bitmap.Config.RGB_565)
            val canvas = android.graphics.Canvas(bmp)
            canvas.scale(0.5f, 0.5f)
            // 只画可见视口：不裁剪的话 ScrollView 里整表/50 个气泡
            // 全遍历绘制一遍，截图本身就把主线程卡住一帧。
            canvas.clipRect(0, 0, w, h)
            canvas.drawColor(color(android.R.attr.colorBackground, Color.WHITE))
            mainPageScroll.draw(canvas)
            val img = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(-1, -1)
                scaleType = ImageView.ScaleType.FIT_XY
                setImageBitmap(bmp)
            }
            // 硬件层：推挤时只平移纹理，不逐帧重绘整页内容
            img.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            mainPager.addView(img)
            snapshotView = img; snapshotBmp = bmp
            true
        } catch (_: Throwable) { false }
    }

    private fun runPendingEnterChat() {
        val pending = pendingEnterChat ?: return
        if (pushAnimating || openChatId != null) return
        pendingEnterChat = null
        enterChat(pending.first, pending.second, pending.third)
    }

    private fun clearSnapshot() {
        // 截图层彻底清掉：不只清记住的那张，mainPager 里残留的截图
        // ImageView 一并摘掉（动画被打断时残留层会盖在列表上重叠闪烁）。
        // mainPager 正常子视图只有 mainPageScroll，其余 ImageView 都是截图。
        snapshotView?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        if (::mainPager.isInitialized) {
            for (i in mainPager.childCount - 1 downTo 0) {
                val child = mainPager.getChildAt(i)
                if (child is ImageView) mainPager.removeViewAt(i)
            }
        }
        snapshotView = null
        try { snapshotBmp?.recycle() } catch (_: Throwable) {}
        snapshotBmp = null
        if (::mainPageScroll.isInitialized) {
            mainPageScroll.translationX = 0f; mainPageScroll.alpha = 1f
            mainPageScroll.setLayerType(View.LAYER_TYPE_NONE, null)
        }
        pushAnimating = false
    }

    // 子层级（联系人子列表/消息历史/文件夹详情）：顶栏左返回箭头+中间标题，
    // 右滑屏幕也可返回；页面内不再放黑色返回按钮和大标题
    // 搜索页（搜索栏展开）也算子层级：右滑/返回先退出搜索回原列表，
    // 再右滑才是切标签/退上一层。搜索栏在推挤区外，拖动中先不藏
    // （藏了 pager 高度立刻变、页面跳一下），推挤完成才藏栏清词收键盘，
    // 取消则把搜索词恢复回去。
    private fun searchOpen(): Boolean =
        ::searchBar.isInitialized && searchBar.visibility == View.VISIBLE &&
            openChatId == null && openThreadMsgId == null

    private fun finishSearchClose() {
        if (!savedSearchOpen) return
        savedSearchOpen = false
        savedSearchQuery = ""
        if (::searchBar.isInitialized) {
            searchBar.visibility = View.GONE
            searchBar.editText?.let { et ->
                if (et.text?.isNotEmpty() == true) et.setText("")
                et.clearFocus()
            }
        }
        searchDebounce?.let { ui.removeCallbacks(it) }
        try {
            val imm = getSystemService(
                android.content.Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(window.decorView.windowToken, 0)
        } catch (_: Throwable) {}
    }

    private fun restoreSavedSearch() {
        if (!savedSearchOpen) return
        savedSearchOpen = false
        searchQuery = savedSearchQuery
        savedSearchQuery = ""
        if (::searchBar.isInitialized) {
            searchBar.visibility = View.VISIBLE
            searchBar.editText?.let { et ->
                if (et.text?.toString() != searchQuery) {
                    et.setText(searchQuery)
                    et.setSelection(searchQuery.length)
                }
            }
        }
    }

    private fun inSublevel(): Boolean =
        openChatId != null || contactsSection != null || openFolderId != null ||
            showFolders || searchOpen()

    private fun captureNavPlace(): NavPlace {
        // 在评论区里跳走：出发地位置是进评论前频道页的位置，
        // 不是评论页自己的滚动位置。
        val inThread = openThreadMsgId != null
        val anchor = when {
            openChatId == null -> null
            inThread && threadReturnChatId == openChatId -> threadReturnAnchor
            chatHoldAnchor != null -> chatHoldAnchor
            else -> currentChatAnchor(openChatId!!) ?: chatAnchorOf(openChatId!!)
        }
        return NavPlace(
            tab, contactsSection, showFolders, openFolderId, filterTag,
            if (searchOpen()) searchQuery else "",
            openChatId, openChatName,
            if (inThread) threadRootMsg else null,
            anchor?.msgId ?: 0, anchor?.offset ?: 0,
            if (inThread) threadReturnAtBottom
            else chatHoldBottom || chatAtBottom
        )
    }

    private fun pushNavPlace() {
        if (suppressNavPush > 0) return
        val place = captureNavPlace()
        // 同一出发地重复压栈（连点链接）只留一份；锚点不同不算新出发地，
        // 但用最新锚点覆盖，返回停得更准
        val last = navStack.lastOrNull()
        if (last != null && last.copy(
                chatAnchorMsgId = place.chatAnchorMsgId,
                chatAnchorOffset = place.chatAnchorOffset,
                chatAtBottom = place.chatAtBottom) == place) {
            navStack[navStack.size - 1] = place
            return
        }
        navStack.add(place)
        while (navStack.size > 20) navStack.removeAt(0)
    }

    // 回到压栈的出发地：出发地是会话就重进会话（在评论区就再进评论区），
    // 是主页面就恢复标签/子列表/文件夹/搜索原样。
    private fun restoreNavPlace(place: NavPlace) {
        suppressNavPush++
        try {
            if (openThreadMsgId != null) finishExitThread()
            if (openChatId != null) finishExitChat()
            tab = if (place.chatId != null && place.tab !in listOf(0, 1)) 0
                else place.tab
            contactsSection = place.contactsSection
            showFolders = place.showFolders
            openFolderId = place.openFolderId
            filterTag = place.filterTag
            if (place.chatId != null) {
                val anchor = if (place.chatAnchorMsgId != 0L)
                    ChatAnchor(place.chatAnchorMsgId, place.chatAnchorOffset)
                else null
                // 先落持久化：推挤中 enterChat 被排队时也能拿到同一锚点
                if (anchor != null) persistChatAnchor(place.chatId, anchor)
                enterChat(place.chatId, place.chatName,
                    restoreAnchor = anchor,
                    restoreAtBottom = place.chatAtBottom)
                val root = place.threadRoot
                if (root != null) {
                    ui.postDelayed({
                        if (openChatId == place.chatId &&
                            openThreadMsgId == null && !pushAnimating) {
                            suppressNavPush++
                            try { enterComments(root) }
                            finally { suppressNavPush-- }
                        }
                    }, 340)
                }
            } else {
                searchQuery = place.searchQuery
                if (::searchBar.isInitialized) {
                    searchBar.visibility =
                        if (place.searchQuery.isNotEmpty()) View.VISIBLE
                        else View.GONE
                    searchBar.editText?.let { et ->
                        if (et.text?.toString() != place.searchQuery) {
                            et.setText(place.searchQuery)
                            et.setSelection(place.searchQuery.length)
                        }
                    }
                }
                render()
            }
        } finally { suppressNavPush-- }
    }

    private fun goBackStateOnly(): Boolean {
        return when {
            openChatId != null -> { openChatId = null; true }
            searchOpen() -> {
                savedSearchOpen = true
                savedSearchQuery = searchQuery
                searchQuery = ""
                true
            }
            openFolderId != null -> { openFolderId = null; true }
            contactsSection != null -> { contactsSection = null; true }
            showFolders && filterTag != null -> { filterTag = null; true }
            showFolders -> { showFolders = false; true }
            else -> false
        }
    }

    // 聊天单独页整页推入：聊天页从右推入、主页面向左推出（一页推着一页），
    // 主页面布局/滚动位置原样保留在底下，不因底栏高度变化重新布局。
    private fun animateChatIn(fromSwipe: Boolean = false, onDone: () -> Unit) {
        val w = rootView.width.toFloat()
        if (w <= 0) { onDone(); return }
        pushAnimating = true
        val gen = ++pushGen
        chatRoot.visibility = View.VISIBLE
        mainRoot.visibility = View.VISIBLE
        chatRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        mainRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        if (!fromSwipe) {
            chatRoot.translationX = w
            mainRoot.translationX = 0f
        }
        mainRoot.animate().translationX(-w).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        chatRoot.animate().translationX(0f).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                if (gen != pushGen) return@withEndAction
                pushAnimating = false
                chatRoot.setLayerType(View.LAYER_TYPE_NONE, null)
                mainRoot.setLayerType(View.LAYER_TYPE_NONE, null)
                // 落稳就藏掉底下的主页面：两整页常驻叠加、硬件层纹理
                // 在滚动重建时互相透出，就是气泡重叠闪烁的来源之一。
                mainRoot.visibility = View.GONE
                mainRoot.translationX = 0f
                onDone(); runPendingEnterChat()
            }.start()
    }

    // 聊天页整页推出、主页面推回；动画结束才清状态并刷新主页面列表
    // （未读/预览变化），推挤中途不重建任何一页。
    private fun animateChatOut(fromSwipe: Boolean = false, onDone: () -> Unit) {
        val w = rootView.width.toFloat()
        if (w <= 0) { onDone(); return }
        pushAnimating = true
        val gen = ++pushGen
        // 主页面落稳时藏掉了，推出前先露出来并停在左外侧推回
        mainRoot.visibility = View.VISIBLE
        if (!fromSwipe) mainRoot.translationX = -w
        chatRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        mainRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        mainRoot.animate().translationX(0f).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        chatRoot.animate().translationX(w).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                if (gen != pushGen) return@withEndAction
                pushAnimating = false
                chatRoot.setLayerType(View.LAYER_TYPE_NONE, null)
                mainRoot.setLayerType(View.LAYER_TYPE_NONE, null)
                onDone(); runPendingEnterChat()
            }.start()
    }

    private fun finishExitChat(restoreReturn: Boolean = false) {
        if (openThreadMsgId != null) finishExitThread()
        val wasChat = openChatId
        openChatId = null
        if (previewJoinChatId == wasChat) {
            previewJoinChatId = null
            previewInviteLink = ""
        }
        if (wasChat != null) {
            tg.closeChatHistory(wasChat)
            chatMsgs = emptyList()
        }
        if (::chatRoot.isInitialized) {
            chatRoot.visibility = View.GONE
            chatRoot.translationX = 0f
        }
        if (::mainRoot.isInitialized) {
            mainRoot.visibility = View.VISIBLE
            mainRoot.translationX = 0f
        }
        clearChromeHold()
        // 返回时先回压栈的出发地（链接跳来的回原会话/原列表），
        // 内部切换（跳新会话前先退旧会话）不许把栈弹掉
        if (restoreReturn && navStack.isNotEmpty()) {
            restoreNavPlace(navStack.removeAt(navStack.size - 1))
        } else render()
    }

    private fun goBack(): Boolean {
        if (videoOverlay != null) { closeVideoPlayer(); return true }
        if (viewerOverlay != null) { closePhotoViewer(); return true }
        if (dramaEpSheet != null) { closeDramaEpSheet(); return true }
        if (dramaCatalog != null) { closeDramaCatalog(animated = true); return true }
        if (dramaOverlay != null && dramaFullscreen) { exitDramaFullscreen(); return true }
        if (dramaOverlay != null) { closeDramaPlayer(); return true }
        if (pushAnimating) return true
        if (openThreadMsgId != null) {
            // 评论页整页推出，频道消息原样推回（位置不动）
            animateThreadOut { finishExitThread() }
            return true
        }
        saveChatScroll()
        chatHoldAnchor = null; chatHoldBottom = false; chatHistoryLoading = false
        if (openChatId != null) {
            // 聊天单独页整页推出，出发地（原会话/原列表）原样推回
            animateChatOut { finishExitChat(restoreReturn = true) }
            return true
        }
        // 话题搜索/频道文件夹是从会话里跳过来的：返回先回那个会话，
        // 不先关搜索/退文件夹层（文件夹详情里先退回文件夹列表）
        if (navStack.lastOrNull()?.chatId != null && openFolderId == null &&
            (searchOpen() || showFolders)) {
            restoreNavPlace(navStack.removeAt(navStack.size - 1))
            return true
        }
        // 主页面子层级返回走截图推挤（旧页向右推出、上层页从左推入）
        // 推挤期间顶栏保持子层级标题+返回箭头，结束再换上一级
        chromeHoldTitle = mainTitleText()
        chromeHoldBack = contactsSection != null || openFolderId != null || showFolders
        val snap = takeSnapshot()
        if (!goBackStateOnly()) {
            clearSnapshot(); clearChromeHold()
            return false
        }
        renderForTransition()
        if (snap) {
            mainPageScroll.translationX = -mainPager.width.toFloat()
            animatePush(-1, true) {
                clearChromeHold(); clearSnapshot(); finishSearchClose(); applyChromeOnly()
            }
        } else {
            clearChromeHold(); finishSearchClose(); applyChromeOnly()
        }
        return true
    }

    // 进联系人子列表（私聊/群组/频道/Bot）：整页从右推入、联系人主页
    // 向左推出，和右滑返回的推挤成对，一页推着一页走。
    private fun enterContactsSection(section: String) {
        if (pushAnimating) return
        currentPageKey?.let { savePageScroll(it) }
        chromeHoldTitle = mainTitleText(); chromeHoldBack = false
        if (!takeSnapshot()) {
            clearChromeHold()
            contactsSection = section; render(); return
        }
        contactsSection = section
        renderForTransition()
        mainPageScroll.translationX = mainPager.width.toFloat()
        animatePush(1, true) {
            clearChromeHold(); clearSnapshot(); applyChromeOnly()
        }
    }

    private fun clearChromeHold() {
        chromeHoldTitle = null; chromeHoldInChat = null; chromeHoldBack = null
    }

    private fun applyTabState(newTab: Int) {
        // 主动切标签是回根层级，旧的返回栈作废
        navStack.clear()
        saveChatScroll()
        chatHoldAnchor = null; chatHoldBottom = false; chatHistoryLoading = false
        tab = newTab
        openFolderId = null
        showFolders = false
        if (openThreadMsgId != null) finishExitThread()
        openChatId?.let { tg.closeChatHistory(it) }
        openChatId = null
        chatMsgs = emptyList()
        if (::chatRoot.isInitialized) {
            chatRoot.visibility = View.GONE; chatRoot.translationX = 0f
        }
        if (::mainRoot.isInitialized) {
            mainRoot.visibility = View.VISIBLE; mainRoot.translationX = 0f
        }
        contactsSection = null
        folderLimit = 30; contactLimit = 100; fileLimit = 60
        if (tab == 0) filterTag = null
    }

    // dir>0 新页从右推入、旧页向左推出；dir<0 相反
    private fun animatePush(dir: Int, complete: Boolean, onDone: () -> Unit) {
        val w = mainPager.width.toFloat()
        pushAnimating = true
        val gen = ++pushGen
        // 新页也走硬件层：ScrollView 里是整表/50 个气泡，不开层的话
        // 平移每一帧都重绘可见区全部气泡，就是推挤卡一下的主因。
        mainPageScroll.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        snapshotView?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        val snapTarget = if (complete) -dir * w else 0f
        val pageTarget = if (complete) 0f else dir * w
        snapshotView?.animate()?.cancel()
        mainPageScroll.animate().cancel()
        snapshotView?.animate()?.translationX(snapTarget)?.setDuration(260)
            ?.setInterpolator(android.view.animation.DecelerateInterpolator())?.start()
        mainPageScroll.animate().translationX(pageTarget).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                if (gen != pushGen) return@withEndAction
                // 先解除动画期 render 延后，再跑结束回调（里面可能 render）
                pushAnimating = false
                onDone(); runPendingEnterChat()
            }.start()
    }

    // 切标签（胶囊点击）：推挤过渡
    private fun switchTab(newTab: Int, slideDir: Int = 0) {
        if (pushAnimating) return
        currentPageKey?.let { savePageScroll(it) }
        if (newTab == tab && openFolderId == null && contactsSection == null && openChatId == null && !showFolders) return
        if (slideDir == 0 || !takeSnapshot()) {
            applyTabState(newTab); render(); return
        }
        val dir = if (slideDir > 0) 1 else -1
        applyTabState(newTab)
        renderForTransition()
        mainPageScroll.translationX = dir * mainPager.width.toFloat()
        animatePush(dir, true) { clearSnapshot() }
    }

    // 左右滑切换标签页：横向位移明显大于纵向才判定，判定后旧页截图+新页一起跟手推挤；
    // 松手过阈值完成推挤，否则两页一起滑回、恢复原标签。纵向滚动不受影响
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        // 剧集发现页右滑跟手退出回播放页（子层级侧滑返回同款手感）
        if (dramaCatalog != null) {
            val page = dramaCatalog!!
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    catalogSwipeDownX = ev.x; catalogSwipeDownY = ev.y
                    catalogSwipeDownMs = ev.eventTime
                    catalogSwiping = false
                    page.animate().cancel()
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - catalogSwipeDownX
                    val dy = ev.y - catalogSwipeDownY
                    if (!catalogSwiping && dx > dp(14) && dx > kotlin.math.abs(dy)) {
                        catalogSwiping = true
                        page.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        val cancel = android.view.MotionEvent.obtain(ev).apply {
                            action = android.view.MotionEvent.ACTION_CANCEL
                        }
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                    }
                    if (catalogSwiping) {
                        page.translationX = dx.coerceAtLeast(0f)
                        return true
                    }
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    if (catalogSwiping) {
                        catalogSwiping = false
                        val dx = ev.x - catalogSwipeDownX
                        val fling = ev.eventTime - catalogSwipeDownMs < 300 &&
                            dx > dp(24)
                        if (ev.actionMasked ==
                            android.view.MotionEvent.ACTION_UP &&
                            (dx > dp(36) || fling)) {
                            closeDramaCatalog(animated = true)
                        } else {
                            page.animate().translationX(0f).setDuration(200)
                                .setInterpolator(
                                    android.view.animation.DecelerateInterpolator())
                                .withEndAction {
                                    page.setLayerType(View.LAYER_TYPE_NONE, null)
                                }.start()
                        }
                        return true
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }
        // 图片查看器/视频播放器打开时手势全归它，不触发翻页/侧滑返回：
        // 旧版漏了视频播放器，频道里点视频右滑一下就被当返回推出去，
        // 拖进度也被翻页手势抢走，看着就是播放不了
        if (viewerOverlay != null || videoOverlay != null ||
            dramaOverlay != null) return super.dispatchTouchEvent(ev)
        if (pushAnimating) return true
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                touchDownX = ev.x; touchDownY = ev.y
                touchDownMs = ev.eventTime
                swipeConsuming = false
                swipeToTab = -1
                // 手指碰到聊天页：解除初始锚定、作废排队的延迟滚动，
                // 滚动交还用户，后续历史批次靠前插补偿保持视口不动。
                val cid = openChatId
                if (cid != null && displayedPageKey == "chat:$cid") {
                    chatHoldAnchor = null; chatHoldBottom = false
                    scrollGen++
                }
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (!swipeConsuming) {
                    val dx = ev.x - touchDownX
                    val dy = ev.y - touchDownY
                    // 子层级（联系人子列表/单聊天页等）右滑返回更灵敏：
                    // 位移和横纵比门槛都放低，斜着滑也能跟手推挤返回，
                    // 不用非得水平直滑（旧门槛 16dp+1.2 倍，松手判定又要
                    // 1.5 倍，斜滑触发了拖动、松手却被判取消弹回子列表，
                    // 看着就是侧滑返回没生效）。
                    val backCandidate = dx > 0 && inSublevel()
                    val swipeThreshold = if (backCandidate) dp(14) else dp(24)
                    val swipeRatio = if (backCandidate) 1.0f else 1.8f
                    if (kotlin.math.abs(dx) > swipeThreshold &&
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) * swipeRatio) {
                        swipeConsuming = true
                        val cancel = android.view.MotionEvent.obtain(ev).apply {
                            action = android.view.MotionEvent.ACTION_CANCEL
                        }
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        // 左滑去下一个（新页从右推入），右滑回上一个；到头停住不循环
                        // 子层级右滑是返回上一层（旧页被推向右、上层页从左推入）
                        swipeDir = if (dx < 0) 1 else -1
                        swipeBack = swipeDir < 0 && inSublevel()
                        val idx = tabOrder.indexOf(tab)
                        val next = idx + swipeDir
                        if (swipeBack && openThreadMsgId != null) {
                            // 评论页右滑返回：评论整页跟手，频道页从左推入
                            swipeThreadBack = true
                            swipeToTab = tab
                            chatRoot.visibility = View.VISIBLE
                            threadRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            chatRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        } else if (swipeBack && openChatId != null) {
                            // 聊天单独页右滑返回：整页跟手，主页面从左推入；
                            // 状态先不动，松手完成才清，取消则整页滑回。
                            swipeChatBack = true
                            swipeToTab = tab
                            saveChatScroll()
                            mainRoot.visibility = View.VISIBLE
                            chatRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            mainRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        } else if (swipeBack && takeSnapshot()) {
                            saveChatScroll()
                            currentPageKey?.let { savePageScroll(it) }
                            savedTab = tab
                            savedOpenFolderId = openFolderId
                            savedContactsSection = contactsSection
                            savedShowFolders = showFolders
                            savedOpenChatId = openChatId
                            savedOpenChatName = openChatName
                            savedFilterTag = filterTag
                            swipeToTab = tab
                            // 推挤期间顶栏保持子层级样子（标题+返回箭头），
                            // 动画结束再换回上一级；旧版只给聊天页保持，
                            // 联系人子列表一开始拖标题就先变「联系人」、
                            // 返回箭头先消失，和还在推出的子列表对不上。
                            chromeHoldTitle = mainTitleText()
                            chromeHoldBack = contactsSection != null ||
                                openFolderId != null || showFolders
                            goBackStateOnly()
                            renderForTransition()
                        } else if (!swipeBack && openChatId == null &&
                            next in tabOrder.indices && takeSnapshot()) {
                            // 单聊天页左滑不切标签，避免误滑离开会话；右滑返回上一级
                            savedTab = tab
                            savedOpenFolderId = openFolderId
                            savedContactsSection = contactsSection
                            savedShowFolders = showFolders
                            savedOpenChatId = openChatId
                            savedOpenChatName = openChatName
                            savedFilterTag = filterTag
                            currentPageKey?.let { savePageScroll(it) }
                            swipeToTab = tabOrder[next]
                            applyTabState(swipeToTab)
                            renderForTransition()
                        }
                        updatePushDrag(dx)
                        return true
                    }
                } else {
                    updatePushDrag(ev.x - touchDownX)
                    return true
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (swipeConsuming) {
                    swipeConsuming = false
                    val dx = ev.x - touchDownX
                    val dy = ev.y - touchDownY
                    val dt = ev.eventTime - touchDownMs
                    val fling = dt < 300 &&
                        kotlin.math.abs(dx) > dp(if (swipeBack) 24 else 36)
                    // 子层级右滑返回完成门槛与触发门槛对齐（36dp/横纵比 1.0），
                    // 斜滑跟手推出一段松手就返回上一级，不再弹回子列表；
                    // 切标签保持原门槛防误切。
                    val complete = swipeToTab != -1 &&
                        (kotlin.math.abs(dx) > dp(if (swipeBack) 36 else 64) || fling) &&
                        kotlin.math.abs(dx) >
                        kotlin.math.abs(dy) * (if (swipeBack) 1.0f else 1.5f)
                    if (swipeThreadBack) {
                        swipeThreadBack = false
                        swipeBack = false
                        swipeToTab = -1
                        if (complete) animateThreadOut(true) { finishExitThread() }
                        else animateThreadIn(true) { }
                    } else if (swipeChatBack) {
                        swipeChatBack = false
                        swipeBack = false
                        swipeToTab = -1
                        if (complete) {
                            chatHoldAnchor = null; chatHoldBottom = false
                            chatHistoryLoading = false
                            animateChatOut(true) {
                                finishExitChat(restoreReturn = true)
                            }
                        } else {
                            animateChatIn(true) { }
                        }
                    } else if (swipeToTab != -1) {
                        val dir = swipeDir
                        val wasBack = swipeBack
                        animatePush(dir, complete) {
                            clearChromeHold()
                            if (!complete) {
                                tab = savedTab
                                openFolderId = savedOpenFolderId
                                contactsSection = savedContactsSection
                                showFolders = savedShowFolders
                                openChatId = savedOpenChatId
                                openChatName = savedOpenChatName
                                filterTag = savedFilterTag
                                restoreSavedSearch()
                                chatHoldAnchor = savedOpenChatId?.let { chatAnchorOf(it) }
                                chatHoldBottom = savedOpenChatId != null && chatHoldAnchor == null
                                render()
                            } else if (wasBack) {
                                finishSearchClose()
                                applyChromeOnly()
                            }
                            swipeBack = false
                            swipeToTab = -1
                            clearSnapshot()
                        }
                    } else {
                        mainPageScroll.animate().translationX(0f).setDuration(180).start()
                    }
                    return true
                }
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                if (swipeConsuming && swipeThreadBack) {
                    swipeThreadBack = false
                    swipeBack = false
                    swipeToTab = -1
                    animateThreadIn(true) { }
                } else if (swipeConsuming && swipeChatBack) {
                    swipeChatBack = false
                    swipeBack = false
                    swipeToTab = -1
                    animateChatIn(true) { }
                } else if (swipeConsuming && swipeToTab != -1) {
                    val dir = swipeDir
                    animatePush(dir, false) {
                        clearChromeHold()
                        tab = savedTab
                        openFolderId = savedOpenFolderId
                        contactsSection = savedContactsSection
                        showFolders = savedShowFolders
                        openChatId = savedOpenChatId
                        openChatName = savedOpenChatName
                        filterTag = savedFilterTag
                        restoreSavedSearch()
                        chatHoldAnchor = savedOpenChatId?.let { chatAnchorOf(it) }
                        chatHoldBottom = savedOpenChatId != null && chatHoldAnchor == null
                        render()
                        swipeBack = false
                        swipeToTab = -1
                        clearSnapshot()
                    }
                } else if (swipeConsuming) {
                    // 橡皮筋/到头状态被系统打断：页面弹回原位不许永久偏移
                    swipeConsuming = false
                    mainPageScroll.animate().translationX(0f).setDuration(180)
                        .withEndAction {
                            mainPageScroll.setLayerType(View.LAYER_TYPE_NONE, null)
                        }.start()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    // 跟手推挤：旧页截图与新页同速同向移动，边缘夹住不露底。
    // 聊天页右滑返回：聊天整页跟手右移，主页面从左被推入，两页边缘相接。
    private fun updatePushDrag(dx: Float) {
        if (swipeThreadBack) {
            val w = rootView.width.toFloat()
            if (w <= 0) return
            val clamped = dx.coerceIn(0f, w)
            threadRoot.translationX = clamped
            chatRoot.translationX = clamped - w
            return
        }
        if (swipeChatBack) {
            val w = rootView.width.toFloat()
            if (w <= 0) return
            val clamped = dx.coerceIn(0f, w)
            chatRoot.translationX = clamped
            mainRoot.translationX = clamped - w
            return
        }
        if (swipeToTab == -1) {
            // 到头了：整页橡皮筋式跟一点，松手弹回
            mainPageScroll.translationX = dx * 0.3f
            return
        }
        val w = mainPager.width.toFloat()
        if (mainPageScroll.layerType != View.LAYER_TYPE_HARDWARE) {
            mainPageScroll.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        val clamped = if (swipeDir > 0) dx.coerceIn(-w, 0f) else dx.coerceIn(0f, w)
        snapshotView?.translationX = clamped
        mainPageScroll.translationX = clamped + swipeDir * w
    }

    // 当前页面标识：每个页面（每个列表、每个单聊天、每个文件夹）各记各的滚动位置。
    // 搜索词/分类标签不同算不同列表，互不串位置；清掉搜索回原列表原位置。
    private fun pageKey(): String {
        val open = folders.firstOrNull { it.msgId == openFolderId }
        return when {
            authState != "READY" && tab != 3 -> "login"
            openThreadMsgId != null -> "thread:$openThreadChatId:$openThreadMsgId"
            openChatId != null && (tab == 0 || tab == 1) -> "chat:$openChatId"
            open != null && tab != 3 -> "folder:${open.msgId}"
            tab == 0 && showFolders -> "folders:${filterTag ?: ""}:$searchQuery"
            tab == 0 -> "chatList:$searchQuery"
            tab == 1 && contactsSection == null -> "contacts:home"
            tab == 1 -> "contacts:$contactsSection"
            tab == 2 -> "discover:$searchQuery"
            else -> "settings:$searchQuery"
        }
    }

    private fun savePageScroll(key: String) {
        if (!::pageScroll.isInitialized) return
        // ScrollView 里显示的不是这一页时，scrollY 属于别的页面，
        // 存进这一页就会把两页位置串在一起，直接跳过。
        if (displayedPageKey != key) return
        val y = pageScroll.scrollY
        pageScrollPos[key] = y
        if (::content.isInitialized) {
            for (i in 0 until content.childCount) {
                val child = content.getChildAt(i)
                val id = child.tag as? Long ?: continue
                if (child.bottom > y) {
                    pageAnchors[key] = PageAnchor(id, child.top - y); break
                }
            }
        }
        if (key.startsWith("chat:")) {
            key.removePrefix("chat:").toLongOrNull()?.let { chatScrollPos[it] = y }
        }
    }

    // 同步完成一次整页布局：render 建完新页后立刻 measure/layout，
    // 锚点滚动在首帧画出来之前就落位。旧版靠 doAfterLayout 下一帧才滚，
    // 中间必有一帧停在 scroll=0（或被新内容高度钳住的位置），
    // 下一帧跳到锚点——进聊天抽搐一下就是这一帧。
    private fun forceLayoutNow(): Boolean {
        if (!::rootView.isInitialized) return false
        val w = rootView.width; val h = rootView.height
        if (w <= 0 || h <= 0) return false
        return try {
            rootView.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            rootView.layout(rootView.left, rootView.top, rootView.right, rootView.bottom)
            true
        } catch (_: Throwable) { false }
    }

    // 等 content 完成一次布局再执行（高度/行位置才是新页的真值）
    private fun doAfterLayout(block: () -> Unit) {
        if (!::content.isInitialized) { block(); return }
        val obs = content.viewTreeObserver
        if (!obs.isAlive) { pageScroll.post { block() }; return }
        obs.addOnGlobalLayoutListener(object :
            android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                val o = content.viewTreeObserver
                if (o.isAlive) o.removeOnGlobalLayoutListener(this)
                block()
            }
        })
        content.requestLayout()
    }

    // 重建前释放旧视图树的图片引用：旧树与新树并存期间 Bitmap 不被两边同时钉住
    private fun releaseViewTree(v: View) {
        if (v is ImageView) v.setImageDrawable(null)
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) releaseViewTree(v.getChildAt(i))
        }
    }

    private fun renderInternal() {
        lastRenderMs = System.currentTimeMillis()
        // 登录失效时聊天页作废，回主页面
        if (authState != "READY" && openChatId != null && tab != 3) {
            if (openThreadMsgId != null) finishExitThread()
            openChatId = null
            if (::chatRoot.isInitialized) {
                chatRoot.visibility = View.GONE; chatRoot.translationX = 0f
            }
            if (::mainRoot.isInitialized) {
                mainRoot.visibility = View.VISIBLE; mainRoot.translationX = 0f
            }
        }
        // 渲染目标页：开着评论只重建评论页，开着聊天只重建聊天页，
        // 底下页面内容/位置原样保留，互不重新布局。
        val targetThread = openThreadMsgId != null
        val targetChat = !targetThread && openChatId != null && (tab == 0 || tab == 1)
        if (::chatRoot.isInitialized) {
            when {
                targetThread -> {
                    content = threadContent; pageScroll = threadScroll; pager = threadPager
                    // 不在这里把频道页露出来：推挤期间由动画管它显隐，
                    // 落稳后它藏在评论页底下；旧版每次 render 都设 VISIBLE，
                    // 评论滚动重建时底下频道页跟着透出来重叠。
                    if (threadRoot.visibility != View.VISIBLE) threadRoot.visibility = View.VISIBLE
                    if (::threadTitle.isInitialized) setTitleText(threadTitle, "评论")
                    if (snapshotView != null && !pushAnimating) clearSnapshot()
                }
                targetChat -> {
                    content = chatContent; pageScroll = chatPageScroll; pager = chatPager
                    if (chatRoot.visibility != View.VISIBLE) chatRoot.visibility = View.VISIBLE
                    if (!pushAnimating) {
                        threadRoot.visibility = View.GONE; threadRoot.translationX = 0f
                        // 聊天页已落稳时主页面藏在底下不参与绘制
                        if (::mainRoot.isInitialized &&
                            chatRoot.translationX == 0f) {
                            mainRoot.visibility = View.GONE
                            mainRoot.translationX = 0f
                        }
                    }
                    if (snapshotView != null && !pushAnimating) clearSnapshot()
                }
                else -> {
                    content = mainContent; pageScroll = mainPageScroll; pager = mainPager
                    if (!pushAnimating) {
                        chatRoot.visibility = View.GONE; chatRoot.translationX = 0f
                        threadRoot.visibility = View.GONE; threadRoot.translationX = 0f
                        if (::mainRoot.isInitialized) {
                            mainRoot.visibility = View.VISIBLE
                            mainRoot.translationX = 0f
                        }
                    }
                }
            }
        }
        // 切页先存旧页位置（此刻 ScrollView 里还是旧页内容，scrollY 就是旧页的），
        // 建完新页再恢复新页自己记的位置。单聊天页的位置由消息页逻辑管
        // （停原处/拉最新/下箭头），这里不插手，只负责离开时存好。
        val newPageKey = pageKey()
        val pageChanged = currentPageKey != null && currentPageKey != newPageKey
        if (pageChanged) {
            // 推挤/滑动进行中不存位置：此刻 scrollY 可能是恢复到一半的中间值，
            // 存下去就把上一级记住的位置覆盖坏（滑动取消回来位置乱跳的根源）。
            // 真正离开前已在 switchTab/滑动判定处显式存过。
            // 指针已切到目标页时，旧页在另一棵视图树里原样保留，
            // 不能拿目标页的 scrollY 存旧页位置（进出聊天串位置的根源）
            fun pageType(key: String?): Int = when {
                key?.startsWith("thread:") == true -> 2
                key?.startsWith("chat:") == true -> 1
                else -> 0
            }
            if (!swipeConsuming && !pushAnimating &&
                pageType(displayedPageKey) == pageType(newPageKey)) {
                savePageScroll(currentPageKey!!)
            }
            // 再作废旧页所有延迟滚动和滚动动画：聊天页排队的滚到底/平滑滚动
            // 若在返回列表后才执行，会把上一级列表带跑。
            scrollGen++
            if (::pageScroll.isInitialized) {
                // scrollTo 会终止正在进行的平滑滚动/惯性滚动（旧页的动画
                // 不许继续滚新页）；进聊天页先回到顶部等锚点落位。
                // 评论区返回同一会话：聊天页视图树在评论底下原样保留，
                // scrollY 就是进评论前的位置，不许清零（清了又无锚恢复
                // 就停在第一条）；scrollTo 当前值同样终止惯性滚动，
                // 随后 renderChatHistory 按返回锚点精确落位。
                val fromThread = displayedPageKey?.startsWith("thread:") == true
                if (newPageKey.startsWith("chat:") && !fromThread)
                    pageScroll.scrollTo(0, 0)
                else pageScroll.scrollTo(pageScroll.scrollX, pageScroll.scrollY)
            }
        }
        val keepScrollY = if (!pageChanged && !newPageKey.startsWith("chat:") &&
            ::pageScroll.isInitialized) pageScroll.scrollY else null
        currentPageKey = newPageKey
        suppressNav = true
        val navTabOf = listOf(0, 1, 3, 2)
        val tabChanged = tab != prevNavTab
        prevNavTab = tab
        navItems.forEachIndexed { i, item ->
            val selected = navTabOf.getOrElse(i) { i } == tab
            if (selected && tabChanged) bounceNavItem(item)
            item.background = when {
                i == 3 -> android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(if (selected) cPrimaryContainer else cSurface)
                }
                selected -> android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(24).toFloat()
                    setColor(cPrimaryContainer)
                }
                else -> null
            }
            (item.getChildAt(0) as? ImageView)?.imageTintList =
                ColorStateList.valueOf(if (selected) cOnSurface else cOnSurfaceVariant)
            (item.getChildAt(1) as? TextView)?.setTextColor(
                if (selected) cOnSurface else cOnSurfaceVariant)
        }
        if (::headerBack.isInitialized) {
            headerBack.visibility = if (chromeHoldBack ?: (contactsSection != null ||
                openFolderId != null || showFolders)) View.VISIBLE else View.INVISIBLE
        }
        if (::headerTitle.isInitialized) {
            setTitleText(headerTitle, chromeHoldTitle ?: mainTitleText())
        }
        updateHeaderButtons()
        if (::chatTitle.isInitialized) {
            setTitleText(chatTitle, openChatName.ifBlank { "消息" })
        }
        suppressNav = false
        // 重建前位置只在同页重建时有效；刚切进聊天页时 scrollY 还是上一级
        // 列表的，拿它当聊天位置就会串页。
        preRenderValid = !pageChanged && openChatId != null &&
            displayedPageKey == newPageKey && ::pageScroll.isInitialized
        if (preRenderValid) {
            preRenderScrollY = pageScroll.scrollY
            preRenderContentHeight = content.height
            // 同页重建也锚住当前消息：头像/发送者名加载会改变上方气泡高度，
            // 裸 scrollY 恢复就会上下跳，锚点恢复不动。
            preRenderAnchor = openChatId?.let { currentChatAnchor(it) }
        } else preRenderAnchor = null
        // 导航胶囊常驻主页面、输入框常驻聊天单独页，不再切换底栏高度
        if (::navWrap.isInitialized) navWrap.visibility = View.VISIBLE
        if (::chatInputBar.isInitialized) {
            updateInputBarVisibility()
            if (chatInputChatId != openChatId) {
                chatInputChatId = openChatId
                chatInputEdit.setText("")
            }
        }
        updateJumpLatestBtn()
        releaseViewTree(content)
        content.removeAllViews()
        displayedPageKey = newPageKey
        if (authState != "READY" && tab != 3) {
            renderLogin()
        } else {
            val open = folders.firstOrNull { it.msgId == openFolderId }
            when {
                openThreadMsgId != null -> renderThreadComments()
                openChatId != null && (tab == 0 || tab == 1) -> renderChatHistory()
                open != null && tab != 3 -> renderFolderDetail(open)
                tab == 0 && showFolders -> renderFolders()
                tab == 0 -> renderChatList()
                tab == 1 -> renderContacts()
                tab == 2 -> renderDiscover()
                else -> renderSettings()
            }
        }
        // 恢复本页自己的位置：切页回来停在离开时的地方；
        // 同页重建（头像/未读/同步回调）保持当前处不跳。单聊天页除外（见上）。
        // 必须等新内容布局完再算：旧版用 post，执行时 content.height 还是旧页的，
        // maxY 算错把位置钳到别处，进出会话位置就乱跳。
        if (!newPageKey.startsWith("chat:") && ::pageScroll.isInitialized &&
            !(newPageKey.startsWith("thread:") && threadScrollBottom)) {
            val targetY = if (pageChanged) pageScrollPos[newPageKey] ?: 0
                else keepScrollY ?: pageScroll.scrollY
            val anchor = if (pageChanged) pageAnchors[newPageKey] else null
            val gen = scrollGen
            val applyScroll = {
                if (gen == scrollGen && displayedPageKey == newPageKey) {
                    val maxY = maxOf(0, content.height - pageScroll.height)
                    var y = targetY
                    if (anchor != null) {
                        for (i in 0 until content.childCount) {
                            val child = content.getChildAt(i)
                            if ((child.tag as? Long) == anchor.id) {
                                y = child.top - anchor.offset; break
                            }
                        }
                    }
                    pageScroll.scrollTo(0, y.coerceIn(0, maxY))
                }
            }
            // 能同步布局就首帧前落位；不行才退回下一帧
            if (forceLayoutNow()) applyScroll() else doAfterLayout { applyScroll() }
        }
    }

    private fun updateThreadJumpBtn() {
        if (!::threadJumpBtn.isInitialized) return
        val show = openThreadMsgId != null && authState == "READY" &&
            (!threadAtBottom || threadPendingNew > 0)
        threadJumpBtn.visibility = if (show) View.VISIBLE else View.GONE
        if (threadPendingNew > 0) {
            threadJumpBadge.text =
                if (threadPendingNew > 99) "99+" else threadPendingNew.toString()
            threadJumpBadge.visibility = View.VISIBLE
        } else {
            threadJumpBadge.visibility = View.GONE
        }
    }

    private fun updateJumpLatestBtn() {
        updateThreadJumpBtn()
        if (!::jumpLatestBtn.isInitialized) return
        val show = openChatId != null && openThreadMsgId == null &&
            (tab == 0 || tab == 1) &&
            authState == "READY" && (!chatAtBottom || pendingNewMsgs > 0)
        jumpLatestBtn.visibility = if (show) View.VISIBLE else View.GONE
        if (pendingNewMsgs > 0) {
            jumpLatestBadge.text = if (pendingNewMsgs > 99) "99+" else pendingNewMsgs.toString()
            jumpLatestBadge.visibility = View.VISIBLE
        } else {
            jumpLatestBadge.visibility = View.GONE
        }
    }


    // ---- 新消息分割线 ----
    // 上次真正看到底部的最后一条消息 id，持久化：离开时没看完的新消息，
    // 下次进会话分割线还停在同一处；滚到底才推进。
    private fun chatLastSeenOf(chatId: Long): Long {
        chatLastSeenMsgId[chatId]?.let { return it }
        val v = getSharedPreferences("chat_last_seen", MODE_PRIVATE)
            .getLong(chatId.toString(), 0L)
        if (v > 0) chatLastSeenMsgId[chatId] = v
        return v
    }

    private fun persistChatLastSeen(chatId: Long, msgId: Long) {
        if (msgId <= chatLastSeenOf(chatId)) return
        chatLastSeenMsgId[chatId] = msgId
        getSharedPreferences("chat_last_seen", MODE_PRIVATE).edit()
            .putLong(chatId.toString(), msgId).apply()
    }

    // 分割线位置持久化：进会话会立即标 TG 已读，退出没看完再进来时
    // TG 未读已是 0，靠这里把线恢复到同一条；真正滚到底才清掉。
    private fun storedChatDivider(chatId: Long): Long =
        getSharedPreferences("chat_new_divider", MODE_PRIVATE)
            .getLong(chatId.toString(), 0L)

    private fun storeChatDivider(chatId: Long, msgId: Long) {
        getSharedPreferences("chat_new_divider", MODE_PRIVATE).edit()
            .putLong(chatId.toString(), msgId).apply()
    }

    private fun markChatDividerConsumed() {
        chatDividerConsumed = true
        chatNewDividerChatId?.let { cid ->
            getSharedPreferences("chat_new_divider", MODE_PRIVATE).edit()
                .remove(cid.toString()).apply()
        }
    }

    // 按进会话时捕获的未读状态 + 当前消息列表定分割线（只在还没定时定，
    // 定了不随新批次乱移）。TG 未读优先：官方端已读过的不会再画线；
    // TG 没未读但本地上次没看完（本 App 里标已读不等于真看完）仍画线，
    // 除非 TG 已读位置已经越过本地位置（在别处看完了）。
    private fun resolveChatDivider(
        chatId: Long, msgs: List<ChatMsg>, loadComplete: Boolean = true
    ) {
        if (msgs.isEmpty()) return
        val existing = if (chatNewDividerChatId == chatId)
            chatNewDividerMsgId else 0L
        // 已定且历史拉完了不再动；加载期旧批次前插可能露出更早的未读，
        // 分割线要跟着往上移到真正的第一条新消息
        if (existing > 0 && loadComplete) return
        val lastSeen = chatLastSeenOf(chatId)
        val stored = storedChatDivider(chatId)
        val boundary = when {
            chatEntryReadKnown && chatEntryUnreadCount > 0 ->
                // 未读的起点：TG 已读位置与本地已看位置取更靠后的；
                // 已读位置未知时按未读数从尾部倒数第一条未读
                if (chatEntryLastReadId > 0)
                    maxOf(chatEntryLastReadId, lastSeen)
                else if (!loadComplete) return
                else msgs.filter { !it.outgoing }
                    .takeLast(chatEntryUnreadCount).firstOrNull()
                    ?.let { it.id - 1 } ?: return
            // 上次没看完就离开：TG 已被标已读，靠持久化分割线恢复同一处
            stored > lastSeen -> stored - 1
            lastSeen > 0 -> lastSeen
            else -> return
        }
        val firstNew = msgs.firstOrNull { it.id > boundary && !it.outgoing }
            ?: return
        if (existing > 0 && firstNew.id >= existing) {
            // 加载期批次没露出更早未读：只刷新计数，线不动
            if (!chatAtBottom || chatHoldAnchor != null) {
                pendingNewMsgs = maxOf(pendingNewMsgs,
                    msgs.count { it.id > boundary && !it.outgoing },
                    if (chatEntryReadKnown) chatEntryUnreadCount else 0)
            }
            return
        }
        // 全部已加载消息都是新的且前面还有没加载的未读：线画在第一条上方，
        // 箭头定位到它，计数按 TG 未读数（角标不低报）
        chatNewDividerChatId = chatId
        chatNewDividerMsgId = firstNew.id
        storeChatDivider(chatId, firstNew.id)
        if (existing == 0L) chatDividerConsumed = false
        if (!chatAtBottom || chatHoldAnchor != null) {
            pendingNewMsgs = maxOf(
                msgs.count { it.id > boundary && !it.outgoing },
                if (chatEntryReadKnown) chatEntryUnreadCount else 0)
        }
    }

    // 分割线行：左右细线 + 中间「新消息」小字，tag 供箭头定位找 top
    private fun newMessageDivider(label: String): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = "new-divider"
            setPadding(dp(16), dp(10), dp(16), dp(6))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            fun line() = View(this@MainActivity).apply {
                setBackgroundColor(cError)
                alpha = 0.55f
                layoutParams = LinearLayout.LayoutParams(
                    0, maxOf(1, dp(1)), 1f)
            }
            addView(line())
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 12f
                setTextColor(cError)
                setPadding(dp(10), 0, dp(10), 0)
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            })
            addView(line())
        }

    private fun newDividerTop(container: LinearLayout): Int? {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child.tag == "new-divider") return child.top
        }
        return null
    }

    // 记住的锚点：内存优先，没有再读持久化（重启 App 也停在上次的位置）
    private fun chatAnchorOf(chatId: Long): ChatAnchor? {
        chatAnchors[chatId]?.let { return it }
        val raw = getSharedPreferences("chat_anchor", MODE_PRIVATE)
            .getString(chatId.toString(), null) ?: return null
        val parts = raw.split(":")
        val msgId = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val offset = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return ChatAnchor(msgId, offset).also { chatAnchors[chatId] = it }
    }

    private fun persistChatAnchor(chatId: Long, anchor: ChatAnchor) {
        chatAnchors[chatId] = anchor
        getSharedPreferences("chat_anchor", MODE_PRIVATE).edit()
            .putString(chatId.toString(), "${anchor.msgId}:${anchor.offset}").apply()
    }

    // 当前视口顶部第一条可见消息的锚点；界面上不是这个会话时返回 null，
    // 绝不拿别的页面的滚动位置冒充聊天位置。
    private fun currentChatAnchor(chatId: Long): ChatAnchor? {
        if (!::pageScroll.isInitialized || !::content.isInitialized) return null
        if (displayedPageKey != "chat:$chatId") return null
        val y = pageScroll.scrollY
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            val msgId = child.tag as? Long ?: continue
            if (child.bottom > y) return ChatAnchor(msgId, child.top - y)
        }
        return null
    }

    private fun saveChatScroll() {
        val id = openChatId ?: return
        if (!::pageScroll.isInitialized) return
        // ScrollView 里显示的不是这个会话（已切走/正在推挤），scrollY 是别的
        // 页面的，存了就会污染这个会话记住的位置，直接跳过。
        if (displayedPageKey != "chat:$id") return
        chatScrollPos[id] = pageScroll.scrollY
        pageScrollPos["chat:$id"] = pageScroll.scrollY
        // 初始加载锚定期还没落到记住的位置时，别用中间状态覆盖锚点；
        // 锚点消息还没加载出来（界面是读取中）时 currentChatAnchor 为 null，
        // 同样保留旧锚点。
        val holding = chatHistoryLoading &&
            (chatHoldAnchor != null || chatHoldBottom)
        if (!holding) {
            currentChatAnchor(id)?.let { persistChatAnchor(id, it) }
        }
        if (chatAtBottom && !chatHistoryLoading) {
            chatMsgs.maxOfOrNull { it.id }?.let { persistChatLastSeen(id, it) }
        }
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        if (videoOverlay != null && videoResumeOnShow && videoPrepared && !videoCompleted) {
            videoView?.start()
            videoPlayBtn?.setImageResource(R.drawable.ic_pause)
            videoCenterBtn?.visibility = View.GONE
        }
        videoResumeOnShow = false
        if (dramaOverlay != null && dramaResumeOnShow && dramaWantPlaying) {
            dramaVideo?.start(); dramaPlaying = true
            dramaPlayBtn?.setImageResource(R.drawable.ic_pause)
        }
        dramaResumeOnShow = false
    }

    override fun onPause() {
        if (videoOverlay != null && videoView?.isPlaying == true) {
            videoResumeOnShow = true
            videoView?.pause()
            videoPlayBtn?.setImageResource(R.drawable.ic_play)
        }
        if (dramaOverlay != null && dramaVideo?.isPlaying == true) {
            dramaResumeOnShow = true
            dramaVideo?.pause(); dramaPlaying = false
            dramaPlayBtn?.setImageResource(R.drawable.ic_play)
        }
        saveDramaHistory()
        activityResumed = false
        super.onPause()
        saveChatScroll()
    }

    override fun onDestroy() {
        // 更新弹窗正显示时 Activity 被重建（旋转/字体/深色模式等）：
        // 弹窗随旧窗口一起没了，用户还没选，解除「已弹过」标记，
        // 新实例启动检查会重新弹。旧版标记是进程级变量不解除，
        // 弹窗闪一下消失后就再也不弹了。
        if (updateDialog?.isShowing == true && !updatePromptChosen) {
            updatePromptShownFor = ""
        }
        try { updateDialog?.dismiss() } catch (_: Throwable) {}
        updateDialog = null
        try { closeVideoPlayer() } catch (_: Throwable) {}
        try { closeDramaPlayer() } catch (_: Throwable) {}
        try { closePhotoViewer() } catch (_: Throwable) {}
        try { viewerDecodeExec.shutdownNow() } catch (_: Throwable) {}
        try { dramaServer?.close() } catch (_: Throwable) {}
        dramaServer = null; dramaServerPort = 0
        try { tg.detach(this) } catch (_: Throwable) {}
        clearSnapshot()
        coverCache.evictAll()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun sendChatText() {
        val chatId = openChatId ?: return
        val text = chatInputEdit.text.toString().trim()
        if (text.isEmpty()) return
        chatInputEdit.setText("")
        scrollChatBottom = true
        tg.sendText(chatId, text)
    }

    private fun renderLogin() {
        content.addView(emptyState(
            R.drawable.ic_cloud,
            "登录 Telegram\n登录后直连「小鹿网盘」频道，频道发新文件夹这里实时出现。账号凭证只存在这台手机里。"
        ))
        when (authState) {
            "WAIT_PHONE" -> {
                val (layout, phone) = input("手机号，带区号如 +8613800000000", InputType.TYPE_CLASS_PHONE)
                content.addView(layout)
                content.addView(bigButton("发送验证码") {
                    val p = phone.text.toString().trim().replace(" ", "")
                    if (p.length < 8) toast("手机号不对，带上 +86")
                    else { toast("正在发送验证码…"); tg.setPhone(p) }
                })
            }
            "WAIT_CODE" -> {
                if (authHint.isNotBlank()) content.addView(text(
                    authHint,
                    com.google.android.material.R.style.TextAppearance_Material3_BodyMedium, cPrimary
                ).apply { setPadding(dp(4), 0, 0, dp(12)) })
                val (layout, code) = input("验证码", InputType.TYPE_CLASS_NUMBER)
                content.addView(layout)
                content.addView(bigButton("登录") {
                    val c = code.text.toString().trim()
                    if (c.isBlank()) toast("填验证码") else tg.checkCode(c)
                })
                content.addView(bigButton("重新发送验证码", BtnKind.OUTLINED) { tg.resendCode() })
            }
            "WAIT_PASSWORD" -> {
                val (layout, pw) = input(
                    if (authHint.isNotBlank()) "两步验证密码（提示：$authHint）" else "两步验证密码",
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                )
                content.addView(layout)
                content.addView(bigButton("确认") { tg.checkPassword(pw.text.toString()) })
            }
            "WAIT_REGISTRATION" -> {
                val (firstLayout, first) = input("名字")
                val (lastLayout, last) = input("姓氏（可空）")
                content.addView(firstLayout); content.addView(lastLayout)
                content.addView(bigButton("完成注册") {
                    tg.register(first.text.toString().trim(), last.text.toString().trim())
                })
            }
            else -> {
                content.addView(emptyState(
                    R.drawable.ic_refresh,
                    if (authHint.isNotBlank()) authHint else "正在连接 Telegram…\n连不上就去设置里填代理"
                ))
            }
        }
        content.addView(text(
            "连不上？点下面「设置」填 SOCKS5 代理，或者先开手机上的代理软件 VPN 模式。",
            com.google.android.material.R.style.TextAppearance_Material3_BodySmall, cOnSurfaceVariant
        ).apply { setPadding(dp(16), dp(8), dp(16), 0) })
    }

    private fun renderFolders() {
        var list = if (filterTag == null) folders else folders.filter { filterTag in it.tags }
        if (searchQuery.isNotEmpty()) list = list.filter {
            it.title.contains(searchQuery, true) || it.tags.any { t -> t.contains(searchQuery, true) }
        }
        if (filterTag != null) {
            content.addView(ChipGroup(this).apply {
                addView(Chip(this@MainActivity).apply {
                    text = "#$filterTag · ${list.size} 个"
                    isCheckable = false
                    isCloseIconVisible = true
                    chipStrokeWidth = 0f
                    chipBackgroundColor = ColorStateList.valueOf(cSecondaryContainer)
                    setTextColor(cOnSecondaryContainer)
                    setOnCloseIconClickListener { filterTag = null; render() }
                    setOnClickListener { filterTag = null; render() }
                })
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(12)
                }
            })
        }
        if (list.isEmpty()) {
            content.addView(emptyState(
                R.drawable.ic_folder,
                if (syncState.isNotBlank()) syncState
                else "还没有文件夹\n去频道发一条封面+标题+标签，这里实时出现"
            ))
            content.addView(bigButton("重新同步", BtnKind.FILLED, R.drawable.ic_refresh) {
                tg.pushNetworkType(); tg.loadFolders()
            })
            content.addView(bigButton("连不上？去设置填代理", BtnKind.OUTLINED) {
                tab = 3; openFolderId = null; render()
            })
            return
        }
        for (f in list.take(folderLimit)) content.addView(folderCard(f))
        if (list.size > folderLimit) content.addView(
            bigButton("显示更多（还有 ${list.size - folderLimit} 个）", BtnKind.OUTLINED) {
                folderLimit += 30; render()
            })
    }

    private fun folderCard(f: Folder): View {
        val open = {
            openFolderId = f.msgId
            tg.loadFiles(f)
            render()
        }
        val cardView = rowCard(open).apply { tag = f.msgId }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            // 微信列表边距：左 16、上下 10、右 16
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val coverCard = MaterialCardView(this).apply {
            isClickable = false; isLongClickable = false; isCheckable = false
            // 方形头像，一点点圆角
            radius = dp(6).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(cPrimaryContainer)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        val img = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.ic_folder)
            imageTintList = ColorStateList.valueOf(cOnPrimaryContainer)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        if (f.coverPath.isNotEmpty()) {
            decodeCover(f.coverPath, 112, 112)?.let {
                img.setImageBitmap(it)
                img.imageTintList = null
                img.setPadding(0, 0, 0, 0)
            }
        }
        coverCard.addView(img)
        row.addView(coverCard)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        col.addView(text(
            f.title, com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
        ).apply {
            textSize = 17f
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val sub = listOf(
            f.tags.joinToString(" ") { "#$it" },
            if (f.filesLoaded) "${f.files.size} 个文件" else "读取留言中…"
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        col.addView(text(
            sub, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
            cOnSurfaceVariant
        ).apply {
            textSize = 14f
            setPadding(0, dp(2), 0, 0); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(col)
        cardView.addView(row)
        cardView.addView(divider())
        return cardView
    }

    private fun renderFolderDetail(f: Folder) {
        if (f.tags.isNotEmpty()) content.addView(tagChips(f.tags))
        content.addView(text(
            if (f.filesLoaded) "${f.files.size} 个文件" else "读取留言中…",
            com.google.android.material.R.style.TextAppearance_Material3_BodyMedium, cOnSurfaceVariant
        ).apply { setPadding(dp(16), dp(8), dp(16), dp(14)) })
        if (f.filesLoaded && f.files.isEmpty()) {
            content.addView(emptyState(R.drawable.ic_doc, "留言区还没有文件"))
            content.addView(bigButton(
                "重新读取留言", BtnKind.OUTLINED, R.drawable.ic_refresh) {
                tg.loadFiles(f, force = true); render()
            })
            return
        }
        if (!f.filesLoaded && !f.filesLoading) {
            content.addView(emptyState(
                R.drawable.ic_doc, "留言读取失败\n检查连接后重试"))
            content.addView(bigButton(
                "重新读取留言", BtnKind.FILLED, R.drawable.ic_refresh) {
                tg.loadFiles(f, force = true); render()
            })
            return
        }
        for ((idx, file) in f.files.take(fileLimit).withIndex()) {
            content.addView(fileCard(idx, file))
        }
        if (f.files.size > fileLimit) content.addView(
            bigButton("显示更多（还有 ${f.files.size - fileLimit} 个）", BtnKind.OUTLINED) {
                fileLimit += 60; render()
            })
    }

    private fun fileCard(idx: Int, file: TgFile): View {
        val cardView = rowCard { onFileTap(file) }.apply { tag = file.msgId }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(12), dp(10))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        val iconCard = MaterialCardView(this).apply {
            isClickable = false; isLongClickable = false; isCheckable = false
            radius = dp(6).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(
                if (file.localPath.isNotEmpty()) cSecondaryContainer else cPrimaryContainer
            )
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        // 文件夹文件行封面：缩略图优先，图片用本体，视频抽帧兜底；
        // 播放/下载完不许变灰（同气泡封面同因）
        if (file.thumbPath.isEmpty() && file.thumbFileId != 0 &&
            file.thumbFileId != file.fileId) tg.download(file.thumbFileId, 24)
        val fileCover = listOf(file.thumbPath, file.localPath).distinct()
            .firstNotNullOfOrNull { path ->
                if (path.isEmpty()) null else decodeCover(path, 144, 144)
            } ?: if (file.kind == "video") decodeVideoFrame(file.localPath, 144, 144)
                 else null
        if (fileCover != null) {
            iconCard.addView(ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(-1, -1)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(fileCover)
            })
        } else iconCard.addView(ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
            setImageResource(when {
                file.downloading -> R.drawable.ic_pause
                file.localPath.isNotEmpty() && file.kind == "video" -> R.drawable.ic_play
                file.kind == "video" -> R.drawable.ic_download
                file.kind == "photo" -> R.drawable.ic_image
                file.kind == "audio" -> R.drawable.ic_music
                file.kind == "text" -> R.drawable.ic_doc
                else -> R.drawable.ic_doc
            })
            imageTintList = ColorStateList.valueOf(
                if (file.localPath.isNotEmpty()) cOnSecondaryContainer else cOnPrimaryContainer
            )
        })
        row.addView(iconCard)
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        texts.addView(text(
            file.name, com.google.android.material.R.style.TextAppearance_Material3_BodyLarge
        ).apply {
            textSize = 17f
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val subText = when {
            file.localPath.isNotEmpty() -> "已下载 · 点开播放"
            file.downloading && file.size > 0 ->
                "下载中 ${file.downloaded * 100 / file.size}% · ${fmtSize(file.downloaded)}/${fmtSize(file.size)} · 点暂停"
            file.downloading -> "下载中 ${fmtSize(file.downloaded)} · 点暂停"
            else -> listOf(fmtSize(file.size), fmtDur(file.duration))
                .filter { it.isNotEmpty() }.joinToString("  ·  ")
        }
        texts.addView(text(
            subText, com.google.android.material.R.style.TextAppearance_Material3_BodySmall, cOnSurfaceVariant
        ).apply { textSize = 14f; setPadding(0, dp(2), 0, 0) })
        row.addView(texts)
        row.addView(text(
            "${idx + 1}", com.google.android.material.R.style.TextAppearance_Material3_LabelLarge, cOnSurfaceVariant
        ).apply { setPadding(0, 0, dp(6), 0) })
        row.addView(MaterialButton(buttonContext(BtnKind.TONAL)).apply {
            text = "TG"
            minWidth = dp(56); minHeight = dp(40)
            cornerRadius = dp(12)
            setOnClickListener {
                openLink("https://t.me/c/${-TgClient.DISCUSSION_ID - 1000000000000}/${file.msgId shr 20}")
            }
        })
        col.addView(row)
        if (file.downloading && file.size > 0) {
            col.addView(LinearProgressIndicator(this).apply {
                isIndeterminate = false
                max = 100
                setProgressCompat((file.downloaded * 100 / file.size).toInt(), true)
                trackThickness = dp(4)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); leftMargin = dp(60) }
            })
        }
        cardView.addView(col)
        cardView.addView(divider())
        return cardView
    }

    private fun onFileTap(file: TgFile) {
        // 文件夹里以文件形式发的图片/视频/音频按扩展名识别，
        // 和频道聊天页一样点开直接看/播，不先下载再跳外部
        val ext = file.name.substringAfterLast('.', "").lowercase()
        val effKind = when {
            file.kind != "file" -> file.kind
            ext in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp") -> "photo"
            ext in setOf("mp4", "mkv", "mov", "webm", "avi", "m4v", "ts") -> "video"
            ext in setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav") -> "audio"
            else -> file.kind
        }
        // 文件夹里的图片也进内置查看器，左右滑看同文件夹图片
        if (effKind == "photo" && file.fileId != 0) {
            val folder = folders.firstOrNull { it.msgId == openFolderId }
            val photos = folder?.files?.filter {
                it.fileId != 0 && (it.kind == "photo" || (it.kind == "file" &&
                    it.name.substringAfterLast('.', "").lowercase() in
                    setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")))
            } ?: listOf(file)
            openPhotoViewer(photos.map { p ->
                ViewerItem(p.fileId, "", "image/jpeg", p.name,
                    { p.localPath }, { "" }, { p.downloading },
                    { if (!p.downloading && p.localPath.isEmpty()) {
                        p.downloading = true; tg.download(p.fileId) } })
            }, photos.indexOf(file).coerceAtLeast(0))
            return
        }
        if ((effKind == "video" || effKind == "audio") && file.fileId != 0) {
            openVideoPlayer(file.fileId, file.size, file.name, "",
                "") { file.localPath }
            return
        }
        when {
            file.kind == "text" || file.fileId == 0 ->
                openLink("https://t.me/c/${-TgClient.DISCUSSION_ID - 1000000000000}/${file.msgId shr 20}")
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

    // 发现：只有黄果短剧入口，不要推荐和分类
    private fun renderDiscover() {
        // 黄果短剧入口：小行式，前面图标后面名字，点进竖屏播放页
        val entry = rowCard { openDramaPlayer() }
        val entryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val iconBox = MaterialCardView(this).apply {
            isClickable = false; isLongClickable = false; isCheckable = false
            radius = dp(6).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(cPrimaryContainer)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        iconBox.addView(ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            setImageResource(R.drawable.ic_play)
            imageTintList = ColorStateList.valueOf(cOnPrimaryContainer)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        })
        entryRow.addView(iconBox)
        entryRow.addView(text(
            "黄果短剧", com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
        ).apply {
            textSize = 17f
            setPadding(dp(12), 0, 0, 0)
            maxLines = 1
        })
        entry.addView(entryRow)
        entry.addView(divider())
        content.addView(entry)
    }
    // 联系人：群组 / 频道 / Bot 三卡片归档，方形小圆角头像 + 名称
    private fun squareAvatar(photoPath: String, fallbackIcon: Int, sizeDp: Int = 48): View {
        val box = MaterialCardView(this).apply {
            isClickable = false; isLongClickable = false; isCheckable = false
            radius = dp(6).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(cPrimaryContainer)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }
        val img = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(fallbackIcon)
            imageTintList = ColorStateList.valueOf(cOnPrimaryContainer)
            val pad = dp(sizeDp / 4)
            setPadding(pad, pad, pad, pad)
        }
        if (photoPath.isNotEmpty()) {
            decodeCover(photoPath, 104, 104)?.let {
                img.setImageBitmap(it)
                img.imageTintList = null
                img.setPadding(0, 0, 0, 0)
            }
        }
        box.addView(img)
        return box
    }

    private fun contactRow(
        name: String, sub: String, photoPath: String, icon: Int,
        unread: Int = 0,
        muted: Boolean = false,
        timeText: String = "",
        onLongClick: (() -> Unit)? = null,
        rowTag: Long? = null,
        onClick: () -> Unit
    ): View {
        val cardView = rowCard(onClick).apply { if (rowTag != null) tag = rowTag }
        if (onLongClick != null) {
            cardView.isLongClickable = true
            cardView.setOnLongClickListener { onLongClick(); true }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        row.addView(squareAvatar(photoPath, icon))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        col.addView(text(
            name, com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
        ).apply {
            textSize = 17f
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (sub.isNotEmpty()) col.addView(text(
            sub, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
            cOnSurfaceVariant
        ).apply {
            textSize = 14f
            setPadding(0, dp(2), 0, 0); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(col)
        if (timeText.isNotEmpty() || unread > 0) {
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            if (timeText.isNotEmpty()) right.addView(text(
                timeText,
                com.google.android.material.R.style.TextAppearance_Material3_LabelMedium,
                cOnSurfaceVariant
            ).apply { textSize = 12f })
            if (unread > 0) {
                // 静音的未读角标灰色，没静音的红色
                right.addView(TextView(this).apply {
                    text = if (unread > 99) "99+" else unread.toString()
                    setTextColor(Color.WHITE)
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(if (muted) Color.rgb(168, 168, 168)
                                 else Color.rgb(250, 81, 81))
                    }
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                        topMargin = if (timeText.isNotEmpty()) dp(5) else 0
                    }
                })
            }
            row.addView(right)
        }
        cardView.addView(row)
        cardView.addView(divider())
        return cardView
    }

    private fun fmtChatTime(dateSec: Int): String {
        if (dateSec <= 0) return ""
        val cal = java.util.Calendar.getInstance()
        val msgCal = java.util.Calendar.getInstance().apply {
            timeInMillis = dateSec * 1000L
        }
        val sameDay = cal.get(java.util.Calendar.YEAR) == msgCal.get(java.util.Calendar.YEAR) &&
            cal.get(java.util.Calendar.DAY_OF_YEAR) == msgCal.get(java.util.Calendar.DAY_OF_YEAR)
        cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
        val yesterday = cal.get(java.util.Calendar.YEAR) == msgCal.get(java.util.Calendar.YEAR) &&
            cal.get(java.util.Calendar.DAY_OF_YEAR) == msgCal.get(java.util.Calendar.DAY_OF_YEAR)
        val pattern = when {
            sameDay -> "HH:mm"
            yesterday -> return "昨天"
            msgCal.get(java.util.Calendar.YEAR) ==
                java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) -> "MM-dd"
            else -> "yyyy-MM-dd"
        }
        return java.text.SimpleDateFormat(pattern, java.util.Locale.CHINA)
            .format(java.util.Date(dateSec * 1000L))
    }

    // 聊天页：顶部固定「小鹿网盘」文件夹入口，下面是有新消息/主动发起的会话，
    // 置顶在最上面，其余按最后消息时间倒序；长按菜单：置顶/归档/静音/删除或退出
    private fun renderChatList() {
        val chats = tg.currentChatList()
        val q = searchQuery
        if (q.isNotEmpty()) { renderSearchResults(q); return }
        if (true) {
            content.addView(contactRow(
                "小鹿网盘",
                if (folders.isEmpty()) "频道文件夹 · 点开看"
                else "${folders.size} 个文件夹 · 点开看",
                "", R.drawable.ic_folder
            ) {
                showFolders = true; render()
            })
        }
        val shown = chats
        if (shown.isEmpty()) {
            content.addView(emptyState(
                R.drawable.ic_chat,
                "暂无会话\n有新消息的会话会出现在这里，一直留到长按归档\n静音的群组/频道不显示在这里"
            ))
            return
        }
        var avatarRequests = 0
        for (e in shown.take(contactLimit)) {
            if (requestedPhotos.size > 800) requestedPhotos.clear()
            if (e.photoPath.isEmpty() && e.photoFileId != 0 &&
                avatarRequests < 20 && requestedPhotos.add(e.photoFileId)) {
                avatarRequests++
                tg.download(e.photoFileId, 8)
            }
            val icon = when (e.scopeKind) {
                "channel" -> R.drawable.ic_discover
                "group" -> R.drawable.ic_contacts
                else -> R.drawable.ic_chat
            }
            val openChat: () -> Unit = {
                if (e.chatId == TgClient.CHANNEL_ID) {
                    showFolders = true; render()
                } else {
                    enterChat(e.chatId, e.name)
                }
            }
            content.addView(contactRow(
                (if (e.pinned) "📌 " else "") + e.name.ifBlank { "未命名" },
                e.lastMsgText.ifBlank {
                    if (e.username.isNotEmpty()) "@${e.username}" else ""
                },
                e.photoPath, icon,
                unread = e.unreadCount, muted = e.muted,
                timeText = fmtChatTime(e.lastMsgDate), rowTag = e.chatId,
                onLongClick = { showChatMenu(e) },
                onClick = openChat
            ))
        }
        if (shown.size > contactLimit) content.addView(
            bigButton("显示更多（还有 ${shown.size - contactLimit} 个）", BtnKind.OUTLINED) {
                contactLimit += 40; render()
            })
    }


    // 搜索结果三段，顺序固定：上面未添加的账号，中间已添加的账号，
    // 下面聊天记录。空段不显示；还在搜时显示正在搜索。
    private fun renderSearchResults(q: String) {
        if (searchResultQuery != q && searchTriggeredFor != q) {
            searchTriggeredFor = q
            tg.searchGlobal(q)
        }
        if (searchResultQuery != q) {
            content.addView(emptyState(R.drawable.ic_search, "正在搜索「$q」…"))
            return
        }
        if (searchNotJoined.isEmpty() && searchJoined.isEmpty() &&
            searchMessages.isEmpty()) {
            content.addView(emptyState(
                R.drawable.ic_search,
                searchError ?: "没找到「$q」\n换个名字或 @用户名试试"))
            return
        }
        var avatarRequests = 0
        fun requestAvatar(photoPath: String, photoFileId: Int) {
            if (photoPath.isEmpty() && photoFileId != 0 &&
                avatarRequests < 20 && requestedPhotos.add(photoFileId)) {
                avatarRequests++
                tg.download(photoFileId, 8)
            }
        }
        fun kindLabel(e: ContactEntry): String = when {
            e.isBot -> "Bot"
            e.scopeKind == "channel" -> "频道"
            e.scopeKind == "group" -> "群组"
            else -> "私聊"
        }
        fun iconOf(scopeKind: String, isBot: Boolean): Int = when {
            isBot -> R.drawable.ic_chat
            scopeKind == "channel" -> R.drawable.ic_discover
            scopeKind == "group" -> R.drawable.ic_contacts
            else -> R.drawable.ic_chat
        }
        fun accountSection(title: String, list: List<ContactEntry>) {
            if (list.isEmpty()) return
            content.addView(sectionTitle(title))
            for (e in list) {
                requestAvatar(e.photoPath, e.photoFileId)
                val sub = listOf(
                    if (e.username.isNotEmpty()) "@${e.username}" else "",
                    kindLabel(e),
                    if (e.joined) e.lastMsgText else ""
                ).filter { it.isNotBlank() }.joinToString(" · ")
                content.addView(contactRow(
                    e.name.ifBlank { "未命名" }, sub, e.photoPath,
                    iconOf(e.scopeKind, e.isBot),
                    unread = if (e.joined) e.unreadCount else 0,
                    muted = e.muted,
                    timeText = if (e.joined) fmtChatTime(e.lastMsgDate) else "",
                    rowTag = e.chatId
                ) { openSearchEntry(e) })
            }
        }
        accountSection("未添加的账号", searchNotJoined)
        accountSection("已添加的账号", searchJoined)
        if (searchMessages.isNotEmpty()) {
            content.addView(sectionTitle("聊天记录"))
            for (hit in searchMessages) {
                requestAvatar(hit.photoPath, hit.photoFileId)
                content.addView(contactRow(
                    hit.chatName.ifBlank { "未命名" }, hit.text,
                    hit.photoPath, iconOf(hit.scopeKind, false),
                    timeText = fmtChatTime(hit.date), rowTag = hit.msgId
                ) { enterChat(hit.chatId, hit.chatName, hit.msgId) })
            }
        }
        searchError?.let {
            content.addView(text(it,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall,
                cOnSurfaceVariant).apply { setPadding(dp(16), dp(12), dp(16), 0) })
        }
    }

    private fun openSearchEntry(e: ContactEntry) = enterChatFromLink(e)

    // 联系人页加号：新建群组 / 频道 / 聊天文件夹
    private fun showCreateMenu() {
        if (authState != "READY") { toast("先登录 Telegram"); return }
        showCardMenu(listOf(
            CardMenuItem(R.drawable.ic_contacts, "新建群组") {
                showCreateDialog("新建群组", "群组名字", null) { title, _ ->
                    toast("正在新建群组…"); tg.createGroup(title)
                }
            },
            CardMenuItem(R.drawable.ic_discover, "新建频道") {
                showCreateDialog("新建频道", "频道名字", "频道说明（可空）") { title, desc ->
                    toast("正在新建频道…"); tg.createChannel(title, desc)
                }
            },
            CardMenuItem(R.drawable.ic_menu_folder, "新建聊天文件夹") {
                showCreateFolderDialog()
            },
            CardMenuItem(R.drawable.ic_check, "全部已读") {
                val n = tg.markAllRead()
                toast(if (n > 0) "已把 $n 个会话标为已读" else "没有未读消息")
                scheduleRender(200)
            }
        ))
    }

    private fun createDialogField(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        textSize = 16f
        setTextColor(Color.rgb(28, 28, 30))
        setHintTextColor(Color.rgb(150, 150, 155))
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        maxLines = 1
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.rgb(247, 246, 243))
            setStroke(maxOf(1, dp(1)), Color.rgb(232, 232, 232))
        }
        layoutParams = LinearLayout.LayoutParams(dp(300), -2).apply {
            bottomMargin = dp(10)
        }
    }

    private fun showCreateDialog(
        title: String, nameHint: String, descHint: String?,
        onCreate: (String, String) -> Unit
    ) {
        val nameEdit = createDialogField(nameHint)
        val descEdit = descHint?.let { createDialogField(it) }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.WHITE)
            }
            addView(TextView(this@MainActivity).apply {
                text = title; textSize = 18f
                setTextColor(Color.rgb(28, 28, 30))
                setPadding(dp(2), 0, 0, dp(12))
            })
            addView(nameEdit)
            descEdit?.let { addView(it) }
        }
        val dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(card)
            window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window?.setDimAmount(0.25f)
            window?.setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
        }
        btnRow.addView(TextView(this).apply {
            text = "取消"; textSize = 16f
            setTextColor(Color.rgb(110, 110, 115))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            setOnClickListener { dialog.dismiss() }
        })
        btnRow.addView(TextView(this).apply {
            text = "创建"; textSize = 16f
            setTextColor(Color.rgb(28, 28, 30))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(10), dp(8), dp(10))
            isClickable = true
            setOnClickListener {
                val name = nameEdit.text.toString().trim()
                if (name.isEmpty()) { toast("名字不能为空"); return@setOnClickListener }
                dialog.dismiss()
                onCreate(name, descEdit?.text?.toString()?.trim() ?: "")
            }
        })
        card.addView(btnRow)
        dialog.show()
        nameEdit.requestFocus()
    }

    private fun showCreateFolderDialog() {
        val nameEdit = createDialogField("文件夹名字")
        val checks = listOf(
            "私聊" to true, "群组" to true, "频道" to true, "Bot" to false
        ).map { (label, checked) ->
            android.widget.CheckBox(this).apply {
                text = label; textSize = 16f
                setTextColor(Color.rgb(28, 28, 30))
                isChecked = checked
                setPadding(dp(8), dp(6), 0, dp(6))
            }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.WHITE)
            }
            addView(TextView(this@MainActivity).apply {
                text = "新建聊天文件夹"; textSize = 18f
                setTextColor(Color.rgb(28, 28, 30))
                setPadding(dp(2), 0, 0, dp(12))
            })
            addView(nameEdit)
            addView(TextView(this@MainActivity).apply {
                text = "包含哪些聊天"; textSize = 14f
                setTextColor(Color.rgb(110, 110, 115))
                setPadding(dp(2), dp(2), 0, dp(4))
            })
            checks.forEach { addView(it) }
        }
        val dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(card)
            window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window?.setDimAmount(0.25f)
            window?.setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
            setPadding(0, dp(8), 0, 0)
        }
        btnRow.addView(TextView(this).apply {
            text = "取消"; textSize = 16f
            setTextColor(Color.rgb(110, 110, 115))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            setOnClickListener { dialog.dismiss() }
        })
        btnRow.addView(TextView(this).apply {
            text = "创建"; textSize = 16f
            setTextColor(Color.rgb(28, 28, 30))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(10), dp(8), dp(10))
            isClickable = true
            setOnClickListener {
                val name = nameEdit.text.toString().trim()
                if (name.isEmpty()) { toast("名字不能为空"); return@setOnClickListener }
                if (checks.none { it.isChecked }) {
                    toast("至少选一种聊天"); return@setOnClickListener
                }
                dialog.dismiss()
                toast("正在新建聊天文件夹…")
                tg.createChatFolder(name, checks[0].isChecked, checks[1].isChecked,
                    checks[2].isChecked, checks[3].isChecked)
            }
        })
        card.addView(btnRow)
        dialog.show()
        nameEdit.requestFocus()
    }

    // 进单聊天页：有缓存直接渲染缓存并锚住上次位置；没缓存锚住底部。
    // 锚点在点开这一刻就定好，首帧就停在该停的地方，不先露列表的
    // scrollY 或最新一条、等历史批次到了再滚一下跳到锚点。
    private fun enterChat(
        chatId: Long, name: String, focusMsgId: Long = 0,
        restoreAnchor: ChatAnchor? = null, restoreAtBottom: Boolean? = null
    ) {
        if (pushAnimating) {
            pendingEnterChat = Triple(chatId, name, focusMsgId); return
        }
        // 出发地压栈：返回先回出发地（列表/子列表/搜索/原会话）
        if (openChatId != chatId) pushNavPlace()
        // 先存主页面列表位置（键盘弹出等会让底下主页面高度变化，
        // 返回刷新时按锚点恢复）；聊天单独页整页推入，
        // 主页面不重建、不因输入框/导航高度差重新布局。
        currentPageKey?.let { savePageScroll(it) }
        if (openChatId != chatId) {
            // 换会话：先捕获 TG 未读状态再进（拉历史会立即标已读），
            // 分割线按这个会话重新定，不串上一个会话的
            val rs = tg.readStateOf(chatId)
            chatEntryReadKnown = rs != null
            chatEntryUnreadCount = rs?.first ?: 0
            chatEntryLastReadId = rs?.second ?: 0L
            chatNewDividerMsgId = 0L
            chatNewDividerChatId = null
            chatDividerConsumed = false
        }
        openChatId = chatId
        if (previewJoinChatId != chatId) {
            previewJoinChatId = null
            previewInviteLink = ""
        }
        updateInputBarVisibility()
        openChatName = name.ifBlank { "未命名" }
        val cached = chatMsgCache[chatId] ?: emptyList()
        chatMsgs = cached
        chatLoading = cached.isEmpty()
        pendingNewMsgs = 0
        prevChatMsgCount = cached.size
        prevFirstMsgId = cached.firstOrNull()?.id ?: 0L
        pendingPrependAdjust = false; historyLoadedForChatId = null
        chatHistoryLoading = true
        chatHoldAnchor = when {
            focusMsgId > 0 -> ChatAnchor(focusMsgId, 0)
            restoreAnchor != null -> restoreAnchor
            else -> chatAnchorOf(chatId)
        }
        chatHoldBottom = chatHoldAnchor == null && restoreAtBottom != false
        chatAtBottom = chatHoldBottom ||
            (restoreAnchor != null && restoreAtBottom == true)
        scrollChatBottom = false
        if (cached.isNotEmpty()) resolveChatDivider(chatId, cached, false)
        if (::chatTitle.isInitialized) {
            setTitleText(chatTitle, openChatName)
        }
        // 先停到右外侧再露面渲染：旧版先 VISIBLE+render（translationX=0），
        // 聊天页整页盖在列表上画一帧，再被动画拉到右外侧推入，
        // 进聊天就闪一下重叠。截图层残留也一并清掉。
        clearSnapshot()
        mainRoot.visibility = View.VISIBLE
        mainRoot.translationX = 0f
        chatRoot.translationX = rootView.width.toFloat()
        chatRoot.visibility = View.VISIBLE
        renderForTransition()
        animateChatIn {
            // 推挤落稳再拉历史：动画期间历史批次回来全量重建气泡，
            // 主线程被占满，推挤就卡一下。缓存已先渲染，不等它。
            if (openChatId == chatId) tg.openChatHistory(chatId, focusMsgId)
        }
    }

    // 一条消息的行：发送者头像+气泡+居中时间，聊天页/评论页共用。
    // tagOverride 给原帖卡用负数 tag，免得和评论 id 数值撞上锚点找错行。
    private fun addMessageRow(
        m: ChatMsg, inThread: Boolean,
        fmt: java.text.SimpleDateFormat, tagOverride: Long? = null
    ) {
        val bubbleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (m.outgoing) Gravity.END else Gravity.START
            setPadding(dp(16), dp(3), dp(16), dp(1))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            tag = tagOverride ?: m.id
        }
        val bubbleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (m.outgoing) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(-2, -2)
        }
        if (!m.outgoing) {
            // 名字还没查到时也占一行：名字后到再撑高气泡，
            // 上方每条都变高，进聊天就一跳一跳。占位与有字同高。
            bubbleCol.addView(text(
                m.senderName.ifBlank { " " },
                com.google.android.material.R.style.TextAppearance_Material3_LabelMedium,
                cOnSurfaceVariant
            ).apply {
                setPadding(dp(4), 0, dp(4), dp(2))
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            })
        }
        bubbleCol.addView(chatBubble(m, inThread))
        val avatar = squareAvatar(m.senderPhotoPath, R.drawable.ic_contacts, 36)
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(1))
        }
        if (m.outgoing) {
            bubbleRow.addView(bubbleCol)
            bubbleRow.addView(spacer)
            bubbleRow.addView(avatar)
        } else {
            bubbleRow.addView(avatar)
            bubbleRow.addView(spacer)
            bubbleRow.addView(bubbleCol)
        }
        content.addView(bubbleRow)
        // 时间居中，放在每条消息下面
        val timeLabel = fmt.format(java.util.Date(m.date * 1000L)) + when {
            m.sendFailed -> " · 发送失败"
            m.sending -> " · 发送中…"
            else -> ""
        }
        content.addView(text(
            timeLabel,
            com.google.android.material.R.style.TextAppearance_Material3_LabelSmall,
            if (m.sendFailed) cError else cOnSurfaceVariant
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(1), dp(16), dp(5))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        })
    }

    // ---- 评论区：频道帖气泡下点「评论」进留言区看评论、发评论 ----
    private fun enterComments(m: ChatMsg) {
        val chatId = openChatId ?: return
        if (pushAnimating || openThreadMsgId != null) return
        // 先记精确返回位置再存/切页：锚定期用将要落到的锚点，
        // 平时用此刻顶部可见消息（原帖在视口里的相对位置原样保留）
        threadReturnChatId = chatId
        threadReturnAnchor = chatHoldAnchor ?: currentChatAnchor(chatId)
            ?: chatAnchorOf(chatId)
        threadReturnAtBottom = chatHoldBottom || chatAtBottom
        saveChatScroll()
        openThreadChatId = chatId
        openThreadMsgId = m.id
        threadRootMsg = m
        threadMsgs = emptyList()
        threadLoading = true
        threadAtBottom = true
        threadScrollBottom = true
        threadPendingNew = 0
        threadNewDividerMsgId = 0L
        threadDividerConsumed = false
        if (::threadTitle.isInitialized) setTitleText(threadTitle, "评论")
        if (::threadInputEdit.isInitialized) threadInputEdit.setText("")
        // 同 enterChat：先停右外侧再露面。旧版评论页先整页盖住频道页
        // 画一帧（标题「评论」+气泡底部「评论」入口同屏，就是标题重复），
        // 再拉到右外侧推入，推挤中两页重叠闪。
        clearSnapshot()
        chatRoot.visibility = View.VISIBLE
        chatRoot.translationX = 0f
        threadRoot.translationX = rootView.width.toFloat()
        threadRoot.visibility = View.VISIBLE
        renderForTransition()
        animateThreadIn {
            // 推挤落稳再拉评论，动画期间不全量重建抢主线程
            if (openThreadMsgId == m.id) tg.openComments(chatId, m.id, m.replyCount)
        }
    }

    private fun animateThreadIn(fromSwipe: Boolean = false, onDone: () -> Unit) {
        val w = rootView.width.toFloat()
        if (w <= 0) { onDone(); return }
        pushAnimating = true
        val gen = ++pushGen
        threadRoot.visibility = View.VISIBLE
        chatRoot.visibility = View.VISIBLE
        threadRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        chatRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        if (!fromSwipe) {
            threadRoot.translationX = w
            chatRoot.translationX = 0f
        }
        chatRoot.animate().translationX(-w).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        threadRoot.animate().translationX(0f).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                if (gen != pushGen) return@withEndAction
                pushAnimating = false
                threadRoot.setLayerType(View.LAYER_TYPE_NONE, null)
                chatRoot.setLayerType(View.LAYER_TYPE_NONE, null)
                // 落稳藏掉底下的频道页，不再两整页叠着滚动重建互相透出；
                // 原帖只在评论页里显示一份，不与频道页那份重叠。
                chatRoot.visibility = View.GONE
                chatRoot.translationX = 0f
                onDone(); runPendingEnterChat()
            }.start()
    }

    private fun animateThreadOut(fromSwipe: Boolean = false, onDone: () -> Unit) {
        val w = rootView.width.toFloat()
        if (w <= 0) { onDone(); return }
        pushAnimating = true
        val gen = ++pushGen
        chatRoot.visibility = View.VISIBLE
        if (!fromSwipe) chatRoot.translationX = -w
        threadRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        chatRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        chatRoot.animate().translationX(0f).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        threadRoot.animate().translationX(w).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                if (gen != pushGen) return@withEndAction
                pushAnimating = false
                threadRoot.setLayerType(View.LAYER_TYPE_NONE, null)
                chatRoot.setLayerType(View.LAYER_TYPE_NONE, null)
                onDone(); runPendingEnterChat()
            }.start()
    }

    private fun finishExitThread() {
        tg.closeComments()
        val returnChatId = threadReturnChatId
        val returnAnchor = threadReturnAnchor
        val returnAtBottom = threadReturnAtBottom
        threadReturnChatId = null
        threadReturnAnchor = null
        threadReturnAtBottom = false
        openThreadChatId = null
        openThreadMsgId = null
        threadRootMsg = null
        threadMsgs = emptyList()
        threadLoading = false
        threadPendingNew = 0
        threadNewDividerMsgId = 0L
        threadDividerConsumed = false
        // 还停在原会话就把进评论前的位置设回锚点，render 按它落位；
        // 锚点消息已被新批次挤出加载范围时退回持久化锚点/底部，
        // 绝不留无锚状态停在第一条。评论期间历史批次只更新缓存、
        // 没更新 chatHistoryLoading，这里按已有消息解除陈旧加载态，
        // 否则锚点不在消息里时整页空白等不到下一批。
        if (openChatId != null && openChatId == returnChatId) {
            val inMsgs = { a: ChatAnchor? ->
                a != null && (chatMsgs.isEmpty() ||
                    chatMsgs.any { it.id == a.msgId })
            }
            chatHoldAnchor = when {
                inMsgs(returnAnchor) -> returnAnchor
                else -> chatAnchorOf(openChatId!!)
                    .takeIf { inMsgs(it) }
            }
            chatHoldBottom = chatHoldAnchor == null && returnAtBottom
            chatAtBottom = returnAtBottom
            scrollChatBottom = false
            if (chatMsgs.isNotEmpty()) chatHistoryLoading = false
        }
        if (::threadRoot.isInitialized) {
            threadRoot.visibility = View.GONE
            threadRoot.translationX = 0f
        }
        if (::chatRoot.isInitialized) {
            chatRoot.visibility = View.VISIBLE
            chatRoot.translationX = 0f
        }
        // 回到频道消息：停在进去前的位置（上面已设回返回锚点，
        // renderChatHistory 按锚点/底部状态精确恢复，不滚到别处）
        render()
    }

    private fun sendCommentText() {
        if (openThreadMsgId == null) return
        val text = threadInputEdit.text.toString().trim()
        if (text.isEmpty()) return
        threadInputEdit.setText("")
        threadAtBottom = true
        threadScrollBottom = true
        tg.sendComment(text)
    }

    // 评论页：顶部原帖，下面评论按时间正序（旧上新下），底部输入框发评论
    private fun renderThreadComments() {
        val fmt = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
        threadRootMsg?.let { root ->
            content.addView(text(
                "原帖",
                com.google.android.material.R.style.TextAppearance_Material3_LabelMedium,
                cOnSurfaceVariant
            ).apply {
                setPadding(dp(20), dp(8), dp(20), dp(2))
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            })
            addMessageRow(root, true, fmt, tagOverride = -root.id)
            content.addView(divider().apply {
                layoutParams = LinearLayout.LayoutParams(-1, maxOf(1, dp(1))).apply {
                    leftMargin = dp(16); rightMargin = dp(16)
                    topMargin = dp(6); bottomMargin = dp(8)
                }
            })
        }
        if (threadMsgs.isEmpty()) {
            if (!threadLoading) {
                content.addView(emptyState(R.drawable.ic_comment,
                    "暂无评论\n在下面输入框发第一条吧"))
            }
        } else {
            for (m in threadMsgs) {
                if (m.id == threadNewDividerMsgId)
                    content.addView(newMessageDivider("新评论"))
                addMessageRow(m, true, fmt)
            }
        }
        if (threadScrollBottom) {
            threadScrollBottom = false
            val gen = scrollGen
            val key = pageKey()
            val doScroll = {
                if (gen == scrollGen && displayedPageKey == key &&
                    openThreadMsgId != null) {
                    pageScroll.fullScroll(View.FOCUS_DOWN)
                    threadAtBottom = true
                    threadPendingNew = 0
                    threadDividerConsumed = true
                    updateThreadJumpBtn()
                }
            }
            if (forceLayoutNow()) doScroll() else doAfterLayout { doScroll() }
        }
        updateThreadJumpBtn()
    }

    // 点联系人看消息历史：气泡宽度跟消息内容走（自适应），时间居中在每条消息下面，
    // 图片/视频/文件/语音/贴纸等媒体能显示、下载、播放；底部输入框能发消息
    private fun renderChatHistory() {
        val chatId = openChatId ?: return
        // 不显示「正在读取消息」过渡页：直接进聊天页，
        // 历史分批到了就直接显示；还没到时页面空白（输入框照常可用），
        // 只有确认加载完且真没消息才显示暂无消息。
        if (chatMsgs.isEmpty()) {
            if (!chatLoading && !chatHistoryLoading) {
                content.addView(emptyState(R.drawable.ic_chat, "暂无消息\n在下面输入框发第一条吧"))
            }
            return
        }
        // 记住的锚点消息还没随历史批次到时先不露消息（无过渡文字，
        // 直接进聊天页空白等一瞬）：先露最新几条、锚点到了再跳过去，
        // 看着就是进聊天自动滚一下。锚点一到整页一次渲染停在原处。
        val holdAnchor = chatHoldAnchor
        if (chatHistoryLoading && holdAnchor != null &&
            chatMsgs.none { it.id == holdAnchor.msgId }) {
            return
        }
        val fmt = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
        resolveChatDivider(chatId, chatMsgs, !chatHistoryLoading)
        for (m in chatMsgs) {
            if (chatNewDividerChatId == chatId && m.id == chatNewDividerMsgId)
                content.addView(newMessageDivider("新消息"))
            addMessageRow(m, false, fmt)
        }
        // 所有延迟滚动都带页面代次校验：执行时若已离开这个会话，
        // 直接作废，绝不滚到上一级列表上、污染它的位置。
        val gen = scrollGen
        val key = "chat:$chatId"
        fun postScroll(block: () -> Unit) {
            // 同步布局完立刻滚，首帧画出来时已停在锚点；
            // 旧版等下一帧布局回调，中间一帧停在 scroll=0 再跳过来，
            // 历史每批回来都重演一次，进聊天就抽搐一下。
            if (forceLayoutNow()) {
                if (gen == scrollGen && displayedPageKey == key &&
                    openChatId == chatId) block()
            } else {
                doAfterLayout {
                    if (gen != scrollGen || displayedPageKey != key ||
                        openChatId != chatId) return@doAfterLayout
                    block()
                }
            }
        }
        when {
            scrollChatBottom -> {
                scrollChatBottom = false
                chatHoldAnchor = null; chatHoldBottom = false
                postScroll {
                    pageScroll.fullScroll(View.FOCUS_DOWN)
                    chatAtBottom = true
                    pendingNewMsgs = 0
                    markChatDividerConsumed()
                    chatMsgs.maxOfOrNull { it.id }?.let { lastId ->
                        persistChatLastSeen(chatId, lastId)
                    }
                    updateJumpLatestBtn()
                }
            }
            chatHoldAnchor != null -> {
                // 锚住记住的那条消息：历史分批前插、媒体改高度，
                // 这条消息在视口里的位置始终不变，不自动滚到下面。
                val anchor = chatHoldAnchor!!
                val loading = chatHistoryLoading
                postScroll {
                    var row: View? = null
                    for (i in 0 until content.childCount) {
                        val child = content.getChildAt(i)
                        if ((child.tag as? Long) == anchor.msgId) { row = child; break }
                    }
                    val maxY = maxOf(0, content.height - pageScroll.height)
                    if (row != null) {
                        pageScroll.scrollTo(
                            0, (row.top - anchor.offset).coerceIn(0, maxY))
                    } else if (!loading) {
                        // 锚点消息已删/超出加载范围：停在最上面，不滚到底
                        pageScroll.scrollTo(0, 0)
                    }
                    if (!loading) {
                        // 加载完成、已落到记住的位置，解除锚定交还用户
                        chatHoldAnchor = null
                        chatAtBottom = pageScroll.scrollY >= maxY - dp(48)
                        if (chatAtBottom) {
                            pendingNewMsgs = 0
                            markChatDividerConsumed()
                            chatMsgs.maxOfOrNull { it.id }?.let { lastId ->
                                persistChatLastSeen(chatId, lastId)
                            }
                        }
                        if (row != null) {
                            currentChatAnchor(chatId)?.let {
                                persistChatAnchor(chatId, it)
                            }
                        }
                    }
                    updateJumpLatestBtn()
                }
            }
            chatHoldBottom -> {
                // 首次进入锚住底部：历史往上补齐，最新消息在视口里不动
                val loading = chatHistoryLoading
                postScroll {
                    pageScroll.fullScroll(View.FOCUS_DOWN)
                    chatAtBottom = true
                    pendingNewMsgs = 0
                    markChatDividerConsumed()
                    chatMsgs.maxOfOrNull { it.id }?.let { lastId ->
                        persistChatLastSeen(chatId, lastId)
                    }
                    if (!loading) {
                        chatHoldBottom = false
                        currentChatAnchor(chatId)?.let {
                            persistChatAnchor(chatId, it)
                        }
                    }
                    updateJumpLatestBtn()
                }
            }
            pendingPrependAdjust && preRenderValid -> {
                // 前面插了旧消息：按内容变高的差值下移，保持正在看的那条不动
                pendingPrependAdjust = false
                val y = preRenderScrollY
                val prevH = preRenderContentHeight
                postScroll {
                    val maxY = maxOf(0, content.height - pageScroll.height)
                    val target = y + maxOf(0, content.height - prevH)
                    pageScroll.scrollTo(0, target.coerceIn(0, maxY))
                    chatAtBottom = pageScroll.scrollY >= maxY - dp(48)
                    if (chatAtBottom) pendingNewMsgs = 0
                    updateJumpLatestBtn()
                }
            }
            preRenderValid -> {
                // 界面重建（头像/媒体下载回调）锚住当前消息保持阅读位置，不跳
                val y = preRenderScrollY
                val anchor = preRenderAnchor
                postScroll {
                    val maxY = maxOf(0, content.height - pageScroll.height)
                    var target = y
                    if (anchor != null) {
                        for (i in 0 until content.childCount) {
                            val child = content.getChildAt(i)
                            if ((child.tag as? Long) == anchor.msgId) {
                                target = child.top - anchor.offset; break
                            }
                        }
                    }
                    pageScroll.scrollTo(0, target.coerceIn(0, maxY))
                    updateJumpLatestBtn()
                }
            }
            else -> pendingPrependAdjust = false
        }
        updateJumpLatestBtn()
    }

    // 气泡：宽度自适应内容（wrap_content，上限屏宽 78%），不撑满整行
    private fun chatBubble(m: ChatMsg, inThread: Boolean = false): View {
        val maxBubbleW = (resources.displayMetrics.widthPixels * 0.72f).toInt()
        val noBubble = m.kind == "sticker" || m.kind == "emoji"
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-2, -2)
            if (!noBubble) {
                val padH = if (m.kind == "photo" || m.kind == "video" ||
                    m.kind == "animation" || m.kind == "videonote") dp(5) else dp(14)
                val padV = if (padH == dp(5)) dp(5) else dp(9)
                setPadding(padH, padV, padH, padV)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(if (m.outgoing) cPrimary else cSurface)
                    if (!m.outgoing) setStroke(maxOf(1, dp(1)), cOutlineVariant)
                }
            }
        }
        fun bubbleText(s: String, size: Float = 16f,
                       spans: List<MsgSpan> = emptyList()): TextView =
            TextView(this).apply {
                text = linkifyText(s, spans, m.outgoing && !noBubble)
                textSize = size
                setTextColor(if (m.outgoing && !noBubble) cOnPrimary else cOnSurface)
                highlightColor = Color.TRANSPARENT
                maxWidth = maxBubbleW - dp(28)
                layoutParams = LinearLayout.LayoutParams(-2, -2)
                if (spans.any { it.kind in LINK_KINDS }) {
                    attachSpanTap(this, spans,
                        { span -> onSpanTap(span, m, inThread) },
                        { showMessageMenu(m) })
                }
            }
        fun captionView() {
            if (m.caption.isNotBlank()) bubble.addView(
                bubbleText(m.caption, spans = m.captionSpans).apply {
                setPadding(dp(6), dp(6), dp(6), dp(3))
            })
        }
        fun mediaSize(maxW: Int, maxH: Int): Pair<Int, Int> {
            var w = if (m.width > 0) m.width else 320
            var h = if (m.height > 0) m.height else 240
            val scale = minOf(maxW.toFloat() / w, maxH.toFloat() / h, 1.6f)
            w = (w * scale).toInt().coerceAtLeast(dp(110))
            h = (h * scale).toInt().coerceAtLeast(dp(80))
            return w to h
        }
        // 图片/视频封面：已下载显示图，没下显示占位，点按下载/打开
        fun mediaImage(maxW: Int, maxH: Int, playOverlay: Boolean): View {
            val (w, h) = mediaSize(maxW, maxH)
            val frame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(w, h)
                isClickable = true; isFocusable = true
                setOnClickListener { onChatMediaTap(m) }
            }
            val img = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(-1, -1)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(13).toFloat()
                    setColor(cPrimaryContainer)
                }
            }
            // 缩略图还没下到就补下（播放完回来封面能恢复，不等整页重拉）
            if (m.thumbPath.isEmpty() && m.thumbFileId != 0 &&
                m.thumbFileId != m.fileId) tg.download(m.thumbFileId, 24)
            val bmp = mediaCoverBmp(m, 384, 384)
            if (bmp != null) {
                img.setImageBitmap(bmp)
                img.clipToOutline = true
                img.outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, dp(13).toFloat())
                    }
                }
            } else {
                img.setImageResource(when (m.kind) {
                    "video", "animation", "videonote" -> R.drawable.ic_play
                    else -> R.drawable.ic_image
                })
                img.imageTintList = ColorStateList.valueOf(cOnPrimaryContainer)
                img.scaleType = ImageView.ScaleType.CENTER_INSIDE
                val pad = dp(36); img.setPadding(pad, pad, pad, pad)
            }
            frame.addView(img)
            if (playOverlay) {
                frame.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_play)
                    setColorFilter(Color.WHITE)
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(Color.argb(140, 0, 0, 0))
                    }
                    layoutParams = FrameLayout.LayoutParams(dp(52), dp(52)).apply {
                        gravity = Gravity.CENTER
                    }
                })
            }
            return frame
        }
        fun stateLabel(): String = when {
            (m.kind == "video" || m.kind == "animation" || m.kind == "videonote" ||
                m.kind == "audio" || m.kind == "voice") &&
                m.localPath.isEmpty() -> "点开播放 · 边下边播"
            m.localPath.isNotEmpty() -> "已下载 · 点开"
            m.downloading && m.size > 0 ->
                "下载中 ${m.downloaded * 100 / m.size}% · 点暂停"
            m.downloading -> "下载中… · 点暂停"
            else -> "点下载"
        }
        fun mediaMeta(label: String) {
            bubble.addView(TextView(this).apply {
                text = label
                textSize = 13f
                setTextColor(
                    if (m.outgoing) cOnPrimary else cOnSurfaceVariant)
                setPadding(dp(6), dp(5), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            })
        }
        // 文件/音频/语音行：图标 + 名字 + 大小/时长/状态，点按下载/打开
        fun fileRow(iconRes: Int, title: String, sub: String) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(-2, -2)
                isClickable = true; isFocusable = true
                setOnClickListener { onChatMediaTap(m) }
            }
            // 音频专辑封面/文件缩略图：有就显示封面，没有才用图标；
            // 同样不能拿音频/文件本体当图片解（下载完封面变灰同因）
            if (m.thumbPath.isEmpty() && m.thumbFileId != 0 &&
                m.thumbFileId != m.fileId) tg.download(m.thumbFileId, 24)
            val coverBmp = mediaCoverBmp(m, 126, 126)
            row.addView(ImageView(this).apply {
                if (coverBmp != null) {
                    setImageBitmap(coverBmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height,
                                dp(9).toFloat())
                        }
                    }
                } else {
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(
                        if (m.outgoing) cOnPrimary else cOnPrimaryContainer)
                    setPadding(dp(9), dp(9), dp(9), dp(9))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(if (m.outgoing) Color.argb(60, 255, 255, 255)
                                 else cPrimaryContainer)
                    }
                }
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            }
            col.addView(bubbleText(title).apply {
                maxWidth = dp(210)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            col.addView(TextView(this).apply {
                text = sub
                textSize = 13f
                setTextColor(if (m.outgoing) cOnPrimary else cOnSurfaceVariant)
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            })
            row.addView(col)
            bubble.addView(row)
        }
        when (m.kind) {
            "text" -> bubble.addView(bubbleText(m.text.ifBlank { "[消息]" },
                spans = if (m.text.isBlank()) emptyList() else m.spans))
            "photo" -> {
                bubble.addView(mediaImage(dp(240), dp(320), false))
                // 状态行常驻：下载完去掉这一行气泡变矮，视口跟着跳
                mediaMeta(stateLabel())
                captionView()
            }
            "video", "animation" -> {
                bubble.addView(mediaImage(dp(240), dp(320), true))
                mediaMeta(listOf(
                    if (m.kind == "animation") "动图" else "视频",
                    fmtDur(m.duration), fmtSize(m.size), stateLabel()
                ).filter { it.isNotEmpty() }.joinToString(" · "))
                captionView()
            }
            "videonote" -> {
                bubble.addView(mediaImage(dp(190), dp(190), true))
                mediaMeta(listOf("视频消息", fmtDur(m.duration), stateLabel())
                    .filter { it.isNotEmpty() }.joinToString(" · "))
            }
            "sticker" -> {
                // 固定尺寸框：没下时 emoji 占位、下完换图，高度不变不跳
                if (m.thumbPath.isEmpty() && m.thumbFileId != 0 &&
                    m.thumbFileId != m.fileId) tg.download(m.thumbFileId, 24)
                val bmp = mediaCoverBmp(m, 256, 256)
                val (w, h) = mediaSize(dp(150), dp(150))
                val frame = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(w, h)
                    isClickable = true
                    setOnClickListener { onChatMediaTap(m) }
                }
                if (bmp != null) {
                    frame.addView(ImageView(this).apply {
                        setImageBitmap(bmp)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        layoutParams = FrameLayout.LayoutParams(-1, -1)
                    })
                } else {
                    // 动态贴纸（tgs/webm）解不了图，显示对应 emoji，点按下载
                    frame.addView(bubbleText(m.text.ifBlank { "[贴纸]" }, 56f).apply {
                        gravity = Gravity.CENTER
                        layoutParams = FrameLayout.LayoutParams(-1, -1)
                    })
                }
                bubble.addView(frame)
                if (m.mimeType != "image/webp") bubble.addView(TextView(this).apply {
                    text = "动态贴纸 · ${stateLabel()}"
                    textSize = 12f
                    setTextColor(cOnSurfaceVariant)
                    layoutParams = LinearLayout.LayoutParams(-2, -2)
                })
            }
            "document" -> {
                fileRow(R.drawable.ic_doc,
                    m.fileName.ifBlank { "文件" },
                    listOf(fmtSize(m.size), stateLabel())
                        .filter { it.isNotEmpty() }.joinToString(" · "))
                captionView()
            }
            "audio" -> {
                fileRow(R.drawable.ic_music,
                    m.fileName.ifBlank { "音频" },
                    listOf(fmtDur(m.duration), fmtSize(m.size), stateLabel())
                        .filter { it.isNotEmpty() }.joinToString(" · "))
                captionView()
            }
            "voice" -> {
                fileRow(R.drawable.ic_play,
                    "语音 ${fmtDur(m.duration)}".trim(),
                    listOf(fmtSize(m.size), stateLabel())
                        .filter { it.isNotEmpty() }.joinToString(" · "))
                captionView()
            }
            "emoji", "dice" -> bubble.addView(bubbleText(m.text, 44f))
            else -> bubble.addView(bubbleText(m.text.ifBlank { "[消息]" }))
        }
        // 机器人内联键盘（搜索机器人分页菜单：上一页/下一页/页码都在这）
        if (m.buttons.isNotEmpty()) {
            val btnBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(7), 0, dp(1))
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
            for (rowBtns in m.buttons) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                }
                for (btn in rowBtns) {
                    row.addView(TextView(this).apply {
                        text = btn.text
                        textSize = 14f
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        minWidth = dp(56)
                        setPadding(dp(10), dp(9), dp(10), dp(9))
                        setTextColor(if (m.outgoing && !noBubble) cOnPrimary
                            else cOnPrimaryContainer)
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = dp(12).toFloat()
                            setColor(if (m.outgoing && !noBubble)
                                Color.argb(46, 255, 255, 255) else cPrimaryContainer)
                        }
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                            leftMargin = dp(2); rightMargin = dp(2)
                            topMargin = dp(2); bottomMargin = dp(2)
                        }
                        isClickable = true; isFocusable = true
                        setOnClickListener { v -> onBotButton(btn, m, inThread, v) }
                    })
                }
                btnBox.addView(row)
            }
            bubble.addView(btnBox)
        }
        // 评论入口：replyCount>=0 表示 TDLib 给了留言串信息
        // （频道开了评论，哪怕 0 条；或群消息已有回复）。
        // 没开评论区的频道 replyInfo 为空（-1），不给评论按钮——
        // 旧版所有频道帖都给按钮，点进去必然打不开被弹回来。
        if (!inThread && m.replyCount >= 0) {
            val fg = if (m.outgoing && !noBubble) cOnPrimary else cOnSurfaceVariant
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(7), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(-2, -2)
                isClickable = true; isFocusable = true
                setOnClickListener { enterComments(m) }
            }
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_comment)
                imageTintList = ColorStateList.valueOf(fg)
                layoutParams = LinearLayout.LayoutParams(dp(17), dp(17))
            })
            row.addView(TextView(this).apply {
                text = if (m.replyCount > 0) "评论 ${m.replyCount}" else "评论"
                textSize = 13f
                setTextColor(fg)
                setPadding(dp(5), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            })
            bubble.addView(row)
        }
        // 长按气泡弹菜单（编辑/复制/删除）。
        // 根因修复（v2.6.1）：旧版给气泡里每一个子视图都挂长按，
        // 图片/播放钮/文件名这些不可点的子视图被设成 longClickable 后
        // 会消费掉按下事件，父层媒体框/文件行/评论行的点击永远收不到，
        // 频道里视频、音频、图片、评论入口点下去全无反应（连提示都没有）。
        // 改成只给气泡本身和本来就可点的层（媒体框、文件行、评论行、
        // 机器人按钮）挂长按；不可点子视图显式关掉点击/长按，
        // 触摸自然落到可点父层：短按打开媒体，长按弹菜单，两不耽误。
        fun attachLong(v: View, isBubble: Boolean = false) {
            if (isBubble || v.isClickable) {
                v.isLongClickable = true
                v.setOnLongClickListener { showMessageMenu(m); true }
            } else {
                v.isClickable = false
                v.isLongClickable = false
            }
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) attachLong(v.getChildAt(i))
            }
        }
        // 媒体气泡整块可点：点封面、状态行、说明文字都打开，
        // 不用非得点中封面；链接片段和评论/机器人按钮是子层先消费，
        // 不会被整块点击抢走。长按仍弹菜单（长按后不触发点击）。
        if (m.kind in setOf("photo", "video", "animation", "videonote",
                "audio", "voice", "document", "sticker")) {
            bubble.isClickable = true; bubble.isFocusable = true
            bubble.setOnClickListener { onChatMediaTap(m) }
        }
        attachLong(bubble, isBubble = true)
        return bubble
    }

    private data class CardMenuItem(
        val iconRes: Int, val label: String, val danger: Boolean = false,
        val action: () -> Unit
    )

    // 长按菜单统一样式（Guo 截图）：大圆角白卡、图标行、危险项红色
    // 分隔线，不用磨砂玻璃。消息长按和会话长按共用。
    private fun showCardMenu(items: List<CardMenuItem>) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.WHITE)
                setStroke(maxOf(1, dp(1)), Color.rgb(232, 232, 232))
            }
            elevation = dp(10).toFloat()
            // 阴影轮廓跟圆角走，不用默认的矩形 bounds，
            // 否则圆角外会露出灰色方角（Guo 截图）
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height,
                        dp(28).toFloat())
                }
            }
        }
        // 对话框窗口只包住卡片时，elevation 阴影伸出窗口被裁成
        // 底部左右两块灰色矩形。外面套一层透明留白给阴影落，
        // 点留白处关菜单（等同点窗口外）。
        lateinit var dialog: android.app.Dialog
        val wrap = FrameLayout(this).apply {
            setPadding(dp(28), dp(28), dp(28), dp(32))
            clipChildren = false
            clipToPadding = false
            isClickable = true
            setOnClickListener { dialog.dismiss() }
            addView(card)
        }
        card.isClickable = true // 点卡片空白处不穿透到留白关闭
        dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(wrap)
            window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window?.setDimAmount(0.25f)
        }
        var firstDanger = true
        for (item in items) {
            if (item.danger && firstDanger && card.childCount > 0) {
                card.addView(View(this).apply {
                    setBackgroundColor(Color.rgb(235, 235, 235))
                    layoutParams = LinearLayout.LayoutParams(-1, maxOf(1, dp(1))).apply {
                        leftMargin = dp(18); rightMargin = dp(18)
                        topMargin = dp(6); bottomMargin = dp(6)
                    }
                })
            }
            if (item.danger) firstDanger = false
            val fg = if (item.danger) Color.rgb(179, 38, 30)
                else Color.rgb(28, 28, 30)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(15), dp(24), dp(15))
                isClickable = true; isFocusable = true
                layoutParams = LinearLayout.LayoutParams(dp(280), -2)
                setOnClickListener { dialog.dismiss(); item.action() }
            }
            row.addView(ImageView(this).apply {
                setImageResource(item.iconRes)
                imageTintList = ColorStateList.valueOf(fg)
                layoutParams = LinearLayout.LayoutParams(dp(25), dp(25))
            })
            row.addView(TextView(this).apply {
                text = item.label
                textSize = 17f
                setTextColor(fg)
                setPadding(dp(20), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            })
            card.addView(row)
        }
        dialog.show()
    }

    // 聊天页会话长按：置顶/取消置顶、归档（只从聊天页删）、
    // 静音/取消静音、删除（私聊/Bot）或退出（群组/频道，红色）
    private fun showChatMenu(e: ContactEntry) {
        val isPrivate = e.scopeKind == "private"
        showCardMenu(listOf(
            CardMenuItem(R.drawable.ic_menu_pin,
                if (e.pinned) "取消置顶" else "置顶") {
                tg.togglePin(e.chatId, !e.pinned)
                toast(if (e.pinned) "已取消置顶" else "已置顶")
                scheduleRender(400)
            },
            CardMenuItem(R.drawable.ic_menu_archive, "归档") {
                tg.removeFromChatList(e.chatId)
                toast("已归档，只从聊天页移除")
                render()
            },
            CardMenuItem(R.drawable.ic_menu_mute,
                if (e.muted) "取消静音" else "静音") {
                tg.toggleMute(e.chatId, !e.muted)
                toast(if (e.muted) "已取消静音" else "已静音")
                scheduleRender(400)
            },
            CardMenuItem(R.drawable.ic_menu_delete,
                if (isPrivate) "删除" else "退出", danger = true) {
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle(e.name.ifBlank { "未命名" })
                    .setMessage(if (isPrivate)
                        "删除这个聊天？Telegram 里的聊天记录会一起删掉。"
                    else if (e.scopeKind == "channel")
                        "退出这个频道？退出后不再接收它的消息。"
                    else "退出这个群组？退出后不再接收它的消息。")
                    .setPositiveButton(if (isPrivate) "删除" else "退出") { _, _ ->
                        tg.deleteOrLeaveChat(e.chatId, e.scopeKind)
                        toast(if (isPrivate) "已删除" else "已退出")
                        scheduleRender(600)
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        ))
    }

    // 消息长按菜单：大圆角白卡、图标行、删除红色分隔线（Guo 截图样式），
    // 不用磨砂玻璃。权限以 TDLib GetMessageProperties 为准：
    // 能编辑才给「编辑」，能删才给「删除」，有文字/说明才给「复制」。
    private fun showMessageMenu(m: ChatMsg) {
        val chatId = if (m.chatId != 0L) m.chatId
            else openChatId ?: return
        tg.messageProperties(chatId, m.id) { canEdit, canDelAll, canDelSelf ->
            ui.post {
                if (isFinishing || isDestroyed) return@post
                val copyText = when {
                    m.kind == "text" -> m.text
                    m.caption.isNotBlank() -> m.caption
                    m.text.isNotBlank() && m.kind != "sticker" -> m.text
                    else -> ""
                }
                val items = mutableListOf<Triple<Int, String, () -> Unit>>()
                if (canEdit) items.add(Triple(R.drawable.ic_menu_edit, "编辑") {
                    showEditMessageDialog(m, chatId)
                })
                if (copyText.isNotBlank()) items.add(
                    Triple(R.drawable.ic_menu_copy, "复制") {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        cm.setPrimaryClip(
                            android.content.ClipData.newPlainText("消息", copyText))
                        toast("已复制")
                    })
                if (items.isEmpty() && !canDelAll && !canDelSelf) {
                    toast("这条消息没有可操作项")
                    return@post
                }
                val menuItems = items.map { (icon, label, action) ->
                    CardMenuItem(icon, label, action = action)
                }.toMutableList()
                if (canDelAll || canDelSelf) {
                    menuItems.add(CardMenuItem(
                        R.drawable.ic_menu_delete, "删除", danger = true) {
                        tg.deleteMessage(chatId, m.id, canDelAll)
                    })
                }
                showCardMenu(menuItems)
            }
        }
    }

    // 编辑自己消息：文字改正文，媒体改说明；保存走 TDLib EditMessageText/Caption
    private fun showEditMessageDialog(m: ChatMsg, chatId: Long) {
        val isCaption = m.kind != "text"
        val edit = EditText(this).apply {
            setText(if (isCaption) m.caption else m.text)
            setSelection(text.length)
            textSize = 16f
            setTextColor(Color.rgb(28, 28, 30))
            hint = if (isCaption) "说明" else "消息"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 2; maxLines = 8
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.rgb(247, 246, 243))
                setStroke(maxOf(1, dp(1)), Color.rgb(232, 232, 232))
            }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.WHITE)
            }
            addView(TextView(this@MainActivity).apply {
                text = if (isCaption) "编辑说明" else "编辑消息"
                textSize = 18f
                setTextColor(Color.rgb(28, 28, 30))
                setPadding(dp(2), 0, 0, dp(12))
            })
            addView(edit, LinearLayout.LayoutParams(dp(300), -2))
        }
        val dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(card)
            window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window?.setDimAmount(0.25f)
            window?.setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }
        btnRow.addView(TextView(this).apply {
            text = "取消"; textSize = 16f
            setTextColor(Color.rgb(110, 110, 115))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            setOnClickListener { dialog.dismiss() }
        })
        btnRow.addView(TextView(this).apply {
            text = "保存"; textSize = 16f
            setTextColor(Color.rgb(28, 28, 30))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(10), dp(8), dp(10))
            isClickable = true
            setOnClickListener {
                val t = edit.text.toString().trim()
                if (!isCaption && t.isEmpty()) { toast("消息不能为空"); return@setOnClickListener }
                dialog.dismiss()
                tg.editMessage(chatId, m.id, t, isCaption)
            }
        })
        card.addView(btnRow)
        dialog.show()
        edit.requestFocus()
    }

    private fun onChatMediaTap(m: ChatMsg) {
        if (m.fileId == 0) { toast("这个媒体还没加载出来，稍等再点"); return }
        // 图片进内置查看器：同会话所有图片左右滑翻，原图没下完先看缩略图自动下。
        // 频道里以文件形式发的图片（document + image/*）同样进查看器，
        // 旧版只认 photo，点下去只会下载/跳外部，看着就是图片打不开。
        val isPhoto = m.kind == "photo" ||
            (m.kind == "document" && m.mimeType.startsWith("image/"))
        if (isPhoto) {
            val source = if (openThreadMsgId != null) threadMsgs else chatMsgs
            val photos = source.filter {
                (it.kind == "photo" ||
                    (it.kind == "document" && it.mimeType.startsWith("image/"))) &&
                    it.fileId != 0
            }
            openPhotoViewer(photos.map { p ->
                ViewerItem(p.fileId, p.caption, p.mimeType.ifBlank { "image/jpeg" },
                    p.fileName, { p.localPath }, { p.thumbPath },
                    { p.downloading },
                    { if (!p.downloading && p.localPath.isEmpty()) {
                        p.downloading = true; tg.download(p.fileId)
                        if (p.thumbFileId != 0 && p.thumbPath.isEmpty())
                            tg.download(p.thumbFileId, 24)
                    } }, p.thumbFileId)
            }, photos.indexOf(m).coerceAtLeast(0))
            return
        }
        if (m.kind == "video" || m.kind == "animation" || m.kind == "videonote" ||
            m.kind == "audio" || m.kind == "voice" ||
            (m.kind == "document" && (m.mimeType.startsWith("video/") ||
                m.mimeType.startsWith("audio/")))) {
            openVideoPlayer(
                m.fileId, m.size,
                m.fileName.ifBlank {
                    when (m.kind) {
                        "animation" -> "动图"
                        "videonote" -> "视频消息"
                        "audio" -> "音频"
                        "voice" -> "语音"
                        else -> "视频"
                    }
                },
                m.caption, m.thumbPath, m.kind == "animation") { m.localPath }
            return
        }
        when {
            m.localPath.isNotEmpty() && File(m.localPath).exists() -> {
                try {
                    val uri = XiaoluFileProvider.uriFor(File(m.localPath))
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri,
                            m.mimeType.takeIf { it.contains("/") } ?: "*/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                } catch (e: Exception) {
                    toast("打不开这个文件")
                }
            }
            m.downloading -> {
                tg.cancelDownload(m.fileId)
                m.downloading = false
                toast("已暂停下载")
                render()
            }
            else -> {
                m.downloading = true
                toast("开始下载")
                tg.download(m.fileId)
                render()
            }
        }
    }

    // ---------- 内置图片查看器 ----------
    // 点图片全屏查看：双指缩放、拖动、双击放大/还原，未放大时左右滑看
    // 同会话（或同文件夹）图片，顶栏关闭/计数/保存/分享，点一下显隐顶栏。
    private fun openPhotoViewer(items: List<ViewerItem>, index: Int) {
        if (items.isEmpty()) return
        closePhotoViewer()
        viewerItems = items
        viewerIndex = index.coerceIn(0, items.size - 1)
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            isClickable = true
        }
        val img = ZoomImageView(this)
        img.layoutParams = FrameLayout.LayoutParams(-1, -1)
        img.onSwipe = { dir ->
            val next = viewerIndex + dir
            if (next in viewerItems.indices) {
                viewerIndex = next
                showViewerImage(enterDir = dir)
                true
            } else false
        }
        img.onTap = {
            val show = viewerTopBar?.visibility != View.VISIBLE
            viewerTopBar?.visibility = if (show) View.VISIBLE else View.GONE
            viewerCaption?.visibility =
                if (show && viewerCaptionText?.text?.isNotBlank() == true)
                    View.VISIBLE else View.GONE
        }
        overlay.addView(img)
        viewerImg = img
        // 顶栏：关闭 + 计数 + 保存 + 分享，半透明黑底。
        // 覆盖层挂 decorView 全屏，顶栏要避让状态栏高度，否则按钮被状态栏盖住点不到。
        val statusBarH = resources.getIdentifier(
            "status_bar_height", "dimen", "android").let {
            if (it > 0) resources.getDimensionPixelSize(it) else dp(24)
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(10) + statusBarH, dp(6), dp(10))
            setBackgroundColor(Color.argb(140, 0, 0, 0))
            layoutParams = FrameLayout.LayoutParams(-1, -2).apply {
                gravity = Gravity.TOP
            }
        }
        fun barBtn(res: Int, desc: String, onClick: () -> Unit) =
            ImageButton(this).apply {
                setImageResource(res)
                contentDescription = desc
                setColorFilter(Color.WHITE)
                setBackgroundResource(android.R.drawable.list_selector_background)
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
                setOnClickListener { onClick() }
            }
        topBar.addView(barBtn(R.drawable.ic_close, "关闭") { closePhotoViewer() })
        viewerCounter = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        topBar.addView(viewerCounter)
        topBar.addView(barBtn(R.drawable.ic_download, "保存") { saveViewerImage() })
        topBar.addView(barBtn(R.drawable.ic_share, "分享") { shareViewerImage() })
        overlay.addView(topBar)
        viewerTopBar = topBar
        // 说明文字：底部半透明条，默认折叠限高（约 3 行），长文点「展开」
        // 后在条内滚动，最高不超过屏高 42%，不再铺满全屏盖住图片。
        val capText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            setLineSpacing(0f, 1.25f)
            setPadding(dp(18), dp(10), dp(18), dp(6))
            layoutParams = FrameLayout.LayoutParams(-1, -2)
        }
        val capScroll = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            addView(capText)
        }
        val capToggle = TextView(this).apply {
            setTextColor(Color.argb(220, 255, 255, 255))
            textSize = 13f
            gravity = Gravity.END
            setPadding(dp(18), dp(2), dp(18), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            visibility = View.GONE
            setOnClickListener {
                viewerCaptionExpanded = !viewerCaptionExpanded
                applyViewerCaptionHeight()
            }
        }
        viewerCaptionText = capText
        viewerCaptionScroll = capScroll
        viewerCaptionToggle = capToggle
        viewerCaptionExpanded = false
        viewerCaption = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(-1, -2).apply {
                gravity = Gravity.BOTTOM
            }
            visibility = View.GONE
            addView(capScroll)
            addView(capToggle)
        }
        overlay.addView(viewerCaption)
        viewerOverlay = overlay
        (window.decorView as android.view.ViewGroup).addView(overlay)
        showViewerImage()
    }

    private fun closePhotoViewer() {
        val overlay = viewerOverlay ?: return
        viewerGen++
        (overlay.parent as? android.view.ViewGroup)?.removeView(overlay)
        viewerOverlay = null
        viewerImg = null; viewerCounter = null
        viewerCaption = null; viewerCaptionText = null
        viewerCaptionScroll = null; viewerCaptionToggle = null
        viewerCaptionExpanded = false; viewerTopBar = null
        viewerItems = emptyList()
        viewerShownPath = ""
        for (bmp in viewerCache.values) if (!bmp.isRecycled) bmp.recycle()
        viewerCache.clear()
        viewerBmp = null
    }

    private fun showViewerImage(
        preserveTransform: Boolean = false, enterDir: Int = 0
    ) {
        val item = viewerItems.getOrNull(viewerIndex) ?: return
        val img = viewerImg ?: return
        val gen = ++viewerGen
        // 原图没下完先看缩略图，后台下原图，下完 onFile 回调换图（保缩放位置）
        if (item.getPath().isEmpty()) item.startDownload()
        val path = item.getPath().ifEmpty { item.getThumb() }
        viewerCounter?.text = "${viewerIndex + 1} / ${viewerItems.size}"
        val state = if (item.getPath().isEmpty()) "原图下载中…" else ""
        val cap = listOf(item.caption, state).filter { it.isNotBlank() }
            .joinToString("\n")
        if (!preserveTransform) {
            viewerCaptionText?.text = cap
            viewerCaptionExpanded = false
            viewerCaptionScroll?.scrollTo(0, 0)
            applyViewerCaptionHeight()
            viewerCaption?.visibility =
                if (cap.isNotBlank() && viewerTopBar?.visibility == View.VISIBLE)
                    View.VISIBLE else View.GONE
        } else if (viewerCaptionText?.text?.toString() != cap) {
            viewerCaptionText?.text = cap
            applyViewerCaptionHeight()
        }
        if (path.isEmpty() || !File(path).exists()) {
            viewerShownPath = ""
            viewerBmp = null
            img.setViewerBitmap(null)
            return
        }
        val cached = viewerCache[path]
        if (cached != null && !cached.isRecycled) {
            // 命中缓存（邻图预取过）直接显示，翻图零等待
            viewerCache.remove(path); viewerCache[path] = cached
            viewerShownPath = path
            viewerBmp = cached
            img.setViewerBitmap(cached, preserveTransform, enterDir)
            trimViewerCache()
            prefetchViewerNeighbors()
            return
        }
        // 先拿缩略图顶上（小图主线程解码不卡），原图后台解完再换
        val thumb = item.getThumb()
        if (!preserveTransform && thumb.isNotEmpty() && thumb != path &&
            File(thumb).exists()) {
            decodeCover(thumb, 540, 720)?.let {
                viewerShownPath = thumb
                img.setViewerBitmap(it, false, enterDir)
            }
        }
        val wasThumb = viewerShownPath == thumb && thumb.isNotEmpty()
        viewerDecodeExec.execute {
            val bmp = decodeViewerBitmap(path)
            ui.post {
                if (bmp == null) return@post
                if (viewerOverlay == null) { bmp.recycle(); return@post }
                val oldBmp = viewerCache.put(path, bmp)
                if (oldBmp != null && oldBmp !== bmp && oldBmp !== viewerBmp &&
                    !oldBmp.isRecycled) oldBmp.recycle()
                if (gen == viewerGen &&
                    viewerItems.getOrNull(viewerIndex)?.fileId == item.fileId) {
                    viewerShownPath = path
                    viewerBmp = bmp
                    // 缩略图换原图保住当前缩放/位置，不把用户正看的局部打回全图
                    img.setViewerBitmap(bmp, preserveTransform || wasThumb, 0)
                }
                trimViewerCache()
                if (gen == viewerGen) prefetchViewerNeighbors()
            }
        }
    }

    // 预取前后邻图（只解已下载的，不额外下原图耗流量），滑过去即显
    private fun prefetchViewerNeighbors() {
        val gen = viewerGen
        for (idx in listOf(viewerIndex - 1, viewerIndex + 1)) {
            val n = viewerItems.getOrNull(idx) ?: continue
            val path = n.getPath()
            if (path.isEmpty() || !File(path).exists()) continue
            if (viewerCache.containsKey(path)) continue
            viewerDecodeExec.execute {
                val bmp = decodeViewerBitmap(path) ?: return@execute
                ui.post {
                    if (viewerOverlay == null || gen != viewerGen) {
                        bmp.recycle(); return@post
                    }
                    if (!viewerCache.containsKey(path)) viewerCache[path] = bmp
                    else bmp.recycle()
                    trimViewerCache()
                }
            }
        }
    }

    // 缓存封顶 3 张 / 56MB，淘汰最旧的（当前显示的不淘汰）
    private fun trimViewerCache() {
        var bytes = viewerCache.values.sumOf { it.byteCount.toLong() }
        val it = viewerCache.entries.iterator()
        while ((viewerCache.size > 3 || bytes > 56L * 1024 * 1024) && it.hasNext()) {
            val e = it.next()
            if (e.key == viewerShownPath) continue
            bytes -= e.value.byteCount
            it.remove()
            if (!e.value.isRecycled) e.value.recycle()
        }
    }

    // 说明条限高：短文按内容高；长文默认折叠约 3 行，展开后条内滚动，
    // 最高屏高 42%。切换图片时回到折叠态，不遮图片主体。
    private fun applyViewerCaptionHeight() {
        val scroll = viewerCaptionScroll ?: return
        val toggle = viewerCaptionToggle ?: return
        val cap = viewerCaptionText?.text?.toString().orEmpty()
        val long = cap.length > 140 || cap.count { it == '\n' } >= 3
        toggle.visibility = if (long) View.VISIBLE else View.GONE
        toggle.text = if (viewerCaptionExpanded) "收起说明 ⌃" else "展开说明 ⌄"
        val lp = scroll.layoutParams
        lp.height = when {
            !long -> -2
            viewerCaptionExpanded ->
                minOf(dp(340), (resources.displayMetrics.heightPixels * 0.42f).toInt())
            else -> dp(84)
        }
        scroll.layoutParams = lp
        if (!viewerCaptionExpanded) scroll.scrollTo(0, 0)
    }

    // 查看器解码：长边采样到 2048 内，ARGB 保证画质，单张封顶防爆内存
    private fun decodeViewerBitmap(path: String): android.graphics.Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1024)
            sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        })
    } catch (_: OutOfMemoryError) {
        coverCache.evictAll(); logMem("viewerOOM"); null
    } catch (_: Throwable) { null }

    private fun saveViewerImage() {
        val item = viewerItems.getOrNull(viewerIndex) ?: return
        val path = item.getPath()
        if (path.isEmpty() || !File(path).exists()) {
            toast("原图还没下载完，稍等再保存"); return
        }
        Thread {
            val ok = try {
                val name = File(item.name).name.ifBlank {
                    "xiaolu_${System.currentTimeMillis()}.jpg"
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.Images.Media.MIME_TYPE,
                            item.mime.takeIf { it.contains("/") } ?: "image/jpeg")
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                            android.os.Environment.DIRECTORY_PICTURES + "/小鹿网盘")
                        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(
                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        values) ?: throw IllegalStateException("insert null")
                    try {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            File(path).inputStream().use { it.copyTo(out) }
                        } ?: throw IllegalStateException("stream null")
                    } catch (e: Throwable) {
                        try { contentResolver.delete(uri, null, null) } catch (_: Throwable) {}
                        throw e
                    }
                    values.clear()
                    values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                    true
                } else {
                    val dir = File(getExternalFilesDir(
                        android.os.Environment.DIRECTORY_PICTURES), "小鹿网盘")
                    dir.mkdirs()
                    File(path).copyTo(File(dir, name), overwrite = true)
                    true
                }
            } catch (_: Throwable) { false }
            ui.post { toast(if (ok) "已保存到相册「小鹿网盘」" else "保存失败") }
        }.start()
    }

    private fun shareViewerImage() {
        val item = viewerItems.getOrNull(viewerIndex) ?: return
        val path = item.getPath().ifEmpty { item.getThumb() }
        if (path.isEmpty() || !File(path).exists()) {
            toast("图片还没下载完，稍等再分享"); return
        }
        try {
            val uri = XiaoluFileProvider.uriFor(File(path))
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = item.mime.takeIf { it.contains("/") } ?: "image/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "分享图片"))
        } catch (_: Exception) {
            toast("分享失败")
        }
    }


    // ---------- 内置视频播放器 ----------
    // 聊天/评论/文件夹里的视频点开全屏播放：已下载播本地，没下完走本地
    // Range 流服务边下边播（和黄果短剧同一套，播放器要哪段 TDLib 下哪段），
    // 进度可拖、倍速可切、点画面显隐控制条，不再跳外部播放器。
    private fun openVideoPlayer(
        fileId: Int, size: Long, title: String, caption: String,
        thumbPath: String, loop: Boolean = false, getPath: () -> String
    ) {
        if (fileId == 0) return
        closeVideoPlayer()
        videoFileId = fileId; videoSize = size; videoTitle = title
        videoGetPath = getPath; videoLoop = loop
        videoSpeed = 1f; videoPrepared = false; videoCompleted = false
        videoError = false; videoScrubbing = false; videoSeekOnPreparedMs = 0
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            isClickable = true
            keepScreenOn = true
        }
        val cover = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.5f
        }
        if (thumbPath.isNotEmpty()) {
            decodeCover(thumbPath, 540, 720)?.let { cover.setImageBitmap(it) }
        }
        overlay.addView(cover)
        videoCoverImg = cover
        val video = VideoView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)
        }
        overlay.addView(video)
        videoView = video
        var downMs = 0L; var downX = 0f; var downY = 0f
        video.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downMs = ev.eventTime; downX = ev.x; downY = ev.y
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (ev.eventTime - downMs < 350 &&
                        kotlin.math.abs(ev.x - downX) < dp(24) &&
                        kotlin.math.abs(ev.y - downY) < dp(24)) {
                        val show = videoTopBar?.visibility != View.VISIBLE
                        videoTopBar?.visibility = if (show) View.VISIBLE else View.GONE
                        videoBottomBar?.visibility = if (show) View.VISIBLE else View.GONE
                        if (!show) videoCenterBtn?.visibility = View.GONE
                        else if (!video.isPlaying) videoCenterBtn?.visibility = View.VISIBLE
                    }
                }
            }
            true
        }
        val statusBarH = resources.getIdentifier(
            "status_bar_height", "dimen", "android").let {
            if (it > 0) resources.getDimensionPixelSize(it) else dp(24)
        }
        // 顶栏：返回 + 标题（单行省略）
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8) + statusBarH, dp(16), dp(8))
            setBackgroundColor(Color.argb(120, 0, 0, 0))
            layoutParams = FrameLayout.LayoutParams(-1, -2).apply {
                gravity = Gravity.TOP
            }
        }
        topBar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            contentDescription = "返回"
            setColorFilter(Color.WHITE)
            setBackgroundResource(android.R.drawable.list_selector_background)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { closeVideoPlayer() }
        })
        topBar.addView(TextView(this).apply {
            text = listOf(title, caption).filter { it.isNotBlank() }
                .joinToString(" · ").ifBlank { "视频" }
            setTextColor(Color.WHITE); textSize = 16f
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        overlay.addView(topBar)
        videoTopBar = topBar
        // 中间大播放钮：暂停/播完/出错时显示
        videoCenterBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_play)
            contentDescription = "播放"
            setColorFilter(Color.WHITE)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.argb(150, 0, 0, 0))
            }
            layoutParams = FrameLayout.LayoutParams(dp(76), dp(76)).apply {
                gravity = Gravity.CENTER
            }
            visibility = View.GONE
            setOnClickListener { toggleVideoPlay() }
        }
        overlay.addView(videoCenterBtn)
        // 状态行：缓冲/出错提示，底部控制条上方居中
        videoStatusTv = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f
            gravity = Gravity.CENTER
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(),
                Color.argb(180, 0, 0, 0))
            layoutParams = FrameLayout.LayoutParams(-1, -2).apply {
                gravity = Gravity.BOTTOM
                bottomMargin = dp(92); leftMargin = dp(24); rightMargin = dp(24)
            }
        }
        overlay.addView(videoStatusTv)
        // 底部控制条：播放/暂停 + 当前时间 + 进度拖动 + 总时长 + 倍速
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(14), dp(18))
            setBackgroundColor(Color.argb(120, 0, 0, 0))
            layoutParams = FrameLayout.LayoutParams(-1, -2).apply {
                gravity = Gravity.BOTTOM
            }
        }
        videoPlayBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_pause)
            contentDescription = "播放/暂停"
            setColorFilter(Color.WHITE)
            setBackgroundResource(android.R.drawable.list_selector_background)
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            setOnClickListener { toggleVideoPlay() }
        }
        bottom.addView(videoPlayBtn)
        videoTimeTv = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f
            text = "0:00 / 0:00"
            setPadding(dp(4), 0, dp(4), 0)
        }
        bottom.addView(videoTimeTv)
        videoSeek = SeekBar(this).apply {
            max = 1000
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val dur = videoView?.duration ?: 0
                        if (dur > 0) videoTimeTv?.text =
                            "${fmtDur((dur.toLong() * p / 1000 / 1000).toInt())} / " +
                            fmtDur(dur / 1000)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    videoScrubbing = true
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    videoScrubbing = false
                    val v = videoView ?: return
                    val dur = v.duration
                    if (dur > 0) {
                        videoCompleted = false
                        v.seekTo((dur.toLong() * (sb?.progress ?: 0) / 1000).toInt())
                    }
                }
            })
        }
        bottom.addView(videoSeek)
        videoSpeedBtn = TextView(this).apply {
            text = "1.0x"
            setTextColor(Color.WHITE); textSize = 15f
            gravity = Gravity.CENTER
            minWidth = dp(54)
            setPadding(dp(8), dp(10), dp(4), dp(10))
            setOnClickListener { cycleVideoSpeed() }
        }
        bottom.addView(videoSpeedBtn)
        overlay.addView(bottom)
        videoBottomBar = bottom
        videoOverlay = overlay
        (window.decorView as android.view.ViewGroup).addView(overlay)
        video.setOnPreparedListener { mp ->
            videoMp = mp
            videoPrepared = true; videoError = false
            mp.isLooping = videoLoop
            applyVideoSpeed()
            if (videoSeekOnPreparedMs > 0) {
                mp.seekTo(videoSeekOnPreparedMs)
                videoSeekOnPreparedMs = 0
            }
            videoCoverImg?.visibility = View.GONE
            videoStatusTv?.text = ""
            if (videoWantPlaying && activityResumed) {
                videoCenterBtn?.visibility = View.GONE
                video.start()
                videoPlayBtn?.setImageResource(R.drawable.ic_pause)
            } else {
                videoCenterBtn?.visibility = View.VISIBLE
                videoPlayBtn?.setImageResource(R.drawable.ic_play)
                if (!activityResumed) videoResumeOnShow = videoWantPlaying
            }
        }
        video.setOnInfoListener { _, what, _ ->
            when (what) {
                android.media.MediaPlayer.MEDIA_INFO_BUFFERING_START ->
                    videoStatusTv?.text = "缓冲中…"
                android.media.MediaPlayer.MEDIA_INFO_BUFFERING_END ->
                    if (!videoError) videoStatusTv?.text = ""
            }
            false
        }
        video.setOnCompletionListener {
            if (!videoLoop) {
                videoCompleted = true
                videoPlayBtn?.setImageResource(R.drawable.ic_play)
                videoCenterBtn?.visibility = View.VISIBLE
                videoSeek?.progress = 1000
            }
        }
        video.setOnErrorListener { _, _, _ ->
            videoError = true; videoPrepared = false
            videoStatusTv?.text = "播放出错，点播放重试"
            videoPlayBtn?.setImageResource(R.drawable.ic_play)
            videoCenterBtn?.visibility = View.VISIBLE
            true
        }
        startVideoTick()
        loadVideoSource(0)
    }

    private fun loadVideoSource(seekMs: Int) {
        val video = videoView ?: return
        videoWantPlaying = true
        videoSeekOnPreparedMs = seekMs
        videoPrepared = false; videoCompleted = false; videoError = false
        videoCoverImg?.visibility = View.VISIBLE
        videoSeek?.progress = 0
        videoTimeTv?.text = "0:00 / 0:00"
        try { video.stopPlayback() } catch (_: Throwable) {}
        val local = videoGetPath?.invoke().orEmpty()
        if (local.isNotEmpty() && File(local).exists()) {
            videoStatusTv?.text = "加载中…"
            video.setVideoPath(local)
        } else if (videoSize > 0) {
            // 边下边播：本地流服务按 Range 让 TDLib 同步下载
            videoStatusTv?.text = "边下边播，缓冲中…"
            dramaStreamSizes[videoFileId] = videoSize
            ensureDramaServer()
            if (dramaServerPort == 0) {
                videoStatusTv?.text = "本地播放服务启动失败"
                videoError = true
                videoCenterBtn?.visibility = View.VISIBLE
                return
            }
            video.setVideoURI(Uri.parse(
                "http://127.0.0.1:$dramaServerPort/$videoFileId.mp4?t=$dramaStreamToken"))
        } else {
            // 大小未知没法按段流：先整文件下载，下完再点开
            videoStatusTv?.text = "正在下载，下载完点开播放"
            videoError = true
            tg.download(videoFileId)
            videoCenterBtn?.visibility = View.VISIBLE
            return
        }
        video.requestFocus()
    }

    private fun toggleVideoPlay() {
        val v = videoView ?: return
        if (videoOverlay == null) return
        when {
            videoError -> {
                videoWantPlaying = true
                val pos = try { v.currentPosition } catch (_: Throwable) { 0 }
                loadVideoSource(if (videoCompleted) 0 else pos)
            }
            !videoPrepared -> {
                videoWantPlaying = !videoWantPlaying
                videoPlayBtn?.setImageResource(
                    if (videoWantPlaying) R.drawable.ic_pause else R.drawable.ic_play)
                videoCenterBtn?.visibility =
                    if (videoWantPlaying) View.GONE else View.VISIBLE
            }
            v.isPlaying -> {
                videoWantPlaying = false
                v.pause()
                videoPlayBtn?.setImageResource(R.drawable.ic_play)
                videoCenterBtn?.visibility = View.VISIBLE
            }
            else -> {
                videoWantPlaying = true
                if (videoCompleted) {
                    v.seekTo(0); videoCompleted = false
                }
                v.start()
                videoPlayBtn?.setImageResource(R.drawable.ic_pause)
                videoCenterBtn?.visibility = View.GONE
            }
        }
    }

    private fun cycleVideoSpeed() {
        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - videoSpeed) < 0.01f }
        videoSpeed = speeds[(idx + 1).mod(speeds.size)]
        videoSpeedBtn?.text = "${videoSpeed}x"
        applyVideoSpeed()
    }

    private fun applyVideoSpeed() {
        val mp = videoMp ?: return
        try {
            mp.playbackParams = mp.playbackParams.setSpeed(videoSpeed)
        } catch (_: Throwable) {}
    }

    private fun startVideoTick() {
        stopVideoTick()
        val r = object : Runnable {
            override fun run() {
                if (videoOverlay == null) return
                val v = videoView
                if (v != null && videoPrepared && v.duration > 0 && !videoScrubbing) {
                    videoSeek?.progress =
                        (v.currentPosition.toLong() * 1000 / v.duration).toInt()
                    videoTimeTv?.text =
                        "${fmtDur(v.currentPosition / 1000)} / ${fmtDur(v.duration / 1000)}"
                }
                ui.postDelayed(this, 500)
            }
        }
        videoTick = r
        ui.postDelayed(r, 500)
    }

    private fun stopVideoTick() {
        videoTick?.let { ui.removeCallbacks(it) }
        videoTick = null
    }

    private fun closeVideoPlayer() {
        val overlay = videoOverlay ?: return
        stopVideoTick()
        try { videoView?.stopPlayback() } catch (_: Throwable) {}
        (overlay.parent as? android.view.ViewGroup)?.removeView(overlay)
        videoOverlay = null; videoView = null; videoMp = null
        videoTopBar = null; videoBottomBar = null; videoCenterBtn = null
        videoPlayBtn = null; videoSeek = null; videoTimeTv = null
        videoStatusTv = null; videoSpeedBtn = null; videoCoverImg = null
        videoGetPath = null; videoFileId = 0; videoSize = 0
        videoPrepared = false; videoCompleted = false; videoError = false
        videoResumeOnShow = false
    }

// ---------- 黄果短剧 ----------
// 发现页卡片点进竖屏播放页：默认第一集，看过按历史（哪集+进度）续播；
// 上下滑切不同剧；右上三杠打开剧集发现页，按第三个标签（题材）分类。
// 频道帖标签格式：#黄果短剧 #第1季 #题材，留言区视频按顺序就是集数。
private var dramaOverlay: FrameLayout? = null
private var dramaCatalog: FrameLayout? = null
private var catalogSwipeDownX = 0f
private var catalogSwipeDownY = 0f
private var catalogSwipeDownMs = 0L
private var catalogSwiping = false
private var dramaEpSheet: FrameLayout? = null
private var dramaVideo: VideoView? = null
private var dramaFolderId = 0L
private var dramaEpIndex = 0
private var dramaSeekToMs = 0
private var dramaPlaying = false
private var dramaTitleTv: TextView? = null
private var dramaTagsRow: LinearLayout? = null
private var dramaEpTv: TextView? = null
private var dramaStatusTv: TextView? = null
private var dramaSeek: SeekBar? = null
private var dramaTimeTv: TextView? = null
private var dramaPlayBtn: ImageButton? = null
private var dramaCoverImg: ImageView? = null
private var dramaTopBar: LinearLayout? = null
private var dramaBottom: LinearLayout? = null
private var dramaEpStrip: LinearLayout? = null
private var dramaEpStripScroll: HorizontalScrollView? = null
private var dramaClearBtn: ImageButton? = null
private var dramaFullscreenBtn: TextView? = null
private var dramaInfoVisible = true
private var dramaFullscreen = false
private var dramaVideoW = 0
private var dramaVideoH = 0
private var dramaTick: Runnable? = null
private var dramaMp: android.media.MediaPlayer? = null
private var dramaSpeed = 1f
private var dramaSpeedBtn: TextView? = null
private var dramaSaveCounter = 0
private var dramaCenterBtn: ImageButton? = null
private var dramaGestureTv: TextView? = null
private var dramaSpinner: ProgressBar? = null
private var dramaScrubbing = false
private var dramaBuffering = false
private var dramaError = false
private var dramaCatalogResume = false
private var dramaChromeHide: Runnable? = null
private var dramaPendingTap: Runnable? = null
private var dramaGestureHide: Runnable? = null
private var dramaServer: java.net.ServerSocket? = null
private var dramaServerPort = 0
private val dramaStreamSizes = java.util.concurrent.ConcurrentHashMap<Int, Long>()
private val dramaStreamToken = java.util.UUID.randomUUID().toString().replace("-", "")
private val dramaStreamExec = java.util.concurrent.Executors.newFixedThreadPool(4) { r -> Thread(r, "drama-stream").apply { isDaemon = true } }

private fun dramaFolders(): List<Folder> =
    folders.filter { it.tags.firstOrNull() == "黄果短剧" }.asReversed()

private fun dramaPrefs() = getSharedPreferences("drama_history", Context.MODE_PRIVATE)

private fun dramaEpisodes(f: Folder): List<TgFile> =
    f.files.filter { it.kind == "video" && it.fileId != 0 }

private fun openDramaPlayer(folder: Folder? = null) {
    val dramas = dramaFolders()
    if (dramas.isEmpty()) { toast("还没有黄果短剧，频道发帖带 #黄果短剧 标签后这里出现"); return }
    closeDramaPlayer()
    requestedOrientation =
        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    val prefs = dramaPrefs()
    val start = folder ?: dramas.firstOrNull { it.msgId == prefs.getLong("last_folder", 0L) }
        ?: dramas.first()
    val overlay = FrameLayout(this).apply {
        setBackgroundColor(Color.BLACK)
        layoutParams = FrameLayout.LayoutParams(-1, -1)
        isClickable = true
    }
    val cover = ImageView(this).apply {
        layoutParams = FrameLayout.LayoutParams(-1, -1)
        scaleType = ImageView.ScaleType.CENTER_CROP
        alpha = 0.55f
    }
    overlay.addView(cover)
    dramaCoverImg = cover
    val video = VideoView(this).apply {
        layoutParams = FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)
    }
    overlay.addView(video)
    dramaVideo = video
    // 手势状态机（一处判定，互不抢）：
    // 单击=显隐信息栏（暂停时中央大按钮负责播放）；双击左/右=快退/快进10秒、
    // 双击中央=播放/暂停；横滑=拖进度（松手才 seek）；竖滑跟手=切剧；
    // 长按=临时2倍速，松手恢复。顶/底栏与按钮在上层，触摸不落到这里。
    var downY = 0f; var downX = 0f; var downMs = 0L
    var gestureMode = 0 // 0未定 1竖滑切剧 2横滑进度 3长按倍速 4作废
    var lastTapMs = 0L; var lastTapX = 0f; var lastTapY = 0f
    var isDoubleTap = false
    var scrubStartPos = 0; var scrubTarget = 0
    var longPressRun: Runnable? = null
    fun resetDramaFollow(animated: Boolean) {
        for (v in listOf<View?>(dramaVideo, dramaCoverImg)) {
            v ?: continue
            if (animated) v.animate().translationY(0f).setDuration(180)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            else { v.animate().cancel(); v.translationY = 0f }
        }
    }
    video.setOnTouchListener { v, ev ->
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downY = ev.y; downX = ev.x; downMs = ev.eventTime
                gestureMode = 0
                isDoubleTap = ev.eventTime - lastTapMs < 300 &&
                    kotlin.math.abs(ev.x - lastTapX) < dp(64) &&
                    kotlin.math.abs(ev.y - lastTapY) < dp(64)
                if (isDoubleTap) {
                    dramaPendingTap?.let { ui.removeCallbacks(it) }
                    dramaPendingTap = null
                }
                cancelDramaChromeHide()
                val lp = Runnable {
                    if (gestureMode == 0 && dramaVideo?.isPlaying == true) {
                        gestureMode = 3
                        v.performHapticFeedback(
                            android.view.HapticFeedbackConstants.LONG_PRESS)
                        try {
                            dramaMp?.let {
                                it.playbackParams = it.playbackParams
                                    .setSpeed(maxOf(2f, dramaSpeed))
                            }
                        } catch (_: Throwable) {}
                        showDramaGesture("2.0x 快进中", sticky = true)
                    }
                }
                longPressRun = lp
                ui.postDelayed(lp, 450)
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                gestureMode = 4
                longPressRun?.let { ui.removeCallbacks(it) }
                resetDramaFollow(animated = false)
                dramaScrubbing = false
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX; val dy = ev.y - downY
                if (gestureMode == 0 &&
                    maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) > dp(16)) {
                    longPressRun?.let { ui.removeCallbacks(it) }
                    gestureMode = when {
                        kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f -> 1
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f -> 2
                        else -> 0
                    }
                    if (gestureMode == 2) {
                        val dur = dramaVideo?.duration ?: 0
                        if (dur > 0) {
                            dramaScrubbing = true
                            scrubStartPos = dramaVideo?.currentPosition ?: 0
                            scrubTarget = scrubStartPos
                        } else {
                            gestureMode = 4
                            showDramaGesture("缓冲中，稍等")
                        }
                    }
                }
                when (gestureMode) {
                    1 -> {
                        val follow = (dy * 0.55f).coerceIn(-dp(180).toFloat(), dp(180).toFloat())
                        dramaVideo?.translationY = follow
                        dramaCoverImg?.translationY = follow
                    }
                    2 -> {
                        val dur = dramaVideo?.duration ?: 0
                        val w = maxOf(1, v.width)
                        if (dur > 0) {
                            scrubTarget = (scrubStartPos +
                                (dx / w * dur).toInt()).coerceIn(0, dur)
                            dramaSeek?.progress =
                                (scrubTarget.toLong() * 1000 / dur).toInt()
                            dramaTimeTv?.text =
                                "${fmtDur(scrubTarget / 1000)} / ${fmtDur(dur / 1000)}"
                            val delta = (scrubTarget - scrubStartPos) / 1000
                            showDramaGesture(
                                "${if (delta >= 0) "+" else ""}${delta}秒 · ${fmtDur(scrubTarget / 1000)}",
                                sticky = true)
                        }
                    }
                }
            }
            android.view.MotionEvent.ACTION_UP,
            android.view.MotionEvent.ACTION_CANCEL -> {
                longPressRun?.let { ui.removeCallbacks(it) }
                val cancelled = ev.actionMasked ==
                    android.view.MotionEvent.ACTION_CANCEL
                val dx = ev.x - downX; val dy = ev.y - downY
                when {
                    gestureMode == 3 -> {
                        try {
                            dramaMp?.let {
                                it.playbackParams =
                                    it.playbackParams.setSpeed(dramaSpeed)
                            }
                        } catch (_: Throwable) {}
                        hideDramaGesture()
                        scheduleDramaChromeHide()
                    }
                    gestureMode == 1 -> {
                        val fling = ev.eventTime - downMs < 280 &&
                            kotlin.math.abs(dy) > dp(40)
                        resetDramaFollow(animated = true)
                        if (!cancelled && (kotlin.math.abs(dy) > dp(72) || fling)) {
                            switchDrama(if (dy < 0) 1 else -1)
                        } else scheduleDramaChromeHide()
                    }
                    gestureMode == 2 -> {
                        dramaScrubbing = false
                        hideDramaGesture()
                        if (!cancelled) {
                            dramaVideo?.seekTo(scrubTarget)
                            saveDramaHistory()
                        }
                        scheduleDramaChromeHide()
                    }
                    !cancelled && ev.eventTime - downMs < 350 &&
                        kotlin.math.abs(dy) < dp(24) &&
                        kotlin.math.abs(dx) < dp(24) -> {
                        if (isDoubleTap) {
                            lastTapMs = 0
                            val third = v.width / 3f
                            when {
                                ev.x < third -> seekDramaBy(-10_000)
                                ev.x > third * 2 -> seekDramaBy(10_000)
                                else -> toggleDramaPlay()
                            }
                        } else {
                            lastTapMs = ev.eventTime
                            lastTapX = ev.x; lastTapY = ev.y
                            val tap = Runnable {
                                dramaPendingTap = null
                                if (dramaError || dramaWaitingFolderId != 0L ||
                                    dramaFolders().firstOrNull {
                                        it.msgId == dramaFolderId
                                    }?.let { dramaEpisodes(it).isEmpty() } == true) {
                                    toggleDramaPlay() // 出错/没读出：点画面重试
                                } else {
                                    dramaInfoVisible = !dramaInfoVisible
                                    applyDramaChrome()
                                    if (dramaInfoVisible) scheduleDramaChromeHide()
                                }
                            }
                            dramaPendingTap = tap
                            ui.postDelayed(tap, 260)
                        }
                    }
                    else -> scheduleDramaChromeHide()
                }
                gestureMode = 0
            }
        }
        true
    }
    val statusBarH = resources.getIdentifier("status_bar_height", "dimen", "android").let {
        if (it > 0) resources.getDimensionPixelSize(it) else dp(24)
    }
    // 顶栏：左上返回，右上三杠（打开剧集发现页）
    val topBar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(8) + statusBarH, dp(6), dp(8))
        layoutParams = FrameLayout.LayoutParams(-1, -2).apply { gravity = Gravity.TOP }
    }
    fun dramaBarBtn(res: Int, desc: String, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(res)
        contentDescription = desc
        setColorFilter(Color.WHITE)
        setBackgroundResource(android.R.drawable.list_selector_background)
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        setOnClickListener { onClick() }
    }
    topBar.addView(dramaBarBtn(R.drawable.ic_back, "返回") { closeDramaPlayer() })
    topBar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
    topBar.addView(dramaBarBtn(R.drawable.ic_menu_bars, "剧集发现") { openDramaCatalog() })
    overlay.addView(topBar)
    dramaTopBar = topBar
    // 底部信息：标题 / 标签 / 当前集 / 进度条 / 选集条
    val bottom = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(4)) // 信息整体往下靠底
        layoutParams = FrameLayout.LayoutParams(-1, -2).apply { gravity = Gravity.BOTTOM }
    }
    dramaTitleTv = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 16f
        setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), Color.argb(180, 0, 0, 0))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
    }
    bottom.addView(dramaTitleTv)
    dramaTagsRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(8), 0, 0)
    }
    bottom.addView(dramaTagsRow)
    dramaEpTv = TextView(this).apply {
        setTextColor(Color.argb(230, 255, 255, 255)); textSize = 13f
        setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), Color.argb(180, 0, 0, 0))
        setPadding(0, dp(8), 0, 0); maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    bottom.addView(dramaEpTv)
    dramaStatusTv = TextView(this).apply {
        setTextColor(Color.argb(200, 255, 255, 255)); textSize = 12f
        setPadding(0, dp(4), 0, 0)
    }
    bottom.addView(dramaStatusTv)
    val progRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, 0)
    }
    dramaPlayBtn = ImageButton(this).apply {
        setImageResource(R.drawable.ic_pause)
        contentDescription = "播放/暂停"
        setColorFilter(Color.WHITE)
        setBackgroundResource(android.R.drawable.list_selector_background)
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { toggleDramaPlay() }
    }
    progRow.addView(dramaPlayBtn)
    dramaSeek = SeekBar(this).apply {
        max = 1000
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val dur = dramaVideo?.duration ?: 0
                if (dur > 0) {
                    val target = (dur.toLong() * p / 1000).toInt()
                    dramaTimeTv?.text =
                        "${fmtDur(target / 1000)} / ${fmtDur(dur / 1000)}"
                    showDramaGesture(fmtDur(target / 1000), sticky = true)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                dramaScrubbing = true
                cancelDramaChromeHide()
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                dramaScrubbing = false
                hideDramaGesture()
                val v = dramaVideo ?: return
                val dur = v.duration
                if (dur > 0) {
                    v.seekTo((dur.toLong() * (sb?.progress ?: 0) / 1000).toInt())
                    saveDramaHistory()
                }
                scheduleDramaChromeHide()
            }
        })
    }
    progRow.addView(dramaSeek)
    dramaTimeTv = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 13f
        setPadding(dp(8), 0, 0, 0)
    }
    progRow.addView(dramaTimeTv)
    dramaSpeedBtn = TextView(this).apply {
        text = "${dramaSpeed}x"
        setTextColor(Color.WHITE); textSize = 14f
        gravity = Gravity.CENTER
        minWidth = dp(50)
        setPadding(dp(6), dp(8), 0, dp(8))
        setOnClickListener {
            val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
            val idx = speeds.indexOfFirst { kotlin.math.abs(it - dramaSpeed) < 0.01f }
            dramaSpeed = speeds[(idx + 1).mod(speeds.size)]
            text = "${dramaSpeed}x"
            try {
                dramaMp?.let { it.playbackParams = it.playbackParams.setSpeed(dramaSpeed) }
            } catch (_: Throwable) {}
            showDramaGesture("${dramaSpeed}x 倍速")
            scheduleDramaChromeHide()
        }
    }
    progRow.addView(dramaSpeedBtn)
    bottom.addView(progRow)
    // 选集条：点「选集」开抽屉，集数横滑点播，当前集橙色
    val stripRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), dp(76), 0)
    }
    stripRow.addView(TextView(this).apply {
        text = "选集 ›"
        setTextColor(Color.WHITE); textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(8), dp(10), dp(8))
        setOnClickListener { openDramaEpSheet() }
    })
    dramaEpStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    dramaEpStripScroll = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        addView(dramaEpStrip)
    }
    stripRow.addView(dramaEpStripScroll)
    stripRow.addView(TextView(this).apply {
        text = "下一集 ›"
        setTextColor(Color.WHITE); textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(10), dp(8), 0, dp(8))
        setOnClickListener {
            val f = dramaFolders().firstOrNull { it.msgId == dramaFolderId }
            val eps = f?.let { dramaEpisodes(it) } ?: emptyList()
            if (dramaEpIndex + 1 < eps.size) playDramaEpisode(dramaEpIndex + 1, 0)
            else toast("已经是最后一集了")
        }
    })
    bottom.addView(stripRow)
    overlay.addView(bottom)
    dramaBottom = bottom
    // 右下清屏/信息切换：四角展开图标（Guo 画的那种），清屏藏顶栏和底部信息，只留这个按钮
    dramaInfoVisible = true
    dramaFullscreen = false
    dramaVideoW = 0; dramaVideoH = 0
    dramaClearBtn = ImageButton(this).apply {
        setImageResource(R.drawable.ic_expand_corners)
        contentDescription = "清屏"
        setColorFilter(Color.WHITE)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(11), dp(11), dp(11), dp(11))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(Color.argb(110, 0, 0, 0))
            setStroke(dp(1), Color.argb(120, 255, 255, 255))
        }
        layoutParams = FrameLayout.LayoutParams(dp(44), dp(44)).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            rightMargin = dp(16); bottomMargin = dp(14)
        }
        setOnClickListener {
            dramaInfoVisible = !dramaInfoVisible
            applyDramaChrome()
            if (dramaInfoVisible) scheduleDramaChromeHide()
            else cancelDramaChromeHide()
        }
    }
    overlay.addView(dramaClearBtn)
    // 横屏视频画面下方黑边里的「全屏播放」：点后转横屏全屏（竖屏视频不显示）
    dramaFullscreenBtn = TextView(this).apply {
        text = "全屏播放"
        setTextColor(Color.WHITE); textSize = 14f
        gravity = Gravity.CENTER
        setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_expand_corners, 0, 0, 0)
        compoundDrawablePadding = dp(7)
        compoundDrawableTintList = ColorStateList.valueOf(Color.WHITE)
        setPadding(dp(18), dp(9), dp(18), dp(9))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(Color.argb(110, 0, 0, 0))
            setStroke(dp(1), Color.argb(120, 255, 255, 255))
        }
        visibility = View.GONE
        layoutParams = FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        }
        setOnClickListener {
            if (dramaFullscreen) exitDramaFullscreen() else enterDramaFullscreen()
        }
    }
    overlay.addView(dramaFullscreenBtn)
    // 中央大按钮：暂停/播完/出错时出现，播放中不挡画面
    dramaCenterBtn = ImageButton(this).apply {
        setImageResource(R.drawable.ic_play)
        contentDescription = "播放"
        setColorFilter(Color.WHITE)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(20), dp(20), dp(20), dp(20))
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Color.argb(120, 0, 0, 0))
            setStroke(dp(1), Color.argb(140, 255, 255, 255))
        }
        visibility = View.GONE
        layoutParams = FrameLayout.LayoutParams(dp(76), dp(76)).apply {
            gravity = Gravity.CENTER
        }
        setOnClickListener { toggleDramaPlay() }
    }
    overlay.addView(dramaCenterBtn)
    // 缓冲转圈：边下边播/切集/读剧集时明确反馈，不再干等黑屏
    dramaSpinner = ProgressBar(this).apply {
        isIndeterminate = true
        indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        isClickable = false
        visibility = View.GONE
        layoutParams = FrameLayout.LayoutParams(dp(48), dp(48)).apply {
            gravity = Gravity.CENTER
        }
    }
    overlay.addView(dramaSpinner)
    // 手势反馈小胶囊：快进秒数/拖进度时间/倍速
    dramaGestureTv = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 16f
        gravity = Gravity.CENTER
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(18), dp(9), dp(18), dp(9))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(Color.argb(150, 0, 0, 0))
        }
        isClickable = false
        visibility = View.GONE
        layoutParams = FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = dp(110) + statusBarH
        }
    }
    overlay.addView(dramaGestureTv)
    // 旋转/尺寸变化后全屏按钮跟着画面下沿重新定位
    overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        layoutDramaFullscreenBtn()
    }
    dramaOverlay = overlay
    (window.decorView as android.view.ViewGroup).addView(overlay)
    video.setOnPreparedListener { mp ->
        dramaMp = mp
        dramaVideoW = mp.videoWidth; dramaVideoH = mp.videoHeight
        mp.setOnVideoSizeChangedListener { _, w, h ->
            dramaVideoW = w; dramaVideoH = h
            layoutDramaFullscreenBtn()
        }
        layoutDramaFullscreenBtn()
        try { mp.playbackParams = mp.playbackParams.setSpeed(dramaSpeed) } catch (_: Throwable) {}
        if (dramaSeekToMs > 0) {
            // 续播点贴着片尾（上次快播完退出）就从头播，别一进来立刻跳下一集
            val dur = mp.duration
            mp.seekTo(if (dur > 0 && dramaSeekToMs > dur - 1500) 0 else dramaSeekToMs)
            dramaSeekToMs = 0
        }
        dramaCoverImg?.visibility = View.GONE
        dramaStatusTv?.text = ""
        setDramaBuffering(false)
        dramaError = false
        if (dramaWantPlaying && activityResumed && dramaCatalog == null) {
            video.start(); dramaPlaying = true
            dramaPlayBtn?.setImageResource(R.drawable.ic_pause)
        } else {
            dramaPlaying = false
            dramaPlayBtn?.setImageResource(R.drawable.ic_play)
            if (!activityResumed) dramaResumeOnShow = dramaWantPlaying
            if (dramaCatalog != null) dramaCatalogResume = dramaWantPlaying
        }
        updateDramaCenter()
        scheduleDramaChromeHide()
    }
    video.setOnInfoListener { _, what, _ ->
        when (what) {
            android.media.MediaPlayer.MEDIA_INFO_BUFFERING_START ->
                setDramaBuffering(true)
            android.media.MediaPlayer.MEDIA_INFO_BUFFERING_END ->
                setDramaBuffering(false)
        }
        false
    }
    video.setOnCompletionListener {
        // 一集播完自动下一集；最后一集播完停住并清进度
        val f = dramaFolders().firstOrNull { it.msgId == dramaFolderId }
        val eps = f?.let { dramaEpisodes(it) } ?: emptyList()
        if (dramaEpIndex + 1 < eps.size) {
            showDramaGesture("自动播放下一集")
            playDramaEpisode(dramaEpIndex + 1, 0)
        } else {
            dramaPlaying = false; dramaFinished = true; dramaWantPlaying = false
            dramaPlayBtn?.setImageResource(R.drawable.ic_play)
            dramaPrefs().edit().putInt("f${dramaFolderId}_pos", 0).apply()
            dramaStatusTv?.text = "已播完，点中央按钮重播"
            dramaInfoVisible = true; applyDramaChrome()
            cancelDramaChromeHide()
            updateDramaCenter()
        }
    }
    video.setOnErrorListener { _, _, _ ->
        dramaStatusTv?.text = "播放出错，点中央按钮重试"
        dramaPlaying = false; dramaError = true
        setDramaBuffering(false)
        dramaPlayBtn?.setImageResource(R.drawable.ic_play)
        dramaInfoVisible = true; applyDramaChrome()
        cancelDramaChromeHide()
        updateDramaCenter()
        true
    }
    startDramaTick()
    playDrama(start, resume = true)
}

private fun playDrama(folder: Folder, resume: Boolean) {
    dramaFolderId = folder.msgId
    dramaPrefs().edit().putLong("last_folder", folder.msgId).apply()
    if (folder.coverPath.isNotEmpty()) {
        decodeCover(folder.coverPath, 540, 720)?.let { dramaCoverImg?.setImageBitmap(it) }
        dramaCoverImg?.visibility = View.VISIBLE
    }
    dramaTitleTv?.text = folder.title
    dramaTagsRow?.removeAllViews()
    for (t in listOfNotNull(folder.tags.getOrNull(1), folder.tags.getOrNull(2)).filter { it != "最新" && it != "最新剧集" }) { // 两个题材标签：季+题材
        dramaTagsRow?.addView(TextView(this).apply {
            text = "#$t"
            setTextColor(Color.WHITE); textSize = 12f
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.argb(70, 255, 255, 255))
            }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
        })
    }
    dramaWantPlaying = true; dramaFinished = false
    dramaError = false
    if (!folder.filesLoaded) {
        dramaWaitingFolderId = folder.msgId
        try { dramaVideo?.stopPlayback() } catch (_: Throwable) {}
        dramaPlaying = false
        setDramaBuffering(true)
        updateDramaCenter()
        dramaEpStrip?.removeAllViews()
        dramaEpTv?.text = "读取剧集…"
        dramaStatusTv?.text = ""
        tg.loadFiles(folder)
        return
    }
    dramaWaitingFolderId = 0
    val eps = dramaEpisodes(folder)
    if (eps.isEmpty()) {
        try { dramaVideo?.stopPlayback() } catch (_: Throwable) {}
        dramaPlaying = false; dramaError = true
        setDramaBuffering(false)
        updateDramaCenter()
        dramaPlayBtn?.setImageResource(R.drawable.ic_play)
        dramaEpStrip?.removeAllViews()
        // 没拉到和真没视频分开说：失败时封面顶着、点画面强制重拉，
        // 不再黑屏只剩一句 toast
        dramaCoverImg?.visibility = View.VISIBLE
        if (folder.filesLoaded) {
            dramaEpTv?.text = "留言区还没有视频"
            dramaStatusTv?.text = "点画面重新读取"
        } else {
            dramaEpTv?.text = "剧集读取失败"
            dramaStatusTv?.text = "点画面重试"
        }
        return
    }
    val prefs = dramaPrefs()
    val ep = if (resume) prefs.getInt("f${folder.msgId}_ep", 0).coerceIn(0, eps.size - 1) else 0
    val pos = if (resume) prefs.getInt("f${folder.msgId}_pos", 0) else 0
    playDramaEpisode(ep, pos)
}

private fun playDramaEpisode(index: Int, posMs: Int) {
    val folder = dramaFolders().firstOrNull { it.msgId == dramaFolderId } ?: return
    val eps = dramaEpisodes(folder)
    if (index !in eps.indices) return
    saveDramaHistory()
    dramaEpIndex = index
    dramaSeekToMs = posMs
    dramaVideoW = 0; dramaVideoH = 0
    layoutDramaFullscreenBtn()
    val file = eps[index]
    refreshDramaEpStrip()
    dramaEpTv?.text = "第${index + 1}集 · 共${eps.size}集"
    dramaError = false
    setDramaBuffering(true)
    updateDramaCenter()
    dramaStatusTv?.text = if (file.localPath.isNotEmpty()) "" else "边下边播，缓冲中…"
    dramaCoverImg?.visibility = View.VISIBLE
    dramaSeek?.progress = 0
    dramaTimeTv?.text = ""
    dramaPrefs().edit()
        .putInt("f${folder.msgId}_ep", index)
        .putInt("f${folder.msgId}_pos", posMs)
        .apply()
    val video = dramaVideo ?: return
    try { video.stopPlayback() } catch (_: Throwable) {}
    if (file.localPath.isNotEmpty() && File(file.localPath).exists()) {
        video.setVideoPath(file.localPath)
    } else {
        // 本地流媒体：播放器按 Range 要哪段，TDLib 同步下哪段，不用等整集
        dramaStreamSizes[file.fileId] = file.size
        ensureDramaServer()
        if (dramaServerPort == 0) {
            dramaStatusTv?.text = "本地播放服务启动失败，点中央按钮重试"
            dramaPlaying = false; dramaError = true
            setDramaBuffering(false)
            updateDramaCenter()
            return
        }
        video.setVideoURI(Uri.parse(
            "http://127.0.0.1:$dramaServerPort/${file.fileId}.mp4?t=$dramaStreamToken"))
    }
    video.requestFocus()
}

// 底部选集条重建：集数横滑，当前集橙色，滚到当前集附近
private fun refreshDramaEpStrip() {
    val strip = dramaEpStrip ?: return
    strip.removeAllViews()
    val folder = dramaFolders().firstOrNull { it.msgId == dramaFolderId } ?: return
    val eps = dramaEpisodes(folder)
    var currentChip: TextView? = null
    for (i in eps.indices) {
        val idx = i
        val chip = TextView(this).apply {
            text = "${i + 1}"
            gravity = Gravity.CENTER
            textSize = 14f
            minWidth = dp(44)
            setTextColor(if (i == dramaEpIndex) Color.WHITE
                else Color.argb(230, 255, 255, 255))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (i == dramaEpIndex) Color.rgb(255, 122, 0)
                    else Color.argb(70, 255, 255, 255))
            }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
            setOnClickListener {
                if (idx != dramaEpIndex) playDramaEpisode(idx, 0)
                else openDramaEpSheet()
            }
        }
        if (i == dramaEpIndex) currentChip = chip
        strip.addView(chip)
    }
    currentChip?.let { c ->
        dramaEpStripScroll?.post {
            dramaEpStripScroll?.smoothScrollTo(maxOf(0, c.left - dp(16)), 0)
        }
    }
}

private fun switchDrama(dir: Int) {
    val dramas = dramaFolders()
    val idx = dramas.indexOfFirst { it.msgId == dramaFolderId }
    val next = idx + dir
    if (next !in dramas.indices) {
        toast(if (dir > 0) "已经是最后一部了" else "已经是第一部了")
        return
    }
    saveDramaHistory()
    playDrama(dramas[next], resume = true)
}

private fun toggleDramaPlay() {
    val v = dramaVideo ?: return
    if (dramaOverlay == null) return
    if (v.isPlaying) {
        dramaWantPlaying = false
        v.pause(); dramaPlaying = false
        dramaPlayBtn?.setImageResource(R.drawable.ic_play)
        saveDramaHistory()
        dramaInfoVisible = true; applyDramaChrome()
        cancelDramaChromeHide()
        updateDramaCenter()
    } else {
        dramaWantPlaying = true
        if (dramaFinished) {
            dramaFinished = false
            playDramaEpisode(dramaEpIndex, 0)
        } else if (v.duration > 0 && !dramaError) {
            v.start(); dramaPlaying = true
            dramaPlayBtn?.setImageResource(R.drawable.ic_pause)
            updateDramaCenter()
            scheduleDramaChromeHide()
        } else if (dramaWaitingFolderId != 0L) {
            dramaPlayBtn?.setImageResource(R.drawable.ic_pause)
        } else if (dramaFolders().firstOrNull { it.msgId == dramaFolderId }
                ?.let { dramaEpisodes(it).isEmpty() } == true) {
            // 剧集没拉到：点画面/播放强制重拉留言，不受 30 秒节流
            val folder = dramaFolders().first { it.msgId == dramaFolderId }
            dramaWaitingFolderId = folder.msgId
            dramaEpTv?.text = "读取剧集…"
            dramaStatusTv?.text = ""
            dramaPlayBtn?.setImageResource(R.drawable.ic_pause)
            tg.loadFiles(folder, force = true)
        } else {
            // 还没准备好/出错：重新拉当前集
            playDramaEpisode(dramaEpIndex, dramaPrefs().getInt("f${dramaFolderId}_pos", 0))
        }
    }
}

private fun saveDramaHistory() {
    if (dramaOverlay == null || dramaFolderId == 0L) return
    if (dramaFinished) return
    val pos = try { dramaVideo?.currentPosition ?: 0 } catch (_: Throwable) { 0 }
    dramaPrefs().edit()
        .putLong("last_folder", dramaFolderId)
        .putInt("f${dramaFolderId}_ep", dramaEpIndex)
        .putInt("f${dramaFolderId}_pos", pos)
        .apply()
}

private fun startDramaTick() {
    stopDramaTick()
    val r = object : Runnable {
        override fun run() {
            if (dramaOverlay == null) return
            val v = dramaVideo
            if (v != null && v.duration > 0) {
                if (!dramaScrubbing) {
                    dramaSeek?.progress =
                        (v.currentPosition.toLong() * 1000 / v.duration).toInt()
                    dramaTimeTv?.text = "${fmtDur(v.currentPosition / 1000)} / ${fmtDur(v.duration / 1000)}"
                }
                if (v.isPlaying) {
                    dramaSaveCounter++
                    if (dramaSaveCounter >= 5) { dramaSaveCounter = 0; saveDramaHistory() }
                }
            }
            ui.postDelayed(this, 1000)
        }
    }
    dramaTick = r
    ui.postDelayed(r, 1000)
}

private fun stopDramaTick() {
    dramaTick?.let { ui.removeCallbacks(it) }
    dramaTick = null
}


private fun showDramaGesture(text: String, sticky: Boolean = false) {
    val tv = dramaGestureTv ?: return
    dramaGestureHide?.let { ui.removeCallbacks(it) }
    tv.text = text
    tv.visibility = View.VISIBLE
    if (!sticky) {
        val r = Runnable { tv.visibility = View.GONE }
        dramaGestureHide = r
        ui.postDelayed(r, 800)
    }
}

private fun hideDramaGesture() {
    dramaGestureHide?.let { ui.removeCallbacks(it) }
    dramaGestureTv?.visibility = View.GONE
}

private fun setDramaBuffering(on: Boolean) {
    dramaBuffering = on
    dramaSpinner?.visibility = if (on) View.VISIBLE else View.GONE
    if (on) dramaCenterBtn?.visibility = View.GONE
}

private fun updateDramaCenter() {
    val btn = dramaCenterBtn ?: return
    val show = dramaOverlay != null && !dramaBuffering &&
        dramaVideo?.isPlaying != true && dramaCatalog == null &&
        dramaEpSheet == null
    btn.visibility = if (show) View.VISIBLE else View.GONE
    btn.setImageResource(if (dramaError) R.drawable.ic_refresh else R.drawable.ic_play)
    btn.contentDescription = if (dramaError) "重试" else "播放"
}

private fun seekDramaBy(deltaMs: Int) {
    val v = dramaVideo ?: return
    val dur = v.duration
    if (dur <= 0) { showDramaGesture("缓冲中，稍等"); return }
    val target = (v.currentPosition + deltaMs).coerceIn(0, dur)
    v.seekTo(target)
    saveDramaHistory()
    showDramaGesture(
        "${if (deltaMs >= 0) "+" else ""}${deltaMs / 1000}秒 · ${fmtDur(target / 1000)}")
    scheduleDramaChromeHide()
}

// 播放中信息栏 3.5 秒自动收起（清屏按钮常驻作出口）；
// 暂停/出错/抽屉/目录打开时不收，免得找不到操作入口
private fun scheduleDramaChromeHide() {
    cancelDramaChromeHide()
    if (dramaOverlay == null || !dramaInfoVisible) return
    if (dramaVideo?.isPlaying != true) return
    if (dramaEpSheet != null || dramaCatalog != null) return
    val r = Runnable {
        dramaChromeHide = null
        if (dramaOverlay != null && dramaVideo?.isPlaying == true &&
            dramaEpSheet == null && dramaCatalog == null && !dramaScrubbing) {
            dramaInfoVisible = false
            applyDramaChrome()
        }
    }
    dramaChromeHide = r
    ui.postDelayed(r, 3500)
}

private fun cancelDramaChromeHide() {
    dramaChromeHide?.let { ui.removeCallbacks(it) }
    dramaChromeHide = null
}

// 顶/底信息显隐 + 右下四角图标（展开=清屏，收起=信息）+ 全屏按钮显隐
private fun applyDramaChrome() {
    dramaTopBar?.visibility = if (dramaInfoVisible) View.VISIBLE else View.GONE
    dramaBottom?.visibility = if (dramaInfoVisible) View.VISIBLE else View.GONE
    dramaClearBtn?.apply {
        setImageResource(if (dramaInfoVisible) R.drawable.ic_expand_corners
            else R.drawable.ic_collapse_corners)
        contentDescription = if (dramaInfoVisible) "清屏" else "信息"
    }
    layoutDramaFullscreenBtn()
}

// 全屏按钮只给横屏视频：竖屏时贴在画面下方黑边里居中；
// 已全屏且信息显示时变成「退出全屏」，贴在底部信息上方
private fun layoutDramaFullscreenBtn() {
    val btn = dramaFullscreenBtn ?: return
    val overlay = dramaOverlay ?: run { btn.visibility = View.GONE; return }
    val landscapeVideo = dramaVideoW > dramaVideoH && dramaVideoH > 0
    if (!landscapeVideo || !dramaInfoVisible) { btn.visibility = View.GONE; return }
    val ow = overlay.width; val oh = overlay.height
    if (ow <= 0 || oh <= 0) { overlay.post { layoutDramaFullscreenBtn() }; return }
    btn.text = if (dramaFullscreen) "退出全屏" else "全屏播放"
    val lp = btn.layoutParams as FrameLayout.LayoutParams
    if (dramaFullscreen) {
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        lp.topMargin = 0
        lp.bottomMargin = (dramaBottom?.height?.takeIf { it > 0 } ?: dp(230)) + dp(10)
    } else {
        // VideoView 居中信箱式显示，画面高按宽等比，按钮贴画面下沿下方
        val dispH = minOf(oh, ow * dramaVideoH / dramaVideoW)
        var top = (oh + dispH) / 2 + dp(14)
        val bottomTop = dramaBottom?.top?.takeIf { it > 0 } ?: oh
        val maxTop = bottomTop - dp(52)
        if (top > maxTop) top = maxTop
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.bottomMargin = 0
        lp.topMargin = top
    }
    // 值没变不重复 requestLayout，防布局监听打转
    btn.layoutParams = lp
    if (btn.visibility != View.VISIBLE) btn.visibility = View.VISIBLE
}

private fun enterDramaFullscreen() {
    if (dramaOverlay == null) return
    dramaFullscreen = true
    dramaInfoVisible = false
    requestedOrientation =
        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    applyDramaChrome()
}

private fun exitDramaFullscreen() {
    dramaFullscreen = false
    dramaInfoVisible = true
    requestedOrientation =
        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    applyDramaChrome()
    scheduleDramaChromeHide()
}

private fun closeDramaPlayer() {
    val overlay = dramaOverlay ?: return
    saveDramaHistory()
    stopDramaTick()
    cancelDramaChromeHide()
    dramaPendingTap?.let { ui.removeCallbacks(it) }; dramaPendingTap = null
    dramaGestureHide?.let { ui.removeCallbacks(it) }; dramaGestureHide = null
    try { dramaVideo?.stopPlayback() } catch (_: Throwable) {}
    (overlay.parent as? android.view.ViewGroup)?.removeView(overlay)
    dramaOverlay = null; dramaCatalog = null; dramaEpSheet = null
    dramaVideo = null; dramaTitleTv = null; dramaTagsRow = null
    dramaEpTv = null; dramaStatusTv = null; dramaSeek = null
    dramaTimeTv = null; dramaPlayBtn = null; dramaCoverImg = null
    dramaTopBar = null; dramaBottom = null; dramaEpStrip = null
    dramaEpStripScroll = null; dramaClearBtn = null; dramaInfoVisible = true
    dramaFullscreenBtn = null; dramaFullscreen = false
    dramaCenterBtn = null; dramaGestureTv = null; dramaSpinner = null
    dramaScrubbing = false; dramaBuffering = false; dramaError = false
    dramaCatalogResume = false
    dramaVideoW = 0; dramaVideoH = 0
    requestedOrientation =
        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    dramaMp = null; dramaSpeedBtn = null
    dramaPlaying = false
}

// 右上三杠：剧集发现页，不要分类/推荐/搜索/加号，平铺剧集，信息带季+题材两标签
private fun openDramaCatalog() {
    val overlay = dramaOverlay ?: return
    // 进剧集发现先暂停（别在列表底下继续出声），返回时按原状态续播
    cancelDramaChromeHide()
    dramaCatalogResume = dramaVideo?.isPlaying == true
    if (dramaCatalogResume) {
        dramaVideo?.pause(); dramaPlaying = false
        dramaPlayBtn?.setImageResource(R.drawable.ic_play)
        saveDramaHistory()
    }
    dramaCatalog?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
    val page = FrameLayout(this).apply {
        setBackgroundColor(color(android.R.attr.colorBackground, Color.WHITE))
        layoutParams = FrameLayout.LayoutParams(-1, -1)
        isClickable = true
    }
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val statusBarH = resources.getIdentifier("status_bar_height", "dimen", "android").let {
        if (it > 0) resources.getDimensionPixelSize(it) else dp(24)
    }
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(8) + statusBarH, dp(16), dp(8))
    }
    header.addView(ImageButton(this).apply {
        setImageResource(R.drawable.ic_back)
        contentDescription = "返回播放"
        imageTintList = ColorStateList.valueOf(cOnSurface)
        setBackgroundResource(android.R.drawable.list_selector_background)
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        setOnClickListener { closeDramaCatalog(animated = true) }
    })
    header.addView(text("黄果短剧 · 剧集发现",
        com.google.android.material.R.style.TextAppearance_Material3_TitleLarge).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    })
    col.addView(header)
    val scroll = ScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    val list = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, dp(24))
    }
    val dramas = dramaFolders()
    if (dramas.isEmpty()) {
        list.addView(emptyState(R.drawable.ic_discover,
            "还没有黄果短剧\n频道发帖第一个标签写 #黄果短剧，这里出现"))
    }
    // 不要分类/推荐：剧集平铺，信息带两个标签（季+题材）
    for (f in dramas) {
        if (!f.filesLoaded) tg.loadFiles(f, quiet = true)
        val eps = dramaEpisodes(f).size
        val twoTags = listOfNotNull(f.tags.getOrNull(1), f.tags.getOrNull(2))
            .filter { it != "最新" && it != "最新剧集" }
            .joinToString(" ") { "#$it" }
        val sub = listOf(
            twoTags,
            if (f.filesLoaded) "全${eps}集" else "读取剧集中…",
            dramaPrefs().getInt("f${f.msgId}_pos", 0).let {
                if (it > 3000) "看到第${dramaPrefs().getInt("f${f.msgId}_ep", 0) + 1}集" else ""
            }
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        list.addView(contactRow(f.title, sub, f.coverPath, R.drawable.ic_play) {
            dramaCatalogResume = false
            closeDramaCatalog()
            saveDramaHistory()
            playDrama(f, resume = true)
        })
    }
    scroll.addView(list)
    col.addView(scroll)
    page.addView(col)
    dramaCatalog = page
    overlay.addView(page)
    // 整页从右推入，和右滑退出成对
    page.post {
        page.translationX = page.width.toFloat()
        page.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        page.animate().translationX(0f).setDuration(240)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction { page.setLayerType(View.LAYER_TYPE_NONE, null) }
            .start()
    }
}

private fun closeDramaCatalog(animated: Boolean = false) {
    val page = dramaCatalog ?: return
    dramaCatalog = null
    catalogSwiping = false
    if (dramaCatalogResume && dramaWantPlaying && activityResumed &&
        (dramaVideo?.duration ?: 0) > 0) {
        dramaVideo?.start(); dramaPlaying = true
        dramaPlayBtn?.setImageResource(R.drawable.ic_pause)
    }
    dramaCatalogResume = false
    updateDramaCenter()
    scheduleDramaChromeHide()
    if (animated && page.width > 0) {
        page.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        page.animate().translationX(page.width.toFloat()).setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                (page.parent as? android.view.ViewGroup)?.removeView(page)
            }.start()
    } else {
        (page.parent as? android.view.ViewGroup)?.removeView(page)
    }
}

// 选集抽屉：底部白抽屉，封面+标题+全集数，简介/选集两页，
// 选集按 1-30 分段，集数格当前集橙色，底部收藏按钮
private fun openDramaEpSheet() {
    val overlay = dramaOverlay ?: return
    cancelDramaChromeHide()
    val folder = dramaFolders().firstOrNull { it.msgId == dramaFolderId } ?: return
    val eps = dramaEpisodes(folder)
    if (eps.isEmpty()) { toast("剧集还没读出来，稍等"); return }
    dramaEpSheet?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
    val orange = Color.rgb(255, 122, 0)
    val dim = FrameLayout(this).apply {
        setBackgroundColor(Color.argb(160, 0, 0, 0))
        layoutParams = FrameLayout.LayoutParams(-1, -1)
        isClickable = true
        setOnClickListener { closeDramaEpSheet() }
    }
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadii = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(),
                dp(24).toFloat(), dp(24).toFloat(), 0f, 0f, 0f, 0f)
            setColor(Color.WHITE)
        }
        setPadding(dp(20), dp(12), dp(20), dp(20))
        isClickable = true
        layoutParams = FrameLayout.LayoutParams(-1, -2).apply { gravity = Gravity.BOTTOM }
    }
    // 拖拽把手：下拉跟手关抽屉（把手区放大好抓，不和选集滚动抢）
    val handleBar = View(this).apply {
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(3).toFloat()
            setColor(Color.rgb(220, 220, 220))
        }
        layoutParams = FrameLayout.LayoutParams(dp(44), dp(5)).apply {
            gravity = Gravity.CENTER
        }
    }
    panel.addView(FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, dp(28)).apply {
            bottomMargin = dp(6)
        }
        addView(handleBar)
        var dragDownY = 0f
        setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    dragDownY = ev.rawY; panel.animate().cancel()
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    panel.translationY =
                        maxOf(0f, ev.rawY - dragDownY)
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    if (panel.translationY > dp(80)) closeDramaEpSheet()
                    else panel.animate().translationY(0f).setDuration(180)
                        .setInterpolator(
                            android.view.animation.DecelerateInterpolator())
                        .start()
                }
            }
            true
        }
    })
    // 头部：封面 + 标题 + 全集数/标签 + 关闭
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val coverCard = MaterialCardView(this).apply {
            isClickable = false; isLongClickable = false; isCheckable = false
        radius = dp(10).toFloat(); cardElevation = 0f; strokeWidth = 0
        setCardBackgroundColor(cPrimaryContainer)
        layoutParams = LinearLayout.LayoutParams(dp(56), dp(74))
    }
    val coverImg = ImageView(this).apply {
        layoutParams = FrameLayout.LayoutParams(-1, -1)
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageResource(R.drawable.ic_play)
        imageTintList = ColorStateList.valueOf(cOnPrimaryContainer)
        setPadding(dp(14), dp(14), dp(14), dp(14))
    }
    if (folder.coverPath.isNotEmpty()) {
        decodeCover(folder.coverPath, 168, 222)?.let {
            coverImg.setImageBitmap(it); coverImg.imageTintList = null
            coverImg.setPadding(0, 0, 0, 0)
        }
    }
    coverCard.addView(coverImg)
    header.addView(coverCard)
    val headTexts = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), 0, dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }
    headTexts.addView(TextView(this).apply {
        text = folder.title
        setTextColor(Color.rgb(25, 25, 25)); textSize = 19f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
    })
    headTexts.addView(TextView(this).apply {
        text = listOf("全${eps.size}集",
            folder.tags.drop(1).filter { it != "最新" && it != "最新剧集" }.joinToString(" ") { "#$it" },
            "看到第${dramaEpIndex + 1}集")
            .filter { it.isNotEmpty() }.joinToString(" · ")
        setTextColor(Color.rgb(130, 130, 130)); textSize = 13f
        setPadding(0, dp(6), 0, 0); maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    })
    header.addView(headTexts)
    header.addView(ImageButton(this).apply {
        setImageResource(R.drawable.ic_close)
        contentDescription = "关闭"
        imageTintList = ColorStateList.valueOf(Color.rgb(90, 90, 90))
        setBackgroundResource(android.R.drawable.list_selector_background)
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { closeDramaEpSheet() }
    })
    panel.addView(header)
    // 简介 / 选集 两页
    val tabRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(18), 0, 0)
    }
    val contentBox = FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, dp(330)).apply { topMargin = dp(14) }
    }
    // 简介页
    val introScroll = ScrollView(this).apply {
        layoutParams = FrameLayout.LayoutParams(-1, -1)
    }
    val introCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    introCol.addView(TextView(this).apply {
        text = folder.desc.ifBlank { "暂无简介" }
        setTextColor(Color.rgb(60, 60, 60)); textSize = 15f
        setLineSpacing(0f, 1.35f)
    })
    introCol.addView(TextView(this).apply {
        text = listOf(folder.tags.filter { it != "最新" && it != "最新剧集" }.joinToString(" ") { "#$it" }, "全${eps.size}集")
            .filter { it.isNotEmpty() }.joinToString("\n")
        setTextColor(Color.rgb(140, 140, 140)); textSize = 13f
        setPadding(0, dp(14), 0, 0); setLineSpacing(0f, 1.4f)
    })
    introScroll.addView(introCol)
    // 选集页：分段 1-30 + 集数格
    val epCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(-1, -1)
    }
    val rangeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val rangeScroll = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(rangeRow)
    }
    epCol.addView(rangeScroll)
    val gridScroll = ScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) }
    }
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    gridScroll.addView(grid)
    epCol.addView(gridScroll)
    var rangeStart = (dramaEpIndex / 30) * 30
    fun buildGrid() {
        grid.removeAllViews()
        val end = minOf(rangeStart + 30, eps.size)
        var row: LinearLayout? = null
        for (i in rangeStart until end) {
            if ((i - rangeStart) % 5 == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                        .apply { bottomMargin = dp(10) }
                }
                grid.addView(row)
            }
            val idx = i
            row?.addView(TextView(this).apply {
                text = "${i + 1}"
                gravity = Gravity.CENTER
                textSize = 16f
                if (i == dramaEpIndex)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (i == dramaEpIndex) Color.WHITE else Color.rgb(40, 40, 40))
                setPadding(0, dp(15), 0, dp(15))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (i == dramaEpIndex) orange else Color.rgb(245, 245, 245))
                }
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if ((i - rangeStart) % 5 != 4) rightMargin = dp(10)
                }
                setOnClickListener {
                    closeDramaEpSheet()
                    if (idx != dramaEpIndex) playDramaEpisode(idx, 0)
                }
            })
        }
        // 末行不满 5 格时补空位，格子宽度一致
        val rem = (end - rangeStart) % 5
        if (rem != 0 && row != null) {
            repeat(5 - rem) {
                row?.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                        if (it != 4 - rem) rightMargin = dp(10)
                    }
                })
            }
        }
    }
    fun buildRanges() {
        rangeRow.removeAllViews()
        var s = 0
        while (s < eps.size) {
            val start = s
            val label = "${s + 1}-${minOf(s + 30, eps.size)}"
            rangeRow.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 14f
                if (start == rangeStart)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (start == rangeStart) orange else Color.rgb(110, 110, 110))
                setPadding(dp(14), dp(7), dp(14), dp(7))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(if (start == rangeStart) Color.rgb(255, 241, 230)
                        else Color.rgb(245, 245, 245))
                }
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
                setOnClickListener {
                    rangeStart = start
                    buildRanges(); buildGrid()
                }
            })
            s += 30
        }
    }
    buildRanges(); buildGrid()
    contentBox.addView(introScroll)
    contentBox.addView(epCol)
    introScroll.visibility = View.GONE
    // 页签
    fun tabView(label: String, selected: Boolean, onClick: () -> Unit): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(26) }
            setOnClickListener { onClick() }
        }
        col.addView(TextView(this).apply {
            text = label
            textSize = 17f
            if (selected) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(if (selected) Color.rgb(25, 25, 25) else Color.rgb(140, 140, 140))
            setPadding(0, 0, 0, dp(8))
        })
        col.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(if (selected) orange else Color.TRANSPARENT)
            }
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(4))
        })
        return col
    }
    lateinit var rebuildTabs: (Boolean) -> Unit
    rebuildTabs = { showEps ->
        tabRow.removeAllViews()
        tabRow.addView(tabView("简介", !showEps) {
            introScroll.visibility = View.VISIBLE; epCol.visibility = View.GONE
            rebuildTabs(false)
        })
        tabRow.addView(tabView("选集", showEps) {
            introScroll.visibility = View.GONE; epCol.visibility = View.VISIBLE
            rebuildTabs(true)
        })
    }
    rebuildTabs(true)
    panel.addView(tabRow)
    panel.addView(contentBox)
    // 底部收藏按钮
    val prefs = dramaPrefs()
    val favKey = "fav_${folder.msgId}"
    val favBtn = TextView(this).apply {
        gravity = Gravity.CENTER
        textSize = 16f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(15), 0, dp(15))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
    }
    fun paintFav() {
        val fav = prefs.getBoolean(favKey, false)
        favBtn.text = if (fav) "★ 已收藏" else "☆ 收藏"
        favBtn.setTextColor(if (fav) orange else Color.WHITE)
        favBtn.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            if (fav) {
                setColor(Color.rgb(255, 241, 230))
                setStroke(dp(1), orange)
            } else setColor(orange)
        }
    }
    paintFav()
    favBtn.setOnClickListener {
        val fav = !prefs.getBoolean(favKey, false)
        prefs.edit().putBoolean(favKey, fav).apply()
        paintFav()
        toast(if (fav) "已收藏《${folder.title}》" else "已取消收藏")
    }
    panel.addView(favBtn)
    dim.addView(panel)
    dramaEpSheet = dim
    overlay.addView(dim)
    updateDramaCenter()
    // 抽屉从底部滑入
    panel.post {
        panel.translationY = panel.height.toFloat()
        panel.animate().translationY(0f).setDuration(240)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }
}

private fun closeDramaEpSheet() {
    val sheet = dramaEpSheet ?: return
    dramaEpSheet = null
    val panel = sheet.getChildAt(0)
    if (panel != null && panel.height > 0) {
        panel.animate().translationY(panel.height.toFloat()).setDuration(200)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                (sheet.parent as? android.view.ViewGroup)?.removeView(sheet)
            }.start()
    } else {
        (sheet.parent as? android.view.ViewGroup)?.removeView(sheet)
    }
    updateDramaCenter()
    scheduleDramaChromeHide()
}

// 本地流媒体服务器：只听 127.0.0.1，播放器 Range 要哪段就让 TDLib 下哪段再喂。
private fun ensureDramaServer() {
    if (dramaServer != null) return
    try {
        val server = java.net.ServerSocket(
            0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        dramaServer = server
        dramaServerPort = server.localPort
        Thread {
            while (!server.isClosed) {
                try {
                    val sock = server.accept()
                    try { dramaStreamExec.execute { serveDramaStream(sock) } } catch (_: Throwable) { try { sock.close() } catch (_: Throwable) {} }
                } catch (_: Throwable) { break }
            }
        }.start()
    } catch (_: Throwable) {
        toast("本地播放服务启动失败")
    }
}

private fun serveDramaStream(sock: java.net.Socket) {
    try {
        sock.soTimeout = 120000
        val reader = sock.getInputStream().bufferedReader()
        val requestLine = reader.readLine() ?: return
        var range: String? = null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Range:", true)) range = line.substring(6).trim()
        }
        val path = requestLine.split(" ").getOrNull(1) ?: return
        if (!path.contains("t=$dramaStreamToken")) return
        val fileId = path.trim('/').substringBefore('.').toIntOrNull() ?: return
        val size = dramaStreamSizes[fileId] ?: return
        if (size <= 0) return
        var start = 0L
        var end = size - 1
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore(',')
            val parts = spec.split("-", limit = 2)
            val a = parts.getOrNull(0)?.trim().orEmpty()
            val b = parts.getOrNull(1)?.trim().orEmpty()
            if (a.isEmpty()) {
                val suffix = b.toLongOrNull() ?: 0L
                if (suffix <= 0) return
                start = maxOf(0L, size - suffix); end = size - 1
            } else {
                start = a.toLongOrNull() ?: return
                end = if (b.isEmpty()) size - 1 else (b.toLongOrNull() ?: return)
                if (start >= size) {
                    val out416 = sock.getOutputStream()
                    out416.write(("HTTP/1.1 416 Range Not Satisfiable\r\n" +
                        "Content-Range: bytes */$size\r\nContent-Length: 0\r\n" +
                        "Connection: close\r\n\r\n").toByteArray())
                    out416.flush(); return
                }
                if (end >= size) end = size - 1
                if (start < 0 || start > end) return
            }
        }
        val out = sock.getOutputStream().buffered()
        val head = buildString {
            append(if (range != null) "HTTP/1.1 206 Partial Content\r\n"
                   else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: video/mp4\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: ${end - start + 1}\r\n")
            if (range != null) append("Content-Range: bytes $start-$end/$size\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray())
        out.flush()
        if (requestLine.startsWith("HEAD")) return
        var pos = start
        val chunk = 512L * 1024
        while (pos <= end) {
            val len = minOf(chunk, end - pos + 1)
            val local = tg.downloadRangeBlocking(fileId, pos, len) ?: break
            val raf = java.io.RandomAccessFile(local, "r")
            try {
                raf.seek(pos)
                val buf = ByteArray(len.toInt())
                var read = 0
                while (read < buf.size) {
                    val n = raf.read(buf, read, buf.size - read)
                    if (n < 0) break
                    read += n
                }
                if (read <= 0) break
                out.write(buf, 0, read)
                out.flush()
                pos += read
                if (read < buf.size) break
            } finally { raf.close() }
        }
    } catch (_: Throwable) {
        // 播放器拖进度/切集会断开旧连接，正常
    } finally {
        try { sock.close() } catch (_: Throwable) {}
    }
}


    // 会话行（自建段/聊天文件夹子列表共用）：头像懒下载、点开会话、
    // 长按菜单和小鹿网盘频道特殊入口与聊天页一致
    private fun entryRow(e: ContactEntry, icon: Int, allowAvatar: Boolean): View {
        if (requestedPhotos.size > 800) requestedPhotos.clear()
        if (allowAvatar && e.photoPath.isEmpty() && e.photoFileId != 0 &&
            requestedPhotos.add(e.photoFileId)) {
            tg.download(e.photoFileId, 8)
        }
        val sub = when {
            e.chatId == TgClient.CHANNEL_ID -> "小鹿网盘 · 点开看文件夹"
            e.lastMsgText.isNotBlank() -> e.lastMsgText
            e.username.isNotEmpty() -> "@${e.username}"
            e.chatId == TgClient.DISCUSSION_ID -> "小鹿网盘讨论群"
            else -> ""
        }
        return contactRow(
            e.name.ifBlank { "未命名" }, sub, e.photoPath, icon,
            unread = e.unreadCount, muted = e.muted,
            timeText = fmtChatTime(e.lastMsgDate), rowTag = e.chatId,
            onLongClick = { showChatMenu(e) }
        ) {
            if (e.chatId == TgClient.CHANNEL_ID) {
                tab = 0; contactsSection = null; openFolderId = null
                showFolders = true; render()
            } else {
                enterChat(e.chatId, e.name)
            }
        }
    }

    private fun renderContacts() {
        val section = contactsSection
        if (section == null) {
            // 不在这里自动拉：旧版三类为空时每次 render 都重拉 200 个聊天，无限循环。
            // 登录时已拉一次，手动刷新走下面按钮。
            fun sectionSub(n: Int, unit: String, list: List<ContactEntry>): String {
                val unread = list.sumOf { it.unreadCount }
                return "$n $unit" + if (unread > 0) " · $unread 条未读" else ""
            }
            content.addView(contactRow(
                "私聊", sectionSub(contactPrivates.size, "个私聊", contactPrivates),
                "", R.drawable.ic_contacts,
                unread = contactPrivates.sumOf { it.unreadCount },
                muted = contactPrivates.none { !it.muted && it.unreadCount > 0 }
            ) {
                enterContactsSection("privates")
            })
            content.addView(contactRow(
                "群组", sectionSub(contactGroups.size, "个群组", contactGroups),
                "", R.drawable.ic_contacts,
                unread = contactGroups.sumOf { it.unreadCount },
                muted = contactGroups.none { !it.muted && it.unreadCount > 0 }
            ) {
                enterContactsSection("groups")
            })
            content.addView(contactRow(
                "频道", sectionSub(contactChannels.size, "个频道", contactChannels),
                "", R.drawable.ic_discover,
                unread = contactChannels.sumOf { it.unreadCount },
                muted = contactChannels.none { !it.muted && it.unreadCount > 0 }
            ) {
                enterContactsSection("channels")
            })
            content.addView(contactRow(
                "Bot", sectionSub(contactBots.size, "个 Bot", contactBots),
                "", R.drawable.ic_chat,
                unread = contactBots.sumOf { it.unreadCount },
                muted = contactBots.none { !it.muted && it.unreadCount > 0 }
            ) {
                enterContactsSection("bots")
            })
            // 中间：聊天文件夹
            content.addView(sectionTitle("聊天文件夹"))
            if (chatFolders.isEmpty()) {
                content.addView(contactRow(
                    "暂无聊天文件夹", "点右上角加号新建", "",
                    R.drawable.ic_menu_folder
                ) { showCreateMenu() })
            } else {
                for (f in chatFolders) {
                    val inside = chatFolderChats[f.id]
                    val unread = inside?.sumOf { it.unreadCount } ?: 0
                    content.addView(contactRow(
                        f.name,
                        if (inside == null) "点开看"
                        else "${inside.size} 个会话" +
                            if (unread > 0) " · $unread 条未读" else "",
                        "", R.drawable.ic_menu_folder,
                        unread = unread,
                        muted = inside?.none {
                            !it.muted && it.unreadCount > 0
                        } ?: true
                    ) {
                        enterContactsSection("chatfolder:${f.id}")
                    })
                }
            }
            // 下面：自建 Bot、频道和群组（我创建的，直接列出来）
            var avatarBudget = 20
            fun mineSection(title: String, list: List<ContactEntry>, icon: Int) {
                val mine = list.filter { it.isMine }
                if (mine.isEmpty()) return
                content.addView(sectionTitle(title))
                for (e in mine.take(100)) {
                    val allow = avatarBudget > 0
                    if (allow && e.photoPath.isEmpty() && e.photoFileId != 0)
                        avatarBudget--
                    content.addView(entryRow(e, icon, allow))
                }
            }
            mineSection("自建 Bot", contactBots, R.drawable.ic_chat)
            mineSection("自建频道", contactChannels, R.drawable.ic_discover)
            mineSection("自建群组", contactGroups, R.drawable.ic_contacts)
            return
        }
        // 聊天文件夹子列表
        if (section.startsWith("chatfolder:")) {
            val fid = section.removePrefix("chatfolder:").toIntOrNull() ?: 0
            val inside = chatFolderChats[fid]
            if (inside == null) {
                if (chatFolderLoading.add(fid)) tg.loadChatFolderChats(fid)
                content.addView(emptyState(
                    R.drawable.ic_menu_folder, "正在加载这个文件夹…"))
                return
            }
            if (inside.isEmpty()) {
                content.addView(emptyState(
                    R.drawable.ic_menu_folder,
                    "这个文件夹里暂无会话\n在 Telegram 里往文件夹加会话后会出现"))
                content.addView(bigButton(
                    "重新加载", BtnKind.FILLED, R.drawable.ic_refresh) {
                    chatFolderChats.remove(fid); render()
                })
                return
            }
            var avatarBudget = 20
            for (e in inside.take(contactLimit)) {
                val allow = avatarBudget > 0
                if (allow && e.photoPath.isEmpty() && e.photoFileId != 0)
                    avatarBudget--
                val icon = when (e.scopeKind) {
                    "channel" -> R.drawable.ic_discover
                    "group" -> R.drawable.ic_contacts
                    else -> R.drawable.ic_chat
                }
                content.addView(entryRow(e, icon, allow))
            }
            if (inside.size > contactLimit) content.addView(
                bigButton(
                    "显示更多（还有 ${inside.size - contactLimit} 个）",
                    BtnKind.OUTLINED) {
                    contactLimit += 40; render()
                })
            return
        }
        val (title, list, icon) = when (section) {
            "privates" -> Triple("私聊", contactPrivates, R.drawable.ic_contacts)
            "groups" -> Triple("群组", contactGroups, R.drawable.ic_contacts)
            "channels" -> Triple("频道", contactChannels, R.drawable.ic_discover)
            else -> Triple("Bot", contactBots, R.drawable.ic_chat)
        }
        val shown = list
        if (shown.isEmpty()) {
            content.addView(emptyState(icon, "暂无$title\n同步聊天列表后会出现"))
            content.addView(bigButton("重新同步", BtnKind.FILLED, R.drawable.ic_refresh) {
                tg.loadContacts(force = true)
            })
            return
        }
        var avatarRequests = 0
        for (e in shown.take(contactLimit)) {
            // 头像懒下载：只下当前页、去重、单轮最多 20 个，不再整表一起下
            if (requestedPhotos.size > 800) requestedPhotos.clear()
            if (e.photoPath.isEmpty() && e.photoFileId != 0 &&
                avatarRequests < 20 && requestedPhotos.add(e.photoFileId)) {
                avatarRequests++
                tg.download(e.photoFileId, 8)
            }
            val sub = when {
                e.chatId == TgClient.CHANNEL_ID -> "小鹿网盘 · 点开看文件夹"
                e.lastMsgText.isNotBlank() -> e.lastMsgText
                e.username.isNotEmpty() -> "@${e.username}"
                e.chatId == TgClient.DISCUSSION_ID -> "小鹿网盘讨论群"
                else -> ""
            }
            val openChat: () -> Unit = {
                if (e.chatId == TgClient.CHANNEL_ID) {
                    tab = 0; contactsSection = null; openFolderId = null; showFolders = true; render()
                } else {
                    enterChat(e.chatId, e.name)
                }
            }
            content.addView(contactRow(
                e.name.ifBlank { "未命名" }, sub, e.photoPath, icon,
                unread = e.unreadCount, muted = e.muted,
                timeText = fmtChatTime(e.lastMsgDate), rowTag = e.chatId,
                onClick = openChat
            ))
        }
        if (shown.size > contactLimit) content.addView(
            bigButton("显示更多（还有 ${shown.size - contactLimit} 个）", BtnKind.OUTLINED) {
                contactLimit += 40; render()
            })
    }

    // 设置页：顶部用户头像/电话/账号，下面大圆角白卡图标行
    // （Guo 截图样式），现有功能按卡片收起来。
    private fun settingsCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(Color.WHITE)
            setStroke(maxOf(1, dp(1)), Color.rgb(232, 232, 232))
        }
        elevation = dp(2).toFloat()
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(16)
        }
    }

    private fun settingsRow(
        iconRes: Int, label: String, sub: String = "", value: String = "",
        danger: Boolean = false, onClick: (() -> Unit)? = null
    ): View {
        val fg = if (danger) Color.rgb(179, 38, 30) else Color.rgb(28, 28, 30)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = label
            setPadding(dp(18), dp(14), dp(14), dp(14))
            if (onClick != null) {
                isClickable = true; isFocusable = true
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { onClick() }
            }
        }
        row.addView(ImageView(this).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(fg)
            layoutParams = LinearLayout.LayoutParams(dp(25), dp(25))
        })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        col.addView(TextView(this).apply {
            text = label; textSize = 17f; setTextColor(fg)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (sub.isNotEmpty()) col.addView(TextView(this).apply {
            text = sub; textSize = 13f
            setTextColor(Color.rgb(110, 110, 115))
            setPadding(0, dp(2), 0, 0)
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(col)
        if (value.isNotEmpty()) row.addView(TextView(this).apply {
            text = value; textSize = 15f
            setTextColor(Color.rgb(110, 110, 115))
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (onClick != null) row.addView(TextView(this).apply {
            text = "›"; textSize = 22f
            setTextColor(Color.rgb(180, 180, 185))
            setPadding(dp(8), 0, 0, 0)
        })
        return row
    }

    private fun settingsDivider(): View = View(this).apply {
        tag = "settings-divider"
        setBackgroundColor(Color.rgb(240, 240, 240))
        layoutParams = LinearLayout.LayoutParams(-1, maxOf(1, dp(1))).apply {
            leftMargin = dp(63); rightMargin = dp(18)
        }
    }

    private fun showInfoDialog(title: String, body: String) {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(300), -2)
            addView(TextView(this@MainActivity).apply {
                text = body; textSize = 15f
                setTextColor(Color.rgb(60, 60, 65))
                setPadding(dp(2), 0, dp(2), dp(4))
            })
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.WHITE)
            }
            addView(TextView(this@MainActivity).apply {
                text = title; textSize = 18f
                setTextColor(Color.rgb(28, 28, 30))
                setPadding(dp(2), 0, 0, dp(12))
            })
            addView(scroll)
        }
        val dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(card)
            window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window?.setDimAmount(0.25f)
        }
        card.addView(TextView(this).apply {
            text = "知道了"; textSize = 16f
            setTextColor(Color.rgb(28, 28, 30))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.END
            setPadding(dp(16), dp(12), dp(8), dp(10))
            isClickable = true
            setOnClickListener { dialog.dismiss() }
        })
        dialog.show()
    }

    private fun renderSettings() {
        // 顶部资料卡：头像 + 名字 + 电话 + @账号
        val profile = settingsCard().apply {
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        val profileRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (tg.meAvatarPath.isEmpty() && tg.meAvatarFileId != 0 &&
            requestedPhotos.add(tg.meAvatarFileId)) {
            tg.download(tg.meAvatarFileId, 8)
        }
        profileRow.addView(squareAvatar(tg.meAvatarPath, R.drawable.ic_contacts, 72))
        val profileCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        profileCol.addView(TextView(this).apply {
            text = when {
                authState == "READY" ->
                    tg.meDisplayName.ifBlank { meName.ifBlank { "Telegram 用户" } }
                else -> "未登录 Telegram"
            }
            textSize = 22f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(28, 28, 30))
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val phoneText = when {
            tg.mePhone.isNotBlank() ->
                if (tg.mePhone.startsWith("+")) tg.mePhone else "+${tg.mePhone}"
            authState == "READY" -> "电话未公开"
            else -> "登录后显示电话和账号"
        }
        profileCol.addView(TextView(this).apply {
            text = phoneText; textSize = 15f
            setTextColor(Color.rgb(110, 110, 115))
            setPadding(0, dp(4), 0, 0)
        })
        if (tg.meUsername.isNotBlank()) profileCol.addView(TextView(this).apply {
            text = "@${tg.meUsername}"; textSize = 15f
            setTextColor(Color.rgb(110, 110, 115))
            setPadding(0, dp(2), 0, 0)
        })
        profileRow.addView(profileCol)
        profile.addView(profileRow)
        profile.tag = "profile:${tg.meDisplayName} ${tg.mePhone} ${tg.meUsername}"
        content.addView(profile)

        // 账号与频道
        val accountCard = settingsCard()
        accountCard.addView(settingsRow(
            R.drawable.ic_folder, "小鹿网盘",
            "频道消息=文件夹，留言=文件，标签=分类") {
            tab = 0; openFolderId = null; showFolders = true; render()
        })
        accountCard.addView(settingsDivider())
        accountCard.addView(settingsRow(
            R.drawable.ic_refresh, "重新同步频道") {
            tg.pushNetworkType()
            if (authState == "READY") { tg.loadFolders(); toast("正在同步…") }
            else toast("先登录 Telegram")
        })
        accountCard.addView(settingsDivider())
        accountCard.addView(settingsRow(
            R.drawable.ic_cloud, "连接状态", value = connState) {
            showInfoDialog("连接状态",
                "$statusText\nTelegram：$connState\n手机网络：${tg.networkDesc()}\n" +
                    "代理：${tg.proxyDesc()}" +
                    if (syncState.isNotBlank()) "\n同步：$syncState" else "")
        })
        accountCard.addView(settingsDivider())
        accountCard.addView(settingsRow(
            R.drawable.ic_doc, "内存", memSnapshot()))
        content.addView(accountCard)

        // SOCKS5 代理：输入框和三个操作收在一张卡里
        val proxyCard = settingsCard()
        proxyCard.addView(settingsRow(
            R.drawable.ic_cloud, "SOCKS5 代理",
            "连不上时填 127.0.0.1 + 代理软件的 SOCKS5 端口；或开 VPN 全局模式",
            value = tg.proxyDesc()))
        val p = getSharedPreferences("proxy", MODE_PRIVATE)
        val (hostLayout, host) = input("代理地址，如 127.0.0.1")
        host.setText(p.getString("host", ""))
        val (portLayout, port) = input("端口，如 7890", InputType.TYPE_CLASS_NUMBER)
        p.getInt("port", 0).takeIf { it > 0 }?.let { port.setText(it.toString()) }
        val (userLayout, user) = input("用户名（可空）")
        user.setText(p.getString("user", ""))
        val (passLayout, pass) = input(
            "密码（可空）",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        pass.setText(p.getString("pass", ""))
        for (layout in listOf(hostLayout, portLayout, userLayout, passLayout)) {
            layout.layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(10); rightMargin = dp(10); bottomMargin = dp(10)
            }
            proxyCard.addView(layout)
        }
        proxyCard.addView(settingsDivider())
        proxyCard.addView(settingsRow(R.drawable.ic_check, "保存并启用代理") {
            val h = host.text.toString().trim()
            val pt = port.text.toString().trim().toIntOrNull() ?: 0
            if (h.isBlank() || pt <= 0) toast("代理地址和端口填完整")
            else {
                tg.saveProxy(true, h, pt, user.text.toString().trim(), pass.text.toString())
                toast("代理已启用")
            }
        })
        proxyCard.addView(settingsDivider())
        proxyCard.addView(settingsRow(R.drawable.ic_refresh, "测试代理通不通") {
            val h = host.text.toString().trim()
            val pt = port.text.toString().trim().toIntOrNull() ?: 0
            if (h.isBlank() || pt <= 0) toast("先填代理地址和端口")
            else {
                tg.saveProxy(true, h, pt, user.text.toString().trim(), pass.text.toString())
                toast("正在测试代理…")
            }
        })
        proxyCard.addView(settingsDivider())
        proxyCard.addView(settingsRow(
            R.drawable.ic_close, "停用代理", danger = true) {
            tg.saveProxy(false, host.text.toString().trim(),
                port.text.toString().trim().toIntOrNull() ?: 0,
                user.text.toString().trim(), pass.text.toString())
            toast("代理已停用")
        })
        content.addView(proxyCard)

        // 日志与更新
        val logCard = settingsCard()
        logCard.addView(settingsRow(
            R.drawable.ic_doc, "版本",
            value = "v${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）"))
        logCard.addView(settingsDivider())
        logCard.addView(settingsRow(
            R.drawable.ic_doc, "连接日志", "卡同步时看这里") {
            showInfoDialog("连接日志", tg.netLogText())
        })
        logCard.addView(settingsDivider())
        logCard.addView(settingsRow(R.drawable.ic_menu_copy, "复制连接日志") {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("netlog", tg.netLogText()))
            toast("日志已复制")
        })
        crashLogText()?.let { crash ->
            logCard.addView(settingsDivider())
            logCard.addView(settingsRow(
                R.drawable.ic_doc, "上次闪退日志") {
                showInfoDialog("上次闪退日志", crash)
            })
        }
        logCard.addView(settingsDivider())
        logCard.addView(settingsRow(
            R.drawable.ic_download, "检查更新（GitHub）") {
            checkUpdate(true)
        })
        content.addView(logCard)

        if (authState == "READY") {
            val dangerCard = settingsCard()
            dangerCard.addView(settingsRow(
                R.drawable.ic_menu_delete, "退出 Telegram 登录", danger = true) {
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("退出 Telegram 登录？")
                    .setMessage("退出后要重新用手机号验证码登录。")
                    .setPositiveButton("退出") { _, _ ->
                        tg.logOut(); toast("正在退出…")
                    }
                    .setNegativeButton("取消", null)
                    .show()
            })
            content.addView(dangerCard)
        }

        // 设置搜索：按设置名字过滤，只留名字里有搜索词的行，
        // 整张卡没匹配就整卡藏掉；资料卡按名字/电话/账号匹配
        val q = searchQuery.trim()
        if (q.isNotEmpty()) {
            var anyVisible = false
            for (i in 0 until content.childCount) {
                val card = content.getChildAt(i) as? LinearLayout ?: continue
                val cardTag = card.tag as? String
                if (cardTag != null && cardTag.startsWith("profile:")) {
                    val show = cardTag.contains(q, true)
                    card.visibility = if (show) View.VISIBLE else View.GONE
                    if (show) anyVisible = true
                    continue
                }
                var cardVisible = false
                for (j in 0 until card.childCount) {
                    val label = card.getChildAt(j).tag as? String
                    if (label != null && label != "settings-divider" &&
                        label.contains(q, true)) cardVisible = true
                }
                for (j in 0 until card.childCount) {
                    val child = card.getChildAt(j)
                    val label = child.tag as? String
                    // 无标签的是代理输入框：卡里有匹配行就一起留着能填
                    val show = if (label == null) cardVisible
                        else label != "settings-divider" && label.contains(q, true)
                    child.visibility = if (show) View.VISIBLE else View.GONE
                }
                card.visibility = if (cardVisible) View.VISIBLE else View.GONE
                if (cardVisible) anyVisible = true
            }
            if (!anyVisible) content.addView(emptyState(
                R.drawable.ic_search, "没找到「$q」相关设置"))
        }
    }

    private fun infoCard(title: String, body: String): View {
        val cardView = rowCard()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        col.addView(text(
            title, com.google.android.material.R.style.TextAppearance_Material3_LabelLarge, cOnSurfaceVariant
        ))
        col.addView(text(
            body, com.google.android.material.R.style.TextAppearance_Material3_BodyLarge
        ).apply { setPadding(0, dp(4), 0, 0) })
        cardView.addView(col)
        cardView.addView(divider())
        return cardView
    }

    private fun fmtSize(bytes: Long): String {
        if (bytes <= 0) return ""
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1048576 -> String.format("%.0f KB", bytes / 1024.0)
            bytes < 1073741824 -> String.format("%.1f MB", bytes / 1048576.0)
            else -> String.format("%.2f GB", bytes / 1073741824.0)
        }
    }
    private fun fmtDur(sec: Int): String {
        if (sec <= 0) return ""
        return "%d:%02d".format(sec / 60, sec % 60)
    }


    // ---- 链接跳转 / 机器人分页菜单 / 加入频道群组 ----
    private val LINK_KINDS = setOf("url", "mention", "mentionName",
        "hashtag", "botcmd", "email", "phone")

    // 正文片段上色：链接蓝字下划线，粗体/斜体/等宽等照常显示
    private fun linkifyText(s: String, spans: List<MsgSpan>,
                            onPrimary: Boolean): CharSequence {
        if (spans.isEmpty() || s.isEmpty()) return s
        val out = android.text.SpannableString(s)
        val linkColor = if (onPrimary) Color.WHITE else Color.rgb(21, 101, 192)
        for (span in spans) {
            val a = span.start.coerceIn(0, s.length)
            val b = span.end.coerceIn(0, s.length)
            if (b <= a) continue
            val flag = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            when (span.kind) {
                in LINK_KINDS -> {
                    out.setSpan(android.text.style.ForegroundColorSpan(linkColor), a, b, flag)
                    out.setSpan(android.text.style.UnderlineSpan(), a, b, flag)
                }
                "bold" -> out.setSpan(android.text.style.StyleSpan(
                    android.graphics.Typeface.BOLD), a, b, flag)
                "italic" -> out.setSpan(android.text.style.StyleSpan(
                    android.graphics.Typeface.ITALIC), a, b, flag)
                "mono" -> out.setSpan(android.text.style.TypefaceSpan("monospace"), a, b, flag)
                "underline" -> out.setSpan(android.text.style.UnderlineSpan(), a, b, flag)
                "strike" -> out.setSpan(android.text.style.StrikethroughSpan(), a, b, flag)
            }
        }
        return out
    }

    // 点链接判定：不用 LinkMovementMethod（会吃掉长按菜单和滚动），
    // 自己看按下/抬手位置落在哪个片段上，短按小位移才算点链接。
    // 旧版按下不消费、抬手消费：View 的 onTouchEvent 在按下时排了
    // 长按检查，抬手被监听器吃掉后 onTouchEvent 收不到 UP、长按
    // 检查没人取消，手指都抬了复制菜单还弹出来。改成按下落在链接
    // 上就消费并 cancelLongPress，长按菜单改自己计时（抬手/取消/
    // 移动超限都撤掉），点链接绝不弹菜单，按住不放才弹。
    private fun attachSpanTap(tv: TextView, spans: List<MsgSpan>,
                              onTap: (MsgSpan) -> Unit,
                              onLongPress: () -> Unit) {
        fun spanAt(x: Float, y: Float): MsgSpan? {
            val layout = tv.layout ?: return null
            if (layout.height <= 0) return null
            val line = layout.getLineForVertical(
                (y - tv.totalPaddingTop).toInt().coerceIn(0, layout.height - 1))
            val offset = layout.getOffsetForHorizontal(line, x - tv.totalPaddingLeft)
            return spans.firstOrNull {
                it.kind in LINK_KINDS && offset >= it.start && offset < it.end
            }
        }
        var downX = 0f; var downY = 0f; var downMs = 0L
        var downSpan: MsgSpan? = null
        var longFired = false
        val longRunnable = Runnable { longFired = true; onLongPress() }
        tv.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downSpan = spanAt(ev.x, ev.y)
                    if (downSpan == null) false else {
                        downX = ev.x; downY = ev.y; downMs = ev.eventTime
                        longFired = false
                        v.cancelLongPress()
                        v.removeCallbacks(longRunnable)
                        v.postDelayed(longRunnable, 550)
                        true
                    }
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (downSpan == null) false else {
                        if (kotlin.math.hypot(ev.x - downX, ev.y - downY) > dp(14))
                            v.removeCallbacks(longRunnable)
                        true
                    }
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (downSpan == null) false else {
                        v.removeCallbacks(longRunnable)
                        v.cancelLongPress()
                        val moved = kotlin.math.hypot(ev.x - downX, ev.y - downY)
                        val span = downSpan
                        downSpan = null
                        if (!longFired && ev.eventTime - downMs <= 450 &&
                            moved <= dp(14) && spanAt(ev.x, ev.y) == span) {
                            onTap(span!!)
                        }
                        true
                    }
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longRunnable)
                    v.cancelLongPress()
                    downSpan = null
                    false
                }
                else -> downSpan != null
            }
        }
    }

    private fun onSpanTap(span: MsgSpan, m: ChatMsg, inThread: Boolean) {
        when (span.kind) {
            "url" -> handleLink(span.value)
            "mention" -> {
                toast("正在打开 @${span.value}…")
                tg.resolveUsername(span.value) { e ->
                    ui.post {
                        if (isFinishing || isDestroyed) return@post
                        if (e == null) toast("找不到 @${span.value}")
                        else enterChatFromLink(e)
                    }
                }
            }
            "mentionName" -> {
                val userId = span.value.toLongOrNull() ?: return
                tg.openPrivateChat(userId) { e ->
                    ui.post {
                        if (isFinishing || isDestroyed) return@post
                        if (e == null) toast("打不开这个人的私聊")
                        else enterChatFromLink(e)
                    }
                }
            }
            "hashtag" -> {
                // 话题点开走全局搜索（聊天记录里搜这个话题），返回回原会话
                pushNavPlace()
                if (openThreadMsgId != null) finishExitThread()
                if (openChatId != null) finishExitChat()
                tab = 0; showFolders = false; contactsSection = null
                searchQuery = span.value
                if (::searchBar.isInitialized) {
                    searchBar.visibility = View.VISIBLE
                    searchBar.editText?.setText(span.value)
                    searchBar.editText?.setSelection(span.value.length)
                }
                tg.searchGlobal(span.value)
                render()
            }
            "botcmd" -> {
                val cmd = span.value.trim()
                if (inThread) { tg.sendComment(cmd); toast("已发送 $cmd") }
                else {
                    val cid = openChatId ?: return
                    if (!tg.canPostIn(cid)) {
                        toast("这个频道你不能发言"); return
                    }
                    tg.sendText(cid, cmd)
                    toast("已发送 $cmd")
                }
            }
            "email" -> openLink("mailto:${span.value}")
            "phone" -> openLink("tel:${span.value}")
        }
    }

    // 机器人按钮：callback 是分页翻页，url 走链接跳转，其余按类型处理
    private fun onBotButton(btn: MsgButton, m: ChatMsg,
                            inThread: Boolean, view: View) {
        when (btn.kind) {
            "callback" -> {
                val data = btn.data ?: return
                val chatId = if (m.chatId != 0L) m.chatId
                    else openChatId ?: return
                // 防连点：翻页请求回来前先禁用一小会儿
                view.isEnabled = false; view.alpha = 0.5f
                ui.postDelayed({ view.isEnabled = true; view.alpha = 1f }, 900)
                tg.pressCallbackButton(chatId, m.id, data) { text, showAlert, url ->
                    ui.post {
                        if (isFinishing || isDestroyed) return@post
                        if (!url.isNullOrBlank()) handleLink(url)
                        else if (!text.isNullOrBlank()) {
                            if (showAlert) {
                                androidx.appcompat.app.AlertDialog.Builder(this)
                                    .setMessage(text)
                                    .setPositiveButton("知道了", null).show()
                            } else toast(text)
                        }
                        // 翻页结果是机器人编辑原消息，UpdateMessageContent/
                        // UpdateMessageEdited 回来会自动刷新正文和按钮
                    }
                }
            }
            "url", "webapp", "login" -> handleLink(btn.value)
            "copy" -> {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText(
                    "xiaolu", btn.value))
                toast("已复制")
            }
            "user" -> {
                val userId = btn.value.toLongOrNull() ?: return
                tg.openPrivateChat(userId) { e ->
                    ui.post {
                        if (isFinishing || isDestroyed) return@post
                        if (e == null) toast("打不开这个人的私聊")
                        else enterChatFromLink(e)
                    }
                }
            }
            "switchInline" -> toast("内联查询暂不支持，在机器人里直接发关键词试试")
            "buy" -> toast("付款按钮暂不支持")
            "game" -> toast("游戏按钮暂不支持")
            "password" -> toast("需要密码的按钮暂不支持")
            else -> toast("这个按钮暂不支持")
        }
    }

    // 链接总入口：t.me/tg:// 在 App 内跳会话/加入，普通链接开浏览器
    private fun handleLink(raw: String) {
        var link = raw.trim()
        if (link.isEmpty()) return
        val hasScheme = link.startsWith("http://", true) ||
            link.startsWith("https://", true) || link.startsWith("tg://", true)
        if (!hasScheme) link = link.trimEnd('.', ',', ';', ':', '!', '?')
        if (link.startsWith("www.", true)) link = "https://$link"
        val lower = link.lowercase()
        val isTg = lower.startsWith("tg://") ||
            Regex("(?i)^(https?://)?(t\\.me|telegram\\.me|telegram\\.dog)/")
                .containsMatchIn(link)
        if (!isTg) {
            openLink(if (lower.startsWith("http://") || lower.startsWith("https://")) link else "https://$link")
            return
        }
        handleTelegramLink(link)
    }

    private fun handleTelegramLink(link: String) {
        // tg://resolve?domain=xxx&post=123 / tg://join?invite=xxx /
        // tg://privatepost?channel=123&post=45
        if (link.startsWith("tg://", true)) {
            val uri = try { Uri.parse(link) } catch (_: Exception) { null }
            when (uri?.host?.lowercase()) {
                "resolve" -> {
                    val domain = uri.getQueryParameter("domain") ?: ""
                    val post = uri.getQueryParameter("post")?.toLongOrNull() ?: 0
                    val start = uri.getQueryParameter("start") ?: ""
                    if (domain.isNotEmpty()) openUsername(domain, post, start)
                    else toast("链接打不开")
                }
                "join" -> {
                    val invite = uri.getQueryParameter("invite") ?: ""
                    if (invite.isNotEmpty())
                        showInviteDialog("https://t.me/+$invite")
                    else toast("链接打不开")
                }
                "privatepost" -> {
                    val channel = uri.getQueryParameter("channel")?.toLongOrNull()
                    val post = uri.getQueryParameter("post")?.toLongOrNull() ?: 0
                    if (channel != null) openInternalChat(channel, post)
                    else toast("链接打不开")
                }
                else -> toast("这种 Telegram 链接暂不支持")
            }
            return
        }
        val uri = try {
            Uri.parse(if (link.startsWith("http", true)) link else "https://$link")
        } catch (_: Exception) { null } ?: run { toast("链接打不开"); return }
        val parts = uri.pathSegments.filter { it.isNotEmpty() }
        if (parts.isEmpty()) { toast("链接打不开"); return }
        val first = parts[0]
        when {
            // t.me/+邀请码（纯数字的是手机号链接，不是邀请）
            first.startsWith("+") && first.drop(1).all { it.isDigit() } ->
                openLink("tel:$first")
            first.startsWith("+") ->
                showInviteDialog("https://t.me/$first")
            first == "joinchat" && parts.size >= 2 ->
                showInviteDialog("https://t.me/joinchat/${parts[1]}")
            // t.me/c/内部id/帖子id：私密频道/群组消息
            first == "c" && parts.size >= 2 -> {
                val internal = parts[1].toLongOrNull()
                val post = parts.getOrNull(2)?.toLongOrNull() ?: 0
                if (internal != null) openInternalChat(internal, post)
                else toast("链接打不开")
            }
            first in listOf("addstickers", "addemoji", "share", "iv",
                "setlanguage", "proxy", "socks", "bg", "boost") ->
                toast("这种 Telegram 链接暂不支持")
            // t.me/用户名[/帖子id][?start=参数]
            else -> {
                val post = parts.getOrNull(1)?.toLongOrNull() ?: 0
                val start = uri.getQueryParameter("start")
                    ?: uri.getQueryParameter("startgroup")
                    ?: uri.getQueryParameter("startchannel") ?: ""
                openUsername(first, post, start)
            }
        }
    }

    private fun openUsername(username: String, post: Long, startParam: String) {
        toast("正在打开 @$username…")
        tg.resolveUsername(username) { e ->
            ui.post {
                if (isFinishing || isDestroyed) return@post
                if (e == null) toast("找不到 @$username，可能已改名或被封")
                else enterChatFromLink(e, post, startParam)
            }
        }
    }

    // 私密链接的内部 id 转 TDLib chatId，帖子 id 转消息 id（左移 20 位）
    private fun openInternalChat(internalId: Long, post: Long) {
        val chatId = -1000000000000L - internalId
        val name = tg.chatNameOf(chatId) ?: "频道/群组"
        enterChatById(chatId, name, if (post > 0) post shl 20 else 0)
    }

    // 链接/搜索跳会话：没加入的群组/频道先进页看消息、底部加入按钮，
    // 不弹窗先加入；已加入/私聊直接进；小鹿网盘频道进文件夹页
    private fun enterChatFromLink(e: ContactEntry, post: Long = 0,
                                  startParam: String = "") {
        if (isFinishing || isDestroyed) return
        if (e.chatId == TgClient.CHANNEL_ID) {
            pushNavPlace()
            if (openThreadMsgId != null) finishExitThread()
            if (openChatId != null) finishExitChat()
            tab = 0; contactsSection = null; openFolderId = null
            showFolders = true; render(); return
        }
        val focusMsgId = if (post > 0) post shl 20 else 0
        if (!e.joined && e.scopeKind != "private") {
            previewJoinChatId = e.chatId
            previewJoinKind = if (e.scopeKind == "channel") "频道" else "群组"
            previewInviteLink = ""
        } else if (previewJoinChatId == e.chatId) {
            previewJoinChatId = null
            previewInviteLink = ""
        }
        enterChatById(e.chatId, e.name, focusMsgId)
        if (startParam.isNotEmpty() && e.isBot) {
            tg.sendBotStart(e.chatId, startParam)
        }
    }

    // 真正进会话：同会话定位滚动，异会话先退当前页再推入，不叠页
    private fun enterChatById(chatId: Long, name: String, focusMsgId: Long = 0) {
        if (openChatId == chatId) {
            if (openThreadMsgId != null) finishExitThread()
            if (focusMsgId > 0) {
                if (chatMsgs.any { it.id == focusMsgId }) scrollChatToMsg(focusMsgId)
                else {
                    chatHoldAnchor = ChatAnchor(focusMsgId, 0)
                    chatHoldBottom = false
                    chatHistoryLoading = true
                    tg.openChatHistory(chatId, focusMsgId)
                    render()
                }
            }
            return
        }
        // 先压出发地再退旧会话：返回要回原会话/原列表，
        // 旧版退完再进、tab 还被强制改成聊天页，层级全丢
        pushNavPlace()
        if (openThreadMsgId != null) finishExitThread()
        if (openChatId != null) finishExitChat()
        if (tab !in listOf(0, 1)) tab = 0
        suppressNavPush++
        try { enterChat(chatId, name, focusMsgId) }
        finally { suppressNavPush-- }
    }

    private fun scrollChatToMsg(msgId: Long) {
        if (!::chatContent.isInitialized || !::chatPageScroll.isInitialized) return
        chatContent.post {
            for (i in 0 until chatContent.childCount) {
                val child = chatContent.getChildAt(i)
                if ((child.tag as? Long) == msgId) {
                    val maxY = maxOf(0, chatContent.height - chatPageScroll.height)
                    chatPageScroll.smoothScrollTo(0, child.top.coerceIn(0, maxY))
                    return@post
                }
            }
        }
    }

    // 邀请链接：先看清是哪个频道/群组、多少人，再确认加入
    private fun showInviteDialog(link: String) {
        toast("正在查看邀请…")
        tg.checkInviteLink(link) { info ->
            ui.post {
                if (isFinishing || isDestroyed) return@post
                if (info == null) {
                    toast("邀请链接无效或已过期")
                    return@post
                }
                if (info.alreadyMember && info.chatId != 0L) {
                    enterChatById(info.chatId, info.title)
                    return@post
                }
                // 能拿到会话 id 的先进入看消息、底部加入按钮，不弹窗；
                // 私密邀请拿不到 id、没法预览，才走下面的确认弹窗
                if (info.chatId != 0L) {
                    previewJoinChatId = info.chatId
                    previewJoinKind = info.typeLabel
                    previewInviteLink = link
                    enterChatById(info.chatId, info.title)
                    return@post
                }
                val lines = mutableListOf<String>()
                lines.add(info.typeLabel +
                    if (info.memberCount > 0) " · ${info.memberCount} 位成员" else "")
                if (info.description.isNotBlank())
                    lines.add(info.description.take(200))
                lines.add(if (info.createsJoinRequest)
                    "加入需要管理员批准，发送申请？" else "加入这个${info.typeLabel}？")
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle(info.title.ifBlank { "邀请加入" })
                    .setMessage(lines.joinToString("\n\n"))
                    .setPositiveButton(
                        if (info.createsJoinRequest) "发送申请" else "加入") { _, _ ->
                        toast("正在加入…")
                        tg.joinByInviteLink(link) { chatId, status ->
                            ui.post {
                                if (isFinishing || isDestroyed) return@post
                                when (status) {
                                    "success" -> {
                                        toast("已加入「${info.title}」")
                                        enterChatById(chatId, info.title)
                                    }
                                    "request" -> toast("申请已发送，等管理员批准")
                                    "declined" -> toast("加入被拒绝")
                                    "guard" -> toast("需要先通过验证机器人，暂不支持")
                                    else -> toast("加入失败，链接可能已过期")
                                }
                            }
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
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
        if (updateCheckRunning) return
        updateCheckRunning = true
        if (manual) toast("正在检查更新…")
        Thread {
            try {
                val v = JSONObject(
                    httpGet("https://raw.githubusercontent.com/$repo/main/version.json?t=" + System.currentTimeMillis())
                )
                val tag = v.optString("version")
                val notes = v.optString("notes")
                val parts = mutableListOf<String>()
                val arr = v.optJSONArray("parts")
                if (arr != null) for (i in 0 until arr.length()) parts.add(arr.getString(i))
                if (parts.isEmpty() && v.optString("apk").isNotEmpty()) parts.add(v.optString("apk"))
                ui.post {
                    updateCheckRunning = false
                    if (tag.isNotEmpty() && isNewer(tag, BuildConfig.VERSION_NAME) && parts.isNotEmpty()) {
                        if (manual) {
                            downloadAndInstall(parts, tag)
                        } else if (updatePromptShownFor != tag) {
                            showUpdatePrompt(parts, tag, notes, 0)
                        }
                    } else if (manual) toast("已是最新版 v${BuildConfig.VERSION_NAME}")
                }
            } catch (e: Exception) {
                ui.post {
                    updateCheckRunning = false
                    if (manual) toast("检查更新失败：${e.message}")
                }
            }
        }.start()
    }

    // 启动更新弹窗：窗口没落稳（未 resumed/没焦点）先等一等再弹，
    // 不抢在启动动画和重建中间弹；点外面/返回键不关，必须选一个，
    // 免得刚弹出来被一次触摸带没、看着像闪一下就没了。
    private fun showUpdatePrompt(parts: List<String>, tag: String,
                                 notes: String, attempt: Int) {
        if (isFinishing || isDestroyed) return
        if (updateDialog?.isShowing == true) return
        if ((!activityResumed || !hasWindowFocus()) && attempt < 10) {
            ui.postDelayed({ showUpdatePrompt(parts, tag, notes, attempt + 1) }, 600)
            return
        }
        updatePromptShownFor = tag
        updatePromptChosen = false
        updateDialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("有新版本 v$tag")
            .setMessage(notes.ifBlank {
                "当前 v${BuildConfig.VERSION_NAME}，可以更新到 v$tag。"
            })
            .setCancelable(false)
            .setPositiveButton("立即更新") { _, _ ->
                updatePromptChosen = true
                downloadAndInstall(parts, tag)
            }
            .setNegativeButton("以后再说") { _, _ ->
                updatePromptChosen = true
            }
            .create()
        updateDialog?.setCanceledOnTouchOutside(false)
        updateDialog?.setOnDismissListener { updateDialog = null }
        updateDialog?.show()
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
        if (updateDownloading) { toast("正在下载更新，别重复点"); return }
        updateDownloading = true
        toast("正在下载 v$tag…")
        Thread {
            try {
                val safeTag = tag.replace(Regex("[^0-9A-Za-z._-]"), "_")
                val dir = File(cacheDir, "updates").apply { mkdirs() }
                val apk = File(dir, "xiaolu-netdisk-$safeTag.apk")
                val tmp = File(dir, "xiaolu-netdisk-$safeTag.apk.tmp")
                // 逐片打开逐片关、带超时；先写临时文件，下完整再改名
                java.util.Base64.getMimeDecoder().wrap(
                    java.io.SequenceInputStream(java.util.Collections.enumeration(
                        parts.map { url ->
                            val sep = if (url.contains("?")) "&" else "?"
                            val conn = URL(url + sep + "t=" +
                                System.currentTimeMillis()).openConnection()
                                as HttpURLConnection
                            conn.connectTimeout = 15000; conn.readTimeout = 60000
                            conn.setRequestProperty("User-Agent",
                                "XiaoluNetdisk/${BuildConfig.VERSION_NAME}")
                            conn.inputStream
                        }))).use { input ->
                    tmp.outputStream().use { input.copyTo(it, 64 * 1024) }
                }
                if (tmp.length() < 1024 * 1024) throw Exception("下载的安装包不完整")
                if (apk.exists()) apk.delete()
                if (!tmp.renameTo(apk)) throw Exception("安装包保存失败")
                ui.post {
                    updateDownloading = false
                    if (isFinishing || isDestroyed) return@post
                    toast("更新已下载，正在安装 v$tag")
                    val uri = XiaoluFileProvider.uriFor(apk)
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }
            } catch (e: Exception) {
                ui.post {
                    updateDownloading = false
                    if (!isFinishing && !isDestroyed) toast("下载失败：${e.message}")
                }
            }
        }.start()
    }
}

// 查看器图片控件：矩阵缩放拖动。双指捏合缩放（1~5 倍）、放大后单指拖动、
// 双击放大 2.5 倍/还原、未放大时左右滑翻图、单击显隐顶栏。
private class ZoomImageView(context: Context) : ImageView(context) {
    var onSwipe: ((Int) -> Boolean)? = null
    var onTap: (() -> Unit)? = null
    private val matrix = android.graphics.Matrix()
    private var bmpW = 0
    private var bmpH = 0
    private var fitScale = 1f
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downMs = 0L
    private var dragging = false
    private var anim: android.animation.ValueAnimator? = null
    private var swipeAnimating = false
    private val scroller = android.widget.OverScroller(context)
    private var velocityTracker: android.view.VelocityTracker? = null
    private val touchSlop =
        android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val minFling =
        android.view.ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()

    init {
        scaleType = ScaleType.MATRIX
        // 硬件层：缩放/拖动只平移纹理，大图每帧重绘不再卡
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun setViewerBitmap(
        bmp: android.graphics.Bitmap?,
        preserveTransform: Boolean = false,
        enterDir: Int = 0
    ) {
        cancelAnim()
        scroller.forceFinished(true)
        swipeAnimating = false
        setImageBitmap(bmp)
        (drawable as? android.graphics.drawable.BitmapDrawable)?.paint?.apply {
            isFilterBitmap = true; isDither = true
        }
        val oldW = bmpW; val oldH = bmpH
        bmpW = bmp?.width ?: 0
        bmpH = bmp?.height ?: 0
        if (bmpW == 0 || width == 0) { scale = 1f; return }
        fitScale = minOf(width.toFloat() / bmpW, height.toFloat() / bmpH)
        if (preserveTransform && oldW > 0 && oldH > 0) {
            // 缩略图换原图：显示尺寸不变，缩放/位置原样保留
            clampHard(); applyMatrix(); return
        }
        scale = 1f
        tx = centerTx(); ty = centerTy()
        if (enterDir != 0) {
            // 新图从滑动方向那侧推入，跟手滑出的旧图成对
            tx += enterDir * width
            applyMatrix()
            animateTo(scale, centerTx(), centerTy(), 200)
        } else applyMatrix()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (bmpW == 0 || w == 0) return
        fitScale = minOf(w.toFloat() / bmpW, h.toFloat() / bmpH)
        if (scale <= 1.05f) { scale = 1f; tx = centerTx(); ty = centerTy() }
        else clampHard()
        applyMatrix()
    }

    private fun dispW() = bmpW * fitScale * scale
    private fun dispH() = bmpH * fitScale * scale
    private fun centerTx() = (width - dispW()) / 2f
    private fun centerTy() = (height - dispH()) / 2f
    private fun minTx() = minOf(centerTx(), width - dispW())
    private fun maxTx() = maxOf(centerTx(), 0f)
    private fun minTy() = minOf(centerTy(), height - dispH())
    private fun maxTy() = maxOf(centerTy(), 0f)

    private fun clampHard() {
        tx = tx.coerceIn(minTx(), maxTx())
        ty = ty.coerceIn(minTy(), maxTy())
    }

    // 拖出边界橡皮筋阻力，松手弹回，不硬撞墙
    private fun rubber(v: Float, lo: Float, hi: Float): Float = when {
        v < lo -> lo + (v - lo) * 0.35f
        v > hi -> hi + (v - hi) * 0.35f
        else -> v
    }

    private fun applyMatrix() {
        matrix.reset()
        matrix.postScale(fitScale * scale, fitScale * scale)
        matrix.postTranslate(tx, ty)
        imageMatrix = matrix
    }

    private fun cancelAnim() { anim?.cancel(); anim = null }

    private fun animateTo(
        targetScale: Float, targetTx: Float, targetTy: Float,
        durMs: Long, end: (() -> Unit)? = null
    ) {
        cancelAnim()
        val s0 = scale; val x0 = tx; val y0 = ty
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durMs
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                scale = s0 + (targetScale - s0) * f
                tx = x0 + (targetTx - x0) * f
                ty = y0 + (targetTy - y0) * f
                applyMatrix()
            }
            var cancelled = false
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (anim === this@apply) anim = null
                    if (!cancelled) end?.invoke()
                }
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                    if (anim === this@apply) anim = null
                }
            })
            start()
        }
    }

    // 以焦点为中心算目标位移后动画过去（双击缩放/捏合回弹共用）
    private fun zoomAnimated(targetScale: Float, focusX: Float, focusY: Float) {
        val target = targetScale.coerceIn(1f, 5f)
        val ratio = target / scale
        var ntx = focusX - (focusX - tx) * ratio
        var nty = focusY - (focusY - ty) * ratio
        val keepScale = scale
        scale = target
        ntx = ntx.coerceIn(minTx(), maxTx())
        nty = nty.coerceIn(minTy(), maxTy())
        scale = keepScale
        animateTo(target, ntx, nty, 240)
    }

    private val scaleDetector = android.view.ScaleGestureDetector(context,
        object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                // 捏合可过冲到 0.85~5.5，松手回弹，手感不僵
                val target = (scale * d.scaleFactor).coerceIn(0.85f, 5.5f)
                val ratio = target / scale
                tx = d.focusX - (d.focusX - tx) * ratio
                ty = d.focusY - (d.focusY - ty) * ratio
                scale = target
                tx = rubber(tx, minTx(), maxTx())
                ty = rubber(ty, minTy(), maxTy())
                applyMatrix()
                return true
            }
            override fun onScaleEnd(d: android.view.ScaleGestureDetector) {
                if (scale < 1f) zoomAnimated(1f, d.focusX, d.focusY)
                else if (scale > 5f) zoomAnimated(5f, d.focusX, d.focusY)
                else {
                    val cx = tx.coerceIn(minTx(), maxTx())
                    val cy = ty.coerceIn(minTy(), maxTy())
                    if (cx != tx || cy != ty) animateTo(scale, cx, cy, 200)
                }
            }
        })

    private val gestureDetector = android.view.GestureDetector(context,
        object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                if (scale > 1.05f) zoomAnimated(1f, e.x, e.y)
                else zoomAnimated(2.5f, e.x, e.y)
                return true
            }
            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                onTap?.invoke(); return true
            }
        }).apply { setIsLongpressEnabled(false) }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            tx = scroller.currX.toFloat()
            ty = scroller.currY.toFloat()
            applyMatrix()
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (swipeAnimating) return true
        scaleDetector.onTouchEvent(ev)
        gestureDetector.onTouchEvent(ev)
        if (velocityTracker == null)
            velocityTracker = android.view.VelocityTracker.obtain()
        velocityTracker?.addMovement(ev)
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                cancelAnim()
                scroller.forceFinished(true)
                lastX = ev.x; lastY = ev.y
                downX = ev.x; downY = ev.y; downMs = ev.eventTime
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            android.view.MotionEvent.ACTION_POINTER_UP -> {
                val remain = if (ev.actionIndex == 0) 1 else 0
                if (remain < ev.pointerCount) {
                    lastX = ev.getX(remain); lastY = ev.getY(remain)
                    downX = lastX; downY = lastY
                }
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (ev.pointerCount == 1 && !scaleDetector.isInProgress) {
                    val dx = ev.x - lastX
                    val dy = ev.y - lastY
                    if (!dragging &&
                        kotlin.math.hypot(ev.x - downX, ev.y - downY) > touchSlop)
                        dragging = true
                    if (dragging) {
                        if (scale > 1.05f) {
                            tx = rubber(tx + dx, minTx(), maxTx())
                            ty = rubber(ty + dy, minTy(), maxTy())
                        } else {
                            // 未放大跟手横滑翻图，图跟着手指走
                            tx = centerTx() + (ev.x - downX)
                            ty = centerTy()
                        }
                        applyMatrix()
                    }
                }
                lastX = ev.x; lastY = ev.y
            }
            android.view.MotionEvent.ACTION_UP,
            android.view.MotionEvent.ACTION_CANCEL -> {
                val cancelled =
                    ev.actionMasked == android.view.MotionEvent.ACTION_CANCEL
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val vy = velocityTracker?.yVelocity ?: 0f
                velocityTracker?.recycle(); velocityTracker = null
                if (!cancelled && dragging && scale <= 1.05f) {
                    // 距离过 1/6 屏或甩动速度够就翻图，否则弹回原位
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    val dir = when {
                        dx < -width / 6f || vx < -900f -> 1
                        dx > width / 6f || vx > 900f -> -1
                        else -> 0
                    }
                    if (dir != 0 && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                        swipeAnimating = true
                        animateTo(1f, centerTx() - dir * width, centerTy(), 180) {
                            swipeAnimating = false
                            val accepted = onSwipe?.invoke(dir) == true
                            if (!accepted) {
                                // 到头了：从推出去的位置弹回来
                                animateTo(1f, centerTx(), centerTy(), 220)
                            }
                        }
                    } else animateTo(1f, centerTx(), centerTy(), 220)
                } else if (!cancelled && dragging && scale > 1.05f) {
                    val cx = tx.coerceIn(minTx(), maxTx())
                    val cy = ty.coerceIn(minTy(), maxTy())
                    if (cx != tx || cy != ty) {
                        animateTo(scale, cx, cy, 200)
                    } else if (kotlin.math.hypot(vx, vy) > minFling) {
                        // 放大拖动松手惯性滑动，撞边停
                        scroller.fling(
                            tx.toInt(), ty.toInt(), vx.toInt(), vy.toInt(),
                            minTx().toInt(), maxTx().toInt(),
                            minTy().toInt(), maxTy().toInt())
                        postInvalidateOnAnimation()
                    }
                } else if (scale < 1.05f && scale != 1f &&
                    !scaleDetector.isInProgress) {
                    zoomAnimated(1f, width / 2f, height / 2f)
                }
                dragging = false
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        cancelAnim()
        scroller.forceFinished(true)
        velocityTracker?.recycle(); velocityTracker = null
        super.onDetachedFromWindow()
    }
}
