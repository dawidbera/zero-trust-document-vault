package com.vault.documentvault.config;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.stereotype.Component;

/**
 * Logs a redacted startup confirmation verifying that database credentials
 * were resolved from AWS Secrets Manager rather than static local config.
 */
@Component
public class SecretsBootstrapLogger implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SecretsBootstrapLogger.class);
    private static final String USERNAME_KEY = "spring.datasource.username";
    private static final String PASSWORD_KEY = "spring.datasource.password";

    private final ConfigurableEnvironment environment;

    public SecretsBootstrapLogger(ConfigurableEnvironment environment) {
        this.environment = environment;
    }

    /**
     * Evaluates active property sources on startup and emits a safe INFO log.
     */
    @Override
    public void run(ApplicationArguments args) {
        log.info(buildSafeSummary());
    }

    /**
     * Builds a secret-free diagnostic summary of AWS Secrets Manager bootstrap state.
     * Never exposes usernames, passwords, or raw JSON payloads.
     */
    public String buildSafeSummary() {
        List<String> secretsSources = environment.getPropertySources()
                .stream()
                .filter(SecretsBootstrapLogger::isSecretsManagerSource)
                .map(PropertySource::getName)
                .toList();

        boolean credentialsInSecretsManager = secretsSources.stream()
                .map(name -> environment.getPropertySources().get(name))
                .anyMatch(ps -> ps != null
                        && ps.containsProperty(USERNAME_KEY)
                        && ps.containsProperty(PASSWORD_KEY));

        boolean usernameResolved = environment.containsProperty(USERNAME_KEY);
        boolean passwordResolved = environment.containsProperty(PASSWORD_KEY);
        String appName = environment.getProperty("spring.application.name", "unknown");

        return String.format(
                "Zero-Trust secrets bootstrap check [app=%s, secretsManagerSources=%d, "
                        + "resolvedFromSecretsManager=%s, datasourceCredentialsPresent=%s, values=REDACTED]",
                appName,
                secretsSources.size(),
                credentialsInSecretsManager,
                usernameResolved && passwordResolved
        );
    }

    private static boolean isSecretsManagerSource(PropertySource<?> propertySource) {
        String name = propertySource.getName();
        String className = propertySource.getClass().getSimpleName();
        return name.contains("aws-secretsmanager")
                || name.toLowerCase().contains("secretsmanager")
                || className.contains("SecretsManager");
    }
}
