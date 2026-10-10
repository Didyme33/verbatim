package com.didyme.verbatim.bench

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File

/** Mesures sur l'appareil : mémoire du processus, état thermique, description du matériel. */
class DeviceProbe(private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)

    /** Mémoire résidente du processus (Mo), lue dans /proc/self/status. */
    fun rssMb(): Double = status("VmRSS")

    private fun status(key: String): Double =
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("$key:") }
            ?.split(Regex("\\s+"))?.getOrNull(1)?.toDoubleOrNull()?.div(1024) ?: 0.0

    /** 0 = aucun ; 1 léger ; 2 modéré ; 3 sévère ; 4+ critique (PowerManager.THERMAL_STATUS_*). */
    fun thermalStatus(): Int = power.currentThermalStatus

    /** Marge avant bridage thermique : 1,0 = seuil atteint (NaN si non pris en charge). */
    fun thermalHeadroom(): Float = if (Build.VERSION.SDK_INT >= 30) power.getThermalHeadroom(0) else Float.NaN

    fun describe(): String {
        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
        val freqs = (0 until Runtime.getRuntime().availableProcessors()).map { cpu ->
            File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").takeIf { it.canRead() }
                ?.readText()?.trim()?.toLongOrNull()?.let { it / 1000 } ?: 0
        }
        val clusters = freqs.groupingBy { it }.eachCount().entries.sortedBy { it.key }
            .joinToString(" + ") { "${it.value}×${it.key} MHz" }
        return buildString {
            appendLine("Appareil : ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) — SoC $soc")
            appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) — ${Build.DISPLAY}")
            appendLine("CPU : $clusters — ABI ${Build.SUPPORTED_ABIS.joinToString()}")
            append("RAM : %.1f Go (dispo %.1f Go)".format(mem.totalMem / 1e9, mem.availMem / 1e9))
        }
    }
}
