package net.ximatai.muyun.spring.platform.announcement;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.database.core.builder.sql.SchemaBuildRules;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.CriteriaSqlCompiler;
import net.ximatai.muyun.database.core.orm.SqlSubQuery;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceMemberships;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static net.ximatai.muyun.spring.platform.announcement.AnnouncementVisibilityScope.Kind;

@Component
class AnnouncementBoardQuery {
    private static final Map<String, String> VISIBILITY_COLUMNS = Map.of(
            "tenantId", "tenant_id", "deleted", "deleted", "kind", "scope_kind", "scopeId", "scope_id");

    private final IDatabaseOperations<?> database;
    private final NotificationAudienceMemberships memberships;
    private final CriteriaSqlCompiler compiler = new CriteriaSqlCompiler();
    private final String visibilityTable;
    private final String receiptTable;

    AnnouncementBoardQuery(IDatabaseOperations<?> database, NotificationAudienceMemberships memberships) {
        this.database = database;
        this.memberships = memberships;
        visibilityTable = table(AnnouncementVisibilityScope.TABLE_NAME);
        receiptTable = table(AnnouncementReceipt.TABLE_NAME);
    }

    /** Only looks up the current account's IAM memberships, independently of the number of announcements. */
    Optional<Criteria> visible(String tenantId, String userId, Instant now, boolean pendingOnly) {
        return memberships.forAccount(userId).map(current -> {
            Criteria selectors = Criteria.of();
            addSelector(selectors, Kind.TENANT, List.of(tenantId));
            addSelector(selectors, Kind.USER, List.of(userId));
            addSelector(selectors, Kind.ORGANIZATION, current.organizationIds());
            addSelector(selectors, Kind.DEPARTMENT, current.departmentIds());
            addSelector(selectors, Kind.POSITION, current.positionIds());
            var scope = Criteria.of().eq("tenantId", tenantId).eq("deleted", false).andGroup(selectors.getRoot());
            var where = compiler.compile(scope, VISIBILITY_COLUMNS::get, database.getDBInfo().getDatabaseType());
            var permittedVersions = SqlSubQuery.of("SELECT announcement_version_id FROM " + visibilityTable
                    + " WHERE " + where.getSql(), where.getParams());

            Criteria visible = Criteria.of().eq("tenantId", tenantId).eq("deleted", false)
                    .isNull("supersededAt").isNull("withdrawnAt")
                    .andGroup(group -> group.isNull("expiresAt").orGt("expiresAt", now))
                    .inSubQuery("id", permittedVersions);
            if (pendingOnly) visible.inSubQuery("id", pendingVersions(tenantId, userId));
            return visible;
        });
    }

    private String table(String name) {
        return SchemaBuildRules.qualifiedName(database.getDefaultSchemaName(), name, database.getDBInfo().getDatabaseType());
    }

    private static void addSelector(Criteria selectors, Kind kind, Collection<String> ids) {
        if (!ids.isEmpty()) selectors.orGroup(group -> group.eq("kind", kind.name()).in("scopeId", List.copyOf(ids)));
    }

    private SqlSubQuery pendingVersions(String tenantId, String userId) {
        return SqlSubQuery.of("""
                SELECT announcement_version_id FROM %s
                WHERE tenant_id = :announcementTenant AND user_id = :announcementUser AND deleted = FALSE
                    AND signature_required = TRUE AND signed_at IS NULL
                """.formatted(receiptTable), Map.of("announcementTenant", tenantId, "announcementUser", userId));
    }
}
