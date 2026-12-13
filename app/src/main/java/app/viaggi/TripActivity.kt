package app.viaggi

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale

/**
 * I dati del viaggio: nome, città (la guida), date, alloggio con la sua posizione, voli e trasporti, note.
 * Nuovo se non c'è [EXTRA_ID].
 */
class TripActivity : Activity() {

    companion object {
        const val EXTRA_ID = "viaggio"
        private const val REQUEST_PICK = 7
    }

    private lateinit var ui: Ui
    private lateinit var store: Store
    private var original: Trip? = null
    private var trip = Trip()
    private lateinit var name: EditText
    private lateinit var city: TextView
    private lateinit var from: TextView
    private lateinit var to: TextView
    private lateinit var stayName: EditText
    private lateinit var address: EditText
    private lateinit var position: TextView
    private lateinit var travel: EditText
    private lateinit var notes: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store.get(this)
        original = intent.getStringExtra(EXTRA_ID)?.let { store.trip(it) }
        trip = original ?: Trip()

        val (page, bar, _) = ui.pageWithBar(if (original == null) "Nuovo viaggio" else "Il viaggio",
            "Resta sui vostri telefoni, non va su internet")
        val body = page.body

        val main = ui.card(body, "Dove e quando")
        name = ui.field(main, "Nome del viaggio", trip.name, hint = "Es. Parigi con Anna e Marco")
        city = choice(main, "Città (la guida)", cityLabel()) { chooseCity() }
        from = choice(main, "Dal", trip.start?.let { Dates.long(it) } ?: "Scegli il giorno") { pickDate(true) }
        to = choice(main, "Al", trip.end?.let { Dates.long(it) } ?: "Scegli il giorno") { pickDate(false) }
        main.addView(android.view.View(this), ui.lp(height = ui.dp(6)))

        val stay = ui.card(body, "Dove dormite")
        stayName = ui.field(stay, "Nome (albergo, appartamento)", trip.stay.name, hint = "Es. Appartamento Marais")
        address = ui.field(stay, "Indirizzo", trip.stay.address, hint = "Es. 14 Rue Quincampoix, 75004 Paris")
        position = ui.text("", 14f, ui.color(R.color.muted))
        stay.addView(position, ui.lp(top = 10))
        showPosition()
        val buttons = ui.row()
        buttons.addView(ui.chip("Cerca l'indirizzo", ui.color(R.color.accent_text), ui.color(R.color.selected)) { geocode() })
        buttons.addView(ui.chip("Scegli sulla mappa", ui.color(R.color.accent_text), ui.color(R.color.selected)) { pickOnMap() },
            ui.lp(ui.wrap).apply { leftMargin = ui.dp(8) })
        stay.addView(buttons, ui.lp(top = 8, bottom = 8))

        val more = ui.card(body, "Viaggio")
        travel = ui.field(more, "Voli, treni, transfer", trip.travel, multiline = true,
            hint = "Es. Andata AZ316 6 gen, Fiumicino T1 8:40 → Parigi CDG T2B 10:50")
        notes = ui.field(more, "Note", trip.notes, multiline = true, hint = "Codici di prenotazione, numeri utili…")
        more.addView(android.view.View(this), ui.lp(height = ui.dp(6)))

        if (original != null) {
            body.addView(ui.text("Elimina questo viaggio", 15f, ui.color(R.color.error), bold = true).apply {
                setPadding(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(12))
                setOnClickListener { delete() }
            }, ui.lp(ui.wrap, top = 4))
        }

        bar.addView(ui.button("Salva") { save() }, ui.lp())
    }

    /** Un campo che non si scrive ma si tocca (città, date). */
    private fun choice(parent: android.widget.LinearLayout, label: String, value: String, onClick: () -> Unit): TextView {
        parent.addView(ui.text(label, 12.5f, ui.color(R.color.muted)), ui.lp(top = 10))
        val view = ui.text(value, 16f).apply {
            setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10))
            setOnClickListener { onClick() }
        }
        ui.touchable(view, 8)
        view.setOnClickListener { onClick() }
        parent.addView(view, ui.lp())
        parent.addView(android.view.View(this).apply { setBackgroundColor(ui.color(R.color.line)) }, ui.lp(height = 1))
        return view
    }

    private fun cityLabel(): String {
        if (trip.guideId.isEmpty()) return "Scegli la città"
        return store.guide(trip.guideId)?.let { "${it.name} (${it.country})" } ?: trip.guideId.replaceFirstChar { it.uppercase() }
    }

    private fun chooseCity() {
        val local = store.downloadedGuides().map { GuideEntry(it.id, it.name, it.country, it.version) }
        val wait = AlertDialog.Builder(this).setMessage("Cerco le guide…").show()
        Thread {
            val online = runCatching { Net.index() }.getOrNull()
            runOnUiThread {
                runCatching { wait.dismiss() }
                val all = (local + (online ?: emptyList())).distinctBy { it.id }.sortedBy { it.name }
                if (all.isEmpty()) {
                    Toast.makeText(this, "Senza internet non vedo le guide: riprova col Wi-Fi.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                AlertDialog.Builder(this)
                    .setTitle("Città")
                    .setItems(all.map { "${it.name} (${it.country})" }.toTypedArray()) { _, i ->
                        trip = trip.copy(guideId = all[i].id)
                        if (name.text.isBlank()) name.setText(all[i].name)
                        city.text = "${all[i].name} (${all[i].country})"
                    }
                    .show()
            }
        }.start()
    }

    private fun pickDate(start: Boolean) {
        val base = (if (start) trip.start else trip.end ?: trip.start) ?: LocalDate.now().plusDays(7)
        DatePickerDialog(this, { _, y, m, d ->
            val day = LocalDate.of(y, m + 1, d)
            trip = if (start) {
                // il ritorno non prima della partenza
                trip.copy(start = day, end = trip.end?.takeIf { it >= day } ?: day)
            } else {
                trip.copy(end = day, start = trip.start?.takeIf { it <= day } ?: day)
            }
            from.text = trip.start?.let { Dates.long(it) } ?: "Scegli il giorno"
            to.text = trip.end?.let { Dates.long(it) } ?: "Scegli il giorno"
        }, base.year, base.monthValue - 1, base.dayOfMonth).show()
    }

    private fun showPosition() {
        position.text = if (trip.stay.located) {
            String.format(Locale.ITALIAN, "✓ Posizione segnata (%.5f, %.5f): serve a «Torna a casa» e alla mappa.",
                trip.stay.lat, trip.stay.lon)
        } else {
            "Posizione non ancora segnata: cerca l'indirizzo (serve internet) o scegli il punto sulla mappa."
        }
        position.setTextColor(ui.color(if (trip.stay.located) R.color.ok else R.color.muted))
    }

    /** La posizione dall'indirizzo, con Nominatim di OpenStreetMap. */
    private fun geocode() {
        val text = address.text.toString().trim()
        if (text.isEmpty()) {
            Toast.makeText(this, "Scrivi prima l'indirizzo.", Toast.LENGTH_SHORT).show()
            return
        }
        val wait = AlertDialog.Builder(this).setMessage("Cerco «$text»…").show()
        Thread {
            val found = runCatching {
                val url = "https://nominatim.openstreetmap.org/search?format=json&limit=1&q=" + URLEncoder.encode(text, "UTF-8")
                val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                connection.setRequestProperty("User-Agent", "Viaggi-app/1 (Android)")
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                val json = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val a = JSONArray(json)
                if (a.length() == 0) null
                else a.getJSONObject(0).let { Triple(it.getString("lat").toDouble(), it.getString("lon").toDouble(), it.optString("display_name")) }
            }
            runOnUiThread {
                runCatching { wait.dismiss() }
                val result = found.getOrNull()
                when {
                    found.isFailure -> Toast.makeText(this, "Senza internet non posso cercare: scegli il punto sulla mappa.",
                        Toast.LENGTH_LONG).show()
                    result == null -> Toast.makeText(this, "Indirizzo non trovato: controllalo o scegli il punto sulla mappa.",
                        Toast.LENGTH_LONG).show()
                    else -> AlertDialog.Builder(this)
                        .setTitle("È questo?")
                        .setMessage(result.third)
                        .setPositiveButton("Sì") { _, _ ->
                            trip = trip.copy(stay = trip.stay.copy(lat = result.first, lon = result.second))
                            showPosition()
                        }
                        .setNegativeButton("No", null)
                        .show()
                }
            }
        }.start()
    }

    private fun pickOnMap() {
        if (trip.guideId.isEmpty() || !store.hasMap(trip.guideId)) {
            Toast.makeText(this, "Prima scegli la città e scarica la sua mappa.", Toast.LENGTH_LONG).show()
            return
        }
        val intent = Intent(this, MapActivity::class.java)
            .putExtra(MapActivity.EXTRA_PICK, true)
            .putExtra(MapActivity.EXTRA_GUIDE, trip.guideId)
        trip.stay.lat?.let { intent.putExtra(MapActivity.EXTRA_LAT, it) }
        trip.stay.lon?.let { intent.putExtra(MapActivity.EXTRA_LON, it) }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK && resultCode == RESULT_OK && data != null) {
            trip = trip.copy(stay = trip.stay.copy(lat = data.getDoubleExtra(MapActivity.EXTRA_LAT, 0.0),
                lon = data.getDoubleExtra(MapActivity.EXTRA_LON, 0.0)))
            showPosition()
        }
    }

    private fun collect(): Trip = trip.copy(
        name = name.text.toString().trim(),
        stay = trip.stay.copy(name = stayName.text.toString().trim(), address = address.text.toString().trim()),
        travel = travel.text.toString().trim(),
        notes = notes.text.toString().trim(),
    )

    private fun save() {
        val result = collect()
        if (result.guideId.isEmpty()) {
            Toast.makeText(this, "Scegli la città.", Toast.LENGTH_SHORT).show()
            return
        }
        // sul viaggio com'è adesso (dalla cassetta può essere arrivato altro): solo i campi cambiati qui
        val was = original
        val now = store.trip(result.id)
        fun <T> mine(new: T, old: T, current: T): T = if (new == old) current else new
        val merged = if (was == null || now == null) result else now.copy(
            name = mine(result.name, was.name, now.name),
            guideId = mine(result.guideId, was.guideId, now.guideId),
            start = mine(result.start, was.start, now.start),
            end = mine(result.end, was.end, now.end),
            stay = mine(result.stay, was.stay, now.stay),
            travel = mine(result.travel, was.travel, now.travel),
            notes = mine(result.notes, was.notes, now.notes),
        )
        val saved = store.save(merged)
        store.choose(saved)
        if (store.guide(saved.guideId) == null || !store.hasMap(saved.guideId)) {
            Downloads.start(this, saved.guideId, saved.name.ifEmpty { cityLabel() }, withMap = true) { finish() }
        } else {
            finish()
        }
    }

    private fun delete() {
        val trip = original ?: return
        AlertDialog.Builder(this)
            .setTitle("Eliminare «${trip.name}»?")
            .setMessage("Si cancellano date, alloggio, programma e luoghi aggiunti da questo telefono. La guida e la mappa restano.")
            .setPositiveButton("Elimina") { _, _ ->
                store.delete(trip)
                finish()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val now = collect()
        if (now == (original ?: Trip(id = trip.id))) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("Salvare le modifiche?")
            .setPositiveButton("Salva") { _, _ -> save() }
            .setNegativeButton("Non salvare") { _, _ -> finish() }
            .setNeutralButton("Annulla", null)
            .show()
    }
}
