// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.online

import io.github.draper002.simdisguise.BuildConfig
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Only used in response to a user's tap. No app state is sent in the request. */
private enum class Endpoint(val address: String, val maxBytes: Int) {
    COUNTRY("https://ipwho.is/?fields=success,country_code", 4 * 1024),
    RELEASE("https://api.github.com/repos/Draper002/SimDisguise/releases/latest", 256 * 1024)
}

internal enum class Notice { UNAVAILABLE, RETRY_LATER, CHECK_MANUALLY, CURRENT, NEWER, AHEAD }

internal data class Check(val value: String? = null, val notice: Notice? = null)

private suspend fun request(endpoint: Endpoint, parse: (JSONObject) -> Check): Check = withContext(Dispatchers.IO) {
    try {
        val connection = URL(endpoint.address).openConnection() as HttpsURLConnection
        try {
            connection.apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("User-Agent", "SimDisguise")
                setRequestProperty("Accept", if (endpoint == Endpoint.RELEASE)
                    "application/vnd.github+json" else "application/json")
            }
            when (connection.responseCode) {
                200 -> {
                    if (connection.contentLengthLong > endpoint.maxBytes) throw IOException()
                    parse(JSONObject(connection.inputStream.use { it.boundedBody(endpoint.maxBytes) }))
                }
                403, 429 -> Check(notice = Notice.RETRY_LATER)
                401, 404 -> Check(notice = if (endpoint == Endpoint.RELEASE)
                    Notice.CHECK_MANUALLY else Notice.UNAVAILABLE)
                else -> Check(notice = Notice.UNAVAILABLE)
            }
        } finally {
            connection.disconnect()
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        Check(notice = Notice.UNAVAILABLE)
    }
}

internal suspend fun lookupCountry(): Check = request(Endpoint.COUNTRY) { response ->
    val code = countryCode(response.optString("country_code"))
    if (response.optBoolean("success") && code != null) Check(value = code)
    else Check(notice = Notice.UNAVAILABLE)
}

internal suspend fun lookupRelease(): Check = request(Endpoint.RELEASE) { release ->
    val manual = Check(notice = Notice.CHECK_MANUALLY)
    val tag = release.optString("tag_name")
    val comparison = ReleasePolicy.compare(tag, BuildConfig.VERSION_NAME) ?: return@request manual
    if (release.optBoolean("draft", true) || release.optBoolean("prerelease", true)) return@request manual
    val assets = release.optJSONArray("assets") ?: return@request manual
    val apk = (0 until assets.length()).any { i ->
        val item = assets.optJSONObject(i) ?: return@any false
        ReleasePolicy.isReleaseApk(tag, item.optString("name"), item.optString("state"),
            item.optString("browser_download_url"))
    }
    if (!apk) return@request manual
    Check(tag.removePrefix("v"), when {
        comparison > 0 -> Notice.NEWER
        comparison == 0 -> Notice.CURRENT
        else -> Notice.AHEAD
    })
}
