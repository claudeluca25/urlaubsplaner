package de.urlaubsplaner.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sucht auf GitHub nach einer neueren Version und installiert sie.
 *
 * Der Build-Workflow veröffentlicht jede APK im Release "aktuell" und schreibt
 * "versionCode=<Nummer>" in die Release-Beschreibung. Ist diese Nummer größer als die installierte,
 * gibt es ein Update.
 */
object Updater {
    private const val RELEASE_API = "https://api.github.com/repos/claudeluca25/urlaubsplaner/releases/tags/aktuell"

    data class Update(val versionCode: Long, val apkUrl: String, val notizen: String)

    fun installierteVersion(context: Context): Long =
        PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))

    fun installierterName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    private fun oeffne(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Urlaubsplaner-App")
            instanceFollowRedirects = true
        }

    /** Liefert ein Update oder null, wenn die installierte Version aktuell ist. Wirft bei Netzwerkfehlern. */
    suspend fun suche(context: Context): Update? = withContext(Dispatchers.IO) {
        val con = oeffne(RELEASE_API)
        try {
            if (con.responseCode != 200) error("GitHub antwortet mit ${con.responseCode}")
            val json = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
            val body = json.optString("body")
            val remote = Regex("versionCode=(\\d+)").find(body)?.groupValues?.get(1)?.toLong() ?: return@withContext null
            val assets = json.optJSONArray("assets") ?: return@withContext null
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") } ?: return@withContext null
            if (remote <= installierteVersion(context)) null
            else Update(remote, apk.getString("browser_download_url"), body.lines().firstOrNull().orEmpty())
        } finally {
            con.disconnect()
        }
    }

    /** Darf die App Installationen anstoßen? Sonst muss der Nutzer es einmal in den Einstellungen erlauben. */
    fun darfInstallieren(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun oeffneInstallErlaubnis(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Lädt die APK herunter und öffnet den Android-Installationsdialog. */
    suspend fun ladeUndInstalliere(context: Context, update: Update) {
        val datei = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val ziel = File(dir, "urlaubsplaner.apk")
            var url = update.apkUrl
            // GitHub leitet auf einen anderen Server um, HttpURLConnection folgt dem nicht immer (https -> https klappt).
            repeat(5) {
                val con = oeffne(url).apply { setRequestProperty("Accept", "application/octet-stream") }
                try {
                    val code = con.responseCode
                    if (code in 300..399) {
                        url = con.getHeaderField("Location") ?: error("Weiterleitung ohne Ziel")
                        return@repeat
                    }
                    if (code != 200) error("Download fehlgeschlagen ($code)")
                    con.inputStream.use { input -> ziel.outputStream().use { input.copyTo(it) } }
                    return@withContext ziel
                } finally {
                    con.disconnect()
                }
            }
            error("Zu viele Weiterleitungen")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", datei)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
