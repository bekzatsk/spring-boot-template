package kz.innlab.starter.notification.security

import kz.innlab.starter.config.AuthorizationRulesCustomizer
import org.springframework.security.config.annotation.web.AuthorizeHttpRequestsDsl

/**
 * Admin-only URL rules of the notification module. Applied by the core's filter chain ahead of
 * every `permitAll`, so a broad `app.auth.security.public-paths` entry cannot open them. The
 * controllers keep their own `@PreAuthorize("hasRole('ADMIN')")`.
 */
class NotificationAuthorizationRules : AuthorizationRulesCustomizer {

    override fun customize(rules: AuthorizeHttpRequestsDsl) {
        // Topic broadcast reaches every subscriber; the shared IMAP inbox is org-wide mail.
        // Neither is safe to expose to arbitrary authenticated users.
        rules.authorize("/api/v1/notifications/send/topic", rules.hasRole("ADMIN"))
        rules.authorize("/api/v1/mail/inbox/**", rules.hasRole("ADMIN"))
        // Sending goes out from the application's own domain to any address; open to every
        // user it is a phishing relay that a per-user quota cannot stop across accounts.
        rules.authorize("/api/v1/mail/send", rules.hasRole("ADMIN"))
        rules.authorize("/api/v1/mail/send/**", rules.hasRole("ADMIN"))
    }
}
