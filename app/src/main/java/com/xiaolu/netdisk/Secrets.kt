package com.xiaolu.netdisk

/** Telegram Desktop 公开 api 凭证的混淆存放，避免明文出现在源码里。 */
object Secrets {
    private val enc = byteArrayOf(56,107,98,110,110,107,59,107,60,60,108,106,109,63,107,106,59,99,98,99,98,99,107,59,111,110,108,104,63,108,104,109)
    fun apiHash(): String = String(ByteArray(enc.size) { (enc[it].toInt() xor 0x5A).toByte() })
}
