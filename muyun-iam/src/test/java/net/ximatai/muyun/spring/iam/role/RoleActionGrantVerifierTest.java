package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.platform.module.ModuleKind;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleAction;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleActionGrantVerifierTest {
    @Test
    void missingActionCodeDoesNotSelectTheFirstAction() {
        var verifier = new RoleGrantableActionResolver(mock(PlatformModuleService.class),
                mock(PlatformModuleActionService.class));
        assertThatThrownBy(() -> verifier.requireGrantableAction("iam.user", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("actionCode");
        assertThatThrownBy(() -> verifier.requireGrantableAction("iam.user", " "))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("actionCode");
    }

    @Test
    void shouldRejectMissingModule() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(
                moduleService,
                mock(PlatformModuleActionService.class)
        );

        assertThatThrownBy(() -> verifier.requireGrantableAction("sales.contract", "query"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("existing module");
    }

    @Test
    void shouldAllowStandardPlatformActionForStaticModuleWithoutRegisteredActions() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", ModuleKind.STATIC));
        when(moduleActionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(
                moduleService,
                moduleActionService
        );

        assertThat(verifier.requireGrantableAction("sales.contract", "query").permissionActionCode()).isEqualTo("view");
    }

    @Test
    void shouldRejectUndeclaredPlatformActionForStaticModuleWithoutRegisteredActions() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", ModuleKind.STATIC));
        when(moduleActionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(
                moduleService,
                moduleActionService,
                new StaticModuleActionRegistry(Map.of("sales.contract", List.of(PlatformAction.QUERY)))
        );

        assertThatThrownBy(() -> verifier.requireGrantableAction("sales.contract", "delete"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("configured module action");
        assertThat(verifier.requireGrantableAction("sales.contract", "query").permissionActionCode()).isEqualTo("view");
    }

    @Test
    void shouldAllowRegisteredModuleAction() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("iam.user"))
                .thenReturn(module("iam.user", ModuleKind.STATIC));
        when(moduleActionService.listByModuleAliases(List.of("iam.user")))
                .thenReturn(List.of(moduleAction("changePassword", true)));
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(
                moduleService,
                moduleActionService,
                new StaticModuleActionRegistry(Map.of("iam.user", List.of()))
        );

        assertThat(verifier.requireGrantableAction("iam.user", "changePassword").permissionActionCode()).isEqualTo("changePassword");
    }

    @Test
    void shouldReturnRegisteredPermissionActionCode() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", ModuleKind.DYNAMIC));
        when(moduleActionService.listByModuleAliases(List.of("sales.contract")))
                .thenReturn(List.of(moduleAction("exportData", "create", true)));
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(
                moduleService,
                moduleActionService
        );

        assertThat(verifier.requireGrantableAction("sales.contract", "exportData").permissionActionCode()).isEqualTo("create");
    }

    @Test
    void shouldUseEffectivePermissionGovernanceForRegisteredAction() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        PlatformModuleAction action = moduleAction("exportData", "create", true);
        action.setDataAuth(Boolean.TRUE);
        action.setDataAuthOverride(false);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", ModuleKind.DYNAMIC));
        when(moduleActionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of(action));
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(moduleService, moduleActionService);

        assertThat(verifier.requireGrantableAction("sales.contract", "exportData").permissionActionCode()).isEqualTo("create");
        assertThat(verifier.requireGrantableAction("sales.contract", "exportData").dataAuth()).isFalse();
    }

    @Test
    void shouldRejectRegisteredActionWhenGovernanceDisablesActionAuth() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        PlatformModuleAction action = moduleAction("submit", true);
        action.setActionAuthOverride(false);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", ModuleKind.DYNAMIC));
        when(moduleActionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of(action));
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(moduleService, moduleActionService);

        assertThatThrownBy(() -> verifier.requireGrantableAction("sales.contract", "submit"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("configured module action");
    }

    @Test
    void shouldNotFallBackToStaticDefaultsWhenGovernanceDisablesAllRegisteredActions() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        PlatformModuleAction action = moduleAction("query", true);
        action.setActionAuthOverride(false);
        when(moduleService.resolveVisibleModule("iam.user"))
                .thenReturn(module("iam.user", ModuleKind.STATIC));
        when(moduleActionService.listByModuleAliases(List.of("iam.user"))).thenReturn(List.of(action));
        StaticModuleActionRegistry registry = mock(StaticModuleActionRegistry.class);
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(
                moduleService, moduleActionService, registry);

        assertThatThrownBy(() -> verifier.requireGrantableAction("iam.user", "query"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("configured module action");

        verify(registry, never()).grantableActions("iam.user");
    }


    @Test
    void shouldRejectStaticActionMissingFromRegisteredModuleActions() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("iam.user"))
                .thenReturn(module("iam.user", ModuleKind.STATIC));
        when(moduleActionService.listByModuleAliases(List.of("iam.user")))
                .thenReturn(List.of(moduleAction("query", true)));
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(
                moduleService,
                moduleActionService,
                new StaticModuleActionRegistry(Map.of("iam.user", List.of(PlatformAction.TREE)))
        );

        assertThatThrownBy(() -> verifier.requireGrantableAction("iam.user", "tree"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("configured module action");

        verify(moduleActionService).listByModuleAliases(List.of("iam.user"));
    }

    @Test
    void shouldRequireRegisteredActionForDynamicModuleEvenWhenActionIsPlatformStandard() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", ModuleKind.DYNAMIC));
        when(moduleActionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(
                moduleService,
                moduleActionService
        );

        assertThatThrownBy(() -> verifier.requireGrantableAction("sales.contract", "query"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("configured module action");
    }

    @Test
    void shouldRejectRegisteredActionThatDoesNotParticipateInActionAuth() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", ModuleKind.DYNAMIC));
        when(moduleActionService.listByModuleAliases(List.of("sales.contract")))
                .thenReturn(List.of(moduleAction("submit", false)));
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(moduleService, moduleActionService);

        assertThatThrownBy(() -> verifier.requireGrantableAction("sales.contract", "submit"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("configured module action");
    }

    @Test
    void disabledModuleActionsCannotReappearInTheDirectoryOrThroughDirectGrants() {
        var modules = mock(PlatformModuleService.class);
        var actions = mock(PlatformModuleActionService.class);
        when(modules.resolveVisibleModule("iam.user")).thenReturn(module("iam.user", ModuleKind.STATIC));
        var disabled = moduleAction("view", true);
        disabled.setEnabled(false);
        when(actions.listByModuleAliases(List.of("iam.user"))).thenReturn(List.of(disabled));
        var resolver = new RoleGrantableActionResolver(modules, actions);

        assertThat(resolver.resolve(List.of("iam.user"))).isEmpty();
        assertThatThrownBy(() -> resolver.requireGrantableAction("iam.user", "view"))
                .isInstanceOf(PlatformException.class).hasMessageContaining("configured module action");
    }

    @Test
    void shouldNotUseStaticFallbackWhenRegisteredActionsExist() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("iam.user"))
                .thenReturn(module("iam.user", ModuleKind.STATIC));
        when(moduleActionService.listByModuleAliases(List.of("iam.user")))
                .thenReturn(List.of(moduleAction("query", true)));
        StaticModuleActionRegistry registry = mock(StaticModuleActionRegistry.class);
        RoleGrantableActionResolver verifier = new RoleGrantableActionResolver(
                moduleService,
                moduleActionService,
                registry
        );

        assertThatThrownBy(() -> verifier.requireGrantableAction("iam.user", "tree"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("configured module action");

        verify(registry, never()).grantableActions("iam.user");
    }

    @Test
    void batchReadsOnceAndPreservesInheritedActionsAndEligibilityChecks() {
        var modules = mock(PlatformModuleService.class);
        var actions = mock(PlatformModuleActionService.class);
        var visible = List.of(module("iam.user", ModuleKind.STATIC), module("iam.role", ModuleKind.STATIC));
        when(modules.listVisibleModules()).thenReturn(visible);
        var disabled = moduleAction("delete", true);
        disabled.setEnabled(false);
        var other = moduleAction("rolePermissions", true);
        other.setModuleAlias("iam.role");
        when(actions.listByModuleAliases(List.of("iam.user", "iam.role"))).thenReturn(List.of(
                moduleAction("query", "view", true), moduleAction("view", true), disabled,
                moduleAction("manageRoles", true), moduleAction("lookup", false), other));
        var verifier = new RoleGrantableActionResolver(modules, actions).forBatch(Set.of("iam.user", "iam.role"));
        assertThat(verifier.requireGrantableAction("iam.user", "query").permissionActionCode()).isEqualTo("view");
        assertThat(verifier.requireGrantableAction("iam.role", "rolePermissions").permissionActionCode()).isEqualTo("rolePermissions");
        for (String code : List.of("delete", "manageRoles", "lookup", "rolePermissions")) {
            assertThatThrownBy(() -> verifier.requireGrantableAction("iam.user", code)).isInstanceOf(PlatformException.class);
        }
        verify(modules).listVisibleModules();
        verify(actions).listByModuleAliases(List.of("iam.user", "iam.role"));
    }

    private PlatformModuleAction moduleAction(String actionCode, boolean actionAuth) {
        return moduleAction(actionCode, actionCode, actionAuth);
    }

    private PlatformModuleAction moduleAction(String actionCode, String permissionActionCode, boolean actionAuth) {
        PlatformModuleAction action = new PlatformModuleAction();
        action.setModuleAlias("iam.user");
        action.setActionCode(actionCode);
        action.setPermissionActionCode(permissionActionCode);
        action.setActionAuth(actionAuth);
        action.setEnabled(Boolean.TRUE);
        return action;
    }

    private PlatformModule module(String moduleAlias, ModuleKind moduleKind) {
        PlatformModule module = new PlatformModule();
        module.setAlias(moduleAlias);
        module.setModuleKind(moduleKind);
        return module;
    }
}
