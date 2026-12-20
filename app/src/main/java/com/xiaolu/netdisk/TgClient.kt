package com.xiaolu.netdisk

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File

data class TgFile(
val msgId: Long, val chatId: Long, val name: String, val size: Long,
val duration: Int, val kind: String, val fileId: Int,
var localPath: String = "", var downloaded: Long = 0, var downloading: Boolean = false,
var thumbFileId: Int = 0, var thumbPath: String = ""
)

data class ContactEntry(
val chatId: Long, val name: String, val photoFileId: Int,
var photoPath: String = "", val username: String = "",
var unreadCount: Int = 0, var lastMsgText: String = "", var lastMsgDate: Int = 0,
// 静音：muted 为最终结果（单聊设置优先，未单独设置时看分类默认）
var muted: Boolean = false,
var muteUseDefault: Boolean = true, var muteFor: Int = 0,
// private / group / channel，决定看哪类默认通知设置；bot 属 private
var scopeKind: String = "private",
var lastOutgoing: Boolean = false,
var lastMsgId: Long = 0,
// 已归档聊天：联系人分类里照常显示，但不播种进聊天页（归档多半是不想看的）
var archived: Boolean = false,
// 频道发言权：创建者或有发帖权限的管理员才 true，非管理员频道隐藏输入框
var canPost: Boolean = true,
var supergroupId: Long = 0,
// 主列表置顶（聊天页置顶的排最上面）
var pinned: Boolean = false,
// 搜索结果用：是否已添加（已加入/已在聊天列表里）；Bot 单独标出来选图标
var joined: Boolean = true,
var isBot: Boolean = false,
// 自建：群组/频道我是创建者，Bot 是我能编辑的（自己建的）
var isMine: Boolean = false,
// TG 已读位置：进会话标已读前捕获，据此画新消息分割线
var lastReadInboxMsgId: Long = 0
)

// TG 聊天文件夹（联系人页中间那段）
data class ChatFolderEntry(val id: Int, val name: String)

data class SearchMessageHit(
val chatId: Long, val chatName: String, val msgId: Long,
val text: String, val date: Int,
val photoFileId: Int = 0, var photoPath: String = "",
val scopeKind: String = "private"
)

data class ChatMsg(
var id: Long, var text: String, val date: Int, val outgoing: Boolean,
var senderName: String = "",
// text/photo/video/animation/document/audio/voice/videonote/sticker/
// location/contact/poll/dice/call/emoji/other
var kind: String = "text",
var caption: String = "",
var fileId: Int = 0, var thumbFileId: Int = 0,
var localPath: String = "", var thumbPath: String = "",
var size: Long = 0, var downloaded: Long = 0, var downloading: Boolean = false,
var duration: Int = 0, var width: Int = 0, var height: Int = 0,
var fileName: String = "", var mimeType: String = "",
var sending: Boolean = false, var sendFailed: Boolean = false,
// 发送者头像（气泡旁方形小圆角显示）
var senderId: Long = 0, var senderIsChat: Boolean = false,
var senderPhotoFileId: Int = 0, var senderPhotoPath: String = "",
// 评论区：replyCount<0 表示没有留言串信息；频道帖气泡下显示「评论 N」入口
var replyCount: Int = -1, var isChannelPost: Boolean = false,
// 消息所在聊天（编辑/删除/查权限用；评论是讨论群 id，原帖是频道 id）
var chatId: Long = 0,
// 正文/说明里的链接等片段（点开跳转用），机器人内联键盘（分页菜单）
var spans: List<MsgSpan> = emptyList(),
var captionSpans: List<MsgSpan> = emptyList(),
var buttons: List<List<MsgButton>> = emptyList()
)

// 消息正文/说明里的可点片段：链接、@人、#话题、机器人命令等，
// offset 已按 trim 后的显示文本校正。kind:
// url/mention/mentionName/hashtag/botcmd/email/phone/bold/italic/mono/underline/strike
data class MsgSpan(val start: Int, val end: Int, val kind: String, val value: String = "")

// 机器人内联键盘按钮（搜索机器人分页菜单就是这种）：
// kind: callback/url/copy/user/switchInline/webapp/login/buy/game/password/other
data class MsgButton(val text: String, val kind: String,
val data: ByteArray? = null, val value: String = "") {
override fun equals(other: Any?): Boolean {
if (this === other) return true
if (other !is MsgButton) return false
return text == other.text && kind == other.kind && value == other.value &&
((data == null && other.data == null) ||
(data != null && other.data != null && data.contentEquals(other.data)))
}
override fun hashCode(): Int {
var r = text.hashCode(); r = 31 * r + kind.hashCode(); r = 31 * r + value.hashCode()
r = 31 * r + (data?.contentHashCode() ?: 0); return r
}
}

// 邀请链接信息（加入频道/群组前给用户看一眼再确认）
data class InviteInfo(
val chatId: Long, val title: String, val typeLabel: String,
val description: String, val memberCount: Int,
val createsJoinRequest: Boolean, val alreadyMember: Boolean
)

data class Folder(
val msgId: Long, val title: String, val tags: List<String>, val desc: String,
val coverFileId: Int, var coverPath: String = "",
var files: List<TgFile> = emptyList(), var filesLoaded: Boolean = false,
var filesLoading: Boolean = false, var lastFilesMs: Long = 0
)

/**
* TDLib 直连。登录凭证只存在手机本地 filesDir/tdlib，不经任何第三方服务器。
*/
class TgClient private constructor(private val ctx: Context, cb: Callback) {
@Volatile private var cb: Callback = cb
// Activity 销毁时解绑：单例不许钉住旧 Activity 继续回调已销毁界面
fun detach(old: Callback) {
if (cb === old) cb = object : Callback {
override fun onAuth(state: String, hint: String) {}
override fun onFolders(folders: List<Folder>) {}
override fun onFiles(folder: Folder) {}
override fun onFile(fileId: Int, path: String, downloaded: Long, size: Long, completed: Boolean) {}
override fun onError(msg: String) {}
override fun onConnection(state: String) {}
override fun onSync(state: String) {}
override fun onContacts(groups: List<ContactEntry>, channels: List<ContactEntry>, bots: List<ContactEntry>, privates: List<ContactEntry>) {}
override fun onChatUpdated(chatId: Long) {}
override fun onChatHistory(chatId: Long, msgs: List<ChatMsg>, loadComplete: Boolean) {}
override fun onComments(chatId: Long, msgId: Long, msgs: List<ChatMsg>, loadComplete: Boolean, error: String?) {}
override fun onSearchResults(query: String, notJoined: List<ContactEntry>, joined: List<ContactEntry>, messages: List<SearchMessageHit>, error: String?) {}
override fun onCreated(kind: String, chatId: Long, name: String) {}
override fun onChatFolders(folders: List<ChatFolderEntry>) {}
override fun onChatFolderChats(folderId: Int, entries: List<ContactEntry>) {}
}
}

interface Callback {
fun onAuth(state: String, hint: String)
fun onFolders(folders: List<Folder>)
fun onFiles(folder: Folder)
fun onFile(fileId: Int, path: String, downloaded: Long, size: Long, completed: Boolean)
fun onError(msg: String)
fun onConnection(state: String)
fun onSync(state: String)
fun onContacts(groups: List<ContactEntry>, channels: List<ContactEntry>, bots: List<ContactEntry>, privates: List<ContactEntry>)
fun onChatUpdated(chatId: Long)
fun onChatHistory(chatId: Long, msgs: List<ChatMsg>, loadComplete: Boolean)
// 评论区（频道帖留言串）：error 非空表示打不开（未开启评论/连接问题）
fun onComments(chatId: Long, msgId: Long, msgs: List<ChatMsg>,
loadComplete: Boolean, error: String?)
// 全局搜索三段：未添加账号 / 已添加账号 / 聊天记录（顺序由界面固定）
fun onSearchResults(query: String, notJoined: List<ContactEntry>,
joined: List<ContactEntry>, messages: List<SearchMessageHit>, error: String?)
// 新建群组/频道/聊天文件夹结果：chatId!=0 时界面打开新会话
fun onCreated(kind: String, chatId: Long, name: String)
// 聊天文件夹列表变化 / 某个文件夹里的会话
fun onChatFolders(folders: List<ChatFolderEntry>)
fun onChatFolderChats(folderId: Int, entries: List<ContactEntry>)
}

companion object {
const val CHANNEL_ID = -1005838467607L
const val DISCUSSION_ID = -1005700081502L
private const val API_ID = 2040
// 进程单例：TDLib 同一数据库目录只能有一个 Client，第二个会报 td.binlog 锁冲突。
// Activity 重建（旋转/深色模式/字体/分屏）或重复打开时必须复用同一个，只换回调。
@Volatile private var instance: TgClient? = null
fun obtain(ctx: Context, cb: Callback): TgClient =
instance?.also { it.cb = cb } ?: synchronized(this) {
instance?.also { it.cb = cb }
?: TgClient(ctx.applicationContext, cb).also { instance = it }
}
}

@Volatile var authState: String = "STARTING"
private set
@Volatile var meName: String = ""
private set
// 设置页顶部资料：头像 / 名字 / 电话 / @账号
@Volatile var meDisplayName: String = ""
private set
@Volatile var meUsername: String = ""
private set
@Volatile var mePhone: String = ""
private set
val meAvatarPath: String get() = mePhotoPath
val meAvatarFileId: Int get() = mePhotoFileId
@Volatile var lastAuthHint: String = ""
private set
@Volatile var connState: String = "未连接"
private set
@Volatile var syncState: String = ""
private set
@Volatile private var syncGen = 0
@Volatile private var syncDoneGen = 0
@Volatile private var syncInProgress = false
@Volatile private var lastSyncStartMs = 0L
@Volatile private var lastLogMsg = ""
@Volatile private var lastNetworkKey = ""
@Volatile private var lastAutoReloadMs = 0L
@Volatile private var contactsLoadedOnce = false
@Volatile private var lastContactsMs = 0L
@Volatile private var lastFoldersSig = ""
@Volatile private var lastLogMs = 0L

@Volatile private var client: Client? = null
private val foldersById = java.util.concurrent.ConcurrentHashMap<Long, Folder>()
@Volatile private var cachedGroups: List<ContactEntry> = emptyList()
@Volatile private var cachedChannels: List<ContactEntry> = emptyList()
@Volatile private var cachedBots: List<ContactEntry> = emptyList()
@Volatile private var cachedPrivates: List<ContactEntry> = emptyList()
@Volatile private var cachedChatFolders: List<ChatFolderEntry> = emptyList()
// 本地已读水位：进会话立即标已读后，旧的未读数（重拉列表/迟到的
// UpdateChatReadInbox）不许把角标顶回来——进出好几回 4 条未读还在就是它。
private val locallyReadUpTo = java.util.concurrent.ConcurrentHashMap<Long, Long>()
private val senderNames = mutableMapOf<Long, String>()
private val senderPhotos = mutableMapOf<Long, Pair<Int, String>>()
private val senderFetchPending = mutableSetOf<Long>()
@Volatile private var meUserId: Long = 0
@Volatile private var mePhotoFileId: Int = 0
@Volatile private var mePhotoPath: String = ""
@Volatile private var openHistoryChatId: Long = 0
private val historyMsgs = mutableListOf<ChatMsg>()
// 历史分页加载中：期间新消息/发送者回调只更新 historyMsgs 不单独回调界面，
// 免得界面先收到 1 条就当加载完了；分页每刷出一批由 publishHistory 统一回调
@Volatile private var historyGen = 0
@Volatile private var historyLoadingChatId: Long = 0
// 评论区状态：openThread* 是频道帖，threadChatId/threadId 是讨论群里
// 那条转发帖（留言串根），发评论就是往讨论群的这个留言串里发。
@Volatile private var openThreadChatId: Long = 0
@Volatile private var openThreadMsgId: Long = 0
@Volatile private var threadChatId: Long = 0
@Volatile private var threadId: Long = 0
@Volatile private var threadGen = 0
// 留言串信息已拿到 = 频道确实开启评论。之后历史拉取再失败也只是
// 加载失败/还没建串，绝不能再报「未开启评论」把评论页关掉——
// 旧版两个请求并发，历史先失败重试耗尽就发 error 退出，
// GetMessageThread 明明成功了也救不回来（评论拉到了还被弹退出同理）。
@Volatile private var threadInfoOk = false
@Volatile private var threadExpectedCount = -1
private val threadMsgs = mutableListOf<ChatMsg>()
private val deletedMsgIds = java.util.Collections.synchronizedSet(mutableSetOf<Long>())
@Volatile private var lastUnknownChatReloadMs = 0L
fun currentPrivates(): List<ContactEntry> = cachedPrivates

// ---- 聊天页会话列表：有新消息进来或自己主动发过消息的会话进列表，
// 一直保留到手动删除；删掉后对方再发新消息会重新出现。成员存本地 prefs。
private val chatListPrefs get() =
ctx.getSharedPreferences("chatlist", Context.MODE_PRIVATE)
private fun inChatIds(): MutableSet<Long> =
(chatListPrefs.getStringSet("in", emptySet()) ?: emptySet())
.mapNotNull { it.toLongOrNull() }.toMutableSet()
private fun removedChatDates(): MutableMap<Long, Int> {
val out = mutableMapOf<Long, Int>()
for (item in chatListPrefs.getStringSet("removed", emptySet()) ?: emptySet()) {
val parts = item.split(":")
val id = parts.getOrNull(0)?.toLongOrNull() ?: continue
out[id] = parts.getOrNull(1)?.toIntOrNull() ?: 0
}
return out
}
private fun saveChatList(inIds: Set<Long>, removed: Map<Long, Int>) {
chatListPrefs.edit()
.putStringSet("in", inIds.map { it.toString() }.toSet())
.putStringSet("removed", removed.map { "${it.key}:${it.value}" }.toSet())
.apply()
}
private val chatListLock = Any()
fun markInChatList(chatId: Long) = synchronized(chatListLock) {
val inIds = inChatIds(); val removed = removedChatDates()
if (inIds.add(chatId) or (removed.remove(chatId) != null)) saveChatList(inIds, removed)
}
// 手动删除：只从聊天列表移除，不删 Telegram 里的聊天
fun removeFromChatList(chatId: Long) {
synchronized(chatListLock) {
val inIds = inChatIds(); val removed = removedChatDates()
inIds.remove(chatId)
removed[chatId] = entryOf(chatId)?.lastMsgDate ?: 0
saveChatList(inIds, removed)
}
cb.onChatUpdated(chatId)
}
// 置顶/取消置顶（主列表，TG 同步；聊天页置顶排最上面）
fun togglePin(chatId: Long, pinned: Boolean) {
send(TdApi.ToggleChatIsPinned(TdApi.ChatListMain(), chatId, pinned), {
entryOf(chatId)?.pinned = pinned
cb.onChatUpdated(chatId)
}, { e ->
log("置顶切换失败 chat=$chatId ${e.code} ${e.message}")
cb.onError(if (pinned) "置顶失败，可能已达置顶上限" else "取消置顶失败")
}, quietError = true)
}

// 静音/取消静音（单聊设置，TG 同步；静音群组/频道会从聊天页消失，私聊保留）
fun toggleMute(chatId: Long, mute: Boolean) {
val settings = TdApi.ChatNotificationSettings(
false, if (mute) Int.MAX_VALUE else 0,
true, 0, true, true, true, false, true, 0,
true, true, true, false, true, false)
send(TdApi.SetChatNotificationSettings(chatId, settings), {
entryOf(chatId)?.let {
it.muteUseDefault = false
it.muteFor = if (mute) Int.MAX_VALUE else 0
it.muted = mute
}
cb.onChatUpdated(chatId)
}, { e ->
log("静音切换失败 chat=$chatId ${e.code} ${e.message}")
cb.onError(if (mute) "静音失败" else "取消静音失败")
}, quietError = true)
}

// 删除/退出：私聊和 Bot 删聊天，群组/频道退出。删完从本地列表清掉。
fun deleteOrLeaveChat(chatId: Long, scopeKind: String) {
val query: TdApi.Function<*> = if (scopeKind == "private")
TdApi.DeleteChat(chatId) else TdApi.LeaveChat(chatId)
send(query, {
log("已删除/退出 chat=$chatId kind=$scopeKind")
synchronized(chatListLock) {
val inIds = inChatIds(); val removed = removedChatDates()
inIds.remove(chatId); removed.remove(chatId)
saveChatList(inIds, removed)
}
cachedGroups = cachedGroups.filter { it.chatId != chatId }
cachedChannels = cachedChannels.filter { it.chatId != chatId }
cachedBots = cachedBots.filter { it.chatId != chatId }
cachedPrivates = cachedPrivates.filter { it.chatId != chatId }
cb.onContacts(cachedGroups, cachedChannels, cachedBots, cachedPrivates)
cb.onChatUpdated(chatId)
}, { e ->
log("删除/退出失败 chat=$chatId ${e.code} ${e.message}")
cb.onError(if (scopeKind == "private") "删除失败" else "退出失败，可能需要先转让群主")
}, quietError = true)
}

// 首次/重拉列表时播种：有未读（新消息）或最后一条是自己发的（主动发起）进聊天列表；
// 手动删过的，只有出现比删除时更新的消息才回来
private fun seedChatList(entries: List<ContactEntry>) = synchronized(chatListLock) {
val inIds = inChatIds(); val removed = removedChatDates()
var changed = false
for (e in entries) {
if (e.chatId in inIds) continue
if (e.archived) continue
if (e.unreadCount <= 0 && !e.lastOutgoing) continue
val removedDate = removed[e.chatId]
if (removedDate != null && e.lastMsgDate <= removedDate) continue
inIds.add(e.chatId); removed.remove(e.chatId); changed = true
}
if (changed) saveChatList(inIds, removed)
}
// 聊天页会话：按最后消息时间倒序，新消息在上面。
// 静音的群组/频道不显示在聊天里（成员资格保留，取消静音自动回来；
// 联系人页照常显示）；私聊（含 Bot）静音也保留。
fun currentChatList(): List<ContactEntry> {
val inIds = inChatIds()
return allEntries().filter {
it.chatId in inIds && !it.archived && !(it.muted && it.scopeKind != "private")
}
.sortedWith(compareByDescending<ContactEntry> { it.pinned }
.thenByDescending { it.lastMsgDate }
.thenBy { it.name })
}

// 频道发言权：创建者可发；管理员要有 canPostMessages 权限；普通成员不能发
private fun statusCanPost(status: TdApi.ChatMemberStatus?): Boolean = when (status) {
is TdApi.ChatMemberStatusCreator -> true
is TdApi.ChatMemberStatusAdministrator -> status.rights?.canPostMessages ?: false
else -> false
}
// 当前会话能不能发消息：只有频道看 canPost，私聊/群组/Bot 一律可发
fun canPostIn(chatId: Long): Boolean {
val e = entryOf(chatId) ?: return true
return e.scopeKind != "channel" || e.canPost
}

// 进会话这一刻的未读数+已读位置（openChatHistory 会立即标已读，
// 界面必须在那之前捕获，才能定位第一条新消息画分割线）
fun readStateOf(chatId: Long): Pair<Int, Long>? =
entryOf(chatId)?.let { it.unreadCount to it.lastReadInboxMsgId }

// ---- 静音判定：单聊单独设置优先，否则看分类（私聊/群组/频道）默认 ----
@Volatile private var scopeMutePrivate = 0
@Volatile private var scopeMuteGroup = 0
@Volatile private var scopeMuteChannel = 0
private fun computeMuted(e: ContactEntry): Boolean {
val muteFor = if (!e.muteUseDefault) e.muteFor else when (e.scopeKind) {
"group" -> scopeMuteGroup
"channel" -> scopeMuteChannel
else -> scopeMutePrivate
}
return muteFor > 0
}
private fun refreshMuted() {
for (e in allEntries()) e.muted = computeMuted(e)
}
private fun loadScopeMute() {
val scopes = listOf(
TdApi.NotificationSettingsScopePrivateChats() to "private",
TdApi.NotificationSettingsScopeGroupChats() to "group",
TdApi.NotificationSettingsScopeChannelChats() to "channel"
)
for ((scope, kind) in scopes) {
send(TdApi.GetScopeNotificationSettings(scope), { obj ->
val muteFor = (obj as? TdApi.ScopeNotificationSettings)?.muteFor ?: 0
when (kind) {
"private" -> scopeMutePrivate = muteFor
"group" -> scopeMuteGroup = muteFor
else -> scopeMuteChannel = muteFor
}
refreshMuted()
cb.onChatUpdated(0)
}, {}, quietError = true)
}
}
private fun allEntries(): List<ContactEntry> =
cachedPrivates + cachedGroups + cachedChannels + cachedBots
private fun entryOf(chatId: Long): ContactEntry? = allEntries().firstOrNull { it.chatId == chatId }
fun currentFolders(): List<Folder> = foldersById.values.sortedByDescending { it.msgId }
fun currentContacts(): Triple<List<ContactEntry>, List<ContactEntry>, List<ContactEntry>> =
Triple(cachedGroups, cachedChannels, cachedBots)
fun currentChatFolders(): List<ChatFolderEntry> = cachedChatFolders
@Volatile private var reloadPending = false

fun start() {
synchronized(this) {
if (client != null) return
startLocked()
}
}

private fun startLocked() {
try {
System.loadLibrary("tdjni")
} catch (e: Throwable) {
cb.onError("TDLib 原生库加载失败：${e.message}")
return
}
client = Client.create({ obj -> onUpdate(obj) },
{ e -> log("TDLib update 异常 ${e.javaClass.simpleName}: ${e.message}") },
{ e -> log("TDLib 回调异常 ${e.javaClass.simpleName}: ${e.message}") })
log("TDLib 启动")
registerNetworkCallback()
}

private fun send(query: TdApi.Function<*>, handler: ((Any?) -> Unit)? = null) =
send(query, handler, null)

private fun send(
query: TdApi.Function<*>,
handler: ((Any?) -> Unit)?,
errHandler: ((TdApi.Error) -> Unit)?,
quietError: Boolean = false
) {
val c = client ?: run {
if (errHandler != null) errHandler(TdApi.Error(0, "TDLib 未启动"))
else cb.onError("Telegram 还没启动好，稍后重试")
return
}
c.send(query) { obj ->
if (obj is TdApi.Error) {
if (!quietError) log("${query.javaClass.simpleName} 失败 ${obj.code}: ${obj.message}")
if (errHandler != null) errHandler(obj)
else cb.onError(friendlyError(obj.message, obj.code))
} else {
handler?.invoke(obj)
}
}
}

private fun notifyAuth(state: String, hint: String) {
lastAuthHint = hint
cb.onAuth(state, hint)
}

private fun friendlyError(msg: String?, code: Int): String {
val m = msg ?: ""
return when {
m.contains("Can't lock file") || m.contains("td.binlog") ->
"Telegram 数据正被占用，请完全退出 App 后重开"
m.isBlank() -> "Telegram 请求失败（$code），稍后重试"
m.any { it in '\u4e00'..'\u9fff' } -> m
else -> "Telegram 请求失败（$code），稍后重试"
}
}

fun log(msg: String) {
// 相同日志 10 秒内只记一次，防重试刷屏把有用日志顶掉
val nowMs = System.currentTimeMillis()
if (msg == lastLogMsg && nowMs - lastLogMs < 10000) return
lastLogMsg = msg; lastLogMs = nowMs
try {
val f = File(ctx.filesDir, "net.log")
val line = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA)
.format(java.util.Date()) + " " + msg + "\n"
f.appendText(line)
if (f.length() > 20000) f.writeText(f.readText().takeLast(10000))
} catch (_: Throwable) {}
}

fun netLogText(): String = try {
File(ctx.filesDir, "net.log").takeIf { it.exists() }
?.readText()?.takeLast(1000) ?: "暂无连接日志"
} catch (_: Throwable) { "暂无连接日志" }

// ---- 网络类型：不告诉 TDLib，它可能一直等网络（VPN 开关时尤其）----
fun networkDesc(): String {
return try {
val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
val net = cm.activeNetwork ?: return "无网络"
val caps = cm.getNetworkCapabilities(net) ?: return "未知"
val parts = mutableListOf<String>()
if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) parts.add("VPN")
if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) parts.add("WiFi")
if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) parts.add("移动数据")
if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) parts.add("有线")
if (parts.isEmpty()) "其他网络" else parts.joinToString("+")
} catch (_: Throwable) { "未知" }
}

fun pushNetworkType() {
if (client == null) return
val type: TdApi.NetworkType = try {
val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
val net = cm.activeNetwork
val caps = net?.let { cm.getNetworkCapabilities(it) }
when {
net == null || caps == null -> TdApi.NetworkTypeNone()
caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> TdApi.NetworkTypeWiFi()
caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> TdApi.NetworkTypeMobile()
else -> TdApi.NetworkTypeOther()
}
} catch (_: Throwable) { TdApi.NetworkTypeOther() }
val key = type.javaClass.simpleName + "|" + networkDesc()
if (key == lastNetworkKey) return
log("网络类型 ${networkDesc()} -> ${type.javaClass.simpleName}")
send(TdApi.SetNetworkType(type), { lastNetworkKey = key },
{ if (lastNetworkKey == key) lastNetworkKey = "" }, quietError = true)
}

@Volatile private var networkCbRegistered = false
private fun registerNetworkCallback() {
if (networkCbRegistered) return
networkCbRegistered = true
try {
val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
override fun onAvailable(network: Network) { pushNetworkType() }
override fun onLost(network: Network) { pushNetworkType() }
override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
pushNetworkType()
}
})
} catch (e: Throwable) { networkCbRegistered = false; log("网络监听注册失败 ${e.message}") }
}

private fun renameEntry(chatId: Long, title: String) {
fun map(list: List<ContactEntry>) = list.map {
if (it.chatId != chatId || title.isBlank()) it else ContactEntry(
it.chatId, title, it.photoFileId, it.photoPath, it.username,
it.unreadCount, it.lastMsgText, it.lastMsgDate).also { n ->
n.muted = it.muted; n.muteUseDefault = it.muteUseDefault; n.muteFor = it.muteFor
n.scopeKind = it.scopeKind; n.lastOutgoing = it.lastOutgoing; n.lastMsgId = it.lastMsgId
n.archived = it.archived; n.canPost = it.canPost; n.supergroupId = it.supergroupId
n.pinned = it.pinned; n.joined = it.joined; n.isBot = it.isBot; n.isMine = it.isMine
}
}
cachedGroups = map(cachedGroups); cachedChannels = map(cachedChannels)
cachedBots = map(cachedBots); cachedPrivates = map(cachedPrivates)
}

private fun onUpdate(obj: Any?) {
when (obj) {
is TdApi.UpdateAuthorizationState -> onAuthState(obj.authorizationState)
is TdApi.UpdateConnectionState -> {
connState = when (obj.state) {
is TdApi.ConnectionStateReady -> "已连接"
is TdApi.ConnectionStateConnecting -> "连接中…"
is TdApi.ConnectionStateConnectingToProxy -> "连接代理中…"
is TdApi.ConnectionStateWaitingForNetwork -> "等网络…"
else -> "连接更新中…"
}
log("连接状态 $connState（手机网络 ${networkDesc()}）")
cb.onConnection(connState)
if (obj.state is TdApi.ConnectionStateReady && authState == "READY") {
scheduleReload()
}
}
is TdApi.UpdateChatFolders -> {
cachedChatFolders = obj.chatFolders?.map {
ChatFolderEntry(it.id, it.name?.text?.text ?: "未命名文件夹")
} ?: emptyList()
log("聊天文件夹 ${cachedChatFolders.size} 个")
cb.onChatFolders(cachedChatFolders)
}
is TdApi.UpdateNewMessage -> {
val m = obj.message
val chatId = m.chatId
if ((chatId == CHANNEL_ID || chatId == DISCUSSION_ID) && authState == "READY") {
scheduleReload()
}
if (authState == "READY") onIncomingMessage(m)
}
is TdApi.UpdateChatPosition -> {
entryOf(obj.chatId)?.let {
val pos = obj.position
if (pos?.list is TdApi.ChatListMain) {
it.pinned = pos.isPinned && pos.order != 0L
if (pos.order != 0L) it.archived = false
}
if (pos?.list is TdApi.ChatListArchive && pos.order != 0L) it.archived = true
cb.onChatUpdated(obj.chatId)
}
}
is TdApi.UpdateChatLastMessage -> {
val e = entryOf(obj.chatId)
if (e != null && obj.lastMessage != null) {
e.lastMsgText = messagePreview(obj.lastMessage.content)
e.lastMsgDate = obj.lastMessage.date
e.lastOutgoing = obj.lastMessage.isOutgoing
e.lastMsgId = obj.lastMessage.id
if (obj.chatId == openHistoryChatId && !obj.lastMessage.isOutgoing) {
markRead(obj.chatId, listOf(obj.lastMessage.id))
} else if ((locallyReadUpTo[obj.chatId] ?: 0L) >= obj.lastMessage.id) {
e.unreadCount = 0
}
cb.onChatUpdated(obj.chatId)
}
}
is TdApi.UpdateChatNotificationSettings -> {
entryOf(obj.chatId)?.let {
it.muteUseDefault = obj.notificationSettings?.useDefaultMuteFor ?: true
it.muteFor = obj.notificationSettings?.muteFor ?: 0
it.muted = computeMuted(it)
cb.onChatUpdated(obj.chatId)
}
}
is TdApi.UpdateScopeNotificationSettings -> {
val muteFor = obj.notificationSettings?.muteFor ?: 0
when (obj.scope) {
is TdApi.NotificationSettingsScopePrivateChats -> scopeMutePrivate = muteFor
is TdApi.NotificationSettingsScopeGroupChats -> scopeMuteGroup = muteFor
is TdApi.NotificationSettingsScopeChannelChats -> scopeMuteChannel = muteFor
}
refreshMuted()
cb.onChatUpdated(0)
}
is TdApi.UpdateSupergroup -> {
val sg = obj.supergroup
if (sg != null) {
for (e in cachedChannels + cachedGroups) if (e.supergroupId == sg.id) {
if (sg.isChannel) e.canPost = statusCanPost(sg.status)
e.isMine = sg.status is TdApi.ChatMemberStatusCreator
cb.onChatUpdated(e.chatId)
}
}
}
is TdApi.UpdateChatReadInbox -> {
entryOf(obj.chatId)?.let {
val local = locallyReadUpTo[obj.chatId] ?: 0L
if (obj.lastReadInboxMessageId > it.lastReadInboxMsgId)
it.lastReadInboxMsgId = obj.lastReadInboxMessageId
if (obj.lastReadInboxMessageId >= local) {
it.unreadCount = obj.unreadCount
if (obj.unreadCount == 0 && obj.lastReadInboxMessageId > local)
locallyReadUpTo[obj.chatId] = obj.lastReadInboxMessageId
} else if (local >= it.lastMsgId && it.lastMsgId > 0) {
// 迟到的旧状态：本地已经读到最新，未读保持清零
it.unreadCount = 0
}
cb.onChatUpdated(obj.chatId)
}
}
is TdApi.UpdateNewChat -> {
if (authState == "READY" && entryOf(obj.chat.id) == null) reloadContactsThrottled()
}
is TdApi.UpdateMessageSendSucceeded -> {
val m = obj.message
// 评论（留言串消息）不把讨论群塞进聊天页会话列表
if (!isThreadTopic(m)) markInChatList(m.chatId)
if (isOpenThreadMsg(m)) {
synchronized(threadMsgs) {
val idx = threadMsgs.indexOfFirst { it.id == obj.oldMessageId }
val fresh = toChatMsg(m)
if (idx >= 0) {
fresh.senderName = threadMsgs[idx].senderName
threadMsgs[idx] = fresh
} else if (threadMsgs.none { it.id == m.id }) threadMsgs.add(fresh)
}
publishComments(true)
}
if (m.chatId == openHistoryChatId) {
synchronized(historyMsgs) {
val idx = historyMsgs.indexOfFirst { it.id == obj.oldMessageId }
val fresh = toChatMsg(m)
if (idx >= 0) {
fresh.senderName = historyMsgs[idx].senderName
historyMsgs[idx] = fresh
} else if (historyMsgs.none { it.id == m.id }) historyMsgs.add(fresh)
}
if (historyLoadingChatId != m.chatId)
cb.onChatHistory(m.chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
}
cb.onChatUpdated(m.chatId)
}
is TdApi.UpdateMessageSendFailed -> {
val m = obj.message
log("消息发送失败 chat=${m.chatId} ${obj.error?.code} ${obj.error?.message}")
if (isOpenThreadMsg(m)) {
synchronized(threadMsgs) {
for (h in threadMsgs) if (h.id == obj.oldMessageId || h.id == m.id) {
h.sending = false; h.sendFailed = true
}
}
publishComments(true)
}
if (m.chatId == openHistoryChatId) {
synchronized(historyMsgs) {
for (h in historyMsgs) if (h.id == obj.oldMessageId || h.id == m.id) {
h.sending = false; h.sendFailed = true
}
}
if (historyLoadingChatId != m.chatId)
cb.onChatHistory(m.chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
}
cb.onError("消息发送失败，检查连接后重试")
}
is TdApi.UpdateMessageContent -> {
if (authState == "READY" &&
(obj.chatId == CHANNEL_ID || obj.chatId == DISCUSSION_ID)) scheduleReload()
if (obj.chatId == openHistoryChatId) {
synchronized(historyMsgs) {
val idx = historyMsgs.indexOfFirst { it.id == obj.messageId }
if (idx >= 0) {
val oldMsg = historyMsgs[idx]
val fresh = ChatMsg(oldMsg.id, "", oldMsg.date, oldMsg.outgoing, oldMsg.senderName)
fresh.senderId = oldMsg.senderId; fresh.senderIsChat = oldMsg.senderIsChat
fresh.senderPhotoFileId = oldMsg.senderPhotoFileId
fresh.senderPhotoPath = oldMsg.senderPhotoPath
fresh.replyCount = oldMsg.replyCount
fresh.isChannelPost = oldMsg.isChannelPost
fresh.chatId = oldMsg.chatId
fresh.buttons = oldMsg.buttons
fillContent(fresh, obj.newContent)
historyMsgs[idx] = fresh
}
}
if (historyLoadingChatId != obj.chatId)
cb.onChatHistory(obj.chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
}
if (openThreadMsgId != 0L && obj.chatId == threadChatId) {
var hit = false
synchronized(threadMsgs) {
val idx = threadMsgs.indexOfFirst { it.id == obj.messageId }
if (idx >= 0) {
val oldMsg = threadMsgs[idx]
val fresh = ChatMsg(oldMsg.id, "", oldMsg.date, oldMsg.outgoing, oldMsg.senderName)
fresh.senderId = oldMsg.senderId; fresh.senderIsChat = oldMsg.senderIsChat
fresh.senderPhotoFileId = oldMsg.senderPhotoFileId
fresh.senderPhotoPath = oldMsg.senderPhotoPath
fresh.chatId = oldMsg.chatId
fresh.buttons = oldMsg.buttons
fillContent(fresh, obj.newContent)
threadMsgs[idx] = fresh
hit = true
}
}
if (hit) publishComments(true)
}
}
is TdApi.UpdateMessageInteractionInfo -> {
// 评论数变化实时刷到气泡「评论 N」
val count = obj.interactionInfo?.replyInfo?.replyCount ?: -1
var changed = false
synchronized(historyMsgs) {
for (h in historyMsgs) if (h.id == obj.messageId &&
obj.chatId == openHistoryChatId && h.replyCount != count) {
h.replyCount = count; changed = true
}
}
if (changed && historyLoadingChatId != obj.chatId)
cb.onChatHistory(obj.chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
}
is TdApi.UpdateMessageEdited -> {
if (authState == "READY" &&
(obj.chatId == CHANNEL_ID || obj.chatId == DISCUSSION_ID)) scheduleReload()
// 机器人分页翻页是编辑原消息：按钮（上一页/下一页）跟着换，
// 不刷的话点的一直是旧页码的回调数据
val newButtons = buttonsOf(obj.replyMarkup)
var btnChanged = false
synchronized(historyMsgs) {
for (h in historyMsgs) if (h.id == obj.messageId &&
obj.chatId == openHistoryChatId && h.buttons != newButtons) {
h.buttons = newButtons; btnChanged = true
}
}
if (btnChanged && historyLoadingChatId != obj.chatId)
cb.onChatHistory(obj.chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
var threadBtnChanged = false
synchronized(threadMsgs) {
for (h in threadMsgs) if (h.id == obj.messageId &&
obj.chatId == threadChatId && h.buttons != newButtons) {
h.buttons = newButtons; threadBtnChanged = true
}
}
if (threadBtnChanged) publishComments(true)
}
is TdApi.UpdateChatTitle -> {
renameEntry(obj.chatId, obj.title ?: ""); cb.onChatUpdated(obj.chatId)
}
is TdApi.UpdateChatPhoto -> {
entryOf(obj.chatId)?.let {
it.photoPath = obj.photo?.small?.local?.path ?: ""
cb.onChatUpdated(obj.chatId)
}
}
is TdApi.UpdateDeleteMessages -> {
if (authState == "READY" &&
(obj.chatId == CHANNEL_ID || obj.chatId == DISCUSSION_ID)) scheduleReload()
val delIds = obj.messageIds?.toSet() ?: emptySet()
deletedMsgIds.addAll(delIds)
if (deletedMsgIds.size > 2000) deletedMsgIds.clear()
if (delIds.isNotEmpty() && obj.chatId == openHistoryChatId) {
synchronized(historyMsgs) { historyMsgs.removeAll { it.id in delIds } }
if (historyLoadingChatId != obj.chatId)
cb.onChatHistory(obj.chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
}
if (delIds.isNotEmpty() && openThreadMsgId != 0L && obj.chatId == threadChatId) {
var hit = false
synchronized(threadMsgs) { hit = threadMsgs.removeAll { it.id in delIds } }
if (hit) publishComments(true)
}
}
is TdApi.UpdateFile -> {
val f = obj.file
synchronized(historyMsgs) {
for (h in historyMsgs) {
if (h.fileId == f.id) {
h.downloaded = f.local?.downloadedSize ?: h.downloaded
if (f.local?.isDownloadingCompleted == true && !f.local.path.isNullOrEmpty()) {
h.localPath = f.local.path; h.downloading = false
} else if (f.local?.isDownloadingActive != true) h.downloading = false
}
if (h.thumbFileId == f.id &&
f.local?.isDownloadingCompleted == true && !f.local.path.isNullOrEmpty()) {
h.thumbPath = f.local.path
}
if (h.senderPhotoFileId == f.id &&
f.local?.isDownloadingCompleted == true && !f.local.path.isNullOrEmpty()) {
h.senderPhotoPath = f.local.path
}
}
}
synchronized(threadMsgs) {
for (h in threadMsgs) {
if (h.fileId == f.id) {
h.downloaded = f.local?.downloadedSize ?: h.downloaded
if (f.local?.isDownloadingCompleted == true && !f.local.path.isNullOrEmpty()) {
h.localPath = f.local.path; h.downloading = false
} else if (f.local?.isDownloadingActive != true) h.downloading = false
}
if (h.thumbFileId == f.id &&
f.local?.isDownloadingCompleted == true && !f.local.path.isNullOrEmpty()) {
h.thumbPath = f.local.path
}
if (h.senderPhotoFileId == f.id &&
f.local?.isDownloadingCompleted == true && !f.local.path.isNullOrEmpty()) {
h.senderPhotoPath = f.local.path
}
}
}
if (mePhotoFileId == f.id && f.local?.isDownloadingCompleted == true &&
!f.local.path.isNullOrEmpty()) mePhotoPath = f.local.path
cb.onFile(
f.id, f.local?.path?: "", f.local?.downloadedSize?: 0,
if (f.size > 0) f.size else f.expectedSize,
f.local?.isDownloadingCompleted == true
)
}
}
}

private fun scheduleReload() {
if (reloadPending) return
reloadPending = true
Thread {
while (true) {
Thread.sleep(3000)
if (authState != "READY") { reloadPending = false; break }
if (syncInProgress) continue
val wait = 30000 - (System.currentTimeMillis() - lastAutoReloadMs)
if (lastAutoReloadMs != 0L && wait > 0) { Thread.sleep(wait); continue }
lastAutoReloadMs = System.currentTimeMillis()
reloadPending = false
loadFolders()
break
}
}.start()
}

// 登出/关闭清全部缓存与加载标志，换账号不残留旧数据、标志不卡死
private fun resetState() {
cachedGroups = emptyList(); cachedChannels = emptyList()
cachedBots = emptyList(); cachedPrivates = emptyList()
cachedChatFolders = emptyList(); foldersById.clear()
synchronized(historyMsgs) { historyMsgs.clear() }
synchronized(threadMsgs) { threadMsgs.clear() }
locallyReadUpTo.clear()
synchronized(senderNames) { senderNames.clear() }
synchronized(senderPhotos) { senderPhotos.clear() }
synchronized(senderFetchPending) { senderFetchPending.clear() }
meUserId = 0; meName = ""; meDisplayName = ""; meUsername = ""; mePhone = ""
mePhotoFileId = 0; mePhotoPath = ""
contactsLoading = false; contactsLoadedOnce = false; lastContactsMs = 0
contactsPending = false
syncInProgress = false; reloadPending = false; lastFoldersSig = ""
openHistoryChatId = 0; historyLoadingChatId = 0; historyGen++
openThreadChatId = 0; openThreadMsgId = 0; threadChatId = 0; threadId = 0
threadGen++; threadInfoOk = false; threadExpectedCount = -1
lastNetworkKey = ""
}

private fun onAuthState(state: TdApi.AuthorizationState) {
log("登录状态 ${state.javaClass.simpleName}")
when (state) {
is TdApi.AuthorizationStateWaitTdlibParameters -> {
val dir = File(ctx.filesDir, "tdlib").apply { mkdirs()}
send(
TdApi.SetTdlibParameters(
false, dir.absolutePath, dir.absolutePath, ByteArray(0),
true, true, true, false,
API_ID, Secrets.apiHash(), "zh",
Build.MODEL?: "Android", Build.VERSION.RELEASE?: "",
BuildConfig.VERSION_NAME
)
)
pushNetworkType()
applySavedProxy()
}
is TdApi.AuthorizationStateWaitPhoneNumber -> {
authState = "WAIT_PHONE"; applySavedProxy(); notifyAuth(authState, "")
}
is TdApi.AuthorizationStateWaitCode -> {
authState = "WAIT_CODE"
val info = state.codeInfo
val where = when (info?.type) {
is TdApi.AuthenticationCodeTypeTelegramMessage -> "验证码已发到你其他已登录的 Telegram 设备"
is TdApi.AuthenticationCodeTypeSms -> "验证码已发短信"
is TdApi.AuthenticationCodeTypeCall -> "验证码将通过电话告知"
else -> "请输入验证码"
}
notifyAuth(authState, where)
}
is TdApi.AuthorizationStateWaitPassword -> {
authState = "WAIT_PASSWORD"
notifyAuth(authState, state.passwordHint?: "")
}
is TdApi.AuthorizationStateWaitRegistration -> {
authState = "WAIT_REGISTRATION"; notifyAuth(authState, "")
}
is TdApi.AuthorizationStateWaitEmailAddress,
is TdApi.AuthorizationStateWaitEmailCode,
is TdApi.AuthorizationStateWaitOtherDeviceConfirmation,
is TdApi.AuthorizationStateWaitPremiumPurchase -> {
authState = "WAIT_OTHER"
notifyAuth(authState, "这个账号需要额外验证，先在官方 Telegram 里登录一次再回来")
}
is TdApi.AuthorizationStateReady -> {
authState = "READY"
pushNetworkType()
applySavedProxy()
send(TdApi.GetMe(), { obj ->
val u = obj as? TdApi.User
if (u!= null) {
meUserId = u.id
mePhotoFileId = u.profilePhoto?.small?.id ?: 0
mePhotoPath = localPathOf(u.profilePhoto?.small)
if (mePhotoFileId != 0 && mePhotoPath.isEmpty()) download(mePhotoFileId, 8)
meDisplayName = listOf(u.firstName, u.lastName)
.filter {!it.isNullOrBlank()}.joinToString(" ")
meUsername = u.usernames?.activeUsernames?.firstOrNull() ?: ""
mePhone = u.phoneNumber ?: ""
meName = meDisplayName +
if (meUsername.isNotEmpty()) " @$meUsername" else ""
}
notifyAuth("READY", meName)
}, { e ->
log("GetMe 失败 ${e.code} ${e.message}")
notifyAuth("READY", meName)
}, quietError = true)
loadScopeMute()
send(TdApi.SetOption("ignore_inline_thumbnails", TdApi.OptionValueBoolean(true)), {}, {}, quietError = true)
send(TdApi.SetOption("disable_animated_emoji", TdApi.OptionValueBoolean(true)), {}, {}, quietError = true)
loadFolders()
}
is TdApi.AuthorizationStateLoggingOut -> {
authState = "LOGGING_OUT"; notifyAuth(authState, "")
}
is TdApi.AuthorizationStateClosing -> {
authState = "CLOSING"; notifyAuth(authState, "")
}
is TdApi.AuthorizationStateClosed -> {
authState = "CLOSED"; client = null; resetState(); notifyAuth(authState, "")
}
else -> {
authState = "WAIT_OTHER"; notifyAuth(authState, state.javaClass.simpleName)
}
}
}

// ---- 登录 ----
fun setPhone(phone: String) {
send(TdApi.SetAuthenticationPhoneNumber(phone, null))
}

fun checkCode(code: String) = send(TdApi.CheckAuthenticationCode(code))
fun checkPassword(pw: String) = send(TdApi.CheckAuthenticationPassword(pw))
fun register(first: String, last: String) =
send(TdApi.RegisterUser(first, last, false))

fun resendCode() = send(TdApi.ResendAuthenticationCode(null))
fun logOut() = send(TdApi.LogOut())

// ---- 代理（SOCKS5，存在手机本地）----
fun proxyDesc(): String {
val p = ctx.getSharedPreferences("proxy", Context.MODE_PRIVATE)
if (!p.getBoolean("enabled", false)) return "未启用（直连/VPN）"
return "已启用 ${p.getString("host", "")}:${p.getInt("port", 0)}"
}

@Volatile private var proxyApplying = false
fun applySavedProxy() {
if (proxyApplying) return
val p = ctx.getSharedPreferences("proxy", Context.MODE_PRIVATE)
if (!p.getBoolean("enabled", false)) return
val host = p.getString("host", "") ?: ""
val port = p.getInt("port", 0)
if (host.isBlank() || port <= 0) return
proxyApplying = true
val user = p.getString("user", "") ?: ""
val pass = p.getString("pass", "") ?: ""
val proxy = TdApi.Proxy(host, port, TdApi.ProxyTypeSocks5(user, pass))
// 先查已有代理，避免每次启动重复添加；已有同地址就直接启用
send(TdApi.GetProxies(), { obj ->
val list = (obj as? TdApi.AddedProxies)?.proxies?.toList() ?: emptyList()
val exist = list.firstOrNull {
val t = it.proxy?.type as? TdApi.ProxyTypeSocks5
it.proxy?.server == host && it.proxy?.port == port &&
t != null && (t.username ?: "") == user && (t.password ?: "") == pass
}
if (exist != null) {
send(TdApi.EnableProxy(exist.id), {
proxyApplying = false
log("代理已启用 $host:$port")
cb.onConnection(connState)
}, { e -> proxyApplying = false; cb.onError("代理启用失败，检查代理软件开没开") })
} else {
send(TdApi.AddProxy(proxy, true, "xiaolu"), {
proxyApplying = false
log("代理已添加并启用 $host:$port")
}, { e -> proxyApplying = false; cb.onError("代理添加失败，检查地址和端口") })
}
}, {
send(TdApi.AddProxy(proxy, true, "xiaolu"), {
proxyApplying = false
log("代理已添加并启用 $host:$port")
}, { e -> proxyApplying = false; cb.onError("代理添加失败，检查地址和端口") })
})
}

fun testProxy() {
val p = ctx.getSharedPreferences("proxy", Context.MODE_PRIVATE)
val host = p.getString("host", "") ?: ""
val port = p.getInt("port", 0)
if (host.isBlank() || port <= 0) { cb.onError("先填代理地址和端口再测试"); return }
val user = p.getString("user", "") ?: ""
val pass = p.getString("pass", "") ?: ""
cb.onSync("正在测试代理 $host:$port …")
send(
TdApi.PingProxy(TdApi.Proxy(host, port, TdApi.ProxyTypeSocks5(user, pass))),
{ obj ->
val sec = (obj as? TdApi.Seconds)?.seconds ?: -1.0
log("代理测速 $host:$port ${sec}s")
cb.onSync("代理通，延迟 ${String.format("%.2f", sec)} 秒")
},
{ e ->
log("代理测速失败 $host:$port ${e.message}")
cb.onSync("代理不通。检查代理软件开没开、端口对不对")
}
)
}

fun saveProxy(enabled: Boolean, host: String, port: Int, user: String, pass: String) {
ctx.getSharedPreferences("proxy", Context.MODE_PRIVATE).edit()
.putBoolean("enabled", enabled).putString("host", host)
.putInt("port", port).putString("user", user).putString("pass", pass)
.apply()
if (enabled) { applySavedProxy(); testProxy() }
else {
send(TdApi.DisableProxy(), { log("代理已停用") }, {})
cb.onSync("代理已停用，走直连/VPN")
}
}

// ---- 联系人归档：群组 / 频道 / Bot（TDLib 聊天列表分类）----
@Volatile private var contactsLoading = false
@Volatile private var contactsPending = false
fun loadContacts(force: Boolean = false) {
if (authState != "READY") return
if (contactsLoading) { if (force) contactsPending = true; return }
val now = System.currentTimeMillis()
if (!force && contactsLoadedOnce && now - lastContactsMs < 60000) return
lastContactsMs = now
contactsLoading = true
// 拉全：主列表 + 已归档列表都循环 LoadChats 到 404（全部加载完）。
// 旧版只 LoadChats/GetChats 各 200 个，聊天超过 200 或群在归档里，
// 群组就只剩几个（Guo 群组只显示 6 个就是这么截断的）。
loadAllChats(TdApi.ChatListMain()) {
loadAllChats(TdApi.ChatListArchive()) { fetchChatList() }
}
}

// LoadChats 成功=又加载了一批，继续拉；返回 404=该列表已全部加载完。
// 轮次封顶防死循环（100 轮 x 200 = 20000 个聊天，足够）。
private fun loadAllChats(list: TdApi.ChatList, rounds: Int = 0, done: () -> Unit) {
if (rounds >= 100) { done(); return }
send(TdApi.LoadChats(list, 200), { loadAllChats(list, rounds + 1, done) },
{ done() }, quietError = true)
}

private fun fetchChatList() {
send(TdApi.GetChats(TdApi.ChatListMain(), 5000), { mainObj ->
val mainIds = (mainObj as? TdApi.Chats)?.chatIds?.toList() ?: emptyList()
send(TdApi.GetChats(TdApi.ChatListArchive(), 5000), { archObj ->
val archIds = (archObj as? TdApi.Chats)?.chatIds?.toList() ?: emptyList()
classifyChats(mainIds, archIds)
}, { classifyChats(mainIds, emptyList()) }, quietError = true)
}, { e ->
contactsLoading = false
contactsLoadedOnce = true
if (contactsPending) { contactsPending = false; loadContacts(force = true) }
log("联系人列表失败 ${e.code} ${e.message}")
}, quietError = true)
}

private fun classifyChats(mainIds: List<Long>, archIds: List<Long>) {
val archivedIds = archIds.toSet()
val ids = (mainIds + archIds).distinct()
val groups = mutableListOf<ContactEntry>()
val channels = mutableListOf<ContactEntry>()
val bots = mutableListOf<ContactEntry>()
val privates = mutableListOf<ContactEntry>()
if (ids.isEmpty()) {
contactsLoading = false
contactsLoadedOnce = true
if (contactsPending) { contactsPending = false; loadContacts(force = true) }
cachedGroups = groups; cachedChannels = channels; cachedBots = bots
cachedPrivates = privates
cb.onContacts(groups, channels, bots, privates)
return
}
val remaining = java.util.concurrent.atomic.AtomicInteger(ids.size)
fun done() {
if (remaining.decrementAndGet() == 0) {
contactsLoading = false
contactsLoadedOnce = true
log("联系人归档：私聊 ${privates.size} 群组 ${groups.size} 频道 ${channels.size} Bot ${bots.size}（聊天总数 ${ids.size}，其中归档 ${archIds.size}）；自建 Bot ${bots.count { it.isMine }} 频道 ${channels.count { it.isMine }} 群组 ${groups.count { it.isMine }}")
val byDate = compareByDescending<ContactEntry> { it.lastMsgDate }
cachedGroups = groups.sortedWith(byDate); cachedChannels = channels.sortedWith(byDate)
cachedBots = bots.sortedWith(byDate); cachedPrivates = privates.sortedWith(byDate)
seedChatList(allEntries())
cb.onContacts(cachedGroups, cachedChannels, cachedBots, cachedPrivates)
if (contactsPending) { contactsPending = false; loadContacts(force = true) }
}
}
for (id in ids) {
send(TdApi.GetChat(id), { chatObj ->
val chat = chatObj as? TdApi.Chat
if (chat == null) { done(); return@send }
val photoId = chat.photo?.small?.id ?: 0
val photoPath = chat.photo?.small?.local?.path ?: ""
fun entry(username: String = "", scopeKind: String = "private"): ContactEntry {
val e = ContactEntry(
chat.id, chat.title ?: "", photoId, photoPath, username,
chat.unreadCount,
chat.lastMessage?.let { messagePreview(it.content) } ?: "",
chat.lastMessage?.date ?: 0
)
e.muteUseDefault = chat.notificationSettings?.useDefaultMuteFor ?: true
e.muteFor = chat.notificationSettings?.muteFor ?: 0
e.scopeKind = scopeKind
e.archived = chat.id in archivedIds
e.pinned = chat.positions?.any {
it.list is TdApi.ChatListMain && it.isPinned && it.order != 0L
} ?: false
e.lastOutgoing = chat.lastMessage?.isOutgoing ?: false
e.lastMsgId = chat.lastMessage?.id ?: 0
e.lastReadInboxMsgId = maxOf(chat.lastReadInboxMessageId,
locallyReadUpTo[chat.id] ?: 0L)
if (e.lastMsgId > 0 &&
(locallyReadUpTo[chat.id] ?: 0L) >= e.lastMsgId) e.unreadCount = 0
if (chat.id == openHistoryChatId) e.unreadCount = 0
e.muted = computeMuted(e)
return e
}
when (val type = chat.type) {
is TdApi.ChatTypeSupergroup -> {
val e = entry(scopeKind = if (type.isChannel) "channel" else "group")
e.supergroupId = type.supergroupId
if (type.isChannel) e.canPost = false
// 查成员状态：频道发言权 + 是不是我创建的（联系人页下面自建段）
send(TdApi.GetSupergroup(type.supergroupId), { sgObj ->
val sg = sgObj as? TdApi.Supergroup
if (type.isChannel) e.canPost = statusCanPost(sg?.status)
e.isMine = sg?.status is TdApi.ChatMemberStatusCreator
if (type.isChannel) channels.add(e) else groups.add(e)
done()
}, {
if (type.isChannel) channels.add(e) else groups.add(e)
done()
}, quietError = true)
}
is TdApi.ChatTypeBasicGroup -> {
val e = entry(scopeKind = "group")
send(TdApi.GetBasicGroup(type.basicGroupId), { bgObj ->
e.isMine = (bgObj as? TdApi.BasicGroup)?.status is
TdApi.ChatMemberStatusCreator
groups.add(e); done()
}, { groups.add(e); done() }, quietError = true)
}
is TdApi.ChatTypePrivate -> {
send(TdApi.GetUser(type.userId), { userObj ->
val user = userObj as? TdApi.User
val username = user?.usernames?.activeUsernames?.firstOrNull() ?: ""
val botType = user?.type as? TdApi.UserTypeBot
if (botType != null) bots.add(entry(username).also {
it.isBot = true
// canBeEdited=这个 Bot 我能改设置，就是我自己建的
it.isMine = botType.canBeEdited
})
else privates.add(entry(username))
done()
}, { privates.add(entry()); done() }, quietError = true)
}
else -> done()
}
}, { done() }, quietError = true)
}
}


// ---- 全局搜索：未添加（公开账号里还没加入的）/ 已添加（已在列表里）/ 聊天记录 ----
@Volatile private var searchGen = 0

private fun buildSearchEntry(chat: TdApi.Chat, joined: Boolean, done: (ContactEntry) -> Unit) {
val photoId = chat.photo?.small?.id ?: 0
val photoPath = chat.photo?.small?.local?.path ?: ""
fun make(username: String, scopeKind: String, isBot: Boolean = false): ContactEntry {
val e = ContactEntry(
chat.id, chat.title ?: "", photoId, photoPath, username,
chat.unreadCount,
chat.lastMessage?.let { messagePreview(it.content) } ?: "",
chat.lastMessage?.date ?: 0)
e.scopeKind = scopeKind
e.joined = joined
e.isBot = isBot
e.muteUseDefault = chat.notificationSettings?.useDefaultMuteFor ?: true
e.muteFor = chat.notificationSettings?.muteFor ?: 0
e.muted = computeMuted(e)
e.lastMsgId = chat.lastMessage?.id ?: 0
e.lastReadInboxMsgId = chat.lastReadInboxMessageId
return e
}
when (val type = chat.type) {
is TdApi.ChatTypeSupergroup -> {
val kind = if (type.isChannel) "channel" else "group"
send(TdApi.GetSupergroup(type.supergroupId), { obj ->
val sg = obj as? TdApi.Supergroup
val e = make(sg?.usernames?.activeUsernames?.firstOrNull() ?: "", kind)
e.supergroupId = type.supergroupId
if (kind == "channel") e.canPost = statusCanPost(sg?.status)
done(e)
}, { done(make("", kind).also { if (kind == "channel") it.canPost = false }) }, quietError = true)
}
is TdApi.ChatTypeBasicGroup -> done(make("", "group"))
is TdApi.ChatTypePrivate -> {
send(TdApi.GetUser(type.userId), { obj ->
val user = obj as? TdApi.User
done(make(user?.usernames?.activeUsernames?.firstOrNull() ?: "",
"private", user?.type is TdApi.UserTypeBot))
}, { done(make("", "private")) }, quietError = true)
}
else -> done(make("", "private"))
}
}

private fun entriesForIds(ids: List<Long>, joinedIds: Set<Long>,
done: (List<ContactEntry>) -> Unit) {
if (ids.isEmpty()) { done(emptyList()); return }
val out = mutableListOf<ContactEntry>()
val remaining = java.util.concurrent.atomic.AtomicInteger(ids.size)
fun finishOne(e: ContactEntry?) {
val snapshot = synchronized(out) { if (e != null) out.add(e); out.toList() }
if (remaining.decrementAndGet() == 0) {
val order = ids.withIndex().associate { it.value to it.index }
done(snapshot.sortedBy { order[it.chatId] ?: Int.MAX_VALUE })
}
}
for (id in ids) {
// 已添加的优先用列表里现成的（未读/置顶/静音都是现成的）
val existing = entryOf(id)
if (existing != null && id in joinedIds) { finishOne(existing); continue }
send(TdApi.GetChat(id), { obj ->
val chat = obj as? TdApi.Chat
if (chat == null) finishOne(null)
else buildSearchEntry(chat, id in joinedIds) { finishOne(it) }
}, { finishOne(null) }, quietError = true)
}
}

fun searchGlobal(query: String) {
val q = query.trim()
val gen = ++searchGen
if (q.isEmpty()) {
cb.onSearchResults(q, emptyList(), emptyList(), emptyList(), null); return
}
if (authState != "READY") {
cb.onSearchResults(q, emptyList(), emptyList(), emptyList(), "还没登录 Telegram"); return
}
val joinedIds = allEntries().map { it.chatId }.toSet()
// 已添加：本地已知聊天搜索 + 列表里名字/@用户名命中的合并去重
val localHitIds = allEntries().filter {
it.name.contains(q, true) || it.username.contains(q, true)
}.map { it.chatId }
var notJoined: List<ContactEntry>? = null
var joined: List<ContactEntry>? = null
var messages: List<SearchMessageHit>? = null
var firstError: String? = null
fun maybePublish() {
if (gen != searchGen) return
val nj = notJoined; val j = joined; val m = messages
if (nj == null || j == null || m == null) return
log("搜索「$q」未添加 ${nj.size} 已添加 ${j.size} 聊天记录 ${m.size}")
cb.onSearchResults(q, nj, j, m, firstError)
}
// 未添加：公开搜索（公开用户/Bot/群组/频道）里还没加入的
send(TdApi.SearchPublicChats(q, null), { obj ->
val ids = (obj as? TdApi.Chats)?.chatIds?.toList() ?: emptyList()
entriesForIds(ids.filter { it !in joinedIds }.take(30), joinedIds) {
notJoined = it; maybePublish()
}
}, { e ->
log("公开搜索失败 ${e.code} ${e.message}")
if (firstError == null) firstError = "未添加账号搜索失败，检查连接"
notJoined = emptyList(); maybePublish()
}, quietError = true)
// 已添加
send(TdApi.SearchChats(q, null, 50), { obj ->
val ids = (obj as? TdApi.Chats)?.chatIds?.toList() ?: emptyList()
val merged = (ids + localHitIds).distinct().take(50)
entriesForIds(merged, joinedIds) { joined = it; maybePublish() }
}, { e ->
log("已添加搜索失败 ${e.code} ${e.message}")
entriesForIds(localHitIds.take(50), joinedIds) { joined = it; maybePublish() }
}, quietError = true)
// 聊天记录：全部聊天里搜消息正文
send(TdApi.SearchMessages(null, q, "", 30,
TdApi.SearchMessagesFilterEmpty(), null, 0, 0), { obj ->
val found = (obj as? TdApi.FoundMessages)?.messages?.toList() ?: emptyList()
if (found.isEmpty()) { messages = emptyList(); maybePublish(); return@send }
val chatIds = found.map { it.chatId }.distinct()
val names = java.util.concurrent.ConcurrentHashMap<Long, Triple<String, Pair<Int, String>, String>>()
val remaining = java.util.concurrent.atomic.AtomicInteger(chatIds.size)
fun buildHits() {
messages = found.map { m ->
val info = names[m.chatId]
SearchMessageHit(m.chatId, info?.first ?: entryOf(m.chatId)?.name ?: "未命名",
m.id, messagePreview(m.content), m.date,
info?.second?.first ?: 0, info?.second?.second ?: "",
info?.third ?: entryOf(m.chatId)?.scopeKind ?: "private")
}
maybePublish()
}
for (cid in chatIds) {
val existing = entryOf(cid)
if (existing != null) {
names[cid] = Triple(existing.name,
existing.photoFileId to existing.photoPath, existing.scopeKind)
if (remaining.decrementAndGet() == 0) buildHits()
continue
}
send(TdApi.GetChat(cid), { chatObj ->
val chat = chatObj as? TdApi.Chat
if (chat != null) {
val kind = when (val t = chat.type) {
is TdApi.ChatTypeSupergroup -> if (t.isChannel) "channel" else "group"
is TdApi.ChatTypeBasicGroup -> "group"
else -> "private"
}
names[cid] = Triple(chat.title ?: "",
(chat.photo?.small?.id ?: 0) to (chat.photo?.small?.local?.path ?: ""), kind)
}
if (remaining.decrementAndGet() == 0) buildHits()
}, { if (remaining.decrementAndGet() == 0) buildHits() }, quietError = true)
}
}, { e ->
log("聊天记录搜索失败 ${e.code} ${e.message}")
if (firstError == null) firstError = "聊天记录搜索失败，检查连接"
messages = emptyList(); maybePublish()
}, quietError = true)
}

// 点未添加的群组/频道：先加入再打开
fun joinChat(chatId: Long, onDone: (Boolean) -> Unit) {
send(TdApi.JoinChat(chatId), { obj ->
when (obj) {
is TdApi.ChatJoinResultSuccess -> {
markInChatList(chatId)
loadContacts(force = true)
onDone(true)
}
is TdApi.ChatJoinResultRequestSent -> {
cb.onError("已提交加入申请，等管理员批准"); onDone(false)
}
is TdApi.ChatJoinResultDeclined -> {
cb.onError("加入申请被拒绝"); onDone(false)
}
is TdApi.ChatJoinResultGuardBotApprovalRequired -> {
cb.onError("需要先通过验证机器人才能加入"); onDone(false)
}
else -> onDone(false)
}
}, { e ->
log("加入失败 chat=$chatId ${e.code} ${e.message}")
onDone(false)
}, quietError = true)
}

fun chatNameOf(chatId: Long): String? = entryOf(chatId)?.name

// @用户名 / t.me/用户名 跳转：查公开账号，没加入的群组/频道
// joined=false，界面弹确认加入，不直接把人拉进去
fun resolveUsername(username: String, onDone: (ContactEntry?) -> Unit) {
val name = username.trim().removePrefix("@")
if (name.isEmpty()) { onDone(null); return }
send(TdApi.SearchPublicChat(name), { obj ->
val chat = obj as? TdApi.Chat
if (chat == null) { onDone(null); return@send }
buildSearchEntry(chat, entryOf(chat.id) != null) { onDone(it) }
}, { e ->
log("查公开账号 @$name 失败 ${e.code} ${e.message}")
onDone(null)
}, quietError = true)
}

// @某人（mentionName 实体带 userId）点开私聊
fun openPrivateChat(userId: Long, onDone: (ContactEntry?) -> Unit) {
send(TdApi.CreatePrivateChat(userId, false), { obj ->
val chat = obj as? TdApi.Chat
if (chat == null) { onDone(null); return@send }
markInChatList(chat.id)
buildSearchEntry(chat, true) { onDone(it) }
}, { e ->
log("打开私聊失败 user=$userId ${e.code} ${e.message}")
onDone(null)
}, quietError = true)
}

// t.me/+xxx 邀请链接：先看是哪个频道/群组，再确认加入
fun checkInviteLink(link: String, onDone: (InviteInfo?) -> Unit) {
send(TdApi.CheckChatInviteLink(link), { obj ->
val info = obj as? TdApi.ChatInviteLinkInfo
if (info == null) { onDone(null); return@send }
val typeLabel = when (info.type) {
is TdApi.InviteLinkChatTypeChannel -> "频道"
is TdApi.InviteLinkChatTypeSupergroup -> "群组"
is TdApi.InviteLinkChatTypeBasicGroup -> "群组"
else -> "群组/频道"
}
onDone(InviteInfo(
info.chatId, info.title ?: "", typeLabel,
info.description ?: "", info.memberCount,
info.createsJoinRequest,
info.chatId != 0L && entryOf(info.chatId) != null))
}, { e ->
log("查邀请链接失败 ${e.code} ${e.message}")
onDone(null)
}, quietError = true)
}

// 加入邀请链接的频道/群组。status: success/request/declined/guard/error
fun joinByInviteLink(link: String, onDone: (Long, String) -> Unit) {
send(TdApi.JoinChatByInviteLink(link), { obj ->
when (obj) {
is TdApi.ChatJoinResultSuccess -> {
markInChatList(obj.chatId)
loadContacts(force = true)
onDone(obj.chatId, "success")
}
is TdApi.ChatJoinResultRequestSent -> onDone(0, "request")
is TdApi.ChatJoinResultDeclined -> onDone(0, "declined")
is TdApi.ChatJoinResultGuardBotApprovalRequired -> onDone(0, "guard")
else -> onDone(0, "error")
}
}, { e ->
log("邀请链接加入失败 ${e.code} ${e.message}")
onDone(0, "error")
}, quietError = true)
}

// 机器人内联键盘回调（分页菜单上一页/下一页）：答案可能带提示文字或跳转链接
fun pressCallbackButton(chatId: Long, msgId: Long, data: ByteArray,
onDone: (String?, Boolean, String?) -> Unit) {
send(TdApi.GetCallbackQueryAnswer(chatId, msgId,
TdApi.CallbackQueryPayloadData(data)), { obj ->
val ans = obj as? TdApi.CallbackQueryAnswer
onDone(ans?.text?.takeIf { it.isNotBlank() },
ans?.showAlert == true,
ans?.url?.takeIf { it.isNotBlank() })
}, { e ->
log("机器人按钮回调失败 chat=$chatId msg=$msgId ${e.code} ${e.message}")
onDone(null, false, null)
}, quietError = true)
}

// t.me/机器人?start=参数：打开后把 /start 参数发过去
fun sendBotStart(botChatId: Long, parameter: String) {
send(TdApi.SendBotStartMessage(botChatId, botChatId, parameter), {
markInChatList(botChatId)
}, { e ->
log("机器人 start 失败 chat=$botChatId ${e.code} ${e.message}")
}, quietError = true)
}

// ---- 新建群组 / 频道 / 聊天文件夹（联系人页加号）----
fun createGroup(title: String) {
val t = title.trim(); if (t.isEmpty()) return
// 超级群组就是现代群组（可加成员/设管理员）；基础群组必须带成员才能建
send(TdApi.CreateNewSupergroupChat(t, false, false, "", null, 0, false), { obj ->
val chat = obj as? TdApi.Chat
log("新建群组「$t」chat=${chat?.id}")
chat?.id?.let { markInChatList(it) }
loadContacts(force = true)
cb.onCreated("群组", chat?.id ?: 0, t)
}, { e ->
log("新建群组失败 ${e.code} ${e.message}")
cb.onError("新建群组失败，检查连接后重试")
}, quietError = true)
}

fun createChannel(title: String, description: String) {
val t = title.trim(); if (t.isEmpty()) return
send(TdApi.CreateNewSupergroupChat(t, false, true,
description.trim(), null, 0, false), { obj ->
val chat = obj as? TdApi.Chat
log("新建频道「$t」chat=${chat?.id}")
chat?.id?.let { markInChatList(it) }
loadContacts(force = true)
cb.onCreated("频道", chat?.id ?: 0, t)
}, { e ->
log("新建频道失败 ${e.code} ${e.message}")
cb.onError("新建频道失败，检查连接后重试")
}, quietError = true)
}

fun createChatFolder(name: String, includePrivate: Boolean,
includeGroups: Boolean, includeChannels: Boolean, includeBots: Boolean) {
val n = name.trim(); if (n.isEmpty()) return
val folder = TdApi.ChatFolder(
TdApi.ChatFolderName(TdApi.FormattedText(n, emptyArray()), false),
null, -1, false,
longArrayOf(), longArrayOf(), longArrayOf(),
false, false, false,
includePrivate, includePrivate, includeBots, includeGroups, includeChannels)
send(TdApi.CreateChatFolder(folder), { obj ->
val info = obj as? TdApi.ChatFolderInfo
log("新建聊天文件夹「$n」id=${info?.id}")
cb.onCreated("聊天文件夹", 0, n)
}, { e ->
log("新建聊天文件夹失败 ${e.code} ${e.message}")
cb.onError("新建聊天文件夹失败，名字别太长，或检查连接")
}, quietError = true)
}

// 点开聊天文件夹：拉这个文件夹里的会话（LoadChats 到 404 拉全，
// 再 GetChats 拿顺序，映射回已分类的条目）
fun loadChatFolderChats(folderId: Int) {
if (authState != "READY") { cb.onChatFolderChats(folderId, emptyList()); return }
val list = TdApi.ChatListFolder(folderId)
loadAllChats(list) {
send(TdApi.GetChats(list, 5000), { obj ->
val ids = (obj as? TdApi.Chats)?.chatIds?.toList() ?: emptyList()
val byId = allEntries().associateBy { it.chatId }
val entries = ids.mapNotNull { byId[it] }
log("聊天文件夹 $folderId：${entries.size} 个会话")
cb.onChatFolderChats(folderId, entries)
}, { cb.onChatFolderChats(folderId, emptyList()) }, quietError = true)
}
}

// ---- 频道 = 文件夹 ----
fun loadFolders() {
if (authState != "READY") {
cb.onSync("还没登录 Telegram（$authState），连接状态：$connState")
return
}
// 已有同步在跑就别再开新一轮（旧版更新事件每2秒触发一轮，gen 刷屏还互相打架）
if (syncInProgress) { scheduleReload(); return }
val nowMs = System.currentTimeMillis()
if (nowMs - lastSyncStartMs < 8000) { scheduleReload(); return }
lastSyncStartMs = nowMs
syncInProgress = true
val gen = ++syncGen
syncState = "正在同步频道…（连接：$connState，网络：${networkDesc()}）"
cb.onSync(syncState)
log("开始同步频道 gen=$gen 连接=$connState 网络=${networkDesc()} 代理=${proxyDesc()}")
// 超时看门狗：20 秒没回来就明说卡在哪，不再无限转
Thread {
Thread.sleep(20000)
if (syncDoneGen < gen && syncGen == gen) {
syncGen++
syncInProgress = false
syncState = "同步超时（已等20秒）：连接状态「$connState」，手机网络 ${networkDesc()}，" +
"代理 ${proxyDesc()}。VPN 要开全局或把本 App 加进分应用代理；" +
"或在设置填 SOCKS5 代理（127.0.0.1 + 代理软件的 SOCKS5 端口）。点刷新重试"
log("同步超时 gen=$gen 连接=$connState")
cb.onSync(syncState)
}
}.start()
loadFoldersAttempt(gen, 1)
}

private fun loadFoldersAttempt(gen: Int, attempt: Int) {
// LoadChats 返回 404 Not Found 是 TDLib 的正常信号：聊天列表已全部加载完，
// 不是失败（Guo v2.0.3 日志就是这个，网络其实已连接）。当成功处理、静默，
// 继续 GetChat 频道拉历史；其它错误也继续，以 GetChatHistory 为准。
getChannelThenHistory(gen, attempt)
}

private fun getChannelThenHistory(gen: Int, attempt: Int) {
send(TdApi.GetChat(CHANNEL_ID), {
fetchHistory(gen, attempt, 0, mutableListOf())
}, { e ->
log("GetChat 频道 ${e.code} ${e.message}（继续拉历史）")
fetchHistory(gen, attempt, 0, mutableListOf())
}, quietError = true)
}

private fun retryOrFail(gen: Int, attempt: Int, why: String) {
if (gen != syncGen) return
if (attempt < 3) {
syncState = "同步第 $attempt 次没成功（$why），自动重试…连接：$connState"
cb.onSync(syncState)
Thread {
Thread.sleep(5000L * attempt)
if (gen == syncGen && authState == "READY") loadFoldersAttempt(gen, attempt + 1)
}.start()
} else {
syncDoneGen = gen
syncInProgress = false
syncState = "同步失败：$why。连接状态「$connState」，手机网络 ${networkDesc()}，" +
"代理 ${proxyDesc()}。检查 VPN 是否覆盖本 App，或设置里填 SOCKS5 代理后点刷新"
log("同步失败 gen=$gen $why")
cb.onSync(syncState)
}
}

private fun fetchHistory(
gen: Int, attempt: Int, fromId: Long, acc: MutableList<TdApi.Message>,
emptyRetries: Int = 0
) {
if (gen != syncGen) return
send(TdApi.GetChatHistory(CHANNEL_ID, fromId, 0, 100, false), { obj ->
if (gen != syncGen) return@send
val msgs = (obj as? TdApi.Messages)?.messages?.toList() ?: emptyList()
val seen = acc.mapTo(mutableSetOf()) { it.id }
val fresh = msgs.filter { seen.add(it.id) }
if (fresh.isEmpty()) {
// TDLib 本地没加载全时首批可能只回最新一条、下一页暂时回空，
// 旧版一批<100 就当拉完并覆盖 foldersById，剧就只剩一部。
// 空页先延迟重试几次等它把历史加载进来，确认真到头才收尾。
if (acc.isEmpty() && attempt < 3 && emptyRetries >= 2) {
retryOrFail(gen, attempt, "频道历史为空，聊天可能还没加载")
} else if (emptyRetries < 3) {
Thread {
Thread.sleep(800)
if (gen == syncGen) fetchHistory(gen, attempt, fromId, acc, emptyRetries + 1)
}.start()
} else {
syncDoneGen = gen
syncInProgress = false
log("频道历史拉到 ${acc.size} 条（空页重试 $emptyRetries 次确认到头）")
finishFolders(acc, true)
}
return@send
}
acc.addAll(fresh)
if (acc.size >= 500) {
syncDoneGen = gen
syncInProgress = false
log("频道历史拉到 ${acc.size} 条（封顶）")
finishFolders(acc, false)
} else {
// 不管这批多少条都继续往前翻，直到空页确认到头；
// 一批只有一条也可能是本地缓存没加载全，不能就此收尾丢剧
fetchHistory(gen, attempt, msgs.last().id, acc, 0)
}
}, { e ->
val hint = if (e.code == 404)
"（频道找不到：登录的账号可能不在私密频道「小鹿网盘」里，要用建频道的那个账号登录）" else ""
retryOrFail(gen, attempt, "拉频道历史失败 ${e.code} ${e.message}$hint")
})
}

private fun finishFolders(msgs: List<TdApi.Message>, complete: Boolean = true) {
val out = mutableListOf<Folder>()
for (m in msgs) {
try {
val text = captionOf(m.content)?: continue
if (text.isBlank() && coverFileIdOf(m.content) == 0) continue
val (title, tags) = parseTitle(text)
val old = foldersById[m.id]
val folder = Folder(m.id, title, tags, text.trim(), coverFileIdOf(m.content))
if (old!= null) {
folder.coverPath = old.coverPath
folder.files = old.files
folder.filesLoaded = old.filesLoaded
folder.lastFilesMs = old.lastFilesMs
}
out.add(folder)
} catch (e: Throwable) {
// 单条解析失败只跳过这一条并记日志，绝不拖死整个同步
// （v2.0.4 就是 parseTitle 正则残缺抛异常被吞，文件夹永远出不来）
log("文件夹解析失败 msg=${m.id} ${e.javaClass.simpleName}: ${e.message}")
}
}
// 防丢剧兜底：这轮拉到的明显比已知少（历史没加载全），
// 把没拉到的已知文件夹并回来，不覆盖丢掉；下轮同步拉全了自然以新为准
if (!complete && foldersById.isNotEmpty() && out.size < foldersById.size) {
val got = out.mapTo(mutableSetOf()) { it.msgId }
val missing = foldersById.values.filter { it.msgId !in got }
if (missing.isNotEmpty()) {
log("同步只拉到 ${out.size} 个、已知 ${foldersById.size} 个，保留未拉到的 ${missing.size} 个防丢")
out.addAll(missing)
}
}
out.sortByDescending { it.msgId }
val sig = out.joinToString(",") { "${it.msgId}:${it.title}:${it.coverFileId}:${it.tags.joinToString("/")}:${it.desc.hashCode()}" }
val unchanged = sig == lastFoldersSig && out.isNotEmpty()
lastFoldersSig = sig
foldersById.clear()
out.forEach { foldersById[it.msgId] = it}
syncState = "同步完成 · ${out.size} 个文件夹 · 连接：$connState"
log(syncState)
cb.onSync(syncState)
if (unchanged) { log("文件夹无变化，跳过界面重建"); return }
cb.onFolders(out)
// 封面下载 + 留言文件数只预拉前 30 个，其余点开再拉（懒加载省内存）
for (f in out.take(30)) {
if (f.coverFileId!= 0 && f.coverPath.isEmpty()) download(f.coverFileId, 1)
loadFiles(f, quiet = true)
}
}

// ---- 留言 = 文件 ----
// 和评论区同一套拉法：先 GetMessageThread 拿到讨论群坐标并 OpenChat，
// 再用讨论群坐标拉留言串历史，频道坐标兜底。旧版直接拿频道坐标拉
// GetMessageThreadHistory，讨论群没打开/串没加载时直接报错，
// 黄果短剧就黑屏弹「留言读取失败」；失败也不重试、空结果还标记
// 已加载，30 秒内点什么都不会重拉。
private val filesLoadGen = mutableMapOf<Long, Int>()

fun loadFiles(folder: Folder, quiet: Boolean = false, force: Boolean = false) {
val now = System.currentTimeMillis()
if (folder.filesLoading && now - folder.lastFilesMs < 60000) return
if (!force && folder.filesLoaded && now - folder.lastFilesMs < 30000) {
if (!quiet) cb.onFiles(folder)
return
}
folder.filesLoading = true
folder.lastFilesMs = now
val gen = synchronized(filesLoadGen) {
val g = (filesLoadGen[folder.msgId] ?: 0) + 1
filesLoadGen[folder.msgId] = g; g
}
send(TdApi.GetMessageThread(CHANNEL_ID, folder.msgId), { obj ->
if (synchronized(filesLoadGen) { filesLoadGen[folder.msgId] } != gen) return@send
val info = obj as? TdApi.MessageThreadInfo
if (info == null) {
fetchThread(folder, gen, CHANNEL_ID, folder.msgId, 0,
mutableListOf(), quiet, 0, 0, false, -1)
return@send
}
val expected = info.replyInfo?.replyCount ?: -1
log("文件夹留言串 folder=${folder.msgId} threadChat=${info.chatId} " +
"threadId=${info.messageThreadId} 留言数=$expected")
send(TdApi.OpenChat(info.chatId), {}, {}, quietError = true)
fetchThread(folder, gen, info.chatId, info.messageThreadId, 0,
mutableListOf(), quiet, 0, 0, true, expected)
}, { e ->
if (synchronized(filesLoadGen) { filesLoadGen[folder.msgId] } != gen) return@send
log("拿文件夹留言串失败 folder=${folder.msgId} ${e.code} ${e.message}，换频道坐标试")
fetchThread(folder, gen, CHANNEL_ID, folder.msgId, 0,
mutableListOf(), quiet, 0, 0, false, -1)
}, quietError = true)
}

private fun fetchThread(
folder: Folder, gen: Int, histChatId: Long, histMsgId: Long, fromId: Long,
acc: MutableList<TdApi.Message>, quiet: Boolean,
emptyRetries: Int, errorRetries: Int, canFallback: Boolean, expected: Int
) {
if (synchronized(filesLoadGen) { filesLoadGen[folder.msgId] } != gen) return
send(TdApi.GetMessageThreadHistory(histChatId, histMsgId, fromId, 0, 100), { obj ->
if (synchronized(filesLoadGen) { filesLoadGen[folder.msgId] } != gen) return@send
val msgs = (obj as? TdApi.Messages)?.messages?.toList() ?: emptyList()
val seen = acc.mapTo(mutableSetOf()) { it.id }
val fresh = msgs.filter { seen.add(it.id) }
if (fresh.isEmpty()) {
// 本地未加载全时可能暂时回空：明明有留言数就多等几轮，
// 没拉到任何一条也先重试确认，绝不一次空就标记已加载把剧丢了
val maxEmpty = when {
acc.isNotEmpty() -> 3
expected > 0 -> 6
expected == 0 -> 0
else -> 3
}
if (emptyRetries < maxEmpty) {
Thread {
Thread.sleep(800)
fetchThread(folder, gen, histChatId, histMsgId, fromId, acc, quiet,
emptyRetries + 1, errorRetries, canFallback, expected)
}.start()
} else if (canFallback && acc.isEmpty() && expected != 0) {
fetchThread(folder, gen, CHANNEL_ID, folder.msgId, 0, acc, quiet,
0, 0, false, expected)
} else finishFiles(folder, acc, histChatId, histMsgId)
return@send
}
acc.addAll(fresh)
if (acc.size >= 1000 || msgs.last().id == fromId)
finishFiles(folder, acc, histChatId, histMsgId)
else fetchThread(folder, gen, histChatId, histMsgId, msgs.last().id, acc,
quiet, 0, 0, canFallback, expected)
}, { e ->
if (synchronized(filesLoadGen) { filesLoadGen[folder.msgId] } != gen) return@send
log("拉留言失败 folder=${folder.msgId} histChat=$histChatId " +
"${e.code} ${e.message} 已拉=${acc.size} 期望=$expected")
when {
// 已经拉到一部分：按已拉到的完成，不报错、不黑屏
acc.isNotEmpty() -> finishFiles(folder, acc, histChatId, histMsgId)
errorRetries < 3 -> Thread {
Thread.sleep(800L * (errorRetries + 1))
fetchThread(folder, gen, histChatId, histMsgId, fromId, acc, quiet,
emptyRetries, errorRetries + 1, canFallback, expected)
}.start()
canFallback -> fetchThread(folder, gen, CHANNEL_ID, folder.msgId, 0,
acc, quiet, 0, 0, false, expected)
else -> {
folder.filesLoading = false
folder.lastFilesMs = 0
// 已知文件还在就继续用旧的，不弹失败把播放打断
if (folder.files.isEmpty() && !quiet)
cb.onError("留言读取失败，连接状态 $connState，点画面重试")
cb.onFiles(folder)
}
}
}, quietError = true)
}

private fun finishFiles(
folder: Folder, msgs: List<TdApi.Message>, histChatId: Long, histMsgId: Long
) {
val files = mutableListOf<TgFile>()
for (m in msgs) {
try {
// 串根不算文件：频道原帖和讨论群里转发的那条封面帖都跳过，
// 不然封面图会混进文件列表、集数顺序也错位
if (m.chatId == CHANNEL_ID && m.id == folder.msgId) continue
if (m.chatId == histChatId && m.id == histMsgId) continue
fileOf(m)?.let { files.add(it)}
} catch (e: Throwable) {
log("文件解析失败 msg=${m.id} ${e.javaClass.simpleName}: ${e.message}")
}
}
// 部分结果不冲掉已知更多文件（本地未加载全时防丢）
if (folder.filesLoaded && files.size < folder.files.size) {
val got = files.mapTo(mutableSetOf()) { it.msgId }
files.addAll(folder.files.filter { it.msgId !in got })
}
files.sortBy { it.msgId }
// 保留已下载状态
val oldById = folder.files.associateBy { it.msgId}
for (f in files) oldById[f.msgId]?.let {
if (f.localPath.isEmpty()) f.localPath = it.localPath
f.downloaded = it.downloaded
if (f.thumbPath.isEmpty()) f.thumbPath = it.thumbPath
}
// 文件行封面缩略图先下（封顶防流量/内存），下完界面按 thumbFileId 刷新
var thumbBudget = 60
for (f in files) {
if (thumbBudget <= 0) break
if (f.thumbFileId != 0 && f.thumbPath.isEmpty() && f.thumbFileId != f.fileId) {
download(f.thumbFileId, 8); thumbBudget--
}
}
folder.files = files
folder.filesLoaded = true
folder.filesLoading = false
cb.onFiles(folder)
}

// ---- 消息接收：新消息实时更新未读/预览，点联系人看历史 ----
private fun reloadContactsThrottled() {
val now = System.currentTimeMillis()
if (now - lastUnknownChatReloadMs < 10000) return
lastUnknownChatReloadMs = now
loadContacts(force = true)
}

private fun onIncomingMessage(m: TdApi.Message) {
// 打开着的评论区：新评论直接进留言串，不把讨论群塞进聊天页、不加未读
if (isOpenThreadMsg(m)) {
synchronized(threadMsgs) {
if (threadMsgs.none { it.id == m.id }) threadMsgs.add(toChatMsg(m))
while (threadMsgs.size > 300) threadMsgs.removeAt(0)
}
autoDownloadMedia(synchronized(threadMsgs) { threadMsgs.toList() })
publishComments(true)
markRead(m.chatId, listOf(m.id))
return
}
val e = entryOf(m.chatId)
// 有新消息（或自己主动发消息）的会话进聊天页，一直留到手动删除；归档的不进
if (e?.archived != true) markInChatList(m.chatId)
if (e == null) {
reloadContactsThrottled()
} else {
e.lastMsgText = messagePreview(m.content)
e.lastMsgDate = m.date
e.lastOutgoing = m.isOutgoing
e.lastMsgId = m.id
if (!m.isOutgoing && m.chatId != openHistoryChatId) e.unreadCount++
cb.onChatUpdated(m.chatId)
}
if (m.chatId == openHistoryChatId) {
synchronized(historyMsgs) {
if (historyMsgs.none { it.id == m.id }) historyMsgs.add(toChatMsg(m))
trimHistoryLocked()
}
autoDownloadHistoryMedia()
if (historyLoadingChatId != m.chatId)
cb.onChatHistory(m.chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
markRead(m.chatId, listOf(m.id))
}
}

fun openChatHistory(chatId: Long, aroundMsgId: Long = 0) {
openHistoryChatId = chatId
val gen = ++historyGen
historyLoadingChatId = chatId
synchronized(historyMsgs) { historyMsgs.clear() }
send(TdApi.OpenChat(chatId), {}, {}, quietError = true)
// 进会话立即标已读清未读，不等历史加载完成：旧版只在 finishHistoryLoad
// 里 ViewMessages，进出太快（历史没拉完就退出）那次标已读直接丢了，
// 再进再退都赶不上完成，未读角标一直挂着。
if (aroundMsgId <= 0) entryOf(chatId)?.let { markRead(chatId, listOf(it.lastMsgId)) }
else markRead(chatId, listOf(aroundMsgId))
// 根源：TDLib 本地库里没加载过的会话，第一次 GetChatHistory 只回本地已知的
// 最后一条（聊天列表带的那条），其余历史在后台从服务器拉，要继续分页
// （fromMessageId=已拉到的最旧一条）才会一批批出来。旧版只拉一次就当完成，
// 所以点进去只显示一条，退出再进时本地已有缓存才刷出历史。
// 现在分页续拉到 50 条为止，每批先刷给界面；没拉出新条时延迟重试几轮
// 等服务器那批落地，不用退出重进。
if (aroundMsgId > 0) fetchAroundHistory(chatId, gen, aroundMsgId, 0)
else fetchHistoryPage(chatId, gen, 0, linkedMapOf(), 0)
}

// 链接跳到某条消息（t.me/频道/123）：以那条为中心拉前后共 50 条，
// 不然只拉最新 50 条，老帖子不在列表里，跳过去也看不到
private fun fetchAroundHistory(chatId: Long, gen: Int, aroundMsgId: Long, retries: Int) {
if (gen != historyGen || openHistoryChatId != chatId) return
send(TdApi.GetChatHistory(chatId, aroundMsgId, -25, 50, false), { obj ->
if (gen != historyGen || openHistoryChatId != chatId) return@send
val page = (obj as? TdApi.Messages)?.messages?.toList() ?: emptyList()
if (page.isEmpty() && retries < 4) {
Thread {
Thread.sleep(800)
if (gen == historyGen && openHistoryChatId == chatId)
fetchAroundHistory(chatId, gen, aroundMsgId, retries + 1)
}.start()
return@send
}
val acc = linkedMapOf<Long, ChatMsg>()
for (m in page) if (!acc.containsKey(m.id)) acc[m.id] = toChatMsg(m)
finishHistoryLoad(chatId, gen, acc)
}, { e ->
if (gen != historyGen || openHistoryChatId != chatId) return@send
log("按链接拉消息失败 chat=$chatId msg=$aroundMsgId ${e.code} ${e.message}")
if (retries < 3) {
Thread {
Thread.sleep(1000)
if (gen == historyGen && openHistoryChatId == chatId)
fetchAroundHistory(chatId, gen, aroundMsgId, retries + 1)
}.start()
} else {
finishHistoryLoad(chatId, gen, linkedMapOf())
cb.onError("链接消息读取失败，可能没有权限看这个会话")
}
}, quietError = true)
}

private fun fetchHistoryPage(
chatId: Long, gen: Int, fromId: Long,
acc: LinkedHashMap<Long, ChatMsg>, noNewRetries: Int
) {
if (gen != historyGen || openHistoryChatId != chatId) return
send(TdApi.GetChatHistory(chatId, fromId, 0, 50, false), { obj ->
if (gen != historyGen || openHistoryChatId != chatId) return@send
val page = (obj as? TdApi.Messages)?.messages?.toList() ?: emptyList()
var added = 0
for (m in page) if (!acc.containsKey(m.id)) { acc[m.id] = toChatMsg(m); added++ }
if (added > 0) publishHistory(chatId, acc)
val oldest = acc.keys.minOrNull() ?: 0L
when {
acc.size >= 50 -> finishHistoryLoad(chatId, gen, acc)
added > 0 -> fetchHistoryPage(chatId, gen, oldest, acc, 0)
noNewRetries < 6 -> {
if (acc.isEmpty() && noNewRetries == 0) publishHistory(chatId, acc)
// 这批没新条：可能真到头了，也可能服务器历史还没拉到本地，
// 延迟再问几轮（后台进行，界面已有内容不卡）；真到头多问几次无害
Thread {
Thread.sleep(800)
if (gen == historyGen && openHistoryChatId == chatId)
fetchHistoryPage(chatId, gen, oldest, acc, noNewRetries + 1)
}.start()
}
else -> finishHistoryLoad(chatId, gen, acc)
}
}, { e ->
if (gen != historyGen || openHistoryChatId != chatId) return@send
log("拉消息历史失败 chat=$chatId ${e.code} ${e.message}")
if (acc.isEmpty() && noNewRetries < 3) {
Thread {
Thread.sleep(1000)
if (gen == historyGen && openHistoryChatId == chatId)
fetchHistoryPage(chatId, gen, fromId, acc, noNewRetries + 1)
}.start()
} else {
finishHistoryLoad(chatId, gen, acc)
if (acc.isEmpty()) cb.onError("消息历史读取失败，连接状态 $connState")
}
}, quietError = true)
}

// 把已拉到的批次合并加载期间进来的新消息，刷给界面（旧消息前插、新消息在尾）
private fun publishHistory(chatId: Long, acc: LinkedHashMap<Long, ChatMsg>) {
// 加载期间发送者名字/头像可能已查到缓存，补到这批消息上
for (h in acc.values) {
if (h.outgoing) continue
if (h.senderName.isBlank())
synchronized(senderNames) { senderNames[h.senderId] }?.let { h.senderName = it }
if (h.senderPhotoPath.isEmpty())
synchronized(senderPhotos) { senderPhotos[h.senderId] }?.let {
h.senderPhotoFileId = it.first; h.senderPhotoPath = it.second
}
}
val merged = synchronized(historyMsgs) {
val current = historyMsgs.associateBy { it.id }
val extras = historyMsgs.filter { !acc.containsKey(it.id) && it.id !in deletedMsgIds }
val base = acc.values.filter { it.id !in deletedMsgIds }
.map { current[it.id] ?: it }
historyMsgs.clear()
historyMsgs.addAll((base + extras).sortedBy { it.id }.distinctBy { it.id })
historyMsgs.toList()
}
cb.onChatHistory(chatId, merged, historyLoadingChatId != chatId)
}

private fun finishHistoryLoad(chatId: Long, gen: Int, acc: LinkedHashMap<Long, ChatMsg>) {
if (gen != historyGen) return
historyLoadingChatId = 0
publishHistory(chatId, acc)
log("消息历史加载完成 chat=$chatId 共 ${acc.size} 条")
autoDownloadHistoryMedia()
val readIds = synchronized(historyMsgs) { historyMsgs.map { it.id } }
markRead(chatId, readIds.ifEmpty { acc.keys.toList() })
}

fun closeChatHistory(chatId: Long) {
if (openHistoryChatId != chatId) {
send(TdApi.CloseChat(chatId), {}, {}, quietError = true); return
}
// 离开前再标一次已读（历史没拉完就退出也不能漏），并清掉消息列表释放内存
val readIds = synchronized(historyMsgs) { historyMsgs.map { it.id } }
markRead(chatId, readIds)
if (openHistoryChatId == chatId) {
openHistoryChatId = 0
historyGen++
if (historyLoadingChatId == chatId) historyLoadingChatId = 0
synchronized(historyMsgs) { historyMsgs.clear() }
}
send(TdApi.CloseChat(chatId), {}, {}, quietError = true)
}

// ---- 评论区：频道帖点「评论」进留言区看评论、发评论 ----
// 留言串就是讨论群里回复转发帖的那串消息：GetMessageThread 拿到
// 讨论群 chatId + 留言串根 messageThreadId，GetMessageThreadHistory
// 拉评论（小鹿网盘文件夹的文件就是这么拉的，已验证通），
// 发评论就是往讨论群的留言串里发一条。
private fun isThreadTopic(m: TdApi.Message): Boolean =
m.topicId is TdApi.MessageTopicThread

private fun isOpenThreadMsg(m: TdApi.Message): Boolean {
if (openThreadMsgId == 0L || threadChatId == 0L || m.chatId != threadChatId)
return false
val topic = m.topicId as? TdApi.MessageTopicThread
if (topic != null && topic.messageThreadId == threadId) return true
val reply = m.replyTo as? TdApi.MessageReplyToMessage
return reply != null && (reply.messageId == threadId ||
synchronized(threadMsgs) { threadMsgs.any { it.id == reply.messageId } })
}

private fun publishComments(loadComplete: Boolean, error: String? = null) {
if (openThreadMsgId == 0L) return
val msgs = synchronized(threadMsgs) { threadMsgs.sortedBy { it.id } }
// 已有评论时任何延迟失败都不许再带 error 关页（竞态最后一道闸）
val safeError = if (msgs.isNotEmpty()) null else error
cb.onComments(openThreadChatId, openThreadMsgId, msgs, loadComplete, safeError)
}

fun openComments(chatId: Long, msgId: Long, expectedCount: Int = -1) {
openThreadChatId = chatId
openThreadMsgId = msgId
threadChatId = 0
threadId = 0
threadInfoOk = false
threadExpectedCount = expectedCount
val gen = ++threadGen
synchronized(threadMsgs) { threadMsgs.clear() }
// 先拿留言串信息再拉历史，不并发竞态：旧版两请求同时发，
// 历史在讨论群还没打开/串还没建时失败，重试耗尽就报
// 「未开启评论」把页关了，哪怕 GetMessageThread 已成功、
// 帖子明明有评论数。拿到串信息后用讨论群坐标拉历史，
// 频道坐标作兜底；拿不到串信息也先用频道坐标试历史。
send(TdApi.GetMessageThread(chatId, msgId), { obj ->
if (gen != threadGen || openThreadMsgId != msgId) return@send
val info = obj as? TdApi.MessageThreadInfo
if (info == null) {
fetchCommentsPage(chatId, msgId, gen, chatId, msgId, 0, linkedMapOf(), 0, false)
return@send
}
threadInfoOk = true
threadChatId = info.chatId
threadId = info.messageThreadId
info.replyInfo?.replyCount?.let {
if (it > threadExpectedCount) threadExpectedCount = it
}
log("评论区 thread chat=${info.chatId} threadId=${info.messageThreadId} " +
"评论数=${info.replyInfo?.replyCount}")
send(TdApi.OpenChat(info.chatId), {}, {}, quietError = true)
fetchCommentsPage(chatId, msgId, gen, info.chatId, info.messageThreadId,
0, linkedMapOf(), 0, true)
}, { e ->
if (gen != threadGen || openThreadMsgId != msgId) return@send
log("拿留言串信息失败 chat=$chatId msg=$msgId ${e.code} ${e.message}")
fetchCommentsPage(chatId, msgId, gen, chatId, msgId, 0, linkedMapOf(), 0, false)
}, quietError = true)
}

private fun fetchCommentsPage(
chatId: Long, msgId: Long, gen: Int,
histChatId: Long, histMsgId: Long, fromId: Long,
acc: LinkedHashMap<Long, ChatMsg>, noNewRetries: Int,
canFallback: Boolean
) {
if (gen != threadGen || openThreadMsgId != msgId) return
send(TdApi.GetMessageThreadHistory(histChatId, histMsgId, fromId, 0, 100), { obj ->
if (gen != threadGen || openThreadMsgId != msgId) return@send
val page = (obj as? TdApi.Messages)?.messages?.toList() ?: emptyList()
var added = 0
for (m in page) {
// 串根（频道原帖/讨论群转发帖）不算评论，界面单独显示原帖
if (m.chatId == chatId && m.id == msgId) continue
if (threadChatId != 0L && m.chatId == threadChatId && m.id == threadId) continue
if (!acc.containsKey(m.id)) { acc[m.id] = toChatMsg(m); added++ }
}
if (added > 0) {
synchronized(threadMsgs) {
val current = threadMsgs.associateBy { it.id }
val extras = threadMsgs.filter { !acc.containsKey(it.id) && it.id !in deletedMsgIds }
val base = acc.values.filter { it.id !in deletedMsgIds }.map { current[it.id] ?: it }
threadMsgs.clear()
threadMsgs.addAll((base + extras).sortedBy { it.id }.distinctBy { it.id })
while (threadMsgs.size > 300) threadMsgs.removeAt(0)
}
publishComments(false)
}
val oldest = acc.keys.minOrNull() ?: 0L
when {
acc.size >= 300 -> finishCommentsLoad(gen)
added > 0 && (page.size >= 100 || acc.size < threadExpectedCount) ->
fetchCommentsPage(chatId, msgId, gen, histChatId, histMsgId, oldest, acc, 0, canFallback)
added > 0 -> finishCommentsLoad(gen)
// 没新条：有评论数却拉不到时多等几轮服务器落地；
// 确认没评论（串信息说 0 条/入口无计数）就尽快显示暂无评论。
noNewRetries < if (threadExpectedCount > 0) 6 else 1 -> {
if (acc.isEmpty() && noNewRetries == 0) publishComments(false)
Thread {
Thread.sleep(800)
if (gen == threadGen && openThreadMsgId == msgId)
fetchCommentsPage(chatId, msgId, gen, histChatId, histMsgId, oldest, acc, noNewRetries + 1, canFallback)
}.start()
}
// 讨论群坐标拉不到就换频道坐标再试一轮，反之亦然
canFallback && acc.isEmpty() ->
fetchCommentsPage(chatId, msgId, gen, chatId, msgId, 0, acc, 0, false)
else -> finishCommentsLoad(gen)
}
}, { e ->
if (gen != threadGen || openThreadMsgId != msgId) return@send
log("拉评论失败 histChat=$histChatId histMsg=$histMsgId ${e.code} ${e.message} " +
"infoOk=$threadInfoOk 期望评论数=$threadExpectedCount 已拉=${acc.size}")
when {
// 已经拉到评论：延迟失败绝不关页，按已拉到的完成
acc.isNotEmpty() -> finishCommentsLoad(gen)
noNewRetries < 3 -> {
Thread {
Thread.sleep(800L * (noNewRetries + 1))
if (gen == threadGen && openThreadMsgId == msgId)
fetchCommentsPage(chatId, msgId, gen, histChatId, histMsgId, fromId, acc, noNewRetries + 1, canFallback)
}.start()
}
canFallback ->
fetchCommentsPage(chatId, msgId, gen, chatId, msgId, 0, acc, 0, false)
// 串信息已拿到 = 评论已开启，只是还没建串/历史没落地：
// 显示暂无评论、输入框照常发第一条，不报未开启、不退出
threadInfoOk -> finishCommentsLoad(gen)
// 有评论数却两条路都拉不到：是加载失败不是未开启，留在页上
threadExpectedCount > 0 -> publishComments(true, "评论加载失败，稍后重试")
else -> publishComments(true, "评论区打不开，频道可能未开启评论")
}
}, quietError = true)
}

private fun finishCommentsLoad(gen: Int) {
if (gen != threadGen) return
publishComments(true)
autoDownloadMedia(synchronized(threadMsgs) { threadMsgs.toList() })
log("评论加载完成 chat=$openThreadChatId msg=$openThreadMsgId " +
"共 ${synchronized(threadMsgs) { threadMsgs.size }} 条")
}

fun closeComments() {
val wasThreadChat = threadChatId
openThreadChatId = 0
openThreadMsgId = 0
threadChatId = 0
threadId = 0
threadInfoOk = false
threadExpectedCount = -1
threadGen++
synchronized(threadMsgs) { threadMsgs.clear() }
if (wasThreadChat != 0L && wasThreadChat != openHistoryChatId)
send(TdApi.CloseChat(wasThreadChat), {}, {}, quietError = true)
}

// 发评论：往讨论群留言串里发。参数组合各客户端不一，依次试
// topic+replyTo / 只 topic / 只 replyTo，哪种通哪种（日志记下）。
fun sendComment(text: String) {
val t = text.trim()
if (t.isEmpty() || openThreadMsgId == 0L) return
val gen = threadGen; val chatId = openThreadChatId; val msgId = openThreadMsgId
if (threadChatId == 0L || threadId == 0L) {
send(TdApi.GetMessageThread(chatId, msgId), { obj ->
val info = obj as? TdApi.MessageThreadInfo
if (info == null || gen != threadGen || openThreadChatId != chatId || openThreadMsgId != msgId) {
cb.onError("评论发送失败，频道可能未开启评论")
return@send
}
threadInfoOk = true
threadChatId = info.chatId
threadId = info.messageThreadId
doSendComment(t, 0, gen, info.chatId, info.messageThreadId)
}, { e ->
log("发评论拿留言串失败 ${e.code} ${e.message}")
cb.onError("评论发送失败，频道可能未开启评论")
}, quietError = true)
return
}
doSendComment(t, 0, gen, threadChatId, threadId)
}

private fun doSendComment(text: String, attempt: Int, gen: Int, tChatId: Long, tId: Long) {
if (gen != threadGen) return
val topic = if (attempt == 2) null
else TdApi.MessageTopicThread(tId)
val replyTo = if (attempt == 1) null
else TdApi.InputMessageReplyToMessage(tId, null, 0, null)
send(
TdApi.SendMessage(
tChatId, topic, replyTo, null, null,
TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, true)
),
{ obj ->
val m = obj as? TdApi.Message ?: return@send
log("评论已发送 attempt=$attempt chat=${m.chatId} id=${m.id}")
if (gen == threadGen) {
synchronized(threadMsgs) {
if (threadMsgs.none { it.id == m.id }) threadMsgs.add(toChatMsg(m))
}
publishComments(true)
}
},
{ e ->
log("发评论失败 attempt=$attempt ${e.code} ${e.message}")
if (attempt < 2 && gen == threadGen) doSendComment(text, attempt + 1, gen, tChatId, tId)
else if (gen == threadGen) cb.onError("评论发送失败，可能被禁言或连接有问题")
}, quietError = true
)
}

// 打开着的会话新消息不断进来时封顶，免得 historyMsgs 无限累积
private fun trimHistoryLocked() {
while (historyMsgs.size > 90) historyMsgs.removeAt(0)
}

// 全部已读（联系人页加号菜单）：所有有未读的会话逐个标已读，
// 本地角标先清，服务器 ViewMessages 同步（TG 官方端也变已读）
fun markAllRead(): Int {
val targets = allEntries().filter { it.unreadCount > 0 }
for (e in targets) markRead(e.chatId, listOf(e.lastMsgId))
log("全部已读：${targets.size} 个会话")
cb.onChatUpdated(0)
return targets.size
}

private fun markRead(chatId: Long, ids: List<Long>) {
val e = entryOf(chatId)
val upTo = ids.maxOrNull() ?: 0L
if (upTo > (locallyReadUpTo[chatId] ?: 0L)) locallyReadUpTo[chatId] = upTo
if (e != null && upTo > e.lastReadInboxMsgId) e.lastReadInboxMsgId = upTo
// 本地先清角标并通知界面，不等服务器回 UpdateChatReadInbox
if (e != null && e.unreadCount != 0) {
e.unreadCount = 0
cb.onChatUpdated(chatId)
}
val viewIds = (ids.filter { it > 0 } + listOfNotNull(upTo.takeIf { it > 0 }))
.distinct()
if (viewIds.isEmpty()) return
send(TdApi.ViewMessages(chatId, viewIds.toLongArray(), null, true),
{}, { err -> log("标已读失败 chat=$chatId ${err.code} ${err.message}") },
quietError = true)
}

// 打开历史时自动下缩略图；图片/静态贴纸直接下显示图（单轮封顶防爆内存/流量）
private fun autoDownloadHistoryMedia() =
autoDownloadMedia(synchronized(historyMsgs) { historyMsgs.toList() })

private fun autoDownloadMedia(list: List<ChatMsg>) {
var budget = 40
val requested = mutableSetOf<Int>()
fun dl(id: Int, prio: Int) { if (requested.add(id)) download(id, prio) }
for (h in list.asReversed()) {
if (budget <= 0) break
if (h.senderPhotoFileId != 0 && h.senderPhotoPath.isEmpty()) {
dl(h.senderPhotoFileId, 8); budget--
}
if (budget <= 0) break
if (h.thumbFileId != 0 && h.thumbPath.isEmpty() && h.thumbFileId != h.fileId) {
dl(h.thumbFileId, 8); budget--
}
if (budget <= 0) break
if ((h.kind == "photo" || (h.kind == "sticker" && h.mimeType == "image/webp")) &&
h.fileId != 0 && h.localPath.isEmpty()) {
h.downloading = true
dl(h.fileId, 16); budget--
}
}
}

// 发送文字消息：TDLib 先给本地临时消息（UpdateNewMessage），
// 成功后 UpdateMessageSendSucceeded 换正式 id，失败走 UpdateMessageSendFailed
fun sendText(chatId: Long, text: String) {
val t = text.trim()
if (t.isEmpty()) return
markInChatList(chatId)
send(
TdApi.SendMessage(
chatId, null, null, null, null,
TdApi.InputMessageText(TdApi.FormattedText(t, emptyArray()), null, true)
),
{ obj ->
val m = obj as? TdApi.Message ?: return@send
if (m.chatId == openHistoryChatId) {
synchronized(historyMsgs) {
if (historyMsgs.none { it.id == m.id }) historyMsgs.add(toChatMsg(m))
}
if (historyLoadingChatId != m.chatId)
cb.onChatHistory(m.chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
}
cb.onChatUpdated(m.chatId)
},
{ e ->
log("发送消息失败 chat=$chatId ${e.code} ${e.message}")
cb.onError("发送失败，检查连接后重试")
}
)
}

// 长按菜单权限：能不能编辑/删除以 TDLib 为准（自己消息、频道管理员帖等）
fun messageProperties(chatId: Long, msgId: Long,
onResult: (canEdit: Boolean, canDeleteForAll: Boolean, canDeleteForSelf: Boolean) -> Unit) {
send(TdApi.GetMessageProperties(chatId, msgId), { obj ->
val p = obj as? TdApi.MessageProperties
onResult(p?.canBeEdited == true, p?.canBeDeletedForAllUsers == true,
p?.canBeDeletedOnlyForSelf == true)
}, { e ->
log("查消息权限失败 chat=$chatId ${e.code} ${e.message}")
onResult(false, false, false)
}, quietError = true)
}

// 编辑自己消息：文字消息改 text，媒体消息改说明 caption
fun editMessage(chatId: Long, msgId: Long, newText: String, isCaption: Boolean) {
val t = newText.trim()
val query: TdApi.Function<*> = if (isCaption)
TdApi.EditMessageCaption(chatId, msgId, null,
TdApi.FormattedText(t, emptyArray()), false)
else TdApi.EditMessageText(chatId, msgId, null,
TdApi.InputMessageText(TdApi.FormattedText(t, emptyArray()), null, true))
send(query, { obj ->
val m = obj as? TdApi.Message
log("消息已编辑 chat=$chatId id=$msgId")
if (m != null) applyEditedMessage(m)
else applyEditedText(chatId, msgId, t, isCaption)
}, { e ->
log("编辑消息失败 chat=$chatId ${e.code} ${e.message}")
cb.onError("编辑失败，可能已超过可编辑时间")
}, quietError = true)
}

private fun applyEditedMessage(m: TdApi.Message) {
var inThread = false
synchronized(threadMsgs) {
val idx = threadMsgs.indexOfFirst { it.id == m.id && it.chatId == m.chatId }
if (idx >= 0) {
val fresh = toChatMsg(m); fresh.senderName = threadMsgs[idx].senderName
threadMsgs[idx] = fresh; inThread = true
}
}
if (inThread) publishComments(true)
if (m.chatId == openHistoryChatId) {
synchronized(historyMsgs) {
val idx = historyMsgs.indexOfFirst { it.id == m.id }
if (idx >= 0) {
val fresh = toChatMsg(m); fresh.senderName = historyMsgs[idx].senderName
historyMsgs[idx] = fresh
}
}
if (historyLoadingChatId != m.chatId)
cb.onChatHistory(m.chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
}
cb.onChatUpdated(m.chatId)
}

private fun applyEditedText(chatId: Long, msgId: Long, t: String, isCaption: Boolean) {
synchronized(historyMsgs) {
for (h in historyMsgs) if (h.id == msgId && h.chatId == chatId) {
if (isCaption) h.caption = t else h.text = t
}
}
synchronized(threadMsgs) {
for (h in threadMsgs) if (h.id == msgId && h.chatId == chatId) {
if (isCaption) h.caption = t else h.text = t
}
}
if (chatId == openHistoryChatId && historyLoadingChatId != chatId)
cb.onChatHistory(chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
if (openThreadMsgId != 0L && chatId == threadChatId) publishComments(true)
}

// 删除消息：revoke=true 对所有人删（自己消息/管理员），false 只删自己这边
fun deleteMessage(chatId: Long, msgId: Long, revoke: Boolean) {
send(TdApi.DeleteMessages(chatId, longArrayOf(msgId), revoke), {
log("消息已删除 chat=$chatId id=$msgId revoke=$revoke")
synchronized(historyMsgs) { historyMsgs.removeAll { it.id == msgId && it.chatId == chatId } }
var inThread = false
synchronized(threadMsgs) {
inThread = threadMsgs.removeAll { it.id == msgId && it.chatId == chatId }
}
if (chatId == openHistoryChatId && historyLoadingChatId != chatId)
cb.onChatHistory(chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
if (inThread) publishComments(true)
cb.onChatUpdated(chatId)
}, { e ->
log("删除消息失败 chat=$chatId ${e.code} ${e.message}")
cb.onError("删除失败，可能没有权限")
}, quietError = true)
}

private fun pickPhotoSize(sizes: Array<TdApi.PhotoSize>?, target: Int): TdApi.PhotoSize? {
if (sizes.isNullOrEmpty()) return null
return sizes.filter { it.width >= target }.minByOrNull { it.width }
?: sizes.maxByOrNull { it.width }
}

private fun fillFile(msg: ChatMsg, f: TdApi.File?) {
if (f == null) return
msg.fileId = f.id
msg.size = if (f.size > 0) f.size else f.expectedSize
msg.downloaded = f.local?.downloadedSize ?: 0
msg.localPath = localPathOf(f)
msg.downloading = f.local?.isDownloadingActive == true
}

private fun fillThumb(msg: ChatMsg, t: TdApi.Thumbnail?) {
val f = t?.file ?: return
// tgs 是 Lottie 动画、webm 是视频，BitmapFactory 解不了，不当缩略图下
if (t.format is TdApi.ThumbnailFormatTgs || t.format is TdApi.ThumbnailFormatWebm ||
t.format is TdApi.ThumbnailFormatMpeg4 || t.format is TdApi.ThumbnailFormatGif) return
msg.thumbFileId = f.id
msg.thumbPath = localPathOf(f)
}

// 缩略图文件（解不了的格式跳过）：文件夹文件行封面用
private fun thumbFileOf(t: TdApi.Thumbnail?): TdApi.File? {
if (t == null) return null
if (t.format is TdApi.ThumbnailFormatTgs || t.format is TdApi.ThumbnailFormatWebm ||
t.format is TdApi.ThumbnailFormatMpeg4 || t.format is TdApi.ThumbnailFormatGif) return null
return t.file
}

// 视频封面：thumbnail 可能是 mpeg4 格式解不了，cover 是正经图片，优先它
private fun videoCoverFile(c: TdApi.MessageVideo): TdApi.File? {
val cover = c.cover?.sizes?.let { sizes ->
(sizes.filter { it.width >= 320 }.minByOrNull { it.width }
?: sizes.maxByOrNull { it.width })?.photo
}
return cover ?: thumbFileOf(c.video?.thumbnail)
}

// 把各种消息内容解析进 ChatMsg，界面按 kind 显示/播放/下载
private fun fillContent(msg: ChatMsg, content: TdApi.MessageContent?) {
msg.text = messagePreview(content)
when (content) {
is TdApi.MessageText -> {
msg.kind = "text"
msg.text = content.text?.text?.trim() ?: ""
msg.spans = spansOf(content.text)
}
is TdApi.MessagePhoto -> {
msg.kind = "photo"
msg.caption = content.caption?.text?.trim() ?: ""
msg.captionSpans = spansOf(content.caption)
val display = pickPhotoSize(content.photo?.sizes, 720)
val small = content.photo?.sizes?.minByOrNull { it.width }
if (display != null) {
fillFile(msg, display.photo)
msg.width = display.width; msg.height = display.height
msg.mimeType = "image/jpeg"
}
if (small != null && small.photo?.id != msg.fileId) {
msg.thumbFileId = small.photo?.id ?: 0
msg.thumbPath = localPathOf(small.photo)
}
}
is TdApi.MessageVideo -> {
msg.kind = "video"
msg.caption = content.caption?.text?.trim() ?: ""
msg.captionSpans = spansOf(content.caption)
val v = content.video
msg.duration = v?.duration ?: 0
msg.width = v?.width ?: 0; msg.height = v?.height ?: 0
msg.fileName = v?.fileName ?: ""
msg.mimeType = v?.mimeType?.takeIf { it.isNotBlank() } ?: "video/mp4"
fillFile(msg, v?.video)
videoCoverFile(content)?.let { f ->
msg.thumbFileId = f.id
msg.thumbPath = localPathOf(f)
} ?: fillThumb(msg, v?.thumbnail)
}
is TdApi.MessageAnimation -> {
msg.kind = "animation"
msg.caption = content.caption?.text?.trim() ?: ""
msg.captionSpans = spansOf(content.caption)
val a = content.animation
msg.duration = a?.duration ?: 0
msg.width = a?.width ?: 0; msg.height = a?.height ?: 0
msg.fileName = a?.fileName ?: ""
msg.mimeType = a?.mimeType?.takeIf { it.isNotBlank() } ?: "video/mp4"
fillFile(msg, a?.animation)
fillThumb(msg, a?.thumbnail)
}
is TdApi.MessageDocument -> {
msg.kind = "document"
msg.caption = content.caption?.text?.trim() ?: ""
msg.captionSpans = spansOf(content.caption)
val d = content.document
msg.fileName = d?.fileName ?: ""
msg.mimeType = d?.mimeType ?: ""
fillFile(msg, d?.document)
fillThumb(msg, d?.thumbnail)
}
is TdApi.MessageAudio -> {
msg.kind = "audio"
msg.caption = content.caption?.text?.trim() ?: ""
msg.captionSpans = spansOf(content.caption)
val a = content.audio
msg.duration = a?.duration ?: 0
msg.fileName = listOf(a?.performer, a?.title)
.filter { !it.isNullOrBlank() }.joinToString(" - ")
.ifBlank { a?.fileName ?: "" }
msg.mimeType = a?.mimeType?.takeIf { it.isNotBlank() } ?: "audio/mpeg"
fillFile(msg, a?.audio)
fillThumb(msg, a?.albumCoverThumbnail)
}
is TdApi.MessageVoiceNote -> {
msg.kind = "voice"
msg.caption = content.caption?.text?.trim() ?: ""
msg.captionSpans = spansOf(content.caption)
val v = content.voiceNote
msg.duration = v?.duration ?: 0
msg.mimeType = v?.mimeType?.takeIf { it.isNotBlank() } ?: "audio/ogg"
fillFile(msg, v?.voice)
}
is TdApi.MessageVideoNote -> {
msg.kind = "videonote"
val v = content.videoNote
msg.duration = v?.duration ?: 0
msg.width = v?.length ?: 0; msg.height = v?.length ?: 0
msg.mimeType = "video/mp4"
fillFile(msg, v?.video)
fillThumb(msg, v?.thumbnail)
}
is TdApi.MessageSticker -> {
msg.kind = "sticker"
val st = content.sticker
msg.text = st?.emoji?.takeIf { it.isNotBlank() } ?: "[贴纸]"
msg.width = st?.width ?: 0; msg.height = st?.height ?: 0
msg.mimeType = when (st?.format) {
is TdApi.StickerFormatWebp -> "image/webp"
is TdApi.StickerFormatWebm -> "video/webm"
else -> "application/x-tgsticker"
}
fillFile(msg, st?.sticker)
fillThumb(msg, st?.thumbnail)
}
is TdApi.MessageAnimatedEmoji -> {
msg.kind = "emoji"
msg.text = content.emoji?.takeIf { it.isNotBlank() } ?: "[表情]"
}
is TdApi.MessageLocation, is TdApi.MessageVenue -> msg.kind = "location"
is TdApi.MessageContact -> msg.kind = "contact"
is TdApi.MessagePoll -> msg.kind = "poll"
is TdApi.MessageDice -> {
msg.kind = "dice"
msg.text = content.emoji?.takeIf { it.isNotBlank() } ?: "[骰子]"
}
is TdApi.MessageCall -> msg.kind = "call"
else -> msg.kind = "other"
}
}

// 发送者名字+头像：按 user/chat 去重拉一次，回来更新历史里该发送者的全部消息
private fun applySenderInfo(id: Long, isChat: Boolean, name: String,
fileId: Int, path: String, chatId: Long) {
synchronized(senderNames) {
if (senderNames.size > 400) senderNames.clear()
if (name.isNotBlank()) senderNames[id] = name
}
synchronized(senderPhotos) {
if (senderPhotos.size > 400) senderPhotos.clear()
senderPhotos[id] = fileId to path
}
synchronized(historyMsgs) {
for (h in historyMsgs) {
if (h.senderId == id && h.senderIsChat == isChat && !h.outgoing) {
if (name.isNotBlank() && h.senderName.isBlank()) h.senderName = name
h.senderPhotoFileId = fileId
if (path.isNotEmpty()) h.senderPhotoPath = path
}
}
}
var threadHit = false
synchronized(threadMsgs) {
for (h in threadMsgs) {
if (h.senderId == id && h.senderIsChat == isChat && !h.outgoing) {
if (name.isNotBlank() && h.senderName.isBlank()) h.senderName = name
h.senderPhotoFileId = fileId
if (path.isNotEmpty()) h.senderPhotoPath = path
threadHit = true
}
}
}
if (fileId != 0 && path.isEmpty()) download(fileId, 8)
if (openHistoryChatId == chatId && historyLoadingChatId != chatId) {
cb.onChatHistory(chatId, synchronized(historyMsgs) { historyMsgs.toList() }, true)
}
if (threadHit && openThreadMsgId != 0L) publishComments(true)
}

private fun fetchSenderUser(userId: Long, chatId: Long) {
synchronized(senderFetchPending) {
if (!senderFetchPending.add(userId)) return
}
send(TdApi.GetUser(userId), { obj ->
synchronized(senderFetchPending) { senderFetchPending.remove(userId) }
val u = obj as? TdApi.User ?: return@send
val name = listOf(u.firstName, u.lastName)
.filter { !it.isNullOrBlank() }.joinToString(" ")
applySenderInfo(userId, false, name,
u.profilePhoto?.small?.id ?: 0, localPathOf(u.profilePhoto?.small), chatId)
}, {
synchronized(senderFetchPending) { senderFetchPending.remove(userId) }
}, quietError = true)
}

private fun fetchSenderChat(senderChatId: Long, chatId: Long) {
synchronized(senderFetchPending) {
if (!senderFetchPending.add(senderChatId)) return
}
send(TdApi.GetChat(senderChatId), { obj ->
synchronized(senderFetchPending) { senderFetchPending.remove(senderChatId) }
val chat = obj as? TdApi.Chat ?: return@send
applySenderInfo(senderChatId, true, chat.title ?: "",
chat.photo?.small?.id ?: 0, localPathOf(chat.photo?.small), chatId)
}, {
synchronized(senderFetchPending) { senderFetchPending.remove(senderChatId) }
}, quietError = true)
}

// 正文实体 -> 可点片段。显示文本是 trim 过的，offset 要减掉
// 开头空白；实体没覆盖到的裸链接/@用户名用正则补（转发消息常见）
private fun spansOf(ft: TdApi.FormattedText?): List<MsgSpan> {
val raw = ft?.text ?: return emptyList()
val shift = raw.length - raw.trimStart().length
val len = raw.trim().length
if (len == 0) return emptyList()
val out = mutableListOf<MsgSpan>()
for (e in ft.entities ?: emptyArray()) {
val start = e.offset - shift
val end = start + e.length
if (end <= 0 || start >= len) continue
val cs = start.coerceIn(0, len); val ce = end.coerceIn(0, len)
if (ce <= cs) continue
val shown = raw.trim().substring(cs, ce)
val span = when (val t = e.type) {
is TdApi.TextEntityTypeTextUrl -> MsgSpan(cs, ce, "url", t.url ?: shown)
is TdApi.TextEntityTypeUrl -> MsgSpan(cs, ce, "url", shown)
is TdApi.TextEntityTypeMention -> MsgSpan(cs, ce, "mention", shown.removePrefix("@"))
is TdApi.TextEntityTypeMentionName -> MsgSpan(cs, ce, "mentionName", t.userId.toString())
is TdApi.TextEntityTypeHashtag -> MsgSpan(cs, ce, "hashtag", shown)
is TdApi.TextEntityTypeBotCommand -> MsgSpan(cs, ce, "botcmd", shown)
is TdApi.TextEntityTypeEmailAddress -> MsgSpan(cs, ce, "email", shown)
is TdApi.TextEntityTypePhoneNumber -> MsgSpan(cs, ce, "phone", shown)
is TdApi.TextEntityTypeBold -> MsgSpan(cs, ce, "bold")
is TdApi.TextEntityTypeItalic -> MsgSpan(cs, ce, "italic")
is TdApi.TextEntityTypeCode, is TdApi.TextEntityTypePre,
is TdApi.TextEntityTypePreCode -> MsgSpan(cs, ce, "mono")
is TdApi.TextEntityTypeUnderline -> MsgSpan(cs, ce, "underline")
is TdApi.TextEntityTypeStrikethrough -> MsgSpan(cs, ce, "strike")
else -> null
}
if (span != null) out.add(span)
}
val text = raw.trim()
fun overlaps(a: Int, b: Int) = out.any {
it.kind in listOf("url", "mention", "mentionName", "hashtag", "botcmd") &&
a < it.end && b > it.start
}
val urlRe = Regex("(?i)(https?://|www\\.|t\\.me/|telegram\\.me/)[^\\s<>\"'，。；：、）】]+")
for (m in urlRe.findAll(text)) {
var end = m.range.last + 1
while (end > m.range.first && text[end - 1] in ".,;:!?)") end--
if (end <= m.range.first || overlaps(m.range.first, end)) continue
out.add(MsgSpan(m.range.first, end, "url", text.substring(m.range.first, end)))
}
val mentionRe = Regex("(?<![A-Za-z0-9_])@([A-Za-z][A-Za-z0-9_]{3,31})")
for (m in mentionRe.findAll(text)) {
if (overlaps(m.range.first, m.range.last + 1)) continue
out.add(MsgSpan(m.range.first, m.range.last + 1, "mention", m.groupValues[1]))
}
return out.sortedBy { it.start }
}

// 机器人内联键盘 -> 按钮行。分页菜单（上一页/下一页/页码）就是 callback 按钮
private fun buttonsOf(markup: TdApi.ReplyMarkup?): List<List<MsgButton>> {
val kb = markup as? TdApi.ReplyMarkupInlineKeyboard ?: return emptyList()
return (kb.rows ?: emptyArray()).map { row ->
(row ?: emptyArray()).mapNotNull { btn ->
val label = btn.text?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
when (val t = btn.type) {
is TdApi.InlineKeyboardButtonTypeCallback ->
MsgButton(label, "callback", t.data)
is TdApi.InlineKeyboardButtonTypeUrl ->
MsgButton(label, "url", value = t.url ?: "")
is TdApi.InlineKeyboardButtonTypeCopyText ->
MsgButton(label, "copy", value = t.text ?: "")
is TdApi.InlineKeyboardButtonTypeUser ->
MsgButton(label, "user", value = t.userId.toString())
is TdApi.InlineKeyboardButtonTypeSwitchInline ->
MsgButton(label, "switchInline", value = t.query ?: "")
is TdApi.InlineKeyboardButtonTypeWebApp ->
MsgButton(label, "webapp", value = t.url ?: "")
is TdApi.InlineKeyboardButtonTypeLoginUrl ->
MsgButton(label, "login", value = t.url ?: "")
is TdApi.InlineKeyboardButtonTypeBuy -> MsgButton(label, "buy")
is TdApi.InlineKeyboardButtonTypeCallbackGame -> MsgButton(label, "game")
is TdApi.InlineKeyboardButtonTypeCallbackWithPassword ->
MsgButton(label, "password")
else -> MsgButton(label, "other")
}
}
}.filter { it.isNotEmpty() }
}

private fun toChatMsg(m: TdApi.Message): ChatMsg {
val msg = ChatMsg(m.id, "", m.date, m.isOutgoing, m.authorSignature ?: "")
msg.chatId = m.chatId
msg.replyCount = m.interactionInfo?.replyInfo?.replyCount ?: -1
msg.isChannelPost = m.isChannelPost
msg.sending = m.sendingState is TdApi.MessageSendingStatePending
msg.sendFailed = m.sendingState is TdApi.MessageSendingStateFailed
fillContent(msg, m.content)
msg.buttons = buttonsOf(m.replyMarkup)
val sender = m.senderId
when {
m.isOutgoing -> {
msg.senderId = meUserId
msg.senderPhotoFileId = mePhotoFileId
msg.senderPhotoPath = mePhotoPath
}
sender is TdApi.MessageSenderUser -> {
msg.senderId = sender.userId
val cachedName = synchronized(senderNames) { senderNames[sender.userId] }
if (cachedName != null && msg.senderName.isBlank()) msg.senderName = cachedName
val cachedPhoto = synchronized(senderPhotos) { senderPhotos[sender.userId] }
if (cachedPhoto != null) {
msg.senderPhotoFileId = cachedPhoto.first
msg.senderPhotoPath = cachedPhoto.second
}
if (cachedName == null || cachedPhoto == null) fetchSenderUser(sender.userId, m.chatId)
}
sender is TdApi.MessageSenderChat -> {
msg.senderId = sender.chatId
msg.senderIsChat = true
val cachedName = synchronized(senderNames) { senderNames[sender.chatId] }
if (cachedName != null && msg.senderName.isBlank()) msg.senderName = cachedName
val cachedPhoto = synchronized(senderPhotos) { senderPhotos[sender.chatId] }
if (cachedPhoto != null) {
msg.senderPhotoFileId = cachedPhoto.first
msg.senderPhotoPath = cachedPhoto.second
}
if (cachedName == null || cachedPhoto == null) fetchSenderChat(sender.chatId, m.chatId)
}
}
return msg
}

fun messagePreview(content: TdApi.MessageContent?): String = when (content) {
is TdApi.MessageText -> content.text?.text?.trim() ?: ""
is TdApi.MessagePhoto -> "[图片]" + captionSuffix(content.caption?.text)
is TdApi.MessageVideo -> "[视频]" + captionSuffix(content.caption?.text)
is TdApi.MessageDocument -> "[文件] " + (content.document?.fileName ?: "")
is TdApi.MessageAnimation -> "[动图]" + captionSuffix(content.caption?.text)
is TdApi.MessageAudio -> "[音频] " + listOf(content.audio?.performer, content.audio?.title)
.filter { !it.isNullOrBlank() }.joinToString(" - ")
is TdApi.MessageSticker -> "[贴纸]"
is TdApi.MessageVoiceNote -> "[语音]"
is TdApi.MessageVideoNote -> "[视频消息]"
is TdApi.MessageLocation, is TdApi.MessageVenue -> "[位置]"
is TdApi.MessageContact -> "[联系人]"
is TdApi.MessagePoll -> "[投票] " + (content.poll?.question?.text ?: "")
is TdApi.MessageDice -> "[骰子]"
is TdApi.MessageCall -> "[通话]"
is TdApi.MessageAnimatedEmoji -> content.emoji?.takeIf { it.isNotBlank() } ?: "[表情]"
else -> "[消息]"
}.trim()

private fun captionSuffix(caption: String?): String =
if (caption.isNullOrBlank()) "" else " " + caption.trim()

fun download(fileId: Int, priority: Int = 16) {
send(TdApi.DownloadFile(fileId, priority, 0, 0, false), { obj ->
val f = obj as? TdApi.File?: return@send
cb.onFile(
f.id, f.local?.path?: "", f.local?.downloadedSize?: 0,
if (f.size > 0) f.size else f.expectedSize,
f.local?.isDownloadingCompleted == true
)
}, { e ->
log("下载失败 file=$fileId ${e.code} ${e.message}")
cb.onFile(fileId, "", 0, 0, false)
}, quietError = true)
}

fun cancelDownload(fileId: Int) = send(TdApi.CancelDownloadFile(fileId, false))

// 黄果短剧边下边播：同步下载指定字节段，本地流媒体服务器在后台线程等它。
// 一集几百 MB 不能等整集下完；播放器要哪段就下哪段（片头/片尾 moov/拖进度都行）。
fun downloadRangeBlocking(fileId: Int, offset: Long, limit: Long): String? {
// 同步下载被新请求打断时也会返回，未下载区间是零字节，必须验证区间真下完
repeat(3) {
val latch = java.util.concurrent.CountDownLatch(1)
val pathRef = java.util.concurrent.atomic.AtomicReference<String?>(null)
send(TdApi.DownloadFile(fileId, 32, offset, limit, true), { obj ->
try {
val f = obj as? TdApi.File
val loc = f?.local
val path = loc?.path?.takeIf { it.isNotEmpty() }
val covered = loc != null && (loc.isDownloadingCompleted ||
(loc.downloadOffset <= offset &&
loc.downloadOffset + loc.downloadedPrefixSize >= offset + limit))
if (covered) pathRef.set(path)
if (f != null) cb.onFile(f.id, path ?: "", loc?.downloadedSize ?: 0,
if (f.size > 0) f.size else f.expectedSize,
loc?.isDownloadingCompleted == true)
} finally { latch.countDown() }
}, { latch.countDown() }, quietError = true)
val done = try {
latch.await(90, java.util.concurrent.TimeUnit.SECONDS)
} catch (_: InterruptedException) {
Thread.currentThread().interrupt(); false
} catch (_: Throwable) { false }
if (!done) {
send(TdApi.CancelDownloadFile(fileId, false), {}, {}, quietError = true)
return null
}
pathRef.get()?.let { return it }
}
return null
}

private fun captionOf(content: TdApi.MessageContent?): String? = when (content) {
is TdApi.MessageText -> content.text?.text
is TdApi.MessagePhoto -> content.caption?.text?: ""
is TdApi.MessageVideo -> content.caption?.text?: ""
is TdApi.MessageDocument -> content.caption?.text?: ""
is TdApi.MessageAnimation -> content.caption?.text?: ""
is TdApi.MessageAudio -> content.caption?.text?: ""
else -> null
}

private fun coverFileIdOf(content: TdApi.MessageContent?): Int = when (content) {
is TdApi.MessagePhoto -> content.photo?.sizes
?.let { sizes -> (sizes.filter { it.width >= 252 }.minByOrNull { it.width }
?: sizes.maxByOrNull { it.width })?.photo?.id } ?: 0
is TdApi.MessageVideo -> content.cover?.sizes
?.let { sizes -> (sizes.filter { it.width >= 252 }.minByOrNull { it.width }
?: sizes.maxByOrNull { it.width })?.photo?.id }
?: content.video?.thumbnail?.file?.id?: 0
is TdApi.MessageDocument -> content.document?.thumbnail?.file?.id?: 0
is TdApi.MessageAnimation -> content.animation?.thumbnail?.file?.id?: 0
else -> 0
}

private fun fileOf(m: TdApi.Message): TgFile? {
return when (val c = m.content) {
is TdApi.MessageVideo -> {
val v = c.video?: return null
TgFile(
m.id, m.chatId,
v.fileName?.takeIf { it.isNotBlank()}?: "视频 ${m.id}",
v.video?.size?: v.video?.expectedSize?: 0,
v.duration, "video", v.video?.id?: 0,
localPathOf(v.video), v.video?.local?.downloadedSize?: 0,
thumbFileId = videoCoverFile(c)?.id ?: 0,
thumbPath = localPathOf(videoCoverFile(c))
)
}
is TdApi.MessageDocument -> {
val d = c.document?: return null
TgFile(
m.id, m.chatId,
d.fileName?.takeIf { it.isNotBlank()}?: "文件 ${m.id}",
d.document?.size?: d.document?.expectedSize?: 0,
0, "file", d.document?.id?: 0,
localPathOf(d.document), d.document?.local?.downloadedSize?: 0,
thumbFileId = thumbFileOf(d.thumbnail)?.id ?: 0,
thumbPath = localPathOf(thumbFileOf(d.thumbnail))
)
}
is TdApi.MessageAnimation -> {
val a = c.animation?: return null
TgFile(
m.id, m.chatId,
a.fileName?.takeIf { it.isNotBlank()}?: "动图 ${m.id}",
a.animation?.size?: a.animation?.expectedSize?: 0,
a.duration, "video", a.animation?.id?: 0,
localPathOf(a.animation), a.animation?.local?.downloadedSize?: 0,
thumbFileId = thumbFileOf(a.thumbnail)?.id ?: 0,
thumbPath = localPathOf(thumbFileOf(a.thumbnail))
)
}
is TdApi.MessageAudio -> {
val a = c.audio?: return null
TgFile(
m.id, m.chatId,
a.fileName?.takeIf { it.isNotBlank()}
?: listOf(a.performer, a.title).filter {!it.isNullOrBlank()}
.joinToString(" - ").ifBlank { "音频 ${m.id}"},
a.audio?.size?: a.audio?.expectedSize?: 0,
a.duration, "audio", a.audio?.id?: 0,
localPathOf(a.audio), a.audio?.local?.downloadedSize?: 0,
thumbFileId = thumbFileOf(a.albumCoverThumbnail)?.id ?: 0,
thumbPath = localPathOf(thumbFileOf(a.albumCoverThumbnail))
)
}
is TdApi.MessageVoiceNote -> {
val v = c.voiceNote?: return null
TgFile(
m.id, m.chatId, "语音",
v.voice?.size?: v.voice?.expectedSize?: 0,
v.duration, "audio", v.voice?.id?: 0,
localPathOf(v.voice), v.voice?.local?.downloadedSize?: 0
)
}
is TdApi.MessageVideoNote -> {
val v = c.videoNote?: return null
TgFile(
m.id, m.chatId, "视频消息",
v.video?.size?: v.video?.expectedSize?: 0,
v.duration, "video", v.video?.id?: 0,
localPathOf(v.video), v.video?.local?.downloadedSize?: 0,
thumbFileId = thumbFileOf(v.thumbnail)?.id ?: 0,
thumbPath = localPathOf(thumbFileOf(v.thumbnail))
)
}
is TdApi.MessagePhoto -> {
val p = c.photo?.sizes?.maxByOrNull { it.width}?: return null
TgFile(
m.id, m.chatId, "图片 ${m.id}",
p.photo?.size?: p.photo?.expectedSize?: 0,
0, "photo", p.photo?.id?: 0,
localPathOf(p.photo), p.photo?.local?.downloadedSize?: 0
)
}
is TdApi.MessageText -> {
val t = c.text?.text?.trim()?: return null
if (t.isBlank()) null
else TgFile(m.id, m.chatId, t.lines().first().take(80), 0, 0, "text", 0)
}
else -> null
}
}

private fun localPathOf(f: TdApi.File?): String =
if (f?.local?.isDownloadingCompleted == true) f.local.path?: "" else ""

private fun parseTitle(text: String): Pair<String, List<String>> {
val tags = Regex("#([^\\s#]+)").findAll(text).map { it.groupValues[1]}.toList()
val m = Regex("【([^】]+)】").find(text)
val title = if (m!= null) m.groupValues[1].trim()
else text.replace(Regex("#[^\\s#]+"), "").trim().lines()
.firstOrNull()?.take(60)?.ifBlank { "未命名"}?: "未命名"
return title to tags
}
}
