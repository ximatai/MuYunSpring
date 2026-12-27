package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.exception.ApplicationNotOpenedException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.ActingContext;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.BusinessPrincipal;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicModuleRegistry;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordRuntime;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.iam.user.UserSessionCollaborators;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.platform.reference.StaticAbilityCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class RolePermissionExplanationServiceTest {
    private final RoleService roles = mock(RoleService.class);
    private final UserAccountService accounts = mock(UserAccountService.class);
    private final TenantApplicationService applications = mock(TenantApplicationService.class);
    private final PlatformModuleActionService catalog = mock(PlatformModuleActionService.class);
    private final StaticAbilityCatalog statics = mock(StaticAbilityCatalog.class);
    private final DynamicRecordRuntime dynamic = mock(DynamicRecordRuntime.class);
    private final CurrentUser operator = CurrentUser.tenantUser("admin", "Admin", "tenant-a");
    private final RolePermissionExplanationService service;

    RolePermissionExplanationServiceTest() {
        var admin = mock(TenantAdminImplicitGrantPolicy.class);
        var policies = new RoleActionExecutionPolicyService(roles, applications, admin, catalog);
        var scopes = new RoleDataScopeCriteriaService(roles, policies, admin, Optional.empty(),
                Optional.empty(), Optional.empty());
        var access = new RoleAdministrationAccess(roles, accounts, UserSessionCollaborators.empty(),
                tenant -> assertThat(tenant).isEqualTo("tenant-a"), catalog, policies);
        service = new RolePermissionExplanationService(roles, access, catalog, policies, scopes, statics, dynamic);
        var account = new UserAccount();
        account.setId("reader");
        account.setUsername("Reader");
        account.setTenantId("tenant-a");
        account.setEnabled(true);
        when(accounts.selectActiveRaw("reader")).thenReturn(account);
        when(roles.hasTenantAdministratorAccess("admin", "tenant-a")).thenReturn(true);
    }

    @Test
    void neverProbesAccountsOutsideAnAuthorizedDirectTenantSession() {
        try (var current = CurrentUserContext.use(operator)) {
            assertDenied();
            try (var tenant = TenantContext.use("tenant-b")) {
                assertDenied();
            }
            try (var tenant = TenantContext.use("tenant-a")) {
                try (var bypass = TenantContext.bypassTenantFilter("test scope")) {
                    assertDenied();
                }
                try (var acting = ActingContextHolder.use(new ActingContext("delegation", operator,
                        BusinessPrincipal.employee("employee", "org", "department"), null, null))) {
                    assertDenied();
                }
                when(roles.hasTenantAdministratorAccess("admin", "tenant-a")).thenReturn(false);
                assertDenied();
            }
        }
        verify(accounts, never()).selectActiveRaw(anyString());
        verifyNoInteractions(catalog, statics, dynamic);
    }

    @Test
    void distinguishesUnpublishedUnavailableAndMissingViewWithoutAccessingAnyRecord() {
        try (var current = CurrentUserContext.use(operator); var tenant = TenantContext.use("tenant-a")) {
            String module = "sales.invoice";
            when(catalog.requireExecutionPolicy(module, "unknown")).thenThrow(new PlatformAccessDeniedException("disabled"));
            when(catalog.requireExecutionPolicy(module, "export")).thenReturn(PlatformAction.EXPORT.executionPolicy());
            when(catalog.requireExecutionPolicy(module, "view")).thenReturn(PlatformAction.VIEW.executionPolicy());
            assertThat(service.explain("reader", module, "unknown", null).decision()).isEqualTo("UNPUBLISHED");
            assertThat(service.explain("reader", module, "export", null).decision()).isEqualTo("ACTION_DENIED");
            when(roles.hasActionPermission("reader", module, "export")).thenReturn(true);
            var denied = service.explain("reader", module, "export", "invoice");
            assertThat(denied.actionAllowed()).isFalse();
            assertThat(denied.decision()).isEqualTo("VIEW_REQUIRED");
            assertThat(denied.recordResult()).isEqualTo(RolePermissionExplanation.RecordResult.ACTION_DENIED);
            doThrow(new ApplicationNotOpenedException("tenant-a", "sales"))
                    .when(applications).requireModuleAvailable("tenant-a", module);
            assertThat(service.explain("reader", module, "view", null).decision()).isEqualTo("APPLICATION_NOT_OPENED");
            assertThat(CurrentUserContext.currentUser()).contains(operator);
            assertThat(TenantContext.currentTenantId()).contains("tenant-a");
        }
        verifyNoInteractions(statics, dynamic);
    }

    @Test
    void doesNotProbeUnmappedStaticActionsOrNonRecordOperations() {
        String module = "iam.employee_account";
        var unmapped = mock(net.ximatai.muyun.spring.iam.employee.EmployeeAccountService.class);
        when(dynamic.registry()).thenReturn(new DynamicModuleRegistry());
        when(statics.abilities()).thenReturn(List.of(unmapped));
        when(unmapped.getModuleAlias()).thenReturn(module);
        when(catalog.requireExecutionPolicy(module, "inspect")).thenReturn(
                new ActionExecutionPolicy("inspect", PlatformActionLevel.RECORD, null, true, true, null, null));
        when(catalog.requireExecutionPolicy(module, "create")).thenReturn(PlatformAction.CREATE.executionPolicy());
        try (var current = CurrentUserContext.use(operator); var tenant = TenantContext.use("tenant-a")) {
            for (String code : List.of("inspect", "create")) {
                when(roles.hasActionPermission("reader", module, code)).thenReturn(true);
                var decision = service.explain("reader", module, code, "role-1");
                assertThat(decision.actionAllowed()).isTrue();
                assertThat(decision.recordResult()).isEqualTo(RolePermissionExplanation.RecordResult.UNSUPPORTED);
            }
        }
        verify(unmapped, never()).count(any());
    }

    private void assertDenied() {
        assertThatThrownBy(() -> service.explain("reader", "sales.invoice", "view", null))
                .isInstanceOf(PlatformAccessDeniedException.class);
    }
}
