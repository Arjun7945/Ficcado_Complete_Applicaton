package com.aps.ficcado_payment_gateway_data.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * Validates security-critical configuration properties on application startup (VW-034).
 * Non-dev Spring profiles refuse to start if any required security secret is missing or insecure.
 */
@Slf4j
@Component
public class SecurityPropertiesValidator {

    private static final String INSECURE_DEFAULT_DB_PASS = "postgres";
    private static final String INSECURE_DEFAULT_GATEWAY_SECRET = "ficcado-gateway-internal-secret-2026";
    private static final String INSECURE_DEFAULT_INTERNAL_SECRET = "ficcado-internal-service-secret-key-change-in-prod";

    private final Environment environment;

    @Value("${spring.datasource.password:}")
    private String dbPassword;

    @Value("${app.gateway.shared-secret:}")
    private String gatewaySecret;

    @Value("${app.ficcado-data.internal-secret:}")
    private String internalSecret;

    @Value("${app.razorpay.key-secret:}")
    private String razorpayKeySecret;

    @Value("${app.razorpay.webhook-secret:}")
    private String razorpayWebhookSecret;

    public SecurityPropertiesValidator(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    public void validate() {
        boolean isDevOrTest = isDevOrTestEnvironment();

        if (!isDevOrTest) {
            // Non-dev environments (prod, staging, etc.) strictly refuse to start without configured secrets (VW-034)
            if (dbPassword == null || dbPassword.isBlank() || INSECURE_DEFAULT_DB_PASS.equals(dbPassword.trim())) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure DB_PASSWORD environment variable.");
            }
            if (gatewaySecret == null || gatewaySecret.isBlank() || INSECURE_DEFAULT_GATEWAY_SECRET.equals(gatewaySecret.trim())) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure GATEWAY_SHARED_SECRET environment variable.");
            }
            if (internalSecret == null || internalSecret.isBlank() || INSECURE_DEFAULT_INTERNAL_SECRET.equals(internalSecret.trim())) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure INTERNAL_API_KEY environment variable.");
            }
            if (razorpayKeySecret == null || razorpayKeySecret.isBlank()) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure RAZORPAY_KEY_SECRET environment variable.");
            }
            if (razorpayWebhookSecret == null || razorpayWebhookSecret.isBlank()) {
                throw new IllegalStateException(
                        "FATAL: Non-dev profile cannot start without a secure RAZORPAY_WEBHOOK_SECRET environment variable.");
            }
            log.info("Payment service non-dev security configuration validated successfully.");
        } else {
            if (INSECURE_DEFAULT_DB_PASS.equals(dbPassword != null ? dbPassword.trim() : "")) {
                log.warn("SECURITY WARNING: Payment service running with default database password.");
            }
        }
    }

    private boolean isDevOrTestEnvironment() {
        List<String> activeProfiles = Arrays.asList(environment.getActiveProfiles());
        return activeProfiles.contains("dev") || activeProfiles.contains("test") || activeProfiles.isEmpty();
    }
}

