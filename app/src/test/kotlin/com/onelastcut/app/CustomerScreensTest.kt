package com.onelastcut.app

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.OrderId
import com.onelastcut.orders.openOrderStore
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** The studio as TalkBack reads it, over the real order store. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CustomerScreensTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob())
    private val sample = TapeInput("720", "1200", sampleSizeM + (OrderField.SLEEVE_LENGTH to "24"), "6")
    private var switched = 0

    @AfterTest
    fun close() = scope.cancel()

    private inner class Phone(
        val model: LiveOrders,
        val customer: CustomerApproval,
        private val activity: ComponentActivity,
    ) {
        private val root: View = activity.window.decorView

        fun back() {
            activity.onBackPressedDispatcher.onBackPressed()
            settle()
        }

        fun settle() {
            val deadline = System.nanoTime() + 60_000_000_000
            do {
                check(System.nanoTime() < deadline) { "The order never settled" }
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                Thread.sleep(5)
            } while (model.busy)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        }

        private fun roots(view: View): List<RootForTest> =
            listOfNotNull(view as? RootForTest) +
                (
                    (view as? ViewGroup)?.let { g ->
                        (0 until g.childCount).flatMap { roots(g.getChildAt(it)) }
                    }.orEmpty()
                    )

        private fun nodes() = roots(root).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }

        private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

        private fun text(id: Int, vararg args: Any) = app.getString(id, *args)

        fun node(id: Int, vararg args: Any) =
            nodes().filter { n -> n.words().any { text(id, *args) in it } }
                .let { all -> all.firstOrNull { SemanticsActions.OnClick in it.config } ?: all.firstOrNull() }

        fun reads(id: Int, vararg args: Any) = node(id, *args) != null

        fun enabled(id: Int) = assertNotNull(node(id), text(id)).config.let {
            SemanticsActions.OnClick in it && SemanticsProperties.Disabled !in it
        }

        fun tap(id: Int, vararg args: Any) {
            val click = assertNotNull(node(id, *args), "Not on screen: ${text(id, *args)}").config
                .getOrNull(SemanticsActions.OnClick)
            assertTrue(assertNotNull(click?.action, "Not a button: ${text(id, *args)}").invoke())
            settle()
            assertNull(model.error)
        }
    }

    private fun phone(size: TapeInput, use: Phone.() -> Unit) {
        val model = LiveOrders(app, StudioStore.open(app, scope))
        val customer = CustomerApproval(Dispatchers.Main)
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            val activity = controller.setup().get()
            activity.setContent { WorkwearTheme { LiveStudio(model, customer, {}, {}, { switched++ }) } }
            with(Phone(model, customer, activity)) {
                settle()
                model.create("Blue silk", true)
                settle()
                model.cloth(size.copy(values = emptyMap(), alternate = ""))
                settle()
                model.plan(size)
                settle()
                use()
            }
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    }

    private fun events(id: String) = runBlocking {
        openOrderStore(app, { null }, { "" }).use { store ->
            assertNotNull(store.history(OrderId(id))).map { it.event.type }
        }
    }

    private val answers = setOf(
        EventType.OPTION_CHOSEN, EventType.APPROVAL_SHOWN, EventType.APPROVED, EventType.REFUSED,
    )

    @Test
    fun `the customer reads the refusal, picks what fits, ticks and approves`() = phone(sample) {
        tap(R.string.customer_show)
        assertTrue(reads(R.string.customer_hand_over))
        assertFalse(reads(R.string.customer_choose))
        tap(R.string.customer_arrive)

        assertTrue(reads(R.string.customer_no_fit), "The refused order stays on the board")
        assertTrue(reads(R.string.customer_reason_area, "29¼"))
        assertTrue(reads(R.string.customer_basis_entered))
        assertTrue(reads(R.string.live_verified))
        assertFalse(SemanticsActions.OnClick in assertNotNull(node(R.string.customer_no_fit)).config)
        assertTrue(reads(R.string.customer_grain), "The card's picture is described")

        tap(R.string.customer_look)
        assertEquals(LiveStep.LAYOUT, model.active?.step, "Looking records nothing")
        tap(R.string.customer_choose_this)
        assertTrue(reads(R.string.customer_term_changed, "6", "24"))
        assertTrue(enabled(R.string.customer_refuse))
        assertFalse(enabled(R.string.customer_approve))
        assertTrue(reads(R.string.customer_tick_first))
        tap(R.string.customer_agree)
        assertTrue(enabled(R.string.customer_approve))
        tap(R.string.customer_approve)

        assertEquals(LiveStep.CHECK, model.active?.step)
        assertTrue(reads(R.string.customer_give_back))
        val id = assertNotNull(model.active).id
        assertEquals(
            listOf(EventType.OPTION_CHOSEN, EventType.APPROVAL_SHOWN, EventType.APPROVED),
            events(id).filter { it in answers },
        )
        tap(R.string.customer_tailor)
        assertNull(customer.visit)
        assertFalse(reads(R.string.customer_band))
    }

    @Test
    fun `a plan made again after a cut goes back through the customer's hands`() =
        phone(sample.copy(length = "1800", width = "1300")) {
            fun approve() {
                tap(R.string.customer_show)
                assertTrue(reads(R.string.customer_hand_over))
                tap(R.string.customer_arrive)
                tap(R.string.customer_look)
                tap(R.string.customer_choose_this)
                tap(R.string.customer_agree)
                tap(R.string.customer_approve)
                tap(R.string.customer_tailor)
            }
            fun act(step: LiveOrders.() -> Unit) {
                model.step()
                settle()
            }
            approve()
            act { confirm() }
            val marking = assertNotNull(StudioMarker.marking(assertNotNull(model.active)))
            while (assertNotNull(model.active).uncheckedCuts(marking).isEmpty()) act { advance(1) }
            val cut = assertNotNull(model.active).uncheckedCuts(marking).single().piece
            act { startRecheck() }
            act { checkByTape(CutClaim(setOf(cut), true), TapeRemnant("1740", "1300", null)) }
            act { acceptRecheck() }
            assertEquals(LiveStep.SIZE, model.active?.step)
            act { plan(assertNotNull(active).input) }

            tap(R.string.customer_show)
            tap(R.string.customer_arrive)
            val names = mapOf(
                "front" to R.string.live_hint_front, "back" to R.string.live_hint_back,
                "sleeve" to R.string.live_hint_left_sleeve, "sleeve_r" to R.string.live_hint_right_sleeve,
            )
            assertTrue(reads(R.string.recheck_customer_cut, app.getString(names.getValue(cut))))
            assertFalse(reads(R.string.customer_damage), "Cloth that was cut away is not damage")
            tap(R.string.customer_hand_back)
            tap(R.string.customer_tailor)
            assertFalse(
                EventType.APPROVED in events(assertNotNull(model.active).id).takeLastWhile {
                    it != EventType.REMNANT_INTAKE
                },
            )
            approve()
            assertEquals(LiveStep.CHECK, model.active?.step)
            assertEquals(2, events(assertNotNull(model.active).id).count { it == EventType.APPROVED })
        }

    @Test
    fun `a no goes back to the choices with the refused one marked`() = phone(sample) {
        tap(R.string.customer_show)
        tap(R.string.customer_arrive)
        tap(R.string.customer_look)
        tap(R.string.customer_choose_this)
        tap(R.string.customer_refuse)
        assertEquals(LiveStep.LAYOUT, model.active?.step)
        assertTrue(reads(R.string.customer_choose))
        assertTrue(reads(R.string.customer_refused_before))
        assertEquals(EventType.REFUSED, events(assertNotNull(model.active).id).last { it in answers })
        tap(R.string.customer_hand_back)
        assertTrue(reads(R.string.customer_nothing_approved))
        tap(R.string.customer_tailor)
        assertTrue(reads(R.string.customer_show))
    }

    @Test
    fun `a language change records the choice as shown again, and leaving the app hides the terms`() = phone(sample) {
        tap(R.string.customer_show)
        tap(R.string.customer_arrive)
        tap(R.string.customer_look)
        tap(R.string.customer_choose_this)
        tap(R.string.live_language)
        assertEquals(1, switched)
        val shown = events(assertNotNull(model.active).id).count { it == EventType.APPROVAL_SHOWN }
        assertEquals(2, shown)
        customer.interrupted()
        settle()
        assertTrue(reads(R.string.customer_hand_over))
        assertFalse(reads(R.string.customer_approve))
    }

    @Test
    fun `an order that does not fit can be read but not approved`() =
        phone(sample.copy(length = "300", alternate = "5")) {
            tap(R.string.customer_show)
            tap(R.string.customer_arrive)
            assertTrue(reads(R.string.customer_no_fit))
            assertTrue(reads(R.string.customer_ask_tailor))
            assertFalse(reads(R.string.customer_look))
            model.choose(0)
            settle()
            assertEquals(LiveStep.LAYOUT, model.active?.step)
        }

    @Test
    fun `the hand-back still comes first when the phone slept on it`() = phone(sample) {
        tap(R.string.customer_show)
        tap(R.string.customer_arrive)
        tap(R.string.customer_look)
        tap(R.string.customer_choose_this)
        tap(R.string.customer_agree)
        tap(R.string.customer_approve)
        customer.interrupted()
        settle()
        assertTrue(reads(R.string.customer_give_back))
    }

    @Test
    fun `an order reopened at the terms is recorded as shown before it can be approved`() = phone(sample) {
        val fits = assertNotNull(model.active).options.indexOfFirst { it.fit != null }
        model.choose(fits)
        settle()
        val id = assertNotNull(model.active).id
        assertTrue(reads(R.string.customer_hand_over))
        assertEquals(1, events(id).count { it == EventType.APPROVAL_SHOWN })
        tap(R.string.customer_arrive)
        assertEquals(2, events(id).count { it == EventType.APPROVAL_SHOWN })
        tap(R.string.customer_agree)
        assertTrue(enabled(R.string.customer_approve))
        customer.shown(null)
        settle()
        assertFalse(enabled(R.string.customer_approve), "Nothing on record says this was shown")
        tap(R.string.customer_try_again)
        assertTrue(enabled(R.string.customer_approve))
    }

    @Test
    fun `a refusal that was not recorded leaves no mark`() = phone(sample) {
        tap(R.string.customer_show)
        tap(R.string.customer_arrive)
        tap(R.string.customer_look)
        tap(R.string.customer_choose_this)
        // What a refusal whose save failed leaves behind.
        customer.refusing(1)
        back()
        assertTrue(reads(R.string.customer_choose))
        assertFalse(reads(R.string.customer_refused_before))
        assertFalse(EventType.REFUSED in events(assertNotNull(model.active).id))
    }
}
