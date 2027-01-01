package app.viaggi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class LogicTest {

    /** La cartella guide/ del repository (i test di Gradle girano dentro app/). */
    private val guides: File = listOf("../guide", "guide").map { File(it) }.firstOrNull { it.isDirectory } ?: File("../guide")

    private fun guideFile(id: String) = File(guides, "$id/guida.json")

    /** Ogni foto di una guida è nella sua cartella, con autore e licenza (le licenze libere chiedono di scriverli). */
    @Test
    fun photosAreThere() {
        for (entry in GuideEntry.parseIndex(File(guides, "indice.json").readText())) {
            val guide = Guide.parse(guideFile(entry.id).readText())
            for (place in guide.places) {
                val photo = place.photo ?: continue
                val file = File(guides, "${entry.id}/foto/${place.id}.jpg")
                assertTrue("manca ${file.path}: tools/foto/foto.py ${entry.id}", file.length() > 0)
                assertTrue("${place.id}: autore", photo.author.isNotEmpty())
                assertTrue("${place.id}: licenza", photo.license.isNotEmpty())
            }
        }
        val photo = Photo("Île Saint-Louis - Quai d'Orléans (Paris).jpg", "Milvus", "CC BY 2.5")
        assertEquals("https://commons.wikimedia.org/wiki/File:%C3%8Ele_Saint-Louis_-_Quai_d%27Orl%C3%A9ans_%28Paris%29.jpg", photo.page)
        assertEquals("Foto: Milvus · CC BY 2.5 · Wikimedia Commons", photo.credit)
        val place = Place.parse(org.json.JSONObject("""{"id":"x","nome":"X","lat":1,"lon":2,"foto":{"file":"A b.jpg","didascalia":"d"}}"""))
        assertEquals(Photo("A b.jpg", caption = "d"), place.photo)
        assertEquals(place, Place.parse(place.toJson()))
        // la colazione: «tipo» vince sulla categoria, e la spesa si conserva
        val cafe = Place.parse(org.json.JSONObject("""{"id":"c","nome":"C","categoria":"cibo","tipo":"colazione","spesa":"€€","lat":1,"lon":2}"""))
        assertEquals(Meal.BREAKFAST, cafe.meal)
        assertEquals(null, place.meal)
        // ogni pasto ha la sua categoria
        Meal.entries.forEach { assertEquals(it.id, Categories.of(it.id).id) }
        assertEquals("€€", cafe.budget)
        assertEquals(cafe, Place.parse(cafe.toJson()))
    }

    /** Tutte le guide del repository si leggono, e i loro luoghi sono dentro la mappa. */
    @Test
    fun guidesAreValid() {
        val index = GuideEntry.parseIndex(File(guides, "indice.json").readText())
        assertTrue(index.isNotEmpty())
        val categories = Categories.all.map { it.id }.toSet()
        for (entry in index) {
            val guide = Guide.parse(guideFile(entry.id).readText())
            assertEquals(entry.id, guide.id)
            assertEquals(entry.version, guide.version)
            assertEquals(4, guide.bbox.size)
            assertTrue(guide.places.size >= 10)
            assertEquals("id doppi", guide.places.size, guide.places.map { it.id }.toSet().size)
            for (p in guide.places) {
                assertTrue("${p.id}: categoria ${p.category}", p.category in categories)
                assertTrue("${p.id} fuori dalla mappa", p.lon in guide.bbox[0]..guide.bbox[2] && p.lat in guide.bbox[1]..guide.bbox[3])
                assertTrue("${p.id}: giorni di chiusura", p.closed.all { it in 1..7 })
                assertTrue("${p.id}: senza nome", p.name.isNotBlank())
            }
            assertTrue(guide.phones.any { it.number == "112" })
            assertTrue(guide.phrases.isNotEmpty())
        }
    }

    private fun paris(): Trip {
        val start = LocalDate.of(2027, 1, 6)
        val plan = (0 until 24).map { i ->
            PlanItem("p$i", start.plusDays((i % 4).toLong()), if (i % 3 == 0) "1${i % 10}:30" else "",
                if (i % 2 == 0) "louvre" else "", if (i % 2 == 1) "Pranzo in un bistrot del Marais" else "")
        }
        return Trip(
            id = "1b4e28ba-2fa1-11d2-883f-0016d3cca427",
            name = "Parigi",
            guideId = "parigi",
            start = start,
            end = LocalDate.of(2027, 1, 9),
            stay = Stay("Appartamento", "14 Rue Quincampoix, 75004 Paris", 48.85968, 2.34986),
            travel = "Andata AZ316 6 gen, Fiumicino T1 8:40 → Parigi CDG T2B 10:50\nRitorno AZ325 9 gen, CDG T2B 18:15 → Fiumicino T1 20:20",
            notes = "Codice prenotazione ABC123",
            plan = plan,
            custom = listOf(Place("mio-1", "Bistrot trovato per caso", "mio", 48.857, 2.36, description = "buono", mine = true)),
            stars = mapOf("louvre" to 3, "orsay" to 1),
            visited = setOf("notre-dame"),
            updated = 123,
        )
    }

    @Test
    fun tripRoundTrip() {
        val trip = paris()
        assertEquals(trip, Trip.parse(trip.toJson()))
        assertEquals(4, trip.days.size)
        assertEquals(6, trip.planOf(LocalDate.of(2027, 1, 6)).size)
    }

    /** Un programma unito al viaggio: niente si perde, niente si ripete, neanche ricevendolo due volte. */
    @Test
    fun integratePlan() {
        val day = LocalDate.of(2030, 5, 1)
        val mine = Trip(id = "a", guideId = "parigi", start = day, end = day.plusDays(1), stay = Stay("Casa", "1 Rue X"),
            notes = "mia", stars = mapOf("louvre" to 3),
            plan = listOf(PlanItem("1", day, "", "louvre"), PlanItem("2", day, "9:00", "", "Volo")))
        val more = Trip(id = "b", guideId = "parigi", stay = Stay("Altro", "2 Rue Y"), notes = "nuova",
            stars = mapOf("louvre" to 1, "orsay" to 2),
            plan = listOf(PlanItem("x", day, "10:00", "louvre", "biglietti presi"), PlanItem("y", day, "9:00", "", "volo"),
                PlanItem("z", day.plusDays(1), "11:00", "orsay")))
        val both = Share.integrate(more, mine)
        assertEquals("a", both.id)
        assertEquals(listOf("1", "2", "z"), both.plan.map { it.id })
        assertEquals(PlanItem("1", day, "10:00", "louvre", "biglietti presi"), both.plan[0])
        assertEquals("1 Rue X", both.stay.address)
        assertEquals("mia\n\nnuova", both.notes)
        assertEquals(mapOf("louvre" to 3, "orsay" to 2), both.stars)
        assertEquals(both, Share.integrate(more, both))
        assertEquals(false, Share.isAddition(Share.encode(more)))
    }

    /** Il viaggio passa nel QR con le stelle, senza i luoghi visti (restano sul telefono). */
    @Test
    fun shareCode() {
        val trip = paris()
        val code = Share.encode(trip)
        assertTrue("codice lungo ${code.length}", Share.fitsQr(code))
        val back = Share.decode("Ecco il viaggio:\n\n$code\n")
        assertNotNull(back)
        assertEquals(trip.copy(visited = emptySet()), back)
        assertEquals(trip.visited, Share.merge(back!!, trip).visited)
        assertEquals(trip.stars, Share.merge(back.copy(stars = emptyMap()), trip).stars)
        assertEquals(mapOf("louvre" to 2), Share.merge(back.copy(stars = mapOf("louvre" to 2)), trip).stars)
        // le stelle da 0 a 3, e i vecchi preferiti diventano una stella
        assertEquals(0, trip.withStars("louvre", 0).starsOf("louvre"))
        assertEquals(3, trip.withStars("arco", 5).starsOf("arco"))
        assertEquals(mapOf("louvre" to 1), Trip.parse(org.json.JSONObject("""{"id":"x","preferiti":["louvre"]}""")).stars)
        assertEquals("★★☆", Stars.text(2))
        assertNull(Share.decode("niente"))
        assertNull(Share.decode(Share.PREFIX + "rovinato!!"))
    }

    @Test
    fun phases() {
        val trip = paris()
        assertEquals(Phase.Before(24), Phase.of(trip, LocalDate.of(2026, 12, 13)))
        assertEquals(Phase.During(1, 4), Phase.of(trip, LocalDate.of(2027, 1, 6)))
        assertEquals(Phase.During(4, 4), Phase.of(trip, LocalDate.of(2027, 1, 9)))
        assertEquals(Phase.After, Phase.of(trip, LocalDate.of(2027, 1, 10)))
        assertEquals(Phase.Undated, Phase.of(Trip(), LocalDate.of(2027, 1, 10)))
    }

    @Test
    fun dates() {
        val days = paris().days
        assertEquals("6–9 gennaio 2027", Dates.range(days.first(), days.last()))
        assertEquals("30 dicembre 2026 – 2 gennaio 2027", Dates.range(LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 2)))
        assertEquals("mercoledì 6 gennaio", Dates.long(days.first()))
        // il Louvre chiude il martedì: nessun giorno del viaggio (mer–sab); Orsay il lunedì
        val tuesday = Place("x", "X", "museo", 0.0, 0.0, closed = listOf(2))
        assertEquals("", Dates.closedDuring(tuesday, days))
        val thuSat = Place("y", "Y", "cibo", 0.0, 0.0, closed = listOf(4, 6))
        assertEquals("chiuso gio 7 e sab 9", Dates.closedDuring(thuSat, days))
        assertEquals("circa 1 ora e mezza", Dates.duration(90))
        assertEquals("circa 3 ore", Dates.duration(180))
    }

    @Test
    fun geo() {
        // Notre-Dame → Louvre: circa 1,5 km verso ovest-nord-ovest
        val m = Geo.meters(48.85294, 2.35005, 48.86099, 2.33584)
        assertTrue("$m", m in 1300.0..1600.0)
        val b = Geo.bearing(48.85294, 2.35005, 48.86099, 2.33584)
        assertTrue("$b", b in 290.0..320.0)
        assertEquals("nord-ovest", Geo.compass(b))
        assertEquals("1,4 km", Geo.distance(1440.0))
        assertEquals("350 m", Geo.distance(348.0))
        assertEquals(25, Geo.walkMinutes(1440.0))
    }

    /** L'aggiornamento guarda solo le release «viaggi-N», non quelle delle mappe. */
    @Test
    fun releases() {
        val json = """[
            {"tag_name":"mappa-parigi","assets":[{"name":"parigi.pmtiles","browser_download_url":"m"}]},
            {"tag_name":"viaggi-3","assets":[{"name":"viaggi.apk","browser_download_url":"a3"}]},
            {"tag_name":"viaggi-12","assets":[{"name":"viaggi.apk","browser_download_url":"a12"}]},
            {"tag_name":"viaggi-13","draft":true,"assets":[{"name":"viaggi.apk","browser_download_url":"a13"}]}
        ]"""
        assertEquals(Release.Offer("1.12", "a12"), Release.parse(json))
        assertTrue(Release.newer("1.12", "1.9"))
        assertEquals(Release.Offer("1.40", "https://github.com/x/viaggi/releases/download/viaggi-40/viaggi.apk"),
            Release.fromLatest("https://github.com/x/viaggi/releases/tag/viaggi-40", "x/viaggi"))
        assertFalse(Release.newer("1.9", "1.12"))
        assertNull(Release.parse("[]"))
    }

    @Test
    fun weather() {
        val json = """{"daily":{"time":["2027-01-06","2027-01-07"],"weather_code":[61,3],
            "temperature_2m_max":[8.4,6.1],"temperature_2m_min":[3.2,null],"precipitation_probability_max":[80,null]}}"""
        val days = Weather.parse(json)
        assertEquals(1, days.size)
        assertEquals("Pioggia", Weather.describe(days[0].code))
        assertEquals(80, days[0].rain)
    }

    /** Le richieste per l'app: si salvano e diventano un messaggio numerato. */
    @Test
    fun ideas() {
        val list = listOf(Idea("a", "Stelle più grandi ", 1), Idea("b", "Fermate della metro", 2, sent = 5))
        assertEquals(list, Idea.list(Idea.json(list)))
        assertEquals(emptyList<Idea>(), Idea.list(null))
        val text = Idea.message(list.filter { it.sent == 0L }, "1.8", "Google Pixel 8, Android 15", LocalDate.of(2026, 12, 14))
        assertEquals("Richieste per l'app Viaggi 1.8 (lunedì 14 dicembre, Google Pixel 8, Android 15)\n\n1. Stelle più grandi\n", text)
    }
}
