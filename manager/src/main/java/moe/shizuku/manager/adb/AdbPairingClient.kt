package moe.shizuku.manager.adb

import android.util.Log
import com.android.org.conscrypt.Conscrypt
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLSocket
import moe.shizuku.manager.BuildConfig

private const val TAG = "AdbPairClient"

private const val CURRENT_KEY_HEADER_VERSION = 1.toByte()
private const val MIN_SUPPORTED_KEY_HEADER_VERSION = 1.toByte()
private const val MAX_SUPPORTED_KEY_HEADER_VERSION = 1.toByte()
private const val MAX_PEER_INFO_SIZE = 8192
private const val MAX_PAYLOAD_SIZE = MAX_PEER_INFO_SIZE * 2

private const val EXPORTED_KEY_LABEL = "adb-label\u0000"
private const val EXPORTED_KEY_SIZE = 64

private const val PAIRING_PACKET_HEADER_SIZE = 6

private const val PEER_INFO_ADB_RSA_PUB_KEY = 0.toByte()

private class PeerInfo(private val type: Byte, data: ByteArray) {

    private val data = ByteArray(MAX_PEER_INFO_SIZE - 1)

    init {
        data.copyInto(this.data, 0, 0, data.size.coerceAtMost(MAX_PEER_INFO_SIZE - 1))
    }

    fun writeTo(buffer: ByteBuffer) {
        buffer.run {
            put(type)
            put(data)
        }

        if (BuildConfig.DEBUG) Log.d(TAG, "write PeerInfo ${toStringShort()}")
    }

    override fun toString(): String = "PeerInfo(${toStringShort()})"

    fun toStringShort(): String = "type=$type, data=${data.contentToString()}"

    companion object {

        fun readFrom(buffer: ByteBuffer): PeerInfo {
            val type = buffer.get()
            val data = ByteArray(MAX_PEER_INFO_SIZE - 1)
            buffer.get(data)
            return PeerInfo(type, data)
        }
    }
}

private class PairingPacketHeader(private val version: Byte, val type: Byte, val payload: Int) {

    enum class Type(val value: Byte) {
        SPAKE2_MSG(0.toByte()),
        PEER_INFO(1.toByte()),
    }

    fun writeTo(buffer: ByteBuffer) {
        buffer.run {
            put(version)
            put(type)
            putInt(payload)
        }

        if (BuildConfig.DEBUG) Log.d(TAG, "write PairingPacketHeader ${toStringShort()}")
    }

    /** What makes this header unusable, or null when it is a header this client can read on from. */
    fun problem(): String? =
        when {
            version !in MIN_SUPPORTED_KEY_HEADER_VERSION..MAX_SUPPORTED_KEY_HEADER_VERSION ->
                "PairingPacketHeader version mismatch (us=$CURRENT_KEY_HEADER_VERSION them=$version)"
            type != Type.SPAKE2_MSG.value && type != Type.PEER_INFO.value -> "Unknown PairingPacket type=$type"
            payload !in 1..MAX_PAYLOAD_SIZE -> "header payload not within a safe payload size (size=$payload)"
            else -> null
        }

    override fun toString(): String = "PairingPacketHeader(${toStringShort()})"

    fun toStringShort(): String = "version=${version.toInt()}, type=${type.toInt()}, payload=$payload"

    companion object {

        fun readFrom(buffer: ByteBuffer): PairingPacketHeader? {
            val header = PairingPacketHeader(buffer.get(), buffer.get(), buffer.int)
            val problem = header.problem()
            if (problem != null) {
                Log.e(TAG, problem)
                return null
            }
            if (BuildConfig.DEBUG) Log.d(TAG, "read PairingPacketHeader ${header.toStringShort()}")
            return header
        }
    }
}

private class PairingContext private constructor(private val nativePtr: Long) {

    val msg: ByteArray = nativeMsg(nativePtr)

    fun initCipher(theirMsg: ByteArray) = nativeInitCipher(nativePtr, theirMsg)

    fun encrypt(input: ByteArray) = nativeEncrypt(nativePtr, input)

    fun decrypt(input: ByteArray) = nativeDecrypt(nativePtr, input)

    fun destroy() = nativeDestroy(nativePtr)

    private external fun nativeMsg(nativePtr: Long): ByteArray

    private external fun nativeInitCipher(nativePtr: Long, theirMsg: ByteArray): Boolean

    private external fun nativeEncrypt(nativePtr: Long, inbuf: ByteArray): ByteArray?

    private external fun nativeDecrypt(nativePtr: Long, inbuf: ByteArray): ByteArray?

    private external fun nativeDestroy(nativePtr: Long)

    companion object {

        fun create(password: ByteArray): PairingContext? {
            val nativePtr = nativeConstructor(true, password)
            return if (nativePtr != 0L) PairingContext(nativePtr) else null
        }

        @JvmStatic private external fun nativeConstructor(isClient: Boolean, password: ByteArray): Long
    }
}

class AdbPairingClient(
    private val host: String,
    private val port: Int,
    private val pairCode: String,
    private val key: AdbKey,
) : Closeable {

    private var socket: Socket? = null
    private var sslSocket: SSLSocket? = null
    private lateinit var inputStream: DataInputStream
    private lateinit var outputStream: DataOutputStream

    private val peerInfo = PeerInfo(PEER_INFO_ADB_RSA_PUB_KEY, key.adbPublicKey)
    private var pairingContext: PairingContext? = null

    fun start(): Boolean {
        val context = setupTlsConnection()
        return doExchangeMsgs(context) && doExchangePeerInfo(context)
    }

    private fun setupTlsConnection(): PairingContext {
        val socket = Socket(host, port)
        this.socket = socket
        socket.tcpNoDelay = true

        val sslSocket = key.sslContext.socketFactory.createSocket(socket, host, port, true) as SSLSocket
        this.sslSocket = sslSocket
        sslSocket.startHandshake()
        if (BuildConfig.DEBUG) Log.d(TAG, "Handshake succeeded.")

        inputStream = DataInputStream(sslSocket.inputStream)
        outputStream = DataOutputStream(sslSocket.outputStream)

        val keyMaterial = Conscrypt.exportKeyingMaterial(sslSocket, EXPORTED_KEY_LABEL, null, EXPORTED_KEY_SIZE)
        val pairingContext =
            checkNotNull(PairingContext.create(pairCode.toByteArray() + keyMaterial)) {
                "Unable to create PairingContext."
            }
        this.pairingContext = pairingContext
        return pairingContext
    }

    private fun createHeader(type: PairingPacketHeader.Type, payloadSize: Int): PairingPacketHeader =
        PairingPacketHeader(CURRENT_KEY_HEADER_VERSION, type.value, payloadSize)

    private fun readHeader(): PairingPacketHeader? {
        val bytes = ByteArray(PAIRING_PACKET_HEADER_SIZE)
        inputStream.readFully(bytes)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return PairingPacketHeader.readFrom(buffer)
    }

    private fun writeHeader(header: PairingPacketHeader, payload: ByteArray) {
        val buffer = ByteBuffer.allocate(PAIRING_PACKET_HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
        header.writeTo(buffer)

        outputStream.write(buffer.array())
        outputStream.write(payload)
        if (BuildConfig.DEBUG) Log.d(TAG, "write payload, size=${payload.size}")
    }

    /** The payload of the next packet, or null when its header is unusable or not of the [expected] type. */
    private fun readPayload(expected: PairingPacketHeader.Type): ByteArray? {
        val header = readHeader()?.takeIf { it.type == expected.value } ?: return null
        return ByteArray(header.payload).also { inputStream.readFully(it) }
    }

    private fun doExchangeMsgs(context: PairingContext): Boolean {
        writeHeader(createHeader(PairingPacketHeader.Type.SPAKE2_MSG, context.msg.size), context.msg)
        val theirMessage = readPayload(PairingPacketHeader.Type.SPAKE2_MSG) ?: return false
        return context.initCipher(theirMessage)
    }

    private fun doExchangePeerInfo(context: PairingContext): Boolean {
        val ourInfo = context.encrypt(peerInfoBytes()) ?: return false
        writeHeader(createHeader(PairingPacketHeader.Type.PEER_INFO, ourInfo.size), ourInfo)

        val decrypted =
            readPayload(PairingPacketHeader.Type.PEER_INFO)?.let {
                context.decrypt(it) ?: throw AdbInvalidPairingCodeException()
            } ?: return false
        val valid = decrypted.size == MAX_PEER_INFO_SIZE
        if (valid) {
            if (BuildConfig.DEBUG) Log.d(TAG, PeerInfo.readFrom(ByteBuffer.wrap(decrypted)).toString())
        } else {
            Log.e(TAG, "Got size=${decrypted.size} PeerInfo.size=$MAX_PEER_INFO_SIZE")
        }
        return valid
    }

    private fun peerInfoBytes(): ByteArray =
        ByteBuffer.allocate(MAX_PEER_INFO_SIZE).order(ByteOrder.BIG_ENDIAN).also(peerInfo::writeTo).array()

    /** Closes the TLS socket, which closes the socket under it, and frees the native pairing state. */
    override fun close() {
        sslSocket?.let(::closeQuietly)
        socket?.let(::closeQuietly)
        pairingContext?.destroy()
    }

    private companion object {
        init {
            System.loadLibrary("adb")
        }
    }
}
