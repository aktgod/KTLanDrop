package com.ktlandrop.companion.phoneshare

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ktlandrop.companion.KTLanDropApp
import com.ktlandrop.companion.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

data class PhoneShareState(
    val isActive: Boolean = false,
    val observedIp: String = "",
    val pcName: String = "",
    val port: Int = PhoneShareService.PORT,
    val idleRemainingSec: Int = PhoneShareService.IDLE_TIMEOUT_SEC,
    val statusText: String = "未开启（点击按需开启）",
    val error: String? = null
)

object PhoneShareController {
    private val _state = MutableStateFlow(PhoneShareState())
    val state: StateFlow<PhoneShareState> = _state.asStateFlow()

    internal fun update(state: PhoneShareState) {
        _state.value = state
    }

    fun start(context: Context) {
        val intent = Intent(context, PhoneShareService::class.java).apply {
            action = PhoneShareService.ACTION_START
        }
        context.startForegroundService(intent)
    }

    fun stop(context: Context) {
        val intent = Intent(context, PhoneShareService::class.java).apply {
            action = PhoneShareService.ACTION_STOP
        }
        context.startService(intent)
    }
}

class PhoneShareService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: PhoneHttpServer? = null
    private var heartbeatJob: Job? = null
    private var idleWatchJob: Job? = null

    @Volatile
    private var lastUserActivityMs: Long = 0L

    private var sessionId: String = ""
    private var entryToken: String = ""
    private var lastEndpoint: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdownAndStop("已关闭手机只读共享")
                return START_NOT_STICKY
            }
            else -> startSharing()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        shutdownAndStop("已达到系统后台时限，自动关闭共享")
    }

    override fun onDestroy() {
        cleanupSync()
        super.onDestroy()
    }

    private fun startSharing() {
        if (server != null) return
        sessionId = UUID.randomUUID().toString().replace("-", "")
        val rand = ByteArray(32)
        SecureRandom().nextBytes(rand)
        entryToken = Base64.getUrlEncoder().withoutPadding().encodeToString(rand)
        lastUserActivityMs = SystemClock.elapsedRealtime()

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("手机只读共享已开启", "正在向电脑注册入口..."),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )

        try {
            val srv = PhoneHttpServer(this, PORT, entryToken) {
                lastUserActivityMs = SystemClock.elapsedRealtime()
            }
            srv.start()
            server = srv
        } catch (t: Throwable) {
            PhoneShareController.update(
                PhoneShareState(isActive = false, statusText = "启动失败", error = t.message ?: "端口 $PORT 被占用")
            )
            stopSelf()
            return
        }

        PhoneShareController.update(
            PhoneShareState(
                isActive = true,
                port = PORT,
                idleRemainingSec = IDLE_TIMEOUT_SEC,
                statusText = "正在向电脑注册手机访问入口..."
            )
        )

        val app = application as KTLanDropApp
        val phoneName = (Build.MODEL ?: "Android Phone").take(48)

        heartbeatJob = scope.launch {
            while (isActive) {
                try {
                    val settings = app.settingsRepository.current()
                    val info = app.apiClient.resolveEndpoint(settings)
                    lastEndpoint = info.endpoint
                    val res = app.apiClient.registerPhoneLink(
                        endpoint = info.endpoint,
                        sessionId = sessionId,
                        phoneName = phoneName,
                        port = PORT,
                        token = entryToken
                    )
                    val remain = remainingIdleSeconds()
                    val msg = "电脑已发现本机：${res.observedIp}:$PORT（请在 PC 端点击「浏览手机文件」）"
                    PhoneShareController.update(
                        PhoneShareState(
                            isActive = true,
                            observedIp = res.observedIp,
                            pcName = info.pcName,
                            port = PORT,
                            idleRemainingSec = remain,
                            statusText = msg
                        )
                    )
                    updateNotification("电脑可访问手机文件", "目标电脑：${info.pcName} · 空闲自动关闭")
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    PhoneShareController.update(
                        PhoneShareController.state.value.copy(
                            isActive = true,
                            statusText = "手机服务已监听 :$PORT（等待连接电脑）",
                            error = t.message
                        )
                    )
                }
                delay(20_000L)
            }
        }

        idleWatchJob = scope.launch {
            while (isActive) {
                delay(5_000L)
                val activeDownloads = server?.activeDownloadCount ?: 0
                if (activeDownloads > 0) {
                    lastUserActivityMs = SystemClock.elapsedRealtime()
                }
                val remain = remainingIdleSeconds()
                if (remain <= 0) {
                    shutdownAndStop("超过 15 分钟无访问，已自动关闭共享")
                    break
                } else {
                    PhoneShareController.update(
                        PhoneShareController.state.value.copy(idleRemainingSec = remain)
                    )
                }
            }
        }
    }

    private fun remainingIdleSeconds(): Int {
        val elapsedSec = ((SystemClock.elapsedRealtime() - lastUserActivityMs) / 1000L).toInt()
        return (IDLE_TIMEOUT_SEC - elapsedSec).coerceAtLeast(0)
    }

    private fun shutdownAndStop(reason: String) {
        val ep = lastEndpoint
        val sid = sessionId
        cleanupSync()
        PhoneShareController.update(PhoneShareState(isActive = false, statusText = reason))
        if (ep.isNotBlank() && sid.isNotBlank()) {
            val app = application as KTLanDropApp
            scope.launch {
                runCatching { app.apiClient.unregisterPhoneLink(ep, sid) }
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupSync() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        idleWatchJob?.cancel()
        idleWatchJob = null
        server?.stop()
        server = null
    }

    private fun updateNotification(title: String, text: String) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification(title, text))
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PhoneShareService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, KTLanDropApp.CHANNEL_TRANSFER)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "停止共享", stopIntent)
            .build()
    }

    companion object {
        const val PORT = 8890
        const val IDLE_TIMEOUT_SEC = 15 * 60
        const val NOTIFICATION_ID = 888905
        const val ACTION_START = "com.ktlandrop.companion.action.START_PHONE_SHARE"
        const val ACTION_STOP = "com.ktlandrop.companion.action.STOP_PHONE_SHARE"
    }
}
