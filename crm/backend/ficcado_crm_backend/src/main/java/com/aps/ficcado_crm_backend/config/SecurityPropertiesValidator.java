package com.aps.ficcado_crm_backend.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * Validates security-critical configuration properties on application startup (BE-001 & VW-034).
 *
 * Ensures:
 * 1. JWT secret meets minimum length requirements for HS256 (32+ bytes / 256 bits).
 * 2. Insecure default secrets/passwords are strictly forbidden in production environments.
 * 3. Non-dev Spring profiles refuse to start if any required security secret is missing or insecure.
 */
@Slf4j
@Component
public class SecurityPropertiesValidator {

    private static final String INSECURE_DEFAULT_JWT = "ficcado-jwt-secret-key-32-bytes-minimum-length-for-hs256!";
    private static final String INSECURE_DEFAULT_DB_PASS = "postgres";
    private static final String INSECURE_DEFAULT_REDIS_PASS = "fic_redisSession_aj";
    private static final String INSECURE_DEFAULT_GATEWAY_SECRET = "ficcado-gateway-internal-secret-2026";
    private static final String INSECURE_DEFAULT_INTERNAL_SECRET = "ficcado-internal-service-secret-key-change-in-prod";

    private final Environment environment;

    @Value("${app.jwt.secret:}")
    private String jwtSecret;

    @Value("${spring.datasource.password:}")
    private String dbPassword;

    @Value("${app.session.redis.password:}")
    private String redisPassword;

    @Value("${app.gateway.shared-secret:}")
    private String gatewaySecret;

    @Value("${app.internal-api-key:}")
    private String internalSecret;

    public SecurityPropertiesValidator(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    public void validate() {
        boolean isDevOrTest = isDevOrTestEnvironment();

        // 1. JWT Secret Validation (always requires min 32 bytes if present)
        if (jwtSecret != null && !jwtSecret.isBlank() && jwtSecret.getBytes().length < 32) {
            throw new IllegalStateException(
                    "FATAL: app.jwt.secret must be at least 32 bytes (256 bits) long for secure HS256 signing. Current length: "
                            + jwtSecret.getBytes().length + " bytes.");
        }

        if (!isDevOrTest) {
            // Non-dev environments (prod, staging, etc.) strictly refuse to start without configured secrets (VW-034)
            if (jwtSecret == null || jwtSecret.isBlank() || INSECURE_DEFAULT_JWT.equals(jwtSecret.trim())) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure JWT_SECRET environment variable.");
            }
            if (dbPassword == null || dbPassword.isBlank() || INSECURE_DEFAULT_DB_PASS.equals(dbPassword.trim())) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure DB_PASSWORD environment variable.");
            }
            if (redisPassword == null || redisPassword.isBlank() || INSECURE_DEFAULT_REDIS_PASS.equals(redisPassword.trim())) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure REDIS_SESSION_PASSWORD environment variable.");
            }
            if (gatewaySecret == null || gatewaySecret.isBlank() || INSECURE_DEFAULT_GATEWAY_SECRET.equals(gatewaySecret.trim())) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure GATEWAY_SHARED_SECRET environment variable.");
            }
            if (internalSecret == null || internalSecret.isBlank() || INSECURE_DEFAULT_INTERNAL_SECRET.equals(internalSecret.trim())) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure INTERNAL_API_KEY environment variable.");
            }
            log.info("Non-dev production security configuration validated successfully.");
        } else {
            if (INSECURE_DEFAULT_JWT.equals(jwtSecret != null ? jwtSecret.trim() : "")) {
                log.warn("SECURITY WARNING: Running with default development JWT secret. Override JWT_SECRET for production.");
            }
            if (INSECURE_DEFAULT_DB_PASS.equals(dbPassword != null ? dbPassword.trim() : "")) {
                log.warn("SECURITY WARNING: Running with default local database password. Override DB_PASSWORD for production.");
            }
        }
    }

    private boolean isDevOrTestEnvironment() {
        List<String> activeProfiles = Arrays.asList(environment.getActiveProfiles());
        return activeProfiles.contains("dev") || activeProfiles.contains("test") || activeProfiles.isEmpty();
    }
}
