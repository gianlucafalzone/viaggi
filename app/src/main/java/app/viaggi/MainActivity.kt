package app.viaggi

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import java.time.LocalDate

/**
 * La home: il viaggio di adesso (date, a che punto siamo), cosa c'è in programma oggi, e le tessere per mappa,
 * luoghi, programma, «Torna a casa», cose utili e i dati del viaggio. I tre puntini aprono il menu.
 */
class MainActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var store: Store
    private var offer: Release.Offer? = null
    private var weatherAsked = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store.get(this)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        render()
        Updater.check(this) {
            if (it != offer) {
                offer = it
                if (!isFinishing && !isDestroyed) render()
            }
        }
        refreshWeather()
        store.current()?.let { t ->
            GuideUpdate.check(this, t.guideId) {
                Toast.makeText(this, "Guida di ${it.name} aggiornata: ${it.places.size} luoghi, ${it.phrases.size} frasi.",
                    Toast.LENGTH_LONG).show()
                render()
            }
        }
        // con la cassetta: prende subito quello che hanno cambiato gli altri
        store.current()?.takeIf { it.sync.isNotEmpty() }?.let { t ->
            Sync.listener = { if (!isFinishing && !isDestroyed) render() }
            Sync.soon(this, t.id, delay = 0)
        }
    }

    override fun onPause() {
        super.onPause()
        Sync.listener = null
    }

    /** Un viaggio arrivato da un messaggio («Condividi» › Viaggi). */
    private fun handle(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        intent.action = null
        Receive.code(this, text) { render() }
    }

    private fun render() {
        ui.edgeToEdge()
        val trip = store.current()
        val guide = trip?.let { store.guide(it.guideId) }
        val today = LocalDate.now()

        val header = ui.column().apply { background = ui.headerBackground() }
        val top = ui.row()
        top.addView(ui.text("VIAGGI", 12f, ui.color(R.color.on_header_muted), bold = true).apply { letterSpacing = 0.12f },
            LinearLayout.LayoutParams(0, ui.wrap, 1f))
        val (menu, dot) = ui.menuButton(ui.color(R.color.on_header), ui.color(R.color.on_header_chip)) {
            startActivity(Intent(this, MenuActivity::class.java))
        }
        dot.visibility = if ((offer ?: Updater.last) != null) View.VISIBLE else View.GONE
        top.addView(menu)
        header.addView(top, ui.lp())
        header.addView(ui.text(trip?.name?.ifEmpty { guide?.name } ?: "Benvenuto", 30f, ui.color(R.color.on_header), bold = true),
            ui.lp(top = 4))
        if (trip != null) {
            header.addView(ui.text(Dates.range(trip.start, trip.end), 15f, ui.color(R.color.on_header_muted)), ui.lp(top = 2))
            val phase = when (val p = Phase.of(trip, today)) {
                is Phase.Before -> if (p.days == 1L) "Si parte domani!" else "Si parte tra ${p.days} giorni"
                is Phase.During -> "Giorno ${p.day} di ${p.of} · ${Dates.long(today)}"
                Phase.After -> "Viaggio finito"
                Phase.Undated -> ""
            }
            if (phase.isNotEmpty()) {
                header.addView(ui.pill(phase, ui.color(R.color.accent), ui.color(R.color.header_start)).apply {
                    textSize = 13f
                }, LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { topMargin = ui.dp(10) })
            }
        }

        val body = ui.column()
        if (trip == null) welcome(body) else tripHome(body, trip, guide, today)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(ui.color(R.color.bg))
            addView(ui.column().apply {
                addView(header, ui.lp())
                addView(body, ui.lp())
            })
        }
        setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val (statusBar, navBar) = ui.bars(insets)
            header.setPadding(ui.dp(20), ui.dp(10) + statusBar, ui.dp(12), ui.dp(24))
            body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(24) + navBar)
            insets
        }
        scroll.requestApplyInsets()
    }

    private fun welcome(body: LinearLayout) {
        val card = ui.card(body, "Il primo viaggio")
        card.addView(ui.text("Crea un viaggio: scegli la città, le date e dove dormite. La guida e la mappa si " +
            "scaricano col Wi-Fi e poi funzionano senza internet.", 15f), ui.lp())
        card.addView(ui.button("Nuovo viaggio") { startActivity(Intent(this, TripActivity::class.java)) }, ui.lp(top = 12))
        card.addView(ui.text("Qualcuno ha già preparato il viaggio? Fatti mostrare il suo QR (omino › Passa il viaggio) " +
            "oppure mandare il codice per messaggio.", 14f, ui.color(R.color.muted)), ui.lp(top = 14))
        card.addView(ui.button("Ricevi un viaggio") { Receive.start(this) { render() } }, ui.lp(top = 10, bottom = 6))
    }

    private fun tripHome(body: LinearLayout, trip: Trip, guide: Guide?, today: LocalDate) {
        val hasMap = store.hasMap(trip.guideId)
        if (guide == null || !hasMap) {
            val card = ui.card(body, "Prima di partire")
            val what = when {
                guide == null && trip.guideId.isEmpty() -> "Scegli la città del viaggio in «Il viaggio»."
                guide == null -> "Scarica la guida e la mappa, meglio col Wi-Fi: poi funzionano senza internet."
                else -> "Scarica la mappa, meglio col Wi-Fi: poi funziona senza internet."
            }
            card.addView(ui.text(what, 15f), ui.lp())
            if (trip.guideId.isNotEmpty()) {
                card.addView(ui.button("Scarica " + if (guide == null) "guida e mappa" else "la mappa") {
                    Downloads.start(this, trip.guideId, guide?.name ?: trip.name, withMap = true) { render() }
                }, ui.lp(top = 10, bottom = 6))
            }
        }

        // il giorno da mostrare: oggi durante il viaggio, il primo giorno prima di partire
        val phase = Phase.of(trip, today)
        val day = when (phase) {
            is Phase.During -> today
            is Phase.Before -> trip.start
            else -> null
        }
        if (day != null) {
            val title = if (day == today) "Oggi · ${Dates.long(day)}" else "Primo giorno · ${Dates.long(day)}"
            val card = ui.card(body, title)
            val items = trip.planOf(day)
            if (items.isEmpty()) {
                card.addView(ui.text("Niente in programma: aggiungi qualcosa dal Programma.", 14f, ui.color(R.color.muted)),
                    ui.lp(bottom = 6))
            }
            items.forEachIndexed { i, item ->
                if (i > 0) ui.divider(card)
                val place = item.placeId.takeIf { it.isNotEmpty() }?.let { store.place(trip, it) }
                val mark = ui.dot(place?.let { Categories.of(it).color } ?: ui.color(R.color.muted), 10)
                val subtitle = listOfNotNull(
                    place?.zone?.takeIf { it.isNotEmpty() },
                    place?.let { if (it.closedOn(day) || it.shut) "chiuso oggi" else null },
                    item.text.takeIf { place != null && it.isNotEmpty() },
                ).joinToString(" · ")
                val row = ui.line(card, mark, place?.name ?: item.text, subtitle, item.time)
                if (place != null) {
                    ui.touchable(row, 12)
                    row.setOnClickListener { PlaceActivity.open(this, place.id) }
                }
            }
        }

        val places = store.places(trip)
        val tint = { res: Int -> ui.color(res) }
        ui.tiles(body,
            ui.tile("Mappa", if (hasMap) "Funziona senza internet" else "Da scaricare", R.drawable.ic_map, tint(R.color.tile_map)) {
                startActivity(Intent(this, MapActivity::class.java))
            },
            ui.tile("Luoghi", if (places.isEmpty()) "Scarica la guida" else "${places.size} luoghi · ${trip.stars.size} con stelle",
                R.drawable.ic_place, tint(R.color.tile_places)) {
                startActivity(Intent(this, PlacesActivity::class.java))
            })
        ui.tiles(body,
            ui.tile("Programma", if (trip.days.isEmpty()) "Metti le date" else "${trip.days.size} giorni · ${trip.plan.size} tappe",
                R.drawable.ic_calendar, tint(R.color.tile_plan)) {
                startActivity(Intent(this, PlanActivity::class.java))
            },
            ui.tile("Torna a casa", trip.stay.address.ifEmpty { "Metti l'indirizzo" }, R.drawable.ic_home, tint(R.color.tile_home)) {
                startActivity(Intent(this, HomeActivity::class.java))
            })
        ui.tiles(body,
            ui.tile("Utili", "Frasi, emergenze, meteo, consigli", R.drawable.ic_translate, tint(R.color.tile_useful)) {
                startActivity(Intent(this, UsefulActivity::class.java))
            },
            ui.tile("Il viaggio", "Date, alloggio, voli", R.drawable.ic_flight, tint(R.color.tile_trip)) {
                startActivity(Intent(this, TripActivity::class.java).putExtra(TripActivity.EXTRA_ID, trip.id))
            })

        weatherCard(body, trip, today)
    }

    // ---- meteo

    private fun weatherKey(trip: Trip) = "meteo_${trip.id}"

    private fun weatherCard(body: LinearLayout, trip: Trip, today: LocalDate) {
        val json = store.prefs.getString(weatherKey(trip), null) ?: return
        val days = runCatching { Weather.parse(json) }.getOrNull() ?: return
        val tripDays = trip.days.toSet()
        val shown = days.filter { it.date >= today && (tripDays.isEmpty() || it.date in tripDays) }.take(7)
        if (shown.isEmpty()) return
        val card = ui.card(body, "Meteo" + (store.guide(trip.guideId)?.let { " a ${it.name}" } ?: ""))
        shown.forEachIndexed { i, d ->
            if (i > 0) ui.divider(card)
            val rain = if (d.rain >= 0) "pioggia ${d.rain}%" else ""
            ui.line(card, ui.text(Weather.emoji(d.code), 18f).apply { gravity = Gravity.CENTER },
                Dates.title(d.date), listOf(Weather.describe(d.code), rain).filter { it.isNotEmpty() }.joinToString(" · "),
                "${Math.round(d.max)}°", "min ${Math.round(d.min)}°")
        }
        val saved = store.prefs.getLong(weatherKey(trip) + "_quando", 0)
        if (saved > 0) {
            val hours = (System.currentTimeMillis() - saved) / 3_600_000
            if (hours >= 6) card.addView(ui.text("Previsioni di ${if (hours < 48) "$hours ore" else "${hours / 24} giorni"} fa: " +
                "si aggiornano quando c'è internet.", 12.5f, ui.color(R.color.muted)), ui.lp(top = 4, bottom = 4))
        }
    }

    /** Le previsioni si chiedono quando mancano meno di 16 giorni (prima non ci sono), al massimo ogni 2 ore. */
    private fun refreshWeather() {
        val trip = store.current() ?: return
        val start = trip.start ?: return
        val today = LocalDate.now()
        if (start.minusDays(15) > today || (trip.end ?: start) < today) return
        val last = store.prefs.getLong(weatherKey(trip) + "_quando", 0)
        val now = System.currentTimeMillis()
        if (now - last < 2 * 3_600_000 || now - weatherAsked < 60_000) return
        weatherAsked = now
        val lat = trip.stay.lat ?: store.guide(trip.guideId)?.lat ?: return
        val lon = trip.stay.lon ?: store.guide(trip.guideId)?.lon ?: return
        Thread {
            val json = runCatching { Net.get(Weather.url(lat, lon)) }.getOrNull() ?: return@Thread
            if (runCatching { Weather.parse(json) }.isFailure) return@Thread
            store.prefs.edit().putString(weatherKey(trip), json).putLong(weatherKey(trip) + "_quando", now).apply()
            runOnUiThread { if (!isFinishing) render() }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        Receive.result(this, requestCode, resultCode, data) { render() }
    }

}

/** Ricevere un viaggio dal codice (QR o messaggio): chiede conferma, lo salva e propone di scaricare la guida. */
object Receive {
    /** Come riceverlo: la fotocamera sul QR dell'altro telefono, o il codice copiato da un messaggio. */
    fun start(activity: Activity, done: () -> Unit = {}) {
        AlertDialog.Builder(activity)
            .setTitle("Ricevi un viaggio")
            .setItems(arrayOf("Inquadra il QR dell'altro telefono", "Incolla il codice ricevuto per messaggio")) { _, which ->
                if (which == 0) {
                    QrActivity.scan(activity)
                } else {
                    val clip = (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString() ?: ""
                    if (!text.contains(Share.PREFIX)) {
                        Toast.makeText(activity, "Copia prima tutto il messaggio col codice (tocco lungo › Copia), poi riprova.",
                            Toast.LENGTH_LONG).show()
                    } else {
                        code(activity, text, done)
                    }
                }
            }
            .show()
    }

    /** Il QR letto dalla fotocamera (da onActivityResult). */
    fun result(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?, done: () -> Unit) {
        if (requestCode != QrActivity.REQUEST_SCAN || resultCode != Activity.RESULT_OK) return
        val code = data?.getStringExtra(QrActivity.EXTRA_CODE) ?: return
        code(activity, code, done)
    }

    fun code(activity: Activity, text: String, done: () -> Unit) {
        val trip = Share.decode(text)
        if (trip == null) {
            AlertDialog.Builder(activity)
                .setTitle("Codice non valido")
                .setMessage("Il codice è incompleto o rovinato. Fattelo rimandare (o inquadra di nuovo il QR).")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val store = Store.get(activity)
        val existing = store.trip(trip.id)
        if (Share.isInvite(text)) return invite(activity, trip, existing, done)
        // un programma da unire: va nel viaggio aperto, se è la stessa città e i giorni coincidono
        val target = store.current()?.takeIf { t ->
            Share.isAddition(text) && t.guideId == trip.guideId && (t.days.isEmpty() || t.days.any { it in trip.days })
        }
        if (target != null) return integrate(activity, trip, target, done)
        val what = "${trip.name.ifEmpty { "Viaggio" }} · ${Dates.range(trip.start, trip.end)}"
        AlertDialog.Builder(activity)
            .setTitle(if (existing != null) "Aggiornare il viaggio?" else "Nuovo viaggio")
            .setMessage(what + if (existing != null) "\n\nPrende il posto di quello che hai (programma compreso); " +
                "i luoghi visti restano." else "")
            .setPositiveButton(if (existing != null) "Aggiorna" else "Aggiungi") { _, _ ->
                Sync.forget(activity, trip.id)
                val saved = store.save(Share.merge(trip, existing))
                store.choose(saved)
                done()
                val guide = store.guide(saved.guideId)
                if (saved.guideId.isNotEmpty() && (guide == null || !store.hasMap(saved.guideId))) {
                    AlertDialog.Builder(activity)
                        .setTitle("Guida e mappa")
                        .setMessage("Per usarlo senza internet serve scaricare la guida e la mappa (meglio col Wi-Fi). Le scarico adesso?")
                        .setPositiveButton("Scarica") { _, _ ->
                            Downloads.start(activity, saved.guideId, saved.name, withMap = true) { done() }
                        }
                        .setNegativeButton("Più tardi", null)
                        .show()
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    /** Un programma da unire al viaggio [target]: si aggiunge, non sostituisce niente. */
    private fun integrate(activity: Activity, addition: Trip, target: Trip, done: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle("Unire il programma?")
            .setMessage("${addition.plan.size} tappe da unire a «${target.name.ifEmpty { "Viaggio" }}» · " +
                "${Dates.range(target.start, target.end)}.\n\nQuello che hai già resta: i luoghi già in programma quel " +
                "giorno non si ripetono.")
            .setPositiveButton("Unisci") { _, _ ->
                val store = Store.get(activity)
                store.save(Share.integrate(addition, store.trip(target.id) ?: target))
                done()
                activity.startActivity(Intent(activity, PlanActivity::class.java))
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    /** Un invito: il viaggio si prende dalla cassetta (serve internet); se c'è già, si collega e basta. */
    private fun invite(activity: Activity, trip: Trip, existing: Trip?, done: () -> Unit) {
        val store = Store.get(activity)
        val what = "${trip.name.ifEmpty { "Viaggio" }} · ${Dates.range(trip.start, trip.end)}"
        AlertDialog.Builder(activity)
            .setTitle(if (existing != null) "Collegare il viaggio?" else "Nuovo viaggio")
            .setMessage(what + "\n\nIl resto (voli, programma, stelle…) lo prendo dalla cassetta sul NAS: serve internet. " +
                "Da lì in poi i telefoni si passano le modifiche da soli.")
            .setPositiveButton(if (existing != null) "Collega" else "Aggiungi") { _, _ ->
                Sync.forget(activity, trip.id)
                if (existing == null) Sync.waitFor(activity, trip.id)
                val saved = store.save(existing?.copy(sync = trip.sync) ?: trip)
                store.choose(saved)
                done()
                @Suppress("DEPRECATION")
                val wait = android.app.ProgressDialog(activity).apply {
                    setMessage("Prendo il viaggio dalla cassetta…")
                    setCancelable(true)
                    show()
                }
                Sync.soon(activity, trip.id, delay = 0) {
                    runCatching { wait.dismiss() }
                    if (activity.isFinishing || activity.isDestroyed) return@soon
                    val st = Sync.status(activity, trip.id)
                    if (st.error.isNotEmpty()) {
                        AlertDialog.Builder(activity)
                            .setTitle("Non sono arrivato alla cassetta")
                            .setMessage("${st.error}. Riprovo da solo appena c'è internet (basta riaprire Viaggi). Se non " +
                                "hai rete, fatti mandare il viaggio per messaggio.")
                            .setPositiveButton("OK", null)
                            .show()
                    } else {
                        done()
                        val fresh = store.trip(trip.id)
                        if (fresh != null && fresh.guideId.isNotEmpty() && (store.guide(fresh.guideId) == null || !store.hasMap(fresh.guideId))) {
                            Downloads.start(activity, fresh.guideId, fresh.name, withMap = true) { done() }
                        }
                    }
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }
}
