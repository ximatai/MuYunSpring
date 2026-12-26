package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.ability.GlobalScopedAbility;
import net.ximatai.muyun.spring.common.exception.ApplicationNotOpenedException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.DataScopeFieldMapping;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.PlatformActionGroup;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordRuntime;
import net.ximatai.muyun.spring.iam.role.RolePermissionExplanation.RecordResult;
import net.ximatai.muyun.spring.iam.user.UserAccountIdentity;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.iam.user.UserSessionCollaborators;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.platform.reference.StaticAbilityCatalog;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Evaluates a direct tenant account. The operator's login and audit identity stay intact. */
@Service
public class RolePermissionExplanationService {
    private final RoleService roles;
    private final UserAccountService accounts;
    private final UserAccountIdentity identities;
    private final ActiveTenantVerifier tenants;
    private final PlatformModuleActionService catalog;
    private final RoleActionExecutionPolicyService actions;
    private final RoleDataScopeCriteriaService scopes;
    private final StaticAbilityCatalog statics;
    private final DynamicRecordRuntime dynamic;

    public RolePermissionExplanationService(RoleService roles, UserAccountService accounts,
                                            UserSessionCollaborators sessions, ActiveTenantVerifier tenants,
                                            PlatformModuleActionService catalog, RoleActionExecutionPolicyService actions,
                                            RoleDataScopeCriteriaService scopes, StaticAbilityCatalog statics,
                                            DynamicRecordRuntime dynamic) {
        this.roles = Objects.requireNonNull(roles, "roles");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.identities = new UserAccountIdentity(sessions);
        this.tenants = Objects.requireNonNull(tenants, "tenants");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.actions = Objects.requireNonNull(actions, "actions");
        this.scopes = Objects.requireNonNull(scopes, "scopes");
        this.statics = Objects.requireNonNull(statics, "statics");
        this.dynamic = Objects.requireNonNull(dynamic, "dynamic");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RolePermissionExplanation explain(String userId, String moduleAlias, String actionCode, String recordId) {
        String tenant = requireAdministrator();
        var account = accounts.selectActiveRaw(Preconditions.requireText(userId, "userId"));
        if (account == null || !Boolean.TRUE.equals(account.getEnabled()) || !tenant.equals(account.getTenantId())) {
            throw new PlatformAccessDeniedException("An active account in the selected tenant is required");
        }
        CurrentUser user = identities.currentUserOf(account, false);
        String module = Preconditions.requireText(moduleAlias, "moduleAlias");
        String code = Preconditions.requireText(actionCode, "actionCode");
        String id = recordId == null ? null : Preconditions.requireText(recordId, "recordId");
        List<EffectiveRoleGrant> grants = roles.effectiveRoleGrants(user.userId());
        ActionExecutionPolicy policy = null;
        String decision;
        try {
            policy = catalog.requireExecutionPolicy(module, code);
            var context = ActionExecutionContext.ofPolicy(module, policy, id == null ? Set.of() : Set.of(id), Optional.of(user));
            decision = actions.authorize(context).decision();
        } catch (ApplicationNotOpenedException denied) {
            return denied(user, module, code, id, policy, grants, "APPLICATION_NOT_OPENED");
        } catch (RoleActionExecutionPolicyService.ExportViewDenied denied) {
            return denied(user, module, code, id, policy, grants, "VIEW_REQUIRED");
        } catch (PlatformAccessDeniedException denied) {
            return denied(user, module, code, id, policy, grants, policy == null ? "UNPUBLISHED" : "ACTION_DENIED");
        }

        List<String> actionRoles = actionRoles(grants, module, policy);
        CrudAbility<?> target = target(module, policy);
        DataScopeFieldMapping mapping = target instanceof DataScopeAbility<?> scoped
                ? scoped.dataScopeFieldMapping() : DataScopeFieldMapping.STANDARD;
        var evidence = new ArrayList<RolePermissionExplanation.Scope>();
        Criteria criteria = Criteria.of();
        if (policy.requiresDataScope() || PlatformAction.EXPORT.code().equals(code)) {
            var result = scopes.evaluate(module, policy, criteria, Optional.of(user), mapping,
                    term -> evidence.add(explainTerm(term, target, id)));
            criteria = result.criteria();
        }
        RecordResult status = id == null ? RecordResult.NOT_REQUESTED
                : target == null ? RecordResult.UNSUPPORTED
                : matches(target, id, criteria) ? RecordResult.MATCHED : RecordResult.OUTSIDE_SCOPE_OR_MISSING;
        return new RolePermissionExplanation(user.userId(), module, code, policy.permissionActionCode(),
                true, decision, grants, actionRoles, evidence, status);
    }

    private String requireAdministrator() {
        CurrentUser operator = CurrentUserContext.currentUser().orElseThrow(RolePermissionExplanationService::denied);
        String tenant = TenantContext.currentTenantId().orElseThrow(RolePermissionExplanationService::denied);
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
        return new PlatformAccessDeniedException("Permission explanations require an administrator in an active tenant");
    }

    private RolePermissionExplanation denied(CurrentUser user, String module, String action, String id,
                                              ActionExecutionPolicy policy, List<EffectiveRoleGrant> grants, String decision) {
        return new RolePermissionExplanation(user.userId(), module, action,
                policy == null ? null : policy.permissionActionCode(), false, decision, grants,
                policy == null ? List.of() : actionRoles(grants, module, policy), List.of(),
                id == null ? RecordResult.NOT_REQUESTED : RecordResult.ACTION_DENIED);
    }

    private List<String> actionRoles(List<EffectiveRoleGrant> grants, String module, ActionExecutionPolicy policy) {
        return roles.effectiveActionGrantsWithContext(grants, module, policy.permissionActionCode()).stream()
                .map(grant -> grant.roleGrant().roleId()).distinct().toList();
    }

    private CrudAbility<?> target(String module, ActionExecutionPolicy policy) {
        // Only active tenant records can be probed. Some actions use a separate store or have no record at all.
        String code = policy.actionCode();
        if (PlatformAction.fromCode(code).filter(action -> action.group() == PlatformActionGroup.RECYCLE_BIN
                || action == PlatformAction.MENU || action == PlatformAction.CREATE || action == PlatformAction.IMPORT)
                .isPresent()) {
            return null;
        }
        var definition = dynamic.registry().findModule(module);
        if (definition.isPresent()) {
            var declaration = catalog.findByModuleAliasAndActionCode(module, code);
            String declared = declaration == null ? null : declaration.getEntityAlias();
            String entity = declared == null || declared.isBlank() ? definition.get().mainEntityAlias() : declared;
            return definition.get().entities().stream()
                    .filter(model -> entity.equals(model.alias()))
                    .filter(model -> !policy.requiresDataScope() || model.supports(EntityCapability.DATA_SCOPE))
                    .findFirst().map(model -> dynamic.entityService(module, model.alias())).orElse(null);
        }
        var services = statics.abilities().stream()
                .filter(service -> module.equals(service.getModuleAlias()))
                .filter(service -> !(service instanceof GlobalScopedAbility<?>))
                .filter(service -> !policy.requiresDataScope() || service instanceof DataScopeAbility<?>)
                .toList();
        return services.size() == 1 ? services.getFirst() : null;
    }

    private RolePermissionExplanation.Scope explainTerm(RoleDataScopeCriteriaService.ScopeTerm term,
                                                        CrudAbility<?> target, String id) {
        var grant = term.grant();
        var role = grant == null ? null : grant.roleGrant();
        boolean contributes = term.scope().contributes();
        Boolean matched = id == null || target == null ? null : contributes && matches(target, id, term.scope().criteria());
        return new RolePermissionExplanation.Scope(term.policy().actionCode(),
                role == null ? null : role.roleId(), role == null ? null : role.groupRoleId(),
                role == null ? null : role.sourceId(), grant == null ? term.policy().defaultGrantPolicy() : null,
                grant == null ? null : grant.actionGrant().getDataScopePolicy(),
                grant == null ? null : grant.effectiveScope(term.policy().permissionActionCode()),
                contributes, term.scope().issue(), matched);
    }

    private boolean matches(CrudAbility<?> service, String id, Criteria criteria) {
        Criteria selection = Criteria.of().eq(StandardEntitySchema.ID_FIELD, id);
        if (!criteria.isEmpty()) {
            selection.andGroup(criteria.getRoot());
        }
        return service.count(selection) == 1;
    }
}
