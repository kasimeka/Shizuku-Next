package moe.shizuku.manager.manage

import java.util.Locale

/** The rest of the device's figures, as the screen shows them. */
object DeviceInfoText {

    private const val MB_PER_GB = 1024.0
    private const val PERCENT = 100

    /** The one, five and fifteen minute load averages. */
    private const val LOAD_FIGURES = 3

    /** Load averages as "1.51 / 0.51 / 0.10", the one, five and fifteen minute figures. */
    fun loadAverage(load: List<Double>): String =
        if (load.size < LOAD_FIGURES) "—"
        else
            load.take(LOAD_FIGURES).joinToString(" / ") {
                String.format(Locale.US, "%.2f", it)
            }

    /** Uptime as "3 d 4 h 12 m", which is how somebody reads it. */
    fun uptime(millis: Long): String {
        val minutes = millis / 60_000
        val days = minutes / (60 * 24)
        val hours = minutes % (60 * 24) / 60
        val mins = minutes % 60
        return buildString {
            if (days > 0) append("$days d ")
            if (days > 0 || hours > 0) append("$hours h ")
            append("$mins m")
        }
    }

    /** Megabytes as gigabytes, for the figures that read better that way. */
    fun gigabytes(mb: Int?): String = if (mb == null) "—" else String.format(Locale.US, "%.1f GB", mb / MB_PER_GB)

    /** How full something is, as a percentage, or null when the whole is unknown. */
    fun percent(part: Int?, whole: Int?): Int? =
        if (part == null || whole == null || whole <= 0) null
        else (part.toLong() * PERCENT / whole).toInt().coerceIn(0, PERCENT)

    /** Degrees, one decimal. */
    fun celsius(t: Double?): String = if (t == null) "—" else String.format(Locale.US, "%.1f °C", t)

    /**
     * A thermal zone's name as a label: the kernel writes them lowercase and hyphenated, and `gpuss-0` reads better as
     * `GPUSS-0`.
     */
    fun thermalLabel(name: String): String = name.uppercase(Locale.US)

    /** A process's share of the CPU, one decimal. */
    fun percentText(percent: Double): String = String.format(Locale.US, "%.1f%%", percent)
}
