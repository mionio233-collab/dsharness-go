package io.github.hakunm.deepseekharness.plugins

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class GoCompanionTest {
    @Test fun feedingConsumesTreatAndAppliesCooldown() {
        val start = 10_000_000L
        val fed = GoCare(treats = 2).interact(feed = true, now = start)
        assertEquals(5L, fed.points)
        assertEquals(1, fed.treats)
        assertEquals(start, fed.lastFeed)
        assertThrows(IllegalArgumentException::class.java) {
            fed.interact(feed = true, now = start + 29_999)
        }
        assertEquals(10L, fed.interact(feed = true, now = start + 30_000).points)
    }

    @Test fun treatsComeFromTurnsAndTimeWithoutDuplication() {
        val now = 100_000_000L
        val fromWork = GoCare(turns = 31, grantAt = now).settle(now)
        assertEquals(1, fromWork.treats)
        assertEquals(30L, fromWork.grantTurns)

        val fromTime = GoCare(grantAt = now - 18_000_001).settle(now)
        assertEquals(1, fromTime.treats)
        assertTrue(fromTime.settle(now + 17_000_000).treats <= 1)
        assertEquals(20, GoCare(treats = 20, turns = 10_000, grantAt = now - 100_000_000).settle(now).treats)
    }

    @Test fun relationRankUsesUpstreamThresholds() {
        assertEquals("幼鲸", GoCare(points = 24).rank())
        assertEquals("伙伴", GoCare(points = 25).rank())
        assertEquals("鲸生共渡", GoCare(points = 100_000).rank())
    }

    @Test fun priceUsesSeparateInputCacheAndOutputRates() {
        val cny = GoPrice(input = "2", cached = "0.5", output = "8")
        assertEquals("2.05000000", cny.cost(1_000_000, 500_000, 100_000))
        val usd = cny.copy(currency = "USD", exchange = "7")
        assertEquals("14.35000000", usd.cost(1_000_000, 500_000, 100_000))
        assertNull(cny.cost(1_000_000, null, 100_000))
        assertThrows(IllegalArgumentException::class.java) {
            cny.copy(exchange = "0").cost(100, 0, 100)
        }
    }

    @Test fun ledgerDayUsesChinaBoundary() {
        assertEquals("2026-10-21", GoCompanion.day(Instant.parse("2026-10-20T16:00:00Z").toEpochMilli()))
        assertEquals("2026-10-20", GoCompanion.day(Instant.parse("2026-10-20T15:59:59Z").toEpochMilli()))
    }
}

