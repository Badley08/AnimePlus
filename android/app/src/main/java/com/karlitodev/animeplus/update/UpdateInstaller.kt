package com.karlitodev.animeplus.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object UpdateInstaller {

    const val ACTION_RESULT = "com.karlitodev.animeplus.INSTALL_RESULT"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** Ouvre le réglage "Installer des applis inconnues" pour AnimePlus. */
    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /**
     * Télécharge l'APK dans le cache. Bloquant : appeler depuis Dispatchers.IO.
     * onProgress reçoit un pourcentage de 0 à 100 (ignoré si la taille est inconnue).
     */
    fun download(context: Context, url: String, onProgress: (Int) -> Unit = {}): File {
        val uri = Uri.parse(url)
        val releasePath = uri.path.orEmpty()
        if (
            uri.scheme != "https" ||
            uri.host?.equals("github.com", ignoreCase = true) != true ||
            !releasePath.startsWith("/Badley08/animeplus/releases/download/", ignoreCase = true) ||
            !releasePath.endsWith(".apk", ignoreCase = true)
        ) {
            throw IOException("La release ne contient pas de lien de téléchargement APK valide.")
        }

        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "update.apk")

        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Réponse vide")
            val total = body.contentLength()

            body.byteStream().use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var done = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) {
                            val percent = (done * 100 / total).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
        }
        return target
    }

    /** Lance l'installation via PackageInstaller. */
    fun install(context: Context, apk: File) {
        verifyUpdateApk(context, apk)
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Sans effet sur Android 11 ; évite la confirmation sur Android 12+ quand c'est permis
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }

        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("update.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }

            val intent = Intent(context, InstallResultReceiver::class.java)
                .setAction(ACTION_RESULT)
            // FLAG_MUTABLE obligatoire : le système ajoute des extras à l'intent
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)

            session.commit(pending.intentSender)
        }
    }

    private fun verifyUpdateApk(context: Context, apk: File) {
        if (!apk.isFile || apk.length() < 4) throw IOException("Le fichier APK téléchargé est vide ou incomplet.")

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val packageManager = context.packageManager
        val candidate = packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw IOException("Le fichier téléchargé n’est pas un APK valide.")
        if (candidate.packageName != context.packageName) {
            throw IOException("Cet APK n’est pas une mise à jour d’AnimePlus.")
        }

        val installed = packageManager.getPackageInfo(context.packageName, flags)
        val candidateVersion = versionCode(candidate)
        val installedVersion = versionCode(installed)
        if (candidateVersion <= installedVersion) {
            throw IOException("La version de l’APK ($candidateVersion) doit être supérieure à la version installée ($installedVersion).")
        }

        val candidateSignatures = signatures(candidate).map { it.toCharsString() }.toSet()
        val installedSignatures = signatures(installed).map { it.toCharsString() }.toSet()
        if (candidateSignatures.isEmpty() || candidateSignatures != installedSignatures) {
            throw IOException("La signature de l’APK ne correspond pas à celle de l’application installée.")
        }
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signatures(info: PackageInfo): List<android.content.pm.Signature> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners.orEmpty().toList()
        } else {
            info.signatures.orEmpty().toList()
        }
}