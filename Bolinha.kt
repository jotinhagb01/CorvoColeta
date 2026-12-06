package com.jotinha.corvocoleta

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs

// ---------------------------------------------------------------------------
// Bolinha flutuante + painel
// ---------------------------------------------------------------------------

class BubbleService : Service() {
    private lateinit var s: Store
    private lateinit var wm: WindowManager
    private lateinit var bolha: TextView
    private lateinit var bolhaLp: WindowManager.LayoutParams
    private var painel: ScrollView? = null
    private var conteudo: LinearLayout? = null
    private val atualizadores = mutableListOf<() -> Unit>()
    private val h = Handler(Looper.getMainLooper())
    private var tortaAvisada = false

    private val tick = object : Runnable {
        override fun run() {
            verificar()
            atualizar()
            h.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        s = Store(this)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        criarCanais()
        val n = notificacao("Corvo Coleta ativo", "Toque na bolinha para abrir o painel", false)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
        tortaAvisada = s.tortaAte > 0 && System.currentTimeMillis() >= s.tortaAte
        criarBolha()
        h.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        h.removeCallbacks(tick)
        fecharPainel()
        try { wm.removeView(bolha) } catch (e: Exception) { }
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fundo(cor: Int, raio: Int, borda: Int = 0): GradientDrawable {
        val g = GradientDrawable()
        g.cornerRadius = dp(raio).toFloat()
        g.setColor(cor)
        if (borda != 0) g.setStroke(dp(1), borda)
        return g
    }

    private fun criarBolha() {
        bolha = TextView(this)
        bolha.textSize = 10f
        bolha.setTextColor(Color.WHITE)
        bolha.gravity = Gravity.CENTER
        val g = GradientDrawable()
        g.shape = GradientDrawable.OVAL
        g.setColor(0xCC1B1F2A.toInt())
        g.setStroke(dp(2), AMARELO)
        bolha.background = g

        bolhaLp = WindowManager.LayoutParams(
            dp(58), dp(58),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        bolhaLp.gravity = Gravity.TOP or Gravity.START
        bolhaLp.x = dp(8)
        bolhaLp.y = dp(120)

        var ix = 0
        var iy = 0
        var tx = 0f
        var ty = 0f
        var moveu = false
        bolha.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    ix = bolhaLp.x; iy = bolhaLp.y; tx = e.rawX; ty = e.rawY; moveu = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt()
                    val dy = (e.rawY - ty).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moveu = true
                    if (moveu) {
                        bolhaLp.x = ix + dx
                        bolhaLp.y = iy + dy
                        wm.updateViewLayout(bolha, bolhaLp)
                        posicionarPainel()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moveu) alternarPainel()
                    true
                }
                else -> false
            }
        }
        wm.addView(bolha, bolhaLp)
        atualizarBolha()
    }

    private fun atualizarBolha() {
        bolha.text = "${s.tierTexto()}\n${fmtCurto(s.valorMochila())}"
    }

    private fun alternarPainel() {
        if (painel != null) fecharPainel() else abrirPainel()
    }

    private fun painelLp(): WindowManager.LayoutParams {
        val dm = resources.displayMetrics
        val largura = dp(300).coerceAtMost(dm.widthPixels - dp(8))
        val altura = (dm.heightPixels * 0.8).toInt()
        val lp = WindowManager.LayoutParams(
            largura, altura,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        var x = bolhaLp.x + dp(64)
        if (x + largura > dm.widthPixels) x = bolhaLp.x - largura - dp(6)
        lp.x = x.coerceAtLeast(0)
        lp.y = bolhaLp.y.coerceIn(0, (dm.heightPixels - altura).coerceAtLeast(0))
        return lp
    }

    private fun posicionarPainel() {
        val p = painel ?: return
        try { wm.updateViewLayout(p, painelLp()) } catch (e: Exception) { }
    }

    private fun abrirPainel() {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(10), dp(8), dp(10), dp(10))
        val sv = ScrollView(this)
        sv.background = fundo(0xE6121620.toInt(), 12, 0xFF3A4050.toInt())
        sv.addView(c)
        conteudo = c
        painel = sv
        construir()
        wm.addView(sv, painelLp())
    }

    private fun fecharPainel() {
        val p = painel ?: return
        try { wm.removeView(p) } catch (e: Exception) { }
        painel = null
        conteudo = null
        atualizadores.clear()
    }

    private fun txt(t: String, tam: Float, cor: Int): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = tam
        v.setTextColor(cor)
        return v
    }

    private fun btn(t: String, acao: () -> Unit): TextView {
        val b = TextView(this)
        b.text = t
        b.textSize = 13f
        b.setTextColor(Color.WHITE)
        b.gravity = Gravity.CENTER
        b.setPadding(dp(10), dp(7), dp(10), dp(7))
        b.background = fundo(0xFF2C3446.toInt(), 8)
        b.setOnClickListener { acao() }
        val lp = LinearLayout.LayoutParams(WRAP, WRAP)
        lp.leftMargin = dp(4)
        b.layoutParams = lp
        return b
    }

    private fun linha(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        l.setPadding(0, dp(4), 0, dp(2))
        return l
    }

    private fun secao(c: LinearLayout, t: String) {
        val v = txt(t, 12f, AMARELO)
        v.setPadding(0, dp(10), 0, dp(2))
        c.addView(v)
    }

    private fun peso1(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)

    private fun construir() {
        val c = conteudo ?: return
        atualizadores.clear()
        c.removeAllViews()

        // Cabeçalho: tier, tempo, play/pause, fechar
        val cab = linha()
        val tTempo = txt("", 13f, AMARELO)
        cab.addView(tTempo, peso1())
        val bSessao = btn("▶") { s.alternarSessao(); atualizar() }
        cab.addView(bSessao)
        cab.addView(btn("✕") { fecharPainel() })
        c.addView(cab)
        atualizadores.add {
            tTempo.text = "${s.tierTexto()}  ⏱ ${fmtTempo(s.tempoSessao())}"
            bSessao.text = if (s.sessaoInicio > 0) "⏸" else "▶"
        }

        val tValor = txt("", 16f, Color.WHITE)
        c.addView(tValor)
        val tHora = txt("", 12f, CINZA)
        c.addView(tHora)
        atualizadores.add {
            val v = s.valorMochila()
            tValor.text = "Mochila: ${fmtNum(v)}"
            tValor.setTextColor(if (s.limite > 0 && v >= s.limite) 0xFFFF5252.toInt() else Color.WHITE)
            tHora.text = "Sessão ${fmtNum(s.guardado + v)} • ${fmtNum(s.porHora())}/h • guardar em ${fmtCurto(s.limite)}"
        }

        // Recursos
        secao(c, "Coleta")
        for (r in RECURSOS) {
            if (!s.ativo(r.key)) continue
            val l = linha()
            val nome = txt("", 13f, r.cor)
            l.addView(nome, peso1())
            l.addView(btn("−") { s.setQtd(r.key, s.qtd(r.key) - 1); atualizar() })
            l.addView(btn("+1") { somar(r, 1) })
            if (!r.ehPesca) {
                l.addView(btn("+10") { somar(r, 10) })
                l.addView(btn("Nó⏱") { s.addNo(r.key, r.nome); construir() })
            }
            c.addView(l)
            atualizadores.add { nome.text = "${r.nome} ${s.qtd(r.key)}" }
        }

        // Pesca: torta e isca
        if (s.ativo("FISH")) {
            secao(c, "Pesca")
            val l1 = linha()
            val tTorta = txt("", 12f, Color.WHITE)
            l1.addView(tTorta, peso1())
            l1.addView(btn("Comi torta") {
                s.tortaAte = System.currentTimeMillis() + s.tortaMin * 60_000L
                tortaAvisada = false
                atualizar()
            })
            c.addView(l1)
            atualizadores.add {
                val resta = s.tortaAte - System.currentTimeMillis()
                tTorta.text = when {
                    s.tortaAte == 0L -> "Torta: —"
                    resta > 0 -> "Torta: ${fmtTempo(resta)}"
                    else -> "Torta: ACABOU"
                }
            }
            val l2 = linha()
            val tIsca = txt("", 12f, Color.WHITE)
            l2.addView(tIsca, peso1())
            l2.addView(btn("Nova isca") { s.iscaRestante = s.peixesPorIsca; atualizar() })
            c.addView(l2)
            atualizadores.add { tIsca.text = "Isca: ${s.iscaRestante} peixes" }
        }

        // Nós marcados
        val nos = s.nos().sortedBy { it.prontoEm }
        if (nos.isNotEmpty()) secao(c, "Nós marcados (toque pra apagar)")
        for (n in nos) {
            val t = txt("", 13f, Color.WHITE)
            t.setPadding(0, dp(5), 0, dp(5))
            t.setOnClickListener { s.removerNo(n.id); construir() }
            c.addView(t)
            atualizadores.add {
                val resta = n.prontoEm - System.currentTimeMillis()
                if (resta > 0) {
                    t.text = "⏳ ${n.rotulo} — ${fmtTempo(resta)}"
                    t.setTextColor(Color.WHITE)
                } else {
                    t.text = "✅ ${n.rotulo} — PRONTO"
                    t.setTextColor(0xFF69F0AE.toInt())
                }
            }
        }

        // Rodapé
        val rod = linha()
        rod.setPadding(0, dp(10), 0, 0)
        rod.addView(btn("Guardei no banco") { s.guardarMochila(); atualizar() })
        if (nos.isNotEmpty()) rod.addView(btn("Apagar nós") { s.salvarNos(emptyList()); construir() })
        c.addView(rod)

        atualizar()
    }

    private fun somar(r: Recurso, n: Int) {
        if (s.sessaoInicio == 0L && s.sessaoAcumulado == 0L) s.alternarSessao()
        s.setQtd(r.key, s.qtd(r.key) + n)
        if (r.ehPesca && s.iscaRestante > 0) {
            val nova = (s.iscaRestante - n).coerceAtLeast(0)
            s.iscaRestante = nova
            if (nova == 0) alertar("Isca acabou", "Coloque outra isca", 4)
        }
        atualizar()
    }

    private fun atualizar() {
        for (a in atualizadores) a()
        atualizarBolha()
    }

    private fun verificar() {
        val agora = System.currentTimeMillis()
        val nos = s.nos()
        var mudou = false
        for (n in nos) {
            if (!n.avisado && agora >= n.prontoEm) {
                n.avisado = true
                mudou = true
                alertar("Nó pronto", "${n.rotulo} já voltou", 100 + (n.id % 1000).toInt())
            }
        }
        if (mudou) s.salvarNos(nos)

        if (s.tortaAte > 0 && agora >= s.tortaAte && !tortaAvisada) {
            tortaAvisada = true
            alertar("Torta acabou", "Coma outra pra manter o bônus da pesca", 2)
        }

        val v = s.valorMochila()
        if (s.limite > 0 && v >= s.limite && !s.alertaLimiteDado) {
            s.alertaLimiteDado = true
            alertar("Hora de guardar!", "Mochila com ${fmtNum(v)} silver. Volte antes do gank.", 3)
        } else if (v < s.limite && s.alertaLimiteDado) {
            s.alertaLimiteDado = false
        }
    }

    // ---- Notificações e vibração ----

    private fun criarCanais() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("fixo", "Bolinha ativa", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("alerta", "Alertas de coleta", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun notificacao(t: String, m: String, alerta: Boolean): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, if (alerta) "alerta" else "fixo")
            .setContentTitle(t)
            .setContentText(m)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setAutoCancel(alerta)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun vibrador(): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
        else getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

    private fun alertar(t: String, m: String, id: Int) {
        try { vibrador().vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300), -1)) } catch (e: Exception) { }
        try { getSystemService(NotificationManager::class.java).notify(id, notificacao(t, m, true)) } catch (e: Exception) { }
    }
}
