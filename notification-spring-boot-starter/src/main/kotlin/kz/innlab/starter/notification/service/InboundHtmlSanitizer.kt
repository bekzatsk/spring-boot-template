package kz.innlab.starter.notification.service

import org.jsoup.Jsoup
import org.jsoup.safety.Safelist

/**
 * Cleans HTML from outside senders before an admin client renders it: scripts, event handlers and
 * `javascript:` links are stripped so the client cannot be attacked through a message. Images go
 * too — a remote `<img>` is a tracking pixel that reports the admin's address and when the message
 * was read.
 */
object InboundHtmlSanitizer {

    private val safelist: Safelist = Safelist.relaxed().removeTags("img")

    fun sanitize(html: String): String = Jsoup.clean(html, safelist)
}
