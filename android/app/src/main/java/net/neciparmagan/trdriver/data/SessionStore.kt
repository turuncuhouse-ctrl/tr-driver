package net.neciparmagan.trdriver.data

import android.content.Context
import android.content.SharedPreferences
import net.neciparmagan.trdriver.BuildConfig
import org.json.JSONArray

class SessionStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = SecurePrefs.open(appContext, SECURE_PREFS_NAME, PREFS_NAME)

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER, BuildConfig.DEFAULT_SERVER)?.trimEnd('/')
            ?: BuildConfig.DEFAULT_SERVER
        set(value) = prefs.edit().putString(KEY_SERVER, value.trimEnd('/')).apply()

    var token: String?
        get() = prefs.getString(KEY_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_TOKEN, value).apply()

    var email: String
        get() = prefs.getString(KEY_EMAIL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_EMAIL, value).apply()

    var storageRootId: String
        get() = prefs.getString(KEY_ROOT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ROOT, value).apply()

    var photosRootId: String
        get() = prefs.getString(KEY_PHOTOS_ROOT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PHOTOS_ROOT, value).apply()

    /** true = grid (Windows-like thumbs), false = list */
    var filesGridLayout: Boolean
        get() = prefs.getBoolean(KEY_FILES_GRID, false)
        set(value) = prefs.edit().putBoolean(KEY_FILES_GRID, value).apply()

    /** Last folder the user browsed (for share-import target). */
    var lastBrowseFolderId: String
        get() = prefs.getString(KEY_LAST_BROWSE_FOLDER, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_BROWSE_FOLDER, value).apply()

    var galleryBackupEnabled: Boolean
        get() = prefs.getBoolean(KEY_GALLERY_ON, false)
        set(value) = prefs.edit().putBoolean(KEY_GALLERY_ON, value).apply()

    // --- per-type backup switches (0.10.0) ---------------------------------
    // Defaults on: photos/videos behave exactly as before; audio and
    // documents join the same Wi-Fi-only background pipeline.

    var backupPhotosOn: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_PHOTOS, true)
        set(value) = prefs.edit().putBoolean(KEY_BACKUP_PHOTOS, value).apply()

    var backupVideosOn: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_VIDEOS, true)
        set(value) = prefs.edit().putBoolean(KEY_BACKUP_VIDEOS, value).apply()

    var backupAudioOn: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_AUDIO, true)
        set(value) = prefs.edit().putBoolean(KEY_BACKUP_AUDIO, value).apply()

    var backupDocsOn: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_DOCS, true)
        set(value) = prefs.edit().putBoolean(KEY_BACKUP_DOCS, value).apply()

    fun backupTypeToggles(): net.neciparmagan.trdriver.data.BackupPolicy.TypeToggles =
        net.neciparmagan.trdriver.data.BackupPolicy.TypeToggles(
            photo = backupPhotosOn,
            video = backupVideosOn,
            audio = backupAudioOn,
            doc = backupDocsOn,
        )

    // --- rehber / SMS yedeği (0.11.0) -------------------------------------
    // Both default to off: the user must read the explanation dialog and grant
    // READ_CONTACTS / READ_SMS before anything is read.

    var contactsBackupEnabled: Boolean
        get() = prefs.getBoolean(KEY_CONTACTS_BACKUP, false)
        set(value) = prefs.edit().putBoolean(KEY_CONTACTS_BACKUP, value).apply()

    var smsBackupEnabled: Boolean
        get() = prefs.getBoolean(KEY_SMS_BACKUP, false)
        set(value) = prefs.edit().putBoolean(KEY_SMS_BACKUP, value).apply()

    // --- arama kaydı + uygulama kullanım günlüğü (0.16.2) ----------------
    // Same consent model: default off, explanation dialog, then the grant.

    var callLogBackupEnabled: Boolean
        get() = prefs.getBoolean(KEY_CALL_BACKUP, false)
        set(value) = prefs.edit().putBoolean(KEY_CALL_BACKUP, value).apply()

    var appUsageLogEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_USAGE_LOG, false)
        set(value) = prefs.edit().putBoolean(KEY_APP_USAGE_LOG, value).apply()

    /** Last successful app-usage push; usage is throttled, it changes all day. */
    var appUsageLastPushAt: Long
        get() = prefs.getLong(KEY_APP_USAGE_LAST_PUSH, 0L)
        set(value) = prefs.edit().putLong(KEY_APP_USAGE_LAST_PUSH, value).apply()

    /** Small personal data (contacts, SMS, calls, usage): any network. */
    fun anyCommsBackupEnabled(): Boolean =
        contactsBackupEnabled || smsBackupEnabled || callLogBackupEnabled || appUsageLogEnabled

    fun anyBackupEnabled(): Boolean = galleryBackupEnabled || anyCommsBackupEnabled()

    /**
     * Galeri yedekleme yalnızca Wi‑Fi / Ethernet üzerinden yapılır.
     * Mobil veri yedeklemesi bilinçli olarak kapatılmıştır (kota / maliyet).
     */
    var backupOnWifi: Boolean
        get() = true
        set(_) {
            // Always Wi‑Fi-only; ignore writes that would disable Wi‑Fi backup.
            prefs.edit()
                .putBoolean(KEY_BACKUP_WIFI, true)
                .putBoolean(KEY_BACKUP_MOBILE, false)
                .putBoolean(KEY_WIFI_ONLY, true)
                .apply()
        }

    /** Always false — mobil veri ile yedekleme yok. */
    var backupOnMobile: Boolean
        get() = false
        set(_) {
            prefs.edit().putBoolean(KEY_BACKUP_MOBILE, false).apply()
        }

    /** Always true — yalnız Wi‑Fi. */
    var wifiOnlyBackup: Boolean
        get() = true
        set(_) {
            backupOnWifi = true
            backupOnMobile = false
        }

    /** Last time a backup batch actually ran. Used to detect a silently stalled backup. */
    var lastBackupHeartbeatAt: Long
        get() = prefs.getLong(KEY_BACKUP_HEARTBEAT, 0L)
        set(value) = prefs.edit().putLong(KEY_BACKUP_HEARTBEAT, value).apply()

    /** Last time a backup pass finished with nothing left pending (fully backed up). */
    var lastBackupSuccessAt: Long
        get() = prefs.getLong(KEY_BACKUP_SUCCESS, 0L)
        set(value) = prefs.edit().putLong(KEY_BACKUP_SUCCESS, value).apply()

    var lastBackupMessage: String
        get() = prefs.getString(KEY_LAST_MSG, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_MSG, value).apply()

    var backupActive: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_ACTIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_BACKUP_ACTIVE, value).apply()

    var backupCurrentFile: String
        get() = prefs.getString(KEY_BACKUP_CURRENT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_BACKUP_CURRENT, value).apply()

    var backupDoneCount: Int
        get() = prefs.getInt(KEY_BACKUP_DONE, 0)
        set(value) = prefs.edit().putInt(KEY_BACKUP_DONE, value).apply()

    var backupPendingCount: Int
        get() = prefs.getInt(KEY_BACKUP_PENDING, 0)
        set(value) = prefs.edit().putInt(KEY_BACKUP_PENDING, value).apply()

    var backupPercent: Int
        get() = prefs.getInt(KEY_BACKUP_PERCENT, 0)
        set(value) = prefs.edit().putInt(KEY_BACKUP_PERCENT, value.coerceIn(0, 100)).apply()

    /** Bytes sent for the file currently being uploaded (0 if idle). */
    var backupFileBytesSent: Long
        get() = prefs.getLong(KEY_BACKUP_BYTES_SENT, 0L)
        set(value) = prefs.edit().putLong(KEY_BACKUP_BYTES_SENT, value.coerceAtLeast(0L)).apply()

    var backupFileBytesTotal: Long
        get() = prefs.getLong(KEY_BACKUP_BYTES_TOTAL, 0L)
        set(value) = prefs.edit().putLong(KEY_BACKUP_BYTES_TOTAL, value.coerceAtLeast(0L)).apply()

    /** 0–100 for the current file; falls back to overall backupPercent when unknown. */
    val backupFilePercent: Int
        get() {
            val total = backupFileBytesTotal
            if (total <= 0L) return 0
            return ((backupFileBytesSent * 100L) / total).toInt().coerceIn(0, 100)
        }

    /** Prefer current-file byte progress while an upload is active. */
    val backupDisplayPercent: Int
        get() = if (backupActive && backupFileBytesTotal > 0L) backupFilePercent else backupPercent

    var deviceName: String
        get() {
            val stored = prefs.getString(KEY_DEVICE, "") ?: ""
            if (stored.isNotBlank()) return stored
            val generated = "Android-" + (android.os.Build.MODEL ?: "Phone").replace(" ", "-")
            prefs.edit().putString(KEY_DEVICE, generated).apply()
            return generated
        }
        set(value) = prefs.edit().putString(KEY_DEVICE, value).apply()

    /** Persistable SAF tree URIs for extra backup folders. */
    var backupFolderUris: List<String>
        get() {
            val raw = prefs.getString(KEY_BACKUP_FOLDERS, "[]") ?: "[]"
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i)
                        if (s.isNotBlank()) add(s)
                    }
                }
            }.getOrDefault(emptyList())
        }
        set(value) {
            val arr = JSONArray()
            value.distinct().forEach { arr.put(it) }
            prefs.edit().putString(KEY_BACKUP_FOLDERS, arr.toString()).apply()
        }

    fun addBackupFolderUri(uri: String) {
        if (uri.isBlank()) return
        backupFolderUris = backupFolderUris + uri
    }

    fun removeBackupFolderUri(uri: String) {
        backupFolderUris = backupFolderUris.filterNot { it == uri }
    }

    /**
     * Absolute preset folder paths walked directly when the app holds
     * all-files access (MANAGE_EXTERNAL_STORAGE / legacy storage read).
     * Paths are validated against [net.neciparmagan.trdriver.data.BackupPolicy.isSafeDirectPath].
     */
    var backupPresetPaths: List<String>
        get() {
            val raw = prefs.getString(KEY_BACKUP_PRESETS, "[]") ?: "[]"
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i)
                        if (s.isNotBlank()) add(s)
                    }
                }
            }.getOrDefault(emptyList())
        }
        set(value) {
            val arr = JSONArray()
            value
                .filter { net.neciparmagan.trdriver.data.BackupPolicy.isSafeDirectPath(it) }
                .distinct()
                .forEach { arr.put(it) }
            prefs.edit().putString(KEY_BACKUP_PRESETS, arr.toString()).apply()
        }

    fun addBackupPresetPath(path: String) {
        if (!net.neciparmagan.trdriver.data.BackupPolicy.isSafeDirectPath(path)) return
        backupPresetPaths = backupPresetPaths + path
    }

    fun removeBackupPresetPath(path: String) {
        backupPresetPaths = backupPresetPaths.filterNot { it == path }
    }

    /** True once the all-files-access explanation dialog has been shown. */
    var allFilesAccessAsked: Boolean
        get() = prefs.getBoolean(KEY_ALL_FILES_ASKED, false)
        set(value) = prefs.edit().putBoolean(KEY_ALL_FILES_ASKED, value).apply()

    /** Last plate folder used in vehicle intake (for quick re-open). */
    var lastIntakePlate: String
        get() = prefs.getString(KEY_LAST_INTAKE_PLATE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_INTAKE_PLATE, value.trim()).apply()

    var lastIntakeFolderId: String
        get() = prefs.getString(KEY_LAST_INTAKE_FOLDER_ID, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_INTAKE_FOLDER_ID, value).apply()

    /** Recently used intake plates, newest first (max 8). */
    var recentIntakePlates: List<String>
        get() {
            val raw = prefs.getString(KEY_RECENT_INTAKE_PLATES, "[]") ?: "[]"
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i)
                        if (s.isNotBlank()) add(s)
                    }
                }
            }.getOrDefault(emptyList())
        }
        set(value) {
            val arr = JSONArray()
            value.map { it.trim() }.filter { it.isNotBlank() }.distinctBy { it.uppercase() }.take(8)
                .forEach { arr.put(it) }
            prefs.edit().putString(KEY_RECENT_INTAKE_PLATES, arr.toString()).apply()
        }

    fun rememberIntakePlate(plate: String, folderId: String) {
        val p = plate.trim()
        if (p.isBlank() || folderId.isBlank()) return
        lastIntakePlate = p
        lastIntakeFolderId = folderId
        recentIntakePlates = listOf(p) + recentIntakePlates.filterNot { it.equals(p, ignoreCase = true) }
    }

    fun updateBackupProgress(
        active: Boolean,
        currentFile: String = "",
        doneCount: Int = 0,
        pendingCount: Int = 0,
        message: String? = null,
        clearFileBytes: Boolean = false,
    ) {
        val total = doneCount + pendingCount
        val percent = when {
            total <= 0 -> 0
            else -> ((doneCount * 100) / total).coerceIn(0, 100)
        }
        val editor = prefs.edit()
            .putBoolean(KEY_BACKUP_ACTIVE, active)
            .putString(KEY_BACKUP_CURRENT, currentFile)
            .putInt(KEY_BACKUP_DONE, doneCount.coerceAtLeast(0))
            .putInt(KEY_BACKUP_PENDING, pendingCount.coerceAtLeast(0))
            .putInt(KEY_BACKUP_PERCENT, percent)
        if (clearFileBytes || !active) {
            editor.putLong(KEY_BACKUP_BYTES_SENT, 0L).putLong(KEY_BACKUP_BYTES_TOTAL, 0L)
        }
        if (message != null) {
            editor.putString(KEY_LAST_MSG, message)
        }
        editor.apply()
    }

    fun updateBackupFileBytes(sent: Long, total: Long) {
        prefs.edit()
            .putLong(KEY_BACKUP_BYTES_SENT, sent.coerceAtLeast(0L))
            .putLong(KEY_BACKUP_BYTES_TOTAL, total.coerceAtLeast(0L))
            .apply()
    }

    fun clearBackupProgress(message: String? = null) {
        updateBackupProgress(
            active = false,
            currentFile = "",
            doneCount = 0,
            pendingCount = 0,
            message = message,
            clearFileBytes = true,
        )
    }

    var uploadQueueActive: Boolean
        get() = prefs.getBoolean(KEY_UPLOAD_Q_ACTIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_UPLOAD_Q_ACTIVE, value).apply()

    var uploadQueueCurrentFile: String
        get() = prefs.getString(KEY_UPLOAD_Q_CURRENT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_UPLOAD_Q_CURRENT, value).apply()

    var uploadQueueDone: Int
        get() = prefs.getInt(KEY_UPLOAD_Q_DONE, 0)
        set(value) = prefs.edit().putInt(KEY_UPLOAD_Q_DONE, value.coerceAtLeast(0)).apply()

    var uploadQueuePending: Int
        get() = prefs.getInt(KEY_UPLOAD_Q_PENDING, 0)
        set(value) = prefs.edit().putInt(KEY_UPLOAD_Q_PENDING, value.coerceAtLeast(0)).apply()

    var uploadQueueMessage: String
        get() = prefs.getString(KEY_UPLOAD_Q_MSG, "") ?: ""
        set(value) = prefs.edit().putString(KEY_UPLOAD_Q_MSG, value).apply()

    var uploadQueueBytesSent: Long
        get() = prefs.getLong(KEY_UPLOAD_Q_BYTES_SENT, 0L)
        set(value) = prefs.edit().putLong(KEY_UPLOAD_Q_BYTES_SENT, value.coerceAtLeast(0L)).apply()

    var uploadQueueBytesTotal: Long
        get() = prefs.getLong(KEY_UPLOAD_Q_BYTES_TOTAL, 0L)
        set(value) = prefs.edit().putLong(KEY_UPLOAD_Q_BYTES_TOTAL, value.coerceAtLeast(0L)).apply()

    fun updateUploadQueueProgress(
        active: Boolean,
        currentFile: String = "",
        done: Int = 0,
        pending: Int = 0,
        message: String? = null,
        clearBytes: Boolean = false,
    ) {
        val editor = prefs.edit()
            .putBoolean(KEY_UPLOAD_Q_ACTIVE, active)
            .putString(KEY_UPLOAD_Q_CURRENT, currentFile)
            .putInt(KEY_UPLOAD_Q_DONE, done.coerceAtLeast(0))
            .putInt(KEY_UPLOAD_Q_PENDING, pending.coerceAtLeast(0))
        if (message != null) editor.putString(KEY_UPLOAD_Q_MSG, message)
        if (clearBytes || !active) {
            editor.putLong(KEY_UPLOAD_Q_BYTES_SENT, 0L).putLong(KEY_UPLOAD_Q_BYTES_TOTAL, 0L)
        }
        editor.apply()
    }

    fun updateUploadQueueFileBytes(sent: Long, total: Long) {
        prefs.edit()
            .putLong(KEY_UPLOAD_Q_BYTES_SENT, sent.coerceAtLeast(0L))
            .putLong(KEY_UPLOAD_Q_BYTES_TOTAL, total.coerceAtLeast(0L))
            .apply()
    }

    fun clearUploadQueueProgress(message: String? = null) {
        updateUploadQueueProgress(
            active = false,
            currentFile = "",
            done = 0,
            pending = 0,
            message = message,
            clearBytes = true,
        )
    }

    fun backupFileBytesLabel(): String {
        val total = backupFileBytesTotal
        if (total <= 0L) return ""
        return "${formatBytes(backupFileBytesSent)} / ${formatBytes(total)}"
    }

    fun registerBackupListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterBackupListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun backupStatusLine(): String {
        val commsLabel = buildList {
            if (contactsBackupEnabled) add("Rehber")
            if (smsBackupEnabled) add("SMS")
            if (callLogBackupEnabled) add("Arama")
            if (appUsageLogEnabled) add("Kullanım")
        }.joinToString("/")
        if (!galleryBackupEnabled) {
            if (commsLabel.isEmpty()) return "Yedek: kapalı"
            return "Yedek: $commsLabel açık · her ağda"
        }
        if (backupActive) {
            val name = backupCurrentFile.ifBlank { "dosya" }
            val left = backupPendingCount
            val bytes = backupFileBytesLabel()
            val pct = backupDisplayPercent
            return buildString {
                append("Yedekleniyor · $name")
                if (bytes.isNotBlank()) append(" · $bytes")
                append(" · %$pct")
                if (left > 0) append(" · kalan $left")
            }
        }
        if (backupPendingCount > 0) {
            return "Yedek: bekliyor · kalan $backupPendingCount · %$backupPercent"
        }
        val last = lastBackupMessage.ifBlank { "hazır" }
        val comms = if (commsLabel.isEmpty()) "" else " · $commsLabel"
        return "Yedek: açık · $last$comms"
    }

    // --- LocalTel IP arama (0.13.0) -----------------------------------------
    // Secret stays inside EncryptedSharedPreferences (SecurePrefs) locally
    // and is never written to logs.

    /** Own phone already registered on the server (first-run prompt done). */
    var myPhoneRegistered: Boolean
        get() = prefs.getBoolean("lt_my_phone_registered", false)
        set(value) = prefs.edit().putBoolean("lt_my_phone_registered", value).apply()

    /** Manual "this contact number = that TR Driver extension" choice. */
    fun contactAlias(key: String): String? = prefs.getString("lt_alias_$key", null)?.takeIf { it.isNotBlank() }
    fun setContactAlias(key: String, extension: String) {
        prefs.edit().putString("lt_alias_$key", extension).apply()
    }

    var localTelEnabled: Boolean
        get() = prefs.getBoolean(KEY_LT_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_LT_ENABLED, value).apply()

    var localTelProviderType: String
        get() = prefs.getString(KEY_LT_PROVIDER, "sip") ?: "sip"
        set(value) = prefs.edit().putString(KEY_LT_PROVIDER, value.trim().lowercase()).apply()

    var localTelServerUrl: String
        get() = prefs.getString(KEY_LT_SERVER, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LT_SERVER, value.trim()).apply()

    var localTelSipDomain: String
        get() = prefs.getString(KEY_LT_DOMAIN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LT_DOMAIN, value.trim()).apply()

    var localTelSipPort: Int
        get() = prefs.getInt(KEY_LT_PORT, 5060)
        set(value) = prefs.edit().putInt(KEY_LT_PORT, value.coerceIn(1, 65535)).apply()

    var localTelTransport: String
        get() = prefs.getString(KEY_LT_TRANSPORT, "udp") ?: "udp"
        set(value) = prefs.edit().putString(KEY_LT_TRANSPORT, value.trim().lowercase()).apply()

    var localTelUsername: String
        get() = prefs.getString(KEY_LT_USERNAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LT_USERNAME, value.trim()).apply()

    var localTelExtension: String
        get() = prefs.getString(KEY_LT_EXTENSION, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LT_EXTENSION, value.trim()).apply()

    var localTelDisplayName: String
        get() = prefs.getString(KEY_LT_DISPLAY_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LT_DISPLAY_NAME, value.trim()).apply()

    var localTelSecret: String
        get() = prefs.getString(KEY_LT_SECRET, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LT_SECRET, value).apply()

    var localTelOutboundPrefix: String
        get() = prefs.getString(KEY_LT_PREFIX, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LT_PREFIX, value.trim()).apply()

    var localTelCountryCode: String
        get() = prefs.getString(KEY_LT_COUNTRY, "90") ?: "90"
        set(value) = prefs.edit().putString(KEY_LT_COUNTRY, value.filter { it in '0'..'9' }.ifEmpty { "90" }).apply()

    var localTelAutoRegister: Boolean
        get() = prefs.getBoolean(KEY_LT_AUTO_REG, true)
        set(value) = prefs.edit().putBoolean(KEY_LT_AUTO_REG, value).apply()

    var localTelSyncToServer: Boolean
        get() = prefs.getBoolean(KEY_LT_SYNC_SERVER, false)
        set(value) = prefs.edit().putBoolean(KEY_LT_SYNC_SERVER, value).apply()

    fun loadLocalTelConfig(): net.neciparmagan.trdriver.calls.LocalTelConfig {
        val provider = net.neciparmagan.trdriver.calls.LocalTelProviderType.fromWire(localTelProviderType)
        return net.neciparmagan.trdriver.calls.LocalTelConfig(
            enabled = localTelEnabled,
            providerType = provider,
            serverUrl = localTelServerUrl,
            sipDomain = localTelSipDomain,
            sipPort = localTelSipPort,
            transport = net.neciparmagan.trdriver.calls.LocalTelTransport.fromWire(localTelTransport, provider),
            username = localTelUsername,
            extension = localTelExtension,
            displayName = localTelDisplayName,
            secret = localTelSecret,
            outboundPrefix = localTelOutboundPrefix,
            defaultCountryCode = localTelCountryCode,
            autoRegister = localTelAutoRegister,
            syncToServer = localTelSyncToServer,
            gatewayToken = prefs.getString(KEY_LT_GATEWAY_TOKEN, "") ?: "",
            gatewayTokenExpiresAt = prefs.getLong(KEY_LT_GATEWAY_TOKEN_EXP, 0L),
        )
    }

    fun saveLocalTelConfig(config: net.neciparmagan.trdriver.calls.LocalTelConfig) {
        prefs.edit()
            .putBoolean(KEY_LT_ENABLED, config.enabled)
            .putString(KEY_LT_PROVIDER, config.providerType.wireValue)
            .putString(KEY_LT_SERVER, config.serverUrl.trim())
            .putString(KEY_LT_DOMAIN, config.sipDomain.trim())
            .putInt(KEY_LT_PORT, config.sipPort.coerceIn(1, 65535))
            .putString(KEY_LT_TRANSPORT, config.transport.wireValue)
            .putString(KEY_LT_USERNAME, config.username.trim())
            .putString(KEY_LT_EXTENSION, config.extension.trim())
            .putString(KEY_LT_DISPLAY_NAME, config.displayName.trim())
            .putString(KEY_LT_SECRET, config.secret)
            .putString(KEY_LT_PREFIX, config.outboundPrefix.trim())
            .putString(KEY_LT_COUNTRY, config.defaultCountryCode.filter { it in '0'..'9' }.ifEmpty { "90" })
            .putBoolean(KEY_LT_AUTO_REG, config.autoRegister)
            .putBoolean(KEY_LT_SYNC_SERVER, config.syncToServer)
            .putString(KEY_LT_GATEWAY_TOKEN, config.gatewayToken)
            .putLong(KEY_LT_GATEWAY_TOKEN_EXP, config.gatewayTokenExpiresAt)
            .apply()
    }

    fun clearLocalTelConfig() {
        prefs.edit()
            .remove(KEY_LT_ENABLED)
            .remove(KEY_LT_PROVIDER)
            .remove(KEY_LT_SERVER)
            .remove(KEY_LT_DOMAIN)
            .remove(KEY_LT_PORT)
            .remove(KEY_LT_TRANSPORT)
            .remove(KEY_LT_USERNAME)
            .remove(KEY_LT_EXTENSION)
            .remove(KEY_LT_DISPLAY_NAME)
            .remove(KEY_LT_SECRET)
            .remove(KEY_LT_PREFIX)
            .remove(KEY_LT_COUNTRY)
            .remove(KEY_LT_AUTO_REG)
            .remove(KEY_LT_SYNC_SERVER)
            .remove(KEY_LT_GATEWAY_TOKEN)
            .remove(KEY_LT_GATEWAY_TOKEN_EXP)
            .apply()
    }

    val isLoggedIn: Boolean get() = !token.isNullOrBlank()

    fun clearAuth() {
        val editor = prefs.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_ROOT)
            .remove(KEY_PHOTOS_ROOT)
            .remove(KEY_LT_GATEWAY_TOKEN)
            .remove(KEY_LT_GATEWAY_TOKEN_EXP)
        if (localTelSyncToServer) {
            editor.remove(KEY_LT_SECRET)
        }
        editor.apply()
    }

    companion object {
        const val PREFS_NAME = "trdriver_prefs"
        private const val SECURE_PREFS_NAME = "trdriver_prefs_secure"
        const val KEY_BACKUP_ACTIVE = "backup_active"
        const val KEY_BACKUP_CURRENT = "backup_current"
        const val KEY_BACKUP_DONE = "backup_done"
        const val KEY_BACKUP_PENDING = "backup_pending"
        const val KEY_BACKUP_PERCENT = "backup_percent"
        const val KEY_BACKUP_BYTES_SENT = "backup_bytes_sent"
        const val KEY_BACKUP_BYTES_TOTAL = "backup_bytes_total"
        const val KEY_LAST_MSG = "last_backup_msg"
        const val KEY_BACKUP_SUCCESS = "backup_success_at"
        const val KEY_GALLERY_ON = "gallery_on"
        private const val KEY_BACKUP_PHOTOS = "backup_type_photo"
        private const val KEY_BACKUP_VIDEOS = "backup_type_video"
        private const val KEY_BACKUP_AUDIO = "backup_type_audio"
        private const val KEY_BACKUP_DOCS = "backup_type_docs"
        private const val KEY_BACKUP_PRESETS = "backup_preset_paths"
        private const val KEY_ALL_FILES_ASKED = "all_files_access_asked"
        private const val KEY_CONTACTS_BACKUP = "contacts_backup_on"
        private const val KEY_SMS_BACKUP = "sms_backup_on"
        private const val KEY_CALL_BACKUP = "call_backup_on"
        private const val KEY_APP_USAGE_LOG = "app_usage_log_on"
        private const val KEY_APP_USAGE_LAST_PUSH = "app_usage_last_push_at"

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024) return String.format("%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024) return String.format("%.1f MB", mb)
            return String.format("%.2f GB", mb / 1024.0)
        }

        private const val KEY_SERVER = "server"
        private const val KEY_TOKEN = "token"
        private const val KEY_EMAIL = "email"
        private const val KEY_ROOT = "root"
        private const val KEY_PHOTOS_ROOT = "photos_root"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_BACKUP_WIFI = "backup_on_wifi"
        private const val KEY_BACKUP_MOBILE = "backup_on_mobile"
        private const val KEY_DEVICE = "device_name"
        private const val KEY_BACKUP_FOLDERS = "backup_folders"
        private const val KEY_BACKUP_HEARTBEAT = "backup_heartbeat_at"
        private const val KEY_LAST_INTAKE_PLATE = "last_intake_plate"
        private const val KEY_LAST_INTAKE_FOLDER_ID = "last_intake_folder_id"
        private const val KEY_RECENT_INTAKE_PLATES = "recent_intake_plates"
        private const val KEY_FILES_GRID = "files_grid_layout"
        private const val KEY_LAST_BROWSE_FOLDER = "last_browse_folder"
        private const val KEY_UPLOAD_Q_ACTIVE = "upload_q_active"
        private const val KEY_UPLOAD_Q_CURRENT = "upload_q_current"
        private const val KEY_UPLOAD_Q_DONE = "upload_q_done"
        private const val KEY_UPLOAD_Q_PENDING = "upload_q_pending"
        private const val KEY_UPLOAD_Q_MSG = "upload_q_msg"
        private const val KEY_UPLOAD_Q_BYTES_SENT = "upload_q_bytes_sent"
        private const val KEY_UPLOAD_Q_BYTES_TOTAL = "upload_q_bytes_total"
        private const val KEY_LT_ENABLED = "lt_enabled"
        private const val KEY_LT_PROVIDER = "lt_provider"
        private const val KEY_LT_SERVER = "lt_server"
        private const val KEY_LT_DOMAIN = "lt_domain"
        private const val KEY_LT_PORT = "lt_port"
        private const val KEY_LT_TRANSPORT = "lt_transport"
        private const val KEY_LT_USERNAME = "lt_username"
        private const val KEY_LT_EXTENSION = "lt_extension"
        private const val KEY_LT_DISPLAY_NAME = "lt_display_name"
        private const val KEY_LT_SECRET = "lt_secret"
        private const val KEY_LT_PREFIX = "lt_prefix"
        private const val KEY_LT_COUNTRY = "lt_country"
        private const val KEY_LT_AUTO_REG = "lt_auto_reg"
        private const val KEY_LT_SYNC_SERVER = "lt_sync_server"
        private const val KEY_LT_GATEWAY_TOKEN = "lt_gateway_token"
        private const val KEY_LT_GATEWAY_TOKEN_EXP = "lt_gateway_token_exp"
    }
}
