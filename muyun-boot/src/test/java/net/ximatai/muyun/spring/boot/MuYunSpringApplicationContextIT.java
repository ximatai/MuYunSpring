package net.ximatai.muyun.spring.boot;

import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.iam.organization.Organization;
import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.database.core.orm.Criteria;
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
import net.ximatai.muyun.spring.platform.module.StaticServiceAbilityCompiler;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import net.ximatai.muyun.spring.web.RequestTenantVerifier;
import net.ximatai.muyun.spring.web.ScopedWeb;
import net.ximatai.muyun.spring.web.endpoint.ResolvedWebEndpoint;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord;
import net.ximatai.muyun.spring.platform.application.ApplicationService;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccountService;
import net.ximatai.muyun.spring.platform.module.ModuleEntryType;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlService;
import net.ximatai.muyun.spring.platform.dictionary.DictionaryCategory;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.iam.role.Role;
import net.ximatai.muyun.spring.iam.role.RoleAssignmentType;
import net.ximatai.muyun.spring.iam.role.DataScopePolicy;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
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
import java.util.stream.StreamSupport;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuYunSpringApplicationContextIT extends ApplicationHttpFixture {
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
            tenantId = provisionTenant("org_seed_" + suffix);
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
        String tenant = provisionTenant("label_" + suffix), user = "labeluser_" + suffix;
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
        Files.writeString(runtimeLogDirectory.resolve("http-download.log"), marker);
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
}
