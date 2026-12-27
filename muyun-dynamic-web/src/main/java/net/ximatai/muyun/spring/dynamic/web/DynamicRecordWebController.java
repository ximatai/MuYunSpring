package net.ximatai.muyun.spring.dynamic.web;

import static net.ximatai.muyun.spring.dynamic.web.DynamicModuleQuerySupport.andCriteria;

import net.ximatai.muyun.spring.platform.web.DynamicRuntimeRead;

import net.ximatai.muyun.spring.platform.web.RecordReadVisibility;

import net.ximatai.muyun.spring.web.PlatformAuditMutationGuard;
import net.ximatai.muyun.spring.common.schema.PlatformFieldPolicy;
import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.CriteriaOperator;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.ability.TreeAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceCandidateCriteria;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.ability.query.QuerySchema;
import net.ximatai.muyun.spring.web.ActionWeb;
import net.ximatai.muyun.spring.web.StandardMutationResultSupport;
import net.ximatai.muyun.spring.platform.web.CrudWeb;
import net.ximatai.muyun.spring.platform.web.ListQueryRestriction;
import net.ximatai.muyun.spring.platform.web.CompiledRecordScope;
import net.ximatai.muyun.spring.web.BusinessContentQueryWebContext;
import net.ximatai.muyun.spring.platform.web.ModuleDiscoveryEndpoint;
import net.ximatai.muyun.spring.platform.web.RecycleBinPurgeWeb;
import net.ximatai.muyun.spring.platform.web.PageContextBindingDefinition;
import net.ximatai.muyun.spring.platform.web.PageContextScopePolicy;
import net.ximatai.muyun.spring.platform.web.PageContextTarget;
import net.ximatai.muyun.spring.platform.web.ModuleExecutionPlanCatalog;
import net.ximatai.muyun.spring.platform.web.ModuleExecutionPlan;
import net.ximatai.muyun.spring.platform.web.PlatformModuleRuntimeContextService;
import net.ximatai.muyun.spring.platform.web.StaticReferenceResolveFacade;
import net.ximatai.muyun.spring.platform.web.ListQuerySummaryRuntime;
import net.ximatai.muyun.spring.platform.web.ModuleMutationFieldValidation;
import net.ximatai.muyun.spring.web.EnableWeb;
import net.ximatai.muyun.spring.web.ReferenceWeb;
import net.ximatai.muyun.spring.web.RecordReadSupport;
import net.ximatai.muyun.spring.web.TreeSortWebRequest;
import net.ximatai.muyun.spring.web.TreeSortScopeRequest;
import net.ximatai.muyun.spring.web.TreeWeb;
import net.ximatai.muyun.spring.web.WebListResponse;
import net.ximatai.muyun.spring.web.WebReferenceTranslationRequest;
import net.ximatai.muyun.spring.web.WebOutputSupport;
import net.ximatai.muyun.spring.web.WebPageRequest;
import net.ximatai.muyun.spring.web.WebPageResponse;
import net.ximatai.muyun.spring.web.WebQueryCondition;
import net.ximatai.muyun.spring.web.WebQueryRequest;
import net.ximatai.muyun.spring.web.WebReferenceMatchMode;
import net.ximatai.muyun.spring.web.WebReferenceResolveItem;
import net.ximatai.muyun.spring.web.WebReferenceResolveMode;
import net.ximatai.muyun.spring.web.WebReferenceResolveRequest;
import net.ximatai.muyun.spring.web.WebReferenceResolveResponse;
import net.ximatai.muyun.spring.web.WebReferenceResolveResult;
import net.ximatai.muyun.spring.web.WebReferenceResolveStatus;
import net.ximatai.muyun.spring.web.WebReferenceTenantScope;
import net.ximatai.muyun.spring.web.WebTreeNode;
import net.ximatai.muyun.spring.platform.web.DynamicRelationProjectionReadService;
import net.ximatai.muyun.spring.web.TenantRequestScope;
import net.ximatai.muyun.spring.platform.web.ProjectionQueryDescriptor;
import net.ximatai.muyun.spring.platform.web.ProjectionQueryFallbackReason;
import net.ximatai.muyun.spring.platform.web.PageReferenceProjectionReader;
import net.ximatai.muyun.spring.ability.reference.PlatformAuditReferences;
import net.ximatai.muyun.spring.ability.reference.PlatformTenantReferences;
import net.ximatai.muyun.spring.ability.reference.ReferenceReadPipeline;
import net.ximatai.muyun.spring.common.exception.ErrorScope;
import net.ximatai.muyun.spring.common.exception.ErrorTarget;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.platform.ActionEndpoint;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.web.PlatformWebPathRules;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.platform.attachment.RecordAttachment;
import net.ximatai.muyun.spring.platform.attachment.RecordAttachmentAccess;
import net.ximatai.muyun.spring.platform.attachment.RecordAttachmentAccessService;
import net.ximatai.muyun.spring.platform.attachment.RecordAttachmentCommand;
import net.ximatai.muyun.spring.platform.attachment.RecordAttachmentService;
import net.ximatai.muyun.spring.platform.code.CodeBusinessPreviewItem;
import net.ximatai.muyun.spring.platform.code.CodeBusinessPreviewService;
import net.ximatai.muyun.spring.platform.duplicate.RecordDuplicateCheckResult;
import net.ximatai.muyun.spring.platform.duplicate.RecordDuplicateCheckService;
import net.ximatai.muyun.spring.platform.generation.RecordGenerationCommitResult;
import net.ximatai.muyun.spring.platform.generation.RecordGenerationDraft;
import net.ximatai.muyun.spring.platform.generation.RecordGenerationResult;
import net.ximatai.muyun.spring.platform.generation.ReferenceRecordGenerationFacade;
import net.ximatai.muyun.spring.platform.metadata.RelationRole;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicModuleDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicActionDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicEntityDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicReferenceDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicRelationDescriptor;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionCategory;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionLevel;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.common.security.FieldOutputContext;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.dynamic.metadata.FieldType;
import net.ximatai.muyun.spring.platform.attachment.RichTextImageService;
import net.ximatai.muyun.spring.platform.web.RichTextImageResponse;
import org.springframework.http.ResponseEntity;
import net.ximatai.muyun.spring.dynamic.openapi.DynamicOpenApiGenerator;
import net.ximatai.muyun.spring.common.openapi.OpenApi31Projector;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionExecutionRequest;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionAvailability;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicAssociationViewDiagnosis;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicEntityOperations;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicAssociationViewDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicAssociationRelationOverview;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicQueryCondition;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordService;
import net.ximatai.muyun.spring.dynamic.capability.CapabilityModuleRegistry;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicReferenceMatchMode;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicReferenceResolveMode;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicReferenceResolveRequest;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicReferenceResolveResponse;
import net.ximatai.muyun.spring.ability.reference.ReferenceTarget;
import net.ximatai.muyun.spring.platform.ui.PlatformPageConfigSnapshot;
import net.ximatai.muyun.spring.platform.ui.PlatformPageConfigSnapshotService;
import net.ximatai.muyun.spring.platform.ui.PlatformQueryItemService;
import net.ximatai.muyun.spring.platform.ui.PlatformQueryTemplate;
import net.ximatai.muyun.spring.platform.ui.PlatformRecordNavigationContext;
import net.ximatai.muyun.spring.platform.ui.PlatformRecordNavigationMove;
import net.ximatai.muyun.spring.platform.ui.PlatformRecordNavigationService;
import net.ximatai.muyun.spring.platform.ui.PlatformUiConfig;
import net.ximatai.muyun.spring.platform.ui.PlatformUiSet;
import net.ximatai.muyun.spring.platform.ui.PlatformUiSetType;
import net.ximatai.muyun.spring.platform.deletion.RecycleBinFacade;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

@DynamicRuntimeRead
@RestController
@RequestMapping("/{moduleAlias:[a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*)+}")
public class DynamicRecordWebController implements
        net.ximatai.muyun.spring.web.FormActionWeb<DynamicEntityOperations, DynamicRecord, DynamicWebActionExecutionResponse>,
        CrudWeb<DynamicRecord, DynamicEntityOperations>,
        EnableWeb<DynamicRecord, DynamicEntityOperations>,
        TreeWeb<DynamicRecord, DynamicEntityOperations>,
        RecycleBinPurgeWeb<DynamicRecord, DynamicEntityOperations>,
        ActionWeb<DynamicEntityOperations,
                DynamicWebActionRequest,
                DynamicActionDescriptor,
                DynamicWebActionExecutionResponse>,
        ReferenceWeb<DynamicEntityOperations,
                WebReferenceResolveRequest,
                WebReferenceResolveResponse> {
    private final DynamicRecordService recordService;
    private final DynamicModuleQuerySupport querySupport = new DynamicModuleQuerySupport();
    private final CodeBusinessPreviewService codeBusinessPreviewService;
    private final ReferenceRecordGenerationFacade referenceRecordGenerationFacade;
    private final PlatformPageConfigSnapshotService pageConfigSnapshotService;
    private final PlatformQueryItemService queryItemService;
    private final RecordAttachmentService recordAttachmentService;
    private final RecordAttachmentAccessService recordAttachmentAccessService;
    private final RecordDuplicateCheckService duplicateCheckService;
    private final PlatformRecordNavigationService navigationService;
    private final DynamicRelationProjectionReadService dynamicRelationProjectionReadService;
    private final ModuleExecutionPlanCatalog executionPlanCatalog;
    private final ListQuerySummaryRuntime listQuerySummaryRuntime;
    private final PlatformModuleRuntimeContextService runtimeContextService;
    private final TenantRequestScope tenantRequestScope;
    @Autowired(required = false)
    private net.ximatai.muyun.spring.platform.content.BusinessContentQueryService contentQueries;

    private Criteria contentUserCriteria(net.ximatai.muyun.spring.ability.CrudAbility<?> owner, Criteria criteria) {
        return contentQueries == null ? criteria : contentQueries.expandUserText(owner, criteria);
    }

    private RecycleBinFacade recycleBinFacade;
    private StaticReferenceResolveFacade staticReferenceResolveFacade;
    private net.ximatai.muyun.spring.platform.web.RecordTextPresentationService recordTexts;
    private final DynamicOpenApiGenerator openApiGenerator = new DynamicOpenApiGenerator();
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private net.ximatai.muyun.spring.platform.permission.RecordPermissionService recordPermissions;

    private void requirePermissionsCapability() {
        if (!service().describe().capabilities().contains(EntityCapability.DATA_SCOPE.name()))
            throw new PlatformException("数据权限能力未启用");
    }

    private void requirePermissionRecordScope(String id) {
        requireRecordScope(service().readForPermissionAction(id).record());
    }

    @org.springframework.web.bind.annotation.GetMapping("/permissions/{id}")
    @net.ximatai.muyun.spring.common.platform.ActionEndpoint(PlatformAction.MANAGE_PERMISSIONS)
    public net.ximatai.muyun.spring.ability.permission.RecordPermissionState permissions(@PathVariable String id) {
        return webScope(() -> { requirePermissionsCapability(); requirePermissionRecordScope(id); return recordPermissions.read(service(), id); });
    }

    @org.springframework.web.bind.annotation.GetMapping("/permissions/{id}/candidates")
    @net.ximatai.muyun.spring.common.platform.ActionEndpoint(PlatformAction.MANAGE_PERMISSIONS)
    public java.util.List<net.ximatai.muyun.spring.ability.reference.ReferenceOption> permissionCandidates(
            @PathVariable String id, @org.springframework.web.bind.annotation.RequestParam(required = false) String keyword) {
        return webScope(() -> { requirePermissionsCapability(); requirePermissionRecordScope(id); return recordPermissions.candidates(service(), id, keyword); });
    }

    @org.springframework.web.bind.annotation.PostMapping("/permissions/{id}")
    @net.ximatai.muyun.spring.common.platform.ActionEndpoint(PlatformAction.MANAGE_PERMISSIONS)
    public java.util.Map<String, Boolean> managePermissions(@PathVariable String id,
            @RequestBody net.ximatai.muyun.spring.ability.permission.RecordPermissionChange command) {
        return webScope(() -> { requirePermissionsCapability(); requirePermissionRecordScope(id); recordPermissions.change(service(), id, command); return java.util.Map.of("changed", true); });
    }

    @Autowired
    public DynamicRecordWebController(DynamicRecordService recordService,
                                      TenantRequestScope tenantRequestScope,
                                      DynamicRecordQueryServices queryServices,
                                      DynamicRecordAttachmentServices attachmentServices,
                                      DynamicRecordActionServices actionServices) {
        this.recordService = recordService;
        this.codeBusinessPreviewService = actionServices.codeBusinessPreviewService();
        this.referenceRecordGenerationFacade = actionServices.referenceRecordGenerationFacade();
        this.pageConfigSnapshotService = queryServices.pageConfigSnapshotService();
        this.queryItemService = queryServices.queryItemService();
        this.recordAttachmentService = attachmentServices.attachmentService();
        this.recordAttachmentAccessService = attachmentServices.attachmentAccessService();
        this.duplicateCheckService = actionServices.duplicateCheckService();
        this.navigationService = actionServices.navigationService();
        this.dynamicRelationProjectionReadService = queryServices.relationProjectionReadService();
        this.executionPlanCatalog = queryServices.executionPlanCatalog();
        this.listQuerySummaryRuntime = queryServices.listQuerySummaryRuntime();
        this.runtimeContextService = queryServices.runtimeContextService();
        this.tenantRequestScope = tenantRequestScope;
    }

    @Autowired(required = false)
    void setRecycleBinFacade(RecycleBinFacade recycleBinFacade) {
        this.recycleBinFacade = recycleBinFacade;
    }

    @Autowired(required = false)
    void setRecordTextPresentationService(net.ximatai.muyun.spring.platform.web.RecordTextPresentationService recordTexts) {
        this.recordTexts = recordTexts;
    }

    @Autowired(required = false)
    void setStaticReferenceResolveFacade(StaticReferenceResolveFacade staticReferenceResolveFacade) {
        this.staticReferenceResolveFacade = staticReferenceResolveFacade;
    }

    @Override
    public RecycleBinFacade recycleBinFacade() {
        if (recycleBinFacade == null) {
            throw new PlatformException("RecycleBinFacade is not configured for dynamic recycle-bin operations");
        }
        return recycleBinFacade;
    }

    @Override
    public DynamicEntityOperations service() {
        return recordService.mainEntity(DynamicWebRequest.moduleAlias());
    }

    @Override
    public String webScopeName() {
        return DynamicWebRequest.moduleAlias();
    }

    /** Same list-row aggregate expansion contract as static modules. */
    @GetMapping("/view/{parentId}/relations/{relationCode}/expansion")
    @ActionEndpoint(PlatformAction.VIEW)
    public WebListResponse<Map<String, Object>> readAggregateChildRelationExpansion(
            @PathVariable String parentId, @PathVariable String relationCode) {
        return readAggregateExpansion(parentId, relationCode, false);
    }

    @GetMapping("/recycle-bin/view/{parentId}/relations/{relationCode}/expansion")
    @ActionEndpoint(PlatformAction.RECYCLE_BIN_QUERY)
    public WebListResponse<Map<String, Object>> readRetainedAggregateChildRelationExpansion(
            @PathVariable String parentId, @PathVariable String relationCode) {
        return readAggregateExpansion(parentId, relationCode, true);
    }

    private WebListResponse<Map<String, Object>> readAggregateExpansion(String parentId, String relationCode,
                                                                       boolean retained) {
        return webScope(() -> {
            String moduleAlias = DynamicWebRequest.moduleAlias();
            var plan = requireExecutionPlan(moduleAlias);
            var list = plan.uiDescriptor().page() == null ? null : plan.uiDescriptor().page().list();
            var expansion = list == null ? null : list.relationExpansions().stream()
                    .filter(candidate -> candidate.relationCode().equals(relationCode))
                    .findFirst().orElse(null);
            if (expansion == null) {
                throw new IllegalArgumentException("list relation expansion is not declared: " + relationCode);
            }
            var relation = plan.uiDescriptor().detailRelations().stream()
                    .filter(candidate -> candidate.code().equals(relationCode))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException(
                            "unknown aggregate child relation: " + relationCode));
            if (relation.embeddedField() == null) {
                throw new IllegalStateException("list relation expansion requires an aggregate child relation: "
                        + relationCode);
            }
            List<String> outputFields = recordService.aggregateExpansionOutputFields(
                    moduleAlias, relationCode, expansion.fields());
            List<DynamicRecord> children = retained
                    ? recordService.aggregateChildrenForRecycleBin(moduleAlias, parentId, relationCode)
                    : recordService.aggregateChildrenForView(moduleAlias, parentId, relationCode);
            captureReadTexts(children, true);
            return new WebListResponse<>(children.stream().map(record -> projectAggregateExpansion(record, outputFields)).toList());
        });
    }

    /** Keeps dynamic row expansions compatible with the standard reference-aware field renderer. */
    private static Map<String, Object> projectAggregateExpansion(DynamicRecord record, List<String> fields) {
        LinkedHashMap<String, Object> output = new LinkedHashMap<>();
        output.put("id", record.getId());
        output.put("version", record.getVersion());
        output.put("deletedAt", record.getDeletedAt());
        Map<String, Object> values = record.outputValues(FieldOutputContext.LIST);
        for (String field : fields) {
            if (values.containsKey(field)) {
                output.put(field, values.get(field));
            }
        }
        var projected = java.util.Collections.unmodifiableMap(output);
        net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener().onOwnerCopy(record, projected);
        return projected;
    }

    @Override
    @GetMapping("/query/schema")
    @ActionEndpoint(PlatformAction.QUERY)
    @ModuleDiscoveryEndpoint
    public QuerySchema querySchema(@RequestParam(required = false) String uiConfigId) {
        var plan = requireExecutionPlan(DynamicWebRequest.moduleAlias());
        querySupport.requireListUiConfig(plan, uiConfigId);
        return plan.querySchema();
    }

    @Override
    @CompiledRecordScope(CompiledRecordScope.Kind.EXECUTION)
    public <T> T webScope(Supplier<T> action) {
        return tenantScope(DynamicWebRequest.moduleAlias(), action);
    }

    @Override
    public Criteria queryCriteria(WebQueryRequest request) {
        var compiled = querySupport.criteria(requireExecutionPlan(DynamicWebRequest.moduleAlias()), request,
                service()::queryCriteria, criteria -> contentUserCriteria(service(), criteria));
        return ListQueryRestriction.apply(request, compiled);
    }

    private Criteria navigatorReferenceCriteria(String moduleAlias, WebQueryRequest request) {
        if (request == null) {
            return referenceSourceCriteria(moduleAlias, null);
        }
        boolean hasHost = hasText(request.navigatorHostModuleAlias());
        boolean hasTarget = hasText(request.navigatorTargetLevelKey());
        if (hasHost != hasTarget) {
            throw PlatformErrors.badRequest(PlatformErrorCodes.VALIDATION_FAILED,
                    "Navigator reference requires both host module alias and target level key");
        }
        Criteria sourceCriteria = referenceSourceCriteria(moduleAlias, request);
        if (!hasHost) return sourceCriteria;
        return andCriteria(sourceCriteria, PageContextScopePolicy.criteria(
                navigatorReferenceBindings(moduleAlias, request), request.externalQueryValues(), true));
    }

    /** Reference sources retain ordinary query controls but never inherit their own LIST_QUERY bindings. */
    private Criteria referenceSourceCriteria(String moduleAlias, WebQueryRequest request) {
        return contentUserCriteria(service(), querySupport.controlsCriteria(requireExecutionPlan(moduleAlias), request, service()::queryCriteria));
    }

    private List<PageContextBindingDefinition> navigatorReferenceBindings(String sourceModuleAlias, WebQueryRequest request) {
        var hostPlan = requireExecutionPlan(request.navigatorHostModuleAlias());
        var descriptor = runtimeContextService == null ? hostPlan.uiDescriptor()
                : runtimeContextService.context(request.navigatorHostModuleAlias()).uiDescriptor();
        var navigator = descriptor == null || descriptor.page() == null ? null : descriptor.page().navigator();
        if (navigator == null || navigator.levels().stream().noneMatch(level -> level.key().equals(request.navigatorTargetLevelKey())
                && level.sourceModuleAlias().equals(sourceModuleAlias))) {
            throw PlatformErrors.badRequest(PlatformErrorCodes.VALIDATION_FAILED,
                    "Navigator request target does not match source module");
        }
        return hostPlan.pageContextBindings().stream()
                .filter(binding -> binding.target() == PageContextTarget.NAVIGATOR_QUERY)
                .filter(binding -> request.navigatorTargetLevelKey().equals(binding.targetNavigatorLevelKey()))
                .toList();
    }

    @Override
    public List<PageContextBindingDefinition> recordScopeBindings() {
        return PageContextScopePolicy.recordScopeBindings(
                requireExecutionPlan(DynamicWebRequest.moduleAlias()).pageContextBindings());
    }

    private List<PageContextBindingDefinition> navigatorQueryBindings(String moduleAlias,
                                                                       PageContextTarget target) {
        return requireExecutionPlan(moduleAlias).pageContextBindings().stream()
                .filter(binding -> binding.target() == target)
                .toList();
    }

    private ModuleExecutionPlan requireExecutionPlan(String moduleAlias) {
        return executionPlanCatalog.find(moduleAlias).orElseThrow(() -> PlatformErrors.config(
                PlatformErrorCodes.CONFIG_MISSING,
                "Dynamic module has no executable published page plan: " + moduleAlias,
                ErrorScope.module(moduleAlias)));
    }

    @Override
    public Sort[] querySorts(WebQueryRequest request) {
        return querySorts(request, Set.of());
    }

    @Override
    public PageResult<DynamicRecord> queryRecords(WebQueryRequest request) {
        return queryRecords(request, RecordReadVisibility.ACTIVE);
    }

    @Override
    public java.util.Optional<? extends WebPageResponse<?>> recycleBinProjectedQuery(WebQueryRequest request) {
        return java.util.Optional.of(WebPageResponse.from(queryRecords(request, RecordReadVisibility.RETAINED)));
    }

    private PageResult<DynamicRecord> queryRecords(WebQueryRequest request, RecordReadVisibility visibility) {
        if (request == null && visibility == RecordReadVisibility.ACTIVE) {
            var page = CrudWeb.super.queryRecords(request);
            captureReadTexts(page.getRecords());
            return page;
        }
        WebPageRequest webPage = request == null ? WebPageRequest.DEFAULT : request.pageOrDefault();
        PageRequest pageRequest = PageRequest.of(webPage.pageNum(), webPage.pageSize());
        Criteria criteria = queryCriteria(request);
        Set<String> projectionFields = dynamicRelationProjectionReadService.resolveListOutputFields(
                DynamicWebRequest.moduleAlias(), recordService,
                projectionFields(DynamicWebRequest.moduleAlias()));
        Set<String> storageProjectionFields = pageReferenceStorageFields(projectionFields);
        Set<String> readFields = new LinkedHashSet<>(storageProjectionFields);
        recordService.moduleDefinitions().stream()
                .filter(module -> DynamicWebRequest.moduleAlias().equals(module.moduleAlias()))
                .flatMap(module -> module.references().stream())
                .filter(reference -> mainEntityAlias(DynamicWebRequest.moduleAlias()).equals(reference.sourceEntityAlias()))
                .filter(reference -> reference.projections().stream().anyMatch(projection -> projectionFields.contains(projection.outputField())))
                .map(reference -> reference.sourceField()).forEach(readFields::add);
        ProjectionQueryDescriptor projectionDescriptor = projectionListQueryDescriptor(readFields);
        Sort[] sorts = querySorts(request, projectionDescriptor.sortableFields());
        var contentOrdered = dynamicRelationProjectionReadService.queryContentOrderedList(DynamicWebRequest.moduleAlias(),
                recordService, readFields, criteria, pageRequest, visibility, sorts);
        if (contentOrdered.isPresent()) {
            var result = contentOrdered.get();
            populateReadProjections(result.getRecords(), projectionFields);
            captureReadTexts(result.getRecords());
            return PageResult.of(result.getRecords().stream().map(record -> project(record, projectionFields)).toList(),
                    result.getTotal(), pageRequest);
        }
        PageResult<DynamicRecord> projectedPage = projectionDescriptor.supported()
                ? queryProjectionRecords(readFields, criteria, pageRequest, visibility, sorts)
                : null;
        if (projectedPage != null) {
            populateReadProjections(projectedPage.getRecords(), projectionFields);
            captureReadTexts(projectedPage.getRecords());
            if (readFields.equals(storageProjectionFields)) return projectedPage;
            return PageResult.of(projectedPage.getRecords().stream().map(record -> project(record, projectionFields)).toList(),
                    projectedPage.getTotal(), PageRequest.of(projectedPage.getPageNum(), projectedPage.getPageSize()));
        }
        PageResult<DynamicRecord> page = visibility == RecordReadVisibility.RETAINED
                ? service().pageRecycleBin(criteria, pageRequest, sorts)
                : service().pageQuery(criteria, pageRequest, sorts);
        populateReadProjections(page.getRecords(), projectionFields);
        captureReadTexts(page.getRecords());
        Set<String> fields = projectionFields;
        List<DynamicRecord> records = page.getRecords().stream()
                .map(record -> project(record, fields))
                .toList();
        return PageResult.of(records, page.getTotal(), PageRequest.of(page.getPageNum(), page.getPageSize()));
    }

    private Sort[] querySorts(WebQueryRequest request, Set<String> additionalSortableFields) {
        if (request == null || request.sorts().isEmpty()) {
            return new Sort[0];
        }
        String moduleAlias = DynamicWebRequest.moduleAlias();
        Set<String> sortableFields = new LinkedHashSet<>(additionalSortableFields == null ? Set.of() : additionalSortableFields);
        sortableFields.addAll(runtimeSortFields(moduleAlias));
        querySupport.validateSorts(requireExecutionPlan(moduleAlias).querySchema(), request.sorts(), sortableFields);
        return DynamicWebQueryMapper.sorts(request.sorts());
    }

    /**
     * Sort capability has one platform-owned field whose transport is valid even when it is
     * intentionally absent from the user-configurable query form. Dynamic query schemas only
     * enumerate filter fields, so derive this narrow exception from the installed entity contract.
     */
    private Set<String> runtimeSortFields(String moduleAlias) {
        return querySupport.runtimeSortFields(recordService.describe(moduleAlias));
    }

    private ProjectionQueryDescriptor projectionListQueryDescriptor(Set<String> projectionFields) {
        if (projectionFields == null || projectionFields.isEmpty()) {
            return ProjectionQueryDescriptor.unsupported(DynamicWebRequest.moduleAlias(),
                    "dynamic_ui_config_list", Set.of(),
                    ProjectionQueryFallbackReason.MISSING_PROJECTION);
        }
        return dynamicRelationProjectionReadService.describeListQuery(
                DynamicWebRequest.moduleAlias(),
                recordService,
                projectionFields);
    }

    private PageResult<DynamicRecord> queryProjectionRecords(Set<String> projectionFields,
                                                             Criteria criteria,
                                                             PageRequest pageRequest,
                                                             RecordReadVisibility visibility,
                                                             Sort... sorts) {
        if (visibility == RecordReadVisibility.ACTIVE) {
            return dynamicRelationProjectionReadService.queryList(DynamicWebRequest.moduleAlias(), recordService,
                    projectionFields, criteria, pageRequest, sorts).orElse(null);
        }
        return dynamicRelationProjectionReadService.queryList(
                DynamicWebRequest.moduleAlias(),
                recordService,
                projectionFields,
                criteria,
                pageRequest,
                visibility,
                sorts
        ).orElse(null);
    }

    @Override
    public List<DynamicRecord> queryListRecords(WebQueryRequest request) {
        List<DynamicRecord> records = CrudWeb.super.queryListRecords(request);
        if (request == null) {
            captureReadTexts(records);
            return records;
        }
        Set<String> projectionFields = dynamicRelationProjectionReadService.resolveListOutputFields(
                DynamicWebRequest.moduleAlias(), recordService,
                projectionFields(DynamicWebRequest.moduleAlias()));
        populateReadProjections(records, projectionFields);
        captureReadTexts(records);
        return records.stream().map(record -> project(record, projectionFields)).toList();
    }

    @Override
    public boolean supportsUnpagedQuery() {
        return true;
    }

    @Override
    @PostMapping("/query")
    @ActionEndpoint(PlatformAction.QUERY)
    public WebPageResponse<DynamicRecord> query(@RequestBody(required = false) WebQueryRequest request) {
        return webScope(() -> {
            if (request != null && request.unpagedEnabled()) {
                List<DynamicRecord> records = WebOutputSupport.records(
                        service(), queryListRecords(request), FieldOutputContext.LIST);
                return attachListQuerySummaries(request, WebPageResponse.fromList(records));
            }
            PageResult<DynamicRecord> page = queryRecords(request);
            PageResult<DynamicRecord> output = WebOutputSupport.page(service(), page, FieldOutputContext.LIST);
            return attachListQuerySummaries(request, WebPageResponse.from(output, navigationContext(request, output)));
        });
    }

    @Override
    public WebPageResponse<DynamicRecord> attachListQuerySummaries(WebQueryRequest request,
                                                                     WebPageResponse<DynamicRecord> response) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        WebPageResponse<DynamicRecord> result = listQuerySummaryRuntime == null ? response : executionPlanCatalog.find(moduleAlias)
                .filter(plan -> plan.uiDescriptor().page() != null && plan.uiDescriptor().page().list() != null)
                .filter(plan -> !plan.uiDescriptor().page().list().querySummaries().isEmpty())
                .map(plan -> response.withSummaries(listQuerySummaryRuntime.summarize(moduleAlias,
                        plan.uiDescriptor().page().list().querySummaries(), request, response.total(),
                        additional -> recordService.count(moduleAlias, mainEntityAlias(moduleAlias),
                                Criteria.copyOf(queryCriteria(request)).and(
                                        additional == null ? Criteria.of() : additional)),
                        aggregateQuery -> recordService.aggregate(moduleAlias, mainEntityAlias(moduleAlias),
                                Criteria.copyOf(queryCriteria(request)), aggregateQuery))))
                .orElse(response);
        var language = BusinessContentQueryWebContext.language();
        if (contentQueries == null || language.isEmpty()) return result;
        var declared = contentQueries.fields(service());
        if (declared.isEmpty()) return result;
        var fields = requireExecutionPlan(moduleAlias).querySchema().fields().stream()
                .map(net.ximatai.muyun.spring.ability.query.QuerySchema.Field::name)
                .filter(declared::contains).collect(java.util.stream.Collectors.toSet());
        Criteria coverage = querySupport.criteria(requireExecutionPlan(moduleAlias), request, service()::queryCriteria,
                user -> contentQueries.coverageUserScope(service(), user));
        long missing = recordService.count(moduleAlias, mainEntityAlias(moduleAlias), Criteria.copyOf(coverage)
                .and(contentQueries.missingReadingCriteria(service(), fields, language.get())));
        return result.withBusinessContent(new net.ximatai.muyun.spring.web.WebBusinessContentQueryStatus(
                language.get(), missing, dynamicRelationProjectionReadService.contentReadings(service(), result.records(), declared),
                net.ximatai.muyun.spring.web.WebBusinessContentQueryStatus.GenerationScope.root(moduleAlias)));
    }

    /**
     * Read-only page-navigator projection.  It deliberately does not reuse the normal query
     * endpoint: the caller is authorized and data-scoped as {@link PlatformAction#REFERENCE}.
     */
    @PostMapping("/navigator/reference/query")
    @ActionEndpoint(PlatformAction.REFERENCE)
    public WebPageResponse<DynamicRecord> navigatorReferenceQuery(@RequestBody(required = false) WebQueryRequest request) {
        return webScope(() -> {
            WebPageRequest page = request == null ? WebPageRequest.DEFAULT : request.pageOrDefault();
            PageResult<DynamicRecord> result = recordService.pageForAction(
                    DynamicWebRequest.moduleAlias(),
                    mainEntityAlias(DynamicWebRequest.moduleAlias()),
                    PlatformAction.REFERENCE.code(),
                    navigatorReferenceCriteria(DynamicWebRequest.moduleAlias(), request),
                    PageRequest.of(page.pageNum(), page.pageSize()),
                    querySorts(request));
            return WebPageResponse.from(WebOutputSupport.page(service(), result, FieldOutputContext.LIST));
        });
    }

    /** Persisted-ID recovery uses the same REFERENCE data scope as candidate queries. */
    @PostMapping("/navigator/reference/translate")
    @ActionEndpoint(PlatformAction.REFERENCE)
    public WebPageResponse<DynamicRecord> navigatorReferenceTranslate(
            @RequestBody(required = false) WebReferenceTranslationRequest request) {
        return webScope(() -> {
            List<String> ids = request == null ? List.of() : request.ids();
            if (ids.isEmpty()) return WebPageResponse.fromList(List.of());
            String moduleAlias = DynamicWebRequest.moduleAlias();
            PageResult<DynamicRecord> result = recordService.pageForAction(moduleAlias, mainEntityAlias(moduleAlias),
                    PlatformAction.REFERENCE.code(), Criteria.of().in(StandardEntitySchema.ID_FIELD, ids),
                    PageRequest.of(1, ids.size()));
            return WebPageResponse.from(WebOutputSupport.page(service(), result, FieldOutputContext.LIST));
        });
    }

    /** Tree variant of the navigator reference surface, governed by the same REFERENCE action. */
    @PostMapping("/navigator/reference/tree/query")
    @ActionEndpoint(PlatformAction.REFERENCE)
    public WebListResponse<WebTreeNode<DynamicRecord>> navigatorReferenceTreeQuery(
            @RequestBody(required = false) WebQueryRequest request) {
        return webScope(() -> new WebListResponse<>(navigatorReferenceChildren(request, TreeAbility.ROOT_ID).stream()
                .map(record -> navigatorReferenceTreeNode(request, record))
                .toList()));
    }

    private List<DynamicRecord> navigatorReferenceChildren(WebQueryRequest request, String parentId) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        return recordService.childrenForAction(moduleAlias, mainEntityAlias(moduleAlias), PlatformAction.REFERENCE.code(),
                navigatorReferenceCriteria(moduleAlias, request), parentId);
    }

    private WebTreeNode<DynamicRecord> navigatorReferenceTreeNode(WebQueryRequest request, DynamicRecord record) {
        return new WebTreeNode<>(WebOutputSupport.record(service(), record, FieldOutputContext.VIEW),
                navigatorReferenceChildren(request, record.getId()).stream()
                        .map(child -> navigatorReferenceTreeNode(request, child))
                        .toList());
    }

    @GetMapping("/associations/relation-overview")
    @ActionEndpoint(PlatformAction.VIEW)
    public DynamicAssociationRelationOverview associationRelationOverview() {
        return webScope(() -> recordService.associationRelationOverview(DynamicWebRequest.moduleAlias()));
    }

    /**
     * Load only execution-plan declared embedded relations through the aggregate VIEW pipeline.
     * Page delivery must not depend on a relation opting into service-level auto-population.
     * This preserves aggregate ownership and avoids serializer-side database access.
     */
    @Override
    @GetMapping("/view/{id}")
    @ActionEndpoint(PlatformAction.VIEW)
    @CompiledRecordScope
    public DynamicRecord view(@PathVariable String id) {
        return webScope(() -> {
            DynamicRecord record = RecordReadSupport.requireVisible(webScopeName(), id,
                    selectForAction(PlatformAction.VIEW, id));
            requireRecordScope(record);
            return detailOutput(record);
        });
    }

    private DynamicRecord detailOutput(DynamicRecord record) {
        DynamicRecord output = WebOutputSupport.record(service(), record, FieldOutputContext.VIEW);
        if (output == null) return output;
        var plan = requireExecutionPlan(DynamicWebRequest.moduleAlias());
        DynamicRecord enriched = output.copy();
        net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener().onOwnerCopy(output, enriched);
        populateReadProjections(List.of(enriched), projectionFields(DynamicWebRequest.moduleAlias()));
        plan.uiDescriptor().detailRelations().stream()
                .filter(relation -> relation.embeddedField() != null)
                .forEach(relation -> enrichEmbeddedRelation(enriched, relation.code()));
        captureReadTexts(List.of(enriched));
        return enriched;
    }

    private void captureReadTexts(List<DynamicRecord> records) {
        captureReadTexts(records, false);
    }

    private void captureReadTexts(List<DynamicRecord> records, boolean expansion) {
        if (contentRecordPresentation != null) contentRecordPresentation.captureDynamic(DynamicWebRequest.moduleAlias(), records, expansion);
        if (recordTexts == null) return;
        recordService.moduleDefinitions().stream()
                .filter(module -> DynamicWebRequest.moduleAlias().equals(module.moduleAlias()))
                .findFirst().ifPresent(module -> {
                    if (expansion) recordTexts.captureDynamicExpansionReferences(module, records);
                    else recordTexts.captureDynamicReferences(module, records);
                });
    }

    private net.ximatai.muyun.spring.platform.web.BusinessContentRecordPresentationService contentRecordPresentation;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setBusinessContentRecordPresentation(net.ximatai.muyun.spring.platform.web.BusinessContentRecordPresentationService presentation) {
        this.contentRecordPresentation = presentation;
    }

    private void enrichEmbeddedRelation(DynamicRecord parent,
                                        String relationCode) {
        // The parent has already passed VIEW authorisation. Re-enter the aggregate relation read
        // rather than a child QUERY path so VIEW and QUERY scopes cannot silently diverge.
        parent.setChildren(relationCode, recordService.aggregateChildrenForView(
                DynamicWebRequest.moduleAlias(), parent.getId(), relationCode));
    }

    @GetMapping("/associations/design")
    @ActionEndpoint(PlatformAction.VIEW)
    public List<DynamicAssociationViewDescriptor> associationDesignDescriptors() {
        return webScope(() -> recordService.associationViewDesignDescriptors(DynamicWebRequest.moduleAlias()));
    }

    @PostMapping("/view/{id}/associations/{viewCode}/diagnose")
    @ActionEndpoint(PlatformAction.QUERY)
    public DynamicAssociationViewDiagnosis diagnoseAssociation(@PathVariable String id,
                                                               @PathVariable String viewCode,
                                                               @RequestBody(required = false) WebQueryRequest request) {
        return webScope(() -> {
            String moduleAlias = DynamicWebRequest.moduleAlias();
            String entityAlias = mainEntityAlias(moduleAlias);
            DynamicAssociationViewDescriptor view = recordService.associationView(moduleAlias, entityAlias, viewCode);
            Criteria criteria = targetQueryCriteria(view.targetModuleAlias(), view.targetEntityAlias(), request);
            return recordService.diagnoseAssociationView(moduleAlias, entityAlias, id, viewCode, criteria);
        });
    }

    @PostMapping("/view/{id}/associations/{viewCode}/query")
    @ActionEndpoint(PlatformAction.QUERY)
    public WebPageResponse<DynamicRecord> queryAssociation(@PathVariable String id,
                                                           @PathVariable String viewCode,
                                                           @RequestBody(required = false) WebQueryRequest request) {
        return webScope(() -> {
            String moduleAlias = DynamicWebRequest.moduleAlias();
            String entityAlias = mainEntityAlias(moduleAlias);
            DynamicAssociationViewDescriptor view = recordService.associationView(moduleAlias, entityAlias, viewCode);
            Criteria criteria = targetQueryCriteria(view.targetModuleAlias(), view.targetEntityAlias(), request);
            WebQueryRequest normalized = request == null ? new WebQueryRequest(null, List.of(), List.of()) : request;
            DynamicEntityOperations targetOperations = recordService.entity(view.targetModuleAlias(), view.targetEntityAlias());
            DynamicWebQueryFieldSupport.validatePhysicalSorts(targetOperations, normalized.sorts());
            PageResult<DynamicRecord> page = recordService.associationViewPage(moduleAlias, entityAlias, id,
                    viewCode, criteria, DynamicWebQueryMapper.page(normalized.pageOrDefault()),
                    DynamicWebQueryMapper.sorts(normalized.sorts()));
            return WebPageResponse.from(WebOutputSupport.page(targetOperations, page, FieldOutputContext.LIST));
        });
    }

    @Override
    @PostMapping("/insert")
    @ActionEndpoint(PlatformAction.CREATE)
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    @CompiledRecordScope(CompiledRecordScope.Kind.SAVE)
    public DynamicRecord insert(@RequestBody DynamicRecord normalized) {
        return net.ximatai.muyun.spring.platform.web.RecordSaveRequestSupport.execute(this, "create", null, normalized, () -> {
            return webScope(() -> {
                validateAuditInputs(normalized, null);
                applyRecordScopeForCreate(normalized);
                validateWritableSaveFields(normalized, "");
                validateUiSave(DynamicWebRequest.moduleAlias(), normalized);
                net.ximatai.muyun.spring.platform.web.RecordSaveRequestSupport.applyCreateOrganization(
                        DynamicWebRequest.moduleAlias(), normalized);
                String id = service().insert(normalized);
                syncAttachmentsIfPresent(DynamicWebRequest.moduleAlias(), id, normalized);
                DynamicRecord saved = detailOutput(service().select(id));
                StandardMutationResultSupport.created(this, id, recordLabel(saved));
                return saved;
            });
        });
    }

    @Override
    @PostMapping("/update/{id}")
    @ActionEndpoint(PlatformAction.UPDATE)
    @Transactional
    @CompiledRecordScope(CompiledRecordScope.Kind.SAVE)
    public DynamicRecord update(@PathVariable String id,
                                @RequestBody DynamicRecord normalized) {
        return net.ximatai.muyun.spring.platform.web.RecordSaveRequestSupport.execute(this, "update", id, normalized, () -> {
            return webScope(() -> {
                normalized.setId(id);
                DynamicRecord existing = selectForAction(PlatformAction.UPDATE, id);
                requireRecordScope(existing, PlatformAction.UPDATE);
                validateAuditInputs(normalized, existing);
                PageContextScopePolicy.applyForUpdate(normalized, existing, recordScopeBindings(), webScopeName(),
                        PlatformAction.UPDATE, pageSelectionContextResolvers());
                validateWritableSaveFields(normalized, "");
                validateUiSave(DynamicWebRequest.moduleAlias(), normalized);
                requireDataScopeRecord(PlatformAction.UPDATE, id);
                int count = service().update(normalized);
                syncAttachmentsIfPresent(DynamicWebRequest.moduleAlias(), id, normalized);
                DynamicRecord saved = detailOutput(selectForAction(PlatformAction.VIEW, id));
                if (count > 0) StandardMutationResultSupport.updated(this, id, recordLabel(saved));
                return saved;
            });
        });
    }

    @Autowired
    private RichTextImageService richTextImages;

    @PostMapping(value = "/rich-text-images/drafts/{id}/{fieldName}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ActionEndpoint(PlatformAction.CREATE)
    @CompiledRecordScope(CompiledRecordScope.Kind.SAVE)
    public Map<String, String> uploadNewRichTextImage(@PathVariable String id, @PathVariable String fieldName,
                                                      InputStream stream) {
        return webScope(() -> Map.of("id", richTextImages.upload(createImageDraft(id, fieldName), stream)));
    }

    @PostMapping(value = "/update/{id}/rich-text-images/{fieldName}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ActionEndpoint(PlatformAction.UPDATE)
    @CompiledRecordScope(CompiledRecordScope.Kind.SAVE)
    public Map<String, String> uploadUpdateRichTextImage(@PathVariable String id, @PathVariable String fieldName,
                                                         InputStream stream) {
        return webScope(() -> Map.of("id", richTextImages.upload(updateImageDraft(id, fieldName), stream)));
    }

    @GetMapping("/rich-text-images/drafts/{id}/{fieldName}/{fileId}")
    @ActionEndpoint(PlatformAction.CREATE)
    @CompiledRecordScope(CompiledRecordScope.Kind.SAVE)
    public ResponseEntity<byte[]> pendingNewRichTextImage(@PathVariable String id, @PathVariable String fieldName,
                                                          @PathVariable String fileId) {
        return webScope(() -> RichTextImageResponse.from(richTextImages.readPending(createImageDraft(id, fieldName), fileId)));
    }

    @GetMapping("/update/{id}/rich-text-images/{fieldName}/{fileId}")
    @ActionEndpoint(PlatformAction.UPDATE)
    @CompiledRecordScope(CompiledRecordScope.Kind.SAVE)
    public ResponseEntity<byte[]> pendingUpdateRichTextImage(@PathVariable String id, @PathVariable String fieldName,
                                                             @PathVariable String fileId) {
        return webScope(() -> RichTextImageResponse.from(richTextImages.readPending(updateImageDraft(id, fieldName), fileId)));
    }

    private RichTextImageService.Target createImageDraft(String id, String fieldName) {
        var target = richTextImageTarget(id, fieldName);
        if (service().getDao().existsById(id)) throw new PlatformAccessDeniedException("Rich text draft is unavailable");
        return target;
    }

    private RichTextImageService.Target updateImageDraft(String id, String fieldName) {
        var target = richTextImageTarget(id, fieldName);
        recordService.requireUpdateTarget(target.moduleAlias(), target.relationCode(), id,
                actionPolicy(PlatformAction.UPDATE), record -> requireRecordScope(record, PlatformAction.UPDATE));
        return target;
    }

    @GetMapping("/view/{id}/rich-text-images/{fieldName}/{fileId}")
    @ActionEndpoint(PlatformAction.VIEW)
    @CompiledRecordScope
    public ResponseEntity<byte[]> attachedRichTextImage(@PathVariable String id, @PathVariable String fieldName,
                                                        @PathVariable String fileId) {
        return webScope(() -> {
            var record = RecordReadSupport.requireVisible(webScopeName(), id, selectForAction(PlatformAction.VIEW, id));
            requireRecordScope(record);
            requireDataScopeRecord(PlatformAction.VIEW, id);
            var visible = WebOutputSupport.record(service(), record, FieldOutputContext.VIEW);
            return RichTextImageResponse.from(richTextImages.readBound(record.getTenantId(), richTextImageTarget(id, fieldName),
                    visible.outputValues(FieldOutputContext.VIEW).get(fieldName), fileId));
        });
    }

    private RichTextImageService.Target richTextImageTarget(String id, String fieldName) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        var main = recordService.newRecord(moduleAlias, mainEntityAlias(moduleAlias));
        if (main.getEntity().fields().stream().noneMatch(field -> field.isPhysical()
                && field.type() == FieldType.RICH_TEXT && field.code().equals(fieldName))) {
            throw new PlatformAccessDeniedException("Field is not a rich text image field");
        }
        return new RichTextImageService.Target(moduleAlias, main.getEntity().alias(), id, fieldName);
    }

    @PostMapping("/view/{id}/attachments/query")
    @ActionEndpoint(PlatformAction.VIEW)
    public List<RecordAttachment> queryAttachments(@PathVariable String id) {
        return webScope(() -> {
            requireAttachmentService();
            requireDataScopeRecord(PlatformAction.VIEW, id);
            return recordAttachmentService.listByRecord(DynamicWebRequest.moduleAlias(), id);
        });
    }

    @PostMapping("/view/{id}/attachments/add")
    @ActionEndpoint(PlatformAction.UPDATE)
    public List<RecordAttachment> addAttachment(@PathVariable String id,
                                                @RequestBody RecordAttachmentCommand command) {
        return webScope(() -> {
            requireAttachmentService();
            requireDataScopeRecord(PlatformAction.UPDATE, id);
            recordAttachmentService.add(DynamicWebRequest.moduleAlias(), id, command);
            return recordAttachmentService.listByRecord(DynamicWebRequest.moduleAlias(), id);
        });
    }

    @PostMapping("/view/{id}/attachments/upload-ticket")
    @ActionEndpoint(PlatformAction.UPDATE)
    public RecordAttachmentAccess issueAttachmentUploadTicket(@PathVariable String id) {
        return webScope(() -> {
            requireAttachmentAccessService();
            requireDataScopeRecord(PlatformAction.UPDATE, id);
            return recordAttachmentAccessService.issueUploadAccess(DynamicWebRequest.moduleAlias(), id);
        });
    }

    @PostMapping("/view/{id}/attachments/{attachmentId}/preview-ticket")
    @ActionEndpoint(PlatformAction.VIEW)
    public RecordAttachmentAccess issueAttachmentPreviewTicket(@PathVariable String id,
                                                              @PathVariable String attachmentId) {
        return webScope(() -> {
            requireAttachmentService();
            requireAttachmentAccessService();
            requireDataScopeRecord(PlatformAction.VIEW, id);
            RecordAttachment attachment = recordAttachmentService.requireAttachment(
                    DynamicWebRequest.moduleAlias(), id, attachmentId);
            return recordAttachmentAccessService.issuePreviewAccess(DynamicWebRequest.moduleAlias(), id, attachment);
        });
    }

    @PostMapping("/view/{id}/attachments/{attachmentId}/download-ticket")
    @ActionEndpoint(PlatformAction.VIEW)
    public RecordAttachmentAccess issueAttachmentDownloadTicket(@PathVariable String id,
                                                               @PathVariable String attachmentId) {
        return webScope(() -> {
            requireAttachmentService();
            requireAttachmentAccessService();
            requireDataScopeRecord(PlatformAction.VIEW, id);
            RecordAttachment attachment = recordAttachmentService.requireAttachment(
                    DynamicWebRequest.moduleAlias(), id, attachmentId);
            return recordAttachmentAccessService.issueDownloadAccess(DynamicWebRequest.moduleAlias(), id, attachment);
        });
    }

    @PostMapping("/view/{id}/attachments/update/{attachmentId}")
    @ActionEndpoint(PlatformAction.UPDATE)
    public List<RecordAttachment> updateAttachment(@PathVariable String id,
                                                   @PathVariable String attachmentId,
                                                   @RequestBody RecordAttachmentCommand command) {
        return webScope(() -> {
            requireAttachmentService();
            requireDataScopeRecord(PlatformAction.UPDATE, id);
            recordAttachmentService.updateAttachment(DynamicWebRequest.moduleAlias(), id, attachmentId, command);
            return recordAttachmentService.listByRecord(DynamicWebRequest.moduleAlias(), id);
        });
    }

    @PostMapping("/view/{id}/attachments/delete/{attachmentId}")
    @ActionEndpoint(PlatformAction.UPDATE)
    public List<RecordAttachment> deleteAttachment(@PathVariable String id,
                                                   @PathVariable String attachmentId) {
        return webScope(() -> {
            requireAttachmentService();
            requireDataScopeRecord(PlatformAction.UPDATE, id);
            return recordAttachmentService.deleteAttachment(DynamicWebRequest.moduleAlias(), id, attachmentId);
        });
    }

    private void syncAttachmentsIfPresent(String moduleAlias, String recordId, DynamicRecord record) {
        if (!record.mutationMetadata().containsKey("attachments")) {
            return;
        }
        requireAttachmentService();
        recordAttachmentService.replaceRecordAttachments(moduleAlias, recordId,
                attachmentCommands(record.mutationMetadata().get("attachments")));
    }

    private List<RecordAttachmentCommand> attachmentCommands(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> values)) {
            throw new PlatformException("dynamic record attachments must be array");
        }
        List<RecordAttachmentCommand> commands = new ArrayList<>();
        for (Object item : values) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new PlatformException("dynamic record attachment must be object");
            }
            commands.add(new RecordAttachmentCommand(
                    text(map.get("id")),
                    text(map.get("fileId")),
                    text(map.get("displayName")),
                    intValue(map.get("sort")),
                    text(map.get("remark"))
            ));
        }
        return commands;
    }

    private void requireAttachmentService() {
        if (recordAttachmentService == null) {
            throw new PlatformException("record attachment service is not configured");
        }
    }

    private void requireAttachmentAccessService() {
        if (recordAttachmentAccessService == null) {
            throw new PlatformException("record attachment access service is not configured");
        }
    }

    private DynamicRecord selectForAction(PlatformAction action, String id) {
        Object operations = service();
        if (operations instanceof DataScopeAbility<?> dataScopeAbility) {
            return selectFromDataScope(dataScopeAbility, action, id);
        }
        return service().select(id);
    }

    private void applyRecordScopeForCreate(DynamicRecord record) {
        PageContextScopePolicy.requiredRecordScopeValues(recordScopeBindings())
                .forEach((field, value) -> {
                    // Tenant ownership lives on the record envelope, never in business values.
                    if (StandardEntitySchema.TENANT_ID_FIELD.equals(field)) record.setTenantId(String.valueOf(value));
                    else record.setValue(field, value);
                });
    }

    private void requireRecordScope(DynamicRecord record) {
        requireRecordScope(record, PlatformAction.VIEW);
    }

    private void requireRecordScope(DynamicRecord record, PlatformAction action) {
        if (record == null) return;
        PageContextScopePolicy.requireRecordInScope(record, recordScopeBindings(), webScopeName(),
                action, pageSelectionContextResolvers());
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private DynamicRecord selectFromDataScope(DataScopeAbility dataScopeAbility, PlatformAction action, String id) {
        return (DynamicRecord) dataScopeAbility.selectForAction(action, id);
    }

    private String text(JsonNode node, String fieldName) {
        JsonNode value = node == null ? null : node.get(fieldName);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText().trim();
        return text.isBlank() ? null : text;
    }

    private void requireDataScopeRecord(PlatformAction action, String id) {
        Object operations = service();
        if (operations instanceof DataScopeAbility<?> dataScopeAbility) {
            requireRecordScope(dataScopeAbility, actionPolicy(action), id);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void requireRecordScope(DataScopeAbility dataScopeAbility, ActionExecutionPolicy policy, String id) {
        dataScopeAbility.requireRecordScope(policy, java.util.List.of(id));
    }

    private ActionExecutionPolicy actionPolicy(PlatformAction fallback) {
        return ActionExecutionContextHolder.current()
                .filter(context -> context.moduleAlias().equals(webScopeName()))
                .map(ActionExecutionContext::actionPolicy)
                .orElseGet(fallback::executionPolicy);
    }

    private Set<String> projectionFields(String moduleAlias) {
        return requireExecutionPlan(moduleAlias).readModel().fields().stream()
                .filter(field -> field.relationCode() == null || field.relationCode().isBlank())
                .map(net.ximatai.muyun.spring.platform.web.ResolvedModuleReadField::fieldName)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
    }

    private Criteria targetQueryCriteria(String moduleAlias, String entityAlias, WebQueryRequest request) {
        Criteria manualCriteria = request == null || request.conditions().isEmpty()
                ? Criteria.of()
                : criteria(moduleAlias, entityAlias, request.conditions());
        Criteria treeCriteria = request == null || request.criteria() == null
                ? Criteria.of()
                : criteria(moduleAlias, entityAlias, request.criteria());
        // Entity-level association reads do not require an independent target management page.
        // Only page-owned query inputs need the target's published execution facts.
        if (request == null || !hasText(request.uiConfigId()) && !hasText(request.queryTemplateId())
                && !hasText(request.quickSearch()) && request.quickSearchFields().isEmpty()
                && request.queryForm().values().stream().allMatch(DynamicWebQueryFormSupport::isEmptyValue)) {
            return contentUserCriteria(recordService.entity(moduleAlias, entityAlias), andCriteria(manualCriteria, treeCriteria));
        }
        ModuleExecutionPlan plan = requireExecutionPlan(moduleAlias);
        if (hasText(request.uiConfigId())) querySupport.requireListUiConfig(plan, request.uiConfigId());
        Criteria templateCriteria = querySupport.templateCriteria(plan, request,
                conditions -> recordService.queryCriteria(moduleAlias, entityAlias, conditions));
        Criteria queryFormCriteria = querySupport.queryFormCriteria(request, plan.queryFormFields(),
                conditions -> recordService.queryCriteria(moduleAlias, entityAlias, conditions));
        Criteria quickCriteria = querySupport.quickSearchCriteria(request, plan.querySchema());
        return contentUserCriteria(recordService.entity(moduleAlias, entityAlias),
                andCriteria(templateCriteria, queryFormCriteria, manualCriteria, treeCriteria, quickCriteria));
    }

    private void validateUiSave(String moduleAlias, DynamicRecord record) {
        Object uiConfigIdValue = record.mutationMetadata().get("uiConfigId");
        var plan = requireExecutionPlan(moduleAlias);
        String uiConfigId = uiConfigIdValue instanceof String value && hasText(value) ? value : null;
        querySupport.requireUiConfig(moduleAlias, plan.formUiConfigId(), uiConfigId, "FORM", "Save");
        validatePlanUiSave(moduleAlias, record, plan.mutationFieldValidations());
    }

    private void validatePlanUiSave(String moduleAlias, DynamicRecord record,
                                    List<ModuleMutationFieldValidation> validations) {
        for (ModuleMutationFieldValidation validation : validations) {
            if (validation.relationAlias() == null) {
                validatePlanUiRecordField(moduleAlias, record, validation, validation.fieldName(), null);
                continue;
            }
            List<DynamicRecord> rows = record.getChildren(validation.relationAlias());
            if (rows == null) continue;
            for (int index = 0; index < rows.size(); index++) {
                validatePlanUiRecordField(moduleAlias, rows.get(index), validation,
                        validation.relationAlias() + "." + validation.fieldName(), index);
            }
        }
    }

    private void validatePlanUiRecordField(String moduleAlias, DynamicRecord record,
                                            ModuleMutationFieldValidation validation, String fieldPath,
                                            Integer rowIndex) {
        if (validation.readOnly() && record.isExplicitlySet(validation.fieldName())) {
            throw PlatformErrors.validation(PlatformErrorCodes.VALIDATION_FAILED,
                    "UI read-only field cannot be saved: " + fieldPath, uiFieldTarget(moduleAlias, fieldPath, rowIndex));
        }
        if (validation.required()) {
            Object value = record.getValues().get(validation.fieldName());
            if (value == null || value instanceof String text && text.isBlank()) {
                throw PlatformErrors.validation(PlatformErrorCodes.VALIDATION_FAILED,
                        "UI required field is missing: " + fieldPath, uiFieldTarget(moduleAlias, fieldPath, rowIndex));
            }
        }
    }

    private ErrorTarget uiFieldTarget(String moduleAlias, String fieldPath, Integer rowIndex) {
        int separator = fieldPath.indexOf('.');
        if (separator < 0) {
            return ErrorTarget.field(fieldPath).module(moduleAlias);
        }
        ErrorTarget target = ErrorTarget.field(fieldPath.substring(separator + 1))
                .module(moduleAlias)
                .relation(fieldPath.substring(0, separator));
        return rowIndex == null ? target : target.row(rowIndex);
    }

    private void validateQueryTemplateBelongsToModule(String moduleAlias, String queryTemplateId) {
        if (!hasText(queryTemplateId)) {
            return;
        }
        requireLowCodeQueryServices();
        PlatformPageConfigSnapshot snapshot = pageConfigSnapshotService.snapshot(moduleAlias);
        PlatformQueryTemplate template = snapshot.queryTemplates().stream()
                .filter(item -> Objects.equals(item.getId(), queryTemplateId))
                .findFirst()
                .orElseThrow(() -> new PlatformException("Query template is not published or enabled in module snapshot: "
                        + queryTemplateId));
        if (!Objects.equals(template.getModuleAlias(), moduleAlias)) {
            throw new PlatformException("Query template must belong to module: " + moduleAlias);
        }
    }

    private void validateReferenceUiContexts(String sourceModuleAlias,
                                             DynamicReferenceDescriptor reference,
                                             WebReferenceResolveRequest request) {
        if (request == null || (!hasText(request.sourceUiConfigId())
                && !hasText(request.uiConfigId())
                && !hasText(request.queryTemplateId()))) {
            return;
        }
        if (hasText(request.sourceUiConfigId())) {
            requireLowCodePageServices();
            PlatformPageConfigSnapshot sourceSnapshot = pageConfigSnapshotService.snapshot(sourceModuleAlias);
            PlatformUiConfig sourceConfig = publishedUiConfig(sourceSnapshot, request.sourceUiConfigId());
            requireUiConfigTypes(sourceSnapshot, sourceConfig, Set.of(PlatformUiSetType.FORM, PlatformUiSetType.DETAIL),
                    "Reference source UI config");
        }
        if (hasText(request.uiConfigId())) {
            requireLowCodePageServices();
            PlatformPageConfigSnapshot targetSnapshot = pageConfigSnapshotService.snapshot(reference.targetModuleAlias());
            PlatformUiConfig targetConfig = publishedUiConfig(targetSnapshot, request.uiConfigId());
            requireUiConfigTypes(targetSnapshot, targetConfig, Set.of(PlatformUiSetType.LIST, PlatformUiSetType.REFERENCE),
                    "Reference target UI config");
        }
        if (hasText(request.queryTemplateId())) {
            validateQueryTemplateBelongsToModule(reference.targetModuleAlias(), request.queryTemplateId());
        }
    }

    private PlatformUiConfig publishedUiConfig(PlatformPageConfigSnapshot snapshot, String uiConfigId) {
        return snapshot.uiConfigs().stream()
                .filter(config -> Objects.equals(config.getId(), uiConfigId))
                .findFirst()
                .orElseThrow(() -> new PlatformException("UI config is not published in module snapshot: "
                        + uiConfigId));
    }

    private void requireUiConfigTypes(PlatformPageConfigSnapshot snapshot,
                                      PlatformUiConfig uiConfig,
                                      Set<PlatformUiSetType> allowedTypes,
                                      String label) {
        PlatformUiSet uiSet = snapshot.uiSets().stream()
                .filter(set -> Objects.equals(set.getId(), uiConfig.getUiSetId()))
                .findFirst()
                .orElseThrow(() -> new PlatformException("UI config set is not published in module snapshot: "
                        + uiConfig.getUiSetId()));
        if (!allowedTypes.contains(uiSet.getSetType())) {
            throw new PlatformException(label + " type is not allowed: " + uiSet.getSetType());
        }
    }

    private DynamicRecord project(DynamicRecord source, Set<String> fields) {
        DynamicRecord projected = new DynamicRecord(source.getEntity());
        projected.setId(source.getId());
        projected.setTenantId(source.getTenantId());
        projected.setVersion(source.getVersion());
        projected.setCreatedAt(source.getCreatedAt());
        projected.setUpdatedAt(source.getUpdatedAt());
        Map<String, FieldDefinition> fieldDefinitions = source.getEntity().fields().stream()
                .collect(java.util.stream.Collectors.toMap(FieldDefinition::fieldName, field -> field));
        for (String field : fields) {
            Map<String, Object> values = source.getValues();
            if (values.containsKey(field)) {
                FieldDefinition definition = fieldDefinitions.get(field);
                if (definition != null && definition.isPhysical()) {
                    projected.setValue(field, values.get(field));
                } else {
                    projected.putProjectedValue(field, values.get(field));
                }
            }
        }
        net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener().onOwnerCopy(source, projected);
        return projected;
    }

    /** Read enrichments are compiled output only and never accepted by mutation paths. */
    private void populateReadProjections(List<DynamicRecord> records, Set<String> fields) {
        populateStandardReferenceProjections(records, fields);
        populatePageReferencePaths(records, fields);
    }

    /** Dotted management-page fields are compiled read projections and never accepted by mutation paths. */
    private void populatePageReferencePaths(List<DynamicRecord> records, Set<String> fields) {
        if (fields == null || fields.stream().noneMatch(field -> field != null && field.contains("."))) {
            return;
        }
        PageReferenceProjectionReader.populate(new net.ximatai.muyun.spring.ability.reference.ReferenceTarget(
                        DynamicWebRequest.moduleAlias(), mainEntityAlias(DynamicWebRequest.moduleAlias())), records,
                fields == null ? List.of() : List.copyOf(fields), record -> {
                    Map<String, Object> values = new LinkedHashMap<>(record.getValues());
                    values.putAll(PlatformAuditReferences.values(record));
                    return values;
                }, (record, projections) -> projections.forEach(record::putReadProjectionValue));
    }

    /** Standard scope labels are resolved only when the selected output needs their source or label. */
    private void populateStandardReferenceProjections(List<DynamicRecord> records, Set<String> fields) {
        if (fields != null && !fields.contains(StandardEntitySchema.TENANT_ID_FIELD)
                && !fields.contains(StandardEntitySchema.TENANT_TITLE_FIELD)) {
            return;
        }
        new ReferenceReadPipeline<DynamicRecord>(PlatformTenantReferences.availablePlans(), List.of(),
                PlatformTenantReferences::values,
                (record, output) -> output.forEach(record::putReadProjectionValue),
                target -> PlatformAbilityRuntime.referenceTargetResolver()
                        .resolve(target).orElseThrow(),
                net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceReadObserver())
                .populate(records);
    }

    private static Set<String> pageReferenceStorageFields(Set<String> fields) {
        LinkedHashSet<String> storage = new LinkedHashSet<>(fields == null ? Set.of() : fields);
        storage.removeIf(field -> field != null && field.contains("."));
        if (fields != null) {
            fields.stream().filter(field -> field != null && field.contains("."))
                    .map(field -> field.substring(0, field.indexOf('.'))).forEach(storage::add);
        }
        return java.util.Collections.unmodifiableSet(storage);
    }

    private void requireLowCodePageServices() {
        if (pageConfigSnapshotService == null) {
            throw new PlatformException("dynamic low-code page services are not configured");
        }
    }

    private void requireLowCodeQueryServices() {
        if (pageConfigSnapshotService == null || queryItemService == null) {
            throw new PlatformException("dynamic low-code query services are not configured");
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private boolean actionIsHttpOnly(PlatformAction action) {
        return CapabilityModuleRegistry.defaultRegistry().actionOwner(action)
                .map(contribution -> contribution.isHttpOnlyDynamicAction(action)).orElse(false);
    }

    private String text(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isBlank() ? null : text;
    }

    private Integer intValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            throw new PlatformException("dynamic record attachment sort must be number", ex);
        }
    }

    @Override
    @PostMapping("/sort/{id}")
    @ActionEndpoint(PlatformAction.SORT)
    public int sort(HttpServletRequest httpRequest,
                                 @PathVariable String id,
                                 @RequestBody(required = false) TreeSortWebRequest request) {
        return webScope(() -> {
            TreeSortWebRequest normalized = request == null ? new TreeSortWebRequest(null, null, null) : request;
            String moduleAlias = DynamicWebRequest.moduleAlias();
            return DynamicCapabilityWebActionAdapter.sort(recordService, service(), moduleAlias, mainEntityAlias(moduleAlias), id,
                    normalized, treeSortScopeCriteria(moduleAlias, normalized.scope()),
                    net.ximatai.muyun.spring.common.web.RequestTraceContext.currentTraceId().orElse(null));
        });
    }

    private Criteria treeSortScopeCriteria(String moduleAlias, TreeSortScopeRequest scope) {
        if (scope == null) {
            if (!service().describe().capabilities().contains(EntityCapability.TREE.name())) {
                return Criteria.of();
            }
            return PageContextScopePolicy.criteria(
                    navigatorQueryBindings(moduleAlias, PageContextTarget.LIST_QUERY), Map.of(), false);
        }
        List<PageContextBindingDefinition> bindings;
        if (hasText(scope.navigatorHostModuleAlias())) {
            WebQueryRequest query = scope.toQueryRequest();
            bindings = navigatorReferenceBindings(moduleAlias, query);
            return PageContextScopePolicy.criteria(bindings, scope.externalQueryValues(), true);
        }
        bindings = navigatorQueryBindings(moduleAlias, PageContextTarget.LIST_QUERY);
        return PageContextScopePolicy.criteria(bindings, scope.externalQueryValues(), false);
    }

    @GetMapping("/describe")
    @ActionEndpoint(PlatformAction.VIEW)
    public DynamicModuleDescriptor describeModule(@PathVariable String moduleAlias) {
        return tenantScope(moduleAlias, () -> permissionScopedDescriptor(moduleAlias));
    }

    @GetMapping("/openapi")
    @ActionEndpoint(PlatformAction.VIEW)
    public Map<String, Object> openApi(@PathVariable String moduleAlias, HttpServletRequest request) {
        return tenantScope(moduleAlias, () -> OpenApi31Projector.project(openApiGenerator.generate(
                permissionScopedDescriptor(moduleAlias),
                action -> actionIsHttpOnly(action)
                        ? recordService.httpOnlyCapabilityAuthorizationAvailability(moduleAlias, action, Set.of()).available()
                        : recordService.actionAuthorizationAvailability(moduleAlias, action.code(), Set.of()).available()),
                request.getContextPath()));
    }

    @GetMapping("/navigation/{sessionId}/{recordId}")
    @ActionEndpoint(PlatformAction.VIEW)
    public PlatformRecordNavigationMove navigation(@PathVariable String sessionId,
                                                   @PathVariable String recordId) {
        return webScope(() -> {
            requireNavigationService();
            PlatformRecordNavigationMove move = navigationService.move(DynamicWebRequest.moduleAlias(), sessionId, recordId);
            requireNavigationViewScope(move.currentRecordId());
            requireNavigationViewScope(move.previousRecordId());
            requireNavigationViewScope(move.nextRecordId());
            return move;
        });
    }

    private net.ximatai.muyun.spring.platform.code.CodeBusinessFormService codeForms;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCodeForms(net.ximatai.muyun.spring.platform.code.CodeBusinessFormService service) { codeForms = service; }
    @Override
    @PostMapping("/code/form-state")
    @ActionEndpoint(PlatformAction.QUERY)
    public List<net.ximatai.muyun.spring.platform.code.CodeBusinessFieldState> codeFormState(
            @RequestBody(required = false) net.ximatai.muyun.spring.platform.code.CodeBusinessFormRequest request) {
        String module = DynamicWebRequest.moduleAlias();
        return tenantScope(module, () -> {
            if (codeForms == null) throw new IllegalStateException("Business code form runtime is not configured");
            return codeForms.fields(module, request);
        });
    }

    @PostMapping("/code/preview")
    @ActionEndpoint(PlatformAction.CREATE)
    public List<CodeBusinessPreviewItem> previewCode(@PathVariable String moduleAlias,
                                                     @RequestBody(required = false) DynamicRecord record) {
        return tenantScope(moduleAlias, () -> {
            if (codeBusinessPreviewService == null) {
                throw new PlatformException("code business preview service is not configured");
            }
            DynamicRecord normalized = record == null ? service().newRecord() : record;
            return codeBusinessPreviewService.preview(
                    moduleAlias,
                    mainEntityAlias(moduleAlias),
                    normalized.getValues(),
                    resolveOrganizationId(normalized),
                    null,
                    null
            );
        });
    }

    @PostMapping("/formula/preview")
    public DynamicFormulaPreviewResponse previewFormula(@PathVariable String moduleAlias,
                                                        @RequestBody(required = false) DynamicFormulaPreviewRequest request) {
        return tenantScope(moduleAlias, () -> {
            String entityAlias = mainEntityAlias(moduleAlias);
            DynamicFormulaPreviewRequest normalized = request == null ? new DynamicFormulaPreviewRequest(null) : request;
            DynamicRecord record = record(moduleAlias, entityAlias, normalized.record());
            return DynamicFormulaPreviewResponse.from(recordService.previewFormula(moduleAlias, entityAlias, record));
        });
    }

    @Override
    public List<DynamicActionDescriptor> listActions() {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        return recordService.actions(moduleAlias).stream()
                .filter(action -> recordService.actionAuthorizationAvailability(moduleAlias, action.code(), Set.of()).available())
                .toList();
    }

    @Override
    public DynamicWebActionExecutionResponse executeListAction(String actionCode, DynamicWebActionRequest request) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        requireActionLevel(moduleAlias, actionCode, Set.of(EntityActionLevel.LIST, EntityActionLevel.ANY),
                "dynamic action does not support list path: ");
        return executeAction(moduleAlias, actionCode, null, request);
    }

    @Override
    public void requireFormRecordScope(DynamicRecord record, ActionExecutionPolicy policy) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        recordService.requireRecordActionScope(moduleAlias, mainEntityAlias(moduleAlias), policy,
                java.util.List.of(record.getId()), CurrentUserContext.currentUser());
    }

    @Override
    public DynamicWebActionExecutionResponse executeFormAction(String actionCode, net.ximatai.muyun.spring.web.FormActionRequest<DynamicRecord> request) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        DynamicActionDescriptor action = recordService.action(moduleAlias, actionCode);
        if (!recordService.formActionSupported(moduleAlias, actionCode)) {
            throw new IllegalArgumentException("dynamic action does not support form context: " +
                    (action == null ? actionCode : action.title()));
        }
        if (request == null || request.record() == null) {
            throw new IllegalArgumentException("dynamic form action requires current form record: " + actionCode);
        }
        return DynamicWebActionExecutionResponse.from(recordService.executeAction(
                moduleAlias, actionCode, DynamicActionExecutionRequest.record(request.record())));
    }

    @Override
    public DynamicWebActionExecutionResponse executeBatchAction(String actionCode, DynamicWebActionRequest request) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        DynamicWebActionRequest normalized = request == null ? DynamicWebActionRequest.empty() : request;
        if (normalized.ids().isEmpty()) {
            throw new IllegalArgumentException("batch action requires ids");
        }
        requireActionLevel(moduleAlias, actionCode, Set.of(EntityActionLevel.BATCH, EntityActionLevel.ANY),
                "dynamic action does not support batch path: ");
        return executeAction(moduleAlias, actionCode, null, normalized);
    }

    @Override
    public DynamicWebActionExecutionResponse executeRecordAction(String actionCode,
                                                                 String recordId,
                                                                 DynamicWebActionRequest request) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        requireActionLevel(moduleAlias, actionCode, Set.of(EntityActionLevel.RECORD, EntityActionLevel.ANY),
                "dynamic action does not support record path: ");
        return executeAction(moduleAlias, actionCode, recordId, request);
    }

    @PostMapping("/{actionCode}/duplicate/check")
    public RecordDuplicateCheckResult checkDuplicate(@PathVariable String actionCode,
                                                     @RequestBody(required = false) DynamicWebDuplicateCheckRequest request) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        requireActionLevel(moduleAlias, actionCode, Set.of(EntityActionLevel.RECORD, EntityActionLevel.ANY),
                "dynamic duplicate action must be record action: ");
        return webScope(() -> {
            requireDuplicateCheckService();
            DynamicWebDuplicateCheckRequest normalized = request == null
                    ? DynamicWebDuplicateCheckRequest.empty()
                    : request;
            DynamicActionAvailability availability = recordService.actionAuthorizationAvailability(
                    moduleAlias, actionCode, duplicateRecordIds(normalized));
            if (!availability.available()) {
                throw new PlatformException(hasText(availability.message())
                        ? availability.message()
                        : "dynamic duplicate action is not available: " + actionCode);
            }
            return duplicateCheckService.check(moduleAlias, actionCode, normalized.recordId(), normalized.values());
        });
    }

    private Set<String> duplicateRecordIds(DynamicWebDuplicateCheckRequest request) {
        return request.recordId() == null || request.recordId().isBlank()
                ? Set.of()
                : Set.of(request.recordId().trim());
    }

    @Override
    @PostMapping("/references/{fieldName}/resolve")
    @ActionEndpoint(PlatformAction.REFERENCE)
    public WebReferenceResolveResponse reference(@PathVariable String fieldName,
                                                 @RequestBody(required = false) WebReferenceResolveRequest request) {
        return ReferenceWeb.super.reference(fieldName, request);
    }

    /** Resolves a declared child-entity reference without pretending that it belongs to the module root. */
    @PostMapping("/{entityAlias:[a-z][a-z0-9_]*}/references/{fieldName}/resolve")
    @ActionEndpoint(PlatformAction.REFERENCE)
    public WebReferenceResolveResponse relationReference(@PathVariable String entityAlias,
                                                         @PathVariable String fieldName,
                                                         @RequestBody(required = false) WebReferenceResolveRequest request) {
        return resolveReference(entityAlias, fieldName, request);
    }

    @PostMapping("/references/{fieldName}/generate")
    @ActionEndpoint(PlatformAction.REFERENCE)
    public RecordGenerationResult generateFromReference(@PathVariable String fieldName,
                                                        @RequestBody(required = false) DynamicWebReferenceGenerationRequest request) {
        return webScope(() -> {
            DynamicWebReferenceGenerationRequest normalized = request == null
                    ? new DynamicWebReferenceGenerationRequest(null)
                    : request;
            return referenceGenerationFacade().generateFromReference(
                    DynamicWebRequest.moduleAlias(),
                    mainEntityAlias(DynamicWebRequest.moduleAlias()),
                    fieldName,
                    normalized.sourceRecordId()
            );
        });
    }

    @PostMapping("/generation/confirm")
    @ActionEndpoint(PlatformAction.CREATE)
    public RecordGenerationCommitResult confirmGeneratedDraft(@RequestBody(required = false) DynamicWebGenerationConfirmRequest request) {
        return webScope(() -> {
            DynamicWebGenerationConfirmRequest normalized = request == null
                    ? new DynamicWebGenerationConfirmRequest(null, null, null, null)
                    : request;
            String targetModuleAlias = requireText(normalized.targetModuleAlias(), "targetModuleAlias");
            String targetEntityAlias = requireText(normalized.targetEntityAlias(), "targetEntityAlias");
            requirePathModule(targetModuleAlias);
            DynamicRecord draft = record(targetModuleAlias, targetEntityAlias, normalized.record());
            String id = referenceGenerationFacade().confirmDraft(new RecordGenerationDraft(
                    targetModuleAlias,
                    targetEntityAlias,
                    draft,
                    normalized.originContext()
            ));
            return new RecordGenerationCommitResult(
                    normalized.originContext() == null ? null : normalized.originContext().generationRuleId(),
                    normalized.originContext() == null ? null : normalized.originContext().batchId(),
                    targetModuleAlias,
                    List.of(id)
            );
        });
    }

    private DynamicWebActionExecutionResponse executeAction(String moduleAlias,
                                                            String actionCode,
                                                            String pathRecordId,
                                                            DynamicWebActionRequest request) {
        String entityAlias = recordService.actionEntityAlias(moduleAlias, actionCode);
        return DynamicWebActionExecutionResponse.from(recordService.executeAction(
                moduleAlias, actionCode, actionRequest(moduleAlias, entityAlias, pathRecordId, request)));
    }

    @Override
    public WebReferenceResolveResponse resolveReference(String fieldName, WebReferenceResolveRequest request) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        return resolveReference(mainEntityAlias(moduleAlias), fieldName, request);
    }

    private WebReferenceResolveResponse resolveReference(String entityAlias, String fieldName,
                                                          WebReferenceResolveRequest request) {
        String moduleAlias = DynamicWebRequest.moduleAlias();
        WebReferenceResolveRequest normalized = request == null ? WebReferenceResolveRequest.empty() : request;
        DynamicReferenceDescriptor reference = recordService.reference(moduleAlias, entityAlias, fieldName);
        if (reference == null) throw new PlatformException("dynamic reference is not available");
        validateReferenceUiContexts(moduleAlias, reference, normalized);
        return WebReferenceTenantScope.within(normalized, reference.tenantScope(),
                sourceRecordId -> recordService.referenceSourceTenant(moduleAlias, entityAlias, sourceRecordId),
                () -> {
                    PlatformAbilityRuntime.referenceTargetResolver()
                            .requireCandidateAccess(ReferenceTarget.of(reference.targetModuleAlias(), reference.targetEntityAlias()));
                    return withReferenceTexts(reference, normalized.mode() == WebReferenceResolveMode.TREE
                            ? dynamicReferenceTree(reference, normalized)
                            : resolveReferenceCandidates(moduleAlias, entityAlias, fieldName, normalized, reference));
                });
    }

    private WebReferenceResolveResponse resolveReferenceCandidates(String moduleAlias, String entityAlias, String fieldName,
            WebReferenceResolveRequest request, DynamicReferenceDescriptor reference) {
        var normalized = new DynamicReferenceResolveRequest(dynamicResolveMode(request.mode()), dynamicMatchMode(request.matchMode()),
                request.fuzzy(), request.values(), referenceCriteria(reference, request), DynamicWebQueryMapper.page(request.page()),
                request.includeProjections(), request.formValues());
        if (contentQueries == null) return webReferenceResponse(recordService.resolveFieldReference(moduleAlias, entityAlias, fieldName, normalized));
        return webReferenceResponse(recordService.resolveFieldReference(moduleAlias, entityAlias, fieldName, normalized,
                user -> contentReferenceUserCriteria(reference, user)));
    }

    private Criteria contentReferenceUserCriteria(DynamicReferenceDescriptor reference, Criteria user) {
        if (contentQueries == null || reference == null) return user;
        var target = ReferenceTarget.of(reference.targetModuleAlias(), reference.targetEntityAlias());
        net.ximatai.muyun.spring.ability.CrudAbility<?> producer = recordService.hasRegisteredDynamicEntity(target.moduleAlias(), target.entityAlias())
                ? recordService.entity(target.moduleAlias(), target.entityAlias())
                : PlatformAbilityRuntime.referenceTargetResolver().resolve(target).orElse(null);
        return producer == null ? user : contentUserCriteria(producer, user);
    }

    private WebReferenceResolveResponse withReferenceTexts(DynamicReferenceDescriptor reference, WebReferenceResolveResponse response) {
        if (reference == null) return response;
        var target = ReferenceTarget.of(reference.targetModuleAlias(), reference.targetEntityAlias());
        String label = reference.labelField() == null ? "title" : reference.labelField();
        var projected = recordTexts == null ? response : recordTexts.projectReference(target.qualifiedName(), label, response);
        return contentRecordPresentation == null ? projected : contentRecordPresentation.projectReference(target, label,
                reference.candidateSubtitleProjection() == null ? null
                        : new net.ximatai.muyun.spring.ability.reference.ReferenceSelectionProjection(reference.candidateSubtitleProjection()).key(), projected);
    }

    private WebReferenceResolveResponse dynamicReferenceTree(DynamicReferenceDescriptor reference,
                                                              WebReferenceResolveRequest request) {
        if (reference == null) {
            throw new PlatformException("dynamic tree reference is not available");
        }
        Criteria criteria = referenceCriteria(reference, request);
        if (!recordService.hasRegisteredDynamicEntity(reference.targetModuleAlias(), reference.targetEntityAlias())) {
            if (staticReferenceResolveFacade == null) {
                throw new PlatformException("static reference tree resolver is not configured");
            }
            return withTreeCandidateSubtitles(reference, staticReferenceResolveFacade.resolveTargetTree(
                    ReferenceTarget.of(reference.targetModuleAlias(), reference.targetEntityAlias()), criteria, reference.labelField()));
        }
        List<WebTreeNode<WebReferenceResolveItem>> tree = dynamicReferenceChildren(reference, criteria, TreeAbility.ROOT_ID)
                .stream().map(record -> dynamicReferenceTreeNode(reference, criteria, record)).toList();
        return withTreeCandidateSubtitles(reference, new WebReferenceResolveResponse(
                tree.isEmpty() ? WebReferenceResolveStatus.NOT_FOUND : WebReferenceResolveStatus.OK,
                WebReferenceResolveMode.TREE, List.of(), List.of(), 0, 0, tree.size(), tree));
    }

    private WebReferenceResolveResponse withTreeCandidateSubtitles(DynamicReferenceDescriptor reference,
                                                                    WebReferenceResolveResponse response) {
        String path = reference.candidateSubtitleProjection();
        return net.ximatai.muyun.spring.web.WebReferenceCandidateSubtitles.apply(response,
                ReferenceTarget.of(reference.targetModuleAlias(), reference.targetEntityAlias()),
                path == null ? null : new net.ximatai.muyun.spring.ability.reference.ReferenceSelectionProjection(path),
                PlatformAbilityRuntime.referenceTargetResolver());
    }

    private List<DynamicRecord> dynamicReferenceChildren(DynamicReferenceDescriptor reference,
                                                         Criteria criteria,
                                                         String parentId) {
        return recordService.childrenForAction(reference.targetModuleAlias(), reference.targetEntityAlias(),
                PlatformAction.REFERENCE.code(), criteria, parentId);
    }

    private WebTreeNode<WebReferenceResolveItem> dynamicReferenceTreeNode(DynamicReferenceDescriptor reference,
                                                                           Criteria criteria,
                                                                           DynamicRecord record) {
        return new WebTreeNode<>(new WebReferenceResolveItem(record.getId(),
                recordService.referenceLabel(reference, record), null, null, null),
                dynamicReferenceChildren(reference, criteria, record.getId()).stream()
                        .map(child -> dynamicReferenceTreeNode(reference, criteria, child)).toList());
    }

    private Criteria referenceCriteria(DynamicReferenceDescriptor reference,
                                       WebReferenceResolveRequest request) {
        Criteria templateCriteria = Criteria.of();
        String queryTemplateId = hasText(request.queryTemplateId())
                ? request.queryTemplateId()
                : reference == null ? null : reference.queryTemplateId();
        if (reference != null && hasText(queryTemplateId)) {
            requireLowCodeQueryServices();
            validateQueryTemplateBelongsToModule(reference.targetModuleAlias(), queryTemplateId);
            templateCriteria = queryItemService.compileVisiblePublished(queryTemplateId, request.externalQueryValues());
        }
        Criteria manualCriteria = criteria(reference.targetModuleAlias(), reference.targetEntityAlias(),
                request.conditions());
        Criteria treeCriteria = criteria(reference.targetModuleAlias(), reference.targetEntityAlias(),
                request.criteria());
        return andCriteria(andCriteria(templateCriteria, manualCriteria, treeCriteria),
                candidateDependencyCriteria(reference, request.formValues()));
    }

    private Criteria candidateDependencyCriteria(DynamicReferenceDescriptor reference,
                                                 Map<String, Object> formValues) {
        return ReferenceCandidateCriteria.from(
                reference == null ? List.of() : reference.candidateDependencies(), formValues);
    }

    private DynamicReferenceMatchMode dynamicMatchMode(WebReferenceMatchMode value) {
        return value == null ? null : DynamicReferenceMatchMode.valueOf(value.name());
    }

    private DynamicReferenceResolveMode dynamicResolveMode(WebReferenceResolveMode value) {
        return value == null ? null : DynamicReferenceResolveMode.valueOf(value.name());
    }

    private WebReferenceResolveResponse webReferenceResponse(DynamicReferenceResolveResponse response) {
        return new WebReferenceResolveResponse(
                WebReferenceResolveStatus.valueOf(response.status().name()),
                WebReferenceResolveMode.valueOf(response.mode().name()),
                response.options().stream().map(this::webReferenceItem).toList(),
                response.results().stream().map(result -> new WebReferenceResolveResult(
                        result.input(),
                        WebReferenceResolveStatus.valueOf(result.status().name()),
                        result.matchedBy() == null ? null : WebReferenceMatchMode.valueOf(result.matchedBy().name()),
                        result.item() == null ? null : webReferenceItem(result.item()),
                        result.candidates().stream().map(this::webReferenceItem).toList()
                )).toList(),
                response.offset(), response.limit(), response.total());
    }

    private WebReferenceResolveItem webReferenceItem(net.ximatai.muyun.spring.dynamic.runtime.DynamicReferenceResolveItem item) {
        return new WebReferenceResolveItem(
                item.id(), item.title(),
                item.matchedBy() == null ? null : WebReferenceMatchMode.valueOf(item.matchedBy().name()),
                item.projections(), item.affectPatch()).withSubtitle(item.subtitle());
    }

    private ReferenceRecordGenerationFacade referenceGenerationFacade() {
        if (referenceRecordGenerationFacade == null) {
            throw new PlatformException("reference record generation facade is not configured");
        }
        return referenceRecordGenerationFacade;
    }

    private void requireDuplicateCheckService() {
        if (duplicateCheckService == null) {
            throw new PlatformException("record duplicate check service is not configured");
        }
    }

    private void requireNavigationService() {
        if (navigationService == null) {
            throw new PlatformException("record navigation service is not configured");
        }
    }

    private void requireNavigationViewScope(String recordId) {
        if (recordId != null && !recordId.isBlank()) {
            DynamicRecord visible = recordService.select(
                    DynamicWebRequest.moduleAlias(),
                    mainEntityAlias(DynamicWebRequest.moduleAlias()),
                    recordId);
            if (visible == null) {
                throw new PlatformException("record navigation record is not visible: " + recordId);
            }
        }
    }

    private PlatformRecordNavigationContext navigationContext(WebQueryRequest request,
                                                             PageResult<DynamicRecord> page) {
        if (request == null || !request.navigationSessionEnabled() || page.getRecords().isEmpty()) {
            return null;
        }
        requireNavigationService();
        return navigationService.createCurrentUserSession(
                DynamicWebRequest.moduleAlias(),
                mainEntityAlias(DynamicWebRequest.moduleAlias()),
                page.getRecords().stream().map(DynamicRecord::getId).toList(),
                page.getPageNum(),
                page.getPageSize(),
                page.getTotal(),
                request.navigationQueryKey()
        );
    }

    private String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new PlatformException("dynamic generation confirm requires " + fieldName);
        }
        return value.trim();
    }

    private void requirePathModule(String targetModuleAlias) {
        String pathModuleAlias = DynamicWebRequest.moduleAlias();
        if (!pathModuleAlias.equals(targetModuleAlias)) {
            throw new PlatformException("dynamic generation confirm targetModuleAlias mismatch: "
                    + targetModuleAlias + " != " + pathModuleAlias);
        }
    }

    private DynamicRecord record(String moduleAlias, String entityAlias, DynamicRecordPayload payload) {
        DynamicRecord record = recordService.newRecord(moduleAlias, entityAlias);
        DynamicRecordPayload normalized = payload == null ? DynamicRecordPayload.empty() : payload;
        if (normalized.id() != null && !normalized.id().isBlank()) {
            record.setId(normalized.id());
        }
        if (normalized.version() != null) {
            record.setVersion(normalized.version());
        }
        Set<String> readFields = DynamicWebRecordReadFields.readOnlyOutputs(recordService, moduleAlias, record);
        normalized.values().forEach((fieldName, value) -> {
            if (!readFields.contains(fieldName)) {
                record.setValue(fieldName, webRecordValue(record, fieldName, value));
            }
        });
        normalized.children().forEach((relationCode, rows) -> {
            if (rows == null) {
                throw new PlatformException("dynamic child relation must be array: " + relationCode);
            }
            String childEntityAlias = childEntityAlias(moduleAlias, entityAlias, relationCode);
            record.setChildren(
                    relationCode,
                    rows.stream()
                            .map(row -> record(moduleAlias, childEntityAlias, row))
                            .toList()
            );
        });
        return record;
    }

    /**
     * DTO-backed Web entries (formula preview, action payloads and generated drafts) do not use
     * {@link DynamicRecordJsonDeserializer}. Decode their numeric editor values at this adapter
     * boundary before passing them to the strongly typed DynamicRecord domain model.
     */
    private Object webRecordValue(DynamicRecord record, String fieldName, Object value) {
        FieldType type = record.getEntity().fields().stream()
                .filter(field -> field.fieldName().equals(fieldName))
                .map(FieldDefinition::type)
                .findFirst()
                .orElse(null);
        if (type == FieldType.LONG && value instanceof String text) {
            try {
                return Long.valueOf(text);
            } catch (NumberFormatException exception) {
                throw new PlatformException("invalid lossless long wire value: " + fieldName, exception);
            }
        }
        if (type == FieldType.LONG && value instanceof Number number && !(number instanceof Long)) {
            try {
                return new BigDecimal(number.toString()).longValueExact();
            } catch (NumberFormatException | ArithmeticException exception) {
                throw new PlatformException("invalid long wire value: " + fieldName, exception);
            }
        }
        if (type == FieldType.DECIMAL && value instanceof String text) {
            try {
                return new BigDecimal(text);
            } catch (NumberFormatException exception) {
                throw new PlatformException("invalid lossless decimal wire value: " + fieldName, exception);
            }
        }
        if (type == FieldType.DECIMAL && value instanceof Number number && !(number instanceof BigDecimal)) {
            return new BigDecimal(number.toString());
        }
        return value;
    }

    private void validateAuditInputs(DynamicRecord record, DynamicRecord existing) {
        validateAuditInputs(record, existing, existing == null ? Map.of() : persistedChildrenForUpdate(record, existing));
    }

    private Map<String, Map<String, DynamicRecord>> persistedChildrenForUpdate(DynamicRecord record,
                                                                                 DynamicRecord existing) {
        Map<String, Map<String, DynamicRecord>> persisted = new java.util.LinkedHashMap<>();
        record.getChildren().forEach((relation, rows) -> persisted.put(relation,
                recordService.aggregateChildrenForUpdate(DynamicWebRequest.moduleAlias(), existing.getId(), relation)
                        .stream().filter(child -> child.getId() != null)
                        .collect(java.util.stream.Collectors.toMap(DynamicRecord::getId, child -> child,
                                (left, right) -> left, java.util.LinkedHashMap::new))));
        return persisted;
    }

    private void validateAuditInputs(DynamicRecord record, DynamicRecord existing,
                                     Map<String, Map<String, DynamicRecord>> persistedChildren) {
        Map<String, Object> supplied = new java.util.LinkedHashMap<>();
        PlatformFieldPolicy.auditFields().forEach(field ->
                supplied.put(field.fieldName(), record.mutationMetadata().get("auditInput:" + field.fieldName())));
        PlatformAuditMutationGuard.validate(supplied, existing);
        record.getChildren().forEach((relation, rows) -> rows.forEach(row -> {
            DynamicRecord persisted = row.getId() == null ? null : persistedChildren
                    .getOrDefault(relation, Map.of()).get(row.getId());
            validateAuditInputs(row, persisted, Map.of());
        }));
    }

    private void validateWritableSaveFields(DynamicRecord record, String pathPrefix) {
        Map<String, FieldDefinition> fields = record.getEntity().fields().stream()
                .collect(java.util.stream.Collectors.toMap(FieldDefinition::fieldName, field -> field));
        for (String fieldCode : record.explicitFieldCodes()) {
            FieldDefinition field = fields.get(fieldCode);
            if (field != null && !field.isPhysical()) {
                throw new PlatformException("Virtual field cannot be saved: " + pathPrefix + fieldCode);
            }
        }
        record.getChildren().forEach((relationCode, rows) -> {
            if (rows == null) {
                return;
            }
            for (DynamicRecord row : rows) {
                validateWritableSaveFields(row, pathPrefix + relationCode + ".");
            }
        });
    }

    private String childEntityAlias(String moduleAlias, String parentEntityAlias, String relationCode) {
        return recordService.relations(moduleAlias).stream()
                .filter(relation -> relation.parentEntityAlias().equals(parentEntityAlias))
                .filter(relation -> relation.code().equals(relationCode))
                .map(DynamicRelationDescriptor::childEntityAlias)
                .findFirst()
                .orElseThrow(() -> new PlatformException("unknown dynamic child relation: " + relationCode));
    }

    private String mainEntityAlias(String moduleAlias) {
        return recordService.mainEntityAlias(moduleAlias);
    }

    private String resolveOrganizationId(DynamicRecord record) {
        if (record != null && record.getAuthOrganizationId() != null && !record.getAuthOrganizationId().isBlank()) {
            return record.getAuthOrganizationId();
        }
        return CurrentUserContext.currentUser()
                .map(CurrentUser::organizationId)
                .orElse(null);
    }

    private DynamicModuleDescriptor permissionScopedDescriptor(String moduleAlias) {
        DynamicModuleDescriptor descriptor = recordService.describe(moduleAlias);
        return new DynamicModuleDescriptor(
                descriptor.moduleAlias(),
                descriptor.title(),
                descriptor.mainEntityAlias(),
                visibleModuleActions(moduleAlias, descriptor.actions()),
                descriptor.entities().stream()
                        .map(entity -> new DynamicEntityDescriptor(
                                entity.entityAlias(),
                                entity.title(),
                                entity.capabilities(),
                                entity.sortPartitionFields(),
                                entity.fields(),
                                entity.formulaRules(),
                                visibleEntityActions(moduleAlias, entity.entityAlias(), entity.actions()),
                                entity.views(),
                                entity.associationViews(),
                                entity.fileReferences()
                        ))
                        .toList(),
                descriptor.relations(),
                descriptor.references(),
                descriptor.associationViews()
        );
    }

    private List<DynamicActionDescriptor> visibleModuleActions(String moduleAlias,
                                                               List<DynamicActionDescriptor> actions) {
        return actions.stream()
                .filter(action -> recordService.actionAuthorizationAvailability(
                        moduleAlias, action.code(), Set.of()).available())
                .toList();
    }

    private List<DynamicActionDescriptor> visibleEntityActions(String moduleAlias,
                                                               String entityAlias,
                                                               List<DynamicActionDescriptor> actions) {
        return actions.stream()
                .filter(action -> recordService.actionAuthorizationAvailability(
                        moduleAlias, entityAlias, action.code(), Set.of()).available())
                .toList();
    }

    private <T> T tenantScope(String moduleAlias, Supplier<T> action) {
        tenantRequestScope.requireActiveTenant(moduleAlias);
        return action.get();
    }

    private Criteria criteria(String moduleAlias, String entityAlias, List<WebQueryCondition> conditions) {
        List<DynamicQueryCondition> queryConditions = DynamicWebQueryMapper.queryConditions(conditions);
        if (queryConditions.isEmpty()) {
            return Criteria.of();
        }
        return recordService.queryCriteria(moduleAlias, entityAlias, queryConditions);
    }

    private Criteria criteria(String moduleAlias, String entityAlias,
                              net.ximatai.muyun.spring.web.WebQueryCriteria criteria) {
        if (criteria == null || criteria.isEmpty()) {
            return Criteria.of();
        }
        return DynamicWebQueryMapper.queryCriteria(criteria,
                conditions -> recordService.queryCriteria(moduleAlias, entityAlias, conditions));
    }

    private DynamicActionExecutionRequest actionRequest(String moduleAlias,
                                                        String entityAlias,
                                                        String pathRecordId,
                                                        DynamicWebActionRequest request) {
        DynamicWebActionRequest normalized = request == null ? DynamicWebActionRequest.empty() : request;
        String recordId = resolveActionRecordId(pathRecordId, normalized.recordId());
        DynamicActionExecutionRequest actionRequest = DynamicActionExecutionRequest.empty()
                .withRecordId(recordId)
                .withIds(normalized.ids())
                .withOrderedIds(normalized.orderedIds())
                .withBeforeId(normalized.beforeId())
                .withAfterId(normalized.afterId())
                .withParentId(normalized.parentId())
                .withFieldNames(normalized.fieldNames())
                .withQueryConditions(DynamicWebQueryMapper.queryConditions(normalized.conditions()))
                .withPayload(normalized.payload());
        if (normalized.record() != null && entityAlias != null) {
            actionRequest = actionRequest.withRecord(actionRecord(moduleAlias, entityAlias, recordId, normalized.record()));
        }
        if (!normalized.conditions().isEmpty() && entityAlias != null) {
            actionRequest = actionRequest.withCriteria(criteria(moduleAlias, entityAlias, normalized.conditions()));
        }
        if (normalized.page() != null) {
            actionRequest = actionRequest.withPageRequest(DynamicWebQueryMapper.page(normalized.page()));
        }
        if (!normalized.sorts().isEmpty()) {
            if (entityAlias != null) {
                DynamicWebQueryFieldSupport.validatePhysicalSorts(recordService.entity(moduleAlias, entityAlias),
                        normalized.sorts());
            }
            actionRequest = actionRequest.withSorts(List.of(DynamicWebQueryMapper.sorts(normalized.sorts())));
        }
        return actionRequest;
    }

    private void requireActionLevel(String moduleAlias,
                                    String actionCode,
                                    Set<EntityActionLevel> allowed,
        String messagePrefix) {
        DynamicActionDescriptor action = recordService.action(moduleAlias, actionCode);
        rejectReservedActionPath(action);
        EntityActionLevel level = action.actionLevel();
        if (!allowed.contains(level)) {
            throw new IllegalArgumentException(messagePrefix + actionCode);
        }
    }

    private void rejectReservedActionPath(DynamicActionDescriptor action) {
        if (PlatformWebPathRules.isReservedWebActionCode(action.code())
                && (action.category() != EntityActionCategory.STANDARD
                || !PlatformWebPathRules.isStandardActionPathCode(action.code()))) {
            String actionCode = action.code();
            throw new IllegalArgumentException("dynamic action path is reserved: " + actionCode);
        }
    }

    private String resolveActionRecordId(String pathRecordId, String bodyRecordId) {
        if (pathRecordId == null || pathRecordId.isBlank()) {
            return bodyRecordId;
        }
        if (bodyRecordId != null && !bodyRecordId.isBlank() && !pathRecordId.equals(bodyRecordId)) {
            throw new IllegalArgumentException("action path recordId must match request recordId");
        }
        return pathRecordId;
    }

    private DynamicRecord actionRecord(String moduleAlias,
                                       String entityAlias,
                                       String recordId,
                                       DynamicRecordPayload payload) {
        DynamicRecord record = record(moduleAlias, entityAlias, payload);
        if (recordId == null || recordId.isBlank()) {
            return record;
        }
        if (record.getId() != null && !record.getId().isBlank() && !recordId.equals(record.getId())) {
            throw new IllegalArgumentException("action request recordId must match record.id");
        }
        record.setId(recordId);
        return record;
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage();
    }

}
