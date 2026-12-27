package net.ximatai.muyun.spring.iam.role;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.CompositeIndex;
import net.ximatai.muyun.database.core.annotation.Default;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.initialdata.InitialDataFields;

@Getter
@Setter
@Table(name = "iam_employment_role_grant", comment = "Employment role grant")
@CompositeIndex(columns = {"tenant_id", "role_id", "employee_position_id", "source", "source_provider_id"}, unique = true)
@InitialDataFields(
        includeId = false,
        identity = {"roleId", "employeePositionId", "source", "sourceProviderId"},
        managed = {"enabled"}
)
public class EmploymentRoleGrant extends RoleGrant {
    @Column(name = "employee_position_id", type = ColumnType.VARCHAR, length = 32, nullable = false,
            comment = "Employee position id")
    private String employeePositionId;

    /** A delegated use of a shared definition, distinct from an independent tenant assignment. */
    @Column(name = "shared_assignment", type = ColumnType.BOOLEAN, nullable = false,
            comment = "Granted through shared role")
    private Boolean sharedAssignment = false;

    @Column(name = "source", type = ColumnType.VARCHAR, length = 16, nullable = false,
            comment = "manual or directory", defaultVal = @Default(varchar = "manual"))
    private String source = "manual";

    @Column(name = "source_provider_id", type = ColumnType.VARCHAR, length = 64, nullable = false,
            comment = "Owning provider; dash for manual", defaultVal = @Default(varchar = "-"))
    private String sourceProviderId = "-";
}
