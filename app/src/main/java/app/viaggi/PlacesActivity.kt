package app.viaggi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.Normalizer
import java.time.LocalDate

/**
 * L'elenco dei luoghi: cerca per nome, filtra per categoria o per stelle, in ordine di distanza (da dove sei, se il
 * telefono lo sa, altrimenti da casa).
 */
class PlacesActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var store: Store
    private var trip: Trip? = null
    private var filter = "tutti"
    private var query = ""
    private lateinit var list: LinearLayout
    private lateinit var chips: LinearLayout
    private lateinit var summary: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store.get(this)
        val page = ui.page("Luoghi", store.current()?.let { store.guide(it.guideId)?.name } ?: "")
        val box = ui.row().apply {
            background = ui.rounded(ui.color(R.color.card), 14)
            setPadding(ui.dp(12), 0, ui.dp(12), 0)
        }
        box.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = android.content.res.ColorStateList.valueOf(ui.color(R.color.muted))
        }, LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)))
        val search = EditText(this).apply {
            hint = "Cerca un luogo"
            background = null
            isSingleLine = true
            textSize = 16f
            setTextColor(ui.color(R.color.ink))
            setHintTextColor(ui.color(R.color.muted))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString() ?: ""
                    fill()
                }
            })
        }
        box.addView(search, LinearLayout.LayoutParams(0, ui.wrap, 1f).apply { leftMargin = ui.dp(6) })
        page.header.addView(box, ui.lp(top = 14))
        chips = ui.chipRow(page.body)
        summary = ui.text("", 13f, ui.color(R.color.muted))
        page.body.addView(summary, ui.lp(bottom = 8).apply { leftMargin = ui.dp(4) })
        list = ui.column()
        page.body.addView(list, ui.lp())
    }

    override fun onResume() {
        super.onResume()
        trip = store.current()
        fill()
    }

    @SuppressLint("MissingPermission")
    private fun here(): Location? {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val recent = System.currentTimeMillis() - 30 * 60_000
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { it.time > recent }
            .maxByOrNull { it.time }
    }

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    private fun fill() {
        val t = trip
        list.removeAllViews()
        chips.removeAllViews()
        if (t == null) {
            summary.text = "Crea prima un viaggio."
            return
        }
        val all = store.places(t)
        if (all.isEmpty()) {
            summary.text = "La guida non è ancora sul telefono: scaricala dalla home."
            return
        }
        val guide = store.guide(t.guideId)
        // il punto da cui misurare: tu (se sei in città), altrimenti casa, altrimenti il centro
        val me = here()?.takeIf { loc ->
            guide == null || guide.bbox.size < 4 || (loc.longitude in guide.bbox[0]..guide.bbox[2] && loc.latitude in guide.bbox[1]..guide.bbox[3])
        }
        val (fromLat, fromLon, fromLabel) = when {
            me != null -> Triple(me.latitude, me.longitude, "da te")
            t.stay.located -> Triple(t.stay.lat!!, t.stay.lon!!, "da casa")
            guide != null -> Triple(guide.lat, guide.lon, "dal centro")
            else -> Triple(all[0].lat, all[0].lon, "")
        }

        // le etichette: tutti, con stelle, poi le categorie presenti
        val options = mutableListOf("tutti" to "Tutti (${all.size})")
        val starred = all.count { t.starsOf(it.id) > 0 }
        if (starred > 0) options += "stelle" to "★ Con stelle ($starred)"
        Categories.all.forEach { c ->
            val n = all.count { Categories.of(it).id == c.id }
            if (n > 0) options += c.id to "${c.label} ($n)"
        }
        options.forEachIndexed { i, (id, label) ->
            val on = id == filter
            chips.addView(ui.chip(label, ui.color(if (on) R.color.on_header else R.color.ink),
                ui.color(if (on) R.color.header_end else R.color.card)) {
                filter = id
                fill()
            }, LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { if (i > 0) leftMargin = ui.dp(8) })
        }

        val q = norm(query.trim())
        val shown = all.filter {
            when (filter) {
                "tutti" -> true
                "stelle" -> t.starsOf(it.id) > 0
                else -> Categories.of(it).id == filter
            }
        }.filter { q.isEmpty() || norm(it.name + " " + it.zone + " " + it.metro).contains(q) }
            .map { it to Geo.meters(fromLat, fromLon, it.lat, it.lon) }
            .sortedWith(if (filter == "stelle") compareBy({ -t.starsOf(it.first.id) }, { it.second }) else compareBy { it.second })
        summary.text = when {
            shown.isEmpty() -> "Nessun luogo."
            filter == "stelle" -> "${shown.size} luoghi, prima i più importanti, poi i più vicini $fromLabel"
            else -> "${shown.size} luoghi, i più vicini $fromLabel per primi"
        }

        val today = LocalDate.now()
        val during = Phase.of(t, today) is Phase.During
        val card = ui.card(list)
        shown.forEachIndexed { i, (place, meters) ->
            if (i > 0) ui.divider(card)
            val status = when {
                place.shut -> "chiuso per lavori"
                during && place.closedOn(today) -> "chiuso oggi"
                else -> Dates.closedDuring(place, t.days)
            }
            val subtitle = listOf(place.zone, status).filter { it.isNotEmpty() }.joinToString(" · ")
            val mark = ui.dot(Categories.of(place).color, 12).apply { alpha = if (place.id in t.visited) 0.4f else 1f }
            val stars = t.starsOf(place.id)
            val title = (if (stars > 0) "★".repeat(stars) + " " else "") + place.name + (if (place.id in t.visited) " ✓" else "")
            val row = ui.line(card, mark, title, subtitle, Geo.distance(meters))
            if (status.isNotEmpty()) {
                (((row.getChildAt(1) as LinearLayout).getChildAt(1)) as? TextView)?.setTextColor(ui.color(R.color.warn))
            }
            if (stars > 0) (((row.getChildAt(1) as LinearLayout).getChildAt(0)) as? TextView)?.let { tv ->
                val s = android.text.SpannableString(tv.text)
                s.setSpan(android.text.style.ForegroundColorSpan(ui.color(R.color.accent)), 0, stars, 0)
                tv.text = s
            }
            ui.touchable(row, 12)
            row.setOnClickListener { PlaceActivity.open(this, place.id) }
        }
        if (shown.isEmpty()) card.visibility = View.GONE
    }
}
