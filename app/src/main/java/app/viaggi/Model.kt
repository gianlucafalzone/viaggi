package app.viaggi

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Un luogo della guida (o aggiunto sul telefono, [mine]). I nomi dei campi JSON sono quelli di guide/<città>/guida.json. */
data class Place(
    val id: String,
    val name: String,
    val category: String,
    val lat: Double,
    val lon: Double,
    val zone: String = "",
    val description: String = "",
    val hours: String = "",
    /** I giorni della settimana in cui è chiuso (1 = lunedì … 7 = domenica). */
    val closed: List<Int> = emptyList(),
    val warning: String = "",
    val price: String = "",
    val book: Boolean = false,
    val minutes: Int = 0,
    val metro: String = "",
    val tip: String = "",
    val site: String = "",
    val source: String = "",
    val mine: Boolean = false,
    /** La foto di esempio (da Wikimedia Commons), scaricata con la guida. */
    val photo: Photo? = null,
    /** Quanto si spende, a colpo d'occhio: «€», «€€», «€€€» (colazione, pranzo e cena). */
    val budget: String = "",
) {
    /** Il pasto per cui è consigliato (tazzina o posate sulla mappa), null per gli altri luoghi. */
    val meal: Meal? get() = Meal.of(category)
    fun closedOn(day: LocalDate): Boolean = day.dayOfWeek.value in closed
    /** Chiuso tutti i giorni: lavori, restauro. */
    val shut: Boolean get() = closed.size >= 7

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("nome", name)
        put("categoria", category)
        put("lat", lat)
        put("lon", lon)
        if (zone.isNotEmpty()) put("zona", zone)
        if (description.isNotEmpty()) put("descrizione", description)
        if (hours.isNotEmpty()) put("orari", hours)
        if (closed.isNotEmpty()) put("chiuso", JSONArray(closed))
        if (warning.isNotEmpty()) put("avviso", warning)
        if (price.isNotEmpty()) put("prezzo", price)
        if (book) put("prenotare", true)
        if (minutes > 0) put("durata", minutes)
        if (metro.isNotEmpty()) put("metro", metro)
        if (tip.isNotEmpty()) put("consiglio", tip)
        if (site.isNotEmpty()) put("sito", site)
        if (source.isNotEmpty()) put("fonte", source)
        if (mine) put("mio", true)
        photo?.let { put("foto", it.toJson()) }
        if (budget.isNotEmpty()) put("spesa", budget)
    }

    companion object {
        fun parse(o: JSONObject): Place = Place(
            id = o.getString("id"),
            name = o.optString("nome"),
            // «tipo» è più preciso della categoria: le app vecchie non lo conoscono e restano a «cibo»
            category = o.optString("tipo").ifEmpty { o.optString("categoria", "monumento") },
            lat = o.getDouble("lat"),
            lon = o.getDouble("lon"),
            zone = o.optString("zona"),
            description = o.optString("descrizione"),
            hours = o.optString("orari"),
            closed = o.optJSONArray("chiuso")?.let { a -> (0 until a.length()).map { a.getInt(it) } } ?: emptyList(),
            warning = o.optString("avviso"),
            price = o.optString("prezzo"),
            book = o.optBoolean("prenotare"),
            minutes = o.optInt("durata"),
            metro = o.optString("metro"),
            tip = o.optString("consiglio"),
            site = o.optString("sito"),
            source = o.optString("fonte"),
            mine = o.optBoolean("mio"),
            photo = o.optJSONObject("foto")?.let { Photo.parse(it) },
            budget = o.optString("spesa"),
        )
    }
}

/**
 * La foto di un luogo: [file] è il suo nome su Wikimedia Commons, [author] e [license] vanno scritti sotto la foto
 * (le licenze libere lo chiedono). Nel repository sta in guide/<città>/foto/<luogo>.jpg (tools/foto/foto.py).
 */
data class Photo(val file: String, val author: String = "", val license: String = "", val caption: String = "") {
    /** La pagina della foto su Commons: autore, licenza, la foto grande. */
    val page: String get() = "https://commons.wikimedia.org/wiki/File:" +
        java.net.URLEncoder.encode(file.replace(' ', '_'), "UTF-8").replace("+", "%20")

    /** «Foto: autore · licenza · Wikimedia Commons». */
    val credit: String get() = "Foto: " + listOf(author, license, "Wikimedia Commons").filter { it.isNotEmpty() }.joinToString(" · ")

    fun toJson(): JSONObject = JSONObject().apply {
        put("file", file)
        if (author.isNotEmpty()) put("autore", author)
        if (license.isNotEmpty()) put("licenza", license)
        if (caption.isNotEmpty()) put("didascalia", caption)
    }

    companion object {
        fun parse(o: JSONObject): Photo? {
            val file = o.optString("file")
            if (file.isEmpty()) return null
            return Photo(file, o.optString("autore"), o.optString("licenza"), o.optString("didascalia"))
        }
    }
}

/** Una frase da dire; [group] è la situazione (al caffè, in metro…), vuota nelle guide vecchie. */
data class Phrase(val italian: String, val local: String, val say: String, val group: String = "")
data class Phone(val name: String, val number: String)
data class Info(val title: String, val text: String)

/** La guida di una città: pubblica (su GitHub), uguale per tutti. Il viaggio vero (date, alloggio) è in [Trip]. */
data class Guide(
    val id: String,
    val name: String,
    val country: String,
    val version: Int,
    val lat: Double,
    val lon: Double,
    val zoom: Double,
    /** ovest, sud, est, nord */
    val bbox: List<Double>,
    /** La lingua del posto per la voce che legge le frasi (es. «fr-FR»). */
    val language: String,
    val languageName: String,
    val places: List<Place>,
    val phrases: List<Phrase>,
    val phones: List<Phone>,
    val info: List<Info>,
    val checked: String,
    /** La frase da mostrare al tassista sopra l'indirizzo, nella lingua del posto. */
    val taxi: String = "",
) {
    companion object {
        fun parse(json: String): Guide {
            val o = JSONObject(json)
            fun <T> list(key: String, f: (JSONObject) -> T): List<T> =
                o.optJSONArray(key)?.let { a -> (0 until a.length()).map { f(a.getJSONObject(it)) } } ?: emptyList()
            val center = o.getJSONObject("centro")
            val box = o.optJSONArray("bbox")
            return Guide(
                id = o.getString("id"),
                name = o.getString("nome"),
                country = o.optString("paese"),
                version = o.optInt("versione", 1),
                lat = center.getDouble("lat"),
                lon = center.getDouble("lon"),
                zoom = o.optDouble("zoom", 13.0),
                bbox = box?.let { a -> (0 until a.length()).map { a.getDouble(it) } } ?: emptyList(),
                language = o.optString("lingua", "fr-FR"),
                languageName = o.optString("nome_lingua", "Francese"),
                places = list("luoghi") { Place.parse(it) },
                phrases = list("frasi") { Phrase(it.optString("it"), it.optString("locale"), it.optString("pronuncia"), it.optString("gruppo")) },
                phones = list("emergenze") { Phone(it.optString("nome"), it.optString("numero")) },
                info = list("info") { Info(it.optString("titolo"), it.optString("testo")) },
                checked = o.optString("verificata"),
                taxi = o.optString("taxi"),
            )
        }
    }
}

/** Una guida dell'elenco su GitHub (guide/indice.json). */
data class GuideEntry(val id: String, val name: String, val country: String, val version: Int) {
    companion object {
        fun parseIndex(json: String): List<GuideEntry> {
            val a = JSONObject(json).getJSONArray("guide")
            return (0 until a.length()).map {
                val o = a.getJSONObject(it)
                GuideEntry(o.getString("id"), o.getString("nome"), o.optString("paese"), o.optInt("versione", 1))
            }
        }
    }
}

data class Stay(val name: String = "", val address: String = "", val lat: Double? = null, val lon: Double? = null) {
    val located: Boolean get() = lat != null && lon != null
}

/** Una voce del programma: un luogo della guida ([placeId]) o una nota libera ([text]), con l'ora se c'è. */
data class PlanItem(val id: String, val day: LocalDate, val time: String = "", val placeId: String = "", val text: String = "")

/**
 * Un viaggio: date, alloggio, voli e trasporti, programma, luoghi aggiunti. Sta solo sui telefoni (passa da uno
 * all'altro col QR), mai su GitHub: dice dove si dorme e quando la casa è vuota.
 */
data class Trip(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val guideId: String = "",
    val start: LocalDate? = null,
    val end: LocalDate? = null,
    val stay: Stay = Stay(),
    val travel: String = "",
    val notes: String = "",
    val plan: List<PlanItem> = emptyList(),
    val custom: List<Place> = emptyList(),
    /** L'importanza dei luoghi, da 1 a 3 stelle: la decidete voi e passa col QR insieme al viaggio. */
    val stars: Map<String, Int> = emptyMap(),
    /** L'indirizzo della cassetta (il NAS) con cui i telefoni si passano il viaggio da soli; vuoto se non c'è. */
    val sync: String = "",
    /** Solo di questo telefono: non passano col QR. */
    val visited: Set<String> = emptySet(),
    val updated: Long = 0,
) {
    /** I giorni del viaggio, dal primo all'ultimo (vuoto senza date). */
    val days: List<LocalDate>
        get() {
            val from = start ?: return emptyList()
            val to = end ?: from
            if (to < from) return listOf(from)
            return generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.toList()
        }

    /** Le stelle di un luogo, da 0 a 3. */
    fun starsOf(placeId: String): Int = stars[placeId] ?: 0

    /** Con [n] stelle (0 le toglie). */
    fun withStars(placeId: String, n: Int): Trip =
        copy(stars = if (n <= 0) stars - placeId else stars + (placeId to n.coerceAtMost(3)))

    fun planOf(day: LocalDate): List<PlanItem> = plan.filter { it.day == day }.sortedWith(compareBy({ it.time.ifEmpty { "99" } }))

    fun toJson(personal: Boolean = true): JSONObject = JSONObject().apply {
        put("id", id)
        put("nome", name)
        put("guida", guideId)
        start?.let { put("dal", it.toString()) }
        end?.let { put("al", it.toString()) }
        put("alloggio", JSONObject().apply {
            put("nome", stay.name)
            put("indirizzo", stay.address)
            stay.lat?.let { put("lat", it) }
            stay.lon?.let { put("lon", it) }
        })
        if (travel.isNotEmpty()) put("trasporti", travel)
        if (notes.isNotEmpty()) put("note", notes)
        put("programma", JSONArray().apply {
            plan.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id)
                    put("giorno", p.day.toString())
                    if (p.time.isNotEmpty()) put("ora", p.time)
                    if (p.placeId.isNotEmpty()) put("luogo", p.placeId)
                    if (p.text.isNotEmpty()) put("testo", p.text)
                })
            }
        })
        put("miei", JSONArray().apply { custom.forEach { put(it.toJson()) } })
        if (sync.isNotEmpty()) put("cassetta", sync)
        if (stars.isNotEmpty()) put("stelle", JSONObject().apply { stars.forEach { (id, n) -> put(id, n) } })
        if (personal) put("visti", JSONArray(visited.toList()))
        put("aggiornato", updated)
    }

    companion object {
        private fun date(s: String?): LocalDate? = s?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

        fun parse(o: JSONObject): Trip {
            val stay = o.optJSONObject("alloggio")
            fun strings(key: String): Set<String> =
                o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
            val plan = o.optJSONArray("programma")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val p = a.getJSONObject(i)
                    val day = date(p.optString("giorno")) ?: return@mapNotNull null
                    PlanItem(p.optString("id").ifEmpty { UUID.randomUUID().toString() }, day, p.optString("ora"),
                        p.optString("luogo"), p.optString("testo"))
                }
            } ?: emptyList()
            val custom = o.optJSONArray("miei")?.let { a -> (0 until a.length()).map { Place.parse(a.getJSONObject(it)).copy(mine = true) } }
                ?: emptyList()
            // le stelle; i vecchi «preferiti» diventano una stella
            val stars = o.optJSONObject("stelle")?.let { s ->
                s.keys().asSequence().associateWith { s.optInt(it) }.filterValues { it in 1..3 }
            } ?: strings("preferiti").associateWith { 1 }
            return Trip(
                id = o.getString("id"),
                name = o.optString("nome"),
                guideId = o.optString("guida"),
                start = date(o.optString("dal")),
                end = date(o.optString("al")),
                stay = Stay(
                    stay?.optString("nome") ?: "",
                    stay?.optString("indirizzo") ?: "",
                    stay?.takeIf { it.has("lat") }?.getDouble("lat"),
                    stay?.takeIf { it.has("lon") }?.getDouble("lon"),
                ),
                travel = o.optString("trasporti"),
                notes = o.optString("note"),
                plan = plan,
                custom = custom,
                stars = stars,
                sync = o.optString("cassetta"),
                visited = strings("visti"),
                updated = o.optLong("aggiornato"),
            )
        }
    }
}

/** A che punto è il viaggio rispetto a oggi. */
sealed class Phase {
    object Undated : Phase()
    data class Before(val days: Long) : Phase()
    data class During(val day: Int, val of: Int) : Phase()
    object After : Phase()

    companion object {
        fun of(trip: Trip, today: LocalDate): Phase {
            val days = trip.days
            if (days.isEmpty()) return Undated
            return when {
                today < days.first() -> Before(java.time.temporal.ChronoUnit.DAYS.between(today, days.first()))
                today > days.last() -> After
                else -> During(days.indexOf(today) + 1, days.size)
            }
        }
    }
}

/**
 * Il viaggio dentro un QR (o un messaggio): JSON senza i luoghi visti, compresso e in base64. Un QR porta al
 * massimo circa 2900 caratteri: [fitsQr].
 */
object Share {
    const val PREFIX = "VIAGGI1:"
    const val QR_MAX = 2800

    fun encode(trip: Trip): String = pack(trip.toJson(personal = false))

    /**
     * L'invito, per chi ha la cassetta: solo nome, date, città e l'indirizzo della cassetta (dove l'altro telefono
     * prende tutto il resto). Pochi caratteri: un QR piccolo che si legge al volo.
     */
    fun invite(trip: Trip): String = pack(JSONObject().apply {
        put("id", trip.id)
        put("nome", trip.name)
        put("guida", trip.guideId)
        trip.start?.let { put("dal", it.toString()) }
        trip.end?.let { put("al", it.toString()) }
        put("cassetta", trip.sync)
        put("invito", true)
    })

    /** È un invito ([invite]) e non il viaggio intero. */
    fun isInvite(text: String): Boolean = json(text)?.optBoolean("invito") == true

    /** È un programma da unire al viaggio che c'è già ([integrate]), non un viaggio che lo sostituisce. */
    fun isAddition(text: String): Boolean = json(text)?.optBoolean("integra") == true

    /**
     * Unisce [addition] a [existing] senza togliere niente: le tappe nuove si aggiungono; un luogo già in programma
     * quel giorno resta uno solo (prende l'ora e la nota se gli mancano); alloggio, voli e date si riempiono solo se
     * vuoti. Riceverlo due volte non fa doppioni.
     */
    fun integrate(addition: Trip, existing: Trip): Trip {
        val plan = existing.plan.toMutableList()
        addition.plan.forEach { item ->
            if (plan.any { it.id == item.id }) return@forEach
            val same = plan.indexOfFirst {
                it.day == item.day && it.placeId == item.placeId && (item.placeId.isNotEmpty() || it.text.equals(item.text, ignoreCase = true))
            }
            if (same < 0) plan += item
            else plan[same] = plan[same].let { it.copy(time = it.time.ifEmpty { item.time }, text = it.text.ifEmpty { item.text }) }
        }
        val known = existing.custom.map { it.id }.toSet()
        return existing.copy(
            start = existing.start ?: addition.start,
            end = existing.end ?: addition.end,
            stay = if (existing.stay.address.isEmpty() && !existing.stay.located) addition.stay else existing.stay,
            travel = existing.travel.ifEmpty { addition.travel },
            notes = when {
                addition.notes.isEmpty() || existing.notes.contains(addition.notes) -> existing.notes
                existing.notes.isEmpty() -> addition.notes
                else -> existing.notes + "\n\n" + addition.notes
            },
            plan = plan,
            custom = existing.custom + addition.custom.filter { it.id !in known },
            stars = addition.stars + existing.stars,
        )
    }

    private fun pack(json: JSONObject): String {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(bytes)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    fun fitsQr(code: String): Boolean = code.length <= QR_MAX

    /** Il viaggio dal codice, anche in mezzo a un messaggio incollato; null se non c'è o è rovinato. */
    fun decode(text: String): Trip? = json(text)?.let { runCatching { Trip.parse(it) }.getOrNull() }

    private fun json(text: String): JSONObject? {
        val start = text.indexOf(PREFIX)
        if (start < 0) return null
        val body = text.substring(start + PREFIX.length).takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
        return runCatching {
            val bytes = Base64.getUrlDecoder().decode(body)
            val inflater = Inflater()
            inflater.setInput(bytes)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buffer, 0, n)
            }
            inflater.end()
            JSONObject(out.toString(Charsets.UTF_8.name()))
        }.getOrNull()
    }

    /**
     * Il viaggio ricevuto al posto di quello che c'era: tiene i luoghi visti di questo telefono, e le stelle se nel
     * codice non ce ne sono (un QR vecchio non le cancella).
     */
    fun merge(received: Trip, existing: Trip?): Trip =
        if (existing == null) received
        else received.copy(visited = existing.visited, stars = received.stars.ifEmpty { existing.stars })
}

/** Le stelle per l'importanza di un luogo. */
object Stars {
    val meaning = listOf("Nessuna stella", "Se c'è tempo", "Importante", "Da non perdere")

    /** «★★☆» per 2; vuoto per 0 se [empty] è falso. */
    fun text(n: Int, empty: Boolean = false): String =
        if (n <= 0 && !empty) "" else "★".repeat(n.coerceIn(0, 3)) + "☆".repeat(3 - n.coerceIn(0, 3))
}

object Geo {
    private const val R = 6_371_000.0

    fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * R * atan2(sqrt(a), sqrt(1 - a))
    }

    /** La direzione da seguire, in gradi da nord in senso orario. */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /** «350 m», «1,2 km», «14 km». */
    fun distance(meters: Double): String = when {
        meters < 950 -> "${((meters / 10).roundToInt() * 10).coerceAtLeast(10)} m"
        meters < 9950 -> String.format(Locale.ITALIAN, "%.1f km", meters / 1000)
        else -> "${(meters / 1000).roundToInt()} km"
    }

    /** I minuti a piedi: le strade non sono in linea retta (×1,3), a 4,5 km/h. */
    fun walkMinutes(meters: Double): Int = (meters * 1.3 / 75.0).roundToInt().coerceAtLeast(1)

    fun walk(meters: Double): String {
        val m = walkMinutes(meters)
        return if (m < 60) "$m min a piedi" else "${m / 60} h ${m % 60} min a piedi"
    }

    /** I punti cardinali in italiano: «nord-est». */
    fun compass(degrees: Double): String {
        val names = listOf("nord", "nord-est", "est", "sud-est", "sud", "sud-ovest", "ovest", "nord-ovest")
        return names[(((degrees % 360) + 360) % 360 / 45.0).roundToInt() % 8]
    }
}

/** I posti dove mangiare, col loro simbolo sulla mappa; [id] è anche la categoria ([Categories]). */
enum class Meal(val id: String, val emoji: String, val icon: Int, val legend: String) {
    BREAKFAST("colazione", "☕", R.drawable.ic_coffee, "€ circa 3–5 € a testa · €€ circa 7–10 €"),
    RESTAURANT("ristorante", "🍴", R.drawable.ic_restaurant, "A testa: € fino a 15 € · €€ 15–25 € · €€€ oltre 25 €");

    companion object {
        fun of(category: String): Meal? = entries.firstOrNull { it.id == category }
    }
}

/** Le categorie dei luoghi: nome, colore sulla mappa e nell'elenco. */
object Categories {
    data class Category(val id: String, val label: String, val one: String, val color: Int)

    val all = listOf(
        Category("monumento", "Monumenti", "Monumento", 0xFFD9480F.toInt()),
        Category("museo", "Musei", "Museo", 0xFF7048E8.toInt()),
        Category("chiesa", "Chiese", "Chiesa", 0xFF1C7ED6.toInt()),
        Category("panorama", "Panorami", "Panorama", 0xFF0C8599.toInt()),
        Category("quartiere", "Quartieri", "Quartiere", 0xFFD6336C.toInt()),
        Category("parco", "Parchi", "Parco", 0xFF2B8A3E.toInt()),
        Category("mercato", "Mercati", "Mercato", 0xFFE67700.toInt()),
        Category("ristorante", "Pranzo e cena", "Pranzo e cena", 0xFFC92A2A.toInt()),
        Category("cibo", "Dolci e merende", "Dolci e merende", 0xFFF06595.toInt()),
        Category("colazione", "Colazione", "Colazione", 0xFF7B4A1E.toInt()),
        Category("shopping", "Negozi", "Negozio", 0xFF9C36B5.toInt()),
        Category("esperienza", "Esperienze", "Esperienza", 0xFF087F5B.toInt()),
        Category("mio", "Aggiunti da me", "Aggiunto da te", 0xFF343A40.toInt()),
    )

    fun of(id: String): Category = all.firstOrNull { it.id == id } ?: all.first()
    fun of(place: Place): Category = if (place.mine) of("mio") else of(place.category)
}

/** Date e giorni in italiano. */
object Dates {
    private val it = Locale.ITALIAN

    fun weekday(day: LocalDate): String = day.dayOfWeek.getDisplayName(TextStyle.FULL, it)
    fun month(day: LocalDate): String = day.month.getDisplayName(TextStyle.FULL, it)

    /** «mercoledì 6 gennaio» */
    fun long(day: LocalDate): String = "${weekday(day)} ${day.dayOfMonth} ${month(day)}"

    /** «Mercoledì 6 gennaio» */
    fun title(day: LocalDate): String = long(day).replaceFirstChar { c -> c.titlecase(it) }

    /** «mer 6» */
    fun short(day: LocalDate): String = "${day.dayOfWeek.getDisplayName(TextStyle.SHORT, it).trimEnd('.')} ${day.dayOfMonth}"

    /** «6–9 gennaio 2027», «30 dicembre 2026 – 2 gennaio 2027» */
    fun range(from: LocalDate?, to: LocalDate?): String {
        if (from == null) return "Date da decidere"
        val end = to ?: from
        return when {
            end == from -> "${from.dayOfMonth} ${month(from)} ${from.year}"
            from.year == end.year && from.month == end.month -> "${from.dayOfMonth}–${end.dayOfMonth} ${month(end)} ${end.year}"
            from.year == end.year -> "${from.dayOfMonth} ${month(from)} – ${end.dayOfMonth} ${month(end)} ${end.year}"
            else -> "${from.dayOfMonth} ${month(from)} ${from.year} – ${end.dayOfMonth} ${month(end)} ${end.year}"
        }
    }

    /** I giorni del viaggio in cui il luogo è chiuso: «chiuso mer 6 e gio 7»; vuoto se è sempre aperto. */
    fun closedDuring(place: Place, days: List<LocalDate>): String {
        val shut = days.filter { place.closedOn(it) }
        if (shut.isEmpty() || place.shut) return ""
        if (shut.size == days.size) return "chiuso in tutti i giorni del viaggio"
        val names = shut.map { short(it) }
        return "chiuso " + if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " e " + names.last()
    }

    /** «circa 2 ore», «circa 45 minuti», «circa 1 ora e mezza» */
    fun duration(minutes: Int): String = when {
        minutes <= 0 -> ""
        minutes < 60 -> "circa $minutes minuti"
        minutes % 60 == 0 -> if (minutes == 60) "circa 1 ora" else "circa ${minutes / 60} ore"
        minutes % 60 == 30 -> if (minutes < 120) "circa 1 ora e mezza" else "circa ${minutes / 60} ore e mezza"
        else -> "circa ${minutes / 60} h ${minutes % 60} min"
    }
}
