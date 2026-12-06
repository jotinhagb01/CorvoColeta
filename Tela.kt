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
// Tela de configuração
// ---------------------------------------------------------------------------

class MainActivity : Activity() {
    private lateinit var s: Store

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        s = Store(this)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        }

        val raiz = LinearLayout(this)
        raiz.orientation = LinearLayout.VERTICAL
        raiz.setPadding(dp(16), dp(16), dp(16), dp(40))

        fun titulo(t: String) {
            val v = TextView(this)
            v.text = t
            v.textSize = 18f
            v.setTextColor(AMARELO)
            v.setPadding(0, dp(18), 0, dp(6))
            raiz.addView(v)
        }

        fun texto(t: String): TextView {
            val v = TextView(this)
            v.text = t
            v.textSize = 14f
            raiz.addView(v)
            return v
        }

        fun botao(t: String, acao: () -> Unit) {
            val b = Button(this)
            b.text = t
            b.isAllCaps = false
            b.setOnClickListener { acao() }
            raiz.addView(b)
        }

        fun linhaCampo(rotulo: View, valor: String): EditText {
            val linha = LinearLayout(this)
            linha.orientation = LinearLayout.HORIZONTAL
            linha.gravity = Gravity.CENTER_VERTICAL
            linha.addView(rotulo, LinearLayout.LayoutParams(0, WRAP, 1f))
            val e = EditText(this)
            e.inputType = InputType.TYPE_CLASS_NUMBER
            e.setText(valor)
            e.textSize = 14f
            linha.addView(e, LinearLayout.LayoutParams(dp(130), WRAP))
            raiz.addView(linha)
            return e
        }

        fun rotulo(t: String): TextView {
            val v = TextView(this)
            v.text = t
            v.textSize = 14f
            return v
        }

        val tit = TextView(this)
        tit.text = "Corvo Coleta"
        tit.textSize = 26f
        tit.setTextColor(AMARELO)
        raiz.addView(tit)
        texto("Painel flutuante pra anotar sua coleta no Albion: valor da mochila, silver por hora, timer de nó, torta e isca. Você coleta e pesca na mão; o app só anota e avisa.")

        titulo("1. Permissões")
        botao("Permitir sobrepor outros apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        titulo("2. Tier do farm")
        val spTier = Spinner(this)
        spTier.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("T4", "T5", "T6", "T7", "T8"))
        spTier.setSelection((s.tier - 4).coerceIn(0, 4))
        raiz.addView(spTier)
        val spEnc = Spinner(this)
        spEnc.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("Sem encantamento (.0)", "Encantado .1", "Encantado .2", "Encantado .3"))
        spEnc.setSelection(s.enc.coerceIn(0, 3))
        raiz.addView(spEnc)

        titulo("3. Recursos e preço por unidade")
        val checks = HashMap<String, CheckBox>()
        val precos = HashMap<String, EditText>()
        for (r in RECURSOS) {
            val cb = CheckBox(this)
            cb.text = if (r.ehPesca) "Pesca (valor por peixe)" else r.nome
            cb.isChecked = s.ativo(r.key)
            cb.setTextColor(r.cor)
            checks[r.key] = cb
            precos[r.key] = linhaCampo(cb, s.preco(r.key).toString())
        }
        val status = texto("")
        status.setTextColor(CINZA)

        fun salvar() {
            s.tier = spTier.selectedItemPosition + 4
            s.enc = spEnc.selectedItemPosition
            for (r in RECURSOS) {
                s.setAtivo(r.key, checks[r.key]?.isChecked ?: true)
                s.setPreco(r.key, precos[r.key]?.text?.toString()?.toLongOrNull() ?: 0L)
            }
        }

        botao("Atualizar preços do mercado (servidor Américas)") {
            salvar()
            status.text = "Buscando preços de ${s.tierTexto()}..."
            Thread {
                val msg = try { s.atualizarPrecos() } catch (e: Exception) { "Não consegui buscar os preços (${e.javaClass.simpleName}). Coloque na mão." }
                runOnUiThread {
                    status.text = msg
                    for (r in RECURSOS) precos[r.key]?.setText(s.preco(r.key).toString())
                }
            }.start()
        }

        titulo("4. Alertas")
        val eLimite = linhaCampo(rotulo("Avisar pra guardar com (silver)"), s.limite.toString())
        val eRespawn = linhaCampo(rotulo("Timer de nó (minutos)"), s.respawnMin.toString())
        val eTorta = linhaCampo(rotulo("Duração da torta (minutos)"), s.tortaMin.toString())
        val eIsca = linhaCampo(rotulo("Peixes por isca"), s.peixesPorIsca.toString())

        fun salvarTudo() {
            salvar()
            s.limite = eLimite.text.toString().toLongOrNull() ?: 200_000L
            s.respawnMin = (eRespawn.text.toString().toIntOrNull() ?: 10).coerceAtLeast(1)
            s.tortaMin = (eTorta.text.toString().toIntOrNull() ?: 30).coerceAtLeast(1)
            s.peixesPorIsca = (eIsca.text.toString().toIntOrNull() ?: 10).coerceAtLeast(1)
        }

        titulo("5. Bolinha")
        botao("Salvar e abrir a bolinha") {
            salvarTudo()
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Libere 'sobrepor outros apps' primeiro", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                val i = Intent(this, BubbleService::class.java)
                stopService(i)
                startForegroundService(i)
                Toast.makeText(this, "Bolinha aberta. Pode abrir o Albion.", Toast.LENGTH_SHORT).show()
            }
        }
        botao("Fechar a bolinha") { stopService(Intent(this, BubbleService::class.java)) }
        botao("Zerar sessão (mochila, silver/h e nós)") {
            s.zerarTudo()
            Toast.makeText(this, "Sessão zerada", Toast.LENGTH_SHORT).show()
        }

        val scroll = ScrollView(this)
        scroll.addView(raiz)
        setContentView(scroll)
    }
}
