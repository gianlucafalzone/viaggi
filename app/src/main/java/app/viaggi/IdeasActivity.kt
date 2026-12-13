package app.viaggi

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Un'idea o una richiesta per migliorare l'app; [sent] è quando è stata mandata (0 se è ancora da mandare). */
data class Idea(val id: String, val text: String, val written: Long, val sent: Long = 0) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("testo", text).put("scritta", written).put("mandata", sent)

    companion object {
        fun parse(o: JSONObject) = Idea(o.getString("id"), o.optString("testo"), o.optLong("scritta"), o.optLong("mandata"))

        fun list(json: String?): List<Idea> = runCatching {
            val a = JSONArray(json)
            (0 until a.length()).map { parse(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())

        fun json(list: List<Idea>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        /** Il messaggio da mandare: le richieste numerate, con la versione dell'app e il telefono. */
        fun message(list: List<Idea>, version: String, phone: String, today: LocalDate): String = buildString {
            append("Richieste per l'app Viaggi ").append(version).append(" (").append(Dates.long(today)).append(", ")
                .append(phone).append(")\n")
            list.forEachIndexed { i, idea -> append("\n").append(i + 1).append(". ").append(idea.text.trim()).append("\n") }
        }
    }
}

/**
 * Le idee e richieste per l'app, dal menu dell'omino: si scrivono un po' alla volta, poi si mandano tutte insieme su
 * WhatsApp (da incollare a chi sviluppa l'app). Restano solo su questo telefono.
 */
class IdeasActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var store: Store
    private lateinit var page: Ui.Page
    private var askAfterSend = false

    companion object {
        private const val KEY = "richieste"
        fun pending(store: Store): Int = Idea.list(store.prefs.getString(KEY, null)).count { it.sent == 0L }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store.get(this)
        page = ui.page("Idee e richieste", "Cosa cambiare o aggiungere all'app")
    }

    override fun onResume() {
        super.onResume()
        render()
        if (askAfterSend) {
            askAfterSend = false
            AlertDialog.Builder(this)
                .setTitle("Le hai mandate?")
                .setMessage("Le sposto fra «Già mandate», così la prossima volta mandi solo quelle nuove.")
                .setPositiveButton("Sì, spostale") { _, _ ->
                    val now = System.currentTimeMillis()
                    save(load().map { if (it.sent == 0L) it.copy(sent = now) else it })
                    render()
                }
                .setNegativeButton("No", null)
                .show()
        }
    }

    private fun load(): List<Idea> = Idea.list(store.prefs.getString(KEY, null))

    private fun save(list: List<Idea>) {
        store.prefs.edit().putString(KEY, Idea.json(list)).apply()
    }

    private fun render() {
        val body = page.body
        body.removeAllViews()
        val all = load()
        val pending = all.filter { it.sent == 0L }
        val sent = all.filter { it.sent > 0L }.sortedByDescending { it.sent }

        val intro = ui.card(body)
        intro.addView(ui.text("Scrivi qui cosa vorresti cambiare o aggiungere, anche un po' alla volta: una richiesta per " +
            "volta, con parole tue (dove, cosa non va, come lo vorresti). Quando sei soddisfatto, mandale tutte su " +
            "WhatsApp e incollale a Claude.", 14.5f, ui.color(R.color.muted)), ui.lp())
        intro.addView(ui.button("Scrivi una richiesta") { edit(null) }, ui.lp(top = 14, bottom = 4))

        if (pending.isNotEmpty()) {
            val card = ui.card(body, "Da mandare (${pending.size})")
            pending.forEachIndexed { i, idea ->
                ui.menuRow(card, "${i + 1}. ${idea.text.trim()}", "Scritta ${whenText(idea.written)} · tocca per cambiarla",
                    R.drawable.ic_edit, divider = i > 0) { edit(idea) }
            }
            card.addView(ui.button("Manda su WhatsApp") { send(pending) }, ui.lp(top = 14, bottom = 4))
        }

        if (sent.isNotEmpty()) {
            val card = ui.card(body, "Già mandate (${sent.size})")
            sent.forEachIndexed { i, idea ->
                ui.menuRow(card, idea.text.trim(), "Mandata ${whenText(idea.sent)}", R.drawable.ic_share, divider = i > 0,
                    tint = ui.color(R.color.muted)) { sentMenu(idea) }
            }
        }
    }

    private fun whenText(millis: Long): String {
        val t = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        val time = "%d:%02d".format(t.hour, t.minute)
        return when (val day = t.toLocalDate()) {
            LocalDate.now() -> "oggi alle $time"
            LocalDate.now().minusDays(1) -> "ieri alle $time"
            else -> "${Dates.long(day)} alle $time"
        }
    }

    private fun edit(idea: Idea?) {
        val box = ui.column().apply { setPadding(ui.dp(22), 0, ui.dp(22), 0) }
        val field = ui.field(box, "La richiesta", idea?.text ?: "", multiline = true,
            hint = "Es.: sulla mappa vorrei vedere anche le fermate della metro")
        field.minLines = 4
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (idea == null) "Nuova richiesta" else "Richiesta")
            .setView(box)
            .setPositiveButton("Salva") { _, _ ->
                val text = field.text.toString().trim()
                val list = load()
                save(when {
                    text.isEmpty() && idea != null -> list.filter { it.id != idea.id }
                    text.isEmpty() -> list
                    idea == null -> list + Idea(UUID.randomUUID().toString(), text, System.currentTimeMillis())
                    else -> list.map { if (it.id == idea.id) it.copy(text = text) else it }
                })
                render()
            }
            .setNegativeButton("Annulla", null)
        if (idea != null) dialog.setNeutralButton("Cancella") { _, _ ->
            save(load().filter { it.id != idea.id })
            render()
        }
        dialog.show()
        field.requestFocus()
    }

    private fun sentMenu(idea: Idea) {
        AlertDialog.Builder(this)
            .setMessage(idea.text)
            .setPositiveButton("Rimettila fra quelle da mandare") { _, _ ->
                save(load().map { if (it.id == idea.id) it.copy(sent = 0) else it })
                render()
            }
            .setNeutralButton("Cancella") { _, _ ->
                save(load().filter { it.id != idea.id })
                render()
            }
            .setNegativeButton("Chiudi", null)
            .show()
    }

    private fun send(list: List<Idea>) {
        val phone = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"
        val text = Idea.message(list, Updater.installed(this), phone, LocalDate.now())
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        // WhatsApp se c'è, altrimenti si sceglie l'app
        val whatsapp = Intent(send).setPackage("com.whatsapp")
        val ok = runCatching { startActivity(whatsapp) }.isSuccess ||
            runCatching { startActivity(Intent.createChooser(send, "Manda le richieste")) }.isSuccess
        if (ok) askAfterSend = true
    }
}
