package net.ximatai.muyun.spring.boot;

import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.iam.employee.EmployeePositionService;
import net.ximatai.muyun.spring.iam.employee.EmployeePosition;
import net.ximatai.muyun.spring.iam.position.PositionCategoryService;
import net.ximatai.muyun.spring.iam.position.PositionCategory;
import net.ximatai.muyun.spring.iam.position.PositionService;
import net.ximatai.muyun.spring.iam.position.Position;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.department.DepartmentService;
import net.ximatai.muyun.spring.iam.department.Department;
import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.EnableAbility;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.ability.PlatformManagedMutationContext;
import net.ximatai.muyun.spring.ability.RecycleBinAbility;
import net.ximatai.muyun.spring.ability.SortAbility;
import net.ximatai.muyun.spring.ability.TreeAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceTarget;
import net.ximatai.muyun.spring.ability.reference.ReferenceTargets;
import net.ximatai.muyun.spring.platform.web.PlatformStaticActionContribution;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.web.PlatformStaticWebProjection;
import net.ximatai.muyun.spring.platform.web.StaticModuleDefinitionCatalog;
import net.ximatai.muyun.spring.platform.web.StaticRecordReadProjectionService;
import net.ximatai.muyun.spring.platform.reference.StaticAbilityCatalog;
import net.ximatai.muyun.spring.platform.module.StaticServiceAbilityCompiler;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import net.ximatai.muyun.spring.web.RequestTenantVerifier;
import net.ximatai.muyun.spring.web.ScopedWeb;
import net.ximatai.muyun.spring.web.WebPageRequest;
import net.ximatai.muyun.spring.web.WebPageResponse;
import net.ximatai.muyun.spring.web.WebQueryCondition;
import net.ximatai.muyun.spring.web.WebQueryRequest;
import net.ximatai.muyun.spring.web.WebSort;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpointCatalog;
import net.ximatai.muyun.spring.web.endpoint.ResolvedWebEndpoint;
import net.ximatai.muyun.spring.ability.deletion.DeletionRecoveryAbility;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordService;
import net.ximatai.muyun.spring.platform.application.Application;
import net.ximatai.muyun.spring.platform.application.ApplicationService;
import net.ximatai.muyun.spring.platform.deletion.DeletionEntry;
import net.ximatai.muyun.spring.platform.deletion.RecycleBinFacade;
import net.ximatai.muyun.spring.platform.deletion.RecycleBinItem;
import net.ximatai.muyun.spring.platform.deletion.RestoreEntryResult;
import net.ximatai.muyun.spring.platform.deletion.RestoreReport;
import net.ximatai.muyun.spring.platform.deletion.StaticDeletionRecoveryResourceResolver;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccountService;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.platform.module.ModuleActionContribution;
import net.ximatai.muyun.spring.platform.module.ModuleActionContributionRegistrar;
import net.ximatai.muyun.spring.platform.module.ModuleActionSourceType;
import net.ximatai.muyun.spring.platform.module.ModuleEntryType;
import net.ximatai.muyun.spring.platform.module.ModuleKind;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlService;
import net.ximatai.muyun.spring.platform.metadata.MetadataField;
import net.ximatai.muyun.spring.platform.metadata.MetadataFieldChangeSetDraft;
import net.ximatai.muyun.spring.platform.metadata.MetadataFieldForm;
import net.ximatai.muyun.spring.platform.metadata.MetadataFieldOwnership;
import net.ximatai.muyun.spring.platform.metadata.MetadataRelationChangeSetApplyCommand;
import net.ximatai.muyun.spring.platform.metadata.MetadataRelationChangeSetApplyService;
import net.ximatai.muyun.spring.platform.metadata.MetadataRelationChangeSetPreview;
import net.ximatai.muyun.spring.platform.metadata.MetadataRelationChangeSetPreviewCommand;
import net.ximatai.muyun.spring.platform.metadata.MetadataRelationChangeSetPreviewService;
import net.ximatai.muyun.spring.platform.metadata.ModuleMainMetadataCreateCommand;
import net.ximatai.muyun.spring.platform.metadata.ModuleMainMetadataCreationResult;
import net.ximatai.muyun.spring.platform.metadata.ModuleMetadataOrchestrationService;
import net.ximatai.muyun.spring.platform.metadata.ModuleMetadataRelation;
import net.ximatai.muyun.spring.platform.metadata.ModuleMetadataRelationService;
import net.ximatai.muyun.spring.platform.metadata.RelationRole;
import net.ximatai.muyun.spring.platform.runtime.PlatformDynamicRuntimeRefreshService;
import net.ximatai.muyun.spring.platform.ui.PlatformPageContractType;
import net.ximatai.muyun.spring.platform.ui.PlatformPageDefinition;
import net.ximatai.muyun.spring.platform.ui.PlatformPageDefinitionService;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationClientType;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevision;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionPublishService;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionService;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationScopeType;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationVariant;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationVariantService;
import net.ximatai.muyun.spring.platform.dictionary.DictionaryCategory;
import net.ximatai.muyun.spring.platform.dictionary.DictionaryCategoryService;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.iam.user.LoginResult;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.PasswordHashingService;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.iam.user.UserSession;
import net.ximatai.muyun.spring.iam.user.UserSessionDao;
import net.ximatai.muyun.spring.iam.user.UserSessionService;
import net.ximatai.muyun.spring.iam.role.Role;
import net.ximatai.muyun.spring.iam.role.RoleAssignmentType;
import net.ximatai.muyun.spring.iam.role.RoleDefaultScope;
import net.ximatai.muyun.spring.iam.role.DataScopePolicy;
import net.ximatai.muyun.spring.iam.role.RoleKind;
import net.ximatai.muyun.spring.iam.role.RoleOwnerScopeType;
import net.ximatai.muyun.spring.iam.role.RoleService;
import net.ximatai.muyun.spring.iam.role.RoleSharePolicy;
import net.ximatai.muyun.spring.iam.role.TenantScopePolicy;
import net.ximatai.muyun.spring.iam.logging.LoginAuditGovernanceService;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstance;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstanceDao;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTask;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskDao;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskKind;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import net.ximatai.muyun.spring.platform.web.StaticModuleDefinition;
import net.ximatai.muyun.spring.platform.web.ModuleUiDefinition;
import net.ximatai.muyun.spring.platform.web.PageTemplates;
import net.ximatai.muyun.spring.platform.web.ModuleExecutionPlanCatalog;
import net.ximatai.muyun.spring.platform.web.RelationProjectionReadService;
import net.ximatai.muyun.spring.platform.metadata.FieldSpec;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControl;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.ability.reference.ReferencePath;
import net.ximatai.muyun.spring.platform.module.StaticModuleReadProjectionDefinition;
import net.ximatai.muyun.spring.platform.module.StaticReferenceDefinition;
import net.ximatai.muyun.spring.platform.web.RecordTextPresentationService;
import net.ximatai.muyun.spring.common.option.OptionSourceRegistry;
import net.ximatai.muyun.spring.platform.metadata.FieldSpecService;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = MuYunSpringApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class MuYunSpringApplicationContextIT {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final PageRequest ALL = new PageRequest(0, Integer.MAX_VALUE);
    private static final Path RUNTIME_LOG_DIRECTORY = createRuntimeLogDirectory();

    @Autowired
    private net.ximatai.muyun.spring.platform.job.JobRegistry jobRegistry;

    @Test
    void workbenchThemeUsesPersistedTenantPolicyAndRejectsUnauthorizedChanges() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenantA = insertActiveTenant("theme_a_" + suffix);
        String tenantB = insertActiveTenant("theme_b_" + suffix);
        String userId = "theme_user_" + suffix;
        insertUser(tenantA, userId, userId);
        jdbcTemplate.update("update iam_user set password_status = 'normal' where id = ?", userId);
        String adminToken = issueSuperAdminSessionToken();
        String userToken = issueActiveSessionToken(tenantA, userId, userId);
        try {
            var admin = bearerHeaders(adminToken);
            var user = bearerHeaders(userToken);
            String endpoint = "/iam.auth/workbench-theme";
            String settings = "/iam.tenant/" + tenantA + "/workbench-theme";
            String archive = "/iam.tenant/update/" + tenantA;
            assertThat(restTemplate.exchange(endpoint, HttpMethod.GET, new HttpEntity<>(user), JsonNode.class)
                    .getBody()).isNull();
            var initialized = restTemplate.exchange(archive, HttpMethod.POST,
                    new HttpEntity<>(Map.of("title", tenantA, "enabled", true,
                            "workbenchTitle", "Brand title", "workbenchSubtitle", "Brand subtitle"), admin),
                    JsonNode.class);
            assertThat(initialized.getStatusCode()).isEqualTo(HttpStatus.OK);
            var initialSettings = restTemplate.exchange(settings, HttpMethod.GET, new HttpEntity<>(admin), JsonNode.class);
            assertThat(initialSettings.getStatusCode()).withFailMessage("Load theme: %s", initialSettings.getBody())
                    .isEqualTo(HttpStatus.OK);
            assertThat(initialSettings.getBody().path("policy").isNull()).isTrue();
            int version = initialSettings.getBody().path("version").asInt();

            var policy = Map.of("defaultSkinId", "dark-graphite", "allowedSkinIds", List.of("light-blue", "dark-graphite"),
                    "overrides", Map.of("dark-graphite", Map.of("primary", "#74CE9C", "accent", "#FFB668",
                            "surfaceTone", "cool")));
            var saved = restTemplate.exchange(settings, HttpMethod.POST,
                    new HttpEntity<>(Map.of("version", version, "policy", policy, "title", "must not overwrite"), admin),
                    JsonNode.class);
            assertThat(saved.getStatusCode()).withFailMessage("Save theme: %s", saved.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(saved.getBody().path("changes").toString()).contains("iam.tenant", tenantA);
            assertThat(jdbcTemplate.queryForObject("select workbench_theme_policy from iam_tenant where id = ?",
                    String.class, tenantA)).contains("#74CE9C", "cool");

            var ordinaryDetail = restTemplate.exchange("/iam.tenant/view/" + tenantA, HttpMethod.GET,
                    new HttpEntity<>(admin), JsonNode.class).getBody();
            assertThat(ordinaryDetail.path("title").asText()).isEqualTo(tenantA);
            assertThat(ordinaryDetail.path("workbenchTitle").asText()).isEqualTo("Brand title");
            assertThat(ordinaryDetail.path("workbenchSubtitle").asText()).isEqualTo("Brand subtitle");
            assertThat(ordinaryDetail.has("workbenchThemePolicy")).isFalse();
            var archiveUpdate = Map.of("version", ordinaryDetail.path("version").asInt(), "title", tenantA,
                    "enabled", true, "workbenchTitle", "Brand changed", "workbenchThemePolicy", "null");
            assertThat(restTemplate.exchange(archive, HttpMethod.POST, new HttpEntity<>(archiveUpdate, admin),
                    JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);

            var policyResponse = restTemplate.exchange(endpoint + "?tenantId=" + tenantB, HttpMethod.GET,
                    new HttpEntity<>(user), JsonNode.class);
            assertThat(policyResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(policyResponse.getBody().path("defaultSkinId").asText()).isEqualTo("dark-graphite");
            assertThat(policyResponse.getBody().path("overrides").path("dark-graphite").path("primary").asText())
                    .isEqualTo("#74CE9C");
            assertThat(policyResponse.getBody().path("overrides").path("dark-graphite").path("surfaceTone").asText())
                    .isEqualTo("cool");
            admin.set(CurrentUserWebFilter.TENANT_HEADER, tenantA);
            assertThat(restTemplate.exchange(endpoint, HttpMethod.GET, new HttpEntity<>(admin), JsonNode.class)
                    .getBody()).isNull();
            admin.remove(CurrentUserWebFilter.TENANT_HEADER);

            String clearPolicy = "{\"version\":%d,\"policy\":null}";
            HttpHeaders adminJson = new HttpHeaders();
            adminJson.putAll(admin);
            adminJson.setContentType(MediaType.APPLICATION_JSON);
            var stale = restTemplate.exchange(settings, HttpMethod.POST, new HttpEntity<>(clearPolicy.formatted(version), adminJson),
                    JsonNode.class);
            assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(stale.getBody().path("code").asText()).isEqualTo(PlatformErrorCodes.CONFLICT_VERSION);
            for (String target : List.of(tenantA, tenantB)) {
                String forbidden = "/iam.tenant/" + target + "/workbench-theme";
                assertThat(restTemplate.exchange(forbidden, HttpMethod.GET, new HttpEntity<>(user),
                        JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(restTemplate.exchange(forbidden, HttpMethod.POST,
                        new HttpEntity<>(Map.of("version", version, "policy", policy), user),
                        JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            }
            assertThat(restTemplate.exchange(endpoint, HttpMethod.GET, new HttpEntity<>(user), JsonNode.class)
                    .getBody()).isEqualTo(policyResponse.getBody());

            int currentVersion = restTemplate.exchange(settings, HttpMethod.GET, new HttpEntity<>(admin),
                    JsonNode.class).getBody().path("version").asInt();
            assertThat(restTemplate.exchange(settings, HttpMethod.POST,
                    new HttpEntity<>(Map.of("version", currentVersion), admin), JsonNode.class).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
            var write = new HttpEntity<>(clearPolicy.formatted(currentVersion), adminJson);
            var first = CompletableFuture.supplyAsync(() ->
                    restTemplate.exchange(settings, HttpMethod.POST, write, JsonNode.class).getStatusCode());
            var second = CompletableFuture.supplyAsync(() ->
                    restTemplate.exchange(settings, HttpMethod.POST, write, JsonNode.class).getStatusCode());
            assertThat(List.of(first.join(), second.join())).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
            assertThat(restTemplate.exchange(endpoint, HttpMethod.GET, new HttpEntity<>(user), JsonNode.class)
                    .getBody()).isNull();

            int clearedVersion = restTemplate.exchange(settings, HttpMethod.GET, new HttpEntity<>(admin),
                    JsonNode.class).getBody().path("version").asInt();
            assertThat(restTemplate.exchange(settings, HttpMethod.POST,
                    new HttpEntity<>(Map.of("version", clearedVersion, "policy", policy), admin),
                    JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.exchange("/iam.tenant/disable/" + tenantA, HttpMethod.POST,
                    new HttpEntity<>(Map.of("version", clearedVersion + 1), admin), JsonNode.class).getStatusCode())
                    .isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.exchange(settings, HttpMethod.GET, new HttpEntity<>(admin), JsonNode.class)
                    .getStatusCode().is4xxClientError()).isTrue();
            assertThat(restTemplate.exchange("/iam.tenant/enable/" + tenantA, HttpMethod.POST,
                    new HttpEntity<>(Map.of("version", clearedVersion + 2), admin), JsonNode.class).getStatusCode())
                    .isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.exchange(settings, HttpMethod.GET, new HttpEntity<>(admin), JsonNode.class)
                    .getBody().path("policy")).isEqualTo(policyResponse.getBody());
        } finally {
            userSessionService.logout(adminToken);
            userSessionService.logout(userToken);
        }
    }

    @Test
    void personalAccessTokenModuleOwnsActionsWithoutPublishingNavigationOrGenericCredentialCrud() {
        String alias = "iam.personal_access_token";
        var catalog = applicationContext.getBean(net.ximatai.muyun.spring.platform.web.StaticModuleDefinitionCatalog.class);
        var definition = catalog.find(alias).orElseThrow();
        assertThat(definition.actions()).extracting(net.ximatai.muyun.spring.platform.module.StaticModuleActionDefinition::actionCode)
                .containsExactlyInAnyOrder("query", "create", "revoke", "delete", "accessTokenCapabilities");
        assertThat(definition.entities()).isEmpty();
        assertThat(definition.modelClass()).isNull();
        assertThat(definition.tenantRequired()).isFalse();
        assertThat(catalog.find("iam.user").orElseThrow().actions())
                .extracting(net.ximatai.muyun.spring.platform.module.StaticModuleActionDefinition::actionCode)
                .doesNotContain("createOwnAccessToken", "listOwnAccessTokens", "revokeOwnAccessToken", "deleteOwnAccessToken");
        assertThat(jdbcTemplate.queryForObject("select count(*) from platform_menu where module_alias = ?", Integer.class, alias)).isZero();
        var mappings = applicationContext.getBean("requestMappingHandlerMapping",
                org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class);
        var endpoints = mappings.getHandlerMethods().entrySet().stream()
                .filter(entry -> net.ximatai.muyun.spring.iam.web.PersonalAccessTokenWebController.class
                        .isAssignableFrom(entry.getValue().getBeanType()))
                .map(entry -> entry.getKey().getMethodsCondition().getMethods().iterator().next().name()
                        + " " + entry.getKey().getPatternValues().iterator().next()).toList();
        assertThat(endpoints).containsExactlyInAnyOrder("GET /iam.auth/access-tokens",
                "GET /iam.auth/access-tokens/capabilities", "POST /iam.auth/access-tokens",
                "POST /iam.auth/access-tokens/{id}/revoke", "DELETE /iam.auth/access-tokens/{id}");
        var grants = applicationContext.getBean(net.ximatai.muyun.spring.iam.role.RoleGrantableActionResolver.class);
        try (var scope = TenantContext.system("verify personal access token module authorization catalog")) {
            assertThat(grants.resolve(List.of(alias))).extracting(net.ximatai.muyun.spring.iam.role.GrantableAction::actionCode)
                    .containsExactly("create");
        }
    }

    @Test
    void personalAccessTokenCreationUsesGrantableActionsWithoutUserManagementAccess() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenant = insertActiveTenant("pat_perm_" + suffix);
        String user = "pat_perm_" + suffix, roleId = "pat_role_" + suffix;
        insertUser(tenant, user, user);
        jdbcTemplate.update("update iam_user set password_status = 'normal' where id = ?", user);
        String session = issueActiveSessionToken(tenant, user, user);
        // A valid browser session remains sufficient even long after the login itself.
        jdbcTemplate.update("update iam_user_session set issued_at = ? where token_hash = ?",
                Timestamp.from(Instant.now().minus(30, ChronoUnit.MINUTES)), tokenHash(session));
        var headers = bearerHeaders(session);
        try {
            var capabilities = restTemplate.exchange("/iam.auth/access-tokens/capabilities", HttpMethod.GET,
                    new HttpEntity<>(headers), JsonNode.class);
            assertThat(capabilities.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(capabilities.getBody().path("canCreate").asBoolean()).isFalse();
            assertThat(restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.POST,
                    new HttpEntity<>(Map.of("name", "denied", "validDays", 90), headers), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            try (var scope = TenantContext.use(tenant)) {
                Role role = new Role(); role.setId(roleId); role.setTitle("Tool credential applicant");
                role.setAssignmentType(RoleAssignmentType.ACCOUNT); role.setRoleKind(RoleKind.STANDARD);
                role.setOwnerScopeType(RoleOwnerScopeType.TENANT); role.setOwnerScopeId(tenant);
                role.setOwnerScopeKey("tenant:" + tenant); role.setSharePolicy(RoleSharePolicy.PRIVATE); role.setEnabled(true);
                roleService.insert(role);
                roleService.grantAction(roleId, "iam.personal_access_token", "create");
                roleService.grantAccountRoleResult(roleId, user, tenant);
            }
            capabilities = restTemplate.exchange("/iam.auth/access-tokens/capabilities", HttpMethod.GET,
                    new HttpEntity<>(headers), JsonNode.class);
            assertThat(capabilities.getBody().path("canCreate").asBoolean()).isTrue();
            String expiredSession = issueActiveSessionToken(tenant, user, user);
            jdbcTemplate.update("update iam_user_session set expires_at = ? where token_hash = ?",
                    Timestamp.from(Instant.now().minusSeconds(1)), tokenHash(expiredSession));
            String revokedSession = issueActiveSessionToken(tenant, user, user);
            jdbcTemplate.update("update iam_user_session set revoked_at = ? where token_hash = ?",
                    Timestamp.from(Instant.now()), tokenHash(revokedSession));
            for (String invalidSession : List.of(expiredSession, revokedSession)) {
                assertThat(restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.POST,
                        new HttpEntity<>(Map.of("name", "invalid session", "validDays", 90), bearerHeaders(invalidSession)), JsonNode.class)
                        .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            }
            var created = restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.POST,
                    new HttpEntity<>(Map.of("name", "tenant tool", "validDays", 90), headers), JsonNode.class);
            assertThat(created.getStatusCode()).withFailMessage("%s", created.getBody()).isEqualTo(HttpStatus.OK);
            String secret = created.getBody().path("token").asText();
            String key = created.getBody().path("accessToken").path("id").asText();
            assertThat(jdbcTemplate.queryForObject("select tenant_id from iam_personal_access_token where id = ?", String.class, key)).isNull();
            assertThat(jdbcTemplate.queryForObject("select operator_type from platform_runtime_audit_record where record_id = ? and action_code = 'create' and module_alias = 'iam.personal_access_token'", String.class, key)).isEqualTo("USER");
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(secret)), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            jdbcTemplate.update("update iam_tenant set enabled = false where id = ?", tenant);
            var unavailable = restTemplate.exchange("/iam.auth/context", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(secret)), JsonNode.class);
            assertThat(unavailable.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(unavailable.getBody().path("code").asText()).isEqualTo("ACCESS_TOKEN_OWNER_UNAVAILABLE");
            jdbcTemplate.update("update iam_tenant set enabled = true where id = ?", tenant);
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(secret)), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            var otherTarget = bearerHeaders(secret); otherTarget.set(CurrentUserWebFilter.TENANT_HEADER, insertActiveTenant("pat_other_" + suffix));
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET,
                    new HttpEntity<>(otherTarget), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            try (var scope = TenantContext.use(tenant)) { roleService.revokeAction(roleId, "iam.personal_access_token", "create"); }
            assertThat(restTemplate.exchange("/iam.auth/access-tokens/capabilities", HttpMethod.GET,
                    new HttpEntity<>(headers), JsonNode.class).getBody().path("canCreate").asBoolean()).isFalse();
            assertThat(restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.POST,
                    new HttpEntity<>(Map.of("name", "denied again", "validDays", 90), headers), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(secret)), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.GET,
                    new HttpEntity<>(headers), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.exchange("/iam.auth/access-tokens/" + key + "/revoke", HttpMethod.POST,
                    new HttpEntity<>(headers), Void.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(secret)), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(restTemplate.exchange("/iam.auth/access-tokens/" + key, HttpMethod.DELETE,
                    new HttpEntity<>(headers), Void.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        } finally { userSessionService.logout(session); }
    }

    @Test
    void personalAccessTokenUsesStandardStaticAndDynamicHttpWithUserAndCredentialAudit() {
        String session = issueSuperAdminSessionToken();
        try {
            String suffix = Long.toUnsignedString(System.nanoTime(), 36);
            String tenantA = insertActiveTenant("pat_a_" + suffix), tenantB = insertActiveTenant("pat_b_" + suffix);
            var management = bearerHeaders(session); management.set(CurrentUserWebFilter.TENANT_HEADER, tenantA);
            var created = restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.POST,
                    new HttpEntity<>(Map.of("name", "USB " + suffix, "validDays", 90), management), JsonNode.class);
            assertThat(created.getStatusCode()).withFailMessage("PAT create: %s", created.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(created.getHeaders().getCacheControl()).isEqualTo("no-store");
            String token = created.getBody().path("token").asText();
            String keyId = created.getBody().path("accessToken").path("id").asText();
            assertThat(token).startsWith("muyun_pat_");
            String tenantUser = "pat_user_" + suffix;
            insertUser(tenantA, tenantUser, tenantUser);
            jdbcTemplate.update("update iam_user set password_status = 'normal' where id = ?", tenantUser);
            assertThat(restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.POST,
                    new HttpEntity<>(Map.of("name", "denied", "validDays", 90),
                            bearerHeaders(issueActiveSessionToken(tenantA, tenantUser, tenantUser))), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            var stored = jdbcTemplate.queryForMap("select user_id, tenant_id, token_hash from iam_personal_access_token where id = ?", keyId);
            assertThat(stored.get("user_id")).isEqualTo(UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID);
            assertThat(stored.get("tenant_id")).isNull();
            assertThat(stored.get("token_hash")).isEqualTo(tokenHash(token));
            management.set(CurrentUserWebFilter.TENANT_HEADER, tenantB);
            var listed = restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.GET, new HttpEntity<>(management), JsonNode.class);
            assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(listed.getBody().toString()).contains(keyId).doesNotContain(token, tokenHash(token), "tokenHash", "tenantId");
            assertThat(restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.POST,
                    new HttpEntity<>(Map.of("name", "forbidden", "validDays", 90), bearerHeaders(token)), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

            String application = "patdyn" + suffix, module = application + ".record";
            installDynamicReferenceTarget(application, module, "target");
            String formUiConfigId = applicationContext.getBean(net.ximatai.muyun.spring.platform.web.ModuleExecutionPlanCatalog.class)
                    .find(module).orElseThrow().formUiConfigId();
            Map<String, Object> dynamicBody = new LinkedHashMap<>();
            dynamicBody.put("values", Map.of("title", "PAT record"));
            if (formUiConfigId != null) dynamicBody.put("uiConfigId", formUiConfigId);
            for (String tenant : List.of(tenantA, tenantB)) {
                var headers = bearerHeaders(token); headers.set(CurrentUserWebFilter.TENANT_HEADER, tenant);
                String trace = "pat-static-" + tenant; headers.set("X-Trace-Id", trace);
                var organization = restTemplate.exchange("/iam.organization/insert", HttpMethod.POST,
                        new HttpEntity<>(Map.of("title", "PAT organization", "code", "pat_" + suffix), headers), JsonNode.class);
                assertThat(organization.getStatusCode()).withFailMessage("PAT static: %s", organization.getBody()).isEqualTo(HttpStatus.CREATED);
                assertThat(jdbcTemplate.queryForObject("select count(*) from muyun_log.business_log_event where authentication_credential_id = ? and tenant_id = ? and module_alias = 'iam.organization' and action_code = 'create'",
                        Integer.class, keyId, tenant)).isPositive();
                var saved = restTemplate.exchange("/" + module + "/insert", HttpMethod.POST,
                        new HttpEntity<>(dynamicBody, headers), JsonNode.class);
                assertThat(saved.getStatusCode()).withFailMessage("PAT dynamic: %s", saved.getBody()).isEqualTo(HttpStatus.CREATED);
                assertThat(jdbcTemplate.queryForObject("select count(*) from platform_runtime_audit_record where authentication_credential_id = ? and tenant_id = ? and operator_id = ? and module_alias = ?",
                        Integer.class, keyId, tenant, UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID, module)).isPositive();
            }
            var denied = bearerHeaders(token); denied.set(CurrentUserWebFilter.TENANT_HEADER, "missing-pat-tenant");
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET, new HttpEntity<>(denied), JsonNode.class)
                    .getBody().path("code").asText()).isEqualTo("TENANT_ACCESS_DENIED");
            var activeDelete = restTemplate.exchange("/iam.auth/access-tokens/" + keyId, HttpMethod.DELETE,
                    new HttpEntity<>(management), JsonNode.class);
            assertThat(activeDelete.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(activeDelete.getBody().path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(restTemplate.exchange("/iam.auth/access-tokens/" + keyId, HttpMethod.DELETE,
                    new HttpEntity<>(bearerHeaders(token)), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            var revoke = restTemplate.exchange("/iam.auth/access-tokens/" + keyId + "/revoke", HttpMethod.POST,
                    new HttpEntity<>(management), String.class);
            assertThat(revoke.getStatusCode()).isEqualTo(HttpStatus.OK);
            var rejected = restTemplate.exchange("/iam.auth/context", HttpMethod.GET, new HttpEntity<>(bearerHeaders(token)), JsonNode.class);
            assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(rejected.getBody().path("code").asText()).isEqualTo("ACCESS_TOKEN_REVOKED");
            var deleted = restTemplate.exchange("/iam.auth/access-tokens/" + keyId, HttpMethod.DELETE,
                    new HttpEntity<>(management), Void.class);
            assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(deleted.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(jdbcTemplate.queryForObject("select deleted from iam_personal_access_token where id = ?", Boolean.class, keyId)).isTrue();
            assertThat(restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.GET, new HttpEntity<>(management), JsonNode.class)
                    .getBody().toString()).doesNotContain(keyId);
            assertThat(restTemplate.exchange("/iam.auth/access-tokens/" + keyId, HttpMethod.DELETE,
                    new HttpEntity<>(management), Void.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(token)), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(jdbcTemplate.queryForList("select action_code from platform_runtime_audit_record where record_id = ? and module_alias = 'iam.personal_access_token' and entity_alias = 'personal_access_token'", String.class, keyId))
                    .contains("create", "revoke", "delete");
            assertThat(jdbcTemplate.queryForObject("select count(*) from platform_runtime_audit_record where payload_text like ?", Integer.class, "%" + token + "%")).isZero();
        } finally { userSessionService.logout(session); }
    }

    @Test
    void personalAccessTokenExpiryAndAccountLifecycleStayIndependentOfBrowserSession() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        for (String operation : List.of("disable", "delete", "reset")) {
            String username = "pat_owner_" + operation + suffix;
            String userId = createPlatformUser(username, "OwnerPassword123!");
            // Test account starts in normal password state, matching an administrator who completed setup.
            jdbcTemplate.update("update iam_user set password_status = 'normal' where id = ?", userId);
            String session = userSessionService.login(null, username, "OwnerPassword123!").token();
            var created = restTemplate.exchange("/iam.auth/access-tokens", HttpMethod.POST,
                    new HttpEntity<>(Map.of("name", "lifecycle", "validDays", 1), bearerHeaders(session)), JsonNode.class);
            assertThat(created.getStatusCode()).withFailMessage("PAT lifecycle create: %s", created.getBody()).isEqualTo(HttpStatus.OK);
            String token = created.getBody().path("token").asText(), id = created.getBody().path("accessToken").path("id").asText();
            String outsiderSession = issueSuperAdminSessionToken();
            var outsider = bearerHeaders(outsiderSession);
            // Another administrator cannot revoke this owner's credential by guessing its ID.
            try {
                restTemplate.exchange("/iam.auth/access-tokens/" + id + "/revoke", HttpMethod.POST, new HttpEntity<>(outsider), String.class);
            } finally { userSessionService.logout(outsiderSession); }
            assertThat(jdbcTemplate.queryForObject("select revoked_at is null from iam_personal_access_token where id = ?", Boolean.class, id)).isTrue();
            jdbcTemplate.update("update iam_personal_access_token set expires_at = ? where id = ?", Timestamp.from(Instant.now().minusSeconds(1)), id);
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET, new HttpEntity<>(bearerHeaders(token)), JsonNode.class)
                    .getBody().path("code").asText()).isEqualTo("ACCESS_TOKEN_EXPIRED");
            jdbcTemplate.update("update iam_personal_access_token set expires_at = ? where id = ?", Timestamp.from(Instant.now().plusSeconds(3600)), id);
            if (operation.equals("disable")) {
                assertThat(changeOwnPassword(session, "OwnerPassword123!").getStatusCode()).isEqualTo(HttpStatus.OK);
            }
            userSessionService.logout(session);
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET, new HttpEntity<>(bearerHeaders(token)), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.OK);
            try (var scope = TenantContext.system("PAT lifecycle contract");
                 var actor = CurrentUserContext.use(CurrentUser.systemUser(UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID, "admin"))) {
                if (operation.equals("disable")) { userAccountService.disable(userId); userAccountService.enable(userId); }
                else if (operation.equals("delete")) {
                    userAccountService.delete(userId);
                    // Recovery must not revive the credential, even without an attempted use while deleted.
                    jdbcTemplate.update("update iam_user set deleted = false where id = ?", userId);
                } else userAccountService.resetPassword(userId);
            }
            assertThat(jdbcTemplate.queryForObject("select revoked_at is not null from iam_personal_access_token where id = ?", Boolean.class, id)).isTrue();
            assertThat(restTemplate.exchange("/iam.auth/context", HttpMethod.GET, new HttpEntity<>(bearerHeaders(token)), JsonNode.class)
                    .getBody().path("code").asText()).isEqualTo("ACCESS_TOKEN_REVOKED");
        }
    }

    @Test
    void registersBothModuleActionJobScopesAndTheirManagementPages() {
        assertThat(jobRegistry.contains(net.ximatai.muyun.spring.platform.job.ModuleActionJob.TENANT_TYPE)).isTrue();
        assertThat(jobRegistry.contains(net.ximatai.muyun.spring.platform.job.ModuleActionJob.PLATFORM_TYPE)).isTrue();
        assertThat(staticModuleDefinitionCatalog.find("platform.scheduled_action_plan")).isPresent();
        assertThat(staticModuleDefinitionCatalog.find("platform.system_action_whitelist")).isPresent();
    }

    @Autowired
    private UserSessionService userSessionService;

    @Autowired
    private UserSessionDao userSessionDao;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StaticRecordReadProjectionService staticRecordReadProjectionService;

    @Autowired
    private StaticAbilityCatalog staticAbilityCatalog;

    @Autowired
    private StaticModuleDefinitionCatalog staticModuleDefinitionCatalog;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private RoleService roleService;

    @Autowired
    private ApplicationService applicationService;

    @Autowired
    private PlatformModuleService moduleService;

    @Autowired
    private ModuleMetadataOrchestrationService metadataOrchestrationService;

    @Autowired
    private MetadataRelationChangeSetPreviewService metadataChangeSetPreviewService;

    @Autowired
    private MetadataRelationChangeSetApplyService metadataChangeSetApplyService;

    @Autowired
    private ModuleMetadataRelationService moduleMetadataRelationService;

    @Autowired
    private ModuleActionContributionRegistrar moduleActionRegistrar;

    @Autowired
    private PlatformDynamicRuntimeRefreshService dynamicRuntimeRefreshService;

    @Autowired
    private DynamicRecordService dynamicRecordService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private PlatformPageDefinitionService pageDefinitionService;

    @Autowired
    private PlatformPresentationVariantService presentationVariantService;

    @Autowired
    private PlatformPresentationRevisionService presentationRevisionService;

    @Autowired
    private PlatformPresentationRevisionPublishService presentationRevisionPublishService;

    @Autowired
    private EmployeeService employeeService;

    @Autowired
    private TenantService tenantService;

    @Autowired
    private TenantApplicationService tenantApplicationService;

    @Autowired
    private DictionaryCategoryService dictionaryCategoryService;

    @Autowired
    private StaticDeletionRecoveryResourceResolver staticDeletionRecoveryResourceResolver;

    @Autowired
    private RecycleBinFacade recycleBinFacade;

    @Autowired
    private RegisteredWebEndpointCatalog registeredWebEndpointCatalog;

    @Autowired
    private ApplicationContext applicationContext;

    private TestRestTemplate restTemplate;

    @LocalServerPort
    private int port;

    @BeforeEach
    void setUpRestTemplate() {
        restTemplate = new TestRestTemplate(new RestTemplateBuilder()
                .rootUri("http://localhost:" + port + "/api"));
    }

    private static Path createRuntimeLogDirectory() {
        try {
            return Files.createTempDirectory("muyun-runtime-log-it-");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("failed to create runtime log integration-test directory", ex);
        }
    }

    @AfterAll
    static void deleteRuntimeLogDirectory() throws java.io.IOException {
        try (Stream<Path> files = Files.walk(RUNTIME_LOG_DIRECTORY)) {
            files.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (java.io.IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });
        } catch (UncheckedIOException ex) {
            throw ex.getCause();
        }
    }

    @DynamicPropertySource
    static void applicationProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", postgres::getDriverClassName);
        registry.add("muyun.database.repository-schema-mode", () -> "ENSURE");
        registry.add("muyun.platform.runtime-log.directory", () -> RUNTIME_LOG_DIRECTORY.toString());
        registry.add("logging.file.name", () -> RUNTIME_LOG_DIRECTORY.resolve("application.log").toString());
    }

    @Test
    void requiresLoginForUndeclaredEndpointsAndKeepsTheAnonymousSurfaceExplicit() {
        var denied = restTemplate.getForEntity("/platform.menu/mine", JsonNode.class);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(denied.getBody().path("code").asText()).isEqualTo("AUTH_REQUIRED");

        var mappings = applicationContext.getBean("requestMappingHandlerMapping",
                org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class);
        var anonymousPaths = mappings.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue().hasMethodAnnotation(
                        net.ximatai.muyun.spring.common.platform.AnonymousEndpoint.class))
                .flatMap(entry -> entry.getKey().getPatternValues().stream())
                .collect(java.util.stream.Collectors.toSet());
        // Adding an anonymous endpoint is a security decision; extend this list deliberately.
        assertThat(anonymousPaths).containsExactlyInAnyOrder(
                "/iam.auth/login", "/iam.auth/logout", "/platform.localization/catalog");
    }

    @Test
    void exposesDeploymentLanguagesBeforeLoginAndBindsTheEffectiveRequestLanguage() {
        var headers = new org.springframework.http.HttpHeaders();
        headers.set("Accept-Language", "en-US");
        var response = restTemplate.exchange("/platform.localization/catalog", org.springframework.http.HttpMethod.GET,
                new org.springframework.http.HttpEntity<>(headers), JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getFirst("Content-Language")).isEqualTo("en");
        assertThat(response.getHeaders().getVary()).contains("Accept-Language");
        assertThat(response.getBody().path("defaultTag").asText()).isEqualTo("zh-CN");
        assertThat(response.getBody().path("languages").toString()).contains("English", "简体中文");
    }

    @Test
    void tenantAdministratorCreatesOrganizationWithoutOpeningPlatformApplication() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenantId;
        String operatorId = "org_admin_" + suffix;
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("org-fixture", "Fixture"));
             var system = TenantContext.system("organization provisioning regression fixture")) {
            tenantId = insertActiveTenant("org_seed_" + suffix);
            insertUser(tenantId, operatorId, operatorId);
            jdbcTemplate.update("update iam_user set password_status = ? where id = ?", "NORMAL", operatorId);
            applicationContext.getBean(net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner.class)
                    .grantTenantAdminRoleToUser(tenantId, operatorId);
            assertThat(tenantApplicationService.isApplicationOpened(tenantId, "iam")).isTrue();
            assertThat(tenantApplicationService.isApplicationOpened(tenantId, "platform")).isFalse();
        }

        HttpHeaders headers = bearerHeaders(issueActiveSessionToken(tenantId, operatorId, operatorId));
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> created = restTemplate.exchange("/iam.organization/insert", HttpMethod.POST,
                new HttpEntity<>(Map.of("code", "PILOT", "title", "Pilot organization"), headers), JsonNode.class);
        assertThat(created.getStatusCode()).withFailMessage("organization creation: %s", created.getBody())
                .isEqualTo(HttpStatus.CREATED);
        String organizationId = jdbcTemplate.queryForObject(
                "select id from iam_organization where tenant_id = ? and code = ? and not deleted",
                String.class, tenantId, "PILOT");
        assertThat(jdbcTemplate.queryForObject("select created_by from iam_organization where id = ?",
                String.class, organizationId)).isEqualTo(operatorId);

        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("org-inspector", "Inspector"));
             var tenant = TenantContext.use(tenantId)) {
            var role = roleService.select(net.ximatai.muyun.spring.iam.role.DefaultOrganizationRoleProvisioner
                    .organizationAdminRoleId(tenantId, organizationId));
            assertThat(role).isNotNull();
            var source = roleService.recordTextSources(role).get("title");
            assertThat(applicationContext.getBean(net.ximatai.muyun.spring.common.i18n.TextResolver.class)
                    .resolve(source, Map.of(), "en").text()).isEqualTo("Organization administrator");
            assertThat(tenantApplicationService.isApplicationOpened(tenantId, "platform")).isFalse();
        }
        ResponseEntity<JsonNode> platformQuery = restTemplate.exchange("/platform.module/query", HttpMethod.POST,
                new HttpEntity<>(Map.of("page", Map.of("pageNum", 1, "pageSize", 1)), headers), JsonNode.class);
        assertThat(platformQuery.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void publishesTenantAndOrganizationPresetLabelsWithoutChangingRecordsOrMaintainedTranslations() {
        var translations = applicationContext.getBean(net.ximatai.muyun.spring.platform.localization.ConfigurationTranslationService.class);
        var seeds = applicationContext.getBean(net.ximatai.muyun.spring.platform.localization.ConfiguredTextSeedService.class);
        var texts = applicationContext.getBean(net.ximatai.muyun.spring.common.i18n.TextResolver.class);
        var schemes = applicationContext.getBean(net.ximatai.muyun.spring.platform.menu.MenuSchemeService.class);
        var organizations = applicationContext.getBean(OrganizationService.class);
        String tenantId = "english_role_preset_it";
        try (var user = CurrentUserContext.use(CurrentUser.systemUser("role-preset-test", "role-preset-test"));
             var scope = TenantContext.system("official tenant and role translation integration test")) {
            Tenant tenant = new Tenant(); tenant.setAlias(tenantId); tenant.setTitle("Preset tenant"); tenant.setEnabled(true);
            tenantService.insert(tenant);
            net.ximatai.muyun.spring.platform.menu.MenuScheme scheme;
            net.ximatai.muyun.spring.iam.role.Role role;
            try (var tenantScope = TenantContext.use(tenantId)) {
                scheme = schemes.select(net.ximatai.muyun.spring.platform.menu.DefaultTenantMenuProvisioner.tenantAdminSchemeId(tenantId));
                role = roleService.select(net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner.tenantAdminRoleId(tenantId));
                var organization = new Organization(); organization.setCode("EN_PRESET"); organization.setTitle("Preset organization");
                organizations.insert(organization);
                var orgRole = roleService.select(net.ximatai.muyun.spring.iam.role.DefaultOrganizationRoleProvisioner.organizationAdminRoleId(tenantId, organization.getId()));
                var orgSources = roleService.recordTextSources(orgRole);
                assertThat(texts.resolve(orgSources.get("title"), java.util.Map.of(), "en").text()).isEqualTo("Organization administrator");
                assertThat(texts.resolve(orgSources.get("description"), java.util.Map.of(), "en").text()).startsWith("Built-in administrator role");
                assertThat(orgRole.getTitle()).isEqualTo("机构管理员");
            }
            var schemeSource = schemes.recordTextSources(scheme).get("title");
            var roleSources = roleService.recordTextSources(role);
            assertThat(texts.resolve(schemeSource, java.util.Map.of(), "en").text()).isEqualTo("Tenant administration");
            assertThat(texts.resolve(roleSources.get("title"), java.util.Map.of(), "en").text()).isEqualTo("Tenant administrator");
            assertThat(texts.resolve(roleSources.get("description"), java.util.Map.of(), "en").text()).startsWith("Built-in administrator role");
            assertThat(scheme.getTitle()).isEqualTo("租户管理");
            assertThat(role.getTitle()).isEqualTo("租户管理员");
            assertThat(role.getSystemPurpose()).isEqualTo(net.ximatai.muyun.spring.iam.role.RoleSystemPurpose.TENANT_ADMIN);
            for (var source : java.util.List.of(schemeSource, roleSources.get("title"), roleSources.get("description"))) {
                String module = source == schemeSource ? "platform.menu_scheme" : "iam.role";
                var row = translations.published(java.util.List.of(source)).getFirst();
                var originalEnglish = texts.resolve(source, java.util.Map.of(), "en").text();
                var draft = translations.saveDraft(module, source.sourceId(), source.sourceVersion(), "en", "Maintained " + module, row.getVersion());
                tenantService.provisionTenant(tenantId);
                assertThat(translations.select(row.getId()).getDraftText()).isEqualTo("Maintained " + module);
                assertThat(texts.resolve(source, java.util.Map.of(), "en").text()).isEqualTo(originalEnglish);
                translations.publish(row.getId(), source.sourceVersion(), draft.getVersion());
                seeds.seedTenant(tenantId);
                assertThat(texts.resolve(source, java.util.Map.of(), "en").text()).isEqualTo("Maintained " + module);
            }
            try (var tenantScope = TenantContext.use(tenantId)) {
                var manual = new net.ximatai.muyun.spring.iam.role.Role(); manual.setTitle("租户管理员");
                manual.setAssignmentType(net.ximatai.muyun.spring.iam.role.RoleAssignmentType.EMPLOYMENT);
                roleService.insert(manual);
                var customScheme = new net.ximatai.muyun.spring.platform.menu.MenuScheme();
                customScheme.setAlias("manual_english"); customScheme.setTitle("租户管理"); customScheme.setEnabled(true);
                schemes.insert(customScheme);
                seeds.seedTenant(tenantId);
                assertThat(translations.published(roleService.recordTextSources(manual).values())).isEmpty();
                assertThat(translations.published(schemes.recordTextSources(customScheme).values())).isEmpty();
                scheme.setTitle("User-managed navigation"); schemes.update(scheme);
                seeds.seedTenant(tenantId);
                var renamed = schemes.recordTextSources(scheme).get("title");
                assertThat(texts.resolve(renamed, java.util.Map.of(), "en").text()).isEqualTo("User-managed navigation");
                assertThat(renamed.sourceVersion()).isNotEqualTo(schemeSource.sourceVersion());
            }
            Tenant other = new Tenant(); other.setAlias("english_role_other_it"); other.setTitle("Other preset tenant"); other.setEnabled(true);
            tenantService.insert(other);
            try (var tenantScope = TenantContext.use(other.getId())) {
                var otherRole = roleService.select(net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner.tenantAdminRoleId(other.getId()));
                var otherSource = roleService.recordTextSources(otherRole).get("title");
                assertThat(otherSource.sourceId()).isNotEqualTo(roleSources.get("title").sourceId());
                assertThat(texts.resolve(otherSource, java.util.Map.of(), "en").text()).isEqualTo("Tenant administrator");
            }
        }
    }

    @Test
    void publishesOfficialConfigurationLabelsAndSeedsNewTenantMenuCopiesWithoutOverwritingMaintenance() {
        var translations = applicationContext.getBean(net.ximatai.muyun.spring.platform.localization.ConfigurationTranslationService.class);
        var texts = applicationContext.getBean(net.ximatai.muyun.spring.common.i18n.TextResolver.class);
        var menus = applicationContext.getBean(net.ximatai.muyun.spring.platform.menu.MenuService.class);
        String tenantId = "english_preset_it";
        try (var user = CurrentUserContext.use(CurrentUser.systemUser("preset-test", "preset-test"));
             var scope = TenantContext.system("official configuration translations integration test")) {
            var menu = menus.select("platform.menu.module.iam.user");
            var original = net.ximatai.muyun.spring.platform.localization.ConfigurationTextSources.menuTitle(menu.getId(), menu.getTitle());
            assertThat(texts.resolve(original, java.util.Map.of(), "en").text()).isEqualTo("Users");
            Tenant tenant = new Tenant(); tenant.setAlias(tenantId); tenant.setTitle("English acceptance tenant"); tenant.setEnabled(true);
            tenantService.insert(tenant);
            String copyId = net.ximatai.muyun.spring.platform.menu.DefaultTenantMenuProvisioner.tenantMenuId(tenantId, menu.getId());
            net.ximatai.muyun.spring.platform.menu.Menu copy;
            try (var tenantScope = TenantContext.use(tenantId)) { copy = menus.select(copyId); }
            assertThat(copy).isNotNull();
            var target = net.ximatai.muyun.spring.platform.localization.ConfigurationTextSources.menuTitle(copyId, copy.getTitle());
            assertThat(target.sourceId()).isNotEqualTo(original.sourceId());
            assertThat(texts.resolve(target, java.util.Map.of(), "en").text()).isEqualTo("Users");
            var row = translations.published(java.util.List.of(target)).getFirst();
            tenantService.provisionTenant(tenantId);
            assertThat(translations.published(java.util.List.of(target)).getFirst().getVersion()).isEqualTo(row.getVersion());
            var draft = translations.saveDraft("platform.menu", target.sourceId(), target.sourceVersion(), "en", "Maintained users", row.getVersion());
            tenantService.provisionTenant(tenantId);
            assertThat(translations.select(row.getId()).getDraftText()).isEqualTo("Maintained users");
            assertThat(texts.resolve(target, java.util.Map.of(), "en").text()).isEqualTo("Users");
            translations.publish(row.getId(), target.sourceVersion(), draft.getVersion());
            tenantService.provisionTenant(tenantId);
            assertThat(texts.resolve(target, java.util.Map.of(), "en").text()).isEqualTo("Maintained users");
        }
        String token = issueSuperAdminSessionToken();
        try {
            var headers = bearerHeaders(token); headers.set("Accept-Language", "en");
            var response = restTemplate.exchange("/platform.menu/mine", org.springframework.http.HttpMethod.GET,
                    new org.springframework.http.HttpEntity<>(headers), JsonNode.class);
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody().toString()).contains("Platform administration", "Users", "titleText");
        } finally { userSessionService.logout(token); }
    }

    @Test
    void actualWorkflowRejectionsKeepTheirStatusIdentityAndTraceAcrossLanguagesWithoutWritingTasks() {
        String token = issueSuperAdminSessionToken();
        long count = jdbcTemplate.queryForObject("select count(*) from platform_workflow_task", Long.class);
        try {
            for (String tag : List.of("en", "zh-CN", "en")) {
                var headers = bearerHeaders(token);
                headers.set("Accept-Language", tag);
                headers.set("X-MuYun-Trace-Id", "workflow-rejection-http");
                var response = restTemplate.exchange("/workflow/runtime/task/missing-rejection-probe/actions/revokeApprove",
                        HttpMethod.POST, new HttpEntity<>(Map.of("reason", "Literal 中文 {value}"), headers), JsonNode.class);
                assertThat(response.getStatusCode().value()).isEqualTo(400);
                var error = response.getBody();
                assertThat(error.path("code").asText()).isEqualTo("VALIDATION_FAILED");
                assertThat(error.path("status").asInt()).isEqualTo(400);
                assertThat(error.path("traceId").asText()).isEqualTo("workflow-rejection-http");
                assertThat(error.at("/textSource/sourceKind").asText()).isEqualTo("CODE");
                assertThat(error.path("message").asText()).isEqualTo(tag.equals("en")
                        ? "Approval task not found: missing-rejection-probe"
                        : "审批任务不存在：missing-rejection-probe");
                assertThat(error.at("/messageText/languages/en/text").asText())
                        .isEqualTo("Approval task not found: missing-rejection-probe");
                assertThat(error.path("messageArgs").path("value1").asText()).isEqualTo("missing-rejection-probe");
                assertThat(response.getHeaders().getFirst("Content-Language")).isEqualTo(tag);
            }
            assertThat(jdbcTemplate.queryForObject("select count(*) from platform_workflow_task", Long.class)).isEqualTo(count);
        } finally {
            userSessionService.logout(token);
        }
    }

    @Test
    void rejectedConfigurationSavesKeepTheStoredOriginalAndVersionAcrossLanguages() {
        String token = issueSuperAdminSessionToken();
        var fields = applicationContext.getBean(FieldSpecService.class);
        net.ximatai.muyun.spring.platform.metadata.FieldSpec original;
        try (var scope = TenantContext.system("configuration rejection baseline")) {
            original = fields.select("string");
        }
        try {
            var headers = bearerHeaders(token);
            var record = restTemplate.exchange("/platform.field_spec/view/string", HttpMethod.GET,
                    new HttpEntity<>(headers), JsonNode.class).getBody().deepCopy();
            var draft = (com.fasterxml.jackson.databind.node.ObjectNode) record;
            draft.put("title", "Unsaved 中文 {value1}");
            draft.putArray("uiControlAliases").add("select");
            for (String tag : List.of("en", "zh-CN", "en")) {
                headers.set("Accept-Language", tag);
                headers.set("X-MuYun-Trace-Id", "configuration-rejection-http");
                var response = restTemplate.exchange("/platform.field_spec/update/string", HttpMethod.POST,
                        new HttpEntity<>(draft, headers), JsonNode.class);
                assertThat(response.getStatusCode().value()).isEqualTo(400);
                var error = response.getBody();
                assertThat(error.path("code").asText()).isEqualTo("VALIDATION_FAILED");
                assertThat(error.path("traceId").asText()).isEqualTo("configuration-rejection-http");
                assertThat(error.path("message").asText()).isEqualTo(tag.equals("en")
                        ? "Default UI type must be included in allowed UI types: text"
                        : "默认界面控件必须包含在允许使用的控件中：text");
                assertThat(error.path("messageArgs").path("value1").asText()).isEqualTo("text");
                assertThat(error.at("/messageText/languages/en/text").asText())
                        .isEqualTo("Default UI type must be included in allowed UI types: text");
                assertThat(response.getHeaders().getFirst("Content-Language")).isEqualTo(tag);
                assertThat(draft.path("title").asText()).isEqualTo("Unsaved 中文 {value1}");
                try (var scope = TenantContext.system("configuration rejection persistence")) {
                    var stored = fields.select("string");
                    assertThat(stored.getVersion()).isEqualTo(original.getVersion());
                    assertThat(stored.getTitle()).isEqualTo(original.getTitle());
                    assertThat(stored.getUiControlAliases()).isEqualTo(original.getUiControlAliases());
                }
            }
        } finally { userSessionService.logout(token); }
    }

    @Test
    void actualStaticDetailDeliversDeclaredSummariesAndTheirTranslationsWithoutChangingStorage() {
        String token = issueSuperAdminSessionToken();
        var fields = applicationContext.getBean(FieldSpecService.class);
        var controls = applicationContext.getBean(FieldUiControlService.class);
        try {
            String originalTitle;
            Integer version;
            try (var scope = TenantContext.system("static summary source snapshot")) {
                originalTitle = controls.select("text").getTitle();
                version = fields.select("string").getVersion();
            }
            for (String language : List.of("en", "zh-CN", "en")) {
                var headers = bearerHeaders(token);
                headers.set("Accept-Language", language);
                var response = restTemplate.exchange("/platform.field_spec/view/string", HttpMethod.GET,
                        new HttpEntity<>(headers), JsonNode.class);
                assertThat(response.getStatusCode().value()).isEqualTo(200);
                var body = response.getBody();
                assertThat(body.path("defaultUiControlAlias").asText()).isEqualTo("text");
                assertThat(body.at("/defaultUiControlSummary/id").asText()).isEqualTo("text");
                assertThat(body.at("/defaultUiControlSummary/title").asText()).isEqualTo(originalTitle);
                assertThat(body.at("/defaultUiControlSummary/$texts/title/languages/en/text").asText()).isEqualTo("Text input");
                assertThat(body.path("version").asInt()).isEqualTo(version);
            }
            try (var scope = TenantContext.system("static summary storage snapshot")) {
                assertThat(fields.getDao().query(Criteria.of().eq("id", "string"), ALL).getFirst().getDefaultUiControlSummary()).isNull();
                assertThat(fields.select("string").getDefaultUiControlAlias()).isEqualTo("text");
                assertThat(controls.select("text").getTitle()).isEqualTo(originalTitle);
            }
        } finally {
            userSessionService.logout(token);
        }
    }

    @Test
    void projectsPublishedConfigurationSourcesForDeclaredReferenceSummaries() {
        var fields = applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.FieldSpecService.class);
        var texts = applicationContext.getBean(net.ximatai.muyun.spring.platform.web.RecordTextPresentationService.class);
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(new org.springframework.mock.web.MockHttpServletRequest()));
        try (var system = CurrentUserContext.use(CurrentUser.systemUser("reference-text-test", "Reference text test"));
             var scope = TenantContext.system("configuration reference text contract")) {
            var controls = applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.FieldUiControlService.class);
            var record = fields.select("string");
            var summary = new java.util.LinkedHashMap<String, Object>(controls.projections(List.of("text"), List.of("title", "alias")).get("text"));
            summary.put("id", "text");
            record.setDefaultUiControlSummary(summary);
            texts.transformRecord(fields, record, net.ximatai.muyun.spring.ability.output.RecordOutputContext.view());
            var raw = mapper.valueToTree(record);
            var projected = mapper.valueToTree(texts.projectCaptured(record));
            assertThat(projected.at("/defaultUiControlSummary/id").asText()).isEqualTo("text");
            assertThat(projected.at("/defaultUiControlSummary/title").asText()).isEqualTo(raw.at("/defaultUiControlSummary/title").asText());
            assertThat(projected.at("/defaultUiControlSummary/$texts/title/languages/en/text").asText()).isEqualTo("Text input");
            assertThat(raw.at("/defaultUiControlSummary/$texts").isMissingNode()).isTrue();
        } finally { org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes(); }
    }

    @Test
    void dynamicReferenceEnvelopesUsePublishedTargetSourcesWithoutChangingStoredTitles() {
        var texts = applicationContext.getBean(RecordTextPresentationService.class);
        var fields = applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.FieldUiControlService.class);
        var entity = new EntityDefinition("entry", "english_reference_contract", "Entry",
                List.of(FieldDefinition.string("control", "Control")));
        var module = net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinition.builder("test.entry", "Entries")
                .entities(List.of(entity)).references(List.of(new net.ximatai.muyun.spring.dynamic.metadata.EntityReferenceDefinition(
                        "entry", "control", "platform.field_ui_control",
                        net.ximatai.muyun.spring.ability.reference.ReferenceCardinality.ONE,
                        List.of(new net.ximatai.muyun.spring.ability.reference.ReferenceProjection("title", "controlTitle")),
                        null, null, null, null, Set.of(), List.of(), List.of(), null,
                        net.ximatai.muyun.spring.ability.reference.ReferenceTenantScope.GLOBAL))).build();
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(new org.springframework.mock.web.MockHttpServletRequest()));
        try (var user = CurrentUserContext.use(CurrentUser.systemUser("dynamic-reference-test", "Dynamic reference test"));
             var scope = TenantContext.system("dynamic reference configuration contract")) {
            String original = fields.select("text").getTitle();
            var record = new DynamicRecord(entity); record.setId("owner"); record.setTenantId("tenant-a");
            record.setValue("control", "text"); record.putProjectedValue("controlTitle", original);
            texts.captureDynamicReferences(module, List.of(record));
            var wire = java.util.Map.of("id", "owner", "version", 3, "values", record.getValues(), "children", java.util.Map.of());
            var output = mapper.valueToTree(texts.projectCaptured(wire));
            assertThat(output.at("/$texts/controlTitle/languages/en/text").asText()).isEqualTo("Text input");
            assertThat(output.at("/values/controlTitle").asText()).isEqualTo(original);
            assertThat(output.at("/values/control").asText()).isEqualTo("text");
            assertThat(fields.select("text").getTitle()).isEqualTo(original);
            assertThat(mapper.valueToTree(wire).path("$texts").isMissingNode()).isTrue();
        } finally { org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes(); }
    }

    @Test
    void keepsReferenceSummaryTranslationsWhenTheSourceReferenceIsInternalOnly() {
        var definition = StaticModuleDefinition.builder("platform", "platform.field_spec", "Field specifications")
                .capabilities(Set.of(EntityCapability.CRUD))
                .entities(List.of(new EntityDefinition("field_spec", "platform_field_spec", "Field specification",
                        List.of(FieldDefinition.string("defaultUiControlAlias", "Default control").column("default_ui_control_alias")))))
                .uiDefinition(ModuleUiDefinition.builder("platform.field_spec")
                        .page(PageTemplates.listDetailCard(page -> page.list(list -> list.fields(values -> values.field("defaultUiControlAlias")))
                                .detail(detail -> detail.display(form -> form.field("defaultUiControlAlias")))))
                        .build())
                .references(List.of(new StaticReferenceDefinition("control", "defaultUiControlAlias", "platform.field_ui_control")))
                .readProjections(List.of(new StaticModuleReadProjectionDefinition(
                        ReferencePath.from(FieldSpec::getDefaultUiControlAlias)
                                .select(FieldUiControl::getTitle), "controlTitle")))
                .modelClass(FieldSpec.class).build();
        var target = StaticModuleDefinition.builder("platform", "platform.field_ui_control", "Controls")
                .entities(List.of(new EntityDefinition("field_ui_control", "platform_field_ui_control", "Control",
                        List.of(FieldDefinition.string("title", "Title")))))
                .modelClass(FieldUiControl.class).build();
        var catalog = new StaticModuleDefinitionCatalog(List.of(definition, target));
        var projection = new StaticRecordReadProjectionService(catalog,
                applicationContext.getBeanProvider(RelationProjectionReadService.class),
                applicationContext.getBeanProvider(OptionSourceRegistry.class),
                new ModuleExecutionPlanCatalog(catalog));
        var texts = applicationContext.getBean(RecordTextPresentationService.class);
        projection.setRecordTextPresentationService(texts);
        var fields = applicationContext.getBean(FieldSpecService.class);
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(new org.springframework.mock.web.MockHttpServletRequest()));
        try (var system = CurrentUserContext.use(CurrentUser.systemUser("summary-only-test", "Summary only test"));
             var scope = TenantContext.system("summary-only SQL contract")) {
            var response = projection.queryExplicitList("platform.field_spec", "summary-only", List.of("controlTitle", "defaultUiControlSummary"),
                    Criteria.of().eq("id", "string"), ALL, fields).orElseThrow();
            var output = mapper.valueToTree(texts.projectCaptured(response));
            assertThat(output.at("/records/0/defaultUiControlAlias").isMissingNode()).isTrue();
            assertThat(output.at("/records/0/defaultUiControlSummary/id").asText()).isEqualTo("text");
            assertThat(output.at("/records/0/defaultUiControlSummary/$texts/title/languages/en/text").asText()).isEqualTo("Text input");
        } finally { org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes(); }
    }

    @Test
    void translatesTheActualConfiguredPasswordPolicyFailureWithoutChangingItsMachineCode() {
        var policies = applicationContext.getBean(net.ximatai.muyun.spring.iam.user.PasswordPolicyRuleService.class);
        var texts = applicationContext.getBean(net.ximatai.muyun.spring.common.i18n.TextResolver.class);
        try (var scope = TenantContext.system("configured password policy localization test")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> policies.validatePassword("short"))
                    .isInstanceOfSatisfying(net.ximatai.muyun.spring.ability.action.BusinessException.class, failure -> {
                        assertThat(failure.code()).isEqualTo("iam.user.password-policy-violated");
                        var source = failure.actionMessage().textSource();
                        assertThat(source.sourceKind()).isEqualTo(net.ximatai.muyun.spring.common.i18n.TextReference.SourceKind.CONFIG);
                        assertThat(texts.resolve(source, java.util.Map.of(), "en").text())
                                .isEqualTo("The password must contain at least 6 characters");
                        assertThat(failure.getMessage()).isEqualTo("密码长度不能少于 6 位");
                    });
        }
    }

    @Test
    void deliversConfigurationRecordLabelsWithoutReplacingEditableOriginals() {
        String token = issueSuperAdminSessionToken();
        try {
            var headers = bearerHeaders(token); headers.set("Accept-Language", "en");
            var query = restTemplate.exchange("/platform.field_spec/query", org.springframework.http.HttpMethod.POST,
                    new org.springframework.http.HttpEntity<>(java.util.Map.of(), headers), JsonNode.class);
            assertThat(query.getStatusCode().value()).isEqualTo(200);
            var stringSpec = java.util.stream.StreamSupport.stream(query.getBody().path("records").spliterator(), false)
                    .filter(row -> "string".equals(row.path("alias").asText())).findFirst().orElseThrow();
            assertThat(stringSpec.path("title").asText()).isEqualTo("短文本");
            assertThat(stringSpec.at("/$texts/title/languages/en/text").asText()).isEqualTo("Short text");
            assertThat(stringSpec.at("/$texts/title/source/sourceKind").asText()).isEqualTo("CONFIG");
            var app = restTemplate.exchange("/platform.application/view/platform", org.springframework.http.HttpMethod.GET,
                    new org.springframework.http.HttpEntity<>(headers), JsonNode.class);
            assertThat(app.getStatusCode().value()).isEqualTo(200);
            assertThat(app.getBody().path("title").asText()).isEqualTo("平台能力");
            assertThat(app.getBody().at("/$texts/title/languages/en/text").asText()).isEqualTo("Platform capabilities");
            var policies = restTemplate.exchange("/iam.password_policy_rule/active-global-rules", org.springframework.http.HttpMethod.GET,
                    new org.springframework.http.HttpEntity<>(headers), JsonNode.class);
            assertThat(policies.getStatusCode().value()).isEqualTo(200);
            assertThat(policies.getBody().at("/0/message").asText()).isEqualTo("密码长度不能少于 6 位");
            assertThat(policies.getBody().at("/0/$texts/message/languages/en/text").asText()).isEqualTo("The password must contain at least 6 characters");
        } finally { userSessionService.logout(token); }
    }

    @Test
    void configurationLabelsFollowGlobalReadScopeForTenantUsersAndActualRelationProducers() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenant = insertActiveTenant("label_" + suffix), user = "labeluser_" + suffix;
        insertUser(tenant, user, user);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", user);
        grantTenantScopedEmploymentAction(tenant, user, suffix, "iam.password_policy_rule", PlatformAction.QUERY);
        try (var ignored = TenantContext.use(tenant)) {
            assertThat(roleService.alignedActions("rv_act_role_" + suffix, List.of("iam.password_policy_rule"),
                    List.of(PlatformAction.QUERY.permissionActionCode()))).singleElement().satisfies(grant -> {
                assertThat(grant.getEnabled()).isTrue();
                assertThat(grant.getDataScopePolicy()).isEqualTo(DataScopePolicy.NONE);
            });
        }
        String token = issueActiveSessionToken(tenant, user, user);
        String adminToken = issueSuperAdminSessionToken();
        String childId = "labelchild" + suffix;
        jdbcTemplate.update("insert into platform_field_ui_control_attribute (id, title, field_ui_control_alias, attribute_alias, deleted) values (?, ?, 'text', ?, true)",
                childId, "明细配置名称", childId);
        try {
            var policies = restTemplate.exchange("/iam.password_policy_rule/active-global-rules", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(token)), JsonNode.class);
            assertThat(policies.getStatusCode()).withFailMessage("tenant global read: %s", policies.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(policies.getBody().at("/0/message").asText()).isEqualTo("密码长度不能少于 6 位");
            assertThat(policies.getBody().at("/0/$texts/message/languages/en/text").asText()).isEqualTo("The password must contain at least 6 characters");
            var headers = bearerHeaders(adminToken);
            String control = jdbcTemplate.queryForObject("select id from platform_field_ui_control where alias = 'text'", String.class);
            var properties = restTemplate.exchange("/platform.field_ui_control/view/" + control + "/relations/properties/recycle-bin/query", HttpMethod.POST,
                    new HttpEntity<>(Map.of(), headers), JsonNode.class);
            assertThat(properties.getStatusCode()).withFailMessage("relation read: %s", properties.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(properties.getBody().path("records")).isNotEmpty();
            var child = java.util.stream.StreamSupport.stream(properties.getBody().path("records").spliterator(), false)
                    .filter(row -> childId.equals(row.path("id").asText())).findFirst().orElseThrow();
            assertThat(child.at("/$texts/title/source/sourceId").asText())
                    .isEqualTo("config/record/platform.field_ui_control_property/" + childId + "/title");
            assertThat(child.at("/$texts/title/source/originalText").asText()).isEqualTo("明细配置名称");
        } finally {
            userSessionService.logout(token); userSessionService.logout(adminToken);
            jdbcTemplate.update("delete from platform_field_ui_control_attribute where id = ?", childId);
        }
    }

    @Test
    void retainedConfigurationLabelsKeepTheirOriginalsAndDeletionEnvelope() {
        String id = "labelretained" + Long.toUnsignedString(System.nanoTime(), 36);
        String token = issueSuperAdminSessionToken();
        jdbcTemplate.update("insert into platform_application (id, title, deleted, deleted_at) values (?, ?, true, current_timestamp)", id, "保留的配置名称");
        try {
            var headers = bearerHeaders(token);
            var response = restTemplate.exchange("/platform.application/recycle-bin/query", HttpMethod.POST,
                    new HttpEntity<>(Map.of("conditions", List.of(Map.of("fieldName", "id", "operator", "EQ", "values", List.of(id)))), headers), JsonNode.class);
            assertThat(response.getStatusCode()).withFailMessage("retained read: %s", response.getBody()).isEqualTo(HttpStatus.OK);
            var item = java.util.stream.StreamSupport.stream(response.getBody().path("records").spliterator(), false)
                    .filter(row -> id.equals(row.at("/record/id").asText())).findFirst().orElseThrow();
            assertThat(item.at("/record/title").asText()).isEqualTo("保留的配置名称");
            assertThat(item.at("/record/$texts/title/source/sourceKind").asText()).isEqualTo("CONFIG");
            assertThat(item.at("/record/$texts/title/source/originalText").asText()).isEqualTo("保留的配置名称");
            assertThat(item.has("restorable")).isTrue();
            var detail = restTemplate.exchange("/platform.application/recycle-bin/view/" + id, HttpMethod.GET,
                    new HttpEntity<>(headers), JsonNode.class);
            assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(detail.getBody().at("/$texts/title/source/originalText").asText()).isEqualTo("保留的配置名称");
        } finally { userSessionService.logout(token); jdbcTemplate.update("delete from platform_application where id = ?", id); }
    }

    @Test
    void shouldLoadApplicationContextWithRealDatabase() {
        assertThat(applicationContext.getBean(net.ximatai.muyun.spring.platform.workflow.WorkflowUserTitleResolver.class))
                .isInstanceOf(net.ximatai.muyun.spring.iam.web.workflow.IamWorkflowUserTitleResolver.class);
        assertThat(applicationContext.containsBean("educationApplication")).isFalse();
        assertThat(applicationContext.containsBean("studentService")).isFalse();
        assertThat(applicationContext.containsBean("studentDao")).isFalse();
        assertThat(staticModuleDefinitionCatalog.find("education.student")).isEmpty();
        assertThat(staticModuleDefinitionCatalog.find(EmployeeAccountService.MODULE_ALIAS))
                .get()
                .satisfies(definition -> {
                    assertThat(definition.entryType()).isEqualTo(ModuleEntryType.MODULE);
                    assertThat(definition.entities()).isNotEmpty();
                    assertThat(definition.actions()).isNotEmpty();
                });
        assertThat(registeredWebEndpointCatalog.endpoints().stream()
                .filter(endpoint -> endpoint.definition().moduleAlias().equals(EmployeeAccountService.MODULE_ALIAS)))
                .isEmpty();
        assertThat(registeredWebEndpointCatalog.endpoints().stream()
                .filter(endpoint -> endpoint.definition().moduleAlias().equals("platform.application")))
                .extracting(endpoint -> endpoint.definition().endpointId())
                .contains("platform.application.enable.enable", "platform.application.enable.disable",
                        "platform.application.sort.sort", "platform.application.recycleBin.query",
                        "platform.application.recycleBin.restore");
        assertThat(registeredWebEndpointCatalog.endpoints().stream()
                .filter(endpoint -> endpoint.definition().moduleAlias().equals("platform.application")))
                .filteredOn(endpoint -> !endpoint.definition().abilityCode().equals("controller")
                        && !endpoint.definition().abilityCode().equals("openApi"))
                .allSatisfy(endpoint -> assertThat(endpoint.definition().source())
                        .isEqualTo(ResolvedWebEndpoint.Source.STATIC_ABILITY));
        assertThat(registeredWebEndpointCatalog.endpoints().stream()
                .filter(endpoint -> endpoint.definition().moduleAlias().equals("platform.application")))
                .filteredOn(endpoint -> endpoint.definition().abilityCode().equals("openApi"))
                .allSatisfy(endpoint -> assertThat(endpoint.definition().source())
                        .isEqualTo(ResolvedWebEndpoint.Source.STATIC_EXPLICIT));
        assertThat(registeredWebEndpointCatalog.endpoints().stream()
                .filter(endpoint -> endpoint.definition().moduleAlias().equals("platform.application")))
                .filteredOn(endpoint -> endpoint.definition().abilityCode().equals("controller"))
                .isNotEmpty()
                .allSatisfy(endpoint -> assertThat(endpoint.definition().source())
                        .isEqualTo(ResolvedWebEndpoint.Source.STATIC_EXPLICIT));
        assertThat(registeredWebEndpointCatalog.endpoints().stream()
                .filter(endpoint -> endpoint.definition().moduleAlias().equals("iam.organization"))
                .filter(endpoint -> endpoint.definition().source() == ResolvedWebEndpoint.Source.STATIC_ABILITY))
                .extracting(endpoint -> endpoint.definition().endpointId())
                .contains("iam.organization.enable.enable", "iam.organization.enable.disable",
                        "iam.organization.tree.tree", "iam.organization.tree.subtree",
                        "iam.organization.tree.sort");
        assertThat(registeredWebEndpointCatalog.endpoints().stream()
                .filter(endpoint -> endpoint.definition().moduleAlias().equals("platform.module"))
                .filter(endpoint -> endpoint.definition().source() == ResolvedWebEndpoint.Source.STATIC_ABILITY))
                .extracting(endpoint -> endpoint.definition().endpointId())
                .contains("platform.module.tree.tree", "platform.module.tree.treeQuery",
                        "platform.module.tree.subtree", "platform.module.tree.sort");
        assertThat(registeredWebEndpointCatalog.endpoints().stream()
                .filter(endpoint -> endpoint.definition().abilityCode().startsWith("item.")))
                .extracting(endpoint -> endpoint.definition().executionPolicy().actionCode())
                .contains("item_enable", "item_disable", "item_tree", "item_sort");
        assertThat(registeredWebEndpointCatalog.endpoints().stream()
                .map(endpoint -> endpoint.definition().path()))
                .contains("/platform.measure_unit/categories/enable/{id}",
                        "/platform.measure_unit/categories/{categoryAlias}/units/enable/{id}",
                        "/platform.measure_unit/conversion-rules/enable/{id}");
    }

    @Test
    void shouldWireSingleRequestTenantVerifierIntoDefaultCurrentUserWebFilter() {
        Map<String, RequestTenantVerifier> verifiers = applicationContext.getBeansOfType(RequestTenantVerifier.class);
        Map<String, CurrentUserWebFilter> filters = applicationContext.getBeansOfType(CurrentUserWebFilter.class);

        assertThat(verifiers).hasSize(1);
        assertThat(filters).hasSize(1);
        assertThat(ReflectionTestUtils.getField(filters.values().iterator().next(), "requestTenantVerifier"))
                .isSameAs(verifiers.values().iterator().next());
    }

    @Test
    void shouldSortDictionaryCategoryThroughStandardHttpWithNavigatorScope() {
        DictionaryCategory platform = category("it-sort-platform", "platform", "it_sort_platform", null);
        DictionaryCategory platformNeighbor = category("it-sort-platform-neighbor", "platform", "it_sort_platform_neighbor", null);
        DictionaryCategory iam = category("it-sort-iam", "iam", "it_sort_iam", null);
        PlatformManagedMutationContext.runAsPlatformManaged(() -> {
            dictionaryCategoryService.insert(platform);
            dictionaryCategoryService.insert(platformNeighbor);
            dictionaryCategoryService.insert(iam);
        });

        String token = issueSuperAdminSessionToken();
        HttpHeaders headers = bearerHeaders(token);
        String body = """
                {"previousId":"%s","parentId":"root","scope":{"externalQueryValues":{"applicationAlias":"platform"},"navigatorHostModuleAlias":"platform.dictionary_category","navigatorTargetLevelKey":"category"}}
        """.formatted(platformNeighbor.getId());
        ResponseEntity<JsonNode> sorted = restTemplate.exchange(
                "/platform.dictionary_category/sort/%s".formatted(platform.getId()), HttpMethod.POST,
                new HttpEntity<>(body, headers), JsonNode.class);

        assertThat(sorted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sorted.getBody()).isNotNull();
        assertThat(sorted.getBody().path("data").asInt()).isEqualTo(1);
        assertThat(sorted.getBody().path("changes").toString()).contains("platform.dictionary_category");

        List<String> beforeRejectedMove = dictionaryCategoryService.rootCategories("platform").stream()
                .map(DictionaryCategory::getId).toList();
        assertThat(beforeRejectedMove.indexOf(platform.getId()))
                .isEqualTo(beforeRejectedMove.indexOf(platformNeighbor.getId()) + 1);
        String foreignBody = """
                {"previousId":"%s","parentId":"root","scope":{"externalQueryValues":{"applicationAlias":"platform"},"navigatorHostModuleAlias":"platform.dictionary_category","navigatorTargetLevelKey":"category"}}
                """.formatted(iam.getId());
        ResponseEntity<JsonNode> rejected = restTemplate.exchange(
                "/platform.dictionary_category/sort/%s".formatted(platform.getId()), HttpMethod.POST,
                new HttpEntity<>(foreignBody, headers), JsonNode.class);
        assertThat(rejected.getStatusCode().is4xxClientError()).isTrue();
        assertThat(dictionaryCategoryService.rootCategories("platform").stream()
                .map(DictionaryCategory::getId).toList()).isEqualTo(beforeRejectedMove);

        String foreignParentBody = """
                {"parentId":"%s","scope":{"externalQueryValues":{"applicationAlias":"platform"},"navigatorHostModuleAlias":"platform.dictionary_category","navigatorTargetLevelKey":"category"}}
                """.formatted(iam.getId());
        ResponseEntity<JsonNode> parentRejected = restTemplate.exchange(
                "/platform.dictionary_category/sort/%s".formatted(platform.getId()), HttpMethod.POST,
                new HttpEntity<>(foreignParentBody, headers), JsonNode.class);
        assertThat(parentRejected.getStatusCode().is4xxClientError()).isTrue();
        assertThat(dictionaryCategoryService.rootCategories("platform").stream()
                .map(DictionaryCategory::getId).toList()).isEqualTo(beforeRejectedMove);
    }

    private DictionaryCategory category(String id, String applicationAlias, String alias, String parentId) {
        DictionaryCategory category = new DictionaryCategory();
        category.setId(id);
        category.setApplicationAlias(applicationAlias);
        category.setAlias(alias);
        category.setCategoryKind(net.ximatai.muyun.spring.platform.dictionary.DictionaryCategoryKind.FOLDER);
        category.setTitle(alias);
        category.setParentId(parentId);
        category.setEnabled(true);
        return category;
    }

    @Test
    void shouldRegisterTenantAsStaticReferenceTarget() {
        assertThat(applicationContext.getBean(TenantService.class)).isInstanceOf(ReferenceAbility.class);
        assertThat(staticAbilityCatalog.abilities())
                .extracting(ability -> ReferenceTargets.of(ability))
                .contains(ReferenceTarget.of("iam", "tenant"));
        assertThat(PlatformAbilityRuntime.referenceTargetResolver()
                .resolve(ReferenceTarget.of("iam", "tenant")))
                .isPresent()
                .get()
                .isInstanceOf(TenantService.class);
    }

    @Test
    void shouldRegisterApplicationAsStaticReferenceTargetBeforeStaticModuleRegistration() {
        assertThat(applicationContext.getBean(ApplicationService.class)).isInstanceOf(ReferenceAbility.class);
        assertThat(staticAbilityCatalog.abilities())
                .extracting(ability -> ReferenceTargets.of(ability))
                .contains(ReferenceTarget.of("platform", "application"));
        assertThat(PlatformAbilityRuntime.referenceTargetResolver()
                .resolve(ReferenceTarget.of("platform", "application")))
                .isPresent()
                .get()
                .isInstanceOf(ApplicationService.class);
    }

    @Test
    void shouldKeepAllStaticAbilityEndpointMappingsComplete() {
        Set<ExpectedEndpoint> expected = expectedStaticAbilityEndpoints();
        Set<ExpectedEndpoint> actual = registeredWebEndpointCatalog.endpoints().stream()
                .filter(endpoint -> endpoint.definition().source() == ResolvedWebEndpoint.Source.STATIC_ABILITY)
                .map(endpoint -> new ExpectedEndpoint(
                        endpoint.definition().moduleAlias(),
                        endpoint.definition().action(),
                        endpoint.definition().method(),
                        endpoint.definition().path()
                ))
                .collect(java.util.stream.Collectors.toSet());

        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }

    private Set<ExpectedEndpoint> expectedStaticAbilityEndpoints() {
        Set<ExpectedEndpoint> expected = new LinkedHashSet<>();
        addModuleEndpoints(expected);
        addContributionEndpoints(expected);
        addAdditionalProjectionEndpoints(expected);
        return Set.copyOf(expected);
    }

    private void addModuleEndpoints(Set<ExpectedEndpoint> expected) {
        for (String beanName : applicationContext.getBeanNamesForAnnotation(PlatformStaticModule.class)) {
            Object bean = applicationContext.getBean(beanName);
            if (!(bean instanceof ScopedWeb<?> anchor)) {
                continue;
            }
            Class<?> type = AopUtils.getTargetClass(bean);
            PlatformStaticModule module = AnnotationUtils.findAnnotation(type, PlatformStaticModule.class);
            if (module != null) {
                addExpectedEndpoints(expected, module.alias(), basePaths(type, module.alias()), anchor.service(), Set.of());
            }
        }
    }

    private void addContributionEndpoints(Set<ExpectedEndpoint> expected) {
        for (String beanName : applicationContext.getBeanNamesForAnnotation(PlatformStaticActionContribution.class)) {
            Object bean = applicationContext.getBean(beanName);
            if (!(bean instanceof ScopedWeb<?> anchor)) {
                continue;
            }
            Class<?> type = AopUtils.getTargetClass(bean);
            PlatformStaticActionContribution contribution =
                    AnnotationUtils.findAnnotation(type, PlatformStaticActionContribution.class);
            if (contribution != null) {
                addExpectedEndpoints(expected, contribution.targetModule(),
                        basePaths(type, contribution.targetModule()), anchor.service(), Set.of());
            }
        }
    }

    private void addAdditionalProjectionEndpoints(Set<ExpectedEndpoint> expected) {
        for (String beanName : applicationContext.getBeanNamesForAnnotation(PlatformStaticWebProjection.class)) {
            Object bean = applicationContext.getBean(beanName);
            if (!(bean instanceof ScopedWeb<?> anchor)) {
                continue;
            }
            Class<?> type = AopUtils.getTargetClass(bean);
            PlatformStaticWebProjection projection =
                    AnnotationUtils.findAnnotation(type, PlatformStaticWebProjection.class);
            if (projection != null) {
                addExpectedEndpoints(expected, projection.module(), basePaths(type, projection.module()),
                        anchor.service(), disabledOperations(projection));
            }
        }
    }

    private void addExpectedEndpoints(Set<ExpectedEndpoint> expected,
                                      String moduleAlias,
                                      List<String> basePaths,
                                      Object service,
                                      Set<PlatformAction> locallyDisabled) {
        if (service instanceof EnableAbility<?> && !locallyDisabled.contains(PlatformAction.ENABLE)
                && StaticServiceAbilityCompiler.operationMethods(service).containsKey(PlatformAction.ENABLE)) {
            add(expected, moduleAlias, PlatformAction.ENABLE, RequestMethod.POST, basePaths, "/enable/{id}");
        }
        if (service instanceof EnableAbility<?> && !locallyDisabled.contains(PlatformAction.DISABLE)
                && StaticServiceAbilityCompiler.operationMethods(service).containsKey(PlatformAction.DISABLE)) {
            add(expected, moduleAlias, PlatformAction.DISABLE, RequestMethod.POST, basePaths, "/disable/{id}");
        }
        if (service instanceof TreeAbility<?>) {
            if (enabled(service, PlatformAction.TREE, locallyDisabled)) {
                add(expected, moduleAlias, PlatformAction.TREE, RequestMethod.GET, basePaths, "/tree");
                add(expected, moduleAlias, PlatformAction.TREE, RequestMethod.GET, basePaths, "/tree/{id}");
                add(expected, moduleAlias, PlatformAction.TREE, RequestMethod.POST, basePaths, "/tree/query");
            }
            if (enabled(service, PlatformAction.SORT, locallyDisabled)) {
                add(expected, moduleAlias, PlatformAction.SORT, RequestMethod.POST, basePaths, "/sort/{id}");
            }
        } else if (service instanceof SortAbility<?> && enabled(service, PlatformAction.SORT, locallyDisabled)) {
            add(expected, moduleAlias, PlatformAction.SORT, RequestMethod.POST, basePaths, "/sort/{id}");
        }
        if (new net.ximatai.muyun.spring.dynamic.capability.DataScopeCapabilityModule().staticFacet().orElseThrow().supports(service)
                && enabled(service, PlatformAction.MANAGE_PERMISSIONS, locallyDisabled)) {
            add(expected, moduleAlias, PlatformAction.MANAGE_PERMISSIONS, RequestMethod.GET, basePaths, "/permissions/{id}");
            add(expected, moduleAlias, PlatformAction.MANAGE_PERMISSIONS, RequestMethod.POST, basePaths, "/permissions/{id}");
            add(expected, moduleAlias, PlatformAction.MANAGE_PERMISSIONS, RequestMethod.GET, basePaths, "/permissions/{id}/candidates");
        }
        if (service instanceof RecycleBinAbility<?> recycleBinAbility) {
            if (enabled(service, PlatformAction.RECYCLE_BIN_QUERY, locallyDisabled)) {
                add(expected, moduleAlias, PlatformAction.RECYCLE_BIN_QUERY, RequestMethod.POST,
                        basePaths, "/recycle-bin/query");
                add(expected, moduleAlias, PlatformAction.RECYCLE_BIN_QUERY, RequestMethod.GET,
                        basePaths, "/recycle-bin/view/{id}");
            }
            if (enabled(service, PlatformAction.RECYCLE_BIN_RESTORE, locallyDisabled)) {
                add(expected, moduleAlias, PlatformAction.RECYCLE_BIN_RESTORE, RequestMethod.POST,
                        basePaths, "/recycle-bin/{sourceDeleteOperationId}/restore");
            }
            if (recycleBinAbility.isRecycleBinPurgeEnabled()
                    && enabled(service, PlatformAction.RECYCLE_BIN_PURGE, locallyDisabled)) {
                add(expected, moduleAlias, PlatformAction.RECYCLE_BIN_PURGE, RequestMethod.POST,
                        basePaths, "/recycle-bin/{sourceDeleteOperationId}/purge");
            }
        }
    }

    private boolean enabled(Object service, PlatformAction action, Set<PlatformAction> locallyDisabled) {
        return !locallyDisabled.contains(action) && !StaticServiceAbilityCompiler.disabledActions(service).contains(action);
    }

    private Set<PlatformAction> disabledOperations(PlatformStaticWebProjection projection) {
        if (projection.disabledOperations().length == 0) {
            return Set.of();
        }
        EnumSet<PlatformAction> disabled = EnumSet.noneOf(PlatformAction.class);
        java.util.Collections.addAll(disabled, projection.disabledOperations());
        return Set.copyOf(disabled);
    }

    private List<String> basePaths(Class<?> type, String moduleAlias) {
        RequestMapping mapping = AnnotationUtils.findAnnotation(type, RequestMapping.class);
        if (mapping == null) {
            return List.of("/" + moduleAlias);
        }
        String[] values = mapping.path().length == 0 ? mapping.value() : mapping.path();
        return values.length == 0 ? List.of("/" + moduleAlias)
                : Arrays.stream(values).map(this::normalizePath).toList();
    }

    private void add(Set<ExpectedEndpoint> expected,
                     String moduleAlias,
                     PlatformAction action,
                     RequestMethod method,
                     List<String> basePaths,
                     String operationPath) {
        for (String basePath : basePaths) {
            expected.add(new ExpectedEndpoint(moduleAlias, action, method,
                    normalizePath(basePath) + normalizePath(operationPath)));
        }
    }

    private String normalizePath(String path) {
        if (path == null || path.isBlank() || "/".equals(path.trim())) {
            return "";
        }
        String normalized = path.trim();
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        return normalized.endsWith("/") ? normalized.substring(0, normalized.length() - 1) : normalized;
    }

    private record ExpectedEndpoint(String moduleAlias,
                                    PlatformAction action,
                                    RequestMethod method,
                                    String path) {
    }

    @Test
    void shouldDeleteTenantWithItsRequiredIamApplicationThroughParentCascade() {
        String tenantId = "tenant_delete_cascade_it";
        try (TenantContext.Scope ignored = TenantContext.system("integration test tenant deletion")) {
            Tenant tenant = new Tenant();
            tenant.setAlias(tenantId);
            tenant.setTitle("Tenant delete cascade integration test");
            tenant.setEnabled(Boolean.TRUE);
            tenantService.insert(tenant);

            assertThat(tenantApplicationService.isApplicationOpened(tenantId, "iam")).isTrue();
            assertThat(tenantService.delete(tenantId, tenant.getVersion())).isEqualTo(1);
            assertThat(tenantApplicationService.isApplicationOpened(tenantId, "iam")).isFalse();
        }
    }

    @Test
    void shouldRegisterTenantApplicationAsStaticRecoveryResource() {
        DeletionEntry entry = new DeletionEntry();
        entry.setResourceModuleAlias(TenantApplicationService.MODULE_ALIAS);
        entry.setResourceEntityAlias("tenant_application");

        assertThat(tenantApplicationService).isInstanceOf(DeletionRecoveryAbility.class);
        assertThat(staticDeletionRecoveryResourceResolver.supports(entry)).isTrue();
        assertThat(staticDeletionRecoveryResourceResolver.resolve(entry)).contains(tenantApplicationService);
    }

    @Test
    void shouldRestoreTenantWithItsRequiredIamApplicationThroughRecycleBin() {
        String tenantId = "tenant_restore_cascade_it";
        try (TenantContext.Scope ignored = TenantContext.system("integration test tenant restoration")) {
            Tenant tenant = new Tenant();
            tenant.setAlias(tenantId);
            tenant.setTitle("Tenant restore cascade integration test");
            tenant.setEnabled(Boolean.TRUE);
            tenantService.insert(tenant);

            assertThat(tenantApplicationService.isApplicationOpened(tenantId, "iam")).isTrue();
            assertThat(tenantService.delete(tenantId, tenant.getVersion())).isEqualTo(1);
            assertThat(tenantService.select(tenantId)).isNull();
            assertThat(tenantApplicationService.isApplicationOpened(tenantId, "iam")).isFalse();

            RecycleBinItem<Tenant> recycleBinItem = recycleBinFacade.list(tenantService, ALL).stream()
                    .filter(item -> tenantId.equals(item.record().getId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(recycleBinItem.restorable()).isTrue();

            RestoreReport report = recycleBinFacade.restore(
                    tenantService, recycleBinItem.sourceDeleteOperationId());

            assertThat(report.entries()).hasSize(2);
            assertThat(report.entries()).allMatch(entry -> entry.status() == RestoreEntryResult.Status.RESTORED);
            assertThat(report.entries()).extracting(RestoreEntryResult::moduleAlias)
                    .containsExactlyInAnyOrder(TenantService.MODULE_ALIAS, TenantApplicationService.MODULE_ALIAS);
            assertThat(tenantService.select(tenantId)).isNotNull();
            assertThat(tenantApplicationService.isApplicationOpened(tenantId, "iam")).isTrue();
        }
    }

    @Test
    void declaredIamReferencesMustEnforceIntegrityThroughActualServiceWrites() {
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 8);
        String tenantId = insertActiveTenant("ref_contract_" + suffix);
        OrganizationService organizations = applicationContext.getBean(OrganizationService.class);
        DepartmentService departments = applicationContext.getBean(DepartmentService.class);
        PositionCategoryService categories = applicationContext.getBean(PositionCategoryService.class);
        PositionService positions = applicationContext.getBean(PositionService.class);
        EmployeePositionService employment = applicationContext.getBean(EmployeePositionService.class);
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("reference-contract", "Reference contract"));
             var scope = TenantContext.use(tenantId)) {
            Organization organization = new Organization();
            organization.setCode("ORG");
            organization.setTitle("Organization");
            organizations.insert(organization);
            Organization other = new Organization();
            other.setCode("OTHER");
            other.setTitle("Other organization");
            organizations.insert(other);

            Department department = new Department();
            department.setCode("DEPT");
            department.setTitle("Department");
            department.setOrganizationId("missing-organization");
            assertThatThrownBy(() -> departments.insert(department))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("所选关联记录不存在或已删除");
            department.setOrganizationId(organization.getId());
            departments.insert(department);
            organizations.disable(organization.getId());
            assertThatThrownBy(() -> departments.update(department))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("所选关联记录已停用");
            organizations.enable(organization.getId());

            PositionCategory category = new PositionCategory();
            category.setCode("CATEGORY");
            category.setTitle("Category");
            categories.insert(category);
            Position position = new Position();
            position.setCode("POSITION");
            position.setTitle("Position");
            position.setCategoryId(category.getId());
            categories.disable(category.getId());
            assertThatThrownBy(() -> positions.insert(position))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("所选关联记录已停用");
            categories.enable(category.getId());
            positions.insert(position);

            Employee employee = new Employee();
            employee.setEmployeeNo("EMPLOYEE");
            employee.setTitle("Employee");
            employee.setDepartmentId(department.getId());
            employee.setOrganizationId(other.getId());
            assertThatThrownBy(() -> employeeService.insert(employee))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("所选关联记录与当前填写的关联条件不一致");
            employee.setOrganizationId(organization.getId());
            employeeService.insert(employee);

            EmployeePosition relation = new EmployeePosition();
            relation.setEmployeeId(employee.getId());
            relation.setOrganizationId(other.getId());
            relation.setDepartmentId(department.getId());
            relation.setPositionId(position.getId());
            assertThatThrownBy(() -> employment.insert(relation))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("所选关联记录与当前填写的关联条件不一致");
            relation.setOrganizationId(organization.getId());
            employment.insert(relation);
            relation.setOrganizationId(other.getId());
            assertThatThrownBy(() -> employment.update(relation))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("所选关联记录与当前填写的关联条件不一致");
            assertThat(employment.selectActiveRaw(relation.getId()).getOrganizationId())
                    .isEqualTo(organization.getId());

            assertThatThrownBy(() -> positions.delete(position.getId(), position.getVersion()))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("该记录仍被其他记录引用");
            assertThatThrownBy(() -> categories.delete(category.getId(), categories.selectActiveRaw(category.getId()).getVersion()))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("该记录仍被其他记录引用");

            String foreignOrganizationId = "foreign_org_" + suffix;
            insertOrganization("different-tenant", foreignOrganizationId, "FOREIGN", "Foreign organization");
            EmployeePosition foreign = new EmployeePosition();
            foreign.setEmployeeId(employee.getId());
            foreign.setOrganizationId(foreignOrganizationId);
            foreign.setDepartmentId(department.getId());
            foreign.setPositionId(position.getId());
            assertThatThrownBy(() -> employment.insert(foreign))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("所选关联记录不存在或已删除");
        }
    }

    @Test
    void passwordCommandMustAdvanceVersionAndRejectStaleProfileWithRealDatabase() {
        String operatorId = UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID;
        try (var tenant = TenantContext.system("password command contract");
             var actor = CurrentUserContext.use(CurrentUser.systemUser(operatorId, "Admin"))) {
            UserAccount user = new UserAccount();
            user.setUsername("password-command-version");
            user.setEnabled(true);
            String id = userAccountService.createUser(user, "OriginalPassword123!");
            UserAccount stale = userAccountService.select(id);

            assertThat(userAccountService.changePassword(id, "ChangedPassword123!")).isEqualTo(1);

            UserAccount changed = userAccountService.select(id);
            assertThat(changed.getVersion()).isEqualTo(stale.getVersion() + 1);
            assertThat(changed.getUpdatedBy()).isEqualTo(operatorId);
            assertThat(new PasswordHashingService().matches("ChangedPassword123!", changed.getPasswordHash())).isTrue();
            stale.setEnabled(false);
            assertThatThrownBy(() -> userAccountService.update(stale)).isInstanceOf(OptimisticLockException.class);
            assertThat(userAccountService.select(id).getEnabled()).isTrue();

            changed.setPasswordHash("ordinary-profile-overwrite");
            assertThat(userAccountService.update(changed)).isEqualTo(1);
            assertThat(new PasswordHashingService().matches("ChangedPassword123!",
                    userAccountService.select(id).getPasswordHash())).isTrue();
        }
    }

    @Test
    void ownPasswordChangeFailuresCommitAndLockTheAccountThroughRealHttp() {
        String username = "own-password-lockout";
        String id = createPlatformUser(username, "OwnPassword123!");
        LoginResult login = userSessionService.login(null, username, "OwnPassword123!");
        int threshold = net.ximatai.muyun.spring.iam.user.LoginLockoutPolicy.DEFAULT_MAX_FAILED_ATTEMPTS;
        for (int attempt = 1; attempt < threshold; attempt++) {
            assertThat(changeOwnPassword(login.token(), "wrong-" + attempt).getStatusCode())
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(jdbcTemplate.queryForObject("select failed_login_count from iam_user where id = ?",
                    Integer.class, id)).isEqualTo(attempt);
        }
        assertThat(changeOwnPassword(login.token(), "wrong-last").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(jdbcTemplate.queryForObject("select locked_until from iam_user where id = ?",
                java.sql.Timestamp.class, id)).isNotNull();
        // While locked, even the correct current password is refused and the password stays unchanged.
        assertThat(changeOwnPassword(login.token(), "OwnPassword123!").getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(new PasswordHashingService().matches("OwnPassword123!", jdbcTemplate.queryForObject(
                "select password_hash from iam_user where id = ?", String.class, id))).isTrue();
    }

    @Test
    void loginAdmissionRejectsAPasswordVerifiedBeforeItWasChanged() {
        String username = "stale-credential-login";
        String id = createPlatformUser(username, "OriginalPassword123!");
        UserAccount verified;
        try (var tenant = TenantContext.system("load login candidate")) {
            verified = userAccountService.findUserForLogin(null, username);
        }
        try (var tenant = TenantContext.system("change password");
             var actor = CurrentUserContext.use(CurrentUser.systemUser(UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID, "Admin"))) {
            assertThat(userAccountService.changePassword(id, "ChangedPassword123!")).isEqualTo(1);
        }
        try (var tenant = TenantContext.system("admit login")) {
            assertThat(userAccountService.admitLogin(verified, true, Instant.now(), null, null, user -> "opened"))
                    .isEmpty();
            // Credentials that are not the local password are unaffected by a password change.
            assertThat(userAccountService.admitLogin(verified, false, Instant.now(), null, null, user -> "opened"))
                    .contains("opened");
        }
    }

    @Test
    void passwordChangeRacingAnAdmittedLoginNeverLeavesASessionForTheOldPassword() throws Exception {
        String username = "admitted-login-race";
        String id = createPlatformUser(username, "OriginalPassword123!");
        UserAccount verified;
        try (var tenant = TenantContext.system("load login candidate")) {
            verified = userAccountService.findUserForLogin(null, username);
        }
        var admitted = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var sessionRecords = applicationContext.getBean(net.ximatai.muyun.spring.iam.user.UserSessionRecordService.class);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var login = executor.submit(() -> {
                try (var tenant = TenantContext.system("admit login")) {
                    return userAccountService.admitLogin(verified, true, Instant.now(), null, null, user -> {
                        admitted.countDown();
                        awaitLatch(release);
                        return sessionRecords.issue(sessionFor(user));
                    }).orElseThrow();
                }
            });
            assertThat(admitted.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var change = executor.submit(() -> {
                try (var tenant = TenantContext.system("change password");
                     var actor = CurrentUserContext.use(CurrentUser.systemUser(UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID, "Admin"))) {
                    return userAccountService.changePassword(id, "ChangedPassword123!");
                }
            });
            Thread.sleep(500);
            // The admitted login holds the account row until its session is persisted.
            assertThat(change.isDone()).isFalse();
            release.countDown();
            String sessionId = login.get(30, java.util.concurrent.TimeUnit.SECONDS);
            boolean changed;
            try {
                changed = change.get(30, java.util.concurrent.TimeUnit.SECONDS) == 1;
            } catch (java.util.concurrent.ExecutionException failure) {
                assertThat(failure.getCause()).isInstanceOf(OptimisticLockException.class);
                changed = false;
            }
            UserSession session = userSessionDao.query(Criteria.of().eq("id", sessionId), new PageRequest(0, 1)).getFirst();
            boolean storedOriginal = new PasswordHashingService().matches("OriginalPassword123!", jdbcTemplate.queryForObject(
                    "select password_hash from iam_user where id = ?", String.class, id));
            assertThat(storedOriginal).isEqualTo(!changed);
            if (changed) {
                assertThat(session.getRevokedAt()).isNotNull();
            } else {
                assertThat(session.getRevokedAt()).isNull();
            }
        }
    }

    @Test
    void disablingThroughActionsAndUpdatesRevokesSessionsBeforeAnUnusedTokenCanRevive() {
        for (String path : List.of("action", "versionedAction", "update")) {
            String username = "disabled_session_" + path;
            String id = createPlatformUser(username, "DisablePassword123!");
            var first = userSessionService.login(null, username, "DisablePassword123!");
            var second = userSessionService.login(null, username, "DisablePassword123!");
            try (var tenant = TenantContext.system("disable account regression");
                 var actor = CurrentUserContext.use(CurrentUser.systemUser(UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID, "Admin"))) {
                var user = userAccountService.select(id);
                if (path.equals("action")) userAccountService.disable(id);
                else if (path.equals("versionedAction")) userAccountService.disable(id, user.getVersion());
                else { user.setEnabled(false); userAccountService.update(user); }
                assertThat(userSessionDao.query(Criteria.of().eq("userId", id), ALL))
                        .allSatisfy(session -> assertThat(session.getRevokedAt()).isNotNull());
                // Do not authenticate either token while the account is disabled.
                userAccountService.enable(id);
            }
            assertThat(userSessionService.currentUser(first.token())).isEmpty();
            assertThat(userSessionService.currentUser(second.token())).isEmpty();
            assertThat(userSessionService.login(null, username, "DisablePassword123!").token()).isNotBlank();
        }
    }

    @Test
    void fileReferenceReadRejectsOwnEmployeeIdWithAnotherEmployeesAssetAndPreservesPendingPreview() {
        String tenant = insertActiveTenant("security_file_tenant");
        String userId = "security_file_user";
        insertUser(tenant, userId, userId);
        jdbcTemplate.update("update iam_user set password_status = 'normal' where id = ?", userId);
        insertOrganization(tenant, "security_file_org", "SEC-FILE", "File organization");
        insertDepartment(tenant, "security_file_dept", "security_file_org", "SEC-DEPT", "Department");
        insertEmployee(tenant, "security_file_self", "security_file_org", "security_file_dept", "SEC-SELF", "Self", false);
        insertEmployee(tenant, "security_file_other", "security_file_org", "security_file_dept", "SEC-OTHER", "Other", false);
        insertEmployeeAccount(tenant, "security_file_binding", "security_file_self", userId, false);
        String dataUrl = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aG1kAAAAASUVORK5CYII=";
        var assets = applicationContext.getBean(net.ximatai.muyun.spring.platform.attachment.ManagedFileAssetService.class);
        String own;
        String other;
        try (var scope = TenantContext.use(tenant)) {
            own = transactionTemplate.execute(status -> assets.createInline(tenant, dataUrl).getId());
            other = transactionTemplate.execute(status -> assets.createInline(tenant, dataUrl).getId());
        }
        jdbcTemplate.update("update iam_employee set avatar_asset_id = ? where id = ?", own, "security_file_self");
        jdbcTemplate.update("update iam_employee set avatar_asset_id = ? where id = ?", other, "security_file_other");
        String token = userSessionService.loginWithVerifiedIdentity(tenant, userId,
                new net.ximatai.muyun.spring.iam.user.AuthenticationMethod("test:security"), userId, null, null).token();
        for (String operation : List.of("preview", "download")) {
            var body = Map.of("fieldName", "avatarAssetId", "draft", Map.of("id", "security_file_self", "avatarAssetId", other), "fileId", other);
            var denied = restTemplate.exchange("/iam.employee/file-transfer/" + operation + "-ticket", HttpMethod.POST,
                    new HttpEntity<>(body, bearerHeaders(token)), JsonNode.class);
            assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            var allowed = restTemplate.exchange("/iam.employee/file-transfer/" + operation + "-ticket", HttpMethod.POST,
                    new HttpEntity<>(Map.of("fieldName", "avatarAssetId", "draft", Map.of("id", "security_file_self"), "fileId", own), bearerHeaders(token)), JsonNode.class);
            assertThat(allowed.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(allowed.getBody().path("url").asText()).isEqualTo(dataUrl);
        }
        applicationContext.getBean(net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner.class)
                .grantTenantAdminRoleToUser(tenant, userId);
        var forgedSave = restTemplate.exchange("/iam.auth/profile", HttpMethod.POST,
                new HttpEntity<>(Map.of("avatarAssetId", other), bearerHeaders(token)), JsonNode.class);
        assertThat(forgedSave.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(jdbcTemplate.queryForObject("select avatar_asset_id from iam_employee where id = ?", String.class,
                "security_file_self")).isEqualTo(own);
        // A genuinely observed upload remains previewable before the record save.
        var uploads = applicationContext.getBean(net.ximatai.muyun.spring.platform.attachment.FileReferenceUploadService.class);
        String pending;
        try (var scope = TenantContext.use(tenant); var actor = CurrentUserContext.use(CurrentUser.tenantUser(userId, userId, tenant))) {
            pending = transactionTemplate.execute(status -> {
                var asset = assets.createInline(tenant, dataUrl);
                uploads.record(tenant, new net.ximatai.muyun.spring.platform.attachment.FileReferenceUploadRequest("iam.employee", null,
                        "avatarAssetId", Map.of("id", "security_file_self"),
                        new net.ximatai.muyun.spring.platform.attachment.FileReferenceUploadFile("avatar.png", "image/png", 1),
                        net.ximatai.muyun.spring.platform.attachment.FileReferenceUploadIntent.REPLACE), asset.getId());
                return asset.getId();
            });
        }
        var allowed = restTemplate.exchange("/iam.employee/file-transfer/preview-ticket", HttpMethod.POST,
                new HttpEntity<>(Map.of("fieldName", "avatarAssetId", "draft", Map.of("id", "security_file_self"), "fileId", pending), bearerHeaders(token)), JsonNode.class);
        assertThat(allowed.getStatusCode()).isEqualTo(HttpStatus.OK);
        jdbcTemplate.update("update platform_file_reference_upload set expires_at = now() - interval '1 second' where file_id = ?", pending);
        var expired = restTemplate.exchange("/iam.employee/file-transfer/preview-ticket", HttpMethod.POST,
                new HttpEntity<>(Map.of("fieldName", "avatarAssetId", "draft", Map.of("id", "security_file_self"), "fileId", pending), bearerHeaders(token)), JsonNode.class);
        assertThat(expired.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        jdbcTemplate.update("update platform_file_reference_upload set expires_at = now() + interval '1 hour' where file_id = ?", pending);
        var saved = restTemplate.exchange("/iam.auth/profile", HttpMethod.POST,
                new HttpEntity<>(Map.of("avatarAssetId", pending), bearerHeaders(token)), JsonNode.class);
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        var cleared = restTemplate.exchange("/iam.auth/profile", HttpMethod.POST,
                new HttpEntity<>(Map.of(), bearerHeaders(token)), JsonNode.class);
        assertThat(cleared.getStatusCode()).isEqualTo(HttpStatus.OK);
        var removed = restTemplate.exchange("/iam.employee/file-transfer/preview-ticket", HttpMethod.POST,
                new HttpEntity<>(Map.of("fieldName", "avatarAssetId", "draft", Map.of("id", "security_file_self"), "fileId", pending), bearerHeaders(token)), JsonNode.class);
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void tenantRoleCannotGrantOrEvaluateCrossTenantScopeEvenWhenAnUnsafeMarkerIsPresent() {
        String tenant = insertActiveTenant("security_scope_a");
        String otherTenant = insertActiveTenant("security_scope_b");
        String userId = "security_scope_user";
        String adminId = "security_scope_admin";
        insertUser(tenant, userId, userId);
        insertUser(tenant, adminId, adminId);
        jdbcTemplate.update("update iam_user set password_status = 'normal' where id in (?, ?)", userId, adminId);
        grantTenantScopedEmploymentAction(tenant, userId, "sec", "iam.organization", PlatformAction.QUERY, RoleDefaultScope.ALL);
        insertOrganization(otherTenant, "security_foreign_org", "SEC-FOREIGN", "Foreign organization");
        try (var scope = TenantContext.use(tenant)) {
            applicationContext.getBean(net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner.class).grantTenantAdminRoleToUser(tenant, adminId);
        }
        String token = userSessionService.loginWithVerifiedIdentity(tenant, adminId,
                new net.ximatai.muyun.spring.iam.user.AuthenticationMethod("test:security"), adminId, null, null).token();
        var denied = restTemplate.exchange("/iam.role/grant/rv_act_role_sec", HttpMethod.POST,
                new HttpEntity<>(Map.of("moduleAlias", "iam.organization", "actionCode", "query",
                        "dataScopePolicy", "all", "tenantScopePolicy", "allTenants"), bearerHeaders(token)), JsonNode.class);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // Simulates an unsafe import or database writer; evaluation must still retain tenant isolation.
        jdbcTemplate.update("update iam_role_action set data_scope_policy = 'all', tenant_scope_policy = 'allTenants' where role_id = ?",
                "rv_act_role_sec");
        try (var scope = TenantContext.use(tenant);
             var actor = CurrentUserContext.use(CurrentUser.tenantUser(userId, userId, tenant))) {
            var organizations = applicationContext.getBean(net.ximatai.muyun.spring.iam.organization.OrganizationService.class);
            assertThat(organizations.list(Criteria.of(), ALL)).isNotEmpty()
                    .allSatisfy(record -> assertThat(record.getTenantId()).isEqualTo(tenant));
        }
    }

    private String createPlatformUser(String username, String password) {
        try (var tenant = TenantContext.system("create login test user");
             var actor = CurrentUserContext.use(CurrentUser.systemUser(UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID, "Admin"))) {
            UserAccount user = new UserAccount();
            user.setUsername(username);
            user.setEnabled(true);
            return userAccountService.createUser(user, password);
        }
    }

    private ResponseEntity<JsonNode> changeOwnPassword(String token, String currentPassword) {
        return restTemplate.exchange("/iam.auth/changeOwnPassword", HttpMethod.POST,
                new HttpEntity<>(Map.of("currentPassword", currentPassword, "newPassword", "NewPassword123!"),
                        bearerHeaders(token)), JsonNode.class);
    }

    private static UserSession sessionFor(UserAccount user) {
        Instant now = Instant.now();
        UserSession session = new UserSession();
        session.setUserId(user.getId());
        session.setUsername(user.getUsername());
        session.setTokenHash(java.util.UUID.randomUUID().toString().replace("-", "") + "0".repeat(32));
        session.setIssuedAt(now);
        session.setExpiresAt(now.plusSeconds(600));
        session.setMaxExpiresAt(now.plusSeconds(3600));
        session.setLastSeenAt(now);
        session.setPasswordChangeRequired(false);
        session.setAuthenticationMethod("password");
        return session;
    }

    private static void awaitLatch(java.util.concurrent.CountDownLatch latch) {
        try {
            if (!latch.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("barrier timed out");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }

    @Test
    void shouldPersistAndRevokeLoginSessionWithRealDatabase() {
        assertThat(columnExists("iam_user_session", "max_expires_at")).isTrue();

        LoginResult login = userSessionService.login(
                null,
                UserAccountService.PLATFORM_SUPER_ADMIN_USERNAME,
                "admin123");

        List<UserSession> sessions = userSessionDao.query(Criteria.of()
                        .eq("userId", UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID),
                ALL);
        UserSession session = onlyActiveSession(sessions);
        assertThat(session.getTokenHash()).hasSize(64);
        assertThat(session.getTokenHash()).isNotEqualTo(login.token());
        assertThat(session.getIssuedAt()).isEqualTo(login.issuedAt());
        assertThat(session.getExpiresAt()).isAfter(login.issuedAt());
        assertThat(session.getMaxExpiresAt()).isAfter(session.getExpiresAt());
        assertThat(session.getLastSeenAt()).isEqualTo(login.issuedAt());
        assertThat(session.getRevokedAt()).isNull();

        assertThat(userSessionService.currentUser(login.token()))
                .contains(login.currentUser());

        userSessionService.logout(login.token());

        UserSession revoked = userSessionDao.query(Criteria.of().eq("id", session.getId()), new PageRequest(0, 1))
                .getFirst();
        assertThat(revoked.getRevokedAt()).isNotNull();
        assertThat(revoked.getRevokedReason()).isEqualTo("logout");
        assertThat(revoked.getRevokedAt()).isAfterOrEqualTo(Instant.now().minusSeconds(30));
        assertThat(userSessionService.currentUser(login.token())).isEmpty();
    }

    @Test
    void shouldLoadCurrentUserAndRestrictMenusUntilPasswordChangeThroughRealHttpLogin() {
        ResponseEntity<JsonNode> login = restTemplate.postForEntity("/iam.auth/login",
                Map.of(
                        "username", UserAccountService.PLATFORM_SUPER_ADMIN_USERNAME,
                        "password", "admin123"
                ),
                JsonNode.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode loginBody = login.getBody();
        assertThat(loginBody).isNotNull();
        String token = loginBody.path("token").asText();
        assertThat(token).isNotBlank();
        assertThat(loginBody.path("currentUser").path("userId").asText())
                .isEqualTo(UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID);
        assertThat(loginBody.path("currentUser").path("system").asBoolean()).isTrue();
        assertThat(loginBody.path("currentUser").has("tenantId")).isFalse();

        HttpEntity<Void> bearerRequest = new HttpEntity<>(bearerHeaders(token));
        ResponseEntity<JsonNode> context = restTemplate.exchange(
                "/iam.auth/context", HttpMethod.GET, bearerRequest, JsonNode.class);
        assertThat(context.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(context.getBody()).isNotNull();
        assertThat(context.getBody().path("userId").asText())
                .isEqualTo(UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID);

        ResponseEntity<JsonNode> menus = restTemplate.exchange(
                "/platform.menu/mine", HttpMethod.GET, bearerRequest, JsonNode.class);
        assertThat(menus.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(menus.getBody()).isNotNull();
        assertThat(menus.getBody().path("code").asText()).isEqualTo("PASSWORD_CHANGE_REQUIRED");
        assertThat(menus.getBody().path("message").asText()).isEqualTo("请先修改密码后再继续");
        for (String language : List.of("en", "zh-CN", "en")) {
            HttpHeaders localizedHeaders = bearerHeaders(token);
            localizedHeaders.set("Accept-Language", language);
            ResponseEntity<JsonNode> localized = restTemplate.exchange("/platform.menu/mine", HttpMethod.GET,
                    new HttpEntity<>(localizedHeaders), JsonNode.class);
            assertThat(localized.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(localized.getBody().path("code").asText()).isEqualTo("PASSWORD_CHANGE_REQUIRED");
            assertThat(localized.getBody().path("message").asText()).isEqualTo(language.equals("en")
                    ? "Change your password before continuing" : "请先修改密码后再继续");
            assertThat(localized.getBody().path("textSource").path("sourceId").asText())
                    .isEqualTo("platform.error.password-change-required");
        }

        ResponseEntity<Void> logout = restTemplate.exchange(
                "/iam.auth/logout", HttpMethod.POST, bearerRequest, Void.class);
        assertThat(logout.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void tenantSchedulingPagesAndSparseUpdatesUseRealHttpWithoutOpeningTheSystemApplication() throws Exception {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenant = insertActiveTenant("job_http_" + suffix);
        String otherTenant = insertActiveTenant("job_other_" + suffix);
        String userId = "job_admin_" + suffix;
        insertUser(tenant, userId, userId);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", userId);
        applicationContext.getBean(net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner.class)
                .grantTenantAdminRoleToUser(tenant, userId);
        var jobs = applicationContext.getBean(net.ximatai.muyun.spring.platform.job.JobService.class);
        var plans = new java.util.ArrayList<net.ximatai.muyun.spring.platform.job.JobPlan>();
        var runIds = new java.util.ArrayList<String>();
        var topicIds = new java.util.ArrayList<String>();
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("http-fixture", "HTTP fixture"));
             var scope = TenantContext.system("create scheduling HTTP fixtures")) {
            for (String owner : java.util.Arrays.asList(tenant, otherTenant, null)) {
                var plan = new net.ximatai.muyun.spring.platform.job.JobPlan();
                plan.setTenantId(owner); plan.setObjectKey("http-" + suffix);
                plan.setJobType(owner == null ? net.ximatai.muyun.spring.platform.job.ModuleActionJob.PLATFORM_TYPE
                        : net.ximatai.muyun.spring.platform.job.ModuleActionJob.TENANT_TYPE);
                plan.setScheduleKind("FIXED_DELAY"); plan.setIntervalMillis(300000L); plan.setInitialDelayMillis(60000L);
                plan = jobs.registerManaged("http-fixture", plan, Map.of("planKey", "http-" + suffix));
                jdbcTemplate.update("update platform_job_plan set managed_by = null where id = ?", plan.getId());
                plans.add(plan); runIds.add(jobs.runNow(plan.getId()).getId());
                var topic = new net.ximatai.muyun.spring.platform.job.ScheduledActionPlan();
                topic.setId("http_topic_" + topicIds.size() + "_" + suffix); topic.setTenantId(owner);
                topic.setModuleAlias("iam.user"); topic.setActionCode("query"); topic.setJobPlanId(plan.getId());
                applicationContext.getBean(net.ximatai.muyun.spring.platform.job.ScheduledActionPlanDao.class).insert(topic);
                topicIds.add(topic.getId());
            }
        }
        String token = issueActiveSessionToken(tenant, userId, userId);
        try {
            var headers = bearerHeaders(token); headers.set("Accept-Language", "en");
            for (String module : List.of("platform.job_plan", "platform.job_run", "platform.scheduled_action_plan")) {
                var context = restTemplate.exchange("/platform.module/" + module + "/context", HttpMethod.GET,
                        new HttpEntity<>(headers), JsonNode.class);
                assertThat(context.getStatusCode()).as(module + " page").isEqualTo(HttpStatus.OK);
                var response = restTemplate.exchange("/" + module + "/query", HttpMethod.POST,
                        new HttpEntity<>(Map.of("page", Map.of("pageNum", 1, "pageSize", 100)), headers), JsonNode.class);
                assertThat(response.getStatusCode()).as(module + " query: " + response.getBody()).isEqualTo(HttpStatus.OK);
                var fixtureIds = module.endsWith("job_plan") ? plans.stream().map(net.ximatai.muyun.spring.platform.job.JobPlan::getId).toList()
                        : module.endsWith("job_run") ? runIds : topicIds;
                var visibleIds = java.util.stream.StreamSupport.stream(response.getBody().path("records").spliterator(), false)
                        .map(row -> row.path("id").asText()).toList();
                assertThat(visibleIds).as(module + " scoped records: " + response.getBody())
                        .contains(fixtureIds.getFirst()).doesNotContain(fixtureIds.get(1), fixtureIds.get(2));
                var forbiddenId = fixtureIds.get(1);
                var hidden = restTemplate.exchange("/" + module + "/view/" + forbiddenId, HttpMethod.GET,
                        new HttpEntity<>(headers), JsonNode.class);
                assertThat(hidden.getStatusCode().is4xxClientError()).as(module + " cross tenant detail").isTrue();
            }
            String id = plans.getFirst().getId();
            var payload = Map.of("id", id, "version", 0, "configRevision", 1, "scheduleKind", "FIXED_DELAY",
                    "intervalMillis", "360000", "initialDelayMillis", "60000", "enabled", true);
            var saved = restTemplate.exchange("/platform.job_plan/update/" + id, HttpMethod.POST,
                    new HttpEntity<>(payload, headers), JsonNode.class);
            assertThat(saved.getStatusCode()).as(String.valueOf(saved.getBody())).isEqualTo(HttpStatus.OK);
            var detail = restTemplate.exchange("/platform.job_plan/view/" + id, HttpMethod.GET,
                    new HttpEntity<>(headers), JsonNode.class);
            assertThat(detail.getBody().path("configRevision").asInt()).isEqualTo(2);
            assertThat(detail.getBody().path("intervalMillis").asLong()).isEqualTo(360000L);
            assertThat(detail.getBody().path("tenantId").asText()).isEqualTo(tenant);
            var stale = restTemplate.exchange("/platform.job_plan/update/" + id, HttpMethod.POST,
                    new HttpEntity<>(payload, headers), JsonNode.class);
            assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            for (String path : List.of("/platform.system_action_whitelist/query", "/platform.runtime_log/query")) {
                var denied = restTemplate.exchange(path, HttpMethod.POST, new HttpEntity<>(Map.of(), headers), JsonNode.class);
                assertThat(denied.getStatusCode()).as(path).isEqualTo(HttpStatus.FORBIDDEN);
            }
            var menus = restTemplate.exchange("/platform.menu/mine", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(menus.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(menus.getBody().toString()).contains("platform.job_plan", "platform.job_run", "platform.scheduled_action_plan")
                    .doesNotContain("platform.system_action_whitelist");
        } finally { userSessionService.logout(token); }
    }

    @Test
    void everyBootModuleActionAndOfficialMenuHasEnglishPresentationResources() {
        var resources = applicationContext.getBean(net.ximatai.muyun.spring.common.i18n.TextResolver.class);
        var declarations = applicationContext.getBean(net.ximatai.muyun.spring.platform.web.StaticModuleDefinitionCatalog.class);
        for (var module : declarations.definitions()) {
            var source = net.ximatai.muyun.spring.platform.module.ModuleTitleView.declaredSource(module.moduleAlias(), module.title());
            assertEnglishPresentation(resources, source);
            for (var action : module.actions()) {
                var title = action.titleSource(module.moduleAlias());
                if (title != null) assertEnglishPresentation(resources, title);
            }
        }
        var menus = applicationContext.getBean(net.ximatai.muyun.spring.platform.menu.MenuService.class);
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("english-audit", "English audit"));
             var scope = TenantContext.system("check all official menu text sources")) {
            for (var menu : menus.list(Criteria.of().eq("systemManaged", true), ALL)) {
                if (menu.getTenantId() != null) continue;
                assertEnglishPresentation(resources, net.ximatai.muyun.spring.platform.localization.ConfigurationTextSources.menuTitle(menu.getId(), menu.getTitle()));
            }
        }
    }

    private static void assertEnglishPresentation(net.ximatai.muyun.spring.common.i18n.TextResolver resolver,
            net.ximatai.muyun.spring.common.i18n.TextReference source) {
        var english = resolver.resolve(source, Map.of(), "en");
        assertThat(english.missing()).as(source.sourceId()).isFalse();
        assertThat(english.text()).as(source.sourceId()).doesNotContainPattern("[\\p{IsHan}]");
    }

    @Test
    void shouldRestrictRuntimeLogEndpointsToTheSystemApplicationThroughRealHttp() {
        String systemToken = issueSuperAdminSessionToken();
        String tenantToken = null;
        try {
            ResponseEntity<JsonNode> systemSchema = restTemplate.exchange(
                    "/platform.runtime_log/query/schema", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(systemToken)), JsonNode.class);
            assertThat(systemSchema.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(systemSchema.getBody()).isNotNull();
            assertThat(systemSchema.getBody().path("quickSearch").path("fields").get(0).asText())
                    .isEqualTo("name");

            String suffix = Long.toUnsignedString(System.nanoTime(), 36);
            String tenantId = insertActiveTenant("runtime_log_" + suffix);
            String userId = "runtime_log_user_" + suffix;
            insertUser(tenantId, userId, "runtime_log_reader");
            jdbcTemplate.update("update iam_user set password_status = ? where id = ?", "NORMAL", userId);
            tenantToken = issueActiveSessionToken(tenantId, userId, "runtime_log_reader");
            HttpHeaders headers = bearerHeaders(tenantToken);
            headers.set(HttpHeaders.ACCEPT, "application/json, text/event-stream, application/octet-stream");

            for (var endpoint : Map.of(
                    "/query/schema", HttpMethod.GET,
                    "/query", HttpMethod.POST,
                    "/files/application.log/download", HttpMethod.GET,
                    "/active/stream", HttpMethod.POST).entrySet()) {
                ResponseEntity<JsonNode> denied = restTemplate.exchange(
                        "/platform.runtime_log" + endpoint.getKey(), endpoint.getValue(),
                        new HttpEntity<>(headers), JsonNode.class);
                assertThat(denied.getStatusCode()).as(endpoint.getKey()).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(denied.getBody()).isNotNull();
                assertThat(denied.getBody().path("code").asText()).as(endpoint.getKey())
                        .isEqualTo("APPLICATION_NOT_OPENED");
            }
        } finally {
            if (tenantToken != null) {
                userSessionService.logout(tenantToken);
            }
            userSessionService.logout(systemToken);
        }
    }

    @Test
    void shouldDownloadRuntimeLogThroughTheRealHttpResponsePipeline() throws Exception {
        String marker = "runtime-download-" + Long.toUnsignedString(System.nanoTime(), 36);
        Files.writeString(RUNTIME_LOG_DIRECTORY.resolve("http-download.log"), marker);
        String token = issueSuperAdminSessionToken();
        try {
            ResponseEntity<byte[]> response = restTemplate.exchange(
                    "/platform.runtime_log/files/http-download.log/download", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(token)), byte[].class);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getHeaders().getContentType()).isEqualTo(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM);
            assertThat(response.getBody()).isNotNull();
            assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo(marker);
        } finally {
            userSessionService.logout(token);
        }
    }

    @Test
    void shouldDeliverRoleScopeFormDefaultsAsWireCodesAndEnforceTheSelectedScopeOnCreate() {
        String token = issueSuperAdminSessionToken();
        try {
            String suffix = Long.toUnsignedString(System.nanoTime(), 36);
            String tenantId = insertActiveTenant("role_scope_" + suffix);
            String organizationId = "role_scope_org_" + suffix;
            insertOrganization(tenantId, organizationId, "ROLE-SCOPE-" + suffix, "Role scope organization");

            ResponseEntity<JsonNode> context = restTemplate.exchange("/platform.module/iam.role/context", HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders(token)), JsonNode.class);
            assertThat(context.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(context.getBody()).isNotNull();
            List<String> formDefaultBindings = StreamSupport.stream(context.getBody().path("uiDescriptor").path("page")
                            .path("navigator").path("contextBindings").spliterator(), false)
                    .filter(binding -> "RESOLVED_SELECTION".equals(binding.path("source").asText()))
                    .filter(binding -> "roleScope".equals(binding.path("sourceKey").asText()))
                    .filter(binding -> "FORM_DEFAULT".equals(binding.path("target").asText()))
                    .map(binding -> binding.path("targetKey").asText())
                    .toList();
            assertThat(formDefaultBindings).containsExactly("ownerScopeType", "ownerScopeId", "ownerScopeKey", "sharePolicy");

            JsonNode platform = roleScopeFormDefaults(token, "platform");
            assertThat(platform.path("ownerScopeType").asText()).isEqualTo("platform");
            assertThat(platform.path("sharePolicy").asText()).isEqualTo("private");
            assertThat(platform.has("ownerScopeId")).isTrue();
            assertThat(platform.path("ownerScopeId").isNull()).isTrue();
            assertThat(platform.path("ownerScopeKey").asText()).isEqualTo("platform");

            JsonNode tenant = roleScopeFormDefaults(token, "tenant:" + tenantId);
            assertThat(tenant.path("ownerScopeType").asText()).isEqualTo("tenant");
            assertThat(tenant.path("sharePolicy").asText()).isEqualTo("tenant");
            assertThat(tenant.path("ownerScopeId").asText()).isEqualTo(tenantId);
            assertThat(tenant.path("ownerScopeKey").asText()).isEqualTo("tenant:" + tenantId);

            JsonNode organization = roleScopeFormDefaults(token, "organization:" + organizationId);
            assertThat(organization.path("ownerScopeType").asText()).isEqualTo("organization");
            assertThat(organization.path("sharePolicy").asText()).isEqualTo("private");
            assertThat(organization.path("ownerScopeId").asText()).isEqualTo(organizationId);
            assertThat(organization.path("ownerScopeKey").asText())
                    .isEqualTo("organization:" + organizationId);

            Map<String, Object> role = new java.util.LinkedHashMap<>();
            role.put("title", "Scope constrained role " + suffix);
            role.put("assignmentType", "employment");
            role.put("roleKind", "standard");
            role.put("sharePolicy", "private");
            role.put("ownerScopeType", "platform");
            role.put("ownerScopeId", "browser-supplied-owner");
            role.put("ownerScopeKey", "browser-supplied-key");

            ResponseEntity<JsonNode> created = restTemplate.exchange("/iam.role/insert", HttpMethod.POST,
                    new HttpEntity<>(role, roleScopeHeaders(token, "organization:" + organizationId)), JsonNode.class);

            assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            assertThat(created.getBody()).isNotNull();
            JsonNode createdRole = created.getBody().path("data");
            assertThat(createdRole.path("ownerScopeType").asText()).isEqualTo("organization");
            assertThat(createdRole.path("ownerScopeId").asText()).isEqualTo(organizationId);
            assertThat(createdRole.path("ownerScopeKey").asText())
                    .isEqualTo("organization:" + organizationId);
            assertThat(createdRole.path("tenantId").asText()).isEqualTo(tenantId);
            assertThat(jdbcTemplate.queryForObject("select owner_scope_type from iam_role where id = ?", String.class,
                    createdRole.path("id").asText())).isEqualTo("organization");
        } finally {
            userSessionService.logout(token);
        }
    }

    @Test
    void personalWorkflowWorkbenchServesTenantMemberWithoutGovernanceGrants() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenant = insertActiveTenant("workflow_member_" + suffix);
        String foreignTenant = insertActiveTenant("workflow_foreign_" + suffix);
        String user = "workflow_user_" + suffix;
        String visibleSubmitter = "workflow_submitter_" + suffix;
        String hiddenSubmitter = "workflow_hidden_" + suffix;
        insertUser(tenant, user, user);
        insertUser(tenant, visibleSubmitter, visibleSubmitter);
        insertUser(tenant, hiddenSubmitter, hiddenSubmitter);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id in (?, ?, ?)",
                user, visibleSubmitter, hiddenSubmitter);
        openTenantApplication(tenant, "iam");
        String token = issueActiveSessionToken(tenant, user, user);
        String pagePath = "/iam.workflow_workbench/todo/page";
        String statsPath = "/iam.workflow_workbench/todo/stats";
        String submitterPath = "/iam.workflow_workbench/todo/submitters/query";
        try {
            var headers = bearerHeaders(token);
            var requests = Map.ofEntries(
                    Map.entry("/iam.workflow_workbench/query", HttpMethod.POST),
                    Map.entry(pagePath, HttpMethod.POST),
                    Map.entry(statsPath, HttpMethod.POST),
                    Map.entry(submitterPath, HttpMethod.POST),
                    Map.entry("/iam.workflow_workbench/modules", HttpMethod.GET),
                    Map.entry("/workflow/runtime/workbench/todo/page", HttpMethod.POST),
                    Map.entry("/platform.module/iam.workflow_workbench/context", HttpMethod.GET),
                    Map.entry("/iam.user/selector/query", HttpMethod.POST),
                    Map.entry("/platform.module/iam.tenant/reference-context", HttpMethod.GET),
                    Map.entry("/platform.module/iam.user/view-context", HttpMethod.GET),
                    Map.entry("/workflow/delegation/query", HttpMethod.POST));
            var responses = new java.util.TreeMap<String, ResponseEntity<JsonNode>>();
            requests.forEach((path, method) -> responses.put(path, restTemplate.exchange(path, method,
                    method == HttpMethod.POST ? new HttpEntity<>(Map.of(), headers) : new HttpEntity<>(headers), JsonNode.class)));
            assertThat(responses).allSatisfy((path, response) -> {
                int expected = Set.of("/iam.user/selector/query", "/workflow/delegation/query",
                        "/platform.module/iam.tenant/reference-context", "/platform.module/iam.user/view-context")
                        .contains(path) ? 403 : 200;
                assertThat(response.getStatusCode().value()).as("%s: %s", path, response.getBody()).isEqualTo(expected);
            });
            assertThat(responses.get(pagePath).getBody().path("records")).isEmpty();
            assertThat(responses.get(pagePath).getBody().path("total").asInt()).isZero();
            assertThat(responses.get(submitterPath).getBody().path("records")).isEmpty();

            String personalTask = insertWorkbenchTask(tenant, user, visibleSubmitter);
            insertWorkbenchTask(tenant, hiddenSubmitter, hiddenSubmitter);
            String foreignTask = insertWorkbenchTask(foreignTenant, user, hiddenSubmitter);
            var misplacedTask = new WorkflowTask();
            misplacedTask.setTenantId(tenant);
            misplacedTask.setInstanceId(applicationContext.getBean(WorkflowTaskDao.class).findById(foreignTask).getInstanceId());
            misplacedTask.setTaskKind(WorkflowTaskKind.APPROVAL);
            misplacedTask.setAssigneeId(user);
            EntityLifecycle.prepareInsert(misplacedTask, Instant.now());
            applicationContext.getBean(WorkflowTaskDao.class).insert(misplacedTask);

            var page = restTemplate.postForEntity(pagePath,
                    new HttpEntity<>(Map.of("query", Map.of("operatorId", hiddenSubmitter)), headers), JsonNode.class);
            assertThat(page.getStatusCode()).as("workbench rows: %s", page.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(page.getBody().path("total").asInt()).isEqualTo(1);
            assertThat(page.getBody().at("/records/0/taskId").asText()).isEqualTo(personalTask);
            assertThat(page.getBody().at("/records/0/business/readable").asBoolean()).isFalse();

            var candidates = restTemplate.postForEntity(submitterPath,
                    new HttpEntity<>(Map.of("selectedIds", List.of(visibleSubmitter, hiddenSubmitter)), headers), JsonNode.class);
            assertThat(candidates.getStatusCode()).as("submitters: %s", candidates.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(candidates.getBody().path("records")).hasSize(1);
            assertThat(candidates.getBody().at("/records/0/id").asText()).isEqualTo(visibleSubmitter);
            assertThat(candidates.getBody().at("/records/0/title").asText()).isNotBlank();
            assertThat(candidates.getBody().at("/records/0").size()).isEqualTo(2);

            var filtered = restTemplate.postForEntity(pagePath,
                    new HttpEntity<>(Map.of("query", Map.of("submitterUserId", hiddenSubmitter)), headers), JsonNode.class);
            assertThat(filtered.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(filtered.getBody().path("total").asInt()).isZero();
            var stats = restTemplate.postForEntity(statsPath, new HttpEntity<>(Map.of(), headers), JsonNode.class);
            assertThat(stats.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(stats.getBody().at("/items/0/count").asInt()).isEqualTo(1);

            headers.set(CurrentUserWebFilter.TENANT_HEADER, foreignTenant);
            assertThat(restTemplate.postForEntity(pagePath, new HttpEntity<>(Map.of(), headers), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(restTemplate.postForEntity(submitterPath, new HttpEntity<>(Map.of(), headers), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        } finally {
            userSessionService.logout(token);
        }
    }

    private String insertWorkbenchTask(String tenant, String assignee, String submitter) {
        var instance = new WorkflowInstance();
        instance.setTenantId(tenant);
        instance.setDefinitionId("workbench-fixture");
        instance.setWorkflowVersionId("workbench-fixture");
        instance.setVersionNo(1);
        instance.setModuleAlias("iam.user");
        instance.setRecordId(submitter);
        instance.setSnapshotText("{}");
        instance.setStartedBy(submitter);
        instance.setStartedAt(Instant.now());
        EntityLifecycle.prepareInsert(instance, instance.getStartedAt());
        applicationContext.getBean(WorkflowInstanceDao.class).insert(instance);

        var task = new WorkflowTask();
        task.setTenantId(tenant);
        task.setInstanceId(instance.getId());
        task.setTaskKind(WorkflowTaskKind.APPROVAL);
        task.setAssigneeId(assignee);
        EntityLifecycle.prepareInsert(task, instance.getStartedAt());
        applicationContext.getBean(WorkflowTaskDao.class).insert(task);
        return task.getId();
    }

    @Test
    void shouldServePagedLoginAuditOperatorCandidatesToAQueryOnlyTenantRole() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenantId = insertActiveTenant("login_ops_" + suffix);
        String queryOnlyUserId = "login_query_" + suffix;
        insertUser(tenantId, queryOnlyUserId, "login_candidate_query_only");
        jdbcTemplate.update("update iam_user set password_status = ? where id = ?", "NORMAL", queryOnlyUserId);
        grantLoginAuditQueryOnlyRole(tenantId, queryOnlyUserId);

        String selectedOperatorId = loginOperatorId(suffix, 24);
        for (int index = 1; index <= 24; index++) {
            String operatorId = loginOperatorId(suffix, index);
            insertLoginAuditEvent("login-candidate-" + tenantId + "-" + index, tenantId, operatorId,
                    "needle-%02d".formatted(index), Instant.parse("2030-01-01T00:00:00Z").plusSeconds(index));
        }
        String otherTenantId = insertActiveTenant("login_ops_o_" + suffix);
        String outsideOperatorId = "login_outside_" + suffix;
        insertLoginAuditEvent("login-candidate-" + otherTenantId, otherTenantId, outsideOperatorId,
                "outside-only", Instant.parse("2030-01-02T00:00:00Z"));

        HttpHeaders headers = bearerHeaders(issueActiveSessionToken(tenantId, queryOnlyUserId, "query_only"));
        Map<String, Object> secondPageRequest = Map.of(
                "page", Map.of("pageNum", 2, "pageSize", 10),
                "selectedIds", List.of(selectedOperatorId, outsideOperatorId)
        );
        ResponseEntity<JsonNode> secondPage = restTemplate.exchange(
                "/iam.login_audit_log/operator-candidates/query", HttpMethod.POST,
                new HttpEntity<>(secondPageRequest, headers), JsonNode.class);

        assertThat(secondPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(secondPage.getBody()).isNotNull();
        JsonNode candidates = secondPage.getBody();
        assertThat(candidates.path("total").asInt()).isEqualTo(24);
        assertThat(candidates.path("pageNum").asInt()).isEqualTo(2);
        assertThat(candidates.path("records")).hasSize(10);
        assertThat(candidates.path("records").toString()).contains(loginOperatorId(suffix, 14));
        assertThat(candidates.path("selectedRecords")).hasSize(1);
        assertThat(candidates.path("selectedRecords").get(0).path("id").asText()).isEqualTo(selectedOperatorId);
        assertThat(candidates.path("selectedRecords").toString()).doesNotContain(outsideOperatorId);

        ResponseEntity<JsonNode> keyword = restTemplate.exchange(
                "/iam.login_audit_log/operator-candidates/query", HttpMethod.POST,
                new HttpEntity<>(Map.of("keyword", "needle-01", "page", Map.of("pageNum", 1, "pageSize", 10)), headers),
                JsonNode.class);
        assertThat(keyword.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(keyword.getBody()).isNotNull();
        assertThat(keyword.getBody().path("total").asInt()).isEqualTo(1);
        assertThat(keyword.getBody().path("records").get(0).path("id").asText())
                .isEqualTo(loginOperatorId(suffix, 1));

        ResponseEntity<JsonNode> userQuery = restTemplate.exchange("/iam.user/query", HttpMethod.POST,
                new HttpEntity<>(Map.of("page", Map.of("pageNum", 1, "pageSize", 10)), headers), JsonNode.class);
        assertThat(userQuery.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<JsonNode> userReference = restTemplate.exchange("/iam.user/navigator/reference/query",
                HttpMethod.POST, new HttpEntity<>(Map.of("keyword", "needle", "page", Map.of("pageNum", 1, "pageSize", 10)), headers),
                JsonNode.class);
        assertThat(userReference.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<JsonNode> detail = restTemplate.exchange(
                "/iam.login_audit_log/login-candidate-" + tenantId + "-24", HttpMethod.GET,
                new HttpEntity<>(headers), JsonNode.class);
        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        String ungrantedUserId = "login_ungranted_" + suffix;
        insertUser(tenantId, ungrantedUserId, "login_ungranted");
        jdbcTemplate.update("update iam_user set password_status = ? where id = ?", "NORMAL", ungrantedUserId);
        ResponseEntity<JsonNode> ungrantedCandidates = restTemplate.exchange(
                "/iam.login_audit_log/operator-candidates/query", HttpMethod.POST,
                new HttpEntity<>(Map.of("page", Map.of("pageNum", 1, "pageSize", 10)),
                        bearerHeaders(issueActiveSessionToken(tenantId, ungrantedUserId, "login_ungranted"))),
                JsonNode.class);
        assertThat(ungrantedCandidates.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void shouldDeliverApplicationContextForSameTitleMenuModuleCandidatesThroughRealHttp() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String title = "Candidate customer " + suffix;
        try (CurrentUserContext.Scope user = CurrentUserContext.use(CurrentUser.systemUser("candidate-fixture", "Fixture"));
             TenantContext.Scope tenant = TenantContext.system("candidate reference fixture")) {
            transactionTemplate.executeWithoutResult(status -> {
                for (String store : List.of("south", "north")) {
                    String alias = "candidate_" + store + "_" + suffix;
                    Application application = new Application();
                    application.setAlias(alias);
                    application.setTitle(store + " application");
                    applicationService.insert(application);
                    PlatformModule module = new PlatformModule();
                    module.setAlias(alias + ".customer");
                    module.setApplicationAlias(alias);
                    module.setModuleKind(ModuleKind.DYNAMIC);
                    module.setTitle(title);
                    moduleService.insert(module);
                }
            });
        }
        HttpHeaders headers = bearerHeaders(issueSuperAdminSessionToken());
        ResponseEntity<JsonNode> query = restTemplate.exchange(
                "/platform.module/platform.menu/references/moduleAlias/resolve", HttpMethod.POST,
                new HttpEntity<>(Map.of("fuzzy", title,
                        "page", Map.of("pageNum", 1, "pageSize", 20)), headers), JsonNode.class);
        assertThat(query.getStatusCode()).withFailMessage("candidate response: %s", query.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode options = query.getBody().path("options");
        assertThat(options).hasSize(2);
        List<String> ids = new java.util.ArrayList<>();
        Set<String> subtitles = new LinkedHashSet<>();
        options.forEach(item -> {
            assertThat(item.path("title").asText()).isEqualTo(title);
            assertThat(item.path("projections").has("applicationAlias.title")).isFalse();
            assertThat(item.path("projections").path("entryType").asText()).isNotBlank();
            ids.add(item.path("id").asText());
            subtitles.add(item.path("subtitle").asText());
        });
        assertThat(subtitles).containsExactlyInAnyOrder("south application", "north application");
        ResponseEntity<JsonNode> translated = restTemplate.exchange(
                "/platform.module/platform.menu/references/moduleAlias/resolve", HttpMethod.POST,
                new HttpEntity<>(Map.of("mode", "TRANSLATE", "values", ids, "includeProjections", false), headers), JsonNode.class);
        assertThat(translated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(translated.getBody().path("results")).hasSize(2);
        translated.getBody().path("results").forEach(result -> {
            assertThat(result.path("item").path("subtitle").asText()).isIn("south application", "north application");
            assertThat(result.path("item").path("projections")).isEmpty();
        });
        ResponseEntity<JsonNode> denied = restTemplate.postForEntity(
                "/platform.module/platform.menu/references/moduleAlias/resolve", Map.of("mode", "QUERY", "fuzzy", title), JsonNode.class);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void shouldOpenStaticReferenceDetailWithViewButWithoutMenuPermission() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenantId = insertActiveTenant("reference_view_" + suffix);
        String otherTenantId = insertActiveTenant("reference_view_other_" + suffix);
        String viewUserId = "rv_user_" + suffix;
        String visibleRecordId = "rv_record_" + suffix;
        String outsideRecordId = "rv_outside_" + suffix;
        insertUser(tenantId, viewUserId, "rv_user_" + suffix);
        insertUser(tenantId, visibleRecordId, "rv_record_" + suffix);
        insertUser(otherTenantId, outsideRecordId, "rv_outside_" + suffix);
        jdbcTemplate.update("update iam_user set password_status = ? where id in (?, ?, ?)", "NORMAL", viewUserId,
                visibleRecordId, outsideRecordId);
        grantTenantScopedEmploymentAction(tenantId, viewUserId, "view_" + suffix, PlatformAction.VIEW);

        HttpHeaders viewHeaders = bearerHeaders(issueActiveSessionToken(tenantId, viewUserId, "reference_view"));
        ResponseEntity<JsonNode> descriptor = restTemplate.exchange(
                "/platform.module/iam.user/view-context", HttpMethod.GET, new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(descriptor.getStatusCode()).withFailMessage("view descriptor response: %s", descriptor.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(descriptor.getBody()).isNotNull();
        assertThat(descriptor.getBody().path("moduleAlias").asText()).isEqualTo(UserAccountService.MODULE_ALIAS);
        assertThat(descriptor.getBody().path("uiDescriptor").path("moduleAlias").asText())
                .isEqualTo(UserAccountService.MODULE_ALIAS);

        ResponseEntity<JsonNode> visibleDetail = restTemplate.exchange(
                "/iam.user/view/" + visibleRecordId, HttpMethod.GET, new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(visibleDetail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(visibleDetail.getBody()).isNotNull();
        assertThat(visibleDetail.getBody().path("id").asText()).isEqualTo(visibleRecordId);

        String adminSession = issueSuperAdminSessionToken();
        try {
            HttpHeaders admin = bearerHeaders(adminSession);
            admin.set(CurrentUserWebFilter.TENANT_HEADER, tenantId);
            for (String id : List.of(visibleRecordId, outsideRecordId)) {
                var result = restTemplate.exchange("/iam.role/permissions/explain", HttpMethod.POST,
                        new HttpEntity<>(Map.of("userId", viewUserId, "moduleAlias", "iam.user",
                                "actionCode", "view", "recordId", id), admin), JsonNode.class);
                assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(result.getBody().path("recordResult").asText()).isEqualTo(
                        id.equals(visibleRecordId) ? "MATCHED" : "OUTSIDE_SCOPE_OR_MISSING");
            }
        } finally {
            userSessionService.logout(adminSession);
        }

        ResponseEntity<JsonNode> outsideDetail = restTemplate.exchange(
                "/iam.user/view/" + outsideRecordId, HttpMethod.GET, new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(outsideDetail.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<JsonNode> menuContext = restTemplate.exchange(
                "/platform.module/iam.user/context", HttpMethod.GET, new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(menuContext.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        String sourceQueryUserId = "rsq_user_" + suffix;
        insertUser(tenantId, sourceQueryUserId, "rsq_user_" + suffix);
        jdbcTemplate.update("update iam_user set password_status = ? where id = ?", "NORMAL", sourceQueryUserId);
        grantLoginAuditQueryOnlyRole(tenantId, sourceQueryUserId);
        insertLoginAuditEvent("reference-source-" + suffix, tenantId, "source_operator_" + suffix,
                "source-query", Instant.parse("2030-01-01T00:00:00Z"));
        HttpHeaders sourceQueryHeaders = bearerHeaders(issueActiveSessionToken(tenantId, sourceQueryUserId,
                "source_query"));
        ResponseEntity<JsonNode> candidates = restTemplate.exchange(
                "/iam.login_audit_log/operator-candidates/query", HttpMethod.POST,
                new HttpEntity<>(Map.of("keyword", "source-query", "page", Map.of("pageNum", 1, "pageSize", 10)),
                        sourceQueryHeaders),
                JsonNode.class);
        assertThat(candidates.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(candidates.getBody()).isNotNull();
        assertThat(candidates.getBody().path("total").asInt()).isEqualTo(1);
        assertThat(candidates.getBody().path("records").get(0).path("id").asText())
                .isEqualTo("source_operator_" + suffix);
        ResponseEntity<JsonNode> sourceQueryDescriptor = restTemplate.exchange(
                "/platform.module/iam.user/view-context", HttpMethod.GET,
                new HttpEntity<>(sourceQueryHeaders), JsonNode.class);
        assertThat(sourceQueryDescriptor.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void businessCodeConfigurationHttpBindsCompilesPreviewsAndGeneratesThroughTheRealSaveChain() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "codedyn" + suffix, module = application + ".record";
        installDynamicReferenceTarget(application, module, "target");
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("code-contract", "Code contract"));
             var scope = TenantContext.system("prepare code field schema")) {
            var relation = moduleMetadataRelationService.list(Criteria.of().eq("moduleAlias", module).eq("relationRole", RelationRole.MAIN), ALL).getFirst();
            var schema = applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataService.class).select(relation.getMetadataId());
            var field = new MetadataField(); field.setFieldName("documentNo"); field.setColumnName("document_no");
            field.setTitle("单据编码"); field.setFieldSpecAlias("string"); field.setFieldForm(MetadataFieldForm.PHYSICAL);
            field.setFieldOwnership(MetadataFieldOwnership.BUSINESS); field.setEnabled(true);
            var proposal = new MetadataRelationChangeSetPreviewCommand(schema.getVersion(), Map.of(), List.of(
                    new MetadataFieldChangeSetDraft(MetadataFieldChangeSetDraft.Operation.ADD, null, null, field)));
            var check = metadataChangeSetPreviewService.preview(module, relation.getId(), proposal);
            assertThat(check.valid()).withFailMessage("code field schema: %s", check.errors()).isTrue();
            metadataChangeSetApplyService.apply(module, relation.getId(), new MetadataRelationChangeSetApplyCommand(proposal, check.proposalFingerprint()));
        }
        String tenant = insertActiveTenant("code_config_" + suffix);
        openTenantApplication(tenant, application);
        String token = issueSuperAdminSessionToken();
        HttpHeaders headers = bearerHeaders(token); headers.set("X-MuYun-Tenant-Id", tenant);
        try {
            var targets = restTemplate.exchange("/platform.code_rule/targets?moduleAlias=" + module, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(targets.getStatusCode()).withFailMessage("code targets: %s", targets.getBody()).isEqualTo(HttpStatus.OK);
            var field = java.util.stream.StreamSupport.stream(targets.getBody().get(0).path("fields").spliterator(), false)
                    .filter(item -> item.path("fieldName").asText().equals("documentNo")).findFirst().orElseThrow();
            var rule = new net.ximatai.muyun.spring.platform.code.CodeRule();
            rule.setTitle("配置闭环"); rule.setModuleAlias(module); rule.setEntityAlias("target"); rule.setFieldName("documentNo");
            rule.setFieldRole(net.ximatai.muyun.spring.platform.code.CodeFieldRole.PRIMARY); rule.setFieldTrigger(net.ximatai.muyun.spring.ability.code.CodeTrigger.SAVE); rule.setEnabled(false);
            var literal = new net.ximatai.muyun.spring.platform.code.CodeRuleSegment();
            literal.setSegmentType(net.ximatai.muyun.spring.platform.code.CodeSegmentType.CONSTANT); literal.setFixedValue("CFG-");
            var sequence = new net.ximatai.muyun.spring.platform.code.CodeRuleSegment();
            sequence.setSegmentType(net.ximatai.muyun.spring.platform.code.CodeSegmentType.SEQUENCE); sequence.setLength(4);
            rule.setSegments(List.of(literal, sequence));
            var policy = new net.ximatai.muyun.spring.platform.code.CodeSequencePolicy(); policy.setSequenceLength(4); rule.setSequencePolicy(policy);
            var trial = restTemplate.exchange("/platform.code_rule/preview", HttpMethod.POST,
                    new HttpEntity<>(Map.of("rule", rule, "context", Map.of(), "sequenceValue", 1), headers), JsonNode.class);
            assertThat(trial.getStatusCode()).withFailMessage("code trial: %s", trial.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(trial.getBody().path("value").asText()).isEqualTo("CFG-0001");
            // Previewing and saving a disabled draft must not install BUSINESS_CODE on the entity.
            var draftResponse = restTemplate.exchange("/platform.code_rule/saveTree", HttpMethod.POST,
                    new HttpEntity<>(rule, headers), net.ximatai.muyun.spring.platform.code.CodeRule.class);
            assertThat(draftResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
            rule = draftResponse.getBody();
            assertThat(rule.getFieldTrigger()).isEqualTo(net.ximatai.muyun.spring.ability.code.CodeTrigger.SAVE);
            var draftTargets = restTemplate.exchange("/platform.code_rule/targets?moduleAlias=" + module, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(java.util.stream.StreamSupport.stream(draftTargets.getBody().get(0).path("fields").spliterator(), false)
                    .filter(item -> item.path("fieldName").asText().equals("documentNo")).findFirst().orElseThrow().path("role").isNull()).isTrue();
            try (var actor = CurrentUserContext.use(CurrentUser.systemUser("code-contract", "Code contract")); var scope = TenantContext.use(tenant)) {
                var ordinary = dynamicRecordService.newRecord(module, "target").setValue("title", "草稿不影响普通业务");
                dynamicRecordService.create(module, "target", ordinary);
                assertThat(ordinary.getValue("documentNo")).isNull();
            }
            // Activation writes the shared declaration first, then validates the format. A failure rolls both back.
            rule.setEnabled(true);
            rule.getSegments().getFirst().setFixedValue("X".repeat(1000));
            String invalidRequest = java.util.UUID.randomUUID().toString();
            var invalidActivation = restTemplate.exchange("/platform.code_rule/save-requests/" + invalidRequest, HttpMethod.POST, new HttpEntity<>(rule, headers), JsonNode.class);
            assertThat(invalidActivation.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            String receiptQuery = "?moduleAlias=" + module + "&entityAlias=target&fieldName=documentNo";
            var rejectedReceipt = restTemplate.exchange("/platform.code_rule/save-requests/" + invalidRequest + receiptQuery,
                    HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(rejectedReceipt.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(rejectedReceipt.getBody().path("committed").asBoolean()).isFalse();
            var afterFailure = restTemplate.exchange("/platform.code_rule/targets?moduleAlias=" + module, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(java.util.stream.StreamSupport.stream(afterFailure.getBody().get(0).path("fields").spliterator(), false)
                    .filter(item -> item.path("fieldName").asText().equals("documentNo")).findFirst().orElseThrow().path("role").isNull()).isTrue();
            rule.getSegments().getFirst().setFixedValue("CFG-");
            String activationRequest = java.util.UUID.randomUUID().toString();
            var saved = restTemplate.exchange("/platform.code_rule/save-requests/" + activationRequest, HttpMethod.POST, new HttpEntity<>(rule, headers), JsonNode.class);
            assertThat(saved.getStatusCode()).withFailMessage("save code tree: %s", saved.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(saved.getBody().path("fieldRole").asText()).isEqualTo("PRIMARY");
            var committedReceipt = restTemplate.exchange("/platform.code_rule/save-requests/" + activationRequest + receiptQuery,
                    HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(committedReceipt.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(committedReceipt.getBody().path("committed").asBoolean()).isTrue();
            assertThat(committedReceipt.getBody().path("ruleId").asText()).isEqualTo(saved.getBody().path("id").asText());
            var replay = restTemplate.exchange("/platform.code_rule/save-requests/" + activationRequest, HttpMethod.POST,
                    new HttpEntity<>(rule, headers), JsonNode.class);
            assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(replay.getBody().path("version").asInt()).isEqualTo(saved.getBody().path("version").asInt());
            var querySchema = restTemplate.exchange("/platform.code_rule/query/schema", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(querySchema.getStatusCode()).withFailMessage("code standard page: %s", querySchema.getBody()).isEqualTo(HttpStatus.OK);
            try (var actor = CurrentUserContext.use(CurrentUser.systemUser("code-contract", "Code contract"));
                 var scope = TenantContext.use(tenant)) {
                var record = dynamicRecordService.newRecord(module, "target").setValue("title", "配置后的真实单据");
                dynamicRecordService.create(module, "target", record);
                assertThat(dynamicRecordService.select(module, "target", record.getId()).getValue("documentNo")).isEqualTo("CFG-0001");
                var ledger = applicationContext.getBean(net.ximatai.muyun.spring.platform.code.CodeLedgerEntryService.class);
                assertThat(ledger.activeBindings(module, "target", record.getId()).getFirst().getCodeValue()).isEqualTo("CFG-0001");
                String entryId = ledger.activeBindings(module, "target", record.getId()).getFirst().getId();
                var inspection = restTemplate.exchange("/platform.code_rule/ops/ledgerEntry/" + entryId + "/inspect", HttpMethod.POST,
                        new HttpEntity<>(headers), JsonNode.class);
                assertThat(inspection.getStatusCode()).withFailMessage("code ledger inspection: %s", inspection.getBody()).isEqualTo(HttpStatus.OK);
                assertThat(inspection.getBody().path("reason").asText()).isEqualTo("MATCHED");
                var retained = restTemplate.exchange("/platform.code_rule/ops/ledgerEntry/" + entryId + "/release", HttpMethod.POST,
                        new HttpEntity<>(Map.of("reason", "consistent owner"), headers), JsonNode.class);
                assertThat(retained.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(retained.getBody().path("status").asText()).isEqualTo("ACTIVE");
            }
            var activeTargets = restTemplate.exchange("/platform.code_rule/targets?moduleAlias=" + module, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            var boundField = java.util.stream.StreamSupport.stream(activeTargets.getBody().get(0).path("fields").spliterator(), false)
                    .filter(item -> item.path("fieldName").asText().equals("documentNo")).findFirst().orElseThrow();
            Map<String, Object> binding = new java.util.LinkedHashMap<>();
            binding.put("moduleAlias", module); binding.put("entityAlias", "target"); binding.put("fieldName", "documentNo");
            binding.put("trigger", "SAVE"); binding.put("expectedVersion", boundField.path("bindingVersion").asInt());
            try (var actor = CurrentUserContext.use(CurrentUser.systemUser("code-contract", "Code contract")); var scope = TenantContext.system("validate code/reference exclusion")) {
                var relation = moduleMetadataRelationService.list(Criteria.of().eq("moduleAlias", module).eq("relationRole", RelationRole.MAIN), ALL).getFirst();
                var metadataField = applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataFieldService.class).select(boundField.path("metadataFieldId").asText());
                var reference = new net.ximatai.muyun.spring.platform.metadata.MetadataFieldReferenceConfig();
                reference.setMetadataFieldId(metadataField.getId()); reference.setRelationId(relation.getId()); reference.setTargetModuleAlias(module);
                assertThatThrownBy(() -> applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataFieldReferenceConfigService.class).validateDraft(reference, metadataField, relation))
                        .hasMessageContaining("Business code fields cannot become references");
            }
            binding.put("role", "NORMAL");
            var removal = restTemplate.exchange("/platform.code_rule/binding", HttpMethod.POST, new HttpEntity<>(binding, headers), JsonNode.class);
            assertThat(removal.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(removal.getBody().path("textSource").path("sourceId").asText()).isEqualTo("platform.rejection.code-configuration.active-binding");
            binding.put("role", "PRIMARY"); binding.put("trigger", "EXPLICIT");
            var triggerChange = restTemplate.exchange("/platform.code_rule/binding", HttpMethod.POST, new HttpEntity<>(binding, headers), JsonNode.class);
            assertThat(triggerChange.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        } finally { userSessionService.logout(token); org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes(); }
    }

    @Test
    void committedDynamicConfigurationHasQueryableActivationAndVersionBoundRetry() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "actdyn" + suffix, module = application + ".record";
        installDynamicReferenceTarget(application, module, "target");
        String token = issueSuperAdminSessionToken();
        try {
            HttpHeaders headers = bearerHeaders(token);
            String path = "/platform.module/" + module + "/runtime/activation";
            ResponseEntity<JsonNode> status = restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(status.getStatusCode()).withFailMessage("activation status: %s", status.getBody()).isEqualTo(HttpStatus.OK);
            int revision = status.getBody().path("desiredRevision").asInt();
            assertThat(revision).isPositive();
            assertThat(status.getBody().path("status").asText()).isEqualTo("ACTIVE");
            assertThat(status.getBody().path("installedRevision").asInt()).isEqualTo(revision);
            ResponseEntity<JsonNode> stale = restTemplate.exchange(path + "/retry?expectedRevision=" + (revision - 1),
                    HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
            assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            ResponseEntity<JsonNode> retried = restTemplate.exchange(path + "/retry?expectedRevision=" + revision,
                    HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
            assertThat(retried.getStatusCode()).withFailMessage("activation retry: %s", retried.getBody()).isEqualTo(HttpStatus.OK);
            // Simulate an incompatible persisted page after an upgrade: entity compilation succeeds, page compilation fails.
            Map<String, Object> pageRevision = jdbcTemplate.queryForMap("""
                    select r.id, r.ui_tree_json from platform_presentation_revision r
                    join platform_presentation_variant v on v.id = r.variant_id
                    join platform_page_definition p on p.id = v.page_id
                    where p.module_alias = ? and r.status = 'published'
                    """, module);
            jdbcTemplate.update("update platform_presentation_revision set ui_tree_json = ? where id = ?",
                    "{invalid-page}", pageRevision.get("id"));
            var plans = applicationContext.getBean(net.ximatai.muyun.spring.platform.web.ModuleExecutionPlanCatalog.class);
            try {
                ResponseEntity<JsonNode> failed = restTemplate.exchange(path + "/retry?expectedRevision=" + revision,
                        HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
                assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.OK);
                ResponseEntity<JsonNode> failedStatus = restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
                assertThat(failedStatus.getBody().path("status").asText()).withFailMessage("failed activation: %s", failed.getBody()).isEqualTo("FAILED");
                assertThat(plans.find(module)).isEmpty();
                assertThatThrownBy(() -> dynamicRecordService.mainEntity(module).newRecord()).hasMessageContaining("unknown module alias");
            } finally {
                jdbcTemplate.update("update platform_presentation_revision set ui_tree_json = ? where id = ?",
                        pageRevision.get("ui_tree_json"), pageRevision.get("id"));
            }
            restTemplate.exchange(path + "/retry?expectedRevision=" + revision, HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
            assertThat(plans.find(module)).isPresent();
            assertThat(dynamicRecordService.mainEntity(module).newRecord()).isNotNull();
            String tenant = insertActiveTenant("activation_" + suffix), user = "actuser_" + suffix;
            insertUser(tenant, user, user);
            jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", user);
            HttpHeaders denied = bearerHeaders(issueActiveSessionToken(tenant, user, "activation-denied"));
            assertThat(restTemplate.exchange(path + "/retry?expectedRevision=" + revision, HttpMethod.POST,
                    new HttpEntity<>(denied), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        } finally { userSessionService.logout(token); }
    }

    @Test
    void dynamicAggregateRecycleBinRestoresActualCascadeChildrenFromTheSameDeletion() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "aggdyn" + suffix, module = application + ".record";
        String tenant = insertActiveTenant("aggregate_" + suffix), user = "agguser_" + suffix;
        installDynamicReferenceTarget(application, module, "target", true);
        openTenantApplication(tenant, application);
        insertUser(tenant, user, user);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", user);
        ModuleMetadataRelation child;
        try (var ignored = TenantContext.system("configure aggregate deletion fixture")) {
            child = moduleMetadataRelationService.list(Criteria.of().eq("moduleAlias", module)
                    .eq("relationRole", RelationRole.CHILD), ALL).getFirst();
            var fields = applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataFieldService.class);
            var foreignKey = fields.list(Criteria.of().eq("metadataId", child.getMetadataId())
                    .eq("fieldName", child.getForeignKey()), ALL).getFirst();
            var config = new net.ximatai.muyun.spring.platform.metadata.MetadataFieldReferenceConfig();
            config.setMetadataFieldId(foreignKey.getId());
            config.setRelationId(child.getId());
            config.setTargetMetadataId(child.getParentMetadataId());
            config.setTargetUnavailablePolicy(net.ximatai.muyun.spring.ability.reference.ReferenceTargetUnavailablePolicy.CASCADE_DELETE);
            applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataFieldReferenceConfigService.class).insert(config);
        }
        String root = insertDynamicReferenceTarget(module, "target", tenant, user, "Aggregate root");
        String childId, operation;
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("fixture", "Fixture"));
             var ignored = TenantContext.use(tenant)) {
            var line = dynamicRecordService.newRecord(module, "line").setValue(child.getForeignKey(), root);
            childId = dynamicRecordService.entity(module, "line").create(line);
            dynamicRecordService.mainEntity(module).delete(root);
            operation = recycleBinFacade.list(dynamicRecordService.mainEntity(module), ALL).getFirst().sourceDeleteOperationId();
        }
        assertThat(jdbcTemplate.queryForObject("select deleted from " + application + "_line where id = ?", Boolean.class, childId)).isTrue();
        grantTenantScopedEmploymentAction(tenant, user, suffix, module, PlatformAction.RECYCLE_BIN_QUERY, RoleDefaultScope.OWNER);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_RESTORE.code());
        }
        HttpHeaders headers = bearerHeaders(issueActiveSessionToken(tenant, user, "aggregate"));
        ResponseEntity<JsonNode> restored = restTemplate.exchange("/" + module + "/recycle-bin/" + operation + "/restore",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertThat(restored.getStatusCode()).withFailMessage("aggregate restore: %s", restored.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select deleted from " + application + "_target where id = ?", Boolean.class, root)).isFalse();
        assertThat(jdbcTemplate.queryForObject("select deleted from " + application + "_line where id = ?", Boolean.class, childId))
                .withFailMessage("aggregate restore: %s", restored.getBody()).isFalse();
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("fixture", "Fixture"));
             var ignored = TenantContext.use(tenant)) {
            dynamicRecordService.mainEntity(module).delete(root);
            operation = recycleBinFacade.list(dynamicRecordService.mainEntity(module), ALL).getFirst().sourceDeleteOperationId();
            String relationCode = dynamicRecordService.relations(module).getFirst().code();
            assertThat(dynamicRecordService.aggregateChildrenForRecycleBin(module, root, relationCode))
                    .extracting(net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord::getId).containsExactly(childId);
            assertThatThrownBy(() -> dynamicRecordService.entity(module, "line").purge(childId))
                    .isInstanceOf(UnsupportedOperationException.class);
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_PURGE.code());
        }
        ResponseEntity<JsonNode> purged = restTemplate.exchange("/" + module + "/recycle-bin/" + operation + "/purge",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertThat(purged.getStatusCode()).withFailMessage("aggregate purge: %s", purged.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select count(*) from " + application + "_target where id = ?", Integer.class, root)).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from " + application + "_line where id = ?", Integer.class, childId)).isZero();
    }

    @Test
    void dynamicRecycleBinMustUsePublishedCapabilitiesRealStorageAndIndependentPermissions() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "recdyn" + suffix;
        String module = application + ".record";
        String tenant = insertActiveTenant("recycle_" + suffix);
        String otherTenant = insertActiveTenant("recycle_other_" + suffix);
        installDynamicReferenceTarget(application, module, "target", true);
        openTenantApplication(tenant, application);
        String operator = "recycle_user_" + suffix;
        insertUser(tenant, operator, operator);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", operator);
        String visible = insertDynamicReferenceTarget(module, "target", tenant, operator, "Retained visible");
        String hidden = insertDynamicReferenceTarget(module, "target", tenant, "another", "Retained hidden");
        String outside = insertDynamicReferenceTarget(module, "target", otherTenant, operator, "Retained outside");
        Map<String, String> operations = new java.util.HashMap<>();
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("recycle-fixture", "Fixture"))) {
            for (String id : List.of(visible, hidden, outside)) {
                try (var ignored = TenantContext.use(id.equals(outside) ? otherTenant : tenant)) {
                    dynamicRecordService.mainEntity(module).delete(id);
                    recycleBinFacade.list(dynamicRecordService.mainEntity(module), ALL)
                            .forEach(item -> operations.put(item.record().getId(), item.sourceDeleteOperationId()));
                }
            }
        }
        grantTenantScopedEmploymentAction(tenant, operator, suffix, module,
                PlatformAction.RECYCLE_BIN_QUERY, RoleDefaultScope.OWNER);
        HttpHeaders headers = bearerHeaders(issueActiveSessionToken(tenant, operator, "recycle"));
        ResponseEntity<JsonNode> query = restTemplate.exchange("/" + module + "/recycle-bin/query", HttpMethod.POST,
                new HttpEntity<>(Map.of(), headers), JsonNode.class);
        assertThat(query.getStatusCode()).withFailMessage("recycle query: %s", query.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(query.getBody().path("records")).hasSize(1);
        JsonNode item = query.getBody().path("records").get(0);
        assertThat(item.path("record").path("id").asText()).isEqualTo(visible);
        assertThat(item.path("sourceDeleteOperationId").asText()).isEqualTo(operations.get(visible));
        assertThat(item.path("restorable").asBoolean()).isTrue();
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_QUERY.code(),
                    DataScopePolicy.ALL, TenantScopePolicy.CURRENT_TENANT);
        }
        ResponseEntity<JsonNode> all = restTemplate.exchange("/" + module + "/recycle-bin/query", HttpMethod.POST,
                new HttpEntity<>(Map.of(), headers), JsonNode.class);
        assertThat(all.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(all.getBody().path("records")).hasSize(2);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_QUERY.code(),
                    DataScopePolicy.OWNER, TenantScopePolicy.CURRENT_TENANT);
        }
        ResponseEntity<JsonNode> view = restTemplate.exchange("/" + module + "/recycle-bin/view/" + visible,
                HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(view.getStatusCode()).withFailMessage("recycle view: %s", view.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(view.getBody().path("values").path("title").asText()).isEqualTo("Retained visible");
        assertThat(restTemplate.exchange("/" + module + "/recycle-bin/" + operations.get(visible) + "/restore",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_RESTORE.code());
        }
        for (String inaccessible : List.of(hidden, outside)) {
            assertThat(restTemplate.exchange("/" + module + "/recycle-bin/" + operations.get(inaccessible) + "/restore",
                    HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class).getStatusCode().is4xxClientError()).isTrue();
        }
        ResponseEntity<JsonNode> restored = restTemplate.exchange("/" + module + "/recycle-bin/" + operations.get(visible) + "/restore",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertThat(restored.getStatusCode()).withFailMessage("recycle restore: %s", restored.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select deleted from " + application + "_target where id = ?", Boolean.class, visible)).isFalse();
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("recycle-fixture", "Fixture"));
             var ignored = TenantContext.use(tenant)) {
            dynamicRecordService.mainEntity(module).delete(visible);
            recycleBinFacade.list(dynamicRecordService.mainEntity(module), ALL)
                    .forEach(row -> operations.put(row.record().getId(), row.sourceDeleteOperationId()));
        }
        String purgePath = "/" + module + "/recycle-bin/" + operations.get(visible) + "/purge";
        assertThat(restTemplate.exchange(purgePath, HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_PURGE.code());
        }
        ResponseEntity<JsonNode> purged = restTemplate.exchange(purgePath, HttpMethod.POST,
                new HttpEntity<>(headers), JsonNode.class);
        assertThat(purged.getStatusCode()).withFailMessage("recycle purge: %s", purged.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select count(*) from " + application + "_target where id = ?", Integer.class, visible))
                .withFailMessage("purge outcome: %s", purged.getBody()).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from " + application + "_target where deleted = true", Integer.class)).isEqualTo(2);
    }

    @Test
    void shouldSearchAndPageBeyondTwoHundredRecordsThroughStaticAndDynamicHttpQueries() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "query" + suffix;
        String module = application + ".target";
        String tenant = insertActiveTenant("query_tenant_" + suffix);
        String outsideTenant = insertActiveTenant("query_outside_" + suffix);
        installDynamicReferenceTarget(application, module, "target");
        openTenantApplication(tenant, application);
        String operator = "query_user_" + suffix;
        insertUser(tenant, operator, operator);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", operator);
        grantTenantScopedEmploymentAction(tenant, operator, suffix, module, PlatformAction.VIEW, RoleDefaultScope.OWNER);
        String prefix = "Query " + suffix + " ";
        for (int index = 0; index < 201; index++) {
            String title = prefix + String.format("%03d", index);
            insertDynamicReferenceTarget(module, "target", tenant, operator, title);
            try (var user = CurrentUserContext.use(CurrentUser.systemUser("query-fixture", "Query fixture"));
                 var scope = TenantContext.system("static query fixture")) {
                Application record = new Application();
                record.setAlias(application + "_" + index);
                record.setTitle(title);
                applicationService.insert(record);
            }
        }
        insertDynamicReferenceTarget(module, "target", tenant, "another-owner", prefix + "200");
        insertDynamicReferenceTarget(module, "target", outsideTenant, operator, prefix + "200");
        HttpHeaders dynamicHeaders = bearerHeaders(issueActiveSessionToken(tenant, operator, "query"));
        HttpHeaders staticHeaders = bearerHeaders(issueSuperAdminSessionToken());
        for (String target : List.of("platform.application", module)) {
            HttpHeaders headers = target.equals(module) ? dynamicHeaders : staticHeaders;
            String searchTitle = null;
            Set<String> ids = new LinkedHashSet<>();
            for (int page : List.of(1, 2)) {
                ResponseEntity<JsonNode> response = restTemplate.exchange("/" + target + "/query", HttpMethod.POST,
                        new HttpEntity<>(Map.of("quickSearch", prefix,
                                "page", Map.of("pageNum", page, "pageSize", 200)), headers), JsonNode.class);
                assertThat(response.getStatusCode()).withFailMessage("query %s: %s", target, response.getBody()).isEqualTo(HttpStatus.OK);
                assertThat(response.getBody().path("total").asInt()).isEqualTo(201);
                assertThat(response.getBody().path("records")).hasSize(page == 1 ? 200 : 1);
                response.getBody().path("records").forEach(record -> ids.add(record.path("id").asText()));
                if (page == 2) {
                    JsonNode record = response.getBody().path("records").get(0);
                    searchTitle = (record.has("values") ? record.path("values") : record).path("title").asText();
                    assertThat(searchTitle).startsWith(prefix).isNotEqualTo(prefix);
                }
            }
            assertThat(ids).hasSize(201);
            ResponseEntity<JsonNode> search = restTemplate.exchange("/" + target + "/query", HttpMethod.POST,
                    new HttpEntity<>(Map.of("quickSearch", searchTitle, "page", Map.of("pageNum", 1, "pageSize", 200)), headers), JsonNode.class);
            assertThat(search.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(search.getBody().path("total").asInt()).as("matching total for %s", target).isEqualTo(1);
            assertThat(search.getBody().path("records")).hasSize(1);
        }
    }

    @Test
    void accountRoleDefaultsAndPermissionExplanationMatchScopedDynamicReads() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenant = insertActiveTenant("defaults_" + suffix);
        String other = insertActiveTenant("defaults_b_" + suffix);
        String application = "scope" + suffix;
        String module = application + ".target";
        installDynamicReferenceTarget(application, module, "target");
        openTenantApplication(tenant, application);
        String account = "solo_" + suffix;
        String outside = "foreign_" + suffix;
        insertUser(tenant, account, account);
        insertUser(other, outside, outside);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", account);
        String own = insertDynamicReferenceTarget(module, "target", tenant, account, "Own");
        String hidden = insertDynamicReferenceTarget(module, "target", tenant, "another", "In tenant");
        String foreign = insertDynamicReferenceTarget(module, "target", other, account, "Foreign");
        String roleId = "solo_role_" + suffix;
        try (var scope = TenantContext.use(tenant)) {
            var role = new Role();
            role.setId(roleId);
            role.setTitle("Direct account");
            role.setAssignmentType(RoleAssignmentType.ACCOUNT);
            roleService.insert(role);
            assertThat(role.getSharePolicy()).isEqualTo(RoleSharePolicy.TENANT);
            roleService.grantAction(roleId, module, "view");
            roleService.grantAccountRoleResult(roleId, account, tenant);
        }
        String adminSession = issueSuperAdminSessionToken();
        String memberSession = issueActiveSessionToken(tenant, account, account);
        try {
            HttpHeaders admin = roleScopeHeaders(adminSession, "tenant:" + tenant);
            admin.set(CurrentUserWebFilter.TENANT_HEADER, tenant);
            HttpHeaders member = bearerHeaders(memberSession);
            String explain = "/iam.role/permissions/explain";
            var request = Map.of("userId", account, "moduleAlias", module, "actionCode", "query", "recordId", own);
            assertThat(restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(request, member), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            var matched = restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(request, admin), JsonNode.class);
            assertThat(matched.getStatusCode()).withFailMessage("explanation: %s", matched.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(matched.getBody().path("recordResult").asText()).isEqualTo("MATCHED");
            assertThat(matched.getBody().path("permissionActionCode").asText()).isEqualTo("view");
            JsonNode term = matched.getBody().path("scopes").get(0);
            assertThat(term.path("roleId").asText()).isEqualTo(roleId);
            assertThat(term.path("effective").asText()).isEqualTo("owner");
            assertThat(term.path("configured").asText()).isEqualTo("roleDefault");
            assertThat(term.path("matched").asBoolean()).isTrue();
            assertThat(matched.getBody().toString()).doesNotContain("criteria", "Own", "sql", "password");
            for (String excluded : List.of(hidden, foreign)) {
                var response = restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(Map.of(
                        "userId", account, "moduleAlias", module, "actionCode", "view", "recordId", excluded), admin),
                        JsonNode.class);
                assertThat(response.getBody().path("recordResult").asText()).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
            }
            assertThat(restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(Map.of(
                    "userId", outside, "moduleAlias", module, "actionCode", "view"), admin), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            var denied = restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(Map.of(
                    "userId", account, "moduleAlias", module, "actionCode", "update", "recordId", own), admin), JsonNode.class);
            assertThat(denied.getBody().path("actionAllowed").asBoolean(true)).isFalse();
            assertThat(denied.getBody().path("recordResult").asText()).isEqualTo("ACTION_DENIED");

            String query = "/" + module + "/query";
            var before = restTemplate.exchange(query, HttpMethod.POST, new HttpEntity<>(Map.of(), member), JsonNode.class);
            assertThat(before.getBody().path("records")).hasSize(1);
            assertThat(before.getBody().path("records").get(0).path("id").asText()).isEqualTo(own);
            var role = restTemplate.exchange("/iam.role/view/" + roleId, HttpMethod.GET,
                    new HttpEntity<>(admin), JsonNode.class);
            assertThat(role.getStatusCode()).withFailMessage("role: %s", role.getBody()).isEqualTo(HttpStatus.OK);
            int version = role.getBody().path("version").asInt();
            assertThat(role.getBody().path("defaultReadScope").asText())
                    .withFailMessage("role fields: %s", role.getBody()).isEqualTo("owner");
            var defaults = Map.of("read", "all", "update", "owner", "delete", "owner");
            String replace = "/iam.role/permissionMatrix/" + roleId + "/replace";
            var conflicting = new HttpEntity<>(Map.of("version", version, "defaults", defaults,
                    "actions", List.of(Map.of("moduleAlias", module, "actionCode", "query", "granted", false),
                            Map.of("moduleAlias", module, "actionCode", "view", "granted", true))), admin);
            var conflict = restTemplate.exchange(replace, HttpMethod.POST, conflicting, JsonNode.class);
            assertThat(conflict.getBody().path("code").asText()).isEqualTo("iam.role.duplicate-permission-action");
            var invalid = new HttpEntity<>(Map.of("version", version, "defaults", defaults,
                    "actions", List.of(Map.of("moduleAlias", module, "actionCode", "update",
                            "granted", true, "dataScopePolicy", "organization"))), admin);
            var rejected = restTemplate.exchange(replace, HttpMethod.POST, invalid, JsonNode.class);
            assertThat(rejected.getBody().path("code").asText()).isEqualTo("iam.role.account-role-data-scope-denied");
            var unchanged = restTemplate.exchange(query, HttpMethod.POST, new HttpEntity<>(Map.of(), member), JsonNode.class);
            assertThat(unchanged.getBody().path("records")).hasSize(1);
            var update = new HttpEntity<>(Map.of("version", version, "defaults", defaults,
                    "actions", List.of(Map.of("moduleAlias", module, "actionCode", "update",
                            "granted", true, "dataScopePolicy", "owner"))), admin);
            var saved = restTemplate.exchange(replace, HttpMethod.POST, update, JsonNode.class);
            assertThat(saved.getStatusCode()).withFailMessage("role defaults: %s", saved.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.exchange(replace, HttpMethod.POST, update, JsonNode.class)
                    .getStatusCode().is4xxClientError()).isTrue();
            var after = restTemplate.exchange(query, HttpMethod.POST, new HttpEntity<>(Map.of(), member), JsonNode.class);
            assertThat(after.getBody().path("records")).hasSize(2);
            assertThat(after.getBody().path("records").toString()).doesNotContain(foreign);
            var restricted = restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(Map.of(
                    "userId", account, "moduleAlias", module, "actionCode", "update", "recordId", hidden), admin), JsonNode.class);
            assertThat(restricted.getBody().path("recordResult").asText()).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
            assertThat(restricted.getBody().path("scopes").get(0).path("configured").asText()).isEqualTo("owner");
        } finally {
            userSessionService.logout(memberSession);
            userSessionService.logout(adminSession);
        }
    }

    @Test
    void shouldOpenDynamicReferenceDetailWithViewButWithoutMenuPermission() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String applicationAlias = "refdyn" + suffix;
        String moduleAlias = applicationAlias + ".target";
        String tenantId = insertActiveTenant("dynamic_view_" + suffix);
        String otherTenantId = insertActiveTenant("dynamic_view_other_" + suffix);
        installDynamicReferenceTarget(applicationAlias, moduleAlias, "target");
        openTenantApplication(tenantId, applicationAlias);
        String viewUserId = "rdv_user_" + suffix;
        insertUser(tenantId, viewUserId, "rdv_user_" + suffix);
        jdbcTemplate.update("update iam_user set password_status = ? where id = ?", "NORMAL", viewUserId);
        String visibleRecordId = insertDynamicReferenceTarget(moduleAlias, "target", tenantId, viewUserId,
                "Visible dynamic target " + suffix);
        String hiddenRecordId = insertDynamicReferenceTarget(moduleAlias, "target", tenantId, "other_user_" + suffix,
                "Hidden dynamic target " + suffix);
        String outsideRecordId = insertDynamicReferenceTarget(moduleAlias, "target", otherTenantId, viewUserId,
                "Outside dynamic target " + suffix);
        assertThat(jdbcTemplate.queryForObject("select auth_user_id from " + applicationAlias + "_target where id = ?",
                String.class, visibleRecordId)).isEqualTo(viewUserId);
        assertThat(jdbcTemplate.queryForObject("select auth_user_id from " + applicationAlias + "_target where id = ?",
                String.class, hiddenRecordId)).isEqualTo("other_user_" + suffix);
        grantTenantScopedEmploymentAction(tenantId, viewUserId, "dynamic_" + suffix, moduleAlias,
                PlatformAction.VIEW, RoleDefaultScope.OWNER);
        try (CurrentUserContext.Scope user = CurrentUserContext.use(
                CurrentUser.tenantUser(viewUserId, "rdv_user_" + suffix, tenantId));
             TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            assertThat(dynamicRecordService.select(moduleAlias, "target", visibleRecordId)).isNotNull();
            assertThat(dynamicRecordService.select(moduleAlias, "target", hiddenRecordId)).isNull();
        }

        HttpHeaders viewHeaders = bearerHeaders(issueActiveSessionToken(tenantId, viewUserId, "dynamic_view"));
        ResponseEntity<JsonNode> descriptor = restTemplate.exchange(
                "/platform.module/" + moduleAlias + "/view-context", HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(descriptor.getStatusCode()).withFailMessage("dynamic descriptor response: %s", descriptor.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(descriptor.getBody()).isNotNull();
        assertThat(descriptor.getBody().path("moduleAlias").asText()).isEqualTo(moduleAlias);
        assertThat(descriptor.getBody().path("mainEntityAlias").asText()).isEqualTo("target");
        assertThat(descriptor.getBody().path("capabilities").toString()).contains("DATA_SCOPE");

        ResponseEntity<JsonNode> visibleDetail = restTemplate.exchange(
                "/" + moduleAlias + "/view/" + visibleRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(visibleDetail.getStatusCode()).withFailMessage("dynamic detail response: %s", visibleDetail.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(visibleDetail.getBody()).isNotNull();
        assertThat(visibleDetail.getBody().path("id").asText()).isEqualTo(visibleRecordId);
        assertThat(visibleDetail.getBody().path("values").path("title").asText())
                .isEqualTo("Visible dynamic target " + suffix);

        ResponseEntity<JsonNode> hiddenDetail = restTemplate.exchange(
                "/" + moduleAlias + "/view/" + hiddenRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(hiddenDetail.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<JsonNode> outsideDetail = restTemplate.exchange(
                "/" + moduleAlias + "/view/" + outsideRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(outsideDetail.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<JsonNode> missingDetail = restTemplate.exchange(
                "/" + moduleAlias + "/view/missing-" + suffix, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(missingDetail.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<JsonNode> menuContext = restTemplate.exchange(
                "/platform.module/" + moduleAlias + "/context", HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(menuContext.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<JsonNode> readonlyActions = restTemplate.exchange(
                "/" + moduleAlias + "/actions/" + visibleRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(readonlyActions.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Iterable<JsonNode>) readonlyActions.getBody().path("actions")).anySatisfy(action -> {
            assertThat(action.path("actionCode").asText()).isEqualTo("update");
            assertThat(action.path("available").asBoolean()).isFalse();
        });

        Map<String, Object> update = Map.of("version", visibleDetail.getBody().path("version").asInt(),
                "values", Map.of("title", "Updated reference target " + suffix));
        ResponseEntity<JsonNode> deniedUpdate = restTemplate.exchange(
                "/" + moduleAlias + "/update/" + visibleRecordId, HttpMethod.POST,
                new HttpEntity<>(update, viewHeaders), JsonNode.class);
        assertThat(deniedUpdate.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        try (TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            roleService.grantAction("rv_act_role_dynamic_" + suffix, moduleAlias, PlatformAction.UPDATE.code(),
                    DataScopePolicy.ROLE_DEFAULT, TenantScopePolicy.CURRENT_TENANT);
        }
        ResponseEntity<JsonNode> writableActions = restTemplate.exchange(
                "/" + moduleAlias + "/actions/" + visibleRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(writableActions.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Iterable<JsonNode>) writableActions.getBody().path("actions")).anySatisfy(action -> {
            assertThat(action.path("actionCode").asText()).isEqualTo("update");
            assertThat(action.path("available").asBoolean()).isTrue();
        });
        ResponseEntity<JsonNode> updated = restTemplate.exchange(
                "/" + moduleAlias + "/update/" + visibleRecordId, HttpMethod.POST,
                new HttpEntity<>(update, viewHeaders), JsonNode.class);
        assertThat(updated.getStatusCode()).withFailMessage("update without menu response: %s", updated.getBody())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<JsonNode> reloaded = restTemplate.exchange(
                "/" + moduleAlias + "/view/" + visibleRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(reloaded.getBody().path("values").path("title").asText())
                .isEqualTo("Updated reference target " + suffix);
        assertThat(reloaded.getBody().path("version").asInt())
                .isGreaterThan(visibleDetail.getBody().path("version").asInt());
        ResponseEntity<JsonNode> staleUpdate = restTemplate.exchange(
                "/" + moduleAlias + "/update/" + visibleRecordId, HttpMethod.POST,
                new HttpEntity<>(update, viewHeaders), JsonNode.class);
        assertThat(staleUpdate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<JsonNode> hiddenUpdate = restTemplate.exchange(
                "/" + moduleAlias + "/update/" + hiddenRecordId, HttpMethod.POST,
                new HttpEntity<>(update, viewHeaders), JsonNode.class);
        assertThat(hiddenUpdate.getStatusCode()).withFailMessage("hidden update: %s", hiddenUpdate.getBody())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(jdbcTemplate.queryForObject("select title from " + applicationAlias + "_target where id = ?",
                String.class, hiddenRecordId)).isEqualTo("Hidden dynamic target " + suffix);
        ResponseEntity<JsonNode> stillNoMenu = restTemplate.exchange(
                "/platform.module/" + moduleAlias + "/context", HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(stillNoMenu.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void shouldManageRecordPermissionsThroughStandardHttpEndpoints() {
        String tenantId = insertActiveTenant("tenant_permission_http");
        seedUserEmployeeProjectionRecords(tenantId);
        jdbcTemplate.update("update iam_user set password_status = ? where tenant_id = ?", "NORMAL", tenantId);
        String id = projectionUserId(tenantId, "alice");
        String targetId = projectionUserId(tenantId, "bob");
        HttpHeaders headers = bearerHeaders(issueSuperAdminSessionToken());
        ResponseEntity<JsonNode> snapshot = restTemplate.exchange("/iam.user/permissions/" + id,
                HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(snapshot.getStatusCode()).withFailMessage("snapshot: %s", snapshot.getBody()).isEqualTo(HttpStatus.OK);
        int version = snapshot.getBody().path("version").asInt();
        String command = "{\"version\":" + version + ",\"operation\":\"ADD\",\"relation\":\"MEMBER\",\"userIds\":[\"" + targetId + "\"]}";
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> changed = restTemplate.exchange("/iam.user/permissions/" + id,
                HttpMethod.POST, new HttpEntity<>(command, headers), JsonNode.class);
        assertThat(changed.getStatusCode()).withFailMessage("change: %s", changed.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select auth_member_ids from iam_user where id = ?", String.class, id)).isEqualTo(targetId);
        ResponseEntity<JsonNode> stale = restTemplate.exchange("/iam.user/permissions/" + id,
                HttpMethod.POST, new HttpEntity<>(command, headers), JsonNode.class);
        assertThat(stale.getStatusCode().is4xxClientError()).isTrue();
    }

    @Test
    void shouldQueryUserListWithBoundEmployeeProjectionThroughRealDatabase() {
        String tenantId = "tenant_projection_it";
        insertActiveTenant(tenantId);
        seedUserEmployeeProjectionRecords(tenantId);
        assertThat(staticModuleDefinitionCatalog.find(UserAccountService.MODULE_ALIAS))
                .get()
                .satisfies(definition -> {
                    assertThat(definition.entities()).isNotEmpty();
                    assertThat(definition.projectionJoins()).isEmpty();
                });
        assertThat(staticRecordReadProjectionService.supportsDefaultListQuery(
                UserAccountService.MODULE_ALIAS, userAccountService)).isTrue();

        WebPageResponse<?> firstPage = staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of().eq("tenantId", tenantId).eq("deleted", Boolean.FALSE),
                PageRequest.of(1, 2),
                userAccountService,
                Sort.asc("username")
        ).orElseThrow();

        assertThat(firstPage.total()).isEqualTo(4);
        assertThat(firstPage.records()).hasSize(2);
        @SuppressWarnings("unchecked")
        Map<String, Object> alice = (Map<String, Object>) firstPage.records().get(0);
        assertThat(alice)
                .containsEntry("id", projectionUserId(tenantId, "alice"))
                .containsEntry("username", projectionUsername(tenantId, "alice"))
                .containsEntry("employeeNo", "E-PROJ-001")
                .containsEntry("employeeTitle", "Alice Employee")
                .containsEntry("version", 0)
                .containsEntry("deletedAt", null);
        assertThat(alice).containsEntry("passwordStatus", "ACTIVE");
        assertThat(alice).doesNotContainKeys("tenantId", "deleted", "createdAt");
        @SuppressWarnings("unchecked")
        Map<String, Object> bob = (Map<String, Object>) firstPage.records().get(1);
        assertThat(bob)
                .containsEntry("id", projectionUserId(tenantId, "bob"))
                .containsEntry("username", projectionUsername(tenantId, "bob"));
        assertThat(bob.get("employeeNo")).isNull();
        assertThat(bob.get("employeeTitle")).isNull();

        WebPageResponse<?> secondPage = staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of().eq("tenantId", tenantId).eq("deleted", Boolean.FALSE),
                PageRequest.of(2, 2),
                userAccountService,
                Sort.asc("username")
        ).orElseThrow();

        assertThat(secondPage.total()).isEqualTo(4);
        assertThat(secondPage.records()).hasSize(2);
        @SuppressWarnings("unchecked")
        Map<String, Object> charlie = (Map<String, Object>) secondPage.records().get(0);
        assertThat(charlie).containsEntry("username", projectionUsername(tenantId, "charlie"));
        assertThat(charlie.get("employeeNo")).isNull();
        @SuppressWarnings("unchecked")
        Map<String, Object> dave = (Map<String, Object>) secondPage.records().get(1);
        assertThat(dave).containsEntry("username", projectionUsername(tenantId, "dave"));
        assertThat(dave.get("employeeNo")).isNull();

        WebPageResponse<?> sortedByEmployeeTitle = staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of().eq("tenantId", tenantId).eq("deleted", Boolean.FALSE),
                PageRequest.of(1, 4),
                userAccountService,
                Sort.asc("employeeTitle")
        ).orElseThrow();

        assertThat(sortedByEmployeeTitle.records()).hasSize(4);
        @SuppressWarnings("unchecked")
        Map<String, Object> firstByEmployeeTitle = (Map<String, Object>) sortedByEmployeeTitle.records().getFirst();
        assertThat(firstByEmployeeTitle)
                .containsEntry("username", projectionUsername(tenantId, "alice"))
                .containsEntry("employeeTitle", "Alice Employee");

        WebPageResponse<?> filteredByEmployeeNo = staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of()
                        .eq("tenantId", tenantId)
                        .eq("deleted", Boolean.FALSE)
                        .eq("employeeNo", "E-PROJ-001"),
                PageRequest.of(1, 20),
                userAccountService,
                Sort.asc("username")
        ).orElseThrow();

        assertThat(filteredByEmployeeNo.records()).singleElement()
                .satisfies(record -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> output = (Map<String, Object>) record;
                    assertThat(output)
                            .containsEntry("username", projectionUsername(tenantId, "alice"))
                            .containsEntry("employeeNo", "E-PROJ-001");
                });
        assertThatThrownBy(() -> staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of()
                        .eq("tenantId", tenantId)
                        .eq("deleted", Boolean.FALSE)
                        .eq("employeeTitle", "Alice Employee"),
                PageRequest.of(1, 20),
                userAccountService
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("projection query field is not projected: employeeTitle");

        String token = issueSuperAdminSessionToken();
        HttpHeaders headers = bearerHeaders(token);
        WebQueryRequest httpFilterRequest = new WebQueryRequest(
                new WebPageRequest(1, 20),
                List.of(
                        new WebQueryCondition("tenantId", "EQ", List.of(tenantId)),
                        new WebQueryCondition("employeeNo", "EQ", List.of("E-PROJ-001"))
                ),
                List.of(new WebSort("employeeTitle", false))
        );
        httpFilterRequest = httpFilterRequest.withExternalQueryValues(Map.of("tenantId", tenantId));
        ResponseEntity<JsonNode> httpFiltered = restTemplate.exchange(
                "/iam.user/query", HttpMethod.POST, new HttpEntity<>(httpFilterRequest, headers), JsonNode.class);

        assertThat(httpFiltered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(httpFiltered.getBody()).isNotNull();
        assertThat(httpFiltered.getBody().path("records")).hasSize(1);
        JsonNode httpAlice = httpFiltered.getBody().path("records").get(0);
        assertThat(httpAlice.path("username").asText()).isEqualTo(projectionUsername(tenantId, "alice"));
        assertThat(httpAlice.path("employeeNo").asText()).isEqualTo("E-PROJ-001");
        assertThat(httpAlice.path("employeeTitle").asText()).isEqualTo("Alice Employee");

        ResponseEntity<JsonNode> querySchema = restTemplate.exchange(
                "/iam.user/query/schema", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);

        assertThat(querySchema.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(querySchema.getBody()).isNotNull();
        JsonNode schemaFields = querySchema.getBody().path("fields");
        JsonNode employeeNoSchema = fieldSchema(schemaFields, "employeeNo");
        assertThat(employeeNoSchema.path("operators")).isNotEmpty();
        assertThat(employeeNoSchema.path("sortable").asBoolean()).isTrue();
        JsonNode employeeTitleSchema = fieldSchema(schemaFields, "employeeTitle");
        assertThat(employeeTitleSchema.path("operators")).isEmpty();
        assertThat(employeeTitleSchema.path("sortable").asBoolean()).isTrue();

        WebPageResponse<?> employeePage = staticRecordReadProjectionService.queryDefaultList(
                EmployeeService.MODULE_ALIAS,
                Criteria.of().eq("tenantId", tenantId).eq("deleted", Boolean.FALSE),
                PageRequest.of(1, 20),
                employeeService,
                Sort.asc("employeeNo")
        ).orElseThrow();

        assertThat(employeePage.records()).hasSize(2);
        @SuppressWarnings("unchecked")
        Map<String, Object> employeeAlice = (Map<String, Object>) employeePage.records().get(0);
        assertThat(employeeAlice)
                .containsEntry("employeeNo", "E-PROJ-001")
                .containsEntry("username", projectionUsername(tenantId, "alice"))
                .containsEntry("accountBound", true);
        @SuppressWarnings("unchecked")
        Map<String, Object> employeeCharlie = (Map<String, Object>) employeePage.records().get(1);
        assertThat(employeeCharlie)
                .containsEntry("employeeNo", "E-PROJ-003")
                .containsEntry("accountBound", false);
        assertThat(employeeCharlie.get("username")).isNull();

        WebPageResponse<?> unboundEmployees = staticRecordReadProjectionService.queryDefaultList(
                EmployeeService.MODULE_ALIAS,
                Criteria.of()
                        .eq("tenantId", tenantId)
                        .eq("deleted", Boolean.FALSE)
                        .eq("accountBound", Boolean.FALSE),
                PageRequest.of(1, 20),
                employeeService,
                Sort.asc("employeeNo")
        ).orElseThrow();

        assertThat(unboundEmployees.records()).singleElement()
                .satisfies(record -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> output = (Map<String, Object>) record;
                    assertThat(output)
                            .containsEntry("employeeNo", "E-PROJ-003")
                            .containsEntry("accountBound", false);
                });

        WebQueryRequest employeeRequest = new WebQueryRequest(new WebPageRequest(1, 20),
                List.of(new WebQueryCondition("username", "EQ", List.of(projectionUsername(tenantId, "alice")))),
                List.of(new WebSort("employeeNo", false)))
                .withExternalQueryValues(Map.of("organizationId", projectionOrganizationId(tenantId)));
        HttpHeaders employeeHeaders = bearerHeaders(token);
        employeeHeaders.set("X-MuYun-Tenant-Id", tenantId);
        ResponseEntity<JsonNode> employeeHttpPage = restTemplate.exchange(
                "/iam.employee/query", HttpMethod.POST, new HttpEntity<>(employeeRequest, employeeHeaders), JsonNode.class);
        assertThat(employeeHttpPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(employeeHttpPage.getBody()).isNotNull();
        assertThat(employeeHttpPage.getBody().path("records")).hasSize(1);
        JsonNode employeeHttpAlice = employeeHttpPage.getBody().path("records").get(0);
        assertThat(employeeHttpAlice.path("employeeNo").asText()).isEqualTo("E-PROJ-001");
        assertThat(employeeHttpAlice.path("username").asText()).isEqualTo(projectionUsername(tenantId, "alice"));
        assertThat(employeeHttpAlice.path("accountBound").asBoolean()).isTrue();

        ResponseEntity<JsonNode> employeeQuerySchema = restTemplate.exchange(
                "/iam.employee/query/schema", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);

        assertThat(employeeQuerySchema.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(employeeQuerySchema.getBody()).isNotNull();
        JsonNode employeeSchemaFields = employeeQuerySchema.getBody().path("fields");
        JsonNode usernameSchema = fieldSchema(employeeSchemaFields, "username");
        assertThat(usernameSchema.path("operators")).isNotEmpty();
        JsonNode accountBoundSchema = fieldSchema(employeeSchemaFields, "accountBound");
        assertThat(accountBoundSchema.path("valueType").asText()).isEqualTo("BOOLEAN");
        assertThat(accountBoundSchema.path("operators")).isNotEmpty();

        WebQueryRequest httpRejectRequest = new WebQueryRequest(
                new WebPageRequest(1, 20),
                List.of(
                        new WebQueryCondition("tenantId", "EQ", List.of(tenantId)),
                        new WebQueryCondition("employeeTitle", "EQ", List.of("Alice Employee"))
                ),
                List.of()
        );
        httpRejectRequest = httpRejectRequest.withExternalQueryValues(Map.of("tenantId", tenantId));
        ResponseEntity<JsonNode> httpRejected = restTemplate.exchange(
                "/iam.user/query", HttpMethod.POST, new HttpEntity<>(httpRejectRequest, headers), JsonNode.class);

        assertThat(httpRejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(httpRejected.getBody()).isNotNull();
        assertThat(httpRejected.getBody().path("message").asText())
                .contains("query operator is not supported by iam.user: employeeTitle.EQ");
    }

    @Test
    void shouldQueryUserSelectorWithEmployeeOrganizationAndDepartmentProjectionThroughRealDatabase() {
        String tenantId = "tenant_selector_projection_it";
        seedUserEmployeeProjectionRecords(tenantId);
        String token = issueSuperAdminSessionToken();
        HttpHeaders headers = bearerHeaders(token);

        ResponseEntity<JsonNode> response = restTemplate.exchange(
                "/iam.user/selector/query",
                HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "keyword", projectionUsername(tenantId, "alice"),
                        "page", Map.of("pageNum", 1, "pageSize", 20)
                ), headers),
                JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().path("total").asLong()).isEqualTo(1);
        JsonNode records = response.getBody().path("records");
        assertThat(records).hasSize(1);
        JsonNode alice = records.get(0);
        assertThat(alice.path("id").asText()).isEqualTo(projectionUserId(tenantId, "alice"));
        assertThat(alice.path("username").asText()).isEqualTo(projectionUsername(tenantId, "alice"));
        assertThat(alice.path("employeeId").asText()).isEqualTo(projectionEmployeeId(tenantId, "alice"));
        assertThat(alice.path("employeeNo").asText()).isEqualTo("E-PROJ-001");
        assertThat(alice.path("employeeTitle").asText()).isEqualTo("Alice Employee");
        assertThat(alice.path("organizationId").asText()).isEqualTo(projectionOrganizationId(tenantId));
        assertThat(alice.path("organizationTitle").asText()).isEqualTo("Projection Organization");
        assertThat(alice.path("departmentId").asText()).isEqualTo(projectionDepartmentId(tenantId));
        assertThat(alice.path("departmentTitle").asText()).isEqualTo("Projection Department");
    }

    private JsonNode fieldSchema(JsonNode fields, String name) {
        for (JsonNode field : fields) {
            if (name.equals(field.path("name").asText())) {
                return field;
            }
        }
        throw new AssertionError("missing query schema field: " + name);
    }

    @Test
    void contributorCountMatchesListScopeForNavigationAndAdditionalConditions() {
        String fixtureKey = "sum_" + Long.toUnsignedString(System.nanoTime(), 36);
        String alias = fixtureKey;
        String tenantId = insertActiveTenant(alias);
        String otherTenantId = insertActiveTenant(alias + "_other");
        String aliceId = fixtureKey + "_alice";
        String bobId = fixtureKey + "_bob";
        String offlineId = fixtureKey + "_offline";
        String otherTenantUserId = fixtureKey + "_other";
        insertUser(tenantId, aliceId, aliceId);
        insertUser(tenantId, bobId, bobId);
        insertUser(tenantId, offlineId, offlineId);
        insertUser(otherTenantId, otherTenantUserId, otherTenantUserId);
        insertActiveSession(tenantId, aliceId, "alice");
        insertActiveSession(tenantId, bobId, "bob");
        insertActiveSession(otherTenantId, otherTenantUserId, "other");

        HttpHeaders headers = bearerHeaders(issueSuperAdminSessionToken());

        JsonNode navigationOnly = querySummaryRecords(headers, tenantId, List.of());
        assertListAndSummary(navigationOnly, 3, 2);

        JsonNode ordinaryCondition = querySummaryRecords(headers, tenantId,
                List.of(summaryCondition("username", "EQ", aliceId)));
        assertListAndSummary(ordinaryCondition, 1, 1);

        JsonNode offlineCondition = querySummaryRecords(headers, tenantId,
                List.of(summaryCondition("username", "EQ", offlineId)));
        assertListAndSummary(offlineCondition, 1, 0);
    }

    private JsonNode querySummaryRecords(HttpHeaders headers, String tenantId, List<Map<String, Object>> conditions) {
        Map<String, Object> request = Map.of(
                "page", Map.of("pageNum", 1, "pageSize", 20),
                "conditions", conditions,
                "sorts", List.of(),
                "externalQueryValues", Map.of("tenantId", tenantId));
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                "/iam.user/query", HttpMethod.POST, new HttpEntity<>(request, headers), JsonNode.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private void assertListAndSummary(JsonNode response, int records, int activeUsers) {
        assertThat(response.path("total").asInt()).isEqualTo(records);
        assertThat(response.path("records")).hasSize(records);
        JsonNode summary = null;
        for (JsonNode item : response.path("summaries")) {
            if ("onlineUsers".equals(item.path("key").asText())) {
                summary = item;
                break;
            }
        }
        assertThat(summary).isNotNull();
        assertThat(summary.path("value").asInt()).isEqualTo(activeUsers);
    }

    private String insertActiveTenant(String tenantId) {
        try (TenantContext.Scope ignored = TenantContext.system("active tenant integration fixture")) {
            Tenant tenant = new Tenant();
            tenant.setAlias(tenantId);
            tenant.setTitle(tenantId);
            tenant.setEnabled(Boolean.TRUE);
            tenantService.insert(tenant);
            return tenant.getId();
        }
    }

    private Map<String, Object> summaryCondition(String field, String operator, String value) {
        return Map.of("fieldName", field, "operator", operator, "values", List.of(value));
    }

    private void insertActiveSession(String tenantId, String userId, String code) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String token = "summary-token-" + tenantId + "-" + code;
        jdbcTemplate.update("""
                        insert into iam_user_session (
                            id, tenant_id, user_id, username, token_hash, issued_at, expires_at,
                            max_expires_at, last_seen_at, password_change_required, deleted
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                java.util.UUID.randomUUID().toString().replace("-", ""), tenantId, userId, code, tokenHash(token),
                Timestamp.from(now), Timestamp.from(now.plus(1, ChronoUnit.HOURS)),
                Timestamp.from(now.plus(1, ChronoUnit.DAYS)), Timestamp.from(now), Boolean.FALSE, Boolean.FALSE);
    }

    private String issueActiveSessionToken(String tenantId, String userId, String username) {
        String token = "login-candidate-token-" + System.nanoTime();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        jdbcTemplate.update("""
                        insert into iam_user_session (
                            id, tenant_id, user_id, username, token_hash, issued_at, expires_at,
                            max_expires_at, last_seen_at, password_change_required, deleted
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                java.util.UUID.randomUUID().toString().replace("-", ""), tenantId, userId, username, tokenHash(token),
                Timestamp.from(now), Timestamp.from(now.plus(1, ChronoUnit.HOURS)),
                Timestamp.from(now.plus(1, ChronoUnit.DAYS)), Timestamp.from(now), Boolean.FALSE, Boolean.FALSE);
        return token;
    }

    private void grantLoginAuditQueryOnlyRole(String tenantId, String userId) {
        String roleId = "login_role_" + userId.substring("login_query_".length());
        try (TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            Role role = new Role();
            role.setId(roleId);
            role.setTitle("Login audit query only");
            role.setAssignmentType(RoleAssignmentType.ACCOUNT);
            role.setRoleKind(RoleKind.STANDARD);
            role.setOwnerScopeType(RoleOwnerScopeType.TENANT);
            role.setOwnerScopeId(tenantId);
            role.setOwnerScopeKey("tenant:" + tenantId);
            role.setSharePolicy(RoleSharePolicy.PRIVATE);
            role.setEnabled(Boolean.TRUE);
            roleService.insert(role);
            roleService.grantAction(roleId, LoginAuditGovernanceService.MODULE_ALIAS,
                    LoginAuditGovernanceService.QUERY_ACTION_CODE);
            roleService.grantAccountRoleResult(roleId, userId, tenantId);
        }
    }

    @Test
    void pageSaveAndApplyRollsBackInvalidConfigurationAndRejectsStaleEdits() {
        installDynamicReferenceTarget("saveapplyit", "saveapplyit.entry", "entry");
        try (CurrentUserContext.Scope user = CurrentUserContext.use(CurrentUser.systemUser("save-apply", "Save apply"));
             TenantContext.Scope scope = TenantContext.system("verify atomic page save")) {
            var page = pageDefinitionService.list(Criteria.of().eq("moduleAlias", "saveapplyit.entry"), ALL).getFirst();
            var variant = presentationVariantService.list(Criteria.of().eq("pageId", page.getId()), ALL).getFirst();
            var published = presentationRevisionService.list(Criteria.of().eq("variantId", variant.getId()), ALL).getFirst();
            var draft = new PlatformPresentationRevision();
            draft.setVariantId(variant.getId());
            draft.setRevisionNo(2);
            draft.setTemplateAlias("management");
            draft.setTemplateVersion(1);
            draft.setUiTreeJson(published.getUiTreeJson());
            String id = presentationRevisionService.insert(draft);
            var candidate = presentationRevisionService.select(id);
            candidate.setUiTreeJson(published.getUiTreeJson().replace("\"title\"", "\"missingField\""));
            assertThatThrownBy(() -> presentationRevisionPublishService.saveAndPublish(id, candidate)).isInstanceOf(RuntimeException.class);
            assertThat(presentationRevisionService.select(id).getUiTreeJson()).isEqualTo(published.getUiTreeJson());
            assertThat(presentationRevisionService.select(id).getVersion()).isEqualTo(candidate.getVersion());
            assertThat(presentationRevisionService.select(published.getId()).getStatus()).isEqualTo(PlatformPresentationRevisionStatus.PUBLISHED);

            var concurrent = presentationRevisionService.select(id);
            concurrent.setTitle("Another editor");
            presentationRevisionService.update(concurrent);
            candidate.setUiTreeJson(published.getUiTreeJson());
            assertThatThrownBy(() -> presentationRevisionPublishService.saveAndPublish(id, candidate)).isInstanceOf(RuntimeException.class);
            assertThat(presentationRevisionService.select(id).getStatus()).isEqualTo(PlatformPresentationRevisionStatus.DRAFT);

            var current = presentationRevisionService.select(id);
            current.setUiTreeJson(published.getUiTreeJson().replace("Dynamic targets", "Updated targets"));
            presentationRevisionPublishService.saveAndPublish(id, current);
            assertThat(presentationRevisionService.select(id).getStatus()).isEqualTo(PlatformPresentationRevisionStatus.PUBLISHED);
            assertThat(presentationRevisionService.select(id).getUiTreeJson()).contains("Updated targets");
            assertThat(presentationRevisionService.select(published.getId()).getStatus()).isEqualTo(PlatformPresentationRevisionStatus.ARCHIVED);
        }
    }

    private void installDynamicReferenceTarget(String applicationAlias, String moduleAlias, String entityAlias) {
        installDynamicReferenceTarget(applicationAlias, moduleAlias, entityAlias, false);
    }

    private void installDynamicReferenceTarget(String applicationAlias, String moduleAlias, String entityAlias, boolean recycleBin) {
        try (CurrentUserContext.Scope user = CurrentUserContext.use(
                CurrentUser.systemUser("dynamic-reference-fixture", "Dynamic reference fixture"));
             TenantContext.Scope ignored = TenantContext.system("install dynamic reference target fixture")) {
            transactionTemplate.executeWithoutResult(status -> {
                Application application = new Application();
                application.setAlias(applicationAlias);
                application.setTitle("Dynamic reference application");
                applicationService.insert(application);

                PlatformModule module = new PlatformModule();
                module.setAlias(moduleAlias);
                module.setApplicationAlias(applicationAlias);
                module.setModuleKind(ModuleKind.DYNAMIC);
                module.setTitle("Dynamic reference target");
                moduleService.insert(module);
                moduleActionRegistrar.registerAll(List.of(PlatformAction.MENU, PlatformAction.CREATE, PlatformAction.VIEW, PlatformAction.UPDATE)
                        .stream()
                        .map(action -> dynamicStandardAction(moduleAlias, entityAlias, action))
                        .toList());

                ModuleMainMetadataCreationResult main = metadataOrchestrationService.createMainMetadata(moduleAlias,
                        new ModuleMainMetadataCreateCommand(entityAlias, "Dynamic reference target", null,
                                applicationAlias + "_" + entityAlias, true));
                if (recycleBin) {
                    metadataOrchestrationService.createChildMetadata(moduleAlias, main.relation().getId(),
                            new net.ximatai.muyun.spring.platform.metadata.ModuleChildMetadataCreateCommand(
                                    "line", "Retained child", null, applicationAlias + "_line"));
                }
                MetadataField title = new MetadataField();
                title.setFieldName("title");
                title.setColumnName("title");
                title.setFieldSpecAlias("string");
                title.setFieldOwnership(MetadataFieldOwnership.BUSINESS);
                title.setFieldForm(MetadataFieldForm.PHYSICAL);
                title.setTitle("Title");
                title.setRequired(Boolean.FALSE);
                title.setTitleField(Boolean.TRUE);
                title.setEnabled(Boolean.TRUE);
                MetadataRelationChangeSetPreviewCommand proposal = new MetadataRelationChangeSetPreviewCommand(
                        main.metadata().getVersion(), recycleBin ? Map.of(net.ximatai.muyun.spring.common.platform.EntityCapability.RECYCLE_BIN, true) : Map.of(), List.of(new MetadataFieldChangeSetDraft(
                                MetadataFieldChangeSetDraft.Operation.ADD, null, null, title)));
                MetadataRelationChangeSetPreview preview = metadataChangeSetPreviewService.preview(moduleAlias,
                        main.relation().getId(), proposal);
                if (!preview.valid()) {
                    throw new IllegalStateException("dynamic reference target metadata proposal is invalid: "
                            + preview.errors());
                }
                metadataChangeSetApplyService.apply(moduleAlias, main.relation().getId(),
                        new MetadataRelationChangeSetApplyCommand(proposal, preview.proposalFingerprint()));

            });
            dynamicRuntimeRefreshService.refresh(moduleAlias);
            publishDynamicReferenceTargetPage(moduleAlias);
        }
    }

    private void publishDynamicReferenceTargetPage(String moduleAlias) {
        ModuleMetadataRelation mainRelation = moduleMetadataRelationService.list(
                Criteria.of().eq("moduleAlias", moduleAlias).eq("relationRole", RelationRole.MAIN), ALL).getFirst();
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setModuleAlias(moduleAlias);
        page.setAlias("management");
        page.setTitle("Dynamic reference target page");
        page.setContractType(PlatformPageContractType.MANAGEMENT);
        page.setMainRelationId(mainRelation.getId());
        String pageId = pageDefinitionService.insert(page);

        PlatformPresentationVariant variant = new PlatformPresentationVariant();
        variant.setPageId(pageId);
        variant.setClientType(PlatformPresentationClientType.WEB);
        variant.setScopeType(PlatformPresentationScopeType.GLOBAL);
        variant.setTitle("Dynamic reference target Web presentation");
        String variantId = presentationVariantService.insert(variant);

        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setVariantId(variantId);
        revision.setRevisionNo(1);
        revision.setTemplateAlias("management");
        revision.setTemplateVersion(1);
        revision.setStatus(PlatformPresentationRevisionStatus.DRAFT);
        revision.setTitle("Dynamic reference target page v1");
        revision.setUiTreeJson("""
                {"template":"management","templateVersion":1,
                 "nodes":[
                   {"slot":"list","title":"Dynamic targets","fields":["title"]},
                   {"slot":"form","title":"Dynamic target detail","fields":["title"]}
                 ]}
                """);
        presentationRevisionPublishService.publish(presentationRevisionService.insert(revision));
    }

    private void openTenantApplication(String tenantId, String applicationAlias) {
        try (TenantContext.Scope ignored = TenantContext.system("open dynamic reference fixture application")) {
            Set<String> applications = new LinkedHashSet<>(tenantApplicationService.openedApplicationAliases(tenantId));
            applications.add(applicationAlias);
            tenantApplicationService.configureApplications(tenantId, applications);
        }
    }

    private ModuleActionContribution dynamicStandardAction(String moduleAlias,
                                                            String entityAlias,
                                                            PlatformAction action) {
        return new ModuleActionContribution(
                moduleAlias,
                entityAlias,
                action.code(),
                action.permissionActionCode(),
                action.title(),
                null,
                null,
                null,
                action.actionAuth(),
                action.dataAuth(),
                action.defaultGrantPolicy(),
                null,
                null,
                null,
                null,
                ModuleActionSourceType.DYNAMIC_MODULE,
                moduleAlias,
                null,
                null,
                null,
                null,
                true
        );
    }

    private String insertDynamicReferenceTarget(String moduleAlias,
                                                String entityAlias,
                                                String tenantId,
                                                String ownerUserId,
                                                String title) {
        try (CurrentUserContext.Scope user = CurrentUserContext.use(
                CurrentUser.systemUser("dynamic-reference-fixture", "Dynamic reference fixture"));
             TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            DynamicRecord record = dynamicRecordService.newRecord(moduleAlias, entityAlias).setValue("title", title);
            record.setAuthUserId(ownerUserId);
            return dynamicRecordService.mainEntity(moduleAlias).create(record);
        }
    }

    private void grantTenantScopedEmploymentAction(String tenantId,
                                                   String userId,
                                                   String roleSuffix,
                                                   PlatformAction action) {
        grantTenantScopedEmploymentAction(tenantId, userId, roleSuffix, UserAccountService.MODULE_ALIAS, action);
    }

    private void grantTenantScopedEmploymentAction(String tenantId,
                                                   String userId,
                                                   String roleSuffix,
                                                   String moduleAlias,
                                                   PlatformAction action) {
        grantTenantScopedEmploymentAction(tenantId, userId, roleSuffix, moduleAlias, action, RoleDefaultScope.ALL);
    }

    private void grantTenantScopedEmploymentAction(String tenantId,
                                                   String userId,
                                                   String roleSuffix,
                                                   String moduleAlias,
                                                   PlatformAction action,
                                                   RoleDefaultScope readScope) {
        String organizationId = "rv_org_" + roleSuffix;
        String departmentId = "rv_dept_" + roleSuffix;
        String employeeId = "rv_employee_" + roleSuffix;
        String positionId = "rv_position_" + roleSuffix;
        String employeePositionId = "rv_employment_" + roleSuffix;
        // iam_role.id is varchar(32); the dynamic-reference fixture suffix can
        // otherwise make the descriptive prefix exceed that database contract.
        String actionRoleId = "rv_act_role_" + roleSuffix;
        insertOrganization(tenantId, organizationId, "REF-ORG-" + roleSuffix, "Reference view organization");
        insertDepartment(tenantId, departmentId, organizationId, "REF-DEPT-" + roleSuffix,
                "Reference view department");
        insertEmployee(tenantId, employeeId, organizationId, departmentId, "REF-EMP-" + roleSuffix,
                "Reference view employee", false);
        insertEmployeeAccount(tenantId, "rv_binding_" + roleSuffix, employeeId, userId, false);
        jdbcTemplate.update("""
                        insert into iam_employee_position (
                            id, tenant_id, employee_id, organization_id, department_id, position_id,
                            primary_position, enabled, deleted
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                employeePositionId, tenantId, employeeId, organizationId, departmentId, positionId,
                Boolean.TRUE, Boolean.TRUE, Boolean.FALSE);
        try (TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            Role actionRole = employmentRole(actionRoleId, tenantId, "Reference action " + action.code(),
                    RoleKind.STANDARD);
            actionRole.setDefaultReadScope(readScope);
            roleService.insert(actionRole);
            roleService.grantAction(actionRoleId, moduleAlias, action.code());
            roleService.grantEmploymentRole(actionRoleId, employeePositionId);
        }
    }

    private Role employmentRole(String roleId, String tenantId, String title, RoleKind roleKind) {
        Role role = new Role();
        role.setId(roleId);
        role.setTitle(title);
        role.setAssignmentType(RoleAssignmentType.EMPLOYMENT);
        role.setRoleKind(roleKind);
        role.setOwnerScopeType(RoleOwnerScopeType.TENANT);
        role.setOwnerScopeId(tenantId);
        role.setOwnerScopeKey("tenant:" + tenantId);
        role.setSharePolicy(RoleSharePolicy.PRIVATE);
        role.setEnabled(Boolean.TRUE);
        return role;
    }

    private void insertLoginAuditEvent(String eventId, String tenantId, String operatorId, String account,
                                       Instant occurredAt) {
        jdbcTemplate.update("""
                        insert into muyun_log.business_log_event (
                            event_id, event_type, occurred_at, captured_at, trace_id, tenant_id, operator_id,
                            operator_account, module_alias, action_code, details_json
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))
                        """,
                eventId, "LOGIN", Timestamp.from(occurredAt), Timestamp.from(occurredAt), "trace-" + eventId,
                tenantId, operatorId, account, "iam.login", "login", "{}");
    }

    private String loginOperatorId(String suffix, int index) {
        return "login_operator_" + suffix + "_" + String.format("%02d", index);
    }

    private String issueSuperAdminSessionToken() {
        String token = "projection-http-token-" + System.nanoTime();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        jdbcTemplate.update("""
                        insert into iam_user_session (
                            id, user_id, username, token_hash, issued_at, expires_at,
                            max_expires_at, last_seen_at, password_change_required, deleted
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                "proj_http_" + Long.toUnsignedString(System.nanoTime(), 36),
                UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID,
                UserAccountService.PLATFORM_SUPER_ADMIN_USERNAME,
                tokenHash(token),
                Timestamp.from(now),
                Timestamp.from(now.plus(1, ChronoUnit.HOURS)),
                Timestamp.from(now.plus(1, ChronoUnit.DAYS)),
                Timestamp.from(now),
                Boolean.FALSE,
                Boolean.FALSE);
        return token;
    }

    private String tokenHash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private HttpHeaders bearerHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private JsonNode roleScopeFormDefaults(String token, String selectionKey) {
        ResponseEntity<JsonNode> response = restTemplate.exchange("/iam.role/page-context/form-defaults",
                HttpMethod.GET, new HttpEntity<>(roleScopeHeaders(token, selectionKey)), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private HttpHeaders roleScopeHeaders(String token, String selectionKey) {
        HttpHeaders headers = bearerHeaders(token);
        headers.set("X-MuYun-Page-Selection", "{\"kind\":\"roleScope\",\"key\":\"" + selectionKey + "\"}");
        return headers;
    }

    private UserSession onlyActiveSession(List<UserSession> sessions) {
        List<UserSession> activeSessions = sessions.stream()
                .filter(session -> session.getRevokedAt() == null)
                .toList();
        assertThat(activeSessions).hasSize(1);
        return activeSessions.getFirst();
    }

    private boolean columnExists(String tableName, String columnName) {
        Integer count = jdbcTemplate.queryForObject("""
                        select count(*)
                        from information_schema.columns
                        where table_schema = current_schema()
                          and table_name = ?
                          and column_name = ?
                        """,
                Integer.class,
                tableName,
                columnName);
        return count != null && count > 0;
    }

    private void seedUserEmployeeProjectionRecords(String tenantId) {
        jdbcTemplate.update("delete from iam_employee_account where tenant_id = ?", tenantId);
        jdbcTemplate.update("delete from iam_employee where tenant_id = ?", tenantId);
        jdbcTemplate.update("delete from iam_department where tenant_id = ?", tenantId);
        jdbcTemplate.update("delete from iam_organization where tenant_id = ?", tenantId);
        jdbcTemplate.update("delete from iam_user where tenant_id = ?", tenantId);
        String organizationId = projectionOrganizationId(tenantId);
        String departmentId = projectionDepartmentId(tenantId);
        insertOrganization(tenantId, organizationId, "PROJ-ORG", "Projection Organization");
        insertDepartment(tenantId, departmentId, organizationId, "PROJ-DEPT", "Projection Department");
        insertUser(tenantId, projectionUserId(tenantId, "alice"), projectionUsername(tenantId, "alice"));
        insertUser(tenantId, projectionUserId(tenantId, "bob"), projectionUsername(tenantId, "bob"));
        insertUser(tenantId, projectionUserId(tenantId, "charlie"), projectionUsername(tenantId, "charlie"));
        insertUser(tenantId, projectionUserId(tenantId, "dave"), projectionUsername(tenantId, "dave"));
        insertEmployee(tenantId, projectionEmployeeId(tenantId, "alice"), organizationId, departmentId,
                "E-PROJ-001", "Alice Employee", false);
        insertEmployee(tenantId, projectionEmployeeId(tenantId, "charlie"), organizationId, departmentId,
                "E-PROJ-003", "Charlie Employee", false);
        insertEmployee(tenantId, projectionEmployeeId(tenantId, "dave"), organizationId, departmentId,
                "E-PROJ-004", "Dave Employee", true);
        insertEmployeeAccount(tenantId, projectionEmployeeAccountId(tenantId, "alice"),
                projectionEmployeeId(tenantId, "alice"), projectionUserId(tenantId, "alice"), false);
        insertEmployeeAccount(tenantId, projectionEmployeeAccountId(tenantId, "charlie"),
                projectionEmployeeId(tenantId, "charlie"), projectionUserId(tenantId, "charlie"), true);
        insertEmployeeAccount(tenantId, projectionEmployeeAccountId(tenantId, "dave"),
                projectionEmployeeId(tenantId, "dave"), projectionUserId(tenantId, "dave"), false);
    }

    private void insertUser(String tenantId, String id, String username) {
        jdbcTemplate.update("""
                        insert into iam_user (
                            id, tenant_id, title, username, password_hash, password_status,
                            enabled, deleted, auth_user_id, auth_module_alias
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                id, tenantId, username, username, "test-password-hash", "ACTIVE",
                Boolean.TRUE, Boolean.FALSE, id, UserAccountService.MODULE_ALIAS);
    }

    private void insertOrganization(String tenantId, String id, String code, String title) {
        jdbcTemplate.update("""
                        insert into iam_organization (
                            id, tenant_id, title, code, enabled, deleted
                        ) values (?, ?, ?, ?, ?, ?)
                        """,
                id, tenantId, title, code, Boolean.TRUE, Boolean.FALSE);
    }

    private void insertDepartment(String tenantId, String id, String organizationId, String code, String title) {
        jdbcTemplate.update("""
                        insert into iam_department (
                            id, tenant_id, title, organization_id, code, enabled, deleted
                        ) values (?, ?, ?, ?, ?, ?, ?)
                        """,
                id, tenantId, title, organizationId, code, Boolean.TRUE, Boolean.FALSE);
    }

    private String projectionOrganizationId(String tenantId) {
        return projectionId("org", tenantId, "main");
    }

    private String projectionDepartmentId(String tenantId) {
        return projectionId("dept", tenantId, "main");
    }

    private String projectionUserId(String tenantId, String code) {
        return projectionId("user", tenantId, code);
    }

    private String projectionEmployeeId(String tenantId, String code) {
        return projectionId("emp", tenantId, code);
    }

    private String projectionEmployeeAccountId(String tenantId, String code) {
        return projectionId("bind", tenantId, code);
    }

    private String projectionUsername(String tenantId, String code) {
        return code + "_projection_" + projectionTenantSuffix(tenantId);
    }

    private String projectionId(String prefix, String tenantId, String code) {
        return "projection_" + prefix + "_" + projectionTenantSuffix(tenantId) + "_" + code;
    }

    private String projectionTenantSuffix(String tenantId) {
        return Integer.toUnsignedString(tenantId.hashCode(), 36);
    }

    private void insertEmployee(String tenantId,
                                String id,
                                String organizationId,
                                String departmentId,
                                String employeeNo,
                                String title,
                                boolean deleted) {
        jdbcTemplate.update("""
                        insert into iam_employee (
                            id, tenant_id, title, organization_id, department_id, employee_no,
                            enabled, deleted
                        ) values (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                id, tenantId, title, organizationId, departmentId, employeeNo,
                Boolean.TRUE, deleted);
    }

    private void insertEmployeeAccount(String tenantId, String id, String employeeId, String userId, boolean deleted) {
        jdbcTemplate.update("""
                        insert into iam_employee_account (
                            id, tenant_id, employee_id, user_id, deleted
                        ) values (?, ?, ?, ?, ?)
                        """,
                id, tenantId, employeeId, userId, deleted);
    }
}
