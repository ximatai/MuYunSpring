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
import net.ximatai.muyun.spring.platform.web.StaticModuleDefinitionCatalog;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import net.ximatai.muyun.spring.ability.deletion.DeletionRecoveryAbility;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.platform.application.Application;
import net.ximatai.muyun.spring.platform.deletion.DeletionEntry;
import net.ximatai.muyun.spring.platform.deletion.RecycleBinItem;
import net.ximatai.muyun.spring.platform.deletion.RestoreEntryResult;
import net.ximatai.muyun.spring.platform.deletion.RestoreReport;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.platform.module.ModuleKind;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.iam.user.LoginResult;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.PasswordHashingService;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.iam.user.UserSession;
import net.ximatai.muyun.spring.iam.role.Role;
import net.ximatai.muyun.spring.iam.role.RoleAssignmentType;
import net.ximatai.muyun.spring.iam.role.RoleDefaultScope;
import net.ximatai.muyun.spring.iam.role.RoleKind;
import net.ximatai.muyun.spring.iam.role.RoleOwnerScopeType;
import net.ximatai.muyun.spring.iam.role.RoleSharePolicy;
import net.ximatai.muyun.spring.iam.logging.LoginAuditGovernanceService;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstance;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstanceDao;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTask;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskDao;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskKind;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashSet;
import net.ximatai.muyun.spring.platform.web.ModuleExecutionPlanCatalog;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.StreamSupport;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccountHttpIT extends ApplicationHttpFixture {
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
        String tenant = provisionTenant("pat_perm_" + suffix);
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
        String tenantId = provisionTenant("ref_contract_" + suffix);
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
        String tenant = provisionTenant("job_http_" + suffix);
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
    void shouldDeliverRoleScopeFormDefaultsAsWireCodesAndEnforceTheSelectedScopeOnCreate() {
        String token = issueSuperAdminSessionToken();
        try {
            String suffix = Long.toUnsignedString(System.nanoTime(), 36);
            String tenantId = provisionTenant("role_scope_" + suffix);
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
        grantTenantScopedEmploymentAction(tenantId, viewUserId, "view_" + suffix, PlatformAction.VIEW);
        String employeeId = "rv_target_emp_" + suffix;
        insertEmployee(tenantId, employeeId, "rv_org_view_" + suffix, "rv_dept_view_" + suffix,
                "VIEW-" + suffix, "Visible employee", false);
        insertEmployeeAccount(tenantId, "rv_target_link_" + suffix, employeeId, visibleRecordId, false);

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
        assertThat(visibleDetail.getBody().path("employeeNo").asText()).isEqualTo("VIEW-" + suffix);
        assertThat(visibleDetail.getBody().path("employeeTitle").asText()).isEqualTo("Visible employee");
        assertThat(visibleDetail.getBody().has("employeeId")).isFalse();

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
}
