package com.g20.gamingboost

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.Display
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Toda a lógica que realmente age no aparelho. */
object Booster {
    const val ROBLOX = "com.roblox.client"
    const val DISCORD = "com.discord"
    private const val NIL = "\u0000"
    private const val PEAK = "peak_refresh_rate"
    private const val MIN = "min_refresh_rate"
    private const val AMC = "activity_manager_constants"
    private val ANIM = arrayOf(
        Settings.Global.WINDOW_ANIMATION_SCALE,
        Settings.Global.TRANSITION_ANIMATION_SCALE,
        Settings.Global.ANIMATOR_DURATION_SCALE
    )
    // Nunca fechar: serviços do Google/WebView/teclado (fechar só causa travada e reinício em loop)
    private val NEVER = arrayOf(
        "com.google.android.gms", "com.google.android.gsf", "com.android.vending",
        "com.google.android.webview", "com.google.android.trichromelibrary",
        "com.google.android.inputmethod"
    )

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("boost", Context.MODE_PRIVATE)

    fun canWriteSystem(c: Context) = Settings.System.canWrite(c)
    fun hasSecure(c: Context) =
        c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    fun hasDnd(c: Context): Boolean =
        (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).isNotificationPolicyAccessGranted

    // ---------- 1) Liberar RAM: fecha processos em segundo plano ----------

    fun isKillable(a: ApplicationInfo): Boolean {
        if (NEVER.any { a.packageName.startsWith(it) }) return false
        val system = (a.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val updated = (a.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        return !system || updated // apps instalados pelo usuário (e apps de sistema atualizados: Chrome, YouTube...)
    }

    fun protectedSet(c: Context): Set<String> {
        val s = HashSet<String>()
        s.add(ROBLOX); s.add(DISCORD); s.add(c.packageName)
        s.addAll(prefs(c).getStringSet("protected", emptySet()) ?: emptySet())
        try {
            c.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
            )?.activityInfo?.packageName?.let { s.add(it) }
            Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/')?.let { s.add(it) }
            Telephony.Sms.getDefaultSmsPackage(c)?.let { s.add(it) }
            (c.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).defaultDialerPackage?.let { s.add(it) }
        } catch (_: Exception) {}
        return s
    }

    /** Pede ao Android para encerrar os processos em segundo plano. Não mexe em apps em primeiro plano nem com serviço em primeiro plano (ex.: Discord em chamada de voz). */
    fun clean(c: Context): Int {
        val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val keep = protectedSet(c)
        var n = 0
        for (a in c.packageManager.getInstalledApplications(0)) {
            if (a.packageName in keep || !isKillable(a)) continue
            if ((a.flags and ApplicationInfo.FLAG_STOPPED) != 0) continue
            try { am.killBackgroundProcesses(a.packageName); n++ } catch (_: Exception) {}
        }
        return n
    }

    /** Limpa, mede quanto a RAM livre subiu e guarda o resultado. Chamar fora da thread principal. */
    fun cleanReport(c: Context) {
        try {
            val before = memInfo(c).availMem
            val n = clean(c)
            Thread.sleep(2000)
            val gain = ((memInfo(c).availMem - before) shr 20).coerceAtLeast(0)
            val t = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            val line = "$t — $n apps fechados, +$gain MB de RAM livre"
            prefs(c).edit().putString("last_clean", line).apply()
            addHistory(c, line)
        } catch (_: Exception) {}
    }

    /** Guarda as últimas 8 limpezas. */
    fun addHistory(c: Context, line: String) {
        val p = prefs(c)
        val old = (p.getString("hist", "") ?: "").split('\n').filter { it.isNotBlank() }
        p.edit().putString("hist", (listOf(line) + old).take(8).joinToString("\n")).apply()
    }

    // ---------- 2) Ajustes do sistema (com backup e restauração) ----------

    private fun s(v: String?) = v ?: NIL
    private fun orig(p: SharedPreferences, k: String): String? = p.getString(k, NIL).takeIf { it != NIL }

    /** hz: 60 ou 90 fixa a tela; qualquer outro valor devolve o modo automático. */
    private fun setHz(c: Context, p: SharedPreferences, hz: Int): String {
        val cr = c.contentResolver
        return if (hz == 60 || hz == 90) {
            Settings.System.putFloat(cr, PEAK, hz.toFloat())
            Settings.System.putFloat(cr, MIN, hz.toFloat())
            val ok = Settings.System.getFloat(cr, PEAK, -1f) == hz.toFloat()
            if (ok) "Tela fixada em $hz Hz: gravado" else "Tela $hz Hz: o sistema recusou"
        } else {
            Settings.System.putString(cr, PEAK, orig(p, "o_peak") ?: "90.0")
            Settings.System.putString(cr, MIN, orig(p, "o_min") ?: "0.0")
            "Tela em modo automático"
        }
    }

    fun applyTweaks(c: Context) {
        val p = prefs(c); val cr = c.contentResolver; val log = ArrayList<String>()

        if (canWriteSystem(c)) {
            try {
                if (!p.getBoolean("tw_sys", false)) {
                    p.edit()
                        .putString("o_peak", s(Settings.System.getString(cr, PEAK)))
                        .putString("o_min", s(Settings.System.getString(cr, MIN)))
                        .putString("o_bm", s(Settings.System.getString(cr, Settings.System.SCREEN_BRIGHTNESS_MODE)))
                        .putString("o_br", s(Settings.System.getString(cr, Settings.System.SCREEN_BRIGHTNESS)))
                        .putBoolean("tw_sys", true).commit()
                }
                log.add(setHz(c, p, p.getInt("hz", 60)))
                if (p.getBoolean("dim", false)) {
                    val pct = p.getInt("dim_pct", 40).coerceIn(10, 100)
                    val target = 255 * pct / 100
                    val br = orig(p, "o_br")?.toIntOrNull() ?: 255
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, minOf(br, target))
                    log.add("Brilho limitado a $pct%: gravado")
                }
            } catch (e: Exception) { log.add("Falha ao ajustar tela: ${e.javaClass.simpleName}") }
        } else log.add("Tela/brilho: falta a permissão 'Alterar configurações do sistema'")

        if (p.getBoolean("dnd", false)) {
            try {
                val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (nm.isNotificationPolicyAccessGranted) {
                    if (!p.contains("o_dnd")) p.edit().putInt("o_dnd", nm.currentInterruptionFilter).commit()
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    log.add("Não perturbar: ligado")
                } else log.add("Não perturbar: falta a permissão")
            } catch (e: Exception) { log.add("Falha no Não perturbar: ${e.javaClass.simpleName}") }
        }

        if (hasSecure(c)) {
            try {
                if (!p.getBoolean("tw_sec", false)) {
                    val e = p.edit()
                    ANIM.forEachIndexed { i, k -> e.putString("o_a$i", s(Settings.Global.getString(cr, k))) }
                    e.putString("o_amc", s(Settings.Global.getString(cr, AMC))).putBoolean("tw_sec", true).commit()
                }
                for (k in ANIM) Settings.Global.putFloat(cr, k, 0.5f)
                val old = (orig(p, "o_amc") ?: "").split(',')
                    .filter { it.isNotBlank() && !it.trim().startsWith("max_cached_processes") }
                Settings.Global.putString(cr, AMC, (old + "max_cached_processes=6").joinToString(","))
                log.add("Animações 0,5x + limite de 6 apps em cache: gravado (experimental)")
            } catch (e: Exception) { log.add("Falha no modo avançado: ${e.javaClass.simpleName}") }
        }
        p.edit().putString("tw_log", log.joinToString("\n")).apply()
    }

    /** Desliga o Não perturbar e volta ao filtro que estava antes. */
    fun restoreDnd(c: Context) {
        val p = prefs(c)
        if (!p.contains("o_dnd")) return
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(p.getInt("o_dnd", NotificationManager.INTERRUPTION_FILTER_ALL))
            }
            p.edit().remove("o_dnd").apply()
        } catch (_: Exception) {}
    }

    fun restoreTweaks(c: Context) {
        val p = prefs(c); val cr = c.contentResolver
        restoreDnd(c)
        if (p.getBoolean("tw_sys", false) && canWriteSystem(c)) {
            try {
                Settings.System.putString(cr, PEAK, orig(p, "o_peak") ?: "90.0")
                Settings.System.putString(cr, MIN, orig(p, "o_min") ?: "0.0")
                orig(p, "o_bm")?.let { Settings.System.putString(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, it) }
                orig(p, "o_br")?.let { Settings.System.putString(cr, Settings.System.SCREEN_BRIGHTNESS, it) }
                p.edit().putBoolean("tw_sys", false).apply()
            } catch (_: Exception) {}
        }
        if (p.getBoolean("tw_sec", false) && hasSecure(c)) {
            try {
                ANIM.forEachIndexed { i, k -> Settings.Global.putFloat(cr, k, orig(p, "o_a$i")?.toFloatOrNull() ?: 1f) }
                Settings.Global.putString(cr, AMC, orig(p, "o_amc"))
                p.edit().putBoolean("tw_sec", false).apply()
            } catch (_: Exception) {}
        }
    }

    // ---------- 3) Leituras ----------

    fun memInfo(c: Context): ActivityManager.MemoryInfo {
        val m = ActivityManager.MemoryInfo()
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(m)
        return m
    }

    fun batteryTemp(c: Context): Float {
        val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val t = b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        return if (t >= 0) t / 10f else -1f
    }

    fun charging(c: Context): Boolean =
        (c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    fun hot(c: Context): Boolean {
        val thermal = if (Build.VERSION.SDK_INT >= 29)
            (c.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus else 0
        return thermal >= 2 || batteryTemp(c) >= 42f
    }

    fun currentHz(c: Context): Float {
        val d = (c.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
        return d?.refreshRate ?: 60f
    }

    fun storageFreeMb(): Long {
        return try {
            StatFs(Environment.getDataDirectory().path).availableBytes shr 20
        } catch (_: Exception) { -1L }
    }

    // ---------- 4) Ping (tempo para abrir uma conexão com a internet) ----------

    /** Um teste de ping em ms, ou -1 se falhar. Chamar fora da thread principal. */
    fun ping(): Int {
        return try {
            val t0 = System.nanoTime()
            val sock = Socket()
            try { sock.connect(InetSocketAddress("1.1.1.1", 443), 2000) } finally { sock.close() }
            ((System.nanoTime() - t0) / 1_000_000L).toInt()
        } catch (_: Exception) { -1 }
    }

    /** Média de 3 testes, ou -1 se todos falharem. */
    fun pingAvg(): Int {
        val r = (1..3).map { ping() }.filter { it >= 0 }
        return if (r.isEmpty()) -1 else r.sum() / r.size
    }
}
