package xyz.ksharma.krail.io.gtfs.nswstops

import app.krail.kgtfs.proto.NswStop

/**
 * Child stops named exactly like a parent stop, each to that parent's id: a bus stop beside its
 * station, or one platform of a light rail stop.
 *
 * NSW has bus stops with a station's own name: `211425` and `211420` are both "West Ryde Station",
 * and only `211420` has the trains. A stand or platform never lands here, because its name says so
 * ("West Ryde Station, Stand A").
 */
internal fun stationIdBySameNameStopId(stops: List<NswStop>): Map<String, String> {
    val parentIdByName = stops.filter { it.isParent != false }.associate { it.stopName to it.stopId }
    return stops
        .filter { it.isParent == false }
        .mapNotNull { child -> parentIdByName[child.stopName]?.let { child.stopId to it } }
        .toMap()
}

/**
 * Bus stop ids that earlier app versions shipped as the station, each to the station's real id. A trip
 * saved back then still holds one.
 *
 * Listed by hand because [stationIdBySameNameStopId] can only see ids the bundled data still has, and
 * the NSW feed drops and restores these bus stops from one refresh to the next.
 */
internal val WRONGLY_SHIPPED_STATION_IDS: Map<String, String> = mapOf(
    "211425" to "211420", // West Ryde Station
    "220080" to "220010", // Bankstown Station
    "2256477" to "225610", // Woy Woy Station
    "230830" to "230420", // Warabrook Station
    "2323263" to "232330", // East Maitland Station
    "242016" to "242020", // Wallarobba Station
    "250898" to "250810", // Helensburgh Station
    "251593" to "251550", // Thirroul Station
    "253476" to "253420", // Gerringong Station
    "257963" to "257940", // Marulan Station
    "2765253" to "276510", // Riverstone Station
    "202973" to "20291", // Rose Bay Public Wharf, the same wharf as Rose Bay Wharf
)
