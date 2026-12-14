package app.viaggi

import android.content.Context
import android.net.ConnectivityManager
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.Locale

/** La rete: le guide e le mappe da GitHub, il meteo da Open-Meteo. Da chiamare fuori dal thread principale. */
object Net {
    const val REPO = "gianlucafalzone/viaggi"
    private const val RAW = "https://raw.githubusercontent.com/$REPO/main/guide"

    fun guideUrl(id: String) = "$RAW/$id/guida.json"
    fun photoUrl(guideId: String, placeId: String) = "$RAW/$guideId/foto/$placeId.jpg"
    fun mapUrl(id: String) = "https://github.com/$REPO/releases/download/mappa-$id/$id.pmtiles"

    fun get(url: String, accept: String? = null): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        accept?.let { connection.setRequestProperty("Accept", it) }
        // GitHub tiene i file in cache qualche minuto: si chiede la versione fresca
        connection.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (connection.responseCode != 200) error("risposta ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    fun index(): List<GuideEntry> = GuideEntry.parseIndex(get("$RAW/indice.json"))

    /** Quanto pesa un file da scaricare (-1 se non si sa, 0 se non c'è). */
    fun size(url: String): Long = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "HEAD"
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        try {
            when (connection.responseCode) {
                200 -> connection.contentLengthLong
                404 -> 0L
                else -> -1L
            }
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(-1L)

    /** Si sta usando una rete a consumo (i dati del telefono): meglio chiedere prima di scaricare tanti MB. */
    fun metered(context: Context): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    /**
     * Scarica [url] in [target] (prima in un file a parte: se si interrompe non resta un file a metà), dicendo a
     * [step] i byte arrivati e il totale (-1 se non si sa). Restituisce null se è andato bene, altrimenti il problema.
     */
    fun download(url: String, target: File, cancelled: () -> Boolean, step: (Long, Long) -> Unit): String? = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        try {
            when (val code = connection.responseCode) {
                200 -> {
                    target.parentFile?.mkdirs()
                    val part = File(target.parentFile, target.name + ".part")
                    val total = connection.contentLengthLong
                    var done = 0L
                    var last = 0L
                    connection.inputStream.use { input ->
                        part.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (!cancelled()) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                done += n
                                val now = System.currentTimeMillis()
                                if (now - last > 150) {
                                    last = now
                                    step(done, total)
                                }
                            }
                        }
                    }
                    step(done, total)
                    when {
                        cancelled() -> {
                            part.delete()
                            "annullato"
                        }
                        total > 0 && done < total -> {
                            part.delete()
                            "Lo scaricamento si è interrotto: controlla la rete e riprova."
                        }
                        else -> {
                            target.delete()
                            if (part.renameTo(target)) null else "Non riesco a salvare il file sul telefono."
                        }
                    }
                }
                404 -> "Il file non è ancora su GitHub."
                else -> "GitHub ha risposto con l'errore $code."
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: Exception) {
        "Non riesco a collegarmi: controlla la rete."
    }

    fun mb(bytes: Long): String = String.format(Locale.ITALIAN, "%.1f", bytes / 1_048_576.0)
}

/** Il meteo dei prossimi giorni da Open-Meteo (gratis, senza chiave), tenuto per quando non c'è rete. */
object Weather {
    data class Day(val date: LocalDate, val code: Int, val min: Double, val max: Double, val rain: Int)

    fun url(lat: Double, lon: Double) = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=16"

    fun parse(json: String): List<Day> {
        val daily = JSONObject(json).getJSONObject("daily")
        val time = daily.getJSONArray("time")
        val code = daily.getJSONArray("weather_code")
        val max = daily.getJSONArray("temperature_2m_max")
        val min = daily.getJSONArray("temperature_2m_min")
        val rain = daily.optJSONArray("precipitation_probability_max")
        return (0 until time.length()).mapNotNull { i ->
            if (code.isNull(i) || max.isNull(i) || min.isNull(i)) return@mapNotNull null
            Day(LocalDate.parse(time.getString(i)), code.getInt(i), min.getDouble(i), max.getDouble(i),
                if (rain == null || rain.isNull(i)) -1 else rain.getInt(i))
        }
    }

    /** Il tempo in parole, dai codici WMO. */
    fun describe(code: Int): String = when (code) {
        0 -> "Sereno"
        1 -> "Quasi sereno"
        2 -> "Poco nuvoloso"
        3 -> "Nuvoloso"
        45, 48 -> "Nebbia"
        51, 53, 55, 56, 57 -> "Pioviggine"
        61, 63, 80, 81 -> "Pioggia"
        65, 82 -> "Pioggia forte"
        66, 67 -> "Pioggia gelata"
        71, 73, 77, 85 -> "Neve"
        75, 86 -> "Neve forte"
        95, 96, 99 -> "Temporale"
        else -> "—"
    }

    fun emoji(code: Int): String = when (code) {
        0, 1 -> "☀️"
        2 -> "⛅"
        3 -> "☁️"
        45, 48 -> "🌫️"
        51, 53, 55, 56, 57, 61, 63, 80, 81, 65, 82, 66, 67 -> "🌧️"
        71, 73, 75, 77, 85, 86 -> "❄️"
        95, 96, 99 -> "⛈️"
        else -> "·"
    }
}
