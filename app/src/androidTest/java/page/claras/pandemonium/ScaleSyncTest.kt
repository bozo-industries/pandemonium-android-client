package page.claras.pandemonium

import android.app.job.JobInfo
import android.app.job.JobScheduler
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleSyncTest {
    private val from = Instant.parse("2027-01-02T07:00:00Z")
    private val weighIn = from.plusSeconds(60)
    private val until = from.plusSeconds(1_000)

    @Test fun delayedFatEnrichesTheSameOpaqueWeightId() {
        val weight = measurement("sample-weight-id", weighIn, 65.234)
        val another = measurement("sample-next-weigh-in", weighIn.plusSeconds(180), 65.234)
        val initial = ScaleSync.pair(listOf(weight, another), emptyList(), from, until)
        val withFat = ScaleSync.pair(listOf(weight, another), listOf(measurement("optional-fat", weighIn, 18.6)), from, until)

        assertEquals(2, initial.size)
        assertNotEquals(initial[0].sourceId, initial[1].sourceId)
        assertEquals(initial[0].sourceId, withFat[0].sourceId)
        assertTrue(withFat[0].sourceId.matches(Regex("[0-9a-f]{64}")))
        assertEquals("18.6", withFat[0].fat)
        assertNull(withFat[1].fat)
        assertFalse(initial[0].payload().has("bodyFatPercent"))
        assertEquals("2027-01-02T07:01:00.000Z", withFat[0].payload().getString("observedAt"))
        assertEquals("65.234", withFat[0].payload().getString("weightKg"))
        assertEquals(setOf("sourceId", "observedAt", "weightKg", "bodyFatPercent"), withFat[0].payload().keys().asSequence().toSet())
    }

    @Test fun excludesOtherWritersAndReadingsOutsideConsentAndDoesNotGuessFatMatches() {
        val weight = measurement("scale", weighIn, 65.2)
        val unrelated = measurement("other-weight", weighIn, 72.0, "com.other.app")
        val historical = measurement("older-weight", from.minusMillis(1), 64.0)
        val future = measurement("future-weight", until, 64.0)
        val noMatch = listOf(measurement("other-fat", weighIn, 20.0, "com.other.app"),
            measurement("close-but-not-equal", weighIn.plusSeconds(1), 21.0))
        val filtered = ScaleSync.pair(listOf(weight, unrelated, historical, future), noMatch, from, until)
        assertEquals(1, filtered.size)
        assertNull(filtered.single().fat)

        val ambiguousFat = listOf(measurement("fat1", weighIn, 19.0), measurement("fat2", weighIn, 22.0))
        assertNull(ScaleSync.pair(listOf(weight), ambiguousFat, from, until).single().fat)
        val simultaneousWeights = listOf(weight, measurement("another-scale", weighIn, 72.0))
        assertTrue(ScaleSync.pair(simultaneousWeights, ambiguousFat.take(1), from, until).all { it.fat == null })
    }

    @Test fun requestsOneNetworkConstrainedJobAndCancelsIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val jobs = context.getSystemService(JobScheduler::class.java)
        fun scaleJobs() = jobs.allPendingJobs.filter { it.service.className == ScaleSyncJob::class.java.name }
        try {
            assertTrue(ScaleSyncJob.schedule(context))
            assertTrue(ScaleSyncJob.schedule(context))
            val job = scaleJobs().single()
            assertTrue(job.isPersisted)
            assertEquals(30 * 60_000L, job.intervalMillis)
            @Suppress("DEPRECATION")
            assertEquals(JobInfo.NETWORK_TYPE_ANY, job.networkType)
        } finally {
            ScaleSyncJob.cancel(context)
        }
        assertTrue(scaleJobs().isEmpty())
    }

    private fun measurement(id: String, time: Instant, value: Double, writer: String = ScaleSync.RENPHO) =
        ScaleSync.Measurement(id, time, value, writer)
}
