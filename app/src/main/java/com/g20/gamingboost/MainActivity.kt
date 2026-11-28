package com.g20.gamingboost

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var info: TextView
    private lateinit var msg: TextView
    private lateinit var toggle: Button
    private val h = Handler(Looper.getMainLooper())
    private val loop = object : Runnable {
        override fun run() { render(); h.postDelayed(this, 3000) }
    }
    private val adbCmd = "adb shell pm grant com.g20.gamingboost android.permission.WRITE_SECURE_SETTINGS"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val p = Booster.prefs(this)
        val white = 0xFFFFFFFF.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * d).toInt(); setPadding(pad, pad, pad, pad)
        }
        fun label(t: String, size: Float, bold: Boolean = false) = TextView(this).apply {
            text = t; textSize = size; setTextColor(white)
            if (bold) setTypeface(null, Typeface.BOLD)
            setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
            root.addView(this)
        }
        fun btn(t: String, a: () -> Unit) = Button(this).apply {
            text = t; setOnClickListener { a() }; root.addView(this)
        }
        fun chk(t: String, key: String, def: Boolean, after: (Boolean) -> Unit = {}) = CheckBox(this).apply {
            text = t; setTextColor(white)
            isChecked = p.getBoolean(key, def)
            setOnCheckedChangeListener { _, v -> p.edit().putBoolean(key, v).apply(); after(v) }
            root.addView(this)
        }
        // Reaplica os ajustes na hora se o Modo Jogo já estiver ligado.
        fun reapply() {
            if (BoostService.running) Thread { Booster.applyTweaks(this) }.start()
        }
        fun radios(title: String, key: String, def: Int, opts: List<Pair<String, Int>>, after: () -> Unit = {}) {
            label(title, 15f, true)
            val g = RadioGroup(this)
            val cur = p.getInt(key, def)
            for (o in opts) {
                g.addView(RadioButton(this).apply {
                    id = View.generateViewId()
                    text = o.first; setTextColor(white)
                    tag = o.second
                    isChecked = (o.second == cur)
                })
            }
            g.setOnCheckedChangeListener { grp, id ->
                val v = grp.findViewById<RadioButton>(id)?.tag as? Int
                if (v != null) { p.edit().putInt(key, v).apply(); after() }
            }
            root.addView(g)
        }
        fun preset(name: String, hz: Int, clean: Int, dim: Boolean) {
            p.edit().putInt("hz", hz).putInt("clean_min", clean).putBoolean("dim", dim).putInt("dim_pct", 40).apply()
            Toast.makeText(this, "Perfil $name aplicado", Toast.LENGTH_SHORT).show()
            reapply()
            recreate()
        }

        label("GAMING BOOST G20 — MODO JOGO", 21f, true)
        msg = label("Ative o Modo Jogo, abra o Discord e depois o jogo.", 14f)
        toggle = btn("") { if (BoostService.running) stopBoost() else startBoost() }
        info = label("Lendo dados…", 14f)

        label("Perfis rápidos", 18f, true)
        btn("Perfil ROBLOX (60 Hz, limpa 1 vez)") { preset("Roblox", 60, 0, false) }
        btn("Perfil FLUIDEZ (90 Hz, limpa 1 vez)") { preset("Fluidez", 90, 0, false) }
        btn("Perfil FRIO (60 Hz, brilho 40%, limpa a cada 5 min)") { preset("Frio", 60, 5, true) }

        label("Tela", 18f, true)
        radios("Taxa de atualização no Modo Jogo", "hz", 60,
            listOf("Automático" to 0, "60 Hz (mais estável, esquenta menos)" to 60, "90 Hz (mais fluido)" to 90)) { reapply() }

        label("Limpeza de RAM", 18f, true)
        radios("Quando limpar", "clean_min", 0,
            listOf("Só ao ativar (recomendado)" to 0, "A cada 2 minutos" to 2, "A cada 5 minutos" to 5, "A cada 10 minutos" to 10))
        btn("Limpar RAM agora (1 vez)") { cleanOnce() }
        btn("Apps que NÃO devem ser fechados") { chooseProtected() }
        btn("Histórico de limpezas") {
            val hist = p.getString("hist", "") ?: ""
            AlertDialog.Builder(this).setTitle("Últimas limpezas")
                .setMessage(if (hist.isBlank()) "Nenhuma limpeza ainda." else hist)
                .setPositiveButton("OK", null).show()
        }

        label("Brilho e calor", 18f, true)
        chk("Limitar o brilho no Modo Jogo (menos calor)", "dim", false) { reapply() }
        val dimLabel = label("Limite de brilho: ${p.getInt("dim_pct", 40)}%", 14f)
        root.addView(SeekBar(this).apply {
            max = 80 // 20% a 100%
            progress = (p.getInt("dim_pct", 40) - 20).coerceIn(0, 80)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) { dimLabel.text = "Limite de brilho: ${v + 20}%" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    p.edit().putInt("dim_pct", (s?.progress ?: 20) + 20).apply(); reapply()
                }
            })
        })

        label("Rede", 18f, true)
        chk("Manter o Wi-Fi sem economia de energia no Modo Jogo", "wifi", true)
        btn("Testar ping agora") {
            msg.text = "Testando a internet…"
            Thread {
                val ms = Booster.pingAvg()
                runOnUiThread {
                    msg.text = if (ms >= 0) "Ping médio: $ms ms (${pingNote(ms)})" else "Sem internet ou teste bloqueado."
                }
            }.start()
        }

        label("Não perturbar", 18f, true)
        chk("Silenciar notificações e mensagens no Modo Jogo", "dnd", false) { on ->
            if (BoostService.running) Thread { if (on) Booster.applyTweaks(this) else Booster.restoreDnd(this) }.start()
        }
        btn("Permitir 'Não perturbar' (uma vez só)") { openSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) }

        label("Ferramentas", 18f, true)
        btn("Teste de toque da tela") {
            AlertDialog.Builder(this).setTitle("Arraste o dedo na área")
                .setView(TouchTestView(this)).setPositiveButton("Fechar", null).show()
        }
        btn("Abrir Discord") { openFirst("Discord", Booster.DISCORD) }
        btn("Abrir Roblox") { openFirst("Roblox", Booster.ROBLOX) }
        btn("Abrir Free Fire") { openFirst("Free Fire", "com.dts.freefireth", "com.dts.freefiremax") }
        btn("Abrir outro app ou jogo…") { pickApp() }

        label("Atalhos do sistema", 18f, true)
        btn("Bateria: tirar economia de apps") { openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }
        btn("Tela (taxa de atualização, brilho)") { openSettings(Settings.ACTION_DISPLAY_SETTINGS) }
        btn("Acessibilidade (tempo de toque)") { openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        btn("Wi-Fi") { openSettings(Settings.ACTION_WIFI_SETTINGS) }
        btn("Armazenamento") { openSettings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) }
        btn("Economia de bateria do Android") { openSettings(Settings.ACTION_BATTERY_SAVER_SETTINGS) }

        label("Permissões (uma vez só)", 18f, true)
        btn("1) Permitir alterar config. do sistema") {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: Exception) { msg.text = "Não foi possível abrir essa tela." }
        }
        btn("2) Opções do desenvolvedor") {
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            catch (_: Exception) { msg.text = "Ative: Configurações > Sobre o telefone > toque 7x em Número da versão." }
        }
        label("Lá, em \"Limite de processos em segundo plano\", \"No máximo 4 processos\" faz o Android descartar apps parados sozinho. " +
            "Se a call do Discord cair, volte para \"Limite padrão\".", 13f)
        btn("3) Copiar comando ADB (opcional, PC)") {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("adb", adbCmd))
            msg.text = "Comando copiado. Rode no PC com o celular em depuração USB. Libera o modo avançado."
        }
        // Fundo: imagem + camada escura para o texto continuar legível.
        val frame = FrameLayout(this)
        frame.setBackgroundColor(0xFF101827.toInt())
        frame.addView(ImageView(this).apply {
            setImageResource(R.drawable.bg_main); scaleType = ImageView.ScaleType.CENTER_CROP
        })
        frame.addView(View(this).apply { setBackgroundColor(0xCC101827.toInt()) })
        frame.addView(ScrollView(this).apply { addView(root) })
        setContentView(frame)
    }

    override fun onResume() {
        super.onResume()
        val p = Booster.prefs(this)
        // Se o serviço foi morto com ajustes aplicados, desfaz agora para não deixar a tela/brilho alterados.
        if (p.getBoolean("active", false) && !BoostService.running) {
            Booster.restoreTweaks(this); p.edit().putBoolean("active", false).apply()
        }
        h.post(loop)
    }

    override fun onPause() { h.removeCallbacks(loop); super.onPause() }

    private fun startBoost() {
        val i = Intent(this, BoostService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        msg.text = "Modo Jogo ligado. Abra o Discord (entre na call) e depois o jogo."
        h.postDelayed({ render() }, 800)
    }

    private fun stopBoost() {
        stopService(Intent(this, BoostService::class.java))
        msg.text = "Modo Jogo desligado. Ajustes restaurados."
        h.postDelayed({ render() }, 500)
    }

    private fun cleanOnce() {
        msg.text = "Fechando apps em segundo plano…"
        Thread {
            Booster.cleanReport(this)
            runOnUiThread { msg.text = Booster.prefs(this).getString("last_clean", "") ?: ""; render() }
        }.start()
    }

    private fun openSettings(action: String) {
        try { startActivity(Intent(action)) }
        catch (_: Exception) { msg.text = "Não foi possível abrir essa tela neste aparelho." }
    }

    private fun openFirst(name: String, vararg pkgs: String) {
        for (pk in pkgs) {
            val i = packageManager.getLaunchIntentForPackage(pk)
            if (i != null) { startActivity(i); return }
        }
        msg.text = "$name não está instalado."
    }

    private fun pickApp() {
        val pm = packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(main, 0).sortedBy { it.loadLabel(pm).toString().lowercase() }
        val names = list.map { it.loadLabel(pm).toString() }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Abrir qual app?")
            .setItems(names) { _, i ->
                val launch = pm.getLaunchIntentForPackage(list[i].activityInfo.packageName)
                if (launch != null) startActivity(launch)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun chooseProtected() {
        val pm = packageManager
        val apps = pm.getInstalledApplications(0)
            .filter { Booster.isKillable(it) && it.packageName != Booster.ROBLOX && it.packageName != Booster.DISCORD && it.packageName != packageName }
            .sortedBy { pm.getApplicationLabel(it).toString().lowercase() }
        val names = apps.map { pm.getApplicationLabel(it).toString() }.toTypedArray()
        val cur = (Booster.prefs(this).getStringSet("protected", emptySet()) ?: emptySet()).toMutableSet()
        val checked = BooleanArray(apps.size) { apps[it].packageName in cur }
        AlertDialog.Builder(this)
            .setTitle("Marque o que NÃO fechar")
            .setMultiChoiceItems(names, checked) { _, i, on ->
                if (on) cur.add(apps[i].packageName) else cur.remove(apps[i].packageName)
            }
            .setPositiveButton("Salvar") { _, _ -> Booster.prefs(this).edit().putStringSet("protected", cur).apply() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun pingNote(ms: Int): String = when {
        ms < 60 -> "ótimo"
        ms < 120 -> "bom"
        ms < 200 -> "médio, pode dar lag"
        else -> "ruim"
    }

    private fun render() {
        val p = Booster.prefs(this)
        val mem = Booster.memInfo(this)
        val temp = Booster.batteryTemp(this)
        val on = BoostService.running
        toggle.text = if (on) "DESATIVAR MODO JOGO" else "ATIVAR MODO JOGO"
        toggle.setBackgroundColor(if (on) 0xFFB3261E.toInt() else 0xFF1B8A3B.toInt())
        toggle.setTextColor(0xFFFFFFFF.toInt())
        val sb = StringBuilder()
        sb.append("Modo Jogo: ").append(if (on) "ATIVO" else "desligado").append('\n')
        sb.append("RAM livre: ${mem.availMem shr 20} MB de ${mem.totalMem shr 20} MB")
        if (mem.lowMemory) sb.append("  ⚠ pouca memória")
        sb.append('\n')
        sb.append("Armazenamento livre: ${Booster.storageFreeMb()} MB\n")
        sb.append("Tela agora: ${Booster.currentHz(this).toInt()} Hz\n")
        sb.append("Bateria: " + (if (temp >= 0) String.format(Locale.US, "%.1f °C", temp) else "--") +
            (if (Booster.charging(this)) " • carregando" else "") +
            (if (Booster.hot(this)) "  ⚠ AQUECENDO" else "") + '\n')
        if (on) {
            val ping = p.getInt("ping_ms", -1)
            sb.append("Ping: ").append(if (ping >= 0) "$ping ms (${pingNote(ping)})" else "--").append('\n')
        }
        p.getString("last_clean", null)?.let { sb.append("Última limpeza: $it\n") }
        p.getString("tw_log", null)?.takeIf { on }?.let { sb.append(it).append('\n') }
        sb.append('\n')
        sb.append("Permissão 1 (tela/brilho): ").append(if (Booster.canWriteSystem(this)) "✔" else "✖ falta").append('\n')
        sb.append("Não perturbar: ").append(if (Booster.hasDnd(this)) "✔" else "✖ falta (opcional)").append('\n')
        sb.append("Permissão 3 (modo avançado): ").append(if (Booster.hasSecure(this)) "✔" else "✖ opcional")
        info.text = sb.toString()
    }
}
