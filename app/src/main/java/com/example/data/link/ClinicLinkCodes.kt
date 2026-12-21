package com.example.data.link

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Código curto da clínica (`XXXX-XXXX`) e deep link `next2u://link?c=<CODE>`.
 * Sem registro do código, do MAC ou de qualquer identificador clínico.
 */
object ClinicLinkCodes {
    private val COMPACT = Regex("^[A-Z0-9]{8}$")

    fun compact(raw: String?): String =
        raw.orEmpty()
            .uppercase()
            .replace("\\s+".toRegex(), "")
            .replace("-", "")

    fun normalize(raw: String?): String {
        val compact = compact(raw)
        return if (COMPACT.matches(compact)) {
            compact.substring(0, 4) + "-" + compact.substring(4)
        } else {
            raw.orEmpty().uppercase().replace("\\s+".toRegex(), "")
        }
    }

    fun isComplete(raw: String?): Boolean = COMPACT.matches(compact(raw))

    fun display(raw: String?): String {
        val compact = compact(raw)
        return when {
            compact.length <= 4 -> compact
            else -> compact.take(4) + "-" + compact.drop(4).take(4)
        }
    }

    fun parseDeepLink(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val schemeSep = text.indexOf("://")
        if (schemeSep <= 0) return null
        val scheme = text.substring(0, schemeSep)
        if (!scheme.equals("next2u", ignoreCase = true)) return null
        val rest = text.substring(schemeSep + 3)
        val pathAndQuery = rest.substringBefore('#')
        val authority = pathAndQuery.substringBefore('/').substringBefore('?')
        val host = authority.substringAfter('@').substringBefore(':')
        if (!host.equals("link", ignoreCase = true)) return null
        val query = pathAndQuery.substringAfter('?', missingDelimiterValue = "")
        if (query.isEmpty()) return null
        for (part in query.split("&")) {
            if (part.isEmpty()) continue
            val idx = part.indexOf('=')
            val key = decode(if (idx >= 0) part.substring(0, idx) else part)
            if (key != "c") continue
            val value = decode(if (idx >= 0) part.substring(idx + 1) else "")
            val normalized = normalize(value)
            return normalized.ifBlank { null }
        }
        return null
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    } catch (_: Exception) {
        value
    }
}
