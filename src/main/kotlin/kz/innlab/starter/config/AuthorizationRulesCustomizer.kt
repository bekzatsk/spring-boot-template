package kz.innlab.starter.config

import org.springframework.security.config.annotation.web.AuthorizeHttpRequestsDsl

/**
 * Adds URL authorization rules to the starter's filter chain (`authSecurityFilterChain`).
 *
 * The starter's own chain applies its rules in this order, and the first matching rule wins:
 * 1. `OPTIONS` requests are permitted (CORS preflight);
 * 2. the core's admin rules (everything under `/api/v1/admin/`);
 * 3. every [AuthorizationRulesCustomizer] bean, in `@Order` / `Ordered` order;
 * 4. every `permitAll` — the API docs when public, the `/api/v1/auth/` endpoints, the Telegram
 *    endpoints and `app.auth.security.public-paths`;
 * 5. the rest of `/api/` authenticated, health public, other actuator endpoints admin-only,
 *    everything else authenticated.
 *
 * A customizer therefore runs before any public path: a rule it adds cannot be opened by a broad
 * `public-paths` entry (one covering all of `/api/`). That is the place for admin-only endpoints of a module
 * or of a consumer application. Keep handler-level checks (`@PreAuthorize`) as well — the chain
 * can be switched off with `app.auth.security.enabled=false`.
 *
 * ```kotlin
 * @Bean
 * fun reportRules() = AuthorizationRulesCustomizer { rules ->
 *     rules.authorize("/api/v1/reports/{*rest}", rules.hasRole("ADMIN"))
 * }
 * ```
 */
fun interface AuthorizationRulesCustomizer {
    fun customize(rules: AuthorizeHttpRequestsDsl)
}
