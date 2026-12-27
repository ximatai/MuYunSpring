package net.ximatai.muyun.spring.iam.web;

import net.ximatai.muyun.spring.iam.role.RoleAssignmentType;
import net.ximatai.muyun.spring.iam.role.RoleMembershipService;
import net.ximatai.muyun.spring.iam.role.RoleMemberDirectory;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.spring.web.BusinessMutation;
import net.ximatai.muyun.spring.web.BusinessMutationResultSupport;
import net.ximatai.muyun.spring.platform.web.StaticModuleOpenApi;
import net.ximatai.muyun.spring.platform.web.CrudWeb;
import net.ximatai.muyun.spring.platform.web.PageContextBindingDefinition;
import net.ximatai.muyun.spring.platform.web.PageContextTarget;
import net.ximatai.muyun.spring.platform.web.PageSelectionContextResolverRegistry;
import net.ximatai.muyun.spring.web.MutationTenantScopeExecutor;
import net.ximatai.muyun.spring.web.MutationTenantScopeResolver;
import net.ximatai.muyun.spring.web.WebListResponse;
import net.ximatai.muyun.spring.web.WebPageRequest;
import net.ximatai.muyun.spring.web.WebPageResponse;
import net.ximatai.muyun.spring.web.WebSupport;
import net.ximatai.muyun.spring.platform.web.ModuleUiDefinition;
import net.ximatai.muyun.spring.platform.web.PageTemplates;
import net.ximatai.muyun.spring.platform.web.UiFormula;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.web.StaticModuleUiContributor;
import net.ximatai.muyun.spring.platform.web.StaticModuleTenantScopePolicy;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.ActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.iam.role.GrantableAction;
import net.ximatai.muyun.spring.iam.role.RoleWorkspaceService;
import net.ximatai.muyun.spring.iam.role.RoleGrantableActionResolver;
import net.ximatai.muyun.spring.iam.role.AccountRoleGrant;
import net.ximatai.muyun.spring.iam.role.RoleGrantTerms;
import net.ximatai.muyun.spring.iam.role.DataScopePolicy;
import net.ximatai.muyun.spring.iam.role.EmploymentRoleGrant;
import net.ximatai.muyun.spring.iam.role.ManagementScopeType;
import net.ximatai.muyun.spring.iam.role.Role;
import net.ximatai.muyun.spring.iam.role.RoleDataScopePolicyCatalog;
import net.ximatai.muyun.spring.iam.role.RoleOwnerScopeType;
import net.ximatai.muyun.spring.iam.role.RolePermissionAction;
import net.ximatai.muyun.spring.iam.role.RolePermissionMatrix;
import net.ximatai.muyun.spring.iam.role.RolePermissionExplanation;
import net.ximatai.muyun.spring.iam.role.RolePermissionExplanationService;
import net.ximatai.muyun.spring.iam.role.RoleScopeDefaults;
import net.ximatai.muyun.spring.iam.role.RoleService;
import net.ximatai.muyun.spring.iam.role.TenantScopePolicy;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.iam.employee.EmployeeEmploymentReadService;
import net.ximatai.muyun.spring.platform.menu.Menu;
import net.ximatai.muyun.spring.platform.menu.MenuService;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@RestController
@PlatformStaticModule(application = net.ximatai.muyun.spring.iam.application.IamApplication.class,
        alias = "iam.role", title = "角色管理", route = "/iam/role")
@StaticModuleTenantScopePolicy(requireActiveTenant = false)
@StaticModuleOpenApi
@PlatformMenu(parent = PlatformMenuGroups.IDENTITY, order = 70)
@RequestMapping("/iam.role")
public class RoleWebController extends WebSupport<RoleService> implements
        CrudWeb<Role, RoleService>,
        MutationTenantScopeResolver<Role>,
        StaticModuleUiContributor {
    private static final List<PageContextBindingDefinition> ROLE_SCOPE_SELECTION_BINDINGS = Stream.of(
                    PageContextBindingDefinition.resolvedSelectionFields(RoleScopePageSelectionResolver.SELECTION_KIND,
                            PageContextTarget.LIST_QUERY, "ownerScopeKey"),
                    PageContextBindingDefinition.resolvedSelectionFields(RoleScopePageSelectionResolver.SELECTION_KIND,
                            PageContextTarget.FORM_DEFAULT, "ownerScopeType", "ownerScopeId", "ownerScopeKey", "sharePolicy"),
                    PageContextBindingDefinition.resolvedSelectionFields(RoleScopePageSelectionResolver.SELECTION_KIND,
                            PageContextTarget.MUTATION_CONSTRAINT, "ownerScopeType", "ownerScopeId",
                            "ownerScopeKey", "tenantId"))
            .flatMap(List::stream)
            .toList();

    private final RoleGrantableActionResolver grantableActionResolver;
    private final MenuService menuService;
    private final PlatformModuleService platformModuleService;
    private EmployeeEmploymentReadService employeeEmploymentReadService;
    private RolePermissionExplanationService explanations;
    private RoleWorkspaceService workspace;
    private TenantApplicationService tenantApplicationService;
    private RoleAccountCandidateQueryService roleAccountCandidateQueryService;
    private RoleScopeSelectionFacade roleScopeSelectionFacade;
    private PageSelectionContextResolverRegistry roleScopeSelectionResolvers =
            new PageSelectionContextResolverRegistry(List.of());

    public RoleWebController(RoleGrantableActionResolver grantableActionResolver) {
        this(grantableActionResolver, (MenuService) null, (PlatformModuleService) null);
    }

    /** Kept for direct controller tests and embedders that only provide menu support. */
    public RoleWebController(RoleGrantableActionResolver grantableActionResolver,
                             ObjectProvider<MenuService> menuServiceProvider) {
        this(grantableActionResolver, menuServiceProvider == null ? null : menuServiceProvider.getIfAvailable(), null);
    }

    @Autowired
    public RoleWebController(RoleGrantableActionResolver grantableActionResolver,
                             ObjectProvider<MenuService> menuServiceProvider,
                             ObjectProvider<PlatformModuleService> platformModuleServiceProvider) {
        this(grantableActionResolver,
                menuServiceProvider == null ? null : menuServiceProvider.getIfAvailable(),
                platformModuleServiceProvider == null ? null : platformModuleServiceProvider.getIfAvailable());
    }

    private RoleWebController(RoleGrantableActionResolver grantableActionResolver,
                              MenuService menuService,
                              PlatformModuleService platformModuleService) {
        this.grantableActionResolver = grantableActionResolver;
        this.menuService = menuService;
        this.platformModuleService = platformModuleService;
    }

    @Autowired(required = false)
    void setEmployeeEmploymentReadService(EmployeeEmploymentReadService employeeEmploymentReadService) {
        this.employeeEmploymentReadService = employeeEmploymentReadService;
    }

    @Autowired(required = false)
    void setTenantApplicationService(TenantApplicationService tenantApplicationService) {
        this.tenantApplicationService = tenantApplicationService;
    }

    @Autowired(required = false)
    void setRoleAccountCandidateQueryService(RoleAccountCandidateQueryService roleAccountCandidateQueryService) {
        this.roleAccountCandidateQueryService = roleAccountCandidateQueryService;
    }

    @Autowired(required = false)
    void setRoleScopeSelectionResolver(RoleScopePageSelectionResolver roleScopeSelectionResolver) {
        this.roleScopeSelectionResolvers = new PageSelectionContextResolverRegistry(List.of(roleScopeSelectionResolver));
    }

    @Autowired(required = false)
    void setRoleScopeSelectionFacade(RoleScopeSelectionFacade roleScopeSelectionFacade) {
        this.roleScopeSelectionFacade = roleScopeSelectionFacade;
    }

    @Override
    public PageSelectionContextResolverRegistry pageSelectionContextResolvers() {
        return roleScopeSelectionResolvers;
    }

    @Override
    public List<PageContextBindingDefinition> pageSelectionContextBindings() {
        return ROLE_SCOPE_SELECTION_BINDINGS;
    }

    @GetMapping("/scope-selection/descriptor")
    @ActionEndpoint(PlatformAction.QUERY)
    public RoleScopeSelectionFacade.RoleScopeSelectionDescriptor roleScopeSelectionDescriptor(
            @RequestParam(required = false) String selectionKey) {
        return requireRoleScopeSelectionFacade().descriptor(selectionKey);
    }

    @PostMapping("/scope-selection/candidates")
    @ActionEndpoint(PlatformAction.QUERY)
    public WebPageResponse<RoleScopeSelectionFacade.Candidate> roleScopeSelectionCandidates(
            @RequestBody(required = false) RoleScopeSelectionFacade.CandidateRequest request) {
        return requireRoleScopeSelectionFacade().candidates(request);
    }

    @Override
    public ModuleUiDefinition moduleUiDefinition() {
        var creatingRole = UiFormula.booleanExpression("!(PRESENT({id}))");
        return ModuleUiDefinition.builder(RoleService.MODULE_ALIAS)
                .page(PageTemplates.listDetailCard(page -> page
                .list(list -> list.header(header -> header.title("角色管理")
                        .subtitleExpression("{selection.label}"))
                        .fields(fields -> fields
                        .title("角色列表")
                        .field("title", field -> field.label("角色名称").width("180px"))
                        .field("assignmentType", field -> field.label("授权层级").select().width("110px"))
                        .field("roleKind", field -> field.label("角色类型").select().width("130px"))
                        .field("sharePolicy", field -> field.label("公开策略").select().width("120px"))
                        .field("systemManaged", field -> field.label("系统托管").width("100px").align("center"))
                        .field("enabled", field -> field.label("状态").enabledStatus()
                                .width("90px").align("center"))))
                .detail(detail -> detail.editor(form -> form
                        .title("角色档案")
                        .field("title", field -> field.label("角色名称").required())
                        .field("assignmentType", field -> field.label("授权层级").required().select().enabledWhen(creatingRole))
                        .field("roleKind", field -> field.label("角色类型").required().select().enabledWhen(creatingRole))
                        .field("memberRoleIds", field -> field.label("成员角色"))
                        .field("ownerScopeType", field -> field.label("归属范围").required().readOnly().select())
                        .field("ownerScopeId", field -> field.label("归属对象").readOnly())
                        .field("sharePolicy", field -> field.label("公开策略").required().select())
                        .field("description", field -> field.label("说明"))
                        .field("enabled", field -> field.label("启用状态").enabledStatus())))
                .traits(traits -> traits.operations(operations -> operations.standardCrud().enabledLifecycle()).presentation(presentation -> presentation.responsiveDetailSurface()))))
                .build();
    }

    @Override
    public Optional<String> tenantIdForCreate(Role record) {
        return tenantIdForRole(record);
    }

    @Override
    public Optional<String> tenantIdForUpdate(String id, Role record) {
        Role existing = service().select(id);
        if (existing != null) {
            return tenantIdForRole(existing);
        }
        return tenantIdForCreate(record);
    }

    @Override
    public Optional<String> tenantIdForExistingRecord(String id) {
        return tenantIdForRole(service().select(id));
    }

    private RoleMembershipService memberships;
    private RoleMemberDirectory memberDirectory;

    @Autowired
    void setMemberships(RoleMembershipService memberships, RoleMemberDirectory memberDirectory) {
        this.memberships = memberships;
        this.memberDirectory = memberDirectory;
    }

    private <T> T inMembershipTenant(String roleId, RoleAssignmentType type, String targetTenantId, Supplier<T> operation) {
        String tenantId = memberships.tenant(roleId, type, targetTenantId);
        return MutationTenantScopeExecutor.forAuthoritativeTenantScope(tenantId, operation);
    }

    @PostMapping("/{roleId}/employment-members/candidates")
    @CustomActionEndpoint(value = "employmentRoleGrants", title = "任职角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public WebPageResponse<RoleMemberDirectory.Person> employmentCandidates(
            @PathVariable String roleId, @RequestBody AccountRoleCandidateRequest request) {
        return roleReadScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.EMPLOYMENT,
                request.targetTenantId(), () -> {
                    var page = request.pageOrDefault();
                    var result = memberDirectory.people(request.keyword(), PageRequest.of(page.pageNum(), page.pageSize()));
                    return new WebPageResponse<>(result.getRecords(), result.getTotal(), result.getPageNum(),
                            result.getPageSize(), result.getPages(), result.isTotalKnown(), null);
                }));
    }

    @GetMapping("/{roleId}/account-members")
    @CustomActionEndpoint(value = "accountRoleGrants", title = "账号角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public List<RoleMembershipService.Assignment> accountMembers(@PathVariable String roleId,
            @RequestParam(required = false) String targetTenantId) {
        return roleReadScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.ACCOUNT, targetTenantId,
                () -> memberships.roster(roleId, RoleAssignmentType.ACCOUNT)));
    }

    @GetMapping("/{roleId}/account-members/count")
    @CustomActionEndpoint(value = "accountRoleGrants", title = "账号角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public long accountAssignmentCount(@PathVariable String roleId,
            @RequestParam(required = false) String targetTenantId) {
        return roleReadScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.ACCOUNT, targetTenantId,
                () -> memberships.assignmentCount(roleId, RoleAssignmentType.ACCOUNT)));
    }

    @PostMapping("/{roleId}/account-members")
    @CustomActionEndpoint(value = "accountRoleGrants", title = "账号角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    @BusinessMutation
    public int changeAccountMembers(@PathVariable String roleId, @RequestParam(required = false) String targetTenantId,
            @RequestBody RoleMembershipService.Changes request) {
        return roleRecordScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.ACCOUNT, targetTenantId, () -> {
            int count = memberships.changeRoster(roleId, RoleAssignmentType.ACCOUNT, request);
            reportGrantMutation("iam.role.members-saved", "角色成员已保存", count > 0);
            return count;
        }));
    }

    @GetMapping("/{roleId}/employment-members")
    @CustomActionEndpoint(value = "employmentRoleGrants", title = "任职角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public List<RoleMembershipService.Assignment> employmentMembers(@PathVariable String roleId,
            @RequestParam(required = false) String targetTenantId) {
        return roleReadScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.EMPLOYMENT, targetTenantId,
                () -> memberships.roster(roleId, RoleAssignmentType.EMPLOYMENT)));
    }

    @GetMapping("/{roleId}/employment-members/count")
    @CustomActionEndpoint(value = "employmentRoleGrants", title = "任职角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public long employmentAssignmentCount(@PathVariable String roleId,
            @RequestParam(required = false) String targetTenantId) {
        return roleReadScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.EMPLOYMENT, targetTenantId,
                () -> memberships.assignmentCount(roleId, RoleAssignmentType.EMPLOYMENT)));
    }

    @PostMapping("/{roleId}/employment-members")
    @CustomActionEndpoint(value = "employmentRoleGrants", title = "任职角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    @BusinessMutation
    public int changeEmploymentMembers(@PathVariable String roleId, @RequestParam(required = false) String targetTenantId,
            @RequestBody RoleMembershipService.Changes request) {
        return roleRecordScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.EMPLOYMENT, targetTenantId, () -> {
            int count = memberships.changeRoster(roleId, RoleAssignmentType.EMPLOYMENT, request);
            reportGrantMutation("iam.role.members-saved", "角色成员已保存", count > 0);
            return count;
        }));
    }

    @GetMapping("/{roleId}/account-grants")
    @CustomActionEndpoint(value = "accountRoleGrants", title = "账号角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public List<AccountRoleGrant> accountRoleGrants(@PathVariable String roleId,
                                                    @RequestParam(required = false) String targetTenantId) {
        return roleReadScope(roleId, () -> {
            RoleService.AccountRoleBindingScope scope = service().resolveAccountRoleBindingScope(
                    roleId, targetTenantId);
            return MutationTenantScopeExecutor.forAuthoritativeTenantScope(scope.tenantId(),
                    () -> service().accountRoleGrants(roleId, targetTenantId));
        });
    }

    @PostMapping("/{roleId}/account-role-candidates/query")
    @CustomActionEndpoint(value = "accountRoleGrants", title = "账号角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public WebPageResponse<UserSelectorItem> accountRoleCandidates(
            @PathVariable String roleId,
            @RequestBody(required = false) AccountRoleCandidateRequest request) {
        return roleReadScope(roleId, () -> {
            if (roleAccountCandidateQueryService == null) {
                throw new IllegalStateException("user account selector is not available");
            }
            AccountRoleCandidateRequest normalized = request == null
                    ? AccountRoleCandidateRequest.EMPTY : request;
            RoleService.AccountRoleBindingScope scope = service().resolveAccountRoleBindingScope(
                    roleId, normalized.targetTenantId());
            return MutationTenantScopeExecutor.forAuthoritativeTenantScope(scope.tenantId(),
                    () -> roleAccountCandidateQueryService.query(scope.tenantId(), normalized.keyword(), normalized.pageOrDefault()));
        });
    }

    @PostMapping("/{roleId}/account-grants")
    @CustomActionEndpoint(value = "accountRoleGrants", title = "账号角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    @BusinessMutation
    public String grantAccountRole(@PathVariable String roleId,
                                   @RequestBody AccountRoleGrantRequest request) {
        return roleRecordScope(roleId, () -> {
            RoleService.AccountRoleBindingScope scope = service().resolveAccountRoleBindingScope(
                    roleId, request.targetTenantId());
            RoleService.RoleGrantMutationResult result = MutationTenantScopeExecutor.forAuthoritativeTenantScope(
                    scope.tenantId(), () -> service().grantAccountRoleResult(
                            roleId, request.userId(), request.targetTenantId(),
                            RoleGrantTerms.requested(request.expiresAt(), request.permanent(), request.reason())));
            reportAccountRoleGranted(result.changed());
            return result.grantId();
        });
    }

    @PostMapping("/{roleId}/account-grants/{grantId}/delete")
    @CustomActionEndpoint(value = "accountRoleGrants", title = "账号角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    @BusinessMutation
    public int deleteAccountRoleGrant(@PathVariable String roleId,
                                      @PathVariable String grantId,
                                      @RequestParam Integer grantVersion,
                                      @RequestParam(required = false) String targetTenantId) {
        return roleRecordScope(roleId, () -> {
            RoleService.AccountRoleBindingScope scope = service().resolveAccountRoleBindingScope(
                    roleId, targetTenantId);
            int count = MutationTenantScopeExecutor.forAuthoritativeTenantScope(scope.tenantId(),
                    () -> service().deleteAccountRoleGrant(roleId, grantId, targetTenantId, grantVersion));
            reportAccountRoleRevoked(count > 0);
            return count;
        });
    }

    @GetMapping("/{roleId}/employment-grants")
    @CustomActionEndpoint(value = "employmentRoleGrants", title = "任职角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public List<EmploymentRoleGrant> employmentRoleGrants(@PathVariable String roleId,
            @RequestParam(required = false) String targetTenantId) {
        return roleReadScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.EMPLOYMENT, targetTenantId,
                () -> service().employmentRoleGrants(roleId)));
    }

    @PostMapping("/{roleId}/employment-selector/query")
    @CustomActionEndpoint(value = "employmentRoleGrants", title = "任职角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public WebPageResponse<EmployeeEmploymentReadService.EmployeeEmploymentView> employmentSelector(
            @PathVariable String roleId, @RequestParam(required = false) String targetTenantId,
            @RequestBody(required = false) EmploymentSelectorRequest request) {
        return roleReadScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.EMPLOYMENT, targetTenantId, () -> {
            if (employeeEmploymentReadService == null) throw new IllegalStateException("employment selector is not available");
            EmploymentSelectorRequest normalized = request == null ? EmploymentSelectorRequest.EMPTY : request;
            WebPageRequest page = normalized.pageOrDefault();
            PageResult<EmployeeEmploymentReadService.EmployeeEmploymentView> result = employeeEmploymentReadService.page(
                    new EmployeeEmploymentReadService.Query(null, normalized.organizationId(), normalized.departmentId(),
                            normalized.enabledOnly(), PageRequest.of(page.pageNum(), page.pageSize())),
                    service().memberScope().positions(Criteria.of(), "id"));
            return new WebPageResponse<>(result.getRecords(),
                    result.getTotal(), result.getPageNum(), result.getPageSize(), result.getPages(),
                    result.isTotalKnown(), null);
        }));
    }

    @PostMapping("/{roleId}/employment-grants")
    @CustomActionEndpoint(value = "employmentRoleGrants", title = "任职角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    @BusinessMutation
    public String grantEmploymentRole(@PathVariable String roleId,
            @RequestParam(required = false) String targetTenantId, @RequestBody EmploymentRoleGrantRequest request) {
        return roleRecordScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.EMPLOYMENT, targetTenantId, () -> {
            var terms = RoleGrantTerms.requested(request.expiresAt(), request.permanent(), request.reason());
            RoleService.RoleGrantMutationResult result = request.employeeId() == null
                    ? service().grantEmploymentRoleResult(roleId, request.employeePositionId(), terms)
                    : service().grantEmployeeRole(roleId, request.employeeId(), request.employeePositionId(), terms);
            reportEmploymentRoleGranted(result.changed());
            return result.grantId();
        }));
    }

    @PostMapping("/{roleId}/employment-grants/{grantId}/delete")
    @CustomActionEndpoint(value = "employmentRoleGrants", title = "任职角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    @BusinessMutation
    public int deleteEmploymentRoleGrant(@PathVariable String roleId, @PathVariable String grantId,
            @RequestParam Integer grantVersion, @RequestParam(required = false) String targetTenantId) {
        return roleRecordScope(roleId, () -> inMembershipTenant(roleId, RoleAssignmentType.EMPLOYMENT, targetTenantId, () -> {
            int count = service().deleteEmploymentRoleGrant(roleId, grantId, grantVersion);
            reportEmploymentRoleRevoked(count > 0);
            return count;
        }));
    }

    private void reportAccountRoleGranted(boolean changed) {
        reportGrantMutation("iam.account-role-grant.granted", "账号角色已授权", changed);
    }

    private void reportAccountRoleRevoked(boolean changed) {
        reportGrantMutation("iam.account-role-grant.revoked", "账号角色授权已撤销", changed);
    }

    private void reportEmploymentRoleGranted(boolean changed) {
        reportGrantMutation("iam.employment-role-grant.granted", "任职角色已授权", changed);
    }

    private void reportEmploymentRoleRevoked(boolean changed) {
        reportGrantMutation("iam.employment-role-grant.revoked", "任职角色授权已撤销", changed);
    }

    private void reportGrantMutation(String code, String text, boolean changed) {
        if (changed) {
            BusinessMutationResultSupport.successCollectionChanged(code, text, RoleService.MODULE_ALIAS);
            return;
        }
        BusinessMutationResultSupport.success(code, text);
    }

    @PostMapping("/grant/{roleId}")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public int grantAction(@PathVariable String roleId,
                                        @RequestBody GrantActionRequest request) {
        return roleRecordScope(roleId, () -> service().grantAction(
                roleId,
                request.moduleAlias(),
                request.actionCode(),
                request.dataScopePolicy(),
                request.tenantScopePolicy(),
                request.scopeCondition(),
                request.referenceFieldId(),
                request.referenceActionCode()
        ));
    }

    @PostMapping("/grant/{roleId}/batch")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public int grantActions(@PathVariable String roleId,
                                         @RequestBody GrantActionsRequest request) {
        return roleRecordScope(roleId, () -> service().grantActions(
                roleId,
                request.actions().stream()
                        .map(GrantActionRequest::toCommand)
                        .toList()
        ));
    }

    @PostMapping("/revoke/{roleId}")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public int revokeAction(@PathVariable String roleId,
                                         @RequestBody RevokeActionRequest request) {
        return roleRecordScope(roleId, () -> service().revokeAction(
                roleId, request.moduleAlias(), request.actionCode()));
    }

    @PostMapping("/revoke/{roleId}/batch")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public int revokeActions(@PathVariable String roleId,
                                          @RequestBody RevokeActionsRequest request) {
        return roleRecordScope(roleId, () -> service().revokeActions(
                roleId,
                request.actions().stream()
                        .map(RevokeActionRequest::toCommand)
                        .toList()
        ));
    }

    @Autowired(required = false)
    void setPermissionExplanationService(RolePermissionExplanationService explanations) {
        this.explanations = explanations;
    }

    @Autowired
    void setRoleWorkspaceService(RoleWorkspaceService workspace) {
        this.workspace = workspace;
    }

    @GetMapping("/{roleId}/permissions")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public RoleWorkspaceService.Workspace permissions(@PathVariable String roleId) {
        return roleReadScope(roleId, () -> workspace.load(roleId));
    }

    @PostMapping("/{roleId}/copy")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    @BusinessMutation
    public String copyRole(@PathVariable String roleId, @RequestBody CopyRequest request) {
        return roleRecordScope(roleId, () -> {
            String id = workspace.copy(roleId, request.title());
            reportGrantMutation("iam.role.copied", "角色已复制", true);
            return id;
        });
    }

    public record CopyRequest(String title) {}

    @GetMapping("/shared")
    @ActionEndpoint(PlatformAction.QUERY)
    public List<RoleWorkspaceService.SharedRole> sharedRoles(@RequestParam String selectionKey) {
        var target = requireRoleScopeSelectionFacade().sharedRoleScope(selectionKey);
        if (target.type() != RoleOwnerScopeType.ORGANIZATION) return List.of();
        return MutationTenantScopeExecutor.forAuthoritativeTenantScope(target.tenantId(), () -> workspace.shared(target.id()));
    }

    @GetMapping("/shared/{organizationId}/{roleId}/overview")
    @ActionEndpoint(PlatformAction.QUERY)
    public RoleWorkspaceService.Workspace sharedOverview(@PathVariable String organizationId, @PathVariable String roleId) {
        var target = requireRoleScopeSelectionFacade().sharedRoleScope("organization:" + organizationId);
        return MutationTenantScopeExecutor.forAuthoritativeTenantScope(target.tenantId(),
                () -> workspace.sharedOverview(target.id(), roleId));
    }

    @PostMapping("/shared/{organizationId}/{roleId}/copy")
    @ActionEndpoint(PlatformAction.CREATE)
    @BusinessMutation
    public String localCopy(@PathVariable String organizationId, @PathVariable String roleId,
                            @RequestBody CopyRequest request) {
        var target = requireRoleScopeSelectionFacade().sharedCopyScope(organizationId);
        String id = MutationTenantScopeExecutor.forAuthoritativeTenantScope(target.tenantId(),
                () -> workspace.localCopy(target.id(), roleId, request.title()));
        reportGrantMutation("iam.role.copied", "角色已复制", true);
        return id;
    }

    @PostMapping("/permissions/explain")
    @CustomActionEndpoint(value = "explainPermissions", title = "解释权限", level = PlatformActionLevel.LIST)
    public RolePermissionExplanation explainPermissions(@RequestBody PermissionExplanationRequest request) {
        if (explanations == null) throw new IllegalStateException("Permission explanation service is unavailable");
        return explanations.explain(request.userId(), request.moduleAlias(), request.actionCode(), request.recordId());
    }

    public record PermissionExplanationRequest(String userId, String moduleAlias, String actionCode, String recordId) {}

    @PostMapping("/permissionMatrix/{roleId}/replace")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    @BusinessMutation
    public int replacePermissionMatrix(@PathVariable String roleId,
                                       @RequestBody PermissionMatrixReplaceRequest request) {
        return roleRecordScope(roleId, () -> {
            var commands = request.actions().stream().map(PermissionMatrixActionRequest::toCommand).toList();
            int changed = service().replacePermissionActions(roleId, commands, request.defaults(), request.version());
            reportGrantMutation("iam.role.permission-matrix.changed", "角色授权已保存", changed > 0);
            return changed;
        });
    }

    @PostMapping("/permissionMatrix/{roleId}")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public RolePermissionMatrix permissionMatrix(@PathVariable String roleId,
                                                 @RequestBody PermissionMatrixRequest request) {
        requireReadableRole(roleId);
        return service().permissionMatrix(roleId, grantableActionResolver.resolve(request.moduleAliases()));
    }

    @GetMapping("/authorizationModules/{roleId}")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public WebListResponse<RoleAuthorizationModule> authorizationModules(@PathVariable String roleId) {
        // Read catalog access is already protected by the record-level custom action. It must not enter the
        // mutation-only tenant scope, which is unavailable for tenant read contexts.
        if (service().select(roleId) == null) {
            throw new IllegalArgumentException("role does not exist: " + roleId);
        }
        if (platformModuleService == null) {
            throw new IllegalStateException("platform module service is not available");
        }
        Role role = service().select(roleId);
        java.util.Set<String> enabledApplications = enabledApplicationsOf(role);
        List<RoleAuthorizationModule> modules = platformModuleService.listVisibleModules()
                .stream()
                .filter(module -> availableForRole(role, enabledApplications, module))
                .map(module -> new RoleAuthorizationModule(module.getId(), module.getTitle(),
                        module.getApplicationAlias(), module.getParentId()))
                .toList();
        return new WebListResponse<>(modules);
    }

    private java.util.Set<String> enabledApplicationsOf(Role role) {
        if (role == null || role.getTenantId() == null || role.getTenantId().isBlank()
                || tenantApplicationService == null) {
            return java.util.Set.of();
        }
        return java.util.Set.copyOf(tenantApplicationService.availableApplicationAliases(role.getTenantId()));
    }

    private boolean availableForRole(Role role, java.util.Set<String> enabledApplications, PlatformModule module) {
        if (role == null || role.getTenantId() == null || role.getTenantId().isBlank()) {
            return true;
        }
        return enabledApplications.contains(module.getApplicationAlias());
    }

    @GetMapping("/dataScopePolicyCatalog/{roleId}")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public RoleDataScopePolicyCatalog dataScopePolicyCatalog(@PathVariable String roleId,
                                                             @RequestParam(required = false) String moduleAlias) {
        requireReadableRole(roleId);
        return service().dataScopePolicyCatalog(roleId, moduleAlias);
    }

    @GetMapping("/menuMatrix/{roleId}/{schemeId}")
    @CustomActionEndpoint(value = "rolePermissions", title = "角色授权",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "roleId")
    public WebListResponse<RoleMenuNode> menuMatrix(@PathVariable String roleId,
                                                    @PathVariable String schemeId) {
        return roleReadScope(roleId, () -> {
            if (menuService == null) {
                throw new IllegalStateException("menu service is not available");
            }
            List<Menu> roots = menuService.rootMenus(schemeId);
            Map<String, Boolean> grantedByModule = menuGrantState(roleId, roots);
            return new WebListResponse<>(roots.stream()
                    .map(menu -> roleMenuNode(menu, grantedByModule))
                    .toList());
        });
    }

    public record AccountRoleGrantRequest(
            String userId, String targetTenantId, String expiresAt, Boolean permanent, String reason
    ) {
    }

    public record AccountRoleCandidateRequest(String targetTenantId, String keyword, WebPageRequest page) {
        static final AccountRoleCandidateRequest EMPTY = new AccountRoleCandidateRequest(null, null, null);

        WebPageRequest pageOrDefault() {
            return page == null ? WebPageRequest.DEFAULT : page;
        }
    }

    public record EmploymentRoleGrantRequest(
            String employeeId, String employeePositionId, String expiresAt, Boolean permanent, String reason
    ) {
    }

    public record EmploymentSelectorRequest(String organizationId, String departmentId, Boolean enabledOnly,
                                            WebPageRequest page) {
        static final EmploymentSelectorRequest EMPTY = new EmploymentSelectorRequest(null, null, Boolean.TRUE,
                null);

        WebPageRequest pageOrDefault() {
            return page == null ? WebPageRequest.DEFAULT : page;
        }
    }

    public record GrantActionRequest(
            String moduleAlias,
            String actionCode,
            DataScopePolicy dataScopePolicy,
            TenantScopePolicy tenantScopePolicy,
            String scopeCondition,
            String referenceFieldId,
            String referenceActionCode
    ) {
        RoleService.ActionGrantCommand toCommand() {
            return new RoleService.ActionGrantCommand(
                    moduleAlias,
                    actionCode,
                    dataScopePolicy,
                    tenantScopePolicy,
                    scopeCondition,
                    referenceFieldId,
                    referenceActionCode
            );
        }
    }

    public record GrantActionsRequest(List<GrantActionRequest> actions) {
        public GrantActionsRequest {
            actions = actions == null ? List.of() : List.copyOf(actions);
        }
    }

    public record RevokeActionRequest(
            String moduleAlias,
            String actionCode
    ) {
        RoleService.ActionRevokeCommand toCommand() {
            return new RoleService.ActionRevokeCommand(moduleAlias, actionCode);
        }
    }

    public record RevokeActionsRequest(List<RevokeActionRequest> actions) {
        public RevokeActionsRequest {
            actions = actions == null ? List.of() : List.copyOf(actions);
        }
    }

    public record PermissionMatrixActionRequest(
            String moduleAlias,
            String actionCode,
            boolean granted,
            DataScopePolicy dataScopePolicy,
            TenantScopePolicy tenantScopePolicy,
            String scopeCondition,
            String referenceFieldId,
            String referenceActionCode
    ) {
        RoleService.PermissionActionCommand toCommand() {
            return new RoleService.PermissionActionCommand(
                    moduleAlias,
                    actionCode,
                    granted,
                    dataScopePolicy,
                    tenantScopePolicy,
                    scopeCondition,
                    referenceFieldId,
                    referenceActionCode
            );
        }
    }

    public record PermissionMatrixReplaceRequest(List<PermissionMatrixActionRequest> actions,
                                                 RoleScopeDefaults defaults, Integer version) {
        public PermissionMatrixReplaceRequest {
            actions = actions == null ? List.of() : List.copyOf(actions);
        }
    }

    public record PermissionMatrixRequest(List<String> moduleAliases) {
    }

    public record RoleAuthorizationModule(String moduleAlias, String title, String applicationAlias, String parentId) {
    }

    public record RoleMenuNode(
            Menu menu,
            boolean granted,
            List<RoleMenuNode> children
    ) {
        public RoleMenuNode {
            children = children == null ? List.of() : List.copyOf(children);
        }
    }

    private Map<String, Boolean> menuGrantState(String roleId, List<Menu> roots) {
        List<String> moduleAliases = flattenMenus(roots).stream()
                .filter(this::isModuleEntryMenu)
                .map(Menu::getModuleAlias)
                .distinct()
                .toList();
        if (moduleAliases.isEmpty()) {
            service().permissionMatrix(roleId, List.of());
            return Map.of();
        }
        RolePermissionMatrix matrix = service().permissionMatrix(roleId, moduleAliases.stream()
                .map(moduleAlias -> GrantableAction.ofPlatformDefaults(moduleAlias, PlatformAction.MENU))
                .toList());
        return matrix.modules().stream()
                .flatMap(module -> module.actions().stream())
                .collect(Collectors.toMap(
                        RolePermissionAction::moduleAlias,
                        RolePermissionAction::granted,
                        (left, right) -> left || right,
                        LinkedHashMap::new
                ));
    }

    private RoleMenuNode roleMenuNode(Menu menu, Map<String, Boolean> grantedByModule) {
        boolean granted = isModuleEntryMenu(menu)
                && Boolean.TRUE.equals(grantedByModule.get(menu.getModuleAlias()));
        return new RoleMenuNode(
                menu,
                granted,
                menuService.children(menu.getSchemeId(), menu.getId()).stream()
                        .map(child -> roleMenuNode(child, grantedByModule))
                        .toList()
        );
    }

    private boolean isModuleEntryMenu(Menu menu) {
        return menu.getModuleAlias() != null
                && !menu.getModuleAlias().isBlank();
    }

    private Optional<String> tenantIdForRole(Role role) {
        if (role == null || role.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM) {
            return Optional.empty();
        }
        return Optional.of(Preconditions.requireText(role.getTenantId(),
                "tenantId is required for tenant or organization role mutation"));
    }

    private <T> T roleRecordScope(String roleId, Supplier<T> action) {
        return MutationTenantScopeExecutor.forExistingRecord(this, roleId, action);
    }

    private <T> T roleReadScope(String roleId, Supplier<T> action) {
        requireReadableRole(roleId);
        return action.get();
    }

    private void requireReadableRole(String roleId) {
        if (service().select(roleId) == null) {
            throw new IllegalArgumentException("role does not exist: " + roleId);
        }
    }

    private RoleScopeSelectionFacade requireRoleScopeSelectionFacade() {
        if (roleScopeSelectionFacade == null) {
            throw new IllegalStateException("role scope selection is not available");
        }
        return roleScopeSelectionFacade;
    }

    private List<Menu> flattenMenus(List<Menu> menus) {
        if (menus == null || menus.isEmpty()) {
            return List.of();
        }
        return menus.stream()
                .flatMap(menu -> java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(menu),
                        flattenMenus(menuService.children(menu.getSchemeId(), menu.getId())).stream()
                ))
                .toList();
    }
}
