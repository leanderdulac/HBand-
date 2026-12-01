package com.example.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local, PHI-free record of why the app process ended, so field crashes can be read on the
 * device (Configurações → Diagnóstico) without Crashlytics or adb.
 *
 * - Uncaught exceptions: class, short message and top frames are written to app-private
 *   storage, then the previous handler runs (the app still crashes as before).
 * - Exceptions swallowed by the BLE scope handler are kept too, marked "tratada".
 * - Android 11+: the system's own exit reasons (crash, ANR, native crash, memory, etc.).
 */
object AppExitJournal {
    private const val TAG = "AppExitJournal"
    private const val DIR = "diagnostics"
    private const val CRASH_FILE = "last_uncaught.txt"
    private const val HANDLED_FILE = "handled.txt"
    private const val MAX_HANDLED_BYTES = 8_000
    private const val MAX_FRAMES = 12
    private const val MAX_MESSAGE = 160

    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext ?: context
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                file(appContext, CRASH_FILE).writeText(format(appContext, "falha", thread.name, error))
            }
            if (previous != null) previous.uncaughtException(thread, error)
        }
    }

    fun recordHandled(context: Context, error: Throwable) {
        runCatching {
            val target = file(context, HANDLED_FILE)
            val entry = format(context, "tratada", Thread.currentThread().name, error)
            val existing = if (target.exists()) target.readText() else ""
            target.writeText((existing + entry).takeLast(MAX_HANDLED_BYTES))
        }.onFailure { Log.w(TAG, "Não foi possível registrar a falha tratada.", it) }
    }

    /** Human-readable lines for the diagnostics card, newest first. */
    fun summary(context: Context, maxSystemExits: Int = 6): List<String> {
        val lines = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val am = context.getSystemService(ActivityManager::class.java)
                am?.getHistoricalProcessExitReasons(context.packageName, 0, maxSystemExits)
                    ?.forEach { info -> lines += describe(info) }
            }
        }
        runCatching {
            val crash = file(context, CRASH_FILE)
            if (crash.exists()) lines += "Última falha registrada pelo app:\n" + crash.readText().trim()
        }
        runCatching {
            val handled = file(context, HANDLED_FILE)
            if (handled.exists()) {
                val last = handled.readText().trim().split("\n\n").lastOrNull()
                if (!last.isNullOrBlank()) lines += "Última falha contida (o app seguiu):\n$last"
            }
        }
        return lines
    }

    internal fun reasonLabel(reason: Int): String = when (reason) {
        4 -> "falha (crash)" // REASON_CRASH
        5 -> "falha nativa" // REASON_CRASH_NATIVE
        6 -> "ANR (travou)" // REASON_ANR
        3 -> "pouca memória" // REASON_LOW_MEMORY
        2 -> "sinal do sistema" // REASON_SIGNALED
        1 -> "saiu sozinho" // REASON_EXIT_SELF
        10 -> "fechado pelo usuário" // REASON_USER_REQUESTED
        11 -> "usuário parou o app" // REASON_USER_STOPPED
        12 -> "dependência morreu" // REASON_DEPENDENCY_DIED
        13 -> "outro motivo" // REASON_OTHER
        9 -> "excesso de recursos" // REASON_EXCESSIVE_RESOURCE_USAGE
        7 -> "erro de inicialização" // REASON_INITIALIZATION_FAILURE
        8 -> "permissão alterada" // REASON_PERMISSION_CHANGE
        14 -> "app congelado" // REASON_FREEZER
        15 -> "pacote apagado/atualizado" // REASON_PACKAGE_STATE_CHANGE
        16 -> "pacote atualizado" // REASON_PACKAGE_UPDATED
        else -> "motivo $reason"
    }

    internal fun formatThrowable(error: Throwable, packagePrefix: String = "com.example"): String {
        val out = StringBuilder()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 3) {
            if (depth > 0) out.append("causa: ")
            out.append(current.javaClass.name)
            current.message?.take(MAX_MESSAGE)?.let { out.append(": ").append(it.replace('\n', ' ')) }
            out.append('\n')
            val frames = current.stackTrace
            frames.take(MAX_FRAMES).forEach { out.append("  at ").append(it).append('\n') }
            frames.drop(MAX_FRAMES).firstOrNull { it.className.startsWith(packagePrefix) }
                ?.let { out.append("  … at ").append(it).append('\n') }
            current = current.cause?.takeIf { it !== current }
            depth++
        }
        return out.toString()
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun describe(info: ApplicationExitInfo): String {
        val whenText = stamp(info.timestamp)
        val desc = info.description?.take(MAX_MESSAGE)?.let { " — $it" }.orEmpty()
        val importance = if (info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) " (em uso)" else ""
        return "$whenText: ${reasonLabel(info.reason)}$importance$desc"
    }

    private fun format(context: Context, kind: String, thread: String, error: Throwable): String {
        val version = runCatching {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            "${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()})"
        }.getOrDefault("?")
        return "${stamp(System.currentTimeMillis())} [$kind] v$version Android ${Build.VERSION.RELEASE} " +
            "${Build.MANUFACTURER} ${Build.MODEL} thread=$thread\n" + formatThrowable(error) + "\n"
    }

    private fun stamp(millis: Long): String =
        SimpleDateFormat("dd/MM HH:mm:ss", Locale.forLanguageTag("pt-BR")).format(Date(millis))

    private fun file(context: Context, name: String): File =
        File(context.filesDir, DIR).apply { mkdirs() }.resolve(name)
}
