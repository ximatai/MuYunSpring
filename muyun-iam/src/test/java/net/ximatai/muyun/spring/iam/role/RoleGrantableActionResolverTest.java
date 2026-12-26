package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.platform.module.ModuleKind;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleAction;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RoleGrantableActionResolverTest {
    @Test
    void neitherReservedActionsNorAliasesInheritingThemCanAppearInTheEditor() {
        assertThat(RoleGrantableActionResolver.editablePermissions(List.of(
                new GrantableAction("iam.user", "manageRoles", "view", "Manage", true, false),
                new GrantableAction("iam.employee", "assign", "manageRoles", "Assign", true, false),
                new GrantableAction("iam.role", "explainPermissions", "view", "Inspect", true, false)
        ))).isEmpty();
    }

    @Test
    void grantDirectoryAndScopeVerifierUseTheSharedEffectivePolicy() {
        var modules = mock(PlatformModuleService.class);
        var actions = mock(PlatformModuleActionService.class);
        var module = new PlatformModule();
        module.setModuleKind(ModuleKind.DYNAMIC);
        when(modules.resolveVisibleModule("sales.expense")).thenReturn(module);
        var action = new PlatformModuleAction();
        action.setModuleAlias("sales.expense");
        action.setActionCode("approve");
        action.setEnabled(true);
        action.setActionAuth(true);
        action.setDataAuth(true);
        when(actions.listByModuleAliases(List.of("sales.expense"))).thenReturn(List.of(action));
        var directory = new RoleGrantableActionResolver(modules, actions);

        when(actions.effectiveDataAuth(action)).thenReturn(false);
        assertThat(directory.resolve(List.of("sales.expense"))).singleElement()
                .satisfies(grant -> assertThat(grant.dataAuth()).isFalse());
        assertThat(directory.requireGrantableAction("sales.expense", "approve").dataAuth()).isFalse();
        when(actions.effectiveDataAuth(action)).thenReturn(true);
        assertThat(directory.resolve(List.of("sales.expense"))).singleElement()
                .satisfies(grant -> assertThat(grant.dataAuth()).isTrue());
        assertThat(directory.requireGrantableAction("sales.expense", "approve").dataAuth()).isTrue();
    }

    @Test
    void permissionKeepsTheOwnersTitleAndEveryEnabledAliasesScopeRequirement() {
        String alias = "sales.expense";
        var modules = mock(PlatformModuleService.class);
        var actions = mock(PlatformModuleActionService.class);
        var module = new PlatformModule();
        module.setAlias(alias);
        module.setModuleKind(ModuleKind.DYNAMIC);
        when(modules.resolveVisibleModule(alias)).thenReturn(module);
        when(modules.listVisibleModules()).thenReturn(List.of(module));
        var view = new PlatformModuleAction();
        var query = new PlatformModuleAction();
        for (var action : List.of(view, query)) {
            action.setModuleAlias(alias);
            action.setEnabled(true);
            action.setActionAuth(true);
            action.setPermissionActionCode("view");
        }
        view.setActionCode("view");
        view.setTitle("Open expense");
        query.setActionCode("query");
        query.setTitle("Find expenses");
        when(actions.effectiveDataAuth(query)).thenReturn(true);
        var resolver = new RoleGrantableActionResolver(modules, actions);
        for (var order : List.of(List.of(view, query), List.of(query, view))) {
            when(actions.listByModuleAliases(List.of(alias))).thenReturn(order);
            assertThat(resolver.resolve(List.of(alias))).singleElement().satisfies(grant -> {
                assertThat(grant.actionCode()).isEqualTo("view");
                assertThat(grant.title()).isEqualTo("Open expense");
                assertThat(grant.dataAuth()).isTrue();
            });
            var batch = resolver.forBatch(Set.of(alias));
            for (String requested : List.of("view", "query")) {
                var direct = resolver.requireGrantableAction(alias, requested);
                assertThat(direct.actionCode()).isEqualTo(requested);
                assertThat(direct.dataAuth()).isTrue();
                assertThat(batch.requireGrantableAction(alias, requested)).isEqualTo(direct);
            }
            assertThat(resolver.publishedActions(List.of(module), null)).filteredOn(a -> !a.dataAuth())
                    .extracting(GrantableAction::actionCode).containsExactly("view");
        }
        query.setEnabled(false);
        assertThat(resolver.requireGrantableAction(alias, "view").dataAuth()).isFalse();
        assertThatThrownBy(() -> resolver.forBatch(Set.of(alias)).requireGrantableAction(alias, "query"))
                .hasMessageContaining("query");
    }

    @Test
    void shouldNotFallBackToStaticDefaultsWhenGovernanceDisablesAllRegisteredActions() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        PlatformModule module = new PlatformModule();
        module.setAlias("iam.user");
        module.setModuleKind(ModuleKind.STATIC);
        PlatformModuleAction action = new PlatformModuleAction();
        action.setModuleAlias("iam.user");
        action.setActionCode("query");
        action.setActionAuth(true);
        action.setActionAuthOverride(false);
        action.setEnabled(true);
        when(moduleService.resolveVisibleModule("iam.user")).thenReturn(module);
        when(moduleActionService.listByModuleAliases(List.of("iam.user"))).thenReturn(List.of(action));
        RoleGrantableActionResolver resolver = new RoleGrantableActionResolver(moduleService, moduleActionService);

        assertThat(resolver.resolve(List.of("iam.user"))).isEmpty();
    }
}
