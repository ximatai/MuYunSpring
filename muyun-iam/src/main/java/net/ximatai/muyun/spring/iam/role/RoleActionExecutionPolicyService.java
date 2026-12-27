package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.iam.organization.OrganizationModulePolicy;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.ActingContext;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.platform.ActionAccessMode;
import net.ximatai.muyun.spring.common.platform.ActionAuthorizationResult;
import net.ximatai.muyun.spring.common.platform.ActionDefaultGrantPolicy;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.JobSystemActionPolicy;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
public class RoleActionExecutionPolicyService implements ActionExecutionPolicyService {
    public static final String DECISION_ANONYMOUS_ALLOWED = "ANONYMOUS_ALLOWED";
    public static final String DECISION_SYSTEM_USER = "SYSTEM_USER";
    public static final String DECISION_LOGIN_REQUIRED = "LOGIN_REQUIRED";
    public static final String DECISION_ACTION_AUTH_DISABLED = "ACTION_AUTH_DISABLED";
    public static final String DECISION_ACTION_DEFAULT_GRANT = "ACTION_DEFAULT_GRANT";
    public static final String DECISION_TENANT_ADMIN_GRANTED = "TENANT_ADMIN_GRANTED";
    public static final String DECISION_ROLE_GRANTED = "ROLE_GRANTED";

    private final RoleService roleService;
    private final TenantApplicationService tenantApplicationService;
    private final TenantAdminImplicitGrantPolicy tenantAdminImplicitGrantPolicy;
    private final PlatformModuleActionService moduleActions;
    private ObjectProvider<JobSystemActionPolicy> jobSystemPolicies;

    public RoleActionExecutionPolicyService(RoleService roleService,
                                            TenantApplicationService tenantApplicationService,
                                            TenantAdminImplicitGrantPolicy tenantAdminImplicitGrantPolicy,
                                            PlatformModuleActionService moduleActions) {
        this.roleService = Objects.requireNonNull(roleService);
        this.tenantApplicationService = Objects.requireNonNull(tenantApplicationService);
        this.tenantAdminImplicitGrantPolicy = Objects.requireNonNull(tenantAdminImplicitGrantPolicy);
        this.moduleActions = Objects.requireNonNull(moduleActions);
    }

    @Autowired
    void jobSystemPolicies(ObjectProvider<JobSystemActionPolicy> policies) {
        this.jobSystemPolicies = policies;
    }

    @Override
    public void requireAuthorized(ActionExecutionContext context) {
        authorize(context);
    }

    @Override
    public ActionAuthorizationResult authorize(ActionExecutionContext context) {
        if (context == null) {
            throw new IllegalArgumentException("context must not be null");
        }
        ActionAuthorizationResult result = authorizeSingle(context);
        if (PlatformAction.EXPORT.code().equals(context.actionCode())) {
            requireExportView(context.moduleAlias(), context.currentUser());
        }
        return result;
    }

    Optional<ActionExecutionPolicy> declaredPolicy(String moduleAlias, PlatformAction action) {
        return moduleActions.findDeclaredExecutionPolicy(moduleAlias, action.code());
    }

    /** The export grant never substitutes for access to the underlying records. */
    ActionExecutionPolicy requireExportView(String moduleAlias, Optional<CurrentUser> currentUser) {
        ActingContext acting = ActingContextHolder.current().orElse(null);
        if (acting != null && acting.matches(moduleAlias, PlatformAction.EXPORT.code())
                != acting.matches(moduleAlias, PlatformAction.VIEW.code())) {
            throw new PlatformAccessDeniedException("Export and view must use the same business principal");
        }
        try {
            return requireView(moduleAlias, currentUser);
        } catch (PlatformAccessDeniedException denied) {
            throw new ExportViewDenied(denied);
        }
    }

    static final class ExportViewDenied extends PlatformAccessDeniedException {
        ExportViewDenied(PlatformAccessDeniedException cause) {
            super("Export requires view permission", cause);
        }
    }

    ActionExecutionPolicy requireView(String moduleAlias, Optional<CurrentUser> currentUser) {
        ActionExecutionPolicy view = moduleActions.requireExecutionPolicy(moduleAlias, PlatformAction.VIEW.code());
        authorizeSingle(ActionExecutionContext.ofPolicy(moduleAlias, view, Set.of(), currentUser));
        return view;
    }

    private ActionAuthorizationResult authorizeAdministrator(ActionExecutionContext context) {
        var user = context.currentUser().orElseThrow(() -> new AuthenticationRequiredException("action requires current user"));
        if (user.passwordChangeRequired() || ActingContextHolder.current().isPresent()
                || TenantContext.backgroundJobType().isPresent()) {
            throw new PlatformAccessDeniedException("Administrator identity required");
        }
        if (user.system()) return ActionAuthorizationResult.allowed(context, DECISION_SYSTEM_USER);
        requireOpenedApplication(user, context.moduleAlias());
        if (tenantAdminImplicitGrantPolicy.grants(user, context.moduleAlias(), context.actionPolicy())) {
            return ActionAuthorizationResult.allowed(context, DECISION_TENANT_ADMIN_GRANTED);
        }
        throw new PlatformAccessDeniedException("Administrator identity required");
    }

    private ActionAuthorizationResult authorizeSingle(ActionExecutionContext context) {
        if ("platform.system_action_whitelist".equals(context.moduleAlias())
                && context.currentUser().filter(user -> user.system() && !user.passwordChangeRequired()).isEmpty())
            throw new PlatformAccessDeniedException("System action whitelist requires platform administrator");
        if (TenantAdminImplicitGrantPolicy.administratorOnly(context.moduleAlias(), context.actionCode(),
                context.actionPolicy().permissionActionCode())) {
            return authorizeAdministrator(context);
        }
        if (TenantContext.backgroundJobType().isPresent()) {
            var policy = jobSystemPolicies == null ? null : jobSystemPolicies.getIfAvailable();
            if (policy == null || !policy.allows(context.moduleAlias(), context.actionCode()))
                throw new PlatformAccessDeniedException("System job action is not whitelisted");
            return new ActionAuthorizationResult(JobSystemActionPolicy.DECISION,
                    TenantContext.systemOperatorId().orElseThrow(),
                    ActionAuthorizationResult.OPERATOR_BACKGROUND_JOB, context.permissionCode(), context.actionPolicy().permissionActionCode());
        }
        if (context.actionPolicy().accessMode() == ActionAccessMode.ANONYMOUS_ALLOWED) {
            return ActionAuthorizationResult.allowed(context, DECISION_ANONYMOUS_ALLOWED);
        }
        CurrentUser currentUser = context.currentUser()
                .orElseThrow(() -> new AuthenticationRequiredException("action requires current user"));
        if (currentUser.system()) {
            return ActionAuthorizationResult.allowed(context, DECISION_SYSTEM_USER);
        }
        requireOpenedApplication(currentUser, context.moduleAlias());
        ActingContext actingContext = ActingContextHolder.current()
                .filter(acting -> acting.matches(context.moduleAlias(), context.actionCode()))
                .orElse(null);
        if (actingContext != null && !currentUser.userId().equals(actingContext.operator().userId())) {
            throw new PlatformAccessDeniedException("acting context operator does not match current user");
        }
        boolean defaultAccess = context.actionPolicy().accessMode() == ActionAccessMode.LOGIN_REQUIRED
                || !context.actionPolicy().actionAuth()
                || actingContext == null && grantsAuthenticatedUser(context.actionPolicy().defaultGrantPolicy());
        if (defaultAccess && OrganizationModulePolicy.business(context.moduleAlias())) {
            if (actingContext != null) {
                var blocked = roleService.blockedOrganizations(context.moduleAlias());
                String source = actingContext.principal().organizationId();
                if (!blocked.isEmpty() && (source == null || blocked.contains(source))) {
                    throw new PlatformAccessDeniedException("Module restricted by organization");
                }
            } else if (roleService.defaultModuleBlocked(context.moduleAlias(), currentUser.userId(), currentUser.organizationId())
                    && !tenantAdminImplicitGrantPolicy.grants(currentUser, context.moduleAlias(), context.actionPolicy())) {
                if (roleService.hasActionPermission(currentUser.userId(), context.moduleAlias(),
                        context.actionPolicy().permissionActionCode())) {
                    return ActionAuthorizationResult.allowed(context, DECISION_ROLE_GRANTED);
                }
                throw new PlatformAccessDeniedException("Module restricted by organization");
            }
        }
        if (context.actionPolicy().accessMode() == ActionAccessMode.LOGIN_REQUIRED) {
            return ActionAuthorizationResult.allowed(context, DECISION_LOGIN_REQUIRED);
        }
        if (!context.actionPolicy().actionAuth()) {
            return ActionAuthorizationResult.allowed(context, DECISION_ACTION_AUTH_DISABLED);
        }
        String permissionActionCode = context.actionPolicy().permissionActionCode();
        if (actingContext != null) {
            if (roleService.hasActionPermission(actingContext.principal(), context.moduleAlias(), permissionActionCode)) {
                return ActionAuthorizationResult.allowed(context, DECISION_ROLE_GRANTED);
            }
            throw new PlatformAccessDeniedException("action permission denied: " + context.permissionCode());
        }
        if (grantsAuthenticatedUser(context.actionPolicy().defaultGrantPolicy())) {
            return ActionAuthorizationResult.allowed(context, DECISION_ACTION_DEFAULT_GRANT);
        }
        if (tenantAdminImplicitGrantPolicy.grants(currentUser, context.moduleAlias(), context.actionPolicy())) {
            return ActionAuthorizationResult.allowed(context, DECISION_TENANT_ADMIN_GRANTED);
        }
        if (roleService.hasActionPermission(currentUser.userId(), context.moduleAlias(), permissionActionCode)) {
            return ActionAuthorizationResult.allowed(context, DECISION_ROLE_GRANTED);
        }
        throw new PlatformAccessDeniedException("action permission denied: " + context.permissionCode());
    }

    private boolean grantsAuthenticatedUser(ActionDefaultGrantPolicy policy) {
        return policy != null && policy.grantsAuthenticatedUser();
    }

    private void requireOpenedApplication(CurrentUser currentUser, String moduleAlias) {
        String tenantId = currentUser.tenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new PlatformAccessDeniedException("tenant user requires tenant context");
        }
        tenantApplicationService.requireModuleAvailable(tenantId, moduleAlias);
    }
}
