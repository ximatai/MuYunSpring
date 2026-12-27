package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.database.core.metadata.DBInfo;
import net.ximatai.muyun.database.core.orm.*;
import net.ximatai.muyun.database.spring.boot.sql.annotation.EnableMuYunRepositories;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.iam.employee.*;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import java.time.Instant;
import net.ximatai.muyun.spring.common.identity.*;
import net.ximatai.muyun.spring.common.platform.*;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.security.FieldProtectionDefinition;
import net.ximatai.muyun.spring.common.security.FieldSignatureMode;
import net.ximatai.muyun.spring.platform.reference.StaticAbilityCatalog;
import org.junit.jupiter.params.provider.EnumSource;
import net.ximatai.muyun.spring.dynamic.metadata.*;
import net.ximatai.muyun.spring.dynamic.runtime.*;
import net.ximatai.muyun.spring.dynamic.schema.DynamicSchemaService;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import net.ximatai.muyun.spring.platform.support.TestDatabase;
import org.testcontainers.junit.jupiter.*;
import javax.sql.DataSource;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Executes the dependency subquery through the public record pagination entry point. */
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = ReferenceDependencyPaginationIT.Host.class)
class ReferenceDependencyPaginationIT {
    @Container static final TestDatabase postgres = new TestDatabase();
    @Autowired IDatabaseOperations<?> db;
    @Autowired RoleDao roleRows;
    @Autowired RoleActionDao actionRows;
    @Autowired AccountRoleGrantDao accountGrants;
    @Autowired EmploymentRoleGrantDao employmentGrants;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("muyun.database.repository-schema-mode", () -> "ENSURE");
    }

    @Test
    void exportIntersectsViewAtQueryTimeAndMatchesLiteralAccountIds() {
        String module = "sales.invoice";
        String account = "reader_1";
        var entity = new EntityDefinition("invoice", "scope_invoice", "Invoice",
                List.of(FieldDefinition.string("title", "Title")))
                .withCapabilities(EntityCapability.DATA_SCOPE, EntityCapability.EXCHANGE);
        var definition = new ModuleDefinition(module, "Invoices", List.of(entity));
        new DynamicSchemaService(db).ensureModule(definition);
        var roles = mock(RoleService.class);
        var catalog = mock(PlatformModuleActionService.class);
        when(catalog.requireExecutionPolicy(module, "view")).thenReturn(PlatformAction.VIEW.executionPolicy());
        var admin = mock(TenantAdminImplicitGrantPolicy.class);
        var policies = new RoleActionExecutionPolicyService(roles, mock(TenantApplicationService.class), admin, catalog);
        var scopes = new RoleDataScopeCriteriaService(roles, policies, admin,
                Optional.empty(), Optional.empty(), Optional.empty());
        var role = new Role();
        role.setId("invoice-reader");
        role.setDefaultReadScope(RoleDefaultScope.OWNER);
        var binding = EffectiveRoleGrant.account(role, account, ManagementScopeType.TENANT, "tenant-a");
        var view = new RoleAction();
        view.setDataScopePolicy(DataScopePolicy.ROLE_DEFAULT);
        var export = new RoleAction();
        export.setDataScopePolicy(DataScopePolicy.ASSIGNEE);
        when(roles.hasActionPermission(account, module, "view")).thenReturn(true);
        when(roles.hasActionPermission(account, module, "export")).thenReturn(true);
        when(roles.effectiveActionGrantsWithContext(account, module, "view"))
                .thenReturn(List.of(new EffectiveRoleActionGrant(view, binding)));
        when(roles.effectiveActionGrantsWithContext(account, module, "export"))
                .thenReturn(List.of(new EffectiveRoleActionGrant(export, binding)));

        try (var runtime = DynamicRecordRuntime.builder(db).build().register(definition)) {
            for (String tenant : List.of("tenant-a", "tenant-b")) {
                try (var ignored = TenantContext.use(tenant)) {
                    for (String kind : List.of("both", "view-only", "export-only", "similar-id")) {
                        var invoice = runtime.newRecord(module, "invoice");
                        invoice.setId(tenant + "-" + kind);
                        invoice.setValue("title", kind);
                        invoice.setAuthUserId("export-only".equals(kind) ? "other" : account);
                        invoice.setAuthAssigneeIds(switch (kind) {
                            case "view-only" -> "other";
                            case "similar-id" -> "readerX1";
                            default -> "another," + account;
                        });
                        runtime.entityService(module, "invoice").insert(invoice);
                    }
                }
            }
            try (var tenant = TenantContext.use("tenant-a");
                 var user = CurrentUserContext.use(CurrentUser.tenantUser(account, "Reader", "tenant-a"))) {
                var records = new DynamicRecordService(runtime, policies, scopes);
                assertThat(records.page(module, "invoice", Criteria.of(), PageRequest.of(1, 5)).getTotal()).isEqualTo(3);
                var page = records.pageForAction(module, "invoice", "export", Criteria.of(), PageRequest.of(1, 5));
                assertThat(page.getTotal()).isOne();
                assertThat(page.getRecords()).extracting(DynamicRecord::getId).containsExactly("tenant-a-both");
                when(roles.hasActionPermission(account, module, "view")).thenReturn(false);
                assertThatThrownBy(() -> records.pageForAction(module, "invoice", "export",
                        Criteria.of(), PageRequest.of(1, 5))).isInstanceOf(PlatformAccessDeniedException.class);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = DataScopePolicy.class, names = {"ASSIGNEE", "MEMBER"})
    void protectedEntitiesMatchWholeAccountIdsForPagingAndDiagnosis(DataScopePolicy policy) {
        String module = "sales.guarded";
        String account = "reader_1%";
        String table = "guarded_" + policy.getCode();
        var entity = new EntityDefinition("guarded", table, "Guarded", List.of(
                FieldDefinition.string("title", "Title"),
                FieldDefinition.string("memo", "Memo").length(128).protection(
                        new FieldProtectionDefinition(null, FieldSignatureMode.SIGNED, null))))
                .withCapabilities(EntityCapability.DATA_SCOPE);
        var definition = new ModuleDefinition(module, "Contracts", List.of(entity));
        new DynamicSchemaService(db).ensureModule(definition);
        var roles = mock(RoleService.class);
        var catalog = mock(PlatformModuleActionService.class);
        var admin = mock(TenantAdminImplicitGrantPolicy.class);
        var policies = new RoleActionExecutionPolicyService(roles, mock(TenantApplicationService.class), admin, catalog);
        var scopes = new RoleDataScopeCriteriaService(roles, policies, admin, Optional.empty(), Optional.empty(), Optional.empty());
        var role = new Role();
        role.setId("reviewers");
        var binding = EffectiveRoleGrant.account(role, account, ManagementScopeType.TENANT, "tenant-a");
        var action = new RoleAction();
        action.setDataScopePolicy(policy);
        when(roles.hasActionPermission(account, module, "view")).thenReturn(true);
        when(roles.effectiveActionGrantsWithContext(account, module, "view"))
                .thenReturn(List.of(new EffectiveRoleActionGrant(action, binding)));
        when(catalog.requireExecutionPolicy(module, "view")).thenReturn(PlatformAction.VIEW.executionPolicy());
        var reader = CurrentUser.tenantUser(account, "Reader", "tenant-a");
        var access = mock(RoleAdministrationAccess.class);
        when(access.requireAdministrator()).thenReturn("tenant-a");
        when(access.requireTarget("tenant-a", account)).thenReturn(reader);

        try (var runtime = DynamicRecordRuntime.builder(db).fieldProtection(null, (field, value) -> "sig:" + value)
                .build().register(definition);
             var tenant = TenantContext.use("tenant-a");
             var user = CurrentUserContext.use(reader)) {
            var records = new DynamicRecordService(runtime, policies, scopes);
            var explanation = new RolePermissionExplanationService(roles, access, catalog, policies, scopes,
                    mock(StaticAbilityCatalog.class), runtime);
            var lists = List.of(account, account + ",other", "other," + account, "a," + account + ",b",
                    "readerX1%", "reader_1long", "x" + account, account + "x", "someone");
            for (int i = 0; i < lists.size(); i++) {
                var row = runtime.newRecord(module, "guarded");
                row.setId("record-" + i);
                row.setValue("title", "Record " + i).setValue("memo", "Protected");
                row.setAuthAssigneeIds(policy == DataScopePolicy.ASSIGNEE ? lists.get(i) : account);
                row.setAuthMemberIds(policy == DataScopePolicy.MEMBER ? lists.get(i) : account);
                runtime.entityService(module, "guarded").insert(row);
            }
            var page = records.page(module, "guarded", Criteria.of(), PageRequest.of(1, 10));
            assertThat(page.getTotal()).isEqualTo(4);
            assertThat(page.getRecords()).extracting(DynamicRecord::getId)
                    .containsExactlyInAnyOrder("record-0", "record-1", "record-2", "record-3");
            assertThat(explanation.explain(account, module, "view", "record-3").recordResult())
                    .isEqualTo(RolePermissionExplanation.RecordResult.MATCHED);
            assertThat(explanation.explain(account, module, "view", "record-4").recordResult())
                    .isEqualTo(RolePermissionExplanation.RecordResult.OUTSIDE_SCOPE_OR_MISSING);
        }
    }

    @Test
    void standardMutationsUseTheirPublishedPolicyIncludingTheBatchAlias() {
        String module = "sales.review";
        var entity = new EntityDefinition("review", "scope_review", "Review",
                List.of(FieldDefinition.string("title", "Title"))).withCapabilities(EntityCapability.DATA_SCOPE);
        var actions = List.of(PlatformAction.UPDATE, PlatformAction.DELETE, PlatformAction.BATCH_DELETE).stream()
                .map(action -> new EntityActionDefinition("review", action.code(), action.title(), true, null, null,
                        null, true, action == PlatformAction.DELETE, action.inheritActionCode(), null, null, null, null))
                .toList();
        var definition = ModuleDefinition.builder(module, "Reviews").entities(List.of(entity)).actions(actions).build();
        new DynamicSchemaService(db).ensureModule(definition);
        var roles = mock(RoleService.class);
        var admin = mock(TenantAdminImplicitGrantPolicy.class);
        var policies = new RoleActionExecutionPolicyService(roles, mock(TenantApplicationService.class),
                admin, mock(PlatformModuleActionService.class));
        var scopes = new RoleDataScopeCriteriaService(roles, policies, admin,
                Optional.empty(), Optional.empty(), Optional.empty());
        try (var runtime = DynamicRecordRuntime.builder(db).build().register(definition);
             var tenant = TenantContext.use("tenant-a");
             var user = CurrentUserContext.use(CurrentUser.tenantUser("editor", "Editor", "tenant-a"))) {
            var service = runtime.entityService(module, "review");
            var row = runtime.newRecord(module, "review");
            row.setId("review-1");
            row.setValue("title", "Initial");
            service.insert(row);
            var records = new DynamicRecordService(runtime, policies, scopes);
            var change = service.selectActiveRaw(row.getId());
            change.setValue("title", "Updated");
            assertThatThrownBy(() -> records.update(module, "review", change))
                    .isInstanceOf(PlatformAccessDeniedException.class);
            assertThat(service.selectActiveRaw(row.getId()).getValue("title")).isEqualTo("Initial");
            when(roles.hasActionPermission("editor", module, "update")).thenReturn(true);
            assertThat(records.update(module, "review", change)).isOne();
            when(roles.hasActionPermission("editor", module, "delete")).thenReturn(true);
            assertThatThrownBy(() -> records.delete(module, "review", row.getId()))
                    .isInstanceOf(PlatformAccessDeniedException.class);
            assertThat(service.selectActiveRaw(row.getId()).getValue("title")).isEqualTo("Updated");
            assertThat(records.deleteBatch(module, "review", List.of(row.getId()))).isOne();
            assertThat(service.selectActiveRaw(row.getId())).isNull();
        }
    }

    @Test
    void scopeFreeStandardReadsStillRequireActionAccessAndRetainTenantFiltering() {
        String module = "sales.category";
        var entity = new EntityDefinition("category", "scope_category", "Category",
                List.of(FieldDefinition.string("title", "Title")));
        var definition = new ModuleDefinition(module, "Categories", List.of(entity));
        new DynamicSchemaService(db).ensureModule(definition);
        var roles = mock(RoleService.class);
        var admin = mock(TenantAdminImplicitGrantPolicy.class);
        var policies = new RoleActionExecutionPolicyService(roles, mock(TenantApplicationService.class),
                admin, mock(PlatformModuleActionService.class));
        var scopes = new RoleDataScopeCriteriaService(roles, policies, admin,
                Optional.empty(), Optional.empty(), Optional.empty());
        try (var runtime = DynamicRecordRuntime.builder(db).build().register(definition)) {
            for (String tenant : List.of("tenant-a", "tenant-b")) {
                try (var ignored = TenantContext.use(tenant)) {
                    var row = runtime.newRecord(module, "category");
                    row.setId(tenant);
                    row.setValue("title", tenant);
                    runtime.entityService(module, "category").insert(row);
                }
            }
            try (var tenant = TenantContext.use("tenant-a");
                 var user = CurrentUserContext.use(CurrentUser.tenantUser("reader", "Reader", "tenant-a"))) {
                var records = new DynamicRecordService(runtime, policies, scopes);
                assertThatThrownBy(() -> records.page(module, "category", Criteria.of(), PageRequest.of(1, 5)))
                        .isInstanceOf(PlatformAccessDeniedException.class);
                when(roles.hasActionPermission("reader", module, "view")).thenReturn(true);
                assertThat(records.page(module, "category", Criteria.of(), PageRequest.of(1, 5)).getRecords())
                        .extracting(DynamicRecord::getId).containsExactly("tenant-a");
                assertThat(records.select(module, "category", "tenant-b")).isNull();
            }
        }
    }

    @ParameterizedTest(name = "source cross tenant={0}, target cross tenant={1}")
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void dependencyUnionKeepsExactRecordsAndTotalsAcrossPages(boolean sourceCrossTenant, boolean targetCrossTenant) {
        var target = new EntityDefinition("student", "scope_student", "Student", List.of(FieldDefinition.string("title", "Title")))
                .withCapabilities(EntityCapability.DATA_SCOPE);
        var source = new EntityDefinition("score", "scope_score", "Score", List.of(
                FieldDefinition.string("title", "Title"), new FieldDefinition("studentId", "student_id", FieldType.STRING, "Student")))
                .withCapabilities(EntityCapability.DATA_SCOPE);
        var targetModule = new ModuleDefinition("school.student", "Students", List.of(target));
        var sourceModule = new ModuleDefinition("sales.score", "Scores", List.of(source));
        var schema = new DynamicSchemaService(db);
        schema.ensureModule(targetModule); schema.ensureModule(sourceModule);
        db.execute("delete from scope_score"); db.execute("delete from scope_student");
        try (var runtime = DynamicRecordRuntime.builder(db).build().register(targetModule).register(sourceModule)) {
            for (String tenant : List.of("tenant-a", "tenant-b")) {
                try (var scope = TenantContext.use(tenant)) {
                    // owner and assignee overlap on 'both': OR grants must never duplicate source rows.
                    for (String kind : List.of("owner", "assignee", "both", "denied", "deleted")) {
                        var student = runtime.newRecord("school.student", "student");
                        student.setId(tenant + "-" + kind); student.setValue("title", kind);
                        student.setAuthUserId(List.of("owner", "both", "deleted").contains(kind) ? "reader" : "other");
                        student.setAuthAssigneeIds(List.of("assignee", "both").contains(kind) ? "reader" : "other");
                        runtime.entityService("school.student", "student").insert(student);
                        if (kind.equals("deleted")) db.execute("update scope_student set deleted=true where id=?", student.getId());
                        // Every source tenant also references targets from the other tenant.
                        for (String sourceTenant : List.of("tenant-a", "tenant-b")) {
                            try (var sourceScope = TenantContext.use(sourceTenant)) {
                                var score = runtime.newRecord("sales.score", "score");
                                score.setId(sourceTenant + "-" + student.getId());
                                score.setValue("title", "OPEN"); score.setValue("studentId", student.getId());
                                runtime.entityService("sales.score", "score").insert(score);
                            }
                        }
                    }
                }
            }
            db.execute("delete from iam_employment_role_grant"); db.execute("delete from iam_account_role_grant"); db.execute("delete from iam_role_action"); db.execute("delete from iam_role");
            var employees = mock(EmployeeService.class);
            var positions = mock(EmployeePositionService.class);
            var employeeAccounts = mock(EmployeeAccountService.class);
            var employee = new Employee(); employee.setId("employee"); employee.setEnabled(true);
            var position = new EmployeePosition(); position.setId("position"); position.setEmployeeId("employee"); position.setEnabled(true);
            when(employeeAccounts.employeeIdOfUser("reader")).thenReturn("employee");
            when(employees.selectActiveRaw("employee")).thenReturn(employee);
            when(positions.activePositionsForRoleResolution("employee")).thenReturn(List.of(position));
            var roles = new RoleService(roleRows, accountGrants, employmentGrants, actionRows, tenant -> { },
                    RoleActionGrantVerifier.platformActionsOnly(), mock(UserAccountService.class), employees,
                    positions, employeeAccounts, mock(OrganizationService.class),
                    mock(TenantApplicationService.class),
                    new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));
            var dependency = grant("source-platform", "sales.score", DataScopePolicy.REFERENCE_DEPENDENCY, sourceCrossTenant);
            dependency.setReferenceFieldId("studentId"); dependency.setReferenceActionCode("view");
            actionRows.updateById(dependency);
            grant("owner-platform", "school.student", DataScopePolicy.OWNER, targetCrossTenant);
            grant("assignee-platform", "school.student", DataScopePolicy.ASSIGNEE, targetCrossTenant);
            ReferenceDependencyScopeResolver resolver = request -> Optional.of(new ReferenceDependencyScopePlan(
                    "studentId", "school.student", "student", "public", "scope_student",
                    Map.of("id", "id", "tenantId", "tenant_id", "deleted", "deleted", "authUserId", "auth_user_id",
                            "authAssigneeIds", "auth_assignee_ids"), DBInfo.Type.POSTGRESQL));
            var catalog = mock(PlatformModuleActionService.class);
            when(catalog.requireExecutionPolicy("school.student", "view")).thenReturn(PlatformAction.VIEW.executionPolicy());
            var admin = mock(TenantAdminImplicitGrantPolicy.class);
            var policies = new RoleActionExecutionPolicyService(
                    roles, mock(TenantApplicationService.class), admin, catalog);
            var scopes = new RoleDataScopeCriteriaService(roles, policies, admin,
                    Optional.empty(), Optional.empty(), Optional.of(resolver));
            var records = new DynamicRecordService(runtime, new AllowAllActionExecutionPolicyService(), scopes);
            var expected = new TreeSet<String>();
            for (String sourceTenant : sourceCrossTenant && targetCrossTenant ? List.of("tenant-a", "tenant-b") : List.of("tenant-a"))
                for (String targetTenant : targetCrossTenant ? List.of("tenant-a", "tenant-b") : List.of("tenant-a"))
                    for (String kind : List.of("owner", "assignee", "both")) expected.add(sourceTenant + "-" + targetTenant + "-" + kind);
            try (var tenant = TenantContext.use("tenant-a");
                 var user = CurrentUserContext.use(CurrentUser.tenantUser("reader", "Reader", "tenant-a"))) {
                // This source has view only. A query explicitly declared independent cannot inherit it a second time.
                var independent = new ActionExecutionPolicy("query", PlatformActionLevel.LIST, ActionAccessMode.AUTH_REQUIRED,
                        true, true, ActionDefaultGrantPolicy.NONE, null);
                var context = ActionExecutionContext.ofPolicy("sales.score", independent, Set.of(), CurrentUserContext.currentUser());
                assertThatThrownBy(() -> policies.requireAuthorized(context)).isInstanceOf(PlatformAccessDeniedException.class);
                assertThat(roles.effectiveActionGrantsWithContext("reader", "sales.score", independent.permissionActionCode()))
                        .isEmpty();
                var actual = new ArrayList<String>();
                for (int page = 1; page <= (expected.size() + 1) / 2 + 1; page++) {
                    var result = records.page("sales.score", "score", Criteria.of().eq("title", "OPEN"), PageRequest.of(page, 2), Sort.asc("id"));
                    assertThat(result.getTotal()).isEqualTo(expected.size());
                    actual.addAll(result.getRecords().stream().map(DynamicRecord::getId).toList());
                }
                assertThat(actual).containsExactlyElementsOf(expected);
                var all = records.page("sales.score", "score", Criteria.of().eq("title", "OPEN"), PageRequest.of(1, 100), Sort.asc("id"));
                assertThat(all.getRecords().stream().map(DynamicRecord::getId)).containsExactlyElementsOf(actual);
                assertThat(records.page("sales.score", "score", Criteria.of().eq("title", "CLOSED"), PageRequest.of(1, 2)).getTotal()).isZero();
                when(catalog.requireExecutionPolicy("school.student", "view"))
                        .thenThrow(new PlatformAccessDeniedException("target disabled"));
                assertThat(records.page("sales.score", "score", Criteria.of(), PageRequest.of(1, 2)).getTotal()).isZero();
            }
        }
    }

    private RoleAction grant(String roleId, String module, DataScopePolicy policy, boolean crossTenant) {
        var role = new Role(); role.setId(roleId); role.setTitle(roleId); role.setAssignmentType(RoleAssignmentType.EMPLOYMENT);
        role.setOwnerScopeType(RoleOwnerScopeType.PLATFORM); role.setOwnerScopeKey("platform:"); role.setSharePolicy(RoleSharePolicy.PLATFORM);
        EntityLifecycle.prepareInsert(role, Instant.now()); roleRows.insert(role);
        var binding = new EmploymentRoleGrant(); binding.setRoleId(roleId); binding.setEmployeePositionId("position"); binding.setTenantId("tenant-a");
        EntityLifecycle.prepareInsert(binding, Instant.now()); employmentGrants.insert(binding);
        var grant = new RoleAction(); grant.setRoleId(roleId); grant.setDataScopePolicy(policy);
        grant.setModuleAlias(module); grant.setActionCode("view");
        // Platform-owned roles are the only fixtures allowed to grant ALL_TENANTS.
        grant.setTenantId(null); grant.setTenantScopePolicy(crossTenant ? TenantScopePolicy.ALL_TENANTS : TenantScopePolicy.CURRENT_TENANT);
        EntityLifecycle.prepareInsert(grant, Instant.now()); actionRows.insert(grant);
        return grant;
    }

    @SpringBootConfiguration @EnableAutoConfiguration
    @EnableMuYunRepositories(basePackageClasses = RoleDao.class)
    static class Host {
        @Bean DataSource dataSource() { return DataSourceBuilder.create().url(postgres.getJdbcUrl()).username(postgres.getUsername())
                .password(postgres.getPassword()).driverClassName(postgres.getDriverClassName()).build(); }
    }
}
