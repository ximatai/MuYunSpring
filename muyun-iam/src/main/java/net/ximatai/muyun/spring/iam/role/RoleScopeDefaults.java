package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.ability.action.BusinessExceptions;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.platform.PlatformAction;

/** Captured from the granting role, never from another assignment or a role group. */
public record RoleScopeDefaults(RoleDefaultScope read, RoleDefaultScope update, RoleDefaultScope delete) {
    public static RoleScopeDefaults of(Role role) {
        return new RoleScopeDefaults(role.getDefaultReadScope(), role.getDefaultUpdateScope(), role.getDefaultDeleteScope());
    }

    void requireComplete() {
        if (read == null || update == null || delete == null) {
            throw BusinessExceptions.warningText("iam.role.defaults-required",
                    TextReference.code("iam.role.defaults-required", "请完整指定读取、修改和删除范围"));
        }
    }

    public DataScopePolicy resolve(String permissionActionCode) {
        Category category = categoryFor(permissionActionCode);
        RoleDefaultScope scope = switch (category) {
            case READ -> read;
            case UPDATE -> update;
            case DELETE -> delete;
            case EXPLICIT -> null;
        };
        return scope == null ? DataScopePolicy.NONE : scope.policy();
    }

    /** A custom permission or a sensitive operation needs an explicit grant scope. */
    public static Category categoryFor(String permissionActionCode) {
        return PlatformAction.fromCode(permissionActionCode).map(action -> switch (action) {
            case VIEW, QUERY, TREE, REFERENCE, EXPORT, RECYCLE_BIN_QUERY -> Category.READ;
            case UPDATE, ENABLE, DISABLE, SORT, CONTENT_EDIT, CONTENT_CONFIRM -> Category.UPDATE;
            case DELETE, BATCH_DELETE -> Category.DELETE;
            case MENU, CREATE, IMPORT, RECYCLE_BIN_RESTORE, RECYCLE_BIN_PURGE, MANAGE_PERMISSIONS -> Category.EXPLICIT;
        }).orElse(Category.EXPLICIT);
    }

    public enum Category { READ, UPDATE, DELETE, EXPLICIT }
}
