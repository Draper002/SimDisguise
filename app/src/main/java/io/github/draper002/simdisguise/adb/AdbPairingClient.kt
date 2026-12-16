// Adapted from RikkaApps/Shizuku v13.6.0, manager/adb (Apache-2.0).
// SimDisguise changes: on-device TLS only, no generic shell API or credential logging.
package io.github.draper002.simdisguise.adb

import android.net.ssl.SSLSockets
import java.io.DataInputStream
import java.io.DataOutputStream
import javax.net.ssl.SSLSocket

/** Android wireless debugging pairing, initiated only with the user's current system code. */
internal object AdbPairingClient {
    private const val VERSION = 1
    private const val SPAKE2 = 0
    private const val PEER_INFO = 1
    private const val PEER_SIZE = 8192
    private const val EXPORT_LABEL = "adb-label\u0000"

    fun pair(tls: SSLSocket, key: AdbKey, code: String) {
        check(SSLSockets.isSupportedSocket(tls)) { "当前系统 TLS 实现不支持无线配对" }
        val material = checkNotNull(SSLSockets.exportKeyingMaterial(tls, EXPORT_LABEL, null, 64)) {
            "系统未完成安全连接"
        }
        val digits = code.toByteArray(Charsets.US_ASCII)
        val password = digits + material
        digits.fill(0)
        material.fill(0)
        val context = try {
            checkNotNull(PairingContext.create(password)) { "无法初始化配对" }
        } finally {
            password.fill(0)
        }
        try {
            val input = DataInputStream(tls.inputStream)
            val output = DataOutputStream(tls.outputStream)
            val first = exchange(input, output, SPAKE2, context.msg)
            check(context.initCipher(first)) { "配对握手失败，请刷新系统配对码" }
            val info = ByteArray(PEER_SIZE) // The first byte identifies an ADB public key (0).
            key.adbPublicKey.copyInto(info, destinationOffset = 1)
            val encrypted = checkNotNull(context.encrypt(info)) { "配对信息加密失败" }
            val reply = exchange(input, output, PEER_INFO, encrypted)
            val peer = context.decrypt(reply)
            check(peer != null && peer.size == PEER_SIZE) { "配对未通过，请核对系统显示的六位配对码" }
            // The peer's device GUID is not needed for a direct loopback connection.
            peer.fill(0)
        } finally {
            context.destroy()
        }
    }

    private fun exchange(input: DataInputStream, output: DataOutputStream,
                         type: Int, payload: ByteArray): ByteArray {
        output.writeByte(VERSION)
        output.writeByte(type)
        output.writeInt(payload.size)
        output.write(payload)
        output.flush()
        check(input.readUnsignedByte() == VERSION && input.readUnsignedByte() == type) {
            "配对协议不匹配，请确认填写的是配对端口"
        }
        val length = input.readInt()
        check(length in 1..(PEER_SIZE * 2)) { "配对响应长度无效" }
        return ByteArray(length).also { input.readFully(it) }
    }
}

private class PairingContext private constructor(private val nativePtr: Long) {

    val msg: ByteArray

    init {
        msg = nativeMsg(nativePtr)
    }

    fun initCipher(theirMsg: ByteArray) = nativeInitCipher(nativePtr, theirMsg)

    fun encrypt(`in`: ByteArray) = nativeEncrypt(nativePtr, `in`)

    fun decrypt(`in`: ByteArray) = nativeDecrypt(nativePtr, `in`)

    fun destroy() = nativeDestroy(nativePtr)

    private external fun nativeMsg(nativePtr: Long): ByteArray

    private external fun nativeInitCipher(nativePtr: Long, theirMsg: ByteArray): Boolean

    private external fun nativeEncrypt(nativePtr: Long, inbuf: ByteArray): ByteArray?

    private external fun nativeDecrypt(nativePtr: Long, inbuf: ByteArray): ByteArray?

    private external fun nativeDestroy(nativePtr: Long)

    companion object {
        init { System.loadLibrary("sim_pairing") }

        fun create(password: ByteArray): PairingContext? {
            val nativePtr = nativeConstructor(password)
            return if (nativePtr != 0L) PairingContext(nativePtr) else null
        }

        @JvmStatic
        private external fun nativeConstructor(password: ByteArray): Long
    }
}
