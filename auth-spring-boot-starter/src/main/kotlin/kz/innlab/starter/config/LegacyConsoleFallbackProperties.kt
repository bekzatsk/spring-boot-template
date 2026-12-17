package kz.innlab.starter.config

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * `app.security.allow-console-fallbacks`: the old blanket waiver of every console-fallback check,
 * kept for compatibility. Separate from [ConsoleFallbackProperties] because the key does not sit
 * under `app.security.console-fallbacks`.
 */
@ConfigurationProperties(prefix = "app.security")
data class LegacyConsoleFallbackProperties(
    /** Waives all channels at once; prefer the per-channel switches of [ConsoleFallbackProperties]. */
    val allowConsoleFallbacks: Boolean = false
)
