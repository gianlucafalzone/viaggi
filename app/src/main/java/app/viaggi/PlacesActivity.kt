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
        }.filter { q.isEmpty() || norm(it.name + " " + it.zone + " " + it.metro + " " + Categories.of(it).label).contains(q) }
            .map { it to Geo.meters(fromLat, fromLon, it.lat, it.lon) }
            .sortedWith(if (filter == "stelle") compareBy({ -t.starsOf(it.first.id) }, { it.second }) else compareBy { it.second })
        summary.text = when {
            shown.isEmpty() -> "Nessun luogo."
            filter == "stelle" -> "${shown.size} luoghi, prima i più importanti, poi i più vicini $fromLabel"
            else -> "${shown.size} luoghi, i più vicini $fromLabel per primi"
        }

        val today = LocalDate.now()
        val during = Phase.of(t, today) is Phase.During
        val card = PlaceRow.card(ui, list)
        shown.forEachIndexed { i, (place, meters) ->
            val status = when {
                place.shut -> "chiuso per lavori"
                during && place.closedOn(today) -> "chiuso oggi"
                else -> Dates.closedDuring(place, t.days)
            }
            PlaceRow.add(this, ui, card, t, place, status, ui.color(R.color.warn), Geo.distance(meters), divider = i > 0) {
                PlaceActivity.open(this, place.id)
            }
        }
        if (shown.isEmpty()) card.visibility = View.GONE
    }
}

/**
 * La riga di un luogo negli elenchi (Luoghi, Aggiungi al programma): la foto piccola (o lo spillo del colore della
 * categoria), stelle e nome, zona e durata, l'avviso ([status], es. «chiuso oggi») e a destra la distanza.
 * I luoghi già visti hanno la spunta e la foto più chiara.
 */
object PlaceRow {
    /** La scheda che contiene le righe. */
    fun card(ui: Ui, parent: LinearLayout): LinearLayout =
        ui.card(parent).apply { setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6)) }

    fun add(activity: Activity, ui: Ui, card: LinearLayout, trip: Trip, place: Place, status: String, statusColor: Int,
            right: String?, divider: Boolean, onClick: () -> Unit) {
        if (divider) card.addView(View(activity).apply { setBackgroundColor(ui.color(R.color.line)) },
            ui.lp(height = 1).apply { leftMargin = ui.dp(72) })
        val row = ui.row().apply { setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8)) }
        val size = ui.dp(56)
        val color = Categories.of(place).color
        val seen = place.id in trip.visited
        val picture = android.widget.FrameLayout(activity).apply {
            background = ui.rounded((color and 0x00FFFFFF) or 0x24000000, 12)
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            alpha = if (seen) 0.45f else 1f
        }
        val file = Store.get(activity).photoFile(trip.guideId, place)?.takeIf { it.length() > 0 }
        if (file != null) {
            picture.addView(ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = place.name
                Photos.thumb(this, file, size)
            }, android.widget.FrameLayout.LayoutParams(ui.match, ui.match))
        } else {
            picture.addView(ImageView(activity).apply {
                setImageResource(if (place.breakfast) R.drawable.ic_coffee else R.drawable.ic_place)
                imageTintList = android.content.res.ColorStateList.valueOf(color)
            }, android.widget.FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), android.view.Gravity.CENTER))
        }
        row.addView(picture, LinearLayout.LayoutParams(size, size).apply { rightMargin = ui.dp(12) })

        val texts = ui.column()
        val stars = trip.starsOf(place.id)
        val title = (if (stars > 0) "★".repeat(stars) + " " else "") + place.name + if (seen) " ✓" else ""
        texts.addView(ui.text(android.text.SpannableString(title).apply {
            if (stars > 0) setSpan(android.text.style.ForegroundColorSpan(ui.color(R.color.accent)), 0, stars, 0)
        }, 15.5f).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val about = listOf(place.zone, Dates.duration(place.minutes)).filter { it.isNotEmpty() }.joinToString(" · ")
        if (about.isNotEmpty()) texts.addView(ui.text(about, 12.5f, ui.color(R.color.muted)).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (status.isNotEmpty()) texts.addView(ui.text(status, 12.5f, statusColor, bold = true), ui.lp(top = 1))
        row.addView(texts, LinearLayout.LayoutParams(0, ui.wrap, 1f))
        if (right != null) {
            row.addView(ui.text(right, 13f, ui.color(R.color.muted)),
                LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { leftMargin = ui.dp(8) })
        }
        ui.touchable(row, 12)
        row.setOnClickListener { onClick() }
        card.addView(row, ui.lp())
    }
}
