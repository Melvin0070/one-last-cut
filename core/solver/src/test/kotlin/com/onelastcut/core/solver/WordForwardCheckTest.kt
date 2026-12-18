package com.onelastcut.core.solver

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.model.Turn
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WordForwardCheckTest {
    private val region = PolygonRegionUm(rect(0, 0, 10, 10))

    @Test
    fun `shifted collisions match cell enumeration across sparse rows turns and word boundaries`() {
        val random = Random(202)
        val a = Shape(0, Turn.DEG_0, region, listOf(Run(-3, -81, -23), Run(-3, 34, 88), Run(1, -41, 52)))
        val turns = listOf(
            Shape(1, Turn.DEG_0, region, listOf(Run(-2, -9, 3), Run(2, 19, 31))),
            Shape(2, Turn.DEG_90, region, listOf(Run(-1, 0, 0), Run(0, -5, 5))),
            Shape(3, Turn.DEG_180, region, emptyList()),
        )
        val anchors = buildList {
            for (turn in turns) {
                for (y in listOf(-4, -3, -1, 0, 2, 5)) {
                    for (x in (-151..-83) + (-22..54) + (61..156)) add(Anchor(turn, x, y))
                }
            }
            add(Anchor(turns.last(), 157, 5))
        }
        val limit = Limit(budget)
        val domain = Domain(anchors, BigInteger.ZERO)
        val masks = turns.associateWith { b ->
            if (b.mask.isEmpty()) null else CollisionMask(a.mask, b.mask, limit)
        }
        val cells = (turns + a).associateWith { shape ->
            shape.mask.flatMap { run -> (run.first..run.last).map { x -> x to run.y } }.toSet()
        }
        val fixed = checkNotNull(cells[a])
        for (dy in -2..2) {
            for (dx in listOf(-131, -64, -63, -1, 0, 1, 63, 64, 129)) {
                val bits = AnchorBits(anchors.size, full = true)
                val live = anchors.indices.filter { i ->
                    val keep = when (dy) {
                        -2 -> i % 313 == 144
                        0 -> true
                        else -> random.nextInt(5) != 0
                    }
                    if (!keep) bits.clear(i)
                    keep
                }
                domain.clearCollisions(bits, dx, dy, limit) { masks[it] }
                val expected = live.filter { i ->
                    val b = anchors[i]
                    checkNotNull(cells[b.shape]).none { (x, y) -> (x + b.x - dx to y + b.y - dy) in fixed }
                }
                assertEquals(expected, bits.indices(), "fixed anchor ($dx, $dy)")
            }
        }
    }

    @Test
    fun `right clipped collision row clears final partial word and never wraps into its neighbor`() {
        val a = listOf(Run(0, 0, 64), Run(1, 0, 1), Run(1, 63, 64))
        val shape = Shape(1, Turn.DEG_0, region, listOf(Run(0, 0, 0)))
        val anchors = (0..1).flatMap { y -> (0..66).map { x -> Anchor(shape, x, y) } }
        val limit = Limit(budget)
        val mask = CollisionMask(a, shape.mask, limit)
        val bits = AnchorBits(anchors.size, full = true)
        Domain(anchors, BigInteger.ZERO).clearCollisions(bits, 0, 0, limit) { mask }
        val expected = anchors.indices.filter { i ->
            val (_, x, y) = anchors[i]
            if (y == 0) x > 64 else x !in 0..1 && x !in 63..64
        }
        assertEquals(expected, bits.indices())
    }

    @Test
    fun `shifted clearing polls while traversing a single dense span`() {
        val bits = AnchorBits(257, full = true)
        val source = AnchorBits(257, full = true)
        var polls = 0
        val limit = Limit(budget) { ++polls == 3 }
        val refusal = assertFailsWith<Refusal> { bits.clearShifted(0, source, 0, 257, limit) }
        assertEquals("Search cancelled", refusal.message)
    }

    @Test
    fun `exchangeable anchor bounds retain equality at seams and tail`() {
        val size = 133
        for (order in listOf(0, 63, 64, 65, size - 1)) {
            val before = AnchorBits(size, full = true)
            before.clearRange(0, order)
            assertEquals((order until size).toList(), before.indices())
            val after = AnchorBits(size, full = true)
            after.clearRange(order + 1, size)
            assertEquals((0..order).toList(), after.indices())
        }
    }

    private fun AnchorBits.indices() = generateSequence(
        next(0).takeIf {
            it >= 0
        },
    ) { next(it + 1).takeIf { i -> i >= 0 } }
        .toList()
}
