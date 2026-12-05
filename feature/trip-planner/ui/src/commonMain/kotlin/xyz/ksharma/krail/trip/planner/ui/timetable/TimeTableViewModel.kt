package xyz.ksharma.krail.trip.planner.ui.timetable

import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone.Companion.currentSystemDefault
import kotlinx.datetime.toLocalDateTime
import xyz.ksharma.krail.core.analytics.Analytics
import xyz.ksharma.krail.core.analytics.AnalyticsScreen
import xyz.ksharma.krail.core.analytics.event.AnalyticsEvent
import xyz.ksharma.krail.core.analytics.event.trackScreenViewEvent
import xyz.ksharma.krail.core.appinfo.KRAIL_WEBSITE_URL
import xyz.ksharma.krail.core.appreview.AppReviewManager
import xyz.ksharma.krail.core.appreview.DelightMoment
import xyz.ksharma.krail.core.connectivity.ConnectivityObserver
import xyz.ksharma.krail.core.connectivity.reconnections
import xyz.ksharma.krail.core.datetime.DateTimeHelper.isBefore
import xyz.ksharma.krail.core.datetime.DateTimeHelper.toApiDateString
import xyz.ksharma.krail.core.datetime.DateTimeHelper.toApiTimeString
import xyz.ksharma.krail.core.datetime.DateTimeHelper.toDepartureRelativeString
import xyz.ksharma.krail.core.datetime.DateTimeHelper.toHHMM
import xyz.ksharma.krail.core.datetime.DateTimeHelper.utcToLocalDateTimeAEST
import xyz.ksharma.krail.core.festival.FestivalManager
import xyz.ksharma.krail.core.festival.model.NoFestival
import xyz.ksharma.krail.core.festival.model.greetingAndEmoji
import xyz.ksharma.krail.core.log.log
import xyz.ksharma.krail.core.log.logError
import xyz.ksharma.krail.core.network.error.asNetworkError
import xyz.ksharma.krail.core.network.error.recoversOnReconnect
import xyz.ksharma.krail.core.remoteconfig.flag.Flag
import xyz.ksharma.krail.core.remoteconfig.flag.FlagKeys
import xyz.ksharma.krail.core.remoteconfig.flag.asBoolean
import xyz.ksharma.krail.core.share.ShareManager
import xyz.ksharma.krail.coroutines.ext.launchWithExceptionHandler
import xyz.ksharma.krail.feature.crowding.CarriageForecastRepository
import xyz.ksharma.krail.feature.track.TripDeepLinkEncoder
import xyz.ksharma.krail.sandook.Sandook
import xyz.ksharma.krail.sandook.SandookPreferences
import xyz.ksharma.krail.sandook.db.SelectServiceAlertsByJourneyId
import xyz.ksharma.krail.trip.planner.network.api.model.TripResponse
import xyz.ksharma.krail.trip.planner.network.api.ratelimit.RateLimiter
import xyz.ksharma.krail.trip.planner.network.api.service.DepArr
import xyz.ksharma.krail.trip.planner.network.api.service.TripPlanningService
import xyz.ksharma.krail.trip.planner.ui.state.alerts.ServiceAlert
import xyz.ksharma.krail.trip.planner.ui.state.datetimeselector.DateTimeSelectionItem
import xyz.ksharma.krail.trip.planner.ui.state.datetimeselector.JourneyTimeOptions
import xyz.ksharma.krail.trip.planner.ui.state.disruption.DisruptionFeed
import xyz.ksharma.krail.trip.planner.ui.state.disruption.DisruptionRepository
import xyz.ksharma.krail.trip.planner.ui.state.savedtrip.StopLabel
import xyz.ksharma.krail.trip.planner.ui.state.timetable.TimeTableState
import xyz.ksharma.krail.trip.planner.ui.state.timetable.TimeTableUiEvent
import xyz.ksharma.krail.trip.planner.ui.state.timetable.Trip
import xyz.ksharma.krail.trip.planner.ui.timetable.business.CarriageForecastLoader
import xyz.ksharma.krail.trip.planner.ui.timetable.business.DisruptionAnalytics
import xyz.ksharma.krail.trip.planner.ui.timetable.business.DisruptionLoader
import xyz.ksharma.krail.trip.planner.ui.timetable.business.NextTrainLoader
import xyz.ksharma.krail.trip.planner.ui.timetable.business.NextTrainSearch
import xyz.ksharma.krail.trip.planner.ui.timetable.business.buildJourneyListWithRawData
import xyz.ksharma.krail.trip.planner.ui.timetable.business.endpointProductClasses
import xyz.ksharma.krail.trip.planner.ui.timetable.business.withCarriages
import xyz.ksharma.krail.trip.planner.ui.timetable.business.withNextServices
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@Suppress("LongParameterList", "LargeClass")
class TimeTableViewModel(
    private val tripPlanningService: TripPlanningService,
    private val rateLimiter: RateLimiter,
    private val sandook: Sandook,
    private val preferences: SandookPreferences,
    private val analytics: Analytics,
    private val shareManager: ShareManager,
    private val ioDispatcher: CoroutineDispatcher,
    private val festivalManager: FestivalManager,
    val flag: Flag,
    private val appReviewManager: AppReviewManager,
    private val connectivity: ConnectivityObserver,
    private val tripTrackingDebugOverride: Boolean = true,
    /**
     * Wall-clock seam. Everything on this screen that asks "has this departed yet?",
     * "is this selection in the future?" or "how far away is this?" reads it from
     * here, so a test can decide what time it is. See `dateTimeModule`.
     */
    private val clock: Clock = Clock.System,
    carriageForecasts: CarriageForecastRepository? = null,
    disruptions: DisruptionRepository? = null,
) : ViewModel() {

    private val carriageLoader = CarriageForecastLoader(carriageForecasts, viewModelScope, ioDispatcher)

    private val disruptionLoader = DisruptionLoader(
        repository = disruptions,
        sandook = sandook,
        scope = viewModelScope,
        dispatcher = ioDispatcher,
        nowEpochSec = { clock.now().epochSeconds },
        onUnavailable = ::onDisruptionUnavailable,
    )

    private val disruptionAnalytics = DisruptionAnalytics(analytics)

    private val nextTrainLoader = NextTrainLoader(
        tripPlanningService = tripPlanningService,
        endpointProductClasses = { trip -> endpointProductClasses(sandook, trip) },
        scope = viewModelScope,
        dispatcher = ioDispatcher,
        nowEpochSec = { clock.now().epochSeconds },
    )

    private val _uiState: MutableStateFlow<TimeTableState> = MutableStateFlow(TimeTableState())
    val uiState: StateFlow<TimeTableState> = _uiState

    private var isWaitingForTransportToRefetch: Boolean = false

    init {
        // A rider walking out of a tunnel should get their board back without tapping
        // anything. reconnections() drops the current value, so this never fires on
        // subscription, only on a genuine transition back into connected.
        viewModelScope.launch {
            connectivity.reconnections().collect {
                if (isWaitingForTransportToRefetch) {
                    log("Transport returned after an offline failure, refetching")
                    isWaitingForTransportToRefetch = false
                    fetchTrip()
                }
            }
        }
    }

    private val _isLoading: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading
        // Will start fetching the trip as soon as the screen is visible, which means if android-app goes
        // to background and come back up again, the API call will be made.
        // Probably good to have data up to date.
        .onStart {
            log("onStart: Fetching Trip")
            updateMapsAvailability()
            updateLoadingEmoji()
            fetchTrip()
            analytics.trackScreenViewEvent(screen = AnalyticsScreen.TimeTable)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SCREEN_VISIBILITY_GRACE.inWholeMilliseconds),
            initialValue = true,
        )

    private val _isActive: MutableStateFlow<Boolean> = MutableStateFlow(false)

    /**
     * Flow that updates time text every 10 seconds while the screen is visible.
     * Uses WhileSubscribed to automatically stop when no collectors are active.
     */
    val isActive: StateFlow<Boolean> = _isActive.onStart {
        while (true) {
            if (_uiState.value.journeyList.isEmpty().not()) {
                updateTimeText()
            }
            delay(REFRESH_TIME_TEXT_DURATION)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(SCREEN_VISIBILITY_GRACE.inWholeMilliseconds),
        initialValue = true,
    )

    private val _autoRefreshTimeTable: MutableStateFlow<Boolean> = MutableStateFlow(false)

    /**
     * Flow that auto-refreshes timetable every 30 seconds while the screen is visible.
     * Uses WhileSubscribed to automatically stop when no collectors are active (screen not visible).
     * This ensures we don't make API calls in the background when the user has navigated away.
     */
    val autoRefreshTimeTable: StateFlow<Boolean> = _autoRefreshTimeTable.onStart {
        while (true) {
            val hasJourneys = _uiState.value.journeyList.isEmpty().not()
            val hasError = _uiState.value.isError

            if ((hasJourneys || hasError) && shouldAutoRefresh(dateTimeSelectionItem, clock.now())) {
                rateLimiter.triggerEvent()
            }

            delay(AUTO_REFRESH_TIME_TABLE_DURATION)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(SCREEN_VISIBILITY_GRACE.inWholeMilliseconds),
        initialValue = true,
    )

    private val _expandedJourneyId: MutableStateFlow<String?> = MutableStateFlow(null)
    val expandedJourneyId: StateFlow<String?> = _expandedJourneyId

    // Track previous trip to determine if we need to reload data
    private var previousTripId: String? = null

    private var tripInfo: Trip? = null
    private val unselectedModes: MutableSet<Int> = mutableSetOf() // all are selected by default

    @VisibleForTesting
    var dateTimeSelectionItem: DateTimeSelectionItem? = null

    private var fetchTripJob: Job? = null

    // Greeting cached per calendar day, not per ViewModel. See greetingAndEmoji().
    private var greetingDay: LocalDate? = null
    private var greetingForDay: Pair<String, String>? = null

    private var lastInitializedRouteFromTo: Pair<String, String>? = null

    // One ending per prompt: onCleared and the screen-left watcher can both reach
    // the abandonment report.
    private var savePromptAbandonReported = false

    /**
     * Cache of trips. Key is [TimeTableState.JourneyCardInfo.journeyId] and value is
     * [TimeTableState.JourneyCardInfo].
     *
     * This list will be displayed in the UI.
     */
    @VisibleForTesting
    val journeys: MutableMap<String, TimeTableState.JourneyCardInfo> = mutableMapOf()

    /** Future trips fetched via "Load More". Survives auto-refresh; cleared on trip/time reset. */
    @VisibleForTesting
    val loadMoreJourneys: MutableMap<String, TimeTableState.JourneyCardInfo> = mutableMapOf()

    /** Past trips fetched via "Show Previous". Survives auto-refresh; cleared on trip/time reset. */
    @VisibleForTesting
    val previousJourneysCache: MutableMap<String, TimeTableState.JourneyCardInfo> = mutableMapOf()

    private var loadMoreCount: Int = 0
    private var loadMoreFetchJob: Job? = null
    private var loadPreviousFetchJob: Job? = null

    private val rawJourneyDataByJourneyId: MutableMap<String, TripResponse.Journey> = mutableMapOf()

    private val isMapsAvailable: Boolean by lazy {
        flag.getFlagValue(FlagKeys.JOURNEY_MAPS_AVAILABLE.key)
            .asBoolean(fallback = false)
    }

    private val isNextServiceEnabled: Boolean by lazy {
        flag.getFlagValue(FlagKeys.CROWDING_NEXT_SERVICE_ENABLED.key)
            .asBoolean(fallback = false)
    }

    init {
        // Single VM-lifetime observer so DB updates always reach the UI even if
        // the screen briefly unsubscribes across config changes. Mirrors
        // SearchStopViewModel's pattern; we deliberately skip the seed-on-empty
        // branch since SearchStopViewModel owns label seeding.
        observeStopLabels()
        observeSavePromptAbandonment()
    }

    /**
     * Get raw journey data by ID for map visualization.
     */
    fun getRawJourneyById(journeyId: String): TripResponse.Journey? =
        rawJourneyDataByJourneyId[journeyId]

    /**
     * Initialize trip from entry.
     * Handles trip loading and ensures ViewModel state stays in sync.
     *
     * IMPORTANT: This method tracks the last initialized route to prevent
     * reinitialization when navigating back from child screens (like JourneyMapScreen).
     * This preserves state when user goes: TimeTable → Map → Back.
     */
    fun initializeTrip(
        fromStopId: String,
        fromStopName: String,
        toStopId: String,
        toStopName: String,
        forceReload: Boolean = false,
        dateTimeSelectionJson: String? = null,
    ) {
        val currentRoute = Pair(fromStopId, toStopId)
        // Check if this is the EXACT SAME route we just initialized.
        //
        // forceReload distinguishes a FRESH navigation (new nav entry pushed —
        // the route key is the source of truth, even when a surviving VM still
        // holds an in-place edited/reversed trip for the same key) from a
        // RESTORED composition (rotation / back-from-map — preserve whatever
        // trip the VM currently holds). Without it, a VM that outlives its nav
        // entry briefly shows the edited trip when the user re-opens the same
        // saved trip from SavedTrips.
        if (!forceReload && lastInitializedRouteFromTo == currentRoute) {
            log("🗺️ initializeTrip: SKIPPING - Same route already initialized, preserving state!")
            // Don't reinitialize - this is likely navigation back from map
            // State is already correct, no need to call onLoadTimeTable
            return
        }

        // Different route - update tracking and proceed with initialization
        lastInitializedRouteFromTo = currentRoute

        val trip = Trip(
            fromStopId = fromStopId,
            fromStopName = fromStopName,
            toStopId = toStopId,
            toStopName = toStopName,
        )

        log("🗺️ Previous trip: ${tripInfo?.let { "${it.fromStopId} → ${it.toStopId}" } ?: "null"}")
        log("🗺️ New trip: ${trip.fromStopId} → ${trip.toStopId}")
        log("🗺️ Trip changed: ${trip != tripInfo}")

        // Call LoadTimeTable - it will handle logic:
        // - If trip changed: Clear date/time, clear cache, fetch from API
        // - If same trip (rotation/nav back): Preserve state, skip API call
        //
        // The route's own selection is handed to it rather than applied afterwards. Applying
        // it after would mean two fetches: one for "now" and one for the time the rider
        // actually asked for, with the wrong one able to land second.
        onLoadTimeTable(trip, dateTimeSelection = dateTimeSelectionJson?.let(DateTimeSelectionItem::fromJsonString))
    }

    fun onEvent(event: TimeTableUiEvent) {
        when (event) {
            is TimeTableUiEvent.LoadTimeTable -> onLoadTimeTable(event.trip)

            is TimeTableUiEvent.JourneyCardClicked -> onJourneyCardClicked(event.journeyId)

            TimeTableUiEvent.SeatTipOpened -> analytics.trackSeatTipOpened()

            TimeTableUiEvent.SaveTripButtonClicked -> onSaveTripButtonClicked()

            TimeTableUiEvent.ReverseTripButtonClicked -> onReverseTripButtonClicked()

            TimeTableUiEvent.RetryButtonClicked -> {
                analytics.track(
                    AnalyticsEvent.RetryApiEvent(
                        source = AnalyticsEvent.RetryApiEvent.Source.TIMETABLE,
                    ),
                )
                onRetry()
            }

            is TimeTableUiEvent.DateTimeSelectionChanged -> {
                onDateTimeSelectionChanged(item = event.dateTimeSelectionItem)
            }

            TimeTableUiEvent.AnalyticsDateTimeSelectorClicked -> {
                analytics.track(
                    AnalyticsEvent.PlanTripClickEvent(
                        fromStopId = tripInfo?.fromStopId ?: "NA",
                        toStopId = tripInfo?.toStopId ?: "NA",
                    ),
                )
            }

            is TimeTableUiEvent.AnalyticsJourneyLegClicked -> {
                analytics.track(
                    AnalyticsEvent.JourneyLegClickEvent(
                        expanded = event.expanded,
                        transportMode = event.transportMode,
                        lineName = event.lineName,
                    ),
                )
            }

            is TimeTableUiEvent.ModeSelectionChanged -> onModeSelectionChanged(event.unselectedModes)

            is TimeTableUiEvent.ModeClicked -> trackOnModeClickEvent(event.displayModeSelectionRow)

            TimeTableUiEvent.BackClick -> trackBackClickEvent()

            is TimeTableUiEvent.ShareJourneyClicked -> onShareJourneyClicked(event)

            TimeTableUiEvent.LoadMoreTrips -> onLoadMoreTrips()

            TimeTableUiEvent.LoadPreviousTrips -> onLoadPreviousTrips()

            is TimeTableUiEvent.OriginDestinationStopHeaderClicked -> trackStopHeaderClick(event)

            is TimeTableUiEvent.DeparturesIconClicked -> trackDeparturesIconClick(event)

            is TimeTableUiEvent.TripStopChanged -> onTripStopChanged(event)

            TimeTableUiEvent.SaveTripPromptAccepted -> onSaveTripPromptAccepted()

            TimeTableUiEvent.SaveTripPromptDismissed -> onSaveTripPromptDismissed()

            TimeTableUiEvent.SaveTripPromptDisplayed -> onSavePromptDisplayed()

            TimeTableUiEvent.DisruptionBannerDisplayed -> onDisruptionBannerDisplayed()

            TimeTableUiEvent.DisruptionBannerExpanded -> trackDisruptionTile(expand = true)

            is TimeTableUiEvent.DisruptionBannerCtaClicked -> trackDisruptionTile(ctaUrl = event.url)
        }
    }

    /**
     * The banner composed, so it reached the screen. Same reasoning as [onSavePromptDisplayed]: a
     * banner held in state may never be scrolled to.
     */
    private fun onDisruptionBannerDisplayed() {
        val banner = _uiState.value.disruptionBanner
        val trip = tripInfo ?: return
        disruptionAnalytics.trackShown(banner, trip, visibleJourneyCount = _uiState.value.journeyList.size)
    }

    private fun onDisruptionUnavailable(feed: DisruptionFeed) {
        val trip = tripInfo ?: return
        disruptionAnalytics.trackUnavailable(feed, trip)
    }

    private fun trackDisruptionTile(expand: Boolean? = null, ctaUrl: String? = null) {
        val banner = _uiState.value.disruptionBanner
        disruptionAnalytics.trackTile(banner, expand = expand, ctaUrl = ctaUrl)
    }

    private fun trackStopHeaderClick(event: TimeTableUiEvent.OriginDestinationStopHeaderClicked) {
        trackStopHeaderClick(
            stopId = event.stopId,
            stopName = event.stopName,
            isOrigin = event.isOrigin,
            action = AnalyticsEvent.TimeTableStopHeaderClickEvent.ACTION_EDIT_SEARCH,
        )
    }

    private fun trackDeparturesIconClick(event: TimeTableUiEvent.DeparturesIconClicked) {
        // Same surface and params as the stop-name tap — folded into the same
        // event as action=open_departures instead of a separate event name.
        trackStopHeaderClick(
            stopId = event.stopId,
            stopName = event.stopName,
            isOrigin = event.isOrigin,
            action = AnalyticsEvent.TimeTableStopHeaderClickEvent.ACTION_OPEN_DEPARTURES,
        )
    }

    private fun trackStopHeaderClick(
        stopId: String,
        stopName: String,
        isOrigin: Boolean,
        action: String,
    ) {
        analytics.track(
            AnalyticsEvent.TimeTableStopHeaderClickEvent(
                stopId = stopId,
                stopName = stopName,
                isOrigin = isOrigin,
                tripFromStopId = tripInfo?.fromStopId.orEmpty(),
                tripToStopId = tripInfo?.toStopId.orEmpty(),
                action = action,
            ),
        )
    }

    private fun observeStopLabels() {
        viewModelScope.launchWithExceptionHandler<TimeTableViewModel>(ioDispatcher) {
            sandook.observeStopLabels()
                .distinctUntilChanged()
                .collectLatest { rows ->
                    val labels = rows.map { row ->
                        StopLabel(
                            emoji = row.emoji,
                            label = row.label,
                            stopId = row.stop_id,
                            stopName = row.stop_name,
                        )
                    }.toImmutableList()
                    updateUiState { copy(stopLabels = labels) }
                }
        }
    }

    private fun trackOnModeClickEvent(displayModeSelectionRow: Boolean) {
        analytics.track(
            AnalyticsEvent.ModeClickEvent(
                fromStopId = tripInfo?.fromStopId ?: "NA",
                toStopId = tripInfo?.toStopId ?: "NA",
                displayModeSelectionRow = displayModeSelectionRow,
            ),
        )
    }

    private fun onModeSelectionChanged(unselectedModes: Set<Int>) {
        if (hasModeSelectionChanged(unselectedModes)) {
            this.unselectedModes.clear()
            this.unselectedModes.addAll(unselectedModes)

            // All three caches were built under the old filter. Clear them so no
            // old-mode journeys survive into the re-fetched list. journeys must also
            // be cleared here (not just in updateTripsCache) because startedJourneyList
            // is derived from journeys before the clear, and would re-introduce
            // old-mode trips into the new results otherwise.
            journeys.clear()
            loadMoreJourneys.clear()
            previousJourneysCache.clear()
            // Old-mode raw journey data must not survive into the re-fetched list
            // (this path clears caches inline instead of via resetPaginationCaches()).
            rawJourneyDataByJourneyId.clear()
            loadMoreCount = 0

            // call api
            rateLimiter.triggerEvent()
            updateUiState {
                copy(
                    isLoading = true,
                    unselectedModes = this@TimeTableViewModel.unselectedModes.toImmutableSet(),
                )
            }

            // analytics
            analytics.track(
                AnalyticsEvent.ModeSelectionDoneEvent(
                    fromStopId = tripInfo?.fromStopId ?: "NA",
                    toStopId = tripInfo?.toStopId ?: "NA",
                    unselectedProductClasses = this.unselectedModes,
                ),
            )
        } else {
            // do nothing.
            log("Mode selection not changed")
        }
    }

    private fun hasModeSelectionChanged(unselectedModes: Set<Int>): Boolean {
        log("hasModeSelectionChanged - OLD: ${this.unselectedModes} NEW: $unselectedModes")
        return this.unselectedModes != unselectedModes
    }

    @OptIn(ExperimentalTime::class)
    private fun onDateTimeSelectionChanged(item: DateTimeSelectionItem?) {
        log("DateTimeSelectionChanged: $item")
        // Verify if date time selection has actually changed, otherwise, api will be called unnecessarily.
        if (dateTimeSelectionItem != item) {
            updateUiState { copy(isLoading = true) }
            dateTimeSelectionItem = item
            journeys.clear() // Clear cache trips when date time selection changed.
            resetPaginationCaches()
            sandook.clearAlerts()
            rateLimiter.triggerEvent()

            analytics.track(
                AnalyticsEvent.DateTimeSelectEvent(
                    dayOfWeek = item?.date?.dayOfWeek?.name ?: clock.now()
                        .toLocalDateTime(currentSystemDefault()).dayOfWeek.name,
                    time = item?.toHHMM() ?: clock.now()
                        .toLocalDateTime(currentSystemDefault()).toHHMM(),
                    journeyOption = item?.option?.name ?: JourneyTimeOptions.LEAVE.name,
                    isReset = item == null,
                ),
            )
        }
    }

    @VisibleForTesting
    fun fetchTrip() {
        log("fetchTrip API Call")
        fetchTripJob?.cancel()
        // Starts beside the trip call, never before or inside it: the results do not wait for alerts.
        tripInfo?.let { trip -> disruptionLoader.refresh(trip) { updateUiStateWithFilteredTrips() } }
        updateUiState { copy(silentLoading = true) }
        fetchTripJob = viewModelScope.launch(ioDispatcher) {
            rateLimiter.rateLimitFlow {
                log("rateLimitFlow block obj:$rateLimiter and coroutine: $this")
                updateUiState { copy(silentLoading = true) }
                loadTrip()
            }.catch { e ->
                log("Error while fetching trip: $e")
            }.collectLatest { result ->
                handleTripResult(result)
            }
        }
    }

    /**
     * Applies a [loadTrip] result to UI state. Shared by the rate-limited [fetchTrip] auto-refresh
     * path and the immediate [onRetry] path.
     */
    private suspend fun handleTripResult(result: Result<TripResponse>) {
        updateUiState { copy(silentLoading = false) }
        result.onSuccess { response ->
            isWaitingForTransportToRefetch = false
            updateUiState { copy(networkError = null) }
            updateTripsCache(response)
            updateUiStateWithFilteredTrips()
            carriageLoader.refreshFor(_uiState.value.journeyList) { updateUiStateWithFilteredTrips() }
            // The timetable loaded without error: arm a review ask to fire once the user
            // navigates back to the calm Saved Trips screen. Idempotent, so a background
            // auto-refresh re-arming the same moment is harmless.
            appReviewManager.onDelightMoment(DelightMoment.TIMETABLE_VIEWED)
        }.onFailure { throwable ->
            // fetchTrip() runs on every screen-visible (onStart) and every auto-refresh.
            // A failure on one of those silent/background refreshes must NOT blow away
            // journeys already on screen, otherwise returning to the app or a flaky
            // 30s refresh flips the whole screen to the error state. Only surface the
            // full error screen when there is nothing to show.
            val hasData = _uiState.value.journeyList.isNotEmpty()
            val networkError = throwable.asNetworkError()
            // Track the error screen as a screen view, but only on the transition
            // into the error state (not on every failed auto-refresh while errored).
            if (!hasData && !_uiState.value.isError) {
                analytics.trackScreenViewEvent(screen = AnalyticsScreen.TimeTableError)
            }
            // Only NetworkError.Offline sets this. An NSW outage or a changed response
            // shape is not fixed by reconnecting, because the connection was never the
            // problem. Set even when journeys are still on screen: a stale board the rider
            // can read is exactly the case worth refreshing the moment transport returns.
            isWaitingForTransportToRefetch = networkError.recoversOnReconnect
            updateUiState {
                copy(isLoading = false, isError = !hasData, networkError = networkError)
            }
        }
    }

    @OptIn(ExperimentalTime::class)
    @VisibleForTesting
    suspend fun updateTripsCache(response: TripResponse) = withContext(ioDispatcher) {
        val (newJourneyList, newRawDataMap) = response.buildJourneyListWithRawData()

        // Update raw journey data map
        rawJourneyDataByJourneyId.putAll(newRawDataMap)

        val now = clock.now()
        val startedJourneyList = journeys.values
            .filter {
                // Find list of journeys that have started.
                it.hasJourneyStarted(now)
            }
            .filterNot {
                // If a journey has ended then remove it from the cache.
                // This is to avoid displaying ended journeys.
                // The threshold time is set to 10 minutes.
                val thresholdTime = now.minus(JOURNEY_ENDED_CACHE_THRESHOLD_TIME)
                Instant.parse(it.destinationUtcDateTime).isBefore(thresholdTime)
            }
            .filterNot {
                // Those trips that are started / saved in cache but still part of new api data.
                newJourneyList?.any { newJourney -> newJourney.journeyId == it.journeyId } == true
            }
            .sortedBy {
                // Sort by chronological order, from earliest to latest
                Instant.parse(it.originUtcDateTime)
            }
            .takeLast(MAX_STARTED_JOURNEY_DISPLAY_THRESHOLD)

        // Clear all journeys and re-create using started trips(cache) and new api data.
        journeys.clear()
        newJourneyList?.associateBy { it.journeyId }?.let { journeys.putAll(it) }
        journeys.putAll(startedJourneyList.associateBy { it.journeyId })

        startedJourneyList.forEach {
            log(
                "TripsCache - Started tripCode:[${it.journeyId}], Time: ${
                    it.originUtcDateTime.utcToLocalDateTimeAEST().toHHMM()
                }",
            )
        }
        newJourneyList?.forEach {
            log(
                "TripsCache - New tripCode:[${it.journeyId}], Time: ${
                    it.originUtcDateTime.utcToLocalDateTimeAEST().toHHMM()
                }",
            )
        }

        // Prune load-more cache: remove any entry whose departure time falls on or before
        // the latest trip returned by this fresh auto-refresh. This guarantees that cancelled
        // or rescheduled future trips eventually fall off rather than haunting the list.
        // Trips still beyond the fresh window are untouched — they are genuinely future.
        // See: feature/trip-planner/ui/docs/timetable_cache_architecture.md § Staleness Pruning
        pruneStaleLoadMoreEntries()
    }

    @OptIn(ExperimentalTime::class)
    @VisibleForTesting
    fun pruneStaleLoadMoreEntries() {
        val latestFreshInstant = journeys.values
            .maxByOrNull { Instant.parse(it.originUtcDateTime) }
            ?.let { Instant.parse(it.originUtcDateTime) }
            ?: return

        val staleKeys = loadMoreJourneys
            .filterValues { Instant.parse(it.originUtcDateTime) <= latestFreshInstant }
            .keys
            .toList()

        staleKeys.forEach {
            log("TripsCache - Pruned stale load-more trip: $it")
            loadMoreJourneys.remove(it)
        }
    }

    /**
     * Drops journeys that use any de-selected transport mode.
     *
     * The NSW trip API does not reliably honour the `exclMOT` exclusion params we send — it
     * still returns excluded modes (e.g. de-selecting Train still yields train journeys). We
     * therefore filter defensively on the client so the user's mode selection is always
     * respected. A multi-modal journey is dropped if ANY of its legs uses an excluded mode.
     *
     * Footpath/walk (productClass 99) is not a selectable mode and never appears in
     * [TimeTableState.JourneyCardInfo.transportModeLines], so it is never excluded.
     */
    private fun List<TimeTableState.JourneyCardInfo>.excludeUnselectedModes(): List<TimeTableState.JourneyCardInfo> =
        if (unselectedModes.isEmpty()) {
            this
        } else {
            filterNot { journey ->
                journey.transportModeLines.any { it.transportMode.productClass in unselectedModes }
            }
        }

    private fun updateUiStateWithFilteredTrips() {
        // Main list = current-window journeys + load-more (future) journeys, sorted chronologically.
        val mergedJourneys = (journeys.values + loadMoreJourneys.values)
            .distinctBy { it.journeyId }
        val journeyList = updateJourneyCardInfoTimeText(mergedJourneys)
            .excludeUnselectedModes()
            .withCarriages(carriageLoader.index)
            .withNextServices(destinationName = tripInfo?.toStopName, enabled = isNextServiceEnabled)
            .sortedBy { it.originUtcDateTime.utcToLocalDateTimeAEST() }
            .toImmutableList()

        // Previous list = past journeys fetched via "Show Previous".
        val previousJourneyList = updateJourneyCardInfoTimeText(previousJourneysCache.values.toList())
            .excludeUnselectedModes()
            .sortedBy { it.originUtcDateTime.utcToLocalDateTimeAEST() }
            .toImmutableList()

        val trackingEnabled = tripTrackingDebugOverride
        val deepLinkUrls = tripInfo?.let { trip ->
            journeyList.mapNotNull { journey ->
                val url = if (trackingEnabled) {
                    TripDeepLinkEncoder.encode(
                        fromStopId = trip.fromStopId,
                        fromStopName = trip.fromStopName,
                        toStopId = trip.toStopId,
                        toStopName = trip.toStopName,
                        departureUtcDateTime = journey.originUtcDateTime,
                        legs = journey.legs,
                        excludedProductClasses = unselectedModes,
                    ) ?: return@mapNotNull null
                } else {
                    KRAIL_WEBSITE_URL
                }
                journey.journeyId to url
            }.toMap().toImmutableMap()
        }
        log("[SHARE] deep link URLs computed — ${deepLinkUrls?.size ?: 0} journeys encoded for sharing")

        // The API returned journeys but the user's mode selection filtered them all out.
        // Distinct from "API returned nothing" so the UI can show a mode-specific hint
        // instead of the generic "no route found" message.
        val emptyDueToModeFilter = unselectedModes.isNotEmpty() &&
            mergedJourneys.isNotEmpty() && journeyList.isEmpty()
        val nextTrain = nextTrainBanner(journeyList)

        updateUiState {
            copy(
                isLoading = false,
                journeyList = journeyList,
                previousJourneyList = previousJourneyList,
                isError = false,
                emptyDueToModeFilter = emptyDueToModeFilter,
                deepLinkUrls = deepLinkUrls ?: this.deepLinkUrls,
                canLoadMore = PAGINATION_ENABLED && journeyList.isNotEmpty() &&
                    loadMoreCount < MAX_LOAD_MORE_COUNT,
                paginationEnabled = PAGINATION_ENABLED,
                disruptionBanner = disruptionLoader.bannerFor(journeyList, unselectedModes, nextTrain),
            )
        }
    }

    /** The next train-only departure, when no result is by train (ERD section 11). Loads beside the results. */
    private fun nextTrainBanner(journeyList: List<TimeTableState.JourneyCardInfo>) = tripInfo?.let { trip ->
        nextTrainLoader.bannerFor(
            search = NextTrainSearch(
                trip = trip,
                date = dateTimeSelectionItem?.toYYYYMMDD(),
                time = dateTimeSelectionItem?.toHHMM(),
                isLeaving = dateTimeSelectionItem?.option != JourneyTimeOptions.ARRIVE,
                unselectedModes = unselectedModes.toSet(),
            ),
            journeys = journeyList,
            onChanged = ::updateUiStateWithFilteredTrips,
        )
    }

    /**
     * Resolves whether the one-tap "Save this trip?" prompt should be visible
     * for the trip being loaded, and burns the per-session allowance the first
     * time it resolves true.
     *
     * Deliberately does **not** fire the shown event: eligibility is not display.
     * The prompt is an item in the timetable list, so resolving it true only means
     * it was put into state, not that it ever reached the screen. The event fires
     * from [onSavePromptDisplayed] when the item actually composes.
     *
     * Only users with ZERO saved trips ever see the prompt — once any trip is
     * saved the user has discovered the feature and the nudge is pointless.
     * Frequency rules (story A2): at most once per app session, and stop after
     * [MAX_SAVE_TRIP_PROMPT_DISMISSALS] dismissals for the same pair.
     */
    private fun resolveSavePromptOnLoad(trip: Trip): Boolean {
        // Already on screen (e.g. same-trip re-init) — keep it there.
        if (_uiState.value.showSaveTripPrompt) return true
        val eligible = !savePromptShownInSession &&
            sandook.selectAllTrips().isEmpty() &&
            promptDismissCount(trip) < MAX_SAVE_TRIP_PROMPT_DISMISSALS
        if (!eligible) return false
        savePromptShownInSession = true
        return true
    }

    /**
     * The prompt reached the screen. Fired from composition rather than from
     * eligibility so `save_trip_prompt_shown` counts prompts riders could actually
     * see; a prompt resolved into state but never scrolled to used to count as
     * shown and inflated every rate measured against it.
     *
     * Guarded because a list item recomposes freely: one shown event per prompt.
     */
    private fun onSavePromptDisplayed() {
        if (savePromptDisplayTracked) return
        savePromptDisplayTracked = true
        analytics.track(
            AnalyticsEvent.SaveTripPromptShownEvent(
                variant = AnalyticsEvent.SaveTripPromptShownEvent.VARIANT_PLAIN,
            ),
        )
    }

    private fun promptDismissCount(trip: Trip): Long {
        val prefix = SandookPreferences.KEY_SAVE_TRIP_PROMPT_DISMISSALS_PREFIX
        val canonicalCount = preferences.getLong(prefix + trip.tripId) ?: 0L
        // tripId used to be the two stop IDs concatenated without a separator. Keep honouring
        // those persisted counters after moving saved trips to the canonical pair identity.
        val legacyCount = preferences.getLong(prefix + trip.fromStopId + trip.toStopId) ?: 0L
        return maxOf(canonicalCount, legacyCount)
    }

    private fun onSaveTripPromptAccepted() {
        val trip = tripInfo ?: return
        viewModelScope.launch(ioDispatcher) {
            analytics.track(
                AnalyticsEvent.SaveTripClickEvent(
                    fromStopId = trip.fromStopId,
                    toStopId = trip.toStopId,
                    source = AnalyticsEvent.SaveTripClickEvent.SOURCE_PROMPT,
                ),
            )
            analytics.track(
                AnalyticsEvent.SaveTripPromptActionEvent(
                    accepted = true,
                    variant = AnalyticsEvent.SaveTripPromptShownEvent.VARIANT_PLAIN,
                ),
            )
            sandook.insertOrReplaceTrip(
                tripId = trip.tripId,
                fromStopId = trip.fromStopId,
                fromStopName = trip.fromStopName,
                toStopId = trip.toStopId,
                toStopName = trip.toStopName,
            )
            log("Saved Trip (Prompt): $trip")
            updateUiState { copy(isTripSaved = true, showSaveTripPrompt = false) }
            appReviewManager.onDelightMoment(DelightMoment.TRIP_SAVED)
        }
    }

    private fun onSaveTripPromptDismissed() {
        val trip = tripInfo ?: return
        updateUiState { copy(showSaveTripPrompt = false) }
        viewModelScope.launch(ioDispatcher) {
            val newCount = promptDismissCount(trip) + 1
            preferences.setLong(
                key = SandookPreferences.KEY_SAVE_TRIP_PROMPT_DISMISSALS_PREFIX + trip.tripId,
                value = newCount,
            )
            analytics.track(
                AnalyticsEvent.SaveTripPromptActionEvent(
                    accepted = false,
                    variant = AnalyticsEvent.SaveTripPromptShownEvent.VARIANT_PLAIN,
                    dismissCount = newCount.toInt(),
                    reason = AnalyticsEvent.SaveTripPromptActionEvent.DismissReason.EXPLICIT,
                ),
            )
        }
    }

    private suspend fun loadTrip(): Result<TripResponse> = withContext(ioDispatcher) {
        log("loadTrip API Call")
        require(
            tripInfo != null && tripInfo!!.fromStopId.isNotEmpty() && tripInfo!!.toStopId.isNotEmpty(),
        ) { "Trip Info is null or empty" }

        // The service returns the Result now, so the runCatching/Result.success/getOrElse
        // dance this used to do is gone. Its failure carries a typed NetworkError.
        tripPlanningService.trip(
            originStopId = tripInfo!!.fromStopId,
            destinationStopId = tripInfo!!.toStopId,
            date = dateTimeSelectionItem?.toYYYYMMDD(),
            time = dateTimeSelectionItem?.toHHMM(),
            depArr = when (dateTimeSelectionItem?.option) {
                JourneyTimeOptions.LEAVE -> DepArr.DEP
                JourneyTimeOptions.ARRIVE -> DepArr.ARR
                else -> DepArr.DEP
            },
            excludeProductClassSet = unselectedModes,
        )
    }

    /** Clears load-more and previous-trip caches and resets the pagination counter. */
    private fun resetPaginationCaches() {
        loadMoreJourneys.clear()
        previousJourneysCache.clear()
        // Raw journey data backs the journey map. Every caller of this also clears
        // `journeys` and triggers a re-fetch (which repopulates initial raw data via
        // updateTripsCache), so clearing here prevents the map from leaking or serving
        // stale load-more/previous journeys after a date-time or reverse-trip reset.
        rawJourneyDataByJourneyId.clear()
        loadMoreCount = 0
        loadMoreFetchJob?.cancel()
        loadPreviousFetchJob?.cancel()
    }

    /**
     * Fetches the next page of future trips starting just after the last shown departure.
     * Results are merged into [loadMoreJourneys] so auto-refresh cannot overwrite them.
     */
    @OptIn(ExperimentalTime::class)
    private fun onLoadMoreTrips() {
        trackLoadMoreClick()
        if (loadMoreCount >= MAX_LOAD_MORE_COUNT) return
        val allJourneys = (journeys.values + loadMoreJourneys.values)
        val lastInstant = allJourneys
            .maxByOrNull { Instant.parse(it.originUtcDateTime) }
            ?.let { Instant.parse(it.originUtcDateTime) }
            ?: return

        val fromInstant = lastInstant.plus(1.minutes)
        val date = fromInstant.toApiDateString()
        val time = fromInstant.toApiTimeString()

        updateUiState { copy(isLoadingMore = true) }
        loadMoreFetchJob?.cancel()
        loadMoreFetchJob = viewModelScope.launch(ioDispatcher) {
            loadTripAtTime(date = date, time = time).onSuccess { response ->
                val (newJourneys, newRawDataMap) = response.buildJourneyListWithRawData()
                // Keep raw journey data so the journey map can resolve coordinates for
                // load-more journeys via getRawJourneyById(). Without this the map is empty.
                rawJourneyDataByJourneyId.putAll(newRawDataMap)
                newJourneys?.forEach { journey ->
                    if (!loadMoreJourneys.containsKey(journey.journeyId) &&
                        !journeys.containsKey(journey.journeyId)
                    ) {
                        loadMoreJourneys[journey.journeyId] = journey
                    }
                }
                loadMoreCount++
                updateUiStateWithFilteredTrips()
            }.onFailure {
                logError("Load more trips failed", it)
            }
            updateUiState { copy(isLoadingMore = false) }
        }
    }

    /**
     * Fetches the services running immediately before the earliest one currently shown.
     * Results are stored in [previousJourneysCache].
     *
     * The request is anchored with [DepArr.ARR] on the earliest shown journey's *arrival*
     * time, so the API walks backwards from that point and the page it returns is contiguous
     * with what is already on screen.
     *
     * It used to be anchored with [DepArr.DEP] a fixed hour behind the earliest departure,
     * which asked the API for the *first* page of trips departing after that instant. A page
     * holds at most six journeys, so on any route running more often than that the trips
     * nearest the current list — the ones a rider is actually looking for — fell off the end
     * of the page and were never fetched. Central to Town Hall lost a 46-minute block of
     * departures that way. Raising the page size does not fix it: the API silently drops back
     * to four journeys above `calcNumberOfTrips=10`, so the hole shrinks but never closes.
     */
    @OptIn(ExperimentalTime::class)
    private fun onLoadPreviousTrips() {
        trackLoadPreviousClick()
        val allJourneys = (previousJourneysCache.values + journeys.values + loadMoreJourneys.values)
        val earliestJourney = allJourneys
            .minByOrNull { Instant.parse(it.originUtcDateTime) }
            ?: return
        val firstInstant = Instant.parse(earliestJourney.originUtcDateTime)

        // Anchor on arrival because depArr=arr is measured at the destination. Falling back to
        // the departure instant only costs one page's worth of overlap, never a gap.
        val anchorInstant = runCatching { Instant.parse(earliestJourney.destinationUtcDateTime) }
            .getOrDefault(firstInstant)
        val date = anchorInstant.toApiDateString()
        val time = anchorInstant.toApiTimeString()

        updateUiState { copy(isLoadingPrevious = true) }
        loadPreviousFetchJob?.cancel()
        loadPreviousFetchJob = viewModelScope.launch(ioDispatcher) {
            loadTripAtTime(date = date, time = time, depArr = DepArr.ARR).onSuccess { response ->
                val (newJourneys, newRawDataMap) = response.buildJourneyListWithRawData()
                // Keep raw journey data so the journey map can resolve coordinates for
                // previous journeys via getRawJourneyById(). Without this the map is empty.
                rawJourneyDataByJourneyId.putAll(newRawDataMap)
                newJourneys
                    ?.filter { Instant.parse(it.originUtcDateTime).isBefore(firstInstant) }
                    ?.forEach { journey ->
                        previousJourneysCache[journey.journeyId] = journey
                    }
                updateUiStateWithFilteredTrips()
            }.onFailure {
                logError("Load previous trips failed", it)
            }
            updateUiState { copy(isLoadingPrevious = false) }
        }
    }

    @OptIn(ExperimentalTime::class)
    private fun trackLoadMoreClick() {
        val info = tripInfo ?: return
        val visibleList = _uiState.value.journeyList
        val now = clock.now()
        val latestMinutes = visibleList
            .mapNotNull { runCatching { Instant.parse(it.originUtcDateTime) }.getOrNull() }
            .maxOrNull()
            ?.let { (it - now).inWholeMinutes.toInt() }
            ?: 0
        analytics.track(
            AnalyticsEvent.TimeTableLoadMoreClickEvent(
                fromStopId = info.fromStopId,
                toStopId = info.toStopId,
                loadMoreCount = loadMoreCount,
                isCustomDateTime = dateTimeSelectionItem != null,
                latestVisibleDepartureMinutesFromNow = latestMinutes,
                visibleJourneyCount = visibleList.size,
            ),
        )
    }

    @OptIn(ExperimentalTime::class)
    private fun trackLoadPreviousClick() {
        val info = tripInfo ?: return
        val visibleList = _uiState.value.journeyList
        val now = clock.now()
        val earliestMinutes = visibleList
            .mapNotNull { runCatching { Instant.parse(it.originUtcDateTime) }.getOrNull() }
            .minOrNull()
            ?.let { (it - now).inWholeMinutes.toInt() }
            ?: 0
        analytics.track(
            AnalyticsEvent.TimeTableLoadPreviousClickEvent(
                fromStopId = info.fromStopId,
                toStopId = info.toStopId,
                isCustomDateTime = dateTimeSelectionItem != null,
                earliestVisibleDepartureMinutesFromNow = earliestMinutes,
                visibleJourneyCount = visibleList.size,
            ),
        )
    }

    /** Like [loadTrip] but uses explicit [date]/[time] params instead of [dateTimeSelectionItem]. */
    private suspend fun loadTripAtTime(
        date: String,
        time: String,
        depArr: DepArr = DepArr.DEP,
    ): Result<TripResponse> = withContext(ioDispatcher) {
        require(
            tripInfo != null && tripInfo!!.fromStopId.isNotEmpty() && tripInfo!!.toStopId.isNotEmpty(),
        ) { "Trip Info is null or empty" }
        tripPlanningService.trip(
            originStopId = tripInfo!!.fromStopId,
            destinationStopId = tripInfo!!.toStopId,
            date = date,
            time = time,
            depArr = depArr,
            excludeProductClassSet = unselectedModes,
        )
    }

    private fun onSaveTripButtonClicked() {
        log("Save Trip Button Clicked")
        viewModelScope.launch(ioDispatcher) {
            analytics.track(
                AnalyticsEvent.SaveTripClickEvent(
                    fromStopId = tripInfo?.fromStopId ?: "NA",
                    toStopId = tripInfo?.toStopId ?: "NA",
                ),
            )

            tripInfo?.let { trip ->
                log("Toggle Save Trip: $trip")
                val savedTrip = sandook.selectTripById(tripId = trip.tripId)
                if (savedTrip != null) {
                    // Trip is already saved, so delete it
                    sandook.deleteTrip(tripId = trip.tripId)
                    log("Deleted Trip (Pref): $savedTrip")
                    updateUiState { copy(isTripSaved = false) }
                } else {
                    // Trip is not saved, so save it
                    sandook.insertOrReplaceTrip(
                        tripId = trip.tripId,
                        fromStopId = trip.fromStopId,
                        fromStopName = trip.fromStopName,
                        toStopId = trip.toStopId,
                        toStopName = trip.toStopName,
                    )
                    log("Saved Trip (Pref): $trip")
                    // Saving via the star makes the prompt redundant — drop it.
                    // Riders doing this looked identical to riders ignoring the
                    // prompt, because dropping it fired nothing; say so instead.
                    if (_uiState.value.showSaveTripPrompt) {
                        analytics.trackSaveTripPromptEnded(
                            AnalyticsEvent.SaveTripPromptActionEvent.DismissReason.SUPERSEDED,
                        )
                    }
                    updateUiState { copy(isTripSaved = true, showSaveTripPrompt = false) }
                    appReviewManager.onDelightMoment(DelightMoment.TRIP_SAVED)
                }
            }
        }
    }

    private fun onJourneyCardClicked(journeyId: String) {
        val journey = journeys[journeyId]
        val hasJourneyStarted = journey?.hasJourneyStarted(clock.now()) ?: false
        val legCount = journey?.legs?.size ?: 0
        val transportModes = journey?.transportModeLines
            ?.map { it.transportMode.productClass }
            ?.sorted()
            ?.joinToString(",")
            .orEmpty()
        val expandedJourneyId = _expandedJourneyId.value
        log("Journey Card Clicked(JourneyId): $journeyId")
        _expandedJourneyId.update { if (it == journeyId) null else journeyId }
        val expanding = expandedJourneyId != journeyId
        analytics.track(
            AnalyticsEvent.JourneyCardToggleEvent(
                expanded = expanding,
                hasStarted = hasJourneyStarted,
                legCount = legCount,
                transportModes = transportModes,
                crowding = journey.crowdingParam(),
                seatLevel = journey?.analyticsSeatLevel(),
                seatTip = journey?.nextServiceLine != null,
            ),
        )
    }

    /**
     * Re-runs the current request after a failure. Unlike [onLoadTimeTable], retry must NOT
     * reset trip params: it preserves the selected date/time (Leave at / Arrive by) and the
     * mode filter, then simply re-fetches. Routing retry through onLoadTimeTable used to null
     * dateTimeSelectionItem whenever the VM had no previousTripId yet (e.g. a fresh VM after
     * process death or re-navigation), so retry silently fell back to "now".
     */
    private fun onRetry() {
        if (tripInfo == null) return
        log("onRetry: immediate fetch, bypassing rate limiter")
        // Show the loading screen right away.
        updateUiState { copy(isLoading = true, isError = false) }
        // Retry must hit the API IMMEDIATELY. Routing through fetchTrip()'s rateLimitFlow
        // debounces the call against the shared 30s auto-refresh trigger, so the user could
        // wait up to a full refresh interval before anything happens. Call loadTrip() directly.
        fetchTripJob?.cancel()
        fetchTripJob = viewModelScope.launch(ioDispatcher) {
            updateUiState { copy(silentLoading = true) }
            handleTripResult(loadTrip())
        }
    }

    /**
     * @param dateTimeSelection Applied instead of the usual clear when this is a different
     * trip. Null, which every caller but [initializeTrip] passes, keeps the old behaviour of
     * a new trip starting at "now".
     */
    private fun onLoadTimeTable(trip: Trip, dateTimeSelection: DateTimeSelectionItem? = null) {
        log("🗺️ onLoadTimeTable -- fromStopId: ${trip.fromStopId}, toStopId: ${trip.toStopId}")

        // Check if this is the same trip or a different one
        val currentTripId = trip.tripId
        val isSameTrip = previousTripId == currentTripId

        log("🗺️ onLoadTimeTable -- previousTripId: $previousTripId")
        log("🗺️ onLoadTimeTable -- currentTripId: $currentTripId")
        log("🗺️ onLoadTimeTable -- isSameTrip: $isSameTrip")
        log("🗺️ onLoadTimeTable -- Current journey count: ${journeys.size}")

        tripInfo = trip
        val savedTrip = sandook.selectTripById(tripId = trip.tripId)
        // Resolved at load time so the prompt shows while journeys are still
        // loading; results simply render below it when they arrive. Folded into
        // the same state update as the load itself (single emission).
        val showSavePrompt = resolveSavePromptOnLoad(trip)

        if (!isSameTrip) {
            // Different trip - clear state and fetch new data
            log("🗺️ onLoadTimeTable -- Different trip, clearing cache and fetching")
            dateTimeSelectionItem = dateTimeSelection
            journeys.clear()
            resetPaginationCaches()
            rawJourneyDataByJourneyId.clear()

            updateUiState {
                copy(
                    isLoading = true,
                    trip = trip,
                    isTripSaved = savedTrip != null,
                    isError = false,
                    showSaveTripPrompt = showSavePrompt,
                )
            }

            rateLimiter.triggerEvent()
        } else {
            // Same trip - preserve state, no API call
            log("🗺️ onLoadTimeTable -- Same trip, preserving state with ${journeys.size} journeys")
            updateUiState {
                copy(
                    trip = trip,
                    isTripSaved = savedTrip != null,
                    showSaveTripPrompt = showSavePrompt,
                )
            }
        }

        previousTripId = currentTripId
    }

    private fun onReverseTripButtonClicked() {
        log("Reverse Trip Button Clicked -- Trigger")
        require(tripInfo != null) { "Trip Info is null" }
        val reverseTrip = Trip(
            fromStopId = tripInfo!!.toStopId,
            fromStopName = tripInfo!!.toStopName,
            toStopId = tripInfo!!.fromStopId,
            toStopName = tripInfo!!.fromStopName,
        )

        analytics.track(
            AnalyticsEvent.ReverseTimeTableClickEvent(
                fromStopId = reverseTrip.fromStopId,
                toStopId = reverseTrip.toStopId,
            ),
        )

        reloadWithNewTrip(reverseTrip)
    }

    /**
     * User picked a replacement origin/destination from the leg-scoped stop search
     * opened via the timetable header. Rebuilds the trip with the changed leg and
     * reloads in place — same cache-clearing mechanics as reverse trip.
     */
    private fun onTripStopChanged(event: TimeTableUiEvent.TripStopChanged) {
        val currentTrip = tripInfo ?: return
        log("Trip stop changed -- isOrigin: ${event.isOrigin}, stopId: ${event.stopId}")
        val newTrip = if (event.isOrigin) {
            currentTrip.copy(fromStopId = event.stopId, fromStopName = event.stopName)
        } else {
            currentTrip.copy(toStopId = event.stopId, toStopName = event.stopName)
        }
        if (newTrip == currentTrip) {
            log("Trip stop changed -- same stop picked, nothing to reload")
            return
        }
        reloadWithNewTrip(newTrip)
    }

    /**
     * Swaps [tripInfo] for [newTrip], clears every journey cache built for the old
     * trip and triggers a fresh fetch. Shared by reverse-trip and stop-edit paths.
     */
    private fun reloadWithNewTrip(newTrip: Trip) {
        tripInfo = newTrip
        // Keep trip-identity tracking honest: a later LoadTimeTable /
        // initializeTrip(forceReload) for the pre-edit pair must be treated as
        // a DIFFERENT trip (clear + refetch), not "same trip, preserve state".
        previousTripId = newTrip.tripId
        journeys.clear() // Clear cached trips — they belong to the old trip pair.
        resetPaginationCaches()
        sandook.clearAlerts() // Alerts cache is keyed to the old trip pair too.

        val savedTrip = sandook.selectTripById(tripId = newTrip.tripId)
        // Editing a stop takes a live prompt off screen, and the once-per-session
        // gate means the reload will not bring it back. The rider never answered
        // it and never chose to lose it, so record that rather than leaving it to
        // look like an ignore.
        if (_uiState.value.showSaveTripPrompt) {
            analytics.trackSaveTripPromptEnded(
                AnalyticsEvent.SaveTripPromptActionEvent.DismissReason.REPLACED,
            )
        }
        updateUiState {
            copy(
                trip = newTrip,
                isTripSaved = savedTrip != null,
                isLoading = true,
                isError = false,
                // Prompt eligibility is re-evaluated after the new pair loads.
                showSaveTripPrompt = false,
            )
        }
        rateLimiter.triggerEvent()
    }

    /**
     * As the clock is progressing, the value [TimeTableState.JourneyCardInfo.timeText] of the
     * journey card should be updated.
     */
    private fun updateTimeText() = viewModelScope.launch {
        val updatedJourneyList = withContext(ioDispatcher) {
            updateJourneyCardInfoTimeText(_uiState.value.journeyList).toImmutableList()
        }
        val updatedPreviousJourneyList = withContext(ioDispatcher) {
            updateJourneyCardInfoTimeText(_uiState.value.previousJourneyList).toImmutableList()
        }
        updateUiState {
            copy(
                journeyList = updatedJourneyList,
                previousJourneyList = updatedPreviousJourneyList,
            )
        }
    }

    /**
     * Update the [TimeTableState.JourneyCardInfo.timeText] of the journey card.
     * This will be called when the screen is visible and the time is progressing and also when the
     * API returned with new data.
     */
    @OptIn(ExperimentalTime::class)
    private fun updateJourneyCardInfoTimeText(
        journeyList: List<TimeTableState.JourneyCardInfo>,
    ): List<TimeTableState.JourneyCardInfo> {
        return journeyList.map { journeyCardInfo ->
            journeyCardInfo.copy(
                timeText = journeyCardInfo.originUtcDateTime.toDepartureRelativeString(),
            )
        }
    }

    private inline fun updateUiState(block: TimeTableState.() -> TimeTableState) {
        _uiState.update(block)
    }

    fun fetchAlertsForJourney(journeyId: String, onResult: (List<ServiceAlert>) -> Unit) {
        viewModelScope.launch {
            val alerts = withContext(ioDispatcher) {
                runCatching {
                    _uiState.value.journeyList.find { it.journeyId == journeyId }?.let { journey ->
                        getAlertsFromJourney(journey)
                    }
                }.getOrElse {
                    logError("Error while fetching alerts for journey: $journeyId", it)
                    emptyList()
                }
            }
            if (alerts?.isNotEmpty() == true) {
                analytics.track(
                    AnalyticsEvent.JourneyAlertClickEvent(
                        fromStopId = tripInfo?.fromStopId ?: "NA",
                        toStopId = tripInfo?.toStopId ?: "NA",
                    ),
                )
            }
            onResult(alerts ?: emptyList())
        }
    }

    private fun getAlertsFromJourney(journey: TimeTableState.JourneyCardInfo): List<ServiceAlert> {
        val alerts =
            journey.legs.filterIsInstance<TimeTableState.JourneyCardInfo.Leg.TransportLeg>()
                .flatMap { it.serviceAlertList.orEmpty() }

        sandook.insertAlerts(
            journeyId = journey.journeyId,
            alerts = alerts.map { it.toSelectServiceAlertsByJourneyId(journey.journeyId) },
        )
        return alerts
    }

    @Suppress("MagicNumber")
    @OptIn(ExperimentalTime::class)
    private fun onShareJourneyClicked(event: TimeTableUiEvent.ShareJourneyClicked) {
        viewModelScope.launch {
            journeys[event.journeyId]?.let { journey ->
                val originInstant = Instant.parse(journey.originUtcDateTime)
                val destinationInstant = Instant.parse(journey.destinationUtcDateTime)
                val deepLinkUrl = uiState.value.deepLinkUrls[event.journeyId]
                log(
                    "[SHARE] journey share clicked — " +
                        "journeyId=${event.journeyId}, " +
                        "from=${tripInfo?.fromStopName} → to=${tripInfo?.toStopName}, " +
                        "depUtc=${journey.originUtcDateTime}, " +
                        "modes=${journey.transportModeLines.joinToString { it.lineName }}, " +
                        "legs=${journey.legs.size}, " +
                        "deepLinkUrl=${deepLinkUrl ?: "null (not yet encoded)"}, " +
                        "shareText=${event.shareText.take(80)}…",
                )
                analytics.trackShareJourneyClickEvent(
                    transportModeLines = journey.transportModeLines,
                    legCount = journey.legs.size,
                    originInstant = originInstant,
                    travelDuration = destinationInstant - originInstant,
                    isPastDeparture = event.isPastDeparture,
                )
            } ?: log("[SHARE] journey share clicked — journeyId=${event.journeyId} not found in cache")
            shareManager.shareImage(bitmap = event.bitmap, text = event.shareText)
                .onFailure { error ->
                    logError("error while sharing image", error)
                }
        }
    }

    private fun trackBackClickEvent() {
        analytics.track(
            AnalyticsEvent.BackClickEvent(fromScreen = AnalyticsScreen.TimeTable),
        )
    }

    private fun updateMapsAvailability() {
        updateUiState { copy(isMapsAvailable = this@TimeTableViewModel.isMapsAvailable) }
    }

    /**
     * The greeting and emoji for today, computed once per calendar day.
     *
     * Two things have to hold at once. The emoji is picked at random from the day's list, so
     * re-deriving it on every screen entry would make it flicker between two visits a minute
     * apart — that is what the old `by lazy` was protecting. But the greeting is a property of
     * the *day*, and a ViewModel outlives a night whenever the app sits in the background, so
     * pinning it for the ViewModel's whole life showed yesterday's festival the next morning.
     * Keying the cache on the day the injected [clock] reports satisfies both.
     */
    @OptIn(ExperimentalTime::class)
    private fun greetingAndEmoji(): Pair<String, String> {
        val today = clock.now().toLocalDateTime(currentSystemDefault()).date
        greetingForDay?.takeIf { greetingDay == today }?.let { return it }
        val fresh = (festivalManager.festivalOnDate(today) ?: NoFestival()).greetingAndEmoji
        greetingDay = today
        greetingForDay = fresh
        return fresh
    }

    private fun updateLoadingEmoji() {
        val (greeting, emoji) = greetingAndEmoji()
        updateUiState {
            copy(loadingEmoji = TimeTableState.LoadingEmoji(emoji = emoji, greeting = greeting))
        }
    }

    override fun onCleared() {
        super.onCleared()
        log("TimeTableViewModel cleared")
        trackSavePromptAbandoned()
        cleanupJobs()
    }

    /**
     * Reports a prompt the rider left without answering.
     *
     * Once per prompt: [onCleared] and the screen-left watcher can both reach this,
     * and a prompt has exactly one ending. Safe from [onCleared] because
     * `analytics.track()` runs on its own scope rather than `viewModelScope`, which
     * is cancelled by then.
     */
    @VisibleForTesting
    fun trackSavePromptAbandoned() {
        // A prompt that never composed was never abandoned - it was never seen.
        // That case belongs to the gap between eligibility and display, not here.
        if (!savePromptDisplayTracked) return
        if (!_uiState.value.showSaveTripPrompt || savePromptAbandonReported) return
        savePromptAbandonReported = true
        analytics.trackSaveTripPromptEnded(
            AnalyticsEvent.SaveTripPromptActionEvent.DismissReason.NAVIGATED_AWAY,
        )
    }

    /**
     * Watches for the rider leaving the timetable with the prompt still up.
     *
     * [onCleared] cannot carry this: the ViewModel is resolved from the activity's
     * store (JourneyMap deliberately reuses this same instance), so it only clears
     * when the app goes, not when the screen does. Losing every uiState subscriber
     * is the real "screen is gone" signal.
     *
     * The grace period is what keeps a configuration change from being counted as
     * a departure: rotation drops the subscriber and re-adds it immediately, and
     * `collectLatest` cancels the pending report when that happens.
     */
    private fun observeSavePromptAbandonment() {
        viewModelScope.launch {
            _uiState.subscriptionCount
                .map { count -> count > 0 }
                .distinctUntilChanged()
                .collectLatest { hasSubscribers ->
                    if (hasSubscribers) return@collectLatest
                    delay(SAVE_PROMPT_ABANDON_GRACE)
                    trackSavePromptAbandoned()
                }
        }
    }

    /**
     * Cleanup jobs and resources.
     * Called when ViewModel is cleared (onCleared).
     *
     * Note: This is NOT called when user just navigates away from the screen.
     * The flows (isActive, autoRefreshTimeTable) use WhileSubscribed to automatically
     * stop when the screen is not visible, so they don't make API calls in background.
     */
    @VisibleForTesting
    fun cleanupJobs() {
        sandook.clearAlerts()
        fetchTripJob?.cancel()
        fetchTripJob = null
        loadMoreFetchJob?.cancel()
        loadMoreFetchJob = null
        loadPreviousFetchJob?.cancel()
        loadPreviousFetchJob = null
        log("Cleanup jobs completed")
    }

    companion object {

        // How long the screen's flows stay alive after the last collector leaves.
        //
        // isLoading, isActive and autoRefreshTimeTable are three views of one question — is the
        // timetable on screen? — so they get one value. They previously carried two (5 s and
        // 3 s), which left a two-second window where the screen was half alive: the refresh
        // loop had already stopped while the entry hook was still armed, so coming back inside
        // that window fetched without the loop resuming from the same instant.
        //
        // Five seconds is the figure a configuration change fits inside comfortably (rotation
        // drops and re-adds subscribers in well under a second) while still stopping network
        // work promptly when the rider actually leaves. Same figure, same reasoning, as
        // SAVE_PROMPT_ABANDON_GRACE below and the departures screen's own grace.
        private val SCREEN_VISIBILITY_GRACE = 5.seconds

        // Long enough that a configuration change re-subscribes well inside it, short
        // enough that a real departure is reported while the session is still live.
        private val SAVE_PROMPT_ABANDON_GRACE = 5.seconds

        @VisibleForTesting
        val REFRESH_TIME_TEXT_DURATION = 10.seconds

        @VisibleForTesting
        val AUTO_REFRESH_TIME_TABLE_DURATION = 30.seconds

        /**
         * Maximum number of started journeys to display.
         */
        // TODO - UT - at-least these many should remain in past all the time once initial
        //  past trips are starting to show.
        private const val MAX_STARTED_JOURNEY_DISPLAY_THRESHOLD = 2

        /**
         * How long to keep displaying a past journey after it has ended.
         */
        @VisibleForTesting
        val JOURNEY_ENDED_CACHE_THRESHOLD_TIME = 10.minutes

        /** How many "Load More" taps are allowed per session before the button is hidden. */
        @VisibleForTesting
        const val MAX_LOAD_MORE_COUNT = 3

        /**
         * Set to false to hide Show-Previous / Load-More UI globally.
         * Replace with a remote flag lookup when ready.
         */
        const val PAGINATION_ENABLED = true

        /** Dismissals per pair after which the "Save this trip?" prompt never returns. */
        @VisibleForTesting
        const val MAX_SAVE_TRIP_PROMPT_DISMISSALS = 2L

        // "Save this trip?" prompt is shown at most once per app session
        // (process lifetime), across all TimeTableViewModel instances.
        private var savePromptShownInSession = false

        // Separate from the eligibility flag above: that one is burned when the
        // prompt enters state, this one when it actually composes. Also process
        // scoped, so a rotation recomposing the item does not fire a second
        // shown event for the same prompt.
        private var savePromptDisplayTracked = false

        @VisibleForTesting
        fun resetSavePromptSessionFlagForTest() {
            savePromptShownInSession = false
            savePromptDisplayTracked = false
        }
    }
}

private fun ServiceAlert.toSelectServiceAlertsByJourneyId(journeyId: String) =
    SelectServiceAlertsByJourneyId(
        journeyId = journeyId,
        heading = heading,
        message = message,
    )
