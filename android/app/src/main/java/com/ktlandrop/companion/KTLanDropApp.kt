package com.ktlandrop.companion

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.ktlandrop.companion.data.SettingsRepository
import com.ktlandrop.companion.data.db.CompanionDatabase
import com.ktlandrop.companion.network.CompanionApiClient
import com.ktlandrop.companion.scanner.MediaScanner
import com.ktlandrop.companion.transfer.PcDownloadManager
import com.ktlandrop.companion.transfer.UploadEngine

class KTLanDropApp : Application() {

    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var database: CompanionDatabase
        private set
    lateinit var apiClient: CompanionApiClient
        private set
    lateinit var mediaScanner: MediaScanner
        private set
    lateinit var uploadEngine: UploadEngine
        private set
    lateinit var pcDownloadManager: PcDownloadManager
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        settingsRepository = SettingsRepository(this)
        database = CompanionDatabase.get(this)
        apiClient = CompanionApiClient()
        mediaScanner = MediaScanner(this)
        uploadEngine = UploadEngine(this, settingsRepository, database, apiClient)
        pcDownloadManager = PcDownloadManager(this, apiClient)
    }

    private fun createNotificationChannels() {
        val channel = NotificationChannel(
            CHANNEL_TRANSFER,
            getString(R.string.notification_channel_transfer),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_transfer_desc)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_TRANSFER = "ktlandrop_transfer"
    }
}
