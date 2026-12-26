package net.ximatai.muyun.spring.platform.module;

import java.util.Map;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.AbstractAbilityService;
import net.ximatai.muyun.spring.ability.BaseDao;
import net.ximatai.muyun.spring.ability.EnableAbility;
import net.ximatai.muyun.spring.ability.SoftDeleteAbility;
import net.ximatai.muyun.spring.ability.SortAbility;
import net.ximatai.muyun.spring.ability.PlatformManagedProtectionAbility;
import net.ximatai.muyun.spring.ability.PlatformManagedMutationContext;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionAccessMode;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionCategory;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionExecutorType;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionExecutorDefinition;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionExecutorRegistry;
import net.ximatai.muyun.spring.platform.runtime.PlatformDynamicRuntimeRefreshCoordinator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryDescriptors;

@Service
public class PlatformModuleActionService extends AbstractAbilityService<PlatformModuleAction> implements
        net.ximatai.muyun.spring.platform.localization.RecordTextSourceAbility<PlatformModuleAction>,
        SoftDeleteAbility<PlatformModuleAction>,
        EnableAbility<PlatformModuleAction>,
        SortAbility<PlatformModuleAction>,
        PlatformManagedProtectionAbility<PlatformModuleAction>,
        QueryAbility<PlatformModuleAction> {
    public static final String MODULE_ALIAS = "platform.module_action";
    private static final PageRequest ALL = new PageRequest(0, Integer.MAX_VALUE);

    private final PlatformModuleService moduleService;
    private final PlatformDynamicRuntimeRefreshCoordinator runtimeRefreshCoordinator;
    private final DynamicActionExecutorRegistry actionExecutorRegistry;
    private final ObjectProvider<ModuleActionDataAuthResolver> dataAuthResolver;
    private final ThreadLocal<Integer> runtimeRefreshSuppressionDepth = ThreadLocal.withInitial(() -> 0);

    @Autowired
    public PlatformModuleActionService(BaseDao<PlatformModuleAction, String> actionDao,
                                       PlatformModuleService moduleService,
                                       Optional<PlatformDynamicRuntimeRefreshCoordinator> runtimeRefreshCoordinator,
                                       Optional<DynamicActionExecutorRegistry> actionExecutorRegistry,
                                       ObjectProvider<ModuleActionDataAuthResolver> dataAuthResolver) {
        super(MODULE_ALIAS, PlatformModuleAction.class, actionDao);
        this.moduleService = Objects.requireNonNull(moduleService, "moduleService");
        this.runtimeRefreshCoordinator = runtimeRefreshCoordinator.orElse(null);
        this.actionExecutorRegistry = actionExecutorRegistry.orElse(null);
        this.dataAuthResolver = Objects.requireNonNull(dataAuthResolver, "dataAuthResolver");
    }

    @Override
    public QueryDescriptor queryDescriptor() {
        return QueryDescriptors.fromModel(MODULE_ALIAS, PlatformModuleAction.class, java.util.List.of("id", "moduleAlias", "actionCode", "entityAlias", "permissionActionCode", "title", "category", "actionLevel", "accessMode", "actionAuth", "dataAuth", "defaultGrantPolicy", "accessModeOverride", "actionAuthOverride", "dataAuthOverride", "defaultGrantPolicyOverride", "executorType", "executorKey", "formSupported", "schedulable", "sourceType", "sourceId", "bindingType", "bindingId", "bindingAlias", "systemManaged", "enabled", "sortOrder", "createdAt", "updatedAt"),
                net.ximatai.muyun.database.core.orm.Sort.asc("sortOrder"));
    }

    @Override
    public Set<String> editablePlatformManagedFields() {
        return Set.of("schedulable", "sortOrder", "accessModeOverride", "actionAuthOverride", "dataAuthOverride", "defaultGrantPolicyOverride");
    }

    /** Platform-managed actions allow directory ordering and explicit permission governance overrides. */
    @Override
    public boolean allowsOrdinaryPlatformManagedUpdate() {
        return !editablePlatformManagedFields().isEmpty();
    }

    @Override
    public void beforeInsert(PlatformModuleAction action) {
        normalizeAndValidate(action);
    }

    @Override
    public void beforeUpdate(PlatformModuleAction action) {
        normalizeAndValidate(action);
    }

    @Override
    public void afterChanged(PlatformModuleAction action) {
        if (isRuntimeRefreshSuppressed()) {
            return;
        }
        refreshDynamicModuleRuntime(action == null ? null : action.getModuleAlias());
    }

    /**
     * Applies a coherent action catalogue before compiling a dynamic runtime from it.
     * Contributors may replace several standard actions at once; refreshing each intermediate
     * state can otherwise validate a mixture of old and new authorization facts.
     */
    public void runWithoutRuntimeRefresh(Runnable action) {
        runtimeRefreshSuppressionDepth.set(runtimeRefreshSuppressionDepth.get() + 1);
        try {
            action.run();
        } finally {
            int depth = runtimeRefreshSuppressionDepth.get() - 1;
            if (depth <= 0) {
                runtimeRefreshSuppressionDepth.remove();
            } else {
                runtimeRefreshSuppressionDepth.set(depth);
            }
        }
    }

    /** Schedules the one runtime refresh that follows a complete action-catalogue change. */
    public void refreshDynamicModuleRuntime(String moduleAlias) {
        if (runtimeRefreshCoordinator == null || moduleAlias == null || moduleAlias.isBlank()) {
            return;
        }
        PlatformModule module = moduleService.select(moduleAlias);
        if (module == null || module.getModuleKind() != ModuleKind.DYNAMIC) {
            return;
        }
        runtimeRefreshCoordinator.refreshConfiguredModule(moduleAlias);
    }

    private boolean isRuntimeRefreshSuppressed() {
        return runtimeRefreshSuppressionDepth.get() > 0;
    }

    public List<PlatformModuleAction> listByModuleAliases(List<String> moduleAliases) {
        if (moduleAliases == null || moduleAliases.isEmpty()) {
            return List.of();
        }
        try (TenantContext.Scope ignored = TenantContext.system("select global module actions")) {
            return list(Criteria.of()
                    .in("moduleAlias", moduleAliases)
                    .isNull(StandardEntitySchema.TENANT_ID_FIELD), ALL, Sort.asc("sortOrder"));
        }
    }

    public List<PlatformModuleAction> listSystemManagedActions(String moduleAlias) {
        String validModuleAlias = PlatformNameRules.requireModuleAlias(moduleAlias);
        try (TenantContext.Scope ignored = TenantContext.system("select system managed module actions")) {
            return list(Criteria.of()
                    .eq("moduleAlias", validModuleAlias)
                    .eq("systemManaged", Boolean.TRUE)
                    .isNull(StandardEntitySchema.TENANT_ID_FIELD), ALL, Sort.asc("sortOrder"));
        }
    }

    public PlatformModuleAction findByModuleAliasAndActionCode(String moduleAlias, String actionCode) {
        String validModuleAlias = PlatformNameRules.requireModuleAlias(moduleAlias);
        String validActionCode = PlatformNameRules.requireActionCode(actionCode, "actionCode");
        try (TenantContext.Scope ignored = TenantContext.system("select global module action")) {
            return findOne(Criteria.of()
                    .eq("moduleAlias", validModuleAlias)
                    .eq("actionCode", validActionCode)
                    .isNull(StandardEntitySchema.TENANT_ID_FIELD));
        }
    }

    public ActionExecutionPolicy requireExecutionPolicy(String moduleAlias, String actionCode) {
        PlatformModuleAction action = findByModuleAliasAndActionCode(moduleAlias, actionCode);
        if (action == null || Boolean.FALSE.equals(action.getEnabled())) {
            throw new PlatformAccessDeniedException("模块动作尚未发布或已停用：" + moduleAlias + "." + actionCode);
        }
        return executionPolicy(action);
    }

    /** Policy facts only, without granting or requiring a standalone entry for an aggregate-owned producer. */
    public Optional<ActionExecutionPolicy> findDeclaredExecutionPolicy(String moduleAlias, String actionCode) {
        return Optional.ofNullable(findByModuleAliasAndActionCode(moduleAlias, actionCode)).map(this::executionPolicy);
    }

    private ActionExecutionPolicy executionPolicy(PlatformModuleAction action) {
        ActionExecutionPolicy policy = action.executionPolicy();
        return new ActionExecutionPolicy(policy.actionCode(), policy.level(), policy.accessMode(),
                policy.actionAuth(), effectiveDataAuth(action), policy.defaultGrantPolicy(), policy.inheritActionCode());
    }

    /** Shared effective data policy for runtime execution and the role grant directory. */
    public boolean effectiveDataAuth(PlatformModuleAction action) {
        return dataAuthResolver.getObject().resolve(action);
    }

    /** Restores the permission policy declared by the action contributor or static module. */
    public void clearPermissionGovernanceOverrides(String moduleAlias, String actionId, Integer version) {
        String validModuleAlias = PlatformNameRules.requireModuleAlias(moduleAlias);
        PlatformModuleAction action = select(actionId);
        if (action == null || !validModuleAlias.equals(action.getModuleAlias())) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.platform-module-action.module-action-does-not-belong-to-module",
                    "module action does not belong to module: {value1}.{value2}"), Map.of("value1", String.valueOf(validModuleAlias), "value2", String.valueOf(actionId)));
        }
        if (version == null || !version.equals(action.getVersion())) {
            throw new OptimisticLockException("record version conflict: " + actionId);
        }
        PlatformManagedMutationContext.runAsPlatformManaged(() -> {
            action.setAccessModeOverride(null);
            action.setActionAuthOverride(null);
            action.setDataAuthOverride(null);
            action.setDefaultGrantPolicyOverride(null);
            action.setVersion(version);
            update(action);
        });
    }

    public List<PlatformModuleAction> listBySource(ModuleActionSourceType sourceType, String sourceId) {
        if (sourceType == null || sourceId == null || sourceId.isBlank()) {
            return List.of();
        }
        try (TenantContext.Scope ignored = TenantContext.system("select global contributed module actions")) {
            return list(Criteria.of()
                    .eq("sourceType", sourceType)
                    .eq("sourceId", sourceId)
                    .isNull(StandardEntitySchema.TENANT_ID_FIELD), ALL, Sort.asc("sortOrder"));
        }
    }

    public List<PlatformModuleAction> listSystemManagedActionsBySourceType(ModuleActionSourceType sourceType) {
        if (sourceType == null) {
            return List.of();
        }
        try (TenantContext.Scope ignored = TenantContext.system("select global contributed module actions")) {
            return list(Criteria.of()
                    .eq("sourceType", sourceType)
                    .eq("systemManaged", Boolean.TRUE)
                    .isNull(StandardEntitySchema.TENANT_ID_FIELD), ALL, Sort.asc("sortOrder"));
        }
    }

    private void normalizeAndValidate(PlatformModuleAction action) {
        String moduleAlias = PlatformNameRules.requireModuleAlias(action.getModuleAlias());
        PlatformModule module = moduleService.resolveVisibleModule(moduleAlias);
        if (module == null) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.platform-module-action.module-action-requires-existing-module",
                    "Module action requires existing module: {value1}"), Map.of("value1", String.valueOf(moduleAlias)));
        }
        action.setModuleAlias(moduleAlias);
        action.setActionCode(PlatformNameRules.requireActionCode(action.getActionCode(), "actionCode"));
        if (action.getEntityAlias() != null && action.getEntityAlias().isBlank()) {
            action.setEntityAlias(null);
        }
        if (action.getEntityAlias() != null) {
            action.setEntityAlias(PlatformNameRules.requireIdentifier(action.getEntityAlias(), "entityAlias"));
        }
        if (action.getPermissionActionCode() != null && action.getPermissionActionCode().isBlank()) {
            action.setPermissionActionCode(null);
        }
        action.setPermissionActionCode(action.getPermissionActionCode() == null
                ? action.getActionCode()
                : PlatformNameRules.requireActionCode(action.getPermissionActionCode(), "permissionActionCode"));
        if (action.getTitle() == null || action.getTitle().isBlank()) {
            action.setTitle(action.getActionCode());
        }
        if (action.getCategory() == null) {
            action.setCategory(EntityActionDefinition.defaultCategory(action.getActionCode()));
        }
        if (action.getActionLevel() == null) {
            action.setActionLevel(EntityActionDefinition.defaultLevel(action.getActionCode(), action.getCategory()));
        }
        if (action.getAccessMode() == null) {
            action.setAccessMode(EntityActionAccessMode.AUTH_REQUIRED);
        }
        if (action.getActionAuth() == null) {
            action.setActionAuth(action.getAccessMode() == EntityActionAccessMode.AUTH_REQUIRED);
        }
        if (action.getDataAuth() == null) {
            action.setDataAuth(false);
        }
        if (PlatformAction.RECYCLE_BIN_QUERY.matches(action.getActionCode())
                && !action.getDataAuth() && Boolean.TRUE.equals(action.getDataAuthOverride())) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.platform-module-action.recycle-scope-unavailable",
                    "The recycle bin cannot enforce a record scope on module {value1}"), Map.of("value1", moduleAlias));
        }
        if (action.getDefaultGrantPolicy() == null) {
            action.setDefaultGrantPolicy(net.ximatai.muyun.spring.common.platform.ActionDefaultGrantPolicy.NONE);
        }
        if (action.getAvailableExpression() != null && action.getAvailableExpression().isBlank()) {
            action.setAvailableExpression(null);
        }
        if (action.getUnavailableMessage() != null && action.getUnavailableMessage().isBlank()) {
            action.setUnavailableMessage(null);
        }
        if (action.getExecutorType() == null) {
            action.setExecutorType(EntityActionDefinition.defaultExecutorType(action.getCategory()));
        }
        if (action.getExecutorKey() != null && action.getExecutorKey().isBlank()) {
            action.setExecutorKey(null);
        }
        if (action.getSourceId() != null && action.getSourceId().isBlank()) {
            action.setSourceId(null);
        }
        if (action.getSourceVersionId() != null && action.getSourceVersionId().isBlank()) {
            action.setSourceVersionId(null);
        }
        if (action.getBindingId() != null && action.getBindingId().isBlank()) {
            action.setBindingId(null);
        }
        if (action.getBindingAlias() != null && action.getBindingAlias().isBlank()) {
            action.setBindingAlias(null);
        }
        if (action.getSystemManaged() == null) {
            action.setSystemManaged(false);
        }
        validateManualActionBinding(action, module);
        if (Boolean.TRUE.equals(action.getSchedulable()) && (module.getModuleKind() != ModuleKind.DYNAMIC
                || action.getActionLevel() != net.ximatai.muyun.spring.dynamic.metadata.EntityActionLevel.LIST
                || Boolean.TRUE.equals(action.getFormSupported()) || action.getExecutorType() != EntityActionExecutorType.SERVICE))
            throw new IllegalArgumentException("Only headless dynamic module actions can be schedulable");
        action.setTenantId(null);
        rejectDuplicate(action, Criteria.of()
                        .eq("moduleAlias", action.getModuleAlias())
                        .eq("actionCode", action.getActionCode())
                        .isNull(StandardEntitySchema.TENANT_ID_FIELD), () -> PlatformErrors.badRequestText(TextReference.code(
                                "platform.rejection.platform-module-action.module-action-must-be-unique-in-module",
                                "module action must be unique in module: {value1}.{value2}"), Map.of("value1", String.valueOf(action.getModuleAlias()), "value2", String.valueOf(action.getActionCode()))));
    }

    private void validateManualActionBinding(PlatformModuleAction action, PlatformModule module) {
        if (Boolean.TRUE.equals(action.getSystemManaged()) || actionExecutorRegistry == null) {
            return;
        }
        if (action.isBindingPending()) {
            action.setBindingType(null);
            action.setBindingId(null);
            action.setBindingAlias(null);
            return;
        }
        if (module.getModuleKind() != ModuleKind.DYNAMIC) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.platform-module-action.manual-module-actions-require-a-dynamic-module",
                    "Manual module actions require a dynamic module: {value1}"), Map.of("value1", String.valueOf(action.getModuleAlias())));
        }
        if (action.getCategory() != EntityActionCategory.CUSTOM
                || action.getExecutorType() != EntityActionExecutorType.SERVICE) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.platform-module-action.manual-module-actions-must-bind-a-custom-service-executor",
                    "Manual module actions must bind a custom service executor: {value1}.{value2}"), Map.of("value1", String.valueOf(action.getModuleAlias()), "value2", String.valueOf(action.getActionCode())));
        }
        DynamicActionExecutorDefinition definition;
        try {
            definition = actionExecutorRegistry.definition(action.getExecutorKey());
        } catch (IllegalArgumentException exception) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.platform-module-action.manual-module-action-requires-a-deployed-executor",
                    "Manual module action requires a deployed executor: {value1}.{value2}"), Map.of("value1", String.valueOf(action.getModuleAlias()), "value2", String.valueOf(action.getActionCode())), exception);
        }
        if (!definition.bindable() || !definition.supports(action.getCategory(), action.getActionLevel())) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.platform-module-action.executor-cannot-be-bound-to-module-action",
                    "Executor cannot be bound to module action: {value1}.{value2}"), Map.of("value1", String.valueOf(action.getModuleAlias()), "value2", String.valueOf(action.getActionCode())));
        }
        if (Boolean.TRUE.equals(action.getFormSupported()) && !definition.formSupported()) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.platform-module-action.executor-does-not-support-form-context",
                    "Executor does not support form context: {value1}.{value2}"), Map.of("value1", String.valueOf(action.getModuleAlias()), "value2", String.valueOf(action.getActionCode())));
        }
        // Form support is an executor-owned fact; persist the deployed definition rather
        // than trusting a mutable configuration value.
        action.setFormSupported(definition.formSupported());
        action.setBindingType(ModuleActionBindingType.DYNAMIC_ACTION_EXECUTOR);
        action.setBindingId(definition.executorKey());
        action.setBindingAlias(definition.executorKey());
    }

    @Override
    public java.util.Map<String, net.ximatai.muyun.spring.common.i18n.TextReference> recordTextSources(PlatformModuleAction record) {
        if (record.getTitle() == null || record.getTitle().isBlank()) return java.util.Map.of();
        var source = record.titleSource();
        return source == null ? java.util.Map.of() : java.util.Map.of("title", source);
    }
}
