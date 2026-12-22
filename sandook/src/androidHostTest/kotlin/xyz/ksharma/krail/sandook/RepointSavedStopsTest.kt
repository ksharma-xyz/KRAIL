package xyz.ksharma.krail.sandook

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.ksharma.krail.sandook.db.KrailSandook
import kotlin.test.assertEquals

/** What a rider saved against a wrong station id, moved to the right one, against real SQLite. */
@RunWith(RobolectricTestRunner::class)
class RepointSavedStopsTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var sandook: Sandook
    private lateinit var savedStops: SavedStopsSandook

    @Before
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        KrailSandook.Schema.create(driver)
        val database = KrailSandook(driver)
        sandook = RealSandook(database, Dispatchers.Unconfined)
        savedStops = RealSavedStopsSandook(database)
    }

    @After
    fun tearDown() {
        driver.close()
    }

    private fun saveTrip(from: String, to: String, order: Long) {
        sandook.insertOrReplaceTrip("$from->$to", from, "Name $from", to, "Name $to")
        sandook.updateSavedTripSortOrder("$from->$to", order)
    }

    private fun trips() = sandook.selectAllTrips().map { it.tripId to it.sort_order }

    @Test
    fun `a trip moves at either end and keeps its names, order and timestamp`() {
        saveTrip(OLD, WYNYARD, order = 0)
        saveTrip(WYNYARD, OLD, order = 1)
        saveTrip(WYNYARD, OTHER, order = 2)
        val before = sandook.selectAllTrips()

        savedStops.repointSavedStops(MOVE)

        assertEquals(listOf("$NEW->$WYNYARD" to 0L, "$WYNYARD->$NEW" to 1L, "$WYNYARD->$OTHER" to 2L), trips())
        val after = sandook.selectAllTrips()
        assertEquals(before.map { it.fromStopName to it.toStopName }, after.map { it.fromStopName to it.toStopName })
        assertEquals(before.map { it.timestamp }, after.map { it.timestamp })
        assertEquals(NEW, after.first().fromStopId)
    }

    @Test
    fun `a trip already saved against the right station is kept once, where the rider put it`() {
        saveTrip(OLD, WYNYARD, order = 0)
        saveTrip(NEW, WYNYARD, order = 1)

        savedStops.repointSavedStops(MOVE)

        assertEquals(listOf("$NEW->$WYNYARD" to 1L), trips())
    }

    @Test
    fun `a trip between the two ids is left as saved`() {
        saveTrip(OLD, NEW, order = 0)

        savedStops.repointSavedStops(MOVE)

        assertEquals(listOf("$OLD->$NEW" to 0L), trips())
    }

    @Test
    fun `labels move and unset labels stay unset`() = runBlocking {
        sandook.upsertStopLabel("Home", "🏠", OLD, "West Ryde Station", sortOrder = 0)
        sandook.upsertStopLabel("Work", "💼", WYNYARD, "Wynyard Station", sortOrder = 1)
        sandook.upsertStopLabel("Gym", "🏋", null, null, sortOrder = 2)

        savedStops.repointSavedStops(MOVE)

        assertEquals(
            mapOf("Home" to NEW, "Work" to WYNYARD, "Gym" to null),
            sandook.observeStopLabels().first().associate { it.label to it.stop_id },
        )
    }

    @Test
    fun `a recent search moves, and joins the right station's row when both are there`() {
        listOf(OLD, NEW, OTHER).forEach { id ->
            sandook.upsertRecentSearchLocation(
                RecentSearchLocation(
                    locationId = id,
                    displayName = "Name $id",
                    kind = "TRANSIT_STOP",
                    addressType = null,
                    productClasses = "1",
                ),
            )
        }

        savedStops.repointSavedStops(MOVE)

        assertEquals(setOf(NEW, OTHER), sandook.selectRecentSearchLocations().map { it.locationId }.toSet())
    }

    @Test
    fun `running it again changes nothing`() {
        saveTrip(OLD, WYNYARD, order = 0)
        savedStops.repointSavedStops(MOVE)
        val once = sandook.selectAllTrips()

        savedStops.repointSavedStops(MOVE)

        assertEquals(once, sandook.selectAllTrips())
    }

    private companion object {
        const val OLD = "211425"
        const val NEW = "211420"
        const val WYNYARD = "200080"
        const val OTHER = "200060"
        val MOVE = mapOf(OLD to NEW)
    }
}
