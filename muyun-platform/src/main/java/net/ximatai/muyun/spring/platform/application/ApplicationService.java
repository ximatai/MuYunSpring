package net.ximatai.muyun.spring.platform.application;

import net.ximatai.muyun.spring.ability.BaseDao;
import net.ximatai.muyun.spring.ability.EnableAbility;
import net.ximatai.muyun.spring.ability.GlobalScopedAbility;
import net.ximatai.muyun.spring.ability.PlatformManagedProtectionAbility;
import net.ximatai.muyun.spring.ability.RecycleBinAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.ability.deletion.DeletionRecoveryAbility;
import net.ximatai.muyun.spring.ability.SortAbility;
import net.ximatai.muyun.spring.ability.StandardBusinessService;
import net.ximatai.muyun.spring.common.exception.ErrorScope;
import net.ximatai.muyun.spring.common.exception.ErrorTarget;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.platform.TenantApplicationCatalog;
import net.ximatai.muyun.spring.common.platform.RecordActionAvailabilityContributor;
import net.ximatai.muyun.spring.common.platform.RecordActionAvailabilityDecision;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryDescriptors;

@Service
public class ApplicationService extends StandardBusinessService<Application> implements
        net.ximatai.muyun.spring.platform.localization.ConfiguredRecordTextAbility<Application>,
        RecycleBinAbility<Application>,
        DeletionRecoveryAbility<Application>,
        GlobalScopedAbility<Application>,
        EnableAbility<Application>,
        SortAbility<Application>,
        ReferenceAbility<Application>,
        PlatformManagedProtectionAbility<Application>,
        QueryAbility<Application>,
        TenantApplicationCatalog,
        RecordActionAvailabilityContributor {

    public static final String MODULE_ALIAS = "platform.application";
    public static final String PLATFORM_APPLICATION_ALIAS = "platform";
    public static final String IAM_APPLICATION_ALIAS = "iam";

    /** Governance applications retain their dedicated review and submission rules. */
    public static boolean isGovernanceApplication(String applicationAlias) {
        return PLATFORM_APPLICATION_ALIAS.equals(applicationAlias) || IAM_APPLICATION_ALIAS.equals(applicationAlias);
    }

    private final Supplier<List<ApplicationReferenceContributor>> referenceContributors;

    public ApplicationService(BaseDao<Application, String> applicationDao) {
        this(applicationDao, List.of());
    }

    public ApplicationService(BaseDao<Application, String> applicationDao,
                              List<ApplicationReferenceContributor> referenceContributors) {
        super(MODULE_ALIAS, Application.class, applicationDao);
        List<ApplicationReferenceContributor> stableContributors = referenceContributors == null
                ? List.of()
                : List.copyOf(referenceContributors);
        this.referenceContributors = () -> stableContributors;
    }

    @Autowired
    public ApplicationService(BaseDao<Application, String> applicationDao,
                              ObjectProvider<ApplicationReferenceContributor> referenceContributors) {
        super(MODULE_ALIAS, Application.class, applicationDao);
        this.referenceContributors = () -> referenceContributors.orderedStream().toList();
    }

    @Override
    public QueryDescriptor queryDescriptor() {
        return QueryDescriptor.builder(MODULE_ALIAS)
                // alias is the application ID; both are intentionally searchable from the explorer.
                .field(QueryDescriptors.field(Application.class, "id").withQuickSearch())
                .field(QueryDescriptors.field(Application.class, "title"))
                .field(QueryDescriptors.field(Application.class, "enabled"))
                .field(QueryDescriptors.field(Application.class, "sortOrder"))
                .field(QueryDescriptors.field(Application.class, "createdAt"))
                .field(QueryDescriptors.field(Application.class, "updatedAt"))
                .defaultSort(net.ximatai.muyun.database.core.orm.Sort.asc("sortOrder"))
                .build();
    }

    @Override
    public void normalizeBeforeMutation(Application application) {
        requireAlias(application.getAlias());
    }

    @Override
    protected void validateBeforeInsert(Application application) {
        String alias = application.getAlias();
        // An application's alias is its global identity, including records retained in the recycle bin.
        Application retained = getDao().findById(alias);
        if (retained == null) return;
        boolean deleted = Boolean.TRUE.equals(retained.getDeleted());
        throw new PlatformException(deleted ? PlatformErrorCodes.RESOURCE_SOFT_DELETED_CONFLICT
                : PlatformErrorCodes.CONFLICT_UNIQUE, 409,
                deleted ? "应用标识已被回收站中的应用保留，请恢复原应用或使用其他标识"
                        : "应用标识已被使用，请选择已有应用或使用其他标识",
                ErrorScope.module(MODULE_ALIAS).action("create"),
                List.of(ErrorTarget.field("alias").module(MODULE_ALIAS)),
                Map.of("resourceModuleAlias", MODULE_ALIAS, "resourceRecordId", alias,
                        "recoveryAvailable", deleted));
    }

    private Supplier<List<? extends net.ximatai.muyun.spring.platform.module.StaticModuleRegistration>> moduleDeclarations = List::of;

    @Autowired
    void moduleDeclarations(ObjectProvider<net.ximatai.muyun.spring.platform.module.StaticModuleRegistrationSource> sources) {
        java.util.Objects.requireNonNull(sources, "moduleDeclarations");
        this.moduleDeclarations = () -> sources.orderedStream().flatMap(source -> source.definitions().stream()).toList();
    }

    @Override
    public boolean isModuleAvailableWithoutOpening(String moduleAlias) {
        return moduleDeclarations.get().stream()
                .filter(module -> module.moduleAlias().equals(moduleAlias) && module.tenantAccessible())
                .anyMatch(module -> {
                    var application = select(module.applicationAlias());
                    return application != null && Boolean.TRUE.equals(application.getEnabled());
                });
    }

    @Override
    public boolean isEnabledForTenant(String applicationAlias) {
        String validApplicationAlias = PlatformNameRules.requireApplicationAlias(applicationAlias);
        Application application = select(validApplicationAlias);
        return application != null
                && Boolean.TRUE.equals(application.getEnabled())
                && !PLATFORM_APPLICATION_ALIAS.equals(validApplicationAlias);
    }

    @Override
    public void requireEnabledForTenant(String applicationAlias) {
        String validApplicationAlias = PlatformNameRules.requireApplicationAlias(applicationAlias);
        if (PLATFORM_APPLICATION_ALIAS.equals(validApplicationAlias)) {
            throw new IllegalArgumentException("system application cannot be opened for a tenant: "
                    + validApplicationAlias);
        }
        if (!isEnabledForTenant(validApplicationAlias)) {
            throw new IllegalArgumentException("application is not active: " + validApplicationAlias);
        }
    }

    @Override
    public void beforeDelete(String id) {
        String applicationAlias = PlatformNameRules.requireApplicationAlias(id);
        referenceContributors.get().stream()
                .filter(contributor -> contributor.hasReferenceTo(applicationAlias))
                .sorted(Comparator.comparing(ApplicationReferenceContributor::resourceKey))
                .findFirst()
                .ifPresent(contributor -> rejectReferenced(contributor, applicationAlias));
    }

    /**
     * A deleted ordinary application has no dependent platform resources, so operators may remove it
     * irreversibly from the recycle bin. The same reference check is repeated immediately before purge.
     */
    @Override
    public boolean isRecycleBinPurgeEnabled() {
        return true;
    }

    @Override
    public void beforeRecycleBinPurge(String id) {
        beforeDelete(id);
    }

    /**
     * Applications declared by the platform are catalog facts, not tenant-admin configurable records.
     * Their lifecycle is owned by static application registration; catalogue ordering remains
     * an operator-owned presentation concern.
     */
    @Override
    public Set<String> editablePlatformManagedFields() {
        return Set.of(PlatformAbilityFields.SORT_FIELD);
    }

    @Override
    public Optional<RecordActionAvailabilityDecision> availability(String moduleAlias,
                                                                    String actionCode,
                                                                    String recordId) {
        if (!MODULE_ALIAS.equals(moduleAlias)
                || !Set.of(PlatformAction.UPDATE.code(), PlatformAction.DELETE.code(),
                PlatformAction.ENABLE.code(), PlatformAction.DISABLE.code()).contains(actionCode)) {
            return Optional.empty();
        }
        Application application = select(recordId);
        if (application == null || !Boolean.TRUE.equals(application.getSystemManaged())) {
            return Optional.empty();
        }
        return Optional.of(RecordActionAvailabilityDecision.unavailableText(managedActionReason(actionCode)));
    }

    @Override
    public Map<String, Optional<RecordActionAvailabilityDecision>> availability(String moduleAlias,
                                                                                  String actionCode,
                                                                                  Collection<String> recordIds) {
        if (!MODULE_ALIAS.equals(moduleAlias)
                || !Set.of(PlatformAction.UPDATE.code(), PlatformAction.DELETE.code(),
                PlatformAction.ENABLE.code(), PlatformAction.DISABLE.code()).contains(actionCode)
                || recordIds == null || recordIds.isEmpty()) {
            return RecordActionAvailabilityContributor.super.availability(moduleAlias, actionCode, recordIds);
        }
        List<String> ids = recordIds.stream().filter(id -> id != null && !id.isBlank()).distinct().toList();
        Map<String, Application> applications = list(net.ximatai.muyun.database.core.orm.Criteria.of().in("id", ids))
                .stream().collect(java.util.stream.Collectors.toMap(Application::getId, java.util.function.Function.identity()));
        Map<String, Optional<RecordActionAvailabilityDecision>> result = new java.util.LinkedHashMap<>();
        for (String recordId : recordIds) {
            Application application = applications.get(recordId);
            result.put(recordId, application != null && Boolean.TRUE.equals(application.getSystemManaged())
                    ? Optional.of(RecordActionAvailabilityDecision.unavailableText(managedActionReason(actionCode)))
                    : Optional.empty());
        }
        return Map.copyOf(result);
    }

    private void requireAlias(String alias) {
        PlatformNameRules.requireApplicationAlias(alias);
    }

    private void rejectReferenced(ApplicationReferenceContributor contributor, String applicationAlias) {
        throw new PlatformException(PlatformErrorCodes.RESOURCE_IN_USE, 409,
                "该应用下仍有" + contributor.resourceName() + "，不能删除",
                ErrorScope.module(MODULE_ALIAS).action("delete"),
                List.of(ErrorTarget.record(applicationAlias).module(MODULE_ALIAS)),
                Map.of(
                        "applicationAlias", applicationAlias,
                        "referencedResource", contributor.resourceKey()));
    }

    private net.ximatai.muyun.spring.common.i18n.TextReference managedActionReason(String actionCode) {
        if (PlatformAction.DELETE.code().equals(actionCode)) {
            return net.ximatai.muyun.spring.common.i18n.TextReference.code("platform.managed-application.delete-unavailable", "平台托管应用不可删除");
        }
        if (PlatformAction.ENABLE.code().equals(actionCode) || PlatformAction.DISABLE.code().equals(actionCode)) {
            return net.ximatai.muyun.spring.common.i18n.TextReference.code("platform.managed-application.toggle-unavailable", "平台托管应用不可变更启用状态");
        }
        return net.ximatai.muyun.spring.common.i18n.TextReference.code("platform.managed-application.edit-unavailable", "平台托管应用不可编辑");
    }

    @Override
    public java.util.Map<String, net.ximatai.muyun.spring.common.i18n.TextReference> recordTextSources(Application record) {
        if (record.getTitle() == null || record.getTitle().isBlank()) return java.util.Map.of();
        var source = Boolean.TRUE.equals(record.getSystemManaged())
                ? net.ximatai.muyun.spring.common.i18n.TextReference.code("application/" + record.getAlias() + "/title", record.getTitle())
                : net.ximatai.muyun.spring.platform.localization.ConfigurationTextSources.recordText(MODULE_ALIAS, record.getId(), "title", record.getTitle());
        return source == null ? java.util.Map.of() : java.util.Map.of("title", source);
    }
}
