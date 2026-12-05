package moe.shizuku.manager.adb

import android.util.Log
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLSocket
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.adb.AdbProtocol.ADB_AUTH_RSAPUBLICKEY
import moe.shizuku.manager.adb.AdbProtocol.ADB_AUTH_SIGNATURE
import moe.shizuku.manager.adb.AdbProtocol.ADB_AUTH_TOKEN
import moe.shizuku.manager.adb.AdbProtocol.A_AUTH
import moe.shizuku.manager.adb.AdbProtocol.A_CLSE
import moe.shizuku.manager.adb.AdbProtocol.A_CNXN
import moe.shizuku.manager.adb.AdbProtocol.A_MAXDATA
import moe.shizuku.manager.adb.AdbProtocol.A_OKAY
import moe.shizuku.manager.adb.AdbProtocol.A_OPEN
import moe.shizuku.manager.adb.AdbProtocol.A_STLS
import moe.shizuku.manager.adb.AdbProtocol.A_STLS_VERSION
import moe.shizuku.manager.adb.AdbProtocol.A_VERSION
import moe.shizuku.manager.adb.AdbProtocol.A_WRTE

private const val TAG = "AdbClient"

private const val CONNECT_TIMEOUT_MS = 5000

/** The id this client gives the one stream it opens per command. */
private const val LOCAL_ID = 1

class AdbClient(private val host: String, private val port: Int, private val key: AdbKey) : Closeable {

    private val socket = Socket()
    private var tlsSocket: SSLSocket? = null

    private lateinit var inputStream: DataInputStream
    private lateinit var outputStream: DataOutputStream

    fun connect() {
        socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        socket.tcpNoDelay = true
        inputStream = DataInputStream(socket.getInputStream())
        outputStream = DataOutputStream(socket.getOutputStream())

        write(A_CNXN, A_VERSION, A_MAXDATA, "host::")

        var message = read()
        if (message.command == A_STLS) {
            write(A_STLS, A_STLS_VERSION, 0)

            val tls = key.sslContext.socketFactory.createSocket(socket, host, port, true) as SSLSocket
            tlsSocket = tls
            tls.startHandshake()
            if (BuildConfig.DEBUG) Log.d(TAG, "Handshake succeeded.")

            inputStream = DataInputStream(tls.inputStream)
            outputStream = DataOutputStream(tls.outputStream)

            message = read()
        } else if (message.command == A_AUTH) {
            if (message.arg0 != ADB_AUTH_TOKEN) error("not A_AUTH ADB_AUTH_TOKEN")
            write(A_AUTH, ADB_AUTH_SIGNATURE, 0, key.sign(message.data))

            message = read()
            if (message.command != A_CNXN) {
                write(A_AUTH, ADB_AUTH_RSAPUBLICKEY, 0, key.adbPublicKey)
                message = read()
            }
        }

        if (message.command != A_CNXN) error("not A_CNXN")
    }

    fun command(cmd: String, listener: ((ByteArray) -> Unit)? = null) {
        write(A_OPEN, LOCAL_ID, 0, cmd)

        val message = read()
        when (message.command) {
            A_OKAY -> relayUntilClosed(listener)
            A_CLSE -> write(A_CLSE, LOCAL_ID, message.arg0)
            else -> error("not A_OKAY or A_CLSE")
        }
    }

    /** Hands each write on the open stream to [listener] until adbd closes the stream. */
    private fun relayUntilClosed(listener: ((ByteArray) -> Unit)?) {
        while (true) {
            val message = read()
            val remoteId = message.arg0
            when (message.command) {
                A_WRTE -> {
                    if (message.dataLength > 0) {
                        listener?.invoke(message.data!!)
                    }
                    write(A_OKAY, LOCAL_ID, remoteId)
                }
                A_CLSE -> {
                    write(A_CLSE, LOCAL_ID, remoteId)
                    return
                }
                else -> error("not A_WRTE or A_CLSE")
            }
        }
    }

    private fun write(command: Int, arg0: Int, arg1: Int, data: ByteArray? = null) =
        write(AdbMessage(command, arg0, arg1, data))

    private fun write(command: Int, arg0: Int, arg1: Int, data: String) = write(AdbMessage(command, arg0, arg1, data))

    private fun write(message: AdbMessage) {
        outputStream.write(message.toByteArray())
        outputStream.flush()
        if (BuildConfig.DEBUG) Log.d(TAG, "write ${message.toStringShort()}")
    }

    private fun read(): AdbMessage {
        val buffer = ByteBuffer.allocate(AdbMessage.HEADER_LENGTH).order(ByteOrder.LITTLE_ENDIAN)

        inputStream.readFully(buffer.array(), 0, AdbMessage.HEADER_LENGTH)

        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val dataLength = buffer.int
        val checksum = buffer.int
        val magic = buffer.int
        val data =
            if (dataLength >= 0) {
                ByteArray(dataLength).also { inputStream.readFully(it, 0, dataLength) }
            } else {
                null
            }
        val message = AdbMessage(command, arg0, arg1, data)
        require(message.matchesHeader(dataLength, checksum, magic)) {
            "bad message ${message.toStringShort()} (data_length=$dataLength, data_crc32=$checksum, magic=$magic)"
        }
        if (BuildConfig.DEBUG) Log.d(TAG, "read ${message.toStringShort()}")
        return message
    }

    /** Closes the socket, and with it the streams and the TLS layer over it, in the order the connection made them. */
    override fun close() {
        closeQuietly(socket)
        tlsSocket?.let(::closeQuietly)
    }
}

/** Closes [closeable], for a connection being dropped: one that fails to close leaves nothing more to do. */
internal fun closeQuietly(closeable: Closeable) {
    try {
        closeable.close()
    } catch (e: IOException) {
        Log.w(TAG, "Closing the connection failed", e)
    }
}
