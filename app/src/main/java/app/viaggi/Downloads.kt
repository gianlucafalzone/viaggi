package app.viaggi

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.widget.ProgressBar

/** Scaricare guida (con le foto dei luoghi) e mappa di una città, con la finestra che mostra quanto manca. */
object Downloads {
    private val main = Handler(Looper.getMainLooper())

    /**
     * Scarica la guida [id] e, se [withMap], la sua mappa. Prima di una mappa sui dati del telefono chiede conferma.
     * [done] riceve true se tutto è andato bene.
     */
    fun start(activity: Activity, id: String, name: String, withMap: Boolean, done: (Boolean) -> Unit) {
        if (!withMap) {
            run(activity, id, name, false, done)
            return
        }
        // quanto pesa la mappa: per dirlo prima, e per chiedere se si è sui dati del telefono
        val wait = AlertDialog.Builder(activity).setMessage("Controllo la mappa di $name…").setCancelable(false).show()
        Thread {
            val size = Net.size(Net.mapUrl(id))
            main.post {
                runCatching { wait.dismiss() }
                if (activity.isFinishing) return@post
                when {
                    size == 0L -> AlertDialog.Builder(activity)
                        .setTitle("Mappa non ancora pronta")
                        .setMessage("La mappa di $name non è ancora su GitHub. Scarico intanto la guida: la mappa " +
                            "potrai scaricarla più tardi da Guide e mappe.")
                        .setPositiveButton("Va bene") { _, _ -> run(activity, id, name, false, done) }
                        .setNegativeButton("Annulla") { _, _ -> done(false) }
                        .show()
                    Net.metered(activity) -> AlertDialog.Builder(activity)
                        .setTitle("Stai usando i dati del telefono")
                        .setMessage("La mappa di $name pesa " + (if (size > 0) "${Net.mb(size)} MB" else "parecchi MB") +
                            ". Meglio scaricarla col Wi-Fi. Scarico lo stesso?")
                        .setPositiveButton("Scarica") { _, _ -> run(activity, id, name, true, done) }
                        .setNeutralButton("Solo la guida") { _, _ -> run(activity, id, name, false, done) }
                        .setNegativeButton("Annulla") { _, _ -> done(false) }
                        .show()
                    else -> run(activity, id, name, true, done)
                }
            }
        }.start()
    }

    private fun run(activity: Activity, id: String, name: String, withMap: Boolean, done: (Boolean) -> Unit) {
        val ui = Ui(activity)
        var cancelled = false
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1000
            progressTintList = ColorStateList.valueOf(ui.color(R.color.accent))
            indeterminateTintList = ColorStateList.valueOf(ui.color(R.color.accent))
        }
        val amount = ui.text("Scarico la guida…", 14f, ui.color(R.color.muted))
        val box = ui.column().apply {
            setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(4))
            addView(bar, ui.lp(top = 4))
            addView(amount, ui.lp(top = 8))
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(name)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Annulla") { _, _ -> cancelled = true }
            .show()
        val store = Store.get(activity)
        Thread {
            var error: String? = null
            try {
                store.saveGuide(Net.get(Net.guideUrl(id)))
            } catch (e: Exception) {
                error = "Non riesco a scaricare la guida: controlla la rete."
            }
            // le foto dei luoghi: se qualcuna non arriva pazienza, la scheda del luogo riprova da sola
            if (error == null && !cancelled) {
                Photos.download(store, id, { cancelled }) { got, total ->
                    main.post {
                        bar.isIndeterminate = false
                        bar.progress = got * 1000 / total
                        amount.text = "Foto dei luoghi: $got di $total"
                    }
                }
            }
            if (error == null && withMap && !cancelled) {
                main.post {
                    bar.isIndeterminate = true
                    amount.text = "Scarico la mappa…"
                }
                error = Net.download(Net.mapUrl(id), store.mapFile(id), { cancelled }) { got, total ->
                    main.post {
                        if (total > 0) {
                            bar.isIndeterminate = false
                            bar.progress = (got * 1000 / total).toInt()
                            amount.text = "Mappa: ${Net.mb(got)} di ${Net.mb(total)} MB · ${got * 100 / total}%"
                        } else {
                            amount.text = "Mappa: ${Net.mb(got)} MB"
                        }
                    }
                }
            }
            main.post {
                runCatching { dialog.dismiss() }
                if (activity.isFinishing || activity.isDestroyed) return@post
                if (cancelled) {
                    done(false)
                    return@post
                }
                if (error != null) {
                    AlertDialog.Builder(activity)
                        .setTitle("Non scaricato")
                        .setMessage(error)
                        .setPositiveButton("OK") { _, _ -> done(false) }
                        .show()
                } else {
                    done(true)
                }
            }
        }.start()
    }
}

/**
 * La guida nuova si prende da sola: quando c'è rete l'app guarda su GitHub (al massimo ogni mezz'ora) e, se la
 * versione è cresciuta, scarica frasi, luoghi e orari. È poca roba, va bene anche coi dati del telefono; le foto
 * nuove invece aspettano il Wi-Fi. La mappa resta a mano, in «Guide e mappe».
 */
object GuideUpdate {
    private const val EVERY = 30 * 60_000L
    private val main = Handler(Looper.getMainLooper())
    private var checked = 0L
    private var running = false

    /** Da chiamare dal thread principale; [updated] riceve la guida nuova, solo se ce n'era una. */
    fun check(activity: Activity, id: String, updated: (Guide) -> Unit) {
        val store = Store.get(activity)
        val old = store.guide(id) ?: return
        val now = System.currentTimeMillis()
        if (running || now - checked < EVERY) return
        running = true
        val metered = Net.metered(activity)
        Thread {
            var ok = false
            try {
                val online = Net.index().firstOrNull { it.id == id }
                if (online != null && online.version > old.version) {
                    val json = Net.get(Net.guideUrl(id))
                    // la cache di GitHub può dare ancora il file vecchio: si riprova la prossima volta
                    val fresh = Guide.parse(json)
                    if (fresh.id == id && fresh.version > old.version) {
                        store.saveGuide(json)
                        ok = true
                        main.post { if (!activity.isFinishing && !activity.isDestroyed) updated(fresh) }
                        if (!metered) Photos.download(store, id, { false }) { _, _ -> }
                    }
                } else {
                    ok = true
                }
            } catch (e: Exception) {
                // senza rete: si riprova la prossima volta che si apre la home
            }
            main.post {
                running = false
                if (ok) checked = now
            }
        }.start()
    }
}
