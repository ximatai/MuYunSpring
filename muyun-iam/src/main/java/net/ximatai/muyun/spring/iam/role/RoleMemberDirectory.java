package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.query.QueryLikePattern;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccount;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccountService;
import net.ximatai.muyun.spring.iam.employee.EmployeePosition;
import net.ximatai.muyun.spring.iam.employee.EmployeePositionService;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Resolve only the identity and employment captions needed for a membership decision, in batches. */
@Service
public class RoleMemberDirectory {
    private final OrganizationService organizations;
    private final EmployeeService employees;
    private final EmployeePositionService positions;
    private final EmployeeAccountService links;
    private final UserAccountService accounts;
    private final RoleAdministrationAccess access;

    public RoleMemberDirectory(EmployeeService employees, EmployeePositionService positions,
                               EmployeeAccountService links, UserAccountService accounts, RoleAdministrationAccess access,
                               OrganizationService organizations) {
        this.organizations = organizations;
        this.access = access;
        this.employees = employees;
        this.positions = positions;
        this.links = links;
        this.accounts = accounts;
    }

    /** The account inspector is an administrator list action with a minimal, explicitly tenant-scoped result. */
    public PageResult<Account> inspectionAccounts(String keyword, PageRequest page) {
        String tenant = access.requireAdministrator();
        Criteria criteria = Criteria.of().eq("tenantId", tenant).eq("enabled", true);
        if (keyword != null && !keyword.isBlank()) {
            criteria.like("username", QueryLikePattern.containsLiteral(keyword.trim()));
        }
        var users = accounts.pageQuery(criteria, page, Sort.asc("username"), Sort.asc("id"));
        return PageResult.of(users.getRecords().stream().map(user -> new Account(user.getId(), user.getUsername()))
                .toList(), users.getTotal(), page);
    }

    public record Account(String id, String username) {}

    /** Role ownership is independent of the job receiving the grant. Organization codes distinguish namesakes. */
    Map<String, RoleOrigin> roleOrigins(Collection<Role> roles) {
        var ids = roles.stream().filter(role -> role.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION)
                .map(Role::getOwnerScopeId).filter(Objects::nonNull).distinct().toList();
        Map<String, Organization> owners = ids.isEmpty() ? Map.of()
                : byId(organizations.list(Criteria.of().in("id", ids)));
        var result = new LinkedHashMap<String, RoleOrigin>();
        for (var role : roles) {
            var owner = role.getOwnerScopeType() == RoleOwnerScopeType.ORGANIZATION
                    ? owners.get(role.getOwnerScopeId()) : null;
            result.put(role.getId(), new RoleOrigin(role.getOwnerScopeType(), role.getAssignmentType(), role.getOwnerScopeKey(),
                    owner == null ? null : owner.getTitle(), owner == null ? null : owner.getCode()));
        }
        return result;
    }

    public record RoleOrigin(RoleOwnerScopeType ownerScopeType, RoleAssignmentType assignmentType,
                             String selectionKey, String organizationTitle, String organizationCode) {}

    /** Page people, never positions. A page boundary must not hide a second eligible position. */
    public PageResult<Person> people(String keyword, PageRequest page) {
        var scope = RoleMemberScope.current(organizations);
        Criteria criteria = scope.people(Criteria.of().eq("enabled", true));
        if (keyword != null && !keyword.isBlank()) {
            String search = QueryLikePattern.containsLiteral(keyword.trim());
            criteria.andGroup(Criteria.of().orGroup(Criteria.of().like("title", search).getRoot())
                    .orGroup(Criteria.of().like("employeeNo", search).getRoot()).getRoot());
        }
        var people = employees.pageQuery(criteria, page, Sort.asc("title"), Sort.asc("id"));
        var byId = byId(people.getRecords());
        if (byId.isEmpty()) return PageResult.of(List.of(), people.getTotal(), page);
        var active = positions.list(scope.people(Criteria.of().in("employeeId", List.copyOf(byId.keySet()))
                        .eq("enabled", true))).stream()
                .filter(EmployeePosition::activeForAuthorization).toList();
        var choices = employmentSubjects(active, byId).values().stream().collect(Collectors.groupingBy(Subject::employeeId));
        return PageResult.of(people.getRecords().stream().map(employee -> new Person(employee.getId(), employee.getTitle(),
                employee.getEmployeeNo(), choices.getOrDefault(employee.getId(), List.of()))).toList(), people.getTotal(), page);
    }

    Map<String, Subject> accounts(Set<String> ids) {
        if (ids.isEmpty()) return Map.of();
        var users = accounts.list(Criteria.of().in("id", List.copyOf(ids)));
        var bindings = links.accountsOfUsers(ids).stream()
                .collect(Collectors.toMap(EmployeeAccount::getUserId, EmployeeAccount::getEmployeeId, (left, right) -> left));
        var people = employees(bindings.values());
        var result = new LinkedHashMap<String, Subject>();
        for (var user : users) {
            var employee = people.get(bindings.get(user.getId()));
            result.put(user.getId(), subject(user.getId(), user, employee, null));
        }
        return result;
    }

    /** Only labels for the target account's effective positions, without following any other account links. */
    Map<String, PositionTitle> positionTitles(Set<String> ids) {
        if (ids.isEmpty()) return Map.of();
        return positions.list(Criteria.of().in("id", List.copyOf(ids))).stream()
                .collect(Collectors.toMap(EmployeePosition::getId, item -> new PositionTitle(
                        item.getOrganizationTitle(), item.getDepartmentTitle(), item.getPositionTitle())));
    }

    public record PositionTitle(String organizationTitle, String departmentTitle, String positionTitle) {}

    Map<String, Subject> positions(Set<String> ids) {
        if (ids.isEmpty()) return Map.of();
        var rows = positions.list(Criteria.of().in("id", List.copyOf(ids)));
        return employmentSubjects(rows, employees(rows.stream().map(EmployeePosition::getEmployeeId).distinct().toList()));
    }

    List<Subject> positionsForEmployee(Employee employee) {
        return List.copyOf(employmentSubjects(positions.positions(employee.getId()),
                Map.of(employee.getId(), employee)).values());
    }

    private Map<String, Employee> employees(Collection<String> ids) {
        return ids.isEmpty() ? new LinkedHashMap<>() : byId(employees.list(Criteria.of().in("id", List.copyOf(ids))));
    }

    private Map<String, Subject> employmentSubjects(List<EmployeePosition> rows, Map<String, Employee> people) {
        if (rows.isEmpty() || people.isEmpty()) return Map.of();
        var bindings = links.list(Criteria.of().in("employeeId", List.copyOf(people.keySet()))).stream()
                .collect(Collectors.toMap(EmployeeAccount::getEmployeeId, EmployeeAccount::getUserId, (left, right) -> left));
        var users = bindings.isEmpty() ? new LinkedHashMap<String, UserAccount>()
                : byId(accounts.list(Criteria.of().in("id", List.copyOf(bindings.values()))));
        var result = new LinkedHashMap<String, Subject>();
        for (var row : rows) {
            var employee = people.get(row.getEmployeeId());
            var user = users.get(bindings.get(row.getEmployeeId()));
            result.put(row.getId(), subject(row.getId(), user, employee, row));
        }
        return result;
    }

    private static Subject subject(String id, UserAccount user, Employee employee, EmployeePosition position) {
        boolean accountActive = user != null && Boolean.TRUE.equals(user.getEnabled());
        boolean active = position == null ? accountActive : EmployeePosition.activeForAuthorization(position)
                && employee != null && Boolean.TRUE.equals(employee.getEnabled());
        return new Subject(id, accountActive ? user.getId() : null, user == null ? null : user.getUsername(),
                employee == null ? null : employee.getId(), employee == null ? null : employee.getEmployeeNo(),
                employee == null ? null : employee.getTitle(),
                position == null ? null : position.getOrganizationTitle(),
                position == null ? null : position.getDepartmentTitle(),
                position == null ? null : position.getPositionTitle(), active);
    }

    private static <T extends EntityContract> Map<String, T> byId(List<T> items) {
        return items.stream().collect(Collectors.toMap(EntityContract::getId, Function.identity(),
                (left, right) -> left, LinkedHashMap::new));
    }

    public record Person(String id, String title, String employeeNo, List<Subject> positions) {}

    public record Subject(String id, String userId, String username, String employeeId, String employeeNo,
                          String employeeTitle, String organizationTitle, String departmentTitle,
                          String positionTitle, boolean active) {
        static Subject unavailable(String id) {
            return new Subject(id, null, null, null, null, null, null, null, null, false);
        }
    }
}
