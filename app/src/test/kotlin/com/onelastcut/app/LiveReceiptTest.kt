package com.onelastcut.app

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveReceiptTest {
    private val order by lazy {
        val input = TapeInput("1800", "1300", sampleSizeM, "6")
        LiveTicket(
            "private label", input = input, step = LiveStep.LAYOUT,
            photo = OrderPhoto("private.jpg", 0, "private digest"),
            options = runBlocking { LivePlanning.solve(input) },
        )
    }

    @Test
    fun `approval and exact replay are required and marking does not change the code`() {
        val review = assertNotNull(order.select(1))
        val approved = assertNotNull(review.decide(true))
        val plan = assertNotNull(LivePlanning.replay(approved.input, assertNotNull(approved.chosen)))
        assertNull(studioReceipt(review, plan))
        assertNull(studioReceipt(approved.copy(input = approved.input.copy(width = "5")), plan))
        assertNull(studioReceipt(approved, plan.drop(1)))
        val code = assertNotNull(studioReceipt(approved, plan)).code
        val done = approved.copy(step = LiveStep.DONE, point = 3)
        assertEquals(code, assertNotNull(studioReceipt(done, plan)).code)
        assertNotEquals(code, assertNotNull(studioReceipt(done.copy(approved = 1), plan)).code)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `A5 page draws in both languages with sleeve change and no personal fields`() {
        val approved = assertNotNull(order.select(1)?.decide(true))
        val plan = assertNotNull(LivePlanning.replay(approved.input, assertNotNull(approved.chosen)))
        val receipt = assertNotNull(studioReceipt(approved, plan))
        val app = RuntimeEnvironment.getApplication()
        for (language in listOf("en", "hi")) {
            val config = Configuration(app.resources.configuration).apply { setLocale(Locale(language)) }
            val context = app.createConfigurationContext(config)
            val labels = receipt.lines(context).map { it.text }
            assertTrue(labels.any { "8" in it && "6" in it })
            assertTrue(labels.none { it.contains("private") })
            assertEquals(language == "hi", labels.any { line -> line.any { it in '\u0900'..'\u097f' } })
            val page = Bitmap.createBitmap(420, 595, Bitmap.Config.ARGB_8888)
            receipt.draw(context, Canvas(page))
            val pixels = IntArray(page.width * page.height)
            page.getPixels(pixels, 0, page.width, 0, 0, page.width, page.height)
            assertTrue(pixels.count { it == 0xfff2992e.toInt() } > 1000)
        }
    }
}
