package net.ximatai.muyun.spring.common.platform;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.spring.common.identity.CurrentUser;

import java.util.Optional;

public interface DataScopeCriteriaService {
    /** A model boundary still applies to actions without a configurable record scope. */
    default boolean organizationBound(String moduleAlias) {
        return false;
    }

    record OrganizationChoice(String id, String title, String code) {}

    default java.util.List<OrganizationChoice> createOrganizations(String moduleAlias, ActionExecutionPolicy policy,
                                                                   Optional<CurrentUser> currentUser) {
        return java.util.List.of();
    }

    default String resolveCreateOrganization(String moduleAlias, ActionExecutionPolicy policy,
                                             Optional<CurrentUser> user, String requested) {
        throw new IllegalStateException("Organization-bound writes require an organization resolver");
    }

    /** Resolve an implicit standard action for this module. Explicit policies are already resolved. */
    default ActionExecutionPolicy standardPolicy(String moduleAlias, PlatformAction action, boolean supportsDataScope) {
        return ActionExecutionPolicy.standard(action, supportsDataScope);
    }

    DataScopeCriteriaResult resolveReadScope(String moduleAlias,
                                             String actionCode,
                                             Criteria criteria,
                                             Optional<CurrentUser> currentUser);

    DataScopeCriteriaResult resolveReadScope(String moduleAlias,
                                             ActionExecutionPolicy policy,
                                             Criteria criteria,
                                             Optional<CurrentUser> currentUser);

    default DataScopeCriteriaResult resolveReadScope(String moduleAlias,
                                                     ActionExecutionPolicy policy,
                                                     Criteria criteria,
                                                     Optional<CurrentUser> currentUser,
                                                     DataScopeFieldMapping fieldMapping) {
        return resolveReadScope(moduleAlias, policy, criteria, currentUser);
    }

    default Criteria applyReadScope(String moduleAlias,
                                    String actionCode,
                                    Criteria criteria,
                                    Optional<CurrentUser> currentUser) {
        return resolveReadScope(moduleAlias, actionCode, criteria, currentUser).criteria();
    }
}
