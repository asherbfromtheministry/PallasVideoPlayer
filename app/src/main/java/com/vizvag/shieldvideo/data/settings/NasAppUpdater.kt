package com.vizvag.shieldvideo.data.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import com.vizvag.shieldvideo.BuildConfig
import com.vizvag.shieldvideo.data.smb.SmbRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class AvailableAppUpdate(
    val file: File,
    val versionName: String,
    val versionCode: Long,
)

internal class NasAppUpdater(context: Context) {
    private val appContext = context.applicationContext
    private val cache = File(appContext.cacheDir, "app-updates")
    private val smb = SmbRepository()

    suspend fun check(settings: AppSettings): AvailableAppUpdate? {
        val apk = File(cache, "pallas-update-${UUID.randomUUID()}.apk")
        var update: AvailableAppUpdate? = null
        try {
            update = withContext(Dispatchers.IO) {
                cache.mkdirs()
                val staleBefore = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
                cache.listFiles()?.filter { it.lastModified() < staleBefore }?.forEach { it.delete() }

                val parts = BuildConfig.DEFAULT_NAS_UPDATE_PATH.trim('/').split('/', limit = 3)
                require(parts.size == 3 && parts.none { it.isBlank() }) {
                    "Expected an update path like //server/share/update.apk."
                }
                val (server, share, path) = parts
                val host = try {
                    InetAddress.getByName(server).hostAddress
                } catch (_: UnknownHostException) {
                    settings.host.trim().takeIf { it.isNotEmpty() }
                } ?: error("Set the server address in Settings → NAS.")
                val connection = settings.copy(host = host, port = ConnectionMode.SMB3.defaultPort)
                smb.copyFileTo(connection, share, path, apk).getOrThrow()

                val packageManager = appContext.packageManager
                val flags = PackageManager.GET_SIGNING_CERTIFICATES
                val installed = packageManager.getPackageInfo(appContext.packageName, flags)
                val candidate = packageManager.getPackageArchiveInfo(apk.path, flags)
                    ?: error("The NAS file is not a valid APK.")
                check(candidate.packageName == installed.packageName) { "The NAS APK is for a different app." }
                val installedSigners = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
                val candidateSigners = candidate.signingInfo?.apkContentsSigners?.toSet().orEmpty()
                check(installedSigners.isNotEmpty() && candidateSigners == installedSigners) {
                    "The NAS APK was signed with a different key."
                }

                if (candidate.longVersionCode > installed.longVersionCode) {
                    AvailableAppUpdate(
                        file = apk,
                        versionName = candidate.versionName.orEmpty().ifBlank { candidate.longVersionCode.toString() },
                        versionCode = candidate.longVersionCode,
                    )
                } else {
                    null
                }
            }
            return update
        } finally {
            if (update == null) apk.delete()
        }
    }

    fun installIntent(update: AvailableAppUpdate): Intent {
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.app-updates", update.file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
