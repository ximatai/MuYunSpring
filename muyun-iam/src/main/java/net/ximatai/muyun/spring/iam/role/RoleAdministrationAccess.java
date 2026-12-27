package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.iam.user.UserAccountIdentity;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.iam.user.UserSessionCollaborators;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import org.springframework.stereotype.Service;

import java.util.Set;

/** Shared identity boundary for inspection and reverse assignments. Never swaps the operator for the target. */
@Service
public class RoleAdministrationAccess {
    private final RoleService roles;
    private final UserAccountService accounts;
    private final UserAccountIdentity identities;
    private final ActiveTenantVerifier tenants;
    private final PlatformModuleActionService actions;
    private final RoleActionExecutionPolicyService authorization;

    public RoleAdministrationAccess(RoleService roles, UserAccountService accounts, UserSessionCollaborators sessions,
                                    ActiveTenantVerifier tenants, PlatformModuleActionService actions,
                                    RoleActionExecutionPolicyService authorization) {
        this.roles = roles;
        this.accounts = accounts;
        this.identities = new UserAccountIdentity(sessions);
        this.tenants = tenants;
        this.actions = actions;
        this.authorization = authorization;
    }

    net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy authorizeRoleAction(String code, Set<String> ids) {
        var policy = actions.requireExecutionPolicy(RoleService.MODULE_ALIAS, code);
        authorization.requireAuthorized(ActionExecutionContext.ofPolicy(RoleService.MODULE_ALIAS, policy, ids,
                CurrentUserContext.currentUser()));
        return policy;
    }

    CurrentUser requireTarget(String tenant, String userId) {
        var account = accounts.selectActiveRaw(Preconditions.requireText(userId, "userId"));
        if (account == null || !Boolean.TRUE.equals(account.getEnabled()) || !tenant.equals(account.getTenantId())) {
            throw new PlatformAccessDeniedException("An active account in the selected tenant is required");
        }
        return identities.currentUserOf(account, false);
    }

    String requireAdministrator() {
        CurrentUser operator = CurrentUserContext.currentUser().orElseThrow(RoleAdministrationAccess::denied);
        String tenant = TenantContext.currentTenantId().orElseThrow(RoleAdministrationAccess::denied);
        if (operator.passwordChangeRequired() || TenantContext.tenantFilterBypassed()
                || ActingContextHolder.current().isPresent() || TenantContext.backgroundJobType().isPresent()
                || !operator.system() && (!tenant.equals(operator.tenantId())
                || !roles.hasTenantAdministratorAccess(operator.userId(), tenant))) {
            throw denied();
        }
        tenants.verifyActiveTenant(tenant);
        return tenant;
    }

    private static PlatformAccessDeniedException denied() {
        return new PlatformAccessDeniedException("Role administration requires an administrator in an active tenant");
    }
}
