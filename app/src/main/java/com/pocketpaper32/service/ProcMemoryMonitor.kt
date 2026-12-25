package com.pocketpaper32.service

import android.os.Build
import java.io.File

data class ProcMemoryStats(
    val pid: Int,
    val vmRssMb: Int,
    val vmSizeMb: Int? = null
)

object ProcMemoryMonitor {

    /**
     * Extracts the OS PID for a child [Process] safely across Android API 26–34.
     * On Android 8–13 (API 26–33), java.lang.Process.pid() does not exist at runtime,
     * so we read UNIXProcess.pid via reflection before attempting Process.pid().
     */
    fun extractPid(process: Process): Int? {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                val pidMethod = Process::class.java.getMethod("pid")
                val value = (pidMethod.invoke(process) as? Long)?.toInt()
                if (value != null && value > 0) return value
            } catch (_: Throwable) {
                // Fall back to field reflection
            }
        }

        val fieldNames = listOf("pid", "handle")
        var clazz: Class<*>? = process.javaClass
        while (clazz != null) {
            for (name in fieldNames) {
                try {
                    val field = clazz.getDeclaredField(name)
                    field.isAccessible = true
                    val raw = field.get(process)
                    val pid = when (raw) {
                        is Int -> raw
                        is Long -> raw.toInt()
                        else -> null
                    }
                    if (pid != null && pid > 0) return pid
                } catch (_: Throwable) {
                    // Try next field / superclass
                }
            }
            clazz = clazz.superclass
        }
        return null
    }

    /**
     * Reads `/proc/{pid}/status` and parses `VmRSS` (and optionally `VmSize`) in megabytes.
     */
    fun readProcessMemory(pid: Int): ProcMemoryStats? {
        if (pid <= 0) return null
        val statusFile = File("/proc/$pid/status")
        if (!statusFile.exists() || !statusFile.canRead()) return null

        return try {
            var vmRssKb: Long? = null
            var vmSizeKb: Long? = null

            statusFile.useLines { lines ->
                for (line in lines) {
                    when {
                        line.startsWith("VmRSS:") -> vmRssKb = parseProcKbValue(line)
                        line.startsWith("VmSize:") -> vmSizeKb = parseProcKbValue(line)
                    }
                    if (vmRssKb != null && vmSizeKb != null) break
                }
            }

            val rss = vmRssKb ?: return null
            ProcMemoryStats(
                pid = pid,
                vmRssMb = (rss / 1024L).toInt().coerceAtLeast(0),
                vmSizeMb = vmSizeKb?.let { (it / 1024L).toInt().coerceAtLeast(0) }
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseProcKbValue(line: String): Long? {
        val digits = line.substringAfter(':').trim()
            .takeWhile { it.isDigit() }
        return digits.toLongOrNull()
    }
}
