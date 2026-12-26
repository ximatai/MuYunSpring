package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.i18n.TextResolver;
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
import java.util.Set;
import java.util.stream.Collectors;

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
        if (moduleAliases.size() > 1) {
            Set<String> requested = moduleAliases.stream().filter(Objects::nonNull).collect(Collectors.toSet());
            return resolveVisible(moduleService.listVisibleModules().stream()
                    .filter(module -> requested.contains(module.getAlias())).toList());
        }
        return editablePermissions(availableActions(moduleAliases.getFirst()));
    }

    List<GrantableAction> availableActions(String alias) {
        if (alias == null) return List.of();
        PlatformModule module = moduleService.resolveVisibleModule(alias);
        return module == null ? List.of() : grantableActions(alias, module, null);
    }

    private static boolean delegable(GrantableAction action) {
        return action.actionAuth() && !TenantAdminImplicitGrantPolicy.administratorOnly(
                action.moduleAlias(), action.actionCode(), action.permissionActionCode());
    }

    static List<GrantableAction> editablePermissions(List<GrantableAction> actions) {
        return GrantableAction.distinctPermissions(actions.stream().filter(RoleGrantableActionResolver::delegable).toList());
    }

    /** Use the same visible catalogue for a whole workspace, including disabled declarations. */
    public List<GrantableAction> resolveVisible(List<PlatformModule> modules) {
        return editablePermissions(publishedActions(modules, null));
    }

    /** Diagnosis also needs inherited actions and actions that do not require an explicit role grant. */
    List<GrantableAction> publishedActions(List<PlatformModule> modules, TextResolver texts) {
        if (modules.isEmpty()) return List.of();
        var aliases = modules.stream().map(PlatformModule::getAlias).distinct().toList();
        var rows = moduleActionService.listByModuleAliases(aliases);
        var declarations = rows.stream().collect(Collectors.groupingBy(PlatformModuleAction::getModuleAlias));
        var localized = texts == null ? null : texts.prepare(rows.stream().map(PlatformModuleAction::titleSource)
                .filter(Objects::nonNull).toList());
        var actions = new ArrayList<GrantableAction>();
        for (PlatformModule module : modules) {
            String alias = module.getAlias();
            var declared = declarations.getOrDefault(alias, List.of());
            if (declared.isEmpty()) {
                actions.addAll(grantableActions(alias, module, null, declared));
            } else {
                declared.stream().filter(action -> Boolean.TRUE.equals(action.getEnabled()))
                        .map(action -> toGrantableAction(alias, action, localized)).forEach(actions::add);
            }
        }
        return List.copyOf(actions);
    }

    @Override
    public RoleActionGrantVerifier forBatch(Set<String> modules) {
        var visible = moduleService.listVisibleModules().stream()
                .filter(module -> modules.contains(module.getAlias())).toList();
        // Index the actual action first. Collapsing to final permissions before this step loses aliases such as query.
        var byAction = publishedActions(visible, null).stream()
                .filter(RoleGrantableActionResolver::delegable)
                .collect(Collectors.toMap(action -> GrantableAction.permissionKey(action.moduleAlias(), action.actionCode()),
                        java.util.function.Function.identity()));
        return (module, action) -> {
            var found = byAction.get(GrantableAction.permissionKey(module, action));
            if (found == null) throw unavailable(module, action);
            return found;
        };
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
        return grantableActions(moduleAlias, module, requested).stream()
                .filter(RoleGrantableActionResolver::delegable)
                .findFirst().orElseThrow(() -> unavailable(moduleAlias, requested));
    }

    private static RuntimeException unavailable(String moduleAlias, String requested) {
        return PlatformErrors.badRequestText(TextReference.code(
                "iam.rejection.platform-role-action-grant-verifier.role-action-requires-configured-module-action",
                "role action requires configured module action: {value1}.{value2}"),
                Map.of("value1", moduleAlias, "value2", requested));
    }

    private List<GrantableAction> grantableActions(String alias, PlatformModule module, String requested) {
        return grantableActions(alias, module, requested, moduleActionService.listByModuleAliases(List.of(alias)));
    }

    private List<GrantableAction> grantableActions(String alias, PlatformModule module, String requested,
                                                    List<PlatformModuleAction> declarations) {
        if (!declarations.isEmpty()) {
            // A disabled catalogue is still authoritative. Only a module with no declarations can use defaults.
            return declarations.stream()
                    .filter(action -> requested == null || requested.equals(action.getActionCode()))
                    .filter(action -> Boolean.TRUE.equals(action.getEnabled()) && action.effectiveActionAuth())
                    .map(action -> toGrantableAction(alias, action, null))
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

    private GrantableAction toGrantableAction(String moduleAlias, PlatformModuleAction action, TextResolver texts) {
        var source = texts == null ? null : action.titleSource();
        String title = source == null ? action.getTitle() : texts.resolve(source, Map.of()).text();
        Optional<PlatformAction> platformAction = PlatformAction.fromCode(action.getActionCode());
        boolean usesPlatformDefaultTitle = platformAction
                .map(candidate -> candidate.usesDefaultTitle(action.getTitle()))
                .orElse(false);
        return new GrantableAction(
                moduleAlias,
                action.getActionCode(),
                action.getPermissionActionCode(),
                usesPlatformDefaultTitle && source == null ? platformAction.orElseThrow().title() : title,
                usesPlatformDefaultTitle ? platformAction.orElseThrow().titleKey() : null,
                action.effectiveActionAuth(),
                moduleActionService.effectiveDataAuth(action)
        );
    }
}
