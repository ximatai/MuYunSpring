package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.database.core.builder.sql.SchemaBuildRules;
import net.ximatai.muyun.database.core.metadata.DBInfo;
import net.ximatai.muyun.database.core.orm.CompiledCriteria;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.CriteriaSqlCompiler;
import net.ximatai.muyun.database.core.orm.SqlRawCondition;
import net.ximatai.muyun.database.core.orm.SqlSubQuery;
import net.ximatai.muyun.spring.common.exception.ApplicationNotOpenedException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.identity.ActingContext;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.BusinessPrincipal;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.platform.ActionDefaultGrantPolicy;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaResult;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaService;
import net.ximatai.muyun.spring.common.platform.DataScopeFieldMapping;
import net.ximatai.muyun.spring.common.platform.JobSystemActionPolicy;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.ReferenceDependencyScopePlan;
import net.ximatai.muyun.spring.common.platform.ReferenceDependencyScopeRequest;
import net.ximatai.muyun.spring.common.platform.ReferenceDependencyScopeResolver;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.department.DepartmentService;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

@Service
public class RoleDataScopeCriteriaService implements DataScopeCriteriaService {
    private final CriteriaSqlCompiler criteriaSqlCompiler = new CriteriaSqlCompiler();
    private final RoleService roleService;
    private final RoleActionExecutionPolicyService actionPolicies;
    private final TenantAdminImplicitGrantPolicy tenantAdminImplicitGrantPolicy;
    private final Optional<OrganizationService> organizationService;
    private final Optional<DepartmentService> departmentService;
    private final Optional<ReferenceDependencyScopeResolver> referenceDependencyScopeResolver;
    private ObjectProvider<JobSystemActionPolicy> jobSystemPolicies;

    public RoleDataScopeCriteriaService(RoleService roleService,
                                        RoleActionExecutionPolicyService actionPolicies,
                                        TenantAdminImplicitGrantPolicy tenantAdminImplicitGrantPolicy,
                                        Optional<OrganizationService> organizationService,
                                        Optional<DepartmentService> departmentService,
                                        Optional<ReferenceDependencyScopeResolver> referenceDependencyScopeResolver) {
        this.actionPolicies = Objects.requireNonNull(actionPolicies, "actionPolicies");
        this.roleService = Objects.requireNonNull(roleService, "roleService must not be null");
        this.tenantAdminImplicitGrantPolicy = Objects.requireNonNull(tenantAdminImplicitGrantPolicy, "tenantAdminImplicitGrantPolicy");
        this.organizationService = organizationService == null ? Optional.empty() : organizationService;
        this.departmentService = departmentService == null ? Optional.empty() : departmentService;
        this.referenceDependencyScopeResolver = referenceDependencyScopeResolver == null
                ? Optional.empty()
                : referenceDependencyScopeResolver;
    }

    @Autowired
    void jobSystemPolicies(ObjectProvider<JobSystemActionPolicy> policies) {
        this.jobSystemPolicies = policies;
    }

    @Override
    public DataScopeCriteriaResult resolveReadScope(String moduleAlias,
                                                    String actionCode,
                                                    Criteria criteria,
                                                    Optional<CurrentUser> currentUser) {
        return resolveReadScope(moduleAlias, policyOf(actionCode), criteria, currentUser);
    }

    @Override
    public DataScopeCriteriaResult resolveReadScope(String moduleAlias,
                                                    ActionExecutionPolicy policy,
                                                    Criteria criteria,
                                                    Optional<CurrentUser> currentUser) {
        return resolveReadScope(moduleAlias, policy, criteria, currentUser, DataScopeFieldMapping.STANDARD);
    }

    @Override
    public DataScopeCriteriaResult resolveReadScope(String moduleAlias,
                                                    ActionExecutionPolicy policy,
                                                    Criteria criteria,
                                                    Optional<CurrentUser> currentUser,
                                                    DataScopeFieldMapping fieldMapping) {
        return evaluate(moduleAlias, policy, criteria, currentUser, fieldMapping, null);
    }

    /** Keep criteria internal. The optional observer sees the exact terms used by the live resolver. */
    DataScopeCriteriaResult evaluate(String moduleAlias, ActionExecutionPolicy policy, Criteria criteria,
                                     Optional<CurrentUser> currentUser, DataScopeFieldMapping fieldMapping,
                                     Consumer<ScopeTerm> observer) {
        DataScopeFieldMapping mapping = fieldMapping == null ? DataScopeFieldMapping.STANDARD : fieldMapping;
        if (!PlatformAction.EXPORT.code().equals(policy.actionCode())) {
            return resolveReadScope(moduleAlias, policy, criteria, currentUser, mapping, new HashSet<>(), observer);
        }
        ActionExecutionPolicy view = actionPolicies.requireExportView(moduleAlias, currentUser);
        DataScopeCriteriaResult visible = view.requiresDataScope()
                ? resolveReadScope(moduleAlias, view, criteria, currentUser, mapping, new HashSet<>(), observer)
                : DataScopeCriteriaResult.unrestricted(criteria);
        DataScopeCriteriaResult exportable = resolveReadScope(moduleAlias, policy, visible.criteria(), currentUser,
                mapping, new HashSet<>(), observer);
        return new DataScopeCriteriaResult(exportable.criteria(), visible.restricted() || exportable.restricted(),
                visible.crossTenant() && exportable.crossTenant());
    }

    private DataScopeCriteriaResult resolveReadScope(String moduleAlias,
                                                     ActionExecutionPolicy policy,
                                                     Criteria criteria,
                                                     Optional<CurrentUser> currentUser,
                                                     DataScopeFieldMapping fieldMapping,
                                                     Set<String> visiting,
                                                     Consumer<ScopeTerm> observer) {
        Objects.requireNonNull(policy, "policy must not be null");
        Criteria base = criteria == null ? Criteria.of() : criteria;
        if (TenantContext.backgroundJobType().isPresent()) {
            var gate = jobSystemPolicies == null ? null : jobSystemPolicies.getIfAvailable();
            if (gate != null && gate.allows(moduleAlias, policy.actionCode())) return DataScopeCriteriaResult.unrestricted(base);
            return DataScopeCriteriaResult.restricted(combine(base, denied()));
        }
        CurrentUser user = currentUser.orElse(null);
        if (user == null) {
            return DataScopeCriteriaResult.restricted(combine(base, denied()));
        }
        if (user.system()) {
            return DataScopeCriteriaResult.unrestricted(base);
        }
        if (!policy.requiresDataScope()) {
            // A scope-free dynamic read still needs its action grant. Keep the normal tenant filter.
            actionPolicies.requireAuthorized(ActionExecutionContext.ofPolicy(moduleAlias, policy, Set.of(), currentUser));
            return DataScopeCriteriaResult.unrestricted(base);
        }
        if (hasDirectTenantAdministratorAccess(user, moduleAlias, policy)) {
            // TenantContext remains bound to the current tenant; this deliberately does not
            // produce a cross-tenant scope or bypass the base tenant filter.
            return DataScopeCriteriaResult.unrestricted(base);
        }
        String visitKey = moduleAlias + ":" + policy.permissionActionCode();
        if (!visiting.add(visitKey)) {
            return DataScopeCriteriaResult.restricted(combine(base, denied()));
        }
        ActingContext actingContext = actingContext(moduleAlias, policy, user);
        BusinessPrincipal principal = actingContext == null ? null : actingContext.principal();
        List<EffectiveRoleActionGrant> grants = principal == null
                ? roleService.effectiveActionGrantsWithContext(user.userId(), moduleAlias, policy.permissionActionCode())
                : roleService.effectiveActionGrantsWithContext(principal, moduleAlias, policy.permissionActionCode());
        try {
            List<GrantScope> scopes = grantScopes(moduleAlias, policy, user, principal, grants, fieldMapping, visiting, observer);
            if (scopes.isEmpty()) {
                return DataScopeCriteriaResult.restricted(combine(base, denied()));
            }
            boolean managesRoles = RoleService.ROLE_SCOPE.equals(fieldMapping)
                    && RoleAdministrationPolicy.managesRoles(moduleAlias, policy.permissionActionCode());
            var granted = combineGrantedScopes(managesRoles ? Criteria.of() : base, user, scopes, grants.stream()
                    .map(EffectiveRoleActionGrant::actionGrant)
                    .anyMatch(this::allowsCrossTenant));
            if (!managesRoles) return granted;
            var manageable = roleService.administration().manageableDefinitions(granted);
            return new DataScopeCriteriaResult(combine(base, manageable.criteria()), manageable.restricted());
        } finally {
            visiting.remove(visitKey);
        }
    }

    private ActingContext actingContext(String moduleAlias, ActionExecutionPolicy policy, CurrentUser user) {
        ActingContext actingContext = ActingContextHolder.current()
                .filter(acting -> acting.matches(moduleAlias, policy.actionCode()))
                .orElse(null);
        if (actingContext == null) {
            return null;
        }
        if (!user.userId().equals(actingContext.operator().userId())) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.role-data-scope-criteria.acting-context-operator-does-not-match-current-user",
                    "acting context operator does not match current user"));
        }
        return actingContext;
    }

    private boolean hasDirectTenantAdministratorAccess(CurrentUser user,
                                                        String moduleAlias,
                                                        ActionExecutionPolicy policy) {
        if (user.tenantId() == null || user.tenantId().isBlank()) {
            return false;
        }
        if (ActingContextHolder.current().filter(acting -> acting.matches(moduleAlias, policy.actionCode())).isPresent()) {
            return false;
        }
        return tenantAdminImplicitGrantPolicy.grants(user, moduleAlias, policy);
    }

    private ActionExecutionPolicy policyOf(String actionCode) {
        Optional<PlatformAction> platformAction = PlatformAction.fromCode(actionCode);
        if (platformAction.isPresent()) {
            return platformAction.get().executionPolicy();
        }
        return new ActionExecutionPolicy(
                actionCode,
                null,
                null,
                true,
                true,
                ActionDefaultGrantPolicy.NONE,
                null
        );
    }

    private List<GrantScope> grantScopes(String moduleAlias,
                                         ActionExecutionPolicy policy,
                                         CurrentUser user,
                                         BusinessPrincipal principal,
                                         List<EffectiveRoleActionGrant> grants,
                                         DataScopeFieldMapping fieldMapping,
                                         Set<String> visiting,
                                         Consumer<ScopeTerm> observer) {
        java.util.ArrayList<GrantScope> scopes = new java.util.ArrayList<>();
        GrantScope defaultScope = principal == null
                ? resolveDefaultScope(policy.defaultGrantPolicy(), user, fieldMapping)
                : GrantScope.none();
        if (defaultScope.contributes()) scopes.add(defaultScope);
        if (observer != null && principal == null && policy.defaultGrantPolicy().requiresDataScope()) {
            observer.accept(new ScopeTerm(policy, null, defaultScope));
        }
        for (EffectiveRoleActionGrant grant : grants) {
            GrantScope scope = resolveGrantScope(moduleAlias, policy.permissionActionCode(), grant, user,
                    principal, fieldMapping, visiting);
            if (scope.contributes()) scopes.add(scope);
            if (observer != null) observer.accept(new ScopeTerm(policy, grant, scope));
        }
        return List.copyOf(scopes);
    }

    private DataScopeCriteriaResult combineGrantedScopes(Criteria base,
                                                         CurrentUser user,
                                                         List<GrantScope> scopes,
                                                         boolean hasCrossTenantGrant) {
        Criteria combinedScope = Criteria.of();
        boolean contributedCrossTenantScope = false;

        for (GrantScope grantScope : scopes) {
            if (grantScope.allData()) {
                DataScopeCriteriaResult result = resolveAllScope(base, grantScope.crossTenant(), hasCrossTenantGrant);
                if (result != null) {
                    return result;
                }
                appendCurrentTenantScope(combinedScope, user);
                continue;
            }
            appendGrantScope(combinedScope, grantScope, user, hasCrossTenantGrant);
            contributedCrossTenantScope = contributedCrossTenantScope || grantScope.crossTenant();
        }

        if (combinedScope.isEmpty()) {
            return DataScopeCriteriaResult.restricted(combine(base, denied()));
        }

        Criteria scoped = combine(base, combinedScope);
        return contributedCrossTenantScope
                ? DataScopeCriteriaResult.crossTenantRestricted(scoped)
                : DataScopeCriteriaResult.restricted(scoped);
    }

    @Override
    public Criteria applyReadScope(String moduleAlias,
                                   String actionCode,
                                   Criteria criteria,
                                   Optional<CurrentUser> currentUser) {
        return resolveReadScope(moduleAlias, actionCode, criteria, currentUser).criteria();
    }

    private DataScopeCriteriaResult resolveAllScope(Criteria base,
                                                    boolean grantCrossTenant,
                                                    boolean hasCrossTenantGrant) {
        if (grantCrossTenant) {
            return DataScopeCriteriaResult.crossTenantUnrestricted(base);
        }
        if (!hasCrossTenantGrant) {
            return DataScopeCriteriaResult.unrestricted(base);
        }
        return null;
    }

    private void appendGrantScope(Criteria combinedScope,
                                  GrantScope grantScope,
                                  CurrentUser user,
                                  boolean hasCrossTenantGrant) {
        if (hasCrossTenantGrant && !grantScope.crossTenant()) {
            combinedScope.orGroup(currentTenantScoped(grantScope.criteria(), user).getRoot());
            return;
        }
        combinedScope.orGroup(grantScope.criteria().getRoot());
    }

    private GrantScope resolveGrantScope(String moduleAlias,
                                         String permissionActionCode,
                                         EffectiveRoleActionGrant effectiveGrant,
                                         CurrentUser user,
                                         BusinessPrincipal principal,
                                         DataScopeFieldMapping fieldMapping,
                                         Set<String> visiting) {
        RoleAction grant = effectiveGrant.actionGrant();
        EffectiveRoleGrant role = effectiveGrant.roleGrant();
        DataScopePolicy policy = effectiveGrant.effectiveScope(permissionActionCode);
        if (policy == DataScopePolicy.NONE) {
            return GrantScope.unavailable(grant.getDataScopePolicy() == DataScopePolicy.ROLE_DEFAULT
                    ? ScopeIssue.ROLE_DEFAULT_UNAVAILABLE : ScopeIssue.NO_SCOPE);
        }
        if (role != null && role.sourceType() == RoleAssignmentType.ACCOUNT) {
            GrantScope limit = resolveAccountManagementScope(role, user, fieldMapping, grant);
            if (!limit.contributes()) {
                return GrantScope.unavailable(ScopeIssue.MANAGEMENT_SCOPE_UNAVAILABLE);
            }
            if (!policy.supportedBy(RoleAssignmentType.ACCOUNT)) {
                return GrantScope.unavailable(ScopeIssue.INVALID_ACCOUNT_SCOPE);
            }
            if (policy == DataScopePolicy.ALL) return limit;
            Criteria personal = criteriaForPolicy(policy, user, principal, role, fieldMapping);
            if (personal.isEmpty()) return GrantScope.unavailable(ScopeIssue.FIELD_OR_IDENTITY_UNAVAILABLE);
            return GrantScope.restricted(combine(limit.criteria(), personal), limit.crossTenant());
        }
        if (policy == DataScopePolicy.ALL) {
            return GrantScope.all(allowsCrossTenant(grant));
        }
        if (policy == DataScopePolicy.REFERENCE_DEPENDENCY) {
            if (principal != null) {
                return GrantScope.unavailable(ScopeIssue.REFERENCE_UNAVAILABLE);
            }
            return resolveReferenceDependencyScope(moduleAlias, grant, user, visiting);
        }
        Criteria criteria = criteriaForPolicy(policy, user, principal, effectiveGrant.roleGrant(), fieldMapping);
        return GrantScope.restricted(criteria, allowsCrossTenant(grant));
    }

    private GrantScope resolveAccountManagementScope(EffectiveRoleGrant roleGrant,
                                                     CurrentUser user,
                                                     DataScopeFieldMapping fieldMapping,
                                                     RoleAction actionGrant) {
        ManagementScopeType scopeType = roleGrant.managementScopeType();
        if (scopeType == ManagementScopeType.PLATFORM) {
            return GrantScope.all(allowsCrossTenant(actionGrant));
        }
        if (scopeType == ManagementScopeType.TENANT) {
            return user.tenantId() != null && user.tenantId().equals(roleGrant.managementScopeId())
                    ? GrantScope.all(false) : GrantScope.none();
        }
        if (scopeType == ManagementScopeType.ORGANIZATION) {
            String organizationId = roleGrant.managementScopeId();
            String field = fieldMapping.organizationField();
            if (organizationId == null || field == null) {
                return GrantScope.unavailable(ScopeIssue.MANAGEMENT_SCOPE_UNAVAILABLE);
            }
            OrganizationService service = organizationService.orElseThrow(() ->
                    new PlatformException("organization management scope requires organization hierarchy support"));
            Criteria scope = Criteria.of();
            appendOrganizations(scope, fieldMapping, service.selfAndDescendantIds(organizationId));
            return GrantScope.restricted(scope, false);
        }
        return GrantScope.unavailable(ScopeIssue.MANAGEMENT_SCOPE_UNAVAILABLE);
    }

    private GrantScope resolveReferenceDependencyScope(String moduleAlias,
                                                       RoleAction grant,
                                                       CurrentUser user,
                                                       Set<String> visiting) {
        String referenceActionCode = normalizeReferenceActionCode(grant);
        if (!PlatformAction.VIEW.code().equals(referenceActionCode)) return GrantScope.unavailable(ScopeIssue.REFERENCE_UNAVAILABLE);
        ReferenceDependencyScopePlan plan = referenceDependencyScopeResolver
                .flatMap(resolver -> resolver.resolve(new ReferenceDependencyScopeRequest(
                        moduleAlias, grant.getReferenceFieldId(), referenceActionCode)))
                .orElse(null);
        if (plan == null) {
            return GrantScope.unavailable(ScopeIssue.REFERENCE_UNAVAILABLE);
        }
        if (ActingContextHolder.current()
                .filter(acting -> acting.matches(plan.targetModuleAlias(), referenceActionCode)).isPresent()) {
            return GrantScope.unavailable(ScopeIssue.REFERENCE_UNAVAILABLE);
        }
        ActionExecutionPolicy target;
        try {
            target = actionPolicies.requireView(plan.targetModuleAlias(), Optional.of(user));
        } catch (PlatformAccessDeniedException | ApplicationNotOpenedException denied) {
            // Other independent grants can still contribute when the dependency is unavailable.
            return GrantScope.unavailable(ScopeIssue.REFERENCE_UNAVAILABLE);
        }
        DataScopeCriteriaResult targetScope = target.requiresDataScope()
                ? resolveReadScope(plan.targetModuleAlias(), target, Criteria.of(), Optional.of(user),
                        DataScopeFieldMapping.STANDARD, visiting, null)
                : DataScopeCriteriaResult.unrestricted(Criteria.of());
        Criteria targetCriteria = targetScope.criteria();
        if (!targetScope.crossTenant()) {
            if (user.tenantId() == null) {
                return GrantScope.unavailable(ScopeIssue.REFERENCE_UNAVAILABLE);
            }
            targetCriteria = combine(targetCriteria, Criteria.of().eq(StandardEntitySchema.TENANT_ID_FIELD, user.tenantId()));
        }
        targetCriteria = combine(targetCriteria, Criteria.of().eq(StandardEntitySchema.DELETED_FIELD, Boolean.FALSE));
        CompiledCriteria compiled = criteriaSqlCompiler.compile(targetCriteria,
                plan::resolveTargetColumn, plan.databaseType());
        String subQuery = "SELECT " + quote(plan.resolveTargetColumn(StandardEntitySchema.ID_FIELD), plan.databaseType())
                + " FROM " + SchemaBuildRules.qualifiedName(plan.targetSchemaName(), plan.targetTableName(), plan.databaseType())
                + where(compiled);
        boolean crossTenant = allowsCrossTenant(grant) && targetScope.crossTenant();
        return GrantScope.restricted(Criteria.of().inSubQuery(
                plan.sourceField(), SqlSubQuery.of(subQuery, compiled.getParams())), crossTenant);
    }

    private GrantScope resolveDefaultScope(ActionDefaultGrantPolicy policy,
                                           CurrentUser user,
                                           DataScopeFieldMapping fieldMapping) {
        return switch (normalizeDefaultPolicy(policy)) {
            case NONE, ANY_LOGIN_USER -> GrantScope.none();
            case OWNER -> GrantScope.restricted(criteriaForPolicies(user, fieldMapping, DataScopePolicy.OWNER), false);
            case ASSIGNEE -> GrantScope.restricted(criteriaForPolicies(
                    user, fieldMapping, DataScopePolicy.OWNER, DataScopePolicy.ASSIGNEE), false);
            case MEMBER -> GrantScope.restricted(criteriaForPolicies(
                    user, fieldMapping, DataScopePolicy.OWNER, DataScopePolicy.ASSIGNEE, DataScopePolicy.MEMBER), false);
        };
    }

    private Criteria criteriaForPolicy(DataScopePolicy policy,
                                       CurrentUser user,
                                       BusinessPrincipal principal,
                                       EffectiveRoleGrant roleGrant,
                                       DataScopeFieldMapping fieldMapping) {
        return criteriaForPolicies(user, principal, roleGrant, fieldMapping, policy);
    }

    private Criteria criteriaForPolicies(CurrentUser user,
                                         DataScopeFieldMapping fieldMapping,
                                         DataScopePolicy... policies) {
        return criteriaForPolicies(user, null, null, fieldMapping, policies);
    }

    private Criteria criteriaForPolicies(CurrentUser user,
                                         BusinessPrincipal principal,
                                         EffectiveRoleGrant roleGrant,
                                         DataScopeFieldMapping fieldMapping,
                                         DataScopePolicy... policies) {
        Criteria scope = Criteria.of();
        if (policies != null) {
            for (DataScopePolicy policy : policies) {
                appendScope(scope, policy, user, principal, roleGrant,
                        fieldMapping == null ? DataScopeFieldMapping.STANDARD : fieldMapping);
            }
        }
        return scope;
    }

    private void appendScope(Criteria scope,
                             DataScopePolicy policy,
                             CurrentUser user,
                             BusinessPrincipal principal,
                             EffectiveRoleGrant roleGrant,
                             DataScopeFieldMapping fieldMapping) {
        switch (normalizePolicy(policy)) {
            case OWNER -> {
                String userId = scopeUserId(user, principal);
                String field = fieldMapping.ownerUserField();
                if (userId != null && field != null) {
                    scope.orEq(field, userId);
                }
            }
            case ASSIGNEE -> {
                String userId = scopeUserId(user, principal);
                String column = fieldMapping.assigneeColumn();
                if (userId != null && !userId.isBlank() && userId.indexOf(',') < 0 && column != null) {
                    scope.orRaw(csvContains(column, "userId", userId));
                }
            }
            case MEMBER -> {
                String userId = scopeUserId(user, principal);
                String column = fieldMapping.memberColumn();
                if (userId != null && !userId.isBlank() && userId.indexOf(',') < 0 && column != null) {
                    scope.orRaw(csvContains(column, "userId", userId));
                }
            }
            case ORGANIZATION -> {
                String organizationId = scopeOrganizationId(user, principal, roleGrant);
                if (organizationId != null) appendOrganizations(scope, fieldMapping, List.of(organizationId));
            }
            case ORGANIZATION_AND_CHILDREN -> appendOrganizationAndChildrenScope(scope, user, principal, roleGrant,
                    fieldMapping);
            case DEPARTMENT -> {
                String departmentId = scopeDepartmentId(principal, roleGrant);
                String field = fieldMapping.departmentField();
                if (departmentId != null && field != null) {
                    scope.orEq(field, departmentId);
                }
            }
            case DEPARTMENT_AND_CHILDREN -> appendDepartmentAndChildrenScope(scope, principal, roleGrant, fieldMapping);
            case CUSTOM ->
                    throw PlatformErrors.badRequestText(TextReference.code(
                            "iam.rejection.role-data-scope-criteria.custom-data-scope-condition-is-not-supported-yet",
                            "custom data scope condition is not supported yet"));
            case ROLE_DEFAULT -> throw new IllegalStateException("Unresolved role default");
            case REFERENCE_DEPENDENCY -> {
            }
            case NONE, ALL -> {
            }
        }
    }

    private void appendCurrentTenantScope(Criteria scope, CurrentUser user) {
        if (user.tenantId() == null) {
            scope.orGroup(denied().getRoot());
            return;
        }
        scope.orEq(StandardEntitySchema.TENANT_ID_FIELD, user.tenantId());
    }

    private Criteria currentTenantScoped(Criteria grantScope, CurrentUser user) {
        if (user.tenantId() == null) {
            return denied();
        }
        return Criteria.of()
                .eq(StandardEntitySchema.TENANT_ID_FIELD, user.tenantId())
                .andGroup(grantScope.getRoot());
    }

    private void appendOrganizationAndChildrenScope(Criteria scope,
                                                    CurrentUser user,
                                                    BusinessPrincipal principal,
                                                    EffectiveRoleGrant roleGrant,
                                                    DataScopeFieldMapping fieldMapping) {
        String organizationId = scopeOrganizationId(user, principal, roleGrant);
        String field = fieldMapping.organizationField();
        if (organizationId == null || field == null) {
            return;
        }
        OrganizationService service = organizationService.orElseThrow(() ->
                new PlatformException("organization children data scope requires organization hierarchy support"));
        appendOrganizations(scope, fieldMapping, service.selfAndDescendantIds(organizationId));
    }

    private void appendOrganizations(Criteria scope, DataScopeFieldMapping mapping, List<String> ids) {
        String field = mapping.organizationField();
        if (field == null || ids.isEmpty()) return;
        var qualifier = mapping.organizationQualifier();
        if (qualifier != null) {
            scope.orGroup(Criteria.of().eq(qualifier.field(), qualifier.value()).in(field, ids).getRoot());
        } else if (ids.size() == 1) {
            scope.orEq(field, ids.getFirst());
        } else {
            scope.orIn(field, ids);
        }
    }

    private void appendDepartmentAndChildrenScope(Criteria scope,
                                                  BusinessPrincipal principal,
                                                  EffectiveRoleGrant roleGrant,
                                                  DataScopeFieldMapping fieldMapping) {
        String organizationId = scopeOrganizationId(null, principal, roleGrant);
        String departmentId = scopeDepartmentId(principal, roleGrant);
        String field = fieldMapping.departmentField();
        if (organizationId == null || departmentId == null || field == null) {
            return;
        }
        DepartmentService service = departmentService.orElseThrow(() ->
                new PlatformException("department children data scope requires department hierarchy support"));
        List<String> departmentIds = service.selfAndDescendantIds(organizationId, departmentId);
        if (!departmentIds.isEmpty()) {
            scope.orIn(field, departmentIds);
        }
    }

    private String scopeUserId(CurrentUser user, BusinessPrincipal principal) {
        if (principal != null) {
            return principal.userId();
        }
        return user.userId();
    }

    private String scopeOrganizationId(CurrentUser user, BusinessPrincipal principal, EffectiveRoleGrant roleGrant) {
        if (roleGrant != null) {
            return nonBlank(roleGrant.organizationId());
        }
        if (principal != null) {
            return principal.organizationId();
        }
        return user == null ? null : user.organizationId();
    }

    private String scopeDepartmentId(BusinessPrincipal principal, EffectiveRoleGrant roleGrant) {
        if (roleGrant != null) {
            return nonBlank(roleGrant.departmentId());
        }
        return principal == null ? null : nonBlank(principal.departmentId());
    }

    private String nonBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private DataScopePolicy normalizePolicy(DataScopePolicy policy) {
        return policy == null ? DataScopePolicy.NONE : policy;
    }

    private ActionDefaultGrantPolicy normalizeDefaultPolicy(ActionDefaultGrantPolicy policy) {
        return policy == null ? ActionDefaultGrantPolicy.NONE : policy;
    }

    private boolean allowsCrossTenant(RoleAction grant) {
        return grant != null && grant.getTenantScopePolicy() == TenantScopePolicy.ALL_TENANTS
                && roleService.isPlatformRole(grant.getRoleId());
    }

    private SqlRawCondition csvContains(String columnName, String paramName, String value) {
        String literal = value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return SqlRawCondition.of(
                "CONCAT(',', " + columnName + ", ',') LIKE :" + paramName + " ESCAPE '!'",
                Map.of(paramName, "%," + literal + ",%")
        );
    }

    private String normalizeReferenceActionCode(RoleAction grant) {
        String actionCode = grant == null ? null : grant.getReferenceActionCode();
        return actionCode == null || actionCode.isBlank() ? PlatformAction.VIEW.code() : actionCode.trim();
    }

    private String where(CompiledCriteria criteria) {
        String sql = criteria == null ? "" : criteria.getSql();
        return sql == null || sql.isBlank() ? "" : " WHERE " + sql;
    }

    private String quote(String identifier, DBInfo.Type databaseType) {
        return SchemaBuildRules.quoteIdentifier(identifier, databaseType);
    }

    private Criteria denied() {
        // Keep denial in the typed query language; protected dynamic entities reject RAW SQL.
        return Criteria.of().in(StandardEntitySchema.ID_FIELD, List.of());
    }

    private Criteria combine(Criteria base, Criteria scope) {
        if (scope == null || scope.isEmpty()) {
            return base;
        }
        if (base == null || base.isEmpty()) {
            return scope;
        }
        return Criteria.of()
                .andGroup(base.getRoot())
                .andGroup(scope.getRoot());
    }

    record ScopeTerm(ActionExecutionPolicy policy, EffectiveRoleActionGrant grant, GrantScope scope) {}

    /** Stable reasons for a grant that cannot contribute a record predicate. */
    public enum ScopeIssue {
        NO_SCOPE, ROLE_DEFAULT_UNAVAILABLE, INVALID_ACCOUNT_SCOPE, FIELD_OR_IDENTITY_UNAVAILABLE,
        MANAGEMENT_SCOPE_UNAVAILABLE, REFERENCE_UNAVAILABLE
    }

    record GrantScope(Criteria criteria, boolean allData, boolean crossTenant, ScopeIssue issue) {
        GrantScope {
            criteria = criteria == null ? Criteria.of() : criteria;
        }

        static GrantScope all(boolean crossTenant) {
            return new GrantScope(Criteria.of(), true, crossTenant, null);
        }

        static GrantScope restricted(Criteria criteria, boolean crossTenant) {
            return criteria == null || criteria.isEmpty()
                    ? unavailable(ScopeIssue.FIELD_OR_IDENTITY_UNAVAILABLE)
                    : new GrantScope(criteria, false, crossTenant, null);
        }

        static GrantScope none() {
            return unavailable(ScopeIssue.NO_SCOPE);
        }

        static GrantScope unavailable(ScopeIssue issue) {
            return new GrantScope(Criteria.of(), false, false, issue);
        }

        boolean contributes() {
            return allData || !criteria.isEmpty();
        }
    }
}
