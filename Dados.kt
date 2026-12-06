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
// Dados
// ---------------------------------------------------------------------------

val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
val AMARELO = 0xFFFFC107.toInt()
val CINZA = 0xFFB0B8C8.toInt()

class Recurso(val key: String, val nome: String, val cor: Int, val ehPesca: Boolean = false)

val RECURSOS = listOf(
    Recurso("ROCK", "Pedra", 0xFFCFD8DC.toInt()),
    Recurso("WOOD", "Madeira", 0xFFD7A77A.toInt()),
    Recurso("HIDE", "Pelego", 0xFFFFCC80.toInt()),
    Recurso("ORE", "Minério", 0xFF90CAF9.toInt()),
    Recurso("FIBER", "Fibra", 0xFFAED581.toInt()),
    Recurso("FISH", "Pesca", 0xFF4FC3F7.toInt(), true)
)

class No(val id: Long, val key: String, val rotulo: String, val prontoEm: Long, var avisado: Boolean)

fun fmtNum(v: Long): String = String.format(Locale.US, "%,d", v).replace(',', '.')

fun fmtCurto(v: Long): String = when {
    v >= 1_000_000 -> String.format(Locale.US, "%.1fM", v / 1_000_000.0)
    v >= 1_000 -> "${v / 1000}k"
    else -> v.toString()
}

fun fmtTempo(ms: Long): String {
    val t = if (ms < 0) 0 else ms / 1000
    val hh = t / 3600
    val mm = (t % 3600) / 60
    val ss = t % 60
    return if (hh > 0) String.format(Locale.US, "%d:%02d:%02d", hh, mm, ss)
    else String.format(Locale.US, "%d:%02d", mm, ss)
}

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("corvo_coleta", Context.MODE_PRIVATE)

    var tier: Int
        get() = p.getInt("tier", 5)
        set(v) { p.edit().putInt("tier", v).apply() }
    var enc: Int
        get() = p.getInt("enc", 0)
        set(v) { p.edit().putInt("enc", v).apply() }
    var limite: Long
        get() = p.getLong("limite", 200_000L)
        set(v) { p.edit().putLong("limite", v).apply() }
    var respawnMin: Int
        get() = p.getInt("respawn", 10)
        set(v) { p.edit().putInt("respawn", v).apply() }
    var tortaMin: Int
        get() = p.getInt("tortaMin", 30)
        set(v) { p.edit().putInt("tortaMin", v).apply() }
    var peixesPorIsca: Int
        get() = p.getInt("porIsca", 10)
        set(v) { p.edit().putInt("porIsca", v).apply() }
    var tortaAte: Long
        get() = p.getLong("tortaAte", 0L)
        set(v) { p.edit().putLong("tortaAte", v).apply() }
    var iscaRestante: Int
        get() = p.getInt("iscaRest", 0)
        set(v) { p.edit().putInt("iscaRest", v).apply() }
    var alertaLimiteDado: Boolean
        get() = p.getBoolean("alertaLim", false)
        set(v) { p.edit().putBoolean("alertaLim", v).apply() }
    var sessaoInicio: Long
        get() = p.getLong("sesIni", 0L)
        set(v) { p.edit().putLong("sesIni", v).apply() }
    var sessaoAcumulado: Long
        get() = p.getLong("sesAcc", 0L)
        set(v) { p.edit().putLong("sesAcc", v).apply() }
    var guardado: Long
        get() = p.getLong("guardado", 0L)
        set(v) { p.edit().putLong("guardado", v).apply() }

    fun ativo(k: String): Boolean = p.getBoolean("on_$k", k != "FIBER")
    fun setAtivo(k: String, v: Boolean) { p.edit().putBoolean("on_$k", v).apply() }
    fun qtd(k: String): Int = p.getInt("qtd_$k", 0)
    fun setQtd(k: String, v: Int) { p.edit().putInt("qtd_$k", if (v < 0) 0 else v).apply() }
    fun preco(k: String): Long = p.getLong("preco_$k", 0L)
    fun setPreco(k: String, v: Long) { p.edit().putLong("preco_$k", v).apply() }

    fun tierTexto(): String = "T$tier" + (if (enc > 0) ".$enc" else "")

    fun valorMochila(): Long =
        RECURSOS.filter { ativo(it.key) }.sumOf { qtd(it.key).toLong() * preco(it.key) }

    fun tempoSessao(): Long =
        sessaoAcumulado + (if (sessaoInicio > 0) System.currentTimeMillis() - sessaoInicio else 0L)

    fun porHora(): Long {
        val horas = tempoSessao() / 3_600_000.0
        return if (horas < 0.01) 0L else ((guardado + valorMochila()) / horas).toLong()
    }

    fun alternarSessao() {
        val agora = System.currentTimeMillis()
        if (sessaoInicio > 0) {
            sessaoAcumulado = sessaoAcumulado + (agora - sessaoInicio)
            sessaoInicio = 0L
        } else {
            sessaoInicio = agora
        }
    }

    fun guardarMochila() {
        guardado = guardado + valorMochila()
        RECURSOS.forEach { setQtd(it.key, 0) }
        alertaLimiteDado = false
    }

    fun zerarTudo() {
        RECURSOS.forEach { setQtd(it.key, 0) }
        guardado = 0L
        sessaoInicio = 0L
        sessaoAcumulado = 0L
        alertaLimiteDado = false
        salvarNos(emptyList())
    }

    fun nos(): MutableList<No> {
        val lista = mutableListOf<No>()
        val arr = try { JSONArray(p.getString("nos", "[]") ?: "[]") } catch (e: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            lista.add(No(o.getLong("id"), o.getString("key"), o.getString("rotulo"), o.getLong("pronto"), o.optBoolean("avisado", false)))
        }
        return lista
    }

    fun salvarNos(lista: List<No>) {
        val arr = JSONArray()
        for (n in lista) {
            val o = JSONObject()
            o.put("id", n.id)
            o.put("key", n.key)
            o.put("rotulo", n.rotulo)
            o.put("pronto", n.prontoEm)
            o.put("avisado", n.avisado)
            arr.put(o)
        }
        p.edit().putString("nos", arr.toString()).apply()
    }

    fun addNo(key: String, nome: String) {
        val lista = nos()
        val agora = System.currentTimeMillis()
        val num = lista.count { it.key == key } + 1
        lista.add(No(agora, key, "$nome ${tierTexto()} #$num", agora + respawnMin * 60_000L, false))
        salvarNos(lista)
    }

    fun removerNo(id: Long) {
        salvarNos(nos().filter { it.id != id })
    }

    private fun itemId(key: String): String {
        val base = "T${tier}_$key"
        return if (enc > 0) "${base}_LEVEL$enc@$enc" else base
    }

    /** Busca preços no Albion Online Data Project (servidor Américas). Rodar fora da thread principal. */
    fun atualizarPrecos(): String {
        val chaves = RECURSOS.filter { !it.ehPesca }.map { it.key }
        val porId = HashMap<String, String>()
        for (k in chaves) porId[itemId(k)] = k
        val itens = porId.keys.joinToString(",") { it.replace("@", "%40") }
        val url = "https://west.albion-online-data.com/api/v2/stats/prices/$itens.json" +
            "?locations=Caerleon,Bridgewatch,Lymhurst,Martlock,Thetford,Fort%20Sterling&qualities=1"
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10_000
        con.readTimeout = 15_000
        con.setRequestProperty("User-Agent", "CorvoColeta/1.0")
        try {
            val txt = con.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(txt)
            val valores = HashMap<String, MutableList<Long>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val v = o.optLong("sell_price_min", 0L)
                if (v > 0) valores.getOrPut(o.optString("item_id")) { mutableListOf() }.add(v)
            }
            var n = 0
            for ((id, k) in porId) {
                val l = valores[id] ?: continue
                if (l.isEmpty()) continue
                l.sort()
                setPreco(k, l[l.size / 2])
                n++
            }
            return if (n > 0) "Preços ${tierTexto()} atualizados ($n de ${porId.size})"
            else "O servidor não tem preço de ${tierTexto()} agora. Coloque na mão."
        } finally {
            con.disconnect()
        }
    }
}
