// Adapted from RikkaApps/Shizuku v13.6.0, manager/adb (Apache-2.0).
// SimDisguise changes: on-device TLS only, no generic shell API or credential logging.
package io.github.draper002.simdisguise.adb

import android.content.Context
import io.github.draper002.simdisguise.LocalRequest
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Timer
import java.util.TimerTask
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/** Only an explicit UI or notification action opens a short-lived connection to this device. */
object LocalAdb {
    private const val PAIRED = "pairing_complete"
    private val localhost = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun prefs(context: Context) =
        context.getSharedPreferences("local_adb", Context.MODE_PRIVATE)

    /** Local hint only. Android can revoke its pairing separately. */
    fun paired(context: Context): Boolean = prefs(context).getBoolean(PAIRED, false)

    /** Android's own paired-devices list is independent of deleting this local key. */
    @Synchronized
    fun forget(context: Context) {
        AdbKey.remove()
        check(prefs(context).edit().remove(PAIRED).commit()) { "本机配对记录未能清除" }
    }

    /** Blocking. The six digits and pairing port are never persisted. */
    @Synchronized
    fun pair(context: Context, port: Int, code: String) {
        require(code.matches(Regex("[0-9]{6}"))) { "请输入六位数字配对码" }
        validatePort(port)
        val key = AdbKey.load(create = true)
        onDevice(port, 15_000, "配对") { socket ->
            withTls(socket, key) { tls -> AdbPairingClient.pair(tls, key, code) }
        }
        check(prefs(context).edit().putBoolean(PAIRED, true).commit()) { "无法保存配对状态" }
    }

    /** No caller-specified destination or raw command, even to internal callers. */
    @Synchronized
    internal fun exchange(context: Context, port: Int, action: String, subId: Int,
                          iso: String, operatorCode: String, preset: Int): String {
        require(action == "apply" || action == "restore")
        require(subId >= 0 && iso.matches(Regex("[a-z]{2}")))
        require(operatorCode.matches(Regex("[0-9]{5,6}")))
        validatePort(port)
        check(paired(context)) { "请先在本机完成无线调试配对" }
        val request = LocalRequest.command(context.applicationInfo.sourceDir, action, subId, iso, operatorCode, preset)
        require(request.isNotBlank() && request.none { it.code < 32 })
        val key = AdbKey.load(create = false)
        return onDevice(port, 40_000, "连接") { socket ->
            AdbClient.requestTls(socket)
            withTls(socket, key) { tls -> AdbClient.executeSelected(tls, request) }
        }
    }

    private fun validatePort(port: Int) {
        require(port in 1024..65535) { "请检查系统无线调试页面显示的端口" }
    }

    private fun <T> withTls(socket: Socket, key: AdbKey, block: (SSLSocket) -> T): T {
        check(socket.inetAddress == localhost)
        val tls = key.sslContext().socketFactory.createSocket(
            socket, "127.0.0.1", socket.port, true
        ) as SSLSocket
        return tls.use {
            it.soTimeout = socket.soTimeout
            it.enabledProtocols = arrayOf("TLSv1.3")
            it.startHandshake()
            block(it)
        }
    }

    /** One attempt only, with both a per-read timeout and an overall deadline. */
    private fun <T> onDevice(port: Int, timeout: Int, label: String, block: (Socket) -> T): T {
        val timer = Timer("SimDisguise local timeout", true)
        try {
            return Socket(Proxy.NO_PROXY).use { socket ->
                timer.schedule(object : TimerTask() {
                    override fun run() { runCatching { socket.close() } }
                }, timeout.toLong())
                socket.connect(InetSocketAddress(localhost, port), 4_000)
                socket.soTimeout = timeout
                socket.tcpNoDelay = true
                block(socket)
            }
        } catch (e: SocketTimeoutException) {
            throw IllegalStateException("本机调试超时，请检查" + label + "端口及当前 SIM 状态", e)
        } catch (e: ConnectException) {
            throw IllegalStateException("无法连接本机，请确认无线调试已开启且" + label + "端口正确", e)
        } catch (e: SSLException) {
            throw IllegalStateException("安全连接失败，请核对" + label + "端口，必要时重新配对", e)
        } catch (e: EOFException) {
            throw IllegalStateException("系统关闭了调试连接，请核对" + label + "端口与配对状态", e)
        } finally {
            timer.cancel()
        }
    }
}

/**
 * Small subset of Shizuku's AdbClient, AdbProtocol and AdbMessage.
 * TLS is mandatory. No legacy unauthenticated or interactive session.
 */
private object AdbClient {
    private const val CONNECT = 0x4e584e43
    private const val CLOSE = 0x45534c43
    private const val OKAY = 0x59414b4f
    private const val OPEN = 0x4e45504f
    private const val WRITE = 0x45545257
    private const val START_TLS = 0x534c5453
    private const val VERSION = 0x01000000
    private const val MAX_CHUNK = 4096
    private const val MAX_RESULT = 64 * 1024

    private class Packet(val command: Int, val remote: Int, val local: Int, val data: ByteArray)

    private fun checksum(bytes: ByteArray) = bytes.sumOf { it.toInt() and 255 }

    private fun send(socket: Socket, command: Int, arg0: Int, arg1: Int, text: String? = null) {
        val data = text?.let { (it + '\u0000').toByteArray(Charsets.UTF_8) } ?: ByteArray(0)
        require(data.size <= MAX_CHUNK)
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(arg0).putInt(arg1).putInt(data.size)
            .putInt(checksum(data)).putInt(command.inv())
        val out = socket.getOutputStream()
        out.write(header.array())
        if (data.isNotEmpty()) out.write(data)
        out.flush()
    }

    private fun read(socket: Socket): Packet {
        val input = DataInputStream(socket.getInputStream())
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        input.readFully(header.array())
        val command = header.int
        val remote = header.int
        val local = header.int
        val length = header.int
        val sum = header.int
        check(length in 0..MAX_CHUNK && header.int == command.inv()) { "无线调试响应无效，请检查连接端口" }
        val bytes = ByteArray(length)
        input.readFully(bytes)
        check(sum == checksum(bytes)) { "无线调试数据校验失败" }
        return Packet(command, remote, local, bytes)
    }

    fun requestTls(socket: Socket) {
        send(socket, CONNECT, VERSION, MAX_CHUNK, "host::")
        check(read(socket).command == START_TLS) { "需要已配对的无线调试 TLS 端口" }
        send(socket, START_TLS, VERSION, 0)
    }

    fun executeSelected(tls: SSLSocket, request: String): String {
        check(read(tls).command == CONNECT) { "系统未确认授权，请重新配对" }
        val localId = 1
        send(tls, OPEN, localId, 0, "shell:" + request)
        val ready = read(tls)
        check(ready.command == OKAY && ready.local == localId && ready.remote != 0) {
            "系统未接受本机操作"
        }
        val result = ByteArrayOutputStream()
        while (true) {
            val packet = read(tls)
            check(packet.local == localId && packet.remote == ready.remote) { "调试响应不匹配" }
            when (packet.command) {
                WRITE -> {
                    check(result.size() + packet.data.size <= MAX_RESULT) { "系统响应过长，已终止读取" }
                    result.write(packet.data)
                    send(tls, OKAY, localId, ready.remote)
                }
                CLOSE -> {
                    send(tls, CLOSE, localId, ready.remote)
                    return result.toString("UTF-8").replace("\r\n", "\n")
                }
                else -> error("调试协议返回了未知数据")
            }
        }
    }
}
