package xyz.ksharma.krail.trip.planner.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import xyz.ksharma.krail.departures.ui.state.DeparturesState
import xyz.ksharma.krail.departures.ui.state.model.StopDeparture
import xyz.ksharma.krail.taj.theme.PreviewTheme

/**
 * An empty board names the line filter only when the filter is what emptied it. A stop with no
 * departures at all draws no line chips, so blaming a selected line there leaves nothing to clear.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel6, manifest = Config.NONE)
class DepartureBoardEmptyMessageTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var state by mutableStateOf(DeparturesState(isLoading = false))

    @Test
    fun noDeparturesWhilePreviousLoadsDoesNotBlameTheFilter() {
        setBoard()
        openPreviousAndStartLoading()

        composeRule.onNodeWithText(NO_PREVIOUS).assertDoesNotExist()
        composeRule.onNodeWithText(NO_UPCOMING).assertIsDisplayed()
        composeRule.onNodeWithText(NO_MATCH).assertDoesNotExist()
    }

    @Test
    fun noDeparturesAndNoPreviousDoesNotBlameTheFilter() {
        setBoard()
        openPreviousAndStartLoading()
        state = DeparturesState(isLoading = false, isPreviousLoading = false)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(NO_PREVIOUS).assertIsDisplayed()
        composeRule.onNodeWithText(NO_UPCOMING).assertIsDisplayed()
        composeRule.onNodeWithText(NO_MATCH).assertDoesNotExist()
    }

    @Test
    fun aFilterThatHidesEveryDepartureIsStillNamed() {
        state = DeparturesState(isLoading = false, departures = persistentListOf(departure("T9")))
        setBoard()
        composeRule.onAllNodesWithText("T9").onFirst().performClick()
        composeRule.onNodeWithText(SHOW_PREVIOUS).performClick()

        // The next poll has departures, none of them on the chosen line.
        state = DeparturesState(isLoading = false, departures = persistentListOf(departure("T1")))
        composeRule.waitForIdle()

        composeRule.onNodeWithText(NO_MATCH).assertIsDisplayed()
        composeRule.onNodeWithText(NO_UPCOMING).assertDoesNotExist()
    }

    private fun openPreviousAndStartLoading() {
        composeRule.onNodeWithText(SHOW_PREVIOUS).performClick()
        composeRule.waitForIdle()
        state = DeparturesState(isLoading = false, isPreviousLoading = true)
        composeRule.waitForIdle()
    }

    private fun setBoard() = composeRule.setContent {
        PreviewTheme {
            DepartureBoardBody(state = state, onRetry = {}, onLoadPreviousDepartures = {})
        }
    }

    private fun departure(line: String) = StopDeparture(
        lineNumber = line,
        lineColorCode = "#D11F2F",
        transportModeName = "Train",
        destinationName = "towards Hornsby",
        departureTimeText = "5:00 pm",
        departureUtcDateTime = "2026-12-22T06:00:00Z",
        relativeTimeText = "in 9 mins",
    )

    private companion object {
        const val SHOW_PREVIOUS = "Show previous departures"
        const val NO_UPCOMING = "No upcoming departures found."
        const val NO_MATCH = "No departures match the selected line."
        const val NO_PREVIOUS = "No previous departures in the last 30 minutes."
    }
}
