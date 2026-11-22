package com.aps.ficcado_crm_backend.service;

import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.enums.AdminRole;
import com.aps.ficcado_crm_backend.repository.AdminRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminBootstrapServiceTest {

    @Mock
    private AdminRepository adminRepository;

    @Mock
    private Environment environment;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Test
    @DisplayName("1. When admins already exist in database, bootstrap is skipped (idempotent)")
    void testExistingAdmins_BootstrapSkipped() {
        when(adminRepository.count()).thenReturn(1L);

        AdminBootstrapService service = new AdminBootstrapService(adminRepository, passwordEncoder, environment);
        service.onApplicationReady();

        verify(adminRepository, never()).save(any(Admin.class));
    }

    @Test
    @DisplayName("2. Fresh database bootstraps initial SUPERADMIN from environment variables (VW-035) with RESET_REQUIRED prefix")
    void testFreshDatabase_BootstrapsInitialAdmin() {
        when(adminRepository.count()).thenReturn(0L);

        AdminBootstrapService service = new AdminBootstrapService(adminRepository, passwordEncoder, environment);
        ReflectionTestUtils.setField(service, "bootstrapEmail", "owner@ficcado.com");
        ReflectionTestUtils.setField(service, "bootstrapPassword", "StrongAdminPass123!");

        service.onApplicationReady();

        ArgumentCaptor<Admin> captor = ArgumentCaptor.forClass(Admin.class);
        verify(adminRepository).save(captor.capture());

        Admin saved = captor.getValue();
        assertThat(saved.getEmailId()).isEqualTo("owner@ficcado.com");
        assertThat(saved.getRole()).isEqualTo(AdminRole.SUPERADMIN);
        assertThat(saved.getIsActive()).isTrue();
        assertThat(saved.getPasswordHash()).startsWith(AdminBootstrapService.RESET_REQUIRED_PREFIX);

        String realHash = saved.getPasswordHash().substring(AdminBootstrapService.RESET_REQUIRED_PREFIX.length());
        assertThat(passwordEncoder.matches("StrongAdminPass123!", realHash)).isTrue();
    }

    @Test
    @DisplayName("3. Refuses weak password (< 12 characters) with clear exception")
    void testWeakPassword_ThrowsException() {
        when(adminRepository.count()).thenReturn(0L);

        AdminBootstrapService service = new AdminBootstrapService(adminRepository, passwordEncoder, environment);
        ReflectionTestUtils.setField(service, "bootstrapEmail", "owner@ficcado.com");
        ReflectionTestUtils.setField(service, "bootstrapPassword", "Short1!"); // < 12 chars

        assertThatThrownBy(service::onApplicationReady)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least 12 characters");

        verify(adminRepository, never()).save(any(Admin.class));
    }

    @Test
    @DisplayName("4. Non-dev profile with 0 admins and missing env vars throws fatal startup exception (VW-035)")
    void testNonDevProfile_MissingEnvVars_RefusesStartup() {
        when(adminRepository.count()).thenReturn(0L);
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});

        AdminBootstrapService service = new AdminBootstrapService(adminRepository, passwordEncoder, environment);
        ReflectionTestUtils.setField(service, "bootstrapEmail", "");
        ReflectionTestUtils.setField(service, "bootstrapPassword", "");

        assertThatThrownBy(service::onApplicationReady)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Non-dev profile requires BOOTSTRAP_ADMIN_EMAIL and BOOTSTRAP_ADMIN_PASSWORD");

        verify(adminRepository, never()).save(any(Admin.class));
    }

    @Test
    @DisplayName("5. Non-dev profile: Refuses startup if seeded default admin exists with original credential (VW-035 item 3a)")
    void testNonDevProfile_DefaultSeededAdminWithOriginalPassword_RefusesStartup() {
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});
        Admin defaultAdmin = Admin.builder()
                .adminName("Default Admin")
                .emailId("admin@ficcado.com")
                .passwordHash(AdminBootstrapService.DEFAULT_SEEDED_ADMIN_PASSWORD_HASH)
                .role(AdminRole.SUPERADMIN)
                .isActive(true)
                .build();
        when(adminRepository.findByEmailIdIgnoreCase("admin@ficcado.com")).thenReturn(Optional.of(defaultAdmin));

        AdminBootstrapService service = new AdminBootstrapService(adminRepository, passwordEncoder, environment);

        assertThatThrownBy(service::onApplicationReady)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FATAL: Database contains default seeded admin (admin@ficcado.com) with original default credentials");

        verify(adminRepository, never()).save(any(Admin.class));
    }

    @Test
    @DisplayName("6. Non-dev profile: Starts normally if default admin password has been rotated")
    void testNonDevProfile_DefaultSeededAdminWithRotatedPassword_AllowsStartup() {
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});
        Admin rotatedAdmin = Admin.builder()
                .adminName("Rotated Admin")
                .emailId("admin@ficcado.com")
                .passwordHash(passwordEncoder.encode("CompletelyNewRotatedPass999!"))
                .role(AdminRole.SUPERADMIN)
                .isActive(true)
                .build();
        when(adminRepository.findByEmailIdIgnoreCase("admin@ficcado.com")).thenReturn(Optional.of(rotatedAdmin));
        when(adminRepository.count()).thenReturn(1L);

        AdminBootstrapService service = new AdminBootstrapService(adminRepository, passwordEncoder, environment);
        service.onApplicationReady();

        verify(adminRepository, never()).save(any(Admin.class));
    }
}
