package app.viaggi

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.Normalizer
import java.time.LocalDate
import java.util.UUID

/**
 * Aggiungere una tappa a un giorno del programma: un luogo della guida (con la foto, cercandolo per nome) oppure una
 * nota (pranzo, check-in, volo…), con l'ora se si vuole.
 */
class PlanAddActivity : Activity() {

    companion object {
        private const val EXTRA_DAY = "giorno"

        fun open(activity: Activity, day: LocalDate) {
            activity.startActivity(Intent(activity, PlanAddActivity::class.java).putExtra(EXTRA_DAY, day.toString()))
        }
    }

    private lateinit var ui: Ui
    private lateinit var store: Store
    private lateinit var trip: Trip
    private lateinit var day: LocalDate
    private var notes = false
    private var query = ""
    private var time = ""
    private lateinit var tabs: LinearLayout
    private lateinit var search: View
    private lateinit var placeBox: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var noteBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store.get(this)
        val current = store.current()
        val chosen = runCatching { LocalDate.parse(intent.getStringExtra(EXTRA_DAY)) }.getOrNull()
        if (current == null || chosen == null) {
            finish()
            return
        }
        trip = current
        day = chosen
        val page = ui.page("Aggiungi", Dates.title(day))
        tabs = ui.chipRow(page.header)
        (tabs.parent as? View)?.let { (it.layoutParams as? LinearLayout.LayoutParams)?.apply { topMargin = ui.dp(14); bottomMargin = 0 } }
        search = searchBox()
        page.header.addView(search, ui.lp(top = 12))

        placeBox = ui.column()
        list = ui.column()
        placeBox.addView(list, ui.lp())
        page.body.addView(placeBox, ui.lp())
        noteBox = ui.column()
        page.body.addView(noteBox, ui.lp())
        noteCard()

        notes = store.places(trip).isEmpty()
        show()
    }

    /** Le due etichette in cima e la parte che si vede. */
    private fun show() {
        tabs.removeAllViews()
        listOf(false to "Un luogo", true to "Una nota").forEachIndexed { i, (isNote, label) ->
            val on = isNote == notes
            tabs.addView(ui.chip(label, ui.color(if (on) R.color.header_start else R.color.on_header),
                ui.color(if (on) R.color.accent else R.color.on_header_chip)) {
                notes = isNote
                show()
            }, LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { if (i > 0) leftMargin = ui.dp(8) })
        }
        search.visibility = if (notes) View.GONE else View.VISIBLE
        placeBox.visibility = if (notes) View.GONE else View.VISIBLE
        noteBox.visibility = if (notes) View.VISIBLE else View.GONE
        if (!notes) fill()
    }

    private fun searchBox(): View {
        val box = ui.row().apply {
            background = ui.rounded(ui.color(R.color.card), 14)
            setPadding(ui.dp(12), 0, ui.dp(12), 0)
        }
        box.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = android.content.res.ColorStateList.valueOf(ui.color(R.color.muted))
        }, LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)))
        box.addView(EditText(this).apply {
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
        }, LinearLayout.LayoutParams(0, ui.wrap, 1f).apply { leftMargin = ui.dp(6) })
        return box
    }

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    /** I luoghi: prima quelli con più stelle, poi i più vicini a casa; quelli chiusi per lavori in fondo. */
    private fun fill() {
        list.removeAllViews()
        val all = store.places(trip)
        if (all.isEmpty()) {
            list.addView(ui.text("La guida non è ancora sul telefono: scaricala dalla home. Intanto puoi aggiungere una nota.",
                15f, ui.color(R.color.muted)), ui.lp().apply { leftMargin = ui.dp(4) })
            return
        }
        val planned = trip.planOf(day).map { it.placeId }.toSet()
        val home = trip.stay.takeIf { it.located }
        val q = norm(query.trim())
        val shown = all.filter { q.isEmpty() || norm(it.name + " " + it.zone).contains(q) }
            .map { p -> p to (home?.let { Geo.meters(it.lat!!, it.lon!!, p.lat, p.lon) }) }
            .sortedWith(compareBy({ it.first.shut }, { -trip.starsOf(it.first.id) }, { it.second ?: 0.0 }, { it.first.name }))
        if (shown.isEmpty()) {
            list.addView(ui.text("Nessun luogo con «${query.trim()}».", 15f, ui.color(R.color.muted)),
                ui.lp().apply { leftMargin = ui.dp(4) })
            return
        }
        list.addView(ui.text(if (home != null) "Prima quelli con le stelle, poi i più vicini a casa" else
            "Prima quelli con le stelle", 13f, ui.color(R.color.muted)), ui.lp(bottom = 8).apply { leftMargin = ui.dp(4) })
        val card = ui.card(list).apply { setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6)) }
        shown.forEachIndexed { i, (place, meters) ->
            if (i > 0) card.addView(View(this).apply { setBackgroundColor(ui.color(R.color.line)) },
                ui.lp(height = 1).apply { leftMargin = ui.dp(68) })
            val status = when {
                place.shut -> "chiuso per lavori"
                place.closedOn(day) -> "chiuso questo giorno"
                place.id in planned -> "già nel programma di questo giorno"
                else -> ""
            }
            card.addView(placeRow(place, status, meters), ui.lp())
        }
    }

    private fun placeRow(place: Place, status: String, meters: Double?): View {
        val row = ui.row().apply { setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8)) }
        val size = ui.dp(56)
        val color = Categories.of(place).color
        val picture = FrameLayout(this).apply {
            background = ui.rounded((color and 0x00FFFFFF) or 0x24000000, 12)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        val file = store.photoFile(trip.guideId, place)?.takeIf { it.length() > 0 }
        if (file != null) {
            picture.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                Photos.thumb(this, file, size)
            }, FrameLayout.LayoutParams(ui.match, ui.match))
        } else {
            // senza foto: il colore della categoria con lo spillo
            picture.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_place)
                imageTintList = android.content.res.ColorStateList.valueOf(color)
            }, FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), android.view.Gravity.CENTER))
        }
        row.addView(picture, LinearLayout.LayoutParams(size, size).apply { rightMargin = ui.dp(12) })

        val texts = ui.column()
        val stars = trip.starsOf(place.id)
        val title = (if (stars > 0) "★".repeat(stars) + " " else "") + place.name
        texts.addView(ui.text(title, 15.5f).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (stars > 0) text = android.text.SpannableString(title).apply {
                setSpan(android.text.style.ForegroundColorSpan(ui.color(R.color.accent)), 0, stars, 0)
            }
        })
        val about = listOf(place.zone, Dates.duration(place.minutes)).filter { it.isNotEmpty() }.joinToString(" · ")
        if (about.isNotEmpty()) texts.addView(ui.text(about, 12.5f, ui.color(R.color.muted)).apply { maxLines = 1 })
        if (status.isNotEmpty()) {
            texts.addView(ui.text(status, 12.5f, ui.color(if (status.startsWith("già")) R.color.accent_text else R.color.warn),
                bold = true), ui.lp(top = 1))
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ui.wrap, 1f))
        if (meters != null) {
            row.addView(ui.text(Geo.distance(meters), 13f, ui.color(R.color.muted)),
                LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { leftMargin = ui.dp(8) })
        }
        ui.touchable(row, 12)
        row.setOnClickListener {
            Plan.askTime(this, "") { chosen -> add(PlanItem(UUID.randomUUID().toString(), day, chosen, place.id), place.name) }
        }
        return row
    }

    /** La nota: che cosa (con le più comuni a un tocco), l'ora e il pulsante. */
    private fun noteCard() {
        val card = ui.card(noteBox)
        val field = ui.field(card, "La nota", "", multiline = true, hint = "Es. Pranzo da Chez Janou")
        val quick = ui.chipRow(card)
        listOf("Colazione", "Pranzo", "Cena", "Aperitivo", "Check-in", "Check-out", "Volo", "Treno", "Riposo").forEachIndexed { i, word ->
            quick.addView(ui.chip(word, ui.color(R.color.accent_text), ui.color(R.color.selected)) {
                val now = field.text.toString().trim()
                field.setText(if (now.isEmpty()) "$word " else "$now · $word ")
                field.setSelection(field.text.length)
                field.requestFocus()
            }, LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { if (i > 0) leftMargin = ui.dp(8) })
        }
        (quick.parent as? View)?.let { (it.layoutParams as? LinearLayout.LayoutParams)?.topMargin = ui.dp(10) }

        lateinit var timeLabel: TextView
        val row = ui.menuRow(card, "Ora", "Nessuna · tocca per sceglierla", R.drawable.ic_calendar) {
            Plan.askTime(this, time) { chosen ->
                time = chosen
                timeLabel.text = if (chosen.isEmpty()) "Nessuna · tocca per sceglierla" else chosen
            }
        }
        timeLabel = (row.getChildAt(1) as LinearLayout).getChildAt(1) as TextView

        card.addView(ui.button("Aggiungi al programma") {
            val text = field.text.toString().trim().trimEnd('·', ' ')
            if (text.isEmpty()) {
                Toast.makeText(this, "Scrivi prima la nota.", Toast.LENGTH_SHORT).show()
                return@button
            }
            add(PlanItem(UUID.randomUUID().toString(), day, time, "", text), text)
        }, ui.lp(top = 8, bottom = 8))
    }

    private fun add(item: PlanItem, label: String) {
        val fresh = store.trip(trip.id) ?: trip
        store.save(fresh.copy(plan = fresh.plan + item))
        Toast.makeText(this, "«$label» aggiunto a ${Dates.long(day)}" + if (item.time.isNotEmpty()) " alle ${item.time}" else "",
            Toast.LENGTH_SHORT).show()
        finish()
    }
}
