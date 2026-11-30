package net.ximatai.muyun.spring.iam.notification;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.database.core.builder.sql.SchemaBuildRules;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.CriteriaSqlCompiler;
import net.ximatai.muyun.database.core.orm.SqlSubQuery;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipients;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceMemberships.Memberships;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class IamNotificationAudienceQueries {
    private static final Map<String, String> ACCOUNT_COLUMNS = Map.of(
            "id", "id", "tenantId", "tenant_id", "enabled", "enabled", "deleted", "deleted");

    private final IDatabaseOperations<?> database;
    private final CriteriaSqlCompiler compiler = new CriteriaSqlCompiler();
    private final ActiveTenantVerifier tenants;

    IamNotificationAudienceQueries(IDatabaseOperations<?> database, ActiveTenantVerifier tenants) {
        this.database = Objects.requireNonNull(database, "database");
        this.tenants = Objects.requireNonNull(tenants, "tenants");
    }

    Set<String> resolve(BusinessNotificationRecipients recipients) {
        Objects.requireNonNull(recipients, "recipients");
        String tenantId = tenant();
        if (recipients.systemWide() || recipients.tenantIds().stream().anyMatch(id -> !tenantId.equals(id))) {
            throw new PlatformAccessDeniedException("notification audience exceeds the effective tenant");
        }
        tenants.verifyActiveTenant(tenantId);
        Criteria eligible = activeAudienceObjects(tenantId);
        if (recipients.tenantIds().isEmpty()) {
            Criteria selected = Criteria.of();
            if (!recipients.userIds().isEmpty()) {
                selected.orGroup(group -> group.in("id", recipients.userIds()));
            }
            addScope(selected, tenantId, recipients.organizationIds(), Dimension.ORGANIZATION);
            addScope(selected, tenantId, recipients.departmentIds(), Dimension.DEPARTMENT);
            addScope(selected, tenantId, recipients.positionIds(), Dimension.POSITION);
            if (selected.isEmpty()) return Set.of();
            eligible.andGroup(selected.getRoot());
        }
        return findEligible(eligible);
    }

    Optional<Memberships> forAccount(String userId) {
        String id = Preconditions.requireText(userId, "userId");
        String tenantId = tenant();
        tenants.verifyActiveTenant(tenantId);
        if (findEligible(activeAudienceObjects(tenantId).eq("id", id)).isEmpty()) return Optional.empty();

        String sql = Stream.of(Dimension.values()).map(dimension ->
                "SELECT DISTINCT '" + dimension.name() + "' AS dimension, scope.id AS scope_id "
                        + memberships(dimension) + " AND binding.user_id = :audienceUser")
                .collect(Collectors.joining(" UNION ALL "));
        var scopes = database.query(sql, Map.of("audienceTenant", tenantId, "audienceUser", id))
                .stream().collect(Collectors.groupingBy(row -> Dimension.valueOf((String) row.get("dimension")),
                        Collectors.mapping(row -> (String) row.get("scope_id"), Collectors.toUnmodifiableSet())));
        return Optional.of(new Memberships(scopes.getOrDefault(Dimension.ORGANIZATION, Set.of()),
                scopes.getOrDefault(Dimension.DEPARTMENT, Set.of()), scopes.getOrDefault(Dimension.POSITION, Set.of())));
    }

    private static String tenant() {
        return TenantContext.currentTenantId()
                .orElseThrow(() -> new PlatformAccessDeniedException("notification audience requires a tenant"));
    }

    static Criteria activeAudienceObjects(String tenantId) {
        // Explicit ownership also applies inside a tenant filter bypass scope.
        return Criteria.of().eq("tenantId", tenantId).eq("enabled", true)
                .andGroup(group -> group.eq("deleted", false).orIsNull("deleted"));
    }

    private Set<String> findEligible(Criteria eligible) {
        var where = compiler.compile(eligible, ACCOUNT_COLUMNS::get, database.getDBInfo().getDatabaseType());
        return database.query("SELECT id FROM " + table("iam_user") + " WHERE " + where.getSql(), where.getParams())
                .stream().map(row -> (String) row.get("id")).collect(Collectors.toUnmodifiableSet());
    }

    private void addScope(Criteria selected, String tenantId, List<String> ids, Dimension dimension) {
        if (ids.isEmpty()) return;
        var parameters = new HashMap<String, Object>();
        parameters.put("audienceTenant", tenantId);
        var placeholders = new StringJoiner(", ");
        for (int index = 0; index < ids.size(); index++) {
            String name = "audienceId" + index;
            placeholders.add(":" + name);
            parameters.put(name, ids.get(index));
        }
        var members = SqlSubQuery.of("SELECT binding.user_id " + memberships(dimension)
                + " AND scope.id IN (" + placeholders + ")", parameters);
        selected.orGroup(group -> group.inSubQuery("id", members));
    }

    /** Uses the same active membership facts for single-account and batch matching. */
    private String memberships(Dimension dimension) {
        String employment = dimension == Dimension.ORGANIZATION ? "" : """
                JOIN %s employment ON employment.employee_id = employee.id
                    AND employment.tenant_id = employee.tenant_id
                    AND employment.enabled = TRUE AND COALESCE(employment.deleted, FALSE) = FALSE
                """.formatted(table("iam_employee_position"));
        return """
                FROM %s binding
                JOIN %s employee ON employee.id = binding.employee_id
                    AND employee.tenant_id = binding.tenant_id
                %s
                JOIN %s scope ON scope.id = %s AND scope.tenant_id = employee.tenant_id
                    AND scope.enabled = TRUE AND COALESCE(scope.deleted, FALSE) = FALSE
                WHERE binding.tenant_id = :audienceTenant AND employee.enabled = TRUE
                    AND COALESCE(binding.deleted, FALSE) = FALSE
                    AND COALESCE(employee.deleted, FALSE) = FALSE
                """.formatted(table("iam_employee_account"), table("iam_employee"), employment,
                table(dimension.table), dimension.source);
    }

    private String table(String name) {
        return SchemaBuildRules.qualifiedName(database.getDefaultSchemaName(), name, database.getDBInfo().getDatabaseType());
    }

    private enum Dimension {
        ORGANIZATION("iam_organization", "employee.organization_id"),
        DEPARTMENT("iam_department", "employment.department_id"),
        POSITION("iam_position", "employment.position_id");

        private final String table;
        private final String source;

        Dimension(String table, String source) {
            this.table = table;
            this.source = source;
        }
    }
}
