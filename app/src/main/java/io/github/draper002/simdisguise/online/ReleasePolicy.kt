// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.online

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale

/** A response can describe an update but cannot select a browser destination. */
internal object ReleasePolicy {
    const val PROJECT = "https://github.com/Draper002/SimDisguise"
    const val LATEST = "$PROJECT/releases/latest"
    const val APK = "$LATEST/download/SimDisguise.apk"
    private val stable = Regex("""v?(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})""")

    private fun segments(version: String): List<Int>? =
        stable.matchEntire(version)?.groupValues?.drop(1)?.map(String::toInt)

    /** Strictly compare the three integer components used by this project's releases. */
    fun compare(tag: String, installed: String): Int? {
        val remote = segments(tag) ?: return null
        val current = segments(installed) ?: return null
        for (i in remote.indices) {
            if (remote[i] != current[i]) return remote[i].compareTo(current[i])
        }
        return 0
    }

    fun isReleaseApk(tag: String, name: String, state: String, url: String): Boolean =
        stable.matches(tag) && state == "uploaded" && name == "SimDisguise.apk" &&
            url == "$PROJECT/releases/download/$tag/$name"
}

private val countries = Locale.getISOCountries().toSet()

internal fun countryCode(raw: String): String? =
    raw.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' || c in 'a'..'z' } }
        ?.uppercase(Locale.ROOT)?.takeIf { it in countries }

/** Also bound chunked or compressed response bodies. */
internal fun InputStream.boundedBody(limit: Int): String {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (result.size() + count > limit || count == 0) throw IOException("Unexpected response length")
        result.write(buffer, 0, count)
    }
    return result.toString(Charsets.UTF_8.name())
}
