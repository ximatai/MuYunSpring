package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.ability.action.BusinessExceptions;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccountService;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.role.RoleMemberDirectory.Subject;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Membership is edited as explicit additions, term changes and removals, never by replacing a filtered list. */
@Service
public class RoleMembershipService {
    private final RoleService roles;
    private final RoleMemberDirectory directory;
    private final RoleAdministrationAccess access;
    private final UserAccountService accounts;
    private final EmployeeService employees;
    private final EmployeeAccountService links;
    private final ActiveTenantVerifier tenants;

    public RoleMembershipService(RoleService roles, RoleMemberDirectory directory, RoleAdministrationAccess access,
                                 UserAccountService accounts,
                                 EmployeeService employees, EmployeeAccountService links, ActiveTenantVerifier tenants) {
        this.roles = roles;
        this.directory = directory;
        this.access = access;
        this.accounts = accounts;
        this.employees = employees;
        this.links = links;
        this.tenants = tenants;
    }

    /** Resolve the tenant before entering a tenant-scoped transaction, including a platform-shared definition. */
    public String tenant(String roleId, RoleAssignmentType type, String targetTenantId) {
        Role role = roles.requireBindableRole(roleId);
        if (role.getAssignmentType() != type) throw invalid();
        if (type == RoleAssignmentType.ACCOUNT) {
            return roles.resolveAccountRoleBindingScope(roleId, targetTenantId).tenantId();
        }
        String tenant = role.getTenantId();
        if (role.getOwnerScopeType() == RoleOwnerScopeType.PLATFORM) {
            if (role.getSharePolicy() != RoleSharePolicy.PLATFORM) throw invalid();
            tenant = Preconditions.requireText(targetTenantId, "targetTenantId");
        }
        tenants.verifyActiveTenant(Preconditions.requireText(tenant, "tenantId"));
        return tenant;
    }

    @Transactional(readOnly = true)
    public List<Assignment> roster(String roleId, RoleAssignmentType type) {
        var role = scoped(roleId, type);
        Instant now = RoleGrantTime.now();
        if (type == RoleAssignmentType.ACCOUNT) {
            var grants = roles.accountRoleGrants(roleId, currentTenant());
            var subjects = directory.accounts(grants.stream().map(AccountRoleGrant::getUserId).collect(Collectors.toSet()));
            return grants.stream().map(grant -> assignment(role, subject(subjects, grant.getUserId()),
                    grant, null, now)).toList();
        }
        var sources = employmentSources(role);
        var grants = roles.employmentGrantsForRoles(sources.keySet());
        var subjects = directory.positions(grants.stream().map(EmploymentRoleGrant::getEmployeePositionId)
                .collect(Collectors.toSet()));
        return grants.stream().map(grant -> assignment(role, subject(subjects, grant.getEmployeePositionId()),
                grant, roleId.equals(grant.getRoleId()) ? null : sources.get(grant.getRoleId()), now)).toList();
    }

    /** Count assignment records without reading linked identities or treating them as distinct people. */
    @Transactional(readOnly = true)
    public long assignmentCount(String roleId, RoleAssignmentType type) {
        Role role = scoped(roleId, type);
        return type == RoleAssignmentType.ACCOUNT
                ? roles.accountGrantCount(roleId, currentTenant())
                : roles.employmentGrantCount(employmentSources(role).keySet());
    }

    private Map<String, Role> employmentSources(Role role) {
        String roleId = role.getId();
        var groups = new LinkedHashMap<String, Role>();
        if (role.getRoleKind() != RoleKind.GROUP) {
            for (var group : roles.employmentGroupsFor(role)) groups.put(group.getId(), group);
        }
        groups.put(roleId, role);
        return groups;
    }

    @Transactional
    public int changeRoster(String roleId, RoleAssignmentType type, Changes request) {
        // Validate the draft against the definition that will actually be assigned.
        roles.administration().lock(roleId);
        var role = scoped(roleId, type);
        if (Boolean.TRUE.equals(role.getSystemManaged()) || request == null) throw invalid();
        if (!Objects.equals(request.version(), role.getVersion())) {
            throw new OptimisticLockException("角色已变更，请刷新后重试");
        }
        var entries = validate(request);
        if (entries.stream().anyMatch(change -> !roleId.equals(change.roleId()))) throw invalid();
        return apply(type, entries, () -> roster(roleId, type));
    }

    /** An account page edits account grants. An employee page edits a position of that employee only. */
    @Transactional(readOnly = true)
    public PersonRoles forPerson(String personId, RoleAssignmentType type) {
        String tenant = access.requireAdministrator();
        String id = Preconditions.requireText(personId, "personId");
        String userId;
        String employeeId;
        if (type == RoleAssignmentType.ACCOUNT) {
            userId = id;
            employeeId = links.employeeIdOfUser(id);
        } else {
            employeeId = id;
            var binding = links.accountOfEmployee(employeeId);
            userId = binding == null ? null : binding.getUserId();
        }
        var account = userId == null ? null : accounts.select(userId);
        var employee = employeeId == null ? null : employees.select(employeeId);
        if (type == RoleAssignmentType.ACCOUNT && account == null || type == RoleAssignmentType.EMPLOYMENT && employee == null
                || account != null && !tenant.equals(account.getTenantId())
                || employee != null && !tenant.equals(employee.getTenantId())) throw invalid();

        var available = roles.list(Criteria.of().eq("enabled", true)).stream()
                .filter(role -> tenant.equals(role.getTenantId()))
                .collect(Collectors.toMap(Role::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        var candidates = available.values().stream().filter(role -> role.getAssignmentType() == type
                        && !Boolean.TRUE.equals(role.getSystemManaged()))
                .map(role -> new Choice(role.getId(), role.getTitle(), role.getRoleKind(), role.getOwnerScopeType()))
                .toList();
        Instant now = RoleGrantTime.now();
        var assignments = new ArrayList<Assignment>();
        var subjects = new ArrayList<Subject>();
        if (account != null) {
            var target = subject(directory.accounts(Set.of(userId)), userId);
            if (type == RoleAssignmentType.ACCOUNT) subjects.add(target);
            for (var grant : roles.accountRoleGrantsForUser(userId)) {
                var role = available.computeIfAbsent(grant.getRoleId(), roles::selectGrantedRole);
                if (role != null && Boolean.TRUE.equals(role.getEnabled())) {
                    assignments.add(assignment(role, target, grant, null, now));
                }
            }
        }
        if (employee != null) {
            var jobs = directory.positionsForEmployee(employee);
            if (type == RoleAssignmentType.EMPLOYMENT) subjects.addAll(jobs);
            var byId = jobs.stream().collect(Collectors.toMap(Subject::id, Function.identity()));
            for (var grant : roles.employmentGrantsForPositions(byId.keySet())) {
                var role = available.computeIfAbsent(grant.getRoleId(), roles::selectGrantedRole);
                if (role == null || !Boolean.TRUE.equals(role.getEnabled())) continue;
                Subject target = byId.get(grant.getEmployeePositionId());
                assignments.add(assignment(role, target, grant, null, now));
                if (role.getRoleKind() == RoleKind.GROUP) {
                    for (String member : roles.parseRoleIds(role.getMemberRoleIds())) {
                        var included = available.computeIfAbsent(member, roles::selectGrantedRole);
                        if (included != null && included.getRoleKind() == RoleKind.STANDARD
                                && included.getAssignmentType() == RoleAssignmentType.EMPLOYMENT
                                && Boolean.TRUE.equals(included.getEnabled())) {
                            assignments.add(assignment(included, target, grant, role, now));
                        }
                    }
                }
            }
        }
        var displayed = new LinkedHashMap<String, Role>();
        candidates.forEach(choice -> displayed.put(choice.id(), available.get(choice.id())));
        assignments.forEach(row -> displayed.put(row.roleId(), available.get(row.roleId())));
        return new PersonRoles(tenant, account != null && Boolean.TRUE.equals(account.getEnabled()) ? userId : null,
                subjects, candidates, assignments, directory.roleOrigins(displayed.values()));
    }

    @Transactional
    public int changePerson(String personId, RoleAssignmentType type, Changes request) {
        var person = forPerson(personId, type);
        var changes = validate(request);
        var permitted = person.choices().stream().map(Choice::id).collect(Collectors.toSet());
        var subjectIds = person.subjects().stream().map(Subject::id).collect(Collectors.toSet());
        var roleIds = new HashSet<String>();
        for (var change : changes) {
            if (!permitted.contains(change.roleId()) || !subjectIds.contains(change.subjectId())) throw invalid();
            roleIds.add(change.roleId());
        }
        access.authorizeRoleAction(type == RoleAssignmentType.ACCOUNT ? "accountRoleGrants" : "employmentRoleGrants", roleIds);
        return apply(type, changes, person::assignments);
    }

    private List<Change> validate(Changes request) {
        if (request == null || request.changes() == null || request.changes().isEmpty()) throw invalid();
        var keys = new HashSet<Binding>();
        for (var change : request.changes()) {
            if (change == null || change.subjectId() == null || change.subjectId().isBlank()
                    || change.roleId() == null || change.roleId().isBlank()
                    || !keys.add(new Binding(change.roleId(), change.subjectId()))) throw invalid();
            if (change.removeGrantId() != null && (change.updateGrantId() != null || change.expiresAt() != null
                    || change.reason() != null || change.permanent() != null)) throw invalid();
            if (change.updateGrantId() != null && change.expiresAt() == null && !Boolean.TRUE.equals(change.permanent())) {
                throw invalid(); // Removing the deadline must be explicit.
            }
            if ((change.grantId() == null) != (change.grantVersion() == null)
                    || change.grantId() != null && (change.grantId().isBlank() || change.grantVersion() < 0)) throw invalid();
        }
        return request.changes();
    }

    private int apply(RoleAssignmentType type, List<Change> changes,
                      java.util.function.Supplier<List<Assignment>> existing) {
        var checked = changes.stream().filter(change -> change.expectedUserId() != null)
                .map(Change::subjectId).collect(Collectors.toSet());
        if (!checked.isEmpty()) {
            if (type != RoleAssignmentType.EMPLOYMENT) throw invalid();
            var positions = directory.positions(checked);
            for (var change : changes) {
                if (change.expectedUserId() != null &&
                        !change.expectedUserId().equals(subject(positions, change.subjectId()).userId())) {
                    throw new OptimisticLockException("任职关联的账号已变更，请刷新后重试");
                }
            }
        }
        var originals = changes.stream().anyMatch(c -> c.grantId() != null)
                ? existing.get().stream().filter(row -> "manual".equals(row.source()) && row.groupId() == null
                && !row.systemManaged() && row.type() == type)
                .collect(Collectors.toMap(Assignment::grantId, Function.identity()))
                : Map.<String, Assignment>of();
        int changed = 0;
        for (var change : changes) {
            var role = scoped(change.roleId(), type);
            if (Boolean.TRUE.equals(role.getSystemManaged())) throw invalid();
            if (change.grantId() != null) {
                var entry = originals.get(change.grantId());
                if (entry == null || !entry.roleId().equals(change.roleId())
                        || !entry.subject().id().equals(change.subjectId())) throw invalid();
                if (!change.grantVersion().equals(entry.grantVersion())) {
                    throw new OptimisticLockException("授权已变更，请刷新后重试");
                }
                if (change.updateGrantId() != null) {
                    if (!entry.subject().active()) throw invalid();
                    changed += roles.reviseGrant(change.roleId(), type, change.subjectId(), change.updateGrantId(),
                            change.grantVersion(), change.terms());
                } else {
                    changed += type == RoleAssignmentType.ACCOUNT
                            ? roles.deleteAccountRoleGrant(change.roleId(), change.removeGrantId(), currentTenant(), change.grantVersion())
                            : roles.deleteEmploymentRoleGrant(change.roleId(), change.removeGrantId(), change.grantVersion());
                }
            } else {
                var result = type == RoleAssignmentType.ACCOUNT
                        ? roles.grantAccountRoleResult(change.roleId(), change.subjectId(), currentTenant(), change.terms())
                        : roles.grantEmploymentRoleResult(change.roleId(), change.subjectId(), change.terms());
                if (result.changed()) changed++;
            }
        }
        return changed;
    }

    private Role scoped(String roleId, RoleAssignmentType type) {
        var role = roles.requireBindableRole(roleId);
        if (role.getAssignmentType() != type || !currentTenant().equals(tenant(roleId, type, currentTenant()))) throw invalid();
        return role;
    }

    private String currentTenant() {
        return TenantContext.currentTenantId().orElseThrow(() -> new PlatformAccessDeniedException("An active tenant is required"));
    }

    private static Subject subject(Map<String, Subject> subjects, String id) {
        return subjects.getOrDefault(id, Subject.unavailable(id));
    }

    private static Assignment assignment(Role role, Subject subject, RoleGrant grant, Role group, Instant now) {
        String source = grant instanceof EmploymentRoleGrant job ? job.getSource() : "manual";
        return new Assignment(role.getId(), role.getTitle(), role.getAssignmentType(), role.getRoleKind(), subject,
                grant.getId(), source, Boolean.TRUE.equals(role.getSystemManaged()) || group != null && Boolean.TRUE.equals(group.getSystemManaged()),
                group == null ? null : group.getId(), group == null ? null : group.getTitle(),
                grant.getVersion(), grant.getExpiresAt(), grant.getReason(), grant.expiredAt(now));
    }

    private static RuntimeException invalid() {
        return BusinessExceptions.warningText("iam.role.membership-invalid",
                TextReference.code("iam.role.membership-invalid", "角色、成员或授权来源不匹配，请刷新后重试"));
    }

    private record Binding(String roleId, String subjectId) {}
    public record Changes(Integer version, List<Change> changes) {}
    public record Change(String roleId, String subjectId, String removeGrantId, String expectedUserId,
                         String updateGrantId, Integer grantVersion, String expiresAt, Boolean permanent, String reason) {
        String grantId() { return removeGrantId == null ? updateGrantId : removeGrantId; }
        RoleGrantTerms terms() { return RoleGrantTerms.requested(expiresAt, permanent, reason); }
    }
    public record Assignment(String roleId, String roleTitle, RoleAssignmentType type, RoleKind roleKind,
                             Subject subject, String grantId, String source, boolean systemManaged,
                             String groupId, String groupTitle, Integer grantVersion, Instant expiresAt,
                             String reason, boolean expired) {}
    public record Choice(String id, String title, RoleKind roleKind, RoleOwnerScopeType ownerScopeType) {}
    public record PersonRoles(String tenantId, String userId, List<Subject> subjects, List<Choice> choices,
                              List<Assignment> assignments, Map<String, RoleMemberDirectory.RoleOrigin> roleOrigins) {}
}
