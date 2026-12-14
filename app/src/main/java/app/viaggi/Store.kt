package app.viaggi

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import java.io.File
import java.time.LocalDate

/**
 * Quello che sta sul telefono: le guide scaricate (guide/<id>/guida.json) con le foto dei luoghi (guide/<id>/foto/),
 * le mappe (mappe/<id>.pmtiles) e i viaggi (viaggi.json). Tutto nella memoria privata dell'app.
 */
class Store private constructor(private val context: Context) {

    companion object {
        @Volatile private var instance: Store? = null
        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }

    private val dir: File = context.filesDir
    val prefs: SharedPreferences = context.getSharedPreferences("viaggi", Context.MODE_PRIVATE)
    private val guides = HashMap<String, Guide>()
    private var trips: MutableList<Trip>? = null

    // ---- guide e mappe

    fun guideFile(id: String) = File(dir, "guide/$id/guida.json")
    fun mapFile(id: String) = File(dir, "mappe/$id.pmtiles")
    fun hasMap(id: String) = mapFile(id).length() > 0

    @Synchronized
    fun guide(id: String): Guide? {
        if (id.isEmpty()) return null
        guides[id]?.let { return it }
        val file = guideFile(id)
        if (!file.exists()) return null
        return runCatching { Guide.parse(file.readText()) }.getOrNull()?.also { guides[id] = it }
    }

    /** Le guide già scaricate. */
    fun downloadedGuides(): List<Guide> =
        File(dir, "guide").listFiles()?.mapNotNull { guide(it.name) }?.sortedBy { it.name } ?: emptyList()

    @Synchronized
    fun saveGuide(json: String): Guide {
        val guide = Guide.parse(json)
        val file = guideFile(guide.id)
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "guida.tmp")
        temp.writeText(json)
        temp.renameTo(file)
        guides[guide.id] = guide
        return guide
    }

    /**
     * La foto di un luogo sul telefono (null se la guida non ne ha). Nel nome c'è anche il file di Commons: se una guida
     * nuova cambia la foto, quella vecchia non vale più e si riscarica.
     */
    fun photoFile(guideId: String, place: Place): File? = place.photo?.let {
        File(dir, "guide/$guideId/foto/${place.id}-${Integer.toHexString(it.file.hashCode())}.jpg")
    }

    /** I luoghi della guida con la foto non ancora sul telefono. */
    fun missingPhotos(guide: Guide): List<Place> = guide.places.filter { p -> photoFile(guide.id, p)?.let { it.length() == 0L } == true }

    /** Via le foto che la guida non usa più (luoghi tolti, foto cambiate, scaricamenti interrotti). */
    fun cleanPhotos(guide: Guide) {
        val keep = guide.places.mapNotNull { photoFile(guide.id, it)?.name }.toSet()
        File(dir, "guide/${guide.id}/foto").listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
    }

    fun deleteMap(id: String) {
        mapFile(id).delete()
    }

    // ---- viaggi

    private val tripsFile get() = File(dir, "viaggi.json")

    @Synchronized
    fun trips(): List<Trip> {
        trips?.let { return it.toList() }
        val list = runCatching {
            val a = JSONArray(tripsFile.readText())
            (0 until a.length()).map { Trip.parse(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        trips = list.toMutableList()
        return list
    }

    fun trip(id: String): Trip? = trips().firstOrNull { it.id == id }

    @Synchronized
    fun save(trip: Trip): Trip {
        val saved = trip.copy(updated = System.currentTimeMillis())
        val list = trips().toMutableList()
        val i = list.indexOfFirst { it.id == trip.id }
        if (i >= 0) list[i] = saved else list.add(saved)
        write(list)
        // con la cassetta, la modifica parte anche per gli altri telefoni
        if (saved.sync.isNotEmpty()) Sync.soon(context, saved.id)
        return saved
    }

    /** Il viaggio arrivato dalla cassetta al posto di [expected], se intanto non è cambiato (altrimenti false). */
    @Synchronized
    fun replace(expected: Trip, trip: Trip): Boolean {
        val list = trips().toMutableList()
        val i = list.indexOfFirst { it.id == trip.id }
        if (i < 0 || list[i] != expected) return false
        list[i] = trip
        write(list)
        return true
    }

    @Synchronized
    fun delete(trip: Trip) {
        write(trips().filter { it.id != trip.id })
        if (prefs.getString("attuale", null) == trip.id) prefs.edit().remove("attuale").apply()
    }

    private fun write(list: List<Trip>) {
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        val temp = File(dir, "viaggi.tmp")
        temp.writeText(a.toString())
        temp.renameTo(tripsFile)
        trips = list.toMutableList()
    }

    /**
     * Il viaggio da mostrare: quello scelto, altrimenti quello in corso, poi il prossimo, poi l'ultimo fatto.
     */
    fun current(today: LocalDate = LocalDate.now()): Trip? {
        val list = trips()
        prefs.getString("attuale", null)?.let { id -> list.firstOrNull { it.id == id }?.let { return it } }
        return list.firstOrNull { Phase.of(it, today) is Phase.During }
            ?: list.filter { Phase.of(it, today) is Phase.Before }.minByOrNull { it.start!! }
            ?: list.maxByOrNull { it.start ?: LocalDate.MIN }
    }

    fun choose(trip: Trip) {
        prefs.edit().putString("attuale", trip.id).apply()
    }

    /** Tutti i luoghi del viaggio: quelli della guida e quelli aggiunti. */
    fun places(trip: Trip): List<Place> = (guide(trip.guideId)?.places ?: emptyList()) + trip.custom

    fun place(trip: Trip, id: String): Place? = places(trip).firstOrNull { it.id == id }
}
