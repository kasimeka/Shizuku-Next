package moe.shizuku.manager.manage

import android.os.BatteryManager
import java.util.Locale

/** The battery figures [DeviceInfo] reads, as the words and units the screen shows. */
object BatteryText {

    /** Milli from micro, and units from milli. */
    private const val MILLI = 1000.0

    /** The component names the dump uses, as words: it writes "scrn" and "blue". */
    fun drainLabel(name: String): String =
        when (name) {
            "scrn",
            "screen" -> "Screen"
            "cpu" -> "CPU"
            "blue",
            "bluetooth" -> "Bluetooth"
            "mobile_radio",
            "radio" -> "Mobile radio"
            "gnss" -> "Location"
            "wifi" -> "Wi-Fi"
            "sensors" -> "Sensors"
            "audio" -> "Audio"
            "video" -> "Video"
            "camera" -> "Camera"
            "flashlight" -> "Flashlight"
            "wakelock" -> "Wake locks"
            else -> name.replaceFirstChar { it.uppercase() }.replace('_', ' ')
        }

    /** Volts from millivolts. */
    fun volts(mv: Int?): String = if (mv == null) "—" else String.format(Locale.US, "%.3f V", mv / MILLI)

    /**
     * Milliamps from microamps, with the sign kept: negative is discharging.
     *
     * One decimal, because the readings that matter are small ones - an idle phone on the charger draws a milliamp or
     * three, and rounding those to whole numbers turned them into zero.
     */
    fun amps(ua: Int?): String = if (ua == null) "—" else String.format(Locale.US, "%.1f mA", ua / MILLI)

    /** The battery's status, as words. */
    fun statusText(status: Int?): String =
        when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            else -> "—"
        }

    /** The platform's health flag, which is a verdict rather than a number. */
    fun healthText(health: Int?): String =
        when (health) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
            else -> "—"
        }

    /** Where the charge is coming from, or none. */
    fun plugText(plugged: Int?): String =
        when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> "Not plugged in"
        }
}
