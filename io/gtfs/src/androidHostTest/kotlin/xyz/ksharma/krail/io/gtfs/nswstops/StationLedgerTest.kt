package xyz.ksharma.krail.io.gtfs.nswstops

import app.krail.kgtfs.proto.NswStop
import app.krail.kgtfs.proto.NswStopList
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Holds the bundled stops to `config/station-ids.txt`, the train, metro, light rail and ferry stops
 * whose ids were checked against the live NSW departures API.
 *
 * A wrong id is invisible in the data: West Ryde Station as `211425` looks as good as `211420`, and
 * only the second has trains. So this fails a data update that drops, renames, demotes or re-ids any
 * of them. When NSW really did change a stop, run `scripts/check_station_ids.py --write-ledger`: it
 * asks the live API first and writes the new list only when every stop answers.
 */
class StationLedgerTest {

    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").exists() }

    private val bundled: List<NswStop> = NswStopList.ADAPTER
        .decode(File(root, "io/gtfs/src/commonMain/composeResources/files/NSW_STOPS.pb").readBytes())
        .nswStops

    private val ledger: Map<String, String> = File(root, "config/station-ids.txt").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { it.substringBefore('|') to it.substringAfter('|') }

    private fun problems(stops: List<NswStop>): List<String> {
        val byId = stops.associateBy { it.stopId }
        val parentIdByName = stops.filter { it.isParent != false }.associate { it.stopName to it.stopId }
        return ledger.mapNotNull { (id, name) ->
            val stop = byId[id]
            when {
                stop == null -> "$name: $id is gone, the data now has ${parentIdByName[name] ?: "no stop of that name"}"
                stop.isParent == false -> "$name: $id is now a child stop, the station is ${parentIdByName[name]}"
                stop.stopName != name -> "$name: $id is now named ${stop.stopName}"
                else -> null
            }
        }
    }

    @Test
    fun `every checked station is in the bundled stops under the same id and name`() {
        val found = problems(bundled)

        assertTrue(
            found.isEmpty(),
            "These stops changed, and a rider's departure board may open empty. Run " +
                "python3 scripts/check_station_ids.py and see docs/testing/GUARDS.md:\n" + found.joinToString("\n"),
        )
    }

    @Test
    fun `the list is the whole network and not a leftover`() {
        assertTrue(ledger.size > MINIMUM_STATIONS, "Only ${ledger.size} stations in config/station-ids.txt")
    }

    @Test
    fun `no two stations a rider can find share a name`() {
        val hidden = stationIdBySameNameStopId(bundled).keys
        val shared = bundled.filterNot { it.stopId in hidden }
            .groupBy { it.stopName }
            .filterValues { stops -> stops.size > 1 && stops.any { it.stopId in ledger } }

        assertEquals(emptyMap(), shared.mapValues { (_, stops) -> stops.map { it.stopId } })
    }

    @Test
    fun `every id saved trips are moved to is a checked station, and no id they are moved from is`() {
        assertEquals(emptySet(), WRONGLY_SHIPPED_STATION_IDS.values.toSet() - ledger.keys)
        assertEquals(emptySet(), WRONGLY_SHIPPED_STATION_IDS.keys intersect ledger.keys)
    }

    @Test
    fun `a light rail stop saved as one platform moves to the whole stop`() {
        val moved = stationIdBySameNameStopId(bundled)

        assertEquals("203755", moved["203781"], "Glebe, which only had trams to Central")
        assertEquals("2300133", moved["2300123"], "Civic in Newcastle")
        assertEquals(
            LIGHT_RAIL_STOPS_WITH_A_PLATFORM_ID,
            moved.values.count { ledger.getValue(it).endsWith("Light Rail") },
        )
    }

    @Test
    fun `the check catches the West Ryde mistake, a demoted station and a renamed one`() {
        val broken = bundled.mapNotNull { stop ->
            when (stop.stopId) {
                "211420" -> stop.copy(stopId = "211425")
                "211425" -> null
                "200060" -> stop.copy(isParent = false)
                "200070" -> stop.copy(stopName = "Somewhere Else")
                else -> stop
            }
        }

        val found = problems(broken)

        assertEquals(3, found.size, found.joinToString("\n"))
        assertTrue(found.any { it == "West Ryde Station: 211420 is gone, the data now has 211425" })
    }

    private companion object {
        const val MINIMUM_STATIONS = 450
        const val LIGHT_RAIL_STOPS_WITH_A_PLATFORM_ID = 26
    }
}
