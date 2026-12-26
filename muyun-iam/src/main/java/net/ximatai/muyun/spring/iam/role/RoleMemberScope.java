package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.SqlSubQuery;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;

import java.util.HashMap;
import java.util.List;
import java.util.StringJoiner;

/** Membership uses the organization scope of the role action. Keep person and job checks
 * inside the query so counts, page boundaries and edits all refer to the same population. */
public final class RoleMemberScope {
    private static final RoleMemberScope ALL = new RoleMemberScope(null);
    private final List<String> organizations;

    private RoleMemberScope(List<String> organizations) {
        this.organizations = organizations;
    }

    static RoleMemberScope current(OrganizationService service) {
        var context = ActionExecutionContextHolder.current()
                .filter(action -> RoleService.MODULE_ALIAS.equals(action.moduleAlias())).orElse(null);
        if (context == null) return ALL; // Internal provisioning and administrator-only reverse assignments.
        var scope = service.readScopeByPolicy(RoleService.MODULE_ALIAS, context.actionPolicy(), Criteria.of());
        if (!scope.restricted()) return ALL;
        return new RoleMemberScope(service.listRaw(scope.criteria(), new PageRequest(0, Integer.MAX_VALUE))
                .stream().map(Organization::getId).toList());
    }

    boolean restricted() {
        return organizations != null;
    }

    Criteria people(Criteria criteria) {
        if (!restricted()) return criteria;
        return organizations.isEmpty() ? criteria.isNull("id") : criteria.in("organizationId", organizations);
    }

    public Criteria accounts(Criteria criteria, String field) {
        return restrict(criteria, field, """
                SELECT a.user_id FROM iam_employee_account a
                  JOIN iam_employee e ON e.id = a.employee_id AND e.tenant_id = a.tenant_id
                 WHERE a.tenant_id = :roleTenant AND NOT a.deleted AND NOT e.deleted
                   AND e.organization_id IN (%1$s)
                """);
    }

    public Criteria positions(Criteria criteria, String field) {
        return restrict(criteria, field, """
                SELECT p.id FROM iam_employee_position p
                  JOIN iam_employee e ON e.id = p.employee_id AND e.tenant_id = p.tenant_id
                 WHERE p.tenant_id = :roleTenant AND NOT p.deleted AND NOT e.deleted
                   AND e.organization_id IN (%1$s) AND p.organization_id IN (%1$s)
                """);
    }

    private Criteria restrict(Criteria criteria, String field, String query) {
        if (!restricted()) return criteria;
        if (organizations.isEmpty()) return criteria.isNull("id");
        var params = new HashMap<String, Object>();
        params.put("roleTenant", TenantContext.currentTenantId().orElseThrow(RoleAdministrationPolicy::denied));
        var names = new StringJoiner(", ");
        for (int i = 0; i < organizations.size(); i++) {
            String key = "roleOrg" + i;
            names.add(":" + key);
            params.put(key, organizations.get(i));
        }
        return criteria.inSubQuery(field, SqlSubQuery.of(query.formatted(names), params));
    }
}
