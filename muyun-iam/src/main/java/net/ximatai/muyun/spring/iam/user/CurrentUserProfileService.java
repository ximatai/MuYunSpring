package net.ximatai.muyun.spring.iam.user;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.iam.department.Department;
import net.ximatai.muyun.spring.iam.department.DepartmentService;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccountService;
import net.ximatai.muyun.spring.iam.employee.EmployeePosition;
import net.ximatai.muyun.spring.iam.employee.EmployeePositionService;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

@Service
public class CurrentUserProfileService {
    private final EmployeeAccountService employeeAccountService;
    private final EmployeeService employeeService;
    private final EmployeePositionService employeePositionService;
    private final OrganizationService organizationService;
    private final DepartmentService departmentService;

    public CurrentUserProfileService(EmployeeAccountService employeeAccountService,
                                     EmployeeService employeeService,
                                     EmployeePositionService employeePositionService,
                                     OrganizationService organizationService,
                                     DepartmentService departmentService) {
        this.employeeAccountService = employeeAccountService;
        this.employeeService = employeeService;
        this.employeePositionService = employeePositionService;
        this.organizationService = organizationService;
        this.departmentService = departmentService;
    }

    public CurrentUserProfile currentProfile(CurrentUser currentUser) {
        Objects.requireNonNull(currentUser, "currentUser must not be null");
        return new CurrentUserProfile(currentUser.username(), currentUser.timeZone(), employeeProfile(currentUser));
    }

    @Transactional
    public CurrentUserProfile updateCurrentProfile(CurrentUser currentUser, UpdateCurrentUserProfileRequest request) {
        Objects.requireNonNull(currentUser, "currentUser must not be null");
        if (request == null) {
            throw new IllegalArgumentException("profile request must not be null");
        }
        String employeeId = employeeAccountService.employeeIdOfUser(currentUser.userId());
        if (employeeId == null || employeeId.isBlank()) {
            throw new IllegalStateException("current user is not bound to an employee");
        }
        employeeService.updateSelfManagedProfile(employeeId, request.mobile(), request.email(), request.avatarAssetId());
        return currentProfile(currentUser);
    }

    private CurrentUserProfile.EmployeeProfile employeeProfile(CurrentUser currentUser) {
        String employeeId = employeeAccountService.employeeIdOfUser(currentUser.userId());
        if (employeeId == null || employeeId.isBlank()) {
            return null;
        }
        Employee employee = employeeService.select(employeeId);
        String tenantId = currentUser.tenantId();
        if (employee == null || (tenantId != null && !tenantId.equals(employee.getTenantId()))) {
            return null;
        }

        String organizationTitle = employee.getOrganizationTitle();
        String departmentTitle = employee.getDepartmentTitle();
        if (tenantId != null) {
            // The user's own assignment names are part of their self-service profile.
            // Reference projections use the caller's organization and department data scope.
            Organization organization = organizationService.selectActiveRaw(employee.getOrganizationId());
            if (organization != null && tenantId.equals(organization.getTenantId())
                    && Boolean.TRUE.equals(organization.getEnabled())) {
                organizationTitle = organization.getTitle();
                Department department = departmentService.selectActiveRaw(employee.getDepartmentId());
                departmentTitle = department != null && tenantId.equals(department.getTenantId())
                        && organization.getId().equals(department.getOrganizationId())
                        && Boolean.TRUE.equals(department.getEnabled()) ? department.getTitle() : null;
            } else {
                organizationTitle = null;
                departmentTitle = null;
            }
        }

        return new CurrentUserProfile.EmployeeProfile(employee.getId(), employee.getEmployeeNo(), employee.getTitle(),
                employee.getAvatarAssetId(), employee.getMobile(), employee.getEmail(),
                employee.getOrganizationId(), organizationTitle,
                employee.getDepartmentId(), departmentTitle,
                Boolean.TRUE.equals(employee.getEnabled()), positions(employee.getId()));
    }

    private List<CurrentUserProfile.PositionProfile> positions(String employeeId) {
        List<EmployeePosition> relations = employeePositionService.list(
                Criteria.of().eq("employeeId", employeeId).eq("enabled", true), new PageRequest(0, 100));
        return relations
                .stream()
                .map(relation -> new CurrentUserProfile.PositionProfile(relation.getPositionId(),
                        relation.getPositionTitle(), Boolean.TRUE.equals(relation.getPrimaryPosition())))
                .toList();
    }

}
