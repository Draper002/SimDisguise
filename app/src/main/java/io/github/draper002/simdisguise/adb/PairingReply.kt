// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.adb

/** Reply text is never used as a network address. Preserve leading zeroes. */
internal object PairingReply {
    private val digits = Regex("[0-9]{6}")

    // Discovery can finish after submission. Only the input and an ongoing operation gate the button.
    fun canSubmit(input: String, busy: Boolean) = !busy && digits.matches(input)

    fun code(input: CharSequence?): String? {
        if (input == null || input.length !in 6..16) return null
        return input.toString().trim().takeIf(digits::matches)
    }
}
