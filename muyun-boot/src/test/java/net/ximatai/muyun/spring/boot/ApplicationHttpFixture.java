package net.ximatai.muyun.spring.boot;

import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.department.Department;
import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.platform.web.StaticModuleDefinitionCatalog;
import net.ximatai.muyun.spring.platform.web.StaticRecordReadProjectionService;
import net.ximatai.muyun.spring.platform.reference.StaticAbilityCatalog;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpointCatalog;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordService;
import net.ximatai.muyun.spring.platform.application.Application;
import net.ximatai.muyun.spring.platform.application.ApplicationService;
import net.ximatai.muyun.spring.platform.deletion.RecycleBinFacade;
import net.ximatai.muyun.spring.platform.deletion.StaticDeletionRecoveryResourceResolver;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.platform.module.ModuleActionContribution;
import net.ximatai.muyun.spring.platform.module.ModuleActionContributionRegistrar;
import net.ximatai.muyun.spring.platform.module.ModuleActionSourceType;
import net.ximatai.muyun.spring.platform.module.ModuleKind;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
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
import net.ximatai.muyun.spring.platform.dictionary.DictionaryCategoryService;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.iam.user.PasswordStatus;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.iam.user.UserSession;
import net.ximatai.muyun.spring.iam.user.UserSessionDao;
import net.ximatai.muyun.spring.iam.user.UserSessionService;
import net.ximatai.muyun.spring.iam.role.Role;
import net.ximatai.muyun.spring.iam.role.RoleAssignmentType;
import net.ximatai.muyun.spring.iam.role.RoleDefaultScope;
import net.ximatai.muyun.spring.iam.role.RoleKind;
import net.ximatai.muyun.spring.iam.role.RoleOwnerScopeType;
import net.ximatai.muyun.spring.iam.role.RoleService;
import net.ximatai.muyun.spring.iam.role.RoleSharePolicy;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import net.ximatai.muyun.spring.platform.support.TestDatabase;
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
import java.util.Comparator;
import java.util.LinkedHashSet;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = MuYunSpringApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
abstract class ApplicationHttpFixture {
    @Container
    static final TestDatabase postgres = new TestDatabase();

    static final PageRequest ALL = new PageRequest(0, Integer.MAX_VALUE);
    static Path runtimeLogDirectory;

    @Autowired
    net.ximatai.muyun.spring.platform.job.JobRegistry jobRegistry;

    @Autowired
    UserSessionService userSessionService;

    @Autowired
    UserSessionDao userSessionDao;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    StaticRecordReadProjectionService staticRecordReadProjectionService;

    @Autowired
    StaticAbilityCatalog staticAbilityCatalog;

    @Autowired
    StaticModuleDefinitionCatalog staticModuleDefinitionCatalog;

    @Autowired
    UserAccountService userAccountService;

    @Autowired
    RoleService roleService;

    @Autowired
    ApplicationService applicationService;

    @Autowired
    PlatformModuleService moduleService;

    @Autowired
    ModuleMetadataOrchestrationService metadataOrchestrationService;

    @Autowired
    MetadataRelationChangeSetPreviewService metadataChangeSetPreviewService;

    @Autowired
    MetadataRelationChangeSetApplyService metadataChangeSetApplyService;

    @Autowired
    ModuleMetadataRelationService moduleMetadataRelationService;

    @Autowired
    ModuleActionContributionRegistrar moduleActionRegistrar;

    @Autowired
    PlatformDynamicRuntimeRefreshService dynamicRuntimeRefreshService;

    @Autowired
    DynamicRecordService dynamicRecordService;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    PlatformPageDefinitionService pageDefinitionService;

    @Autowired
    PlatformPresentationVariantService presentationVariantService;

    @Autowired
    PlatformPresentationRevisionService presentationRevisionService;

    @Autowired
    PlatformPresentationRevisionPublishService presentationRevisionPublishService;

    @Autowired
    EmployeeService employeeService;

    @Autowired
    TenantService tenantService;

    @Autowired
    TenantApplicationService tenantApplicationService;

    @Autowired
    DictionaryCategoryService dictionaryCategoryService;

    @Autowired
    StaticDeletionRecoveryResourceResolver staticDeletionRecoveryResourceResolver;

    @Autowired
    RecycleBinFacade recycleBinFacade;

    @Autowired
    RegisteredWebEndpointCatalog registeredWebEndpointCatalog;

    @Autowired
    ApplicationContext applicationContext;

    TestRestTemplate restTemplate;

    @LocalServerPort
    int port;

    @BeforeEach
    void setUpRestTemplate() {
        restTemplate = new TestRestTemplate(new RestTemplateBuilder()
                .rootUri("http://localhost:" + port + "/api"));
    }

    static Path createRuntimeLogDirectory() {
        try {
            return Files.createTempDirectory("muyun-runtime-log-it-");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("failed to create runtime log integration-test directory", ex);
        }
    }

    @AfterAll
    static void deleteRuntimeLogDirectory() throws java.io.IOException {
        try (Stream<Path> files = Files.walk(runtimeLogDirectory)) {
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
        runtimeLogDirectory = createRuntimeLogDirectory();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", postgres::getDriverClassName);
        registry.add("muyun.database.repository-schema-mode", () -> "ENSURE");
        registry.add("muyun.platform.runtime-log.directory", () -> runtimeLogDirectory.toString());
        registry.add("logging.file.name", () -> runtimeLogDirectory.resolve("application.log").toString());
    }

    JsonNode fieldSchema(JsonNode fields, String name) {
        for (JsonNode field : fields) {
            if (name.equals(field.path("name").asText())) {
                return field;
            }
        }
        throw new AssertionError("missing query schema field: " + name);
    }

    @Autowired net.ximatai.muyun.spring.iam.tenant.TenantDao tenantRows;

    String insertActiveTenant(String alias) {
        return new TenantFixtures(tenantRows, tenantApplicationService, tenantService).active(alias);
    }

    String provisionTenant(String alias) {
        return new TenantFixtures(tenantRows, tenantApplicationService, tenantService).provision(alias);
    }

    void installDynamicReferenceTarget(String applicationAlias, String moduleAlias, String entityAlias) {
        installDynamicReferenceTarget(applicationAlias, moduleAlias, entityAlias, false);
    }

    void installDynamicReferenceTarget(String applicationAlias, String moduleAlias, String entityAlias, boolean recycleBin) {
        installDynamicReferenceTarget(applicationAlias, moduleAlias, entityAlias,
                recycleBin ? Map.of(EntityCapability.RECYCLE_BIN, true) : Map.of());
    }

    void installDynamicReferenceTarget(String applicationAlias, String moduleAlias, String entityAlias,
                                       Map<EntityCapability, Boolean> capabilities, PlatformAction... additionalActions) {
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
                if (Boolean.TRUE.equals(capabilities.get(EntityCapability.ORGANIZATION_BOUND))) {
                    module.setMainCapabilityDeclarations(Set.of("DATA_SCOPE", "ORGANIZATION_BOUND"));
                }
                moduleService.insert(module);
                var actions = new java.util.ArrayList<>(List.of(PlatformAction.MENU, PlatformAction.CREATE,
                        PlatformAction.VIEW, PlatformAction.UPDATE));
                actions.addAll(List.of(additionalActions));
                if (capabilities.containsKey(EntityCapability.EXCHANGE)) {
                    actions.add(PlatformAction.QUERY);
                    actions.add(PlatformAction.EXPORT);
                }
                boolean dataScope = capabilities.getOrDefault(EntityCapability.DATA_SCOPE, true);
                moduleActionRegistrar.registerAll(actions.stream()
                        .map(action -> dynamicStandardAction(moduleAlias, entityAlias, action, dataScope))
                        .toList());

                ModuleMainMetadataCreationResult main = metadataOrchestrationService.createMainMetadata(moduleAlias,
                        new ModuleMainMetadataCreateCommand(entityAlias, "Dynamic reference target", null,
                                applicationAlias + "_" + entityAlias, dataScope));
                if (capabilities.containsKey(EntityCapability.RECYCLE_BIN)) {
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
                var mutableCapabilities = new java.util.LinkedHashMap<>(capabilities);
                mutableCapabilities.remove(EntityCapability.DATA_SCOPE);
                mutableCapabilities.remove(EntityCapability.ORGANIZATION_BOUND);
                MetadataRelationChangeSetPreviewCommand proposal = new MetadataRelationChangeSetPreviewCommand(
                        main.metadata().getVersion(), mutableCapabilities, List.of(new MetadataFieldChangeSetDraft(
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

    void publishDynamicReferenceTargetPage(String moduleAlias) {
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

    void openTenantApplication(String tenantId, String applicationAlias) {
        try (TenantContext.Scope ignored = TenantContext.system("open dynamic reference fixture application")) {
            Set<String> applications = new LinkedHashSet<>(tenantApplicationService.openedApplicationAliases(tenantId));
            applications.add(applicationAlias);
            tenantApplicationService.configureApplications(tenantId, applications);
        }
    }

    private ModuleActionContribution dynamicStandardAction(String moduleAlias, String entityAlias,
                                                            PlatformAction action, boolean dataScope) {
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
                action.dataAuthFor(dataScope),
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

    String insertDynamicReferenceTarget(String moduleAlias,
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

    void grantTenantScopedEmploymentAction(String tenantId,
                                                   String userId,
                                                   String roleSuffix,
                                                   PlatformAction action) {
        grantTenantScopedEmploymentAction(tenantId, userId, roleSuffix, UserAccountService.MODULE_ALIAS, action);
    }

    void grantTenantScopedEmploymentAction(String tenantId,
                                                   String userId,
                                                   String roleSuffix,
                                                   String moduleAlias,
                                                   PlatformAction action) {
        grantTenantScopedEmploymentAction(tenantId, userId, roleSuffix, moduleAlias, action, RoleDefaultScope.ALL);
    }

    void grantTenantScopedEmploymentAction(String tenantId,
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

    Role employmentRole(String roleId, String tenantId, String title, RoleKind roleKind) {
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

    void insertLoginAuditEvent(String eventId, String tenantId, String operatorId, String account,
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

    String loginOperatorId(String suffix, int index) {
        return "login_operator_" + suffix + "_" + String.format("%02d", index);
    }

    String issueSuperAdminSessionToken() {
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

    String tokenHash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    HttpHeaders bearerHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    JsonNode roleScopeFormDefaults(String token, String selectionKey) {
        ResponseEntity<JsonNode> response = restTemplate.exchange("/iam.role/page-context/form-defaults",
                HttpMethod.GET, new HttpEntity<>(roleScopeHeaders(token, selectionKey)), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    HttpHeaders roleScopeHeaders(String token, String selectionKey) {
        HttpHeaders headers = bearerHeaders(token);
        headers.set("X-MuYun-Page-Selection", "{\"kind\":\"roleScope\",\"key\":\"" + selectionKey + "\"}");
        return headers;
    }

    UserSession onlyActiveSession(List<UserSession> sessions) {
        List<UserSession> activeSessions = sessions.stream()
                .filter(session -> session.getRevokedAt() == null)
                .toList();
        assertThat(activeSessions).hasSize(1);
        return activeSessions.getFirst();
    }

    boolean columnExists(String tableName, String columnName) {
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

    void seedUserEmployeeProjectionRecords(String tenantId) {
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

    void insertUser(String tenantId, String id, String username) {
        jdbcTemplate.update("""
                        insert into iam_user (
                            id, tenant_id, title, username, password_hash, password_status,
                            enabled, deleted, auth_user_id, auth_module_alias
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                id, tenantId, username, username, "test-password-hash", PasswordStatus.NORMAL.getCode(),
                Boolean.TRUE, Boolean.FALSE, id, UserAccountService.MODULE_ALIAS);
    }

    void insertOrganization(String tenantId, String id, String code, String title) {
        jdbcTemplate.update("""
                        insert into iam_organization (
                            id, tenant_id, title, code, enabled, deleted
                        ) values (?, ?, ?, ?, ?, ?)
                        """,
                id, tenantId, title, code, Boolean.TRUE, Boolean.FALSE);
    }

    void insertDepartment(String tenantId, String id, String organizationId, String code, String title) {
        jdbcTemplate.update("""
                        insert into iam_department (
                            id, tenant_id, title, organization_id, code, enabled, deleted
                        ) values (?, ?, ?, ?, ?, ?, ?)
                        """,
                id, tenantId, title, organizationId, code, Boolean.TRUE, Boolean.FALSE);
    }

    String projectionOrganizationId(String tenantId) {
        return projectionId("org", tenantId, "main");
    }

    String projectionDepartmentId(String tenantId) {
        return projectionId("dept", tenantId, "main");
    }

    String projectionUserId(String tenantId, String code) {
        return projectionId("user", tenantId, code);
    }

    String projectionEmployeeId(String tenantId, String code) {
        return projectionId("emp", tenantId, code);
    }

    String projectionEmployeeAccountId(String tenantId, String code) {
        return projectionId("bind", tenantId, code);
    }

    String projectionUsername(String tenantId, String code) {
        return code + "_projection_" + projectionTenantSuffix(tenantId);
    }

    String projectionId(String prefix, String tenantId, String code) {
        return "projection_" + prefix + "_" + projectionTenantSuffix(tenantId) + "_" + code;
    }

    String projectionTenantSuffix(String tenantId) {
        return Integer.toUnsignedString(tenantId.hashCode(), 36);
    }

    void insertEmployee(String tenantId,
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

    void insertEmployeeAccount(String tenantId, String id, String employeeId, String userId, boolean deleted) {
        jdbcTemplate.update("""
                        insert into iam_employee_account (
                            id, tenant_id, employee_id, user_id, deleted
                        ) values (?, ?, ?, ?, ?)
                        """,
                id, tenantId, employeeId, userId, deleted);
    }

    String issueActiveSessionToken(String tenantId, String userId, String username) {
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
}
