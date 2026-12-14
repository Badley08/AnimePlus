package com.karlitodev.animeplus.update

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Vérifie la dernière release GitHub.
 * Appel réseau bloquant : à exécuter hors du thread principal.
 */
object UpdateChecker {

    private const val GITHUB_API =
        "https://api.github.com/repos/Badley08/animeplus/releases/latest"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    fun check(currentVersion: String): String {
        return try {
            val request = Request.Builder()
                .url(GITHUB_API)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "AnimePlus-UpdateChecker")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return errorJson(httpErrorMessage(response.code, response.header("X-RateLimit-Remaining")))
                }
                val body = response.body?.string()
                if (body.isNullOrEmpty()) return errorJson("Réponse vide")

                val json = JSONObject(body)
                val latestVersion = cleanVersion(readString(json, "tag_name"))
                if (latestVersion.isEmpty()) return errorJson("Tag de release invalide")

                JSONObject()
                    .put("hasUpdate", isNewer(latestVersion, currentVersion))
                    .put("latestVersion", latestVersion)
                    .put("downloadUrl", pickDownloadUrl(json))
                    .put("changelog", readString(json, "body"))
                    .toString()
            }
        } catch (e: IOException) {
            errorJson("Réseau indisponible")
        } catch (e: JSONException) {
            errorJson("Réponse GitHub invalide")
        } catch (e: Exception) {
            errorJson(e.message ?: "Erreur inconnue")
        }
    }

    private fun httpErrorMessage(code: Int, rateLimitRemaining: String?): String = when {
        code == 404 -> "Aucune release publiée"
        code == 403 && rateLimitRemaining == "0" -> "Limite de requêtes GitHub atteinte, réessaie plus tard"
        else -> "HTTP $code"
    }

    private fun errorJson(message: String): String =
        JSONObject().put("error", message).toString()

    // optString() renvoie "null" quand la valeur JSON est null, d'où ce helper
    private fun readString(json: JSONObject, key: String): String =
        if (json.isNull(key)) "" else json.getString(key)

    /** Renvoie uniquement un asset APK téléchargeable, jamais la page HTML de la release. */
    private fun pickDownloadUrl(json: JSONObject): String {
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val url = readString(asset, "browser_download_url")
                if (url.isNotEmpty() && readString(asset, "name").endsWith(".apk", ignoreCase = true)) {
                    return url
                }
            }
        }
        return ""
    }

    private fun cleanVersion(version: String): String =
        version.trim().trimStart('v', 'V').substringBefore('+')

    /** Découpe "1.2.3-beta" en (parties numériques [1, 2, 3], préversion = true). */
    private fun parse(version: String): Pair<List<Int>, Boolean> {
        val clean = cleanVersion(version)
        val isPreRelease = clean.contains('-')
        val numbers = clean.substringBefore('-').split(".").map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
        return numbers to isPreRelease
    }

    private fun isNewer(latest: String, current: String): Boolean {
        val (l, latestPre) = parse(latest)
        val (c, currentPre) = parse(current)

        for (i in 0 until maxOf(l.size, c.size)) {
            val lv = l.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (lv != cv) return lv > cv
        }
        // Numéros identiques : 1.2.0 est plus récent que 1.2.0-beta
        return currentPre && !latestPre
    }
}