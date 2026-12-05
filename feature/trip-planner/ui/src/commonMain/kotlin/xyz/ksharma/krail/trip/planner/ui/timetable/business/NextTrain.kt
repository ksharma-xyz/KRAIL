package xyz.ksharma.krail.trip.planner.ui.timetable.business

import xyz.ksharma.krail.core.transport.TransportMode
import xyz.ksharma.krail.trip.planner.network.api.model.TripResponse
import xyz.ksharma.krail.trip.planner.ui.state.disruption.DisruptionBannerState
import xyz.ksharma.krail.trip.planner.ui.state.timetable.TimeTableState.JourneyCardInfo
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/*
 * The next-train banner, version 3 of the service-disruptions ERD (section 11, A13 to A17).
 *
 * When trains are replaced the planner quietly sends the rider by bus or metro, and no leg says so. This
 * asks the same planner for the same trip by train only and shows the time it gives. That time is the
 * planner's own answer, so the banner states it and nothing else.
 */

private val TRAIN = TransportMode.Train.productClass

// Walking legs carry these product classes, and never count as a mode.
private val WALK_PRODUCT_CLASSES = setOf(99L, 100L)

/** Every selectable mode but trains, so the planner answers with trains only. */
internal val NON_TRAIN_PRODUCT_CLASSES: Set<Int> = setOf(
    TransportMode.Metro.productClass,
    TransportMode.LightRail.productClass,
    TransportMode.Bus.productClass,
    TransportMode.Coach.productClass,
    TransportMode.Ferry.productClass,
    TransportMode.SchoolBus.productClass,
)

/** Every leg but walks is a train. A replacement bus is a bus (class 5), so it is not. */
internal fun JourneyCardInfo.isTrainOnly(): Boolean =
    transportModeLines.isNotEmpty() && transportModeLines.all { it.transportMode.productClass == TRAIN }

/**
 * Whether these results could need the next train (A13, A14), before knowing whether both ends are train
 * stations, which needs the stop table. Leaving searches only: an arrive-by list walks backwards, so
 * "after the last result" means nothing there. Trains filtered out by the rider: they asked not to see them.
 */
internal fun mayNeedNextTrain(
    journeys: List<JourneyCardInfo>,
    unselectedModes: Set<Int>,
    isLeaving: Boolean,
): Boolean = isLeaving && journeys.isNotEmpty() && TRAIN !in unselectedModes && journeys.none { it.isTrainOnly() }

/**
 * The earliest departure of a journey that really is by train only. NSW does not always honour the
 * exclusions, so a journey using any other mode is skipped rather than trusted.
 */
@OptIn(ExperimentalTime::class)
internal fun TripResponse.earliestTrainOnlyDepartureEpochSec(): Long? = journeys.orEmpty()
    .filter { journey ->
        val classes = journey.legs.orEmpty()
            .mapNotNull { it.transportation?.product?.productClass }
            .filterNot { it in WALK_PRODUCT_CLASSES }
        classes.isNotEmpty() && classes.all { it == TRAIN.toLong() }
    }
    .mapNotNull { journey ->
        val origin = journey.legs?.firstOrNull()?.origin
        (origin?.departureTimeEstimated ?: origin?.departureTimePlanned)
            ?.let { runCatching { Instant.parse(it).epochSeconds }.getOrNull() }
    }
    .minOrNull()

/** The banner when the next train leaves after the last result on screen (A14), else null. */
@OptIn(ExperimentalTime::class)
internal fun nextTrainBanner(
    journeys: List<JourneyCardInfo>,
    nextTrainEpochSec: Long?,
    destinationName: String,
    nowEpochSec: Long,
): DisruptionBannerState.NextTrain? {
    if (nextTrainEpochSec == null) return null
    val lastShown = journeys.maxOfOrNull { Instant.parse(it.originUtcDateTime).epochSeconds } ?: return null
    if (nextTrainEpochSec <= lastShown) return null
    return DisruptionBannerState.NextTrain(
        title = formatNextTrainTitle(destinationName, nextTrainEpochSec, nowEpochSec),
        departureEpochSec = nextTrainEpochSec,
    )
}
