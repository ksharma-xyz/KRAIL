package xyz.ksharma.krail.trip.planner.ui.timetable.business

import kotlinx.collections.immutable.ImmutableList
import kotlinx.serialization.json.Json
import xyz.ksharma.krail.core.transport.TransportMode
import xyz.ksharma.krail.trip.planner.network.api.model.TripResponse
import xyz.ksharma.krail.trip.planner.ui.state.disruption.DisruptionBannerState
import xyz.ksharma.krail.trip.planner.ui.state.timetable.TimeTableState.JourneyCardInfo
import xyz.ksharma.krail.trip.planner.ui.timetable.business.fixtures.NextTrainTripFixtures
import xyz.ksharma.krail.trip.planner.ui.timetable.business.fixtures.NextTrainTripFixtures.CAPTURED_EPOCH_SEC
import xyz.ksharma.krail.trip.planner.ui.timetable.business.fixtures.NextTrainTripFixtures.NEXT_TRAIN_EPOCH_SEC
import xyz.ksharma.krail.trip.planner.ui.timetable.business.fixtures.ReplacementBusTripFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The next-train rule (ERD section 11, A13 to A15) against real replies. */
class NextTrainTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val sevenHills by lazy { journeys(NextTrainTripFixtures.SEVEN_HILLS_TO_REDFERN) }

    private fun response(fixture: String) = json.decodeFromString<TripResponse>(fixture)

    private fun journeys(fixture: String): ImmutableList<JourneyCardInfo> =
        checkNotNull(response(fixture).buildJourneyList()) { "fixture did not map" }

    @Test
    fun `Given Seven Hills to Redfern by route bus Then no result is by train only`() {
        assertTrue(sevenHills.isNotEmpty())
        assertTrue(sevenHills.none { it.isTrainOnly() })
        assertTrue(sevenHills.none { it.hasReplacementBusLeg() })
        assertTrue(mayNeedNextTrain(sevenHills, unselectedModes = emptySet(), isLeaving = true))
    }

    @Test
    fun `Given a train-only result on screen Then no next train is asked for`() {
        val parramatta = journeys(ReplacementBusTripFixtures.PARRAMATTA_TO_CENTRAL)

        assertTrue(parramatta.first().isTrainOnly())
        assertFalse(mayNeedNextTrain(parramatta, unselectedModes = emptySet(), isLeaving = true))
    }

    @Test
    fun `Given an arrive-by search, trains filtered out or no results Then no next train is asked for`() {
        assertFalse(mayNeedNextTrain(sevenHills, unselectedModes = emptySet(), isLeaving = false))
        val noTrains = setOf(TransportMode.Train.productClass)
        assertFalse(mayNeedNextTrain(sevenHills, unselectedModes = noTrains, isLeaving = true))
        assertFalse(mayNeedNextTrain(emptyList(), unselectedModes = emptySet(), isLeaving = true))
    }

    @Test
    fun `Given the train-only reply Then the earliest departure is Monday 3 39 am`() {
        val reply = response(NextTrainTripFixtures.SEVEN_HILLS_TO_REDFERN_TRAIN_ONLY)

        assertEquals(NEXT_TRAIN_EPOCH_SEC, reply.earliestTrainOnlyDepartureEpochSec())
    }

    @Test
    fun `Given a reply whose journeys all use a bus Then it holds no train-only departure`() {
        // NSW does not always honour the exclusions, so a journey with a bus in it is never counted.
        val reply = response(NextTrainTripFixtures.SEVEN_HILLS_TO_REDFERN)

        assertNull(reply.earliestTrainOnlyDepartureEpochSec())
    }

    @Test
    fun `Given the next train leaves after the last result Then the banner gives its time and nothing else`() {
        val banner = nextTrainBanner(sevenHills, NEXT_TRAIN_EPOCH_SEC, "Redfern Station", CAPTURED_EPOCH_SEC)

        assertEquals(
            DisruptionBannerState.NextTrain(
                title = "Next train to Redfern Station leaves Monday${NBSP}7${NBSP}Dec, 3:39${NBSP}AM",
                departureEpochSec = NEXT_TRAIN_EPOCH_SEC,
            ),
            banner,
        )
    }

    @Test
    fun `Given the next train leaves before the last result Then no banner`() {
        val firstShown = kotlin.time.Instant.parse(sevenHills.first().originUtcDateTime).epochSeconds

        assertNull(nextTrainBanner(sevenHills, firstShown, "Redfern Station", CAPTURED_EPOCH_SEC))
        assertNull(nextTrainBanner(sevenHills, null, "Redfern Station", CAPTURED_EPOCH_SEC))
        assertNull(nextTrainBanner(emptyList(), NEXT_TRAIN_EPOCH_SEC, "Redfern Station", CAPTURED_EPOCH_SEC))
    }

    @Test
    fun `Given the next train leaves later today Then the title says today`() {
        // 4:11 pm the same Saturday.
        val title =
            formatNextTrainTitle("Redfern", departureEpochSec = 1_796_447_460L, nowEpochSec = CAPTURED_EPOCH_SEC)

        assertEquals("Next train to Redfern leaves today, 4:11${NBSP}PM", title)
    }

    private companion object {
        const val NBSP = ' '
    }
}
