package com.aps.ficcado_crm_backend.security;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Spring Security configuration.
 *
 * CORS: all allowed origins read from CORS_ALLOWED_ORIGINS env var (comma-separated).
 * No URL, domain, or hosting platform is hardcoded here.
 * Zero code change needed when hosting is chosen — only the env var changes.
 *
 * Permitted without auth:
 *   POST /api/auth/login
 *   GET/POST /v3/api-docs/**
 *   GET /swagger-ui/**
 *   GET /actuator/health
 *
 * All other /api/** require a valid JWT in the ficcado_session cookie.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final CustomerJwtAuthenticationFilter customerJwtAuthenticationFilter;

    @Value("${app.cors.allowed-origins}")
    private String allowedOriginsRaw;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                // Disable CSRF — stateless JWT session, not cookie-session
                .csrf(AbstractHttpConfigurer::disable)

                // VW-015: NGINX gateway is single source of security headers; disable upstream duplicates
                .headers(headers -> headers
                        .frameOptions(org.springframework.security.config.annotation.web.configurers.HeadersConfigurer.FrameOptionsConfig::disable)
                        .contentTypeOptions(org.springframework.security.config.annotation.web.configurers.HeadersConfigurer.ContentTypeOptionsConfig::disable)
                        .xssProtection(org.springframework.security.config.annotation.web.configurers.HeadersConfigurer.XXssConfig::disable)
                        .httpStrictTransportSecurity(org.springframework.security.config.annotation.web.configurers.HeadersConfigurer.HstsConfig::disable)
                )

                // CORS — all origins from env var
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))

                // Stateless session — no HttpSession created
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                // Map unauthenticated requests to 401 ProblemDetail (403 reserved for authenticated but unauthorized)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setStatus(jakarta.servlet.http.HttpServletResponse.SC_UNAUTHORIZED);
                            response.setContentType("application/problem+json");
                            response.setCharacterEncoding("UTF-8");
                            String json = """
                                    {"type":"urn:ficcado:unauthorized","title":"Unauthorized","status":401,"detail":"Customer session missing or expired","code":"UNAUTHORIZED","instance":"%s"}
                                    """.formatted(request.getRequestURI()).trim();
                            response.getWriter().write(json);
                        })
                )

                // Route authorization
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                        // Public storefront (read-only GET) & review endpoints — narrow, explicit matchers only
                        .requestMatchers(HttpMethod.GET, "/api/public/products/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/public/items/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/public/categories/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/public/delivery-options").permitAll()
                        .requestMatchers("/api/public/reviews/**").permitAll()
                        // Customer unauthenticated auth routes & internal service routes
                        .requestMatchers("/api/customer/auth/**").permitAll()
                        .requestMatchers("/api/internal/**").permitAll()
                        // Customer session read-only check (permits guests to inspect session state)
                        .requestMatchers(HttpMethod.GET, "/api/customer/session").permitAll()
                        // Customer authenticated profile, orders & session touch/pause
                        .requestMatchers("/api/customer/**").hasAuthority("ROLE_CUSTOMER")
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**",
                                "/swagger-ui.html", "/actuator/health").permitAll()
                        .anyRequest().authenticated()
                )

                // VW-022: Java in-memory rate limiter removed; NGINX gateway is the single source of rate limiting
                // Admin JWT filter before Spring's UsernamePasswordAuthenticationFilter
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                // Customer JWT filter before Spring's UsernamePasswordAuthenticationFilter
                .addFilterBefore(customerJwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        // Gateway (NGINX) manages public CORS origins; Spring allows all incoming upstream origins
        config.setAllowedOriginPatterns(List.of("*"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-Requested-With", "Origin", "Cookie"));
        config.setAllowCredentials(true);   // Required for httpOnly cookie to be sent cross-origin
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }
}
