package net.ximatai.muyun.spring.iam.organization;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.ability.PageRequests;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.role.ManagementScopeType;
import net.ximatai.muyun.spring.iam.role.RoleAssignmentType;
import net.ximatai.muyun.spring.iam.role.RoleService;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class OrganizationModulePolicy {
    public static final String ACTION = "manageModuleAccess";
    private final OrganizationModuleRestrictionDao restrictions;
    private final OrganizationService organizations;
    private final PlatformModuleService modules;
    private final TenantApplicationService applications;
    private final ObjectProvider<RoleService> roles;

    public OrganizationModulePolicy(OrganizationModuleRestrictionDao restrictions, OrganizationService organizations,
            PlatformModuleService modules, TenantApplicationService applications, ObjectProvider<RoleService> roles) {
        this.restrictions = restrictions;
        this.organizations = organizations;
        this.modules = modules;
        this.applications = applications;
        this.roles = roles;
    }

    public record Entry(String moduleAlias, String title, String restrictedAt, String issuerId,
                        String restrictedTitle, String issuerTitle, boolean editable, int version) {}
    public record Overview(List<Entry> modules, int affectedOrganizations) {}
    public record Change(String moduleAlias, Boolean restrict, Integer version) {
        public Change {
            if (restrict == null || version == null) throw new IllegalArgumentException("Restriction and version are required");
        }
    }

    public static boolean business(String alias) {
        return !alias.startsWith("iam.") && !alias.startsWith("platform.");
    }

    public record Restriction(String source, String restrictedAt, String issuer) {}

    public Set<String> blockedOrganizations(String moduleAlias) {
        return restrictionsBySource(moduleAlias).keySet();
    }

    /** Load the tenant tree once when restrictions exist. The outermost restriction wins for diagnosis. */
    public Map<String, Restriction> restrictionsBySource(String moduleAlias) {
        var tenant = TenantContext.currentTenantId().orElse(null);
        if (tenant == null || !business(moduleAlias)) return Map.of();
        var rows = restrictions.query(Criteria.of().eq("tenantId", tenant).eq("moduleAlias", moduleAlias)
                .eq("deleted", false), PageRequests.all());
        if (rows.isEmpty()) return Map.of();
        Map<String, List<String>> children = new HashMap<>();
        Map<String, String> titles = new HashMap<>();
        for (var org : organizations.listRaw(Criteria.of().eq("tenantId", tenant), PageRequests.all())) {
            children.computeIfAbsent(org.getParentId(), ignored -> new ArrayList<>()).add(org.getId());
            titles.put(org.getId(), org.getTitle());
        }
        Map<String, Restriction> result = new HashMap<>();
        for (var row : rows) {
            String target = row.getOrganizationId();
            if (result.containsKey(target)) continue;
            var queue = new ArrayDeque<String>();
            queue.add(target);
            var visited = new java.util.HashSet<String>();
            while (!queue.isEmpty()) {
                String id = queue.remove();
                if (!visited.add(id)) continue;
                result.put(id, new Restriction(titles.getOrDefault(id, id), titles.getOrDefault(target, target),
                        titles.getOrDefault(row.getIssuerId(), row.getIssuerId())));
                queue.addAll(children.getOrDefault(id, List.of()));
            }
        }
        return result;
    }

    /** Restrictions affecting the selected role owner. Return only visible module aliases. */
    public Map<String, String> restrictedAt(String organization, Set<String> aliases) {
        var tenant = TenantContext.currentTenantId().orElse(null);
        if (tenant == null || aliases.isEmpty()) return Map.of();
        var path = organizations.ancestorIdsAndSelf(organization);
        if (path.isEmpty()) return Map.of();
        var rows = restrictions.query(Criteria.of().eq("tenantId", tenant).eq("deleted", false)
                .in("organizationId", path), PageRequests.all());
        var selected = new HashMap<String, String>();
        for (var row : rows) {
            if (aliases.contains(row.getModuleAlias()) && business(row.getModuleAlias()))
                selected.merge(row.getModuleAlias(), row.getOrganizationId(),
                        (a, b) -> path.indexOf(a) < path.indexOf(b) ? a : b);
        }
        var titles = new HashMap<String, String>();
        selected.replaceAll((alias, id) -> titles.computeIfAbsent(id, this::organizationTitle));
        return selected;
    }

    private record Authority(String tenant, String issuer, List<String> path, Set<String> roots) {}

    private Authority authority(String target) {
        String tenant = TenantContext.currentTenantId().orElseThrow(OrganizationModulePolicy::denied);
        var operator = CurrentUserContext.currentUser().orElseThrow(OrganizationModulePolicy::denied);
        if (TenantContext.tenantFilterBypassed() || ActingContextHolder.current().isPresent()
                || (!operator.system() && !tenant.equals(operator.tenantId()))) throw denied();
        var path = organizations.ancestorIdsAndSelf(target);
        if (path.isEmpty()) throw denied();
        if (operator.system() || roles.getObject().hasTenantAdministratorAccess(operator.userId(), tenant))
            return new Authority(tenant, null, path, Set.of());
        var roots = roles.getObject().effectiveActionGrantsWithContext(operator.userId(), OrganizationService.MODULE_ALIAS, ACTION)
                .stream().map(grant -> grant.roleGrant())
                .filter(role -> role.sourceType() == RoleAssignmentType.ACCOUNT
                        && role.managementScopeType() == ManagementScopeType.ORGANIZATION)
                .map(role -> role.managementScopeId()).collect(Collectors.toSet());
        String issuer = path.stream().filter(id -> !target.equals(id) && roots.contains(id)).findFirst()
                .orElseThrow(OrganizationModulePolicy::denied);
        return new Authority(tenant, issuer, path, roots);
    }

    @Transactional(readOnly = true)
    public Overview overview(String target) {
        var authority = authority(target);
        var opened = applications.availableApplicationAliases(authority.tenant());
        var rows = restrictions.query(Criteria.of().eq("tenantId", authority.tenant())
                .in("organizationId", authority.path()), PageRequests.all());
        Map<String, Map<String, OrganizationModuleRestriction>> byModule = new HashMap<>();
        for (var row : rows) byModule.computeIfAbsent(row.getModuleAlias(), ignored -> new HashMap<>())
                .put(row.getOrganizationId(), row);
        var entries = modules.listVisibleModules().stream()
                .filter(module -> business(module.getAlias()) && opened.contains(module.getApplicationAlias()))
                .map(module -> entry(target, authority, module.getAlias(), module.getTitle(),
                        byModule.getOrDefault(module.getAlias(), Map.of())))
                .sorted(Comparator.comparing(Entry::moduleAlias)).toList();
        return new Overview(entries, organizations.selfAndDescendantIds(target).size());
    }

    private Entry entry(String target, Authority authority, String alias, String title,
                        Map<String, OrganizationModuleRestriction> rows) {
        var local = rows.get(target);
        var active = authority.path().stream().map(rows::get).filter(Objects::nonNull)
                .filter(row -> !Boolean.TRUE.equals(row.getDeleted())).findFirst().orElse(null);
        boolean editable = active == null || (target.equals(active.getOrganizationId())
                && (authority.issuer() == null || active.getIssuerId() != null
                && authority.path().contains(active.getIssuerId()) && authority.roots().contains(active.getIssuerId())
                && !target.equals(active.getIssuerId())));
        String restrictedAt = active == null ? null : active.getOrganizationId();
        String issuerId = active == null ? null : active.getIssuerId();
        return new Entry(alias, title, restrictedAt, issuerId, organizationTitle(restrictedAt),
                organizationTitle(issuerId), editable, local == null ? -1 : local.getVersion());
    }

    private String organizationTitle(String id) {
        if (id == null) return null;
        var org = organizations.selectActiveRaw(id);
        return org == null ? id : org.getTitle();
    }

    @Transactional
    public Overview change(String target, Change change) {
        var authority = authority(target);
        String alias = change.moduleAlias();
        if (alias == null || !business(alias) || modules.resolveVisibleModule(alias) == null) throw denied();
        applications.requireModuleAvailable(authority.tenant(), alias);
        PlatformAbilityRuntime.lockMutationPartition(OrganizationService.MODULE_ALIAS, target);
        var rows = restrictions.query(Criteria.of().eq("tenantId", authority.tenant()).eq("moduleAlias", alias)
                .in("organizationId", authority.path()), PageRequests.all()).stream()
                .collect(Collectors.toMap(OrganizationModuleRestriction::getOrganizationId, row -> row));
        var state = entry(target, authority, alias, null, rows);
        if (!state.editable()) throw denied();
        if (state.version() != change.version() || change.restrict() != (state.restrictedAt() == null)) throw stale();
        var row = rows.get(target);
        if (row == null) {
            row = new OrganizationModuleRestriction();
            row.setModuleAlias(alias);
            row.setOrganizationId(target);
            row.setIssuerId(authority.issuer());
            EntityLifecycle.prepareInsert(row, Instant.now());
            restrictions.insert(row);
        } else {
            if (change.restrict()) {
                row.setIssuerId(authority.issuer());
                EntityLifecycle.prepareRestore(row, Instant.now());
            } else EntityLifecycle.prepareDelete(row, Instant.now());
            if (restrictions.updateByIdAndVersion(row, change.version()) != 1) throw stale();
        }
        return overview(target);
    }

    private static OptimisticLockException stale() {
        return new OptimisticLockException("机构模块设置已变化，请刷新后重试");
    }

    private static PlatformAccessDeniedException denied() {
        return new PlatformAccessDeniedException("Organization module administration is unavailable");
    }
}
