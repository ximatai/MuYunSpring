package net.ximatai.muyun.spring.boot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ximatai.muyun.spring.iam.federation.ExternalIdentityReclaimProtection;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.position.Position;
import net.ximatai.muyun.spring.iam.role.Role;
import net.ximatai.muyun.spring.iam.role.RoleService;
import net.ximatai.muyun.spring.platform.job.JobService;
import net.ximatai.muyun.spring.starter.configuration.platform.JobNodeExecutor;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.federation.*;
import net.ximatai.muyun.spring.iam.organization.*;
import net.ximatai.muyun.spring.iam.department.*;
import net.ximatai.muyun.spring.iam.position.*;
import net.ximatai.muyun.spring.iam.role.*;
import net.ximatai.muyun.spring.iam.federation.ExternalAuthorizationContext;
import net.ximatai.muyun.spring.iam.federation.ExternalDirectoryProtocol;
import net.ximatai.muyun.spring.iam.federation.ExternalIdentityService;
import net.ximatai.muyun.spring.iam.federation.ExternalLoginProtocol;
import net.ximatai.muyun.spring.iam.federation.IdentityProvider;
import net.ximatai.muyun.spring.iam.federation.IdentityProviderDescriptor;
import net.ximatai.muyun.spring.iam.federation.IdentityProviderService;
import net.ximatai.muyun.spring.iam.federation.MockExternalLoginProtocol;
import net.ximatai.muyun.spring.iam.federation.TenantIdentityPolicy;
import net.ximatai.muyun.spring.iam.federation.TenantIdentityPolicyService;
import net.ximatai.muyun.spring.iam.federation.VerifiedExternalIdentity;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.iam.user.PasswordStatus;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.iam.user.UserSessionDao;
import net.ximatai.muyun.spring.iam.user.UserSessionService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import net.ximatai.muyun.spring.platform.support.TestDatabase;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * External sign-in and binding through real HTTP with the development mock provider, from transaction start
 * over the provider round trip to completion by the initiating browser, against a real database.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = {MuYunSpringApplication.class, FederationHttpFixture.ForeignProtocolConfiguration.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class FederationHttpFixture {
    @Container
    static final TestDatabase postgres = new TestDatabase();

    static final String TENANT = "federation_it";
    static final String PROVIDER = "mock_idp";
    static final String FOREIGN_PROVIDER = "foreign_idp";
    static final String SECOND_PROVIDER = "mock_idp_b";
    static final String PASSWORD = "Federation123!";

    @Autowired TenantService tenantService;
    @Autowired UserAccountService userAccountService;
    @Autowired IdentityProviderService identityProviderService;
    @Autowired TenantIdentityPolicyService tenantIdentityPolicyService;
    @Autowired UserSessionDao userSessionDao;
    @Autowired ApplicationContext applicationContext;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired TransactionTemplate transactionTemplate;
    @Autowired ExternalIdentityService externalIdentityService;
    @Autowired UserSessionService userSessionService;
    @Autowired BlockingProtocol blockingProtocol;
    @Autowired StatusProtocol statusProtocol;
    @Autowired ReclaimProtectionFixture reclaimProtection;

    @LocalServerPort int port;
    TestRestTemplate restTemplate;
    final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        // PER_CLASS needs the datasource before the Testcontainers beforeAll callback.
        postgres.start();
        registry.add("muyun.iam.federation.organization-browse-roots", () -> TENANT + "/organization_import_http/pilot");
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", postgres::getDriverClassName);
        registry.add("muyun.database.repository-schema-mode", () -> "ENSURE");
        registry.add("muyun.runtime.mode", () -> "development");
        registry.add("muyun.iam.federation.enabled", () -> "true");
        registry.add("muyun.iam.federation.mock.enabled", () -> "true");
        registry.add("muyun.iam.federation.welink.enabled", () -> "true");
        registry.add("muyun.iam.federation.reclaim.require-reference-protection", () -> "true");
        registry.add("muyun.iam.federation.api-base-url", () -> "http://platform.test/api");
        registry.add("muyun.iam.federation.workbench-url", () -> "http://workbench.test/app/");
    }

    @AfterAll
    void closeClient() { http.close(); }

    @BeforeAll
    void seed() {
        // Drive directory jobs explicitly so the HTTP regression has deterministic transaction boundaries.
        applicationContext.getBean(JobNodeExecutor.class).stop();
        try (var phase = TestPhase.start("federation.seed");
             var user = CurrentUserContext.use(CurrentUser.systemUser("federation-it", "federation-it"));
             var system = TenantContext.system("external identity federation integration test")) {
            Tenant tenant = new Tenant();
            tenant.setAlias(TENANT);
            tenant.setTitle("Federation tenant");
            tenant.setEnabled(true);
            tenantService.insert(tenant);
            IdentityProvider provider = new IdentityProvider();
            provider.setId(PROVIDER);
            provider.setTitle("模拟身份源");
            provider.setProviderType(MockExternalLoginProtocol.PROVIDER_TYPE);
            provider.setEnabled(true);
            identityProviderService.insert(provider);
            IdentityProvider foreign = new IdentityProvider();
            foreign.setId(FOREIGN_PROVIDER);
            foreign.setTitle("企业身份源");
            foreign.setProviderType(ForeignEnterpriseProtocol.TYPE);
            foreign.setExternalEnterpriseId("expected-corp");
            foreign.setEnabled(true);
            identityProviderService.insert(foreign);
            IdentityProvider second = new IdentityProvider();
            second.setId(SECOND_PROVIDER);
            second.setTitle("第二模拟身份源");
            second.setProviderType(MockExternalLoginProtocol.PROVIDER_TYPE);
            second.setEnabled(true);
            identityProviderService.insert(second);
            IdentityProvider blocking = new IdentityProvider();
            blocking.setId(BlockingProtocol.TYPE);
            blocking.setTitle("Blocking test provider");
            blocking.setProviderType(BlockingProtocol.TYPE);
            blocking.setEnabled(true);
            identityProviderService.insert(blocking);
            try (var tenantScope = TenantContext.use(TENANT)) {
                for (String providerId : List.of(PROVIDER, FOREIGN_PROVIDER, SECOND_PROVIDER, BlockingProtocol.TYPE)) {
                    TenantIdentityPolicy policy = new TenantIdentityPolicy();
                    policy.setProviderId(providerId);
                    policy.setEnabled(true);
                    tenantIdentityPolicyService.insert(policy);
                }
                createUser("alice");
                createUser("bob");
                createUser("carol");
                createUser("dave");
                createUser("erin");
            }
        }
    }

    @BeforeEach
    void setUpRestTemplate() {
        restTemplate = new TestRestTemplate(new RestTemplateBuilder().rootUri("http://localhost:" + port + "/api"));
    }

    @Autowired OrganizationService organizations;
    @Autowired DepartmentService departments;
    @Autowired PositionCategoryService categories;
    @Autowired PositionService positions;
    @Autowired RoleService roles;
    @Autowired DirectoryDepartmentMappingDao mappings;
    @Autowired JoinApplicationService applications;
    @Autowired net.ximatai.muyun.spring.platform.job.JobService jobs;
    @Autowired net.ximatai.muyun.spring.starter.configuration.platform.JobNodeExecutor jobExecutor;
    @Autowired net.ximatai.muyun.spring.platform.job.JobRunDao jobRuns;

    record ProvisioningFixture(String provider, String policy, String role) { }

    ProvisioningFixture provisioningFixture(String id, ProvisioningMode mode) {
        statusProtocol.status = "active"; statusProtocol.fail = false;
        statusProtocol.lookupSupported = true; statusProtocol.omitEnterprise = false;
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("provisioning-it", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            var provider = new IdentityProvider();
            provider.setId(id); provider.setTitle(id); provider.setProviderType(StatusProtocol.TYPE);
            provider.setExternalEnterpriseId("status-corp"); provider.setIdentityNamespace(id);
            try (var system = TenantContext.system("provisioning fixture provider")) { identityProviderService.insert(provider); }
            var organization = new Organization(); organization.setCode(id); organization.setTitle(id);
            organizations.insert(organization);
            var category = new PositionCategory(); category.setCode(id); category.setTitle(id); categories.insert(category);
            var position = new Position(); position.setCode(id); position.setTitle(id); position.setCategoryId(category.getId()); positions.insert(position);
            var role = new Role(); role.setTitle(id); roles.insert(role);
            var policy = new TenantIdentityPolicy(); policy.setProviderId(id); policy.setProvisioningMode(mode);
            policy.setAdmissionRoots("[\"root\"]"); policy.setSyncPositionId(position.getId()); policy.setSyncRoleId(role.getId());
            policy.setSyncScopeConfirmed(true);
            policy.setSyncRoots("[{\"externalDepartmentId\":\"root\",\"organizationId\":\"" + organization.getId() + "\"}]");
            tenantIdentityPolicyService.insert(policy);
            jobExecutor.stop();
            statusProtocol.directoryPeople = List.of();
            String baseline = tenantIdentityPolicyService.synchronize(policy.getId(), false);
            assertThat(jobs.runOne(DirectorySyncJob.CHANNEL, "provisioning-it")).isTrue();
            assertThat(jobRuns.findById(baseline).getResultCode()).isEqualTo("DIRECTORY_COMPLETED");
            return new ProvisioningFixture(id, policy.getId(), role.getId());
        }
    }

    JsonNode provisioningScan(String provider, String person) {
        var start = post("/iam.auth/external/" + provider + "/login", Map.of("tenantId", TENANT), null).getBody();
        var result = post("/iam.auth/external/" + provider + "/complete", Map.of("state", start.path("state").asText(),
                "browserProof", start.path("browserProof").asText(), "parameters", Map.of("code", person)), null).getBody();
        var combined = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        combined.set("start", start); combined.set("result", result); return combined;
    }

    JsonNode confirmProvisioning(String provider, JsonNode start) {
        return post("/iam.auth/external/" + provider + "/confirm", Map.of("state", start.path("state").asText(),
                "browserProof", start.path("browserProof").asText(), "parameters", Map.of("tenantId", "forged", "externalUserId", "forged")), null).getBody();
    }

    ResponseEntity<JsonNode> initializationExchange(HttpMethod method, String path, Object body, String token) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.set(net.ximatai.muyun.spring.web.CurrentUserWebFilter.TENANT_HEADER, TENANT);
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    String directoryJobReceipt(String path, Map<String, ?> body, String token, MediaType accept) {
        return directoryJobReceipt(path, body, token, accept, null);
    }

    String directoryJobReceipt(String path, Map<String, ?> body, String token, MediaType accept, String tenantId) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setAccept(List.of(accept));
        if (tenantId != null) headers.set(net.ximatai.muyun.spring.web.CurrentUserWebFilter.TENANT_HEADER, tenantId);
        var accepted = restTemplate.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
        assertThat(accepted.getStatusCode()).as("%s response: %s", path, accepted.getBody()).isEqualTo(HttpStatus.OK);
        if (MediaType.TEXT_PLAIN.equals(accept)) {
            assertThat(accepted.getHeaders().getContentType()).isNotNull();
            assertThat(accepted.getHeaders().getContentType().isCompatibleWith(MediaType.TEXT_PLAIN)).isTrue();
        }
        assertThat(accepted.getBody()).isNotBlank();
        return accepted.getBody();
    }

    void runQueuedJob(String id, String channel, String node, String expectedStatus) {
        var run = jobRuns.findById(id);
        for (int i = 0; i < 50 && "PENDING".equals(run.getStatus()); i++) {
            if (!jobs.runOne(channel, node)) break;
            run = jobRuns.findById(id);
        }
        assertThat(run.getStatus()).as("Job %s, result %s", id, run.getResultCode()).isEqualTo(expectedStatus);
    }

    void assertCanOpenDirectoryJob(String jobRunId, String token) {
        String jobPath = "/platform.job_run/view/" + jobRunId;
        var queued = exchange(HttpMethod.GET, jobPath, null, token);
        assertThat(queued.getStatusCode()).as("Job view response: %s", queued.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(queued.getBody().path("id").asText()).isEqualTo(jobRunId);
        assertThat(queued.getBody().path("status").asText()).isEqualTo("PENDING");
        boolean ran;
        try (var phase = TestPhase.start("directory.business")) {
            ran = jobs.runOne(DirectorySyncJob.CHANNEL, "directory-receipt-it");
        }
        assertThat(ran).isTrue();
        var finished = exchange(HttpMethod.GET, jobPath, null, token);
        try (var phase = TestPhase.start("directory.assertion")) {
            assertThat(finished.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(finished.getBody().path("status").asText()).isEqualTo("SUCCEEDED");
        }
    }

    int count(String table, String column, String value) {
        return jdbcTemplate.queryForObject("select count(*) from " + table + " where " + column + "=?", Integer.class, value);
    }

    JsonNode completeBlocking(JsonNode start, String externalId) {
        return post("/iam.auth/external/" + BlockingProtocol.TYPE + "/complete", Map.of("state", start.path("state").asText(),
                "browserProof", start.path("browserProof").asText(), "parameters", Map.of("code", externalId)), null).getBody();
    }

    static void await(java.util.concurrent.CountDownLatch latch) {
        try (var phase = TestPhase.start("concurrency.wait")) {
            if (!latch.await(15, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("concurrent operation timed out");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    JsonNode startLogin() {
        ResponseEntity<JsonNode> start = post("/iam.auth/external/" + PROVIDER + "/login", Map.of("tenantId", TENANT), null);
        assertThat(start.getStatusCode()).isEqualTo(HttpStatus.OK);
        return start.getBody();
    }

    JsonNode completeFlow(String providerId, ResponseEntity<JsonNode> start, String externalUserId) throws Exception {
        assertThat(start.getStatusCode()).isEqualTo(HttpStatus.OK);
        var body = start.getBody();
        var completion = complete(providerId, body, authorize(body, externalUserId), body.path("browserProof").asText());
        assertThat(completion.getStatusCode()).as("%s", completion.getBody()).isEqualTo(HttpStatus.OK);
        return completion.getBody();
    }

    JsonNode completeFlow(ResponseEntity<JsonNode> start, String externalUserId) throws Exception {
        assertThat(start.getStatusCode()).isEqualTo(HttpStatus.OK);
        return completeFlow(start.getBody(), externalUserId);
    }

    JsonNode completeFlow(JsonNode start, String externalUserId) throws Exception {
        ResponseEntity<JsonNode> completion = complete(start, authorize(start, externalUserId),
                start.path("browserProof").asText());
        assertThat(completion.getStatusCode()).isEqualTo(HttpStatus.OK);
        return completion.getBody();
    }

    /**
     * Opens the mock authorization page, checks it returns to the workbench, and yields the code the provider
     * would append to the workbench address.
     */
    String authorize(JsonNode start, String externalUserId) throws Exception {
        URI authorization = URI.create(start.path("authorizationUrl").asText());
        Map<String, String> query = query(authorization);
        assertThat(query.get("redirect_uri")).isEqualTo("http://workbench.test/app/");
        assertThat(query.get("state")).isEqualTo(start.path("state").asText());
        String page = http.send(HttpRequest.newBuilder(URI.create(base() + "/iam.auth/external/mock/authorize?"
                        + authorization.getRawQuery())).GET().build(), HttpResponse.BodyHandlers.ofString()).body();
        assertThat(page).contains("模拟身份源授权").contains("action=\"http://workbench.test/app/\"")
                .contains(query.get("code_challenge"));
        assertThat(query.get("code_challenge_method")).isEqualTo("S256");
        // The provider binds the code to the challenge of the request that obtained it.
        return "mock:" + query.get("code_challenge") + ":" + externalUserId;
    }

    /** What the workbench submits after the provider returned the browser with state and code. */
    ResponseEntity<JsonNode> complete(JsonNode start, String code, String browserProof) {
        return complete(start.path("providerId").asText(PROVIDER), start, code, browserProof);
    }

    ResponseEntity<JsonNode> complete(String providerId, JsonNode start, String code, String browserProof) {
        String state = start.path("state").asText();
        return post("/iam.auth/external/" + providerId + "/complete", Map.of(
                "state", state, "browserProof", browserProof, "parameters", Map.of("state", state, "code", code)), null);
    }

    String passwordLogin(String username) {
        ResponseEntity<JsonNode> login = restTemplate.postForEntity("/iam.auth/login",
                Map.of("tenantId", TENANT, "username", username, "password", PASSWORD), JsonNode.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        return login.getBody().path("token").asText();
    }

    ResponseEntity<JsonNode> post(String path, Object body, String token) {
        return exchange(HttpMethod.POST, path, body, token);
    }

    ResponseEntity<JsonNode> exchange(HttpMethod method, String path, Object body, String token) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    void createUser(String username) {
        UserAccount user = new UserAccount();
        user.setUsername(username);
        user.setEnabled(true);
        user.setPasswordStatus(PasswordStatus.NORMAL);
        userAccountService.createUser(user, PASSWORD);
    }

    String base() {
        return "http://localhost:" + port + "/api";
    }

    static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static Map<String, String> query(URI uri) {
        return Arrays.stream(uri.getRawQuery().split("&")).map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(pair -> URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                        pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** A third-party protocol registered as a plain bean, confirming identities of a different enterprise. */
    @TestConfiguration(proxyBeanMethods = false)
    static class ForeignProtocolConfiguration {
        @Bean ReclaimProtectionFixture reclaimProtectionFixture(JdbcTemplate database) {
            return new ReclaimProtectionFixture(database);
        }
        @Bean
        StatusProtocol statusProtocol() { return new StatusProtocol(); }

        @Bean
        BlockingProtocol blockingProtocol() { return new BlockingProtocol(); }

        @Bean
        ExternalLoginProtocol foreignEnterpriseProtocol() {
            return new ForeignEnterpriseProtocol();
        }
    }

    static final class ReclaimProtectionFixture implements ExternalIdentityReclaimProtection {
        final JdbcTemplate database;
        final Map<String, Decision> decisions = new java.util.concurrent.ConcurrentHashMap<>();
        volatile String throwFor;

        ReclaimProtectionFixture(JdbcTemplate database) { this.database = database; }

        @Override public Decision evaluate(Subject subject) {
            if (subject.bindingId().equals(throwFor)) database.queryForObject("select 1 / 0", Integer.class);
            return decisions.getOrDefault(subject.bindingId(), Decision.ALLOW);
        }
    }

    static final class StatusProtocol implements ExternalLoginProtocol, ExternalDirectoryProtocol {
        static final String TYPE = "status_idp";
        volatile String status = "active";
        volatile boolean fail;
        volatile boolean lookupSupported = true;
        volatile boolean omitEnterprise;
        volatile boolean singleEnterprise;
        volatile int calls;
        volatile Runnable lookupHook = () -> {};
        volatile List<String> directoryPeople = List.of();
        volatile boolean failAfterPeoplePage;
        @Override public void validateConfiguration(Map<String, String> configuration) { }
        @Override public Set<String> identityScopeConfigurationKeys() { return Set.of(); }
        @Override public String providerType() { return TYPE; }
        @Override public URI authorizationUri(IdentityProviderDescriptor provider, ExternalAuthorizationContext context) {
            return URI.create("https://idp.test/status?state=" + encode(context.state()));
        }
        @Override public VerifiedExternalIdentity verify(IdentityProviderDescriptor provider, Map<String, String> parameters,
                                                        ExternalAuthorizationContext context) {
            return new VerifiedExternalIdentity(omitEnterprise ? null : "status-corp", parameters.get("code"), null, Instant.now());
        }
        @Override public boolean supportsPersonLookup(IdentityProviderDescriptor provider) { return lookupSupported; }
        @Override public boolean singleEnterpriseApplication(IdentityProviderDescriptor provider) { return singleEnterprise; }
        @Override public Person person(IdentityProviderDescriptor provider, String id) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            calls++;
            if (fail) throw new IllegalStateException("status unavailable");
            String observedStatus = status;
            lookupHook.run();
            return new Person(id, id, null, "root", List.of("root"), observedStatus, null, null);
        }
        @Override public Department department(IdentityProviderDescriptor provider, String id) { return new Department(id, null, id); }
        @Override public Page<Department> departments(IdentityProviderDescriptor provider, String root, String cursor, int limit) {
            return new Page<>(List.of(new Department("root", null, "Root")), null);
        }
        @Override public Page<Person> departmentPeople(IdentityProviderDescriptor provider, String department, String cursor, int limit) {
            if ("after-people".equals(cursor)) {
                if (failAfterPeoplePage) throw new net.ximatai.muyun.spring.platform.job.JobFailure("TEST_AFTER_PEOPLE", false);
                return new Page<>(List.of(), null);
            }
            return new Page<>(directoryPeople.stream().map(id -> new Person(id, id, null, "root", List.of("root"), status, null, null)).toList(), failAfterPeoplePage ? "after-people" : null);
        }
    }

    static final class BlockingProtocol implements ExternalLoginProtocol {
        static final String TYPE = "blocking_idp";
        volatile java.util.concurrent.CountDownLatch entered;
        volatile java.util.concurrent.CountDownLatch release;
        void arm() { entered = new java.util.concurrent.CountDownLatch(1); release = new java.util.concurrent.CountDownLatch(1); }
        void disarm() { entered = null; release = null; }
        @Override public String providerType() { return TYPE; }
        @Override public URI authorizationUri(IdentityProviderDescriptor provider, ExternalAuthorizationContext context) {
            return URI.create("https://idp.test/authorize?state=" + encode(context.state()));
        }
        @Override public VerifiedExternalIdentity verify(IdentityProviderDescriptor provider, Map<String, String> parameters,
                                                        ExternalAuthorizationContext context) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            var current = entered;
            if (current != null) { current.countDown(); await(release); }
            return new VerifiedExternalIdentity("test-enterprise", parameters.get("code"), null, Instant.now());
        }
    }

    static final class ForeignEnterpriseProtocol implements ExternalLoginProtocol {
        static final String TYPE = "foreign-test";

        @Override
        public String providerType() {
            return TYPE;
        }

        @Override
        public URI authorizationUri(IdentityProviderDescriptor provider, ExternalAuthorizationContext context) {
            return URI.create("https://idp.test/authorize?state=" + encode(context.state()));
        }

        @Override
        public VerifiedExternalIdentity verify(IdentityProviderDescriptor provider, Map<String, String> callbackParameters,
                                               ExternalAuthorizationContext context) {
            return new VerifiedExternalIdentity("foreign-corp", callbackParameters.get("code"), null,
                    Instant.now());
        }
    }
}
