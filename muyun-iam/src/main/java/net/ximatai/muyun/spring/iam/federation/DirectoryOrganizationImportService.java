package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.ability.TreeAbility;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;
import net.ximatai.muyun.spring.iam.department.Department;
import net.ximatai.muyun.spring.iam.department.DepartmentService;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.platform.job.JobFailure;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Imports a reviewed, explicit list of directory nodes without provisioning accounts. */
@Service
@ConditionalOnExternalIdentityFederation
public class DirectoryOrganizationImportService {
    private static final int MAX_NODES = 1000;
    private static final String ROOT = TreeAbility.ROOT_ID;

    public enum Kind { ORGANIZATION, DEPARTMENT }
    public enum Action { CREATE, REUSE, CONFLICT }

    public record Source(String providerId, String rootId) {}
    public record Mapping(Kind kind, String targetTitle, String organizationId) {}
    public record Tree(List<ExternalDirectoryProtocol.Department> nodes, Map<String, Mapping> mappings) {}
    public record Node(String id, Kind kind, String title, String organizationId) {}
    public record Selection(String providerId, String rootId, List<Node> nodes) {}
    public record Row(String id, String parentId, Kind kind, String title, Action action,
                      String organizationId, String targetId, String targetTitle, String issue) {}
    public record Preview(List<Row> rows, String fingerprint) {}
    public record Result(int createdOrganizations, int createdDepartments, int reused) {}

    private record Scope(IdentityProviderDescriptor provider, String grant,
                         List<ExternalDirectoryProtocol.Department> tree) {}

    private final TenantIdentityPolicyService policies;
    private final DirectorySyncConfiguration directory;
    private final IdentityProviderService providers;
    private final OrganizationService organizations;
    private final DepartmentService departments;
    private final DirectoryOrganizationImportMappingDao mappings;
    private final DirectoryDepartmentMappingDao syncMappings;
    private final TransactionTemplate transactions;
    // Explicit discovery entry points are scoped independently of tenant import and sync grants.
    @Value("${muyun.iam.federation.organization-browse-roots:}")
    private String browseRoots = "";

    public DirectoryOrganizationImportService(TenantIdentityPolicyService policies, DirectorySyncConfiguration directory,
            IdentityProviderService providers, OrganizationService organizations, DepartmentService departments,
            DirectoryOrganizationImportMappingDao mappings, DirectoryDepartmentMappingDao syncMappings,
            TransactionTemplate transactions) {
        this.policies = policies;
        this.directory = directory;
        this.providers = providers;
        this.organizations = organizations;
        this.departments = departments;
        this.mappings = mappings;
        this.syncMappings = syncMappings;
        this.transactions = transactions;
    }

    public List<ExternalDirectoryProtocol.Department> verifyRoot(String tenant, Source source) {
        return policies.inInitializationTenant(tenant, () -> {
            requireSource(source);
            var provider = directory.initializationProvider(source.providerId());
            var path = directory.verifyImportRoot(provider, source.rootId());
            return transactions.execute(status -> {
                checkAuthority(() -> providers.requireDirectoryProviderAuthority(provider));
                return path;
            });
        });
    }

    public record Browse(List<DirectorySyncConfiguration.InitializationOption> roots,
                         List<ExternalDirectoryProtocol.Department> nodes) {}

    public record Discovery(boolean available, List<ExternalDirectoryProtocol.Department> nodes, List<String> approvedRoots) {}

    public Discovery discover(String tenant, Source source) {
        if (source == null || source.providerId() == null || source.providerId().isBlank())
            throw new IllegalArgumentException("A directory source is required");
        String parent = source.rootId();
        if (parent != null && (parent.isBlank() || parent.length() > 128))
            throw new IllegalArgumentException("Invalid directory parent code");
        return policies.inInitializationTenant(tenant, () -> {
            var provider = directory.initializationProvider(source.providerId());
            var grant = grant(tenant, provider.id());
            var nodes = directory.protocol(provider).discoveryChildren(provider, parent);
            var approvedRoots = directory.initializationRootIds(grant, provider);
            return transactions.execute(status -> {
                directory.lock(tenant, provider.id());
                if (!Objects.equals(grant, grant(tenant, provider.id())))
                    throw new PlatformAccessDeniedException("Organization discovery permissions changed");
                checkAuthority(() -> providers.requireDirectoryProviderAuthority(provider));
                return new Discovery(nodes.isPresent(), nodes.orElseGet(List::of), approvedRoots);
            });
        });
    }

    public Browse browse(String tenant, Source source) {
        if (source == null || source.providerId() == null || source.providerId().isBlank())
            throw new IllegalArgumentException("A directory source is required");
        return policies.inInitializationTenant(tenant, () -> {
            var provider = directory.initializationProvider(source.providerId());
            var protocol = directory.protocol(provider);
            var grant = grant(tenant, provider.id());
            var roots = new LinkedHashMap<String, DirectorySyncConfiguration.InitializationOption>();
            for (var root : directory.initializationDepartments(grant, provider)) roots.put(root.id(), root);
            String prefix = tenant + "/" + provider.id() + "/";
            for (String id : java.util.Arrays.stream(browseRoots.split(",")).map(String::trim)
                    .filter(entry -> entry.startsWith(prefix)).map(entry -> entry.substring(prefix.length()))
                    .filter(id -> !id.isBlank()).distinct().limit(20).toList()) {
                if (!roots.containsKey(id)) {
                    var department = protocol.department(provider, id);
                    roots.put(id, new DirectorySyncConfiguration.InitializationOption(id, department.title()));
                }
            }
            String root = source.rootId();
            if (root != null && !roots.containsKey(root))
                throw new PlatformAccessDeniedException("Directory browse root is not available");
            var nodes = root == null ? List.<ExternalDirectoryProtocol.Department>of()
                    : directory.readImportTree(provider, root, MAX_NODES);
            return transactions.execute(status -> {
                directory.lock(tenant, provider.id());
                if (!Objects.equals(grant, grant(tenant, provider.id())))
                    throw new PlatformAccessDeniedException("Organization discovery permissions changed");
                checkAuthority(() -> providers.requireDirectoryProviderAuthority(provider));
                return new Browse(List.copyOf(roots.values()), nodes);
            });
        });
    }

    public Tree tree(String tenant, Source source) {
        return policies.inInitializationTenant(tenant, () -> {
            Scope scope = observe(tenant, source);
            return inScope(tenant, scope, () -> new Tree(scope.tree(), existingMappings(tenant, scope)));
        });
    }

    private Map<String, Mapping> existingMappings(String tenant, Scope scope) {
        var ids = scope.tree().stream().map(ExternalDirectoryProtocol.Department::id).toList();
        var records = mappings.query(Criteria.of().eq("tenantId", tenant)
                .eq("providerId", scope.provider().id()).in("externalDepartmentId", ids),
                new PageRequest(0, MAX_NODES));
        Map<String, Mapping> result = new LinkedHashMap<>();
        for (var record : records) {
            String id = record.getTargetId();
            if (Kind.ORGANIZATION.name().equals(record.getTargetType())) {
                var organization = organizations.selectActiveRaw(id);
                boolean valid = organization != null && tenant.equals(organization.getTenantId());
                result.put(record.getExternalDepartmentId(),
                        new Mapping(Kind.ORGANIZATION, valid ? organization.getTitle() : null, valid ? id : null));
            } else if (Kind.DEPARTMENT.name().equals(record.getTargetType())) {
                var department = departments.selectActiveRaw(id);
                boolean valid = department != null && tenant.equals(department.getTenantId());
                result.put(record.getExternalDepartmentId(), new Mapping(Kind.DEPARTMENT,
                        valid ? department.getTitle() : null, valid ? department.getOrganizationId() : null));
            }
        }
        return result;
    }

    public Preview preview(String tenant, Selection selection) {
        if (selection == null) throw new IllegalArgumentException("An organization import selection is required");
        return policies.inInitializationTenant(tenant, () -> {
            Scope scope = observe(tenant, new Source(selection.providerId(), selection.rootId()));
            return inScope(tenant, scope, () -> prepare(tenant, scope, selection));
        });
    }

    public Result apply(String tenant, Selection selection, String fingerprint) {
        if (selection == null || fingerprint == null || fingerprint.isBlank())
            throw new IllegalArgumentException("A reviewed organization import is required");
        return policies.inInitializationTenant(tenant, () -> {
            Scope scope = observe(tenant, new Source(selection.providerId(), selection.rootId()));
            return inScope(tenant, scope, () -> {
                Preview preview = prepare(tenant, scope, selection);
                if (!Objects.equals(preview.fingerprint(), fingerprint))
                    throw new IllegalArgumentException("Organization import changed; review a fresh preview");
                return write(tenant, scope.provider().id(), preview.rows());
            });
        });
    }

    private Scope observe(String tenant, Source source) {
        requireSource(source);
        var provider = directory.initializationProvider(source.providerId());
        String grant = grant(tenant, provider.id());
        String expectedParent = directory.requireGrantedRoot(grant, provider, source.rootId());
        var tree = directory.readImportTree(provider, source.rootId(), MAX_NODES);
        if (!Objects.equals(tree.getFirst().parentId(), expectedParent))
            throw new PlatformAccessDeniedException("Approved directory department hierarchy changed");
        return new Scope(provider, grant, tree);
    }

    private static void requireSource(Source source) {
        if (source == null || source.providerId() == null || source.providerId().isBlank()
                || source.rootId() == null || source.rootId().isBlank())
            throw new IllegalArgumentException("A directory source and root are required");
    }

    private String grant(String tenant, String providerId) {
        var policy = policies.initializationPolicy(tenant, providerId);
        if (policy == null || !Boolean.TRUE.equals(policy.getEnabled())) return null;
        return policy.getInitializationGrant();
    }

    private <T> T inScope(String tenant, Scope scope, java.util.function.Supplier<T> action) {
        return transactions.execute(status -> {
            directory.lock(tenant, scope.provider().id());
            if (!Objects.equals(scope.grant(), grant(tenant, scope.provider().id())))
                throw new PlatformAccessDeniedException("Organization import authorization changed");
            checkAuthority(() -> providers.requireDirectoryAuthority(tenant, scope.provider()));
            return action.get();
        });
    }

    private static void checkAuthority(Runnable check) {
        try {
            check.run();
        } catch (JobFailure changed) {
            throw new PlatformAccessDeniedException("Organization import authorization changed");
        }
    }

    private Preview prepare(String tenant, Scope scope, Selection selection) {
        if (selection.nodes() == null || selection.nodes().isEmpty() || selection.nodes().size() > MAX_NODES)
            throw new IllegalArgumentException("Select at least one directory node");
        var requested = new HashMap<String, Node>();
        for (var node : selection.nodes()) {
            if (node == null || node.id() == null || node.kind() == null || requested.putIfAbsent(node.id(), node) != null)
                throw new IllegalArgumentException("Invalid or duplicate directory node");
        }
        var external = new HashMap<String, ExternalDirectoryProtocol.Department>();
        var ordered = new LinkedHashMap<String, Row>();
        var occupied = new HashSet<List<String>>();
        for (var node : scope.tree()) {
            external.put(node.id(), node);
            Node choice = requested.get(node.id());
            if (choice == null) continue;
            String parent = node.parentId();
            while (parent != null && external.containsKey(parent) && !ordered.containsKey(parent)) {
                parent = external.get(parent).parentId();
            }
            Row ancestor = ordered.get(parent);
            var row = row(tenant, scope.provider().id(), node, choice, ancestor, ordered);
            if (row.action() != Action.CONFLICT) {
                String localParent = ancestor == null || ancestor.kind() != row.kind() ? ROOT : ancestor.targetId();
                String owner = row.kind() == Kind.DEPARTMENT ? owner(row, ordered) : ROOT;
                var key = List.of(row.kind().name(),
                        Objects.toString(localParent, "source:" + row.parentId()),
                        Objects.toString(owner, "source:" + row.parentId()), row.title());
                if (!occupied.add(key)) row = conflict(row, "duplicate-in-plan");
            }
            ordered.put(node.id(), row);
        }
        if (ordered.size() != requested.size())
            throw new PlatformAccessDeniedException("A selected node is outside the approved directory tree");
        var rows = List.copyOf(ordered.values());
        String fingerprint = rows.stream().anyMatch(row -> row.action() == Action.CONFLICT) ? null
                : DirectorySyncWriter.digest(DirectorySyncStore.encode(
                        List.of(tenant, scope.provider().id(), scope.grant(), selection.rootId(), scope.tree(), rows)));
        return new Preview(rows, fingerprint);
    }

    private Row row(String tenant, String provider, ExternalDirectoryProtocol.Department external, Node choice,
            Row parent, Map<String, Row> ordered) {
        String id = external.id();
        Kind kind = choice.kind();
        String title = kind == Kind.ORGANIZATION && choice.title() != null ? choice.title().trim() : external.title();
        String parentId = parent == null ? null : parent.id();
        String targetOrg = choice.organizationId();
        Row result = new Row(id, parentId, kind, title, targetOrg != null && kind == Kind.ORGANIZATION
                ? Action.REUSE : Action.CREATE, targetOrg, null, null, null);
        if (title == null || title.isBlank() || title.length() > PlatformAbilityFields.TITLE_LENGTH)
            return conflict(result, "invalid-title");
        if (parent != null && (parent.action() == Action.CONFLICT
                || kind == Kind.ORGANIZATION && parent.kind() == Kind.DEPARTMENT || targetOrg != null))
            return conflict(result, "incompatible-parent");
        if (parent == null && kind == Kind.DEPARTMENT && targetOrg == null)
            return conflict(result, "missing-organization");
        Organization organization = targetOrg == null ? null : organizations.selectActiveRaw(targetOrg);
        if (targetOrg != null && (organization == null || !tenant.equals(organization.getTenantId())
                || !Boolean.TRUE.equals(organization.getEnabled())))
            return conflict(result, "organization-unavailable");
        if (organization != null) {
            if (kind == Kind.ORGANIZATION) title = organization.getTitle();
            result = new Row(id, parentId, kind, title, result.action(), targetOrg, null, organization.getTitle(), null);
        }

        var key = Criteria.of().eq("tenantId", tenant).eq("providerId", provider).eq("externalDepartmentId", id);
        var existing = mappings.query(key, new PageRequest(0, 1));
        if (!syncMappings.query(key, new PageRequest(0, 1)).isEmpty())
            return conflict(result, "existing-sync");
        String expectedParent = parent == null || parent.kind() != kind ? ROOT : parent.targetId();
        String expectedOrg = kind == Kind.DEPARTMENT ? owner(result, ordered) : null;
        if (!existing.isEmpty()) {
            var binding = existing.getFirst();
            if (!kind.name().equals(binding.getTargetType()))
                return conflict(result, "mapping-type");
            String targetId = binding.getTargetId();
            if (kind == Kind.ORGANIZATION) {
                var mapped = organizations.selectActiveRaw(targetId);
                if (mapped == null || !tenant.equals(mapped.getTenantId()) || !Boolean.TRUE.equals(mapped.getEnabled())
                        || parent != null && expectedParent == null
                        || parent != null && !Objects.equals(expectedParent, mapped.getParentId())
                        || parent == null && targetOrg == null && !ROOT.equals(mapped.getParentId())
                        || targetOrg != null && !targetOrg.equals(targetId))
                    return conflict(result, "organization-moved");
                title = mapped.getTitle();
            } else {
                var mapped = departments.selectActiveRaw(targetId);
                if (mapped == null || !tenant.equals(mapped.getTenantId()) || !Boolean.TRUE.equals(mapped.getEnabled())
                        || expectedOrg == null || !expectedOrg.equals(mapped.getOrganizationId())
                        || !Objects.equals(expectedParent, mapped.getParentId()))
                    return conflict(result, "department-moved");
                title = mapped.getTitle();
            }
            return new Row(id, parentId, kind, title, Action.REUSE, targetOrg, targetId, result.targetTitle(), null);
        }
        if (result.action() == Action.REUSE)
            return new Row(id, parentId, kind, title, Action.REUSE, targetOrg, targetOrg, result.targetTitle(), null);
        if (kind == Kind.ORGANIZATION && expectedParent != null
                && !organizations.list(Criteria.of().eq("tenantId", tenant).eq("parentId", expectedParent)
                        .eq("title", title), new PageRequest(0, 1)).isEmpty())
            return conflict(result, "duplicate-organization");
        if (kind == Kind.DEPARTMENT && expectedParent != null && expectedOrg != null
                && !departments.list(Criteria.of().eq("tenantId", tenant).eq("organizationId", expectedOrg)
                        .eq("parentId", expectedParent).eq("title", title), new PageRequest(0, 1)).isEmpty())
            return conflict(result, "duplicate-department");
        return result;
    }

    private static String owner(Row row, Map<String, Row> ordered) {
        Row current = row;
        while (current != null) {
            if (current.kind() == Kind.ORGANIZATION) return current.targetId();
            if (current.organizationId() != null) return current.organizationId();
            current = ordered.get(current.parentId());
        }
        return null;
    }

    private static Row conflict(Row row, String reason) {
        return new Row(row.id(), row.parentId(), row.kind(), row.title(), Action.CONFLICT, row.organizationId(),
                null, row.targetTitle(), reason);
    }

    private Result write(String tenant, String provider, List<Row> rows) {
        var written = new LinkedHashMap<String, Row>();
        int createdOrganizations = 0;
        int createdDepartments = 0;
        int reused = 0;
        for (Row row : rows) {
            Row parent = written.get(row.parentId());
            String localParent = parent == null || parent.kind() != row.kind() ? ROOT : parent.targetId();
            String targetId = row.targetId();
            String code = "ext_" + DirectorySyncWriter.digest(provider + ":" + row.id());
            if (row.action() == Action.REUSE) {
                reused++;
            } else if (row.kind() == Kind.ORGANIZATION) {
                var organization = new Organization();
                organization.setTenantId(tenant);
                organization.setEnabled(true);
                organization.setParentId(localParent);
                organization.setCode(code);
                organization.setTitle(row.title());
                targetId = organizations.insert(organization);
                createdOrganizations++;
            } else {
                var department = new Department();
                department.setTenantId(tenant);
                department.setEnabled(true);
                department.setOrganizationId(owner(row, written));
                department.setParentId(localParent);
                department.setCode(code);
                department.setTitle(row.title());
                targetId = departments.insert(department);
                createdDepartments++;
            }
            var criteria = Criteria.of().eq("tenantId", tenant).eq("providerId", provider).eq("externalDepartmentId", row.id());
            if (mappings.query(criteria, new PageRequest(0, 1)).isEmpty()) {
                var fact = new DirectoryOrganizationImportMapping();
                fact.setTenantId(tenant);
                fact.setProviderId(provider);
                fact.setExternalDepartmentId(row.id());
                fact.setTargetId(targetId);
                fact.setTargetType(row.kind().name());
                DirectorySyncStore.insert(mappings, fact);
            }
            written.put(row.id(), new Row(row.id(), row.parentId(), row.kind(), row.title(), row.action(),
                    row.organizationId(), targetId, row.targetTitle(), null));
        }
        return new Result(createdOrganizations, createdDepartments, reused);
    }
}
