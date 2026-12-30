package com.quietpanel.app.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import com.quietpanel.app.UpdateResultReceiver
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executors

class PanelUpdater(
    private val context: Context,
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val onStateChanged: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val installExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var busy = false

    fun canRequestPackageInstalls(): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun isQuietWindow(idleMs: Long): Boolean {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return hour in 1..4 || idleMs >= 15 * 60_000L
    }

    fun maybeAutoUpdate(
        summary: PanelSummary,
        idleMs: Long,
        onProgress: ((String) -> Unit)? = null
    ) {
        if (busy) return
        val policy = prefs.autoUpdatePolicy
        if (policy == "off") return

        val channel = summary.updateChannel.ifBlank { prefs.updateChannel }.lowercase()
        prefs.updateChannel = channel
        if (!repository.isUpdateAvailable(summary.latestVersion, summary.latestCode)) return

        val now = System.currentTimeMillis()
        if (channel == "dev") {
            val targetCode = summary.latestCode
            if (targetCode > 0 && targetCode == prefs.lastDevAttemptCode) return
            if (targetCode <= 0 && now - prefs.lastUpdateAttemptMs < 6 * 3600_000L) return
            if (targetCode > 0) prefs.lastDevAttemptCode = targetCode
            prefs.lastUpdateAttemptMs = now
        } else {
            if (!isQuietWindow(idleMs)) return
            if (now - prefs.lastUpdateAttemptMs < 6 * 3600_000L) return
            prefs.lastUpdateAttemptMs = now
        }

        startUpdate(
            silentAllowed = (policy == "auto"),
            expectedVersion = summary.latestVersion,
            expectedCode = summary.latestCode,
            expectedNotes = summary.latestNotes,
            onProgress = onProgress
        )
    }

    fun startManualUpdate(
        expectedVersion: String,
        expectedCode: Int,
        expectedNotes: String = "",
        onProgress: ((String) -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        if (busy) {
            onProgress?.invoke("Update already downloading…")
            return
        }
        if (!canRequestPackageInstalls()) {
            onError?.invoke("Allow installing updates from Quiet Panel, then tap Install again")
            openInstallPermissionSettings()
            return
        }
        startUpdate(
            silentAllowed = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S),
            expectedVersion = expectedVersion,
            expectedCode = expectedCode,
            expectedNotes = expectedNotes,
            onProgress = onProgress,
            onError = onError
        )
    }

    private fun startUpdate(
        silentAllowed: Boolean,
        expectedVersion: String,
        expectedCode: Int,
        expectedNotes: String = "",
        onProgress: ((String) -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        busy = true
        onProgress?.invoke("Downloading Quiet Panel update…")
        repository.downloadApkWithMetaAsync { res ->
            if (res.file == null) {
                busy = false
                main.post {
                    val err = res.error ?: "download error"
                    onError?.invoke("Update failed: $err")
                    onStateChanged()
                }
                return@downloadApkWithMetaAsync
            }
            val ver = res.version.ifBlank { expectedVersion }
            val code = if (res.code > 0) res.code else expectedCode
            prefs.pendingUpdateVersion = ver
            prefs.pendingUpdateCode = code
            prefs.pendingUpdateNotes = expectedNotes

            if (!silentAllowed || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !canRequestPackageInstalls()) {
                busy = false
                prefs.pendingUpdateNeedsTap = true
                main.post { onStateChanged() }
                return@downloadApkWithMetaAsync
            }

            commitPackageInstallerSession(res.file) { started, err ->
                busy = false
                if (!started) {
                    CrashReporter.report("ota_install_failed", err ?: "session_commit_failed", repository)
                    prefs.pendingUpdateNeedsTap = true
                }
                main.post {
                    if (!started && err != null) onError?.invoke("Update ready — tap Install ($err)")
                    onStateChanged()
                }
            }
        }
    }

    fun installCachedOrDownload(
        expectedVersion: String,
        expectedCode: Int,
        expectedNotes: String = "",
        onProgress: ((String) -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        if (!canRequestPackageInstalls()) {
            onError?.invoke("Allow installing updates from Quiet Panel, then tap Install again")
            openInstallPermissionSettings()
            return
        }
        val cached = repository.cachedApkFile()
        if (cached != null) {
            launchFileProviderInstall(cached, onError)
        } else {
            startManualUpdate(expectedVersion, expectedCode, expectedNotes, onProgress, onError)
        }
    }

    fun launchFileProviderInstall(file: File, onError: ((String) -> Unit)? = null) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            onError?.invoke("Install failed: ${e.message ?: "unable to launch installer"}")
        }
    }

    private fun commitPackageInstallerSession(file: File, done: (Boolean, String?) -> Unit) {
        installExecutor.execute {
            var session: PackageInstaller.Session? = null
            try {
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        setRequestUpdateOwnership(true)
                    }
                }
                val sessionId = installer.createSession(params)
                session = installer.openSession(sessionId)
                file.inputStream().use { inp ->
                    session.openWrite("base.apk", 0, file.length()).use { out ->
                        inp.copyTo(out)
                        session.fsync(out)
                    }
                }
                val callbackIntent = Intent(context, UpdateResultReceiver::class.java)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pi = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
                session.commit(pi.intentSender)
                done(true, null)
            } catch (e: Exception) {
                try {
                    session?.abandon()
                } catch (_: Exception) {
                }
                done(false, e.message ?: e.javaClass.simpleName)
            } finally {
                try {
                    session?.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun shutdown() {
        installExecutor.shutdownNow()
    }
}
