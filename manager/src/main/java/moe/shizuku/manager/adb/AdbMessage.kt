package moe.shizuku.manager.adb

import java.nio.ByteBuffer
import java.nio.ByteOrder
import moe.shizuku.manager.adb.AdbProtocol.A_AUTH
import moe.shizuku.manager.adb.AdbProtocol.A_CLSE
import moe.shizuku.manager.adb.AdbProtocol.A_CNXN
import moe.shizuku.manager.adb.AdbProtocol.A_OKAY
import moe.shizuku.manager.adb.AdbProtocol.A_OPEN
import moe.shizuku.manager.adb.AdbProtocol.A_STLS
import moe.shizuku.manager.adb.AdbProtocol.A_SYNC
import moe.shizuku.manager.adb.AdbProtocol.A_WRTE

class AdbMessage(val command: Int, val arg0: Int, private val arg1: Int, val data: ByteArray?) {

    constructor(
        command: Int,
        arg0: Int,
        arg1: Int,
        data: String,
    ) : this(command, arg0, arg1, "$data\u0000".toByteArray())

    val dataLength = data?.size ?: 0

    /** What adbd calls the data's crc32, which is the sum of its bytes. */
    private val dataCrc32 = data?.sumOf { it.toInt() and 0xFF } ?: 0

    private val magic = command.inv()

    /** Whether the header fields read off the wire agree with the message they came with. */
    fun matchesHeader(dataLength: Int, dataCrc32: Int, magic: Int): Boolean =
        magic == this.magic && (dataLength == 0 || dataCrc32 == this.dataCrc32)

    fun toByteArray(): ByteArray =
        ByteBuffer.allocate(HEADER_LENGTH + dataLength)
            .apply {
                order(ByteOrder.LITTLE_ENDIAN)
                putInt(command)
                putInt(arg0)
                putInt(arg1)
                putInt(dataLength)
                putInt(dataCrc32)
                putInt(magic)
                if (data != null) {
                    put(data)
                }
            }
            .array()

    override fun toString(): String = "AdbMessage(${toStringShort()})"

    fun toStringShort(): String {
        val commandString =
            when (command) {
                A_SYNC -> "A_SYNC"
                A_CNXN -> "A_CNXN"
                A_AUTH -> "A_AUTH"
                A_OPEN -> "A_OPEN"
                A_OKAY -> "A_OKAY"
                A_CLSE -> "A_CLSE"
                A_WRTE -> "A_WRTE"
                A_STLS -> "A_STLS"
                else -> command.toString()
            }
        return "command=$commandString, arg0=$arg0, arg1=$arg1, data_length=$dataLength, data_crc32=$dataCrc32, magic=$magic, data=${data?.contentToString()}"
    }

    companion object {
        const val HEADER_LENGTH = 24
    }
}
