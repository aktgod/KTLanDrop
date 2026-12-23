package com.ktlandrop.companion.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "ktlandrop_settings")

enum class ConnectionMode(val label: String) {
    AUTO_LAN_FIRST("自动（局域网优先，自动切 Tailscale）"),
    LAN_ONLY("仅局域网"),
    TAILSCALE_ONLY("仅 Tailscale")
}

data class CompanionSettings(
    val lanEndpoint: String = "",
    val tailscaleEndpoint: String = "",
    val connectionMode: ConnectionMode = ConnectionMode.AUTO_LAN_FIRST,
    val syncPhotos: Boolean = true,
    val syncVideos: Boolean = true,
    val syncMusic: Boolean = true,
    val wifiOnly: Boolean = false,
    val lastPcId: String = "",
    val lastPcName: String = "",
    val lastLibraryId: String = "",
    val lastReceiveRootName: String = "",
    val useAlbumFilter: Boolean = false,
    val selectedAlbumKeys: Set<String> = emptySet()
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val LAN_ENDPOINT = stringPreferencesKey("lan_endpoint")
        val TAILSCALE_ENDPOINT = stringPreferencesKey("tailscale_endpoint")
        val CONNECTION_MODE = stringPreferencesKey("connection_mode")
        val SYNC_PHOTOS = booleanPreferencesKey("sync_photos")
        val SYNC_VIDEOS = booleanPreferencesKey("sync_videos")
        val SYNC_MUSIC = booleanPreferencesKey("sync_music")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val LAST_PC_ID = stringPreferencesKey("last_pc_id")
        val LAST_PC_NAME = stringPreferencesKey("last_pc_name")
        val LAST_LIBRARY_ID = stringPreferencesKey("last_library_id")
        val LAST_RECEIVE_ROOT_NAME = stringPreferencesKey("last_receive_root_name")
        val USE_ALBUM_FILTER = booleanPreferencesKey("use_album_filter")
        val SELECTED_ALBUM_KEYS = stringSetPreferencesKey("selected_album_keys")
    }

    val settingsFlow: Flow<CompanionSettings> = context.dataStore.data.map { prefs ->
        val modeName = prefs[Keys.CONNECTION_MODE] ?: ConnectionMode.AUTO_LAN_FIRST.name
        val mode = ConnectionMode.entries.firstOrNull { it.name == modeName }
            ?: ConnectionMode.AUTO_LAN_FIRST
        CompanionSettings(
            lanEndpoint = prefs[Keys.LAN_ENDPOINT].orEmpty(),
            tailscaleEndpoint = prefs[Keys.TAILSCALE_ENDPOINT].orEmpty(),
            connectionMode = mode,
            syncPhotos = prefs[Keys.SYNC_PHOTOS] ?: true,
            syncVideos = prefs[Keys.SYNC_VIDEOS] ?: true,
            syncMusic = prefs[Keys.SYNC_MUSIC] ?: true,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
            lastPcId = prefs[Keys.LAST_PC_ID].orEmpty(),
            lastPcName = prefs[Keys.LAST_PC_NAME].orEmpty(),
            lastLibraryId = prefs[Keys.LAST_LIBRARY_ID].orEmpty(),
            lastReceiveRootName = prefs[Keys.LAST_RECEIVE_ROOT_NAME].orEmpty(),
            useAlbumFilter = prefs[Keys.USE_ALBUM_FILTER] ?: false,
            selectedAlbumKeys = prefs[Keys.SELECTED_ALBUM_KEYS] ?: emptySet()
        )
    }

    suspend fun current(): CompanionSettings = settingsFlow.first()

    suspend fun updateEndpoints(lan: String, tailscale: String, mode: ConnectionMode) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAN_ENDPOINT] = normalizeEndpoint(lan)
            prefs[Keys.TAILSCALE_ENDPOINT] = normalizeEndpoint(tailscale)
            prefs[Keys.CONNECTION_MODE] = mode.name
        }
    }

    suspend fun updateSyncOptions(
        photos: Boolean,
        videos: Boolean,
        music: Boolean,
        wifiOnly: Boolean
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SYNC_PHOTOS] = photos
            prefs[Keys.SYNC_VIDEOS] = videos
            prefs[Keys.SYNC_MUSIC] = music
            prefs[Keys.WIFI_ONLY] = wifiOnly
        }
    }

    suspend fun updateLastPcInfo(
        pcId: String,
        pcName: String,
        libraryId: String,
        receiveRootName: String
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_PC_ID] = pcId
            prefs[Keys.LAST_PC_NAME] = pcName
            prefs[Keys.LAST_LIBRARY_ID] = libraryId
            prefs[Keys.LAST_RECEIVE_ROOT_NAME] = receiveRootName
        }
    }

    suspend fun updateAlbumSelection(useFilter: Boolean, selectedKeys: Set<String>) {
        context.dataStore.edit { prefs ->
            prefs[Keys.USE_ALBUM_FILTER] = useFilter
            prefs[Keys.SELECTED_ALBUM_KEYS] = selectedKeys
        }
    }

    companion object {
        fun normalizeEndpoint(raw: String): String {
            var trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed = "http://$trimmed"
            }
            return trimmed
        }
    }
}
