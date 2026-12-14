package app.viaggi

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.LinearLayout

/**
 * Guide e mappe: quelle su GitHub e quelle già sul telefono. Si scaricano (o si aggiornano) col Wi-Fi; la mappa di
 * un viaggio finito si può cancellare per fare spazio.
 */
class GuidesActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var store: Store
    private lateinit var list: LinearLayout
    private var online: List<GuideEntry>? = null
    private var asked = false
    private var loaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store.get(this)
        val page = ui.page("Guide e mappe", "Da scaricare col Wi-Fi, poi vanno senza internet")
        list = ui.column()
        page.body.addView(list, ui.lp())
    }

    override fun onResume() {
        super.onResume()
        fill()
        if (!asked) {
            asked = true
            Thread {
                val index = runCatching { Net.index() }.getOrNull()
                runOnUiThread {
                    online = index
                    loaded = true
                    if (!isFinishing) fill()
                }
            }.start()
        }
    }

    private fun fill() {
        list.removeAllViews()
        val local = store.downloadedGuides()
        val entries = (local.map { GuideEntry(it.id, it.name, it.country, it.version) } + (online ?: emptyList()))
            .distinctBy { it.id }.sortedBy { it.name }
        if (online == null) {
            list.addView(ui.text(if (!loaded) "Cerco le guide su internet…" else "Senza internet: vedi solo le guide già " +
                "sul telefono.", 13f, ui.color(R.color.muted)), ui.lp(bottom = 8).apply { leftMargin = ui.dp(4) })
        }
        entries.forEach { entry ->
            val guide = store.guide(entry.id)
            val fresh = online?.firstOrNull { it.id == entry.id }
            val card = ui.card(list, "${entry.name} · ${entry.country}")
            val newer = guide != null && fresh != null && fresh.version > guide.version
            val photos = guide?.places?.count { it.photo != null } ?: 0
            val missingPhotos = guide?.let { store.missingPhotos(it).size } ?: 0
            val guideState = when {
                guide == null -> "Guida: da scaricare"
                newer -> "Guida: c'è una versione nuova (orari, luoghi e foto aggiornati)"
                else -> "Guida: sul telefono · ${guide.places.size} luoghi" + when {
                    missingPhotos > 0 -> " · mancano $missingPhotos foto"
                    photos > 0 -> " · $photos foto"
                    else -> ""
                }
            }
            val mapFile = store.mapFile(entry.id)
            val mapState = if (store.hasMap(entry.id)) "Mappa: sul telefono · ${Net.mb(mapFile.length())} MB" else "Mappa: da scaricare"
            card.addView(ui.text(guideState, 15f), ui.lp())
            card.addView(ui.text(mapState, 15f), ui.lp(top = 4))
            val buttons = ui.row()
            val needGuide = guide == null || newer || missingPhotos > 0
            val needMap = !store.hasMap(entry.id)
            if (needGuide || needMap) {
                val label = when {
                    needMap -> "Scarica"
                    guide == null || newer -> "Aggiorna la guida"
                    else -> "Scarica le foto"
                }
                buttons.addView(ui.chip(label, ui.color(R.color.on_header),
                    ui.color(R.color.header_end)) {
                    Downloads.start(this, entry.id, entry.name, withMap = needMap) { fill() }
                })
            }
            if (!needMap) {
                buttons.addView(ui.chip("Riscarica la mappa", ui.color(R.color.accent_text), ui.color(R.color.selected)) {
                    AlertDialog.Builder(this)
                        .setMessage("Riscaricare la mappa di ${entry.name}? Serve solo se è stata aggiornata (strade, " +
                            "negozi nuovi). Meglio col Wi-Fi.")
                        .setPositiveButton("Riscarica") { _, _ -> Downloads.start(this, entry.id, entry.name, withMap = true) { fill() } }
                        .setNegativeButton("Annulla", null)
                        .show()
                }, LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { if (buttons.childCount > 0) leftMargin = ui.dp(8) })
                buttons.addView(ui.chip("Cancella la mappa", ui.color(R.color.error), ui.color(R.color.selected)) {
                    AlertDialog.Builder(this)
                        .setMessage("Cancellare la mappa di ${entry.name} (${Net.mb(mapFile.length())} MB)? La guida e i " +
                            "viaggi restano; la mappa si potrà riscaricare.")
                        .setPositiveButton("Cancella") { _, _ ->
                            store.deleteMap(entry.id)
                            fill()
                        }
                        .setNegativeButton("Annulla", null)
                        .show()
                }, LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { leftMargin = ui.dp(8) })
            }
            card.addView(android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(buttons)
            }, ui.lp(top = 12, bottom = 8))
        }
        if (entries.isEmpty() && online != null) {
            list.addView(ui.text("Nessuna guida trovata.", 15f), ui.lp())
        }
    }
}
