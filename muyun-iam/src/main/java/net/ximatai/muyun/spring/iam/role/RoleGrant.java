package net.ximatai.muyun.spring.iam.role;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.Default;
import net.ximatai.muyun.database.core.annotation.TrueOrFalse;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

import java.time.Instant;

/** A deadline belongs to a single source binding, including when it contributes several group members. */
@Getter
@Setter
public abstract class RoleGrant extends StandardEntity {
    @Column(name = "role_id", type = ColumnType.VARCHAR, length = 32, nullable = false, comment = "Role id")
    private String roleId;

    @Column(name = "enabled", type = ColumnType.BOOLEAN, nullable = false, comment = "Enabled flag",
            defaultVal = @Default(bool = TrueOrFalse.TRUE))
    private Boolean enabled = Boolean.TRUE;

    @Column(name = "expires_at", type = ColumnType.TIMESTAMP, comment = "Exclusive role grant deadline")
    private Instant expiresAt;

    @Column(name = "reason", type = ColumnType.VARCHAR, length = RoleGrantTerms.REASON_LIMIT,
            comment = "Administrative reason for the grant")
    private String reason;

    public boolean expiredAt(Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    public boolean effectiveAt(Instant now) {
        return Boolean.TRUE.equals(enabled) && !Boolean.TRUE.equals(getDeleted()) && !expiredAt(now);
    }
}
