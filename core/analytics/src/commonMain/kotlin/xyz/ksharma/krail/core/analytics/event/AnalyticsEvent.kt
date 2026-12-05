package xyz.ksharma.krail.core.analytics.event

import xyz.ksharma.krail.core.analytics.AnalyticsScreen
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val PROP_STOP_ID = "stopId"
private const val PROP_ACTION = "action"
private const val PROP_FACILITY_ID = "facilityId"
private const val VALUE_SETTINGS = "settings"
private const val VALUE_INTRO = "intro"
private const val VALUE_SEARCH_STOP = "search_stop"
private const val VALUE_JOURNEY_MAP = "journey_map"
private const val VALUE_SIDE = "side"
private const val VALUE_DENIED = "denied"
private const val VALUE_GRANTED = "granted"
private const val VALUE_DIRECTIONS = "directions"
private const val VALUE_FAILED = "failed"
private const val VALUE_SHOWN = "shown"
private const val PROP_VARIANT = "variant"
private const val PROP_SOURCE = "source"
private const val PROP_EXPAND = "expand"
private const val PROP_STOP_NAME = "stopName"
private const val PROP_SURFACE = "surface"
private const val PROP_LABEL_KIND = "labelKind"
private const val SURFACE_MANAGE_LABELS = "manage_labels"
private const val PROP_FROM_STOP_ID = "fromStopId"
private const val PROP_TO_STOP_ID = "toStopId"
private const val PROP_PREVIOUS_INDEX = "previousIndex"
private const val PROP_NEW_INDEX = "newIndex"
private const val PROP_TOTAL_COUNT = "totalCount"
private const val PROP_LEG_COUNT = "legCount"
private const val PROP_TRANSPORT_MODES = "transportModes"
private const val PROP_SEARCH_SESSION_ID = "searchSessionId"
private const val PROP_PANE_MODE = "paneMode"
private const val PROP_MAP_SESSION_ID = "mapSessionId"
private const val PROP_HAD_USER_LOCATION = "hadUserLocation"
private const val PROP_ERROR_KIND = "errorKind"
private const val PROP_TRANSPORT_UP = "transportUp"
private const val PROP_UPSTREAM = "upstream"
private const val PROP_ENDPOINT = "endpoint"
private const val PROP_THEME_ID = "themeId"

// Shared across the Ask KRAIL surfaces on purpose: GA4 registers an event-scoped dimension per
// PARAMETER NAME, so one registration covers every event that sends it. Divergent vocabulary is
// what costs, not shared vocabulary.
private const val PROP_REASON = "reason"
private const val PROP_TRANSPORT_MODE = "transportMode"
private const val PROP_VISIBLE_JOURNEY_COUNT = "visibleJourneyCount"

/** A flag the registry reads as `1` or `0`, sent as a number and never as text. */
private fun Boolean.asFlag(): Int = if (this) 1 else 0

/**
 * Every event's [properties] pass through [AnalyticsParamSanitizer] before they are
 * exposed, so no subclass can leak an address as text or hand Firebase a parameter value
 * it will silently drop. Subclasses therefore build their maps from the raw values they
 * are given - do not truncate or hash at the call site.
 */
sealed class AnalyticsEvent(val name: String, rawProperties: Map<String, Any>? = null) {

    val properties: Map<String, Any>? = rawProperties?.let(AnalyticsParamSanitizer::sanitize)

    data class ScreenViewEvent(val screen: AnalyticsScreen) : AnalyticsEvent(
        name = "view_screen",
        rawProperties = mapOf("name" to screen.name),
    )

    // region SavedTrips

    data class SavedTripCardClickEvent(val fromStopId: String, val toStopId: String) :
        AnalyticsEvent(
            name = "saved_trip_card_click",
            rawProperties = mapOf(PROP_FROM_STOP_ID to fromStopId, PROP_TO_STOP_ID to toStopId),
        )

    data class DeleteSavedTripClickEvent(val fromStopId: String, val toStopId: String) :
        AnalyticsEvent(
            name = "delete_saved_trip_card_click",
            rawProperties = mapOf(PROP_FROM_STOP_ID to fromStopId, PROP_TO_STOP_ID to toStopId),
        )

    /**
     * The rider swapped From and To with the swap control. Sent only when a tap did swap them.
     *
     * @param source Where the control is. A row with no source is from an older build, where the control was on
     *   the home screen.
     */
    data class ReverseStopClickEvent(val source: Source) : AnalyticsEvent(
        name = "reverse_stop_click",
        rawProperties = mapOf(PROP_SOURCE to source.value),
    ) {
        enum class Source(val value: String) {
            SEARCH_STOP(VALUE_SEARCH_STOP),
        }
    }

    /**
     * Departure times were opened for a trip the rider asked for.
     *
     * @param source          How the rider asked. A row with no source is from an older build, where the only
     *                        way was the search button.
     * @param searchSessionId Set when this trip was loaded off the back of a stop the
     *                        rider had just searched for, which is what closes the search
     *                        funnel: [StopSelectedEvent] only proves a stop was picked,
     *                        this proves the rider reached departure times. Null when the
     *                        trip was loaded from a saved card, a recent, a map pick or a
     *                        home label - no search preceded it, so attributing one would
     *                        be wrong.
     */
    data class LoadTimeTableClickEvent(
        val fromStopId: String,
        val toStopId: String,
        val source: Source,
        val searchSessionId: String? = null,
    ) : AnalyticsEvent(
        name = "load_timetable_click",
        rawProperties = buildMap {
            put(PROP_FROM_STOP_ID, fromStopId)
            put(PROP_TO_STOP_ID, toStopId)
            put(PROP_SOURCE, source.value)
            searchSessionId?.let { put(PROP_SEARCH_SESSION_ID, it) }
        },
    ) {
        enum class Source(val value: String) {
            /** The go button on Search Stop. */
            SEARCH_STOP(VALUE_SEARCH_STOP),

            /** A set label, such as Home or Work, tapped on the home screen. */
            LABEL_CHIP("label_chip"),
        }
    }

    /**
     * User taps Retry after an API/load failure. Unified across surfaces to stay within the
     * Firebase 500-event budget: [source] identifies where the retry happened rather than
     * minting a per-screen event.
     */
    data class RetryApiEvent(val source: Source) :
        AnalyticsEvent(
            name = "retry_api",
            rawProperties = mapOf(PROP_SOURCE to source.value),
        ) {
        enum class Source(val value: String) {
            TIMETABLE("timetable"),
        }
    }

    data object SettingsClickEvent : AnalyticsEvent(name = "settings_click")

    data object FromFieldClickEvent : AnalyticsEvent(name = "from_field_click")

    /**
     * The rider tapped the home screen's one search bar. A row with no source is from an older build, where
     * this was a tap on the To field beside a From field.
     */
    data object ToFieldClickEvent : AnalyticsEvent(
        name = "to_field_click",
        rawProperties = mapOf(PROP_SOURCE to "home_search_bar"),
    )

    /**
     * Fired when the user reorders a saved-trip card by drag-and-drop in edit mode.
     * Use to measure whether reorder is actually used and how. Specifically:
     *  - "What % of users with saved trips ever reorder?" → distinct user count.
     *  - "Are users mostly promoting trips to the top, or shuffling middle slots?"
     *    → distribution of [newIndex], filter [newIndex] = 0.
     *  - "Does reorder usage scale with list size?" → bucket on [totalCount].
     *  - "Which trips get reordered most often?" → group by [PROP_FROM_STOP_ID]
     *    + [PROP_TO_STOP_ID]; can be joined with [SavedTripCardClickEvent].
     *
     * @param fromStopId    NSW Transport stop ID for the trip's origin — anchors
     *                      the moved card to a specific saved trip.
     * @param toStopId      Stop ID for the trip's destination.
     * @param previousIndex Position the card was at before the move.
     * @param newIndex      Position the card landed at after the move.
     * @param totalCount    Number of saved trips in the list at the time of the
     *                      reorder. Lets us split "casual user with 2 cards"
     *                      from "power user with 8".
     */
    data class SavedTripCardReorderedEvent(
        val fromStopId: String,
        val toStopId: String,
        val previousIndex: Int,
        val newIndex: Int,
        val totalCount: Int,
    ) : AnalyticsEvent(
        name = "saved_trip_card_reordered",
        rawProperties = mapOf(
            PROP_FROM_STOP_ID to fromStopId,
            PROP_TO_STOP_ID to toStopId,
            PROP_PREVIOUS_INDEX to previousIndex,
            PROP_NEW_INDEX to newIndex,
            PROP_TOTAL_COUNT to totalCount,
        ),
    )

    // endregion

    // region SearchStop

    /**
     * @param stopId               Transit stop ids are sent as-is. An address/POI id is
     *                             replaced by a short stable hash by
     *                             [AnalyticsParamSanitizer]: the raw EFA id embeds the
     *                             street and suburb as text, and at 120+ characters
     *                             Firebase dropped the parameter outright, which made
     *                             every address selection look like it carried no stop.
     * @param searchSessionId      Joins the selection to its [SearchStopQuery] firings.
     *                             Null when the selection had no live query (recents,
     *                             empty-state stops, map picks).
     * @param displayedLocalCount  Bucketed count of local results on screen at
     *                             selection time; null without a live query.
     * @param displayedAddressCount Same for the address/POI section. Together these
     *                             answer "how many options were showing when the user
     *                             picked" without carrying any query text.
     * @param resultIndex          Zero-based row the picked result was sitting at inside
     *                             its own section; [locationKind] says which section that
     *                             is. This is the ranking-quality signal: the counts say
     *                             fifty rows were showing, only this says the rider had to
     *                             scroll to number nine to find what they meant. Sent raw
     *                             rather than bucketed because first-versus-second is the
     *                             whole question, and a number adds no string cardinality.
     *                             Null without a live query.
     */
    data class StopSelectedEvent(
        val stopId: String,
        val isRecentSearch: Boolean = false,
        val locationKind: LocationKind = LocationKind.TRANSIT_STOP,
        val addressType: AddressType? = null,
        val searchSessionId: String? = null,
        val displayedLocalCount: CountBucket? = null,
        val displayedAddressCount: CountBucket? = null,
        val resultIndex: Int? = null,
    ) : AnalyticsEvent(
        name = "stop_selected",
        rawProperties = buildMap {
            put(PROP_STOP_ID, stopId)
            put("isRecentSearch", isRecentSearch)
            put("locationKind", locationKind.value)
            addressType?.let { put("addressType", it.value) }
            searchSessionId?.let { put(PROP_SEARCH_SESSION_ID, it) }
            displayedLocalCount?.let { put("displayedLocalCount", it.value) }
            displayedAddressCount?.let { put("displayedAddressCount", it.value) }
            resultIndex?.let { put("resultIndex", it) }
        },
    ) {
        /** Bounded so dashboards group cleanly; raw counts add cardinality without
         * answering anything the buckets can't. */
        enum class CountBucket(val value: String) {
            ZERO("0"),
            ONE_TO_THREE("1_3"),
            FOUR_TO_TEN("4_10"),
            ELEVEN_PLUS("11_plus"),
            ;

            companion object {
                private const val MAX_ONE_TO_THREE = 3
                private const val MAX_FOUR_TO_TEN = 10

                fun from(count: Int): CountBucket = when {
                    count <= 0 -> ZERO
                    count <= MAX_ONE_TO_THREE -> ONE_TO_THREE
                    count <= MAX_FOUR_TO_TEN -> FOUR_TO_TEN
                    else -> ELEVEN_PLUS
                }
            }
        }

        /** Mirrors `StopItem.LocationKind` (feature/trip-planner/state) - redefined here
         * so `core/analytics` doesn't depend on a feature-layer model. Map at the call
         * site instead of adding a cross-module dependency. */
        enum class LocationKind(val value: String) {
            TRANSIT_STOP("transit_stop"),
            ADDRESS("address"),
        }

        /** Allowlisted NSW `stop_finder` location types - never pass the raw API string
         * through; anything not in this set folds to [UNKNOWN]. Values match the
         * existing UI mapping in `AddressSearchListItem.kt`'s `addressTypeLabel`. */
        enum class AddressType(val value: String) {
            SINGLEHOUSE("singlehouse"),
            STREET("street"),
            POI("poi"),
            UNKNOWN("unknown"),
            ;

            companion object {
                fun from(rawType: String?): AddressType =
                    entries.find { it.value == rawType } ?: UNKNOWN
            }
        }
    }

    /**
     * Fired when a settled search query finishes resolving.
     *
     * [maskedQuery] carries what the rider typed, with every digit replaced by `#`. The
     * privacy policy discloses the collection and promises the masking; callers must
     * resolve it through `SearchQueryAnalyticsRedaction.maskedQueryOrNull` rather than
     * passing the raw query, because analytics is sent straight to Firebase and there is
     * no later point at which a house number could be removed. It lands in the same
     * "query" property historical dashboards already read - rows before 1.27 hold only
     * the queries that found nothing anywhere.
     *
     * @param queryLength     Character count of the typed query - shape signal, no text.
     * @param searchSessionId Random ID joining this event to [StopSelectedEvent], so funnels
     *                        work without query text. **It is minted on every query change,
     *                        not once per search.** Only the firing that survives the
     *                        analytics quiet period reports one, so on current builds there
     *                        is one id per reported search. That was not always true:
     *                        before the per-burst change every keystroke both minted an id
     *                        and fired, so on older rows grouping by this counts keystrokes,
     *                        not searches. Reading it as "one search" across a typing burst
     *                        is what turned prefixes into an apparent bucket of failed
     *                        searches - see docs/learning/2026-09-05-a-bucket-that-was-mostly-typing.md.
     * @param resultsCount    Result count on success.
     * @param isError         True when the search pipeline threw.
     * @param maskedQuery     Typed text with digits masked; null when nothing was typed\n     *                        or the query was too long to send.
     * @param resultSource    Which pipeline resolved: local stop search or the remote
     *                        NSW address/POI pipeline. One firing per pipeline per
     *                        settled query; join on [searchSessionId].
     * @param localResultsCount On-device stop matches for this query. Sent on the
     *                        address firing, where [resultsCount] is the address count -
     *                        it scores the address gate directly instead of needing a
     *                        [searchSessionId] join back to the local firing.
     * @param addressSearchGate What the address pipeline decided for this query. Sent on
     *                        the local firing, which fires for every settled query - so
     *                        this is the only record of address calls that were *not*
     *                        made. Without it a threshold can only be tuned by guesswork,
     *                        because suppressed calls leave no other trace.
     * @param queryHasDigit   Whether the typed query contains a digit - a house number is
     *                        the cheapest address signal there is. A bool, never the text.
     */
    data class SearchStopQuery(
        val queryLength: Int,
        val searchSessionId: String,
        val resultsCount: Int? = null,
        val isError: Boolean = false,
        val maskedQuery: String? = null,
        val resultSource: ResultSource = ResultSource.LOCAL,
        val localResultsCount: Int? = null,
        val addressSearchGate: AddressGate? = null,
        val queryHasDigit: Boolean? = null,
    ) : AnalyticsEvent(
        name = "search_stop_query",
        rawProperties = buildMap {
            put("queryLength", queryLength)
            put(PROP_SEARCH_SESSION_ID, searchSessionId)
            put("resultSource", resultSource.value)
            if (isError) {
                put("isError", isError)
            } else if (resultsCount != null) {
                put("resultsCount", resultsCount)
            }
            maskedQuery?.let { put("query", it) }
            localResultsCount?.let { put("localResultsCount", it) }
            addressSearchGate?.let { put("addressSearchGate", it.name) }
            queryHasDigit?.let { put("queryHasDigit", it) }
        },
    ) {
        enum class ResultSource(val value: String) {
            LOCAL("local"),
            ADDRESS("address"),
        }

        /**
         * Address-pipeline outcome for a settled query. Mirrors `AddressSearchGate` in
         * `:feature:trip-planner:ui`. Reported by `.name`, so the values are stable
         * SCREAMING_CASE strings rather than an object's `toString()`.
         *
         * `STOPS_ALREADY_SUFFICIENT` and `CACHE_HIT` were emitted briefly and then
         * removed with the stop-count gate and the result cache; historical rows may
         * still carry them.
         */
        enum class AddressGate {
            DISABLED,
            BLANK,
            BELOW_THRESHOLD,
            ELIGIBLE,
        }
    }

    data class ClearRecentSearchClickEvent(
        val recentSearchCount: Int,
    ) : AnalyticsEvent(
        name = "clear_recent_search_stops",
        rawProperties = mapOf(
            "recentSearchCount" to recentSearchCount,
        ),
    )

    // endregion

    // region StopLabels

    /**
     * Bounded classification of a label. Raw label names never leave the device:
     * a custom label ("Mum's", "Gym") plus a pinned stop can identify a person or
     * place, and the privacy policy promises analytics hold no PII.
     */
    enum class StopLabelKind(val value: String) {
        PROTECTED_DEFAULT("protected_default"),
        CUSTOM("custom"),
    }

    /** Which row kind hosted a label create/assign action. Registered values -
     * `address_result` is reserved for when address rows gain label support. */
    enum class StopLabelSurface(val value: String) {
        SEARCH_RESULT("search_result"),
        RECENT("recent"),
        EMPTY_STATE("empty_state"),
        ADDRESS_RESULT("address_result"),
        MAP_CARD("map_card"),

        /** A label set from its own chip on the home screen. */
        HOME_CHIP("home_chip"),
    }

    /** How many labels the user has, bucketed - splits casual (1-2) from power users. */
    enum class StopLabelCountBucket(val value: String) {
        ONE("1"),
        TWO("2"),
        THREE_TO_FIVE("3_5"),
        SIX_PLUS("6_plus"),
        ;

        companion object {
            private const val MAX_THREE_TO_FIVE = 5

            fun from(count: Int): StopLabelCountBucket = when {
                count <= 1 -> ONE
                count == 2 -> TWO
                count <= MAX_THREE_TO_FIVE -> THREE_TO_FIVE
                else -> SIX_PLUS
            }
        }
    }

    /**
     * Fired when a new custom stop label is successfully persisted.
     *
     * Aggregations this enables:
     *  - "What % of users ever create a custom label?" - distinct user count on event name.
     *  - "Where do users create labels?" - group by [creationSurface].
     *  - "Are power users emerging?" - group by [labelCountBucket].
     *
     * Historical rows (before 2026-07-15) instead carried raw `labelName`/`emoji` and a
     * raw `totalLabelsCountAfter` int; treat missing new params as the pre-redesign era.
     *
     * @param creationSurface  Row kind whose "+ New label" chip opened the create sheet.
     * @param labelCountBucket Total labels the user has *after* this creation, bucketed.
     */
    data class StopLabelCreatedEvent(
        val creationSurface: StopLabelSurface,
        val labelCountBucket: StopLabelCountBucket,
    ) : AnalyticsEvent(
        name = "stop_label_created",
        rawProperties = mapOf(
            "creationSurface" to creationSurface.value,
            "labelCountBucket" to labelCountBucket.value,
        ),
    )

    /**
     * Fired when the user pins a location to a label - the core "label is being used"
     * signal. This is the moment a label transitions from empty to actionable.
     *
     * Aggregations this enables:
     *  - "Which surface converts: search result, recent, or empty-state?" - group by
     *    [assignmentSurface].
     *  - "Do users create a label at the moment of assignment or fill Home/Work?" -
     *    group by [assignmentMode].
     *  - "Are users replacing existing pins or filling empty slots?" - filter
     *    [isReassignment].
     *  - "Does the protected Home label behave differently?" - filter [labelKind].
     *
     * Historical rows (before 2026-07-15) carried raw `labelName`/`stopId`/`stopName`
     * and a `source` param whose values (`choose_mode`, `star_sheet`) refer to deleted
     * v2/v3 flows - do not reinterpret them as the new surfaces.
     *
     * @param assignmentSurface Row kind hosting the assign action.
     * @param assignmentMode    [AssignmentMode.NEW_LABEL] when the assignment
     *                          immediately follows the New Label sheet, else
     *                          [AssignmentMode.EXISTING_LABEL].
     * @param locationKind      Transit stop or address/POI being pinned.
     * @param labelKind         Protected default (Home) vs custom label.
     * @param isReassignment    `true` if the label already had a different stop pinned.
     */
    data class StopLabelStopAssignedEvent(
        val assignmentSurface: StopLabelSurface,
        val assignmentMode: AssignmentMode,
        val locationKind: StopSelectedEvent.LocationKind,
        val labelKind: StopLabelKind,
        val isReassignment: Boolean,
    ) : AnalyticsEvent(
        name = "stop_label_stop_assigned",
        rawProperties = mapOf(
            "assignmentSurface" to assignmentSurface.value,
            "assignmentMode" to assignmentMode.value,
            "locationKind" to locationKind.value,
            PROP_LABEL_KIND to labelKind.value,
            "isReassignment" to isReassignment,
        ),
    ) {
        enum class AssignmentMode(val value: String) {
            EXISTING_LABEL("existing_label"),
            NEW_LABEL("new_label"),
        }
    }

    /**
     * Fired when the user either deletes a label entirely or clears the stop attached
     * to it. One event with the [action] discriminator answers the unified
     * "label cleanup behaviour" question without joining two streams.
     *
     * Aggregations this enables:
     *  - "Are users removing labels or just clearing them?" - group by [action].
     *  - "Are users deleting labels they never filled?" - filter [action] = DELETE,
     *    [hadStop] = false.
     *
     * Note: protected Home label deletions are silently no-op'd by the handler, so this
     * event does not fire for them - keeps the data clean from defensive UI calls.
     * Historical rows (before 2026-07-15) carried a raw `labelName`.
     *
     * @param action    [Action.DELETE] when the entire label is removed,
     *                  [Action.CLEAR] when only the stop is unlinked.
     * @param hadStop   Whether the label had a stop attached at the moment of removal.
     * @param labelKind Protected default (Home) vs custom label.
     */
    data class StopLabelRemovedEvent(
        val action: Action,
        val hadStop: Boolean,
        val labelKind: StopLabelKind,
    ) : AnalyticsEvent(
        name = "stop_label_removed",
        rawProperties = mapOf(
            PROP_ACTION to action.value,
            "hadStop" to hadStop,
            PROP_LABEL_KIND to labelKind.value,
            PROP_SURFACE to SURFACE_MANAGE_LABELS,
        ),
    ) {
        enum class Action(val value: String) {
            DELETE("delete"),
            CLEAR("clear"),
        }
    }

    /**
     * Fired once per completed drag in Manage Labels whose final order differs from
     * the starting order - never per intermediate swap, so one long drag is one event.
     *
     * Aggregations this enables:
     *  - "Are stop labels actually being reordered, or do users leave Home/Work in
     *    the seeded order?" - presence/count of this event.
     *  - "Are users moving the protected Home label around?" - filter [labelKind].
     *  - "Promotion vs shuffle behaviour" - [moveDistanceBucket] distribution.
     *
     * Historical rows (before 2026-07-15) fired once per swap mid-drag with raw
     * `labelName`/`previousIndex`/`newIndex`/`totalCount` - counts from that era are
     * inflated and not comparable.
     *
     * @param labelKind          Protected default (Home) vs custom label.
     * @param moveDistanceBucket How far the label travelled, bucketed.
     * @param setLabelCountBucket How many set (draggable) labels existed at drag time.
     */
    data class StopLabelReorderedEvent(
        val labelKind: StopLabelKind,
        val moveDistanceBucket: MoveDistanceBucket,
        val setLabelCountBucket: StopLabelCountBucket,
    ) : AnalyticsEvent(
        name = "stop_label_reordered",
        rawProperties = mapOf(
            PROP_LABEL_KIND to labelKind.value,
            "moveDistanceBucket" to moveDistanceBucket.value,
            "setLabelCountBucket" to setLabelCountBucket.value,
            PROP_SURFACE to SURFACE_MANAGE_LABELS,
        ),
    ) {
        enum class MoveDistanceBucket(val value: String) {
            ONE("1"),
            TWO_TO_THREE("2_3"),
            FOUR_PLUS("4_plus"),
            ;

            companion object {
                private const val MAX_TWO_TO_THREE = 3

                fun from(distance: Int): MoveDistanceBucket = when {
                    distance <= 1 -> ONE
                    distance <= MAX_TWO_TO_THREE -> TWO_TO_THREE
                    else -> FOUR_PLUS
                }
            }
        }
    }

    // endregion

    // region Theme

    /**
     * The rider chose a colour theme, from either screen that offers the choice.
     *
     * @param themeId The theme's number as text.
     * @param source The screen the choice was made on: `intro` at the finish press of the Intro, `settings` on the
     *   Settings theme screen. Builds from before this param carry none, which reads as unknown, never as either.
     */
    data class ThemeSelectedEvent(val themeId: String, val source: Source) : AnalyticsEvent(
        name = "theme_selected",
        rawProperties = mapOf(PROP_THEME_ID to themeId, PROP_SOURCE to source.value),
    ) {
        enum class Source(val value: String) {
            INTRO(VALUE_INTRO),
            SETTINGS(VALUE_SETTINGS),
        }
    }

    // endregion

    // region PlanTripScreen / DateTimeSelection Screen

    data object ResetTimeClickEvent : AnalyticsEvent("reset_time_click")

    // endregion

    // region TimeTable Screen

    data class ReverseTimeTableClickEvent(val fromStopId: String, val toStopId: String) :
        AnalyticsEvent(
            name = "reverse_time_table_click",
            rawProperties = mapOf(PROP_FROM_STOP_ID to fromStopId, PROP_TO_STOP_ID to toStopId),
        )

    /**
     * @param source Where the save was triggered from: [SOURCE_STAR] for the
     * title-bar star button, [SOURCE_PROMPT] for the "Save this trip?" prompt,
     * [SOURCE_INTRO] for the first trip step of the Intro.
     * Historical events (pre-prompt) carry no `source` — treat null as star.
     */
    data class SaveTripClickEvent(
        val fromStopId: String,
        val toStopId: String,
        val source: String = SOURCE_STAR,
    ) : AnalyticsEvent(
        name = "save_trip_click",
        rawProperties = mapOf(
            PROP_FROM_STOP_ID to fromStopId,
            PROP_TO_STOP_ID to toStopId,
            PROP_SOURCE to source,
        ),
    ) {
        companion object {
            const val SOURCE_STAR = "star"
            const val SOURCE_PROMPT = "prompt"
            const val SOURCE_INTRO = VALUE_INTRO
        }
    }

    /**
     * "Save this trip?" prompt shown on the timetable after loading an unsaved
     * origin-destination pair (the aha-moment save nudge).
     *
     * Fires when the prompt actually composes, not when it becomes eligible. The
     * prompt is an item in the timetable list, so it can sit in state without ever
     * being scrolled to; earlier rows counted eligibility and therefore over-count
     * what riders saw. Rates measured across that boundary are not comparable -
     * the denominator changes meaning from "eligible" to "seen".
     *
     * @param variant `plain` for the simple save prompt; `commute` for the
     * Home/Work label-assigning variant.
     */
    data class SaveTripPromptShownEvent(val variant: String) : AnalyticsEvent(
        name = "save_trip_prompt_shown",
        rawProperties = mapOf(PROP_VARIANT to variant),
    ) {
        companion object {
            const val VARIANT_PLAIN = "plain"
        }
    }

    /**
     * User acted on the "Save this trip?" prompt. One event for both outcomes
     * (accept and dismiss) to stay within the Firebase 500-event budget.
     *
     * Every way the prompt can end now fires this event with a [reason], so
     * "ignored" stops being inferred from a missing row. The four endings need
     * different fixes and used to be one bucket: a rider who consciously moved on,
     * one who saved with the star instead, one who left the screen, and one whose
     * prompt was replaced by a different trip.
     *
     * Rows before this shipped carry no `reason` and are all explicit dismissals
     * (the only ending that fired an event then) - do not read a missing `reason`
     * as "unknown".
     *
     * @param accepted true when the user tapped Save, false for every other ending.
     * @param reason Which ending this was. Null only on historic rows and on
     * accepts.
     * @param dismissCount Total explicit dismissals for this origin-destination
     * pair including this one - the prompt stops appearing for the pair at 2.
     * Always 0 when [accepted] is true, and 0 for non-explicit endings: they are
     * not refusals and deliberately do not count towards that limit.
     */
    data class SaveTripPromptActionEvent(
        val accepted: Boolean,
        val variant: String,
        val dismissCount: Int = 0,
        val reason: DismissReason? = null,
    ) : AnalyticsEvent(
        name = "save_trip_prompt_action",
        rawProperties = buildMap {
            put("accepted", accepted)
            put(PROP_VARIANT, variant)
            put("dismissCount", dismissCount)
            reason?.let { put("reason", it.value) }
        },
    ) {
        enum class DismissReason(val value: String) {
            /** Rider tapped "Not now" - the only ending that is a real refusal. */
            EXPLICIT("explicit"),

            /** Rider saved with the star instead, which makes the prompt redundant. */
            SUPERSEDED("superseded"),

            /** Rider left the timetable with the prompt still on screen. */
            NAVIGATED_AWAY("navigated_away"),

            /** A different trip loaded underneath the prompt and took it away. */
            REPLACED("replaced"),
        }
    }

    // region Device window

    /**
     * The window the app actually got, reported once per launch from composition.
     *
     * Not folded into [AppStart]: that fires before the UI composes, when no window
     * exists yet. Not derivable from `deviceModel` either - a foldable used entirely on
     * its cover display is a phone in every way that matters to layout, and the model
     * string cannot tell the two apart.
     *
     * Raw dp travels alongside the classes deliberately, so buckets can be re-cut later
     * against history instead of waiting for a release. All values are bare primitives:
     * ints, and enum names as strings.
     *
     * @param widthDp           Window width. Not the physical screen: on a tablet running
     *                          split-screen this is the slice the app got, which is the
     *                          thing layout responds to.
     * @param heightDp          Window height.
     * @param smallestWidthDp   Smaller of the two, so it survives rotation. The
     *                          conventional tablet signal sits at 600.
     * @param widthSizeClass    On the app's own breakpoint axis, the same one
     *                          `AdaptiveLayoutInfo` drives layout from, so reporting and
     *                          behaviour cannot drift apart.
     * @param heightSizeClass   Catches phones in landscape, where height is what is scarce.
     * @param orientation       `PORTRAIT` / `LANDSCAPE`.
     * @param formFactor        The app's own bucket: `PHONE`, `TABLET`, `FOLDABLE_OPEN`.
     * @param paneMode          Whether the layout is showing one pane or two.
     * @param foldState         `NONE` when not a foldable or the platform cannot tell -
     *                          always sent, never omitted, including on iOS where it is
     *                          `NONE` forever.
     * @param foldOrientation   Book-style vs flip-style; only meaningful when
     *                          [foldState] is not `NONE`.
     */
    data class DeviceWindowEvent(
        val widthDp: Int,
        val heightDp: Int,
        val smallestWidthDp: Int,
        val widthSizeClass: String,
        val heightSizeClass: String,
        val orientation: String,
        val formFactor: String,
        val paneMode: String,
        val foldState: String,
        val foldOrientation: String,
    ) : AnalyticsEvent(
        name = "device_window",
        rawProperties = mapOf(
            "widthDp" to widthDp,
            "heightDp" to heightDp,
            "smallestWidthDp" to smallestWidthDp,
            "widthSizeClass" to widthSizeClass,
            "heightSizeClass" to heightSizeClass,
            "orientation" to orientation,
            "formFactor" to formFactor,
            PROP_PANE_MODE to paneMode,
            "foldState" to foldState,
            "foldOrientation" to foldOrientation,
        ),
    )

    /**
     * A settled change of width class, fold state or pane mode while the app is open.
     *
     * This is the event that carries the insight the launch event cannot: that a rider
     * *unfolded the device to look at KRAIL*, on a known screen, and whether the layout
     * answered by opening a second pane. Rotation on an ordinary phone lands here too.
     *
     * Fires on the settled state only. An unfold or a drag-resize emits a stream of
     * intermediate sizes; those are debounced and compared against the last reported
     * classes, and nothing is sent when the classes come out unchanged.
     *
     * @param fromWidthClass  Width class before the change.
     * @param toWidthClass    Width class after it. Equal to [fromWidthClass] when the
     *                        transition was a fold or pane change alone.
     * @param fromFoldState   Fold state before the change.
     * @param toFoldState     Fold state after it.
     * @param fromPaneMode    Pane mode before the change.
     * @param toPaneMode      Pane mode after it. `SINGLE` while the width grew means a
     *                        window the layout declined to use - worth knowing before
     *                        building more of it.
     * @param screen          Screen the rider was on, as an [AnalyticsScreen] name, so it
     *                        joins to `view_screen` without a second vocabulary.
     */
    data class DeviceWindowChangedEvent(
        val fromWidthClass: String,
        val toWidthClass: String,
        val fromFoldState: String,
        val toFoldState: String,
        val fromPaneMode: String,
        val toPaneMode: String,
        val screen: String,
    ) : AnalyticsEvent(
        name = "device_window_changed",
        rawProperties = mapOf(
            "fromWidthClass" to fromWidthClass,
            "toWidthClass" to toWidthClass,
            "fromFoldState" to fromFoldState,
            "toFoldState" to toFoldState,
            "fromPaneMode" to fromPaneMode,
            "toPaneMode" to toPaneMode,
            "screen" to screen,
        ),
    )

    // endregion

    data class PlanTripClickEvent(val fromStopId: String, val toStopId: String) : AnalyticsEvent(
        name = "plan_trip_click",
        rawProperties = mapOf(PROP_FROM_STOP_ID to fromStopId, PROP_TO_STOP_ID to toStopId),
    )

    data class ModeClickEvent(
        val fromStopId: String,
        val toStopId: String,
        val displayModeSelectionRow: Boolean,
    ) : AnalyticsEvent(
        name = "mode_click",
        rawProperties = mapOf(
            PROP_FROM_STOP_ID to fromStopId,
            PROP_TO_STOP_ID to toStopId,
            "displayModeSelectionRow" to displayModeSelectionRow,
        ),
    )

    data class ModeSelectionDoneEvent(
        val fromStopId: String,
        val toStopId: String,
        val unselectedProductClasses: Set<Int>,
    ) : AnalyticsEvent(
        name = "mode_selection_done",
        rawProperties = mapOf(
            PROP_FROM_STOP_ID to fromStopId,
            PROP_TO_STOP_ID to toStopId,
            "unselected" to unselectedProductClasses.toString(),
        ),
    )

    data class DateTimeSelectEvent(
        val dayOfWeek: String,
        val time: String,
        val journeyOption: String,
        // User clicked on reset button and then selected the time
        val isReset: Boolean = false,
    ) : AnalyticsEvent(
        name = "date_time_select",
        rawProperties = mapOf(
            "dayOfWeek" to dayOfWeek,
            "time" to time,
            "journeyOption" to journeyOption,
            "isReset" to isReset,
        ),
    )

    /**
     * Fired when the user taps the "Share with Friend" button on an expanded journey card.
     *
     * All values are pre-formatted by the caller using typed objects (e.g. [kotlin.time.Instant],
     * [kotlin.time.Duration]) so the format is guaranteed — no raw display strings are accepted.
     *
     * @param transportModes Comma-separated transport mode names (e.g. `"Train,Bus"`).
     * @param lines          Comma-separated line identifiers in journey order (e.g. `"T1,700"`).
     * @param legCount       Total number of legs in the journey.
     * @param totalTravelTime Duration formatted as `"30 mins"` or `"1h 5m"` — derived from
     *                        `Duration.toFormattedDurationTimeString()`.
     * @param originTime     Departure time formatted as `"8:25 AM"` (12-hour, uppercase AM/PM) —
     *                       derived from `Instant → toLocalDateTime(AEST) → toHHMM()`.
     * @param isPastDeparture `true` when the departure had already passed at share time.
     */
    data class ShareJourneyClickEvent(
        val transportModes: String,
        val lines: String,
        val legCount: Int,
        val totalTravelTime: String,
        val originTime: String,
        val isPastDeparture: Boolean,
    ) : AnalyticsEvent(
        name = "share_journey_click",
        rawProperties = mapOf(
            PROP_TRANSPORT_MODES to transportModes,
            "lines" to lines,
            PROP_LEG_COUNT to legCount,
            "totalTravelTime" to totalTravelTime,
            "originTime" to originTime,
            "isPastDeparture" to isPastDeparture,
        ),
    )

    /**
     * @param transportModes Sorted comma-separated product-class integers of modes in this journey
     *                       (e.g. "1,5" = Train + Bus).
     * @param crowding       What seat data the first service boarded had: [CROWDING_CARS] (a level per
     *                       carriage), [CROWDING_LEVEL] (one level for the whole service) or
     *                       [CROWDING_NONE].
     * @param seatLevel      That service's level, `seats`, `few` or `standing`. Omitted when there is none.
     * @param seatTip        True when the card carried the "Want a seat?" tip.
     */
    data class JourneyCardToggleEvent(
        val expanded: Boolean,
        val hasStarted: Boolean,
        val legCount: Int,
        val transportModes: String,
        val crowding: String = CROWDING_NONE,
        val seatLevel: String? = null,
        val seatTip: Boolean = false,
    ) : AnalyticsEvent(
        name = "journey_card_toggle",
        rawProperties = mutableMapOf<String, Any>(
            "expanded" to expanded,
            "hasStarted" to hasStarted,
            PROP_LEG_COUNT to legCount,
            PROP_TRANSPORT_MODES to transportModes,
            "crowding" to crowding,
            "seatTip" to seatTip,
        ).apply {
            seatLevel?.let { put("seatLevel", it) }
        },
    ) {
        companion object {
            const val CROWDING_CARS = "cars"
            const val CROWDING_LEVEL = "level"
            const val CROWDING_NONE = "none"
        }
    }

    /**
     * Fired when the user taps a transport leg row inside an expanded journey card.
     *
     * @param expanded      true = stops list opened, false = collapsed.
     * @param transportMode Human-readable transport mode name (e.g. "Train", "Bus", "Ferry").
     * @param lineName      Line identifier displayed on the leg badge (e.g. "T1", "700", "F2").
     */
    data class JourneyLegClickEvent(
        val expanded: Boolean,
        val transportMode: String,
        val lineName: String,
    ) : AnalyticsEvent(
        name = "journey_leg_click",
        rawProperties = mapOf(
            "expanded" to expanded,
            PROP_TRANSPORT_MODE to transportMode,
            "lineName" to lineName,
        ),
    )

    data class JourneyAlertClickEvent(val fromStopId: String, val toStopId: String) :
        AnalyticsEvent(
            name = "journey_alert_click",
            rawProperties = mapOf(PROP_FROM_STOP_ID to fromStopId, PROP_TO_STOP_ID to toStopId),
        )

    /**
     * The on-device AI summary card atop the Service Alerts sheet, gated by the
     * `alert_summary_enabled` Remote Config flag. One `{feature}_status(action)` event rather
     * than one name per outcome, same convention as `dep_board_status`.
     *
     * Fires only once a summary was actually attempted: the flag being off and the device being
     * unable to run the model fire nothing. Device capability is already on `app_start` as
     * `aiCapability`, so repeating it on every sheet open would only add rows.
     *
     * Carries no alert text and no summary text, by design.
     *
     * `shown` fires only after the fixed minimum loading beat, so a vote rate is votes over
     * attempts that got past the beat, not over sheet opens.
     *
     * @param action `shown` (card resolved with a summary), `failed` (the model was available
     * but every alert came back empty), `upvote` or `downvote` (the rider's one vote).
     * @param alertSetKey hash of the sorted heading+message of every alert in the set. There is
     * no server-provided alert id, so this is the only way to join a vote to its `shown` row.
     * It is a 32-bit hash: join on the install id plus this key, never on the key alone, and
     * never treat it as a global alert id.
     * @param alertCount how many alerts the card covered.
     * @param summarizedCount on `shown` only: how many of those alerts produced a summary. Below
     * [alertCount] means a partial card rendered.
     * @param generateMs on `shown` and `failed` only: how long the model calls took, raw, before
     * the fixed minimum loading beat. Not bucketed, for the same reason as `extractMs`.
     */
    data class AlertSummaryStatusEvent(
        val action: Action,
        val alertSetKey: String,
        val alertCount: Int,
        val summarizedCount: Int? = null,
        val generateMs: Long? = null,
    ) : AnalyticsEvent(
        name = "alert_summary_status",
        rawProperties = buildMap {
            put(PROP_ACTION, action.value)
            put("alertSetKey", alertSetKey)
            put("alertCount", alertCount)
            summarizedCount?.let { put("summarizedCount", it) }
            generateMs?.let { put("generateMs", it) }
        },
    ) {
        enum class Action(val value: String) {
            SHOWN(VALUE_SHOWN),
            FAILED(VALUE_FAILED),
            UPVOTE("upvote"),
            DOWNVOTE("downvote"),
        }
    }

    /**
     * The service disruption banner above the timetable results, which appears when a line the rider
     * would use is out of service. One `{feature}_status(action)` event, same convention as
     * `alert_summary_status` and `dep_board_status`. Expanding the banner and tapping "More info" are
     * not here: the banner is an info tile, so they ride `info_tile_interaction` with
     * `key = disruption_metro`.
     *
     * `shown` fires from composition, once per alert and trip per screen, so it counts banners riders
     * could see rather than banners resolved into state. Carries no alert text.
     *
     * No new param names: every one is already used by another event.
     *
     * @param action `shown`, or `error` when the alerts feed could not be read for a metro trip (once per
     * screen).
     * @param transportMode the mode whose alert this is, `metro` today.
     * @param reason on `shown` only: `mode_missing` (the planner returned no metro at all) or
     * `replacement_bus` (the alert says buses replace the line and the results contain a bus leg).
     * `replacement_bus` is the looser signal, so its share is the false-positive watch.
     * @param visibleJourneyCount on `shown` only: journeys on screen when the banner appeared.
     */
    data class DisruptionStatusEvent(
        val action: Action,
        val transportMode: String,
        val fromStopId: String,
        val toStopId: String,
        val reason: String? = null,
        val visibleJourneyCount: Int? = null,
    ) : AnalyticsEvent(
        name = "disruption_status",
        rawProperties = buildMap {
            put(PROP_ACTION, action.value)
            put(PROP_TRANSPORT_MODE, transportMode)
            put(PROP_FROM_STOP_ID, fromStopId)
            put(PROP_TO_STOP_ID, toStopId)
            reason?.let { put(PROP_REASON, it) }
            visibleJourneyCount?.let { put(PROP_VISIBLE_JOURNEY_COUNT, it) }
        },
    ) {
        enum class Action(val value: String) {
            SHOWN(VALUE_SHOWN),
            ERROR("error"),
        }

        companion object {
            const val REASON_MODE_MISSING = "mode_missing"
            const val REASON_REPLACEMENT_BUS = "replacement_bus"

            /** No result was by train only and the planner's next train leaves after the last one shown. */
            const val REASON_NEXT_TRAIN = "next_train"
        }
    }

    /**
     * Fired when the user taps either affordance on a stop row in the timetable
     * sticky header: the stop name (opens leg-scoped stop search, "Change
     * origin" / "Change destination") or the departures icon (opens the
     * departure-board sheet). One event, split by [action] — same surface and
     * identical params, so a second event name would only burn a slot of the
     * Firebase 500-event budget and force dashboards to UNION two names to
     * trace the departures sheet across the A3 change.
     *
     * The single most useful field is [isOrigin]: it answers
     * "are users more curious about where they're leaving from, or where they're
     * going to?". Combined with [PROP_FROM_STOP_ID] / [PROP_TO_STOP_ID] (which
     * anchor to the same trip referenced by [LoadTimeTableClickEvent] and
     * [PlanTripClickEvent]) the dashboard can also answer
     * "of users who plan a trip, what % drill into stop details before boarding?".
     *
     * @param stopId        The stop the user tapped.
     * @param stopName      Human-readable stop name for that tap.
     * @param isOrigin      `true` if the tapped label was the trip origin,
     *                      `false` if it was the destination.
     * @param tripFromStopId Origin of the trip the click happened inside —
     *                       always present, even when [isOrigin] is true (so
     *                       a single dashboard query can join on the trip pair
     *                       without re-deriving it from [stopId]).
     * @param tripToStopId   Destination of the trip the click happened inside.
     * @param action        What the tap did. Historical events (pre stop-edit)
     *                      carry no `action` and were departures-sheet opens,
     *                      so the sheet's full usage timeline is
     *                      `action IS NULL OR action = open_departures`.
     */
    data class TimeTableStopHeaderClickEvent(
        val stopId: String,
        val stopName: String,
        val isOrigin: Boolean,
        val tripFromStopId: String,
        val tripToStopId: String,
        val action: String,
    ) : AnalyticsEvent(
        name = "timetable_stop_header_click",
        rawProperties = mapOf(
            PROP_STOP_ID to stopId,
            PROP_STOP_NAME to stopName,
            "isOrigin" to isOrigin,
            PROP_FROM_STOP_ID to tripFromStopId,
            PROP_TO_STOP_ID to tripToStopId,
            PROP_ACTION to action,
        ),
    ) {
        companion object {
            /** Stop-name tap opened stop search pre-scoped to the tapped leg. */
            const val ACTION_EDIT_SEARCH = "edit_search"

            /** Departures-icon tap opened the departure-board sheet. */
            const val ACTION_OPEN_DEPARTURES = "open_departures"
        }
    }

    /**
     * Fired when the user taps "Load more" at the bottom of the timetable list to
     * page in the next window of future trips.
     *
     * @param loadMoreCount Pre-increment page index — number of additional pages already
     *   successfully fetched at tap time. Lets the dashboard answer "what % of users go
     *   past N pages?" and tell us whether `MAX_LOAD_MORE_COUNT` is set sensibly.
     * @param isCustomDateTime `true` when the user picked a non-default departure/arrival
     *   time, `false` when they're viewing the default "now". Splits exploratory
     *   pagination from "I want a slightly later option" pagination.
     * @param latestVisibleDepartureMinutesFromNow Minutes between now and the latest
     *   user-visible (filtered) departure when the tap happened. Tells us how far ahead
     *   users are already looking when they reach for more.
     * @param visibleJourneyCount How many journeys were rendered (post-filter) at tap
     *   time. Sparse lists imply pagination is essential, not exploratory.
     */
    data class TimeTableLoadMoreClickEvent(
        val fromStopId: String,
        val toStopId: String,
        val loadMoreCount: Int,
        val isCustomDateTime: Boolean,
        val latestVisibleDepartureMinutesFromNow: Int,
        val visibleJourneyCount: Int,
    ) : AnalyticsEvent(
        name = "timetable_load_more_click",
        rawProperties = mapOf(
            PROP_FROM_STOP_ID to fromStopId,
            PROP_TO_STOP_ID to toStopId,
            "loadMoreCount" to loadMoreCount,
            "isCustomDateTime" to isCustomDateTime,
            "latestVisibleDepartureMinutesFromNow" to latestVisibleDepartureMinutesFromNow,
            PROP_VISIBLE_JOURNEY_COUNT to visibleJourneyCount,
        ),
    )

    /**
     * Fired when the user taps "Load previous" at the top of the timetable list to
     * page in trips that departed before the earliest currently shown departure.
     *
     * @param isCustomDateTime `true` when the user picked a non-default departure/arrival
     *   time. High `false` volume here means users land on the screen with the wrong
     *   default time and are reaching backwards.
     * @param earliestVisibleDepartureMinutesFromNow Minutes between now and the earliest
     *   user-visible (filtered) departure when the tap happened. Negative when the user
     *   is already looking at past trips, positive when they're scrolling backwards from
     *   a future-scheduled view.
     * @param visibleJourneyCount How many journeys were rendered (post-filter) at tap
     *   time.
     */
    data class TimeTableLoadPreviousClickEvent(
        val fromStopId: String,
        val toStopId: String,
        val isCustomDateTime: Boolean,
        val earliestVisibleDepartureMinutesFromNow: Int,
        val visibleJourneyCount: Int,
    ) : AnalyticsEvent(
        name = "timetable_load_previous_click",
        rawProperties = mapOf(
            PROP_FROM_STOP_ID to fromStopId,
            PROP_TO_STOP_ID to toStopId,
            "isCustomDateTime" to isCustomDateTime,
            "earliestVisibleDepartureMinutesFromNow" to earliestVisibleDepartureMinutesFromNow,
            PROP_VISIBLE_JOURNEY_COUNT to visibleJourneyCount,
        ),
    )

    // endregion

    // region Generic Events

    /**
     * Fired when the nav back stack produces zero entries, causing the NoEntriesUI fallback
     * to appear. Should never fire after the fixes to resetRoot() and the duplicate toEntries()
     * call. Monitor this event post-release — if it stays silent, remove the fallback.
     *
     * @param topLevelRoute Simple class name of the active top-level route at the time the
     *                      empty state was observed. Helps identify which navigation path
     *                      triggered the condition.
     */
    data class NoEntriesDetectedEvent(
        val topLevelRoute: String,
    ) : AnalyticsEvent(
        name = "no_entries_detected",
        rawProperties = mapOf("topLevelRoute" to topLevelRoute),
    )

    data class BackClickEvent(
        val fromScreen: AnalyticsScreen,
    ) : AnalyticsEvent(
        name = "back_click",
        rawProperties = mapOf(
            "fromScreen" to fromScreen.name,
        ),
    )

    /**
     * @param aiCapability Whether this device can run Ask KRAIL at launch: `available`, or one
     * of `model_downloading`, `device_unsupported`, `needs_device_setting`, `check_failed`,
     * `timeout`, `unknown`. Reported on every launch **whatever the flag says**, because it is
     * the denominator for `ask_krail_attempt` and the only record of rider state
     * (`needs_device_setting` is a rider who switched it off). A per-launch param rather than a
     * user property on purpose: a user property overwrites, so a device that later became
     * capable would erase that it was not at the time. `needs_device_setting` is iOS only;
     * Android has no equivalent setting to report.
     * @param aiSearchEnabled Whether Ask KRAIL was switched on for this launch (Remote Config,
     * or the debug override). Omitted when the flag could not be read.
     */
    @OptIn(ExperimentalTime::class)
    data class AppStart(
        val platformType: String,
        val appVersion: String,
        val osVersion: String,
        val deviceModel: String,
        val fontSize: String,
        val isDarkTheme: Boolean,
        val krailTheme: Int,
        val locale: String,
        val timeZone: String,
        val aiCapability: String? = null,
        val aiSearchEnabled: Boolean? = null,
    ) : AnalyticsEvent(
        name = "app_start",
        rawProperties = buildMap {
            put("platformType", platformType.trim())
            put("appVersion", appVersion.trim())
            put("osVersion", osVersion.trim())
            put("deviceModel", deviceModel.trim())
            put("fontSize", fontSize.trim())
            put("isDarkTheme", isDarkTheme)
            put("krailTheme", krailTheme)
            put("timeStamp", Clock.System.now().toString())
            put("locale", locale.trim())
            put("timeZone", timeZone.trim())
            aiCapability?.let { put("aiCapability", it) }
            aiSearchEnabled?.let { put("aiSearchEnabled", it) }
        },
    )
    // endregion

    // region Settings

    /**
     * Analytics event for the refer friend button click.
     *
     * @param entryPoint The entry point from which the user referred a friend. E.g. Setting / Intro
     * screen etc.
     */
    data class ReferFriend(val entryPoint: EntryPoint) : AnalyticsEvent(
        name = "refer_friend",
        rawProperties = mapOf(
            "entryPoint" to entryPoint.from,
        ),
    ) {
        enum class EntryPoint(val from: String) {
            SETTINGS(VALUE_SETTINGS),
            INTRO_BUTTON("intro_button"),
            INTRO_CONTENT_BUTTON("intro_content_button"),
            SAVED_TRIPS("saved_trips_tile"),
        }
    }

    /**
     * The rider finished the Intro. One event name, two shapes, and a caller sends only its own
     * set. A param that is null is left out of the event.
     *
     * Carousel Intro: [pageType] and [pageNumber], sent as `completedOnPage` and
     * `completedOnPageNumber`. They describe the carousel and are removed with it.
     *
     * Two step Intro: the nine outcome params from [introVersion] to [stopsWait] and [parkRideLookup], sent
     * together, and [themeId] with them when a colour was chosen. [introVersion] is on every firing of the two step
     * Intro, the skipped outcome included. Each is a flag or one of a short list of values. None
     * carries a coordinate, a stop name or text.
     *
     * @param pageType The carousel page the Intro was finished on.
     * @param pageNumber The number of that carousel page.
     * @param introVersion `2` for the two step Intro.
     * @param finishedOn The step the Intro was finished on.
     * @param parkRideAnswer The answer to the Park & Ride question, `skipped` when unanswered.
     * @param locationResult What the location permission came to, `not_asked` when never asked.
     * @param addedParkRide Whether a Park & Ride station was added during the Intro.
     * @param savedTrip Whether a trip was saved during the Intro.
     * @param usedSearch Whether the search for another stop was used.
     * @param skipped Whether the Intro finished with no complete trip picked.
     * @param stopsWait How long the Intro waited on the stops data.
     * @param parkRideLookup How the search for the nearest Park & Ride station ended: `found_near` or `found_wider`
     *   (the closer or the wider distance found the station on the card), `none_near` (the card said so), `failed`
     *   (a usable location, but the stops were not ready or the search failed) or `not_looked` (everything else).
     *   It keeps a result the rider was shown. It names no station and no distance travelled, and no position.
     * @param themeId The colour the rider chose on the last step, in the form `theme_selected` sends it (the
     *   theme's number as text). Left out when no colour was chosen. The Intro also sends `theme_selected`,
     *   so this is the same choice on the one event the funnel reads.
     */
    data class IntroLetsKrailClickEvent(
        val pageType: InteractionPage? = null,
        val pageNumber: Int? = null,
        val introVersion: Int? = null,
        val finishedOn: FinishedOn? = null,
        val parkRideAnswer: ParkRideAnswer? = null,
        val locationResult: LocationResult? = null,
        val addedParkRide: Boolean? = null,
        val savedTrip: Boolean? = null,
        val usedSearch: Boolean? = null,
        val skipped: Boolean? = null,
        val stopsWait: StopsWait? = null,
        val themeId: String? = null,
        val parkRideLookup: ParkRideLookup? = null,
    ) : AnalyticsEvent(
        name = "intro_lets_krail",
        rawProperties = buildMap {
            pageType?.let { put("completedOnPage", it.name) }
            pageNumber?.let { put("completedOnPageNumber", it) }
            introVersion?.let { put("introVersion", it) }
            finishedOn?.let { put("finishedOn", it.value) }
            parkRideAnswer?.let { put("parkRideAnswer", it.value) }
            locationResult?.let { put("locationResult", it.value) }
            addedParkRide?.let { put("addedParkRide", it) }
            savedTrip?.let { put("savedTrip", it) }
            usedSearch?.let { put("usedSearch", it) }
            skipped?.let { put("skipped", it) }
            stopsWait?.let { put("stopsWait", it.value) }
            parkRideLookup?.let { put("parkRideLookup", it.value) }
            themeId?.let { put(PROP_THEME_ID, it) }
        },
    ) {
        /** Carousel pages. Removed with the carousel. */
        enum class InteractionPage {
            SAVE_TRIPS, REAL_TIME_ROUTES, ALERTS, PLAN_TRIP, SELECT_MODE, INVITE_FRIENDS, PARK_RIDE,
        }

        enum class FinishedOn(val value: String) {
            PARK_RIDE("park_ride"),
            FIRST_TRIP("first_trip"),
        }

        enum class ParkRideAnswer(val value: String) {
            YES("yes"),
            NO("no"),
            SKIPPED("skipped"),
        }

        enum class LocationResult(val value: String) {
            GRANTED(VALUE_GRANTED),
            DENIED(VALUE_DENIED),
            UNAVAILABLE("unavailable"),
            NOT_ASKED("not_asked"),

            /** The Intro only: location is allowed, and no position came back in time. */
            GRANTED_NO_FIX("granted_no_fix"),
        }

        enum class ParkRideLookup(val value: String) {
            NOT_LOOKED("not_looked"),
            FOUND_NEAR("found_near"),
            FOUND_WIDER("found_wider"),
            NONE_NEAR("none_near"),
            FAILED(VALUE_FAILED),
        }

        enum class StopsWait(val value: String) {
            NONE("none"),
            UNDER_2S("under_2s"),
            TWO_TO_FIVE_S("2_to_5s"),
            OVER_5S("over_5s"),
            FAILED(VALUE_FAILED),
        }
    }

    data object OurStoryClick : AnalyticsEvent(
        name = "our_story",
    )

    /**
     * The rider tapped a rate-the-app entry, which opens the store listing (the write-review
     * page on iOS). Counts taps, not reviews: neither store reports whether a review was left.
     * Separate from `review_prompt_requested`, which is the app asking on its own.
     *
     * @param source where the tap came from. Only `settings` today.
     */
    data class RateAppClickEvent(val source: Source) : AnalyticsEvent(
        name = "rate_app_click",
        rawProperties = mapOf(PROP_SOURCE to source.value),
    ) {
        enum class Source(val value: String) {
            SETTINGS(VALUE_SETTINGS),
        }
    }

    /**
     * Dormant, not dead - do not delete.
     *
     * Its Settings entry point was removed in v1.25.0 (#1722), so the only remaining
     * caller is the Discover card's app-social row (`DiscoverViewModel`), and Discover
     * itself sits behind the `is_discover_available` flag, currently off. The event
     * therefore cannot fire on a shipped build today, and an empty stretch in the data is
     * the flag being off rather than riders ignoring the row.
     *
     * It comes back the moment Discover is enabled, which is why the class stays: removing
     * it would mean re-minting a name against the 500-event budget for a feature that
     * already exists.
     */
    data class SocialConnectionLinkClickEvent(
        val socialPlatformType: SocialPlatformType,
        val source: SocialConnectionSource,
    ) : AnalyticsEvent(
        name = "social_connection_link_click",
        rawProperties = mapOf(
            "socialPlatform" to socialPlatformType.platformName,
            PROP_SOURCE to source.source,
        ),
    ) {
        enum class SocialPlatformType(val platformName: String) {
            LINKEDIN("linkedin"), REDDIT("reddit"), INSTAGRAM("instagram"), FACEBOOK("facebook"),
        }

        enum class SocialConnectionSource(val source: String) {
            SETTINGS(VALUE_SETTINGS), DISCOVER_CARD("discover_card"),
        }
    }

    // endregion

    // region Park and Ride

    /**
     * Analytics event for the Park and Ride card click.
     * @param stopId The ID of the stop associated with the Park and Ride facility.
     * @param facilityId The ID of the Park and Ride facility.
     * @param expand Indicates whether the card is being expanded or collapsed.
     * @param time - when the card was clicked, format - epoch time in seconds.
     */
    data class ParkRideCardClickEvent
    @OptIn(ExperimentalTime::class)
    constructor(
        val stopId: String,
        val facilityId: String,
        val expand: Boolean,
        val time: Long = Clock.System.now().epochSeconds,
    ) : AnalyticsEvent(
        name = "park_ride_card_click",
        rawProperties = mapOf(
            PROP_STOP_ID to stopId.trim(),
            PROP_FACILITY_ID to facilityId.trim(),
            PROP_EXPAND to expand.toString().trim(),
            "time" to time.toString().trim(),
        ),
    )

    /**
     * Fired when a Park & Ride facility is added to or removed from the rider's saved list,
     * whether they picked it themselves or it was synced automatically from a saved trip.
     *
     * Add and remove are two outcomes of one intent (managing the saved Park & Ride list), so
     * they share a name and split on [action] rather than spending two event slots. [source]
     * distinguishes the two entry points that can produce that intent.
     *
     * @param facilityId The ID of the Park and Ride facility.
     * @param stopId The ID of the stop associated with the facility.
     */
    data class ParkRideUserFacilityEvent(
        val facilityId: String,
        val stopId: String,
        val action: Action,
        val source: Source,
    ) : AnalyticsEvent(
        name = "park_ride_user_facility",
        rawProperties = mapOf(
            PROP_FACILITY_ID to facilityId.trim(),
            PROP_STOP_ID to stopId.trim(),
            PROP_ACTION to action.value,
            PROP_SOURCE to source.value,
        ),
    ) {
        enum class Action(val value: String) {
            ADD("add"),
            REMOVE("remove"),
        }

        /** Where the add or remove originated. */
        enum class Source(val value: String) {
            /** Rider manually toggled a station on the "Add Park & Ride" screen. */
            ADD_PARK_RIDE_SCREEN("add_park_ride_screen"),

            /** Rider toggled the nearest station on the Park & Ride step of the Intro. */
            INTRO(VALUE_INTRO),

            /** Rider added the nearby station the one-time suggestion card on home offered. */
            HOME_SUGGESTION("home_suggestion"),
        }
    }
    // endregion

    // region Discover

    data object DiscoverButtonClick : AnalyticsEvent(
        name = "discover_button_click",
    )

    data class DiscoverCardClick(
        val location: String = "SYD",
        val source: Source,
        val cardId: String,
        val cardType: CardType,
        val partnerSocialLink: PartnerSocialLink? = null,
    ) : AnalyticsEvent(
        name = "discover_card_click",
        rawProperties = mutableMapOf(
            // "location" to location,
            PROP_SOURCE to source.actionName,
            "cardId" to cardId,
            "cardType" to cardType.displayName,
        ).apply {
            partnerSocialLink?.let { socialLink ->
                put("partnerSocialPlatformName", socialLink.type.platformName)
                put("partnerSocialPlatformUrl", socialLink.url)
            }
        },
    ) {
        data class PartnerSocialLink(
            val type: SocialConnectionLinkClickEvent.SocialPlatformType,
            val url: String,
        )

        enum class CardType(val displayName: String) {
            TRAVEL(displayName = "Travel"),
            EVENTS(displayName = "Events"),
            FOOD(displayName = "Food"),
            SPORTS(displayName = "Sports"),
            UNKNOWN(displayName = "unknown"),
        }

        enum class Source(val actionName: String) {
            CTA_CLICK("cta_click"),
            SHARE_CLICK("share"),
            PARTNER_SOCIAL_LINK("partner_social_link"),
        }
    }

    data class DiscoverCardSessionComplete(
        val cardSeenCount: Int,
        val location: String = "SYD",
    ) : AnalyticsEvent(
        name = "discover_session_complete",
        rawProperties = mapOf(
            "cardSeenCount" to cardSeenCount,
            "location" to location,
        ),
    )

    data class DiscoverFilterChipSelected(
        val cardType: DiscoverCardClick.CardType,
    ) : AnalyticsEvent(
        name = "discover_filter_chip_selected",
        rawProperties = mapOf(
            "cardType" to cardType.displayName,
        ),
    )

    // endregion

    // region SearchStopMap

    /**
     * Fired when the user selects a stop via the map's StopDetailsBottomSheet.
     *
     * Captures the map configuration context at the moment of selection, so you can correlate
     * search settings with successful stop discovery:
     *  - Does a wider [searchRadiusKm] lead to more stop selections?
     *  - Do users with fewer [enabledModesCount] find stops faster?
     *  - Does having [hadUserLocation] improve selection rate?
     *
     * NOTE: GPS coordinates are intentionally NOT captured — neither user location nor map centre.
     * Logging lat/lon (even anonymously) requires declaring "Precise Location" data collection in
     * both the Apple App Privacy label and the Google Play Data Safety section. Use the boolean
     * [hadUserLocation] flag instead, which carries no privacy obligations.
     *
     * @param stopId             The ID of the stop the user selected.
     * @param searchRadiusKm     The active search radius at the moment of selection. It is the value of
     *                           Remote Config `nearby_stops_radius_km`, since nothing in the app changes it.
     *                           It used to be a rider's choice of 1, 3 or 5 under the same name, so read it
     *                           with [radiusSource]: only a row that carries `radiusSource` is the config value.
     * @param enabledModesCount  Number of transport modes currently enabled on the map's mode chips
     *                           (not which ones). This is the only place the mode filter is reported
     *                           now that the Options sheet and its save event are gone.
     * @param nearbyStopsCount   Number of stop markers visible on the map at time of selection.
     * @param hadUserLocation    Whether the device location was available (permission granted +
     *                           location resolved). Does NOT include coordinates.
     * @param mapSessionId       The id of the map open this pick belongs to, the same value `map_viewed` and
     *                           `map_dismissed` carry, so a pick joins the open it came from. Left out when no
     *                           open was in progress, so rows from older builds and a pick with no open carry none.
     * @param radiusSource       Which regime [searchRadiusKm] is from. A version number cannot say, so this build
     *                           always sends `remote_config`, and a row with no `radiusSource` is from an older
     *                           build where the number was the rider's own choice.
     */
    data class StopSelectedFromMapEvent(
        val stopId: String,
        val searchRadiusKm: Double,
        val enabledModesCount: Int,
        val nearbyStopsCount: Int,
        val hadUserLocation: Boolean,
        val mapSessionId: String? = null,
        val radiusSource: RadiusSource = RadiusSource.REMOTE_CONFIG,
    ) : AnalyticsEvent(
        name = "stop_selected_from_map",
        rawProperties = buildMap {
            put(PROP_STOP_ID, stopId)
            put("searchRadiusKm", searchRadiusKm)
            put("radiusSource", radiusSource.value)
            put("enabledModesCount", enabledModesCount)
            put("nearbyStopsCount", nearbyStopsCount)
            put(PROP_HAD_USER_LOCATION, hadUserLocation)
            mapSessionId?.let { put(PROP_MAP_SESSION_ID, it) }
        },
    ) {
        /**
         * Where the radius came from. [FIXED] is the rider's own choice of 1, 3 or 5, which older builds sent
         * without saying so, so no build sends it now and it exists so the value set is the one the registry reads.
         */
        enum class RadiusSource(val value: String) {
            FIXED("fixed"),
            REMOTE_CONFIG("remote_config"),
        }
    }

    /**
     * Fired when the user taps a stop marker on the SearchStopMap (the bottom sheet opens).
     *
     * This is the first step of the map selection funnel:
     *   nearby_stop_click → (user reviews sheet) → stop_selected_from_map
     *
     * Use the click→select ratio in BigQuery to understand drop-off:
     *   COUNT(stop_selected_from_map) / COUNT(nearby_stop_click) per user session.
     *
     * @param stopId             The stop that was tapped.
     * @param transportModesCount Number of transport modes served at this stop.
     *                            Stops with more modes may attract more exploratory taps.
     * @param mapSessionId        The id of the map open the tap belongs to, as on [StopSelectedFromMapEvent].
     *                            Left out when no open was in progress.
     */
    data class NearbyStopClickEvent(
        val stopId: String,
        val transportModesCount: Int,
        val mapSessionId: String? = null,
    ) : AnalyticsEvent(
        name = "nearby_stop_click",
        rawProperties = buildMap {
            put(PROP_STOP_ID, stopId)
            put("transportModesCount", transportModesCount)
            mapSessionId?.let { put(PROP_MAP_SESSION_ID, it) }
        },
    )

    /**
     * The stop map became visible: once per map open, on the first frame the rider can see it.
     *
     * An open is one stretch of the map being on screen. It ends, and `map_dismissed` is sent for it, when the
     * app leaves the foreground, when the rider goes back, when the map is covered by the list state or another
     * screen, or when a stop is picked. Showing the map again after any of those is a NEW open with a new
     * [mapSessionId] and a new `map_viewed`. Turning the phone is not an end: the open carries on through it.
     * This event is the denominator for the map funnel (`nearby_stop_click`, `stop_selected_from_map` and
     * `map_dismissed` all carry the same [mapSessionId]).
     *
     * `pane` is not a param of this class: [AnalyticsPaneTracker] adds it to every event as it is sent, with the
     * existing `SINGLE | LIST | DETAIL` values.
     *
     * @param entry              Where the map is shown: `home` or `search_stop`. Search Stop covers its wide window
     *                           map pane too. The Intro has no map.
     * @param hadUserLocation    Whether a location fix was already in hand when the map became visible, sent as
     *                           `1` or `0`. A fix that lands after that is not counted. No coordinates.
     * @param locationPermission What the location permission was when the map became visible, in the words of the
     *                           Intro's `locationResult`: `granted`, `denied` (including a rider who was asked,
     *                           did not allow it, and whom the system now reports as not asked), `not_asked` or
     *                           `unavailable` (the system forbids it).
     * @param layout             Whether the map is the screen (`full`) or a pane beside other content (`side`). A
     *                           side map shows with the stop search map flag off too.
     * @param mapSessionId       16 lowercase hex characters from a random 64 bit value. Never derived from a user
     *                           id or a time.
     */
    data class MapViewedEvent(
        val entry: Entry,
        val hadUserLocation: Boolean,
        val locationPermission: IntroLetsKrailClickEvent.LocationResult,
        val layout: Layout,
        val mapSessionId: String,
    ) : AnalyticsEvent(
        name = "map_viewed",
        rawProperties = mapOf(
            "entry" to entry.value,
            PROP_HAD_USER_LOCATION to hadUserLocation.asFlag(),
            "locationPermission" to locationPermission.value,
            "layout" to layout.value,
            PROP_MAP_SESSION_ID to mapSessionId,
        ),
    ) {
        enum class Entry(val value: String) {
            HOME("home"),
            SEARCH_STOP(VALUE_SEARCH_STOP),
        }

        enum class Layout(val value: String) {
            FULL("full"),
            SIDE(VALUE_SIDE),
        }
    }

    /**
     * A map open ended. Sent exactly once for each `map_viewed`, on whichever comes first: the app leaving the
     * foreground (so a rider who quits on an empty map is counted), back, the map being covered by the list state
     * or another screen, or a stop being picked from it. A map with no `map_viewed` sends none.
     *
     * `selected` is sent as `1` exactly when [endReason] is [EndReason.PICKED]: a pick made from the map itself.
     *
     * @param mapSessionId   The id the open's `map_viewed` carried.
     * @param endReason      What ended the open.
     * @param durationBucket How long the map was open, from a monotonic clock difference taken as the open
     *                       ended. There is no timer.
     * @param hadStops       Whether at least one stop marker was on the map at any point in the open, sent as `1`
     *                       or `0`. It stands in for a separate empty map event.
     */
    data class MapDismissedEvent(
        val mapSessionId: String,
        val endReason: EndReason,
        val durationBucket: DurationBucket,
        val hadStops: Boolean,
    ) : AnalyticsEvent(
        name = "map_dismissed",
        rawProperties = mapOf(
            PROP_MAP_SESSION_ID to mapSessionId,
            "selected" to (endReason == EndReason.PICKED).asFlag(),
            "endReason" to endReason.value,
            "durationBucket" to durationBucket.value,
            "hadStops" to hadStops.asFlag(),
        ),
    ) {
        enum class EndReason(val value: String) {
            /** A stop was picked from the map. */
            PICKED("picked"),

            /** The rider went to the list state, which covers the map. It does not mean they gave up. */
            LIST("list"),

            /** Back, another screen, or the app leaving the foreground. */
            LEFT("left"),
        }

        /**
         * Under 5000 ms, 5000 up to but not including 15000, 15000 up to but not including 60000, and 60000
         * and over.
         */
        enum class DurationBucket(val value: String) {
            UNDER_5S("under_5s"),
            FIVE_TO_15S("5_to_15s"),
            FIFTEEN_TO_60S("15_to_60s"),
            OVER_60S("over_60s"),
            ;

            companion object {
                private const val FIVE_SECONDS_MS = 5_000L
                private const val FIFTEEN_SECONDS_MS = 15_000L
                private const val SIXTY_SECONDS_MS = 60_000L

                fun from(durationMs: Long): DurationBucket = when {
                    durationMs < FIVE_SECONDS_MS -> UNDER_5S
                    durationMs < FIFTEEN_SECONDS_MS -> FIVE_TO_15S
                    durationMs < SIXTY_SECONDS_MS -> FIFTEEN_TO_60S
                    else -> OVER_60S
                }
            }
        }
    }

    /**
     * One answer to one permission request. It is sent from what the request returned, never from a status check.
     * It does not mean that a system dialog was shown: a system can answer a request by itself.
     *
     * @param permission  What was asked for.
     * @param outcome     What came back, sent as `result`.
     * @param source      The place in the app that asked.
     * @param canAskAgain On a `denied` result only, whether the system will still ask, sent as `1` or `0`. It is
     *                    always `0` on iOS.
     */
    data class PermissionResultEvent(
        val permission: Permission,
        val outcome: Outcome,
        val source: Source,
        val canAskAgain: Boolean? = null,
    ) : AnalyticsEvent(
        name = "permission_result",
        rawProperties = buildMap {
            put("permission", permission.value)
            put("result", outcome.value)
            put(PROP_SOURCE, source.value)
            if (outcome == Outcome.DENIED) canAskAgain?.let { put("canAskAgain", it.asFlag()) }
        },
    ) {
        enum class Permission(val value: String) {
            LOCATION("location"),
            MICROPHONE("microphone"),

            /** iOS asks for speech recognition apart from the microphone. Android has no such request. */
            SPEECH_RECOGNITION("speech_recognition"),
        }

        enum class Outcome(val value: String) {
            GRANTED(VALUE_GRANTED),

            /**
             * Android only: the rider allowed approximate location and not precise. The app asks for precise, so it
             * treats this rider as not having allowed location.
             */
            GRANTED_APPROXIMATE("granted_approximate"),
            DENIED(VALUE_DENIED),
            CANCELLED("cancelled"),
        }

        enum class Source(val value: String) {
            INTRO(VALUE_INTRO),

            /** The location card on Search Stop, in one pane or two. */
            SEARCH_STOP_PILL("search_stop_pill"),

            /** The location card on the home screen's map. */
            HOME_PILL("home_pill"),

            /** The location button on a stop map. */
            MAP_BUTTON("map_button"),

            /** The location button on the journey map. */
            JOURNEY_MAP(VALUE_JOURNEY_MAP),
            HOME_LABEL_CHIP("home_label_chip"),
            ASK_KRAIL("ask_krail"),

            /** The Add Park & Ride map. */
            PARK_RIDE_MAP("park_ride_map"),
        }
    }

    /**
     * The rider used Park & Ride from a map, or asked for directions to a car park. Opening and closing the saved
     * trip card on the home screen is `park_ride_card_click` and is not sent here.
     *
     * @param action       [Action.MAP_CARD_OPENED] once for each card the rider opens on a map, never again for a
     *                     rotation or a restore. [Action.DIRECTIONS] is the tap, not proof of a journey.
     * @param source       Where the card or the button is.
     * @param stopId       The station's stop.
     * @param facilityId   On [Action.DIRECTIONS] only: the one car park asked for. No name or position is sent.
     * @param mapSessionId On a stop map or a side map, the id of the map open in progress, when there is one.
     */
    data class ParkRideActionEvent(
        val action: Action,
        val source: Source,
        val stopId: String,
        val facilityId: String? = null,
        val mapSessionId: String? = null,
    ) : AnalyticsEvent(
        name = "park_ride_action",
        rawProperties = buildMap {
            put(PROP_ACTION, action.value)
            put(PROP_SOURCE, source.value)
            put(PROP_STOP_ID, stopId.trim())
            if (action == Action.DIRECTIONS) facilityId?.let { put(PROP_FACILITY_ID, it.trim()) }
            mapSessionId?.let { put(PROP_MAP_SESSION_ID, it) }
        },
    ) {
        enum class Action(val value: String) {
            MAP_CARD_OPENED("map_card_opened"),
            DIRECTIONS(VALUE_DIRECTIONS),
        }

        enum class Source(val value: String) {
            HOME_CARD("home_card"),
            STOP_MAP("stop_map"),
            SIDE_MAP("side_map"),
            ADD_PARK_RIDE("add_park_ride"),
        }
    }

    /**
     * Fired when the user taps "Go to Settings" on the location permission denied banner.
     *
     * Tells you how many users hit the permission wall and were motivated enough to open Settings.
     * Use this together with [MapLocationButtonClickEvent] (isLocationActive = false) to measure
     * the permission recovery funnel:
     *   location_button tap (no permission) → banner shown → settings click → (hopefully) grant
     *
     * [source] identifies which map screen the banner was shown on.
     */
    data class LocationPermissionSettingsClickEvent(
        val source: Source,
    ) : AnalyticsEvent(
        name = "location_permission_settings_click",
        rawProperties = mapOf(PROP_SOURCE to source.value),
    ) {
        enum class Source(val value: String) {
            SEARCH_STOP_MAP("search_stop_map"),
            JOURNEY_MAP(VALUE_JOURNEY_MAP),
        }
    }

    /**
     * Fired when the user taps the User Location button on any map screen.
     *
     * [isLocationActive] tells you the state at tap time:
     *  - true  → user already had location and is re-centering the camera
     *  - false → user is attempting to start location (no permission yet, or was denied)
     *
     * [source] identifies which map screen the tap came from, so you can compare
     * location usage between the stop-search flow and the journey-viewing flow.
     *
     * In BigQuery, filter `isLocationActive = false` to identify users who want location
     * but can't get it. No coordinates are captured.
     */
    data class MapLocationButtonClickEvent(
        val isLocationActive: Boolean,
        val source: Source,
    ) : AnalyticsEvent(
        name = "user_location_button_click",
        rawProperties = mapOf(
            "isLocationActive" to isLocationActive,
            PROP_SOURCE to source.value,
        ),
    ) {
        enum class Source(val value: String) {
            SEARCH_STOP_MAP("search_stop_map"),
            JOURNEY_MAP(VALUE_JOURNEY_MAP),
        }
    }

    // endregion

    // region JourneyMap

    // endregion

    // region DepartureBoard

    /**
     * Identifies which surface fired a departure board event.
     *
     *  - [TIMETABLE_SHEET]  — stop sheet opened via timetable header tap ([DeparturesViewModel])
     *  - [MAP_SHEET]        — stop sheet opened via map pin tap ([DeparturesViewModel])
     */
    enum class DepartureBoardSource(val value: String) {
        TIMETABLE_SHEET("timetable_sheet"),
        MAP_SHEET("map_sheet"),
    }

    /**
     * Fired when departure polling starts for a stop (i.e. the board is opened / becomes active).
     * Use to measure how often users check live departures and which stops are most viewed.
     *
     * @param stopId   NSW Transport stop ID being polled.
     * @param stopName Human-readable stop name shown in the UI.
     * @param source   Which surface opened the board.
     */
    data class DepartureBoardScreenViewEvent(
        val stopId: String,
        val stopName: String,
        val source: DepartureBoardSource,
    ) : AnalyticsEvent(
        name = "dep_board_screen_view",
        rawProperties = mapOf(
            PROP_STOP_ID to stopId,
            PROP_STOP_NAME to stopName,
            PROP_SOURCE to source.value,
        ),
    )

    /**
     * Fired when the user taps a line chip to filter or clear departures.
     * Use to understand which lines users care about most at each stop and
     * how often they reset the filter.
     *
     * @param stopId        Stop where the chip was tapped.
     * @param selected      `true` = filter applied; `false` = filter cleared.
     * @param lineNumber    The affected line, e.g. "T1", "333". Always present — even when
     *                      [selected] is `false`, the previously selected line is passed so
     *                      we know which line was deselected.
     * @param transportMode Human-readable mode name, e.g. "Train". Always present alongside [lineNumber].
     * @param source        Which surface the tap came from.
     */
    data class DepartureBoardLineFilterClickEvent(
        val stopId: String,
        val selected: Boolean,
        val lineNumber: String? = null,
        val transportMode: String? = null,
        val source: DepartureBoardSource,
    ) : AnalyticsEvent(
        name = "dep_board_line_filter_click",
        rawProperties = buildMap {
            put(PROP_STOP_ID, stopId)
            put("selected", selected)
            put(PROP_SOURCE, source.value)
            lineNumber?.let { put("lineNumber", it) }
            transportMode?.let { put(PROP_TRANSPORT_MODE, it) }
        },
    )

    /**
     * Fired when the user toggles the "Show / Hide previous departures" panel.
     * Use to measure demand for past departure data and validate the UX of the toggle.
     *
     * @param stopId Stop whose previous departures the user wants to see.
     * @param show   `true` = user opened the panel; `false` = user closed it.
     * @param source Which surface the toggle was used on.
     */
    data class DepartureBoardShowPreviousEvent(
        val stopId: String,
        val show: Boolean,
        val source: DepartureBoardSource,
    ) : AnalyticsEvent(
        name = "dep_board_show_previous",
        rawProperties = mapOf(
            PROP_STOP_ID to stopId,
            "show" to show,
            PROP_SOURCE to source.value,
        ),
    )

    /**
     * Fired when the user expands or collapses a departure board card on any surface.
     * Use to track open/close patterns and which stops users most frequently monitor.
     *
     * @param stopId   Stop whose board was toggled.
     * @param stopName Human-readable stop name.
     * @param expand   `true` = card is being expanded; `false` = card is being collapsed.
     * @param source   Which surface the toggle happened on.
     */
    data class DepartureBoardToggleEvent(
        val stopId: String,
        val stopName: String,
        val expand: Boolean,
        val source: DepartureBoardSource,
    ) : AnalyticsEvent(
        name = "dep_board_toggle",
        rawProperties = mapOf(
            PROP_STOP_ID to stopId,
            PROP_STOP_NAME to stopName,
            PROP_EXPAND to expand,
            PROP_SOURCE to source.value,
        ),
    )

    /**
     * Fired for error/retry lifecycle events on the departure board.
     * Consolidates two states into one event to stay within the Firebase 500-event budget.
     * Compute retry rate as `retry_count / error_count` per stop/source.
     *
     * [Action.ERROR] — first transition to error state per polling session (auto-fired).
     * [Action.RETRY] — user taps Retry after a load failure (user-initiated).
     *
     * @param stopId Stop affected by the status change.
     * @param action What happened — error or user retry.
     * @param source Which surface the event came from.
     */
    data class DepartureBoardStatusEvent(
        val stopId: String,
        val action: Action,
        val source: DepartureBoardSource,
    ) : AnalyticsEvent(
        name = "dep_board_status",
        rawProperties = mapOf(
            PROP_STOP_ID to stopId,
            PROP_ACTION to action.value,
            PROP_SOURCE to source.value,
        ),
    ) {
        enum class Action(val value: String) {
            ERROR("error"),
            RETRY("retry"),
        }
    }

    // endregion

    // region InfoTiles

    data class InfoTileInteraction(
        val key: String,
        val expand: Boolean? = null,
        val dismiss: Boolean? = null,
        val ctaUrl: String? = null,
    ) : AnalyticsEvent(
        name = "info_tile_interaction",
        rawProperties = mutableMapOf<String, Any>(
            "key" to key,
        ).apply {
            dismiss?.let { put("dismiss", dismiss) }
            ctaUrl?.let { put("cta_click", ctaUrl) }
            expand?.let { put(PROP_EXPAND, expand) }
        },
    )

    // endregion

    // region App review

    /**
     * Fired when the app asks the platform for its review sheet (Play In-App Review /
     * StoreKit).
     *
     * This counts *asks*, not ratings. Neither platform reports whether the sheet appeared
     * or what the user did with it, so there is deliberately no companion "shown" or
     * "rated" event to pair this with; one cannot be built. [source] carries which delight
     * moment triggered the ask, so future triggers extend this event rather than minting a
     * new name.
     *
     * [gate] says which condition made the ask due: `saved_trips` or `active_days` for ask 1
     * (saved trips wins when both pass), `spacing` for ask 2. Absent on rows from before it
     * existed.
     */
    data class ReviewPromptRequestedEvent(val source: String, val gate: String) : AnalyticsEvent(
        name = "review_prompt_requested",
        rawProperties = mapOf(PROP_SOURCE to source, "gate" to gate),
    )

    // endregion

    // region Network

    /**
     * Fired when a network call fails, and again when the app recovers from it.
     *
     * One event name, not one per surface and not one per error kind, following the
     * aggregation pattern in `docs/ANALYTICS_EVENTS.md`. The 500-name budget does not
     * survive a name per failure mode.
     *
     * The parameter worth having is [transportUp]. It is the classifier checking its own
     * work: a run of `errorKind=offline` rows carrying `transportUp=true` means the
     * classifier is calling a working connection offline, and a classifier that is
     * confidently wrong is worse than the single boolean it replaced. Nothing else in the
     * app can detect that drift.
     *
     * **Volume:** an offline device on a polling screen would fire this every 30 seconds.
     * Emit [Action.FAILURE] once per transition into the failed state, not once per failed
     * request, matching how [DepartureBoardStatusEvent] already counts errors.
     *
     * @param action Whether a call failed, the app recovered on its own, or a retry ran.
     * @param errorKind The `NetworkError` case name, e.g. `offline`, `upstream`.
     *                  Deliberately not the HTTP status: upstream failures aggregate.
     * @param transportUp What the OS reported about transport when the call failed.
     * @param upstream `nsw` or `bff`, separating our infrastructure's failures from NSW's.
     * @param endpoint Path only, never a query string. Query strings carry stop ids.
     */
    data class NetworkStatusEvent(
        val action: Action,
        val errorKind: String,
        val transportUp: Boolean,
        val upstream: String,
        val endpoint: String,
    ) : AnalyticsEvent(
        name = "network_status",
        rawProperties = mapOf(
            PROP_ACTION to action.value,
            PROP_ERROR_KIND to errorKind,
            PROP_TRANSPORT_UP to transportUp,
            PROP_UPSTREAM to upstream,
            PROP_ENDPOINT to endpoint,
        ),
    ) {
        enum class Action(val value: String) {
            /** A call failed. Once per transition into the failed state. */
            FAILURE("failure"),

            /** Transport returned and the app refetched without the rider tapping. */
            RECOVERED("recovered"),

            /** A retry ran. Compare against FAILURE to see whether retrying earns its cost. */
            RETRY("retry"),
        }
    }

    // endregion

    // region Ask KRAIL

    /**
     * One row per Ask KRAIL submit, fired at the end of the attempt. Promoted from the local
     * `[AI_OUTCOME]` log line, which was already written to carry no rider text.
     *
     * Wide on purpose: one row per attempt beats a handful of narrow events someone has to
     * stitch back together, and this is the event that replaces collecting the rider's
     * sentence, so the density is bought with a privacy decision rather than spent carelessly.
     *
     * @param phase where the attempt ended.
     * @param reason why, when it did not resolve. Absorbs the pre-submit refusals and the phase
     * a dismissal happened at, rather than those taking dimensions of their own.
     * @param endsResolved which ends found a stop. One enum rather than two booleans: two get
     * summed independently and the from-only versus to-only distinction disappears into two
     * marginal rates that do not reconstruct the joint.
     * @param extractedEnds what the **model** found, before any stop lookup. The gap against
     * [endsResolved] is the diagnostic that separates a model failure from a stop-search
     * failure, which today arrive as the same unresolved attempt.
     * @param originSource which rung of the origin ladder answered when the rider did not say.
     * Previously visible only in logcat, and the rider cannot tell a blank field from a guess.
     * @param inputMode typed, spoken, or both. Crossed with [reason] and [attemptIndex] this
     * answers whether speech is working, which reading transcripts could not: a transcript has
     * no ground truth beside it, two populations doing the same task do.
     * @param timeShape which kind of time the grammar read, if any.
     * @param hadLabelWord whether the sentence contained a label word. Never which one.
     *
     * Also the counter-signal for any future loosening of the stop search's word-boundary
     * guard. That guard exists because "work" reached *Powderworks Rd*, and relaxing it to
     * admit typos would let that class back in. The two move in opposite directions, so a
     * readout that only watches the miss rate would record the fix and miss the regression.
     * @param spanMatchedVerbatim whether the model echoed the rider's words rather than
     * rewriting them. A measurement, not a safety property - see
     * `AiSentenceTemplateRedaction`.
     * @param attemptIndex which attempt this is within one dialog session. One
     * [askSessionId] is one question; both reset on handoff settle and on dialog close, and
     * neither resets on the app being backgrounded, because a rider who switches out to check
     * an address and returns would otherwise book as a first attempt and inflate first-attempt
     * success for exactly the riders who struggled.
     * @param extractMs how long extraction took, raw. Not bucketed: boundaries chosen now would
     * be stuck on every row collected under them, and the bands can be computed downstream from
     * a raw value at any time.
     * @param unmatchedKind the shape of a place that matched no stop: `single_word`,
     * `multi_word` or `has_digit`. A classification made on device specifically to avoid
     * sending the word itself, so it is redaction rather than an interpretation the app has no
     * business making.
     *
     * **The values are ordered, not disjoint.** `has_digit` is tested first, so a multi-word
     * place containing a digit reports `has_digit` and never `multi_word`. Deliberate, since
     * the digit is the more actionable signal, but it makes `multi_word` a partial category:
     * read it as "several words and no digit", not as every multi-word failure.
     * @param templateKept whether the sentence survived both redaction gates. **The row's only
     * permanent record of that**, because [sentenceTemplate] is dropped before it reaches any
     * durable store, so from history "absent because a gate failed" and "absent because it was
     * dropped on purpose" are otherwise the same thing. The design rests on the second gate, and
     * a model update could shift its pass rate with nothing visible changing, so the gate's own
     * behaviour has to stay measurable. The drops are also biased rather than random, which
     * makes this the denominator any phrasing readout has to be quoted against.
     * @param sentenceTemplate the rider's phrasing with places and times replaced by
     * placeholders, or null whenever either gate in `AiSentenceTemplateRedaction` failed. Null
     * is the common case and is not an error.
     * @param fromStopId / [toStopId] what the attempt resolved to. Carried so a rider
     * correcting a field afterwards produces a labelled pair - resolved Y, meant X - which is
     * the only obtainable evidence of a confidently wrong match.
     */
    data class AskKrailAttemptEvent(
        val phase: String,
        val reason: String,
        val endsResolved: String,
        val extractedEnds: String,
        val originSource: String,
        val inputMode: String,
        val timeShape: String,
        val hadLabelWord: Boolean,
        val spanMatchedVerbatim: Boolean,
        val attemptIndex: Int,
        val extractMs: Long?,
        val unmatchedKind: String? = null,
        val templateKept: Boolean,
        val sentenceTemplate: String? = null,
        val fromStopId: String? = null,
        val toStopId: String? = null,
        val askSessionId: String,
    ) : AnalyticsEvent(
        name = "ask_krail_attempt",
        rawProperties = buildMap {
            put("phase", phase)
            put(PROP_REASON, reason)
            put("endsResolved", endsResolved)
            put("extractedEnds", extractedEnds)
            put("originSource", originSource)
            put("inputMode", inputMode)
            put("timeShape", timeShape)
            put("hadLabelWord", hadLabelWord)
            put("spanMatchedVerbatim", spanMatchedVerbatim)
            put("attemptIndex", attemptIndex)
            put("askSessionId", askSessionId)
            extractMs?.let { put("extractMs", it) }
            put("templateKept", templateKept)
            unmatchedKind?.let { put("unmatchedKind", it) }
            sentenceTemplate?.let { put("sentenceTemplate", it) }
            fromStopId?.let { put(PROP_FROM_STOP_ID, it) }
            toStopId?.let { put(PROP_TO_STOP_ID, it) }
        },
    )

    // endregion

    // region App upgrade

    /**
     * The forced upgrade screen, which replaces the app when the installed version is below
     * `min_supported_app_version` in Remote Config. One event with an [action], so the share of riders who
     * tap Update can be read against the riders who were shown the screen.
     *
     * Count riders, not rows: [Action.SHOWN] is sent once per screen instance, so a rider who opens the app
     * on three days before updating sends it three times.
     *
     * The app version is not a param. Firebase attaches it to every event, and it is the version that was
     * blocked.
     */
    data class AppUpgradePromptEvent(
        val action: Action,
    ) : AnalyticsEvent(
        name = "app_upgrade_prompt",
        rawProperties = mapOf(PROP_ACTION to action.value),
    ) {
        enum class Action(val value: String) {
            /** The screen came up. */
            SHOWN(VALUE_SHOWN),

            /** The rider tapped Update, which opens the store listing. Says nothing about whether they updated. */
            UPDATE_CLICK("update_click"),
        }
    }

    // endregion
}
