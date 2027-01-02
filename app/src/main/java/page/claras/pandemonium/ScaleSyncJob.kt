package page.claras.pandemonium

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

class ScaleSyncJob : JobService() {
    private var running: JobParameters? = null
    private var stop: Runnable? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!ScaleSync.active(this)) return false
        running = params
        stop = ScaleSync.background(this) {
            if (running === params) {
                running = null
                stop = null
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (running === params) {
            running = null
            stop?.run()
            stop = null
        }
        return false // The next periodic run can retry without waking the device sooner.
    }

    companion object {
        private const val JOB_ID = 42213

        fun schedule(context: Context): Boolean {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(JOB_ID) != null) return true
            return jobs.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, ScaleSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(30 * 60_000L)
                .setPersisted(true)
                .build()) == JobScheduler.RESULT_SUCCESS
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }
}
