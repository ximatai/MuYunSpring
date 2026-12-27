package net.ximatai.muyun.spring.iam.employee;

import lombok.Getter;
import lombok.Setter;

import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.CompositeIndex;
import net.ximatai.muyun.database.core.annotation.Default;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.annotation.TrueOrFalse;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.ability.SortPartitionBy;
import net.ximatai.muyun.spring.ability.child.ChildOf;
import net.ximatai.muyun.spring.ability.reference.ReferenceCandidateBinding;
import net.ximatai.muyun.spring.ability.reference.ReferenceIntegrity;
import net.ximatai.muyun.spring.ability.reference.ReferenceLoad;
import net.ximatai.muyun.spring.ability.reference.ReferenceTargetUnavailablePolicy;
import net.ximatai.muyun.spring.ability.reference.ReferenceTo;
import net.ximatai.muyun.spring.common.model.capability.EnabledCapable;
import net.ximatai.muyun.spring.common.model.capability.SortCapable;
import net.ximatai.muyun.spring.common.model.constraint.NormalizeText;
import net.ximatai.muyun.spring.common.model.constraint.Required;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;
import net.ximatai.muyun.spring.common.option.OptionField;
import net.ximatai.muyun.spring.common.option.OptionSourceType;
import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;
import net.ximatai.muyun.spring.iam.department.DepartmentService;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.iam.position.PositionService;

@Getter
@Setter
@Table(name = "iam_employee_position", comment = "Employee position")
@SortPartitionBy(fields = "employeeId", message = "Employee position sort can only move records within the same employee")
@CompositeIndex(columns = {"tenant_id", "employee_id", "organization_id", "department_id", "position_id", "source", "source_provider_id"},
        unique = true)
public class EmployeePosition extends StandardEntity implements EnabledCapable, SortCapable {
    @Column(name = "employee_id", type = ColumnType.VARCHAR, length = 32, nullable = false, comment = "Employee id")
    @ChildOf
    @ReferenceTo(target = EmployeeService.class,
            integrity = @ReferenceIntegrity(requireEnabled = true, onTargetUnavailable = ReferenceTargetUnavailablePolicy.CASCADE_DELETE))
    @Required
    @NormalizeText
    private String employeeId;

    @Column(name = "organization_id", type = ColumnType.VARCHAR, length = 32, nullable = false,
            comment = "Organization id")
    @ReferenceTo(target = OrganizationService.class, integrity = @ReferenceIntegrity(requireEnabled = true))
    @Required
    @NormalizeText
    private String organizationId;

    @ReferenceLoad(source = "organizationId", field = "title")
    private transient String organizationTitle;

    @Column(name = "department_id", type = ColumnType.VARCHAR, length = 32, nullable = false,
            comment = "Department id")
    @ReferenceTo(target = DepartmentService.class,
            candidateBindings = @ReferenceCandidateBinding(sourceField = "organizationId", targetField = "organizationId"),
            integrity = @ReferenceIntegrity(requireEnabled = true))
    @Required
    @NormalizeText
    private String departmentId;

    @ReferenceLoad(source = "departmentId", field = "title")
    private transient String departmentTitle;

    @Column(name = "position_id", type = ColumnType.VARCHAR, length = 32, nullable = false, comment = "Position id")
    @ReferenceTo(target = PositionService.class,
            integrity = @ReferenceIntegrity(requireEnabled = true, onTargetUnavailable = ReferenceTargetUnavailablePolicy.RESTRICT))
    @Required
    @NormalizeText
    private String positionId;

    @ReferenceLoad(source = "positionId", field = "title")
    private transient String positionTitle;

    @Column(name = "primary_position", type = ColumnType.BOOLEAN, comment = "Primary position",
            defaultVal = @Default(bool = TrueOrFalse.FALSE))
    private Boolean primaryPosition = Boolean.FALSE;

    @Column(name = PlatformAbilityFields.ENABLED_COLUMN, type = ColumnType.BOOLEAN, comment = "Enabled flag",
            defaultVal = @Default(bool = TrueOrFalse.TRUE))
    private Boolean enabled = Boolean.TRUE;

    @Column(name = PlatformAbilityFields.SORT_COLUMN, type = ColumnType.INT, comment = "Sort order")
    private Integer sortOrder;

    /** Manual and provider-owned positions may coexist at the same local placement. */
    @Column(
            name = "source",
            type = ColumnType.VARCHAR,
            length = 16,
            nullable = false,
            comment = "manual or directory",
            defaultVal = @Default(varchar = "manual"))
    @OptionField(type = OptionSourceType.ENUM, enumType = EmploymentSource.class)
    private String source = EmploymentSource.MANUAL.getCode();

    @Column(name = "source_provider_id", type = ColumnType.VARCHAR, length = 64, nullable = false,
            comment = "Owning directory provider; dash for manual", defaultVal = @Default(varchar = "-"))
    private String sourceProviderId = "-";
    @Column(name = "external_department_id", type = ColumnType.VARCHAR, length = 128, comment = "Source membership key")
    private String externalDepartmentId;
    @Column(name = "source_status", type = ColumnType.VARCHAR, length = 32, comment = "External employment status")
    private String sourceStatus;
    @Column(name = "primary_department_source", type = ColumnType.VARCHAR, length = 16, comment = "vendor or inferred; null for secondary/manual positions")
    private String primaryDepartmentSource;
    @Column(name = "last_sync_run_id", type = ColumnType.VARCHAR, length = 32, comment = "Last observed run")
    private String lastSyncRunId;

    public static boolean activeForAuthorization(EmployeePosition position) {
        return position != null && Boolean.TRUE.equals(position.getEnabled())
                && (!"directory".equals(position.getSource()) || "active".equals(position.getSourceStatus()));
    }
}
