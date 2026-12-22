package xyz.ksharma.krail.sandook

import xyz.ksharma.krail.sandook.db.KrailSandook

/** Everything a rider saved that holds a stop id: trips, labels such as Home, and recent searches. */
interface SavedStopsSandook {

    /**
     * Moves every saved row that holds a key of [newIdByOldId] to that key's value. Names, order and
     * timestamps stay as they were. Ids that nothing saved holds are ignored, so it is safe to repeat.
     */
    fun repointSavedStops(newIdByOldId: Map<String, String>)
}

internal class RealSavedStopsSandook(private val sandook: KrailSandook) : SavedStopsSandook {

    override fun repointSavedStops(newIdByOldId: Map<String, String>) = sandook.transaction {
        repointTrips(newIdByOldId)
        newIdByOldId.forEach { (oldId, newId) ->
            sandook.stopLabelsQueries.repointStopLabels(newStopId = newId, oldStopId = oldId)
            sandook.recentSearchLocationsQueries.repointRecentSearchLocation(newStopId = newId, oldStopId = oldId)
        }
    }

    private fun repointTrips(newIdByOldId: Map<String, String>) {
        val queries = sandook.krailSandookQueries
        queries.selectAllTrips().executeAsList().forEach { trip ->
            val from = newIdByOldId[trip.fromStopId] ?: trip.fromStopId
            val to = newIdByOldId[trip.toStopId] ?: trip.toStopId
            val newTripId = "$from->$to"
            when {
                newTripId == trip.tripId -> Unit
                // Both ends would be one station. That is not a trip, so leave what the rider saved.
                from == to -> Unit
                // The rider already has the corrected trip. Keep that one, in the place they gave it.
                queries.selectTripById(newTripId).executeAsOneOrNull() != null -> queries.deleteTrip(trip.tripId)
                else -> queries.repointSavedTrip(
                    newTripId = newTripId,
                    fromStopId = from,
                    toStopId = to,
                    oldTripId = trip.tripId,
                )
            }
        }
    }
}
