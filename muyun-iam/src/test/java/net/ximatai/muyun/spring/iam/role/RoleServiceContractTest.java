package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.platform.ReferenceDependencyScopeCatalogResolver;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import net.ximatai.muyun.database.core.metadata.DBInfo;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.CriteriaSqlCompiler;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.form.FormControlType;
import net.ximatai.muyun.spring.ability.action.BusinessException;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.exception.ApplicationNotOpenedException;
import net.ximatai.muyun.spring.common.identity.BusinessPrincipal;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.option.OptionBinding;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.ReferenceDependencyScopeCandidate;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccountService;
import net.ximatai.muyun.spring.iam.employee.EmployeePosition;
import net.ximatai.muyun.spring.iam.employee.EmployeePositionService;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;

class RoleServiceContractTest {
    @AfterEach
    void tearDown() {
        TenantContext.clear();
        CurrentUserContext.clear();
    }

    @Test
    void shouldExposeRoleEnumBindings() {
        RoleService service = service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        assertThat(service.querySchema().fields()).anySatisfy(field -> {
            assertThat(field.name()).isEqualTo("assignmentType");
            assertThat(field.optionBinding()).isEqualTo(OptionBinding.enumType(RoleAssignmentType.class));
            assertThat(field.optionTitleField()).isEqualTo("assignmentTypeTitle");
        });
        assertThat(service.formSchema().fields()).anySatisfy(field -> {
            assertThat(field.name()).isEqualTo("roleKind");
            assertThat(field.optionBinding()).isEqualTo(OptionBinding.enumType(RoleKind.class));
            assertThat(field.controlType()).isEqualTo(FormControlType.SELECT);
            assertThat(field.optionTitleField()).isEqualTo("roleKindTitle");
        });
        assertThat(service.formSchema().fields()).anySatisfy(field -> {
            assertThat(field.name()).isEqualTo("ownerScopeType");
            assertThat(field.optionBinding()).isEqualTo(OptionBinding.enumType(RoleOwnerScopeType.class));
            assertThat(field.controlType()).isEqualTo(FormControlType.SELECT);
            assertThat(field.optionTitleField()).isEqualTo("ownerScopeTypeTitle");
        });
        assertThat(service.formSchema().fields()).anySatisfy(field -> {
            assertThat(field.name()).isEqualTo("sharePolicy");
            assertThat(field.optionBinding()).isEqualTo(OptionBinding.enumType(RoleSharePolicy.class));
            assertThat(field.controlType()).isEqualTo(FormControlType.SELECT);
            assertThat(field.optionTitleField()).isEqualTo("sharePolicyTitle");
        });
    }

    @Test
    void shouldDefaultRoleAsEmploymentStandardAndNormalizeGroupMembers() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.insert(any())).thenReturn("group-1");
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)))
                .thenReturn(List.of(employmentRole("r2", RoleKind.STANDARD)))
                .thenReturn(List.of());
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        Role role = role("r0", "Standard", null, null);
        Role group = role("group-1", "Sales Group", RoleAssignmentType.ACCOUNT, RoleKind.GROUP);
        group.setMemberRoleIds(" r1, r1, r2 ");

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            service.normalizeBeforeMutation(role);
            service.insert(group);
        }

        assertThat(role.getAssignmentType()).isEqualTo(RoleAssignmentType.EMPLOYMENT);
        assertThat(role.getRoleKind()).isEqualTo(RoleKind.STANDARD);
        assertThat(group.getAssignmentType()).isEqualTo(RoleAssignmentType.EMPLOYMENT);
        assertThat(group.getMemberRoleIds()).isEqualTo("r1,r2");
        assertThat(role.getOwnerScopeType()).isEqualTo(RoleOwnerScopeType.TENANT);
        assertThat(role.getOwnerScopeId()).isEqualTo("tenant_a");
        assertThat(role.getOwnerScopeKey()).isEqualTo("tenant:tenant_a");
        assertThat(role.getSharePolicy()).isEqualTo(RoleSharePolicy.PRIVATE);
        assertThat(group.getEnabled()).isTrue();
        assertThat(group.getBuiltIn()).isFalse();
        assertThat(group.getSystemManaged()).isFalse();
    }

    @Test
    void shouldAllowPlatformRoleOnlyInSystemTenantContext() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.insert(any())).thenReturn("platform-role");
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));
        Role role = accountRole("platform-role", RoleKind.STANDARD);
        role.setTenantId(null);
        role.setOwnerScopeType(RoleOwnerScopeType.PLATFORM);
        role.setSharePolicy(RoleSharePolicy.PLATFORM);

        assertThatThrownBy(() -> service.insert(role))
                .isInstanceOf(BusinessException.class)
                .hasMessage("仅系统身份可以管理平台角色")
                .hasFieldOrPropertyWithValue("code", "iam.role.platform-management-system-context-required");

        try (TenantContext.Scope ignored = TenantContext.system("test")) {
            assertThat(service.insert(role)).isEqualTo("platform-role");
        }

        verify(roleDao).insert(argThat(inserted ->
                inserted.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM
                        && inserted.getOwnerScopeId() == null
                        && "platform".equals(inserted.getOwnerScopeKey())
                        && inserted.getSharePolicy() == RoleSharePolicy.PLATFORM
                        && inserted.getTenantId() == null));
    }

    @Test
    void shouldBindPlatformSharedRoleInsideTenantAndResolvePermission() {
        RoleDao roleDao = mock(RoleDao.class);
        AccountRoleGrantDao accountGrantDao = mock(AccountRoleGrantDao.class);
        RoleActionDao actionDao = mock(RoleActionDao.class);
        Role platformRole = platformRole("platform-account", RoleAssignmentType.ACCOUNT, RoleKind.STANDARD,
                RoleSharePolicy.PLATFORM);
        RoleAction action = enabledAction("ra1", "platform-account", "sales.contract", "view");
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(platformRole))
                .thenReturn(List.of())
                .thenReturn(List.of(platformRole));
        when(accountGrantDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(accountGrant("platform-account", "user-1", ManagementScopeType.TENANT,
                        "tenant_a")));
        when(accountGrantDao.insert(any())).thenReturn("grant-1");
        when(actionDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(action));
        RoleService service = service(roleDao, accountGrantDao, mock(EmploymentRoleGrantDao.class), actionDao);

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThat(service.grantAccountRole("platform-account", "user-1", ManagementScopeType.TENANT,
                    "tenant_a")).isEqualTo("grant-1");
            assertThat(service.hasActionPermission("user-1", "sales.contract", PlatformAction.QUERY.permissionActionCode())).isTrue();
        }

        verify(accountGrantDao).insert(argThat(grant ->
                "tenant_a".equals(grant.getTenantId())
                        && "platform-account".equals(grant.getRoleId())
                        && "user-1".equals(grant.getUserId())));
    }

    @Test
    void shouldResolveTenantOwnedAccountRoleToItsAuthoritativeBindingScope() {
        RoleDao roleDao = mock(RoleDao.class);
        Role tenantRole = accountRole("tenant-account", RoleKind.STANDARD);
        tenantRole.setTenantId("tenant_a");
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(tenantRole));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        assertThat(service.resolveAccountRoleBindingScope("tenant-account", null))
                .isEqualTo(new RoleService.AccountRoleBindingScope(
                        "tenant_a", ManagementScopeType.TENANT, "tenant_a"));
    }

    @Test
    void shouldRequireAnExplicitTargetTenantForPlatformAccountRoles() {
        RoleDao roleDao = mock(RoleDao.class);
        Role platformRole = platformRole("platform-account", RoleAssignmentType.ACCOUNT, RoleKind.STANDARD,
                RoleSharePolicy.PLATFORM);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(platformRole));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        assertThatThrownBy(() -> service.resolveAccountRoleBindingScope("platform-account", null))
                .isInstanceOf(BusinessException.class)
                .hasMessage("平台角色绑定用户前必须先选择目标租户");
    }

    @Test
    void shouldPersistPlatformAccountRoleGrantInTheExplicitTargetTenantScope() {
        RoleDao roleDao = mock(RoleDao.class);
        AccountRoleGrantDao accountGrantDao = mock(AccountRoleGrantDao.class);
        Role platformRole = platformRole("platform-account", RoleAssignmentType.ACCOUNT, RoleKind.STANDARD,
                RoleSharePolicy.PLATFORM);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(platformRole));
        when(accountGrantDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
        when(accountGrantDao.insert(any(AccountRoleGrant.class))).thenReturn("grant-1");
        RoleService service = service(roleDao, accountGrantDao,
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        RoleService.AccountRoleBindingScope scope = service.resolveAccountRoleBindingScope(
                "platform-account", "tenant_b");
        assertThat(scope).extracting(RoleService.AccountRoleBindingScope::tenantId,
                        RoleService.AccountRoleBindingScope::managementScopeType,
                        RoleService.AccountRoleBindingScope::managementScopeId)
                .containsExactly("tenant_b", ManagementScopeType.TENANT, "tenant_b");
        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.grantAccountRoleResult("platform-account", "user-1", "tenant_b"))
                    .hasFieldOrPropertyWithValue("code", "iam.role.account-grant-scope-mismatch");
            verify(accountGrantDao, never()).insert(any());
        }
        try (TenantContext.Scope ignored = TenantContext.use("tenant_b")) {
            assertThat(service.grantAccountRoleResult("platform-account", "user-1", "tenant_b").grantId())
                    .isEqualTo("grant-1");
        }

        verify(accountGrantDao).insert(argThat(grant ->
                "platform-account".equals(grant.getRoleId())
                        && "user-1".equals(grant.getUserId())
                        && grant.getManagementScopeType() == ManagementScopeType.TENANT
                        && "tenant_b".equals(grant.getManagementScopeId())
                        && "tenant_b".equals(grant.getTenantId())));
    }

    @Test
    void shouldRejectCandidateResolutionForPlatformPrivateRoles() {
        RoleDao roleDao = mock(RoleDao.class);
        Role platformRole = platformRole("platform-private", RoleAssignmentType.ACCOUNT, RoleKind.STANDARD,
                RoleSharePolicy.PRIVATE);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(platformRole));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        assertThatThrownBy(() -> service.resolveAccountRoleBindingScope("platform-private", "tenant_a"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("租户不能绑定平台私有角色");
    }

    @Test
    void shouldRejectTenantBindingOfPlatformPrivateRole() {
        RoleDao roleDao = mock(RoleDao.class);
        Role privateRole = platformRole("platform-private", RoleAssignmentType.ACCOUNT, RoleKind.STANDARD,
                RoleSharePolicy.PRIVATE);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(privateRole));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.grantAccountRole(
                    "platform-private", "user-1", ManagementScopeType.TENANT, "tenant_a"))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("租户不能绑定平台私有角色")
                    .satisfies(error -> assertThat(((BusinessException) error).actionMessage().code())
                            .isEqualTo("iam.role.platform-private-not-bindable"));
        }
    }

    @Test
    void shouldRejectSharePolicyOutsideOwnerScope() {
        RoleService service = service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));
        Role tenantRole = employmentRole("tenant-role", RoleKind.STANDARD);
        tenantRole.setSharePolicy(RoleSharePolicy.PLATFORM);
        Role organizationRole = employmentRole("org-role", RoleKind.STANDARD);
        organizationRole.setOwnerScopeType(RoleOwnerScopeType.ORGANIZATION);
        organizationRole.setOwnerScopeId("org-1");
        organizationRole.setSharePolicy(RoleSharePolicy.TENANT);

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.normalizeBeforeMutation(tenantRole))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("租户角色仅支持私有或租户共享策略")
                    .hasFieldOrPropertyWithValue("code", "iam.role.tenant-share-policy-invalid");
            assertThatThrownBy(() -> service.normalizeBeforeMutation(organizationRole))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("组织角色仅支持私有或归属机构及下级共享策略")
                    .hasFieldOrPropertyWithValue("code", "iam.role.organization-share-policy-invalid");
        }
    }

    @Test
    void shouldRejectTenantOwnerScopeDifferentFromCurrentTenant() {
        RoleService service = service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));
        Role role = employmentRole("tenant-role", RoleKind.STANDARD);
        role.setOwnerScopeId("tenant_b");

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.normalizeBeforeMutation(role))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("租户角色的归属租户必须与当前租户一致")
                    .hasFieldOrPropertyWithValue("code", "iam.role.owner-tenant-mismatch");
        }
    }

    @Test
    void shouldRejectOrganizationOwnerOutsideCurrentTenant() {
        OrganizationService organizationService = mock(OrganizationService.class);
        Organization organization = new Organization();
        organization.setId("org-1");
        organization.setTenantId("tenant_b");
        organization.setEnabled(Boolean.TRUE);
        when(organizationService.selectActiveRaw("org-1"))
                .thenReturn(organization);
        RoleService service = new RoleService(
                mock(RoleDao.class),
                mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class),
                mock(RoleActionDao.class),
                activeTenantVerifier(),
                RoleActionGrantVerifier.platformActionsOnly(),
                mock(UserAccountService.class),
                mock(EmployeeService.class),
                mock(EmployeePositionService.class),
                mock(EmployeeAccountService.class),
                organizationService,
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));
        Role role = employmentRole("org-role", RoleKind.STANDARD);
        role.setOwnerScopeType(RoleOwnerScopeType.ORGANIZATION);
        role.setOwnerScopeId("org-1");
        role.setSharePolicy(RoleSharePolicy.OWNER_AND_CHILDREN);

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.normalizeBeforeMutation(role))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("角色归属机构不属于当前租户")
                    .hasFieldOrPropertyWithValue("code", "iam.role.owner-organization-tenant-mismatch");
        }
    }

    @Test
    void shouldScopeRoleSortingInsideOwnerScope() {
        RoleService service = service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));
        Role tenantRole = employmentRole("tenant-role", RoleKind.STANDARD);

        Criteria scope = service.sortScope(tenantRole);
        String sql = new CriteriaSqlCompiler()
                .compile(scope, field -> field, DBInfo.Type.POSTGRESQL)
                .getSql();

        assertThat(sql).contains("\"ownerScopeType\" =");
        assertThat(sql).contains("\"ownerScopeKey\" =");
    }

    @Test
    void shouldRejectRoleSortingAcrossOwnerScopes() {
        RoleService service = service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));
        Role tenantRole = employmentRole("tenant-role", RoleKind.STANDARD);
        Role sameTenantRole = employmentRole("tenant-role-2", RoleKind.STANDARD);
        Role organizationRole = organizationRole("org-role", "org-1");
        Role sameOrganizationRole = organizationRole("org-role-2", "org-1");
        Role otherOrganizationRole = organizationRole("org-role-3", "org-2");

        service.validateSortScope(tenantRole, sameTenantRole);
        service.validateSortScope(organizationRole, sameOrganizationRole);

        assertThatThrownBy(() -> service.validateSortScope(tenantRole, organizationRole))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("role sort scope must stay inside the same owner scope");
        assertThatThrownBy(() -> service.validateSortScope(organizationRole, otherOrganizationRole))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("role sort scope must stay inside the same owner scope");
    }

    @Test
    void shouldRejectAccountOrNestedGroupRoleInGroup() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(accountRole("account-role", RoleKind.STANDARD)));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));
        Role group = employmentRole("group-1", RoleKind.GROUP);
        group.setMemberRoleIds("account-role");

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.normalizeBeforeMutation(group))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("角色组只能包含任职角色")
                    .hasFieldOrPropertyWithValue("code", "iam.role.group-member-assignment-type-invalid");
        }
    }

    @Test
    void shouldRejectMissingOrInactiveRoleGroupMember() {
        Role missingGroup = employmentRole("group-missing", RoleKind.GROUP);
        missingGroup.setMemberRoleIds("missing-role");
        RoleService missingService = service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        RoleDao inactiveRoleDao = mock(RoleDao.class);
        Role inactiveRole = employmentRole("inactive-role", RoleKind.STANDARD);
        inactiveRole.setEnabled(false);
        when(inactiveRoleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(inactiveRole));
        RoleService inactiveService = service(inactiveRoleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));
        Role inactiveGroup = employmentRole("group-inactive", RoleKind.GROUP);
        inactiveGroup.setMemberRoleIds("inactive-role");

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> missingService.normalizeBeforeMutation(missingGroup))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("角色组包含不存在的角色")
                    .hasFieldOrPropertyWithValue("code", "iam.role.group-member-not-found");
            assertThatThrownBy(() -> inactiveService.normalizeBeforeMutation(inactiveGroup))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("角色组不能包含已停用的角色")
                    .hasFieldOrPropertyWithValue("code", "iam.role.group-member-inactive");
        }
    }

    @Test
    void shouldRejectSystemManagedRoleMutationWithoutSystemUser() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(systemManagedRole("managed-1")));
        when(roleDao.count(any(Criteria.class))).thenReturn(1L);
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            Role created = employmentRole("managed-2", RoleKind.STANDARD);
            created.setSystemManaged(Boolean.TRUE);
            assertThatThrownBy(() -> service.insert(created))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("系统托管角色不能在当前上下文中修改")
                    .hasFieldOrPropertyWithValue("code", "iam.role.system-managed-mutation-denied");
            assertThatThrownBy(() -> service.update(employmentRole("managed-1", RoleKind.STANDARD)))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("系统托管角色不能在当前上下文中修改")
                    .hasFieldOrPropertyWithValue("code", "iam.role.system-managed-mutation-denied");
            assertThatThrownBy(() -> service.grantAccountRole(
                    "managed-1", "user-1", ManagementScopeType.TENANT, "tenant_a"))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("系统托管角色不能在当前上下文中修改")
                    .satisfies(error -> assertThat(((BusinessException) error).actionMessage().code())
                            .isEqualTo("iam.role.system-managed-mutation-denied"));
        }
    }

    @Test
    void shouldAllowSystemUserToMaintainSystemManagedRoleInTenantContext() {
        RoleDao roleDao = writableRoleDao();
        RoleActionDao actionDao = mock(RoleActionDao.class);
        when(roleDao.insert(any())).thenReturn("managed-1");
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(systemManagedRole("managed-1")));
        when(actionDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
        when(actionDao.insert(any())).thenReturn("ra1");
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), actionDao);

        try (TenantContext.Scope ignoredTenant = TenantContext.use("tenant_a");
             CurrentUserContext.Scope ignoredUser = CurrentUserContext.use(
                     CurrentUser.systemUser("bootstrap", "Bootstrap"))) {
            Role role = systemManagedRole("managed-1");
            assertThat(service.insert(role)).isEqualTo("managed-1");
            assertThat(service.grantAction("managed-1", "sales.contract", "query")).isEqualTo(1);
        }

        verify(roleDao).insert(argThat(role ->
                Boolean.TRUE.equals(role.getSystemManaged()) && "tenant_a".equals(role.getTenantId())));
        verify(actionDao).insert(argThat(action ->
                "managed-1".equals(action.getRoleId()) && "tenant_a".equals(action.getTenantId())));
    }

    @Test
    void shouldGrantAndListAccountRolesWithoutDataScope() {
        RoleDao roleDao = mock(RoleDao.class);
        AccountRoleGrantDao accountGrantDao = mock(AccountRoleGrantDao.class);
        UserAccountService userAccountService = mock(UserAccountService.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(accountRole("r1", RoleKind.STANDARD)));
        when(accountGrantDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(accountGrant("r1", "user-1", ManagementScopeType.TENANT, "tenant_a")));
        when(accountGrantDao.insert(any())).thenReturn("grant-1");
        when(userAccountService.requireEnabledOrThrow(org.mockito.ArgumentMatchers.eq("user-1"), any()))
                .thenReturn(new UserAccount());
        RoleService service = new RoleService(
                roleDao,
                accountGrantDao,
                mock(EmploymentRoleGrantDao.class),
                mock(RoleActionDao.class),
                activeTenantVerifier(),
                RoleActionGrantVerifier.platformActionsOnly(),
                userAccountService,
                mock(EmployeeService.class),
                mock(EmployeePositionService.class),
                mock(EmployeeAccountService.class),
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThat(service.grantAccountRole("r1", "user-1", ManagementScopeType.TENANT, "tenant_a"))
                    .isEqualTo("grant-1");
            assertThat(service.userIds("r1")).containsExactly("user-1");
        }

        verify(accountGrantDao).insert(argThat(grant ->
                "r1".equals(grant.getRoleId())
                        && "user-1".equals(grant.getUserId())
                        && grant.getManagementScopeType() == ManagementScopeType.TENANT
                        && "tenant_a".equals(grant.getManagementScopeId())
                        && Boolean.TRUE.equals(grant.getEnabled())));
    }

    @Test
    void shouldRejectDepartmentDataScopeOnAccountRoleAction() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(accountRole("r1", RoleKind.STANDARD)));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        assertThatThrownBy(() -> service.grantAction(
                "r1", "sales.contract", "query", DataScopePolicy.DEPARTMENT, TenantScopePolicy.CURRENT_TENANT))
                .isInstanceOf(BusinessException.class)
                .hasMessage("账号角色仅支持本人、负责人、相关人或管理范围内全部数据")
                .hasFieldOrPropertyWithValue("code", "iam.role.account-role-data-scope-denied");
    }

    @Test
    void shouldOnlyExposeAccountAndManagementScopesForAccountRole() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(accountRole("r1", RoleKind.STANDARD)));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        var options = service.dataScopePolicyCatalog("r1", "sales.contract").options();
        assertThat(options).filteredOn(RoleDataScopePolicyCatalog.Option::allowedAsDefault)
                .extracting(RoleDataScopePolicyCatalog.Option::code)
                .containsExactlyInAnyOrder(DataScopePolicy.ALL, DataScopePolicy.OWNER,
                        DataScopePolicy.ASSIGNEE, DataScopePolicy.MEMBER);
        assertThat(options).extracting(RoleDataScopePolicyCatalog.Option::code)
                .containsExactlyInAnyOrder(DataScopePolicy.ROLE_DEFAULT, DataScopePolicy.ALL,
                        DataScopePolicy.OWNER, DataScopePolicy.ASSIGNEE, DataScopePolicy.MEMBER);
    }

    @Test
    void shouldResolveConstructorProvidedReferenceCatalogLazilyAndValidateGrants() {
        RoleDao roleDao = writableRoleDao();
        RoleActionDao actionDao = mock(RoleActionDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        when(actionDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
        when(actionDao.insert(any())).thenReturn("action-1");
        StaticListableBeanFactory catalogs = new StaticListableBeanFactory();
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), actionDao,
                catalogs.getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));
        // Register after construction to prove that the service neither resolves nor caches absence eagerly.
        catalogs.addBean("referenceCatalog", (ReferenceDependencyScopeCatalogResolver) moduleAlias -> "sales.score".equals(moduleAlias)
                ? List.of(new ReferenceDependencyScopeCandidate(
                        "score.studentId", "学生", "school.student", "学生", "view", "查看"))
                : List.of());

        RoleDataScopePolicyCatalog catalog = service.dataScopePolicyCatalog("r1", "sales.score");

        assertThat(catalog.options()).extracting(RoleDataScopePolicyCatalog.Option::code)
                .contains(DataScopePolicy.ROLE_DEFAULT, DataScopePolicy.REFERENCE_DEPENDENCY)
                .doesNotContain(DataScopePolicy.NONE);
        assertThat(catalog.options()).filteredOn(option -> option.code() == DataScopePolicy.ALL)
                .singleElement().extracting(RoleDataScopePolicyCatalog.Option::title)
                .isEqualTo("全部数据（当前租户）");
        assertThat(catalog.referenceDependencies()).singleElement()
                .extracting(RoleDataScopePolicyCatalog.ReferenceDependency::referenceFieldId)
                .isEqualTo("score.studentId");

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThat(service.grantAction("r1", "sales.score", "query",
                    DataScopePolicy.REFERENCE_DEPENDENCY, TenantScopePolicy.CURRENT_TENANT,
                    null, "score.studentId", "view")).isEqualTo(1);
        }
        verify(actionDao).insert(argThat(action -> action.getDataScopePolicy() == DataScopePolicy.REFERENCE_DEPENDENCY
                && "score.studentId".equals(action.getReferenceFieldId())
                && "view".equals(action.getReferenceActionCode())));
        assertThatThrownBy(() -> service.grantAction("r1", "sales.score", "query",
                DataScopePolicy.REFERENCE_DEPENDENCY, TenantScopePolicy.CURRENT_TENANT,
                null, "score.otherId", "view"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("当前模块没有可用的引用依赖数据范围")
                .hasFieldOrPropertyWithValue("code", "iam.role.reference-dependency-unavailable");
    }

    @Test
    void shouldHideAndRejectReferenceDependencyWhenNoCatalogIsInstalled() {
        RoleDao roleDao = mock(RoleDao.class);
        RoleActionDao actionDao = mock(RoleActionDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), actionDao);

        RoleDataScopePolicyCatalog catalog = service.dataScopePolicyCatalog("r1", "sales.score");
        assertThat(catalog.referenceDependencies()).isEmpty();
        assertThat(catalog.options()).extracting(RoleDataScopePolicyCatalog.Option::code)
                .doesNotContain(DataScopePolicy.REFERENCE_DEPENDENCY);
        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.grantAction("r1", "sales.score", "query",
                    DataScopePolicy.REFERENCE_DEPENDENCY, TenantScopePolicy.CURRENT_TENANT,
                    null, "score.studentId", "view"))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", "iam.role.reference-dependency-unavailable");
        }
        verify(actionDao, never()).insert(any());
    }

    @Test
    void employeeShortcutRequiresOneActivePositionBelongingToTheEmployee() {
        var roleDao = mock(RoleDao.class);
        var grantDao = mock(EmploymentRoleGrantDao.class);
        var positions = mock(EmployeePositionService.class);
        var first = employeePosition("p1", "alice", "org-a", "dept-a", true);
        var second = employeePosition("p2", "alice", "org-b", "dept-b", true);
        var inactive = employeePosition("p3", "alice", "org-a", "dept-a", true);
        inactive.setSource("directory");
        inactive.setSourceStatus("inactive");
        var foreign = employeePosition("p4", "bob", "org-a", "dept-a", true);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(employmentRole("role", RoleKind.STANDARD)));
        when(grantDao.insert(any())).thenReturn("binding-1", "binding-2");
        when(positions.requireEnabledOrThrow(org.mockito.ArgumentMatchers.eq("p1"), any())).thenReturn(first);
        when(positions.requireEnabledOrThrow(org.mockito.ArgumentMatchers.eq("p2"), any())).thenReturn(second);
        var service = new RoleService(roleDao, mock(AccountRoleGrantDao.class), grantDao, mock(RoleActionDao.class),
                activeTenantVerifier(), RoleActionGrantVerifier.platformActionsOnly(), mock(UserAccountService.class),
                mock(EmployeeService.class), positions, mock(EmployeeAccountService.class), mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));
        try (var tenant = TenantContext.use("tenant_a")) {
            when(positions.activePositionsForRoleResolution("alice")).thenReturn(List.of(inactive, foreign));
            assertThatThrownBy(() -> service.grantEmployeeRole("role", "alice", null))
                    .isInstanceOf(BusinessException.class).hasFieldOrPropertyWithValue("code", "iam.role.employment-selection-required");
            when(positions.activePositionsForRoleResolution("alice")).thenReturn(List.of(first, inactive, foreign));
            assertThat(service.grantEmployeeRole("role", "alice", null).grantId()).isEqualTo("binding-1");
            when(positions.activePositionsForRoleResolution("alice")).thenReturn(List.of(first, second, inactive, foreign));
            for (String selection : List.of("", "p3", "p4")) {
                assertThatThrownBy(() -> service.grantEmployeeRole("role", "alice", selection))
                        .isInstanceOf(BusinessException.class)
                        .hasFieldOrPropertyWithValue("code", "iam.role.employment-selection-required");
            }
            assertThat(service.grantEmployeeRole("role", "alice", "p2").grantId()).isEqualTo("binding-2");
        }
        verify(grantDao).insert(argThat(binding -> "p1".equals(binding.getEmployeePositionId())));
        verify(grantDao).insert(argThat(binding -> "p2".equals(binding.getEmployeePositionId())));
    }

    @Test
    void groupCarriesNoScopesAndAccountDefaultsCannotDependOnPositions() {
        var service = service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));
        Role group = employmentRole("group", RoleKind.GROUP);
        group.setDefaultReadScope(RoleDefaultScope.ALL);
        try (var tenant = TenantContext.use("tenant_a")) {
            service.normalizeBeforeMutation(group);
            service.beforeInsert(group);
            assertThat(RoleScopeDefaults.of(group)).isEqualTo(new RoleScopeDefaults(null, null, null));
            var account = accountRole("account", RoleKind.STANDARD);
            service.beforeInsert(account);
            assertThat(RoleScopeDefaults.of(account)).isEqualTo(
                    new RoleScopeDefaults(RoleDefaultScope.OWNER, RoleDefaultScope.OWNER, RoleDefaultScope.OWNER));
            account.setDefaultUpdateScope(RoleDefaultScope.DEPARTMENT);
            assertThatThrownBy(() -> service.beforeInsert(account)).isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", "iam.role.account-role-data-scope-denied");
        }
    }

    @Test
    void roleScopeCategoriesNeverPromoteUnclassifiedPermissions() {
        var defaults = new RoleScopeDefaults(RoleDefaultScope.ORGANIZATION, RoleDefaultScope.ASSIGNEE,
                RoleDefaultScope.OWNER);
        for (var action : List.of(PlatformAction.VIEW, PlatformAction.QUERY, PlatformAction.TREE,
                PlatformAction.REFERENCE, PlatformAction.EXPORT, PlatformAction.RECYCLE_BIN_QUERY)) {
            assertThat(defaults.resolve(action.permissionActionCode())).isEqualTo(DataScopePolicy.ORGANIZATION);
        }
        for (var action : List.of(PlatformAction.UPDATE, PlatformAction.ENABLE, PlatformAction.DISABLE,
                PlatformAction.SORT, PlatformAction.CONTENT_EDIT, PlatformAction.CONTENT_CONFIRM)) {
            assertThat(defaults.resolve(action.permissionActionCode())).isEqualTo(DataScopePolicy.ASSIGNEE);
        }
        assertThat(defaults.resolve(PlatformAction.BATCH_DELETE.permissionActionCode())).isEqualTo(DataScopePolicy.OWNER);
        assertThat(defaults.resolve("managePermissions")).isEqualTo(DataScopePolicy.NONE);
        assertThat(defaults.resolve("approve")).isEqualTo(DataScopePolicy.NONE);
        assertThat(new RoleScopeDefaults(null, null, null).resolve("view")).isEqualTo(DataScopePolicy.NONE);
    }

    @Test
    void shouldGrantEmploymentRoleToEmployeePosition() {
        RoleDao roleDao = mock(RoleDao.class);
        EmploymentRoleGrantDao employmentGrantDao = mock(EmploymentRoleGrantDao.class);
        EmployeePositionService employeePositionService = mock(EmployeePositionService.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        when(employmentGrantDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
        when(employmentGrantDao.insert(any())).thenReturn("grant-1");
        when(employeePositionService.requireEnabledOrThrow(org.mockito.ArgumentMatchers.eq("position-1"), any()))
                .thenReturn(new EmployeePosition());
        RoleService service = new RoleService(
                roleDao,
                mock(AccountRoleGrantDao.class),
                employmentGrantDao,
                mock(RoleActionDao.class),
                activeTenantVerifier(),
                RoleActionGrantVerifier.platformActionsOnly(),
                mock(UserAccountService.class),
                mock(EmployeeService.class),
                employeePositionService,
                mock(EmployeeAccountService.class),
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThat(service.grantEmploymentRole("r1", "position-1")).isEqualTo("grant-1");
        }

        verify(employmentGrantDao).insert(argThat(grant ->
                "r1".equals(grant.getRoleId())
                        && "position-1".equals(grant.getEmployeePositionId())
                        && Boolean.TRUE.equals(grant.getEnabled())));
    }

    @Test
    void shouldDefaultEmploymentDataActionToRoleDefault() {
        RoleDao roleDao = writableRoleDao();
        RoleActionDao actionDao = mock(RoleActionDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        when(actionDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
        when(actionDao.insert(any())).thenReturn("action-1");
        RoleActionGrantVerifier verifier = (module, action) ->
                new GrantableAction(module, action, action, null, true, true);
        RoleService service = new RoleService(
                roleDao,
                mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class),
                actionDao,
                activeTenantVerifier(),
                verifier,
                mock(UserAccountService.class),
                mock(EmployeeService.class),
                mock(EmployeePositionService.class),
                mock(EmployeeAccountService.class),
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            for (String action : List.of("managePermissions", "approve")) {
                assertThatThrownBy(() -> service.grantAction("r1", "sales.contract", action))
                        .isInstanceOf(BusinessException.class)
                        .hasFieldOrPropertyWithValue("code", "iam.role.action-scope-required");
            }
            service.grantAction("r1", "sales.contract", "view");
        }

        verify(actionDao).insert(argThat(action ->
                action.getDataScopePolicy() == DataScopePolicy.ROLE_DEFAULT));
    }

    @Test
    void shouldRejectNoDataScopeForEmploymentDataAction() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        RoleActionGrantVerifier verifier = (module, action) ->
                new GrantableAction(module, action, action, null, true, true);
        RoleService service = new RoleService(
                roleDao,
                mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class),
                mock(RoleActionDao.class),
                activeTenantVerifier(),
                verifier,
                mock(UserAccountService.class),
                mock(EmployeeService.class),
                mock(EmployeePositionService.class),
                mock(EmployeeAccountService.class),
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.grantAction("r1", "sales.contract", "view",
                    DataScopePolicy.NONE, TenantScopePolicy.CURRENT_TENANT))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(error -> assertThat(((BusinessException) error).actionMessage().code())
                            .isEqualTo("iam.role.action-scope-required"));
        }
    }

    @Test
    void shouldRequireEnabledEmployeeWhenGrantingEmploymentRole() {
        RoleDao roleDao = mock(RoleDao.class);
        EmploymentRoleGrantDao employmentGrantDao = mock(EmploymentRoleGrantDao.class);
        EmployeePositionService employeePositionService = mock(EmployeePositionService.class);
        EmployeeService employeeService = mock(EmployeeService.class);
        EmployeePosition position = employeePosition("position-1", "employee-1", "org-1", "dept-1", true);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        when(employmentGrantDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
        when(employmentGrantDao.insert(any())).thenReturn("grant-1");
        when(employeePositionService.requireEnabledOrThrow(org.mockito.ArgumentMatchers.eq("position-1"), any()))
                .thenReturn(position);
        when(employeeService.requireEnabledOrThrow(org.mockito.ArgumentMatchers.eq("employee-1"), any()))
                .thenReturn(employee("employee-1", "org-1", "dept-1", true));
        RoleService service = new RoleService(
                roleDao,
                mock(AccountRoleGrantDao.class),
                employmentGrantDao,
                mock(RoleActionDao.class),
                activeTenantVerifier(),
                RoleActionGrantVerifier.platformActionsOnly(),
                mock(UserAccountService.class),
                employeeService,
                employeePositionService,
                mock(EmployeeAccountService.class),
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            service.grantEmploymentRole("r1", "position-1");
        }

        verify(employeeService).requireEnabledOrThrow(org.mockito.ArgumentMatchers.eq("employee-1"), any());
    }

    @Test
    void shouldRejectAccountRoleGrantedToEmploymentAndEmploymentRoleGrantedToAccount() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(accountRole("account-role", RoleKind.STANDARD)))
                .thenReturn(List.of(employmentRole("employment-role", RoleKind.STANDARD)));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        assertThatThrownBy(() -> service.grantEmploymentRole("account-role", "position-1"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("当前角色不是任职角色")
                .satisfies(error -> assertThat(((BusinessException) error).actionMessage().code())
                        .isEqualTo("iam.role.not-employment-role"));
        assertThatThrownBy(() -> service.grantAccountRole(
                "employment-role", "user-1", ManagementScopeType.TENANT, "tenant_a"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("当前角色不是账号角色")
                .satisfies(error -> assertThat(((BusinessException) error).actionMessage().code())
                        .isEqualTo("iam.role.not-account-role"));
    }

    @Test
    void shouldProtectSystemManagedRoleGrantsWhenDeletingByGrantId() {
        RoleDao roleDao = mock(RoleDao.class);
        AccountRoleGrantDao accountGrantDao = mock(AccountRoleGrantDao.class);
        EmploymentRoleGrantDao employmentGrantDao = mock(EmploymentRoleGrantDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(systemManagedRole("managed-1")))
                .thenReturn(List.of(systemManagedRole("managed-1")));
        RoleService service = service(roleDao, accountGrantDao, employmentGrantDao, mock(RoleActionDao.class));

        assertThatThrownBy(() -> service.deleteAccountRoleGrant("managed-1", "grant-1", "tenant_a", 0))
                .isInstanceOf(BusinessException.class)
                .hasMessage("系统托管角色不能在当前上下文中修改")
                .hasFieldOrPropertyWithValue("code", "iam.role.system-managed-mutation-denied");
        assertThatThrownBy(() -> service.deleteEmploymentRoleGrant("managed-1", "grant-1", 0))
                .isInstanceOf(BusinessException.class)
                .hasMessage("系统托管角色不能在当前上下文中修改")
                .hasFieldOrPropertyWithValue("code", "iam.role.system-managed-mutation-denied");
        verify(accountGrantDao, never()).deleteByIdAndVersion(any(), any());
        verify(employmentGrantDao, never()).deleteByIdAndVersion(any(), any());
    }

    @Test
    void shouldRejectDeletingPlatformRoleGrantOutsideTheSelectedTargetTenant() {
        RoleDao roleDao = mock(RoleDao.class);
        AccountRoleGrantDao accountGrantDao = mock(AccountRoleGrantDao.class);
        Role platformRole = platformRole("platform-account", RoleAssignmentType.ACCOUNT, RoleKind.STANDARD,
                RoleSharePolicy.PLATFORM);
        AccountRoleGrant tenantAGrant = accountGrant("platform-account", "user-1",
                ManagementScopeType.TENANT, "tenant_a");
        tenantAGrant.setId("grant-1");
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(platformRole));
        when(accountGrantDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(tenantAGrant));
        RoleService service = service(roleDao, accountGrantDao,
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_b")) {
            assertThatThrownBy(() -> service.deleteAccountRoleGrant("platform-account", "grant-1", "tenant_b", 0))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("该账号角色绑定不属于当前管理范围")
                    .hasFieldOrPropertyWithValue("code", "iam.role.account-grant-scope-mismatch");
        }
        verify(accountGrantDao, never()).deleteByIdAndVersion(any(), any());
    }

    @Test
    void crossTenantGrantRequiresAnExplicitPlatformPrincipalAndPlatformContext() {
        RoleDao roles = writableRoleDao();
        RoleActionDao actions = mock(RoleActionDao.class);
        when(roles.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(
                platformRole("platform-role", RoleAssignmentType.EMPLOYMENT, RoleKind.STANDARD, RoleSharePolicy.PLATFORM)));
        RoleService service = service(roles, mock(AccountRoleGrantDao.class), mock(EmploymentRoleGrantDao.class), actions);
        try (var system = TenantContext.system("grant admission test")) {
            assertThatThrownBy(() -> service.grantAction("platform-role", "sales.contract", "query",
                    DataScopePolicy.ALL, TenantScopePolicy.ALL_TENANTS))
                    .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException.class);
            try (var tenantActor = CurrentUserContext.use(CurrentUser.tenantUser("tenant-admin", "Admin", "tenant_a"))) {
                assertThatThrownBy(() -> service.grantAction("platform-role", "sales.contract", "query",
                        DataScopePolicy.ALL, TenantScopePolicy.ALL_TENANTS))
                        .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException.class);
            }
            try (var platformActor = CurrentUserContext.use(CurrentUser.systemUser("admin", "Admin"))) {
                assertThat(service.grantAction("platform-role", "sales.contract", "query", DataScopePolicy.ALL,
                        TenantScopePolicy.ALL_TENANTS)).isEqualTo(1);
            }
        }
        verify(actions).insert(argThat(action -> action.getTenantScopePolicy() == TenantScopePolicy.ALL_TENANTS));
    }

    @Test
    void rejectConflictingAliasesBeforeWritingAnyPartOfTheDraft() {
        RoleDao roles = mock(RoleDao.class);
        RoleActionDao actions = mock(RoleActionDao.class);
        when(roles.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        var service = service(roles, mock(AccountRoleGrantDao.class), mock(EmploymentRoleGrantDao.class), actions);
        var query = new RoleService.PermissionActionCommand("sales.contract", "query", true,
                DataScopePolicy.OWNER, TenantScopePolicy.CURRENT_TENANT, null, null, null);
        var view = new RoleService.PermissionActionCommand("sales.contract", "view", false,
                null, null, null, null, null);
        try (var ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.replacePermissionActions("r1", List.of(query, view)))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", "iam.role.duplicate-permission-action");
            assertThatThrownBy(() -> service.revokeActions("r1", List.of(
                    new RoleService.ActionRevokeCommand("sales.contract", "delete"),
                    new RoleService.ActionRevokeCommand("sales.contract", "batchDelete"))))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", "iam.role.duplicate-permission-action");
        }
        verify(actions, never()).insert(any());
        verify(actions, never()).updateById(any());
    }

    @Test
    void shouldGrantAndRevokeRoleActionAsEnabledFact() {
        RoleDao roleDao = writableRoleDao();
        RoleActionDao actionDao = mock(RoleActionDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        when(actionDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(enabledAction("ra1", "r1", "sales.contract", "view")));
        when(actionDao.insert(any())).thenAnswer(invocation -> {
            invocation.<RoleAction>getArgument(0).setId("ra1");
            return "ra1";
        });
        when(actionDao.updateById(any())).thenReturn(1);
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), actionDao);

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThat(service.grantAction("r1", "sales.contract", "query")).isEqualTo(1);
            assertThat(service.revokeAction("r1", "sales.contract", "query")).isEqualTo(1);
        }

        verify(actionDao).insert(argThat(action ->
                action.getId() != null
                        && "tenant_a".equals(action.getTenantId())
                        && "view".equals(action.getActionCode())
                        && action.getTenantScopePolicy() == TenantScopePolicy.CURRENT_TENANT
                        && Boolean.TRUE.equals(action.getEnabled())));
        verify(actionDao).updateById(argThat(action ->
                "tenant_a".equals(action.getTenantId())
                        && Boolean.FALSE.equals(action.getEnabled())));
    }

    @Test
    void shouldStorePermissionActionCodeReturnedByGrantVerifier() {
        RoleDao roleDao = writableRoleDao();
        RoleActionDao actionDao = mock(RoleActionDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        when(actionDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
        when(actionDao.insert(any())).thenReturn("ra1");
        RoleActionGrantVerifier verifier = (moduleAlias, actionCode) -> {
            assertThat(moduleAlias).isEqualTo("sales.contract");
            assertThat(actionCode).isEqualTo("exportData");
            return new GrantableAction(moduleAlias, actionCode, "create", null, true, false);
        };
        RoleService service = new RoleService(
                roleDao,
                mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class),
                actionDao,
                activeTenantVerifier(),
                verifier,
                mock(UserAccountService.class),
                mock(EmployeeService.class),
                mock(EmployeePositionService.class),
                mock(EmployeeAccountService.class),
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThat(service.grantAction("r1", "sales.contract", "exportData")).isEqualTo(1);
        }

        verify(actionDao).insert(argThat(action -> "create".equals(action.getActionCode())));
    }

    @Test
    void shouldRejectTenantRolePermissionForApplicationThatIsNotOpened() {
        RoleDao roleDao = mock(RoleDao.class);
        RoleActionDao actionDao = mock(RoleActionDao.class);
        Role role = employmentRole("r1", RoleKind.STANDARD);
        role.setTenantId("tenant_a");
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(role));
        TenantApplicationService tenantApplicationService = mock(TenantApplicationService.class);
        doThrow(new ApplicationNotOpenedException("tenant_a", "sales"))
                .when(tenantApplicationService).requireModuleAvailable("tenant_a", "sales.contract");
        RoleService service = new RoleService(
                roleDao,
                mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class),
                actionDao,
                activeTenantVerifier(),
                RoleActionGrantVerifier.platformActionsOnly(),
                mock(UserAccountService.class),
                mock(EmployeeService.class),
                mock(EmployeePositionService.class),
                mock(EmployeeAccountService.class),
                mock(OrganizationService.class),
                tenantApplicationService,
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.grantAction("r1", "sales.contract", "query"))
                    .isInstanceOf(ApplicationNotOpenedException.class);
        }

        verify(actionDao, never()).insert(any());
    }

    @Test
    void workflowParticipantsLosePrivateGroupMembersAfterTransfer() {
        var roles = mock(RoleDao.class);
        var service = service(roles, mock(AccountRoleGrantDao.class), mock(EmploymentRoleGrantDao.class),
                mock(RoleActionDao.class));
        var group = employmentRole("group", RoleKind.GROUP);
        group.setMemberRoleIds("member");
        var member = employmentRole("member", RoleKind.STANDARD);
        member.setOwnerScopeType(RoleOwnerScopeType.ORGANIZATION);
        member.setOwnerScopeId("org-1");
        member.setSharePolicy(RoleSharePolicy.PRIVATE);
        when(roles.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(group), List.of(member), List.of(group), List.of(member), List.of(member));
        var position = employeePosition("position-1", "employee-1", "org-1", "dept-1", true);
        var grant = employmentGrant("group", position.getId());
        var requested = List.of("member");
        var now = java.time.Instant.now();
        try (var tenant = TenantContext.use("tenant_a")) {
            assertThat(service.suppliesEmploymentRole(grant, position, requested, now)).isTrue();
            position.setOrganizationId("org-2");
            assertThat(service.suppliesEmploymentRole(grant, position, requested, now)).isFalse();
            assertThat(service.suppliesEmploymentRole(employmentGrant("member", position.getId()), position, requested, now)).isFalse();
        }
    }

    @Test
    void groupCannotSupplyParticipantsWithoutAnActiveMemberInTheTenant() {
        var roles = mock(RoleDao.class);
        var service = service(roles, mock(AccountRoleGrantDao.class), mock(EmploymentRoleGrantDao.class),
                mock(RoleActionDao.class));
        var group = employmentRole("group", RoleKind.GROUP);
        group.setMemberRoleIds("member");
        var member = employmentRole("member", RoleKind.STANDARD);
        when(roles.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(group), List.of(member), List.of(group), List.of(member),
                        List.of(group), List.of(member), List.of(group));
        try (var tenant = TenantContext.use("tenant_a")) {
            var selected = List.of(group.getId());
            assertThat(service.effectiveAssignmentSources(selected))
                    .containsOnlyKeys("group").containsEntry("group", RoleAssignmentType.EMPLOYMENT);
            member.setEnabled(false);
            assertThat(service.effectiveAssignmentSources(selected)).isEmpty();
            member.setEnabled(true);
            member.setTenantId("tenant_b");
            assertThat(service.effectiveAssignmentSources(selected)).isEmpty();
            group.setEnabled(false);
            assertThat(service.effectiveAssignmentSources(selected)).isEmpty();
        }
    }

    @Test
    void shouldAuthorizeThroughEmploymentRoleGroupMembers() {
        TenantContext.setTenantId("tenant_a");
        RoleDao roleDao = mock(RoleDao.class);
        EmploymentRoleGrantDao employmentGrantDao = mock(EmploymentRoleGrantDao.class);
        RoleActionDao actionDao = mock(RoleActionDao.class);
        Role group = employmentRole("group-1", RoleKind.GROUP);
        group.setMemberRoleIds("r1");
        Role member = employmentRole("r1", RoleKind.STANDARD);
        member.setDefaultReadScope(RoleDefaultScope.DEPARTMENT);
        var binding = employmentGrant("group-1", "position-1");
        when(employmentGrantDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(binding));
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(group)).thenReturn(List.of(member))
                .thenReturn(List.of(group)).thenReturn(List.of(member))
                .thenReturn(List.of(group)).thenReturn(List.of(member));
        when(actionDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(enabledAction("ra1", "r1", "sales.contract", "view")));
        EmployeePositionService employeePositionService = mock(EmployeePositionService.class);
        when(employeePositionService.selectActiveRaw("position-1"))
                .thenReturn(employeePosition("position-1", "employee-1", "org-1", "dept-1", true));
        RoleService service = new RoleService(
                roleDao,
                mock(AccountRoleGrantDao.class),
                employmentGrantDao,
                actionDao,
                activeTenantVerifier(),
                RoleActionGrantVerifier.platformActionsOnly(),
                mock(UserAccountService.class),
                mock(EmployeeService.class),
                employeePositionService,
                mock(EmployeeAccountService.class),
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        BusinessPrincipal principal = BusinessPrincipal.employeePosition("employee-1", null, null, "position-1");
        assertThat(service.effectiveRoleGrants(principal)).singleElement().satisfies(grant -> {
            assertThat(grant.roleId()).isEqualTo("r1");
            assertThat(grant.groupRoleId()).isEqualTo("group-1");
            assertThat(grant.employeePositionId()).isEqualTo("position-1");
            assertThat(grant.defaults().read()).isEqualTo(RoleDefaultScope.DEPARTMENT);
        });
        assertThat(service.effectiveRoleIds(principal)).containsExactly("group-1", "r1");
        assertThat(service.hasActionPermission(principal, "sales.contract", PlatformAction.QUERY.permissionActionCode())).isTrue();
        binding.setExpiresAt(java.time.Instant.EPOCH);
        assertThat(service.effectiveRoleGrants(principal)).isEmpty();
        assertThat(service.hasActionPermission(principal, "sales.contract", PlatformAction.QUERY.permissionActionCode())).isFalse();
        verify(employeePositionService, atLeastOnce()).selectActiveRaw("position-1");
        verify(employeePositionService, never()).select("position-1");
    }

    @Test
    void shouldAggregateEffectiveRoleGrantsFromAccountAndEmployeePositions() {
        AccountRoleGrantDao accountGrantDao = mock(AccountRoleGrantDao.class);
        EmploymentRoleGrantDao employmentGrantDao = mock(EmploymentRoleGrantDao.class);
        RoleDao roleDao = mock(RoleDao.class);
        EmployeeAccountService employeeAccountService = mock(EmployeeAccountService.class);
        EmployeeService employeeService = mock(EmployeeService.class);
        EmployeePositionService employeePositionService = mock(EmployeePositionService.class);
        when(accountGrantDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(accountGrant("account-role", "user-1", ManagementScopeType.TENANT, "tenant_a")));
        when(employeeAccountService.employeeIdOfUser("user-1")).thenReturn("employee-1");
        when(employeeService.selectActiveRaw("employee-1"))
                .thenReturn(employee("employee-1", "org-main", "dept-main", true));
        when(employeePositionService.activePositionsForRoleResolution("employee-1"))
                .thenReturn(List.of(employeePosition("position-1", "employee-1", "org-branch", "dept-branch", true)));
        when(employmentGrantDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(employmentGrant("position-role", "position-1")));
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(accountRole("account-role", RoleKind.STANDARD)))
                .thenReturn(List.of(employmentRole("position-role", RoleKind.STANDARD)));
        RoleService service = new RoleService(
                roleDao,
                accountGrantDao,
                employmentGrantDao,
                mock(RoleActionDao.class),
                activeTenantVerifier(),
                RoleActionGrantVerifier.platformActionsOnly(),
                mock(UserAccountService.class),
                employeeService,
                employeePositionService,
                employeeAccountService,
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        List<EffectiveRoleGrant> grants = service.effectiveRoleGrants("user-1");

        assertThat(grants).extracting(EffectiveRoleGrant::roleId)
                .containsExactly("account-role", "position-role");
        assertThat(grants.get(0))
                .extracting(EffectiveRoleGrant::sourceType, EffectiveRoleGrant::sourceId,
                        EffectiveRoleGrant::managementScopeType, EffectiveRoleGrant::managementScopeId)
                .containsExactly(RoleAssignmentType.ACCOUNT, "user-1", ManagementScopeType.TENANT, "tenant_a");
        assertThat(grants.get(1))
                .extracting(EffectiveRoleGrant::sourceType, EffectiveRoleGrant::sourceId,
                        EffectiveRoleGrant::organizationId, EffectiveRoleGrant::departmentId,
                        EffectiveRoleGrant::employeePositionId)
                .containsExactly(RoleAssignmentType.EMPLOYMENT, "position-1", "org-branch", "dept-branch", "position-1");
        verify(employeeService).selectActiveRaw("employee-1");
        verify(employeeService, never()).select("employee-1");
        verify(employeePositionService).activePositionsForRoleResolution("employee-1");
        verify(employeePositionService, never()).positions("employee-1");
    }

    @Test
    void shouldRequireTenantContextWhenGrantingRoleFacts() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(accountRole("account-role", RoleKind.STANDARD)))
                .thenReturn(List.of(employmentRole("employment-role", RoleKind.STANDARD)));
        AccountRoleGrantDao accountGrantDao = mock(AccountRoleGrantDao.class);
        EmploymentRoleGrantDao employmentGrantDao = mock(EmploymentRoleGrantDao.class);
        when(accountGrantDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
        when(employmentGrantDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
        RoleService service = service(roleDao, accountGrantDao, employmentGrantDao, mock(RoleActionDao.class));

        assertThatThrownBy(() -> service.grantAccountRole(
                "account-role", "user-1", ManagementScopeType.TENANT, "tenant_a"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("iam.role management requires tenant context");
        assertThatThrownBy(() -> service.grantEmploymentRole("employment-role", "position-1"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("iam.role management requires tenant context");
        verify(accountGrantDao, never()).insert(any());
        verify(employmentGrantDao, never()).insert(any());
    }

    @Test
    void ordinaryRoleEditsPreservePrivateSharingAndCannotChangeDataPermissions() {
        var service = spy(service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class)));
        var stored = accountRole("role-1", RoleKind.STANDARD);
        stored.setDefaultReadScope(RoleDefaultScope.MEMBER);
        stored.setDefaultUpdateScope(RoleDefaultScope.ASSIGNEE);
        stored.setDefaultDeleteScope(RoleDefaultScope.OWNER);
        stored.setSharePolicy(RoleSharePolicy.PRIVATE);
        doReturn(stored).when(service).select("role-1");
        var edit = accountRole("role-1", RoleKind.STANDARD);
        edit.setSharePolicy(null);
        var request = ActionExecutionContext.ofActionCode("iam.role", "update", Set.of("role-1"),
                Optional.of(CurrentUser.tenantUser("operator", "Operator", "tenant_a")));
        try (var tenant = TenantContext.use("tenant_a");
             var context = ActionExecutionContextHolder.use(request)) {
            service.normalizeBeforeMutation(edit);
            service.beforeUpdate(edit);
            assertThat(RoleScopeDefaults.of(edit)).isEqualTo(RoleScopeDefaults.of(stored));
            assertThat(edit.getSharePolicy()).isEqualTo(RoleSharePolicy.PRIVATE);
            edit.setDefaultReadScope(RoleDefaultScope.ALL);
            assertThatThrownBy(() -> service.beforeUpdate(edit)).isInstanceOf(PlatformAccessDeniedException.class);
        }
    }

    @Test
    void shouldRejectRoleStructuralFieldChangesAfterCreation() {
        RoleService service = spy(service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class)));
        doReturn(accountRole("role-1", RoleKind.STANDARD)).when(service).select("role-1");

        Role changedAssignment = employmentRole("role-1", RoleKind.STANDARD);
        try (TenantContext.Scope ignored = TenantContext.use("tenant_a")) {
            assertThatThrownBy(() -> service.beforeUpdate(changedAssignment))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("角色创建后不能修改分配类型")
                    .hasFieldOrPropertyWithValue("code", "iam.role.assignment-type-immutable");

            Role changedKind = accountRole("role-1", RoleKind.GROUP);
            assertThatThrownBy(() -> service.beforeUpdate(changedKind))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("角色创建后不能修改角色类型")
                    .hasFieldOrPropertyWithValue("code", "iam.role.kind-immutable");

            Role changedOwner = accountRole("role-1", RoleKind.STANDARD);
            changedOwner.setOwnerScopeType(RoleOwnerScopeType.ORGANIZATION);
            changedOwner.setOwnerScopeId("org-1");
            assertThatThrownBy(() -> service.beforeUpdate(changedOwner))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("角色创建后不能修改归属范围类型")
                    .hasFieldOrPropertyWithValue("code", "iam.role.owner-scope-type-immutable");

            Role existingOrganizationRole = organizationRole("role-2", "org-1");
            doReturn(existingOrganizationRole).when(service).select("role-2");
            Role changedOwnerId = organizationRole("role-2", "org-2");
            assertThatThrownBy(() -> service.beforeUpdate(changedOwnerId))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("角色创建后不能修改归属范围")
                    .hasFieldOrPropertyWithValue("code", "iam.role.owner-scope-id-immutable");
        }
    }

    @Test
    void shouldReturnEffectiveActionGrantsWithRoleGrantContext() {
        RoleActionDao roleActionDao = mock(RoleActionDao.class);
        RoleAction action = enabledAction("action-1", "position-role", "sales.contract", "view");
        when(roleActionDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(action));
        RoleService service = spy(service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), roleActionDao));
        doReturn(List.of(
                EffectiveRoleGrant.employment(employmentRole("position-role", RoleKind.STANDARD), null, "position-1", "org-branch", "dept-branch"),
                EffectiveRoleGrant.employment(employmentRole("position-role", RoleKind.STANDARD), null, "position-2", "org-other", "dept-other")
        )).when(service).effectiveRoleGrants("user-1");

        List<EffectiveRoleActionGrant> grants = service.effectiveActionGrantsWithContext(
                "user-1", "sales.contract", PlatformAction.QUERY.permissionActionCode());

        assertThat(grants).hasSize(2);
        assertThat(grants).allSatisfy(grant -> assertThat(grant.actionGrant()).isSameAs(action));
        assertThat(grants).extracting(grant -> grant.roleGrant().employeePositionId())
                .containsExactly("position-1", "position-2");
    }

    @Test
    void neverCombinesOlderDefaultsWithNewlyInheritedActions() {
        RoleDao roles = mock(RoleDao.class);
        RoleActionDao actions = mock(RoleActionDao.class);
        var service = service(roles, mock(AccountRoleGrantDao.class), mock(EmploymentRoleGrantDao.class), actions);
        var role = accountRole("sales", RoleKind.STANDARD);
        role.setDefaultReadScope(RoleDefaultScope.ALL);
        var before = EffectiveRoleGrant.account(role, "user", ManagementScopeType.TENANT, "tenant_a");
        // A save replaces explicit OWNER with inherited OWNER between reading the role and the action.
        role.setVersion(role.getVersion() + 1);
        role.setDefaultReadScope(RoleDefaultScope.OWNER);
        var current = EffectiveRoleGrant.account(role, "user", ManagementScopeType.TENANT, "tenant_a");
        var view = enabledAction("action", "sales", "sales.contract", "view");
        view.setDataScopePolicy(DataScopePolicy.ROLE_DEFAULT);
        when(actions.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(view));
        when(roles.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(role));
        try (var tenant = TenantContext.use("tenant_a")) {
            assertThat(service.effectiveActionGrantsWithContext(List.of(before), "sales.contract", "view")).isEmpty();
            assertThat(service.effectiveActionGrantsWithContext(List.of(current), "sales.contract", "view"))
                    .singleElement().satisfies(grant -> assertThat(grant.effectiveScope("view")).isEqualTo(DataScopePolicy.OWNER));
        }
    }

    @Test
    void shouldKeepLegacyEffectiveActionGrantsDistinctWhenRoleHasMultipleContexts() {
        RoleActionDao roleActionDao = mock(RoleActionDao.class);
        RoleAction action = enabledAction("action-1", "position-role", "sales.contract", "view");
        when(roleActionDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(action));
        RoleService service = spy(service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), roleActionDao));
        doReturn(List.of(
                EffectiveRoleGrant.employment(employmentRole("position-role", RoleKind.STANDARD), null, "position-1", "org-branch", "dept-branch"),
                EffectiveRoleGrant.employment(employmentRole("position-role", RoleKind.STANDARD), null, "position-2", "org-other", "dept-other")
        )).when(service).effectiveRoleGrants("user-1");

        List<RoleAction> grants = service.effectiveActionGrants("user-1", "sales.contract", PlatformAction.QUERY.permissionActionCode());

        assertThat(grants).containsExactly(action);
    }

    @Test
    void shouldIgnoreDisabledEmployeeAndPositionWhenAggregatingEffectiveRoleGrants() {
        AccountRoleGrantDao accountGrantDao = mock(AccountRoleGrantDao.class);
        EmployeeAccountService employeeAccountService = mock(EmployeeAccountService.class);
        EmployeeService employeeService = mock(EmployeeService.class);
        EmployeePositionService employeePositionService = mock(EmployeePositionService.class);
        RoleDao roleDao = mock(RoleDao.class);
        when(accountGrantDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(accountGrant("account-role", "user-1", ManagementScopeType.TENANT, "tenant_a")));
        when(employeeAccountService.employeeIdOfUser("user-1")).thenReturn("employee-1");
        when(employeeService.select("employee-1")).thenReturn(employee("employee-1", "org-main", "dept-main", false));
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(accountRole("account-role", RoleKind.STANDARD)));
        RoleService service = new RoleService(
                roleDao,
                accountGrantDao,
                mock(EmploymentRoleGrantDao.class),
                mock(RoleActionDao.class),
                activeTenantVerifier(),
                RoleActionGrantVerifier.platformActionsOnly(),
                mock(UserAccountService.class),
                employeeService,
                employeePositionService,
                employeeAccountService,
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));

        assertThat(service.effectiveRoleGrants("user-1")).extracting(EffectiveRoleGrant::roleId)
                .containsExactly("account-role");
    }

    @Test
    void shouldReturnAlignedActionViewWithDisabledMissingActions() {
        RoleActionDao actionDao = mock(RoleActionDao.class);
        when(actionDao.query(any(Criteria.class), any(PageRequest.class), any(Sort[].class)))
                .thenReturn(List.of(enabledAction("ra1", "r1", "sales.contract", "query")));
        RoleService service = service(mock(RoleDao.class), mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), actionDao);

        List<RoleAction> actions = service.alignedActions(
                "r1",
                List.of("sales.contract"),
                List.of("query", "delete")
        );

        assertThat(actions).hasSize(2);
        assertThat(actions.get(0).getActionCode()).isEqualTo("query");
        assertThat(actions.get(0).getEnabled()).isTrue();
        assertThat(actions.get(1).getActionCode()).isEqualTo("delete");
        assertThat(actions.get(1).getEnabled()).isFalse();
    }

    @Test
    void shouldBuildRolePermissionMatrixFromGrantableActions() {
        RoleDao roleDao = mock(RoleDao.class);
        RoleActionDao actionDao = mock(RoleActionDao.class);
        RoleAction viewGrant = enabledAction("ra1", "r1", "sales.contract", "view");
        viewGrant.setDataScopePolicy(DataScopePolicy.OWNER);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(employmentRole("r1", RoleKind.STANDARD)));
        when(actionDao.query(any(Criteria.class), any(PageRequest.class), any(Sort[].class)))
                .thenReturn(List.of(viewGrant));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), actionDao);

        RolePermissionMatrix matrix = service.permissionMatrix("r1", List.of(
                GrantableAction.ofPlatformDefaults("sales.contract", PlatformAction.QUERY),
                GrantableAction.ofPlatformDefaults("sales.contract", PlatformAction.VIEW),
                GrantableAction.ofPlatformDefaults("sales.contract", PlatformAction.TREE),
                GrantableAction.ofPlatformDefaults("sales.contract", PlatformAction.REFERENCE),
                GrantableAction.ofPlatformDefaults("sales.contract", PlatformAction.DELETE),
                GrantableAction.ofPlatformDefaults("sales.contract", PlatformAction.DISABLE),
                GrantableAction.ofPlatformDefaults("sales.contract", PlatformAction.ENABLE)
        ));

        assertThat(matrix.roleId()).isEqualTo("r1");
        assertThat(matrix.modules()).singleElement()
                .satisfies(module -> {
                    assertThat(module.moduleAlias()).isEqualTo("sales.contract");
                    assertThat(module.actions()).hasSize(4);
                    assertThat(module.actions().get(1).permissionActionCode()).isEqualTo("reference");
                    assertThat(module.actions().get(1).granted()).isFalse();
                    assertThat(module.actions()).extracting(RolePermissionAction::defaultScopeCategory)
                            .containsExactly(RoleScopeDefaults.Category.READ, RoleScopeDefaults.Category.READ,
                                    RoleScopeDefaults.Category.DELETE, RoleScopeDefaults.Category.UPDATE);
                    assertThat(module.actions().get(0))
                            .extracting(RolePermissionAction::actionCode,
                                    RolePermissionAction::permissionActionCode,
                                    RolePermissionAction::granted,
                                    RolePermissionAction::dataScopePolicy,
                                    RolePermissionAction::tenantScopePolicy,
                                    RolePermissionAction::dataAuth)
                            .containsExactly("view", "view", true, DataScopePolicy.OWNER,
                                    TenantScopePolicy.CURRENT_TENANT, true);
                    assertThat(module.actions().get(2))
                            .extracting(RolePermissionAction::actionCode,
                                    RolePermissionAction::permissionActionCode,
                                    RolePermissionAction::granted,
                                    RolePermissionAction::dataScopePolicy)
                            .containsExactly("delete", "delete", false, null);
                    assertThat(module.actions().get(3))
                            .extracting(RolePermissionAction::actionCode,
                                    RolePermissionAction::permissionActionCode,
                                    RolePermissionAction::granted)
                            .containsExactly("enable", "enable", false);
                });
    }

    @Test
    void shouldRejectPermissionMatrixForRoleGroup() {
        RoleDao roleDao = mock(RoleDao.class);
        when(roleDao.query(any(Criteria.class), any(PageRequest.class)))
                .thenReturn(List.of(employmentRole("group-1", RoleKind.GROUP)));
        RoleService service = service(roleDao, mock(AccountRoleGrantDao.class),
                mock(EmploymentRoleGrantDao.class), mock(RoleActionDao.class));

        assertThatThrownBy(() -> service.permissionMatrix("group-1", List.of(
                GrantableAction.ofPlatformDefaults("sales.contract", PlatformAction.QUERY)
        )))
                .isInstanceOf(BusinessException.class)
                .hasMessage("角色组不能直接配置动作授权")
                .hasFieldOrPropertyWithValue("code", "iam.role.group-action-grant-denied");
    }

    private RoleService service(RoleDao roleDao, AccountRoleGrantDao accountRoleGrantDao,
                                EmploymentRoleGrantDao employmentRoleGrantDao, RoleActionDao roleActionDao) {
        return service(roleDao, accountRoleGrantDao, employmentRoleGrantDao, roleActionDao,
                new StaticListableBeanFactory().getBeanProvider(ReferenceDependencyScopeCatalogResolver.class));
    }

    private RoleService service(RoleDao roleDao, AccountRoleGrantDao accountRoleGrantDao,
                                EmploymentRoleGrantDao employmentRoleGrantDao, RoleActionDao roleActionDao,
                                ObjectProvider<ReferenceDependencyScopeCatalogResolver> referenceCatalog) {
        EmployeePositionService positions = mock(EmployeePositionService.class);
        when(positions.requireEnabledOrThrow(anyString(), any()))
                .thenAnswer(call -> employeePosition(call.getArgument(0), "employee-1", "org-1", "dept-1", true));
        return new RoleService(
                roleDao,
                accountRoleGrantDao,
                employmentRoleGrantDao,
                roleActionDao,
                activeTenantVerifier(),
                RoleActionGrantVerifier.platformActionsOnly(),
                mock(UserAccountService.class),
                mock(EmployeeService.class),
                positions,
                mock(EmployeeAccountService.class),
                mock(OrganizationService.class),
                mock(TenantApplicationService.class),
                referenceCatalog) {
            @Override
            public net.ximatai.muyun.spring.common.platform.DataScopeCriteriaService getDataScopeCriteriaService() {
                return new net.ximatai.muyun.spring.common.platform.AllowAllDataScopeCriteriaService();
            }
        };
    }

    private RoleDao writableRoleDao() {
        RoleDao dao = mock(RoleDao.class);
        when(dao.updateByIdAndVersion(any(), any())).thenReturn(1);
        return dao;
    }

    private Role accountRole(String id, RoleKind kind) {
        return role(id, "Role " + id, RoleAssignmentType.ACCOUNT, kind);
    }

    private Role employmentRole(String id, RoleKind kind) {
        return role(id, "Role " + id, RoleAssignmentType.EMPLOYMENT, kind);
    }

    private Role organizationRole(String id, String organizationId) {
        Role role = employmentRole(id, RoleKind.STANDARD);
        role.setOwnerScopeType(RoleOwnerScopeType.ORGANIZATION);
        role.setOwnerScopeId(organizationId);
        role.setOwnerScopeKey("organization:" + organizationId);
        role.setSharePolicy(RoleSharePolicy.PRIVATE);
        return role;
    }

    private Role systemManagedRole(String id) {
        Role role = accountRole(id, RoleKind.STANDARD);
        role.setSystemManaged(Boolean.TRUE);
        return role;
    }

    private Role platformRole(String id,
                              RoleAssignmentType assignmentType,
                              RoleKind kind,
                              RoleSharePolicy sharePolicy) {
        Role role = role(id, "Role " + id, assignmentType, kind);
        role.setTenantId(null);
        role.setOwnerScopeType(RoleOwnerScopeType.PLATFORM);
        role.setOwnerScopeId(null);
        role.setOwnerScopeKey("platform");
        role.setSharePolicy(sharePolicy);
        return role;
    }

    private Role role(String id, String title, RoleAssignmentType assignmentType, RoleKind kind) {
        Role role = new Role();
        role.setId(id);
        role.setTenantId("tenant_a");
        role.setTitle(title);
        role.setAssignmentType(assignmentType);
        role.setRoleKind(kind);
        role.setOwnerScopeType(RoleOwnerScopeType.TENANT);
        role.setOwnerScopeId("tenant_a");
        role.setOwnerScopeKey("tenant:tenant_a");
        role.setSharePolicy(RoleSharePolicy.PRIVATE);
        role.setEnabled(Boolean.TRUE);
        return role;
    }

    private AccountRoleGrant accountGrant(String roleId,
                                          String userId,
                                          ManagementScopeType scopeType,
                                          String scopeId) {
        AccountRoleGrant grant = new AccountRoleGrant();
        grant.setRoleId(roleId);
        grant.setUserId(userId);
        grant.setManagementScopeType(scopeType);
        grant.setManagementScopeId(scopeId);
        grant.setEnabled(Boolean.TRUE);
        return grant;
    }

    private EmploymentRoleGrant employmentGrant(String roleId, String employeePositionId) {
        EmploymentRoleGrant grant = new EmploymentRoleGrant();
        grant.setRoleId(roleId);
        grant.setEmployeePositionId(employeePositionId);
        grant.setEnabled(Boolean.TRUE);
        return grant;
    }

    private Employee employee(String id, String organizationId, String departmentId, boolean enabled) {
        Employee employee = new Employee();
        employee.setId(id);
        employee.setOrganizationId(organizationId);
        employee.setDepartmentId(departmentId);
        employee.setEnabled(enabled);
        return employee;
    }

    private EmployeePosition employeePosition(String id, String employeeId, String organizationId,
                                              String departmentId, boolean enabled) {
        EmployeePosition position = new EmployeePosition();
        position.setId(id);
        position.setEmployeeId(employeeId);
        position.setOrganizationId(organizationId);
        position.setDepartmentId(departmentId);
        position.setEnabled(enabled);
        return position;
    }

    private RoleAction enabledAction(String id, String roleId, String moduleAlias, String actionCode) {
        RoleAction action = new RoleAction();
        action.setId(id);
        action.setRoleId(roleId);
        action.setModuleAlias(moduleAlias);
        action.setActionCode(actionCode);
        action.setTenantId("tenant_a");
        action.setTenantScopePolicy(TenantScopePolicy.CURRENT_TENANT);
        action.setDataScopePolicy(DataScopePolicy.NONE);
        action.setEnabled(Boolean.TRUE);
        return action;
    }

    private ActiveTenantVerifier activeTenantVerifier() {
        return mock(ActiveTenantVerifier.class);
    }
}
