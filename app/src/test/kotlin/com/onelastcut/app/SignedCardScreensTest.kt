package com.onelastcut.app

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import com.onelastcut.orders.ApprovalCheck
import com.onelastcut.orders.shortCode
import java.time.Duration
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

private const val DRAIN_TURNS = 20

/** What the studio shows about a signature, on the screens themselves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SignedCardScreensTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val keys = (app as TestApp).keys
    private val scope = CoroutineScope(SupervisorJob())
    private val input = TapeInput("1800", "1300", sampleSizeM, "6")

    @After
    fun close() = scope.cancel()

    private inner class Phone(val model: LiveOrders, private val root: View) {
        fun settle() {
            val deadline = System.nanoTime() + 60_000_000_000
            do {
                check(System.nanoTime() < deadline) { "The order never settled" }
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                Thread.sleep(5)
            } while (model.busy)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        }

        fun run(act: LiveOrders.() -> Unit) {
            model.act()
            settle()
        }

        private fun roots(view: View): List<RootForTest> = listOfNotNull(view as? RootForTest) +
            (view as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { roots(g.getChildAt(it)) } }.orEmpty()

        private fun reads(text: String) = roots(root)
            .flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
            .any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text } }

        fun reads(id: Int, vararg args: Any) = reads(app.getString(id, *args))

        /** The approval is checked off the main thread, so its panel can come a moment later. */
        fun waitFor(id: Int, vararg args: Any) {
            val deadline = System.nanoTime() + 20_000_000_000
            while (!reads(id, *args)) {
                check(System.nanoTime() < deadline) { "Not on screen: ${app.getString(id, *args)}" }
                settle()
            }
        }

        fun approve() {
            run { create("Blue silk", true) }
            run { cloth(input.copy(values = emptyMap(), alternate = "")) }
            run { plan(input) }
            run { choose(1) }
            run { respond(true) }
        }
    }

    private fun phone(use: Phone.() -> Unit) {
        val model = unhurriedOrders(app, StudioStore.open(app, scope))
        val customer = CustomerApproval(Dispatchers.Main)
        try {
            Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
                val activity = controller.setup().get()
                activity.setContent { WorkwearTheme { LiveStudio(model, customer, {}, {}, {}) } }
                Phone(model, activity.window.decorView).apply { settle() }.use()
            }
        } finally {
            // Compose keeps one dispatcher for the whole process. A check that ends after the looper is reset would
            // leave it waiting for a turn that never comes, and every later screen test would stay blank.
            repeat(DRAIN_TURNS) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                Thread.sleep(20)
            }
        }
    }

    private fun swapSignature() =
        SQLiteDatabase.openDatabase(app.getDatabasePath("olc-orders.db").path, null, SQLiteDatabase.OPEN_READWRITE)
            .use { db ->
                val guards = db.rawQuery("SELECT name, sql FROM sqlite_master WHERE type = 'trigger'", null).use {
                    buildMap { while (it.moveToNext()) put(it.getString(0), it.getString(1)) }
                }
                for (name in guards.keys) db.execSQL("DROP TRIGGER $name")
                db.execSQL("UPDATE store_event SET signature = x'3006020101020101' WHERE signature IS NOT NULL")
                for (guard in guards.values) db.execSQL(guard)
            }

    @Test
    fun `a record changed under the check screen loses its signed label`() {
        var step = 0
        phone {
            approve()
            waitFor(R.string.card_signed_tee)
            step = assertIs<ApprovalCheck.Signed>(runBlocking { model.cards.approval(model.active!!.id) }).seq + 1
            swapSignature()
            run { confirm() }
            waitFor(R.string.card_not_verified)
            assertTrue(reads(R.string.card_fault_signature, step))
            assertFalse(reads(R.string.card_signed_tee))
        }
        phone {
            run { open(orders.single()) }
            assertTrue(reads(R.string.card_not_verified))
            assertTrue(reads(R.string.card_fault_signature, step))
            assertTrue(reads(R.string.studio_chain_broken))
        }
    }

    @Test
    fun `after a new plan the check screen shows the new approval and not the old one`() = phone {
        fun code() = shortCode(
            assertIs<ApprovalCheck.Signed>(runBlocking { model.cards.approval(model.active!!.id) }).eventHash,
        )
        approve()
        waitFor(R.string.card_signed_tee)
        val old = code()
        assertTrue(reads(R.string.card_code, old))
        run { confirm() }
        val marking = assertNotNull(StudioMarker.marking(model.active!!))
        while (model.active!!.uncheckedCuts(marking).isEmpty()) run { advance(1) }
        run { startRecheck() }
        val cut = setOf(model.active!!.uncheckedCuts(marking).single().piece)
        run { checkByTape(CutClaim(cut, true), TapeRemnant("1740", "1300", null)) }
        run { acceptRecheck() }
        assertFalse(reads(R.string.card_code, old))
        run { plan(active!!.input) }
        run { choose(layouts.keys.first()) }
        run { respond(true) }
        waitFor(R.string.card_signed_tee)
        assertNotEquals(old, code())
        assertTrue(reads(R.string.card_code, code()))
        assertFalse(reads(R.string.card_code, old))
    }

    @Test
    fun `coming back to the app checks the signature again`() = phone {
        approve()
        waitFor(R.string.card_signed_tee)
        swapSignature()
        run { pause(true) }
        run { pause(false) }
        waitFor(R.string.card_not_verified)
        assertFalse(reads(R.string.card_signed_tee))
    }

    @Test
    fun `a key outside the security chip is shown with the reason`() {
        keys.brokenStrongBox = true
        phone {
            approve()
            waitFor(R.string.card_signed_tee)
            assertTrue(reads(R.string.card_key_fallback, "StrongBox could not sign: no such device"))
        }
    }
}
