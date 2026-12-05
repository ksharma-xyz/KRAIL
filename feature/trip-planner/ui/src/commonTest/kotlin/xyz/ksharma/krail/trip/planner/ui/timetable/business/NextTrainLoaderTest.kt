package xyz.ksharma.krail.trip.planner.ui.timetable.business

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import xyz.ksharma.krail.core.testing.fakes.FakeTripPlanningService
import xyz.ksharma.krail.core.transport.TransportMode
import xyz.ksharma.krail.trip.planner.network.api.model.TripResponse
import xyz.ksharma.krail.trip.planner.network.api.service.DepArr
import xyz.ksharma.krail.trip.planner.ui.state.disruption.DisruptionBannerState
import xyz.ksharma.krail.trip.planner.ui.state.timetable.Trip
import xyz.ksharma.krail.trip.planner.ui.timetable.business.fixtures.NextTrainTripFixtures
import xyz.ksharma.krail.trip.planner.ui.timetable.business.fixtures.NextTrainTripFixtures.CAPTURED_EPOCH_SEC
import xyz.ksharma.krail.trip.planner.ui.timetable.business.fixtures.NextTrainTripFixtures.NEXT_TRAIN_EPOCH_SEC
import xyz.ksharma.krail.trip.planner.ui.timetable.business.fixtures.ReplacementBusTripFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** What the next-train request costs and when it is made (ERD section 11, cost budget). */
@OptIn(ExperimentalCoroutinesApi::class)
class NextTrainLoaderTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val service = FakeTripPlanningService()
    private val trip =
        Trip(
            fromStopId = "214710",
            fromStopName = "Seven Hills Station",
            toStopId = "201510",
            toStopName = "Redfern Station",
        )
    private val search = NextTrainSearch(trip, date = null, time = null, isLeaving = true, unselectedModes = emptySet())
    private val sevenHills = checkNotNull(
        json.decodeFromString<TripResponse>(NextTrainTripFixtures.SEVEN_HILLS_TO_REDFERN).buildJourneyList(),
    )
    private val trainOnlyReply = json.decodeFromString<TripResponse>(
        NextTrainTripFixtures.SEVEN_HILLS_TO_REDFERN_TRAIN_ONLY,
    )
    private var now = CAPTURED_EPOCH_SEC
    private var changes = 0

    private fun TestScope.loader(endpointClasses: Set<Int> = setOf(TransportMode.Train.productClass)) = NextTrainLoader(
        tripPlanningService = service,
        endpointProductClasses = { endpointClasses },
        scope = this,
        dispatcher = StandardTestDispatcher(testScheduler),
        nowEpochSec = { now },
    )

    private fun NextTrainLoader.banner() = bannerFor(search, sevenHills) { changes++ }

    @Test
    fun `Given both ends are train stations Then one train-only request gives the banner`() = runTest {
        repeat(CALLS) { service.setResponseForCall(it, trainOnlyReply) }
        val loader = loader()

        assertNull(loader.banner(), "the banner never waits for the request")
        advanceUntilIdle()

        assertEquals(1, service.tripCallCount)
        assertEquals(NON_TRAIN_PRODUCT_CLASSES, service.lastCalledExcludeProductClassSet)
        assertEquals(DepArr.DEP, service.lastCalledDepArr)
        assertEquals(1, changes)
        assertEquals(NEXT_TRAIN_EPOCH_SEC, assertIs<DisruptionBannerState.NextTrain>(loader.banner()).departureEpochSec)
    }

    @Test
    fun `Given a fresh answer Then refreshes make no request until five minutes pass`() = runTest {
        repeat(CALLS) { service.setResponseForCall(it, trainOnlyReply) }
        val loader = loader()
        loader.banner()
        advanceUntilIdle()

        now += 4 * 60
        repeat(3) { loader.banner() }
        advanceUntilIdle()
        assertEquals(1, service.tripCallCount)

        now += 60
        loader.banner()
        advanceUntilIdle()
        assertEquals(2, service.tripCallCount)
        assertEquals(1, changes, "the same answer redraws nothing")
    }

    @Test
    fun `Given a station without trains Then no request and no banner`() = runTest {
        val loader = loader(endpointClasses = setOf(TransportMode.Bus.productClass))
        loader.banner()
        advanceUntilIdle()

        assertEquals(0, service.tripCallCount)
        assertNull(loader.banner())
    }

    @Test
    fun `Given a train-only result on screen Then no request`() = runTest {
        val parramatta = checkNotNull(
            json.decodeFromString<TripResponse>(ReplacementBusTripFixtures.PARRAMATTA_TO_CENTRAL).buildJourneyList(),
        )
        val loader = loader()
        assertNull(loader.bannerFor(search, parramatta) { changes++ })
        advanceUntilIdle()

        assertEquals(0, service.tripCallCount)
    }

    @Test
    fun `Given the request fails Then no banner and no retry before five minutes`() = runTest {
        service.isSuccess = false
        val loader = loader()
        loader.banner()
        advanceUntilIdle()
        now += 60
        assertNull(loader.banner())
        advanceUntilIdle()

        assertEquals(1, service.tripCallCount)
    }

    @Test
    fun `Given a failure after an answer for the same search Then the answer is kept`() = runTest {
        service.setResponseForCall(0, trainOnlyReply)
        val loader = loader()
        loader.banner()
        advanceUntilIdle()

        service.isSuccess = false
        now += 5 * 60
        loader.banner()
        advanceUntilIdle()

        assertEquals(2, service.tripCallCount)
        assertIs<DisruptionBannerState.NextTrain>(loader.banner())
    }

    @Test
    fun `Given a new search time Then the old answer is not shown for it`() = runTest {
        service.setResponseForCall(0, trainOnlyReply)
        val loader = loader()
        loader.banner()
        advanceUntilIdle()

        service.isSuccess = false
        val later = search.copy(date = "20261209", time = "1000")
        assertNull(loader.bannerFor(later, sevenHills) { changes++ })
        advanceUntilIdle()
        assertNull(loader.bannerFor(later, sevenHills) { changes++ })
    }

    private companion object {
        const val CALLS = 5
    }
}
