package com.didyme.verbatim.engine

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Le seul accès au réseau de Verbatim (variante autonome) : Hugging Face et son réseau de
 * distribution, en HTTPS. Les redirections sont suivies à la main pour vérifier chaque hôte.
 */
object Net {
    fun get(start: String, offset: Long = 0): HttpURLConnection {
        var url = URL(start)
        repeat(8) {
            check(url)
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.setRequestProperty("User-Agent", "Verbatim")
            if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
            when (c.responseCode) {
                301, 302, 303, 307, 308 -> {
                    val loc = c.getHeaderField("Location") ?: throw IOException("Redirection sans destination")
                    c.disconnect()
                    url = URL(url, loc)
                }
                else -> return c
            }
        }
        throw IOException("Trop de redirections")
    }

    fun isAllowedHost(host: String) =
        host == "huggingface.co" || host.endsWith(".huggingface.co") || host.endsWith(".hf.co")

    private fun check(url: URL) {
        if (url.protocol != "https" || !isAllowedHost(url.host)) throw IOException("Hôte refusé : ${url.host}")
    }
}
