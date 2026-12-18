package com.xiaolu.netdisk

import android.content.Context
import android.os.Build
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File

data class TgFile(
val msgId: Long, val chatId: Long, val name: String, val size: Long,
val duration: Int, val kind: String, val fileId: Int,
var localPath: String = "", var downloaded: Long = 0, var downloading: Boolean = false
)

data class Folder(
val msgId: Long, val title: String, val tags: List<String>, val desc: String,
val coverFileId: Int, var coverPath: String = "",
var files: List<TgFile> = emptyList(), var filesLoaded: Boolean = false
)

/**
* TDLib 直连。登录凭证只存在手机本地 filesDir/tdlib，不经任何第三方服务器。
*/
class TgClient(private val ctx: Context, private val cb: Callback) {

interface Callback {
fun onAuth(state: String, hint: String)
fun onFolders(folders: List<Folder>)
fun onFiles(folder: Folder)
fun onFile(fileId: Int, path: String, downloaded: Long, size: Long, completed: Boolean)
fun onError(msg: String)
fun onConnection(state: String)
}

companion object {
const val CHANNEL_ID = -1005838467607L
const val DISCUSSION_ID = -1005700081502L
private const val API_ID = 2040
}

@Volatile var authState: String = "STARTING"
private set
@Volatile var meName: String = ""
private set

private var client: Client? = null
private val foldersById = linkedMapOf<Long, Folder>()
@Volatile private var reloadPending = false

fun start() {
if (client!= null) return
try {
System.loadLibrary("tdjni")
} catch (e: Throwable) {
cb.onError("TDLib 原生库加载失败：${e.message}")
return
}
client = Client.create({ obj -> onUpdate(obj)}, null, null)
}

private fun send(query: TdApi.Function<*>, handler: ((Any?) -> Unit)? = null) {
val c = client?: return
c.send(query) { obj ->
if (obj is TdApi.Error) {
cb.onError(obj.message?: "Telegram 请求失败 (${obj.code})")
} else {
handler?.invoke(obj)
}
}
}

private fun onUpdate(obj: Any?) {
when (obj) {
is TdApi.UpdateAuthorizationState -> onAuthState(obj.authorizationState)
is TdApi.UpdateConnectionState -> cb.onConnection(
when (obj.state) {
is TdApi.ConnectionStateReady -> "已连接"
is TdApi.ConnectionStateConnecting -> "连接中…"
is TdApi.ConnectionStateConnectingToProxy -> "连接代理中…"
is TdApi.ConnectionStateWaitingForNetwork -> "等网络…"
else -> "连接更新中…"
}
)
is TdApi.UpdateNewMessage -> {
val chatId = obj.message.chatId
if ((chatId == CHANNEL_ID || chatId == DISCUSSION_ID) && authState == "READY") {
scheduleReload()
}
}
is TdApi.UpdateMessageContent, is TdApi.UpdateMessageEdited,
is TdApi.UpdateDeleteMessages -> {
if (authState == "READY") scheduleReload()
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
if (reloadPending) return
reloadPending = true
Thread {
Thread.sleep(1500)
reloadPending = false
if (authState == "READY") loadFolders()
}.start()
}

private fun onAuthState(state: TdApi.AuthorizationState) {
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
}
is TdApi.AuthorizationStateWaitPhoneNumber -> {
authState = "WAIT_PHONE"; applySavedProxy(); cb.onAuth(authState, "")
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
cb.onAuth(authState, where)
}
is TdApi.AuthorizationStateWaitPassword -> {
authState = "WAIT_PASSWORD"
cb.onAuth(authState, state.passwordHint?: "")
}
is TdApi.AuthorizationStateWaitRegistration -> {
authState = "WAIT_REGISTRATION"; cb.onAuth(authState, "")
}
is TdApi.AuthorizationStateWaitEmailAddress,
is TdApi.AuthorizationStateWaitEmailCode,
is TdApi.AuthorizationStateWaitOtherDeviceConfirmation,
is TdApi.AuthorizationStateWaitPremiumPurchase -> {
authState = "WAIT_OTHER"
cb.onAuth(authState, "这个账号需要额外验证，先在官方 Telegram 里登录一次再回来")
}
is TdApi.AuthorizationStateReady -> {
authState = "READY"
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
cb.onAuth("READY", meName)
}
loadFolders()
}
is TdApi.AuthorizationStateLoggingOut -> {
authState = "LOGGING_OUT"; cb.onAuth(authState, "")
}
is TdApi.AuthorizationStateClosing -> {
authState = "CLOSING"; cb.onAuth(authState, "")
}
is TdApi.AuthorizationStateClosed -> {
authState = "CLOSED"; client = null; cb.onAuth(authState, "")
}
else -> {
authState = "WAIT_OTHER"; cb.onAuth(authState, state.javaClass.simpleName)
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
fun applySavedProxy() {
val p = ctx.getSharedPreferences("proxy", Context.MODE_PRIVATE)
if (!p.getBoolean("enabled", false)) return
val host = p.getString("host", "")?: ""
val port = p.getInt("port", 0)
if (host.isBlank() || port <= 0) return
val user = p.getString("user", "")?: ""
val pass = p.getString("pass", "")?: ""
send(
TdApi.AddProxy(
TdApi.Proxy(host, port, TdApi.ProxyTypeSocks5(user, pass)),
true, "xiaolu"
)
)
}

fun saveProxy(enabled: Boolean, host: String, port: Int, user: String, pass: String) {
ctx.getSharedPreferences("proxy", Context.MODE_PRIVATE).edit()
.putBoolean("enabled", enabled).putString("host", host)
.putInt("port", port).putString("user", user).putString("pass", pass)
.apply()
if (enabled) applySavedProxy() else send(TdApi.DisableProxy())
}

// ---- 频道 = 文件夹 ----
fun loadFolders() {
if (authState!= "READY") return
// 先把聊天列表拉进来，确保频道在本地库里
send(TdApi.GetChats(TdApi.ChatListMain(), 200)) {
send(TdApi.GetChat(CHANNEL_ID)) {
fetchHistory(0, mutableListOf())
}
}
}

private fun fetchHistory(fromId: Long, acc: MutableList<TdApi.Message>) {
send(TdApi.GetChatHistory(CHANNEL_ID, fromId, 0, 100, false)) { obj ->
val msgs = (obj as? TdApi.Messages)?.messages?.toList()?: emptyList()
if (msgs.isEmpty()) {
finishFolders(acc); return@send
}
acc.addAll(msgs)
if (msgs.size < 100 || acc.size >= 500) finishFolders(acc)
else fetchHistory(msgs.last().id, acc)
}
}

private fun finishFolders(msgs: List<TdApi.Message>) {
val out = mutableListOf<Folder>()
for (m in msgs) {
val text = captionOf(m.content)?: continue
if (text.isBlank() && coverFileIdOf(m.content) == 0) continue
val (title, tags) = parseTitle(text)
val old = foldersById[m.id]
val folder = Folder(m.id, title, tags, text.trim(), coverFileIdOf(m.content))
if (old!= null) {
folder.coverPath = old.coverPath
folder.files = old.files
folder.filesLoaded = old.filesLoaded
}
out.add(folder)
}
out.sortByDescending { it.msgId}
foldersById.clear()
out.forEach { foldersById[it.msgId] = it}
cb.onFolders(out)
// 封面下载 + 每个文件夹的留言文件数
for (f in out) {
if (f.coverFileId!= 0 && f.coverPath.isEmpty()) download(f.coverFileId, 1)
loadFiles(f, quiet = true)
}
}

// ---- 留言 = 文件 ----
fun loadFiles(folder: Folder, quiet: Boolean = false) {
fetchThread(folder, 0, mutableListOf(), quiet)
}

private fun fetchThread(
folder: Folder, fromId: Long,
acc: MutableList<TdApi.Message>, quiet: Boolean
) {
send(TdApi.GetMessageThreadHistory(CHANNEL_ID, folder.msgId, fromId, 0, 100)) { obj ->
val msgs = (obj as? TdApi.Messages)?.messages?.toList()?: emptyList()
if (msgs.isEmpty()) {
finishFiles(folder, acc, quiet); return@send
}
acc.addAll(msgs)
if (msgs.size < 100 || acc.size >= 1000) finishFiles(folder, acc, quiet)
else fetchThread(folder, msgs.last().id, acc, quiet)
}
}

private fun finishFiles(folder: Folder, msgs: List<TdApi.Message>, quiet: Boolean) {
val files = mutableListOf<TgFile>()
for (m in msgs) {
if (m.chatId == CHANNEL_ID && m.id == folder.msgId) continue
fileOf(m)?.let { files.add(it)}
}
files.sortBy { it.msgId}
// 保留已下载状态
val oldById = folder.files.associateBy { it.msgId}
for (f in files) oldById[f.msgId]?.let {
f.localPath = it.localPath; f.downloaded = it.downloaded
}
folder.files = files
folder.filesLoaded = true
cb.onFiles(folder)
}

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
?.maxByOrNull { it.width}?.photo?.id?: 0
is TdApi.MessageVideo -> content.cover?.sizes
?.maxByOrNull { it.width}?.photo?.id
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
val m = Regex("]+)】").find(text)
val title = if (m!= null) m.groupValues[1].trim()
else text.replace(Regex("#[^\\s#]+"), "").trim().lines()
.firstOrNull()?.take(60)?.ifBlank { "未命名"}?: "未命名"
return title to tags
}
}
