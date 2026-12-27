package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.iam.organization.OrganizationModulePolicy;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaResult;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Business permissions may be delegated independently of the operator's own business duties.
 * Only an administrator may create or pass on role administration authority. */
final class RoleAdministrationPolicy {
    private static final Set<String> READ_ONLY = Set.of(PlatformAction.VIEW.code(), PlatformAction.MENU.code(),
            PlatformAction.REFERENCE.code());
    private static final PageRequest ALL = new PageRequest(0, Integer.MAX_VALUE);
    private final RoleService roles;
    private final RoleActionDao actions;

    RoleAdministrationPolicy(RoleService roles, RoleActionDao actions) {
        this.roles = roles;
        this.actions = actions;
    }

    static boolean managesRoles(String module, String permission) {
        return RoleService.MODULE_ALIAS.equals(module) && !READ_ONLY.contains(permission);
    }

    /** Authorization to execute a business action is independent of permission to grant it.
     * Compare the stored permission code, including all aliases sharing that code. */
    static boolean reserved(String module, String permission) {
        return managesRoles(module, permission)
                || (OrganizationService.MODULE_ALIAS.equals(module) && OrganizationModulePolicy.ACTION.equals(permission))
                || PlatformAction.MANAGE_PERMISSIONS.code().equals(permission);
    }

    static boolean reserved(GrantableAction action) {
        return reserved(action.moduleAlias(), action.permissionActionCode());
    }

    boolean delegated() {
        var operator = CurrentUserContext.currentUser().orElse(null);
        if (operator == null || operator.system()) return false;
        if (ActingContextHolder.current().isPresent() || TenantContext.tenantFilterBypassed()
                || TenantContext.currentTenantId().filter(id -> id.equals(operator.tenantId())).isEmpty()) return true;
        var result = ActionExecutionContextHolder.current().map(ActionExecutionContext::authorizationResult)
                .filter(auth -> operator.userId().equals(auth.operatorId()));
        return result.map(auth -> !RoleActionExecutionPolicyService.DECISION_TENANT_ADMIN_GRANTED.equals(auth.decision()))
                .orElseGet(() -> !roles.hasTenantAdministratorAccess(operator.userId(), operator.tenantId()));
    }

    /** Check again inside the transaction. The definition or one of its members may have
     * acquired management permissions after the endpoint checked the request. */
    void requireWritable(Role role) {
        requireWritable(role, null);
    }

    void requireWritable(Role role, Role proposed) {
        var context = ActionExecutionContextHolder.current()
                .filter(action -> RoleService.MODULE_ALIAS.equals(action.moduleAlias()))
                .filter(action -> action.authorizationResult() != null).orElse(null);
        boolean delegated = delegated();
        if (context == null) {
            if (delegated) throw denied();
            return;
        }
        lock(role.getId());
        var proposedMembers = lockGroupMembers(role, proposed);
        if (delegated) {
            if (!context.actionPolicy().requiresDataScope()
                    || !managesRoles(context.moduleAlias(), context.actionPolicy().permissionActionCode())) throw denied();
            roles.requireRecordScope(context.actionPolicy(), Set.of(role.getId()));
            requireGroupMembers(proposedMembers, proposed);
        }
    }

    /** The existing and proposed members may overlap. Take each partition once in stable order
     * before evaluating either side of a change to a group. */
    private Set<String> lockGroupMembers(Role existing, Role proposed) {
        Set<String> next = proposed != null && proposed.getRoleKind() == RoleKind.GROUP
                ? roles.parseRoleIds(proposed.getMemberRoleIds()) : Set.of();
        boolean wasGroup = existing != null && existing.getRoleKind() == RoleKind.GROUP;
        if (!wasGroup && next.isEmpty()) return next;
        var affected = new TreeSet<>(next);
        if (wasGroup) affected.addAll(roles.parseRoleIds(existing.getMemberRoleIds()));
        affected.forEach(this::lock);
        return next;
    }

    void lock(String id) {
        PlatformAbilityRuntime.lockMutationPartition(RoleService.MODULE_ALIAS, id);
    }

    /** Evaluate groups as a whole, even if a protected member is currently disabled.
     * Revoking its last management permission makes a role a business role again. */
    DataScopeCriteriaResult manageableDefinitions(DataScopeCriteriaResult scope) {
        return manageableDefinitions(scope, Set.of());
    }

    DataScopeCriteriaResult manageableDefinitions(DataScopeCriteriaResult scope, Set<String> shared) {
        var protectedIds = new HashSet<String>();
        actions.query(roles.activeCriteria(Criteria.of().eq("moduleAlias", RoleService.MODULE_ALIAS)
                        .eq("enabled", true).notIn("actionCode", List.copyOf(READ_ONLY))), ALL)
                .forEach(grant -> protectedIds.add(grant.getRoleId()));
        actions.query(roles.activeCriteria(Criteria.of().eq("moduleAlias", OrganizationService.MODULE_ALIAS)
                        .eq("enabled", true).eq("actionCode",
                                OrganizationModulePolicy.ACTION)), ALL)
                .forEach(grant -> protectedIds.add(grant.getRoleId()));
        actions.query(roles.activeCriteria(Criteria.of().eq("enabled", true)
                        .eq("actionCode", PlatformAction.MANAGE_PERMISSIONS.code())), ALL)
                .forEach(grant -> protectedIds.add(grant.getRoleId()));
        var groups = roles.listRaw(Criteria.of().eq("roleKind", RoleKind.GROUP), ALL);
        var members = groups.stream().flatMap(group -> roles.parseRoleIds(group.getMemberRoleIds()).stream())
                .distinct().toList();
        if (!members.isEmpty()) {
            var allowed = roles.listRaw(Criteria.of().in("id", members).and(includeShared(scope, shared).criteria()), ALL).stream()
                    .map(Role::getId).filter(id -> !protectedIds.contains(id)).collect(Collectors.toSet());
            for (var group : groups) {
                if (!allowed.containsAll(roles.parseRoleIds(group.getMemberRoleIds()))) protectedIds.add(group.getId());
            }
        }
        return protectedIds.isEmpty() ? scope : DataScopeCriteriaResult.restricted(
                Criteria.of().notIn("id", List.copyOf(protectedIds)).and(scope.criteria()));
    }

    static DataScopeCriteriaResult includeShared(DataScopeCriteriaResult scope, Set<String> shared) {
        if (!scope.restricted() || shared.isEmpty()) return scope;
        Criteria combined = Criteria.of().orGroup(scope.criteria().getRoot())
                .orGroup(Criteria.of().in("id", List.copyOf(shared)).getRoot());
        return DataScopeCriteriaResult.restricted(combined);
    }

    private void requireGroupMembers(Set<String> ids, Role group) {
        if (ids.isEmpty()) return;
        var policy = definitionPolicy();
        var scope = roles.readScopeByPolicy(policy, Criteria.of());
        // Creating a group has no record yet. Its members must also be safe to delegate.
        if (PlatformAction.VIEW.code().equals(policy.permissionActionCode())) {
            scope = manageableDefinitions(scope);
        }
        if (group.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION) {
            scope = includeShared(scope, roles.sharedRoleIds(Set.of(group.getOwnerScopeId())));
        }
        if (roles.count(Criteria.of().in("id", List.copyOf(ids)).eq("enabled", true)
                .and(scope.criteria())) != ids.size()) throw denied();
    }

    void requireCreation(Role role, OrganizationService organizations) {
        if (!delegated()) return;
        requireGroupMembers(lockGroupMembers(null, role), role);
        var scope = organizations.readScopeByPolicy(RoleService.MODULE_ALIAS, definitionPolicy(), Criteria.of());
        if (!scope.restricted()) return;
        if (role.getOwnerScopeType() != RoleOwnerScopeType.ORGANIZATION
                || organizations.count(Criteria.of().eq("id", role.getOwnerScopeId()).and(scope.criteria())) == 0) {
            throw denied();
        }
    }

    private ActionExecutionPolicy definitionPolicy() {
        return ActionExecutionContextHolder.current().filter(context -> RoleService.MODULE_ALIAS.equals(context.moduleAlias()))
                .map(ActionExecutionContext::actionPolicy).filter(ActionExecutionPolicy::requiresDataScope)
                .orElseGet(PlatformAction.VIEW::executionPolicy);
    }

    static PlatformAccessDeniedException denied() {
        return new PlatformAccessDeniedException("Role administration requires an administrator or an in-scope business role");
    }
}
