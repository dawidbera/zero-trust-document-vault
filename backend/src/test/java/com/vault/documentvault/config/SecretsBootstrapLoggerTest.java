package com.vault.documentvault.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

/**
 * Unit tests verifying {@link SecretsBootstrapLogger} redaction and detection logic.
 */
@ExtendWith(OutputCaptureExtension.class)
class SecretsBootstrapLoggerTest {

    @Test
    void logsBootstrapConfirmationWithoutLeakingCredentials(CapturedOutput output) {
        String sentinelUser = "secret-test-user-991";
        String sentinelPassword = "super-secret-password-991";

        MockEnvironment env = new MockEnvironment();
        env.setProperty("spring.application.name", "document-vault");
        env.getPropertySources().addFirst(new MapPropertySource(
                "aws-secretsmanager:document-vault",
                Map.of(
                        "spring.datasource.username", sentinelUser,
                        "spring.datasource.password", sentinelPassword
                )
        ));

        SecretsBootstrapLogger logger = new SecretsBootstrapLogger(env);
        String summary = logger.buildSafeSummary();
        logger.run(new DefaultApplicationArguments());

        assertThat(summary)
                .contains("app=document-vault")
                .contains("secretsManagerSources=1")
                .contains("resolvedFromSecretsManager=true")
                .contains("datasourceCredentialsPresent=true")
                .contains("values=REDACTED")
                .doesNotContain(sentinelUser)
                .doesNotContain(sentinelPassword);

        assertThat(output.getOut())
                .contains("Zero-Trust secrets bootstrap check")
                .doesNotContain(sentinelUser)
                .doesNotContain(sentinelPassword);
    }

    @Test
    void reportsFalseWhenSecretsManagerPropertySourceIsAbsent() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("spring.application.name", "document-vault");

        SecretsBootstrapLogger logger = new SecretsBootstrapLogger(env);
        String summary = logger.buildSafeSummary();

        assertThat(summary)
                .contains("secretsManagerSources=0")
                .contains("resolvedFromSecretsManager=false")
                .contains("datasourceCredentialsPresent=false");
    }
}
