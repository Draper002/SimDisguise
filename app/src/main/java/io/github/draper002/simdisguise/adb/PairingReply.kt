// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.adb

/** Only a reply to the current session can request a single local pairing attempt. */
internal sealed interface PairingReply {
    data object Invalid : PairingReply
    data object MissingPort : PairingReply
    // Deliberately no generated toString containing the user's digits.
    class Ready(val port: Int, val code: String) : PairingReply

    companion object {
        private val digits = Regex("[0-9]{6}")
        private val both = Regex("""([1-9][0-9]{3,4})(?:[ \t　]+|[ \t　]*[:：,，][ \t　]*)([0-9]{6})""")

        fun parse(input: CharSequence?, discoveredPort: Int?): PairingReply {
            if (input == null || input.length !in 6..32) return Invalid
            val text = input.toString().trim()
            if (digits.matches(text)) {
                val port = discoveredPort?.takeIf { it in 1024..65535 } ?: return MissingPort
                return Ready(port, text)
            }
            val parts = both.matchEntire(text) ?: return Invalid
            val port = parts.groupValues[1].toInt()
            if (port !in 1024..65535) return Invalid
            return Ready(port, parts.groupValues[2])
        }
    }
}
