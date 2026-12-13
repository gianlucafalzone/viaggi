package app.viaggi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** La cassetta: il viaggio cifrato e l'unione delle modifiche di due telefoni. */
class SyncTest {
    private val day = LocalDate.of(2027, 1, 6)
    private val base = Trip(
        id = "1b4e28ba-2fa1-11d2-883f-0016d3cca427", name = "Parigi", guideId = "parigi", start = day,
        end = day.plusDays(3), travel = "AZ316", notes = "",
        plan = listOf(PlanItem("a", day, "10:50", "", "Atterraggio"), PlanItem("b", day, "", "louvre", "")),
        stars = mapOf("louvre" to 3), sync = "https://cassetta.example:10000",
    )

    @Test
    fun lockbox() {
        val sealed = Lockbox.seal(base)
        assertTrue(!sealed.contains("Parigi") && !sealed.contains("AZ316"))
        assertEquals(base, Lockbox.open(base.id, sealed))
        assertNotEquals(sealed, Lockbox.seal(base))                  // ogni volta un nonce diverso
        assertNull(Lockbox.open("un-altro-viaggio", sealed))         // con un altro codice non si apre
        assertEquals(64, Lockbox.name(base.id).length)
        assertNotEquals(Lockbox.name(base.id), Lockbox.name("x"))
    }

    @Test
    fun invite() {
        val code = Share.invite(base)
        assertTrue("invito lungo ${code.length}", code.length < 250)
        assertTrue(Share.isInvite(code))
        assertTrue(!Share.isInvite(Share.encode(base)))
        val trip = Share.decode(code)!!
        assertEquals(base.id, trip.id)
        assertEquals(base.sync, trip.sync)
        assertEquals(base.start, trip.start)
        assertTrue(trip.plan.isEmpty() && trip.travel.isEmpty())
    }

    @Test
    fun differentChangesAreKept() {
        // qui: una stella in più e una nota; là: una tappa nuova, il Louvre tolto dal programma e i voli cambiati
        val local = base.copy(stars = base.stars + ("orsay" to 2), notes = "Portare l'adattatore", visited = setOf("louvre"))
        val remote = base.copy(plan = base.plan.filter { it.id != "b" } + PlanItem("c", day, "20:00", "", "Cena"),
            travel = "AZ316 posto 46A")
        val merged = Merge.trips(base, local, remote)
        assertEquals(mapOf("louvre" to 3, "orsay" to 2), merged.stars)
        assertEquals("Portare l'adattatore", merged.notes)
        assertEquals("AZ316 posto 46A", merged.travel)
        assertEquals(listOf("a", "c"), merged.plan.map { it.id })
        assertEquals(setOf("louvre"), merged.visited)
    }

    @Test
    fun sameThingChangedLocalWins() {
        val local = base.copy(stars = mapOf("louvre" to 1), name = "Parigi!")
        val remote = base.copy(stars = emptyMap(), name = "Parigi 2027")
        val merged = Merge.trips(base, local, remote)
        assertEquals(mapOf("louvre" to 1), merged.stars)
        assertEquals("Parigi!", merged.name)
        // tolto da una parte e non toccato dall'altra: resta tolto
        assertEquals(emptyMap<String, Int>(), Merge.trips(base, base, remote).stars)
    }

    @Test
    fun firstExchange() {
        // senza base: vale la cassetta, più quello che c'è solo qui
        val local = base.copy(stars = mapOf("orsay" to 1), travel = "vecchio")
        val remote = base.copy(stars = mapOf("louvre" to 2))
        val merged = Merge.trips(null, local, remote)
        assertEquals(mapOf("orsay" to 1, "louvre" to 2), merged.stars)
        assertEquals("AZ316", merged.travel)
        assertTrue(Merge.same(merged.copy(updated = 5, visited = setOf("x")), merged))
    }
}
