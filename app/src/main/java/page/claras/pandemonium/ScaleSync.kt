package page.claras.pandemonium

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal object ScaleSync {
    const val RENPHO = "com.renpho.health"
    private const val ACK = "import:"
    private const val PAGE_SIZE = 100
    private const val MAX_PAGES = 10
    private const val MAX_UPLOADS = 12
    private val window = Duration.ofDays(28)
    private val utcMillis = DateTimeFormatterBuilder().appendInstant(3).toFormatter()
    private val weightPermission = HealthPermission.getReadPermission(WeightRecord::class)
    private val fatPermission = HealthPermission.getReadPermission(BodyFatRecord::class)
    private const val BACKGROUND = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    private val origin = DataOrigin(RENPHO)
    private val main = Handler(Looper.getMainLooper())
    private val mutex = Mutex()
    private val stateLock = Any()

    fun interface Completion { fun done(status: Int, changed: Boolean) }

    private class Consent(client: String, generation: String, since: Long) {
        val client = client
        val generation = generation
        val since = since
    }

    internal class Measurement(id: String, time: Instant, value: Double, writer: String) {
        val id = id
        val time = time
        val value = value
        val writer = writer
    }

    internal class Import(sourceId: String, time: Instant, weight: String, fat: String?) {
        val sourceId = sourceId
        val time = time
        val weight = weight
        val fat = fat

        fun payload(): JSONObject = JSONObject().put("sourceId", sourceId).put("observedAt", utcMillis.format(time))
            .put("weightKg", weight).apply { if (fat != null) put("bodyFatPercent", fat) }

        fun withoutFat() = Import(sourceId, time, weight, null)
    }

    private class SyncResult(status: Int = 0, changed: Boolean = false) {
        val status = status
        val changed = changed
    }

    private enum class Status(label: Int) {
        BACKGROUND(R.string.life_scale_sync_background), FOREGROUND(R.string.life_scale_sync_foreground),
        PERMISSION(R.string.life_scale_sync_permission), UNAVAILABLE(R.string.life_scale_sync_unavailable);

        val label = label
    }

    @JvmStatic fun available(context: Context): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    @JvmStatic fun permissionContract() = PermissionController.createRequestPermissionResultContract()

    @JvmStatic fun requestedPermissions(context: Context): Set<String> {
        val client = HealthConnectClient.getOrCreate(context)
        val requested = mutableSetOf(weightPermission, fatPermission)
        if (supportsBackground(client)) requested += BACKGROUND
        return requested
    }

    @JvmStatic fun canReadWeight(granted: Set<String>) = weightPermission in granted

    @JvmStatic fun clientBinding(cookie: String?): String? =
        SessionManager.cookieValue(cookie, SessionManager.CLIENT)?.let(::sha256)

    @JvmStatic fun signedInBinding(): String? {
        val cookie = cookies()
        return if (SessionManager.cookieValue(cookie, SessionManager.SESSION) == null) null else clientBinding(cookie)
    }

    @JvmStatic fun active(context: Context): Boolean = consent(context) != null

    @JvmStatic fun status(context: Context): Int = Status.entries.firstOrNull {
        it.name == prefs(context).getString("status", null)
    }?.label ?: 0

    @JvmStatic fun enable(context: Context, expectedClient: String, done: Completion): Runnable {
        val app = context.applicationContext
        val job = CoroutineScope(Dispatchers.IO).launch {
            val result = try {
                if (!available(app)) SyncResult(R.string.life_scale_sync_unavailable)
                else if (signedInBinding() != expectedClient) SyncResult(R.string.life_signin_required)
                else {
                    val client = HealthConnectClient.getOrCreate(app)
                    val granted = client.permissionController.getGrantedPermissions()
                    if (weightPermission !in granted) SyncResult(R.string.life_scale_sync_permission)
                    else {
                        val begin = Consent(expectedClient, UUID.randomUUID().toString(), System.currentTimeMillis())
                        val enabled = synchronized(stateLock) {
                            if (signedInBinding() != expectedClient) false
                            else {
                                val previous = consent(app)
                                if (previous?.client != expectedClient) {
                                    prefs(app).edit().clear().putString("client", begin.client)
                                        .putString("generation", begin.generation).putLong("since", begin.since).apply()
                                }
                                true
                            }
                        }
                        if (enabled) sync(app, background = false)
                        else SyncResult(R.string.life_signin_required)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SyncResult(R.string.life_scale_sync_unavailable)
            }
            deliver(result, done)
        }
        return Runnable { job.cancel() }
    }

    @JvmStatic fun disconnect(context: Context) {
        val wasActive = synchronized(stateLock) {
            val wasActive = active(context)
            prefs(context).edit().clear().apply()
            wasActive
        }
        if (wasActive) ScaleSyncJob.cancel(context)
    }

    @JvmStatic fun foreground(context: Context, done: Completion): Runnable =
        launch(context, false, done)

    fun background(context: Context, done: () -> Unit): Runnable = launch(context, true) { _, _ -> done() }

    private fun launch(context: Context, background: Boolean, done: Completion): Runnable {
        val app = context.applicationContext
        val job = CoroutineScope(Dispatchers.IO).launch { deliver(sync(app, background), done) }
        return Runnable { job.cancel() }
    }

    private fun deliver(result: SyncResult, done: Completion) {
        main.post { done.done(result.status, result.changed) }
    }

    private suspend fun sync(context: Context, background: Boolean): SyncResult = mutex.withLock {
        val config = consent(context) ?: return@withLock SyncResult()
        val result = try {
            readAndImport(context, config, background)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            SyncResult(R.string.life_scale_sync_permission)
        } catch (error: PersonalLifeApi.Error) {
            if (error.status == 401 || error.status == 403) {
                clearIfSame(context, config)
                SyncResult(R.string.life_signin_required)
            } else SyncResult(R.string.life_scale_sync_unavailable)
        } catch (_: Exception) {
            SyncResult(R.string.life_scale_sync_unavailable)
        }
        synchronized(stateLock) {
            if (isCurrent(context, config)) prefs(context).edit()
                .putString("status", Status.entries.firstOrNull { it.label == result.status }?.name).apply()
        }
        result
    }

    private suspend fun readAndImport(context: Context, config: Consent, background: Boolean): SyncResult {
        if (!sameConsentAndClient(context, config)) {
            clearIfSame(context, config)
            return SyncResult(R.string.life_signin_required)
        }
        if (!available(context)) return SyncResult(R.string.life_scale_sync_unavailable)
        val client = HealthConnectClient.getOrCreate(context)
        val permissions = client.permissionController.getGrantedPermissions()
        if (weightPermission !in permissions) {
            ScaleSyncJob.cancel(context)
            return SyncResult(R.string.life_scale_sync_permission)
        }
        val auto = supportsBackground(client) && BACKGROUND in permissions
        if (background && !auto) {
            ScaleSyncJob.cancel(context)
            return SyncResult(R.string.life_scale_sync_foreground)
        }
        val ready = if (auto && ScaleSyncJob.schedule(context)) R.string.life_scale_sync_background
            else R.string.life_scale_sync_foreground
        val session = renewSession(context, config)
        if (session == SessionManager.Result.UNAVAILABLE) return SyncResult(R.string.life_scale_sync_unavailable)
        if (signedInBinding() != config.client || !sameConsentAndClient(context, config)) {
            clearIfSame(context, config)
            return SyncResult(R.string.life_signin_required)
        }

        val now = Instant.now()
        val scanned = Instant.ofEpochMilli(prefs(context).getLong("scanned", config.since))
        val start = maxOf(Instant.ofEpochMilli(config.since), minOf(scanned, now.minus(window)))
        val end = minOf(now, start.plus(window))
        if (start >= end) return SyncResult(ready)
        val range = TimeRangeFilter.between(start, end)
        val weights = read<WeightRecord>(client, range).map {
            Measurement(it.metadata.id, it.time, it.weight.inKilograms, it.metadata.dataOrigin.packageName)
        }
        val fats = if (fatPermission in permissions && weights.isNotEmpty()) {
            try {
                read<BodyFatRecord>(client, range).map {
                    Measurement(it.metadata.id, it.time, it.percentage.value, it.metadata.dataOrigin.packageName)
                }
            } catch (_: SecurityException) {
                emptyList()
            }
        } else emptyList()
        pruneAcks(context, config, start)
        var changed = false
        var failed = false
        var uploads = 0
        var remaining = false
        for (candidate in pair(weights, fats, start, end)) {
            kotlin.coroutines.coroutineContext.ensureActive()
            if (!sameConsentAndClient(context, config)) return SyncResult(changed = changed)
            // Permission may have changed since the read, and a disconnected generation cannot upload.
            val current = client.permissionController.getGrantedPermissions()
            if (weightPermission !in current || (background && BACKGROUND !in current)) {
                ScaleSyncJob.cancel(context)
                val stopped = if (weightPermission !in current) R.string.life_scale_sync_permission
                    else R.string.life_scale_sync_foreground
                return SyncResult(stopped, changed)
            }
            val reading = if (fatPermission in current) candidate else candidate.withoutFat()
            if (alreadyUploaded(context, reading) || !sameConsentAndClient(context, config)) continue
            if (uploads++ >= MAX_UPLOADS) {
                remaining = true
                break
            }
            try {
                val response = PersonalLifeApi.call(context, PersonalLifeApi.Operation.SCALE_SAVE, reading.payload(), config.client)
                val state = response.optString("state")
                if (state !in setOf("saved", "enriched", "duplicate")) throw IOException("Unexpected scale import result")
                acknowledge(context, config, reading)
                changed = changed || state != "duplicate"
            } catch (error: PersonalLifeApi.Error) {
                if (error.status != 409) throw error
                failed = true
            }
        }
        if (!failed && !remaining) synchronized(stateLock) {
            if (isCurrent(context, config)) prefs(context).edit().putLong("scanned", maxOf(scanned, end).toEpochMilli()).apply()
        }
        return SyncResult(if (failed) R.string.life_scale_sync_unavailable else ready, changed)
    }

    private suspend fun renewSession(context: Context, config: Consent): SessionManager.Result = suspendCancellableCoroutine { wait ->
        main.post {
            if (wait.isActive) {
                if (!sameConsentAndClient(context, config)) wait.resume(SessionManager.Result.UNAVAILABLE)
                else SessionManager.get(context).sync { result -> if (wait.isActive) wait.resume(result) }
            }
        }
    }

    private suspend inline fun <reified T : Record> read(client: HealthConnectClient, range: TimeRangeFilter): List<T> {
        val result = mutableListOf<T>()
        var page: String? = null
        repeat(MAX_PAGES) {
            val response = client.readRecords(ReadRecordsRequest<T>(range, setOf(origin), pageSize = PAGE_SIZE, pageToken = page))
            result += response.records
            val next = response.pageToken?.takeUnless(String::isEmpty) ?: return result
            if (next == page) throw IOException("Health Connect pagination did not advance")
            page = next
        }
        throw IOException("Health Connect returned too many scale measurements")
    }

    internal fun pair(weights: List<Measurement>, fats: List<Measurement>, from: Instant, until: Instant): List<Import> {
        val validWeights = weights.filter {
            it.writer == RENPHO && it.id.isNotBlank() && it.time >= from && it.time < until && it.value > 0 && it.value < 1000
        }.distinctBy { it.id }
        val weightsByTime = validWeights.groupingBy { it.time }.eachCount()
        val fatsByTime = fats.filter {
            it.writer == RENPHO && it.id.isNotBlank() && it.time >= from && it.time < until && it.value in 0.0..100.0
        }.distinctBy { it.id }.groupBy { it.time }
        return validWeights.sortedBy { it.time }.mapNotNull { weight ->
            val kg = decimal(weight.value)
            if (kg == "0") return@mapNotNull null
            val fat = if (weightsByTime[weight.time] == 1) fatsByTime[weight.time]?.singleOrNull() else null
            Import(sha256(weight.id), weight.time, kg, fat?.let { decimal(it.value) })
        }
    }

    private fun supportsBackground(client: HealthConnectClient): Boolean = client.features.getFeatureStatus(
        HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
    ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    private fun cookies(): String? = CookieManager.getInstance().getCookie(SessionManager.ORIGIN)

    private fun sameConsentAndClient(context: Context, expected: Consent): Boolean = synchronized(stateLock) {
        isCurrent(context, expected) && clientBinding(cookies()) == expected.client
    }

    private fun clearIfSame(context: Context, expected: Consent) {
        val cleared = synchronized(stateLock) {
            isCurrent(context, expected).also { if (it) prefs(context).edit().clear().apply() }
        }
        if (cleared) ScaleSyncJob.cancel(context)
    }

    private fun isCurrent(context: Context, expected: Consent) =
        prefs(context).getString("generation", null) == expected.generation

    private fun consent(context: Context): Consent? = with(prefs(context)) {
        val client = getString("client", null) ?: return null
        val generation = getString("generation", null) ?: return null
        Consent(client, generation, getLong("since", 0L))
    }

    private fun alreadyUploaded(context: Context, reading: Import): Boolean {
        val ack = prefs(context).getLong(ACK + reading.sourceId, 0)
        return ack > 0 || (ack < 0 && reading.fat == null)
    }

    private fun acknowledge(context: Context, config: Consent, reading: Import) = synchronized(stateLock) {
        if (isCurrent(context, config)) {
            val time = reading.time.toEpochMilli()
            prefs(context).edit().putLong(ACK + reading.sourceId, if (reading.fat != null) time else -time).apply()
        }
    }

    private fun pruneAcks(context: Context, config: Consent, start: Instant) = synchronized(stateLock) {
        if (isCurrent(context, config)) {
            val prefs = prefs(context)
            val editor = prefs.edit()
            prefs.all.forEach { (key, value) ->
                if (key.startsWith(ACK) && value is Long && kotlin.math.abs(value) < start.toEpochMilli()) editor.remove(key)
            }
            editor.apply()
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("personal_life_scale_sync", Context.MODE_PRIVATE)

    private fun decimal(value: Double) = BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString()

    private fun sha256(value: String) = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray())
        .joinToString("") { "%02x".format(it) }
}
