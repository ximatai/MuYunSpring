package net.ximatai.muyun.spring.iam.organization;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.CompositeIndex;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

/** Only explicit reductions are stored. Restoration retains the revision for stale editors. */
@Getter
@Setter
@Table(name = "iam_organization_module_restriction", comment = "Organization module restriction")
@CompositeIndex(columns = {"tenant_id", "module_alias", "organization_id"}, unique = true)
public class OrganizationModuleRestriction extends StandardEntity {
    @Column(name = "organization_id", type = ColumnType.VARCHAR, length = 32, nullable = false)
    private String organizationId;

    @Column(name = "module_alias", type = ColumnType.VARCHAR, length = 128, nullable = false)
    private String moduleAlias;

    /** Null denotes the tenant administrator. */
    @Column(name = "issuer_id", type = ColumnType.VARCHAR, length = 32)
    private String issuerId;
}
