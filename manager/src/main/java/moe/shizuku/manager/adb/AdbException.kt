package moe.shizuku.manager.adb

open class AdbException(cause: Throwable? = null) : Exception(cause)

class AdbInvalidPairingCodeException : AdbException()

class AdbKeyException(cause: Throwable) : AdbException(cause)
