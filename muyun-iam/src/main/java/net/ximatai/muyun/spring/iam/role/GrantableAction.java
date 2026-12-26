package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.common.util.Preconditions;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

public record GrantableAction(
        String moduleAlias,
        String actionCode,
        String permissionActionCode,
        String title,
        String titleKey,
        boolean actionAuth,
        boolean dataAuth
) {
    public GrantableAction {
        moduleAlias = PlatformNameRules.requireModuleAlias(moduleAlias);
        actionCode = Preconditions.requireText(actionCode, "actionCode");
        permissionActionCode = permissionActionCode == null || permissionActionCode.isBlank()
                ? actionCode
                : Preconditions.requireText(permissionActionCode, "permissionActionCode");
        title = title == null || title.isBlank() ? actionCode : title.trim();
        titleKey = titleKey == null || titleKey.isBlank() ? null : titleKey.trim();
    }

    public GrantableAction(String moduleAlias,
                           String actionCode,
                           String permissionActionCode,
                           String title,
                           boolean actionAuth,
                           boolean dataAuth) {
        this(moduleAlias, actionCode, permissionActionCode, title, null, actionAuth, dataAuth);
    }

    String permissionKey() {
        return permissionKey(moduleAlias, permissionActionCode);
    }

    static String permissionKey(String moduleAlias, String permissionActionCode) {
        return moduleAlias + ":" + permissionActionCode;
    }

    /** A stored grant needs a scope if any of the actions sharing it uses one.
     * Keep the published action policies intact for execution and diagnosis. */
    static List<GrantableAction> withPermissionScopes(List<GrantableAction> declarations) {
        if (declarations == null || declarations.isEmpty()) return List.of();
        var scoped = declarations.stream().filter(Objects::nonNull).filter(GrantableAction::dataAuth)
                .map(GrantableAction::permissionKey).collect(Collectors.toSet());
        return declarations.stream().filter(Objects::nonNull).map(action ->
                action.dataAuth || !scoped.contains(action.permissionKey()) ? action :
                        new GrantableAction(action.moduleAlias, action.actionCode, action.permissionActionCode,
                                action.title, action.titleKey, action.actionAuth, true)).toList();
    }

    /** One editable grant per permission, preferring the action that owns the permission. */
    static List<GrantableAction> distinctPermissions(List<GrantableAction> declarations) {
        var permissions = new LinkedHashMap<String, GrantableAction>();
        for (GrantableAction action : withPermissionScopes(declarations)) {
            if (action.actionCode.equals(action.permissionActionCode)) {
                permissions.put(action.permissionKey(), action);
            } else {
                permissions.putIfAbsent(action.permissionKey(), action);
            }
        }
        return List.copyOf(permissions.values());
    }

    public static GrantableAction ofPlatformDefaults(String moduleAlias, PlatformAction action) {
        return new GrantableAction(
                moduleAlias,
                action.code(),
                action.permissionActionCode(),
                action.title(),
                action.titleKey(),
                action.actionAuth(),
                action.dataAuth()
        );
    }
}
