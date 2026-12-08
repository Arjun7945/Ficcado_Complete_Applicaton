package com.aps.ficcado_crm_backend.security;

import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.Customer;
import com.aps.ficcado_crm_backend.entity.enums.AdminRole;
import com.aps.ficcado_crm_backend.repository.AdminRepository;
import com.aps.ficcado_crm_backend.repository.CustomerRepository;
import com.aps.ficcado_crm_backend.service.AuthService;
import com.aps.ficcado_crm_backend.service.CustomerAuthService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression test for Phase1-Issue1: "logged-in customer is logged out during checkout".
 *
 * Root cause: browsers share cookies across every port of a host. A person signed in to
 * the CRM admin app (cookie "ficcado_session") and to the storefront (cookie
 * "ficcado_customer_session") on the same host sends BOTH cookies to the gateway. The admin
 * JWT filter ran first and authenticated the request as the admin, so the customer filter
 * skipped reading the customer cookie. Every /api/customer/** call (addresses, session touch,
 * /me, orders) then failed with 401/403 while /api/cart and /api/wishlist (other service)
 * kept working: the storefront showed "not logged in" at Checkout and "Session expired" at the
 * address step.
 *
 * Customer endpoints must authenticate the CUSTOMER cookie regardless of any admin cookie.
 * Do not delete or weaken this test: this bug has already regressed once.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CheckoutSessionLossRegressionTest {

    private static final String CUSTOMER_COOKIE = "ficcado_customer_session";
    private static final String ADMIN_COOKIE = "ficcado_session";

    @Autowired private MockMvc mockMvc;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private AdminRepository adminRepository;
    @Autowired private CustomerAuthService customerAuthService;
    @Autowired private AuthService authService;

    private Cookie customerCookie;
    private Cookie adminCookie;

    @BeforeEach
    void setUp() {
        Customer customer = customerRepository.findByPhoneNumber("9999911001")
                .orElseGet(() -> customerRepository.save(Customer.builder()
                        .phoneNumber("9999911001")
                        .customerName("Checkout Regression")
                        .emailId("checkout.regression@ficcado.test")
                        .build()));
        Admin admin = adminRepository.findByEmailId("admin@ficcado.com")
                .orElseGet(() -> adminRepository.save(Admin.builder()
                        .adminName("Test Admin")
                        .emailId("admin@ficcado.com")
                        .passwordHash("$2a$10$ecOmlKKAMHPmImwe/hl/YuTP4k..3jN2UW4Yp1RRItvHwVcw4odG2")
                        .role(AdminRole.ADMIN)
                        .isActive(true)
                        .build()));

        // Real tokens: the customer token is backed by a real Redis session.
        customerCookie = new Cookie(CUSTOMER_COOKIE, customerAuthService.generateCustomerToken(customer));
        adminCookie = new Cookie(ADMIN_COOKIE, authService.generateToken(admin));
    }

    @Test
    @DisplayName("Phase1-Issue1 baseline: customer cookie alone authenticates checkout endpoints")
    void customerCookieAlone_isAuthenticated() throws Exception {
        mockMvc.perform(get("/api/customer/profile/addresses").cookie(customerCookie))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Phase1-Issue1: admin cookie must not hide the customer session on GET addresses (checkout)")
    void adminCookiePresent_getAddresses_staysLoggedIn() throws Exception {
        mockMvc.perform(get("/api/customer/profile/addresses").cookie(adminCookie, customerCookie))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Phase1-Issue1: admin cookie must not hide the customer session on POST address (address step)")
    void adminCookiePresent_saveAddress_staysLoggedIn() throws Exception {
        mockMvc.perform(post("/api/customer/profile/addresses")
                        .cookie(adminCookie, customerCookie)
                        .header("X-Requested-With", "XMLHttpRequest") // sent by the storefront apiClient (CSRF filter)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"address\":\"12 MG Road, Kochi, Kerala - 682001\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("Phase1-Issue1: admin cookie must not hide the customer session on /me and session touch")
    void adminCookiePresent_meAndTouch_stayLoggedIn() throws Exception {
        mockMvc.perform(get("/api/customer/auth/me").cookie(adminCookie, customerCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        mockMvc.perform(post("/api/customer/session/touch")
                        .cookie(adminCookie, customerCookie)
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));
    }

    @Test
    @DisplayName("Phase1-Issue1: address validation error is a 400, never a 401 (must not look like session expiry)")
    void invalidAddress_isValidationError_notAuthError() throws Exception {
        mockMvc.perform(post("/api/customer/profile/addresses")
                        .cookie(adminCookie, customerCookie)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"address\":\"ab\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Phase1-Issue1: no customer cookie on a customer endpoint is still rejected (no auth bypass via admin cookie)")
    void adminCookieOnly_customerEndpoint_isRejected() throws Exception {
        mockMvc.perform(get("/api/customer/profile/addresses").cookie(adminCookie))
                .andExpect(status().is4xxClientError());
    }
}
