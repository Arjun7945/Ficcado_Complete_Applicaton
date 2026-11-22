package com.aps.ficcado_payment_gateway_data.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/**
 * VW-012: Centralized HTTP client timeout configuration.
 * Enforces 2-second connection timeout and 5-second read timeout on all outbound HTTP calls.
 */
@Configuration
public class HttpClientConfig {

    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    public static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(5);
    // VW-012 Amendment: CRM sale synchronization timeout (lock timeout 5s + 3 retries with jitter can exceed 5s)
    public static final Duration CRM_SYNC_READ_TIMEOUT = Duration.ofSeconds(15);

    public static RestTemplate createTimeoutRestTemplate() {
        return createTimeoutRestTemplate(DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT);
    }

    public static RestTemplate createCrmSyncRestTemplate() {
        return createTimeoutRestTemplate(DEFAULT_CONNECT_TIMEOUT, CRM_SYNC_READ_TIMEOUT);
    }

    public static RestTemplate createTimeoutRestTemplate(Duration connectTimeout, Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        return new RestTemplate(factory);
    }

    @Bean
    @Primary
    public RestTemplate restTemplate() {
        return createTimeoutRestTemplate();
    }
}

