package com.vault.documentvault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.vault.documentvault.api.CreateDocumentRequest;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.containers.localstack.LocalStackContainer.Service;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.iam.IamClient;
import software.amazon.awssdk.services.iam.model.AttachRolePolicyRequest;
import software.amazon.awssdk.services.iam.model.CreatePolicyRequest;
import software.amazon.awssdk.services.iam.model.CreateRoleRequest;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.CreateSecretRequest;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.Credentials;

/**
 * End-to-end Zero-Trust integration tests using Testcontainers for LocalStack and PostgreSQL.
 */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class ZeroTrustSecretsBootstrapIT {

    private static final String APP_NAME = "document-vault";
    private static final String DB_NAME = "document_vault";
    private static final String DB_USER = "vault_it_user";
    private static final String DB_PASSWORD = "ephemeral-it-" + UUID.randomUUID();
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName(DB_NAME)
            .withUsername(DB_USER)
            .withPassword(DB_PASSWORD);

    @Container
    static final LocalStackContainer LOCALSTACK = new LocalStackContainer(
            DockerImageName.parse("localstack/localstack:3.8"))
            .withServices(Service.SECRETSMANAGER, Service.IAM, Service.STS)
            .withEnv("ENFORCE_IAM", "1");

    private static String roleArn;

    @BeforeAll
    static void provisionAwsResources() throws Exception {
        StaticCredentialsProvider adminCreds = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey()));
        Region region = Region.of(LOCALSTACK.getRegion());

        String secretJson = OBJECT_MAPPER.writeValueAsString(Map.of(
                "spring.datasource.username", DB_USER,
                "spring.datasource.password", DB_PASSWORD
        ));

        String secretArn;
        try (SecretsManagerClient sm = SecretsManagerClient.builder()
                .endpointOverride(LOCALSTACK.getEndpointOverride(Service.SECRETSMANAGER))
                .region(region)
                .credentialsProvider(adminCreds)
                .build()) {
            secretArn = sm.createSecret(CreateSecretRequest.builder()
                    .name(APP_NAME)
                    .secretString(secretJson)
                    .build()).arn();
        }

        String assumeRolePolicy = """
                {
                  "Version": "2012-10-17",
                  "Statement": [{
                    "Effect": "Allow",
                    "Principal": {"AWS": "arn:aws:iam::000000000000:root"},
                    "Action": "sts:AssumeRole"
                  }]
                }
                """;
        String secretReadPolicy = """
                {
                  "Version": "2012-10-17",
                  "Statement": [{
                    "Effect": "Allow",
                    "Action": ["secretsmanager:GetSecretValue", "secretsmanager:DescribeSecret"],
                    "Resource": "%s"
                  }]
                }
                """.formatted(secretArn);

        try (IamClient iam = IamClient.builder()
                .endpointOverride(LOCALSTACK.getEndpointOverride(Service.IAM))
                .region(region)
                .credentialsProvider(adminCreds)
                .build()) {
            roleArn = iam.createRole(CreateRoleRequest.builder()
                    .roleName(APP_NAME + "-app-role")
                    .assumeRolePolicyDocument(assumeRolePolicy)
                    .build()).role().arn();
            String policyArn = iam.createPolicy(CreatePolicyRequest.builder()
                    .policyName(APP_NAME + "-secrets-read-policy")
                    .policyDocument(secretReadPolicy)
                    .build()).policy().arn();
            iam.attachRolePolicy(AttachRolePolicyRequest.builder()
                    .roleName(APP_NAME + "-app-role")
                    .policyArn(policyArn)
                    .build());
        }
    }

    @Test
    void bootstrapsFromSecretsManagerUsingStsAssumedRoleAndPersistsDocuments(CapturedOutput output) throws Exception {
        Credentials tempCreds = assumeAppRole();
        String secretsEndpoint = LOCALSTACK.getEndpointOverride(Service.SECRETSMANAGER).toString();

        withTemporaryAwsSystemProperties(tempCreds, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(DocumentVaultApplication.class)
                    .run(
                            "--server.port=0",
                            "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                            "--spring.cloud.aws.secretsmanager.endpoint=" + secretsEndpoint,
                            "--spring.cloud.aws.region.static=" + LOCALSTACK.getRegion()
                    )) {
                assertThat(ctx.isActive()).isTrue();

                int port = ((WebServerApplicationContext) ctx).getWebServer().getPort();
                HttpClient http = HttpClient.newHttpClient();

                HttpResponse<String> healthResp = http.send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(healthResp.statusCode()).isEqualTo(200);
                JsonNode healthJson = OBJECT_MAPPER.readTree(healthResp.body());
                assertThat(healthJson.path("status").asText()).isEqualTo("UP");
                assertThat(healthJson.path("components").path("db").path("status").asText()).isEqualTo("UP");

                String createPayload = OBJECT_MAPPER.writeValueAsString(new CreateDocumentRequest(
                        "Zero-Trust Architecture Blueprint",
                        "CONFIDENTIAL",
                        "sha256:9f86d081884c7d659a2feaa0c55ad015"
                ));
                HttpResponse<String> createResp = http.send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/documents"))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(createPayload))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(createResp.statusCode()).isEqualTo(201);
                JsonNode createdDoc = OBJECT_MAPPER.readTree(createResp.body());
                String createdId = createdDoc.path("id").asText();
                assertThat(createdId).isNotBlank();

                HttpResponse<String> listResp = http.send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/documents"))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(listResp.statusCode()).isEqualTo(200);
                JsonNode listJson = OBJECT_MAPPER.readTree(listResp.body());
                assertThat(listJson.isArray()).isTrue();
                assertThat(listResp.body()).contains(createdId);
            }
        });

        assertThat(output.getOut())
                .contains("Zero-Trust secrets bootstrap check")
                .contains("resolvedFromSecretsManager=true")
                .contains("datasourceCredentialsPresent=true")
                .contains("values=REDACTED")
                .doesNotContain(DB_PASSWORD)
                .doesNotContain(DB_USER);
    }

    @Test
    void failsFastWhenSecretDoesNotExist() throws Exception {
        Credentials tempCreds = assumeAppRole();
        String secretsEndpoint = LOCALSTACK.getEndpointOverride(Service.SECRETSMANAGER).toString();

        withTemporaryAwsSystemProperties(tempCreds, () -> assertThatThrownBy(() -> {
            try (ConfigurableApplicationContext ignored = new SpringApplicationBuilder(DocumentVaultApplication.class)
                    .run(
                            "--server.port=0",
                            "--spring.application.name=missing-vault-secret",
                            "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                            "--spring.cloud.aws.secretsmanager.endpoint=" + secretsEndpoint,
                            "--spring.cloud.aws.region.static=" + LOCALSTACK.getRegion()
                    )) {
                // Startup must fail before returning an active context.
            }
        }).isInstanceOf(RuntimeException.class));
    }

    @Test
    void failsFastWhenAccessToSecretIsDenied() throws Exception {
        HttpServer denyServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        denyServer.createContext("/", exchange -> {
            byte[] body = """
                    {"__type":"AccessDeniedException","Message":"Not authorized to perform secretsmanager:GetSecretValue"}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/x-amz-json-1.1");
            exchange.getResponseHeaders().set("x-amzn-ErrorType", "AccessDeniedException");
            exchange.sendResponseHeaders(400, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        denyServer.start();

        Credentials tempCreds = assumeAppRole();
        try {
            String deniedEndpoint = "http://127.0.0.1:" + denyServer.getAddress().getPort();
            withTemporaryAwsSystemProperties(tempCreds, () -> assertThatThrownBy(() -> {
                try (ConfigurableApplicationContext ignored = new SpringApplicationBuilder(DocumentVaultApplication.class)
                        .run(
                                "--server.port=0",
                                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                                "--spring.cloud.aws.secretsmanager.endpoint=" + deniedEndpoint,
                                "--spring.cloud.aws.region.static=" + LOCALSTACK.getRegion()
                        )) {
                    // Startup must fail fast when Secrets Manager returns AccessDeniedException.
                }
            }).isInstanceOf(RuntimeException.class));
        } finally {
            denyServer.stop(0);
        }
    }

    private static Credentials assumeAppRole() {
        StaticCredentialsProvider adminCreds = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey()));
        try (StsClient sts = StsClient.builder()
                .endpointOverride(LOCALSTACK.getEndpointOverride(Service.STS))
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(adminCreds)
                .build()) {
            return sts.assumeRole(AssumeRoleRequest.builder()
                    .roleArn(roleArn)
                    .roleSessionName("it-session")
                    .build()).credentials();
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static void withTemporaryAwsSystemProperties(Credentials creds, ThrowingRunnable action) throws Exception {
        String prevKey = System.getProperty("aws.accessKeyId");
        String prevSecret = System.getProperty("aws.secretAccessKey");
        String prevToken = System.getProperty("aws.sessionToken");
        System.setProperty("aws.accessKeyId", creds.accessKeyId());
        System.setProperty("aws.secretAccessKey", creds.secretAccessKey());
        System.setProperty("aws.sessionToken", creds.sessionToken());
        try {
            action.run();
        } finally {
            restoreProperty("aws.accessKeyId", prevKey);
            restoreProperty("aws.secretAccessKey", prevSecret);
            restoreProperty("aws.sessionToken", prevToken);
        }
    }

    private static void restoreProperty(String key, String previousValue) throws IOException {
        if (previousValue == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previousValue);
        }
    }
}
