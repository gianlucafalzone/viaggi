package app.viaggi

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Il viaggio chiuso a chiave per la cassetta: il nome con cui sta sul NAS e la chiave per cifrarlo vengono dal codice
 * del viaggio, che sta solo nel QR. Il NAS vede solo testo illeggibile.
 */
object Lockbox {
    private fun sha(text: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

    /** Il nome del viaggio sulla cassetta (64 cifre esadecimali). */
    fun name(tripId: String): String = sha("viaggi/cassetta/nome/$tripId").joinToString("") { "%02x".format(it) }

    private fun key(tripId: String) = SecretKeySpec(sha("viaggi/cassetta/chiave/$tripId"), "AES")

    fun seal(trip: Trip): String {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(trip.id), GCMParameterSpec(128, nonce))
        cipher.updateAAD(trip.id.toByteArray(Charsets.UTF_8))
        val sealed = cipher.doFinal(Share.encode(trip).toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(nonce + sealed)
    }

    /** Il viaggio dalla cassetta; null se non si apre (chiave diversa o dati rovinati). */
    fun open(tripId: String, data: String): Trip? = runCatching {
        val bytes = Base64.getDecoder().decode(data)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(tripId), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(tripId.toByteArray(Charsets.UTF_8))
        Share.decode(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))?.takeIf { it.id == tripId }
    }.getOrNull()
}

/**
 * Unire il viaggio di questo telefono con quello arrivato dalla cassetta, sapendo com'era all'ultimo scambio ([base]):
 * vince chi ha cambiato qualcosa; se l'hanno cambiato tutti e due, questo telefono (che poi lo rimanda). Le tappe del
 * programma, i luoghi aggiunti e le stelle si uniscono uno per uno, così due modifiche diverse restano tutte e due.
 * Senza [base] (il primo scambio) vale la cassetta, più le cose che ci sono solo qui.
 */
object Merge {
    fun trips(base: Trip?, local: Trip, remote: Trip): Trip {
        if (base == null) return remote.copy(
            plan = list(null, local.plan, remote.plan, { it.id }),
            custom = list(null, local.custom, remote.custom, { it.id }),
            stars = keyed(null, local.stars, remote.stars),
            sync = remote.sync.ifEmpty { local.sync },
            visited = local.visited,
            updated = maxOf(local.updated, remote.updated),
        )
        fun <T> pick(b: T, l: T, r: T): T = if (l == b) r else l
        return local.copy(
            name = pick(base.name, local.name, remote.name),
            guideId = pick(base.guideId, local.guideId, remote.guideId),
            start = pick(base.start, local.start, remote.start),
            end = pick(base.end, local.end, remote.end),
            stay = pick(base.stay, local.stay, remote.stay),
            travel = pick(base.travel, local.travel, remote.travel),
            notes = pick(base.notes, local.notes, remote.notes),
            sync = pick(base.sync, local.sync, remote.sync),
            plan = list(base.plan, local.plan, remote.plan, { it.id }),
            custom = list(base.custom, local.custom, remote.custom, { it.id }),
            stars = keyed(base.stars, local.stars, remote.stars),
            updated = maxOf(local.updated, remote.updated),
        )
    }

    /** Per chiave: chi l'ha cambiato vince (anche togliendolo); senza [b] vale [r], più quello che c'è solo in [l]. */
    fun <V> keyed(b: Map<String, V>?, l: Map<String, V>, r: Map<String, V>): Map<String, V> {
        val out = LinkedHashMap<String, V>()
        for (k in (l.keys + r.keys)) {
            val v = if (b == null) r[k] ?: l[k] else if (l[k] == b[k]) r[k] else l[k]
            if (v != null) out[k] = v
        }
        return out
    }

    /** Come [keyed], tenendo l'ordine di chi l'ha cambiato (conta per le tappe senza ora). */
    fun <T> list(b: List<T>?, l: List<T>, r: List<T>, id: (T) -> String): List<T> {
        val merged = keyed(b?.associateBy(id), l.associateBy(id), r.associateBy(id))
        val order = if (b != null && l.map(id) == b.map(id)) r.map(id) + l.map(id) else l.map(id) + r.map(id)
        return order.distinct().mapNotNull { merged[it] }
    }

    /** Le stesse cose da passare (senza i luoghi visti e l'ora del salvataggio). */
    fun same(a: Trip, b: Trip): Boolean = a.copy(visited = emptySet(), updated = 0) == b.copy(visited = emptySet(), updated = 0)
}

/** Lo scambio con la cassetta, fuori dal thread principale: dopo ogni modifica e quando si apre l'app. */
object Sync {
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val pending = HashMap<String, ScheduledFuture<*>>()

    /** Chi mostra il viaggio e va ridisegnato se dalla cassetta arriva qualcosa di nuovo. */
    @Volatile var listener: (() -> Unit)? = null

    /** Lo stato da mostrare: quando è andato bene l'ultima volta, o il problema. */
    data class Status(val ok: Long, val error: String)

    fun status(context: Context, tripId: String): Status {
        val p = Store.get(context).prefs
        return Status(p.getLong("cassetta_ok_$tripId", 0), p.getString("cassetta_errore_$tripId", "") ?: "")
    }

    /** Fra [delay] millisecondi (le modifiche ravvicinate partono insieme). */
    fun soon(context: Context, tripId: String, delay: Long = 2500, done: ((Boolean) -> Unit)? = null) {
        val app = context.applicationContext
        synchronized(pending) {
            pending.remove(tripId)?.cancel(false)
            pending[tripId] = worker.schedule({
                synchronized(pending) { pending.remove(tripId) }
                val changed = runCatching { run(app, tripId) }.getOrElse { e ->
                    Store.get(app).prefs.edit().putString("cassetta_errore_$tripId", problem(e)).apply()
                    false
                }
                main.post {
                    if (changed) listener?.invoke()
                    done?.invoke(changed)
                }
            }, delay, TimeUnit.MILLISECONDS)
        }
    }

    /** Dopo aver ricevuto il viaggio col QR: il prossimo scambio riparte da quello che c'è sulla cassetta. */
    fun forget(context: Context, tripId: String) {
        baseFile(context, tripId).delete()
    }

    /**
     * Il viaggio è arrivato con un invito ed è ancora vuoto: finché non lo si prende dalla cassetta non si manda
     * niente (un viaggio vuoto cancellerebbe quello degli altri).
     */
    fun waitFor(context: Context, tripId: String) {
        Store.get(context).prefs.edit().putBoolean("cassetta_attesa_$tripId", true).apply()
    }

    private fun problem(e: Throwable): String = when (e) {
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
            "Cassetta non raggiungibile"
        else -> e.message ?: "Errore"
    }

    private fun baseFile(context: Context, tripId: String) = File(context.filesDir, "cassetta/$tripId.json")

    /** Uno scambio: prende, unisce, rimanda se serve. True se il viaggio sul telefono è cambiato. */
    private fun run(context: Context, tripId: String): Boolean {
        val store = Store.get(context)
        val url = store.trip(tripId)?.sync?.trim()?.trimEnd('/')?.takeIf { it.startsWith("https://") } ?: return false
        val address = "$url/api/viaggio/${Lockbox.name(tripId)}"
        val file = baseFile(context, tripId)
        val saved = runCatching { JSONObject(file.readText()) }.getOrNull()
        val base = saved?.optString("viaggio")?.let { Share.decode(it) }
        repeat(4) {
            val local = store.trip(tripId) ?: return false
            val (rev, remote) = fetch(address, tripId)
            val waiting = store.prefs.getBoolean("cassetta_attesa_$tripId", false)
            if (remote == null && waiting) error("Sulla cassetta il viaggio non c'è ancora: deve aprire Viaggi chi te l'ha passato")
            val merged = if (remote == null) local else Merge.trips(base, local, remote)
            val newRev = if (remote == null || !Merge.same(merged, remote)) {
                put(address, rev, merged) ?: return@repeat   // qualcuno è arrivato prima: si riprova
            } else rev
            val changed = !Merge.same(merged, local)
            if (changed && !store.replace(local, merged.copy(visited = local.visited))) return@repeat
            file.parentFile?.mkdirs()
            file.writeText(JSONObject().put("rev", newRev).put("viaggio", Share.encode(merged)).toString())
            store.prefs.edit().putLong("cassetta_ok_$tripId", System.currentTimeMillis())
                .remove("cassetta_errore_$tripId").remove("cassetta_attesa_$tripId").apply()
            return changed
        }
        error("Troppe modifiche insieme: riprovo dopo")
    }

    private fun connect(address: String, method: String): HttpURLConnection =
        (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Cache-Control", "no-cache")
        }

    private fun fetch(address: String, tripId: String): Pair<Int, Trip?> {
        val c = connect(address, "GET")
        try {
            return when (c.responseCode) {
                404 -> 0 to null
                200 -> {
                    val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    val trip = Lockbox.open(tripId, o.getString("dati")) ?: error("Sulla cassetta c'è un viaggio che non si apre")
                    o.getInt("rev") to trip
                }
                else -> error("La cassetta risponde ${c.responseCode}")
            }
        } finally {
            c.disconnect()
        }
    }

    /** La nuova revisione, o null se sulla cassetta c'è già una versione più nuova. */
    private fun put(address: String, rev: Int, trip: Trip): Int? {
        val c = connect(address, "PUT")
        try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(JSONObject().put("rev", rev).put("dati", Lockbox.seal(trip)).toString().toByteArray()) }
            return when (c.responseCode) {
                200 -> JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getInt("rev")
                409 -> null
                else -> error("La cassetta risponde ${c.responseCode}")
            }
        } finally {
            c.disconnect()
        }
    }
}
