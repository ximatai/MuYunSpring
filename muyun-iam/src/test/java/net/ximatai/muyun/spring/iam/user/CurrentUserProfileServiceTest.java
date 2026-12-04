package net.ximatai.muyun.spring.iam.user;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.iam.department.Department;
import net.ximatai.muyun.spring.iam.department.DepartmentService;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccountService;
import net.ximatai.muyun.spring.iam.employee.EmployeePositionService;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CurrentUserProfileServiceTest {
    @Test
    void shouldPersistOwnContactAndAvatarThroughTheSelfManagedProfileFacade() {
        EmployeeAccountService accountService = mock(EmployeeAccountService.class);
        EmployeeService employeeService = mock(EmployeeService.class);
        EmployeePositionService positionService = mock(EmployeePositionService.class);
        Employee employee = employee();
        when(accountService.employeeIdOfUser("user-1")).thenReturn("employee-1");
        when(employeeService.select("employee-1")).thenReturn(employee);
        when(positionService.list(any(Criteria.class), any(PageRequest.class))).thenReturn(java.util.List.of());
        CurrentUserProfileService service = new CurrentUserProfileService(accountService, employeeService, positionService,
                mock(OrganizationService.class), mock(DepartmentService.class));

        CurrentUserProfile profile = service.updateCurrentProfile(
                CurrentUser.tenantUser("user-1", "demo.user", "tenant-a"),
                new UpdateCurrentUserProfileRequest("13800000001", "demo@example.test", "asset-1"));

        assertThat(profile.employee()).isNotNull();
        verify(employeeService).updateSelfManagedProfile("employee-1", "13800000001", "demo@example.test", "asset-1");
        verify(employeeService, never()).update(any());
    }

    @Test
    void shouldNotResolveDepartmentOutsideTheEmployeesTenantOrOrganization() {
        EmployeeAccountService accountService = mock(EmployeeAccountService.class);
        EmployeeService employeeService = mock(EmployeeService.class);
        EmployeePositionService positionService = mock(EmployeePositionService.class);
        OrganizationService organizationService = mock(OrganizationService.class);
        DepartmentService departmentService = mock(DepartmentService.class);
        Employee employee = employee();
        employee.setOrganizationId("org-1");
        employee.setDepartmentId("department-1");
        Organization organization = new Organization();
        organization.setId("org-1");
        organization.setTenantId("tenant-a");
        organization.setEnabled(true);
        organization.setTitle("Own organization");
        Department department = new Department();
        department.setId("department-1");
        department.setTenantId("tenant-b");
        department.setOrganizationId("org-1");
        department.setEnabled(true);
        department.setTitle("Outside profile");
        when(accountService.employeeIdOfUser("user-1")).thenReturn("employee-1");
        when(employeeService.select("employee-1")).thenReturn(employee);
        when(organizationService.selectActiveRaw("org-1")).thenReturn(organization);
        when(departmentService.selectActiveRaw("department-1")).thenReturn(department);
        CurrentUserProfileService service = new CurrentUserProfileService(accountService, employeeService,
                positionService, organizationService, departmentService);
        CurrentUser user = CurrentUser.tenantUser("user-1", "demo.user", "tenant-a");

        var otherTenant = service.currentProfile(user).employee();
        assertThat(otherTenant.organizationTitle()).isEqualTo("Own organization");
        assertThat(otherTenant.departmentTitle()).isNull();
        assertThat(otherTenant.departmentId()).isEqualTo("department-1");

        department.setTenantId("tenant-a");
        department.setOrganizationId("org-2");
        assertThat(service.currentProfile(user).employee().departmentTitle()).isNull();
    }

    private Employee employee() {
        Employee employee = new Employee();
        employee.setId("employee-1");
        employee.setTenantId("tenant-a");
        employee.setEnabled(Boolean.TRUE);
        employee.setEmployeeNo("DEMO-001");
        employee.setTitle("演示职员");
        return employee;
    }
}
