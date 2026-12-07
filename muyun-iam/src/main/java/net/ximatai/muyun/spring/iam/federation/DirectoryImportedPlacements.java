package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.iam.department.DepartmentService;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Converts confirmed organization imports to an immutable personnel-placement proposal. */
@Component
@ConditionalOnExternalIdentityFederation
public class DirectoryImportedPlacements {
    public record Target(String externalId, String organizationId, String organization, String departmentId,
                         String department, boolean direct, String organizationParentId, String departmentParentId) {}
    public record Options(List<Target> targets, List<Target> receivingDepartments) {}

    private final DirectoryOrganizationImportMappingDao mappings;
    private final OrganizationService organizations;
    private final DepartmentService departments;

    public DirectoryImportedPlacements(DirectoryOrganizationImportMappingDao mappings,
            OrganizationService organizations, DepartmentService departments) {
        this.mappings = mappings;
        this.organizations = organizations;
        this.departments = departments;
    }

    Options options(String tenant, String provider, List<ExternalDirectoryProtocol.Department> tree) {
        var targets = new ArrayList<Target>();
        var receiving = new LinkedHashMap<String, Target>();
        for (var node : tree) {
            var mapping = mapping(tenant, provider, node.id());
            if (mapping == null) continue;
            if ("ORGANIZATION".equals(mapping.getTargetType())) {
                var organization = organizations.requireEnabled(mapping.getTargetId(), "Imported organization unavailable");
                if (!tenant.equals(organization.getTenantId())) throw unavailable();
                targets.add(new Target(node.id(), organization.getId(), organization.getTitle(), null, null, true,
                        organization.getParentId(), null));
                var candidates = departments.list(Criteria.of().eq("tenantId", tenant)
                        .eq("organizationId", organization.getId()).eq("enabled", true), new PageRequest(0, 1001));
                if (candidates.size() > 1000) throw new IllegalArgumentException("Too many receiving departments in an imported organization");
                for (var department : candidates) receiving.put(department.getId(), new Target(null, organization.getId(),
                        organization.getTitle(), department.getId(), department.getTitle(), true,
                        organization.getParentId(), department.getParentId()));
            } else {
                var department = departments.requireEnabled(mapping.getTargetId(), "Imported department unavailable");
                var organization = organizations.requireEnabled(department.getOrganizationId(), "Imported organization unavailable");
                if (!tenant.equals(department.getTenantId()) || !tenant.equals(organization.getTenantId())) throw unavailable();
                targets.add(new Target(node.id(), organization.getId(), organization.getTitle(), department.getId(),
                        department.getTitle(), false, organization.getParentId(), department.getParentId()));
            }
        }
        return new Options(List.copyOf(targets), List.copyOf(receiving.values()));
    }

    List<Target> proposal(Options options, Map<String, String> receiving) {
        var selections = new LinkedHashMap<>(receiving == null ? Map.<String, String>of() : receiving);
        var result = new ArrayList<Target>();
        for (var target : options.targets()) {
            String departmentId = target.direct() ? selections.get(target.organizationId()) : null;
            if (departmentId == null) {
                result.add(target);
                continue;
            }
            var department = options.receivingDepartments().stream()
                    .filter(item -> departmentId.equals(item.departmentId())
                            && target.organizationId().equals(item.organizationId()))
                    .findFirst().orElseThrow(DirectoryImportedPlacements::unavailable);
            result.add(new Target(target.externalId(), target.organizationId(), target.organization(),
                    department.departmentId(), department.department(), true, target.organizationParentId(),
                    department.departmentParentId()));
        }
        options.targets().stream().filter(Target::direct).forEach(target -> selections.remove(target.organizationId()));
        if (!selections.isEmpty() || result.isEmpty()) throw unavailable();
        return List.copyOf(result);
    }

    // Titles describe the targets to an operator. They do not change the approved placement.
    static boolean preservesTargets(List<Target> proposed, List<Target> active) {
        var proposedKeys = new java.util.HashSet<PlacementKey>();
        proposed.forEach(target -> proposedKeys.add(PlacementKey.of(target)));
        return active.stream().map(PlacementKey::of).allMatch(proposedKeys::contains);
    }

    private record PlacementKey(String externalId, String organizationId, String departmentId,
                                boolean direct, String organizationParentId, String departmentParentId) {
        static PlacementKey of(Target target) {
            return new PlacementKey(target.externalId(), target.organizationId(), target.departmentId(),
                    target.direct(), target.organizationParentId(), target.departmentParentId());
        }
    }

    static List<Target> targets(DirectorySyncScope scope) {
        return scope.getImportedPlacements() == null ? List.of()
                : List.of(DirectorySyncStore.decode(scope.getImportedPlacements(), Target[].class));
    }

    void validate(DirectorySyncScope scope, Target target) {
        var mapping = mapping(scope.getTenantId(), scope.getProviderId(), target.externalId());
        if (mapping == null || !Objects.equals(mapping.getTargetType(), target.direct() ? "ORGANIZATION" : "DEPARTMENT")
                || !Objects.equals(mapping.getTargetId(), target.direct() ? target.organizationId() : target.departmentId()))
            throw unavailable();
        var organization = organizations.selectActiveRaw(target.organizationId());
        if (organization == null || !scope.getTenantId().equals(organization.getTenantId())
                || !Objects.equals(target.organizationParentId(), organization.getParentId())
                || !Boolean.TRUE.equals(organization.getEnabled())) throw unavailable();
        if (target.departmentId() == null) return;
        var department = departments.selectActiveRaw(target.departmentId());
        if (department == null || !scope.getTenantId().equals(department.getTenantId())
                || !Objects.equals(target.organizationId(), department.getOrganizationId())
                || !Objects.equals(target.departmentParentId(), department.getParentId())
                || !Boolean.TRUE.equals(department.getEnabled())) throw unavailable();
    }

    private DirectoryOrganizationImportMapping mapping(String tenant, String provider, String externalId) {
        return mappings.query(Criteria.of().eq("tenantId", tenant).eq("providerId", provider)
                .eq("externalDepartmentId", externalId), new PageRequest(0, 1)).stream().findFirst().orElse(null);
    }

    private static IllegalArgumentException unavailable() {
        return new IllegalArgumentException("Imported personnel placement is unavailable in this tenant or organization");
    }
}
