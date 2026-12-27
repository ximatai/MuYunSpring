package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.spring.ability.action.BusinessExceptions;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.i18n.TextResolver;
import net.ximatai.muyun.spring.platform.application.ApplicationService;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The role editor and the account inspector use the same published, tenant-specific permission catalogue. */
@Service
public class RoleWorkspaceService {
    private final ApplicationService applicationDirectory;
    private final TextResolver texts;
    private final RoleService roles;
    private final RoleGrantableActionResolver directory;
    private final PlatformModuleService modules;
    private final TenantApplicationService applications;
    private final RoleAdministrationAccess access;
    private final RoleMemberDirectory members;

    public RoleWorkspaceService(RoleService roles, RoleGrantableActionResolver directory,
                                PlatformModuleService modules, TenantApplicationService applications,
                                RoleAdministrationAccess access, RoleMemberDirectory members,
                                ApplicationService applicationDirectory, TextResolver texts) {
        this.applicationDirectory = Objects.requireNonNull(applicationDirectory);
        this.texts = Objects.requireNonNull(texts);
        this.roles = Objects.requireNonNull(roles);
        this.directory = Objects.requireNonNull(directory);
        this.modules = Objects.requireNonNull(modules);
        this.applications = Objects.requireNonNull(applications);
        this.access = Objects.requireNonNull(access);
        this.members = Objects.requireNonNull(members);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Workspace load(String roleId) {
        Role role = roles.requireEnabledRole(roleId);
        Catalogue catalogue = catalogue(role.getTenantId());
        if (role.getRoleKind() == RoleKind.GROUP) {
            var members = roles.parseRoleIds(role.getMemberRoleIds()).stream()
                    .map(roles::selectGrantedRole).filter(Objects::nonNull)
                    .filter(member -> member.getRoleKind() == RoleKind.STANDARD
                            && member.getAssignmentType() == RoleAssignmentType.EMPLOYMENT
                            && Boolean.TRUE.equals(member.getEnabled())).toList();
            return new Workspace(roleId, role.getVersion(), null, catalogue.modules(), null, null,
                    configuration(members, catalogue), Map.of());
        }
        return new Workspace(roleId, role.getVersion(), RoleScopeDefaults.of(role), catalogue.modules(),
                roles.permissionMatrix(roleId, catalogue.permissions()), roles.dataScopePolicyCatalog(roleId, null),
                List.of(), restrictions(role.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION ? role.getOwnerScopeId() : null, catalogue));
    }

    private Map<String, String> restrictions(String organizationId, Catalogue catalogue) {
        return roles.restrictionsForOwner(organizationId, catalogue.modules().stream().map(Module::moduleAlias).collect(Collectors.toSet()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Workspace sharedOverview(String organizationId, String roleId) {
        roles.requireOrganizationScope(organizationId, roles.standardActionPolicy(PlatformAction.VIEW));
        if (!roles.sharedRoleIds(Set.of(organizationId)).contains(roleId)) throw RoleAdministrationPolicy.denied();
        var role = roles.requireEnabledRole(roleId);
        var catalogue = catalogue(role.getTenantId());
        return new Workspace(roleId, role.getVersion(), null, catalogue.modules(), null, null,
                configuration(List.of(role), catalogue), restrictions(organizationId, catalogue));
    }

    public record SharedRole(String targetOrganizationId, String id, String title, String description, Integer version, String ownerScopeId,
                             RoleOwnerScopeType ownerScopeType, RoleSharePolicy sharePolicy,
                             RoleKind roleKind, RoleAssignmentType assignmentType, String ownerTitle) {}

    @Transactional(readOnly = true)
    public List<SharedRole> shared(String organizationId) {
        roles.requireOrganizationScope(organizationId, roles.standardActionPolicy(PlatformAction.VIEW));
        var ids = roles.sharedRoleIds(Set.of(organizationId));
        if (ids.isEmpty()) return List.of();
        var titles = new LinkedHashMap<String, String>();
        return roles.listRaw(Criteria.of().in("id", List.copyOf(ids)), net.ximatai.muyun.spring.ability.PageRequests.all())
                .stream().map(role -> new SharedRole(organizationId, role.getId(), role.getTitle(), role.getDescription(), role.getVersion(),
                        role.getOwnerScopeId(), role.getOwnerScopeType(), role.getSharePolicy(), role.getRoleKind(),
                        role.getAssignmentType(), role.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION
                        ? titles.computeIfAbsent(role.getOwnerScopeId(), roles::organizationTitle) : null)).toList();
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public String localCopy(String organizationId, String roleId, String title) {
        var policy = access.authorizeRoleAction("rolePermissions", Set.of());
        roles.requireOrganizationScope(organizationId, policy);
        if (!roles.sharedRoleIds(Set.of(organizationId)).contains(roleId)) throw RoleAdministrationPolicy.denied();
        return copyDefinition(roleId, title, organizationId);
    }

    /** Copy a definition in the same ownership boundary. Never copy assignments, group links or managed flags. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public String copy(String roleId, String title) {
        return copyDefinition(roleId, title, null);
    }

    private String copyDefinition(String roleId, String title, String organizationId) {
        access.authorizeRoleAction(PlatformAction.CREATE.code(), Set.of());
        Role source = roles.requireEnabledRole(roleId);
        if (source.getRoleKind() != RoleKind.STANDARD || Boolean.TRUE.equals(source.getSystemManaged())) {
            throw new PlatformAccessDeniedException("Only editable standard roles can be copied");
        }
        // Inserting a new role would otherwise turn missing source scopes into OWNER grants.
        RoleScopeDefaults.of(source).requireComplete();
        Catalogue catalogue = catalogue(source.getTenantId());
        var byKey = catalogue.byKey();
        var commands = new ArrayList<RoleService.PermissionActionCommand>();
        for (RoleAction grant : roles.configuredActions(List.of(source))) {
            var declaration = byKey.get(GrantableAction.permissionKey(grant.getModuleAlias(), grant.getActionCode()));
            if (declaration == null || (organizationId != null && roles.blockedOrganizations(grant.getModuleAlias()).contains(organizationId))
                    || (declaration.dataAuth() && grant.getDataScopePolicy() == null)) {
                throw BusinessExceptions.warningText("iam.role.copy-unavailable",
                        TextReference.code("iam.role.copy-unavailable", "原角色含已停用或不可用的权限，无法完整复制"));
            }
            commands.add(new RoleService.PermissionActionCommand(grant.getModuleAlias(), declaration.actionCode(), true,
                    grant.getDataScopePolicy(), grant.getTenantScopePolicy(), grant.getScopeCondition(),
                    grant.getReferenceFieldId(), grant.getReferenceActionCode()));
        }
        Role target = new Role();
        target.setTitle(Preconditions.requireText(title, "title"));
        target.setAssignmentType(source.getAssignmentType());
        target.setOwnerScopeType(organizationId == null ? source.getOwnerScopeType() : RoleOwnerScopeType.ORGANIZATION);
        target.setOwnerScopeId(organizationId == null ? source.getOwnerScopeId() : organizationId);
        target.setSharePolicy(organizationId == null ? source.getSharePolicy() : RoleSharePolicy.PRIVATE);
        target.setDefaultReadScope(source.getDefaultReadScope());
        target.setDefaultUpdateScope(source.getDefaultUpdateScope());
        target.setDefaultDeleteScope(source.getDefaultDeleteScope());
        target.setDescription(source.getDescription());
        target.setEnabled(true);
        return roles.insertCopy(target, commands);
    }

    /** Positive role facts are deliberately distinct from an execution decision for a particular action or record. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Overview overview(String userId) {
        String tenant = access.requireAdministrator();
        var account = access.requireTarget(tenant, userId);
        var sources = roles.effectiveRoleGrants(account.userId());
        var definitions = new LinkedHashMap<String, Role>();
        for (var source : sources) {
            definitions.computeIfAbsent(source.roleId(), roles::selectGrantedRole);
            if (source.groupRoleId() != null) definitions.computeIfAbsent(source.groupRoleId(), roles::selectGrantedRole);
        }
        Catalogue catalogue = catalogue(tenant);
        var effective = List.copyOf(definitions.values());
        return new Overview(account.userId(), account.username(), roles.hasTenantAdministratorAccess(account.userId(), tenant),
                catalogue.modules(), catalogue.published(), sources,
                members.positionTitles(sources.stream().map(EffectiveRoleGrant::employeePositionId).filter(Objects::nonNull)
                        .collect(Collectors.toSet())), configuration(effective, catalogue), members.roleOrigins(effective));
    }

    private List<Definition> configuration(List<Role> definitions, Catalogue catalogue) {
        var byKey = catalogue.byKey();
        var byRole = roles.configuredActions(definitions).stream().collect(Collectors.groupingBy(RoleAction::getRoleId));
        return definitions.stream().map(role -> {
            var rows = new ArrayList<RolePermissionAction>();
            for (RoleAction grant : byRole.getOrDefault(role.getId(), List.of())) {
                var action = byKey.get(GrantableAction.permissionKey(grant.getModuleAlias(), grant.getActionCode()));
                if (action != null) rows.add(RolePermissionAction.of(action, grant));
            }
            return new Definition(role.getId(), role.getTitle(), role.getRoleKind(), RoleScopeDefaults.of(role), rows);
        }).toList();
    }

    private Catalogue catalogue(String tenantId) {
        var opened = tenantId == null ? Set.<String>of() : Set.copyOf(applications.availableApplicationAliases(tenantId));
        var visible = modules.listVisibleModules(tenantId).stream()
                .filter(module -> tenantId == null || opened.contains(module.getApplicationAlias())).toList();
        var published = directory.publishedActions(visible, texts);
        var permissions = RoleGrantableActionResolver.editablePermissions(published);
        var aliases = published.stream().map(GrantableAction::moduleAlias).collect(Collectors.toSet());
        var editable = visible.stream().filter(module -> aliases.contains(module.getAlias())).toList();
        if (editable.isEmpty()) return new Catalogue(List.of(), permissions, published);
        var appIds = editable.stream().map(PlatformModule::getApplicationAlias).distinct().toList();
        var titles = new LinkedHashMap<String, TextReference>();
        for (var app : applicationDirectory.list(Criteria.of().in("id", appIds))) {
            var title = applicationDirectory.recordTextSources(app).get("title");
            if (title != null) titles.put(app.getId(), title);
        }
        var sources = new ArrayList<>(titles.values());
        editable.stream().map(PlatformModule::titleSource).filter(Objects::nonNull).forEach(sources::add);
        var resolver = texts.prepare(sources);
        return new Catalogue(editable.stream().map(module -> {
            var app = module.getApplicationAlias();
            var title = module.titleSource();
            return new Module(module.getAlias(), title == null ? module.getTitle() : resolver.resolve(title, Map.of()).text(),
                    app, titles.containsKey(app) ? resolver.resolve(titles.get(app), Map.of()).text() : app,
                    module.getParentId());
        }).toList(), permissions, published);
    }

    private record Catalogue(List<Module> modules, List<GrantableAction> permissions, List<GrantableAction> published) {
        Map<String, GrantableAction> byKey() {
            return permissions.stream().collect(Collectors.toMap(GrantableAction::permissionKey, Function.identity()));
        }
    }

    public record Module(String moduleAlias, String title, String applicationAlias,
                         String applicationTitle, String parentId) {}

    public record Workspace(String roleId, Integer version, RoleScopeDefaults defaults, List<Module> modules,
                            RolePermissionMatrix matrix, RoleDataScopePolicyCatalog catalog,
                            List<Definition> memberPermissions, Map<String, String> restrictedAt) {}

    public record Definition(String id, String title, RoleKind roleKind, RoleScopeDefaults defaults,
                             List<RolePermissionAction> actions) {}

    public record Overview(String userId, String username, boolean tenantAdministrator, List<Module> modules,
                           List<GrantableAction> actions, List<EffectiveRoleGrant> sources,
                           Map<String, RoleMemberDirectory.PositionTitle> positions, List<Definition> roles,
                           Map<String, RoleMemberDirectory.RoleOrigin> roleOrigins) {}
}
