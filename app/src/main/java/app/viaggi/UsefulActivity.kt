package app.viaggi

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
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
            card.addView(android.view.View(this), ui.lp(height = ui.dp(6)))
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
            val card = ui.card(body, "Frasi in ${guide.languageName.lowercase()}")
            card.addView(ui.text("Tocca una frase: il telefono la legge ad alta voce.", 12.5f, ui.color(R.color.muted)), ui.lp(bottom = 4))
            guide.phrases.forEachIndexed { i, phrase ->
                if (i > 0) ui.divider(card)
                val row = ui.column().apply { setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8)) }
                row.addView(ui.text(phrase.italian, 13f, ui.color(R.color.muted)))
                row.addView(ui.text(phrase.local, 17f, bold = true), ui.lp(top = 1))
                if (phrase.say.isNotEmpty()) row.addView(ui.text(phrase.say, 13.5f, ui.color(R.color.accent_text)), ui.lp(top = 1))
                ui.touchable(row, 10)
                row.setOnClickListener { speak(phrase.local, guide.language) }
                card.addView(row, ui.lp())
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
