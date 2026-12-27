package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.database.core.metadata.DBInfo;
import net.ximatai.muyun.database.core.orm.CompiledCriteria;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.CriteriaSqlCompiler;
import net.ximatai.muyun.spring.ability.OrganizationBoundAbility;
import net.ximatai.muyun.spring.ability.StandardBusinessService;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaService;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountDao;
import net.ximatai.muyun.spring.platform.reference.StaticAbilityCatalog;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import net.ximatai.muyun.spring.common.identity.ActingContext;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.BusinessPrincipal;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.platform.ActionAccessMode;
import net.ximatai.muyun.spring.common.platform.ActionDefaultGrantPolicy;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaResult;
import net.ximatai.muyun.spring.common.platform.DataScopeFieldMapping;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.common.platform.ReferenceDependencyScopePlan;
import net.ximatai.muyun.spring.common.platform.ReferenceDependencyScopeResolver;
import net.ximatai.muyun.spring.iam.department.DepartmentService;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleDataScopeCriteriaServiceTest {
    private final CriteriaSqlCompiler compiler = new CriteriaSqlCompiler();

    @Test
    void grantAuthorityUsesFinalPermissionCodesIndependentlyOfReviewWarnings() {
        assertThat(RoleAdministrationPolicy.reserved(new GrantableAction("sales.contract", "approveAccess",
                "managePermissions", "Access", true, true))).isTrue();
        assertThat(RoleAdministrationPolicy.reserved(new GrantableAction("iam.organization", "changeModules",
                "manageModuleAccess", "Modules", true, true))).isTrue();
        assertThat(RoleAdministrationPolicy.reserved(GrantableAction.ofPlatformDefaults("sales.contract",
                PlatformAction.EXPORT))).isFalse();
    }

    @Test
    void staticOrganizationBoundarySurvivesDisabledActionScopeAndMissingEmploymentContext() {
        var roles = mock(RoleService.class);
        var organizations = mock(OrganizationService.class);
        when(organizations.selfAndDescendantIds("east")).thenReturn(List.of("east", "branch"));
        var scopes = new RoleDataScopeCriteriaService(roles, mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class), Optional.of(organizations), Optional.empty(), Optional.empty());
        class BoundService extends StandardBusinessService<UserAccount> implements OrganizationBoundAbility<UserAccount> {
            BoundService() { super("sales.contract", UserAccount.class, mock(UserAccountDao.class)); }
            @Override public DataScopeCriteriaService getDataScopeCriteriaService() { return scopes; }
        }
        var service = new BoundService();
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("statics", new StaticAbilityCatalog(List.of(service)));
        scopes.models(beans.getBeanProvider(StaticAbilityCatalog.class), null);
        var policy = ActionExecutionPolicy.standard(PlatformAction.VIEW, false);
        var source = effectiveRoleGrant("reader", RoleAssignmentType.EMPLOYMENT, "job", "east", "sales", "job");
        var missing = effectiveRoleGrant("missing", RoleAssignmentType.EMPLOYMENT, "other", null, null, "other");
        when(roles.effectiveActionGrantsWithContext("user", "sales.contract", "view"))
                .thenReturn(List.of(effectiveActionGrant(grant(DataScopePolicy.NONE, "reader"), source),
                        effectiveActionGrant(grant(DataScopePolicy.ALL, "missing"), missing)))
                .thenReturn(List.of(effectiveActionGrant(grant(DataScopePolicy.ALL, "missing"), missing)));
        try (var ignored = CurrentUserContext.use(CurrentUser.tenantUser("user", "User", "tenant", "west"))) {
            var result = service.readScopeByPolicy(policy, Criteria.of().eq("title", "contract"));
            assertThat(result.restricted()).isTrue();
            assertThat(result.crossTenant()).isFalse();
            var sql = compile(result.criteria());
            assertThat(sql.getSql()).contains("authOrganizationId", "title", " AND ");
            assertThat(sql.getParams()).containsValue("east").containsValue("branch").doesNotContainValue("west");
            assertThat(compile(service.readScopeByPolicy(policy, Criteria.of()).criteria()).getSql()).contains("1 = 0");
        }
    }

    @Test
    void shouldDenyWhenUserHasNoActionGrant() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view");
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql()).contains("\"status\" = :p0").contains("1 = 0");
    }

    @Test
    void shouldGiveTenantAdministratorUnrestrictedCurrentTenantDataScope() {
        RoleService roleService = mock(RoleService.class);
        TenantAdminImplicitGrantPolicy tenantAdminPolicy = mock(TenantAdminImplicitGrantPolicy.class);
        CurrentUser user = CurrentUser.tenantUser("user-1", "User", "tenant-a");
        when(tenantAdminPolicy.grants(user, "mr.expert", PlatformAction.QUERY.executionPolicy())).thenReturn(true);
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                tenantAdminPolicy,
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        DataScopeCriteriaResult result = service.resolveReadScope(
                "mr.expert",
                PlatformAction.QUERY.executionPolicy(),
                Criteria.of().eq("enabled", Boolean.TRUE),
                Optional.of(user)
        );

        assertThat(result.restricted()).isFalse();
        assertThat(result.crossTenant()).isFalse();
        assertThat(compile(result.criteria()).getSql()).contains("\"enabled\" = :p0").doesNotContain("1 = 0");
        verify(tenantAdminPolicy).grants(user, "mr.expert", PlatformAction.QUERY.executionPolicy());
        verify(roleService, never()).effectiveActionGrantsWithContext("user-1", "mr.expert", "view");
    }

    @Test
    void shouldUnionOwnerAndOrganizationScopes() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.OWNER),
                grant(DataScopePolicy.ORGANIZATION)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-1"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authUserId\" = :p1")
                .contains("\"authOrganizationId\" = :p2");
        assertThat(compiled.getParams()).containsEntry("p1", "user-1").containsEntry("p2", "org-1");
    }

    @Test
    void shouldApplyMappedOrganizationScopeField() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "iam.employee", "view",
                grant(DataScopePolicy.ORGANIZATION)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        DataScopeCriteriaResult result = service.resolveReadScope(
                "iam.employee",
                PlatformAction.QUERY.executionPolicy(),
                Criteria.of().eq("enabled", Boolean.TRUE),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-1")),
                DataScopeFieldMapping.of(null, "organizationId", "departmentId")
        );

        CompiledCriteria compiled = compile(result.criteria());
        assertThat(compiled.getSql())
                .contains("\"enabled\" = :p0")
                .contains("\"organizationId\" = :p1")
                .doesNotContain("authOrganizationId");
        assertThat(compiled.getParams()).containsEntry("p1", "org-1");
    }

    @Test
    void shouldApplyMappedOrganizationChildrenScopeField() {
        RoleService roleService = mock(RoleService.class);
        OrganizationService organizationService = mock(OrganizationService.class);
        whenActionGrants(roleService, "user-1", "iam.organization", "view",
                grant(DataScopePolicy.ORGANIZATION_AND_CHILDREN)
        );
        when(organizationService.selfAndDescendantIds("org-1")).thenReturn(List.of("org-1", "org-2"));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.of(organizationService),
                Optional.empty(),
                Optional.empty());

        DataScopeCriteriaResult result = service.resolveReadScope(
                "iam.organization",
                PlatformAction.QUERY.executionPolicy(),
                Criteria.of(),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-1")),
                DataScopeFieldMapping.of(null, "id", null)
        );

        CompiledCriteria compiled = compile(result.criteria());
        assertThat(compiled.getSql())
                .contains("\"id\" IN")
                .doesNotContain("authOrganizationId");
        assertThat(compiled.getParams().values()).contains("org-1", "org-2");
    }

    @Test
    void shouldLeaveCriteriaUnrestrictedWhenAnyGrantAllowsAllData() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.OWNER),
                grant(DataScopePolicy.ALL)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-1"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql()).isEqualTo("\"status\" = :p0");
    }

    @Test
    void ignoresCrossTenantMarkerWithoutAnAuthoritativePlatformRole() {
        RoleService roles = mock(RoleService.class);
        whenActionGrants(roles, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.ALL, "tenant-role", TenantScopePolicy.ALL_TENANTS));
        var service = new RoleDataScopeCriteriaService(roles, mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(), Optional.empty(), Optional.empty());
        var result = service.resolveReadScope("sales.contract", "query", Criteria.of(),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a")));
        assertThat(result.crossTenant()).isFalse();
        assertThat(result.restricted()).isFalse();
    }

    @Test
    void shouldMarkAllDataScopeAsCrossTenantWhenRoleAllowsAllTenants() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.ALL, "role-cross", TenantScopePolicy.ALL_TENANTS)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        DataScopeCriteriaResult result = service.resolveReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        assertThat(result.restricted()).isFalse();
        assertThat(result.crossTenant()).isTrue();
        assertThat(compile(result.criteria()).getSql()).isEqualTo("\"status\" = :p0");
    }

    @Test
    void shouldNotMarkCrossTenantWhenAllTenantRoleDoesNotContributeActionGrant() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.ALL, "role-current")
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        DataScopeCriteriaResult result = service.resolveReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        assertThat(result.restricted()).isFalse();
        assertThat(result.crossTenant()).isFalse();
        assertThat(compile(result.criteria()).getSql()).isEqualTo("\"status\" = :p0");
    }

    @Test
    void shouldKeepCurrentTenantAllScopedWhenMixedWithCrossTenantRestrictedGrant() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.ALL, "role-current"),
                grant(DataScopePolicy.OWNER, "role-cross", TenantScopePolicy.ALL_TENANTS)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        DataScopeCriteriaResult result = service.resolveReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compile(result.criteria());
        assertThat(result.restricted()).isTrue();
        assertThat(result.crossTenant()).isTrue();
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"tenantId\" = :p1")
                .contains("\"authUserId\" = :p2");
        assertThat(compiled.getParams()).containsEntry("p1", "tenant-a").containsEntry("p2", "user-1");
    }

    @Test
    void shouldNotMarkCrossTenantWhenAllTenantGrantContributesNoScope() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.ALL, "role-current"),
                grant(DataScopePolicy.NONE, "role-cross", TenantScopePolicy.ALL_TENANTS)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        DataScopeCriteriaResult result = service.resolveReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compile(result.criteria());
        assertThat(result.restricted()).isTrue();
        assertThat(result.crossTenant()).isFalse();
        assertThat(compiled.getSql()).contains("\"tenantId\" = :p1");
        assertThat(compiled.getParams()).containsEntry("p1", "tenant-a");
    }

    @Test
    void shouldKeepBusinessScopeWhenRoleAllowsAllTenants() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.OWNER, "role-cross", TenantScopePolicy.ALL_TENANTS)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        DataScopeCriteriaResult result = service.resolveReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compile(result.criteria());
        assertThat(result.restricted()).isTrue();
        assertThat(result.crossTenant()).isTrue();
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authUserId\" = :p1");
    }

    @Test
    void shouldDenyWhenOnlyGrantHasNoDataScope() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.NONE)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql()).contains("\"status\" = :p0").contains("1 = 0");
    }

    @Test
    void shouldApplyOrganizationAndChildrenScope() {
        RoleService roleService = mock(RoleService.class);
        OrganizationService organizationService = mock(OrganizationService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.ORGANIZATION_AND_CHILDREN)
        );
        when(organizationService.selfAndDescendantIds("org-1")).thenReturn(List.of("org-1", "org-1-1"));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.of(organizationService),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-1"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authOrganizationId\" IN (:p1_0, :p1_1)");
        assertThat(compiled.getParams()).containsEntry("p1_0", "org-1").containsEntry("p1_1", "org-1-1");
    }

    @Test
    void shouldResolveOrganizationScopeFromEffectiveRoleGrantContext() {
        RoleService roleService = mock(RoleService.class);
        when(roleService.effectiveActionGrantsWithContext("user-1", "sales.contract", "view")).thenReturn(List.of(
                effectiveActionGrant(grant(DataScopePolicy.ORGANIZATION, "employee-role"),
                        effectiveRoleGrant("employee-role", RoleAssignmentType.EMPLOYMENT,
                                "employee-1", "org-main", "dept-main", null)),
                effectiveActionGrant(grant(DataScopePolicy.ORGANIZATION, "position-role"),
                        effectiveRoleGrant("position-role", RoleAssignmentType.EMPLOYMENT,
                                "position-1", "org-branch", "dept-branch", "position-1"))
        ));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-account"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authOrganizationId\" = :p1")
                .contains("\"authOrganizationId\" = :p2");
        assertThat(compiled.getParams())
                .containsEntry("p1", "org-main")
                .containsEntry("p2", "org-branch");
    }

    @Test
    void shouldResolveAccountRoleOrganizationScopeFromManagementScope() {
        RoleService roleService = mock(RoleService.class);
        OrganizationService organizationService = mock(OrganizationService.class);
        when(roleService.effectiveActionGrantsWithContext("user-1", "sales.contract", "view")).thenReturn(List.of(
                effectiveActionGrant(grant(DataScopePolicy.ALL, "account-role"),
                        effectiveAccountRoleGrant("account-role", "user-1",
                                ManagementScopeType.ORGANIZATION, "org-admin"))
        ));
        when(organizationService.selfAndDescendantIds("org-admin")).thenReturn(List.of("org-admin", "org-child"));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.of(organizationService),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-account"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authOrganizationId\" IN (:p1_0, :p1_1)");
        assertThat(compiled.getParams()).containsEntry("p1_0", "org-admin")
                .containsEntry("p1_1", "org-child");
    }

    @Test
    void shouldApplyOrganizationChildrenScopePerEffectiveRoleGrantContext() {
        RoleService roleService = mock(RoleService.class);
        OrganizationService organizationService = mock(OrganizationService.class);
        when(roleService.effectiveActionGrantsWithContext("user-1", "sales.contract", "view")).thenReturn(List.of(
                effectiveActionGrant(grant(DataScopePolicy.ORGANIZATION_AND_CHILDREN, "employee-role"),
                        effectiveRoleGrant("employee-role", RoleAssignmentType.EMPLOYMENT,
                                "employee-1", "org-main", "dept-main", null)),
                effectiveActionGrant(grant(DataScopePolicy.ORGANIZATION_AND_CHILDREN, "position-role"),
                        effectiveRoleGrant("position-role", RoleAssignmentType.EMPLOYMENT,
                                "position-1", "org-branch", "dept-branch", "position-1"))
        ));
        when(organizationService.selfAndDescendantIds("org-main")).thenReturn(List.of("org-main", "org-main-child"));
        when(organizationService.selfAndDescendantIds("org-branch")).thenReturn(List.of("org-branch"));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.of(organizationService),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-account"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authOrganizationId\" IN (:p1_0, :p1_1)")
                .contains("\"authOrganizationId\" = :p2");
        assertThat(compiled.getParams().values())
                .contains("org-main", "org-main-child", "org-branch")
                .doesNotContain("org-account");
    }

    @Test
    void shouldResolveDepartmentScopeFromEffectiveRoleGrantContext() {
        RoleService roleService = mock(RoleService.class);
        when(roleService.effectiveActionGrantsWithContext("user-1", "sales.contract", "view")).thenReturn(List.of(
                effectiveActionGrant(grant(DataScopePolicy.DEPARTMENT, "employee-role"),
                        effectiveRoleGrant("employee-role", RoleAssignmentType.EMPLOYMENT,
                                "employee-1", "org-main", "dept-main", null)),
                effectiveActionGrant(grant(DataScopePolicy.DEPARTMENT, "position-role"),
                        effectiveRoleGrant("position-role", RoleAssignmentType.EMPLOYMENT,
                                "position-1", "org-branch", "dept-branch", "position-1"))
        ));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-account"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authDepartmentId\" = :p1")
                .contains("\"authDepartmentId\" = :p2");
        assertThat(compiled.getParams())
                .containsEntry("p1", "dept-main")
                .containsEntry("p2", "dept-branch");
    }

    @Test
    void accountDefaultsStayWithinManagementScopeAndUnsupportedFieldsDeny() {
        var roles = mock(RoleService.class);
        var organizations = mock(OrganizationService.class);
        when(organizations.selfAndDescendantIds("north")).thenReturn(List.of("north", "north-1"));
        var role = new Role();
        role.setId("account");
        role.setDefaultReadScope(RoleDefaultScope.OWNER);
        var source = EffectiveRoleGrant.account(role, "reader", ManagementScopeType.ORGANIZATION, "north");
        var action = grant(DataScopePolicy.ROLE_DEFAULT, "account");
        when(roles.effectiveActionGrantsWithContext("reader", "sales.contract", "view"))
                .thenReturn(List.of(new EffectiveRoleActionGrant(action, source)));
        var service = new RoleDataScopeCriteriaService(roles, mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class), Optional.of(organizations), Optional.empty(), Optional.empty());
        var user = Optional.of(CurrentUser.tenantUser("reader", "Reader", "tenant-a", "south"));
        var sql = compile(service.applyReadScope("sales.contract", "view", Criteria.of(), user));
        assertThat(sql.getSql()).contains("authOrganizationId", " AND ", "authUserId");
        assertThat(sql.getParams().values()).contains("reader").doesNotContain("south");
        for (var mapping : List.of(DataScopeFieldMapping.of("owner", null, null),
                DataScopeFieldMapping.of(null, "organization", null))) {
            var decision = service.resolveReadScope("sales.contract", PlatformAction.VIEW.executionPolicy(),
                    Criteria.of(), user, mapping);
            assertThat(compile(decision.criteria()).getSql()).contains("1 = 0");
        }
    }

    @Test
    void incompleteAssignmentCannotBorrowTheAccountOrganizationOrAnotherRolesDefaults() {
        var roles = mock(RoleService.class);
        var role = new Role();
        role.setId("position");
        role.setDefaultReadScope(RoleDefaultScope.ORGANIZATION);
        var source = EffectiveRoleGrant.employment(role, "team", "position-id", null, null);
        when(roles.effectiveActionGrantsWithContext("reader", "sales.contract", "view")).thenReturn(List.of(
                new EffectiveRoleActionGrant(grant(DataScopePolicy.ROLE_DEFAULT, "position"), source),
                new EffectiveRoleActionGrant(grant(DataScopePolicy.ROLE_DEFAULT, "missing"), null)));
        var service = new RoleDataScopeCriteriaService(roles, mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class), Optional.empty(), Optional.empty(), Optional.empty());
        var user = Optional.of(CurrentUser.tenantUser("reader", "Reader", "tenant-a", "other"));
        var issues = new java.util.ArrayList<RoleDataScopeCriteriaService.ScopeIssue>();
        var result = service.evaluate("sales.contract", PlatformAction.VIEW.executionPolicy(), Criteria.of(),
                user, DataScopeFieldMapping.STANDARD, term -> issues.add(term.scope().issue()));
        assertThat(compile(result.criteria()).getSql()).contains("1 = 0");
        assertThat(issues).containsExactly(RoleDataScopeCriteriaService.ScopeIssue.FIELD_OR_IDENTITY_UNAVAILABLE,
                RoleDataScopeCriteriaService.ScopeIssue.ROLE_DEFAULT_UNAVAILABLE);
    }

    @Test
    void shouldResolveActingDataScopeFromBusinessPrincipalGrantContext() {
        RoleService roleService = mock(RoleService.class);
        BusinessPrincipal principal = BusinessPrincipal.employeePosition(
                "employee-principal", "org-principal", "dept-principal", "position-principal");
        var role = new Role();
        role.setId("position-role");
        role.setDefaultReadScope(RoleDefaultScope.DEPARTMENT);
        var source = EffectiveRoleGrant.employment(role, "group", "position-principal", "org-grant", "dept-grant");
        when(roleService.effectiveActionGrantsWithContext(principal, "sales.contract", "view"))
                .thenReturn(List.of(effectiveActionGrant(grant(DataScopePolicy.ROLE_DEFAULT, "position-role"), source)));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
        CurrentUser operator = CurrentUser.tenantUser("assistant-user", "Assistant", "tenant-a", "org-assistant");

        Criteria scoped;
        try (ActingContextHolder.Scope ignored = ActingContextHolder.use(new ActingContext(
                "delegation-1", operator, principal, "sales.contract", "query"))) {
            scoped = service.applyReadScope(
                    "sales.contract",
                    "query",
                    Criteria.of().eq("status", "OPEN"),
                    Optional.of(operator)
            );
        }

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authDepartmentId\" = :p1");
        assertThat(compiled.getParams()).containsEntry("p1", "dept-grant");
        verify(roleService, never()).effectiveActionGrantsWithContext("assistant-user", "sales.contract", "view");
    }

    @Test
    void shouldDenyActingDataScopeWhenPrincipalHasNoGrantEvenIfOperatorHasGrant() {
        RoleService roleService = mock(RoleService.class);
        BusinessPrincipal principal = BusinessPrincipal.employee(
                "employee-principal", "org-principal", "dept-principal");
        when(roleService.effectiveActionGrantsWithContext(principal, "sales.contract", "view"))
                .thenReturn(List.of());
        whenActionGrants(roleService, "assistant-user", "sales.contract", "view", grant(DataScopePolicy.ALL));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
        CurrentUser operator = CurrentUser.tenantUser("assistant-user", "Assistant", "tenant-a", "org-assistant");

        Criteria scoped;
        try (ActingContextHolder.Scope ignored = ActingContextHolder.use(new ActingContext(
                "delegation-1", operator, principal, "sales.contract", "query"))) {
            scoped = service.applyReadScope(
                    "sales.contract",
                    "query",
                    Criteria.of().eq("status", "OPEN"),
                    Optional.of(operator)
            );
        }

        assertThat(compile(scoped).getSql()).contains("\"status\" = :p0").contains("1 = 0");
        verify(roleService, never()).effectiveActionGrantsWithContext("assistant-user", "sales.contract", "view");
    }

    @Test
    void shouldNotUseOperatorUserIdForOwnerScopeWhenEmployeePrincipalHasNoUserId() {
        RoleService roleService = mock(RoleService.class);
        BusinessPrincipal principal = BusinessPrincipal.employee(
                "employee-principal", "org-principal", "dept-principal");
        when(roleService.effectiveActionGrantsWithContext(principal, "sales.contract", "view"))
                .thenReturn(List.of(effectiveActionGrant(
                        grant(DataScopePolicy.OWNER, "employee-role"),
                        effectiveRoleGrant("employee-role", RoleAssignmentType.EMPLOYMENT,
                                "employee-principal", "org-principal", "dept-principal", null))));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
        CurrentUser operator = CurrentUser.tenantUser("assistant-user", "Assistant", "tenant-a", "org-assistant");

        Criteria scoped;
        try (ActingContextHolder.Scope ignored = ActingContextHolder.use(new ActingContext(
                "delegation-1", operator, principal, "sales.contract", "query"))) {
            scoped = service.applyReadScope(
                    "sales.contract",
                    "query",
                    Criteria.of().eq("status", "OPEN"),
                    Optional.of(operator)
            );
        }

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql()).contains("\"status\" = :p0").contains("1 = 0");
        assertThat(compiled.getParams().values()).doesNotContain("assistant-user");
    }

    @Test
    void shouldUseOperatorDataScopeWhenActingContextDoesNotMatchAction() {
        RoleService roleService = mock(RoleService.class);
        BusinessPrincipal principal = BusinessPrincipal.employee(
                "employee-principal", "org-principal", "dept-principal");
        whenActionGrants(roleService, "assistant-user", "sales.contract", "view",
                grant(DataScopePolicy.ORGANIZATION));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
        CurrentUser operator = CurrentUser.tenantUser("assistant-user", "Assistant", "tenant-a", "org-assistant");

        Criteria scoped;
        try (ActingContextHolder.Scope ignored = ActingContextHolder.use(new ActingContext(
                "delegation-1", operator, principal, "sales.contract", "create"))) {
            scoped = service.applyReadScope(
                    "sales.contract",
                    "query",
                    Criteria.of().eq("status", "OPEN"),
                    Optional.of(operator)
            );
        }

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql()).contains("\"authOrganizationId\" = :p1");
        assertThat(compiled.getParams()).containsEntry("p1", "org-assistant");
        verify(roleService, never()).effectiveActionGrantsWithContext(principal, "sales.contract", "view");
    }

    @Test
    void shouldSkipDefaultGrantPolicyWhenActingDataScopeUsesEmployeePrincipal() {
        RoleService roleService = mock(RoleService.class);
        BusinessPrincipal principal = BusinessPrincipal.employee(
                "employee-principal", "org-principal", "dept-principal");
        when(roleService.effectiveActionGrantsWithContext(principal, "sales.contract", "follow"))
                .thenReturn(List.of());
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
        CurrentUser operator = CurrentUser.tenantUser("assistant-user", "Assistant", "tenant-a", "org-assistant");

        Criteria scoped;
        try (ActingContextHolder.Scope ignored = ActingContextHolder.use(new ActingContext(
                "delegation-1", operator, principal, "sales.contract", "follow"))) {
            scoped = service.resolveReadScope(
                    "sales.contract",
                    policy("follow", ActionDefaultGrantPolicy.MEMBER),
                    Criteria.of().eq("status", "OPEN"),
                    Optional.of(operator)
            ).criteria();
        }

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql()).contains("\"status\" = :p0").contains("1 = 0");
        assertThat(compiled.getParams().values()).doesNotContain("assistant-user");
        verify(roleService, never()).effectiveActionGrantsWithContext("assistant-user", "sales.contract", "follow");
    }

    @Test
    void shouldNotResolveReferenceDependencyScopeFromOperatorWhenActing() {
        RoleService roleService = mock(RoleService.class);
        BusinessPrincipal principal = BusinessPrincipal.employee(
                "employee-principal", "org-principal", "dept-principal");
        when(roleService.effectiveActionGrantsWithContext(principal, "sales.score", "view"))
                .thenReturn(List.of(effectiveActionGrant(referenceGrant("studentId", "view"),
                        effectiveRoleGrant("role-1", RoleAssignmentType.EMPLOYMENT,
                                "employee-principal", "org-principal", "dept-principal", null))));
        whenActionGrants(roleService, "assistant-user", "school.student", "view", grant(DataScopePolicy.ALL));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.of(referenceResolver("studentId", "school.student", "student")));
        CurrentUser operator = CurrentUser.tenantUser("assistant-user", "Assistant", "tenant-a", "org-assistant");

        Criteria scoped;
        try (ActingContextHolder.Scope ignored = ActingContextHolder.use(new ActingContext(
                "delegation-1", operator, principal, "sales.score", "query"))) {
            scoped = service.applyReadScope(
                    "sales.score",
                    "query",
                    Criteria.of().eq("status", "OPEN"),
                    Optional.of(operator)
            );
        }

        assertThat(compile(scoped).getSql()).contains("\"status\" = :p0").contains("1 = 0");
        verify(roleService, never()).effectiveActionGrantsWithContext("assistant-user", "school.student", "view");
    }

    @Test
    void shouldDenyAccountRoleDepartmentScopeWhenContextHasNoDepartment() {
        RoleService roleService = mock(RoleService.class);
        when(roleService.effectiveActionGrantsWithContext("user-1", "sales.contract", "view")).thenReturn(List.of(
                effectiveActionGrant(grant(DataScopePolicy.ALL, "account-role"),
                        effectiveAccountRoleGrant("account-role", "user-1",
                                ManagementScopeType.ORGANIZATION, null))
        ));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-account"))
        );

        assertThat(compile(scoped).getSql()).contains("\"status\" = :p0").contains("1 = 0");
    }

    @Test
    void shouldApplyDepartmentChildrenScopePerEffectiveRoleGrantContext() {
        RoleService roleService = mock(RoleService.class);
        DepartmentService departmentService = mock(DepartmentService.class);
        when(roleService.effectiveActionGrantsWithContext("user-1", "sales.contract", "view")).thenReturn(List.of(
                effectiveActionGrant(grant(DataScopePolicy.DEPARTMENT_AND_CHILDREN, "employee-role"),
                        effectiveRoleGrant("employee-role", RoleAssignmentType.EMPLOYMENT,
                                "employee-1", "org-main", "dept-main", null)),
                effectiveActionGrant(grant(DataScopePolicy.DEPARTMENT_AND_CHILDREN, "position-role"),
                        effectiveRoleGrant("position-role", RoleAssignmentType.EMPLOYMENT,
                                "position-1", "org-branch", "dept-branch", "position-1"))
        ));
        when(departmentService.selfAndDescendantIds("org-main", "dept-main"))
                .thenReturn(List.of("dept-main", "dept-main-child"));
        when(departmentService.selfAndDescendantIds("org-branch", "dept-branch"))
                .thenReturn(List.of("dept-branch"));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.of(departmentService),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-account"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authDepartmentId\" IN (:p1_0, :p1_1)")
                .contains("\"authDepartmentId\" IN (:p2_0)");
        assertThat(compiled.getParams().values())
                .contains("dept-main", "dept-main-child", "dept-branch");
    }

    @Test
    void shouldFailFastWhenDepartmentAndChildrenScopeHasNoDepartmentService() {
        RoleService roleService = mock(RoleService.class);
        when(roleService.effectiveActionGrantsWithContext("user-1", "sales.contract", "view")).thenReturn(List.of(
                effectiveActionGrant(grant(DataScopePolicy.DEPARTMENT_AND_CHILDREN, "employee-role"),
                        effectiveRoleGrant("employee-role", RoleAssignmentType.EMPLOYMENT,
                                "employee-1", "org-main", "dept-main", null))
        ));
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        assertThatThrownBy(() -> service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of(),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-account"))
        )).isInstanceOf(PlatformException.class)
                .hasMessageContaining("department hierarchy support");
    }

    @Test
    void shouldFailFastWhenOrganizationAndChildrenScopeHasNoOrganizationService() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.ORGANIZATION_AND_CHILDREN)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        assertThatThrownBy(() -> service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of(),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a", "org-1"))
        )).isInstanceOf(PlatformException.class)
                .hasMessageContaining("organization hierarchy support");
    }

    @Test
    void shouldMatchCsvAssigneeAndMemberFieldsInsideServiceOnly() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.ASSIGNEE),
                grant(DataScopePolicy.MEMBER)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of(),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"authAssigneeIds\" LIKE")
                .contains("\"authMemberIds\" LIKE");
        assertThat(compiled.getParams().values()).containsOnly("user-1", "user-1,%", "%,user-1,%", "%,user-1");
    }

    @Test
    void shouldCompileCsvScopeForMysqlUsingMappedFields() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "view",
                grant(DataScopePolicy.ASSIGNEE)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.contract",
                "query",
                Criteria.of(),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compiler.compile(scoped, field -> field, DBInfo.Type.MYSQL);
        assertThat(compiled.getSql()).contains("`authAssigneeIds` LIKE");
        assertThat(compiled.getParams().values()).containsOnly("user-1", "user-1,%", "%,user-1,%", "%,user-1");
    }

    @Test
    void shouldApplyDefaultOwnerScopeWithoutRoleGrant() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "follow");
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        DataScopeCriteriaResult result = service.resolveReadScope(
                "sales.contract",
                policy("follow", ActionDefaultGrantPolicy.OWNER),
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compile(result.criteria());
        assertThat(result.restricted()).isTrue();
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"authUserId\" = :p1");
        assertThat(compiled.getParams()).containsEntry("p1", "user-1");
    }

    @Test
    void shouldExpandDefaultMemberScopeToOwnerAssigneeAndMember() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "follow");
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.resolveReadScope(
                "sales.contract",
                policy("follow", ActionDefaultGrantPolicy.MEMBER),
                Criteria.of(),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        ).criteria();

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"authUserId\" = :p0")
                .contains("\"authAssigneeIds\" LIKE")
                .contains("\"authMemberIds\" LIKE");
    }

    @Test
    void shouldNotTreatAnyLoginUserDefaultGrantAsDataScope() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.contract", "query");
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                mock(RoleActionExecutionPolicyService.class),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.resolveReadScope(
                "sales.contract",
                policy("query", ActionDefaultGrantPolicy.ANY_LOGIN_USER),
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        ).criteria();

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql()).contains("\"status\" = :p0").contains("1 = 0");
    }

    @Test
    void shouldApplyReferenceDependencyScopeAsTargetPermissionSubquery() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.score", "view",
                referenceGrant("studentId", "view")
        );
        whenActionGrants(roleService, "user-1", "school.student", "view",
                grant(DataScopePolicy.OWNER)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                referencePolicies(),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.of(referenceResolver("studentId", "school.student", "student")));

        Criteria scoped = service.applyReadScope(
                "sales.score",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compile(scoped);
        assertThat(compiled.getSql())
                .contains("\"status\" = :p0")
                .contains("\"studentId\" IN (SELECT \"id\" FROM \"public\".\"school_student\"")
                .contains("\"auth_user_id\" =")
                .contains("\"tenant_id\" =")
                .contains("\"deleted\" =");
        assertThat(compiled.getParams().values()).contains("OPEN", "user-1", "tenant-a", Boolean.FALSE);
    }

    @Test
    void shouldDefaultReferenceDependencyActionToView() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.score", "view",
                referenceGrant("studentId", null)
        );
        whenActionGrants(roleService, "user-1", "school.student", "view",
                grant(DataScopePolicy.OWNER)
        );
        AtomicReference<String> requestedAction = new AtomicReference<>();
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                referencePolicies(),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.of(referenceResolver("studentId", "school.student", "student", requestedAction)));

        Criteria scoped = service.applyReadScope(
                "sales.score",
                "query",
                Criteria.of(),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        assertThat(compile(scoped).getSql()).contains("\"studentId\" IN (SELECT \"id\"");
        assertThat(requestedAction).hasValue(PlatformAction.VIEW.code());
    }

    @Test
    void shouldKeepReferenceDependencyCurrentTenantWhenTargetScopeIsNotCrossTenant() {
        RoleService roleService = mock(RoleService.class);
        RoleAction sourceGrant = referenceGrant("studentId", "view");
        sourceGrant.setTenantScopePolicy(TenantScopePolicy.ALL_TENANTS);
        when(roleService.isPlatformRole(sourceGrant.getRoleId())).thenReturn(true);
        whenActionGrants(roleService, "user-1", "sales.score", "view", sourceGrant);
        whenActionGrants(roleService, "user-1", "school.student", "view",
                grant(DataScopePolicy.OWNER)
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                referencePolicies(),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.of(referenceResolver("studentId", "school.student", "student")));

        DataScopeCriteriaResult result = service.resolveReadScope(
                "sales.score",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        CompiledCriteria compiled = compile(result.criteria());
        assertThat(result.crossTenant()).isFalse();
        assertThat(compiled.getSql())
                .contains("\"tenantId\" =")
                .contains("\"studentId\" IN (SELECT \"id\"");
        assertThat(compiled.getParams().values()).contains("tenant-a");
    }

    @Test
    void shouldDenyReferenceDependencyWhenResolverCannotResolve() {
        RoleService roleService = mock(RoleService.class);
        whenActionGrants(roleService, "user-1", "sales.score", "view",
                referenceGrant("missingField", "view")
        );
        RoleDataScopeCriteriaService service = new RoleDataScopeCriteriaService(
                roleService,
                referencePolicies(),
                mock(TenantAdminImplicitGrantPolicy.class),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());

        Criteria scoped = service.applyReadScope(
                "sales.score",
                "query",
                Criteria.of().eq("status", "OPEN"),
                Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))
        );

        assertThat(compile(scoped).getSql()).contains("1 = 0");
    }

    private RoleActionExecutionPolicyService referencePolicies() {
        var policies = mock(RoleActionExecutionPolicyService.class);
        when(policies.requireView("school.student", Optional.of(CurrentUser.tenantUser("user-1", "User", "tenant-a"))))
                .thenReturn(PlatformAction.VIEW.executionPolicy());
        return policies;
    }

    private void whenActionGrants(RoleService roleService,
                                  String userId,
                                  String moduleAlias,
                                  String actionCode,
                                  RoleAction... grants) {
        when(roleService.isPlatformRole("role-cross")).thenReturn(true);
        when(roleService.effectiveActionGrantsWithContext(userId, moduleAlias, actionCode))
                .thenReturn(Arrays.stream(grants)
                        .map(grant -> effectiveActionGrant(grant, null))
                        .toList());
    }

    private RoleAction grant(DataScopePolicy policy) {
        return grant(policy, "role-1");
    }

    private RoleAction grant(DataScopePolicy policy, String roleId) {
        return grant(policy, roleId, TenantScopePolicy.CURRENT_TENANT);
    }

    private RoleAction grant(DataScopePolicy policy, String roleId, TenantScopePolicy tenantScopePolicy) {
        RoleAction action = new RoleAction();
        action.setRoleId(roleId);
        action.setDataScopePolicy(policy);
        action.setTenantScopePolicy(tenantScopePolicy);
        action.setEnabled(Boolean.TRUE);
        return action;
    }

    private RoleAction referenceGrant(String referenceFieldId, String referenceActionCode) {
        RoleAction action = grant(DataScopePolicy.REFERENCE_DEPENDENCY);
        action.setReferenceFieldId(referenceFieldId);
        action.setReferenceActionCode(referenceActionCode);
        return action;
    }

    private EffectiveRoleGrant effectiveRoleGrant(String roleId,
                                                  RoleAssignmentType sourceType,
                                                  String sourceId,
                                                  String organizationId,
                                                  String departmentId,
                                                  String employeePositionId) {
        return new EffectiveRoleGrant(roleId, sourceType, sourceId, organizationId, departmentId, employeePositionId,
                null, null, null, null, null, null, null, null, null);
    }

    private EffectiveRoleGrant effectiveAccountRoleGrant(String roleId,
                                                         String userId,
                                                         ManagementScopeType scopeType,
                                                         String scopeId) {
        return new EffectiveRoleGrant(roleId, RoleAssignmentType.ACCOUNT, userId, null, null, null,
                scopeType, scopeId, null, null, null, null, null, null, null);
    }

    private EffectiveRoleActionGrant effectiveActionGrant(RoleAction actionGrant, EffectiveRoleGrant roleGrant) {
        return new EffectiveRoleActionGrant(actionGrant, roleGrant);
    }

    private ReferenceDependencyScopeResolver referenceResolver(String sourceField,
                                                              String targetModuleAlias,
                                                              String targetEntityAlias) {
        return referenceResolver(sourceField, targetModuleAlias, targetEntityAlias, new AtomicReference<>());
    }

    private ReferenceDependencyScopeResolver referenceResolver(String sourceField,
                                                              String targetModuleAlias,
                                                              String targetEntityAlias,
                                                              AtomicReference<String> requestedAction) {
        return request -> {
            requestedAction.set(request.referenceActionCode());
            if (!sourceField.equals(request.referenceFieldId())) {
                return Optional.empty();
            }
            return Optional.of(new ReferenceDependencyScopePlan(
                    sourceField,
                    targetModuleAlias,
                    targetEntityAlias,
                    "public",
                    "school_student",
                    Map.of(
                            "id", "id",
                            "tenantId", "tenant_id",
                            "deleted", "deleted",
                            "authUserId", "auth_user_id"
                    ),
                    DBInfo.Type.POSTGRESQL
            ));
        };
    }

    private CompiledCriteria compile(Criteria criteria) {
        return compiler.compile(criteria, field -> field, DBInfo.Type.POSTGRESQL);
    }

    private ActionExecutionPolicy policy(String actionCode, ActionDefaultGrantPolicy defaultGrantPolicy) {
        return new ActionExecutionPolicy(
                actionCode,
                PlatformActionLevel.RECORD,
                ActionAccessMode.AUTH_REQUIRED,
                true,
                true,
                defaultGrantPolicy,
                null
        );
    }
}
