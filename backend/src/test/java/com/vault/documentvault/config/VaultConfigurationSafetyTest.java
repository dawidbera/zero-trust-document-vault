package com.vault.documentvault.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * Guardrail tests ensuring no static database passwords or AWS keys exist in Spring config files.
 */
class VaultConfigurationSafetyTest {

    @Test
    void applicationConfigContainsZeroStaticSecretsAndUsesAwsSecretsImport() throws IOException {
        List<String> configFiles = List.of("application.yml", "application-local.yml");

        for (String file : configFiles) {
            ClassPathResource resource = new ClassPathResource(file);
            assertThat(resource.exists()).as("Expected %s on classpath", file).isTrue();
            String content = Files.readString(Path.of(resource.getURI()), StandardCharsets.UTF_8);
            assertThat(content)
                    .doesNotContain("spring.datasource.password")
                    .doesNotContain("password:")
                    .doesNotContain("access-key:")
                    .doesNotContain("secret-key:");
        }

        String mainConfig = Files.readString(
                Path.of(new ClassPathResource("application.yml").getURI()),
                StandardCharsets.UTF_8
        );
        assertThat(mainConfig)
                .contains("name: document-vault")
                .contains("import: aws-secretsmanager:${spring.application.name}");
    }
}
