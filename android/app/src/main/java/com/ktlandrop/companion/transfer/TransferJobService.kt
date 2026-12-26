package com.ktlandrop.companion.transfer

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.ktlandrop.companion.KTLanDropApp
import com.ktlandrop.companion.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.isActive

object TransferScheduler {
    const val JOB_ID = 888901
    const val NOTIFICATION_ID = 888902

    fun start(context: Context, wifiOnly: Boolean, estimatedBytes: Long = 10L * 1024 * 1024, downloadBytes: Long = 0): Boolean {
        val engine = (context.applicationContext as KTLanDropApp).uploadEngine
        // A running worker reads newly committed rows on the next loop iteration.
        if (engine.state.value.isRunning && !engine.isPauseRequested()) return true
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val component = ComponentName(context, TransferJobService::class.java)
        val networkType = if (wifiOnly) {
            JobInfo.NETWORK_TYPE_UNMETERED
        } else {
            JobInfo.NETWORK_TYPE_ANY
        }
        val builder = JobInfo.Builder(JOB_ID, component)
            .setUserInitiated(true)
            .setRequiredNetworkType(networkType)
            .setEstimatedNetworkBytes(downloadBytes, estimatedBytes.coerceAtLeast(0L))
        return runCatching {
            scheduler.schedule(builder.build()) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
    }

    fun stop(context: Context) {
        val app = context.applicationContext as KTLanDropApp
        app.uploadEngine.requestPause()
        val scheduler = context.getSystemService(JobScheduler::class.java)
        scheduler.cancel(JOB_ID)
    }
}

class TransferJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var runningJob: Job? = null

    private companion object { val queueLock = Mutex() }

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as KTLanDropApp
        val initialNotification = buildNotification("KTLanDrop 传输", "正在准备传输队列...", 0, 0)
        setNotification(
            params,
            TransferScheduler.NOTIFICATION_ID,
            initialNotification,
            JOB_END_NOTIFICATION_POLICY_DETACH
        )

        val nm = getSystemService(NotificationManager::class.java)
        runningJob?.cancel()
        runningJob = scope.launch {
            queueLock.withLock {
                try {
                    app.uploadEngine.runQueue { title, text, progress, max ->
                        runCatching {
                            nm.notify(
                                TransferScheduler.NOTIFICATION_ID,
                                buildNotification(title, text, progress, max)
                            )
                        }
                    }
                    val finalState = app.uploadEngine.state.value
                    runCatching {
                        nm.notify(
                            TransferScheduler.NOTIFICATION_ID,
                            buildNotification(
                                "KTLanDrop 传输",
                                finalState.lastError ?: finalState.statusText,
                                0,
                                0,
                                ongoing = false
                            )
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    runCatching {
                        nm.notify(
                            TransferScheduler.NOTIFICATION_ID,
                            buildNotification(
                                "KTLanDrop 传输出错",
                                t.message ?: "后台传输异常中断",
                                0,
                                0,
                                ongoing = false
                            )
                        )
                    }
                } finally {
                    if (isActive) {
                        runCatching { jobFinished(params, false) }
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val app = application as KTLanDropApp
        val userPaused = app.uploadEngine.isPauseRequested()
        runningJob?.cancel()
        app.uploadEngine.downloads.interrupt()
        // Reschedule automatically if system stopped the job (e.g. transient network change) and user did not pause
        return !userPaused
    }

    private fun buildNotification(
        title: String,
        text: String,
        progress: Int,
        max: Int,
        ongoing: Boolean = true
    ): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, KTLanDropApp.CHANNEL_TRANSFER)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .apply {
                if (max > 0) setProgress(max, progress, false)
                else if (ongoing) setProgress(0, 0, true)
            }
            .build()
    }
}
