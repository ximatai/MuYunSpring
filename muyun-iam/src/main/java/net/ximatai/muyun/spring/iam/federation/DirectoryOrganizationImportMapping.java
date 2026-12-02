package net.ximatai.muyun.spring.iam.federation;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.constraint.TenantUniqueConstraint;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

@Getter
@Setter
@Table(name = "iam_directory_organization_import_mapping", comment = "Confirmed external organization import mapping")
@TenantUniqueConstraint(fields = {"providerId", "externalDepartmentId"})
public class DirectoryOrganizationImportMapping extends StandardEntity {
    @Column(name = "provider_id", type = ColumnType.VARCHAR, length = 64, nullable = false, comment = "Identity provider")
    private String providerId;
    @Column(name = "external_department_id", type = ColumnType.VARCHAR, length = 128, nullable = false, comment = "Directory node")
    private String externalDepartmentId;
    @Column(name = "target_type", type = ColumnType.VARCHAR, length = 20, nullable = false, comment = "Organization or department")
    private String targetType;
    @Column(name = "target_id", type = ColumnType.VARCHAR, length = 32, nullable = false, comment = "Local organization or department")
    private String targetId;
}
