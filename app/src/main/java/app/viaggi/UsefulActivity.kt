package app.viaggi

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import java.util.Locale

/**
 * Le cose utili: voli e note del viaggio, numeri di emergenza (si chiamano col tocco), frasi nella lingua del posto
 * (il telefono le legge ad alta voce), consigli pratici della guida.
 */
class UsefulActivity : Activity() {

    private lateinit var ui: Ui
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val store = Store.get(this)
        val trip = store.current()
        val guide = trip?.let { store.guide(it.guideId) }
        val page = ui.page("Utili", guide?.let { "${it.name} · ${it.country}" } ?: "")
        val body = page.body

        if (trip != null && (trip.travel.isNotEmpty() || trip.notes.isNotEmpty())) {
            val card = ui.card(body, "Il vostro viaggio")
            if (trip.travel.isNotEmpty()) card.addView(ui.text(trip.travel, 15.5f).apply { setTextIsSelectable(true) }, ui.lp())
            if (trip.notes.isNotEmpty()) card.addView(ui.text(trip.notes, 15f, ui.color(R.color.muted)).apply {
                setTextIsSelectable(true)
            }, ui.lp(top = 8))
            card.addView(View(this), ui.lp(height = ui.dp(6)))
        }

        if (guide == null) {
            val card = ui.card(body)
            card.addView(ui.text("La guida non è ancora sul telefono: scaricala dalla home.", 15f), ui.lp(bottom = 6))
            return
        }

        if (guide.phones.isNotEmpty()) {
            val card = ui.card(body, "Emergenze")
            guide.phones.forEachIndexed { i, phone ->
                ui.menuRow(card, phone.number, phone.name, R.drawable.ic_phone, divider = i > 0,
                    tint = ui.color(R.color.error)) {
                    runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone.number.filter { it.isDigit() || it == '+' }))) }
                }
            }
        }

        if (guide.phrases.isNotEmpty()) {
            val card = ui.card(body, "${guide.phrases.size} frasi in ${guide.languageName.lowercase()}")
            val groups = guide.phrases.groupBy { it.group }
            val hint = if (groups.size > 1) "Tocca una situazione per aprirla, poi una frase: il telefono la legge ad alta voce."
                else "Tocca una frase: il telefono la legge ad alta voce."
            card.addView(ui.text(hint, 12.5f, ui.color(R.color.muted)), ui.lp(bottom = 4))
            groups.entries.forEachIndexed { i, (name, phrases) ->
                if (name.isEmpty()) {
                    addPhrases(card, phrases, guide.language)
                    return@forEachIndexed
                }
                val list = ui.column().apply { visibility = View.GONE }
                val arrow = ImageView(this).apply {
                    setImageResource(R.drawable.ic_chevron)
                    imageTintList = ColorStateList.valueOf(ui.color(R.color.muted))
                    layoutParams = LinearLayout.LayoutParams(ui.dp(20), ui.dp(20))
                    rotation = 90f
                }
                // la freccia in giù: chiuso; in su: aperto
                val trail = ui.row().apply { addView(arrow) }
                ui.menuRow(card, name, "${phrases.size} frasi", R.drawable.ic_translate, divider = i > 0, trail = trail) {
                    val open = list.visibility != View.VISIBLE
                    list.visibility = if (open) View.VISIBLE else View.GONE
                    arrow.rotation = if (open) -90f else 90f
                }
                addPhrases(list, phrases, guide.language)
                card.addView(list, ui.lp())
            }
        }

        guide.info.forEach { info ->
            val card = ui.card(body, info.title)
            card.addView(ui.text(info.text, 15f).apply { setLineSpacing(0f, 1.15f) }, ui.lp(bottom = 6))
        }
        if (guide.checked.isNotEmpty()) {
            body.addView(ui.text("Guida controllata a ${guide.checked}.", 12.5f, ui.color(R.color.muted)),
                ui.lp(top = 4).apply { leftMargin = ui.dp(4) })
        }

        tts = TextToSpeech(this) { status -> ttsReady = status == TextToSpeech.SUCCESS }
    }

    private fun addPhrases(parent: LinearLayout, phrases: List<Phrase>, language: String) {
        phrases.forEachIndexed { i, phrase ->
            if (i > 0) ui.divider(parent)
            val row = ui.column().apply { setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8)) }
            row.addView(ui.text(phrase.italian, 13f, ui.color(R.color.muted)))
            row.addView(ui.text(phrase.local, 17f, bold = true), ui.lp(top = 1))
            if (phrase.say.isNotEmpty()) row.addView(ui.text(phrase.say, 13.5f, ui.color(R.color.accent_text)), ui.lp(top = 1))
            ui.touchable(row, 10)
            row.setOnClickListener { speak(phrase.local, language) }
            parent.addView(row, ui.lp())
        }
    }

    private fun speak(text: String, language: String) {
        val engine = tts
        if (engine == null || !ttsReady) {
            Toast.makeText(this, "La voce del telefono non è pronta: riprova tra un attimo.", Toast.LENGTH_SHORT).show()
            return
        }
        val result = engine.setLanguage(Locale.forLanguageTag(language))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Toast.makeText(this, "Manca la voce in questa lingua: Impostazioni › Sistema › Lingue › Sintesi vocale " +
                "(scaricala col Wi-Fi, poi funziona senza internet).", Toast.LENGTH_LONG).show()
            return
        }
        engine.setSpeechRate(0.85f)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "frase")
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}
