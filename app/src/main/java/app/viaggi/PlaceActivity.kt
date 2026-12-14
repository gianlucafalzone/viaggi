package app.viaggi

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import java.util.UUID

/** La scheda di un luogo: la foto, avvisi, i giorni del viaggio in cui è chiuso, orari, prezzo, metro, consiglio, azioni. */
class PlaceActivity : Activity() {

    companion object {
        private const val EXTRA_ID = "luogo"

        fun open(activity: Activity, id: String) {
            activity.startActivity(Intent(activity, PlaceActivity::class.java).putExtra(EXTRA_ID, id))
        }
    }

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

    /** Da 1 a 3 stelle, per dire quanto ci tenete; passano col viaggio agli altri telefoni. */
    private fun askStars(trip: Trip, place: Place, now: Int) {
        val labels = (3 downTo 0).map { n -> (if (n > 0) Stars.text(n, true) + "  " else "") + Stars.meaning[n] }
        AlertDialog.Builder(this)
            .setTitle("Quanto ci tenete?")
            .setSingleChoiceItems(labels.toTypedArray(), 3 - now) { dialog, i ->
                store.save((store.trip(trip.id) ?: trip).withStars(place.id, 3 - i))
                dialog.dismiss()
                render()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun render() {
        val trip = store.current()
        val place = trip?.let { t -> intent.getStringExtra(EXTRA_ID)?.let { store.place(t, it) } }
        if (trip == null || place == null) {
            finish()
            return
        }
        val category = Categories.of(place)
        val page = ui.page(place.name, listOf(category.one, place.zone).filter { it.isNotEmpty() }.joinToString(" · "))
        val body = page.body

        // le azioni, subito sotto il titolo
        val actions = ui.chipRow(page.header)
        val stars = trip.starsOf(place.id)
        val seen = place.id in trip.visited
        fun chip(label: String, on: Boolean = false, onClick: () -> Unit) {
            actions.addView(ui.chip(label, ui.color(if (on) R.color.header_start else R.color.on_header),
                ui.color(if (on) R.color.accent else R.color.on_header_chip), onClick),
                LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { rightMargin = ui.dp(8) })
        }
        chip(if (stars > 0) Stars.text(stars) else "☆ Stelle", stars > 0) { askStars(trip, place, stars) }
        chip(if (seen) "✓ Visto" else "Visto", seen) {
            val fresh = store.trip(trip.id) ?: trip
            store.save(fresh.copy(visited = if (seen) fresh.visited - place.id else fresh.visited + place.id))
            render()
        }
        chip("Sulla mappa") { MapActivity.showPlace(this, place.id) }
        chip("Nel programma") { addToPlan(trip, place) }
        chip("Portami lì") { Navigate.walk(this, place.lat, place.lon, place.name) }
        (actions.parent as? android.view.View)?.let { (it.layoutParams as? LinearLayout.LayoutParams)?.topMargin = ui.dp(14) }

        // la foto, per farsi un'idea (se manca e c'è rete la scarica e ridisegna la scheda)
        if (!place.mine) Photos.show(this, ui, body, trip.guideId, place) { render() }

        if (place.warning.isNotEmpty()) {
            val card = ui.card(body, "Attenzione")
            card.addView(ui.text(place.warning, 15f, ui.color(R.color.warn)), ui.lp(bottom = 6))
        }

        // i giorni del viaggio: aperto o chiuso
        if (trip.days.isNotEmpty() && place.hours.isNotEmpty() && !place.shut) {
            val card = ui.card(body, "Nei giorni del viaggio")
            val row = ui.row()
            trip.days.forEach { day ->
                val closed = place.closedOn(day)
                val cell = ui.column().apply {
                    gravity = android.view.Gravity.CENTER
                    setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8))
                    background = ui.rounded(ui.color(if (closed) R.color.closed_bg else R.color.open_bg), 12)
                }
                cell.addView(ui.text(Dates.short(day), 13f, bold = true).apply { gravity = android.view.Gravity.CENTER })
                cell.addView(ui.text(if (closed) "chiuso" else "aperto", 12f,
                    ui.color(if (closed) R.color.error else R.color.ok)).apply { gravity = android.view.Gravity.CENTER })
                row.addView(cell, LinearLayout.LayoutParams(0, ui.wrap, 1f).apply {
                    leftMargin = ui.dp(3)
                    rightMargin = ui.dp(3)
                })
            }
            card.addView(row, ui.lp(bottom = 8))
        }

        val info = ui.card(body, "Da sapere")
        fun item(label: String, value: String) {
            if (value.isEmpty()) return
            info.addView(ui.text(label, 12.5f, ui.color(R.color.muted)), ui.lp(top = 6))
            info.addView(ui.text(value, 15.5f), ui.lp(top = 1))
        }
        item("Orari", place.hours)
        item("Prezzo", place.price + if (place.book) "\nMeglio prenotare online (biglietto con l'orario)." else "")
        item("Quanto tempo", Dates.duration(place.minutes).replaceFirstChar { it.uppercase() })
        item("Metro", place.metro)
        if (trip.stay.located) {
            val m = Geo.meters(trip.stay.lat!!, trip.stay.lon!!, place.lat, place.lon)
            item("Da casa", "${Geo.distance(m)} · ${Geo.walk(m)}")
        }
        info.addView(android.view.View(this), ui.lp(height = ui.dp(8)))

        if (place.description.isNotEmpty() || place.tip.isNotEmpty()) {
            val card = ui.card(body, if (place.mine) "Nota" else "Perché andarci")
            if (place.description.isNotEmpty()) card.addView(ui.text(place.description, 15.5f).apply {
                setLineSpacing(0f, 1.15f)
            }, ui.lp(bottom = 6))
            if (place.tip.isNotEmpty()) {
                card.addView(ui.text("Consiglio", 12.5f, ui.color(R.color.accent_text), bold = true), ui.lp(top = 6))
                card.addView(ui.text(place.tip, 15f).apply { setLineSpacing(0f, 1.15f) }, ui.lp(top = 2, bottom = 6))
            }
        }

        val more = ui.card(body)
        if (place.site.isNotEmpty()) {
            ui.menuRow(more, "Sito ufficiale", "Orari e biglietti aggiornati (serve internet)", R.drawable.ic_info) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(place.site))) }
            }
        }
        if (place.mine) {
            ui.menuRow(more, "Togli questo luogo", "Lo hai aggiunto tu: si toglie anche dal programma", R.drawable.ic_delete,
                divider = place.site.isNotEmpty(), tint = ui.color(R.color.error)) {
                AlertDialog.Builder(this)
                    .setMessage("Togliere «${place.name}»?")
                    .setPositiveButton("Togli") { _, _ ->
                        val fresh = store.trip(trip.id) ?: trip
                        store.save(fresh.copy(custom = fresh.custom.filter { it.id != place.id },
                            plan = fresh.plan.filter { it.placeId != place.id }))
                        finish()
                    }
                    .setNegativeButton("Annulla", null)
                    .show()
            }
        }
        if (more.childCount == 0) more.visibility = android.view.View.GONE
        if (store.guide(trip.guideId)?.checked?.isNotEmpty() == true && !place.mine) {
            body.addView(ui.text("Orari e prezzi controllati a ${store.guide(trip.guideId)!!.checked}: possono cambiare.",
                12.5f, ui.color(R.color.muted)), ui.lp(top = 4).apply { leftMargin = ui.dp(4) })
        }
    }

    /** Aggiungere il luogo a un giorno del programma (con l'ora, se si vuole). */
    private fun addToPlan(trip: Trip, place: Place) {
        val days = trip.days
        if (days.isEmpty()) {
            android.widget.Toast.makeText(this, "Metti prima le date del viaggio.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val labels = days.map { day ->
            val n = trip.planOf(day).size
            Dates.title(day) + (if (place.closedOn(day) && !place.shut) " · chiuso!" else "") + if (n > 0) " ($n)" else ""
        }
        AlertDialog.Builder(this)
            .setTitle("In che giorno?")
            .setItems(labels.toTypedArray()) { _, i ->
                Plan.askTime(this, "") { time ->
                    val fresh = store.trip(trip.id) ?: trip
                    store.save(fresh.copy(plan = fresh.plan + PlanItem(UUID.randomUUID().toString(), days[i], time, place.id)))
                    android.widget.Toast.makeText(this, "Aggiunto a ${Dates.long(days[i])}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }
}

/** Piccoli pezzi del programma usati da più schermate. */
object Plan {
    /** Chiede l'ora (facoltativa): [done] riceve «09:30» o «» per nessuna. */
    fun askTime(activity: Activity, current: String, done: (String) -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle("A che ora?")
            .setItems(arrayOf("Nessuna ora", "Scegli l'ora…")) { _, which ->
                if (which == 0) {
                    done("")
                } else {
                    val h = current.substringBefore(':').toIntOrNull() ?: 10
                    val m = current.substringAfter(':', "").toIntOrNull() ?: 0
                    android.app.TimePickerDialog(activity, { _, hour, minute ->
                        done(String.format("%02d:%02d", hour, minute))
                    }, h, m, true).show()
                }
            }
            .show()
    }}
