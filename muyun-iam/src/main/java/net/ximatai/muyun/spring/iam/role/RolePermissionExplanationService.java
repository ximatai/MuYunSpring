package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.ability.GlobalScopedAbility;
import net.ximatai.muyun.spring.common.exception.ApplicationNotOpenedException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.DataScopeFieldMapping;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.PlatformActionGroup;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordRuntime;
import net.ximatai.muyun.spring.iam.role.RolePermissionExplanation.RecordResult;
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
    public static final String MODULE_ALIAS = "iam.permission_query";
    private final RoleService roles;
    private final RoleAdministrationAccess access;
    private final PlatformModuleActionService catalog;
    private final RoleActionExecutionPolicyService actions;
    private final RoleDataScopeCriteriaService scopes;
    private final StaticAbilityCatalog statics;
    private final DynamicRecordRuntime dynamic;

    public RolePermissionExplanationService(RoleService roles, RoleAdministrationAccess access,
                                            PlatformModuleActionService catalog, RoleActionExecutionPolicyService actions,
                                            RoleDataScopeCriteriaService scopes, StaticAbilityCatalog statics,
                                            DynamicRecordRuntime dynamic) {
        this.roles = Objects.requireNonNull(roles, "roles");
        this.access = Objects.requireNonNull(access, "access");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.actions = Objects.requireNonNull(actions, "actions");
        this.scopes = Objects.requireNonNull(scopes, "scopes");
        this.statics = Objects.requireNonNull(statics, "statics");
        this.dynamic = Objects.requireNonNull(dynamic, "dynamic");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RolePermissionExplanation explain(String userId, String moduleAlias, String actionCode, String recordId) {
        return RoleGrantTime.explain(() -> explainAtCurrentTime(userId, moduleAlias, actionCode, recordId));
    }

    private RolePermissionExplanation explainAtCurrentTime(String userId, String moduleAlias,
                                                            String actionCode, String recordId) {
        String tenant = access.requireAdministrator();
        CurrentUser user = access.requireTarget(tenant, userId);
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
        var terms = new ArrayList<RoleDataScopeCriteriaService.ScopeTerm>();
        Criteria criteria = Criteria.of();
        if (policy.requiresDataScope() || scopes.organizationBound(module) || PlatformAction.EXPORT.code().equals(code)) {
            var result = scopes.evaluate(module, policy, criteria, Optional.of(user), mapping, terms::add);
            criteria = result.criteria();
        }
        RecordResult status = id == null ? RecordResult.NOT_REQUESTED
                : target == null ? RecordResult.UNSUPPORTED
                : matches(target, id, criteria) ? RecordResult.MATCHED : RecordResult.OUTSIDE_SCOPE_OR_MISSING;
        // A union of grants cannot claim a hit after the final record boundary excluded it.
        // Export intersects two independent actions and must explain a partial match on either side.
        boolean checkTerms = status == RecordResult.MATCHED || PlatformAction.EXPORT.code().equals(code);
        var evidence = terms.stream().map(term -> explainTerm(term, target, id, checkTerms)).toList();
        return new RolePermissionExplanation(user.userId(), module, code, policy.permissionActionCode(),
                true, decision, grants, actionRoles, evidence, status, blockedSources(grants, module, policy));
    }

    private RolePermissionExplanation denied(CurrentUser user, String module, String action, String id,
                                              ActionExecutionPolicy policy, List<EffectiveRoleGrant> grants, String decision) {
        return new RolePermissionExplanation(user.userId(), module, action,
                policy == null ? null : policy.permissionActionCode(), false, decision, grants,
                policy == null ? List.of() : actionRoles(grants, module, policy), List.of(),
                id == null ? RecordResult.NOT_REQUESTED : RecordResult.ACTION_DENIED, blockedSources(grants, module, policy));
    }

    private List<RolePermissionExplanation.BlockedSource> blockedSources(List<EffectiveRoleGrant> grants, String module,
                                                                          ActionExecutionPolicy policy) {
        if (policy == null) return List.of();
        var restrictions = roles.restrictionsBySource(module);
        if (restrictions.isEmpty()) return List.of();
        var result = new ArrayList<RolePermissionExplanation.BlockedSource>();
        for (var action : roles.configuredActionSources(grants, module, policy.permissionActionCode())) {
            var grant = action.roleGrant();
            String org = RoleService.sourceOrganization(grant);
            var restriction = org == null ? null : restrictions.get(org);
            if (restriction != null) result.add(new RolePermissionExplanation.BlockedSource(grant.grantId(),
                    grant.roleId(), restriction.source(), restriction.restrictedAt(), restriction.issuer()));
        }
        return List.copyOf(result);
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
                                                        CrudAbility<?> target, String id, boolean checkTerms) {
        var grant = term.grant();
        var role = grant == null ? null : grant.roleGrant();
        boolean contributes = term.scope().contributes();
        Boolean matched = id == null || target == null ? null
                : checkTerms && contributes && matches(target, id, term.scope().criteria());
        return new RolePermissionExplanation.Scope(term.policy().actionCode(),
                role == null ? null : role.roleId(), role == null ? null : role.groupRoleId(),
                role == null ? null : role.sourceId(), role == null ? null : role.grantId(),
                grant == null ? term.policy().defaultGrantPolicy() : null,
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
