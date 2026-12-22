package xyz.ksharma.krail.core.testing.fakes

import xyz.ksharma.krail.sandook.SavedStopsSandook

/** Records what it was asked to move. The real moves are covered against SQLite in `:sandook`. */
class FakeSavedStopsSandook : SavedStopsSandook {

    val repointCalls = mutableListOf<Map<String, String>>()

    override fun repointSavedStops(newIdByOldId: Map<String, String>) {
        repointCalls += newIdByOldId
    }
}
