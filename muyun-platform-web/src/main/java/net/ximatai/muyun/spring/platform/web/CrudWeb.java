package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.web.PlatformAuditMutationGuard;
import net.ximatai.muyun.spring.web.*;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.ability.child.ChildrenAbility;
import net.ximatai.muyun.spring.ability.form.FormSchema;
import net.ximatai.muyun.spring.ability.query.QuerySchema;
import net.ximatai.muyun.spring.web.query.WebQueryRequests;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.platform.ActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.security.FieldOutputContext;
import net.ximatai.muyun.spring.platform.module.StaticModuleServiceDeclaration;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface CrudWeb<T extends EntityContract, S extends CrudAbility<T>>
        extends QueryViewWeb<T, S>, RecordLabelWeb<T>, StaticModuleServiceDeclaration, RecordExchangeWeb<T,S> {
    @Override
    default CrudAbility<?> staticModuleService() {
        return service();
    }

    /** Read-only field policies and candidates. It performs no record read, allocation or mutation. */
    @PostMapping("/code/form-state")
    @ActionEndpoint(PlatformAction.QUERY)
    default List<net.ximatai.muyun.spring.platform.code.CodeBusinessFieldState> codeFormState(
            @RequestBody(required = false) net.ximatai.muyun.spring.platform.code.CodeBusinessFormRequest request) {
        return webScope(() -> {
            StandardModuleWebRuntime runtime = executionRuntime();
            if (runtime == null) throw new IllegalStateException("Business code forms require the standard module web runtime");
            return runtime.codeFormState(webScopeName(), request);
        });
    }

    default StaticRecordReadProjectionService staticRecordReadProjectionService() {
        return null;
    }

    /** Optional bridge for migrated controllers. Its presence makes execution-plan facts authoritative. */
    default StandardModuleWebRuntime standardModuleWebRuntime() {
        return null;
    }

    /**
     * Marks a controller that has completed the execution-plan migration.
     *
     * <p>Compatibility controllers may still derive their transport behaviour from a declaration
     * DSL while they are migrated one by one. A migrated controller must instead have both the
     * standard runtime and its compiled plan available; silently taking the compatibility branch
     * would recreate the second request-time source of truth this migration removes.</p>
     */
    default boolean requiresModuleExecutionPlan() {
        return false;
    }

    /**
     * Optional business policy for a server-validated menu entry. A module can expose more than
     * one menu entry without inventing a second CRUD module or duplicating its endpoints.
     */
    default ModulePageEntryPolicy<T> modulePageEntryPolicy() {
        return null;
    }

    /**
     * Required navigator list bindings scope every standard record operation, not only the list.
     * Dynamic controllers override this with their installed execution plan; static controllers
     * receive it from their compiled declaration through the standard runtime adapter.
     */
    default List<PageContextBindingDefinition> recordScopeBindings() {
        return CrudWebRuntimeSupport.recordScopeBindings(this);
    }

    /** Business-owned resolvers for opaque, server-authorized page selections. */
    default PageSelectionContextResolverRegistry pageSelectionContextResolvers() {
        return new PageSelectionContextResolverRegistry(List.of());
    }

    /** Additional static bindings contributed by a business selection extension. */
    default List<PageContextBindingDefinition> pageSelectionContextBindings() {
        return List.of();
    }

    private StandardModuleWebRuntime executionRuntime() {
        return CrudWebRuntimeSupport.executionRuntime(this);
    }

    private void requireExecutionPlanAtRequest() {
        CrudWebRuntimeSupport.requireExecutionPlan(this);
    }

    default List<T> queryListRecords(WebQueryRequest request) {
        requireUnpagedQuerySupported(request);
        if (service() instanceof DataScopeAbility<?>) {
            DataScopeAbility<?> dataScopeAbility = DataScopeAbility.cast(service());
            @SuppressWarnings("unchecked")
            List<T> result = (List<T>) dataScopeAbility.listForAction(
                    PlatformAction.QUERY, queryCriteria(request), querySorts(request));
            return result;
        }
        return service().list(queryCriteria(request), querySorts(request));
    }

    default boolean supportsUnpagedQuery() {
        return false;
    }

    default void requireUnpagedQuerySupported(WebQueryRequest request) {
        if (!supportsUnpagedQuery()) {
            throw new IllegalArgumentException("unpaged query is not supported by " + webScopeName());
        }
        if (request != null && request.page() != null) {
            throw new IllegalArgumentException("unpaged query cannot specify page");
        }
        if (request != null && request.navigationSessionEnabled()) {
            throw new IllegalArgumentException("unpaged query navigation is not supported by " + webScopeName());
        }
    }

    default Criteria queryCriteria(WebQueryRequest request) {
        Criteria criteria = CrudWebRuntimeSupport.queryCriteria(this, request);
        applyMenuEntryQueryCriteria(criteria);
        return criteria;
    }

    default Sort[] querySorts(WebQueryRequest request) {
        return CrudWebRuntimeSupport.querySorts(this, request);
    }

    default WebPageResponse<T> attachListQuerySummaries(WebQueryRequest request, WebPageResponse<T> response) {
        if (response == null) return null;
        List<WebListQuerySummaryItem> items = new java.util.ArrayList<>();
        String moduleAlias = moduleAliasForRuntime();
        StandardModuleWebRuntime runtime = executionRuntime();
        if (moduleAlias != null && runtime != null && runtime.hasPlan(moduleAlias)) {
            Criteria summaryCriteria = CrudWebRuntimeSupport.navigatorCriteria(this, request);
            applyMenuEntryQueryCriteria(summaryCriteria);
            items.addAll(runtime.listQuerySummaries(moduleAlias, request, response.total(), service(),
                    summaryCriteria,
                    StaticStandardMutationSupport.actionPolicy(this, PlatformAction.QUERY)));
        }
        if (items.stream().map(WebListQuerySummaryItem::key).distinct().count() != items.size()) {
            throw new IllegalStateException("duplicate list query summary result key: " + webScopeName());
        }
        WebPageResponse<T> result = response.withSummaries(items);
        if (moduleAlias != null && runtime != null && runtime.hasPlan(moduleAlias)
                && BusinessContentQueryWebContext.language().isPresent()) {
            Criteria navigation = CrudWebRuntimeSupport.navigatorCriteria(this, request);
            applyMenuEntryQueryCriteria(navigation);
            result = result.withBusinessContent(runtime.businessContentQueryStatus(moduleAlias, request, service(),
                    navigation, StaticStandardMutationSupport.actionPolicy(this, PlatformAction.QUERY), response.records()));
        }
        return result;
    }

    @GetMapping("/query/schema")
    @ActionEndpoint(PlatformAction.QUERY)
    @ModuleDiscoveryEndpoint
    default QuerySchema querySchema(@RequestParam(required = false) String uiConfigId) {
        return CrudWebRuntimeSupport.querySchema(this, uiConfigId);
    }

    @GetMapping("/form/schema")
    @ActionEndpoint(PlatformAction.VIEW)
    @ModuleDiscoveryEndpoint
    default FormSchema formSchema(@RequestParam(required = false) String resource,
                                  @RequestParam(required = false) String editorSurface) {
        return CrudWebRuntimeSupport.formSchema(this, resource, editorSurface);
    }

    /**
     * Resolves display defaults for an opaque page selection under CREATE authorization.
     * The returned values are convenience data for the form only; insert resolves the selection
     * independently and remains the sole write authority.
     */
    @GetMapping("/page-context/form-defaults")
    @ActionEndpoint(PlatformAction.CREATE)
    default Map<String, Object> pageContextFormDefaults() {
        return webScope(() -> PageContextScopePolicy.resolvedSelectionValues(
                pageSelectionContextBindings(), PageContextTarget.FORM_DEFAULT, webScopeName(),
                PlatformAction.CREATE, pageSelectionContextResolvers()));
    }

    @PostMapping("/query")
    @ActionEndpoint(PlatformAction.QUERY)
    @SuppressWarnings("unchecked")
    default WebPageResponse<T> query(@RequestBody(required = false) WebQueryRequest request) {
        return webScope(() -> {
            requireExecutionPlanAtRequest();
            if ((request == null || !request.unpagedEnabled()) && BusinessContentQueryWebContext.language().isPresent()
                    && moduleAliasForRuntime() != null && executionRuntime() != null
                    && executionRuntime().hasPlan(moduleAliasForRuntime())) {
                Criteria navigation = CrudWebRuntimeSupport.navigatorCriteria(this, request);
                applyMenuEntryQueryCriteria(navigation);
                WebPageRequest page = request == null ? WebPageRequest.DEFAULT : request.pageOrDefault();
                var ordered = executionRuntime().queryContentOrderedList(moduleAliasForRuntime(),
                        WebQueryRequests.from(CrudWebRuntimeSupport.withoutWorkspaceExternalValues(this, request)),
                        navigation, PageRequest.of(page.pageNum(), page.pageSize()), service(),
                        StaticStandardMutationSupport.actionPolicy(this, PlatformAction.QUERY), RecordReadVisibility.ACTIVE);
                if (ordered.isPresent()) {
                    var response = WebPageResponse.from(WebOutputSupport.page(service(), ordered.get(), FieldOutputContext.LIST));
                    return attachListQuerySummaries(request,
                            (WebPageResponse<T>) standardWirePage(projectStaticDefaultList(response)));
                }
            }
            if (request == null || !request.unpagedEnabled()) {
                Optional<WebPageResponse<Map<String, Object>>> projected = queryStaticProjectedList(
                        request, RecordReadVisibility.ACTIVE);
                if (projected.isPresent()) {
                    return attachListQuerySummaries(request,
                            (WebPageResponse<T>) (WebPageResponse<?>) standardWirePage(projected.get()));
                }
            }
            WebPageResponse<T> response;
            if (request != null && request.unpagedEnabled()) {
                List<T> records = WebOutputSupport.records(service(), queryListRecords(request), FieldOutputContext.LIST);
                response = WebPageResponse.fromList(records);
            } else {
                response = WebPageResponse.from(WebOutputSupport.page(service(), queryRecords(request), FieldOutputContext.LIST));
            }
            return attachListQuerySummaries(request,
                    (WebPageResponse<T>) standardWirePage(projectStaticDefaultList(response)));
        });
    }

    default Optional<WebPageResponse<Map<String, Object>>> queryStaticProjectedList(
            WebQueryRequest request, RecordReadVisibility visibility) {
        if (visibility == null) {
            return Optional.empty();
        }
        String moduleAlias = moduleAliasForRuntime();
        if (moduleAlias == null) return Optional.empty();
        WebPageRequest page = request == null ? WebPageRequest.DEFAULT : request.pageOrDefault();
        StandardModuleWebRuntime runtime = executionRuntime();
        if (requiresModuleExecutionPlan() || runtime != null && runtime.hasPlan(webScopeName())) {
            Criteria navigationCriteria = CrudWebRuntimeSupport.navigatorCriteria(this, request);
            applyMenuEntryQueryCriteria(navigationCriteria);
            return runtime.queryProjectedDefaultList(
                    moduleAlias,
                    WebQueryRequests.from(CrudWebRuntimeSupport.withoutWorkspaceExternalValues(this, request)),
                    navigationCriteria,
                    PageRequest.of(page.pageNum(), page.pageSize()),
                    service(),
                    StaticStandardMutationSupport.actionPolicy(this, visibility.action()),
                    visibility
            );
        }
        return Optional.empty();
    }

    default WebPageResponse<T> projectStaticDefaultList(WebPageResponse<T> response) {
        String moduleAlias = moduleAliasForRuntime();
        if (moduleAlias == null) return response;
        StandardModuleWebRuntime runtime = executionRuntime();
        if (requiresModuleExecutionPlan() || runtime != null && runtime.hasPlan(webScopeName())) {
            return runtime.projectDefaultList(moduleAlias, response, service());
        }
        return response;
    }

    private String moduleAliasForRuntime() {
        StandardModuleWebRuntime runtime = executionRuntime();
        if (requiresModuleExecutionPlan()) return webScopeName();
        if (runtime != null && runtime.hasPlan(webScopeName())) return webScopeName();
        if (this instanceof StaticModuleUiContributor contributor) return contributor.moduleUiDefinition().moduleAlias();
        return null;
    }

    private WebPageResponse<?> standardWirePage(WebPageResponse<?> response) {
        if (RequestContextHolder.getRequestAttributes() == null) {
            return response;
        }
        StandardModuleWebRuntime runtime = executionRuntime();
        String moduleAlias = moduleAliasForRuntime();
        if (runtime == null || moduleAlias == null || !runtime.hasPlan(moduleAlias)) {
            return response;
        }
        runtime.markWireResponse(moduleAlias);
        return response;
    }

    @SuppressWarnings("unchecked")
    private T standardWireRecord(T record) {
        if (RequestContextHolder.getRequestAttributes() == null) {
            return record;
        }
        StandardModuleWebRuntime runtime = executionRuntime();
        String moduleAlias = moduleAliasForRuntime();
        if (runtime == null || moduleAlias == null || !runtime.hasPlan(moduleAlias)) {
            return record;
        }
        runtime.markWireResponse(moduleAlias);
        return record;
    }

    @GetMapping("/view/{id}")
    @CompiledRecordScope
    @ActionEndpoint(PlatformAction.VIEW)
    default T view(@PathVariable String id) {
        return webScope(() -> {
            requireExecutionPlanAtRequest();
            T record = RecordReadSupport.requireVisible(webScopeName(), id,
                    StaticStandardMutationSupport.selectForAction(this, PlatformAction.VIEW, id));
            PageContextScopePolicy.requireRecordInScope(record, recordScopeBindings(), webScopeName(),
                    PlatformAction.VIEW, pageSelectionContextResolvers());
            requireMenuEntryRecord(PlatformAction.VIEW, record);
            return standardWireRecord(WebOutputSupport.record(service(), record,
                    FieldOutputContext.VIEW));
        });
    }

    @GetMapping("/view/{id}/content")
    @ActionEndpoint(PlatformAction.VIEW)
    default net.ximatai.muyun.spring.platform.content.BusinessContentService.Sources contentSources(@PathVariable String id) {
        return webScope(() -> BusinessContentWebSupport.current().sources(this, id));
    }

    @GetMapping("/view/{id}/content/{field}/history")
    @ActionEndpoint(PlatformAction.VIEW)
    default List<net.ximatai.muyun.spring.platform.content.BusinessContentService.SourceRevision> contentHistory(
            @PathVariable String id, @PathVariable String field,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return webScope(() -> BusinessContentWebSupport.current().history(this, id, field, PageRequest.of(page, size)));
    }

    @GetMapping("/view/{id}/relations/{relationCode}/{childId}/content")
    @ActionEndpoint(PlatformAction.VIEW)
    default net.ximatai.muyun.spring.platform.content.BusinessContentService.Sources childContentSources(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId) {
        return webScope(() -> BusinessContentWebSupport.current().childSources(this, id, relationCode, childId));
    }

    @GetMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/history")
    @ActionEndpoint(PlatformAction.VIEW)
    default List<net.ximatai.muyun.spring.platform.content.BusinessContentService.SourceRevision> childContentHistory(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId, @PathVariable String field,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return webScope(() -> BusinessContentWebSupport.current().childHistory(this, id, relationCode, childId, field, PageRequest.of(page, size)));
    }

    @GetMapping("/save-receipts/{requestId}")
    @ActionEndpoint(PlatformAction.VIEW)
    default RecordSaveRequestSupport.SaveReceipt saveReceipt(@PathVariable String requestId) {
        return RecordSaveRequestSupport.lookup(this, requestId);
    }

    @GetMapping("/view/{id}/content/reading")
    @ActionEndpoint(PlatformAction.VIEW)
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Reading contentReading(
            @PathVariable String id, @RequestParam String language) {
        return webScope(() -> BusinessContentWebSupport.current().reading(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, null, null), language));
    }

    @PostMapping("/content/generation/status")
    @CompiledRecordScope
    @ActionEndpoint(PlatformAction.VIEW)
    default BusinessContentGenerationBatch.Result contentGenerationBatchStatus(@RequestBody BusinessContentGenerationBatch.Command command) {
        return webScope(() -> BusinessContentWebSupport.current().generationBatch(this, null, null, command, false));
    }

    @PostMapping("/content/generation")
    @CompiledRecordScope
    @ActionEndpoint(PlatformAction.VIEW)
    default BusinessContentGenerationBatch.Result contentGenerationBatchRequest(@RequestBody BusinessContentGenerationBatch.Command command) {
        return webScope(() -> BusinessContentWebSupport.current().generationBatch(this, null, null, command, true));
    }

    @PostMapping("/view/{id}/relations/{relationCode}/content/generation/status")
    @CompiledRecordScope
    @ActionEndpoint(PlatformAction.VIEW)
    default BusinessContentGenerationBatch.Result childContentGenerationBatchStatus(@PathVariable String id, @PathVariable String relationCode,
            @RequestBody BusinessContentGenerationBatch.Command command) {
        return webScope(() -> BusinessContentWebSupport.current().generationBatch(this, id, relationCode, command, false));
    }

    @PostMapping("/view/{id}/relations/{relationCode}/content/generation")
    @CompiledRecordScope
    @ActionEndpoint(PlatformAction.VIEW)
    default BusinessContentGenerationBatch.Result childContentGenerationBatchRequest(@PathVariable String id, @PathVariable String relationCode,
            @RequestBody BusinessContentGenerationBatch.Command command) {
        return webScope(() -> BusinessContentWebSupport.current().generationBatch(this, id, relationCode, command, true));
    }

    @GetMapping("/view/{id}/content/{field}/translations/{language}/generation")
    @CompiledRecordScope
    @ActionEndpoint(PlatformAction.VIEW)
    default net.ximatai.muyun.spring.platform.content.BusinessContentGenerationService.Status contentGenerationStatus(
            @PathVariable String id, @PathVariable String field, @PathVariable String language) {
        return webScope(() -> BusinessContentWebSupport.current().generation(this,
                net.ximatai.muyun.spring.platform.content.BusinessContentService.Location.record(id), field, language, false, false));
    }

    @PostMapping("/view/{id}/content/{field}/translations/{language}/generation")
    @CompiledRecordScope
    @ActionEndpoint(PlatformAction.VIEW)
    default net.ximatai.muyun.spring.platform.content.BusinessContentGenerationService.Status contentGenerationRequest(
            @PathVariable String id, @PathVariable String field, @PathVariable String language,
            @RequestParam(defaultValue = "false") boolean retry) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().generation(this,
                        net.ximatai.muyun.spring.platform.content.BusinessContentService.Location.record(id), field, language, true, retry)));
    }

    @PostMapping("/view/{id}/content/{field}/translations/{language}/prepare")
    @ActionEndpoint(PlatformAction.CONTENT_EDIT)
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance contentTranslationPrepare(
            @PathVariable String id, @PathVariable String field, @PathVariable String language) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, null, null), field, language, "prepare", null)));
    }

    @PostMapping("/view/{id}/content/{field}/translations/{language}/review")
    @ActionEndpoint(PlatformAction.CONTENT_CONFIRM)
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance contentTranslationReview(
            @PathVariable String id, @PathVariable String field, @PathVariable String language) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, null, null), field, language, "review", null)));
    }

    @PostMapping("/view/{id}/content/{field}/translations/{language}/draft")
    @ActionEndpoint(PlatformAction.CONTENT_EDIT)
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance contentTranslationDraft(
            @PathVariable String id, @PathVariable String field, @PathVariable String language,
            @RequestBody net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Change change) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, null, null), field, language, "draft", change)));
    }

    @PostMapping("/view/{id}/content/{field}/translations/{language}/confirm")
    @ActionEndpoint(PlatformAction.CONTENT_CONFIRM)
    @BusinessMutation
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance contentTranslationConfirm(
            @PathVariable String id, @PathVariable String field, @PathVariable String language,
            @RequestBody net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Change change) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, null, null), field, language, "confirm", change)));
    }

    @PostMapping("/view/{id}/content/{field}/translations/{language}/remove")
    @ActionEndpoint(PlatformAction.CONTENT_EDIT)
    @BusinessMutation
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance contentTranslationRemove(
            @PathVariable String id, @PathVariable String field, @PathVariable String language,
            @RequestBody net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Change change) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, null, null), field, language, "remove", change)));
    }

    @GetMapping("/view/{id}/content/{field}/translations/{language}/history")
    @ActionEndpoint(PlatformAction.CONTENT_EDIT)
    default List<net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.TranslationRevision> contentTranslationHistory(
            @PathVariable String id, @PathVariable String field, @PathVariable String language,
            @RequestParam String sourceRevisionId, @RequestParam int sourceRevision,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return webScope(() -> BusinessContentWebSupport.current().translationHistory(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, null, null), field, language,
                sourceRevisionId, sourceRevision, PageRequest.of(page, size), PlatformAction.CONTENT_EDIT));
    }

    @GetMapping("/view/{id}/content/{field}/translations/{language}/review-history")
    @ActionEndpoint(PlatformAction.CONTENT_CONFIRM)
    default List<net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.TranslationRevision> contentTranslationReviewHistory(
            @PathVariable String id, @PathVariable String field, @PathVariable String language,
            @RequestParam String sourceRevisionId, @RequestParam int sourceRevision,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return webScope(() -> BusinessContentWebSupport.current().translationHistory(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, null, null), field, language,
                sourceRevisionId, sourceRevision, PageRequest.of(page, size), PlatformAction.CONTENT_CONFIRM));
    }

    @GetMapping("/view/{id}/relations/{relationCode}/{childId}/content/reading")
    @ActionEndpoint(PlatformAction.VIEW)
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Reading childContentReading(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId, @RequestParam String language) {
        return webScope(() -> BusinessContentWebSupport.current().reading(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), language));
    }

    @GetMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/translations/{language}/generation")
    @CompiledRecordScope
    @ActionEndpoint(PlatformAction.VIEW)
    default net.ximatai.muyun.spring.platform.content.BusinessContentGenerationService.Status childContentGenerationStatus(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId,
            @PathVariable String field, @PathVariable String language) {
        return webScope(() -> BusinessContentWebSupport.current().generation(this,
                new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), field, language, false, false));
    }

    @PostMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/translations/{language}/generation")
    @CompiledRecordScope
    @ActionEndpoint(PlatformAction.VIEW)
    default net.ximatai.muyun.spring.platform.content.BusinessContentGenerationService.Status childContentGenerationRequest(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId,
            @PathVariable String field, @PathVariable String language, @RequestParam(defaultValue = "false") boolean retry) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().generation(this,
                        new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), field, language, true, retry)));
    }

    @PostMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/translations/{language}/prepare")
    @ActionEndpoint(PlatformAction.CONTENT_EDIT)
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance childContentTranslationPrepare(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId, @PathVariable String field, @PathVariable String language) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), field, language, "prepare", null)));
    }

    @PostMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/translations/{language}/review")
    @ActionEndpoint(PlatformAction.CONTENT_CONFIRM)
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance childContentTranslationReview(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId, @PathVariable String field, @PathVariable String language) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), field, language, "review", null)));
    }

    @PostMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/translations/{language}/draft")
    @ActionEndpoint(PlatformAction.CONTENT_EDIT)
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance childContentTranslationDraft(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId, @PathVariable String field, @PathVariable String language,
            @RequestBody net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Change change) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), field, language, "draft", change)));
    }

    @PostMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/translations/{language}/confirm")
    @ActionEndpoint(PlatformAction.CONTENT_CONFIRM)
    @BusinessMutation
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance childContentTranslationConfirm(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId, @PathVariable String field, @PathVariable String language,
            @RequestBody net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Change change) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), field, language, "confirm", change)));
    }

    @PostMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/translations/{language}/remove")
    @ActionEndpoint(PlatformAction.CONTENT_EDIT)
    @BusinessMutation
    default net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Maintenance childContentTranslationRemove(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId, @PathVariable String field, @PathVariable String language,
            @RequestBody net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.Change change) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() ->
                BusinessContentWebSupport.current().maintain(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), field, language, "remove", change)));
    }

    @GetMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/translations/{language}/history")
    @ActionEndpoint(PlatformAction.CONTENT_EDIT)
    default List<net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.TranslationRevision> childContentTranslationHistory(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId, @PathVariable String field, @PathVariable String language,
            @RequestParam String sourceRevisionId, @RequestParam int sourceRevision,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return webScope(() -> BusinessContentWebSupport.current().translationHistory(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), field, language,
                sourceRevisionId, sourceRevision, PageRequest.of(page, size), PlatformAction.CONTENT_EDIT));
    }

    @GetMapping("/view/{id}/relations/{relationCode}/{childId}/content/{field}/translations/{language}/review-history")
    @ActionEndpoint(PlatformAction.CONTENT_CONFIRM)
    default List<net.ximatai.muyun.spring.platform.content.BusinessContentTranslationService.TranslationRevision> childContentTranslationReviewHistory(
            @PathVariable String id, @PathVariable String relationCode, @PathVariable String childId, @PathVariable String field, @PathVariable String language,
            @RequestParam String sourceRevisionId, @RequestParam int sourceRevision,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return webScope(() -> BusinessContentWebSupport.current().translationHistory(this, new net.ximatai.muyun.spring.platform.content.BusinessContentService.Location(id, relationCode, childId), field, language,
                sourceRevisionId, sourceRevision, PageRequest.of(page, size), PlatformAction.CONTENT_CONFIRM));
    }

    @PostMapping("/insert")
    @CompiledRecordScope(CompiledRecordScope.Kind.SAVE)
    @ActionEndpoint(PlatformAction.CREATE)
    @StandardMutation(StandardMutationKind.CREATE)
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    default T insert(@RequestBody T record) {
        return net.ximatai.muyun.spring.platform.web.RecordSaveRequestSupport.execute(this, "create", null, record, () -> {
            java.util.function.Supplier<T> insert = () -> webScope(() -> {
                requireExecutionPlanAtRequest();
                requireMenuEntryAction(PlatformAction.CREATE);
                PageContextScopePolicy.applyForCreate(record, recordScopeBindings(), webScopeName(),
                        PlatformAction.CREATE, pageSelectionContextResolvers());
                List<PageContextBindingDefinition> mutationConstraints = CrudWebRuntimeSupport.mutationConstraints(this);
                if (!mutationConstraints.isEmpty()) {
                    PageContextMutationConstraints.applyForCreate(record, mutationConstraints, webScopeName(),
                            PlatformAction.CREATE, pageSelectionContextResolvers());
                }
                PlatformAuditMutationGuard.validate(record, null);
                validateAggregateChildMutations(record, null);
                RecordSaveRequestSupport.applyCreateOrganization(webScopeName(), record);
                String id = service().insert(record);
                T saved = WebOutputSupport.record(service(), service().select(id), FieldOutputContext.VIEW);
                StandardMutationResultSupport.created(this, id, recordLabel(saved));
                return standardWireRecord(saved);
            });
            java.util.Optional<CrudWebRuntimeSupport.ResolvedSelectionTenantScope> selectionTenantScope =
                    CrudWebRuntimeSupport.resolvedSelectionTenantScopeForCreate(this);
            return selectionTenantScope
                    .map(scope -> MutationTenantScopeExecutor.forAuthoritativeTenantScope(scope.tenantId(), insert))
                    .orElseGet(() -> MutationTenantScopeExecutor.forCreate(this, record, insert));
        });
    }

    @PostMapping("/update/{id}")
    @CompiledRecordScope(CompiledRecordScope.Kind.SAVE)
    @ActionEndpoint(PlatformAction.UPDATE)
    @StandardMutation(StandardMutationKind.UPDATE)
    @Transactional
    default T update(@PathVariable String id, @RequestBody T record) {
        return net.ximatai.muyun.spring.platform.web.RecordSaveRequestSupport.execute(this, "update", id, record, () -> {
            record.setId(id);
            return MutationTenantScopeExecutor.forUpdate(this, id, record, () -> webScope(() -> {
                requireExecutionPlanAtRequest();
                requireMenuEntryAction(PlatformAction.UPDATE);
                StaticStandardMutationSupport.requireDataScopeRecord(this, PlatformAction.UPDATE, id);
                T existing = service().select(id);
                PageContextScopePolicy.requireRecordInScope(existing, recordScopeBindings(), webScopeName(),
                        PlatformAction.UPDATE, pageSelectionContextResolvers());
                PageContextScopePolicy.applyForUpdate(record, existing, recordScopeBindings(), webScopeName(),
                        PlatformAction.UPDATE, pageSelectionContextResolvers());
                if (hasActiveMenuEntryPolicy()) {
                    requireMenuEntryRecord(PlatformAction.UPDATE, existing);
                }
                List<PageContextBindingDefinition> mutationConstraints = CrudWebRuntimeSupport.mutationConstraints(this);
                if (!mutationConstraints.isEmpty()) {
                    PageContextMutationConstraints.applyForUpdate(record, existing, mutationConstraints, webScopeName(),
                            PlatformAction.UPDATE, pageSelectionContextResolvers());
                }
                PlatformAuditMutationGuard.validate(record, existing);
                validateAggregateChildMutations(record, existing);
                service().update(record);
                T saved = WebOutputSupport.record(service(),
                        StaticStandardMutationSupport.selectForAction(this, PlatformAction.VIEW, id),
                        FieldOutputContext.VIEW);
                StandardMutationResultSupport.updated(this, id, recordLabel(saved));
                return standardWireRecord(saved);
            }));
        });
    }

    private void validateAggregateChildMutations(T record, T existing) {
        if (service() instanceof ChildrenAbility<?> childrenAbility) {
            PlatformAuditMutationGuard.validateAggregateChildren(record, existing, childrenAbility.childRelations());
        }
    }

    @PostMapping("/delete/{id}")
    @ActionEndpoint(PlatformAction.DELETE)
    @StandardMutation(StandardMutationKind.DELETE)
    default int delete(@PathVariable String id, @RequestBody RecordActionWebRequest request) {
        return MutationTenantScopeExecutor.forExistingRecord(this, id, () -> webScope(() -> {
            requireExecutionPlanAtRequest();
            requireMenuEntryAction(PlatformAction.DELETE);
            StaticStandardMutationSupport.requireDataScopeRecord(this, PlatformAction.DELETE, id);
            T existing = service().select(id);
            PageContextScopePolicy.requireRecordInScope(existing, recordScopeBindings(), webScopeName(),
                    PlatformAction.DELETE, pageSelectionContextResolvers());
            requireMenuEntryRecord(PlatformAction.DELETE, existing);
            return StandardMutationResultSupport.deleted(this, id, recordLabel(existing),
                    () -> service().delete(id, request.version()));
        }));
    }

    /** Allows custom endpoints to reuse the same entry restriction boundary as standard CRUD. */
    default void requireMenuEntryAction(PlatformAction action) {
        menuEntryPolicyContext().ifPresent(context -> context.policy().requireAction(context.entry(), action));
    }

    /** Allows custom record endpoints to reuse the same entry restriction boundary as standard CRUD. */
    default void requireMenuEntryRecord(PlatformAction action, T record) {
        menuEntryPolicyContext().ifPresent(context -> context.policy().requireRecord(context.entry(), action, record));
    }

    /**
     * Applies the fixed scope of the server-validated page entry to a custom list endpoint.
     * Custom endpoints own their business query, while the shared CRUD contract owns the entry
     * boundary so that a secondary page entry cannot widen its records through a side endpoint.
     */
    default void applyMenuEntryQueryCriteria(Criteria criteria) {
        menuEntryPolicyContext().ifPresent(context -> context.policy().appendQueryCriteria(context.entry(), criteria));
    }

    /** Whether the current request entered this module through a policy-owned menu entry. */
    default boolean hasActiveMenuEntryPolicy() {
        return menuEntryPolicyContext().isPresent();
    }

    private Optional<MenuEntryPolicyContext<T>> menuEntryPolicyContext() {
        ModulePageEntryPolicy<T> policy = modulePageEntryPolicy();
        if (policy == null) {
            return Optional.empty();
        }
        return MenuEntryRequestContext.current()
                .filter(policy::supports)
                .map(entry -> new MenuEntryPolicyContext<>(entry, policy));
    }

    record MenuEntryPolicyContext<T extends EntityContract>(
            MenuEntryRequestContext entry,
            ModulePageEntryPolicy<T> policy
    ) {
    }
}
