/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.server

import java.util.Locale

data class FtpCommand(
    val name: String,
    val argument: String,
)

object FtpCommandParser {

    fun parse(rawLine: String): FtpCommand? {
        val line = rawLine.trimEnd('\r', '\n')
        if (line.isBlank()) {
            return null
        }

        val firstSpace = line.indexOf(' ')
        return if (firstSpace < 0) {
            FtpCommand(
                name = line.uppercase(Locale.US),
                argument = "",
            )
        } else {
            val name = line.substring(0, firstSpace).uppercase(Locale.US)
            if (name.isEmpty()) {
                return null
            }
            // RFC 959 separates command and argument with a single SP; preserve trailing/internal spaces in filenames.
            val arg = line.substring(firstSpace + 1)
            FtpCommand(
                name = name,
                argument = arg,
            )
        }
    }
}
