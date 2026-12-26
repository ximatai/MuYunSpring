package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.platform.module.ModuleKind;
import net.ximatai.muyun.spring.platform.module.PlatformModuleAction;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Component
public class RoleGrantableActionResolver implements RoleActionGrantVerifier {
    private final PlatformModuleService moduleService;
    private final PlatformModuleActionService moduleActionService;
    private final StaticModuleActionRegistry staticModuleActionRegistry;

    public RoleGrantableActionResolver(PlatformModuleService moduleService,
                                       PlatformModuleActionService moduleActionService) {
        this(moduleService, moduleActionService, new StaticModuleActionRegistry());
    }

    @Autowired
    public RoleGrantableActionResolver(PlatformModuleService moduleService,
                                       PlatformModuleActionService moduleActionService,
                                       StaticModuleActionRegistry staticModuleActionRegistry) {
        this.moduleService = Objects.requireNonNull(moduleService);
        this.moduleActionService = Objects.requireNonNull(moduleActionService);
        this.staticModuleActionRegistry = staticModuleActionRegistry == null
                ? new StaticModuleActionRegistry()
                : staticModuleActionRegistry;
    }

    public List<GrantableAction> resolve(List<String> moduleAliases) {
        if (moduleAliases == null || moduleAliases.isEmpty()) {
            return List.of();
        }
        var actions = new ArrayList<GrantableAction>();
        for (String moduleAlias : moduleAliases.stream().filter(Objects::nonNull).distinct().toList()) {
            PlatformModule module = moduleService.resolveVisibleModule(moduleAlias);
            if (module == null) {
                continue;
            }
            actions.addAll(grantableActions(moduleAlias, module, null));
        }
        return GrantableAction.distinctPermissions(actions);
    }

    @Override
    public GrantableAction requireGrantableAction(String moduleAlias, String actionCode) {
        String requested = Preconditions.requireText(actionCode, "actionCode");
        PlatformModule module = moduleService.resolveVisibleModule(moduleAlias);
        if (module == null) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.platform-role-action-grant-verifier.role-action-requires-existing-module",
                    "role action requires existing module: {value1}"), Map.of("value1", String.valueOf(moduleAlias)));
        }
        return grantableActions(moduleAlias, module, requested).stream().findFirst().orElseThrow(() ->
                PlatformErrors.badRequestText(TextReference.code(
                        "iam.rejection.platform-role-action-grant-verifier.role-action-requires-configured-module-action",
                        "role action requires configured module action: {value1}.{value2}"),
                        Map.of("value1", moduleAlias, "value2", requested)));
    }

    private List<GrantableAction> grantableActions(String alias, PlatformModule module, String requested) {
        List<PlatformModuleAction> declarations = moduleActionService.listByModuleAliases(List.of(alias));
        if (!declarations.isEmpty()) {
            // A disabled catalogue is still authoritative. Only a module with no declarations can use defaults.
            return declarations.stream()
                    .filter(action -> requested == null || requested.equals(action.getActionCode()))
                    .filter(action -> Boolean.TRUE.equals(action.getEnabled()) && action.effectiveActionAuth())
                    .map(action -> toGrantableAction(alias, action))
                    .toList();
        }
        if (module.getModuleKind() != null && module.getModuleKind() != ModuleKind.STATIC) {
            return List.of();
        }
        return staticModuleActionRegistry.grantableActions(alias).stream()
                .filter(action -> requested == null || requested.equals(action.code()))
                .map(action -> GrantableAction.ofPlatformDefaults(alias, action))
                .toList();
    }

    private GrantableAction toGrantableAction(String moduleAlias, PlatformModuleAction action) {
        Optional<PlatformAction> platformAction = PlatformAction.fromCode(action.getActionCode());
        boolean usesPlatformDefaultTitle = platformAction
                .map(candidate -> candidate.usesDefaultTitle(action.getTitle()))
                .orElse(false);
        return new GrantableAction(
                moduleAlias,
                action.getActionCode(),
                action.getPermissionActionCode(),
                usesPlatformDefaultTitle ? platformAction.orElseThrow().title() : action.getTitle(),
                usesPlatformDefaultTitle ? platformAction.orElseThrow().titleKey() : null,
                action.effectiveActionAuth(),
                moduleActionService.effectiveDataAuth(action)
        );
    }
}
