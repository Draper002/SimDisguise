// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.adb

/** Reply text is never used as a network address. Preserve leading zeroes. */
internal object PairingReply {
    private val digits = Regex("[0-9]{6}")

    fun code(input: CharSequence?): String? {
        if (input == null || input.length !in 6..16) return null
        return input.toString().trim().takeIf(digits::matches)
    }
}
