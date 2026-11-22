package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.config.SecurityPropertiesValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SecurityPropertiesValidatorTest {

    @Test
    @DisplayName("Non-dev profile with missing DB password throws IllegalStateException")
    void missingDbPasswordInProd_throws() {
        Environment env = mock(Environment.class);
        when(env.getActiveProfiles()).thenReturn(new String[]{"prod"});

        SecurityPropertiesValidator validator = new SecurityPropertiesValidator(env);
        ReflectionTestUtils.setField(validator, "dbPassword", "");
        ReflectionTestUtils.setField(validator, "gatewaySecret", "validSecret");
        ReflectionTestUtils.setField(validator, "internalSecret", "validInternal");
        ReflectionTestUtils.setField(validator, "razorpayKeySecret", "validRzp");
        ReflectionTestUtils.setField(validator, "razorpayWebhookSecret", "validWh");

        assertThrows(IllegalStateException.class, validator::validate);
    }

    @Test
    @DisplayName("Non-dev profile with insecure default secret throws IllegalStateException")
    void defaultSecretInProd_throws() {
        Environment env = mock(Environment.class);
        when(env.getActiveProfiles()).thenReturn(new String[]{"prod"});

        SecurityPropertiesValidator validator = new SecurityPropertiesValidator(env);
        ReflectionTestUtils.setField(validator, "dbPassword", "postgres");
        ReflectionTestUtils.setField(validator, "gatewaySecret", "validSecret");
        ReflectionTestUtils.setField(validator, "internalSecret", "validInternal");
        ReflectionTestUtils.setField(validator, "razorpayKeySecret", "validRzp");
        ReflectionTestUtils.setField(validator, "razorpayWebhookSecret", "validWh");

        assertThrows(IllegalStateException.class, validator::validate);
    }

    @Test
    @DisplayName("Non-dev profile fully configured with secure secrets passes")
    void fullyConfiguredProd_passes() {
        Environment env = mock(Environment.class);
        when(env.getActiveProfiles()).thenReturn(new String[]{"prod"});

        SecurityPropertiesValidator validator = new SecurityPropertiesValidator(env);
        ReflectionTestUtils.setField(validator, "dbPassword", "secureProdDbPass2026!");
        ReflectionTestUtils.setField(validator, "gatewaySecret", "secureProdGatewaySecret2026!");
        ReflectionTestUtils.setField(validator, "internalSecret", "secureProdInternalSecret2026!");
        ReflectionTestUtils.setField(validator, "razorpayKeySecret", "secureProdRzpSecret2026!");
        ReflectionTestUtils.setField(validator, "razorpayWebhookSecret", "secureProdWhSecret2026!");

        assertDoesNotThrow(validator::validate);
    }

    @Test
    @DisplayName("Dev profile passes without error")
    void devProfile_passes() {
        Environment env = mock(Environment.class);
        when(env.getActiveProfiles()).thenReturn(new String[]{"dev"});

        SecurityPropertiesValidator validator = new SecurityPropertiesValidator(env);
        ReflectionTestUtils.setField(validator, "dbPassword", "postgres");

        assertDoesNotThrow(validator::validate);
    }
}

