package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.platform.PlatformAction;

/** Resolve both the permission key and data-scope requirement from the same action declaration. */
@FunctionalInterface
public interface RoleActionGrantVerifier {
    GrantableAction requireGrantableAction(String moduleAlias, String actionCode);

    static RoleActionGrantVerifier platformActionsOnly() {
        return (module, code) -> PlatformAction.fromCode(code)
                .map(action -> GrantableAction.ofPlatformDefaults(module, action))
                .orElseThrow(() -> new IllegalArgumentException("unsupported actionCode: " + code));
    }
}
