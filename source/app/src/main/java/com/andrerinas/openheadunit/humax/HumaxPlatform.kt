package com.andrerinas.openheadunit.humax

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * HUMAX（悦达起亚 K5 凯酷等 HKMC 车型）平台探测 + VHAL 只读 + 日夜判定。
 *
 * 移植自 kiaplay 的 KiaVehiclePlatform / KiaVhalReader / KiaVhalTool（GPL-3.0），
 * 本项目以 AGPL-3.0 发布（见仓库 LICENSE），保留此署名。
 *
 * M4 全部只读：不写任何 VHAL 属性。所有 HUMAX 专属行为先过 [detected]，
 * 非 HUMAX 车机零影响。
 */
object HumaxPlatform {

    /** 日夜传感器 VHAL 属性（1 = 夜）。 */
    const val PROP_NIGHT_MODE = 557862913

    /** 自动灯光 VHAL 属性（0 DEFAULT / 1 DEACTIVATED / 2 ACTIVATE 视为暗 / 3 INVALID）。 */
    const val PROP_AUTO_LIGHT_MODE = 557858819

    private const val DISPLAY_MODE_TYPE = "android.extension.car.DISPLAY_MODE_TYPE"
    private const val VHAL_PROP_GET = "/vendor/bin/vhal_prop_get"
    private val VALUE = Regex("""value\s*=\s*\[\s*(-?\d+(?:\.\d+)?)\s*]""")

    /** 只有文档化的 Humax/HKMC 固件才启用厂商按键与外观策略。 */
    fun detected(): Boolean = File("/vendor/bin/vhal_prop_set").exists() &&
        (Build.MANUFACTURER.contains("humax", true) ||
            runCatching {
                Class.forName(
                    "android.extension.car.CarSensorManagerEx",
                    false,
                    HumaxPlatform::class.java.classLoader,
                )
            }.isSuccess)

    /**
     * 当前是否夜间；null = 读不到/无效，调用方保留 Android 自身外观策略，不乱翻。
     * 偏好为固定白天/夜间时不读 VHAL（省两次 exec）。
     */
    fun night(context: Context): Boolean? {
        if (!detected()) return null
        val preference = runCatching {
            Settings.System.getInt(context.contentResolver, DISPLAY_MODE_TYPE, 0)
        }.getOrDefault(0)
        if (preference == 1) return false
        if (preference == 2) return true
        return nightValue(preference, readInt(PROP_NIGHT_MODE), readInt(PROP_AUTO_LIGHT_MODE))
    }

    /** 纯判定函数：preference 0 自动 / 1 白天 / 2 夜间（Settings.System 的 DISPLAY_MODE_TYPE）。 */
    internal fun nightValue(preference: Int, sensor: Int?, autoLight: Int?): Boolean? =
        when (preference) {
            1 -> false
            2 -> true
            0 -> when {
                sensor == 1 || autoLight == 2 -> true
                sensor == 0 && autoLight in listOf(0, 1) -> false
                else -> null // 读不到/无效 → null，不要把"读不到"当 0（白天）
            }
            else -> null
        }

    /**
     * 读一次 VHAL 整数属性；读不到返回 null。
     *
     * 工具直接链接 automotive vehicle HIDL、走 VHAL，不经过 CarService；
     * SELinux 可能拒绝普通 APK exec，先直连、失败退 `su -c`（参数逐个单引号转义，
     * 不拼用户输入）。执行有界：超时 800ms、输出上限 16KB，绝不在 UI/USB 线程调用。
     */
    fun readInt(property: Int, area: Int = 0): Int? {
        if (!File(VHAL_PROP_GET).exists()) return null
        val output = execute(VHAL_PROP_GET, property.toString(), area.toString())?.output
            ?.takeIf { VALUE.containsMatchIn(it) } ?: return null
        return VALUE.find(output)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt()
    }

    private data class ToolResult(val exitCode: Int, val output: String)

    private fun execute(tool: String, vararg values: String): ToolResult? {
        if (!File(tool).isFile) return null
        val args = listOf(tool) + values
        val direct = runBounded(args)
        if (direct?.exitCode == 0) return direct
        // No user text can become shell syntax. Root is a firmware-dependent fallback only.
        val command = args.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
        return runBounded(listOf("su", "-c", command))?.takeIf { it.exitCode == 0 }
    }

    /** Bounded tool execution: a stalled HAL must never stall a session. */
    private fun runBounded(arguments: List<String>, timeoutMillis: Long = 800): ToolResult? {
        require(timeoutMillis in 1..5_000)
        var process: Process? = null
        return try {
            process = ProcessBuilder(arguments).redirectErrorStream(true).start()
            val input = process.inputStream
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(2048)
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            fun drain() {
                while (input.available() > 0) {
                    val count = input.read(buffer, 0, minOf(buffer.size, input.available()))
                    if (count <= 0) break
                    if (bytes.size() + count > 16_384) throw IllegalStateException("VHAL output too large")
                    bytes.write(buffer, 0, count)
                }
            }
            while (true) {
                drain()
                val code = try {
                    process.exitValue()
                } catch (_: IllegalThreadStateException) {
                    null
                }
                if (code != null) {
                    drain()
                    return ToolResult(code, bytes.toString("UTF-8"))
                }
                if (System.nanoTime() >= deadline || Thread.currentThread().isInterrupted) return null
                Thread.sleep(10)
            }
            @Suppress("UNREACHABLE_CODE") null
        } catch (_: Exception) {
            null
        } finally {
            process?.destroy()
            runCatching { process?.inputStream?.close() }
        }
    }
}
