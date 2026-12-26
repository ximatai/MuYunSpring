package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.web.BusinessContentQueryWebContext;

import net.ximatai.muyun.spring.ability.reference.PlatformStandardReferences;
import net.ximatai.muyun.spring.platform.module.StaticModuleReadProjectionDefinition;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.exception.ErrorScope;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryCompiler;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryDescriptors;
import net.ximatai.muyun.spring.ability.query.QueryField;
import net.ximatai.muyun.spring.ability.query.QueryOperator;
import net.ximatai.muyun.spring.ability.query.QueryRequest;
import net.ximatai.muyun.spring.ability.query.QuerySchema;
import net.ximatai.muyun.spring.ability.query.QueryValueType;
import net.ximatai.muyun.spring.ability.reference.ModuleReadProjection;
import net.ximatai.muyun.spring.ability.reference.ReferencePlan;
import net.ximatai.muyun.spring.ability.reference.StaticReferenceResolver;
import net.ximatai.muyun.spring.web.WebPageResponse;
import net.ximatai.muyun.spring.common.option.OptionLoadResolver;
import net.ximatai.muyun.spring.common.option.OptionSourceRegistry;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaResult;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class StaticRecordReadProjectionService {
    private final StaticModuleDefinitionCatalog staticModuleDefinitionCatalog;
    private final ModuleExecutionPlanCatalog moduleExecutionPlanCatalog;
    private final RelationProjectionReadService relationProjectionReadService;
    private final OptionSourceRegistry optionSourceRegistry;
    private RecordTextPresentationService recordTexts;
    private BusinessContentListQueryService contentLists;

    @Autowired(required = false)
    public void setBusinessContentListQueryService(BusinessContentListQueryService service) { contentLists = service; }

    private net.ximatai.muyun.spring.platform.content.BusinessContentQueryService contentQueries;

    @Autowired(required = false)
    public void setBusinessContentQueryService(net.ximatai.muyun.spring.platform.content.BusinessContentQueryService service) {
        this.contentQueries = service;
    }

    private QueryCompiler queryCompiler(ModuleExecutionPlan plan, CrudAbility<?> owner) {
        return new QueryCompiler(plan.queryDescriptor(), plan.querySchema().criteriaComposition(),
                criteria -> contentQueries == null ? criteria : contentQueries.expandUserText(owner, criteria));
    }

    @Autowired(required = false)
    public void setRecordTextPresentationService(RecordTextPresentationService recordTexts) {
        this.recordTexts = recordTexts;
    }

    public StaticRecordReadProjectionService(StaticModuleDefinitionCatalog staticModuleDefinitionCatalog) {
        this(staticModuleDefinitionCatalog, new ModuleExecutionPlanCatalog(staticModuleDefinitionCatalog),
                (RelationProjectionReadService) null, null);
    }

    @Autowired
    public StaticRecordReadProjectionService(StaticModuleDefinitionCatalog staticModuleDefinitionCatalog,
                                             ObjectProvider<RelationProjectionReadService> relationProjectionReadService,
                                             ObjectProvider<OptionSourceRegistry> optionSourceRegistry,
                                             ModuleExecutionPlanCatalog moduleExecutionPlanCatalog) {
        this(staticModuleDefinitionCatalog,
                moduleExecutionPlanCatalog,
                relationProjectionReadService == null ? null : relationProjectionReadService.getIfAvailable(),
                optionSourceRegistry == null ? null : optionSourceRegistry.getIfAvailable());
    }

    StaticRecordReadProjectionService(StaticModuleDefinitionCatalog staticModuleDefinitionCatalog,
                                      RelationProjectionQueryExecutor projectionQueryExecutor,
                                      RelationProjectionDatabaseTypeProvider databaseTypeProvider) {
        this(staticModuleDefinitionCatalog, new ModuleExecutionPlanCatalog(staticModuleDefinitionCatalog),
                new RelationProjectionReadService(projectionQueryExecutor, databaseTypeProvider), null);
    }

    StaticRecordReadProjectionService(StaticModuleDefinitionCatalog staticModuleDefinitionCatalog,
                                      RelationProjectionQueryExecutor projectionQueryExecutor,
                                      RelationProjectionDatabaseTypeProvider databaseTypeProvider,
                                      OptionSourceRegistry optionSourceRegistry) {
        this(staticModuleDefinitionCatalog, new ModuleExecutionPlanCatalog(staticModuleDefinitionCatalog),
                new RelationProjectionReadService(projectionQueryExecutor, databaseTypeProvider),
                optionSourceRegistry);
    }

    StaticRecordReadProjectionService(StaticModuleDefinitionCatalog staticModuleDefinitionCatalog,
                                      ModuleExecutionPlanCatalog moduleExecutionPlanCatalog,
                                      RelationProjectionReadService relationProjectionReadService,
                                      OptionSourceRegistry optionSourceRegistry) {
        this.staticModuleDefinitionCatalog = staticModuleDefinitionCatalog;
        this.moduleExecutionPlanCatalog = moduleExecutionPlanCatalog;
        this.relationProjectionReadService = relationProjectionReadService == null
                ? new RelationProjectionReadService()
                : relationProjectionReadService;
        this.optionSourceRegistry = optionSourceRegistry;
    }

    /**
     * Opt-in extension of a single, already authorized VIEW response. The entity remains the domain
     * result. Only the matching HTTP response receives the additional read-only display fields.
     */
    public <T extends EntityContract> T projectDetail(DataScopeAbility<T> owner, T record) {
        if (record == null || record.getId() == null || record.getTenantId() == null
                || record.getTenantId().isBlank() || Boolean.TRUE.equals(record.getDeleted())
                || !TenantContext.hasContext() || !TenantContext.matchesCurrentTenant(record)) return record;
        String alias = owner.getModuleAlias();
        var definition = staticModuleDefinitionCatalog.find(alias).orElse(null);
        if (definition == null || definition.readProjections().isEmpty()
                || definition.modelClass() == null || !definition.modelClass().isInstance(record)) return record;
        var plan = executionPlan(alias).orElse(null);
        var action = ActionExecutionContextHolder.current().orElse(null);
        if (plan == null || plan.uiDescriptor() == null || action == null) return record;
        var projection = RecordReadProjectionPlanner.detail(plan, definition, owner, record.getId(), action);
        if (projection == null || projection.outputFields().isEmpty()) return record;

        Criteria key = Criteria.of().eq("id", record.getId()).eq("tenantId", record.getTenantId());
        if (record.getVersion() != null) key.eq("version", record.getVersion());
        var scope = owner.readScopeByPolicy(action.actionPolicy(), key);
        var row = owner.withDataScopeTenant(scope, () -> relationProjectionReadService.detail(
                staticModuleDefinitionCatalog.definitions(), definition, projection, owner.activeCriteria(scope.criteria())));
        var fields = new java.util.LinkedHashMap<String, Object>();
        for (var field : projection.outputFields()) {
            String name = field.fieldName();
            if (row.get(name) != null) fields.put(name, row.get(name));
        }
        if (!fields.isEmpty()) StaticModuleWebWireValues.markDetail(record, fields);
        return record;
    }

    public <T> WebPageResponse<T> projectDefaultList(String moduleAlias,
                                                     WebPageResponse<T> response,
                                                     Object recordService) {
        RecordReadProjection projection = defaultListProjection(moduleAlias, recordService).orElse(null);
        if (projection == null) {
            return response;
        }
        return projectResponse(response, withReferenceSourceFields(moduleAlias, recordService, projection),
                modelClass(moduleAlias, recordService), recordService);
    }

    /** Native reading order, followed by the owner's ordinary read and output projection. */
    public <T extends net.ximatai.muyun.spring.common.model.contract.EntityContract> Optional<PageResult<T>>
            queryContentOrderedList(String moduleAlias, QueryRequest request, Criteria additionalCriteria,
                    PageRequest page, CrudAbility<T> owner, ActionExecutionPolicy policy, RecordReadVisibility visibility) {
        if (contentLists == null || BusinessContentQueryWebContext.language().isEmpty()) return Optional.empty();
        ModuleExecutionPlan plan = executionPlan(moduleAlias).orElseThrow();
        QueryCompiler compiler = queryCompiler(plan, owner);
        Sort[] sorts = compiler.sorts(request);
        if (!contentLists.applies(owner, sorts)) return Optional.empty();
        if (!visibility.action().matches(policy.actionCode())) throw new IllegalArgumentException("content query action mismatch");
        Criteria criteria = andCriteria(compiler.criteria(request), additionalCriteria);
        java.util.function.Function<Criteria, PageResult<T>> read = scoped -> {
            Criteria effective = visibility.apply(owner, scoped);
            RelationProjectionSqlPlan source = null;
            StaticModuleDefinition definition = staticModuleDefinitionCatalog.find(moduleAlias).orElseThrow();
            Optional<RecordReadProjection> projection = defaultListProjection(moduleAlias, owner);
            if (projection.isPresent() && relationProjectionReadService.describeListQuery(
                    staticModuleDefinitionCatalog.definitions(), definition, projection.get()).supported()) {
                source = relationProjectionReadService.prepareListSource(staticModuleDefinitionCatalog.definitions(),
                        definition, projection.get(), effective, sorts);
            }
            return contentLists.page(owner, source, effective, page, visibility, sorts);
        };
        if (owner instanceof DataScopeAbility<?> scoped) {
            DataScopeCriteriaResult scope = scoped.readScopeByPolicy(policy, criteria);
            return Optional.of(scoped.withDataScopeTenant(scope, () -> read.apply(scope.criteria())));
        }
        return Optional.of(read.apply(criteria));
    }

    public boolean supportsDefaultListQuery(String moduleAlias, Object recordService) {
        StaticModuleDefinition definition = staticModuleDefinitionCatalog.find(moduleAlias).orElse(null);
        if (definition == null) {
            return false;
        }
        Optional<RecordReadProjection> projection = defaultListProjection(moduleAlias, recordService);
        if (projection.isEmpty()) {
            return false;
        }
        ProjectionQueryDescriptor descriptor = relationProjectionReadService
                .describeListQuery(staticModuleDefinitionCatalog.definitions(), definition, projection.get());
        if (!descriptor.supported() && moduleExecutionPlanCatalog.find(moduleAlias).isPresent()
                && requiresDeclaredReadProjection(definition, projection.get())) {
            throw new IllegalStateException("declared static read projection cannot execute for module "
                    + moduleAlias + ": " + descriptor.fallbackReason());
        }
        return descriptor.supported();
    }

    public boolean hasModuleDefinition(String moduleAlias) {
        if (moduleAlias == null) {
            return false;
        }
        Optional<StaticModuleDefinition> definition = staticModuleDefinitionCatalog.find(moduleAlias);
        return definition != null && definition.isPresent();
    }

    public Criteria queryCriteria(String moduleAlias, Object recordService, QueryRequest request) {
        QueryDescriptor descriptor = projectionAwareQueryDescriptor(moduleAlias, recordService);
        return new QueryCompiler(descriptor, net.ximatai.muyun.spring.ability.query.QueryCriteriaComposition.TREE,
                criteria -> contentQueries == null || !(recordService instanceof CrudAbility<?> owner) ? criteria
                        : contentQueries.expandUserText(owner, criteria)).criteria(request);
    }

    public Sort[] querySorts(String moduleAlias, Object recordService, QueryRequest request) {
        QueryDescriptor descriptor = projectionAwareQueryDescriptor(moduleAlias, recordService);
        return new QueryCompiler(descriptor).sorts(request);
    }

    public QuerySchema querySchema(String moduleAlias, Object recordService) {
        return QuerySchema.from(projectionAwareQueryDescriptor(moduleAlias, recordService),
                modelClass(moduleAlias, recordService));
    }

    /**
     * Executes the shared static list-read pipeline. Standard and recycle-bin reads differ only by
     * their explicit record visibility and corresponding action policy.
     */
    public Optional<WebPageResponse<Map<String, Object>>> queryDefaultList(String moduleAlias,
                                                                           QueryRequest request,
                                                                           Criteria additionalCriteria,
                                                                           PageRequest pageRequest,
                                                                           CrudAbility<?> recordService,
                                                                           ActionExecutionPolicy actionPolicy,
                                                                           RecordReadVisibility visibility) {
        if (moduleAlias == null || recordService == null || actionPolicy == null || visibility == null
                || !supportsDefaultListQuery(moduleAlias, recordService)) {
            return Optional.empty();
        }
        if (!visibility.action().matches(actionPolicy.actionCode())) {
            throw new IllegalArgumentException("record visibility does not match query action: "
                    + visibility + " / " + actionPolicy.actionCode());
        }
        // The compiled plan owns the query allow-list.  Do not re-read a controller/service
        // declaration while executing a migrated standard module request.
        ModuleExecutionPlan plan = executionPlan(moduleAlias).orElseThrow();
        QueryCompiler compiler = queryCompiler(plan, recordService);
        Criteria criteria = andCriteria(compiler.criteria(request), additionalCriteria);
        Sort[] sorts = compiler.sorts(request);
        if (recordService instanceof DataScopeAbility<?> dataScopeAbility) {
            DataScopeCriteriaResult scope = dataScopeAbility.readScopeByPolicy(actionPolicy, criteria);
            return dataScopeAbility.withDataScopeTenant(scope,
                    () -> queryDefaultList(moduleAlias, visibility.apply(recordService, scope.criteria()),
                            pageRequest, recordService, visibility, sorts));
        }
        return queryDefaultList(moduleAlias, visibility.apply(recordService, criteria), pageRequest,
                recordService, visibility, sorts);
    }

    public Optional<WebPageResponse<Map<String, Object>>> queryDefaultList(String moduleAlias,
                                                                           QueryRequest request,
                                                                           PageRequest pageRequest,
                                                                           CrudAbility<?> recordService,
                                                                           ActionExecutionPolicy actionPolicy,
                                                                           RecordReadVisibility visibility) {
        return queryDefaultList(moduleAlias, request, Criteria.of(), pageRequest, recordService, actionPolicy, visibility);
    }

    /** Aggregates the same compiled default-list projection and query visibility as a list request. */
    public Optional<List<Map<String, Object>>> aggregateDefaultList(String moduleAlias,
                                                                     QueryRequest request,
                                                                     Criteria additionalCriteria,
                                                                     CrudAbility<?> recordService,
                                                                     ActionExecutionPolicy actionPolicy,
                                                                     RecordReadVisibility visibility,
                                                                     net.ximatai.muyun.database.core.orm.AggregateQuery aggregateQuery) {
        if (moduleAlias == null || recordService == null || actionPolicy == null || visibility == null
                || aggregateQuery == null) return Optional.empty();
        ModuleExecutionPlan plan = executionPlan(moduleAlias).orElseThrow();
        Criteria criteria = andCriteria(queryCompiler(plan, recordService)
                .criteria(request), additionalCriteria);
        if (recordService instanceof DataScopeAbility<?> dataScopeAbility) {
            DataScopeCriteriaResult scope = dataScopeAbility.readScopeByPolicy(actionPolicy, criteria);
            return dataScopeAbility.withDataScopeTenant(scope, () -> aggregateDefaultList(moduleAlias,
                    visibility.apply(recordService, scope.criteria()), recordService, aggregateQuery));
        }
        return aggregateDefaultList(moduleAlias, visibility.apply(recordService, criteria), recordService, aggregateQuery);
    }

    private Optional<List<Map<String, Object>>> aggregateDefaultList(String moduleAlias, Criteria criteria,
                                                                       Object recordService,
                                                                       net.ximatai.muyun.database.core.orm.AggregateQuery aggregateQuery) {
        StaticModuleDefinition definition = staticModuleDefinitionCatalog.find(moduleAlias).orElse(null);
        ModuleExecutionPlan plan = executionPlan(moduleAlias).orElseThrow();
        if (definition == null || !RecordReadProjectionPlanner.supportsDefaultListProjection(plan.uiDescriptor())) {
            return Optional.empty();
        }
        RecordReadProjection projection = withReferenceSourceFields(moduleAlias, recordService,
                RecordReadProjectionPlanner.defaultList(plan.uiDescriptor(), plan.readModel(), recordService,
                        ActionExecutionContextHolder.current().orElse(null)));
        if (supportsDefaultListQuery(moduleAlias, recordService)) {
            return relationProjectionReadService.aggregateList(staticModuleDefinitionCatalog.definitions(), definition,
                    projection, criteria, aggregateQuery);
        }
        return relationProjectionReadService.aggregateMainList(definition, criteria, aggregateQuery);
    }

    private static Criteria andCriteria(Criteria first, Criteria second) {
        if (first == null || first.isEmpty()) return second == null ? Criteria.of() : second;
        if (second == null || second.isEmpty()) return first;
        Criteria criteria = Criteria.of();
        criteria.andGroup(first.getRoot());
        criteria.andGroup(second.getRoot());
        return criteria;
    }

    public Optional<WebPageResponse<Map<String, Object>>> queryDefaultList(String moduleAlias,
                                                                           Criteria criteria,
                                                                           PageRequest pageRequest,
                                                                           Object recordService,
                                                                           Sort... sorts) {
        return queryDefaultList(moduleAlias, criteria, pageRequest, recordService, RecordReadVisibility.ACTIVE, sorts);
    }

    Optional<WebPageResponse<Map<String, Object>>> queryDefaultList(String moduleAlias,
            Criteria criteria, PageRequest pageRequest, Object recordService, RecordReadVisibility visibility, Sort... sorts) {
        StaticModuleDefinition definition = staticModuleDefinitionCatalog.find(moduleAlias).orElse(null);
        if (definition == null) {
            return Optional.empty();
        }
        ModuleExecutionPlan plan = executionPlan(moduleAlias).orElse(null);
        if (plan == null || !RecordReadProjectionPlanner.supportsDefaultListProjection(plan.uiDescriptor())) {
            return Optional.empty();
        }
        RecordReadProjection projection = withReferenceSourceFields(moduleAlias, recordService,
                RecordReadProjectionPlanner.defaultList(plan.uiDescriptor(), plan.readModel(), recordService,
                        ActionExecutionContextHolder.current().orElse(null)));
        PageResult<Map<String, Object>> page = relationProjectionReadService.queryListWithInternalFields(
                staticModuleDefinitionCatalog.definitions(), definition, projection, criteria, pageRequest,
                postReadFields(projection, modelClass(moduleAlias, recordService), recordService), sorts
        ).orElse(null);
        if (page == null) return Optional.empty();
        Class<?> modelClass = modelClass(moduleAlias, recordService);
        if (recordService instanceof CrudAbility<?> owner)
            net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener().onRecords(owner, page.getRecords());
        List<Map<String, Object>> records = postProcessStaticOutput(modelClass, projection, page.getRecords(), projected -> {
            if (recordTexts != null && recordService instanceof CrudAbility<?> ability)
                recordTexts.captureProjected(ability, projected, visibility);
        });
        return Optional.of(new WebPageResponse<>(records, page.getTotal(), page.getPageNum(), page.getPageSize(),
                page.getPages(), page.isTotalKnown(), null));
    }

    public Optional<WebPageResponse<Map<String, Object>>> queryExplicitList(String moduleAlias,
                                                                            List<String> outputFields,
                                                                            Criteria criteria,
                                                                            PageRequest pageRequest,
                                                                            Object recordService,
                                                                            Sort... sorts) {
        return queryExplicitList(moduleAlias, "explicit_list", outputFields, criteria, pageRequest, recordService,
                sorts);
    }

    public Optional<WebPageResponse<Map<String, Object>>> queryExplicitList(String moduleAlias,
                                                                            String viewCode,
                                                                            List<String> outputFields,
                                                                            Criteria criteria,
                                                                            PageRequest pageRequest,
                                                                            Object recordService,
                                                                            Sort... sorts) {
        return queryExplicitList(moduleAlias, viewCode, outputFields, criteria, pageRequest, recordService, false, sorts);
    }

    /**
     * The owning record action must already be authorized and must supply its bounded candidate criteria.
     * Keeps that source context for field policy and audit; it never grants a target-module list action.
     */
    public Optional<WebPageResponse<Map<String, Object>>> queryAuthorizedCandidates(String moduleAlias,
                                                                                    String viewCode,
                                                                                    List<String> outputFields,
                                                                                    Criteria criteria,
                                                                                    PageRequest pageRequest,
                                                                                    Object recordService,
                                                                                    Sort... sorts) {
        return queryExplicitList(moduleAlias, viewCode, outputFields, criteria, pageRequest, recordService, true, sorts);
    }

    private Optional<WebPageResponse<Map<String, Object>>> queryExplicitList(String moduleAlias,
                                                                             String viewCode,
                                                                             List<String> outputFields,
                                                                             Criteria criteria,
                                                                             PageRequest pageRequest,
                                                                             Object recordService,
                                                                             boolean sourceAuthorizedCandidates,
                                                                             Sort... sorts) {
        StaticModuleDefinition definition = staticModuleDefinitionCatalog.find(moduleAlias).orElse(null);
        if (definition == null) {
            return Optional.empty();
        }
        ModuleExecutionPlan plan = executionPlan(moduleAlias).orElse(null);
        if (plan == null) {
            return Optional.empty();
        }
        var sourceAction = ActionExecutionContextHolder.current().orElse(null);
        RecordReadProjection declared = sourceAuthorizedCandidates
                ? RecordReadProjectionPlanner.authorizedCandidates(moduleAlias, plan.readModel(), viewCode,
                        outputFields, recordService, sourceAction)
                : RecordReadProjectionPlanner.explicit(moduleAlias, plan.readModel(), viewCode,
                        outputFields, recordService, sourceAction);
        RecordReadProjection projection = withReferenceSourceFields(moduleAlias, recordService, declared);
        PageResult<Map<String, Object>> page = relationProjectionReadService.queryListWithInternalFields(
                staticModuleDefinitionCatalog.definitions(),
                definition,
                projection,
                criteria,
                pageRequest,
                postReadFields(projection, modelClass(moduleAlias, recordService), recordService),
                sorts
        ).orElse(null);
        if (page == null) {
            return Optional.empty();
        }
        Class<?> modelClass = modelClass(moduleAlias, recordService);
        if (recordService instanceof CrudAbility<?> owner)
            net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener().onRecords(owner, page.getRecords());
        List<Map<String, Object>> records = postProcessStaticOutput(modelClass, projection, page.getRecords(), projected -> {
            if (recordTexts != null && recordService instanceof CrudAbility<?> ability)
                recordTexts.captureProjected(ability, projected, RecordReadVisibility.ACTIVE);
        });
        WebPageResponse<Map<String, Object>> response = new WebPageResponse<>(
                records,
                page.getTotal(),
                page.getPageNum(),
                page.getPageSize(),
                page.getPages(),
                page.isTotalKnown(),
                null
        );
        return Optional.of(response);
    }

    private Class<?> modelClass(String moduleAlias, Object recordService) {
        if (recordService instanceof CrudAbility<?> crudAbility) {
            Class<?> modelClass = crudAbility.modelClass();
            if (modelClass != null) {
                return modelClass;
            }
        }
        return staticModuleDefinitionCatalog.find(moduleAlias)
                .map(StaticModuleDefinition::modelClass)
                .orElse(null);
    }

    private QueryDescriptor projectionAwareQueryDescriptor(String moduleAlias, Object recordService) {
        QueryDescriptor base = recordService instanceof QueryAbility<?> queryAbility
                ? queryAbility.queryDescriptor()
                : QueryDescriptor.builder(moduleAlias).build();
        QueryDescriptor.Builder builder = QueryDescriptor.builder(base.scopeName());
        base.fields().forEach(builder::field);
        for (String key : base.externalCriteriaKeys()) {
            var criteria = base.externalCriteria(key);
            builder.externalCriteria(criteria.key(), criteria.valueType(), criteria.valueSource(),
                    base.externalCriteriaResolver(key));
        }
        for (Sort sort : base.defaultSorts()) {
            builder.defaultSort(sort);
        }
        staticModuleDefinitionCatalog.find(moduleAlias)
                .stream()
                .flatMap(definition -> definition.readProjections().stream())
                .filter(projection -> projection.filterable() || projection.sortable())
                .forEach(projection -> builder.field(queryField(moduleAlias, recordService, projection)));
        return builder.build();
    }

    private QueryField queryField(String moduleAlias,
                                  Object recordService,
                                  StaticModuleReadProjectionDefinition projection) {
        QueryField field = projection.projectionType() == ModuleReadProjection.ProjectionType.EXISTS
                ? QueryField.of(projection.outputField(), QueryValueType.BOOLEAN, QueryOperator.EQ)
                : QueryDescriptors.field(modelClass(moduleAlias, recordService), projection.outputField());
        if (!projection.filterable()) {
            return new QueryField(
                    field.fieldName(),
                    field.title(),
                    field.valueType(),
                    Set.of(),
                    null,
                    projection.sortable(),
                    false,
                    field.optionBinding(),
                    field.selectionMode(),
                    field.optionTitleField(), field.reference(), field.persistentControl(), field.titleSource()
            );
        }
        if (projection.sortable()) {
            field = field.withSortable();
        }
        return field;
    }

    private Optional<RecordReadProjection> defaultListProjection(String moduleAlias, Object recordService) {
        if (moduleAlias == null || moduleAlias.isBlank()) {
            return Optional.empty();
        }
        return executionPlan(moduleAlias)
                .filter(plan -> RecordReadProjectionPlanner.supportsDefaultListProjection(plan.uiDescriptor()))
                .map(plan -> RecordReadProjectionPlanner.defaultList(
                        plan.uiDescriptor(),
                        plan.readModel(),
                        recordService,
                        ActionExecutionContextHolder.current().orElse(null)
                ));
    }

    private Optional<ModuleExecutionPlan> executionPlan(String moduleAlias) {
        Optional<ModuleExecutionPlan> catalogued = moduleExecutionPlanCatalog.find(moduleAlias);
        if (catalogued.isPresent()) return catalogued;
        if (staticModuleDefinitionCatalog.find(moduleAlias).isPresent()) {
            throw PlatformErrors.config(PlatformErrorCodes.CONFIG_MISSING,
                    "compiled module execution plan is required for static read projection: " + moduleAlias,
                    ErrorScope.module(moduleAlias));
        }
        return Optional.empty();
    }

    private static boolean requiresDeclaredReadProjection(StaticModuleDefinition definition,
                                                          RecordReadProjection projection) {
        if (definition == null || definition.readProjections().isEmpty() || projection == null) {
            return false;
        }
        Set<String> declaredOutputFields = definition.readProjections().stream()
                .map(StaticModuleReadProjectionDefinition::outputField)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return projection.outputFields().stream()
                .map(ViewFieldRef::fieldName)
                .anyMatch(declaredOutputFields::contains);
    }

    private List<String> outputFieldNames(RecordReadProjection projection, Class<?> modelClass) {
        LinkedHashSet<String> fields = projection.outputFields().stream()
                .map(ViewFieldRef::fieldName)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (modelClass != null) {
            PlatformStandardReferences.availablePlans().stream()
                    .filter(plan -> fields.contains(plan.sourceField()))
                    .flatMap(plan -> plan.projections().stream()).map(net.ximatai.muyun.spring.ability.reference.ReferenceProjection::outputField).forEach(fields::add);
            Set<String> optionLoadFields = projection.postReadTransforms().stream()
                    .map(RecordReadPostTransform::parse)
                    .flatMap(Optional::stream)
                    .filter(RecordReadPostTransform::isOptionLoad)
                    .map(RecordReadPostTransform::fieldName)
                    .collect(java.util.stream.Collectors.toSet());
            OptionLoadResolver.resolve(modelClass).stream()
                    .filter(definition -> optionLoadFields.contains(definition.outputField()))
                    .map(definition -> definition.outputField())
                    .forEach(fields::add);
        }
        return List.copyOf(fields);
    }

    private RecordReadProjection withReferenceSourceFields(String moduleAlias,
                                                            Object recordService,
                                                            RecordReadProjection projection) {
        Class<?> modelClass = modelClass(moduleAlias, recordService);
        if (modelClass == null || projection == null) {
            return projection;
        }
        List<String> internal = new java.util.ArrayList<>(projection.internalReadFields());
        internal.addAll(referenceSourceFields(projection, modelClass));
        if (contentQueries != null && recordService instanceof CrudAbility<?> owner && !contentQueries.fields(owner).isEmpty())
            internal.addAll(List.of("tenantId", "createdAt", "updatedAt", "version"));
        List<String> normalizedInternal = internal.stream().distinct().toList();
        if (normalizedInternal.equals(projection.internalReadFields())) {
            return projection;
        }
        return new RecordReadProjection(projection.moduleAlias(), projection.viewCode(), projection.actionCode(),
                projection.permissionCode(), projection.permissionActionCode(), projection.fieldReadPolicies(),
                projection.outputFields(), normalizedInternal, projection.postReadTransforms());
    }

    private Set<String> referenceSourceFields(RecordReadProjection projection, Class<?> modelClass) {
        if (projection == null || modelClass == null) return Set.of();
        Set<String> output = Set.copyOf(outputFieldNames(projection, modelClass));
        Set<String> internal = new LinkedHashSet<>();
        for (ReferencePlan plan : PlatformStandardReferences.withStaticPlans(modelClass)) {
            boolean projectionRequested = plan.projections().stream()
                    .anyMatch(item -> output.contains(item.outputField()));
            if (projectionRequested && !output.contains("tenantId")) internal.add("tenantId");
            if (projectionRequested && !output.contains(plan.sourceField())) {
                internal.add(plan.sourceField());
            }
        }
        for (net.ximatai.muyun.spring.ability.reference.ReferenceLoadPath path
                : StaticReferenceResolver.loadPaths(modelClass)) {
            if (output.contains(path.outputField()) && !output.contains("tenantId")) internal.add("tenantId");
            if (output.contains(path.outputField()) && !output.contains(path.sourceField())) {
                internal.add(path.sourceField());
            }
        }
        for (net.ximatai.muyun.spring.ability.reference.ReferenceSummaryPlan summary
                : StaticReferenceResolver.summaryPlans(modelClass)) {
            if (output.contains(summary.outputField()) && !output.contains("tenantId")) internal.add("tenantId");
            if (output.contains(summary.outputField()) && !output.contains(summary.sourceField())) {
                internal.add(summary.sourceField());
            }
        }
        for (net.ximatai.muyun.spring.common.option.OptionLoadDefinition load
                : OptionLoadResolver.resolve(modelClass)) {
            if (output.contains(load.outputField()) && !output.contains(load.sourceField())) {
                internal.add(load.sourceField());
            }
        }
        return internal;
    }

    private Set<String> postReadFields(RecordReadProjection projection, Class<?> modelClass, Object recordService) {
        var fields = new LinkedHashSet<>(referenceSourceFields(projection, modelClass));
        if (contentQueries != null && recordService instanceof CrudAbility<?> owner && !contentQueries.fields(owner).isEmpty())
            fields.addAll(List.of("tenantId", "createdAt", "updatedAt", "version"));
        return fields;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private <T> WebPageResponse<T> projectResponse(WebPageResponse<T> response,
                                                   RecordReadProjection projection,
                                                   Class<?> modelClass, Object recordService) {
        List<Map<String, Object>> records = postProcessStaticOutput(modelClass, projection,
                RecordReadProjectionProjector.projectWithInternalFields(response.records(), projection), projected -> {
                    if (recordTexts != null && recordService instanceof CrudAbility<?> ability)
                        recordTexts.captureProjectedSummaries(ability, projected);
                });
        return new WebPageResponse(
                records,
                response.total(),
                response.pageNum(),
                response.pageSize(),
                response.pages(),
                response.totalKnown(),
                response.navigation()
        );
    }

    private List<Map<String, Object>> postProcessStaticOutput(Class<?> modelClass,
                                                              RecordReadProjection projection,
                                                              List<Map<String, Object>> records,
                                                              java.util.function.Consumer<List<Map<String, Object>>> beforeRestriction) {
        var projected = RecordReadProjectionPostProcessor.applyStaticOutput(
                        modelClass,
                        projection,
                        records,
                        optionSourceRegistry);
        for (int index = 0; index < records.size(); index++)
            net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener().onOwnerCopy(records.get(index), projected.get(index));
        return ReferenceReadProjectionPostProcessor.apply(modelClass, projected,
                outputFieldNames(projection, modelClass), beforeRestriction);
    }
}
