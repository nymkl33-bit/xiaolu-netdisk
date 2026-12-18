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
var localPath: String = "", var downloaded: Long = 0, var downloading: Boolean = false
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
var lastOutgoing: Boolean = false
)

data class ChatMsg(
val id: Long, val text: String, val date: Int, val outgoing: Boolean,
var senderName: String = ""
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
fun onChatHistory(chatId: Long, msgs: List<ChatMsg>)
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

private var client: Client? = null
private val foldersById = linkedMapOf<Long, Folder>()
@Volatile private var cachedGroups: List<ContactEntry> = emptyList()
@Volatile private var cachedChannels: List<ContactEntry> = emptyList()
@Volatile private var cachedBots: List<ContactEntry> = emptyList()
@Volatile private var cachedPrivates: List<ContactEntry> = emptyList()
private val senderNames = mutableMapOf<Long, String>()
@Volatile private var openHistoryChatId: Long = 0
private val historyMsgs = mutableListOf<ChatMsg>()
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
fun markInChatList(chatId: Long) {
val inIds = inChatIds(); val removed = removedChatDates()
if (inIds.add(chatId) or (removed.remove(chatId) != null)) saveChatList(inIds, removed)
}
// 手动删除：只从聊天列表移除，不删 Telegram 里的聊天
fun removeFromChatList(chatId: Long) {
val inIds = inChatIds(); val removed = removedChatDates()
inIds.remove(chatId)
removed[chatId] = entryOf(chatId)?.lastMsgDate ?: 0
saveChatList(inIds, removed)
cb.onChatUpdated(chatId)
}
// 首次/重拉列表时播种：有未读（新消息）或最后一条是自己发的（主动发起）进聊天列表；
// 手动删过的，只有出现比删除时更新的消息才回来
private fun seedChatList(entries: List<ContactEntry>) {
val inIds = inChatIds(); val removed = removedChatDates()
var changed = false
for (e in entries) {
if (e.chatId in inIds) continue
if (e.unreadCount <= 0 && !e.lastOutgoing) continue
val removedDate = removed[e.chatId]
if (removedDate != null && e.lastMsgDate <= removedDate) continue
inIds.add(e.chatId); removed.remove(e.chatId); changed = true
}
if (changed) saveChatList(inIds, removed)
}
// 聊天页会话：按最后消息时间倒序，新消息在上面
fun currentChatList(): List<ContactEntry> {
val inIds = inChatIds()
return allEntries().filter { it.chatId in inIds }
.sortedWith(compareByDescending<ContactEntry> { it.lastMsgDate }
.thenBy { it.name })
}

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
client = Client.create({ obj -> onUpdate(obj)}, null, null)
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
errHandler?.invoke(TdApi.Error(0, "TDLib 未启动")); return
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
lastNetworkKey = key
log("网络类型 ${networkDesc()} -> ${type.javaClass.simpleName}")
send(TdApi.SetNetworkType(type), {}, {})
}

private fun registerNetworkCallback() {
try {
val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
override fun onAvailable(network: Network) { pushNetworkType() }
override fun onLost(network: Network) { pushNetworkType() }
override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
pushNetworkType()
}
})
} catch (e: Throwable) { log("网络监听注册失败 ${e.message}") }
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
is TdApi.UpdateNewMessage -> {
val m = obj.message
val chatId = m.chatId
if ((chatId == CHANNEL_ID || chatId == DISCUSSION_ID) && authState == "READY") {
scheduleReload()
}
if (authState == "READY") onIncomingMessage(m)
}
is TdApi.UpdateChatLastMessage -> {
val e = entryOf(obj.chatId)
if (e != null && obj.lastMessage != null) {
e.lastMsgText = messagePreview(obj.lastMessage.content)
e.lastMsgDate = obj.lastMessage.date
e.lastOutgoing = obj.lastMessage.isOutgoing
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
is TdApi.UpdateChatReadInbox -> {
entryOf(obj.chatId)?.let {
it.unreadCount = obj.unreadCount
cb.onChatUpdated(obj.chatId)
}
}
is TdApi.UpdateNewChat -> {
if (authState == "READY" && entryOf(obj.chat.id) == null) reloadContactsThrottled()
}
is TdApi.UpdateMessageContent -> {
if (authState == "READY" &&
(obj.chatId == CHANNEL_ID || obj.chatId == DISCUSSION_ID)) scheduleReload()
}
is TdApi.UpdateMessageEdited -> {
if (authState == "READY" &&
(obj.chatId == CHANNEL_ID || obj.chatId == DISCUSSION_ID)) scheduleReload()
}
is TdApi.UpdateDeleteMessages -> {
if (authState == "READY" &&
(obj.chatId == CHANNEL_ID || obj.chatId == DISCUSSION_ID)) scheduleReload()
}
is TdApi.UpdateFile -> {
val f = obj.file
cb.onFile(
f.id, f.local?.path?: "", f.local?.downloadedSize?: 0,
if (f.size > 0) f.size else f.expectedSize,
f.local?.isDownloadingCompleted == true
)
}
}
}

private fun scheduleReload() {
if (reloadPending || syncInProgress) return
val now = System.currentTimeMillis()
if (now - lastAutoReloadMs < 30000) return
lastAutoReloadMs = now
reloadPending = true
Thread {
Thread.sleep(3000)
reloadPending = false
if (authState == "READY") loadFolders()
}.start()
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
send(TdApi.GetMe()) { obj ->
val u = obj as? TdApi.User
if (u!= null) {
meName = listOf(u.firstName, u.lastName)
.filter {!it.isNullOrBlank()}.joinToString(" ")
if (!u.usernames?.activeUsernames.isNullOrEmpty()) {
meName += " @${u.usernames.activeUsernames[0]}"
}
}
notifyAuth("READY", meName)
}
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
authState = "CLOSED"; client = null; notifyAuth(authState, "")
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

fun applySavedProxy() {
val p = ctx.getSharedPreferences("proxy", Context.MODE_PRIVATE)
if (!p.getBoolean("enabled", false)) return
val host = p.getString("host", "") ?: ""
val port = p.getInt("port", 0)
if (host.isBlank() || port <= 0) return
val user = p.getString("user", "") ?: ""
val pass = p.getString("pass", "") ?: ""
val proxy = TdApi.Proxy(host, port, TdApi.ProxyTypeSocks5(user, pass))
// 先查已有代理，避免每次启动重复添加；已有同地址就直接启用
send(TdApi.GetProxies(), { obj ->
val list = (obj as? TdApi.AddedProxies)?.proxies?.toList() ?: emptyList()
val exist = list.firstOrNull {
it.proxy?.server == host && it.proxy?.port == port
}
if (exist != null) {
send(TdApi.EnableProxy(exist.id), {
log("代理已启用 $host:$port")
cb.onConnection(connState)
}, { e -> cb.onError("代理启用失败，检查代理软件开没开") })
} else {
send(TdApi.AddProxy(proxy, true, "xiaolu"), {
log("代理已添加并启用 $host:$port")
}, { e -> cb.onError("代理添加失败，检查地址和端口") })
}
}, {
send(TdApi.AddProxy(proxy, true, "xiaolu"), {
log("代理已添加并启用 $host:$port")
}, { e -> cb.onError("代理添加失败，检查地址和端口") })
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
fun loadContacts(force: Boolean = false) {
if (authState != "READY" || contactsLoading) return
val now = System.currentTimeMillis()
if (!force && contactsLoadedOnce && now - lastContactsMs < 60000) return
lastContactsMs = now
contactsLoading = true
send(TdApi.LoadChats(TdApi.ChatListMain(), 200), { fetchChatList() },
{ fetchChatList() }, quietError = true)
}

private fun fetchChatList() {
send(TdApi.GetChats(TdApi.ChatListMain(), 200), { obj ->
val ids = (obj as? TdApi.Chats)?.chatIds?.toList() ?: emptyList()
val groups = mutableListOf<ContactEntry>()
val channels = mutableListOf<ContactEntry>()
val bots = mutableListOf<ContactEntry>()
val privates = mutableListOf<ContactEntry>()
if (ids.isEmpty()) {
contactsLoading = false
contactsLoadedOnce = true
cachedGroups = groups; cachedChannels = channels; cachedBots = bots
cachedPrivates = privates
cb.onContacts(groups, channels, bots, privates)
return@send
}
var remaining = ids.size
fun done() {
if (--remaining == 0) {
contactsLoading = false
contactsLoadedOnce = true
log("联系人归档：私聊 ${privates.size} 群组 ${groups.size} 频道 ${channels.size} Bot ${bots.size}（聊天总数 ${ids.size}）")
val byDate = compareByDescending<ContactEntry> { it.lastMsgDate }
cachedGroups = groups.sortedWith(byDate); cachedChannels = channels.sortedWith(byDate)
cachedBots = bots.sortedWith(byDate); cachedPrivates = privates.sortedWith(byDate)
seedChatList(allEntries())
cb.onContacts(cachedGroups, cachedChannels, cachedBots, cachedPrivates)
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
e.lastOutgoing = chat.lastMessage?.isOutgoing ?: false
e.muted = computeMuted(e)
return e
}
when (val type = chat.type) {
is TdApi.ChatTypeSupergroup -> {
if (type.isChannel) channels.add(entry(scopeKind = "channel"))
else groups.add(entry(scopeKind = "group"))
done()
}
is TdApi.ChatTypeBasicGroup -> {
groups.add(entry(scopeKind = "group")); done()
}
is TdApi.ChatTypePrivate -> {
send(TdApi.GetUser(type.userId), { userObj ->
val user = userObj as? TdApi.User
val username = user?.usernames?.activeUsernames?.firstOrNull() ?: ""
if (user?.type is TdApi.UserTypeBot) bots.add(entry(username))
else privates.add(entry(username))
done()
}, { privates.add(entry()); done() }, quietError = true)
}
else -> done()
}
}, { done() }, quietError = true)
}
}, { e ->
contactsLoading = false
contactsLoadedOnce = true
log("联系人列表失败 ${e.code} ${e.message}")
}, quietError = true)
}

// ---- 频道 = 文件夹 ----
fun loadFolders() {
if (authState != "READY") {
cb.onSync("还没登录 Telegram（$authState），连接状态：$connState")
return
}
// 已有同步在跑就别再开新一轮（旧版更新事件每2秒触发一轮，gen 刷屏还互相打架）
if (syncInProgress) return
val nowMs = System.currentTimeMillis()
if (nowMs - lastSyncStartMs < 8000) return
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
gen: Int, attempt: Int, fromId: Long, acc: MutableList<TdApi.Message>
) {
if (gen != syncGen) return
send(TdApi.GetChatHistory(CHANNEL_ID, fromId, 0, 100, false), { obj ->
if (gen != syncGen) return@send
val msgs = (obj as? TdApi.Messages)?.messages?.toList() ?: emptyList()
if (msgs.isEmpty()) {
// 频道明明有消息却拉到空，多半是聊天还没加载完，重试而不是当成空频道
if (acc.isEmpty() && attempt < 3) retryOrFail(gen, attempt, "频道历史为空，聊天可能还没加载")
else {
syncDoneGen = gen
syncInProgress = false
finishFolders(acc)
}
return@send
}
acc.addAll(msgs)
if (msgs.size < 100 || acc.size >= 500 || msgs.last().id == fromId) {
syncDoneGen = gen
syncInProgress = false
log("频道历史拉到 ${acc.size} 条")
finishFolders(acc)
} else fetchHistory(gen, attempt, msgs.last().id, acc)
}, { e ->
val hint = if (e.code == 404)
"（频道找不到：登录的账号可能不在私密频道「小鹿网盘」里，要用建频道的那个账号登录）" else ""
retryOrFail(gen, attempt, "拉频道历史失败 ${e.code} ${e.message}$hint")
})
}

private fun finishFolders(msgs: List<TdApi.Message>) {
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
out.sortByDescending { it.msgId }
val sig = out.joinToString(",") { "${it.msgId}:${it.title}:${it.coverFileId}" }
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
fun loadFiles(folder: Folder, quiet: Boolean = false) {
if (folder.filesLoading) return
val now = System.currentTimeMillis()
if (folder.filesLoaded && now - folder.lastFilesMs < 30000) {
if (!quiet) cb.onFiles(folder)
return
}
folder.filesLoading = true
folder.lastFilesMs = now
fetchThread(folder, 0, mutableListOf(), quiet)
}

private fun fetchThread(
folder: Folder, fromId: Long,
acc: MutableList<TdApi.Message>, quiet: Boolean
) {
send(TdApi.GetMessageThreadHistory(CHANNEL_ID, folder.msgId, fromId, 0, 100), { obj ->
val msgs = (obj as? TdApi.Messages)?.messages?.toList()?: emptyList()
if (msgs.isEmpty()) {
finishFiles(folder, acc, quiet); return@send
}
acc.addAll(msgs)
if (msgs.size < 100 || acc.size >= 1000 || msgs.last().id == fromId) finishFiles(folder, acc, quiet)
else fetchThread(folder, msgs.last().id, acc, quiet)
}, { e ->
log("拉留言失败 folder=${folder.msgId} ${e.code} ${e.message}")
folder.filesLoading = false
folder.filesLoaded = true
if (!quiet) cb.onError("留言读取失败，连接状态 $connState，点文件夹重试")
cb.onFiles(folder)
})
}

private fun finishFiles(folder: Folder, msgs: List<TdApi.Message>, quiet: Boolean) {
val files = mutableListOf<TgFile>()
for (m in msgs) {
try {
if (m.chatId == CHANNEL_ID && m.id == folder.msgId) continue
fileOf(m)?.let { files.add(it)}
} catch (e: Throwable) {
log("文件解析失败 msg=${m.id} ${e.javaClass.simpleName}: ${e.message}")
}
}
files.sortBy { it.msgId}
// 保留已下载状态
val oldById = folder.files.associateBy { it.msgId}
for (f in files) oldById[f.msgId]?.let {
f.localPath = it.localPath; f.downloaded = it.downloaded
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
// 有新消息（或自己主动发消息）的会话进聊天页，一直留到手动删除
markInChatList(m.chatId)
val e = entryOf(m.chatId)
if (e == null) { reloadContactsThrottled(); return }
e.lastMsgText = messagePreview(m.content)
e.lastMsgDate = m.date
e.lastOutgoing = m.isOutgoing
if (!m.isOutgoing && m.chatId != openHistoryChatId) e.unreadCount++
cb.onChatUpdated(m.chatId)
if (m.chatId == openHistoryChatId) {
synchronized(historyMsgs) {
if (historyMsgs.none { it.id == m.id }) historyMsgs.add(toChatMsg(m))
}
cb.onChatHistory(m.chatId, synchronized(historyMsgs) { historyMsgs.toList() })
markRead(m.chatId, listOf(m.id))
}
}

fun openChatHistory(chatId: Long) {
openHistoryChatId = chatId
send(TdApi.OpenChat(chatId), {}, {}, quietError = true)
send(TdApi.GetChatHistory(chatId, 0, 0, 50, false), { obj ->
val msgs = (obj as? TdApi.Messages)?.messages?.toList() ?: emptyList()
synchronized(historyMsgs) {
historyMsgs.clear()
historyMsgs.addAll(msgs.map { toChatMsg(it) }.sortedBy { it.id })
}
cb.onChatHistory(chatId, synchronized(historyMsgs) { historyMsgs.toList() })
if (msgs.isNotEmpty()) markRead(chatId, msgs.map { it.id })
}, { e ->
log("拉消息历史失败 chat=$chatId ${e.code} ${e.message}")
cb.onChatHistory(chatId, emptyList())
cb.onError("消息历史读取失败，连接状态 $connState")
}, quietError = true)
}

fun closeChatHistory(chatId: Long) {
if (openHistoryChatId == chatId) openHistoryChatId = 0
send(TdApi.CloseChat(chatId), {}, {}, quietError = true)
}

private fun markRead(chatId: Long, ids: List<Long>) {
if (ids.isEmpty()) return
send(TdApi.ViewMessages(chatId, ids.toLongArray(), null, true), {}, {}, quietError = true)
entryOf(chatId)?.let { it.unreadCount = 0; cb.onChatUpdated(chatId) }
}

private fun toChatMsg(m: TdApi.Message): ChatMsg {
val msg = ChatMsg(m.id, messagePreview(m.content), m.date, m.isOutgoing,
m.authorSignature ?: "")
val sender = m.senderId
if (!m.isOutgoing && msg.senderName.isBlank() && sender is TdApi.MessageSenderUser) {
val cached = synchronized(senderNames) { senderNames[sender.userId] }
if (cached != null) msg.senderName = cached
else send(TdApi.GetUser(sender.userId), { obj ->
val u = obj as? TdApi.User
if (u != null) {
val name = listOf(u.firstName, u.lastName)
.filter { !it.isNullOrBlank() }.joinToString(" ")
synchronized(senderNames) { senderNames[sender.userId] = name }
synchronized(historyMsgs) {
for (h in historyMsgs) if (h.id == m.id) h.senderName = name
}
if (openHistoryChatId == m.chatId) {
cb.onChatHistory(m.chatId, synchronized(historyMsgs) { historyMsgs.toList() })
}
}
}, {}, quietError = true)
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
send(TdApi.DownloadFile(fileId, priority, 0, 0, false)) { obj ->
val f = obj as? TdApi.File?: return@send
cb.onFile(
f.id, f.local?.path?: "", f.local?.downloadedSize?: 0,
if (f.size > 0) f.size else f.expectedSize,
f.local?.isDownloadingCompleted == true
)
}
}

fun cancelDownload(fileId: Int) = send(TdApi.CancelDownloadFile(fileId, false))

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
localPathOf(v.video), v.video?.local?.downloadedSize?: 0
)
}
is TdApi.MessageDocument -> {
val d = c.document?: return null
TgFile(
m.id, m.chatId,
d.fileName?.takeIf { it.isNotBlank()}?: "文件 ${m.id}",
d.document?.size?: d.document?.expectedSize?: 0,
0, "file", d.document?.id?: 0,
localPathOf(d.document), d.document?.local?.downloadedSize?: 0
)
}
is TdApi.MessageAnimation -> {
val a = c.animation?: return null
TgFile(
m.id, m.chatId,
a.fileName?.takeIf { it.isNotBlank()}?: "动图 ${m.id}",
a.animation?.size?: a.animation?.expectedSize?: 0,
a.duration, "video", a.animation?.id?: 0,
localPathOf(a.animation), a.animation?.local?.downloadedSize?: 0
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
localPathOf(a.audio), a.audio?.local?.downloadedSize?: 0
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
