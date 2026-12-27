package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.iam.organization.OrganizationModulePolicy;
import org.springframework.beans.factory.annotation.Autowired;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.ability.EnableAbility;
import net.ximatai.muyun.spring.ability.SoftDeleteAbility;
import net.ximatai.muyun.spring.ability.SortAbility;
import net.ximatai.muyun.spring.ability.TenantActiveScopedService;
import net.ximatai.muyun.spring.ability.action.BusinessExceptions;
import net.ximatai.muyun.spring.ability.form.FormAbility;
import net.ximatai.muyun.spring.ability.form.FormDescriptor;
import net.ximatai.muyun.spring.ability.form.FormField;
import net.ximatai.muyun.spring.ability.form.FormValueType;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryField;
import net.ximatai.muyun.spring.ability.query.QueryOperator;
import net.ximatai.muyun.spring.ability.query.QueryValueType;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.identity.BusinessPrincipal;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.platform.DataScopeFieldMapping;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.ReferenceDependencyScopeCandidate;
import net.ximatai.muyun.spring.common.platform.ReferenceDependencyScopeCatalogResolver;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccountService;
import net.ximatai.muyun.spring.iam.employee.EmployeePosition;
import net.ximatai.muyun.spring.iam.employee.EmployeePositionService;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.platform.localization.ConfigurationTextSources;
import net.ximatai.muyun.spring.platform.localization.ConfiguredRecordTextAbility;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

@Service
public class RoleService extends TenantActiveScopedService<Role>
        implements ConfiguredRecordTextAbility<Role>,
                DataScopeAbility<Role>,
                SoftDeleteAbility<Role>,
                EnableAbility<Role>,
                SortAbility<Role>,
                ReferenceAbility<Role>,
                FormAbility<Role>,
                QueryAbility<Role> {
    public static final String MODULE_ALIAS = "iam.role";
    public static final String PLATFORM_SUPER_ADMIN_ROLE_ID = "platform.role.super_admin";
    public static final String PLATFORM_SUPER_ADMIN_ROLE_TITLE = "平台超级管理员";
    public static final String TENANT_ADMIN_ROLE_TITLE = "租户管理员";

    static final DataScopeFieldMapping ROLE_SCOPE = new DataScopeFieldMapping(
            null, "ownerScopeId", null, null, null,
            new DataScopeFieldMapping.OrganizationQualifier("ownerScopeType", RoleOwnerScopeType.ORGANIZATION.getCode()));

    @Override
    public DataScopeFieldMapping dataScopeFieldMapping() {
        return ROLE_SCOPE;
    }

    @Override public Map<String, TextReference> recordTextSources(Role role) {
        var result = new LinkedHashMap<>(ConfiguredRecordTextAbility.super.recordTextSources(role));
        if (role.getDescription() != null && !role.getDescription().isBlank())
            result.put(
                    "description",
                    ConfigurationTextSources.recordText(
                            MODULE_ALIAS, role.getId(), "description", role.getDescription()));
        return Map.copyOf(result);
    }

    private static final PageRequest ALL = new PageRequest(0, Integer.MAX_VALUE);

    private final AccountRoleGrantDao accountRoleGrantDao;
    private final EmploymentRoleGrantDao employmentRoleGrantDao;
    private final RoleActionDao roleActionDao;
    private final RoleAdministrationPolicy administration;
    private OrganizationModulePolicy modulePolicy;

    private final RoleActionGrantVerifier grantVerifier;
    private final UserAccountService userAccountService;
    private final EmployeeService employeeService;
    private final EmployeePositionService employeePositionService;
    private final EmployeeAccountService employeeAccountService;
    private final OrganizationService organizationService;
    private final ObjectProvider<ReferenceDependencyScopeCatalogResolver> referenceDependencyScopeCatalogResolverProvider;
    private final TenantApplicationService tenantApplicationService;

    public RoleService(RoleDao roleDao,
                       AccountRoleGrantDao accountRoleGrantDao,
                       EmploymentRoleGrantDao employmentRoleGrantDao,
                       RoleActionDao roleActionDao,
                       ActiveTenantVerifier activeTenantVerifier,
                       RoleActionGrantVerifier grantVerifier,
                       UserAccountService userAccountService,
                       EmployeeService employeeService,
                       EmployeePositionService employeePositionService,
                       EmployeeAccountService employeeAccountService,
                       OrganizationService organizationService,
                       TenantApplicationService tenantApplicationService,
                       ObjectProvider<ReferenceDependencyScopeCatalogResolver> referenceDependencyScopeCatalogResolverProvider) {
        super(MODULE_ALIAS, Role.class, roleDao, activeTenantVerifier);
        this.accountRoleGrantDao = Objects.requireNonNull(accountRoleGrantDao, "accountRoleGrantDao must not be null");
        this.employmentRoleGrantDao = Objects.requireNonNull(employmentRoleGrantDao,
                "employmentRoleGrantDao must not be null");
        this.roleActionDao = Objects.requireNonNull(roleActionDao, "roleActionDao must not be null");
        this.administration = new RoleAdministrationPolicy(this, this.roleActionDao);
        this.grantVerifier = Objects.requireNonNull(grantVerifier, "grantVerifier must not be null");
        this.userAccountService = Objects.requireNonNull(userAccountService, "userAccountService must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.employeePositionService = Objects.requireNonNull(employeePositionService, "employeePositionService must not be null");
        this.employeeAccountService = Objects.requireNonNull(employeeAccountService, "employeeAccountService must not be null");
        this.organizationService = Objects.requireNonNull(organizationService, "organizationService must not be null");
        this.tenantApplicationService = Objects.requireNonNull(tenantApplicationService, "tenantApplicationService must not be null");
        this.referenceDependencyScopeCatalogResolverProvider = Objects.requireNonNull(
                referenceDependencyScopeCatalogResolverProvider, "referenceDependencyScopeCatalogResolverProvider must not be null");
    }

    @Autowired
    void modulePolicy(OrganizationModulePolicy policy) {
        this.modulePolicy = policy;
    }

    Map<String, OrganizationModulePolicy.Restriction> restrictionsBySource(String module) {
        return modulePolicy == null ? Map.of() : modulePolicy.restrictionsBySource(module);
    }

    Map<String, String> restrictionsForOwner(String organization, Set<String> aliases) {
        return organization == null || modulePolicy == null ? Map.of() : modulePolicy.restrictedAt(organization, aliases);
    }

    String organizationTitle(String id) {
        var organization = organizationService.selectActiveRaw(id);
        return organization == null ? null : organization.getTitle();
    }

    Set<String> blockedOrganizations(String module) {
        return modulePolicy == null ? Set.of() : modulePolicy.blockedOrganizations(module);
    }

    boolean defaultModuleBlocked(String module, String userId, String organizationId) {
        var blocked = blockedOrganizations(module);
        if (blocked.isEmpty()) return false;
        String employee = employeeAccountService.employeeIdOfUser(userId);
        if (employee == null || employee.isBlank()) return organizationId == null || blocked.contains(organizationId);
        var positions = employeePositionService.activePositionsForRoleResolution(employee).stream()
                .filter(EmployeePosition::activeForAuthorization).toList();
        if (positions.isEmpty()) return organizationId == null || blocked.contains(organizationId);
        return positions.stream().noneMatch(position -> position.getOrganizationId() != null
                && !blocked.contains(position.getOrganizationId()));
    }

    static String sourceOrganization(EffectiveRoleGrant grant) {
        if (grant.sourceType() == RoleAssignmentType.EMPLOYMENT) return grant.organizationId();
        return grant.managementScopeType() == ManagementScopeType.ORGANIZATION ? grant.managementScopeId() : null;
    }

    /** Only use rights are extended. Never OR this set into definition writes. */
    Set<String> sharedRoleIds(Set<String> targets) {
        if (targets.isEmpty() || TenantContext.currentTenantId().isEmpty()) return Set.of();
        var candidates = listRaw(Criteria.of().eq("enabled", true).eq("roleKind", RoleKind.STANDARD)
                .eq("assignmentType", RoleAssignmentType.EMPLOYMENT)
                .in("sharePolicy", List.of(RoleSharePolicy.OWNER_AND_CHILDREN, RoleSharePolicy.TENANT)), ALL);
        if (candidates.isEmpty()) return Set.of();
        var ancestors = new HashSet<String>();
        if (candidates.stream().anyMatch(role -> role.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION)) {
            for (String target : targets) ancestors.addAll(organizationService.ancestorIds(target));
        }
        var reserved = configuredActions(candidates).stream()
                .filter(action -> RoleAdministrationPolicy.reserved(action.getModuleAlias(), action.getActionCode()))
                .map(RoleAction::getRoleId).collect(java.util.stream.Collectors.toSet());
        return candidates.stream().filter(role -> !Boolean.TRUE.equals(role.getSystemManaged()))
                .filter(role -> role.getOwnerScopeType() == RoleOwnerScopeType.TENANT && role.getSharePolicy() == RoleSharePolicy.TENANT
                        || role.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION
                        && role.getSharePolicy() == RoleSharePolicy.OWNER_AND_CHILDREN && ancestors.contains(role.getOwnerScopeId()))
                .filter(role -> !reserved.contains(role.getId()))
                .map(Role::getId).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    void requireOrganizationScope(String organizationId, net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy policy) {
        var scope = organizationService.readScopeByPolicy(MODULE_ALIAS, policy, Criteria.of());
        if (organizationService.count(Criteria.of().eq("id", organizationId).eq("enabled", true)
                .and(scope.criteria())) != 1) throw RoleAdministrationPolicy.denied();
    }

    private boolean usableAt(Role role, String organizationId) {
        if (role.getOwnerScopeType() != RoleOwnerScopeType.ORGANIZATION) return true;
        return organizationId != null && (organizationId.equals(role.getOwnerScopeId())
                || role.getSharePolicy() == RoleSharePolicy.OWNER_AND_CHILDREN
                && organizationService.ancestorIds(organizationId).contains(role.getOwnerScopeId()));
    }

    public RoleMemberScope memberScope() {
        return RoleMemberScope.current(organizationService);
    }

    private void requireAccountInScope(String id) {
        var scope = memberScope();
        if (scope.restricted() && userAccountService.count(scope.accounts(Criteria.of().eq("id", id), "id")) == 0) {
            throw RoleAdministrationPolicy.denied();
        }
    }

    private void requirePositionInScope(String id) {
        var scope = memberScope();
        if (scope.restricted() && employeePositionService.count(scope.positions(Criteria.of().eq("id", id), "id")) == 0) {
            throw RoleAdministrationPolicy.denied();
        }
    }

    RoleAdministrationPolicy administration() {
        return administration;
    }

    @Override
    public FormDescriptor formDescriptor() {
        return FormDescriptor.builder(MODULE_ALIAS)
                .title("角色")
                .field(FormField.of("assignmentType").withTitle("授权层级").asRequired())
                .field(FormField.of("roleKind").withTitle("角色类型").asRequired())
                .field(FormField.of("title").withTitle("角色名称").asRequired())
                .field(FormField.of("memberRoleIds").withTitle("成员角色"))
                .field(FormField.of("ownerScopeType").withTitle("定义归属").asRequired())
                .field(FormField.of("ownerScopeId").withTitle("归属对象"))
                .field(FormField.of("ownerScopeKey").withTitle("归属键").asReadOnly())
                .field(FormField.of("sharePolicy").withTitle("共享策略").asRequired())
                .field(FormField.of("builtIn", FormValueType.BOOLEAN).withTitle("内置角色").asReadOnly())
                .field(FormField.of("systemManaged", FormValueType.BOOLEAN).withTitle("系统托管").asReadOnly())
                .field(FormField.of("systemPurpose").withTitle("系统用途").asReadOnly())
                .field(FormField.of("description", FormValueType.TEXT).withTitle("角色描述"))
                .build();
    }

    @Override
    public QueryDescriptor queryDescriptor() {
        return QueryDescriptor.builder(MODULE_ALIAS)
                .field(QueryField.of("id", QueryOperator.EQ, QueryOperator.IN).withTitle("ID"))
                .field(QueryField.of("assignmentType", QueryValueType.STRING, QueryOperator.EQ, QueryOperator.IN)
                        .withTitle("授权层级"))
                .field(QueryField.of("roleKind", QueryValueType.STRING, QueryOperator.EQ, QueryOperator.IN)
                        .withTitle("角色类型"))
                .field(QueryField.of("title", QueryValueType.STRING, QueryOperator.EQ, QueryOperator.LIKE)
                        .withTitle("角色名称").withQuickSearch().withSortable())
                .field(QueryField.of("ownerScopeType", QueryValueType.STRING, QueryOperator.EQ, QueryOperator.IN)
                        .withTitle("定义归属"))
                .field(QueryField.of("ownerScopeId", QueryValueType.STRING, QueryOperator.EQ, QueryOperator.IN)
                        .withTitle("归属对象"))
                .field(QueryField.of("ownerScopeKey", QueryValueType.STRING, QueryOperator.EQ, QueryOperator.IN)
                        .withTitle("归属键"))
                .field(QueryField.of("sharePolicy", QueryValueType.STRING, QueryOperator.EQ, QueryOperator.IN)
                        .withTitle("共享策略"))
                .field(QueryField.of("enabled", QueryValueType.BOOLEAN, QueryOperator.EQ).withTitle("启用状态"))
                .field(QueryField.of("builtIn", QueryValueType.BOOLEAN, QueryOperator.EQ).withTitle("内置角色"))
                .field(QueryField.of("systemManaged", QueryValueType.BOOLEAN, QueryOperator.EQ).withTitle("系统托管"))
                .field(QueryField.of("systemPurpose", QueryValueType.STRING, QueryOperator.EQ, QueryOperator.IN)
                        .withTitle("系统用途"))
                .field(QueryField.of("sortOrder", QueryValueType.INTEGER, QueryOperator.EQ)
                        .withTitle("排序号").withSortable())
                .field(QueryField.of("createdAt", QueryValueType.INSTANT, QueryOperator.GTE, QueryOperator.LTE,
                                QueryOperator.BETWEEN)
                        .withTitle("创建时间")
                        .withSortable())
                .field(QueryField.of("updatedAt", QueryValueType.INSTANT, QueryOperator.GTE, QueryOperator.LTE,
                                QueryOperator.BETWEEN)
                        .withTitle("更新时间")
                        .withSortable())
                .defaultSort(Sort.asc("sortOrder"))
                .defaultSort(Sort.asc("title"))
                .build();
    }

    @Override
    public void normalizeBeforeMutation(Role role) {
        if (role.getAssignmentType() == null) {
            role.setAssignmentType(RoleAssignmentType.EMPLOYMENT);
        }
        if (role.getRoleKind() == null) {
            role.setRoleKind(RoleKind.STANDARD);
        }
        if (role.getRoleKind() == RoleKind.GROUP) {
            role.setAssignmentType(RoleAssignmentType.EMPLOYMENT);
            role.setDefaultReadScope(null);
            role.setDefaultUpdateScope(null);
            role.setDefaultDeleteScope(null);
        }
        normalizeOwnerAndSharePolicy(role);
        if (role.getBuiltIn() == null) {
            role.setBuiltIn(false);
        }
        if (role.getSystemManaged() == null) {
            role.setSystemManaged(false);
        }
        if (role.getSystemPurpose() == null) {
            role.setSystemPurpose(RoleSystemPurpose.NONE);
        }
        if (role.getSystemPurpose() != RoleSystemPurpose.NONE && !Boolean.TRUE.equals(role.getSystemManaged())) {
            throw BusinessExceptions.warningText("iam.role.system-purpose-system-managed-required",
                TextReference.code("iam.role.system-purpose-system-managed-required", "仅系统托管角色可以声明系统用途"));
        }
        if (role.getRoleKind() == RoleKind.GROUP) {
            role.setMemberRoleIds(normalizeRoleIdCsv(role.getMemberRoleIds()));
            validateGroupMembers(role.getMemberRoleIds());
        } else {
            role.setMemberRoleIds(null);
        }
    }

    @Override
    public void requireMutationContext(Role role) {
        RoleOwnerScopeType owner = role == null || role.getOwnerScopeType() == null
                ? defaultOwnerScopeType() : role.getOwnerScopeType();
        if (owner == RoleOwnerScopeType.PLATFORM) {
            requirePlatformRoleSystemContext();
        } else {
            requireActiveTenantMutationContext();
        }
    }

    @Override
    public void beforeInsert(Role role) {
        requireSystemManagedMutationAllowed(role, "create");
        administration.requireCreation(role, organizationService);
        if (role.getSharePolicy() == null) {
            role.setSharePolicy(RoleSharePolicy.defaultFor(role.getOwnerScopeType()));
        }
        normalizeScopeDefaults(role, null);
    }

    public Role ensureSystemManagedTenantAdminRole(String tenantId,
                                                   String roleId,
                                                   String title,
                                                   String description) {
        String validTenantId = Preconditions.requireText(tenantId, "tenantId");
        String validRoleId = Preconditions.requireText(roleId, "roleId");
        String validTitle = Preconditions.requireText(title, "title");
        try (TenantContext.Scope ignored = TenantContext.use(validTenantId)) {
            Role existing = selectIgnoreSoftDelete(validRoleId);
            if (existing == null) {
                Role role = tenantAdminRole(validRoleId, validTitle, description);
                insert(role);
                return role;
            }
            return repairSystemManagedTenantAdminRole(existing, validTitle, description);
        }
    }

    public Role ensureSystemManagedOrganizationAdminRole(String tenantId,
                                                         String organizationId,
                                                         String roleId,
                                                         String title,
                                                         String description) {
        String validTenantId = Preconditions.requireText(tenantId, "tenantId");
        String validOrganizationId = Preconditions.requireText(organizationId, "organizationId");
        String validRoleId = Preconditions.requireText(roleId, "roleId");
        String validTitle = Preconditions.requireText(title, "title");
        try (TenantContext.Scope ignored = TenantContext.use(validTenantId)) {
            Role existing = selectIgnoreSoftDelete(validRoleId);
            if (existing == null) {
                Role role = organizationAdminRole(validRoleId, validOrganizationId, validTitle, description);
                insert(role);
                return role;
            }
            return repairSystemManagedOrganizationAdminRole(existing, validOrganizationId, validTitle, description);
        }
    }

    @Override
    public void beforeUpdate(Role role) {
        Role existing = role == null || role.getId() == null ? null : select(role.getId());
        if (existing != null) {
            normalizeLoadedRoleDefaults(existing);
            administration.requireWritable(existing, role);
        }
        requireSystemManagedMutationAllowed(existing, "update");
        requireSystemManagedMutationAllowed(role, "update");
        requireStructuralFieldsUnchanged(existing, role);
        if (existing != null && role.getSharePolicy() == null) {
            role.setSharePolicy(existing.getSharePolicy());
        }
        if (existing != null && existing.getAssignmentType() == RoleAssignmentType.EMPLOYMENT
                && (existing.getSharePolicy() == RoleSharePolicy.TENANT
                || existing.getSharePolicy() == RoleSharePolicy.OWNER_AND_CHILDREN)
                && role.getSharePolicy() == RoleSharePolicy.PRIVATE) {
            withdrawSharedAssignments(existing);
        }
        normalizeScopeDefaults(role, existing);
        if (existing != null && !RoleScopeDefaults.of(existing).equals(RoleScopeDefaults.of(role))) {
            ActionExecutionContextHolder.current().ifPresent(context -> {
                if (!MODULE_ALIAS.equals(context.moduleAlias()) || !"rolePermissions".equals(context.actionCode())
                        || context.authorizationResult() == null || !context.recordIds().equals(Set.of(role.getId()))) {
                    throw new PlatformAccessDeniedException("Changing role scopes requires the role permissions action");
                }
            });
        }
    }

    @Override
    public void beforeDelete(String id) {
        Role role = select(id);
        if (role != null) administration.requireWritable(role);
        requireSystemManagedMutationAllowed(role, "delete");
    }

    /** Internal provisioning path for system-owned roles with a pre-established management scope. */
    String grantAccountRole(String roleId,
                            String userId,
                            ManagementScopeType managementScopeType,
                            String managementScopeId) {
        return grantAccountRoleResult(roleId, userId, managementScopeType, managementScopeId).grantId();
    }

    /**
     * Resolves the authority scope used by account-role binding. Platform roles are shared
     * definitions, so the target tenant is part of the binding command rather than an
     * implicit platform-wide grant.
     */
    public AccountRoleBindingScope resolveAccountRoleBindingScope(String roleId, String targetTenantId) {
        return accountBindingScope(requireBindableRole(roleId), targetTenantId);
    }

    private AccountRoleBindingScope currentAccountBindingScope(Role role, String targetTenantId) {
        var scope = accountBindingScope(role, targetTenantId);
        if (!scope.tenantId().equals(requireActiveTenantMutationContext())) {
            throw BusinessExceptions.warningText("iam.role.account-grant-scope-mismatch",
                    TextReference.code("iam.role.account-grant-scope-mismatch", "该账号角色绑定不属于当前管理范围"));
        }
        return scope;
    }

    private AccountRoleBindingScope accountBindingScope(Role role, String targetTenantId) {
        requireAccountRole(role);
        if (role.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM) {
            if (role.getSharePolicy() != RoleSharePolicy.PLATFORM) {
                throw BusinessExceptions.warningText("iam.role.platform-private-not-bindable",
                TextReference.code("iam.role.platform-private-not-bindable", "租户不能绑定平台私有角色"));
            }
            if (targetTenantId == null || targetTenantId.isBlank()) {
                throw BusinessExceptions.warningText("iam.role.account-binding-target-tenant-required",
                TextReference.code("iam.role.account-binding-target-tenant-required", "平台角色绑定用户前必须先选择目标租户"));
            }
            String tenantId = targetTenantId.trim();
            verifyActiveTenant(tenantId);
            return new AccountRoleBindingScope(tenantId, ManagementScopeType.TENANT, tenantId);
        }
        String tenantId = Preconditions.requireText(role.getTenantId(),
                "tenantId is required for tenant or organization account role binding");
        verifyActiveTenant(tenantId);
        if (role.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION) {
            return new AccountRoleBindingScope(tenantId, ManagementScopeType.ORGANIZATION,
                    Preconditions.requireText(role.getOwnerScopeId(), "ownerScopeId"));
        }
        return new AccountRoleBindingScope(tenantId, ManagementScopeType.TENANT, tenantId);
    }

    RoleGrantMutationResult grantAccountRoleResult(String roleId,
                                                   String userId,
                                                   ManagementScopeType managementScopeType,
                                                   String managementScopeId) {
        return grantAccountRoleIfAbsent(requireBindableRole(roleId), userId, managementScopeType, managementScopeId,
                RoleGrantTerms.PERMANENT);
    }

    /** Creates an account-role grant from the role's authoritative binding scope. */
    @Transactional
    public RoleGrantMutationResult grantAccountRoleResult(String roleId, String userId, String targetTenantId) {
        return grantAccountRoleResult(roleId, userId, targetTenantId, RoleGrantTerms.PERMANENT);
    }

    @Transactional
    public RoleGrantMutationResult grantAccountRoleResult(String roleId, String userId, String targetTenantId,
                                                          RoleGrantTerms terms) {
        Role role = requireManualRole(roleId);
        AccountRoleBindingScope scope = currentAccountBindingScope(role, targetTenantId);
        return grantAccountRoleIfAbsent(role, userId, scope.managementScopeType(), scope.managementScopeId(), terms);
    }

    /** Lifecycle command by subject. Interactive edits use the grant ID and the version seen by the operator. */
    public int revokeAccountRole(String roleId,
                                 String userId,
                                 ManagementScopeType managementScopeType,
                                 String managementScopeId) {
        Role role = requireBindableRole(roleId);
        requireAccountRole(role);
        requireSystemManagedMutationAllowed(role, "revoke account role");
        AccountRoleGrant grant = findAccountRoleGrant(role.getId(), userId, managementScopeType, managementScopeId);
        return grant == null ? 0 : requireChanged(accountRoleGrantDao.deleteByIdAndVersion(grant.getId(), grant.getVersion()));
    }

    @Transactional
    public int deleteAccountRoleGrant(String roleId, String grantId, String targetTenantId, Integer grantVersion) {
        Role role = requireManualRole(roleId);
        AccountRoleBindingScope scope = currentAccountBindingScope(role, targetTenantId);
        var grant = accountGrantForMutation(role, grantId, scope);
        return requireChanged(accountRoleGrantDao.deleteByIdAndVersion(grantId, expectedVersion(grant, grantVersion)));
    }

    private AccountRoleGrant accountGrantForMutation(Role role, String grantId, AccountRoleBindingScope scope) {
        requireSystemManagedMutationAllowed(role, "delete account role grant");
        AccountRoleGrant grant = accountRoleGrantDao.query(activeCriteria(Criteria.of()
                        .eq("id", Preconditions.requireText(grantId, "grantId"))),
                new PageRequest(0, 1)).stream().findFirst().orElse(null);
        if (grant == null || !SortAbility.sameValue(role.getId(), grant.getRoleId())) {
            throw BusinessExceptions.warningText("iam.role.account-grant-role-mismatch",
                TextReference.code("iam.role.account-grant-role-mismatch", "该账号角色绑定不属于当前角色"));
        }
        if (grant.getManagementScopeType() != scope.managementScopeType()
                || !SortAbility.sameValue(grant.getManagementScopeId(), scope.managementScopeId())) {
            throw BusinessExceptions.warningText("iam.role.account-grant-scope-mismatch",
                TextReference.code("iam.role.account-grant-scope-mismatch", "该账号角色绑定不属于当前管理范围"));
        }
        requireAccountInScope(grant.getUserId());
        return grant;
    }

    public List<AccountRoleGrant> accountRoleGrants(String roleId) {
        Role role = requireBindableRole(roleId);
        requireAccountRole(role);
        return accountRoleGrantDao.query(activeCriteria(Criteria.of()
                        .eq("roleId", role.getId())
                        .eq("enabled", Boolean.TRUE)), ALL);
    }

    public List<AccountRoleGrant> accountRoleGrants(String roleId, String targetTenantId) {
        return accountRoleGrantDao.query(accountGrantCriteria(roleId, targetTenantId), ALL);
    }

    long accountGrantCount(String roleId, String targetTenantId) {
        return accountRoleGrantDao.count(accountGrantCriteria(roleId, targetTenantId));
    }

    private Criteria accountGrantCriteria(String roleId, String targetTenantId) {
        Role role = requireBindableRole(roleId);
        requireAccountRole(role);
        AccountRoleBindingScope scope = currentAccountBindingScope(role, targetTenantId);
        Criteria criteria = activeCriteria(Criteria.of()
                .eq("roleId", role.getId())
                .eq("enabled", Boolean.TRUE)
                .eq("managementScopeType", scope.managementScopeType()));
        if (scope.managementScopeId() == null) {
            criteria.isNull("managementScopeId");
        } else {
            criteria.eq("managementScopeId", scope.managementScopeId());
        }
        return memberScope().accounts(criteria, "userId");
    }

    public List<String> userIds(String roleId) {
        Instant now = RoleGrantTime.now();
        return accountRoleGrants(roleId).stream().filter(grant -> grant.effectiveAt(now))
                .map(AccountRoleGrant::getUserId)
                .distinct()
                .toList();
    }

    /** A person is only a lookup key. The grant always belongs to a specific active employment. */
    @Transactional
    public RoleGrantMutationResult grantEmployeeRole(String roleId, String employeeId, String employeePositionId) {
        return grantEmployeeRole(roleId, employeeId, employeePositionId, RoleGrantTerms.PERMANENT);
    }

    @Transactional
    public RoleGrantMutationResult grantEmployeeRole(String roleId, String employeeId, String employeePositionId,
                                                     RoleGrantTerms terms) {
        String id = Preconditions.requireText(employeeId, "employeeId");
        String requested = normalizeBlank(employeePositionId);
        List<EmployeePosition> positions = employeePositionService.activePositionsForRoleResolution(id).stream()
                .filter(EmployeePosition::activeForAuthorization)
                .filter(position -> id.equals(position.getEmployeeId()))
                .filter(position -> requested == null || requested.equals(position.getId()))
                .toList();
        if (positions.size() != 1) {
            throw BusinessExceptions.warningText("iam.role.employment-selection-required",
                    TextReference.code("iam.role.employment-selection-required", "请选择该职员的一条有效任职"));
        }
        return grantEmploymentRoleResult(roleId, positions.getFirst().getId(), terms);
    }

    @Transactional
    public String grantEmploymentRole(String roleId, String employeePositionId) {
        return grantEmploymentRoleResult(roleId, employeePositionId).grantId();
    }

    /** Ensures a source-derived grant exists without reversing a local administrative disablement. */
    public RoleGrantMutationResult ensureEmploymentRole(String roleId, String employeePositionId) {
        return grantEmploymentRoleIfAbsent(roleId, employeePositionId, false, "manual", "-", RoleGrantTerms.PERMANENT);
    }

    /** Directory and manual grants have independent ownership, even for the same role and position. */
    public RoleGrantMutationResult ensureDirectoryEmploymentRole(String roleId, String positionId, String providerId) {
        return grantEmploymentRoleIfAbsent(roleId, positionId, false, "directory",
                Preconditions.requireText(providerId, "providerId"), RoleGrantTerms.PERMANENT);
    }

    /** Retires only this provider's derived grants; local grants and local disablement are retained. */
    public int retireDirectoryEmploymentRoles(String positionId, String providerId) {
        return retainDirectoryEmploymentRole(positionId, providerId, null);
    }

    /** Removes outdated source defaults while retaining an existing locally disabled current grant. */
    public int retainDirectoryEmploymentRole(String positionId, String providerId, String retainedRoleId) {
        requireActiveTenantMutationContext();
        int count = 0;
        for (var grant : employmentRoleGrantDao.query(activeCriteria(Criteria.of()
                .eq("employeePositionId", positionId).eq("source", "directory")
                .eq("sourceProviderId", providerId)), ALL)) {
            if (!Objects.equals(grant.getRoleId(), retainedRoleId))
                count += employmentRoleGrantDao.deleteById(grant.getId());
        }
        return count;
    }

    @Transactional
    public RoleGrantMutationResult grantEmploymentRoleResult(String roleId, String employeePositionId) {
        return grantEmploymentRoleResult(roleId, employeePositionId, RoleGrantTerms.PERMANENT);
    }

    @Transactional
    public RoleGrantMutationResult grantEmploymentRoleResult(String roleId, String employeePositionId, RoleGrantTerms terms) {
        return grantEmploymentRoleIfAbsent(roleId, employeePositionId, true, "manual", "-", terms);
    }

    /** Lifecycle command by subject. Interactive edits use the grant ID and the version seen by the operator. */
    public int revokeEmploymentRole(String roleId, String employeePositionId) {
        Role role = requireBindableRole(roleId);
        requireEmploymentAssignableRole(role);
        requireSystemManagedMutationAllowed(role, "revoke employment role");
        EmploymentRoleGrant grant = findEmploymentRoleGrant(role.getId(), employeePositionId);
        return grant == null ? 0 : requireChanged(employmentRoleGrantDao.deleteByIdAndVersion(grant.getId(), grant.getVersion()));
    }

    @Transactional
    public int deleteEmploymentRoleGrant(String roleId, String grantId, Integer grantVersion) {
        var grant = employmentGrantForMutation(requireManualRole(roleId), grantId);
        return requireChanged(employmentRoleGrantDao.deleteByIdAndVersion(grantId, expectedVersion(grant, grantVersion)));
    }

    private EmploymentRoleGrant employmentGrantForMutation(Role role, String grantId) {
        requireEmploymentAssignableRole(role);
        EmploymentRoleGrant grant = employmentRoleGrantDao.query(activeCriteria(Criteria.of()
                        .eq("id", Preconditions.requireText(grantId, "grantId"))),
                new PageRequest(0, 1)).stream().findFirst().orElse(null);
        if (grant == null || !SortAbility.sameValue(role.getId(), grant.getRoleId())) {
            throw BusinessExceptions.warningText("iam.role.employment-grant-role-mismatch",
                TextReference.code("iam.role.employment-grant-role-mismatch", "该任职角色绑定不属于当前角色"));
        }
        if (!"manual".equals(grant.getSource()) || !"-".equals(grant.getSourceProviderId())) {
            throw BusinessExceptions.warningText("iam.role.source-managed",
                    TextReference.code("iam.role.source-managed", "该授权由外部目录维护，请在来源处调整"));
        }
        requirePositionInScope(grant.getEmployeePositionId());
        return grant;
    }

    public List<EmploymentRoleGrant> employmentRoleGrants(String roleId) {
        Role role = requireBindableRole(roleId);
        requireEmploymentAssignableRole(role);
        return employmentGrantsForRoles(Set.of(role.getId()));
    }

    @Transactional
    public int grantAction(String roleId, String moduleAlias, String actionCode) {
        return grantAction(roleId, moduleAlias, actionCode, null,
                TenantScopePolicy.CURRENT_TENANT, null, null, null);
    }

    @Transactional
    public int grantAction(String roleId,
                           String moduleAlias,
                           String actionCode,
                           DataScopePolicy dataScopePolicy,
                           TenantScopePolicy tenantScopePolicy) {
        return grantAction(roleId, moduleAlias, actionCode, dataScopePolicy, tenantScopePolicy, null, null, null);
    }

    @Transactional
    public int grantAction(String roleId,
                           String moduleAlias,
                           String actionCode,
                           DataScopePolicy dataScopePolicy,
                           TenantScopePolicy tenantScopePolicy,
                           String scopeCondition,
                           String referenceFieldId,
                           String referenceActionCode) {
        var command = new PermissionActionCommand(moduleAlias, actionCode, true, dataScopePolicy,
                tenantScopePolicy, scopeCondition, referenceFieldId, referenceActionCode);
        return replacePermissionActions(roleId, List.of(command));
    }

    @Transactional
    public int grantActions(String roleId, List<ActionGrantCommand> commands) {
        if (commands == null || commands.isEmpty()) return 0;
        return replacePermissionActions(roleId, commands.stream().filter(Objects::nonNull)
                .map(ActionGrantCommand::toPermissionCommand).toList());
    }

    @Transactional
    public int revokeAction(String roleId, String moduleAlias, String actionCode) {
        return replacePermissionActions(roleId, List.of(new ActionRevokeCommand(moduleAlias, actionCode).toPermissionCommand()));
    }

    @Transactional
    public int revokeActions(String roleId, List<ActionRevokeCommand> commands) {
        if (commands == null || commands.isEmpty()) return 0;
        return replacePermissionActions(roleId, commands.stream().filter(Objects::nonNull)
                .map(ActionRevokeCommand::toPermissionCommand).toList());
    }

    /** Apply only submitted decisions. A single permission may be addressed through several action aliases. */
    @Transactional
    public int replacePermissionActions(String roleId, List<PermissionActionCommand> commands) {
        return applyPermissionActions(roleId, commands, null, null);
    }

    @Transactional
    public int replacePermissionActions(String roleId, List<PermissionActionCommand> commands,
                                        RoleScopeDefaults defaults, Integer expectedVersion) {
        if (expectedVersion == null) throw new OptimisticLockException("请重新加载角色权限后再保存");
        return applyPermissionActions(roleId, commands, defaults, expectedVersion);
    }

    private int applyPermissionActions(String roleId, List<PermissionActionCommand> commands,
                                       RoleScopeDefaults defaults, Integer expectedVersion) {
        if (expectedVersion == null && (commands == null || commands.isEmpty())) return 0;
        Role role = requireConfigurableRole(roleId);
        requireSystemManagedMutationAllowed(role, "configure role permissions");
        administration.requireWritable(role);
        return applyPermissionActions(role, commands, defaults, expectedVersion);
    }

    /** The new definition is private to the copy transaction and cannot yet have competing writers. */
    String insertCopy(Role target, List<PermissionActionCommand> commands) {
        String id = insert(target);
        if (!commands.isEmpty()) applyPermissionActions(requireConfigurableRole(id), commands, null, null);
        return id;
    }

    private int applyPermissionActions(Role role, List<PermissionActionCommand> commands,
                                       RoleScopeDefaults defaults, Integer expectedVersion) {
        if (expectedVersion != null && !expectedVersion.equals(role.getVersion())) {
            throw new OptimisticLockException("角色已变更，请刷新后重试");
        }
        var edits = new LinkedHashMap<String, PermissionEdit>();
        List<PermissionActionCommand> input = commands == null ? List.of() : commands.stream()
                .filter(Objects::nonNull).toList();
        var modules = new LinkedHashSet<String>();
        var grantedModules = new LinkedHashSet<String>();
        for (var command : input) {
            var module = requireModuleAlias(command.moduleAlias());
            modules.add(module);
            if (command.granted()) grantedModules.add(module);
        }
        if (!grantedModules.isEmpty() && role.getOwnerScopeType() != RoleOwnerScopeType.PLATFORM) {
            String tenant = Preconditions.requireText(role.getTenantId(), "role.tenantId");
            if (grantedModules.size() == 1) tenantApplicationService.requireModuleAvailable(tenant, grantedModules.getFirst());
            else tenantApplicationService.requireModulesAvailable(tenant, grantedModules);
        }
        var verifier = input.size() > 1 ? grantVerifier.forBatch(modules) : grantVerifier;
        for (var command : input) {
            var action = verifier.requireGrantableAction(requireModuleAlias(command.moduleAlias()), requireActionCode(command.actionCode()));
            if (edits.putIfAbsent(action.permissionKey(), new PermissionEdit(action, command)) != null) {
                throw BusinessExceptions.warningText("iam.role.duplicate-permission-action",
                        TextReference.code("iam.role.duplicate-permission-action", "同一权限动作只能提交一次"));
            }
        }

        if (edits.values().stream().anyMatch(edit -> RoleAdministrationPolicy.reserved(edit.action()))
                && administration.delegated()) {
            throw RoleAdministrationPolicy.denied();
        }
        if (edits.values().stream().anyMatch(edit -> edit.command().granted()
                && OrganizationService.MODULE_ALIAS.equals(edit.action().moduleAlias())
                && OrganizationModulePolicy.ACTION.equals(edit.action().permissionActionCode()))
                && (role.getAssignmentType() != RoleAssignmentType.ACCOUNT
                || role.getOwnerScopeType() != RoleOwnerScopeType.ORGANIZATION)) {
            throw RoleAdministrationPolicy.denied();
        }
        boolean defaultsChanged = defaults != null && !RoleScopeDefaults.of(role).equals(defaults);
        if (defaults != null) {
            defaults.requireComplete();
            role.setDefaultReadScope(defaults.read());
            role.setDefaultUpdateScope(defaults.update());
            role.setDefaultDeleteScope(defaults.delete());
        }
        var writes = new ArrayList<RoleAction>();
        if (!edits.isEmpty()) {
            var existing = new LinkedHashMap<String, RoleAction>();
            roleActionDao.query(actionsOf(role)
                            .in("moduleAlias", List.copyOf(modules))
                            .in("actionCode", edits.values().stream()
                                    .map(edit -> edit.action().permissionActionCode()).distinct().toList()), ALL)
                    .forEach(row -> existing.put(GrantableAction.permissionKey(row.getModuleAlias(), row.getActionCode()), row));
            edits.forEach((key, edit) -> {
                RoleAction grant = preparePermissionEdit(role, edit.action(), edit.command(), existing.get(key));
                if (grant != null) writes.add(grant);
            });
        }
        if (!defaultsChanged && writes.isEmpty()) {
            if (expectedVersion != null) requireCurrentRevision(role);
            return 0;
        }

        // Every entry point reserves the same role revision before writing its children.
        if (defaultsChanged) {
            if (update(role) != 1) throw new OptimisticLockException("角色已变更，请刷新后重试");
        } else {
            reservePermissionRevision(role, writes);
        }
        for (RoleAction grant : writes) {
            if (grant.getId() == null) {
                prepareRoleActionInsert(role, grant);
                roleActionDao.insert(grant);
            } else {
                prepareChildUpdate(grant);
                if (roleActionDao.updateById(grant) != 1) throw new OptimisticLockException("角色权限已变更，请刷新后重试");
            }
        }
        return writes.size() + (defaultsChanged ? 1 : 0);
    }

    private Role requireCurrentRevision(Role role) {
        Role stored = selectActiveRaw(role.getId());
        if (stored == null || stored.getVersion() == null || !stored.getVersion().equals(role.getVersion())) {
            throw new OptimisticLockException("角色已变更，请刷新后重试");
        }
        return stored;
    }

    /** Action-only writes change the revision, not the definition. In particular a stale
     * organization must not prevent removing access from a previously assigned role. */
    private void reservePermissionRevision(Role role, List<RoleAction> writes) {
        Role stored = requireCurrentRevision(role);
        requireMutationContext(stored);
        if (writes.stream().anyMatch(grant -> Boolean.TRUE.equals(grant.getEnabled()))) {
            validateOwnerScope(stored);
        }
        Integer version = stored.getVersion();
        EntityLifecycle.prepareUpdate(stored, Instant.now());
        if (getDao().updateByIdAndVersion(stored, version) != 1) {
            throw new OptimisticLockException("角色已变更，请刷新后重试");
        }
        afterChanged(stored);
    }

    private Criteria actionsOf(Role role) {
        var criteria = activeCriteria(Criteria.of().eq("roleId", role.getId()));
        return role.getTenantId() == null ? criteria.isNull("tenantId") : criteria.eq("tenantId", role.getTenantId());
    }

    private record PermissionEdit(GrantableAction action, PermissionActionCommand command) {}

    private RoleAction preparePermissionEdit(Role role, GrantableAction action,
                                             PermissionActionCommand command, RoleAction grant) {
        if (!command.granted()) {
            if (grant == null || !Boolean.TRUE.equals(grant.getEnabled())) return null;
            grant.setEnabled(false);
            return grant;
        }

        DataScopePolicy scope = normalizeDataScopePolicy(role, action.moduleAlias(),
                actionScope(action, command.dataScopePolicy()), command.scopeCondition(),
                command.referenceFieldId(), command.referenceActionCode());
        if (grant == null) {
            grant = new RoleAction();
            grant.setRoleId(role.getId());
            grant.setModuleAlias(action.moduleAlias());
            grant.setActionCode(action.permissionActionCode());
        }
        boolean changed = grant.getId() == null;
        changed |= setIfChanged(grant::getDataScopePolicy, grant::setDataScopePolicy, scope);
        changed |= setIfChanged(grant::getTenantScopePolicy, grant::setTenantScopePolicy,
                normalizeTenantScopePolicy(role, command.tenantScopePolicy()));
        changed |= setIfChanged(grant::getScopeCondition, grant::setScopeCondition, normalizeBlank(command.scopeCondition()));
        changed |= setIfChanged(grant::getReferenceFieldId, grant::setReferenceFieldId,
                scope == DataScopePolicy.REFERENCE_DEPENDENCY ? normalizeBlank(command.referenceFieldId()) : null);
        changed |= setIfChanged(grant::getReferenceActionCode, grant::setReferenceActionCode,
                scope == DataScopePolicy.REFERENCE_DEPENDENCY ? normalizeReferenceActionCode(command.referenceActionCode()) : null);
        changed |= setIfChanged(grant::getEnabled, grant::setEnabled, true);
        return changed ? grant : null;
    }

    /** Check the resolved permission key. Only the declaring action policy chooses whether to inherit a key. */
    public boolean hasActionPermission(String userId, String moduleAlias, String permissionActionCode) {
        return !effectiveActionGrantsWithContext(userId, moduleAlias, permissionActionCode).isEmpty();
    }

    public boolean hasActionPermission(BusinessPrincipal principal, String moduleAlias, String permissionActionCode) {
        return !effectiveActionGrantsWithContext(principal, moduleAlias, permissionActionCode).isEmpty();
    }

    /**
     * Returns whether the account has the platform-managed tenant-administrator authority in the
     * supplied tenant. Role grants remain the source of truth for assignment and revocation.
     */
    public boolean hasTenantAdministratorAccess(String userId, String tenantId) {
        String validUserId = Preconditions.requireText(userId, "userId");
        String validTenantId = Preconditions.requireText(tenantId, "tenantId");
        return effectiveRoleGrants(validUserId).stream()
                .filter(grant -> grant.sourceType() == RoleAssignmentType.ACCOUNT)
                .filter(grant -> grant.managementScopeType() == ManagementScopeType.TENANT)
                .filter(grant -> validTenantId.equals(grant.managementScopeId()))
                .map(EffectiveRoleGrant::roleId)
                .map(this::selectGrantedRole)
                .anyMatch(role -> role != null
                        && role.getSystemPurpose() == RoleSystemPurpose.TENANT_ADMIN
                        && role.getOwnerScopeType() == RoleOwnerScopeType.TENANT
                        && validTenantId.equals(role.getTenantId())
                        && validTenantId.equals(role.getOwnerScopeId()));
    }

    public List<RoleAction> effectiveActionGrants(String userId, String moduleAlias, String permissionActionCode) {
        return effectiveActionGrantsWithContext(userId, moduleAlias, permissionActionCode).stream()
                .map(EffectiveRoleActionGrant::actionGrant)
                .distinct()
                .toList();
    }

    public List<RoleAction> effectiveActionGrants(BusinessPrincipal principal, String moduleAlias, String permissionActionCode) {
        return effectiveActionGrantsWithContext(principal, moduleAlias, permissionActionCode).stream()
                .map(EffectiveRoleActionGrant::actionGrant)
                .distinct()
                .toList();
    }

    public List<EffectiveRoleActionGrant> effectiveActionGrantsWithContext(String userId,
                                                                           String moduleAlias,
                                                                           String permissionActionCode) {
        return effectiveActionGrantsWithContext(effectiveRoleGrants(userId), moduleAlias, permissionActionCode);
    }

    public List<EffectiveRoleActionGrant> effectiveActionGrantsWithContext(BusinessPrincipal principal,
                                                                           String moduleAlias,
                                                                           String permissionActionCode) {
        return effectiveActionGrantsWithContext(effectiveRoleGrants(principal), moduleAlias, permissionActionCode);
    }

    List<RoleAction> configuredActions(List<Role> resolvedRoles) {
        var owners = new LinkedHashMap<String, String>();
        for (var role : resolvedRoles) {
            if (role.getRoleKind() == RoleKind.STANDARD) owners.put(role.getId(), role.getTenantId());
        }
        return enabledActions(owners, null, null);
    }

    /** A grant belongs to the role definition, even when its members belong to a different tenant. */
    private List<RoleAction> enabledActions(Map<String, String> tenantByRole, String moduleAlias, String actionCode) {
        var result = new ArrayList<RoleAction>();
        forEachDefinitionOwner(tenantByRole, (ids, criteria) -> {
            criteria.in("roleId", ids).eq("enabled", Boolean.TRUE);
            if (moduleAlias != null) criteria.eq("moduleAlias", moduleAlias).eq("actionCode", actionCode);
            result.addAll(roleActionDao.query(criteria, ALL));
        });
        return result;
    }

    private void forEachDefinitionOwner(Map<String, String> tenantByRole,
                                        java.util.function.BiConsumer<List<String>, Criteria> read) {
        var idsByOwner = new LinkedHashMap<String, List<String>>();
        tenantByRole.forEach((id, tenant) -> idsByOwner.computeIfAbsent(tenant, key -> new ArrayList<>()).add(id));
        idsByOwner.forEach((tenant, ids) -> {
            if (tenant != null) {
                read.accept(ids, activeCriteria(Criteria.of().eq("tenantId", tenant)));
            } else {
                // Only previously resolved platform definitions, never tenant grants with a matching role ID.
                try (var ignored = TenantContext.bypassTenantFilter("read resolved platform role definitions")) {
                    read.accept(ids, activeCriteria(Criteria.of().isNull("tenantId")));
                }
            }
        });
    }

    /** Under READ COMMITTED a matrix save can happen between the role and action queries.
     * Recheck only roles whose defaults we will actually combine with the action. */
    private Map<String, Integer> defaultRevisions(List<RoleAction> actions, Map<String, String> owners) {
        var inherited = new LinkedHashMap<String, String>();
        for (var action : actions) {
            if (action.getDataScopePolicy() == DataScopePolicy.ROLE_DEFAULT && owners.containsKey(action.getRoleId())) {
                inherited.put(action.getRoleId(), owners.get(action.getRoleId()));
            }
        }
        var versions = new LinkedHashMap<String, Integer>();
        forEachDefinitionOwner(inherited, (ids, criteria) ->
                getDao().query(criteria.in("id", ids).eq("enabled", true), ALL)
                        .forEach(role -> versions.put(role.getId(), role.getVersion())));
        return versions;
    }

    List<EffectiveRoleActionGrant> effectiveActionGrantsWithContext(List<EffectiveRoleGrant> roleGrants,
                                                                    String moduleAlias,
                                                                    String permissionActionCode) {
        var blocked = blockedOrganizations(moduleAlias);
        if (!blocked.isEmpty()) roleGrants = roleGrants.stream().filter(role -> {
            String source = sourceOrganization(role);
            return source == null ? role.sourceType() == RoleAssignmentType.ACCOUNT
                    && (role.managementScopeType() == ManagementScopeType.PLATFORM
                    || role.managementScopeType() == ManagementScopeType.TENANT) : !blocked.contains(source);
        }).toList();
        return configuredActionSources(roleGrants, moduleAlias, permissionActionCode);
    }

    // Diagnostics may inspect configured sources before the organization filter, never authorize from them.
    List<EffectiveRoleActionGrant> configuredActionSources(List<EffectiveRoleGrant> roleGrants,
                                                           String moduleAlias, String permissionActionCode) {
        Map<String, List<EffectiveRoleGrant>> grantsByRoleId = roleGrantsByRoleId(roleGrants);
        if (grantsByRoleId.isEmpty()) {
            return List.of();
        }
        var owners = new LinkedHashMap<String, String>();
        grantsByRoleId.forEach((id, grants) -> owners.put(id, grants.getFirst().roleTenantId()));
        List<RoleAction> actionGrants = enabledActions(owners, requireModuleAlias(moduleAlias),
                requireActionCode(permissionActionCode));
        if (actionGrants.isEmpty()) {
            return List.of();
        }
        var revisions = defaultRevisions(actionGrants, owners);
        ArrayList<EffectiveRoleActionGrant> effective = new ArrayList<>();
        for (RoleAction actionGrant : actionGrants) {
            List<EffectiveRoleGrant> matchedRoleGrants = grantsByRoleId.get(actionGrant.getRoleId());
            if (matchedRoleGrants == null || matchedRoleGrants.isEmpty()) {
                continue;
            }
            for (var roleGrant : matchedRoleGrants) {
                if (actionGrant.getDataScopePolicy() == DataScopePolicy.ROLE_DEFAULT
                        && (roleGrant.roleVersion() == null
                        || !roleGrant.roleVersion().equals(revisions.get(roleGrant.roleId())))) continue;
                effective.add(new EffectiveRoleActionGrant(actionGrant, roleGrant));
            }
        }
        return List.copyOf(effective);
    }

    private void addRoleIds(Set<String> ids, EffectiveRoleGrant grant) {
        if (grant.groupRoleId() != null) ids.add(grant.groupRoleId());
        ids.add(grant.roleId());
    }

    public Set<String> effectiveRoleIds(String userId) {
        LinkedHashSet<String> effective = new LinkedHashSet<>();
        effectiveRoleGrants(userId).forEach(grant -> addRoleIds(effective, grant));
        return effective;
    }

    public Set<String> effectiveRoleIds(BusinessPrincipal principal) {
        LinkedHashSet<String> effective = new LinkedHashSet<>();
        effectiveRoleGrants(principal).forEach(grant -> addRoleIds(effective, grant));
        return effective;
    }

    public List<EffectiveRoleGrant> effectiveRoleGrants(String userId) {
        String validUserId = Preconditions.requireText(userId, "userId");
        Instant now = RoleGrantTime.now();
        ArrayList<EffectiveRoleGrant> effective = new ArrayList<>();
        accountRoleGrantsForUser(validUserId).forEach(grant -> appendAccountRoleGrant(effective, grant, now));

        String employeeId = employeeAccountService.employeeIdOfUser(validUserId);
        if (employeeId == null || employeeId.isBlank()) {
            return List.copyOf(effective);
        }
        Employee employee = employeeService.selectActiveRaw(employeeId);
        if (employee == null || !Boolean.TRUE.equals(employee.getEnabled())) {
            return List.copyOf(effective);
        }
        for (EmployeePosition position : employeePositionService.activePositionsForRoleResolution(employee.getId())) {
            if (!EmployeePosition.activeForAuthorization(position)) {
                continue;
            }
            effectiveEmploymentRoleGrants(position.getId())
                    .forEach(grant -> appendEmploymentRoleGrant(effective, grant, position, now));
        }
        return List.copyOf(effective);
    }

    public List<EffectiveRoleGrant> effectiveRoleGrants(BusinessPrincipal principal) {
        Objects.requireNonNull(principal, "principal must not be null");
        Instant now = RoleGrantTime.now();
        ArrayList<EffectiveRoleGrant> effective = new ArrayList<>();
        if (principal.userId() != null) {
            accountRoleGrantsForUser(principal.userId()).forEach(grant -> appendAccountRoleGrant(effective, grant, now));
        }
        if (principal.employeePositionId() != null) {
            EmployeePosition position = employeePositionService.selectActiveRaw(principal.employeePositionId());
            if (isActivePrincipalPosition(principal, position)) {
                effectiveEmploymentRoleGrants(principal.employeePositionId())
                        .forEach(grant -> appendEmploymentRoleGrant(effective, grant, position, now));
            }
        }
        return List.copyOf(effective);
    }

    public List<RoleAction> alignedActions(String roleId, List<String> moduleAliases, List<String> actionCodes) {
        Preconditions.requireText(roleId, "roleId");
        if (moduleAliases == null || moduleAliases.isEmpty() || actionCodes == null || actionCodes.isEmpty()) {
            return List.of();
        }
        List<RoleAction> configured = roleActionDao.query(activeCriteria(Criteria.of()
                        .eq("roleId", roleId)
                        .in("moduleAlias", moduleAliases)
                        .in("actionCode", actionCodes)),
                ALL,
                Sort.asc("moduleAlias"),
                Sort.asc("actionCode"));
        return moduleAliases.stream()
                .flatMap(moduleAlias -> actionCodes.stream().map(actionCode ->
                        configured.stream()
                                .filter(item -> moduleAlias.equals(item.getModuleAlias())
                                        && actionCode.equals(item.getActionCode()))
                                .findFirst()
                                .orElseGet(() -> disabledActionView(roleId, moduleAlias, actionCode))))
                .toList();
    }

    public RolePermissionMatrix permissionMatrix(String roleId, List<GrantableAction> actions) {
        Role role = requireConfigurableRole(roleId);
        String validRoleId = role.getId();
        List<GrantableAction> permissions = GrantableAction.distinctPermissions(actions);
        if (administration.delegated()) {
            permissions = permissions.stream().filter(action -> !RoleAdministrationPolicy.reserved(action)).toList();
        }
        if (role.getAssignmentType() != RoleAssignmentType.ACCOUNT || role.getOwnerScopeType() != RoleOwnerScopeType.ORGANIZATION) {
            permissions = permissions.stream().filter(action -> !OrganizationService.MODULE_ALIAS.equals(action.moduleAlias())
                    || !OrganizationModulePolicy.ACTION.equals(action.permissionActionCode())).toList();
        }
        if (permissions.isEmpty()) {
            return new RolePermissionMatrix(validRoleId, List.of());
        }

        List<String> moduleAliases = permissions.stream()
                .map(GrantableAction::moduleAlias)
                .distinct()
                .toList();
        List<String> actionCodes = permissions.stream()
                .map(GrantableAction::permissionActionCode)
                .distinct()
                .toList();
        Map<String, RoleAction> configuredByKey = new LinkedHashMap<>();
        roleActionDao.query(actionsOf(role)
                                .in("moduleAlias", moduleAliases)
                                .in("actionCode", actionCodes),
                        ALL,
                        Sort.asc("moduleAlias"),
                        Sort.asc("actionCode"))
                .forEach(action -> configuredByKey.put(
                        GrantableAction.permissionKey(action.getModuleAlias(), action.getActionCode()), action));

        LinkedHashMap<String, List<RolePermissionAction>> actionsByModule = new LinkedHashMap<>();
        permissions.forEach(action -> actionsByModule
                .computeIfAbsent(action.moduleAlias(), ignored -> new ArrayList<>())
                .add(RolePermissionAction.of(action,
                        configuredByKey.get(action.permissionKey()))));
        List<RolePermissionMatrix.Module> modules = actionsByModule.entrySet().stream()
                .map(entry -> new RolePermissionMatrix.Module(entry.getKey(), entry.getValue()))
                .toList();
        return new RolePermissionMatrix(validRoleId, modules);
    }

    @Override
    public void beforeSoftDelete(Role role) {
        // The existing group and every member must still be available for the same scope check.
        // A failure in any group rolls back the whole deletion, including earlier group edits.
        if (role.getRoleKind() == RoleKind.STANDARD && role.getAssignmentType() == RoleAssignmentType.EMPLOYMENT) {
            removeRoleFromGroups(role.getId());
        }
    }

    @Override
    public void afterDelete(String id, Role role, int deleted) {
        accountRoleGrantDao.query(activeCriteria(Criteria.of().eq("roleId", id)), ALL)
                .forEach(binding -> accountRoleGrantDao.deleteById(binding.getId()));
        employmentRoleGrantDao.query(activeCriteria(Criteria.of().eq("roleId", id)), ALL)
                .forEach(binding -> employmentRoleGrantDao.deleteById(binding.getId()));
        roleActionDao.query(activeCriteria(Criteria.of().eq("roleId", id)), ALL)
                .forEach(action -> roleActionDao.deleteById(action.getId()));
    }

    Role requireEnabledRole(String roleId) {
        Role role = requireEnabledOrThrow(Preconditions.requireText(roleId, "roleId"), () -> PlatformErrors.badRequestText(TextReference.code(
                "iam.rejection.role.role-is-not-active",
                "role is not active: {value1}"), Map.of("value1", String.valueOf(roleId))));
        normalizeLoadedRoleDefaults(role);
        return role;
    }

    Role requireBindableRole(String roleId) {
        String validRoleId = Preconditions.requireText(roleId, "roleId");
        Role role = select(validRoleId);
        if (role == null && TenantContext.currentTenantId().isPresent()) {
            role = selectPlatformSharedRole(validRoleId);
        }
        if (role == null || !Boolean.TRUE.equals(role.getEnabled())) {
            throw BusinessExceptions.warningText("iam.role.inactive",
                TextReference.code("iam.role.inactive", "角色不存在或已停用"));
        }
        normalizeLoadedRoleDefaults(role);
        if (role.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM
                && role.getSharePolicy() != RoleSharePolicy.PLATFORM
                && TenantContext.currentTenantId().isPresent()) {
            throw BusinessExceptions.warningText("iam.role.platform-private-not-bindable",
                TextReference.code("iam.role.platform-private-not-bindable", "租户不能绑定平台私有角色"));
        }
        return role;
    }

    private Role selectPlatformSharedRole(String roleId) {
        try (TenantContext.Scope ignored = TenantContext.bypassTenantFilter("resolve platform shared role")) {
            return getDao().query(activeCriteria(Criteria.of()
                            .eq("id", Preconditions.requireText(roleId, "roleId"))
                            .isNull("tenantId")
                            .eq("ownerScopeType", RoleOwnerScopeType.PLATFORM)
                            .eq("sharePolicy", RoleSharePolicy.PLATFORM)),
                    new PageRequest(0, 1)).stream().findFirst().orElse(null);
        }
    }

    /** Inverse of effectiveRoleIds. A group assignment supplies its members, never the reverse. */
    public Map<String, RoleAssignmentType> effectiveAssignmentSources(List<String> roleIds) {
        var sources = new LinkedHashMap<String, RoleAssignmentType>();
        for (String id : roleIds) {
            var role = selectGrantedRole(id);
            if (!activeDefinition(role)) continue;
            if (role.getRoleKind() == RoleKind.GROUP) {
                if (role.getAssignmentType() != RoleAssignmentType.EMPLOYMENT
                        || enabledMembers(role).findAny().isEmpty()) continue;
            } else if (role.getAssignmentType() == RoleAssignmentType.EMPLOYMENT) {
                for (var group : employmentGroupsFor(role, Criteria.of())) {
                    sources.put(group.getId(), RoleAssignmentType.EMPLOYMENT);
                }
            }
            sources.put(id, role.getAssignmentType());
        }
        return sources;
    }

    private boolean activeDefinition(Role role) {
        return role != null && Boolean.TRUE.equals(role.getEnabled()) &&
                (Objects.equals(role.getTenantId(), TenantContext.currentTenantId().orElse(null))
                        || role.getTenantId() == null && role.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM
                        && role.getSharePolicy() == RoleSharePolicy.PLATFORM);
    }

    private java.util.stream.Stream<Role> enabledMembers(Role group) {
        return parseRoleIds(group.getMemberRoleIds()).stream().map(this::selectGrantedRole)
                .filter(this::activeDefinition)
                .filter(member -> member.getRoleKind() == RoleKind.STANDARD
                        && member.getAssignmentType() == RoleAssignmentType.EMPLOYMENT);
    }

    List<Role> employmentGroupsFor(Role member) {
        var scope = ActionExecutionContextHolder.current().filter(context -> MODULE_ALIAS.equals(context.moduleAlias()))
                .map(context -> readScopeByPolicy(context.actionPolicy(), Criteria.of()).criteria()).orElseGet(Criteria::of);
        return employmentGroupsFor(member, scope);
    }

    /** Only shared role definitions cross the tenant boundary. Member assignments stay tenant-scoped. */
    private List<Role> employmentGroupsFor(Role member, Criteria scope) {
        var criteria = Criteria.of().eqNullable("tenantId", TenantContext.currentTenantId().orElse(null))
                .eq("assignmentType", RoleAssignmentType.EMPLOYMENT).eq("roleKind", RoleKind.GROUP).eq("enabled", true);
        var groups = new ArrayList<>(list(criteria.and(scope), ALL));
        if (member.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM && TenantContext.currentTenantId().isPresent()) {
            try (var ignored = TenantContext.bypassTenantFilter("resolve shared employment groups")) {
                groups.addAll(getDao().query(activeCriteria(Criteria.of().isNull("tenantId")
                        .eq("ownerScopeType", RoleOwnerScopeType.PLATFORM)
                        .eq("sharePolicy", RoleSharePolicy.PLATFORM)
                        .eq("assignmentType", RoleAssignmentType.EMPLOYMENT)
                        .eq("roleKind", RoleKind.GROUP).eq("enabled", true)), ALL));
            }
        }
        return groups.stream().filter(group -> parseRoleIds(group.getMemberRoleIds()).contains(member.getId())).toList();
    }

    boolean isPlatformRole(String roleId) {
        Role role = selectGrantedRole(roleId);
        return role != null && role.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM
                && role.getTenantId() == null;
    }

    Role selectGrantedRole(String roleId) {
        if (roleId == null || roleId.isBlank()) {
            return null;
        }
        Role role = select(roleId);
        if (role == null && TenantContext.currentTenantId().isPresent()) {
            role = selectPlatformSharedRole(roleId);
        }
        if (role != null) {
            normalizeLoadedRoleDefaults(role);
        }
        return role;
    }

    private void normalizeLoadedRoleDefaults(Role role) {
        if (role.getSystemPurpose() == null) {
            role.setSystemPurpose(RoleSystemPurpose.NONE);
        }
        if (role.getAssignmentType() == null) {
            role.setAssignmentType(RoleAssignmentType.EMPLOYMENT);
        }
        if (role.getRoleKind() == null) {
            role.setRoleKind(RoleKind.STANDARD);
        }
        if (role.getOwnerScopeType() == null) {
            role.setOwnerScopeType(RoleOwnerScopeType.TENANT);
        }
        if (role.getSharePolicy() == null) {
            role.setSharePolicy(RoleSharePolicy.PRIVATE);
        }
        if (role.getOwnerScopeKey() == null || role.getOwnerScopeKey().isBlank()) {
            role.setOwnerScopeKey(ownerScopeKey(role.getOwnerScopeType(), role.getOwnerScopeId()));
        }
    }

    private Role requireConfigurableRole(String roleId) {
        Role role = requireEnabledRole(roleId);
        if (role.getRoleKind() == RoleKind.GROUP) {
            throw BusinessExceptions.warningText("iam.role.group-action-grant-denied",
                TextReference.code("iam.role.group-action-grant-denied", "角色组不能直接配置动作授权"));
        }
        return role;
    }

    private void requireAccountRole(Role role) {
        if (role.getAssignmentType() != RoleAssignmentType.ACCOUNT) {
            throw BusinessExceptions.warningText("iam.role.not-account-role",
                TextReference.code("iam.role.not-account-role", "当前角色不是账号角色"));
        }
        if (role.getRoleKind() == RoleKind.GROUP) {
            throw BusinessExceptions.warningText("iam.role.account-grant-kind-denied",
                TextReference.code("iam.role.account-grant-kind-denied", "角色组不能绑定到账号"));
        }
    }

    private void requireEmploymentAssignableRole(Role role) {
        if (role.getAssignmentType() != RoleAssignmentType.EMPLOYMENT) {
            throw BusinessExceptions.warningText("iam.role.not-employment-role",
                TextReference.code("iam.role.not-employment-role", "当前角色不是任职角色"));
        }
    }

    private Role requireManualRole(String roleId) {
        Role role = requireBindableRole(roleId);
        administration.requireWritable(role);
        if (Boolean.TRUE.equals(role.getSystemManaged())) {
            throw BusinessExceptions.warningText("iam.role.system-managed-mutation-denied",
                    TextReference.code("iam.role.system-managed-mutation-denied", "系统托管角色不能在当前上下文中修改"));
        }
        return role;
    }

    private void requireSystemManagedMutationAllowed(Role role, String operation) {
        if (role != null && Boolean.TRUE.equals(role.getSystemManaged()) && !CurrentUserContext.isSystem()) {
            throw BusinessExceptions.warningText("iam.role.system-managed-mutation-denied",
                TextReference.code("iam.role.system-managed-mutation-denied", "系统托管角色不能在当前上下文中修改"));
        }
    }

    private void requireStructuralFieldsUnchanged(Role existing, Role updated) {
        if (existing == null || updated == null) {
            return;
        }
        if (updated.getAssignmentType() != null && existing.getAssignmentType() != updated.getAssignmentType()) {
            throw BusinessExceptions.warningText("iam.role.assignment-type-immutable",
                TextReference.code("iam.role.assignment-type-immutable", "角色创建后不能修改分配类型"));
        }
        if (updated.getRoleKind() != null && existing.getRoleKind() != updated.getRoleKind()) {
            throw BusinessExceptions.warningText("iam.role.kind-immutable",
                TextReference.code("iam.role.kind-immutable", "角色创建后不能修改角色类型"));
        }
        if (updated.getSystemPurpose() != null && existing.getSystemPurpose() != updated.getSystemPurpose()) {
            throw BusinessExceptions.warningText("iam.role.system-purpose-immutable",
                TextReference.code("iam.role.system-purpose-immutable", "角色创建后不能修改系统用途"));
        }
        if (updated.getOwnerScopeType() != null && existing.getOwnerScopeType() != updated.getOwnerScopeType()) {
            throw BusinessExceptions.warningText("iam.role.owner-scope-type-immutable",
                TextReference.code("iam.role.owner-scope-type-immutable", "角色创建后不能修改归属范围类型"));
        }
        if (updated.getOwnerScopeId() != null && !Objects.equals(existing.getOwnerScopeId(), updated.getOwnerScopeId())) {
            throw BusinessExceptions.warningText("iam.role.owner-scope-id-immutable",
                TextReference.code("iam.role.owner-scope-id-immutable", "角色创建后不能修改归属范围"));
        }
    }

    private void normalizeScopeDefaults(Role role, Role existing) {
        if (role.getRoleKind() == RoleKind.GROUP) return;
        if (role.getDefaultReadScope() == null)
            role.setDefaultReadScope(existing == null ? RoleDefaultScope.OWNER : existing.getDefaultReadScope());
        if (role.getDefaultUpdateScope() == null)
            role.setDefaultUpdateScope(existing == null ? RoleDefaultScope.OWNER : existing.getDefaultUpdateScope());
        if (role.getDefaultDeleteScope() == null)
            role.setDefaultDeleteScope(existing == null ? RoleDefaultScope.OWNER : existing.getDefaultDeleteScope());
        if (role.getAssignmentType() == RoleAssignmentType.ACCOUNT
                && java.util.stream.Stream.of(role.getDefaultReadScope(), role.getDefaultUpdateScope(),
                        role.getDefaultDeleteScope()).filter(Objects::nonNull)
                .anyMatch(scope -> !scope.policy().supportedBy(RoleAssignmentType.ACCOUNT))) {
            throw accountScopeRejected();
        }
    }

    private RuntimeException accountScopeRejected() {
        return BusinessExceptions.warningText("iam.role.account-role-data-scope-denied",
                TextReference.code("iam.role.account-role-data-scope-denied", "账号角色仅支持本人、负责人、相关人或管理范围内全部数据"));
    }

    private void normalizeOwnerAndSharePolicy(Role role) {
        if (role.getOwnerScopeType() == null) {
            role.setOwnerScopeType(defaultOwnerScopeType());
        }
        role.setOwnerScopeId(normalizeOwnerScopeId(role.getOwnerScopeType(), role.getOwnerScopeId()));
        role.setOwnerScopeKey(ownerScopeKey(role.getOwnerScopeType(), role.getOwnerScopeId()));
        if (role.getSharePolicy() != null) {
            validateSharePolicy(role.getOwnerScopeType(), role.getSharePolicy());
        }
        validateOwnerScope(role);
    }

    private Role tenantAdminRole(String roleId, String title, String description) {
        Role role = new Role();
        role.setId(roleId);
        role.setAssignmentType(RoleAssignmentType.ACCOUNT);
        role.setRoleKind(RoleKind.STANDARD);
        role.setTitle(title);
        role.setOwnerScopeType(RoleOwnerScopeType.TENANT);
        role.setOwnerScopeId(TenantContext.currentTenantId()
                .orElseThrow(() -> new PlatformException("tenant admin role requires tenant context")));
        role.setSharePolicy(RoleSharePolicy.TENANT);
        role.setBuiltIn(Boolean.TRUE);
        role.setSystemManaged(Boolean.TRUE);
        role.setSystemPurpose(RoleSystemPurpose.TENANT_ADMIN);
        role.setDescription(description);
        role.setEnabled(Boolean.TRUE);
        role.setSortOrder(1);
        return role;
    }

    private Role organizationAdminRole(String roleId, String organizationId, String title, String description) {
        Role role = new Role();
        role.setId(roleId);
        role.setAssignmentType(RoleAssignmentType.ACCOUNT);
        role.setRoleKind(RoleKind.STANDARD);
        role.setTitle(title);
        role.setOwnerScopeType(RoleOwnerScopeType.ORGANIZATION);
        role.setOwnerScopeId(Preconditions.requireText(organizationId, "organizationId"));
        role.setSharePolicy(RoleSharePolicy.OWNER_AND_CHILDREN);
        role.setBuiltIn(Boolean.TRUE);
        role.setSystemManaged(Boolean.TRUE);
        role.setSystemPurpose(RoleSystemPurpose.ORGANIZATION_ADMIN);
        role.setDefaultReadScope(RoleDefaultScope.ALL);
        role.setDefaultUpdateScope(RoleDefaultScope.ALL);
        role.setDefaultDeleteScope(RoleDefaultScope.ALL);
        role.setDescription(description);
        role.setEnabled(Boolean.TRUE);
        role.setSortOrder(1);
        return role;
    }

    private Role repairSystemManagedTenantAdminRole(Role role, String title, String description) {
        Role desired = tenantAdminRole(role.getId(), title, description);
        return repairSystemManagedAdminRole(role, desired, description);
    }

    private Role repairSystemManagedOrganizationAdminRole(Role role,
                                                          String organizationId,
                                                          String title,
                                                          String description) {
        Role desired = organizationAdminRole(role.getId(), organizationId, title, description);
        return repairSystemManagedAdminRole(role, desired, description);
    }

    private Role repairSystemManagedAdminRole(Role role, Role desired, String description) {
        requireRepairableSystemManagedAdminRole(role, desired);
        boolean changed = false;
        String currentTenantId = TenantContext.currentTenantId()
                .orElseThrow(() -> new PlatformException("admin role repair requires tenant context"));
        changed |= setIfChanged(role::getTenantId, role::setTenantId, currentTenantId);
        changed |= setIfChanged(role::getAssignmentType, role::setAssignmentType, desired.getAssignmentType());
        changed |= setIfChanged(role::getRoleKind, role::setRoleKind, desired.getRoleKind());
        changed |= setIfChanged(role::getTitle, role::setTitle, desired.getTitle());
        changed |= setIfChanged(role::getOwnerScopeType, role::setOwnerScopeType, desired.getOwnerScopeType());
        changed |= setIfChanged(role::getOwnerScopeId, role::setOwnerScopeId, desired.getOwnerScopeId());
        changed |= setIfChanged(role::getOwnerScopeKey, role::setOwnerScopeKey,
                ownerScopeKey(desired.getOwnerScopeType(), desired.getOwnerScopeId()));
        changed |= setIfChanged(role::getSharePolicy, role::setSharePolicy, desired.getSharePolicy());
        changed |= setIfChanged(role::getBuiltIn, role::setBuiltIn, Boolean.TRUE);
        changed |= setIfChanged(role::getSystemManaged, role::setSystemManaged, Boolean.TRUE);
        changed |= setIfChanged(role::getSystemPurpose, role::setSystemPurpose, desired.getSystemPurpose());
        if (desired.getSystemPurpose() == RoleSystemPurpose.ORGANIZATION_ADMIN) {
            changed |= setIfChanged(role::getDefaultReadScope, role::setDefaultReadScope, desired.getDefaultReadScope());
            changed |= setIfChanged(role::getDefaultUpdateScope, role::setDefaultUpdateScope, desired.getDefaultUpdateScope());
            changed |= setIfChanged(role::getDefaultDeleteScope, role::setDefaultDeleteScope, desired.getDefaultDeleteScope());
        }
        changed |= setIfChanged(role::getEnabled, role::setEnabled, Boolean.TRUE);
        changed |= setIfChanged(role::getDeleted, role::setDeleted, Boolean.FALSE);
        changed |= setIfChanged(role::getDeletedAt, role::setDeletedAt, null);
        if (role.getSortOrder() == null) {
            role.setSortOrder(1);
            changed = true;
        }
        changed |= setIfChanged(role::getDescription, role::setDescription, description);
        if (!changed) {
            return role;
        }
        Integer expectedVersion = role.getVersion();
        EntityLifecycle.prepareUpdate(role, Instant.now(), EntityLifecycle.nextVersion(expectedVersion));
        int updated = expectedVersion == null
                ? getDao().updateById(role)
                : getDao().updateByIdAndVersion(role, expectedVersion);
        if (updated <= 0) {
            throw new PlatformException("Failed to repair admin role: " + role.getId());
        }
        afterChanged(role);
        return role;
    }

    private void requireRepairableSystemManagedAdminRole(Role role, Role desired) {
        if (role == null || desired == null) {
            throw new PlatformException("admin role repair requires role");
        }
        if (!Boolean.TRUE.equals(role.getSystemManaged()) || !Boolean.TRUE.equals(role.getBuiltIn())) {
            throw new PlatformException("admin role id is already used by non system managed role: " + role.getId());
        }
        String currentTenantId = TenantContext.currentTenantId()
                .orElseThrow(() -> new PlatformException("admin role repair requires tenant context"));
        if (role.getTenantId() != null && !role.getTenantId().isBlank()
                && !Objects.equals(role.getTenantId(), currentTenantId)) {
            throw new PlatformException("admin role tenant mismatch: " + role.getId());
        }
        if (role.getRoleKind() != null && role.getRoleKind() != desired.getRoleKind()) {
            throw new PlatformException("admin role kind mismatch: " + role.getId());
        }
        if (role.getOwnerScopeType() != null && role.getOwnerScopeType() != desired.getOwnerScopeType()) {
            throw new PlatformException("admin role owner scope type mismatch: " + role.getId());
        }
        if (role.getOwnerScopeId() != null && !role.getOwnerScopeId().isBlank()
                && !Objects.equals(role.getOwnerScopeId(), desired.getOwnerScopeId())) {
            throw new PlatformException("admin role owner scope id mismatch: " + role.getId());
        }
    }

    private <V> boolean setIfChanged(Supplier<V> getter, Consumer<V> setter, V desired) {
        if (Objects.equals(getter.get(), desired)) {
            return false;
        }
        setter.accept(desired);
        return true;
    }

    private RoleOwnerScopeType defaultOwnerScopeType() {
        return TenantContext.isSystem() ? RoleOwnerScopeType.PLATFORM : RoleOwnerScopeType.TENANT;
    }

    private void requirePlatformRoleSystemContext() {
        if (!TenantContext.isSystem()) {
            throw BusinessExceptions.warningText("iam.role.platform-management-system-context-required",
                TextReference.code("iam.role.platform-management-system-context-required", "仅系统身份可以管理平台角色"));
        }
    }

    private String normalizeOwnerScopeId(RoleOwnerScopeType ownerScopeType, String ownerScopeId) {
        if (ownerScopeType == RoleOwnerScopeType.PLATFORM) {
            return null;
        }
        if (ownerScopeType == RoleOwnerScopeType.TENANT) {
            String normalized = normalizeBlank(ownerScopeId);
            String currentTenantId = TenantContext.currentTenantId()
                    .orElseThrow(() -> BusinessExceptions.warningText("iam.role.tenant-context-required",
                TextReference.code("iam.role.tenant-context-required.tenant-role", "租户角色管理需要租户上下文")));
            if (normalized != null && !Objects.equals(normalized, currentTenantId)) {
                throw BusinessExceptions.warningText("iam.role.owner-tenant-mismatch",
                TextReference.code("iam.role.owner-tenant-mismatch", "租户角色的归属租户必须与当前租户一致"));
            }
            return currentTenantId;
        }
        return Preconditions.requireText(ownerScopeId, "ownerScopeId");
    }

    private String ownerScopeKey(RoleOwnerScopeType ownerScopeType, String ownerScopeId) {
        if (ownerScopeType == RoleOwnerScopeType.PLATFORM) {
            return "platform";
        }
        if (ownerScopeType == RoleOwnerScopeType.TENANT) {
            return "tenant:" + Preconditions.requireText(ownerScopeId, "ownerScopeId");
        }
        return "organization:" + Preconditions.requireText(ownerScopeId, "ownerScopeId");
    }

    private void validateOwnerScope(Role role) {
        if (role.getOwnerScopeType() != RoleOwnerScopeType.ORGANIZATION) {
            return;
        }
        Organization organization = organizationService.selectActiveRaw(role.getOwnerScopeId());
        if (organization == null) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.role.role-owner-organization-does-not-exist",
                    "role owner organization does not exist: {value1}"), Map.of("value1", String.valueOf(role.getOwnerScopeId())));
        }
        String currentTenantId = TenantContext.currentTenantId()
                .orElseThrow(() -> BusinessExceptions.warningText("iam.role.tenant-context-required",
                TextReference.code("iam.role.tenant-context-required.organization-role", "组织角色管理需要租户上下文")));
        if (!Objects.equals(currentTenantId, organization.getTenantId())) {
            throw BusinessExceptions.warningText("iam.role.owner-organization-tenant-mismatch",
                TextReference.code("iam.role.owner-organization-tenant-mismatch", "角色归属机构不属于当前租户"));
        }
    }

    private void validateSharePolicy(RoleOwnerScopeType ownerScopeType, RoleSharePolicy sharePolicy) {
        if (ownerScopeType == RoleOwnerScopeType.PLATFORM) {
            if (sharePolicy == RoleSharePolicy.PRIVATE || sharePolicy == RoleSharePolicy.PLATFORM) {
                return;
            }
            throw BusinessExceptions.warningText("iam.role.platform-share-policy-invalid",
                TextReference.code("iam.role.platform-share-policy-invalid", "平台角色仅支持私有或平台共享策略"));
        }
        if (ownerScopeType == RoleOwnerScopeType.TENANT) {
            if (sharePolicy == RoleSharePolicy.PRIVATE || sharePolicy == RoleSharePolicy.TENANT) {
                return;
            }
            throw BusinessExceptions.warningText("iam.role.tenant-share-policy-invalid",
                TextReference.code("iam.role.tenant-share-policy-invalid", "租户角色仅支持私有或租户共享策略"));
        }
        if (sharePolicy == RoleSharePolicy.PRIVATE || sharePolicy == RoleSharePolicy.OWNER_AND_CHILDREN) {
            return;
        }
        throw BusinessExceptions.warningText("iam.role.organization-share-policy-invalid",
                TextReference.code("iam.role.organization-share-policy-invalid", "组织角色仅支持私有或归属机构及下级共享策略"));
    }

    private void validateGroupMembers(String memberRoleIds) {
        var ids = parseRoleIds(memberRoleIds);
        for (String memberRoleId : ids) {
            Role member = selectGrantedRole(memberRoleId);
            if (member == null) {
                throw BusinessExceptions.warningText("iam.role.group-member-not-found",
                TextReference.code("iam.role.group-member-not-found", "角色组包含不存在的角色"));
            }
            if (member.getAssignmentType() != RoleAssignmentType.EMPLOYMENT) {
                throw BusinessExceptions.warningText("iam.role.group-member-assignment-type-invalid",
                TextReference.code("iam.role.group-member-assignment-type-invalid", "角色组只能包含任职角色"));
            }
            if (member.getRoleKind() != RoleKind.STANDARD) {
                throw BusinessExceptions.warningText("iam.role.group-member-kind-invalid",
                TextReference.code("iam.role.group-member-kind-invalid", "角色组只能包含任职级标准角色"));
            }
            if (!Boolean.TRUE.equals(member.getEnabled())) {
                throw BusinessExceptions.warningText("iam.role.group-member-inactive",
                TextReference.code("iam.role.group-member-inactive", "角色组不能包含已停用的角色"));
            }
        }
    }

    private RoleGrantMutationResult grantAccountRoleIfAbsent(Role role,
                                                             String userId,
                                                             ManagementScopeType managementScopeType,
                                                             String managementScopeId,
                                                             RoleGrantTerms terms) {
        requireAccountRole(role);
        requireSystemManagedMutationAllowed(role, "grant account role");
        String validUserId = Preconditions.requireText(userId, "userId");
        requireAccountInScope(validUserId);
        userAccountService.requireEnabledOrThrow(validUserId, () -> PlatformErrors.badRequestText(TextReference.code(
                "iam.rejection.role.user-account-is-not-active",
                "user account is not active: {value1}"), Map.of("value1", String.valueOf(validUserId))));
        ManagementScopeType validScopeType = normalizeManagementScopeType(managementScopeType);
        String validScopeId = normalizeManagementScopeId(validScopeType, managementScopeId);
        AccountRoleGrant existing = findAccountRoleGrant(role.getId(), validUserId, validScopeType, validScopeId);
        if (existing != null) return existingGrant(existing, true, terms);
        AccountRoleGrant grant = new AccountRoleGrant();
        terms.applyTo(grant);
        grant.setRoleId(role.getId());
        grant.setUserId(validUserId);
        grant.setManagementScopeType(validScopeType);
        grant.setManagementScopeId(validScopeId);
        grant.setEnabled(true);
        prepareChildInsert(grant);
        return new RoleGrantMutationResult(accountRoleGrantDao.insert(grant), true);
    }

    private RoleGrantMutationResult grantEmploymentRoleIfAbsent(String roleId, String employeePositionId,
                                                                boolean reactivate, String source, String providerId,
                                                                RoleGrantTerms terms) {
        Role role = reactivate ? requireManualRole(roleId) : requireBindableRole(roleId);
        requireEmploymentAssignableRole(role);
        requireSystemManagedMutationAllowed(role, "grant employment role");
        String validEmployeePositionId = Preconditions.requireText(employeePositionId, "employeePositionId");
        if (reactivate) requirePositionInScope(validEmployeePositionId);
        EmployeePosition employeePosition = employeePositionService.requireEnabledOrThrow(validEmployeePositionId, () -> PlatformErrors.badRequestText(TextReference.code(
                "iam.rejection.role.employee-position-is-not-active",
                "employee position is not active: {value1}"), Map.of("value1", String.valueOf(validEmployeePositionId))));
        if (!usableAt(role, employeePosition.getOrganizationId())) throw RoleAdministrationPolicy.denied();
        if (!EmployeePosition.activeForAuthorization(employeePosition)) {
            throw BusinessExceptions.warningText("iam.role.employment-selection-required",
                    TextReference.code("iam.role.employment-selection-required", "请选择该职员的一条有效任职"));
        }
        employeeService.requireEnabledOrThrow(employeePosition.getEmployeeId(), () -> PlatformErrors.badRequestText(TextReference.code(
                "iam.rejection.role.employee-is-not-active",
                "employee is not active: {value1}"), Map.of("value1", String.valueOf(employeePosition.getEmployeeId()))));
        EmploymentRoleGrant existing = employmentRoleGrantDao.query(activeCriteria(Criteria.of()
                .eq("roleId", role.getId()).eq("employeePositionId", validEmployeePositionId)
                .eq("source", source).eq("sourceProviderId", providerId)), new PageRequest(0, 1))
                .stream().findFirst().orElse(null);
        boolean shared = reactivate && (role.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION
                && !Objects.equals(role.getOwnerScopeId(), employeePosition.getOrganizationId())
                || role.getOwnerScopeType() == RoleOwnerScopeType.TENANT
                && role.getSharePolicy() == RoleSharePolicy.TENANT && administration.delegated());
        if (existing != null) {
            if (reactivate && !Boolean.TRUE.equals(existing.getEnabled())) existing.setSharedAssignment(shared);
            return existingGrant(existing, reactivate, terms);
        }
        EmploymentRoleGrant grant = new EmploymentRoleGrant();
        grant.setSharedAssignment(shared);
        terms.applyTo(grant);
        grant.setRoleId(role.getId());
        grant.setEmployeePositionId(validEmployeePositionId);
        grant.setSource(source);
        grant.setSourceProviderId(providerId);
        grant.setEnabled(true);
        prepareChildInsert(grant);
        return new RoleGrantMutationResult(employmentRoleGrantDao.insert(grant), true);
    }

    private RoleGrantMutationResult existingGrant(RoleGrant grant, boolean reactivate, RoleGrantTerms terms) {
        if (!reactivate) return new RoleGrantMutationResult(grant.getId(), false);
        if (Boolean.TRUE.equals(grant.getEnabled())) {
            if (!terms.matches(grant) || grant.expiredAt(RoleGrantTime.now())) {
                throw BusinessExceptions.warningText("iam.role.grant-already-assigned",
                        TextReference.code("iam.role.grant-already-assigned", "已有这条分配，请刷新后调整授权期限"));
            }
            return new RoleGrantMutationResult(grant.getId(), false);
        }
        // A disabled grant must not silently lose a prior deadline when restored by an older caller.
        if (grant.getExpiresAt() != null && terms.expiresAt() == null) throw staleGrant();
        grant.setEnabled(true);
        updateTerms(grant, grant.getVersion(), terms);
        return new RoleGrantMutationResult(grant.getId(), true);
    }

    int reviseGrant(String roleId, RoleAssignmentType type, String subjectId, String grantId,
                    Integer grantVersion, RoleGrantTerms terms) {
        Role role = requireManualRole(roleId);
        if (role.getAssignmentType() != type) throw staleGrant();
        RoleGrant grant;
        if (type == RoleAssignmentType.ACCOUNT) {
            var scope = accountBindingScope(role, requireActiveTenantMutationContext());
            var account = accountGrantForMutation(role, grantId, scope);
            if (!subjectId.equals(account.getUserId())) throw staleGrant();
            grant = account;
        } else {
            var employment = employmentGrantForMutation(role, grantId);
            if (!subjectId.equals(employment.getEmployeePositionId())) throw staleGrant();
            grant = employment;
        }
        expectedVersion(grant, grantVersion);
        if (!Boolean.TRUE.equals(grant.getEnabled())) throw staleGrant();
        if (terms.matches(grant)) {
            terms.requireValidDeadline();
            return 0;
        }
        return updateTerms(grant, grantVersion, terms);
    }

    private int updateTerms(RoleGrant grant, Integer version, RoleGrantTerms terms) {
        terms.applyTo(grant);
        prepareChildUpdate(grant);
        return requireChanged(grant instanceof AccountRoleGrant account
                ? accountRoleGrantDao.updateByIdAndVersion(account, version)
                : employmentRoleGrantDao.updateByIdAndVersion((EmploymentRoleGrant) grant, version));
    }

    private static Integer expectedVersion(RoleGrant grant, Integer version) {
        if (version == null || !version.equals(grant.getVersion())) throw staleGrant();
        return grant.getVersion();
    }

    private static int requireChanged(int count) {
        if (count != 1) throw staleGrant();
        return count;
    }

    private static OptimisticLockException staleGrant() {
        return new OptimisticLockException("授权已变更，请刷新后重试");
    }

    List<AccountRoleGrant> accountRoleGrantsForUser(String userId) {
        return accountRoleGrantDao.query(activeCriteria(Criteria.of()
                        .eq("userId", Preconditions.requireText(userId, "userId"))
                        .eq("enabled", Boolean.TRUE)), ALL);
    }

    List<EmploymentRoleGrant> employmentGrantsForRoles(Set<String> ids) {
        if (ids.isEmpty()) return List.of();
        return employmentRoleGrantDao.query(employmentRoleCriteria(ids), ALL);
    }

    long employmentGrantCount(Set<String> ids) {
        return ids.isEmpty() ? 0 : employmentRoleGrantDao.count(employmentRoleCriteria(ids));
    }

    private Criteria employmentRoleCriteria(Set<String> ids) {
        return memberScope().positions(activeCriteria(Criteria.of().in("roleId", List.copyOf(ids))
                .eq("enabled", Boolean.TRUE)), "employeePositionId");
    }

    List<EmploymentRoleGrant> employmentGrantsForPositions(Set<String> ids) {
        if (ids.isEmpty()) return List.of();
        return employmentRoleGrantDao.query(activeCriteria(Criteria.of()
                .in("employeePositionId", List.copyOf(ids)).eq("enabled", Boolean.TRUE)), ALL);
    }

    private List<EmploymentRoleGrant> effectiveEmploymentRoleGrants(String employeePositionId) {
        return employmentRoleGrantDao.query(activeCriteria(Criteria.of()
                        .eq("employeePositionId", Preconditions.requireText(employeePositionId, "employeePositionId"))
                        .eq("enabled", Boolean.TRUE)), ALL);
    }

    private void appendAccountRoleGrant(List<EffectiveRoleGrant> effective, AccountRoleGrant grant, Instant now) {
        if (grant == null || !grant.effectiveAt(now)) {
            return;
        }
        Role role = selectGrantedRole(grant.getRoleId());
        if (role == null || role.getRoleKind() != RoleKind.STANDARD || role.getAssignmentType() != RoleAssignmentType.ACCOUNT
                || !Boolean.TRUE.equals(role.getEnabled())) {
            return;
        }
        effective.add(EffectiveRoleGrant.account(
                role,
                grant.getUserId(),
                grant.getManagementScopeType(),
                grant.getManagementScopeId()).from(grant));
    }

    /** Workflow candidates must still have the requested role through this exact assignment. */
    public boolean suppliesEmploymentRole(EmploymentRoleGrant grant, EmployeePosition position,
                                          List<String> requested, Instant now) {
        var effective = new ArrayList<EffectiveRoleGrant>();
        appendEmploymentRoleGrant(effective, grant, position, now);
        return !effective.isEmpty() && (requested.contains(grant.getRoleId())
                || effective.stream().anyMatch(item -> requested.contains(item.roleId())));
    }

    private void appendEmploymentRoleGrant(List<EffectiveRoleGrant> effective,
                                           EmploymentRoleGrant grant,
                                           EmployeePosition position, Instant now) {
        if (grant == null || !grant.effectiveAt(now) || position == null) {
            return;
        }
        Role role = selectGrantedRole(grant.getRoleId());
        if (role == null || role.getAssignmentType() != RoleAssignmentType.EMPLOYMENT
                || !Boolean.TRUE.equals(role.getEnabled())) {
            return;
        }
        if (grant.getSharedAssignment() && role.getSharePolicy() == RoleSharePolicy.PRIVATE) return;
        if (!usableAt(role, position.getOrganizationId())) return;
        if (role.getRoleKind() == RoleKind.GROUP) {
            enabledMembers(role).filter(member -> usableAt(member, position.getOrganizationId())).forEach(member -> effective.add(EffectiveRoleGrant.employment(
                    member, role.getId(), position.getId(), position.getOrganizationId(), position.getDepartmentId())
                    .from(grant)));
        } else if (role.getRoleKind() == RoleKind.STANDARD) {
            effective.add(EffectiveRoleGrant.employment(role, null, position.getId(),
                    position.getOrganizationId(), position.getDepartmentId()).from(grant));
        }
    }

    private AccountRoleGrant findAccountRoleGrant(String roleId,
                                                  String userId,
                                                  ManagementScopeType managementScopeType,
                                                  String managementScopeId) {
        Criteria criteria = activeCriteria(Criteria.of()
                .eq("roleId", Preconditions.requireText(roleId, "roleId"))
                .eq("userId", Preconditions.requireText(userId, "userId"))
                .eq("managementScopeType", normalizeManagementScopeType(managementScopeType)));
        String validScopeId = normalizeManagementScopeId(normalizeManagementScopeType(managementScopeType),
                managementScopeId);
        if (validScopeId == null) {
            criteria.isNull("managementScopeId");
        } else {
            criteria.eq("managementScopeId", validScopeId);
        }
        return accountRoleGrantDao.query(criteria, new PageRequest(0, 1)).stream().findFirst().orElse(null);
    }

    private EmploymentRoleGrant findEmploymentRoleGrant(String roleId, String employeePositionId) {
        return employmentRoleGrantDao.query(activeCriteria(Criteria.of()
                        .eq("source", "manual").eq("sourceProviderId", "-")
                        .eq("roleId", Preconditions.requireText(roleId, "roleId"))
                        .eq("employeePositionId", Preconditions.requireText(employeePositionId, "employeePositionId"))),
                new PageRequest(0, 1)).stream().findFirst().orElse(null);
    }

    // Run under the definition lock and the same transaction as the policy update. Reopening
    // sharing only restores discoverability. A new assignment must explicitly reactivate a grant.
    private void withdrawSharedAssignments(Role role) {
        var grants = employmentRoleGrantDao.query(activeCriteria(Criteria.of()
                .eq("roleId", role.getId()).eq("enabled", true).eq("source", "manual")
                .eq("sharedAssignment", true)), ALL);
        for (var grant : grants) {
            var version = grant.getVersion();
            grant.setEnabled(false);
            prepareChildUpdate(grant);
            requireChanged(employmentRoleGrantDao.updateByIdAndVersion(grant, version));
        }
        if (role.getRoleKind() != RoleKind.STANDARD) return;
        for (var group : listRaw(Criteria.of().eq("roleKind", RoleKind.GROUP)
                .eq("ownerScopeType", RoleOwnerScopeType.ORGANIZATION), ALL)) {
            if (role.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION
                    && Objects.equals(group.getOwnerScopeId(), role.getOwnerScopeId())) continue;
            var members = parseRoleIds(group.getMemberRoleIds());
            if (!members.remove(role.getId())) continue;
            var version = group.getVersion();
            group.setMemberRoleIds(String.join(",", members));
            EntityLifecycle.prepareUpdate(group, Instant.now());
            requireChanged(getDao().updateByIdAndVersion(group, version));
        }
    }

    private void removeRoleFromGroups(String roleId) {
        List<Role> groups = list(Criteria.of().eq("roleKind", RoleKind.GROUP), ALL);
        for (Role group : groups) {
            Set<String> memberRoleIds = parseRoleIds(group.getMemberRoleIds());
            if (!memberRoleIds.remove(roleId)) {
                continue;
            }
            group.setMemberRoleIds(String.join(",", memberRoleIds));
            update(group);
        }
    }

    private boolean isActivePrincipalPosition(BusinessPrincipal principal, EmployeePosition position) {
        return position != null
                && EmployeePosition.activeForAuthorization(position)
                && (principal.employeeId() == null || Objects.equals(principal.employeeId(), position.getEmployeeId()));
    }

    private Map<String, List<EffectiveRoleGrant>> roleGrantsByRoleId(List<EffectiveRoleGrant> roleGrants) {
        LinkedHashMap<String, List<EffectiveRoleGrant>> byRoleId = new LinkedHashMap<>();
        roleGrants.stream()
                .filter(Objects::nonNull)
                .filter(grant -> grant.roleId() != null)
                .forEach(grant -> byRoleId
                        .computeIfAbsent(grant.roleId(), ignored -> new ArrayList<>())
                        .add(grant));
        return byRoleId;
    }

    private RoleAction disabledActionView(String roleId, String moduleAlias, String actionCode) {
        RoleAction action = new RoleAction();
        action.setRoleId(roleId);
        action.setModuleAlias(moduleAlias);
        action.setActionCode(actionCode);
        action.setDataScopePolicy(DataScopePolicy.NONE);
        action.setEnabled(false);
        return action;
    }

    public RoleDataScopePolicyCatalog dataScopePolicyCatalog(String roleId, String moduleAlias) {
        Role role = requireConfigurableRole(roleId);
        List<RoleDataScopePolicyCatalog.Option> options = dataScopeOptions(role);
        List<ReferenceDependencyScopeCandidate> candidates = role.getAssignmentType() == RoleAssignmentType.EMPLOYMENT
                && moduleAlias != null && !moduleAlias.isBlank() ? referenceDependencyScopeCandidates(moduleAlias) : List.of();
        if (candidates.isEmpty()) {
            options = options.stream().filter(option -> option.code() != DataScopePolicy.REFERENCE_DEPENDENCY).toList();
        }
        return new RoleDataScopePolicyCatalog(role.getId(), options, candidates.stream()
                .map(candidate -> new RoleDataScopePolicyCatalog.ReferenceDependency(
                        candidate.referenceFieldId(), candidate.title(), candidate.targetModuleAlias(),
                        candidate.targetModuleTitle(), candidate.referenceActionCode(), candidate.referenceActionTitle()))
                .toList(), canGrantCrossTenant(role));
    }

    private List<ReferenceDependencyScopeCandidate> referenceDependencyScopeCandidates(String moduleAlias) {
        // The optional catalog can depend on the dynamic runtime; resolve it after service construction.
        ReferenceDependencyScopeCatalogResolver resolver = referenceDependencyScopeCatalogResolverProvider.getIfAvailable();
        return resolver == null ? List.of() : resolver.resolveCandidates(requireModuleAlias(moduleAlias));
    }

    private List<RoleDataScopePolicyCatalog.Option> dataScopeOptions(Role role) {
        return Arrays.stream(DataScopePolicy.values())
                .filter(policy -> policy.supportedBy(role.getAssignmentType()))
                .map(this::dataScopeOption).toList();
    }

    private DataScopePolicy actionScope(GrantableAction action, DataScopePolicy requested) {
        if (!action.dataAuth()) {
            if (requested != null && requested != DataScopePolicy.NONE) {
                throw BusinessExceptions.warningText("iam.role.scope-disabled",
                        TextReference.code("iam.role.scope-disabled", "该动作未启用数据权限"));
            }
            return DataScopePolicy.NONE;
        }
        DataScopePolicy policy = requested == null ? DataScopePolicy.ROLE_DEFAULT : requested;
        if (policy == DataScopePolicy.NONE || policy == DataScopePolicy.ROLE_DEFAULT
                && RoleScopeDefaults.categoryFor(action.permissionActionCode()) == RoleScopeDefaults.Category.EXPLICIT) {
            throw BusinessExceptions.warningText("iam.role.action-scope-required",
                    TextReference.code("iam.role.action-scope-required", "请为该动作指定有效的数据范围"));
        }
        return policy;
    }

    private RoleDataScopePolicyCatalog.Option dataScopeOption(DataScopePolicy policy) {
        return new RoleDataScopePolicyCatalog.Option(policy, policy.getTitle());
    }

    private DataScopePolicy normalizeDataScopePolicy(Role role,
                                                     String moduleAlias,
                                                     DataScopePolicy dataScopePolicy,
                                                     String scopeCondition,
                                                     String referenceFieldId,
                                                     String referenceActionCode) {
        DataScopePolicy policy = dataScopePolicy == null ? DataScopePolicy.NONE : dataScopePolicy;
        if (role.getAssignmentType() == RoleAssignmentType.ACCOUNT && policy != DataScopePolicy.NONE
                && !policy.supportedBy(RoleAssignmentType.ACCOUNT)) {
            throw accountScopeRejected();
        }
        if (policy == DataScopePolicy.CUSTOM) {
            throw BusinessExceptions.warningText("iam.role.custom-data-scope-unsupported",
                TextReference.code("iam.role.custom-data-scope-unsupported", "暂不支持自定义数据范围"));
        }
        if (policy == DataScopePolicy.REFERENCE_DEPENDENCY) {
            String validReferenceFieldId = Preconditions.requireText(referenceFieldId, "referenceFieldId");
            String validReferenceActionCode = normalizeReferenceActionCode(referenceActionCode);
            boolean supported = referenceDependencyScopeCandidates(moduleAlias).stream()
                    .anyMatch(candidate -> candidate.referenceFieldId().equals(validReferenceFieldId)
                            && candidate.referenceActionCode().equals(validReferenceActionCode));
            if (!supported) {
                throw BusinessExceptions.warningText("iam.role.reference-dependency-unavailable",
                TextReference.code("iam.role.reference-dependency-unavailable", "当前模块没有可用的引用依赖数据范围"));
            }
        }
        return policy;
    }

    private String normalizeReferenceActionCode(String referenceActionCode) {
        String value = normalizeBlank(referenceActionCode);
        if (value == null) {
            return PlatformAction.VIEW.code();
        }
        if (!PlatformAction.VIEW.code().equals(value)) {
            throw BusinessExceptions.warningText("iam.role.reference-dependency-action-unsupported",
                TextReference.code("iam.role.reference-dependency-action-unsupported", "引用依赖数据范围当前仅支持查看动作"));
        }
        return value;
    }

    private boolean canGrantCrossTenant(Role role) {
        return role.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM && role.getTenantId() == null
                && TenantContext.isSystem() && CurrentUserContext.isSystem();
    }

    private TenantScopePolicy normalizeTenantScopePolicy(Role role, TenantScopePolicy tenantScopePolicy) {
        if (tenantScopePolicy == TenantScopePolicy.ALL_TENANTS && !canGrantCrossTenant(role)) {
            throw new PlatformAccessDeniedException("only platform grantors may grant cross-tenant scope to platform roles");
        }
        return tenantScopePolicy == null ? TenantScopePolicy.CURRENT_TENANT : tenantScopePolicy;
    }

    private ManagementScopeType normalizeManagementScopeType(ManagementScopeType managementScopeType) {
        return managementScopeType == null ? ManagementScopeType.TENANT : managementScopeType;
    }

    private String normalizeManagementScopeId(ManagementScopeType managementScopeType, String managementScopeId) {
        if (managementScopeType == ManagementScopeType.PLATFORM) {
            return null;
        }
        return Preconditions.requireText(managementScopeId, "managementScopeId");
    }

    private String requireModuleAlias(String moduleAlias) {
        String valid = Preconditions.requireText(moduleAlias, "moduleAlias");
        try {
            PlatformNameRules.requireModuleAlias(valid);
        } catch (IllegalArgumentException ex) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.role.invalid-modulealias",
                    "invalid moduleAlias: {value1}"), Map.of("value1", String.valueOf(valid)));
        }
        return valid;
    }

    private String requireActionCode(String actionCode) {
        return Preconditions.requireText(actionCode, "actionCode");
    }

    private String normalizeBlank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String normalizeRoleIdCsv(String value) {
        return String.join(",", parseRoleIds(value));
    }

    Set<String> parseRoleIds(String value) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        if (value == null || value.isBlank()) {
            return ids;
        }
        for (String item : value.split(",")) {
            if (item == null || item.isBlank()) {
                continue;
            }
            ids.add(item.trim());
        }
        return ids;
    }

    private void prepareChildInsert(EntityContract entity) {
        String tenantId = requireActiveTenantMutationContext();
        entity.setTenantId(tenantId);
        EntityLifecycle.prepareInsert(entity, Instant.now());
    }

    private void prepareRoleActionInsert(Role role, EntityContract entity) {
        if (role != null && role.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM) {
            requirePlatformRoleSystemContext();
            entity.setTenantId(null);
            EntityLifecycle.prepareInsert(entity, Instant.now());
            return;
        }
        prepareChildInsert(entity);
    }

    private void prepareChildUpdate(EntityContract entity) {
        EntityLifecycle.prepareUpdate(entity, Instant.now());
    }

    public record ActionGrantCommand(String moduleAlias,
                                     String actionCode,
                                     DataScopePolicy dataScopePolicy,
                                     TenantScopePolicy tenantScopePolicy,
                                     String scopeCondition,
                                     String referenceFieldId,
                                     String referenceActionCode) {
        private PermissionActionCommand toPermissionCommand() {
            return new PermissionActionCommand(moduleAlias, actionCode, true, dataScopePolicy,
                    tenantScopePolicy, scopeCondition, referenceFieldId, referenceActionCode);
        }
    }

    public record PermissionActionCommand(String moduleAlias,
                                          String actionCode,
                                          boolean granted,
                                          DataScopePolicy dataScopePolicy,
                                          TenantScopePolicy tenantScopePolicy,
                                          String scopeCondition,
                                          String referenceFieldId,
                                          String referenceActionCode) {
    }

    public record ActionRevokeCommand(String moduleAlias, String actionCode) {
        private PermissionActionCommand toPermissionCommand() {
            return new PermissionActionCommand(moduleAlias, actionCode, false, null, null, null, null, null);
        }
    }

    /**
     * The tenant that owns the candidate-account query and the management scope persisted
     * on the resulting grant. Keeping both values together prevents a caller-supplied
     * scope from drifting away from the role being managed.
     */
    public record AccountRoleBindingScope(String tenantId,
                                          ManagementScopeType managementScopeType,
                                          String managementScopeId) {
    }

    public record RoleGrantMutationResult(String grantId, boolean changed) {
    }
}
