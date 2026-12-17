package kz.innlab.starter.config

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.beans.factory.annotation.Qualifier
import kz.innlab.starter.authentication.cookie.AccessTokenCookieFilter
import kz.innlab.starter.authentication.filter.ApiAccessDeniedHandler
import kz.innlab.starter.authentication.filter.ApiAuthenticationEntryPoint
import kz.innlab.starter.authentication.filter.RequiredActionFilter
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.csrf.CsrfFilter
import kz.innlab.starter.authentication.controller.TelegramGatewayCallbackController
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

/**
 * The starter's filter chain. URL rules are applied in a fixed order, first match wins: CORS
 * preflight, the core's admin rules, then every [AuthorizationRulesCustomizer] bean (in `@Order`),
 * and only after them any `permitAll` including `app.auth.security.public-paths`. See
 * [AuthorizationRulesCustomizer] for the full order.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(CorsProperties::class, AuthSecurityProperties::class, AuthCookieProperties::class)
class SecurityConfig(
    private val corsProperties: CorsProperties,
    private val authSecurityProperties: AuthSecurityProperties,
    private val authCookieProperties: AuthCookieProperties,
    private val jwtDecoder: JwtDecoder,
    private val authenticationEntryPoint: ApiAuthenticationEntryPoint,
    private val accessDeniedHandler: ApiAccessDeniedHandler,
    private val requiredActionFilter: RequiredActionFilter,
    private val authorizationRulesCustomizers: ObjectProvider<AuthorizationRulesCustomizer>
) {

    @Bean
    @Order(100)
    @ConditionalOnProperty(name = ["app.auth.security.enabled"], havingValue = "true", matchIfMissing = true)
    fun authSecurityFilterChain(
        http: HttpSecurity,
        @Qualifier("corsConfigurationSource") corsConfigurationSource: CorsConfigurationSource,
        jwtAuthenticationConverter: JwtAuthenticationConverter
    ): SecurityFilterChain {
        http {
            csrf {
                if (authCookieProperties.enabled) {
                    val repository = CookieCsrfTokenRepository.withHttpOnlyFalse()
                    repository.setCookieCustomizer { cookie ->
                        cookie.secure(authCookieProperties.secure)
                            .sameSite(authCookieProperties.sameSite)
                            .path(authCookieProperties.path)
                        if (authCookieProperties.domain.isNotBlank()) {
                            cookie.domain(authCookieProperties.domain)
                        }
                    }
                    csrfTokenRepository = repository
                    // Stateless: every cookie-authenticated request looks like a new login, and the
                    // default CsrfAuthenticationStrategy would clear XSRF-TOKEN in each response.
                    sessionAuthenticationStrategy = NullAuthenticatedSessionStrategy()
                    requireCsrfProtectionMatcher = RequestMatcher { request ->
                        // Called by the Telegram Gateway, never by a browser; the report signature
                        // authenticates it.
                        request.requestURI.removePrefix(request.contextPath) !=
                            TelegramGatewayCallbackController.CALLBACK_PATH &&
                        request.method !in setOf("GET", "HEAD", "OPTIONS", "TRACE") &&
                            request.cookies?.any {
                                it.name == authCookieProperties.accessCookieName ||
                                    it.name == authCookieProperties.refreshCookieName
                            } == true
                    }
                } else {
                    disable()
                }
            }
            httpBasic { disable() }
            formLogin { disable() }
            logout { disable() }
            sessionManagement {
                sessionCreationPolicy = SessionCreationPolicy.STATELESS
            }
            cors {
                configurationSource = corsConfigurationSource
            }
            authorizeHttpRequests {
                authorize(HttpMethod.OPTIONS, "/**", permitAll)
                // Admin rules come before every permitAll, so a broad consumer public path
                // (e.g. "/api/**") cannot open them. First match wins.
                authorize("/api/v1/admin/**", hasRole("ADMIN"))
                // Module and consumer rules (AuthorizationRulesCustomizer), also ahead of every
                // permitAll. The notification module's admin-only mail and broadcast endpoints come
                // from here.
                authorizationRulesCustomizers.orderedStream().forEach { it.customize(this) }
                // Swagger UI and OpenAPI spec: the spec maps every endpoint, so it is public only on request.
                if (authSecurityProperties.publicApiDocs) {
                    authorize("/swagger-ui/**", permitAll)
                    authorize("/swagger-ui.html", permitAll)
                    authorize("/v3/api-docs/**", permitAll)
                    authorize("/v3/api-docs.yaml", permitAll)
                }
                authorize("/api/v1/auth/**", permitAll)
                authorize("/telegram/webhook", permitAll)
                authorize(TelegramGatewayCallbackController.CALLBACK_PATH, permitAll)
                // Consumer-defined public paths
                authSecurityProperties.publicPaths.forEach { path ->
                    authorize(path, permitAll)
                }
                authorize("/api/**", authenticated)
                // Health stays open for container healthchecks. Every other actuator endpoint is
                // admin-only: a self-registered user must not reach heapdump (signing key in
                // memory), env or loggers if a consumer exposes them. A consumer can still open a
                // specific one (e.g. a metrics scrape) through public-paths, which match earlier.
                authorize("/actuator/health", permitAll)
                authorize("/actuator/health/**", permitAll)
                authorize("/actuator/**", hasRole("ADMIN"))
                // Fail secure: anything a consumer adds outside /api/** is protected by default
                // and must be opted into via app.auth.security.public-paths.
                authorize(anyRequest, authenticated)
            }
            oauth2ResourceServer {
                jwt {
                    jwtDecoder = this@SecurityConfig.jwtDecoder
                    this.jwtAuthenticationConverter = jwtAuthenticationConverter
                }
                authenticationEntryPoint = this@SecurityConfig.authenticationEntryPoint
                accessDeniedHandler = this@SecurityConfig.accessDeniedHandler
            }
            exceptionHandling {
                authenticationEntryPoint = this@SecurityConfig.authenticationEntryPoint
                accessDeniedHandler = this@SecurityConfig.accessDeniedHandler
            }
            // Cookie mode: the access cookie becomes a bearer header only after CsrfFilter has run.
            // Handing it to the resource server as a token resolver instead made the resource
            // server exempt every cookie-authenticated request from CSRF. See AccessTokenCookieFilter.
            if (authCookieProperties.enabled) {
                addFilterAfter<CsrfFilter>(AccessTokenCookieFilter(authCookieProperties.accessCookieName))
            }
            addFilterAfter<BearerTokenAuthenticationFilter>(requiredActionFilter)
        }
        return http.build()
    }

    /**
     * Replaceable by name, not by type: Spring MVC's HandlerMappingIntrospector is itself a
     * CorsConfigurationSource, so a type condition would always find a bean and skip this one.
     */
    @Bean
    @ConditionalOnMissingBean(name = ["corsConfigurationSource"])
    fun corsConfigurationSource(): CorsConfigurationSource {
        val configuration = CorsConfiguration()
        configuration.allowedOrigins = corsProperties.allowedOrigins
        configuration.allowedMethods = listOf("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS")
        configuration.allowedHeaders = listOf("*")
        configuration.allowCredentials = true
        configuration.maxAge = 3600L
        val source = UrlBasedCorsConfigurationSource()
        source.registerCorsConfiguration("/**", configuration)
        return source
    }

    /** Maps the `roles` claim to `ROLE_*` authorities; declare a bean of this type to map others. */
    @Bean
    @ConditionalOnMissingBean
    fun jwtAuthenticationConverter(): JwtAuthenticationConverter {
        val grantedAuthoritiesConverter = JwtGrantedAuthoritiesConverter()
        grantedAuthoritiesConverter.setAuthoritiesClaimName("roles")
        grantedAuthoritiesConverter.setAuthorityPrefix("ROLE_")
        val jwtAuthenticationConverter = JwtAuthenticationConverter()
        jwtAuthenticationConverter.setJwtGrantedAuthoritiesConverter(grantedAuthoritiesConverter)
        jwtAuthenticationConverter.setPrincipalClaimName("sub")
        return jwtAuthenticationConverter
    }
}
