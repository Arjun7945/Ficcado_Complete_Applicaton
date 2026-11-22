package com.aps.ficcado_payment_gateway_data.guard;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

import javax.sql.DataSource;
import java.util.regex.Pattern;

/**
 * Startup safety guard enforcing Rule R4 and finding VW-021.
 * Aborts test execution immediately if any JDBC URL points to host port 5432
 * or production database name 'ficcado_payment_gateway_data'.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TestDatabaseSafetyGuard implements 
        ApplicationContextInitializer<ConfigurableApplicationContext>,
        EnvironmentPostProcessor, 
        TestExecutionListener,
        BeanPostProcessor {

    private static final Pattern PRODUCTION_DB_PATTERN = Pattern.compile(".*(?i)[/:@]ficcado_payment_gateway_data([/?#;].*)?$");

    @Override
    public void initialize(ConfigurableApplicationContext applicationContext) {
        String url = applicationContext.getEnvironment().getProperty("spring.datasource.url");
        validateUrl(url);
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String url = environment.getProperty("spring.datasource.url");
        validateUrl(url);
    }

    @Override
    public void beforeTestClass(TestContext testContext) {
        try {
            String url = testContext.getApplicationContext().getEnvironment().getProperty("spring.datasource.url");
            validateUrl(url);
        } catch (Exception ignored) {
            // ApplicationContext may not be prepared yet at beforeTestClass
        }
    }

    @Override
    public void prepareTestInstance(TestContext testContext) {
        try {
            String url = testContext.getApplicationContext().getEnvironment().getProperty("spring.datasource.url");
            validateUrl(url);
        } catch (Exception ignored) {}
    }

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
        if (bean instanceof HikariDataSource hikari) {
            validateUrl(hikari.getJdbcUrl());
        }
        return bean;
    }

    public static void validateUrl(String url) {
        if (url == null || url.isBlank()) {
            return;
        }

        if (url.contains(":5432")) {
            throw new IllegalStateException(
                "CRITICAL DATABASE SAFETY GUARD REJECTION (VW-021): Test startup aborted! " +
                "The JDBC URL (" + url + ") targets production host port 5432. " +
                "Payment backend tests must strictly target the isolated Compose test database on port 5433."
            );
        }

        if (PRODUCTION_DB_PATTERN.matcher(url).matches()) {
            throw new IllegalStateException(
                "CRITICAL DATABASE SAFETY GUARD REJECTION (VW-021): Test startup aborted! " +
                "The JDBC URL (" + url + ") targets the production database name 'ficcado_payment_gateway_data'. " +
                "Payment backend tests must strictly target 'ficcado_payment_gateway_data_test'."
            );
        }
    }
}

