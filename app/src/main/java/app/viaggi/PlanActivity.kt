package app.viaggi

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import java.time.LocalDate
import java.util.UUID

/**
 * Il programma: un riquadro per giorno con le tappe (luoghi della guida o note libere, con l'ora se c'è).
 * Tocco su una tappa: apri, cambia ora, sposta, togli. Passa agli altri telefoni col QR del viaggio.
 */
class PlanActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store.get(this)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val trip = store.current()
        if (trip == null) {
            finish()
            return
        }
        val page = ui.page("Programma", Dates.range(trip.start, trip.end))
        val body = page.body
        if (trip.days.isEmpty()) {
            val card = ui.card(body)
            card.addView(ui.text("Metti prima le date del viaggio (home › Il viaggio).", 15f), ui.lp(bottom = 6))
            return
        }
        val today = LocalDate.now()
        trip.days.forEach { day ->
            val title = Dates.title(day) + if (day == today) " · oggi" else ""
            val card = ui.card(body, title)
            val items = trip.planOf(day)
            items.forEachIndexed { i, item ->
                if (i > 0) ui.divider(card)
                val place = item.placeId.takeIf { it.isNotEmpty() }?.let { store.place(trip, it) }
                val color = place?.let { Categories.of(it).color } ?: ui.color(R.color.muted)
                val warn = place != null && place.closedOn(day) && !place.shut
                val subtitle = listOfNotNull(
                    if (warn) "attenzione: questo giorno è chiuso" else null,
                    if (place?.shut == true) "chiuso per lavori" else null,
                    place?.let { Dates.duration(it.minutes) }?.takeIf { it.isNotEmpty() },
                    item.text.takeIf { place != null && it.isNotEmpty() },
                ).joinToString(" · ")
                val row = ui.line(card, ui.dot(color, 10), place?.name ?: item.text.ifEmpty { "—" }, subtitle, item.time)
                if (warn || place?.shut == true) {
                    ((row.getChildAt(1) as LinearLayout).getChildAt(1) as? android.widget.TextView)?.setTextColor(ui.color(R.color.warn))
                }
                ui.touchable(row, 12)
                row.setOnClickListener { itemMenu(trip, item, place, items) }
            }
            val add = ui.text("+ Aggiungi", 15f, ui.color(R.color.accent_text), bold = true).apply {
                setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(8))
                setOnClickListener { add(trip, day) }
            }
            card.addView(add, ui.lp(ui.wrap))
        }
        body.addView(ui.text("Il programma passa agli altri col QR del viaggio (home › menu › Passa il viaggio).",
            12.5f, ui.color(R.color.muted)), ui.lp(top = 4).apply { leftMargin = ui.dp(4) })
    }

    private fun add(trip: Trip, day: LocalDate) {
        AlertDialog.Builder(this)
            .setTitle(Dates.title(day))
            .setItems(arrayOf("Un luogo della guida", "Una nota (pranzo, check-in, volo…)")) { _, which ->
                if (which == 0) choosePlace(trip, day) else writeNote(trip, day, null)
            }
            .show()
    }

    private fun choosePlace(trip: Trip, day: LocalDate) {
        val places = store.places(trip).sortedWith(compareBy({ -trip.starsOf(it.id) }, { it.name }))
        if (places.isEmpty()) {
            android.widget.Toast.makeText(this, "La guida non è ancora sul telefono.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val labels = places.map { p ->
            (if (trip.starsOf(p.id) > 0) "★".repeat(trip.starsOf(p.id)) + " " else "") + p.name +
                (if (p.shut) " (chiuso per lavori)" else if (p.closedOn(day)) " (chiuso questo giorno)" else "")
        }
        AlertDialog.Builder(this)
            .setTitle("Quale luogo?")
            .setItems(labels.toTypedArray()) { _, i ->
                Plan.askTime(this, "") { time ->
                    val fresh = store.trip(trip.id) ?: trip
                    store.save(fresh.copy(plan = fresh.plan + PlanItem(UUID.randomUUID().toString(), day, time, places[i].id)))
                    render()
                }
            }
            .show()
    }

    private fun writeNote(trip: Trip, day: LocalDate, item: PlanItem?) {
        val edit = EditText(this).apply {
            setText(item?.text ?: "")
            hint = "Es. Pranzo da Chez Janou"
        }
        val box = ui.column().apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), 0) }
        box.addView(edit, ui.lp())
        AlertDialog.Builder(this)
            .setTitle(if (item == null) "Nota" else "Cambia la nota")
            .setView(box)
            .setPositiveButton("OK") { _, _ ->
                val text = edit.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                val fresh = store.trip(trip.id) ?: trip
                if (item == null) {
                    Plan.askTime(this, "") { time ->
                        val again = store.trip(trip.id) ?: fresh
                        store.save(again.copy(plan = again.plan + PlanItem(UUID.randomUUID().toString(), day, time, "", text)))
                        render()
                    }
                } else {
                    store.save(fresh.copy(plan = fresh.plan.map { if (it.id == item.id) it.copy(text = text) else it }))
                    render()
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun itemMenu(trip: Trip, item: PlanItem, place: Place?, sameDay: List<PlanItem>) {
        val options = mutableListOf<Pair<String, () -> Unit>>()
        if (place != null) options += "Apri la scheda" to { PlaceActivity.open(this, place.id) }
        if (place != null) options += "Sulla mappa" to { MapActivity.showPlace(this, place.id) }
        options += (if (item.time.isEmpty()) "Metti l'ora" else "Cambia l'ora (${item.time})") to {
            Plan.askTime(this, item.time) { time -> update(trip) { list -> list.map { if (it.id == item.id) it.copy(time = time) else it } } }
        }
        options += (if (place == null) "Cambia la nota" else if (item.text.isEmpty()) "Aggiungi una nota" else "Cambia la nota") to {
            if (place == null) writeNote(trip, item.day, item) else noteOnPlace(trip, item)
        }
        val index = sameDay.indexOf(item)
        if (index > 0 && item.time.isEmpty() && sameDay[index - 1].time.isEmpty()) {
            options += "Sposta prima" to { swap(trip, item, sameDay[index - 1]) }
        }
        if (index in 0 until sameDay.size - 1 && item.time.isEmpty() && sameDay[index + 1].time.isEmpty()) {
            options += "Sposta dopo" to { swap(trip, item, sameDay[index + 1]) }
        }
        if (trip.days.size > 1) options += "Sposta a un altro giorno" to { moveDay(trip, item) }
        options += "Togli dal programma" to { update(trip) { list -> list.filter { it.id != item.id } } }
        AlertDialog.Builder(this)
            .setTitle(place?.name ?: item.text)
            .setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }
            .show()
    }

    private fun noteOnPlace(trip: Trip, item: PlanItem) {
        val edit = EditText(this).apply {
            setText(item.text)
            hint = "Es. biglietti già presi per le 10:30"
        }
        val box = ui.column().apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), 0) }
        box.addView(edit, ui.lp())
        AlertDialog.Builder(this)
            .setTitle("Nota")
            .setView(box)
            .setPositiveButton("OK") { _, _ ->
                val text = edit.text.toString().trim()
                update(trip) { list -> list.map { if (it.id == item.id) it.copy(text = text) else it } }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    /** Scambia due tappe senza ora (l'ordine nell'elenco è l'ordine della giornata). */
    private fun swap(trip: Trip, a: PlanItem, b: PlanItem) {
        update(trip) { list ->
            val i = list.indexOfFirst { it.id == a.id }
            val j = list.indexOfFirst { it.id == b.id }
            if (i < 0 || j < 0) list else list.toMutableList().also { it[i] = b; it[j] = a }
        }
    }

    private fun moveDay(trip: Trip, item: PlanItem) {
        val days = trip.days.filter { it != item.day }
        AlertDialog.Builder(this)
            .setTitle("In che giorno?")
            .setItems(days.map { Dates.title(it) }.toTypedArray()) { _, i ->
                update(trip) { list -> list.map { if (it.id == item.id) it.copy(day = days[i]) else it } }
            }
            .show()
    }

    private fun update(trip: Trip, change: (List<PlanItem>) -> List<PlanItem>) {
        val fresh = store.trip(trip.id) ?: trip
        store.save(fresh.copy(plan = change(fresh.plan)))
        render()
    }
}
