package xyz.ksharma.krail.trip.planner.ui.timetable.business

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import xyz.ksharma.krail.core.log.log
import xyz.ksharma.krail.core.transport.TransportMode
import xyz.ksharma.krail.trip.planner.network.api.service.DepArr
import xyz.ksharma.krail.trip.planner.network.api.service.TripPlanningService
import xyz.ksharma.krail.trip.planner.ui.state.disruption.DisruptionBannerState
import xyz.ksharma.krail.trip.planner.ui.state.timetable.TimeTableState.JourneyCardInfo
import xyz.ksharma.krail.trip.planner.ui.state.timetable.Trip

/** One search on the results screen. [date] and [time] are null for "leave now", as in the main trip call. */
internal data class NextTrainSearch(
    val trip: Trip,
    val date: String?,
    val time: String?,
    val isLeaving: Boolean,
    val unselectedModes: Set<Int>,
) {
    val key: String get() = "${trip.tripId}|$date|$time"
}

/**
 * Asks the planner for the next train-only trip, beside the results and never before them.
 *
 * Cost (ERD section 11): no request while any result is by train only, or when either end is not a train
 * station. Otherwise one request per search, then at most one per [ttlSec] while the screen is visible,
 * riding the screen's existing refresh. No retry: a failure keeps what was there and waits out [ttlSec].
 * Slow, failed or offline means no banner and the results untouched.
 */
@Suppress("LongParameterList")
internal class NextTrainLoader(
    private val tripPlanningService: TripPlanningService,
    private val endpointProductClasses: (Trip) -> Set<Int>,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val nowEpochSec: () -> Long,
    private val ttlSec: Long = DEFAULT_TTL_SEC,
) {
    private var loadedKey: String? = null
    private var loadedAtSec: Long = 0
    private var nextTrainEpochSec: Long? = null
    private var inFlight = false

    /**
     * The banner for [journeys], from what is already loaded, and starts a load when one is due. Calls
     * [onChanged] only when the loaded time actually changed.
     */
    fun bannerFor(
        search: NextTrainSearch,
        journeys: List<JourneyCardInfo>,
        onChanged: () -> Unit,
    ): DisruptionBannerState.NextTrain? {
        if (!mayNeedNextTrain(journeys, search.unselectedModes, search.isLeaving)) return null
        refreshIfDue(search, onChanged)
        val loaded = nextTrainEpochSec.takeIf { loadedKey == search.key }
        return nextTrainBanner(journeys, loaded, search.trip.toStopName, nowEpochSec())
    }

    private fun refreshIfDue(search: NextTrainSearch, onChanged: () -> Unit) {
        val fresh = loadedKey == search.key && nowEpochSec() - loadedAtSec < ttlSec
        if (fresh || inFlight) return
        inFlight = true
        scope.launch(dispatcher) {
            try {
                val sameSearch = loadedKey == search.key
                val previous = nextTrainEpochSec.takeIf { sameSearch }
                // A failure keeps the last answer for this search; a reply with no train-only trip clears it.
                val loaded = load(search).getOrElse { previous }
                nextTrainEpochSec = loaded
                loadedKey = search.key
                loadedAtSec = nowEpochSec()
                if (!sameSearch || loaded != previous) onChanged()
            } finally {
                inFlight = false
            }
        }
    }

    /** Success with null when either end has no trains, or the reply holds no train-only trip. */
    private suspend fun load(search: NextTrainSearch): Result<Long?> {
        val trip = search.trip
        if (TransportMode.Train.productClass !in endpointProductClasses(trip)) return Result.success(null)
        return tripPlanningService.trip(
            originStopId = trip.fromStopId,
            destinationStopId = trip.toStopId,
            depArr = DepArr.DEP,
            date = search.date,
            time = search.time,
            excludeProductClassSet = NON_TRAIN_PRODUCT_CLASSES,
        ).onFailure { log("[NEXT_TRAIN] unavailable: ${it.message}") }
            .map { it.earliestTrainOnlyDepartureEpochSec() }
    }

    private companion object {
        const val DEFAULT_TTL_SEC = 5 * 60L
    }
}
