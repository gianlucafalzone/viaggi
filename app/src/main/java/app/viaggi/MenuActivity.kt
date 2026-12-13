package app.viaggi

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import java.time.LocalDate

/**
 * Il menu dell'omino, come negli Effemeridi: il viaggio (passarlo, riceverlo, cambiarlo), guide e mappe, e l'app
 * (versione, aggiornamento con la barra, link per installarla su un altro telefono, informazioni).
 */
class MenuActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var store: Store
    private lateinit var page: Ui.Page
    private var checking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store.get(this)
        page = ui.page("Menu", "Viaggi ${Updater.installed(this)}")
    }

    override fun onResume() {
        super.onResume()
        render()
        check()
    }

    private fun check() {
        checking = true
        Updater.check(this) {
            checking = false
            if (!isFinishing && !isDestroyed) render()
        }
    }

    private fun render() {
        val body = page.body
        body.removeAllViews()
        val installed = Updater.installed(this)
        val offer = Updater.last
        val trip = store.current()

        offer?.let { o ->
            val card = ui.card(body, "Aggiorna l'app")
            card.addView(ui.text("È uscita la versione ${o.version} (sul telefono hai la $installed). Tocca Aggiorna: la " +
                "scarico io da GitHub e Android ti chiede solo «Installa».", 14f, ui.color(R.color.muted)))
            card.addView(ui.button("Aggiorna alla ${o.version}") { Updater.start(this, o) }, ui.lp(top = 12, bottom = 6))
        }

        val travel = ui.card(body, "Il viaggio")
        var first = true
        fun divider(): Boolean = (!first).also { first = false }
        if (trip != null) {
            ui.menuRow(travel, "Passa il viaggio a un altro telefono", "Col QR o per messaggio: date, alloggio, voli, programma",
                R.drawable.ic_share, divider = divider()) { QrActivity.show(this, trip) }
        }
        ui.menuRow(travel, "Ricevi un viaggio", "Inquadra il QR dell'altro telefono o incolla il codice",
            R.drawable.ic_download, divider = divider()) { Receive.start(this) { render() } }
        if (trip != null) {
            val st = Sync.status(this, trip.id)
            val (subtitle, warn) = when {
                trip.sync.isEmpty() -> "Spento: col NAS i telefoni si passano le modifiche da soli" to false
                st.error.isNotEmpty() -> "${st.error}" + (if (st.ok > 0) " · l'ultimo scambio ${when_(st.ok)}" else "") to true
                st.ok > 0 -> "Acceso · l'ultimo scambio ${when_(st.ok)}" to false
                else -> "Acceso · ancora nessuno scambio" to false
            }
            ui.menuRow(travel, "Scambio automatico", subtitle, R.drawable.ic_refresh, divider = divider(),
                subtitleColor = ui.color(if (warn) R.color.warn else R.color.muted)) { askSync(trip) }
        }
        val trips = store.trips()
        if (trips.size > 1) {
            ui.menuRow(travel, "Cambia viaggio", "${trips.size} viaggi su questo telefono", R.drawable.ic_flight,
                divider = divider()) { chooseTrip(trips) }
        }
        ui.menuRow(travel, "Nuovo viaggio", "Un'altra città, altre date", R.drawable.ic_add, divider = divider()) {
            startActivity(Intent(this, TripActivity::class.java))
        }

        val guides = ui.card(body, "Guide e mappe")
        val downloaded = store.downloadedGuides()
        ui.menuRow(guides, "Guide e mappe", if (downloaded.isEmpty()) "Nessuna guida sul telefono"
            else downloaded.joinToString(", ") { it.name } + " sul telefono", R.drawable.ic_map) {
            startActivity(Intent(this, GuidesActivity::class.java))
        }

        val app = ui.card(body, "L'app")
        ui.menuRow(app, "Versione $installed", when {
            checking && offer == null -> "Controllo se ce n'è una nuova…"
            offer != null -> "C'è la ${offer.version}: tocca per aggiornare"
            else -> "È la più recente"
        }, R.drawable.ic_refresh, subtitleColor = ui.color(if (offer != null) R.color.badge else R.color.muted)) {
            if (offer != null) {
                Updater.start(this, offer)
            } else {
                check()
                render()
            }
        }
        val ideas = IdeasActivity.pending(store)
        ui.menuRow(app, "Idee e richieste", if (ideas == 0) "Scrivi cosa cambiare o aggiungere, poi mandalo su WhatsApp"
            else "$ideas da mandare", R.drawable.ic_edit, divider = true) {
            startActivity(Intent(this, IdeasActivity::class.java))
        }
        ui.menuRow(app, "Installa su un altro telefono", "Manda il link per scaricare l'app", R.drawable.ic_share,
            divider = true) { share() }
        ui.menuRow(app, "Informazioni", "Da dove arrivano mappe e dati, dove resta il viaggio", R.drawable.ic_info,
            divider = true) { about() }
    }

    private fun when_(millis: Long): String {
        val t = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
        val time = "%d:%02d".format(t.hour, t.minute)
        return when (t.toLocalDate()) {
            LocalDate.now() -> "oggi alle $time"
            LocalDate.now().minusDays(1) -> "ieri alle $time"
            else -> "${Dates.short(t.toLocalDate())} alle $time"
        }
    }

    /** L'indirizzo della cassetta sul NAS: lo mette uno, gli altri lo ricevono col QR. */
    private fun askSync(trip: Trip) {
        val box = ui.column().apply { setPadding(ui.dp(22), ui.dp(4), ui.dp(22), 0) }
        box.addView(ui.text("Con la cassetta sul NAS i telefoni si passano da soli stelle, programma e note quando " +
            "c'è internet. Il viaggio viaggia cifrato: il NAS non lo sa leggere.\n\nMetti l'indirizzo su un telefono, poi " +
            "passa il viaggio col QR una volta agli altri: da lì in poi fa da solo.", 14f, ui.color(R.color.muted)))
        val field = ui.field(box, "Indirizzo della cassetta", trip.sync, hint = "https://….ts.net:10000")
        field.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        val dialog = AlertDialog.Builder(this)
            .setTitle("Scambio automatico")
            .setView(box)
            .setPositiveButton("Salva e prova", null)
            .setNegativeButton("Annulla", null)
        if (trip.sync.isNotEmpty()) dialog.setNeutralButton("Spegni") { _, _ ->
            store.save((store.trip(trip.id) ?: trip).copy(sync = ""))
            render()
        }
        val shown = dialog.show()
        shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val url = field.text.toString().trim().trimEnd('/')
            if (!url.startsWith("https://") || url.length < 12) {
                field.error = "Deve iniziare con https://"
                return@setOnClickListener
            }
            shown.dismiss()
            val fresh = store.trip(trip.id) ?: trip
            if (fresh.sync != url) store.save(fresh.copy(sync = url))
            Toast.makeText(this, "Provo la cassetta…", Toast.LENGTH_SHORT).show()
            Sync.soon(this, trip.id, delay = 0) {
                if (isFinishing || isDestroyed) return@soon
                val st = Sync.status(this, trip.id)
                Toast.makeText(this, if (st.error.isEmpty()) "Fatto: la cassetta risponde." else st.error, Toast.LENGTH_LONG).show()
                render()
            }
        }
    }

    private fun chooseTrip(trips: List<Trip>) {
        val sorted = trips.sortedByDescending { it.start ?: LocalDate.MIN }
        AlertDialog.Builder(this)
            .setTitle("I viaggi")
            .setItems(sorted.map { "${it.name.ifEmpty { "Viaggio" }} · ${Dates.range(it.start, it.end)}" }.toTypedArray()) { _, i ->
                store.choose(sorted[i])
                finish()
            }
            .show()
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Viaggi")
            putExtra(Intent.EXTRA_TEXT, "Viaggi, la guida che funziona senza internet: scarica viaggi.apk da ${Updater.PAGE}")
        }
        runCatching { startActivity(Intent.createChooser(send, "Manda il link")) }
    }

    private fun about() {
        AlertDialog.Builder(this)
            .setTitle("Viaggi ${Updater.installed(this)}")
            .setMessage("Guide di viaggio che funzionano senza internet.\n\n" +
                "Mappe: © OpenStreetMap (ODbL), ritagliate da Protomaps; disegnate con MapLibre.\n" +
                "Meteo: Open-Meteo.\n\n" +
                "Il viaggio (date, alloggio, voli, biglietti) resta sui telefoni: passa dall'uno all'altro col QR " +
                "o per messaggio e, se accendete lo scambio automatico, dalla vostra cassetta sul NAS, cifrato. Mai su GitHub.")
            .setPositiveButton("OK", null)
            .setNeutralButton("Pagina dell'app") { _, _ -> Updater.browser(this) }
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        Receive.result(this, requestCode, resultCode, data) { render() }
    }
}
