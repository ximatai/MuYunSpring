package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.dynamic.metadata.EntityViewType;
import net.ximatai.muyun.spring.dynamic.metadata.AssociationViewDisplayMode;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicAssociationViewDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicRelationDescriptor;
import net.ximatai.muyun.spring.common.schema.PlatformFieldPolicy;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionAccessMode;
import net.ximatai.muyun.spring.common.platform.ActionAuthorizationResult;
import net.ximatai.muyun.spring.common.platform.ActionDefaultGrantPolicy;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.AllowAllActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.dynamic.capability.CapabilityModuleRegistry;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.common.option.OptionSelectionMode;
import net.ximatai.muyun.spring.platform.attachment.FileReferenceFieldPolicy;
import net.ximatai.muyun.spring.platform.application.ApplicationService;
import net.ximatai.muyun.spring.platform.module.StaticModuleActionDefinition;
import net.ximatai.muyun.spring.platform.ui.PlatformPageDefinition;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevision;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicActionDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicEntityDescriptor;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicFieldDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicModuleDescriptor;
import net.ximatai.muyun.spring.platform.localization.MetadataQuerySchemas;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QuerySchema;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionAccessMode;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionCategory;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionExecutorType;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionLevel;
import net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinitionException;
import net.ximatai.muyun.spring.dynamic.metadata.UnknownDynamicModuleException;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordService;
import net.ximatai.muyun.spring.platform.module.ModuleEntryType;
import net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode;
import net.ximatai.muyun.spring.platform.module.ModuleKind;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleAction;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import net.ximatai.muyun.spring.platform.ui.PlatformPageBootstrapService;
import net.ximatai.muyun.spring.platform.ui.PlatformPageConfigSnapshot;
import net.ximatai.muyun.spring.platform.ui.PlatformPageConfigSnapshotService;
import net.ximatai.muyun.spring.platform.ui.PlatformPublishedPageComposition;
import net.ximatai.muyun.spring.platform.ui.PlatformResolvedPageConfig;
import net.ximatai.muyun.spring.platform.ui.PlatformUiClientType;
import net.ximatai.muyun.spring.platform.ui.PageNavigatorSourceCapabilityResolver;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlService;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlPropertyService;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlBindingService;
import net.ximatai.muyun.spring.platform.metadata.ModuleMetadataFieldService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class PlatformModuleRuntimeContextService {
    static final String DECISION_AUTHENTICATION_REQUIRED = "AUTHENTICATION_REQUIRED";
    static final String DECISION_ACCESS_DENIED = "ACCESS_DENIED";

    private final PlatformModuleService moduleService;
    private final PlatformModuleActionService actionService;
    private final StaticModuleDefinitionCatalog staticModuleCatalog;
    private final DynamicRecordService dynamicRecordService;
    private final ActionExecutionPolicyService actionExecutionPolicyService;
    private final List<FileReferenceFieldPolicy> fileReferenceFieldPolicies;
    private final PageNavigatorResolver pageNavigatorResolver;
    private final PageNavigatorSourceCapabilityResolver navigatorSourceCapabilityResolver;
    private final DynamicPublishedPageDefinitionResolver publishedPageDefinitionResolver;
    private final FieldUiControlService fieldUiControlService;
    private final FieldUiControlPropertyService fieldUiControlPropertyService;
    private final FieldUiControlBindingService fieldUiControlBindingService;
    private ObjectProvider<ModuleExecutionPlanCatalog> executionPlanCatalog;

    @Autowired
    public PlatformModuleRuntimeContextService(PlatformModuleService moduleService,
                                               PlatformModuleActionService actionService,
                                               StaticModuleDefinitionCatalog staticModuleCatalog,
                                               ObjectProvider<DynamicRecordService> dynamicRecordService,
                                               ObjectProvider<ActionExecutionPolicyService> actionExecutionPolicyService,
                                               ObjectProvider<FileReferenceFieldPolicy> fileReferenceFieldPolicies,
                                               ObjectProvider<PageNavigatorResolver> pageNavigatorResolver,
                                               ObjectProvider<PageNavigatorSourceCapabilityResolver> navigatorSourceCapabilityResolver,
                                               ObjectProvider<FieldUiControlService> fieldUiControlService,
                                               ObjectProvider<FieldUiControlPropertyService> fieldUiControlPropertyService,
                                               ObjectProvider<FieldUiControlBindingService> fieldUiControlBindingService,
                                               ObjectProvider<DynamicPublishedPageDefinitionResolver> publishedPageDefinitionResolver) {
        this(moduleService, actionService, staticModuleCatalog,
                dynamicRecordService == null ? null : dynamicRecordService.getIfAvailable(),
                null, null,
                actionExecutionPolicyService == null
                        ? new AllowAllActionExecutionPolicyService()
                        : actionExecutionPolicyService.getIfAvailable(AllowAllActionExecutionPolicyService::new),
                fileReferenceFieldPolicies == null ? List.of() : fileReferenceFieldPolicies.orderedStream().toList(),
                new CompositePageNavigatorResolver(pageNavigatorResolver == null ? List.of()
                        : pageNavigatorResolver.orderedStream().toList()),
                navigatorSourceCapabilityResolver == null ? null : navigatorSourceCapabilityResolver.getIfAvailable(),
                fieldUiControlService == null ? null : fieldUiControlService.getIfAvailable(),
                fieldUiControlPropertyService == null ? null : fieldUiControlPropertyService.getIfAvailable(),
                fieldUiControlBindingService == null ? null : fieldUiControlBindingService.getIfAvailable(), null,
                publishedPageDefinitionResolver == null ? null : publishedPageDefinitionResolver.getIfAvailable());
    }

    PlatformModuleRuntimeContextService(PlatformModuleService moduleService,
                                        PlatformModuleActionService actionService,
                                        StaticModuleDefinitionCatalog staticModuleCatalog,
                                        DynamicRecordService dynamicRecordService,
                                        PlatformPageConfigSnapshotService pageConfigSnapshotService,
                                        PlatformPageBootstrapService pageBootstrapService,
                                        ActionExecutionPolicyService actionExecutionPolicyService) {
        this(moduleService, actionService, staticModuleCatalog, dynamicRecordService, pageConfigSnapshotService,
                pageBootstrapService, actionExecutionPolicyService, List.of(), new DeclaredPageNavigatorResolver());
    }

    PlatformModuleRuntimeContextService(PlatformModuleService moduleService,
                                        PlatformModuleActionService actionService,
                                        StaticModuleDefinitionCatalog staticModuleCatalog,
                                        DynamicRecordService dynamicRecordService,
                                        PlatformPageConfigSnapshotService pageConfigSnapshotService,
                                        PlatformPageBootstrapService pageBootstrapService,
                                        ActionExecutionPolicyService actionExecutionPolicyService,
                                        List<FileReferenceFieldPolicy> fileReferenceFieldPolicies) {
        this(moduleService, actionService, staticModuleCatalog, dynamicRecordService, pageConfigSnapshotService,
                pageBootstrapService, actionExecutionPolicyService, fileReferenceFieldPolicies,
                new DeclaredPageNavigatorResolver(), null);
    }

    PlatformModuleRuntimeContextService(PlatformModuleService moduleService,
                                        PlatformModuleActionService actionService,
                                        StaticModuleDefinitionCatalog staticModuleCatalog,
                                        DynamicRecordService dynamicRecordService,
                                        PlatformPageConfigSnapshotService pageConfigSnapshotService,
                                        PlatformPageBootstrapService pageBootstrapService,
                                        ActionExecutionPolicyService actionExecutionPolicyService,
                                        List<FileReferenceFieldPolicy> fileReferenceFieldPolicies,
                                        PageNavigatorResolver pageNavigatorResolver) {
        this(moduleService, actionService, staticModuleCatalog, dynamicRecordService, pageConfigSnapshotService,
                pageBootstrapService, actionExecutionPolicyService, fileReferenceFieldPolicies, pageNavigatorResolver, null);
    }

    PlatformModuleRuntimeContextService(PlatformModuleService moduleService,
                                        PlatformModuleActionService actionService,
                                        StaticModuleDefinitionCatalog staticModuleCatalog,
                                        DynamicRecordService dynamicRecordService,
                                        PlatformPageConfigSnapshotService pageConfigSnapshotService,
                                        PlatformPageBootstrapService pageBootstrapService,
                                        ActionExecutionPolicyService actionExecutionPolicyService,
                                        List<FileReferenceFieldPolicy> fileReferenceFieldPolicies,
                                        PageNavigatorResolver pageNavigatorResolver,
                                        PageNavigatorSourceCapabilityResolver navigatorSourceCapabilityResolver) {
        this(moduleService, actionService, staticModuleCatalog, dynamicRecordService, pageConfigSnapshotService,
                pageBootstrapService, actionExecutionPolicyService, fileReferenceFieldPolicies, pageNavigatorResolver,
                navigatorSourceCapabilityResolver, null, null, null, null);
    }

    PlatformModuleRuntimeContextService(PlatformModuleService moduleService,
                                        PlatformModuleActionService actionService,
                                        StaticModuleDefinitionCatalog staticModuleCatalog,
                                        DynamicRecordService dynamicRecordService,
                                        PlatformPageConfigSnapshotService pageConfigSnapshotService,
                                        PlatformPageBootstrapService pageBootstrapService,
                                        ActionExecutionPolicyService actionExecutionPolicyService,
                                        List<FileReferenceFieldPolicy> fileReferenceFieldPolicies,
                                        PageNavigatorResolver pageNavigatorResolver,
                                        PageNavigatorSourceCapabilityResolver navigatorSourceCapabilityResolver,
                                        FieldUiControlService fieldUiControlService,
                                        FieldUiControlPropertyService fieldUiControlPropertyService,
                                        FieldUiControlBindingService fieldUiControlBindingService) {
        this(moduleService, actionService, staticModuleCatalog, dynamicRecordService, pageConfigSnapshotService,
                pageBootstrapService, actionExecutionPolicyService, fileReferenceFieldPolicies, pageNavigatorResolver,
                navigatorSourceCapabilityResolver, fieldUiControlService, fieldUiControlPropertyService,
                fieldUiControlBindingService, null);
    }

    PlatformModuleRuntimeContextService(PlatformModuleService moduleService,
                                        PlatformModuleActionService actionService,
                                        StaticModuleDefinitionCatalog staticModuleCatalog,
                                        DynamicRecordService dynamicRecordService,
                                        PlatformPageConfigSnapshotService pageConfigSnapshotService,
                                        PlatformPageBootstrapService pageBootstrapService,
                                        ActionExecutionPolicyService actionExecutionPolicyService,
                                        List<FileReferenceFieldPolicy> fileReferenceFieldPolicies,
                                        PageNavigatorResolver pageNavigatorResolver,
                                        PageNavigatorSourceCapabilityResolver navigatorSourceCapabilityResolver,
                                        FieldUiControlService fieldUiControlService,
                                        FieldUiControlPropertyService fieldUiControlPropertyService,
                                        FieldUiControlBindingService fieldUiControlBindingService,
                                        ModuleMetadataFieldService moduleMetadataFieldService) {
        this(moduleService, actionService, staticModuleCatalog, dynamicRecordService, pageConfigSnapshotService,
                pageBootstrapService, actionExecutionPolicyService, fileReferenceFieldPolicies, pageNavigatorResolver,
                navigatorSourceCapabilityResolver, fieldUiControlService, fieldUiControlPropertyService,
                fieldUiControlBindingService, moduleMetadataFieldService, null);
    }

    PlatformModuleRuntimeContextService(PlatformModuleService moduleService,
                                        PlatformModuleActionService actionService,
                                        StaticModuleDefinitionCatalog staticModuleCatalog,
                                        DynamicRecordService dynamicRecordService,
                                        PlatformPageConfigSnapshotService pageConfigSnapshotService,
                                        PlatformPageBootstrapService pageBootstrapService,
                                        ActionExecutionPolicyService actionExecutionPolicyService,
                                        List<FileReferenceFieldPolicy> fileReferenceFieldPolicies,
                                        PageNavigatorResolver pageNavigatorResolver,
                                        PageNavigatorSourceCapabilityResolver navigatorSourceCapabilityResolver,
                                        FieldUiControlService fieldUiControlService,
                                        FieldUiControlPropertyService fieldUiControlPropertyService,
                                        FieldUiControlBindingService fieldUiControlBindingService,
                                        ModuleMetadataFieldService moduleMetadataFieldService,
                                        DynamicPublishedPageDefinitionResolver publishedPageDefinitionResolver) {
        this.moduleService = moduleService;
        this.actionService = actionService;
        this.staticModuleCatalog = staticModuleCatalog;
        this.dynamicRecordService = dynamicRecordService;
        this.actionExecutionPolicyService = actionExecutionPolicyService == null
                ? new AllowAllActionExecutionPolicyService()
                : actionExecutionPolicyService;
        this.fileReferenceFieldPolicies = fileReferenceFieldPolicies == null ? List.of() : List.copyOf(fileReferenceFieldPolicies);
        this.pageNavigatorResolver = pageNavigatorResolver == null
                ? new DeclaredPageNavigatorResolver()
                : pageNavigatorResolver;
        this.navigatorSourceCapabilityResolver = navigatorSourceCapabilityResolver;
        this.publishedPageDefinitionResolver = publishedPageDefinitionResolver;
        this.fieldUiControlService = fieldUiControlService;
        this.fieldUiControlPropertyService = fieldUiControlPropertyService;
        this.fieldUiControlBindingService = fieldUiControlBindingService;
    }

    private net.ximatai.muyun.spring.platform.ui.PlatformUiControlRulesService uiControlRulesService;

    @org.springframework.beans.factory.annotation.Autowired
    void setUiControlRulesService(net.ximatai.muyun.spring.platform.ui.PlatformUiControlRulesService service) {
        this.uiControlRulesService = service;
    }

    /**
     * Dynamic page delivery consumes the plan installed at publication time. The provider breaks
     * the intentional catalog-to-context compilation cycle without making a page request rebuild
     * a descriptor from later control-directory edits.
     */
    @org.springframework.beans.factory.annotation.Autowired
    void setExecutionPlanCatalog(ObjectProvider<ModuleExecutionPlanCatalog> executionPlanCatalog) {
        this.executionPlanCatalog = executionPlanCatalog;
    }

    public PlatformModuleRuntimeContext context(String moduleAlias) {
        return context(moduleAlias, true, true);
    }

    PlatformModuleRuntimeContext contextWithoutUiControls(String moduleAlias) {
        return context(moduleAlias, false, true);
    }

    private PlatformModuleRuntimeContext context(String moduleAlias, boolean projectUiControls,
                                                 boolean useInstalledDynamicPlan) {
        String validModuleAlias = PlatformNameRules.requireModuleAlias(moduleAlias);
        PlatformModule module = moduleService.resolveVisibleModule(validModuleAlias);
        Optional<StaticModuleDefinition> staticDefinition = staticModuleCatalog.find(validModuleAlias);
        DynamicModuleDescriptor dynamicDescriptor = dynamicDescriptor(module, validModuleAlias);
        if (module == null && staticDefinition.isEmpty() && dynamicDescriptor == null) {
            throw new PlatformException(PlatformErrorCodes.RESOURCE_NOT_FOUND, 404,
                    "module runtime context not found: " + validModuleAlias);
        }
        ModuleKind moduleKind = moduleKind(module, staticDefinition, dynamicDescriptor);
        List<PlatformModuleRuntimeAction> actions = actions(validModuleAlias, moduleKind, staticDefinition,
                dynamicDescriptor);
        Set<EntityCapability> capabilities = capabilities(staticDefinition, dynamicDescriptor, actions);
        String title = title(module, staticDefinition, dynamicDescriptor, validModuleAlias);
        ModuleExecutionPlanCatalog installedPlanCatalog = useInstalledDynamicPlan
                ? installedExecutionPlanCatalog(moduleKind) : null;
        ResolvedModuleUiDescriptor uiDescriptor = installedPlanCatalog == null
                ? uiDescriptor(validModuleAlias, moduleKind, title, staticDefinition, dynamicDescriptor)
                : installedPlanCatalog.find(validModuleAlias).map(ModuleExecutionPlan::uiDescriptor).orElse(null);
        if (projectUiControls && uiDescriptor != null && uiControlRulesService != null) {
            uiDescriptor = UiControlFormProjection.project(uiDescriptor, uiControlRulesService.snapshot(validModuleAlias).rules());
        }
        return new PlatformModuleRuntimeContext(
                validModuleAlias,
                title,
                moduleKind,
                entryType(module, staticDefinition),
                entryRoute(module, staticDefinition),
                entryExternalUrl(module, staticDefinition),
                mainEntityAlias(staticDefinition, dynamicDescriptor),
                capabilities,
                sortPartitionFields(staticDefinition, dynamicDescriptor),
                abilityCodes(capabilities),
                actions,
                uiDescriptor,
                moduleKind == ModuleKind.DYNAMIC || staticDefinition.map(StaticModuleDefinition::tenantRequired).orElse(false),
                module != null && java.util.Objects.equals(module.getTitle(), title) ? module.titleSource()
                        : staticDefinition.isPresent() ? net.ximatai.muyun.spring.platform.module.ModuleTitleView.declaredSource(validModuleAlias, title) : null,
                !ApplicationService.isGovernanceApplication(PlatformNameRules.applicationAliasOfModuleAlias(validModuleAlias))
                        && (moduleKind == ModuleKind.DYNAMIC ? dynamicDescriptor != null
                        : staticDefinition.map(StaticModuleDefinition::standardRecordSave).orElse(false))
        );
    }

    /**
     * Browser-visible declaration of the same persisted fields used by the sort ability to
     * partition an order sequence.  The browser uses this only to avoid offering invalid drops;
     * the service remains the authority that validates a move.
     */
    private List<String> sortPartitionFields(Optional<StaticModuleDefinition> staticDefinition,
                                             DynamicModuleDescriptor dynamicDescriptor) {
        String staticMainEntityAlias = mainEntityAlias(staticDefinition, null);
        if (staticDefinition.isPresent()) {
            List<String> declaredFields = staticDefinition.get().sortPartitionFields();
            if (!declaredFields.isEmpty()) {
                return declaredFields;
            }
            return staticDefinition.get().entities().stream()
                    .filter(entity -> entity.alias().equals(staticMainEntityAlias))
                    .findFirst()
                    .map(EntityDefinition::sortPartitionFields)
                    .orElse(List.of());
        }
        if (dynamicDescriptor == null) return List.of();
        return dynamicDescriptor.entities().stream()
                .filter(entity -> entity.entityAlias().equals(dynamicDescriptor.mainEntityAlias()))
                .findFirst()
                .map(DynamicEntityDescriptor::sortPartitionFields)
                .orElse(List.of());
    }

    /** Compiles a transient tree against one runtime snapshot without installing a published plan. */
    public ResolvedModuleUiDescriptor previewDynamicPageDescriptor(PlatformPageDefinition page,
                                                                    PlatformPresentationRevision revision,
                                                                    String uiTreeJson) {
        return previewDynamicPageDescriptor(page, revision, uiTreeJson, List.of());
    }

    public ResolvedModuleUiDescriptor previewDynamicPageDescriptor(PlatformPageDefinition page,
            PlatformPresentationRevision revision, String uiTreeJson,
            List<FieldDefinition> newFields) {
        return previewDynamicPageDescriptor(page, revision, uiTreeJson, newFields, List.of());
    }

    public record PreviewChild(String alias, String title, List<FieldDefinition> fields) {}

    public ResolvedModuleUiDescriptor previewDynamicPageDescriptor(PlatformPageDefinition page,
            PlatformPresentationRevision revision, String uiTreeJson, List<FieldDefinition> newFields,
            List<PreviewChild> children) {
        String validModuleAlias = PlatformNameRules.requireModuleAlias(page.getModuleAlias());
        PlatformModule module = moduleService.resolveVisibleModule(validModuleAlias);
        DynamicModuleDescriptor dynamicDescriptor = dynamicDescriptor(module, validModuleAlias);
        if (module == null || module.getModuleKind() != ModuleKind.DYNAMIC || dynamicDescriptor == null) {
            throw new PlatformException(PlatformErrorCodes.RESOURCE_NOT_FOUND, 404,
                    "dynamic module runtime context not found: " + validModuleAlias);
        }
        if (!newFields.isEmpty()) {
            DynamicModuleDescriptor source = dynamicDescriptor;
            dynamicDescriptor = new DynamicModuleDescriptor(source.moduleAlias(), source.title(), source.mainEntityAlias(),
                    source.actions(), source.entities().stream().map(entity -> {
                        if (!entity.entityAlias().equals(source.mainEntityAlias())) return entity;
                        var fields = new java.util.ArrayList<>(entity.fields());
                        var names = fields.stream().map(DynamicFieldDescriptor::fieldName)
                                .collect(java.util.stream.Collectors.toSet());
                        newFields.forEach(field -> {
                            if (!names.add(field.fieldName())) throw new IllegalArgumentException("新增字段与已有字段重复");
                            fields.add(DynamicFieldDescriptor.from(field));
                        });
                        return new DynamicEntityDescriptor(entity.entityAlias(), entity.title(), entity.capabilities(),
                                entity.sortPartitionFields(), fields, entity.formulaRules(), entity.actions(), entity.views(),
                                entity.associationViews(), entity.fileReferences());
                    }).toList(), source.relations(), source.references(), source.associationViews());
        }
        if (!children.isEmpty()) {
            var entities = new java.util.ArrayList<>(dynamicDescriptor.entities());
            var relations = new java.util.ArrayList<>(dynamicDescriptor.relations());
            var associations = new java.util.ArrayList<>(dynamicDescriptor.associationViews());
            for (var child : children) {
                if (entities.stream().anyMatch(entity -> entity.entityAlias().equals(child.alias())))
                    throw new IllegalArgumentException("新增明细表与已有实体重复");
                entities.add(new DynamicEntityDescriptor(child.alias(), child.title(), java.util.Set.of(),
                        child.fields().stream().map(DynamicFieldDescriptor::from).toList(),
                        List.of(), List.of(), List.of(), List.of()));
                relations.add(new DynamicRelationDescriptor(
                        child.alias(), dynamicDescriptor.mainEntityAlias(), child.alias(), "parentId", true, true));
                associations.add(new DynamicAssociationViewDescriptor(
                        child.alias(), dynamicDescriptor.mainEntityAlias(), validModuleAlias, child.alias(),
                        AssociationViewDisplayMode.INLINE_LIST,
                        child.alias(), null, EntityViewType.LIST, true));
            }
            dynamicDescriptor = new DynamicModuleDescriptor(dynamicDescriptor.moduleAlias(), dynamicDescriptor.title(),
                    dynamicDescriptor.mainEntityAlias(), dynamicDescriptor.actions(), entities, relations,
                    dynamicDescriptor.references(), associations);
        }
        ModuleDefinition facts = installedModule(validModuleAlias);
        if (facts != null && (!newFields.isEmpty() || !children.isEmpty())) {
            var candidateEntities = new java.util.ArrayList<EntityDefinition>();
            for (var entity : facts.entities()) {
                var fields = new java.util.ArrayList<>(entity.fields());
                if (entity.alias().equals(facts.mainEntityAlias())) fields.addAll(newFields);
                candidateEntities.add(new EntityDefinition(entity.alias(), entity.schemaName(), entity.tableName(),
                        entity.name(), fields, entity.capabilities(), entity.formulaRules(), entity.tenantUniqueConstraints(),
                        entity.sortPartitionFields(), entity.fileReferences(), entity.businessCodes(), entity.conditionalIndexes()));
            }
            for (var child : children) candidateEntities.add(new EntityDefinition(child.alias(), child.alias(), child.title(), child.fields()));
            facts = facts.toBuilder().entities(candidateEntities).build();
        }
        ModuleUiDefinition definition = PageRevisionModuleUiDefinitionAdapter.fromPreviewRevision(page, revision,
                uiTreeJson, pageCompilationContext(dynamicDescriptor, module.getOverviewMode()));
        var descriptor = compileDynamicPageDescriptor(validModuleAlias, title(module, Optional.empty(), dynamicDescriptor,
                validModuleAlias), dynamicDescriptor, definition, facts);
        return uiControlRulesService == null ? descriptor : UiControlFormProjection.project(descriptor,
                uiControlRulesService.snapshot(validModuleAlias).rules());
    }

    /**
     * Compiles the installed dynamic runtime and the published WEB UI snapshot into immutable
     * server execution facts.  The plan intentionally carries no request or SQL state.
     */
    public Optional<ModuleExecutionPlan> dynamicExecutionPlan(String moduleAlias) {
        if (dynamicRecordService == null) {
            return Optional.empty();
        }
        String validAlias = PlatformNameRules.requireModuleAlias(moduleAlias);
        DynamicModuleDescriptor dynamicDescriptor = dynamicRecordService.describe(validAlias);
        Optional<DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage> publishedPage =
                publishedPageDefinitionResolver == null ? Optional.empty()
                        : publishedPageDefinitionResolver.resolveWebGlobal(dynamicDescriptor);
        if (publishedPage.isPresent()) {
            // Plans retain the published base descriptor. Request-time UI rules are projected by
            // context(), so they remain removable and never become part of an installed plan.
            PlatformModuleRuntimeContext runtimeContext = context(validAlias, false, false);
            if (runtimeContext.moduleKind() != ModuleKind.DYNAMIC || runtimeContext.uiDescriptor() == null) {
                return Optional.empty();
            }
            return Optional.of(compiledPublishedPageExecutionPlan(validAlias, dynamicDescriptor, runtimeContext.uiDescriptor(),
                    publishedPage.get()));
        }
        return Optional.empty();
    }

    /** Compiles transactional metadata without installing it into the shared runtime. */
    public Optional<ModuleExecutionPlan> pendingDynamicExecutionPlan(ModuleDefinition candidate) {
        DynamicModuleDescriptor dynamic = DynamicModuleDescriptor.from(candidate);
        if (publishedPageDefinitionResolver == null) return Optional.empty();
        return publishedPageDefinitionResolver.resolveWebGlobal(dynamic).map(page -> {
            ResolvedModuleUiDescriptor descriptor = compileDynamicPageDescriptor(dynamic.moduleAlias(),
                    page.page().getTitle(), dynamic, page.definition(), candidate);
            return compiledPublishedPageExecutionPlan(dynamic.moduleAlias(), dynamic, descriptor, page);
        });
    }

    private ModuleExecutionPlanCatalog installedExecutionPlanCatalog(ModuleKind moduleKind) {
        if (moduleKind != ModuleKind.DYNAMIC || executionPlanCatalog == null) {
            return null;
        }
        return executionPlanCatalog.getIfAvailable();
    }

    private ModuleExecutionPlan compiledPublishedPageExecutionPlan(
            String moduleAlias,
            DynamicModuleDescriptor dynamicDescriptor,
            ResolvedModuleUiDescriptor descriptor,
            DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage publishedPage) {
        DynamicEntityDescriptor mainEntity = dynamicDescriptor.entities().stream()
                .filter(entity -> dynamicDescriptor.mainEntityAlias().equals(entity.entityAlias()))
                .findFirst().orElseThrow(() -> new IllegalStateException(
                        "dynamic runtime has no main entity: " + moduleAlias));
        List<ResolvedViewFieldDescriptor> listViewFields = descriptor.page() == null || descriptor.page().list() == null
                || descriptor.page().list().fields() == null ? List.of() : descriptor.page().list().fields().fields();
        List<ResolvedViewFieldDescriptor> formViewFields = descriptor.page() == null || descriptor.page().detail() == null
                || descriptor.page().detail().editor() == null ? List.of() : descriptor.page().detail().editor().fields();
        List<String> listFields = listViewFields.stream()
                .filter(field -> field.fieldRef().relationCode() == null)
                .filter(field -> !Boolean.FALSE.equals(field.visible().constant()))
                .map(field -> field.fieldRef().fieldName()).distinct().toList();
        List<String> quickSearchFields = listFields.stream().filter(field -> isSearchableText(mainEntity, field)).toList();
        if (descriptor.page() != null && descriptor.page().template() == ModulePageTemplate.FLAT_MANAGEMENT
                && descriptor.page().explorer() != null) {
            var explorer = descriptor.page().explorer();
            quickSearchFields = java.util.stream.Stream.of(explorer.titleField(), explorer.secondaryField())
                    .filter(java.util.Objects::nonNull).distinct()
                    .filter(field -> isSearchableText(mainEntity, field)).toList();
        }
        if (descriptor.page() != null && descriptor.page().quickSearchFields() != null) {
            quickSearchFields = descriptor.page().quickSearchFields();
            if (quickSearchFields.stream().anyMatch(field -> !isSearchableText(mainEntity, field)))
                throw new IllegalArgumentException("Quick search requires searchable text fields");
        }
        List<PageContextBindingDefinition> bindings = descriptor.page() == null || descriptor.page().navigator() == null
                ? List.of() : descriptor.page().navigator().contextBindings().stream()
                .map(binding -> new PageContextBindingDefinition(binding.source(), binding.sourceKey(), binding.target(),
                        binding.targetKey(), binding.targetNavigatorLevelKey(), binding.targetPickerFieldKey(),
                        binding.navigatorListQueryMode()))
                .toList();
        List<String> externalCriteriaKeys = bindings.stream()
                .filter(binding -> binding.target() == PageContextTarget.LIST_QUERY)
                .filter(binding -> binding.source() != PageContextSource.SESSION)
                .map(PageContextBindingDefinition::targetKey).distinct().toList();
        QuerySchema querySchema = MetadataQuerySchemas.from(moduleAlias, mainEntity, quickSearchFields, externalCriteriaKeys);
        List<ModuleMutationFieldValidation> validations = formViewFields.stream()
                .filter(field -> field.fieldRef().relationCode() == null)
                .map(field -> new ModuleMutationFieldValidation(null, field.fieldRef().fieldName(),
                        Boolean.TRUE.equals(field.readOnly().constant()),
                        !Boolean.TRUE.equals(field.readOnly().constant())
                                && (Boolean.TRUE.equals(field.required().constant())
                                    || isRequired(mainEntity, field.fieldRef().fieldName()))))
                .toList();
        String versionKey = "dynamic-runtime-" + dynamicRecordService.runtimeRevision(moduleAlias)
                + "-page-" + publishedPage.revision().getId()
                + "-r" + publishedPage.revision().getRevisionNo();
        java.util.Set<String> readFields = new java.util.LinkedHashSet<>(listFields);
        if (descriptor.page() != null && descriptor.page().detail() != null) {
            var detail = descriptor.page().detail();
            java.util.stream.Stream.concat(
                    detail.display() == null ? java.util.stream.Stream.<ResolvedViewFieldDescriptor>empty() : detail.display().fields().stream(),
                    formViewFields.stream())
                    .filter(field -> field.fieldRef().relationCode() == null)
                    .filter(field -> !Boolean.FALSE.equals(field.visible().constant()))
                    .map(field -> field.fieldRef().fieldName()).forEach(readFields::add);
        }
        readFields.addAll(quickSearchFields);
        if (descriptor.page() != null && descriptor.page().explorer() != null) {
            readFields.add(descriptor.page().explorer().titleField());
            if (descriptor.page().explorer().secondaryField() != null) readFields.add(descriptor.page().explorer().secondaryField());
        }
        return new ModuleExecutionPlan(moduleAlias, versionKey, descriptor,
                new ResolvedModuleReadModel(moduleAlias, dynamicDescriptor.mainEntityAlias(), readFields.stream()
                        .map(field -> new ResolvedModuleReadField(dynamicDescriptor.mainEntityAlias(), null, field, false))
                        .toList()),
                bindings, QueryDescriptor.builder(moduleAlias).build(), querySchema, List.of(), List.of(), null, null,
                List.of(), bindings.stream().filter(binding -> binding.target() == PageContextTarget.MUTATION_CONSTRAINT)
                        .toList(), validations, List.of(),
                mainEntity.capabilities().contains(EntityCapability.DATA_SCOPE.name()));
    }

    private static boolean isSearchableText(DynamicEntityDescriptor entity, String fieldName) {
        return entity.fields().stream().filter(field -> fieldName.equals(field.fieldName()))
                .anyMatch(field -> field.type() == net.ximatai.muyun.spring.dynamic.metadata.FieldType.STRING
                        || field.type() == net.ximatai.muyun.spring.dynamic.metadata.FieldType.TEXT);
    }

    private static boolean isRequired(DynamicEntityDescriptor entity, String fieldName) {
        return entity.fields().stream().filter(field -> fieldName.equals(field.fieldName()))
                .anyMatch(DynamicFieldDescriptor::required);
    }

    /** Returns the startup-visible dynamic modules so their published plans are installed eagerly. */
    public List<String> dynamicModuleAliases() {
        return moduleService.listVisibleModules().stream()
                .filter(module -> module.getModuleKind() == ModuleKind.DYNAMIC)
                .map(PlatformModule::getAlias)
                .filter(this::hasInstalledDynamicRuntime)
                .toList();
    }

    /** Keeps a stale platform-module row from preventing the whole runtime from starting. */
    private boolean hasInstalledDynamicRuntime(String moduleAlias) {
        if (dynamicRecordService == null) return false;
        try {
            dynamicRecordService.describe(moduleAlias);
            return true;
        } catch (ModuleDefinitionException exception) {
            if (exception instanceof UnknownDynamicModuleException) {
                return false;
            }
            throw exception;
        }
    }

    /**
     * Resolves the page-runtime declaration used by the standard form upload endpoint.
     * A ticket can only be issued for a file-reference field that the same module runtime
     * exposes to the browser, for either static or dynamic modules.
     */
    public boolean declaresFileReference(String moduleAlias, String relationCode, String fieldName) {
        return fileReference(moduleAlias, relationCode, fieldName) != null;
    }

    /** Resolves the declared file-reference contract used by storage-specific upload transports. */
    public ResolvedFileReferenceFieldDescriptor fileReference(String moduleAlias, String relationCode, String fieldName) {
        ResolvedModuleUiDescriptor descriptor = context(moduleAlias).uiDescriptor();
        if (descriptor == null) return null;
        return descriptor.fileReferences().stream().filter(reference ->
                java.util.Objects.equals(reference.fieldRef().relationCode(), relationCode)
                        && java.util.Objects.equals(reference.fieldRef().fieldName(), fieldName))
                .findFirst().orElse(null);
    }

    private ObjectProvider<net.ximatai.muyun.spring.ability.CrudAbility<?>> fileReferenceRecordAbilities;

    @Autowired
    void setFileReferenceRecordAbilities(ObjectProvider<net.ximatai.muyun.spring.ability.CrudAbility<?>> abilities) {
        this.fileReferenceRecordAbilities = abilities;
    }

    /** Reads the declared target entity, never a field value supplied in the browser draft. Policy owns admission. */
    public Map<String, Object> fileReferenceRecordFacts(String moduleAlias, String relationCode, String recordId,
                                                       net.ximatai.muyun.spring.common.platform.ModuleRecordFacts facts) {
        if (relationCode == null) return facts.read(moduleAlias, recordId);
        var relation = context(moduleAlias).uiDescriptor().detailRelations().stream()
                .filter(value -> relationCode.equals(value.code())).findFirst()
                .orElseThrow(() -> new PlatformAccessDeniedException("file reference relation is unavailable"));
        String targetModule = relation.targetModuleAlias();
        var staticTarget = staticModuleCatalog.find(targetModule);
        if (staticTarget.isPresent()) {
            Class<?> model = staticTarget.get().entityModelClasses().get(relation.targetEntityAlias());
            var ability = fileReferenceRecordAbilities.orderedStream().filter(value -> model != null && model.equals(value.modelClass()))
                    .findFirst().orElseThrow(() -> new PlatformAccessDeniedException("file reference entity is unavailable"));
            return facts.read(ability.getModuleAlias(), recordId);
        }
        var record = dynamicRecordService.select(targetModule, relation.targetEntityAlias(), recordId);
        if (record == null) throw new PlatformAccessDeniedException("file reference record is unavailable");
        Map<String, Object> values = new LinkedHashMap<>(record.getValues());
        values.put("id", record.getId());
        values.put("tenantId", record.getTenantId());
        return values;
    }

    private ResolvedModuleUiDescriptor uiDescriptor(String moduleAlias,
                                                    ModuleKind moduleKind,
                                                    String title,
                                                    Optional<StaticModuleDefinition> staticDefinition,
                                                    DynamicModuleDescriptor dynamicDescriptor) {
        if (moduleKind == ModuleKind.DYNAMIC) {
            return dynamicUiDescriptor(moduleAlias, title, dynamicDescriptor);
        }
        ResolvedModuleUiDescriptor descriptor = staticDefinition
                .map(definition -> ModuleUiDescriptorCompiler.compile(definition, this::referencePickerMode))
                .orElse(null);
        return descriptor == null ? null : ModuleUiTextLocations.withConfiguredSources(
                descriptor.withPage(resolvePage(moduleAlias, moduleKind, descriptor.page()))
                        .withFileReferences(descriptor.fileReferences().stream()
                                .map(reference -> withFieldAccess(moduleAlias, reference)).toList()), false);
    }

    private ResolvedModuleUiDescriptor dynamicUiDescriptor(String moduleAlias,
                                                           String title,
                                                           DynamicModuleDescriptor dynamicDescriptor) {
        Optional<ModuleUiDefinition> publishedDefinition = publishedPageDefinitionResolver == null ? Optional.empty()
                : publishedPageDefinitionResolver.resolveWebGlobal(dynamicDescriptor)
                        .map(DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage::definition);
        if (publishedDefinition.isPresent()) {
            return compileDynamicPageDescriptor(moduleAlias, title, dynamicDescriptor, publishedDefinition.get());
        }
        return null;
    }

    private ResolvedModuleUiDescriptor compileDynamicPageDescriptor(String moduleAlias,
                                                                     String title,
                                                                     DynamicModuleDescriptor dynamicDescriptor,
                                                                     ModuleUiDefinition definition) {
        return compileDynamicPageDescriptor(moduleAlias, title, dynamicDescriptor, definition,
                installedModule(moduleAlias));
    }

    private ResolvedModuleUiDescriptor compileDynamicPageDescriptor(String moduleAlias,
                                                                     String title,
                                                                     DynamicModuleDescriptor dynamicDescriptor,
                                                                     ModuleUiDefinition definition, ModuleDefinition facts) {
        if (definition.managedActions()) {
            var available = actions(moduleAlias, ModuleKind.DYNAMIC, Optional.empty(), dynamicDescriptor);
            PageActionOperation.validate(definition, code -> available.stream()
                    .filter(action -> code.equals(action.actionCode()))
                    .map(action -> action.actionLevel().name()).findFirst().orElse(null));
        }

        if (definition.page() != null) {
            var main = dynamicDescriptor.entities().stream()
                    .filter(entity -> dynamicDescriptor.mainEntityAlias().equals(entity.entityAlias()))
                    .findFirst().orElseThrow();
            var required = switch (definition.page().template()) {
                case TREE_MANAGEMENT -> Set.of(EntityCapability.TREE, EntityCapability.SORT);
                case FLAT_MANAGEMENT -> Set.of(EntityCapability.SORT);
                default -> Set.<EntityCapability>of();
            };
            for (var capability : required) {
                if (!main.capabilities().contains(capability.name())) {
                    throw new IllegalArgumentException("页面模式缺少实体能力：" + capability.name());
                }
            }
        }
        if (definition.page() != null && definition.page().quickSearchFields() != null) {
            DynamicEntityDescriptor main = dynamicDescriptor.entities().stream()
                    .filter(entity -> dynamicDescriptor.mainEntityAlias().equals(entity.entityAlias())).findFirst().orElseThrow();
            for (String field : definition.page().quickSearchFields()) {
                if (!isSearchableText(main, field)) throw new IllegalArgumentException("快速查询仅支持文本字段：" + field);
            }
        }
        validateDynamicListQuerySummaryFields(moduleAlias, definition, dynamicDescriptor, facts);
        List<DynamicDetailRelationTarget> relationTargets = dynamicDetailRelationTargets(moduleAlias, dynamicDescriptor,
                definition.detailRelations());
        java.util.Map<ViewFieldRef, FieldValueType> fieldTypes = new java.util.LinkedHashMap<>(
                dynamicMainFieldTypes(dynamicDescriptor));
        validatePageReferenceFields(moduleAlias, definition, fieldTypes);
        java.util.Map<String, ResolvedOptionFieldDescriptor> optionFields = new java.util.LinkedHashMap<>(
                dynamicOptionFields(dynamicDescriptor));
        java.util.Map<String, ResolvedReferenceFieldDescriptor> referenceFields = new java.util.LinkedHashMap<>(
                dynamicReferenceFields(dynamicDescriptor));
        java.util.Map<ViewFieldRef, ResolvedOptionFieldDescriptor> relationOptionFields = new java.util.LinkedHashMap<>();
        java.util.Map<ViewFieldRef, ResolvedReferenceFieldDescriptor> relationReferenceFields = new java.util.LinkedHashMap<>();
        relationTargets.stream().filter(DynamicDetailRelationTarget::aggregateChild).forEach(target ->
                mergeDynamicRelationEditorFacts(moduleAlias, target, fieldTypes, relationOptionFields, relationReferenceFields));
        ResolvedModuleUiDescriptor descriptor = ModuleUiDescriptorCompiler.compileDynamicRelationEditors(
                withDynamicRelationEditors(definition, relationTargets), ModuleKind.DYNAMIC, title,
                optionFields, referenceFields,
                dynamicRecordLabelField(dynamicDescriptor), fieldTypes, dynamicFieldControls(definition),
                relationOptionFields, relationReferenceFields, dynamicSortPartitionFields(dynamicDescriptor));
        Set<ViewFieldRef> protectedFields = new java.util.LinkedHashSet<>();
        dynamicDescriptor.entities().forEach(entity -> entity.fields().stream()
                .filter(field -> field.encrypted() || field.signed() || field.maskingPolicy() != null)
                .forEach(field -> protectedFields.add(new ViewFieldRef(
                        entity.entityAlias().equals(dynamicDescriptor.mainEntityAlias()) ? null : entity.entityAlias(),
                        field.fieldName(), null))));
        relationTargets.forEach(target -> target.entity().fields().stream()
                .filter(field -> field.encrypted() || field.signed() || field.maskingPolicy() != null)
                .forEach(field -> protectedFields.add(ViewFieldRef.relation(target.entity().entityAlias(), field.fieldName()))));
        descriptor = AssistantFieldPolicyProjection.protect(descriptor, protectedFields);
        Map<ViewFieldRef, net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition> writeFields = new LinkedHashMap<>();
        if (facts != null) writeFields.putAll(ModelFieldProjection.fields(facts.entities(), facts.mainEntityAlias()));
        relationTargets.stream().filter(DynamicDetailRelationTarget::aggregateChild).forEach(target ->
                dynamicEntityFields(target.view().targetModuleAlias(), target.entity().entityAlias(), facts).forEach(field ->
                        writeFields.put(ViewFieldRef.relation(target.entity().entityAlias(), field.fieldName()), field)));
        descriptor = ModelFieldProjection.project(descriptor, writeFields, facts == null ? Map.of() : ModelFieldProjection.codeFields(facts.entities(), facts.mainEntityAlias()));
        // Formula projection needs the resolved aggregate-child relation code and its child editor
        // fields. Attach them before compiling browser-visible business rules.
        descriptor = descriptor.withDetailRelations(dynamicDetailRelations(moduleAlias, relationTargets));
        descriptor = BusinessRuleFormProjection.projectLenient(descriptor,
                dynamicMainFormulaRules(facts, dynamicDescriptor.mainEntityAlias()));
        if (definition.page() instanceof ListDetailCardPageDefinition listPage && listPage.list().querySummaries().stream()
                .anyMatch(summary -> summary.source() == PageListQuerySummaryDefinition.Source.GROUPED)) {
            descriptor = ModuleUiDescriptorCompiler.withListQuerySummaryTitles(descriptor,
                    dynamicEntityFields(moduleAlias, dynamicDescriptor.mainEntityAlias(), facts));
        }
        descriptor = PageActionInvocationCompiler.bind(descriptor, actions(moduleAlias, ModuleKind.DYNAMIC, Optional.empty(), dynamicDescriptor).stream()
                .collect(java.util.stream.Collectors.toMap(PlatformModuleRuntimeAction::actionCode, PlatformModuleRuntimeAction::invocations)));
        return ModuleUiTextLocations.withConfiguredSources(descriptor.withPage(resolvePage(moduleAlias, ModuleKind.DYNAMIC, descriptor.page())), true);
    }

    /**
     * Dynamic publication resolves only controls explicitly requested by the page definition.
     * Built-in static aliases remain available for source compatibility, while directory-owned
     * aliases must be present and executable in the current control catalog before publication.
     */
    private Map<String, ResolvedFieldControlDescriptor> dynamicFieldControls(ModuleUiDefinition definition) {
        Map<String, ResolvedFieldControlDescriptor> controls = new LinkedHashMap<>(FieldControlDescriptorCatalog.standard());
        if (fieldUiControlService == null || fieldUiControlPropertyService == null || fieldUiControlBindingService == null) {
            return Map.copyOf(controls);
        }
        List<String> aliases = explicitFieldControlAliases(definition).stream().sorted().toList();
        if (aliases.isEmpty()) {
            return Map.copyOf(controls);
        }
        List<net.ximatai.muyun.spring.platform.metadata.FieldUiControl> configured =
                fieldUiControlService.listEnabledByAliases(aliases);
        Map<String, ResolvedFieldControlDescriptor> configuredDescriptors = FieldControlDescriptorCatalog.fromConfigured(
                configured, fieldUiControlPropertyService.listByFieldUiControlAliases(aliases),
                fieldUiControlBindingService.listByFieldUiControlAliases(aliases));
        for (String alias : aliases) {
            if (FieldControlDescriptorCatalog.isDirectoryManagedAlias(alias)
                    && !configuredDescriptors.containsKey(alias)) {
                throw new IllegalArgumentException("configured field control alias is unavailable: " + alias);
            }
        }
        controls.putAll(configuredDescriptors);
        return Map.copyOf(controls);
    }

    private static Set<String> explicitFieldControlAliases(ModuleUiDefinition definition) {
        if (definition == null) return Set.of();
        LinkedHashSet<String> aliases = new LinkedHashSet<>();
        if (definition.defaultEditor() != null) {
            definition.defaultEditor().fields().forEach(field -> addFieldControlAlias(aliases, field));
        }
        definition.editorSurfaces().forEach(surface -> surface.editor().fields()
                .forEach(field -> addFieldControlAlias(aliases, field)));
        definition.editorContributions().forEach(contribution -> contribution.editor().fields()
                .forEach(field -> addFieldControlAlias(aliases, field)));
        if (definition.page() == null) return Set.copyOf(aliases);
        switch (definition.page()) {
            case FlatManagementPageDefinition flat -> addPageFieldControlAliases(aliases, flat.detail());
            case ListDetailCardPageDefinition card -> {
                card.list().list().fields().forEach(field -> addFieldControlAlias(aliases, field));
                addPageFieldControlAliases(aliases, card.detail());
            }
            case TreeManagementPageDefinition tree -> addPageFieldControlAliases(aliases, tree.detail());
        }
        return Set.copyOf(aliases);
    }

    private static void addPageFieldControlAliases(Set<String> aliases, PageDetailDefinition detail) {
        if (detail == null) return;
        if (detail.display() != null) detail.display().fields().forEach(field -> addFieldControlAlias(aliases, field));
        if (detail.editor() != null) detail.editor().fields().forEach(field -> addFieldControlAlias(aliases, field));
    }

    private static void addFieldControlAlias(Set<String> aliases, ViewFieldDefinition field) {
        if (field != null && field.uiType() != null && !field.uiType().isBlank()) {
            aliases.add(field.uiType());
        }
    }

    private List<net.ximatai.muyun.spring.common.formula.FormulaRule> dynamicMainFormulaRules(
            ModuleDefinition facts, String mainEntityAlias) {
        return Optional.ofNullable(facts)
                .flatMap(module -> module.entities().stream()
                        .filter(entity -> mainEntityAlias.equals(entity.alias())).findFirst())
                .map(net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition::orderedFormulaRules)
                .orElse(List.of()).stream()
                .map(net.ximatai.muyun.spring.dynamic.metadata.EntityFormulaRuleDefinition::toRuntimeRule)
                .toList();
    }

    private void validateDynamicListQuerySummaryFields(String moduleAlias, ModuleUiDefinition definition,
                                                       DynamicModuleDescriptor descriptor, ModuleDefinition module) {
        if (!(definition.page() instanceof ListDetailCardPageDefinition page)) return;
        if (page.list().querySummaries().stream().noneMatch(summary -> summary.source() == PageListQuerySummaryDefinition.Source.SUM
                || summary.source() == PageListQuerySummaryDefinition.Source.GROUPED)) return;
        if (module == null) throw new IllegalArgumentException("dynamic module has no main entity field facts: " + moduleAlias);
        List<FieldDefinition> fields = module.entities().stream()
                .filter(entity -> descriptor.mainEntityAlias().equals(entity.alias())).findFirst()
                .map(net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition::fields).orElseThrow(() ->
                        new IllegalArgumentException("dynamic module has no main entity field facts: " + moduleAlias));
        page.list().querySummaries().stream()
                .filter(summary -> summary.source() == PageListQuerySummaryDefinition.Source.SUM)
                .forEach(summary -> ListQuerySummaryFieldCatalog.requireEligible(summary.fieldName(), fields,
                        moduleAlias + ".querySummaries"));
        java.util.Map<String, net.ximatai.muyun.spring.common.option.OptionFieldDefinition> options = fields.stream()
                .filter(field -> field.dictionaryBinding() != null).collect(java.util.stream.Collectors.toMap(
                        net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition::fieldName,
                        field -> new net.ximatai.muyun.spring.common.option.OptionFieldDefinition(field.fieldName(),
                                field.dictionaryBinding().toOptionBinding(), field.dictionaryBinding().selectionMode())));
        java.util.Map<String, net.ximatai.muyun.spring.ability.reference.ReferencePlan> references = module.references().stream()
                .filter(reference -> descriptor.mainEntityAlias().equals(reference.sourceEntityAlias()))
                .collect(java.util.stream.Collectors.toMap(reference -> reference.sourceField(), reference -> reference.plan(),
                        (left, ignored) -> left));
        page.list().querySummaries().stream()
                .filter(summary -> summary.source() == PageListQuerySummaryDefinition.Source.GROUPED)
                .forEach(summary -> {
                    ListQuerySummaryGroupFieldCatalog.requireEligible(summary.groupByField(), fields, options, references,
                            moduleAlias + ".querySummaries");
                    if (summary.fieldName() != null) ListQuerySummaryFieldCatalog.requireEligible(summary.fieldName(), fields,
                            moduleAlias + ".querySummaries");
                });
    }

    private ModuleDefinition installedModule(String moduleAlias) {
        return dynamicRecordService == null ? null : dynamicRecordService.moduleDefinitions().stream()
                .filter(module -> moduleAlias.equals(module.moduleAlias())).findFirst().orElse(null);
    }

    private List<FieldDefinition> dynamicEntityFields(String moduleAlias, String entityAlias, ModuleDefinition candidate) {
        if (candidate != null && candidate.moduleAlias().equals(moduleAlias))
            return candidate.entities().stream().filter(entity -> entityAlias.equals(entity.alias()))
                    .findFirst().map(EntityDefinition::fields).orElse(List.of());
        return dynamicEntityFields(moduleAlias, entityAlias);
    }

    private List<FieldDefinition> dynamicEntityFields(
            String moduleAlias, String entityAlias) {
        return dynamicRecordService.moduleDefinitions().stream().filter(module -> moduleAlias.equals(module.moduleAlias()))
                .findFirst().flatMap(module -> module.entities().stream()
                        .filter(entity -> entityAlias.equals(entity.alias())).findFirst())
                .map(net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition::fields).orElse(List.of());
    }

    private DynamicPageCompilationContext pageCompilationContext(DynamicModuleDescriptor descriptor,
                                                                  DynamicModuleOverviewMode mode) {
        DynamicPageCompilationContext context = DynamicPageCompilationContext.from(descriptor, mode);
        if (dynamicRecordService == null) return context;
        PageReferenceFieldCatalogService catalog = new PageReferenceFieldCatalogService(dynamicRecordService, staticModuleCatalog);
        return context.withReferenceFieldTitleResolver(path -> catalog.title(descriptor.moduleAlias(), path));
    }

    private void validatePageReferenceFields(String moduleAlias, ModuleUiDefinition definition,
                                             Map<ViewFieldRef, FieldValueType> fieldTypes) {
        if (definition.page() == null || dynamicRecordService == null) return;
        PageReferenceFieldCatalogService catalog = new PageReferenceFieldCatalogService(dynamicRecordService, staticModuleCatalog);
        java.util.stream.Stream<ViewDefinition> views;
        if (definition.page() instanceof ListDetailCardPageDefinition page) {
            views = java.util.stream.Stream.of(page.list().list(), page.detail().display(), page.detail().editor());
        } else if (definition.page() instanceof FlatManagementPageDefinition page) {
            views = java.util.stream.Stream.of(page.detail().display(), page.detail().editor());
        } else if (definition.page() instanceof TreeManagementPageDefinition page) {
            views = java.util.stream.Stream.of(page.detail().display(), page.detail().editor());
        } else {
            views = java.util.stream.Stream.empty();
        }
        views.filter(java.util.Objects::nonNull).flatMap(view -> view.fields().stream()).map(ViewFieldDefinition::fieldRef)
                .filter(field -> field.relationCode() == null && field.fieldName().contains("."))
                .forEach(field -> {
                    PageReferencePathCompiler.compile(catalog.rootTarget(moduleAlias), field.fieldName());
                    String parent = field.fieldName().substring(0, field.fieldName().lastIndexOf('.'));
                    PageReferenceFieldCatalog.Field terminal = catalog.list(moduleAlias, parent).fields().stream()
                            .filter(candidate -> field.fieldName().equals(candidate.name())).findFirst()
                            .orElseThrow(() -> new IllegalArgumentException(
                                    "page reference terminal field does not exist or is protected: " + field.fieldName()));
                    fieldTypes.put(field, terminal.valueType() == null ? FieldValueType.STRING : terminal.valueType());
                });
    }

    private Map<String, List<String>> dynamicSortPartitionFields(DynamicModuleDescriptor descriptor) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        descriptor.entities().forEach(entity -> result.put(entity.entityAlias(), entity.sortPartitionFields()));
        return Map.copyOf(result);
    }

    private List<net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationDescriptor> dynamicDetailRelations(
            String moduleAlias, List<DynamicDetailRelationTarget> targets) {
        if (targets.isEmpty()) return List.of();
        return targets.stream().map(target -> {
            PageDetailRelationDefinition selection = target.selection();
            var view = target.view();
            DynamicEntityDescriptor targetEntity = target.entity();
            java.util.Map<String, net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListField> targetFields =
                    dynamicRelationReadableFields(targetEntity);
            List<net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListField> selectedFields = selection.listFields().isEmpty()
                    ? List.of()
                    : selection.listFields().stream().map(fieldName -> {
                        net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListField field = targetFields.get(fieldName);
                        if (field == null) {
                            throw new IllegalArgumentException("page revision relation field is unavailable: "
                                    + selection.code() + "." + fieldName);
                        }
                        return selection.applyColumnProperties(field);
                    }).toList();
            var projection = new net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListProjection(null,
                    selectedFields);
            var query = new net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationQueryContract(
                    "/" + moduleAlias + "/view/{id}/associations/" + view.code() + "/query", null, null,
                    true, view.queryable(), projection,
                    MetadataQuerySchemas.from(view.targetModuleAlias(), targetEntity, List.of()), false, null);
            boolean aggregateChild = target.aggregateChild();
            var mutations = aggregateChild ? new net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationMutationContract(
                    true, true, true, PlatformAction.CREATE.code(), PlatformAction.UPDATE.code(), PlatformAction.DELETE.code()) : null;
            var editing = aggregateChild
                    ? new net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationEditing(
                    net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationEditing.Mode.INLINE,
                    net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationEditing.SaveMode.AGGREGATE_DRAFT, false)
                    : net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationEditing.DEFAULT;
            return new net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationDescriptor(
                    selection.code(), selection.title(), !aggregateChild, moduleAlias, view.sourceEntityAlias(),
                    view.targetModuleAlias(), view.targetEntityAlias(), view.relationCode(), query, mutations, null,
                    editing, true, aggregateChild ? selection.code() : null, projection, List.of(),
                    net.ximatai.muyun.spring.platform.ui.ResolvedUiRule.constant(Boolean.TRUE));
        }).toList();
    }

    private List<DynamicDetailRelationTarget> dynamicDetailRelationTargets(
            String moduleAlias, DynamicModuleDescriptor sourceModule, List<PageDetailRelationDefinition> configured) {
        if (configured == null || configured.isEmpty()) return List.of();
        java.util.Map<String, DynamicAssociationViewDescriptor> views =
                DynamicPageAssociationCatalog.mainEntityChildAssociations(sourceModule);
        return configured.stream().map(selection -> {
            var view = views.get(selection.code());
            if (view == null) {
                throw new IllegalArgumentException("page revision references an unknown dynamic association view: "
                        + selection.code());
            }
            DynamicModuleDescriptor targetModule = moduleAlias.equals(view.targetModuleAlias())
                    ? sourceModule : dynamicRecordService.describe(view.targetModuleAlias());
            DynamicEntityDescriptor target = targetModule.entities().stream()
                    .filter(entity -> view.targetEntityAlias().equals(entity.entityAlias()))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException(
                            "dynamic association target entity is unavailable: " + view.targetModuleAlias()
                                    + "." + view.targetEntityAlias()));
            String parentForeignKey = sourceModule.relations().stream()
                    .filter(relation -> view.relationCode().equals(relation.code()))
                    .filter(relation -> view.sourceEntityAlias().equals(relation.parentEntityAlias()))
                    .filter(relation -> view.targetEntityAlias().equals(relation.childEntityAlias()))
                    .map(DynamicRelationDescriptor::childForeignKeyField)
                    .findFirst().orElse(null);
            return new DynamicDetailRelationTarget(selection, view, target, parentForeignKey);
        }).toList();
    }

    /**
     * A dynamic page can edit only a direct aggregate child that has a declared physical parent
     * foreign key.  Association views without that aggregate fact stay query-only.
     */
    private ModuleUiDefinition withDynamicRelationEditors(ModuleUiDefinition definition,
                                                           List<DynamicDetailRelationTarget> targets) {
        List<PageDetailEditorContribution> contributions = new java.util.ArrayList<>(definition.editorContributions());
        java.util.Set<String> resources = contributions.stream().map(PageDetailEditorContribution::resource)
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
        for (DynamicDetailRelationTarget target : targets) {
            if (!target.aggregateChild() || !resources.add(target.entity().entityAlias())) continue;
            ViewDefinition.Builder editor = ViewDefinition.form(
                    ModuleUiViewCodes.childResourceDefaultForm(target.entity().entityAlias()));
            target.writableFields().forEach(field -> editor.field(target.entity().entityAlias(), field.fieldName(), ignored -> {
            }));
            contributions.add(new PageDetailEditorContribution(target.entity().entityAlias(), editor.build()));
        }
        return new ModuleUiDefinition(definition.moduleAlias(), definition.actions(), definition.page(),
                definition.defaultEditor(), definition.editorSurfaces(), contributions, definition.detailRelations(), definition.pageActions(), definition.managedActions(), definition.sourceTexts());
    }

    private void mergeDynamicRelationEditorFacts(String moduleAlias, DynamicDetailRelationTarget target,
                                                  java.util.Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                  java.util.Map<ViewFieldRef, ResolvedOptionFieldDescriptor> optionFields,
                                                  java.util.Map<ViewFieldRef, ResolvedReferenceFieldDescriptor> referenceFields) {
        for (DynamicFieldDescriptor field : target.writableFields()) {
            ViewFieldRef fieldRef = ViewFieldRef.relation(target.entity().entityAlias(), field.fieldName());
            fieldTypes.put(fieldRef, FieldValueType.from(field.type()));
            if (field.optionBinding() != null) {
                optionFields.putIfAbsent(fieldRef, new ResolvedOptionFieldDescriptor(field.optionBinding(),
                        field.selectionMode() == null ? OptionSelectionMode.SINGLE : field.selectionMode(), null));
            }
            if (field.reference() != null) {
                referenceFields.putIfAbsent(fieldRef, dynamicRelationReferenceField(moduleAlias, target.entity().entityAlias(), field));
            }
        }
    }

    /** Child aggregate forms retain the child source context so declared projection mappings are delivered. */
    private ResolvedReferenceFieldDescriptor dynamicRelationReferenceField(String moduleAlias, String entityAlias,
                                                                            DynamicFieldDescriptor field) {
        var reference = field.reference();
        String targetModuleAlias = deliveryReferenceModuleAlias(reference);
        return new ResolvedReferenceFieldDescriptor(targetModuleAlias, reference.cardinality(),
                dynamicReferenceTitleField(reference), referencePickerMode(targetModuleAlias),
                ReferenceCandidateDelivery.SOURCE_FIELD,
                "/" + moduleAlias + "/" + entityAlias + "/references/" + field.fieldName() + "/resolve",
                reference.candidateDependencies(),
                reference.plusFields().stream().map(ResolvedReferenceSelectionProjectionDescriptor::new).toList(),
                reference.projections().stream()
                        .map(projection -> new ResolvedReferenceDisplayProjectionDescriptor(
                                projection.targetField(), projection.outputField()))
                        .toList());
    }

    /**
     * Relation lists select from the dynamic runtime's readable shape: physical child fields and
     * the read-only outputs of declared references.  Projection outputs are intentionally not
     * promoted into editor or mutation fields; they remain relation-list display facts.
     */
    private java.util.Map<String, net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListField>
    dynamicRelationReadableFields(DynamicEntityDescriptor target) {
        java.util.Map<String, net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListField> fields =
                new java.util.LinkedHashMap<>();
        for (DynamicFieldDescriptor field : target.fields()) {
            fields.put(field.fieldName(), new net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListField(
                    field.fieldName(), field.title(), field.storageForm() == null ? null : field.storageForm().name(),
                    null, field.type() == null ? null : FieldValueType.from(field.type()).name(),
                    null, null, null));
            if (field.reference() == null) continue;
            for (var projection : field.reference().projections()) {
                fields.putIfAbsent(projection.outputField(),
                        new net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListField(
                                projection.outputField(), dynamicReferenceProjectionTitle(field.reference(), projection),
                                null, null, null, null, null));
            }
        }
        return fields;
    }

    private String dynamicReferenceProjectionTitle(
            net.ximatai.muyun.spring.dynamic.descriptor.DynamicReferenceDescriptor reference,
            net.ximatai.muyun.spring.dynamic.descriptor.DynamicReferenceProjectionDescriptor projection) {
        String targetModuleAlias = deliveryReferenceModuleAlias(reference);
        Optional<StaticModuleDefinition> staticTarget = staticModuleCatalog.find(targetModuleAlias);
        if (staticTarget.isPresent()) {
            Optional<String> title = staticProjectionFieldTitle(staticTarget.get(), reference.targetEntityAlias(),
                    projection.targetField());
            if (title.isEmpty()) title = staticTarget.get().entities().stream()
                    .filter(entity -> reference.targetEntityAlias().equals(entity.alias()))
                    .flatMap(entity -> entity.fields().stream())
                    .filter(field -> projection.targetField().equals(field.fieldName()))
                    .map(FieldDefinition::name)
                    .filter(value -> !projection.targetField().equals(value))
                    .findFirst();
            if (title.isPresent()) return title.get();
        }
        try {
            return dynamicRecordService.describe(reference.targetModuleAlias()).entities().stream()
                    .filter(entity -> reference.targetEntityAlias().equals(entity.entityAlias()))
                    .flatMap(entity -> entity.fields().stream())
                    .filter(field -> projection.targetField().equals(field.fieldName()))
                    .map(DynamicFieldDescriptor::title)
                    .filter(value -> value != null && !value.isBlank())
                    .findFirst().orElse(projection.outputField());
        } catch (RuntimeException ignored) {
            return projection.outputField();
        }
    }

    /** Static reference targets retain their model column comments as the most specific human label. */
    private Optional<String> staticProjectionFieldTitle(StaticModuleDefinition target, String entityAlias,
                                                         String fieldName) {
        Class<?> modelClass = target.entityModelClasses().get(entityAlias);
        if (modelClass == null) modelClass = target.modelClass();
        for (Class<?> type = modelClass; type != null && type != Object.class; type = type.getSuperclass()) {
            try {
                java.lang.reflect.Field field = type.getDeclaredField(fieldName);
                var column = field.getAnnotation(net.ximatai.muyun.database.core.annotation.Column.class);
                if (column != null && column.comment() != null && !column.comment().isBlank()
                        && !"Title".equals(column.comment())) {
                    return Optional.of(column.comment().trim());
                }
                if ("title".equals(fieldName) && target.title() != null && !target.title().isBlank()) {
                    return Optional.of(target.title().trim() + "名称");
                }
                return Optional.empty();
            } catch (NoSuchFieldException ignored) {
                // Continue through inherited model fields.
            }
        }
        return Optional.empty();
    }

    private record DynamicDetailRelationTarget(PageDetailRelationDefinition selection,
                                               DynamicAssociationViewDescriptor view,
                                               DynamicEntityDescriptor entity,
                                               String parentForeignKeyField) {
        boolean aggregateChild() {
            return parentForeignKeyField != null && !parentForeignKeyField.isBlank();
        }

        List<DynamicFieldDescriptor> writableFields() {
            if (!aggregateChild()) return List.of();
            return entity.fields().stream()
                    .filter(field -> !parentForeignKeyField.equals(field.fieldName()))
                    .filter(field -> !field.writeProtected())
                    .toList();
        }
    }

    private ResolvedModulePageDescriptor resolvePage(String moduleAlias,
                                                     ModuleKind moduleKind,
                                                     ResolvedModulePageDescriptor candidate) {
        if (candidate == null) {
            return null;
        }
        Set<String> visibleLevelKeys = pageNavigatorResolver.visibleLevelKeys(
                new PageNavigatorResolutionContext(moduleAlias, moduleKind,
                        CurrentUserContext.currentUser().orElse(null), candidate));
        ResolvedPageNavigatorDescriptor navigator = filterNavigator(candidate.navigator(), visibleLevelKeys);
        validateNavigatorSourceCapabilities(moduleAlias, navigator);
        return candidate.withNavigator(navigator);
    }

    private void validateNavigatorSourceCapabilities(String pageModuleAlias,
                                                     ResolvedPageNavigatorDescriptor navigator) {
        if (navigator == null || navigatorSourceCapabilityResolver == null) return;
        for (ResolvedPageNavigatorLevelDescriptor level : navigator.levels()) {
            boolean tree = level.kind() == PageNavigatorKind.TREE;
            if (!navigatorSourceCapabilityResolver.supports(level.sourceModuleAlias(), tree)) {
                throw new PlatformException(PlatformErrorCodes.CONFIG_MISSING, 409,
                        "Navigator source capability is unavailable: page=" + pageModuleAlias + ", level="
                                + level.key() + ", source=" + level.sourceModuleAlias() + ", tree=" + tree);
            }
        }
    }

    private ResolvedPageNavigatorDescriptor filterNavigator(ResolvedPageNavigatorDescriptor navigator,
                                                             Set<String> visibleLevelKeys) {
        if (navigator == null) return null;
        // A missing resolution has the same fail-closed level visibility as an empty result, but
        // does not erase bindings that never depend on a navigator level.
        Set<String> visibleKeys = visibleLevelKeys == null ? Set.of() : visibleLevelKeys;
        List<ResolvedPageNavigatorLevelDescriptor> visibleLevels = navigator.levels().stream()
                .filter(level -> visibleKeys.contains(level.key()))
                .map(level -> new ResolvedPageNavigatorLevelDescriptor(level.key(), level.kind(),
                        level.sourceModuleAlias(), level.title(), level.searchPlaceholder(), level.secondaryField(), level.management(),
                        level.singleResultPolicy(), level.initialSelectionPolicy(), level.sourceScope()))
                .toList();
        List<ResolvedPageContextBindingDescriptor> visibleBindings = navigator.contextBindings().stream()
                .filter(binding -> binding.source() != PageContextSource.NAVIGATOR
                        || visibleKeys.contains(binding.sourceKey()))
                .filter(binding -> binding.target() != PageContextTarget.NAVIGATOR_QUERY
                        || visibleKeys.contains(binding.targetNavigatorLevelKey()))
                .toList();
        return visibleLevels.isEmpty() && visibleBindings.isEmpty()
                ? null : new ResolvedPageNavigatorDescriptor(visibleLevels, visibleBindings);
    }

    private ResolvedFileReferenceFieldDescriptor withFieldAccess(String moduleAlias,
                                                                   ResolvedFileReferenceFieldDescriptor reference) {
        return fileReferenceFieldPolicies.stream()
                .filter(policy -> policy.supportsField(moduleAlias, reference.fieldRef().relationCode(),
                        reference.fieldRef().fieldName()))
                .findFirst()
                .map(policy -> reference.withAccess(policy.readAvailable()))
                .orElse(reference);
    }

    private java.util.Map<ViewFieldRef, FieldValueType> dynamicMainFieldTypes(DynamicModuleDescriptor dynamicDescriptor) {
        if (dynamicDescriptor == null) return java.util.Map.of();
        return dynamicDescriptor.entities().stream()
                .filter(entity -> dynamicDescriptor.mainEntityAlias().equals(entity.entityAlias()))
                .findFirst().map(entity -> entity.fields().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                        field -> ViewFieldRef.main(field.fieldName()), field -> FieldValueType.from(field.type()),
                        (left, right) -> left))).orElseGet(java.util.Map::of);
    }

    private java.util.Map<String, ResolvedOptionFieldDescriptor> dynamicOptionFields(
            DynamicModuleDescriptor dynamicDescriptor) {
        if (dynamicDescriptor == null) {
            return java.util.Map.of();
        }
        return dynamicDescriptor.entities().stream()
                .filter(entity -> entity.entityAlias().equals(dynamicDescriptor.mainEntityAlias()))
                .findFirst()
                .map(entity -> entity.fields().stream()
                        .filter(field -> field.optionBinding() != null)
                        .collect(java.util.stream.Collectors.toUnmodifiableMap(
                                field -> field.fieldName(),
                                field -> new ResolvedOptionFieldDescriptor(field.optionBinding(),
                                        field.selectionMode() == null ? OptionSelectionMode.SINGLE : field.selectionMode(),
                                        null),
                                (left, right) -> left)))
                .orElseGet(java.util.Map::of);
    }

    private java.util.Map<String, ResolvedReferenceFieldDescriptor> dynamicReferenceFields(
            DynamicModuleDescriptor dynamicDescriptor) {
        if (dynamicDescriptor == null) {
            return java.util.Map.of();
        }
        java.util.Map<String, ResolvedReferenceFieldDescriptor> declared = dynamicDescriptor.entities().stream()
                .filter(entity -> entity.entityAlias().equals(dynamicDescriptor.mainEntityAlias()))
                .findFirst()
                .map(entity -> ReferenceFieldDescriptorCompiler.withTreeParentReference(
                        dynamicDescriptor.moduleAlias(),
                        entity.capabilities().contains(EntityCapability.TREE.name()),
                        entity.fields().stream()
                                .filter(field -> field.reference() != null)
                                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                                        field -> field.fieldName(),
                                        field -> new ResolvedReferenceFieldDescriptor(
                                                deliveryReferenceModuleAlias(field.reference()), field.reference().cardinality(),
                                                dynamicReferenceTitleField(field.reference()),
                                                PlatformFieldPolicy.isAudit(field.fieldName())
                                                        ? ReferencePickerMode.LIST : referencePickerMode(deliveryReferenceModuleAlias(field.reference())),
                                                ReferenceCandidateDelivery.SOURCE_FIELD,
                                                "/" + dynamicDescriptor.moduleAlias() + "/references/"
                                                        + field.fieldName() + "/resolve",
                                                field.reference().candidateDependencies(),
                                                field.reference().plusFields().stream()
                                                        .map(ResolvedReferenceSelectionProjectionDescriptor::new).toList(),
                                                field.reference().projections().stream()
                                                        .map(projection -> new ResolvedReferenceDisplayProjectionDescriptor(
                                                                projection.targetField(), projection.outputField()))
                                                        .toList()),
                                        (left, right) -> left)),
                        ignored -> ReferencePickerMode.TREE))
                .orElseGet(java.util.Map::of);
        ResolvedReferenceFieldDescriptor tenantScope = new ResolvedReferenceFieldDescriptor("iam.tenant",
                net.ximatai.muyun.spring.ability.reference.ReferenceCardinality.ONE,
                net.ximatai.muyun.spring.common.schema.StandardEntitySchema.TENANT_TITLE_FIELD,
                ReferencePickerMode.LIST);
        return java.util.stream.Stream.concat(declared.entrySet().stream(),
                        java.util.stream.Stream.of(java.util.Map.entry(
                                net.ximatai.muyun.spring.common.schema.StandardEntitySchema.TENANT_ID_FIELD, tenantScope)))
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        java.util.Map.Entry::getKey, java.util.Map.Entry::getValue,
                        (declaredReference, ignoredStandardScope) -> declaredReference));
    }

    /** The source-side companion projection is stable even when the target label is not named title. */
    private static String dynamicReferenceTitleField(
            net.ximatai.muyun.spring.dynamic.descriptor.DynamicReferenceDescriptor reference) {
        String standardOutput = reference.sourceField() + "Title";
        String configuredTargetLabel = reference.labelField() == null || reference.labelField().isBlank()
                ? "title" : reference.labelField();
        return reference.projections().stream()
                .filter(projection -> standardOutput.equals(projection.outputField()))
                .map(net.ximatai.muyun.spring.dynamic.descriptor.DynamicReferenceProjectionDescriptor::outputField)
                .findFirst()
                .or(() -> reference.projections().stream()
                        .filter(projection -> configuredTargetLabel.equals(projection.targetField()))
                        .map(net.ximatai.muyun.spring.dynamic.descriptor.DynamicReferenceProjectionDescriptor::outputField)
                        .findFirst())
                .orElse(null);
    }

    /**
     * Dynamic metadata carries the source-neutral {@code ReferenceTarget} split into module and
     * entity segments.  Static target modules use their complete platform module alias as the
     * delivery address, while dynamic targets retain their registered dynamic module alias.
     */
    private String deliveryReferenceModuleAlias(
            net.ximatai.muyun.spring.dynamic.descriptor.DynamicReferenceDescriptor reference) {
        String moduleAlias = reference.targetModuleAlias();
        String entityAlias = reference.targetEntityAlias();
        if (moduleAlias == null || moduleAlias.isBlank() || entityAlias == null || entityAlias.isBlank()) {
            return moduleAlias;
        }
        String staticModuleAlias = moduleAlias + "." + entityAlias;
        return staticModuleCatalog.find(staticModuleAlias).isPresent() ? staticModuleAlias : moduleAlias;
    }

    /** Resolves target capabilities during descriptor compilation; browser code never probes them. */
    private ReferencePickerMode referencePickerMode(String targetModuleAlias) {
        if (targetModuleAlias == null || targetModuleAlias.isBlank()) return ReferencePickerMode.AUTO;
        Optional<StaticModuleDefinition> staticTarget = staticModuleCatalog.find(targetModuleAlias);
        if (staticTarget.isPresent()) {
            return staticTarget.get().capabilities().contains(EntityCapability.TREE)
                    ? ReferencePickerMode.TREE : ReferencePickerMode.LIST;
        }
        if (dynamicRecordService == null) return ReferencePickerMode.AUTO;
        try {
            DynamicModuleDescriptor target = dynamicRecordService.describe(targetModuleAlias);
            boolean tree = target.entities().stream()
                    .filter(entity -> target.mainEntityAlias().equals(entity.entityAlias()))
                    .anyMatch(entity -> entity.capabilities().contains(EntityCapability.TREE.name()));
            return tree ? ReferencePickerMode.TREE : ReferencePickerMode.LIST;
        } catch (RuntimeException ignored) {
            return ReferencePickerMode.AUTO;
        }
    }

    private String dynamicRecordLabelField(DynamicModuleDescriptor descriptor) {
        if (descriptor == null) return null;
        return descriptor.entities().stream()
                .filter(entity -> entity.entityAlias().equals(descriptor.mainEntityAlias()))
                .flatMap(entity -> entity.fields().stream())
                .filter(DynamicFieldDescriptor::titleField)
                .map(DynamicFieldDescriptor::fieldName)
                .findFirst().orElse(null);
    }

    private DynamicModuleDescriptor dynamicDescriptor(PlatformModule module, String moduleAlias) {
        if (dynamicRecordService == null) {
            if (module != null && module.getModuleKind() == ModuleKind.DYNAMIC) {
                throw new PlatformException(PlatformErrorCodes.CONFIG_MISSING, 500,
                        "dynamic record service is required for dynamic module context: " + moduleAlias);
            }
            return null;
        }
        if (module != null && module.getModuleKind() != ModuleKind.DYNAMIC) {
            return null;
        }
        try {
            return dynamicRecordService.describe(moduleAlias);
        } catch (RuntimeException ignored) {
            if (module != null && module.getModuleKind() == ModuleKind.DYNAMIC) {
                throw ignored;
            }
            return null;
        }
    }

    private ModuleKind moduleKind(PlatformModule module,
                                  Optional<StaticModuleDefinition> staticDefinition,
                                  DynamicModuleDescriptor dynamicDescriptor) {
        if (module != null && module.getModuleKind() != null) {
            return module.getModuleKind();
        }
        if (dynamicDescriptor != null) {
            return ModuleKind.DYNAMIC;
        }
        if (staticDefinition.isPresent()) {
            return ModuleKind.STATIC;
        }
        return ModuleKind.STATIC;
    }

    private String title(PlatformModule module,
                         Optional<StaticModuleDefinition> staticDefinition,
                         DynamicModuleDescriptor dynamicDescriptor,
                         String moduleAlias) {
        if (module != null && module.getTitle() != null && !module.getTitle().isBlank()) {
            return module.getTitle();
        }
        if (dynamicDescriptor != null && dynamicDescriptor.title() != null && !dynamicDescriptor.title().isBlank()) {
            return dynamicDescriptor.title();
        }
        return staticDefinition.map(StaticModuleDefinition::title).orElse(moduleAlias);
    }

    private ModuleEntryType entryType(PlatformModule module, Optional<StaticModuleDefinition> staticDefinition) {
        if (module != null && module.getEntryType() != null) {
            return module.getEntryType();
        }
        return staticDefinition.map(StaticModuleDefinition::entryType).orElse(ModuleEntryType.MODULE);
    }

    private String entryRoute(PlatformModule module, Optional<StaticModuleDefinition> staticDefinition) {
        if (module != null && module.getEntryRoute() != null) {
            return module.getEntryRoute();
        }
        return staticDefinition.map(StaticModuleDefinition::entryRoute).orElse(null);
    }

    private String entryExternalUrl(PlatformModule module, Optional<StaticModuleDefinition> staticDefinition) {
        if (module != null && module.getEntryExternalUrl() != null) {
            return module.getEntryExternalUrl();
        }
        return staticDefinition.map(StaticModuleDefinition::entryExternalUrl).orElse(null);
    }

    private String mainEntityAlias(Optional<StaticModuleDefinition> staticDefinition,
                                   DynamicModuleDescriptor dynamicDescriptor) {
        if (dynamicDescriptor != null) {
            return dynamicDescriptor.mainEntityAlias();
        }
        return staticDefinition.flatMap(definition -> definition.entities().stream()
                .findFirst()
                .map(EntityDefinition::alias)).orElse(null);
    }

    private List<PlatformModuleRuntimeAction> actions(String moduleAlias,
                                                      ModuleKind moduleKind,
                                                      Optional<StaticModuleDefinition> staticDefinition,
                                                      DynamicModuleDescriptor dynamicDescriptor) {
        List<PlatformModuleAction> persisted = actionService.listByModuleAliases(List.of(moduleAlias)).stream()
                .toList();
        List<PlatformModuleRuntimeAction> resolved = moduleKind == ModuleKind.DYNAMIC && dynamicDescriptor != null
                ? dynamicActions(moduleAlias, dynamicDescriptor, persisted)
                : staticActionsWithPersistedOverrides(moduleAlias, staticDefinition, persisted);
        // The configuration service supplies directory order. Runtime-only actions retain their
        // declaration order after configured entries; page placements own their separate order.
        Map<String, Integer> directoryOrder = new java.util.HashMap<>();
        for (int index = 0; index < persisted.size(); index++) {
            directoryOrder.putIfAbsent(persisted.get(index).getActionCode(), index);
        }
        return resolved.stream().sorted(java.util.Comparator.comparingInt(
                action -> directoryOrder.getOrDefault(action.actionCode(), Integer.MAX_VALUE))).toList();
    }

    /**
     * Static actions are the module capability baseline. Persisted rows override that baseline by
     * action code. Persisted rows only carry enablement and governance overrides; declaration
     * metadata remains the static module's executable fact source.
     */
    private List<PlatformModuleRuntimeAction> staticActionsWithPersistedOverrides(
            String moduleAlias,
            Optional<StaticModuleDefinition> staticDefinition,
            List<PlatformModuleAction> persisted) {
        if (staticDefinition.isEmpty()) {
            return List.of();
        }
        Map<String, PlatformModuleAction> persistedByCode = persisted.stream()
                .collect(java.util.stream.Collectors.toMap(PlatformModuleAction::getActionCode,
                        action -> action, (first, ignored) -> first));
        var declaredActions = staticDefinition.get().actions().stream()
                .map(declared -> {
                    PlatformModuleAction configured = persistedByCode.get(declared.actionCode());
                    if (configured != null && Boolean.FALSE.equals(configured.getEnabled())) {
                        return null;
                    }
                    return runtimeAction(moduleAlias, declared,
                            configured == null ? policy(declared) : policy(declared, configured))
                            .withInvocations(staticDefinition.get().actionInvocations().getOrDefault(declared.actionCode(), Map.of()));
                })
                .filter(java.util.Objects::nonNull)
                .toList();
        var result = new java.util.ArrayList<>(declaredActions);
        var declaredCodes = staticDefinition.get().actions().stream().map(StaticModuleActionDefinition::actionCode)
                .collect(java.util.stream.Collectors.toSet());
        persisted.stream().filter(PlatformModuleAction::isBindingPending)
                .filter(action -> !Boolean.FALSE.equals(action.getEnabled()) && !declaredCodes.contains(action.getActionCode()))
                .map(action -> runtimeAction(action, policy(action))).forEach(result::add);
        return List.copyOf(result);
    }

    private List<PlatformModuleRuntimeAction> dynamicActions(String moduleAlias,
                                                             DynamicModuleDescriptor dynamicDescriptor,
                                                             List<PlatformModuleAction> persisted) {
        LinkedHashMap<String, PlatformModuleRuntimeAction> actions = new LinkedHashMap<>();
        dynamicDescriptor.actions().stream()
                .filter(DynamicActionDescriptor::enabled)
                .forEach(action -> actions.put(action.code(), runtimeAction(moduleAlias, action)));
        for (PlatformModuleAction action : persisted) {
            if (PlatformAction.MANAGE_PERMISSIONS.matches(action.getActionCode())
                    && dynamicDescriptor.entities().stream().filter(entity -> entity.entityAlias().equals(dynamicDescriptor.mainEntityAlias()))
                    .noneMatch(entity -> entity.capabilities().contains(EntityCapability.DATA_SCOPE.name()))) continue;
            if (Boolean.FALSE.equals(action.getEnabled())) {
                actions.remove(action.getActionCode());
                continue;
            }
            actions.put(action.getActionCode(), runtimeAction(action, policy(action)));
        }
        return actions.values().stream().map(action -> action.withInvocations(PageActionInvocationCompiler.dynamic(moduleAlias, action))).toList();
    }

    private PlatformModuleRuntimeAction runtimeAction(PlatformModuleAction action, ActionExecutionPolicy policy) {
        Authorization authorization = authorize(action.getModuleAlias(), policy);
        return new PlatformModuleRuntimeAction(
                action.getActionCode(),
                policy.permissionActionCode(),
                action.getTitle(),
                policy.level(),
                action.getCategory(),
                policy.accessMode(),
                policy.actionAuth(),
                policy.dataAuth(),
                policy.defaultGrantPolicy(),
                action.getExecutorType(),
                action.getExecutorKey(),
                authorization.authorized(),
                authorization.decision(),
                action.isBindingPending(),
                Boolean.TRUE.equals(action.getFormSupported())
        ).withTitleSource(action.titleSource());
    }

    private PlatformModuleRuntimeAction runtimeAction(String moduleAlias, StaticModuleActionDefinition action) {
        return runtimeAction(moduleAlias, action, policy(action));
    }

    private PlatformModuleRuntimeAction runtimeAction(String moduleAlias,
                                                      StaticModuleActionDefinition action,
                                                      ActionExecutionPolicy policy) {
        Authorization authorization = authorize(moduleAlias, policy);
        return new PlatformModuleRuntimeAction(
                action.actionCode(),
                policy.permissionActionCode(),
                action.title(),
                policy.level(),
                action.category(),
                policy.accessMode(),
                policy.actionAuth(),
                policy.dataAuth(),
                policy.defaultGrantPolicy(),
                action.executorType(),
                action.executorKey(),
                authorization.authorized(),
                authorization.decision(),
                false,
                action.formSupported()
        ).withTitleSource(action.titleSource(moduleAlias));
    }

    private PlatformModuleRuntimeAction runtimeAction(String moduleAlias, DynamicActionDescriptor action) {
        ActionExecutionPolicy policy = policy(action);
        Authorization authorization = authorize(moduleAlias, policy);
        return new PlatformModuleRuntimeAction(
                action.code(),
                policy.permissionActionCode(),
                action.title(),
                policy.level(),
                action.category(),
                policy.accessMode(),
                policy.actionAuth(),
                policy.dataAuth(),
                policy.defaultGrantPolicy(),
                action.executorType(),
                action.executorKey(),
                authorization.authorized(),
                authorization.decision()
        ).withTitleSource(action.titleSource() != null ? action.titleSource() : net.ximatai.muyun.spring.platform.localization.ConfigurationTextSources.moduleActionTitle(moduleAlias, action.code(), action.title()));
    }

    private ActionExecutionPolicy policy(PlatformModuleAction action) {
        String permissionActionCode = action.getPermissionActionCode() == null || action.getPermissionActionCode().isBlank()
                ? action.getActionCode()
                : action.getPermissionActionCode();
        return new ActionExecutionPolicy(
                action.getActionCode(),
                toPlatformLevel(action.getActionLevel()),
                toAccessMode(action.effectiveAccessMode()),
                action.effectiveActionAuth(),
                actionService.effectiveDataAuth(action),
                action.effectiveDefaultGrantPolicy(),
                inheritActionCode(action.getActionCode(), permissionActionCode, action.effectiveActionAuth())
        );
    }

    private ActionExecutionPolicy policy(StaticModuleActionDefinition action) {
        return new ActionExecutionPolicy(
                action.actionCode(),
                toPlatformLevel(action.actionLevel()),
                toAccessMode(action.accessMode()),
                action.actionAuth(),
                action.dataAuth(),
                action.defaultGrantPolicy(),
                inheritActionCode(action.actionCode(), action.permissionActionCode(), action.actionAuth())
        );
    }

    /** Applies persisted governance fields while retaining static declaration facts. */
    private ActionExecutionPolicy policy(StaticModuleActionDefinition declaration,
                                         PlatformModuleAction configured) {
        return ActionEndpointContextResolver.overlay(policy(declaration), configured);
    }

    private ActionExecutionPolicy policy(DynamicActionDescriptor action) {
        return new ActionExecutionPolicy(
                action.code(),
                toPlatformLevel(action.actionLevel()),
                toAccessMode(action.accessMode()),
                action.actionAuth(),
                action.dataAuth(),
                action.defaultGrantPolicy(),
                action.authInheritActionCode()
        );
    }

    private ActionExecutionPolicy policy(PlatformModuleRuntimeAction action) {
        return new ActionExecutionPolicy(
                action.actionCode(),
                action.actionLevel(),
                action.accessMode(),
                action.actionAuth(),
                action.dataAuth(),
                action.defaultGrantPolicy(),
                inheritActionCode(action.actionCode(), action.permissionActionCode(), action.actionAuth())
        );
    }

    private Authorization authorize(String moduleAlias, ActionExecutionPolicy policy) {
        try {
            ActionAuthorizationResult result = actionExecutionPolicyService.authorize(
                    ActionExecutionContext.ofPolicy(moduleAlias, policy, Set.of(), CurrentUserContext.currentUser()));
            return new Authorization(true, result.decision());
        } catch (AuthenticationRequiredException ignored) {
            return new Authorization(false, DECISION_AUTHENTICATION_REQUIRED);
        } catch (PlatformAccessDeniedException ignored) {
            return new Authorization(false, DECISION_ACCESS_DENIED);
        }
    }

    private Set<EntityCapability> capabilities(Optional<StaticModuleDefinition> staticDefinition,
                                               DynamicModuleDescriptor dynamicDescriptor,
                                               List<PlatformModuleRuntimeAction> actions) {
        EnumSet<EntityCapability> capabilities = baselineCapabilities();
        String staticMainEntityAlias = mainEntityAlias(staticDefinition, null);
        staticDefinition.ifPresent(definition -> {
            capabilities.addAll(definition.capabilities());
            definition.entities().stream()
                    .filter(entity -> entity.alias().equals(staticMainEntityAlias))
                    .map(EntityDefinition::capabilities)
                    .forEach(capabilities::addAll);
        });
        if (dynamicDescriptor != null) {
            for (DynamicEntityDescriptor entity : dynamicDescriptor.entities()) {
                if (!entity.entityAlias().equals(dynamicDescriptor.mainEntityAlias())) {
                    continue;
                }
                for (String capability : entity.capabilities()) {
                    capabilities.add(EntityCapability.valueOf(capability));
                }
            }
            String mainEntityAlias = dynamicDescriptor.mainEntityAlias();
            if (dynamicDescriptor.relations().stream()
                    .anyMatch(relation -> relation.parentEntityAlias().equals(mainEntityAlias))) {
                capabilities.add(EntityCapability.CHILD_RELATION);
            }
            if (dynamicDescriptor.references().stream()
                    .anyMatch(reference -> reference.sourceEntityAlias().equals(mainEntityAlias))) {
                capabilities.add(EntityCapability.REFERENCE);
                capabilities.add(EntityCapability.REFERENCE_DEPENDENCY);
            }
        }
        actions.stream()
                .map(PlatformModuleRuntimeAction::actionCode)
                .forEach(actionCode -> inferCapabilities(capabilities, actionCode));
        if (actions.stream().anyMatch(action -> action.category() == EntityActionCategory.WORKFLOW
                && net.ximatai.muyun.spring.platform.workflow.DynamicWorkflowActionExecutor.EXECUTOR_KEY.equals(action.executorKey())
                && !action.bindingPending())) capabilities.add(EntityCapability.WORKFLOW);
        normalizeCapabilities(capabilities);
        return Set.copyOf(capabilities);
    }

    private Set<String> abilityCodes(Set<EntityCapability> capabilities) {
        LinkedHashSet<String> abilities = new LinkedHashSet<>();
        for (EntityCapability capability : EntityCapability.values()) {
            if (capabilities.contains(capability)) {
                abilities.add(abilityCode(capability));
            }
        }
        return Set.copyOf(abilities);
    }

    private String abilityCode(EntityCapability capability) {
        String[] parts = capability.name().toLowerCase().split("_");
        StringBuilder code = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            if (!parts[i].isEmpty()) {
                code.append(Character.toUpperCase(parts[i].charAt(0)));
                code.append(parts[i].substring(1));
            }
        }
        return code.toString();
    }

    private void inferCapabilities(EnumSet<EntityCapability> capabilities, String actionCode) {
        PlatformAction.fromCode(actionCode).ifPresent(action -> {
            if (CapabilityModuleRegistry.defaultRegistry().actionOwner(action)
                    .map(contribution -> capabilities.add(contribution.capability()))
                    .orElse(false)) {
                return;
            }
            switch (action) {
                case CREATE, VIEW, UPDATE, DELETE, BATCH_DELETE, QUERY -> capabilities.add(EntityCapability.CRUD);
                case TREE -> capabilities.add(EntityCapability.TREE);
                case REFERENCE -> capabilities.add(EntityCapability.REFERENCE);
                case RECYCLE_BIN_QUERY, RECYCLE_BIN_RESTORE, RECYCLE_BIN_PURGE ->
                        capabilities.add(EntityCapability.RECYCLE_BIN);
                case IMPORT, EXPORT -> capabilities.add(EntityCapability.EXCHANGE);
                default -> {
                }
            }
        });
    }

    private void normalizeCapabilities(EnumSet<EntityCapability> capabilities) {
        capabilities.addAll(baselineCapabilities());
        if (capabilities.contains(EntityCapability.TREE)) {
            capabilities.add(EntityCapability.SORT);
        }
        if (capabilities.contains(EntityCapability.APPROVAL)) {
            capabilities.add(EntityCapability.WORKFLOW);
        }
    }

    private EnumSet<EntityCapability> baselineCapabilities() {
        EnumSet<EntityCapability> capabilities = EnumSet.noneOf(EntityCapability.class);
        for (EntityCapability capability : EntityCapability.values()) {
            if (capability.isBaseline()) {
                capabilities.add(capability);
            }
        }
        return capabilities;
    }

    static String inheritActionCode(String actionCode, String permissionActionCode, boolean actionAuth) {
        if (!actionAuth || permissionActionCode == null || permissionActionCode.isBlank()
                || actionCode.equals(permissionActionCode)) {
            return null;
        }
        return permissionActionCode;
    }

    private PlatformActionLevel toPlatformLevel(EntityActionLevel level) {
        if (level == null) {
            return PlatformActionLevel.ANY;
        }
        return switch (level) {
            case LIST -> PlatformActionLevel.LIST;
            case RECORD -> PlatformActionLevel.RECORD;
            case BATCH -> PlatformActionLevel.BATCH;
            case ANY -> PlatformActionLevel.ANY;
        };
    }

    private ActionAccessMode toAccessMode(EntityActionAccessMode accessMode) {
        if (accessMode == null) {
            return ActionAccessMode.AUTH_REQUIRED;
        }
        return ActionAccessMode.valueOf(accessMode.name());
    }

    private record Authorization(boolean authorized, String decision) {
    }
}
