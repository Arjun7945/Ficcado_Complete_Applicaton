package com.aps.ficcado_crm_backend.service;

import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.enums.AdminRole;
import com.aps.ficcado_crm_backend.entity.enums.NotificationSetting;
import com.aps.ficcado_crm_backend.repository.AdminRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

/**
 * Initial Administrator Secure Bootstrap Service (VW-035).
 *
 * Enforces:
 * - Zero default admin credentials or precomputed password hashes in committed migrations or configs.
 * - On a fresh database with 0 administrators, bootstraps the first Superadmin strictly from
 *   environment variables (BOOTSTRAP_ADMIN_EMAIL and BOOTSTRAP_ADMIN_PASSWORD).
 * - Refuses weak passwords (< 12 characters, missing complexity).
 * - In non-dev profiles, refuses application startup if the database is uninitialized and
 *   required bootstrap environment variables are missing or insecure.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminBootstrapService {

    public static final String DEFAULT_SEEDED_ADMIN_EMAIL = "admin@ficcado.com";
    public static final String DEFAULT_SEEDED_ADMIN_PASSWORD_HASH = "$2a$10$ecOmlKKAMHPmImwe/hl/YuTP4k..3jN2UW4Yp1RRItvHwVcw4odG2";
    public static final String RESET_REQUIRED_PREFIX = "RESET_REQUIRED:";

    private final AdminRepository adminRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final Environment environment;

    @Value("${app.admin.bootstrap.email:}")
    private String bootstrapEmail;

    @Value("${app.admin.bootstrap.password:}")
    private String bootstrapPassword;

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void onApplicationReady() {
        boolean isDevOrTest = isDevOrTestEnvironment();

        // Admin Rule (a): In non-dev profile, if the seeded default admin still exists with its original credential,
        // refuse startup with a clear message (VW-035).
        if (!isDevOrTest) {
            checkDefaultSeededAdminNotPresentWithDefaultCredential();
        }

        long adminCount = adminRepository.count();
        if (adminCount > 0) {
            log.info("Admin accounts present in database (count={}). Bootstrap not required.", adminCount);
            return;
        }

        boolean hasEmail = bootstrapEmail != null && !bootstrapEmail.isBlank();
        boolean hasPassword = bootstrapPassword != null && !bootstrapPassword.isBlank();

        if (!hasEmail || !hasPassword) {
            if (!isDevOrTest) {
                throw new IllegalStateException(
                        "FATAL: Database contains zero admin accounts. Non-dev profile requires " +
                        "BOOTSTRAP_ADMIN_EMAIL and BOOTSTRAP_ADMIN_PASSWORD to initialize the first Superadmin (VW-035).");
            }
            log.warn("Database contains 0 admin accounts and BOOTSTRAP_ADMIN_EMAIL/PASSWORD not provided. Starting without admin (dev mode).");
            return;
        }

        // Validate password strength
        validatePasswordStrength(bootstrapPassword);

        // Admin Rule (c): Bootstrapped admin must change the password at first login.
        // Stored using existing column `password_hash` with prefix RESET_REQUIRED: (no new CRM columns per Rule S7 / R5).
        String email = bootstrapEmail.trim().toLowerCase();
        Admin admin = Admin.builder()
                .adminName("Initial Superadmin")
                .emailId(email)
                .passwordHash(RESET_REQUIRED_PREFIX + passwordEncoder.encode(bootstrapPassword))
                .role(AdminRole.SUPERADMIN)
                .notifications(NotificationSetting.ENABLED)
                .isActive(true)
                .build();

        adminRepository.save(admin);
        log.info("Successfully bootstrapped initial Superadmin from environment variables [email={}] (VW-035)", email);
    }

    private void checkDefaultSeededAdminNotPresentWithDefaultCredential() {
        adminRepository.findByEmailIdIgnoreCase(DEFAULT_SEEDED_ADMIN_EMAIL).ifPresent(admin -> {
            String hash = admin.getPasswordHash();
            if (hash != null) {
                if (hash.startsWith(RESET_REQUIRED_PREFIX)) {
                    hash = hash.substring(RESET_REQUIRED_PREFIX.length());
                }
                if (DEFAULT_SEEDED_ADMIN_PASSWORD_HASH.equals(hash) || passwordEncoder.matches("Admin@123", hash)) {
                    throw new IllegalStateException(
                            "FATAL: Database contains default seeded admin (" + DEFAULT_SEEDED_ADMIN_EMAIL +
                            ") with original default credentials. Non-dev profile requires default admin credentials to be rotated or replaced before starting the application (VW-035).");
                }
            }
        });
    }

    private void validatePasswordStrength(String password) {
        if (password.length() < 12) {
            throw new IllegalArgumentException("Bootstrap admin password must be at least 12 characters long.");
        }
        boolean hasUpper = password.chars().anyMatch(Character::isUpperCase);
        boolean hasLower = password.chars().anyMatch(Character::isLowerCase);
        boolean hasDigit = password.chars().anyMatch(Character::isDigit);
        boolean hasSpecial = password.chars().anyMatch(ch -> "!@#$%^&*()_+-=[]{}|;:,.<>?".indexOf(ch) >= 0);

        if (!hasUpper || !hasLower || !hasDigit || !hasSpecial) {
            throw new IllegalArgumentException(
                    "Bootstrap admin password must contain uppercase, lowercase, digit, and special character.");
        }
    }

    private boolean isDevOrTestEnvironment() {
        if (environment == null) {
            return true;
        }
        String[] profiles = environment.getActiveProfiles();
        if (profiles == null || profiles.length == 0) {
            return true;
        }
        List<String> activeProfiles = Arrays.asList(profiles);
        return activeProfiles.contains("dev")
                || activeProfiles.contains("default")
                || activeProfiles.contains("test")
                || activeProfiles.contains("local");
    }
}
