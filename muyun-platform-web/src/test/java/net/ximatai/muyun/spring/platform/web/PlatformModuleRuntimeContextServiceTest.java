package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.common.model.constraint.FieldInputRequirements;

import net.ximatai.muyun.spring.platform.module.StaticModuleActionDefinition;

import net.ximatai.muyun.spring.ability.reference.ReferenceCardinality;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.ability.PlatformManagedProtectionAbility;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.openapi.PlatformApiDocument;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionAuthorizationResult;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.RecordActionAvailabilityDecision;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicActionDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicEntityDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicFieldDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicModuleDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicReferenceDescriptor;
import net.ximatai.muyun.spring.dynamic.descriptor.DynamicRelationDescriptor;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionAccessMode;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionCategory;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionExecutorType;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionLevel;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinitionException;
import net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinition;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionAvailability;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordService;
import net.ximatai.muyun.spring.platform.module.ModuleEntryType;
import net.ximatai.muyun.spring.platform.module.ModuleKind;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleAction;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import net.ximatai.muyun.spring.platform.ui.PlatformPageBootstrapService;
import net.ximatai.muyun.spring.platform.ui.PlatformPageConfigSnapshot;
import net.ximatai.muyun.spring.platform.ui.PlatformPageConfigSnapshotService;
import net.ximatai.muyun.spring.platform.ui.PlatformResolvedPageConfig;
import net.ximatai.muyun.spring.platform.ui.PlatformResolvedUiField;
import net.ximatai.muyun.spring.platform.ui.PlatformUiClientType;
import net.ximatai.muyun.spring.platform.ui.PlatformUiConfig;
import net.ximatai.muyun.spring.platform.ui.PlatformUiSet;
import net.ximatai.muyun.spring.platform.ui.PlatformUiSetType;
import net.ximatai.muyun.spring.platform.ui.PlatformPageDefinition;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevision;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpoint;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpointCatalog;
import net.ximatai.muyun.spring.web.endpoint.ResolvedWebEndpoint;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControl;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlBinding;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlBindingService;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlProperty;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlPropertyService;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlService;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlValueShape;
import net.ximatai.muyun.spring.dynamic.metadata.ViewControlType;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformModuleRuntimeContextServiceTest {
    @Test void onlyStandardBusinessModulesOfferRecordSaveReview() {
        for (String application : List.of("sales", "iam", "platform")) {
            for (var kind : List.of(ModuleKind.STATIC, ModuleKind.DYNAMIC)) {
                String alias = application + ".contract";
                var modules = mock(PlatformModuleService.class);
                var actions = mock(PlatformModuleActionService.class);
                var records = mock(DynamicRecordService.class);
                when(modules.resolveVisibleModule(alias)).thenReturn(module(alias, "合同", kind));
                var entity = entity("contract", Set.of(EntityCapability.CRUD));
                var declared = StaticModuleDefinition.builder(application, alias, "合同")
                        .entities(List.of(entity)).standardRecordSave(true).build();
                when(records.describe(alias)).thenReturn(new DynamicModuleDescriptor(alias, "合同", "contract", List.of(),
                        List.of(DynamicEntityDescriptor.from(entity)), List.of(), List.of(), List.of()));
                when(records.moduleDefinitions()).thenReturn(List.of(new ModuleDefinition(alias, "合同", List.of(entity))));
                var service = new PlatformModuleRuntimeContextService(modules, actions,
                        new StaticModuleDefinitionCatalog(kind == ModuleKind.STATIC ? List.of(declared) : List.of()),
                        kind == ModuleKind.DYNAMIC ? records : null, null, null, allowAllPolicy());
                assertThat(service.context(alias).recordSaveReview()).as("%s %s", kind, alias).isEqualTo(application.equals("sales"));
                if (kind == ModuleKind.STATIC) {
                    var custom = new PlatformModuleRuntimeContextService(modules, actions,
                            new StaticModuleDefinitionCatalog(List.of(declared.toBuilder().standardRecordSave(false).build())),
                            null, null, null, allowAllPolicy());
                    assertThat(custom.context(alias).recordSaveReview()).isFalse();
                }
            }
        }
    }

    @Test void staticAndDynamicWorkflowDeclarationsExposeWorkflowWithoutEnablingApproval() {
        for (var kind : List.of(ModuleKind.STATIC, ModuleKind.DYNAMIC)) {
            var modules = mock(PlatformModuleService.class); var actions = mock(PlatformModuleActionService.class);
            var records = mock(DynamicRecordService.class);
            when(modules.resolveVisibleModule("sales.contract")).thenReturn(module("sales.contract", "合同", kind));
            var action = new StaticModuleActionDefinition("collaborate", "collaborate", "协作", EntityActionLevel.RECORD,
                    EntityActionCategory.WORKFLOW, EntityActionAccessMode.AUTH_REQUIRED, true, true,
                    net.ximatai.muyun.spring.common.platform.ActionDefaultGrantPolicy.NONE,
                    EntityActionExecutorType.SERVICE, net.ximatai.muyun.spring.platform.workflow.DynamicWorkflowActionExecutor.EXECUTOR_KEY, false);
            var entity = entity("contract", Set.of(EntityCapability.CRUD));
            var declared = StaticModuleDefinition.builder("sales", "sales.contract", "合同").entities(List.of(entity)).actions(List.of(action)).build();
            when(actions.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
            var dynamicAction = new DynamicActionDescriptor(action.actionCode(), action.title(), true, action.actionLevel(),
                    action.category(), action.accessMode(), action.actionAuth(), action.dataAuth(), action.defaultGrantPolicy(),
                    null, false, null, action.executorType(), action.executorKey());
            when(records.describe("sales.contract")).thenReturn(new DynamicModuleDescriptor("sales.contract", "合同", "contract", List.of(dynamicAction),
                    List.of(DynamicEntityDescriptor.from(entity)), List.of(), List.of(), List.of()));
            when(records.moduleDefinitions()).thenReturn(List.of(new ModuleDefinition("sales.contract", "合同", List.of(entity))));
            var service = new PlatformModuleRuntimeContextService(modules, actions,
                    new StaticModuleDefinitionCatalog(kind == ModuleKind.STATIC ? List.of(declared) : List.of()),
                    kind == ModuleKind.DYNAMIC ? records : null, null, null, allowAllPolicy());
            var context = service.context("sales.contract");
            assertThat(context.capabilities()).contains(EntityCapability.WORKFLOW).doesNotContain(EntityCapability.APPROVAL);
            assertThat(context.abilities()).contains("workflow").doesNotContain("approval");
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.class)
    void shouldCompilePreviewAndPublishedPageWithTheSameModeAndRequiredFields(
            net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode mode) {
        PlatformModuleService modules = mock(PlatformModuleService.class);
        PlatformModuleActionService actions = mock(PlatformModuleActionService.class);
        DynamicRecordService records = mock(DynamicRecordService.class);
        var pages = mock(net.ximatai.muyun.spring.platform.ui.PlatformPageDefinitionService.class);
        var revisions = mock(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionResolver.class);
        PlatformModule module = module("sales.contract", "合同", ModuleKind.DYNAMIC);
        module.setOverviewMode(mode);
        DynamicModuleDescriptor descriptor = new DynamicModuleDescriptor("sales.contract", "合同", "contract", List.of(),
                List.of(DynamicEntityDescriptor.from(new EntityDefinition("contract", "合同", "contract",
                        List.of(FieldDefinition.titleField().required()),
                        Set.of(EntityCapability.CRUD, EntityCapability.TREE, EntityCapability.SORT)))),
                List.of(), List.of(), List.of());
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-contract");
        page.setModuleAlias("sales.contract");
        page.setContractType(net.ximatai.muyun.spring.platform.ui.PlatformPageContractType.MANAGEMENT);
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-contract");
        revision.setTemplateAlias("management");
        revision.setTemplateVersion(1);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.PUBLISHED);
        revision.setUiTreeJson("""
                {"template":"management","templateVersion":1,
                 "props":{"list":{"searchPlaceholder":"搜索合同"}},"nodes":[
                  {"slot":"list","title":"合同列表","fields":["title"]},
                  {"slot":"form","title":"编辑合同","fields":["title"]}
                ]}
                """);
        when(modules.resolveVisibleModule("sales.contract")).thenReturn(module);
        when(records.describe("sales.contract")).thenReturn(descriptor);
        when(records.moduleDefinitions()).thenReturn(List.of(new ModuleDefinition("sales.contract", "合同", List.of(
                new EntityDefinition("contract", "合同", "contract", List.of(FieldDefinition.titleField().required()),
                        Set.of(EntityCapability.CRUD, EntityCapability.TREE, EntityCapability.SORT))))));
        when(actions.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(pages.resolveGlobalPage("sales.contract", "management")).thenReturn(Optional.of(page));
        when(revisions.resolve("page-contract", net.ximatai.muyun.spring.platform.ui.PlatformPresentationClientType.WEB,
                null, null)).thenReturn(Optional.of(revision));
        var resolver = new DynamicPublishedPageDefinitionResolver(pages, revisions, modules);
        var service = new PlatformModuleRuntimeContextService(modules, actions,
                new StaticModuleDefinitionCatalog(List.of()), records, null, null, allowAllPolicy(), List.of(),
                new DeclaredPageNavigatorResolver(), null, null, null, null, null, resolver);
        ResolvedModuleUiDescriptor published = service.context("sales.contract").uiDescriptor();
        org.mockito.Mockito.clearInvocations(records, pages, revisions);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.DRAFT);

        ResolvedModuleUiDescriptor preview = service.previewDynamicPageDescriptor(page, revision, revision.getUiTreeJson());

        assertThat(preview).usingRecursiveComparison().isEqualTo(published);
        assertThat(preview.page().detail().editor().fields().getFirst().required().constant()).isTrue();
        if (mode == net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.LIST_CARD) {
            assertThat(preview.page().list().searchPlaceholder()).isEqualTo("搜索合同");
        }
        verify(records).describe("sales.contract");
        verify(records).moduleDefinitions();
        org.mockito.Mockito.verifyNoMoreInteractions(records);
        org.mockito.Mockito.verifyNoInteractions(pages, revisions);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.class)
    void shouldProjectOperationRequirementsInDynamicPreviewAndPublishedPages(
            net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode mode) {
        PlatformModuleService modules = mock(PlatformModuleService.class);
        PlatformModuleActionService actions = mock(PlatformModuleActionService.class);
        DynamicRecordService records = mock(DynamicRecordService.class);
        var pages = mock(net.ximatai.muyun.spring.platform.ui.PlatformPageDefinitionService.class);
        var revisions = mock(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionResolver.class);
        PlatformModule module = module("sales.contract", "合同", ModuleKind.DYNAMIC);
        module.setOverviewMode(mode);
        DynamicModuleDescriptor descriptor = new DynamicModuleDescriptor("sales.contract", "合同", "contract", List.of(),
                List.of(DynamicEntityDescriptor.from(new EntityDefinition("contract", "合同", "contract",
                        List.of(FieldDefinition.titleField().writeRules(new net.ximatai.muyun.spring.common.model.constraint.FieldWriteRules(true, false, null))),
                        Set.of(EntityCapability.CRUD, EntityCapability.TREE, EntityCapability.SORT)))),
                List.of(), List.of(), List.of());
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-contract");
        page.setModuleAlias("sales.contract");
        page.setContractType(net.ximatai.muyun.spring.platform.ui.PlatformPageContractType.MANAGEMENT);
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-contract");
        revision.setTemplateAlias("management");
        revision.setTemplateVersion(1);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.PUBLISHED);
        revision.setUiTreeJson("""
                {"template":"management","templateVersion":1,
                 "props":{"list":{"searchPlaceholder":"搜索合同"}},"nodes":[
                  {"slot":"list","title":"合同列表","fields":["title"]},
                  {"slot":"form","title":"编辑合同","fields":["title"]}
                ]}
                """);
        when(modules.resolveVisibleModule("sales.contract")).thenReturn(module);
        when(records.describe("sales.contract")).thenReturn(descriptor);
        when(records.moduleDefinitions()).thenReturn(List.of(new ModuleDefinition("sales.contract", "合同", List.of(
                new EntityDefinition("contract", "合同", "contract", List.of(FieldDefinition.titleField().writeRules(new net.ximatai.muyun.spring.common.model.constraint.FieldWriteRules(true, false, null))),
                        Set.of(EntityCapability.CRUD, EntityCapability.TREE, EntityCapability.SORT))))));
        when(actions.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(pages.resolveGlobalPage("sales.contract", "management")).thenReturn(Optional.of(page));
        when(revisions.resolve("page-contract", net.ximatai.muyun.spring.platform.ui.PlatformPresentationClientType.WEB,
                null, null)).thenReturn(Optional.of(revision));
        var resolver = new DynamicPublishedPageDefinitionResolver(pages, revisions, modules);
        var service = new PlatformModuleRuntimeContextService(modules, actions,
                new StaticModuleDefinitionCatalog(List.of()), records, null, null, allowAllPolicy(), List.of(),
                new DeclaredPageNavigatorResolver(), null, null, null, null, null, resolver);
        ResolvedModuleUiDescriptor published = service.context("sales.contract").uiDescriptor();
        org.mockito.Mockito.clearInvocations(records, pages, revisions);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.DRAFT);

        ResolvedModuleUiDescriptor preview = service.previewDynamicPageDescriptor(page, revision, revision.getUiTreeJson());

        assertThat(preview).usingRecursiveComparison().isEqualTo(published);
        assertThat(preview.page().detail().editor().fields().getFirst().inputRequirements())
                .isEqualTo(new FieldInputRequirements(true, false, 128, null, null));
        if (mode == net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.LIST_CARD) {
            assertThat(preview.page().list().searchPlaceholder()).isEqualTo("搜索合同");
        }
        verify(records).describe("sales.contract");
        verify(records).moduleDefinitions();
        org.mockito.Mockito.verifyNoMoreInteractions(records);
        org.mockito.Mockito.verifyNoInteractions(pages, revisions);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.class)
    void shouldPreserveRevisionActionsAndRejectMissingModeCapabilities(
            net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode mode) {
        PlatformModuleService modules = mock(PlatformModuleService.class);
        PlatformModuleActionService actions = mock(PlatformModuleActionService.class);
        DynamicRecordService records = mock(DynamicRecordService.class);
        var pages = mock(net.ximatai.muyun.spring.platform.ui.PlatformPageDefinitionService.class);
        var revisions = mock(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionResolver.class);
        PlatformModule module = module("sales.contract", "合同", ModuleKind.DYNAMIC);
        module.setOverviewMode(mode);
        DynamicModuleDescriptor descriptor = new DynamicModuleDescriptor("sales.contract", "合同", "contract", List.of(),
                List.of(DynamicEntityDescriptor.from(new EntityDefinition("contract", "合同", "contract",
                        List.of(FieldDefinition.titleField().required()),
                        mode == net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.TREE_CARD
                                ? Set.of(EntityCapability.CRUD, EntityCapability.TREE)
                                : mode == net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.MICRO_LIST_CARD
                                ? Set.of(EntityCapability.CRUD, EntityCapability.SORT) : Set.of(EntityCapability.CRUD)))),
                List.of(), List.of(), List.of());
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-contract");
        page.setModuleAlias("sales.contract");
        page.setContractType(net.ximatai.muyun.spring.platform.ui.PlatformPageContractType.MANAGEMENT);
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-contract");
        revision.setTemplateAlias("management");
        revision.setTemplateVersion(3);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.PUBLISHED);
        String navigation = mode == net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.LIST_CARD
                ? "{\"slot\":\"list\",\"title\":\"列表\",\"fields\":[\"title\"]}"
                : "{\"slot\":\"explorer\",\"title\":\"导航\",\"titleField\":\"title\",\"fields\":[]}";
        revision.setUiTreeJson("""
                {"template":"management","templateVersion":3,"mode":"%s","quickSearchFields":[],
                 "actions":[{"actionCode":"create","anchor":"page"}],"nodes":[%s,
                 {"slot":"form","title":"编辑合同","fields":["title"]}]}
                """.formatted(mode.name(), navigation));
        when(modules.resolveVisibleModule("sales.contract")).thenReturn(module);
        when(records.describe("sales.contract")).thenReturn(descriptor);
        when(actions.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(pages.resolveGlobalPage("sales.contract", "management")).thenReturn(Optional.of(page));
        when(revisions.resolve("page-contract", net.ximatai.muyun.spring.platform.ui.PlatformPresentationClientType.WEB,
                null, null)).thenReturn(Optional.of(revision));
        var resolver = new DynamicPublishedPageDefinitionResolver(pages, revisions, modules);
        var service = new PlatformModuleRuntimeContextService(modules, actions,
                new StaticModuleDefinitionCatalog(List.of()), records, null, null, allowAllPolicy(), List.of(),
                new DeclaredPageNavigatorResolver(), null, null, null, null, null, resolver);
        ResolvedModuleUiDescriptor published = service.context("sales.contract").uiDescriptor();
        org.mockito.Mockito.clearInvocations(records, pages, revisions);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.DRAFT);

        ResolvedModuleUiDescriptor preview = service.previewDynamicPageDescriptor(page, revision, revision.getUiTreeJson());

        assertThat(preview).usingRecursiveComparison().isEqualTo(published);
        assertThat(preview.page().detail().editor().fields().getFirst().required().constant()).isTrue();
        assertThat(preview.page().actions()).extracting(ResolvedPageActionDescriptor::actionCode).containsExactly("create");
        if (mode != net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.LIST_CARD) {
            var withoutCapabilities = new DynamicModuleDescriptor("sales.contract", "合同", "contract", List.of(),
                    List.of(DynamicEntityDescriptor.from(new EntityDefinition("contract", "合同", "contract",
                            List.of(FieldDefinition.titleField().required()), Set.of(EntityCapability.CRUD)))),
                    List.of(), List.of(), List.of());
            when(records.describe("sales.contract")).thenReturn(withoutCapabilities);
            assertThatThrownBy(() -> service.previewDynamicPageDescriptor(page, revision, revision.getUiTreeJson()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("页面模式缺少实体能力");
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.class)
    void shouldPreserveManagedEntriesAndValidateTheirActionSources(
            net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode mode) {
        PlatformModuleService modules = mock(PlatformModuleService.class);
        PlatformModuleActionService actions = mock(PlatformModuleActionService.class);
        DynamicRecordService records = mock(DynamicRecordService.class);
        var pages = mock(net.ximatai.muyun.spring.platform.ui.PlatformPageDefinitionService.class);
        var revisions = mock(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionResolver.class);
        PlatformModule module = module("sales.contract", "合同", ModuleKind.DYNAMIC);
        module.setOverviewMode(mode);
        DynamicModuleDescriptor descriptor = new DynamicModuleDescriptor("sales.contract", "合同", "contract", List.of(dynamicAction("create", EntityActionLevel.LIST)),
                List.of(DynamicEntityDescriptor.from(new EntityDefinition("contract", "合同", "contract",
                        List.of(FieldDefinition.titleField().required()),
                        mode == net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.TREE_CARD
                                ? Set.of(EntityCapability.CRUD, EntityCapability.TREE)
                                : mode == net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.MICRO_LIST_CARD
                                ? Set.of(EntityCapability.CRUD, EntityCapability.SORT) : Set.of(EntityCapability.CRUD)))),
                List.of(), List.of(), List.of());
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-contract");
        page.setModuleAlias("sales.contract");
        page.setContractType(net.ximatai.muyun.spring.platform.ui.PlatformPageContractType.MANAGEMENT);
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-contract");
        revision.setTemplateAlias("management");
        revision.setTemplateVersion(4);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.PUBLISHED);
        String navigation = mode == net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.LIST_CARD
                ? "{\"slot\":\"list\",\"title\":\"列表\",\"fields\":[\"title\"]}"
                : "{\"slot\":\"explorer\",\"title\":\"导航\",\"titleField\":\"title\",\"fields\":[]}";
        revision.setUiTreeJson("""
                {"template":"management","templateVersion":4,"mode":"%s","quickSearchFields":[],
                 "actions":[{"actionCode":"create","anchor":"page"}],"nodes":[%s,
                 {"slot":"form","title":"编辑合同","fields":["title"]}]}
                """.formatted(mode.name(), navigation));
        when(modules.resolveVisibleModule("sales.contract")).thenReturn(module);
        when(records.describe("sales.contract")).thenReturn(descriptor);
        when(actions.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(pages.resolveGlobalPage("sales.contract", "management")).thenReturn(Optional.of(page));
        when(revisions.resolve("page-contract", net.ximatai.muyun.spring.platform.ui.PlatformPresentationClientType.WEB,
                null, null)).thenReturn(Optional.of(revision));
        var resolver = new DynamicPublishedPageDefinitionResolver(pages, revisions, modules);
        var service = new PlatformModuleRuntimeContextService(modules, actions,
                new StaticModuleDefinitionCatalog(List.of()), records, null, null, allowAllPolicy(), List.of(),
                new DeclaredPageNavigatorResolver(), null, null, null, null, null, resolver);
        ResolvedModuleUiDescriptor published = service.context("sales.contract").uiDescriptor();
        org.mockito.Mockito.clearInvocations(records, pages, revisions);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.DRAFT);

        ResolvedModuleUiDescriptor preview = service.previewDynamicPageDescriptor(page, revision, revision.getUiTreeJson());

        assertThat(preview).usingRecursiveComparison().isEqualTo(published);
        assertThat(preview.page().detail().editor().fields().getFirst().required().constant()).isTrue();
        assertThat(preview.page().managedActions()).isTrue();
        assertThat(preview.page().actions()).extracting(ResolvedPageActionDescriptor::actionCode).containsExactly("create");
        if (mode != net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.LIST_CARD) {
            var withoutCapabilities = new DynamicModuleDescriptor("sales.contract", "合同", "contract", List.of(dynamicAction("create", EntityActionLevel.LIST)),
                    List.of(DynamicEntityDescriptor.from(new EntityDefinition("contract", "合同", "contract",
                            List.of(FieldDefinition.titleField().required()), Set.of(EntityCapability.CRUD)))),
                    List.of(), List.of(), List.of());
            when(records.describe("sales.contract")).thenReturn(withoutCapabilities);
            assertThatThrownBy(() -> service.previewDynamicPageDescriptor(page, revision, revision.getUiTreeJson()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("页面模式缺少实体能力");
        }
        when(records.describe("sales.contract")).thenReturn(new DynamicModuleDescriptor("sales.contract", "合同", "contract",
                List.of(), descriptor.entities(), List.of(), List.of(), List.of()));
        assertThatThrownBy(() -> service.previewDynamicPageDescriptor(page, revision, revision.getUiTreeJson()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("页面动作来源失效");

    }

    @Test
    void shouldExposeMainEntitySortPartitionFieldsInRuntimeContext() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.STATIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        EntityDefinition contract = new EntityDefinition("contract", EntityDefinition.DEFAULT_SCHEMA_NAME,
                "contract", "Contract", List.of(),
                Set.of(EntityCapability.CRUD, EntityCapability.SORT), List.of(), List.of(),
                List.of("tenantId", "type"));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.contract", "合同")
                .entities(List.of(contract))
                .actions(List.of(StaticModuleActionDefinition.platformAction(PlatformAction.SORT)))
                .build();
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, actionService, new StaticModuleDefinitionCatalog(List.of(definition)), null,
                null, null, allowAllPolicy());

        assertThat(service.context("sales.contract").sortPartitionFields())
                .containsExactly("tenantId", "type");
    }

    @Test
    void shouldExcludePlatformDynamicModulesWithoutAnInstalledRuntimeFromStartupPlans() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        when(moduleService.listVisibleModules()).thenReturn(List.of(
                module("education.exam", "考试管理", ModuleKind.DYNAMIC),
                module("sales.contract", "合同", ModuleKind.DYNAMIC),
                module("iam.organization", "组织管理", ModuleKind.STATIC)
        ));
        when(dynamicRecordService.describe("education.exam"))
                .thenThrow(new net.ximatai.muyun.spring.dynamic.metadata.UnknownDynamicModuleException("education.exam"));
        when(dynamicRecordService.describe("sales.contract")).thenReturn(new DynamicModuleDescriptor(
                "sales.contract", "合同", "contract", List.of(), List.of(), List.of(), List.of(), List.of()));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, mock(PlatformModuleActionService.class), new StaticModuleDefinitionCatalog(List.of()),
                dynamicRecordService, null, null, allowAllPolicy());

        assertThat(service.dynamicModuleAliases()).containsExactly("sales.contract");
    }

    @Test
    void shouldReadReferenceFieldDeclaredOnlyInDetailDisplay() {
        var modules = mock(PlatformModuleService.class);
        var actions = mock(PlatformModuleActionService.class);
        var records = mock(DynamicRecordService.class);
        var resolver = mock(DynamicPublishedPageDefinitionResolver.class);
        var root = net.ximatai.muyun.spring.ability.reference.ReferenceTarget.of("sales.contract", "contract");
        var target = net.ximatai.muyun.spring.ability.reference.ReferenceTarget.of("crm.customer", "customer");
        var ability = mock(net.ximatai.muyun.spring.ability.reference.ReferenceAbility.class);
        when(ability.declaredProjections(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(Map.of("c1", Map.of("title", "客户甲")));
        net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.configureReferenceTargetResolver(
                new net.ximatai.muyun.spring.ability.reference.ReferenceTargetResolver() {
                    public Optional<net.ximatai.muyun.spring.ability.reference.ReferenceAbility<?>> resolve(
                            net.ximatai.muyun.spring.ability.reference.ReferenceTarget value) {
                        return target.equals(value) ? Optional.of(ability) : Optional.empty();
                    }
                    public Optional<net.ximatai.muyun.spring.ability.reference.ReferencePlan> referencePlan(
                            net.ximatai.muyun.spring.ability.reference.ReferenceTarget value, String field) {
                        return root.equals(value) && "customerId".equals(field)
                                ? Optional.of(net.ximatai.muyun.spring.ability.reference.ReferencePlan.of(field, target, ReferenceCardinality.ONE))
                                : Optional.empty();
                    }
                });
        try {
            var entity = new EntityDefinition("contract", "contract", "合同",
                    List.of(FieldDefinition.titleField(), FieldDefinition.string("customerId", "客户")));
            var descriptor = DynamicModuleDescriptor.from(new ModuleDefinition("sales.contract", "合同", List.of(entity)));
            var customer = DynamicModuleDescriptor.from(new ModuleDefinition("crm.customer", "客户",
                    List.of(entity("customer", Set.of(EntityCapability.CRUD)))));
            when(modules.resolveVisibleModule("sales.contract")).thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
            when(actions.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
            when(records.describe("sales.contract")).thenReturn(descriptor);
            when(records.describe("crm.customer")).thenReturn(customer);
            var definition = ModuleUiDefinition.builder("sales.contract")
                    .page(PageTemplates.listDetailCard(page -> page.list(list -> list.fields(fields -> fields.field("title")))
                            .detail(detail -> detail.display(fields -> fields.field("customerId.title"))
                                    .editor(fields -> fields.field("customerId"))))).build();
            var page = new PlatformPageDefinition(); page.setId("page");
            var revision = new PlatformPresentationRevision(); revision.setId("revision");
            when(resolver.resolveWebGlobal(descriptor)).thenReturn(Optional.of(
                    new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, definition)));
            var service = new PlatformModuleRuntimeContextService(modules, actions, new StaticModuleDefinitionCatalog(List.of()),
                    records, null, null, allowAllPolicy(), List.of(), new DeclaredPageNavigatorResolver(), null,
                    null, null, null, null, resolver);
            var plan = service.dynamicExecutionPlan("sales.contract").orElseThrow();
            var fields = plan.readModel().fields().stream().map(ResolvedModuleReadField::fieldName).toList();
            assertThat(fields).contains("customerId.title");
            List<Map<String, Object>> rows = List.of(new java.util.LinkedHashMap<>(Map.of("customerId", "c1")));
            PageReferenceProjectionReader.populate(root, rows, fields, row -> row, Map::putAll);
            assertThat(rows.getFirst()).containsEntry("customerId.title", "客户甲");
        } finally {
            net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.resetReferenceTargetResolver();
        }
    }

    @Test
    void shouldCompilePublishedPageRevisionIntoDynamicExecutionPlan() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        DynamicPublishedPageDefinitionResolver resolver = mock(DynamicPublishedPageDefinitionResolver.class);
        DynamicModuleDescriptor descriptor = new DynamicModuleDescriptor(
                "sales.contract", "合同", "contract", List.of(),
                List.of(DynamicEntityDescriptor.from(entity("contract", Set.of(EntityCapability.CRUD)))),
                List.of(), List.of(), List.of());
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-contract");
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-contract");
        revision.setRevisionNo(3);
        ModuleUiDefinition definition = ModuleUiDefinition.builder("sales.contract")
                .page(PageTemplates.listDetailCard(pageDefinition -> pageDefinition
                        .list(list -> list.fields(fields -> fields.field("title",
                                field -> field.label("合同名称").width("180px").align("center"))))
                        .detail(detail -> detail.editor(fields -> fields.field("title",
                                field -> field.label("合同主题").columnSpan(2).required().readOnly())))))
                .build();
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(dynamicRecordService.describe("sales.contract")).thenReturn(descriptor);
        when(dynamicRecordService.actions("sales.contract")).thenReturn(List.of());
        when(dynamicRecordService.runtimeRevision("sales.contract")).thenReturn(8L);
        when(resolver.resolveWebGlobal(descriptor)).thenReturn(Optional.of(
                new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, definition)));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, actionService, new StaticModuleDefinitionCatalog(List.of()), dynamicRecordService,
                null, null, allowAllPolicy(), List.of(), new DeclaredPageNavigatorResolver(), null,
                null, null, null, null, resolver);

        ModuleExecutionPlan plan = service.dynamicExecutionPlan("sales.contract").orElseThrow();

        assertThat(plan.versionKey()).isEqualTo("dynamic-runtime-8-page-revision-contract-r3");
        assertThat(plan.listUiConfigId()).isNull();
        assertThat(plan.formUiConfigId()).isNull();
        assertThat(plan.readModel().fields()).extracting(ResolvedModuleReadField::fieldName)
                .containsExactly("title");
        assertThat(plan.mutationFieldValidations()).singleElement()
                .satisfies(field -> {
                    assertThat(field.fieldName()).isEqualTo("title");
                    assertThat(field.readOnly()).isTrue();
                    assertThat(field.required()).isFalse();
                });
        ModuleUiDefinition detailOnly = ModuleUiDefinition.builder("sales.contract")
                .page(PageTemplates.listDetailCard(candidate -> candidate
                        .list(list -> list.fields(fields -> fields.field("title")))
                        .detail(detail -> detail.display(fields -> fields.field("memo"))
                                .editor(fields -> fields.field("notes"))))).build();
        when(resolver.resolveWebGlobal(descriptor)).thenReturn(Optional.of(
                new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, detailOnly)));
        assertThat(service.dynamicExecutionPlan("sales.contract").orElseThrow().readModel().fields())
                .extracting(ResolvedModuleReadField::fieldName).contains("title", "memo", "notes");

        ResolvedViewFieldDescriptor listField = plan.uiDescriptor().page().list().fields().fields().getFirst();
        assertThat(listField.label()).isEqualTo("合同名称");
        assertThat(listField.width()).isEqualTo("180px");
        assertThat(listField.align()).isEqualTo("center");
        ResolvedViewFieldDescriptor formField = plan.uiDescriptor().page().detail().editor().fields().getFirst();
        assertThat(formField.label()).isEqualTo("合同主题");
        assertThat(formField.columnSpan()).isEqualTo(2);
        assertThat(formField.readOnly().constant()).isTrue();
    }

    @Test
    void shouldCompileAndPublishDynamicReferencePickerFromItsConfiguredControlDirectoryEntry() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        FieldUiControlService controls = mock(FieldUiControlService.class);
        FieldUiControlPropertyService properties = mock(FieldUiControlPropertyService.class);
        FieldUiControlBindingService bindings = mock(FieldUiControlBindingService.class);
        var pages = mock(net.ximatai.muyun.spring.platform.ui.PlatformPageDefinitionService.class);
        var revisions = mock(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionResolver.class);
        DynamicEntityDescriptor entity = new DynamicEntityDescriptor("contract", "合同", Set.of("CRUD"),
                List.of(DynamicFieldDescriptor.from(FieldDefinition.string("customerId", "客户"),
                        dynamicReference("contract", "customerId"))), List.of(), List.of(), List.of(), List.of());
        DynamicModuleDescriptor dynamicDescriptor = new DynamicModuleDescriptor("sales.contract", "合同", "contract",
                List.of(), List.of(entity), List.of(), List.of(), List.of());
        FieldUiControl control = new FieldUiControl();
        control.setAlias("record_picker_dialog");
        control.setEnabled(Boolean.TRUE);
        control.setRendererType(ViewControlType.RECORD_PICKER);
        control.setValueShape(FieldUiControlValueShape.SCALAR);
        FieldUiControlProperty presentation = new FieldUiControlProperty();
        presentation.setFieldUiControlAlias("record_picker_dialog");
        presentation.setAttributeAlias("presentation");
        presentation.setDefaultValue("DIALOG");
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-contract");
        page.setModuleAlias("sales.contract");
        page.setContractType(net.ximatai.muyun.spring.platform.ui.PlatformPageContractType.MANAGEMENT);
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-contract");
        revision.setRevisionNo(1);
        revision.setTemplateAlias("management");
        revision.setTemplateVersion(1);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.PUBLISHED);
        revision.setUiTreeJson("""
                {"template":"management","templateVersion":1,"nodes":[
                  {"slot":"list","title":"合同列表","fields":["customerId"]},
                  {"slot":"form","title":"编辑合同","fields":[
                    {"field":"customerId","props":{"fieldUiControlAlias":"record_picker_dialog"}}
                  ]}
                ]}
                """);

        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(dynamicRecordService.describe("sales.contract")).thenReturn(dynamicDescriptor);
        when(dynamicRecordService.actions("sales.contract")).thenReturn(List.of());
        when(dynamicRecordService.runtimeRevision("sales.contract")).thenReturn(1L);
        when(dynamicRecordService.moduleDefinitions()).thenReturn(List.of());
        when(controls.listEnabledByAliases(List.of("record_picker_dialog"))).thenReturn(List.of(control));
        when(properties.listByFieldUiControlAliases(List.of("record_picker_dialog"))).thenReturn(List.of(presentation));
        when(bindings.listByFieldUiControlAliases(List.of("record_picker_dialog"))).thenReturn(List.of());
        when(pages.resolveGlobalPage("sales.contract", "management")).thenReturn(Optional.of(page));
        when(revisions.resolve("page-contract", net.ximatai.muyun.spring.platform.ui.PlatformPresentationClientType.WEB,
                null, null)).thenReturn(Optional.of(revision));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, actionService, new StaticModuleDefinitionCatalog(List.of()), dynamicRecordService,
                null, null, allowAllPolicy(), List.of(), new DeclaredPageNavigatorResolver(), null,
                controls, properties, bindings, null, new DynamicPublishedPageDefinitionResolver(pages, revisions, moduleService));
        ModuleExecutionPlanCatalog planCatalog = new ModuleExecutionPlanCatalog(new StaticModuleDefinitionCatalog(List.of()));

        new DynamicPublishedPageExecutionCoordinator(() -> service, planCatalog,
                () -> mock(net.ximatai.muyun.spring.platform.runtime.DynamicRuntimeActivationService.class),
                () -> mock(net.ximatai.muyun.spring.platform.runtime.PlatformModuleDefinitionCompiler.class))
                .installCurrentPublishedConfiguration("sales.contract");
        ModuleExecutionPlan plan = planCatalog.find("sales.contract").orElseThrow();
        ResolvedFieldControlDescriptor fieldControl = plan.uiDescriptor().page().detail().editor().fields().getFirst().fieldControl();
        assertThat(fieldControl).isEqualTo(new ResolvedFieldControlDescriptor("record_picker_dialog",
                "RECORD_PICKER", "SCALAR", Map.of("presentation", "DIALOG"), List.of()));

        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<ModuleExecutionPlanCatalog> planCatalogProvider = mock(
                org.springframework.beans.factory.ObjectProvider.class);
        when(planCatalogProvider.getIfAvailable()).thenReturn(planCatalog);
        service.setExecutionPlanCatalog(planCatalogProvider);
        org.mockito.Mockito.clearInvocations(controls, properties, bindings, pages, revisions);
        assertThat(service.context("sales.contract").uiDescriptor().page().detail().editor().fields().getFirst().fieldControl())
                .isEqualTo(fieldControl);
        org.mockito.Mockito.verifyNoInteractions(controls, properties, bindings, pages, revisions);

        FieldUiControlProperty unsupportedPresentation = new FieldUiControlProperty();
        unsupportedPresentation.setFieldUiControlAlias("record_picker_dialog");
        unsupportedPresentation.setAttributeAlias("presentation");
        unsupportedPresentation.setDefaultValue("TREE");
        when(properties.listByFieldUiControlAliases(List.of("record_picker_dialog"))).thenReturn(List.of(unsupportedPresentation));
        ModuleExecutionPlanCatalog rejectedCatalog = new ModuleExecutionPlanCatalog(new StaticModuleDefinitionCatalog(List.of()));
        ModuleDefinition candidate = new ModuleDefinition("sales.contract", "合同",
                List.of(new EntityDefinition("contract", "contract", "合同",
                        List.of(FieldDefinition.string("customerId", "客户")))))
                .toBuilder().references(List.of(
                        net.ximatai.muyun.spring.dynamic.metadata.EntityReferenceDefinition.to(
                                "contract", "customerId", new net.ximatai.muyun.spring.ability.reference.ReferenceTarget("base.product", "product")))).build();
        assertThatThrownBy(() -> service.pendingDynamicExecutionPlan(candidate))
                .hasMessageContaining("presentation must be DROPDOWN or DIALOG");
        assertThat(rejectedCatalog.find("sales.contract")).isEmpty();
    }

    @Test
    void shouldReadOnlyTheInstalledDynamicPlanAndApplyUiRulesWithoutRetainingRemovedRules() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService records = mock(DynamicRecordService.class);
        DynamicPublishedPageDefinitionResolver resolver = mock(DynamicPublishedPageDefinitionResolver.class);
        DynamicEntityDescriptor entity = new DynamicEntityDescriptor("contract", "合同", Set.of("CRUD"),
                List.of(DynamicFieldDescriptor.from(FieldDefinition.string("title", "标题"))), List.of(), List.of(), List.of(), List.of());
        DynamicModuleDescriptor descriptor = new DynamicModuleDescriptor("sales.contract", "合同", "contract",
                List.of(), List.of(entity), List.of(), List.of(), List.of());
        PlatformPageDefinition page = new PlatformPageDefinition(); page.setId("page-contract");
        PlatformPresentationRevision revision = new PlatformPresentationRevision(); revision.setId("revision-contract");
        ModuleUiDefinition definition = ModuleUiDefinition.builder("sales.contract")
                .page(PageTemplates.listDetailCard(pageDefinition -> pageDefinition
                        .list(list -> list.fields(fields -> fields.field("title")))
                        .detail(detail -> detail.editor(form -> form.field("title"))))).build();
        when(moduleService.resolveVisibleModule("sales.contract")).thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(records.describe("sales.contract")).thenReturn(descriptor);
        when(records.actions("sales.contract")).thenReturn(List.of());
        when(records.runtimeRevision("sales.contract")).thenReturn(1L);
        when(records.moduleDefinitions()).thenReturn(List.of());
        when(resolver.resolveWebGlobal(descriptor)).thenReturn(Optional.of(
                new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, definition)));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(moduleService, actionService,
                new StaticModuleDefinitionCatalog(List.of()), records, null, null, allowAllPolicy(), List.of(),
                new DeclaredPageNavigatorResolver(), null, null, null, null, null, resolver);
        ModuleExecutionPlanCatalog catalog = new ModuleExecutionPlanCatalog(new StaticModuleDefinitionCatalog(List.of()));
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<ModuleExecutionPlanCatalog> provider = mock(
                org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(catalog);
        service.setExecutionPlanCatalog(provider);
        var rules = mock(net.ximatai.muyun.spring.platform.ui.PlatformUiControlRulesService.class);
        service.setUiControlRulesService(rules);
        var hidden = new net.ximatai.muyun.spring.platform.ui.UiControlRule("hideTitle", "detail",
                "PRESENT({title})", true, List.of(new net.ximatai.muyun.spring.platform.ui.UiControlRule.Target("title", true, false)));
        when(rules.snapshot("sales.contract")).thenReturn(new net.ximatai.muyun.spring.platform.ui.PlatformUiControlRulesService.Snapshot("one", List.of(hidden)));
        catalog.replaceDynamicPlan("sales.contract", service.dynamicExecutionPlan("sales.contract"));
        assertThat(catalog.find("sales.contract").orElseThrow().uiDescriptor().page().detail().editor().fields().getFirst()
                .visible().constant()).isTrue();
        assertThat(service.context("sales.contract").uiDescriptor().page().detail().editor().fields().getFirst()
                .visible().formula().expression()).isEqualTo("!(PRESENT({title}))");
        when(rules.snapshot("sales.contract")).thenReturn(new net.ximatai.muyun.spring.platform.ui.PlatformUiControlRulesService.Snapshot("two", List.of()));
        assertThat(service.context("sales.contract").uiDescriptor().page().detail().editor().fields().getFirst()
                .visible().constant()).isTrue();
        assertThat(service.contextWithoutUiControls("sales.contract").uiDescriptor().page().detail().editor().fields().getFirst()
                .visible().constant()).isTrue();

        catalog.replaceDynamicPlan("sales.contract", Optional.empty());
        org.mockito.Mockito.clearInvocations(resolver);
        assertThat(service.context("sales.contract").uiDescriptor()).isNull();
        org.mockito.Mockito.verifyNoInteractions(resolver);
    }

    @Test
    void shouldCompilePublishedManagementGroupedSummaryForHiddenPhysicalSumFieldAndRejectIneligibleGroup() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService records = mock(DynamicRecordService.class);
        DynamicPublishedPageDefinitionResolver resolver = mock(DynamicPublishedPageDefinitionResolver.class);
        EntityDefinition entity = new EntityDefinition("contract", "contract", "合同", List.of(
                FieldDefinition.string("title", "合同名称"), FieldDefinition.string("status", "状态").dictionary("sales", "contract_status"),
                FieldDefinition.decimal("amount", "金额")),
                Set.of(EntityCapability.CRUD));
        DynamicModuleDescriptor descriptor = new DynamicModuleDescriptor("sales.contract", "合同", "contract", List.of(),
                List.of(DynamicEntityDescriptor.from(entity)), List.of(), List.of(), List.of());
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-contract"); page.setModuleAlias("sales.contract");
        page.setContractType(net.ximatai.muyun.spring.platform.ui.PlatformPageContractType.MANAGEMENT);
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-contract"); revision.setRevisionNo(4);
        revision.setTemplateAlias("management"); revision.setTemplateVersion(4);
        revision.setStatus(net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus.PUBLISHED);
        revision.setUiTreeJson("""
                {"template":"management","templateVersion":4,"mode":"LIST_CARD","quickSearchFields":[],"actions":[],
                 "querySummaries":[{"key":"statusBreakdown","label":"状态汇总","source":"GROUPED","groupByField":"status","fieldName":"amount"}],
                 "nodes":[{"slot":"list","title":"列表","fields":["title"]},{"slot":"form","title":"详情","fields":["title"]}]}
                """);
        ModuleUiDefinition definition = PageRevisionModuleUiDefinitionAdapter.fromPublishedRevision(page, revision,
                new DynamicPageCompilationContext(net.ximatai.muyun.spring.platform.module.DynamicModuleOverviewMode.LIST_CARD,
                        java.util.Map.of("title", "合同名称", "status", "状态", "amount", "金额"), Set.of(), java.util.Map.of()));
        when(moduleService.resolveVisibleModule("sales.contract")).thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(records.describe("sales.contract")).thenReturn(descriptor);
        when(records.moduleDefinitions()).thenReturn(List.of(new ModuleDefinition("sales.contract", "合同", List.of(entity))));
        when(records.runtimeRevision("sales.contract")).thenReturn(1L);
        when(resolver.resolveWebGlobal(descriptor)).thenReturn(Optional.of(
                new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, definition)));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(moduleService, actionService,
                new StaticModuleDefinitionCatalog(List.of()), records, null, null, allowAllPolicy(), List.of(),
                new DeclaredPageNavigatorResolver(), null, null, null, null, null, resolver);

        ModuleExecutionPlan plan = service.dynamicExecutionPlan("sales.contract").orElseThrow();
        assertThat(plan.uiDescriptor().page().list().fields().fields()).extracting(field -> field.fieldRef().fieldName())
                .containsExactly("title");
        assertThat(plan.uiDescriptor().page().list().querySummaries()).singleElement().satisfies(summary -> {
            assertThat(summary.source()).isEqualTo(PageListQuerySummaryDefinition.Source.GROUPED);
            assertThat(summary.fieldName()).isEqualTo("amount");
            assertThat(summary.groupByField()).isEqualTo("status");
            assertThat(summary.groupByTitle()).isEqualTo("状态");
            assertThat(summary.sumFieldTitle()).isEqualTo("金额");
        });

        // Installed runtime lacks amount; candidate/preview must not fall back to those old fields.
        var oldEntity = new EntityDefinition("contract", "contract", "合同",
                entity.fields().stream().filter(field -> !"amount".equals(field.fieldName())).toList(), Set.of(EntityCapability.CRUD));
        var oldModule = new ModuleDefinition("sales.contract", "合同", List.of(oldEntity));
        var candidateModule = new ModuleDefinition("sales.contract", "合同", List.of(entity));
        when(records.moduleDefinitions()).thenReturn(List.of(oldModule));
        when(resolver.resolveWebGlobal(org.mockito.ArgumentMatchers.any())).thenReturn(Optional.of(
                new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, definition)));
        assertThat(service.pendingDynamicExecutionPlan(candidateModule).orElseThrow().uiDescriptor()
                .page().list().querySummaries().getFirst().sumFieldTitle()).isEqualTo("金额");
        when(records.describe("sales.contract")).thenReturn(DynamicModuleDescriptor.from(oldModule));
        assertThat(service.previewDynamicPageDescriptor(page, revision, revision.getUiTreeJson(),
                List.of(FieldDefinition.decimal("amount", "金额"))).page().list().querySummaries().getFirst()
                .sumFieldTitle()).isEqualTo("金额");
        when(records.describe("sales.contract")).thenReturn(descriptor);
        when(records.moduleDefinitions()).thenReturn(List.of(candidateModule));

        ModuleUiDefinition invalid = ModuleUiDefinition.builder("sales.contract")
                .page(PageTemplates.listDetailCard(candidate -> candidate
                        .list(list -> list.fields(fields -> fields.field("title"))
                                .querySummaries(summaries -> summaries.item("bad", item -> item.label("错误").grouped("title"))))
                        .detail(detail -> detail.editor(editor -> editor.field("title"))))).build();
        when(resolver.resolveWebGlobal(descriptor)).thenReturn(Optional.of(
                new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, invalid)));
        assertThatThrownBy(() -> service.dynamicExecutionPlan("sales.contract"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not eligible");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"TREE_MANAGEMENT,true", "TREE_MANAGEMENT,false",
            "FLAT_MANAGEMENT,true", "FLAT_MANAGEMENT,false", "FLAT_MANAGEMENT,"})
    void shouldCompileExplorerSearchIntoQueryAndReadContracts(ModulePageTemplate template, Boolean searchable) {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        DynamicPublishedPageDefinitionResolver resolver = mock(DynamicPublishedPageDefinitionResolver.class);
        DynamicModuleDescriptor descriptor = new DynamicModuleDescriptor(
                "sales.contract", "合同", "contract", List.of(),
                List.of(DynamicEntityDescriptor.from(entity("contract", Set.of(EntityCapability.CRUD, EntityCapability.TREE, EntityCapability.SORT)))),
                List.of(), List.of(), List.of());
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-contract");
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-contract");
        revision.setRevisionNo(3);
        ModuleUiDefinition definition = ModuleUiDefinition.builder("sales.contract")
                .page(template == ModulePageTemplate.FLAT_MANAGEMENT
                        ? PageTemplates.flatManagement(flat -> {
                            flat.explorer(explorer -> explorer.titleField("title"))
                                    .detail(detail -> detail.editor(fields -> {}));
                            if (searchable != null) flat.quickSearch(searchable ? new String[]{"title"} : new String[]{});
                        }) : PageTemplates.treeManagement(tree -> tree
                        .quickSearch(searchable ? new String[]{"title"} : new String[]{})
                        .explorer(explorer -> explorer.titleField("title"))
                        .detail(detail -> detail.editor(fields -> {}))))
                .build();
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(dynamicRecordService.describe("sales.contract")).thenReturn(descriptor);
        when(dynamicRecordService.actions("sales.contract")).thenReturn(List.of());
        when(dynamicRecordService.runtimeRevision("sales.contract")).thenReturn(8L);
        when(resolver.resolveWebGlobal(descriptor)).thenReturn(Optional.of(
                new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, definition)));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, actionService, new StaticModuleDefinitionCatalog(List.of()), dynamicRecordService,
                null, null, allowAllPolicy(), List.of(), new DeclaredPageNavigatorResolver(), null,
                null, null, null, null, resolver);

        ModuleExecutionPlan plan = service.dynamicExecutionPlan("sales.contract").orElseThrow();

        assertThat(plan.versionKey()).isEqualTo("dynamic-runtime-8-page-revision-contract-r3");
        assertThat(plan.listUiConfigId()).isNull();
        assertThat(plan.formUiConfigId()).isNull();
        assertThat(plan.readModel().fields()).extracting(ResolvedModuleReadField::fieldName)
                .containsExactly("title");
        assertThat(plan.querySchema().quickSearch().fields()).isEqualTo(!Boolean.FALSE.equals(searchable) ? List.of("title") : List.of());
        assertThat(plan.querySchema().quickSearch().enabled()).isEqualTo(!Boolean.FALSE.equals(searchable));
        var titleSource = net.ximatai.muyun.spring.platform.localization.ConfigurationTextSources.metadataFieldTitle(
                "sales.contract", "contract", "title", "Title");
        assertThat(plan.querySchema().quickSearch().fieldSchemas()).allSatisfy(field ->
                assertThat(field.titleSource()).isEqualTo(titleSource));
        assertThat(plan.uiDescriptor().page().explorer().titleField()).isEqualTo("title");
        assertThat(plan.uiDescriptor().page().template()).isEqualTo(template);
    }

    @Test
    void shouldExposeStaticReferenceTargetWithItsCompletePlatformModuleAliasInPublishedDynamicPage() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        DynamicPublishedPageDefinitionResolver resolver = mock(DynamicPublishedPageDefinitionResolver.class);
        DynamicReferenceDescriptor classroomReference = new DynamicReferenceDescriptor(
                "exam", "classroomId", "education", "classroom", ReferenceCardinality.ONE, List.of());
        DynamicEntityDescriptor exam = dynamicEntity("exam", List.of(
                DynamicFieldDescriptor.from(FieldDefinition.string("title", "考试名称")),
                DynamicFieldDescriptor.from(FieldDefinition.string("classroomId", "教学班"), classroomReference)),
                "CRUD");
        DynamicModuleDescriptor dynamic = new DynamicModuleDescriptor("education.exam", "考试管理", "exam", List.of(),
                List.of(exam), List.of(), List.of(), List.of());
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-exam");
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-exam");
        revision.setRevisionNo(1);
        ModuleUiDefinition definition = ModuleUiDefinition.builder("education.exam")
                .page(PageTemplates.listDetailCard(pageDefinition -> pageDefinition
                        .list(list -> list.fields(fields -> fields.field("title").field("classroomId")))
                        .detail(detail -> detail.editor(fields -> fields.field("title").field("classroomId")))))
                .build();
        StaticModuleDefinition classroom = StaticModuleDefinition.builder("education", "education.classroom", "教学班")
                .actions(List.of()).build();
        when(moduleService.resolveVisibleModule("education.exam"))
                .thenReturn(module("education.exam", "考试管理", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("education.exam"))).thenReturn(List.of());
        when(dynamicRecordService.describe("education.exam")).thenReturn(dynamic);
        when(dynamicRecordService.actions("education.exam")).thenReturn(List.of());
        when(resolver.resolveWebGlobal(dynamic)).thenReturn(Optional.of(
                new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, definition)));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, actionService, new StaticModuleDefinitionCatalog(List.of(classroom)), dynamicRecordService,
                null, null, allowAllPolicy(), List.of(), new DeclaredPageNavigatorResolver(), null,
                null, null, null, null, resolver);

        ResolvedViewFieldDescriptor field = service.context("education.exam").uiDescriptor().page().detail()
                .editor().fields().stream().filter(candidate -> "classroomId".equals(candidate.fieldRef().fieldName()))
                .findFirst().orElseThrow();

        assertThat(field.reference().targetModuleAlias()).isEqualTo("education.classroom");
        assertThat(field.reference().pickerMode()).isEqualTo(ReferencePickerMode.LIST);
    }

    @Test
    void shouldProjectPortableDynamicMainRulesAndKeepServerOnlyDependenciesOutOfTheForm() {
        PlatformModuleService modules = mock(PlatformModuleService.class);
        PlatformModuleActionService actions = mock(PlatformModuleActionService.class);
        DynamicRecordService records = mock(DynamicRecordService.class);
        DynamicPublishedPageDefinitionResolver resolver = mock(DynamicPublishedPageDefinitionResolver.class);
        EntityDefinition contract = new EntityDefinition("contract", "contract", "合同", List.of(
                FieldDefinition.decimal("quantity", "数量"), FieldDefinition.decimal("unitPrice", "单价"),
                FieldDefinition.decimal("taxRate", "税率"), FieldDefinition.decimal("subtotal", "小计"),
                FieldDefinition.decimal("net", "净额"),
                FieldDefinition.decimal("tax", "税额"), FieldDefinition.decimal("total", "总额"),
                FieldDefinition.decimal("manualDownstream", "手工下游"),
                FieldDefinition.decimal("manualStandalone", "手工独立"),
                FieldDefinition.decimal("manualCollision", "手工冲突"),
                FieldDefinition.decimal("secret", "内部金额")), Set.of(EntityCapability.CRUD, EntityCapability.SORT))
                .withFormulaRules(
                        new net.ximatai.muyun.spring.dynamic.metadata.EntityFormulaRuleDefinition(
                                "defaultSubtotal", "{subtotal} = 0",
                                net.ximatai.muyun.spring.common.formula.FormulaRuleKind.CALCULATION,
                                net.ximatai.muyun.spring.common.formula.FormulaRulePhase.DEFAULT_VALUE, "subtotal").sortOrder(0),
                        new net.ximatai.muyun.spring.dynamic.metadata.EntityFormulaRuleDefinition(
                                "total", "{total} = {net} + {tax}",
                                net.ximatai.muyun.spring.common.formula.FormulaRuleKind.CALCULATION,
                                net.ximatai.muyun.spring.common.formula.FormulaRulePhase.BEFORE_SAVE, "total").sortOrder(1),
                        new net.ximatai.muyun.spring.dynamic.metadata.EntityFormulaRuleDefinition(
                                "tax", "{tax} = {subtotal} * {taxRate}",
                                net.ximatai.muyun.spring.common.formula.FormulaRuleKind.CALCULATION,
                                net.ximatai.muyun.spring.common.formula.FormulaRulePhase.BEFORE_SAVE, "tax").sortOrder(2),
                        new net.ximatai.muyun.spring.dynamic.metadata.EntityFormulaRuleDefinition(
                                "net", "{net} = {quantity} * {secret}",
                                net.ximatai.muyun.spring.common.formula.FormulaRuleKind.CALCULATION,
                                net.ximatai.muyun.spring.common.formula.FormulaRulePhase.BEFORE_SAVE, "net").sortOrder(3),
                        new net.ximatai.muyun.spring.dynamic.metadata.EntityFormulaRuleDefinition(
                                "subtotal", "{subtotal} = {quantity} * {unitPrice}",
                                net.ximatai.muyun.spring.common.formula.FormulaRuleKind.CALCULATION,
                                net.ximatai.muyun.spring.common.formula.FormulaRulePhase.BEFORE_SAVE, "subtotal").sortOrder(4)
                );
        DynamicModuleDescriptor descriptor = new DynamicModuleDescriptor("sales.contract", "合同", "contract", List.of(),
                List.of(DynamicEntityDescriptor.from(contract)), List.of(), List.of(), List.of());
        ModuleUiDefinition definition = ModuleUiDefinition.builder("sales.contract")
                .page(PageTemplates.flatManagement(page -> page.explorer(explorer -> explorer.title("合同"))
                        .detail(detail -> detail.editor(editor -> editor.field("quantity").field("unitPrice")
                                .field("taxRate").field("subtotal", field -> field.readOnly()).field("net").field("tax")
                                .field("total").field("manualDownstream").field("manualStandalone")
                                .field("manualCollision")
                                .formCompute("authoredTotal", "total", List.of("quantity"), "{total} = {quantity}")
                                .formCompute("authoredDownstream", "manualDownstream", List.of("quantity"),
                                        "{manualDownstream} = {net}")
                                .formCompute("authoredStandalone", "manualStandalone", List.of("subtotal"),
                                        "{manualStandalone} = {subtotal}")
                                .formCompute("tax", "manualCollision", List.of("quantity"),
                                        "{manualCollision} = {quantity}")))))
                .build();
        PlatformPageDefinition page = new PlatformPageDefinition();
        page.setId("page-contract");
        PlatformPresentationRevision revision = new PlatformPresentationRevision();
        revision.setId("revision-contract");
        revision.setRevisionNo(1);
        when(modules.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actions.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(records.describe("sales.contract")).thenReturn(descriptor);
        when(records.actions("sales.contract")).thenReturn(List.of());
        when(records.runtimeRevision("sales.contract")).thenReturn(1L);
        when(records.moduleDefinitions()).thenReturn(List.of(new ModuleDefinition("sales.contract", "合同", List.of(contract))));
        when(resolver.resolveWebGlobal(descriptor)).thenReturn(Optional.of(
                new DynamicPublishedPageDefinitionResolver.ResolvedPublishedPage(page, revision, definition)));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                modules, actions, new StaticModuleDefinitionCatalog(List.of()), records, null, null, allowAllPolicy(),
                List.of(), new DeclaredPageNavigatorResolver(), null, null, null, null, null, resolver);

        ResolvedViewDescriptor editor = service.context("sales.contract").uiDescriptor().page().detail().editor();

        assertThat(editor.formComputeRules()).extracting(ResolvedFormComputeRuleDescriptor::code)
                .containsExactly("subtotal", "tax", "authoredStandalone");
        assertThat(editor.formComputeRules().getFirst().triggerFields()).containsExactlyInAnyOrder("quantity", "unitPrice");
        assertThat(editor.fields().stream().filter(field -> Set.of("subtotal", "tax").contains(field.fieldRef().fieldName()))
                .map(field -> field.readOnly().constant())).containsOnly(true);
        assertThat(editor.fields()).extracting(field -> field.fieldRef().fieldName()).doesNotContain("secret");
    }

    @Test
    void shouldResolveStaticPageNavigatorWithCurrentRequestFacts() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("iam.organization"))
                .thenReturn(module("iam.organization", "组织管理", ModuleKind.STATIC));
        when(actionService.listByModuleAliases(List.of("iam.organization"))).thenReturn(List.of());
        StaticModuleDefinition definition = StaticModuleDefinition.builder("iam", "iam.organization", "组织管理")
                .parentModuleAlias(null)
                .actions(List.of(StaticModuleActionDefinition.platformAction(PlatformAction.VIEW)))
                .uiDefinition(ModuleUiDefinition.builder("iam.organization")
                        .page(PageTemplates.listDetailCard(page -> page
                                .navigator(navigator -> navigator.level("organization", level -> level
                                        .tree("iam.organization", "所属组织", "搜索组织")))
                                .list(list -> list.fields(fields -> fields.field("title")))
                                .detail(detail -> detail.editor(fields -> fields.field("title")))))
                        .build())
                .build();
        AtomicReference<PageNavigatorResolutionContext> resolved = new AtomicReference<>();
        PageNavigatorResolver resolver = context -> {
            resolved.set(context);
            return Set.of();
        };
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, actionService, new StaticModuleDefinitionCatalog(List.of(definition)), null,
                null, null, allowAllPolicy(), List.of(), resolver,
                (moduleAlias, tree) -> tree);

        try (CurrentUserContext.Scope ignored = CurrentUserContext.use(
                CurrentUser.tenantUser("user-1", "tenant-admin", "tenant-1", "organization-1"))) {
            PlatformModuleRuntimeContext runtimeContext = service.context("iam.organization");

            assertThat(runtimeContext.uiDescriptor().page()).satisfies(page -> {
                assertThat(page.navigator()).isNull();
                assertThat(page.list().fields().fields()).singleElement()
                        .satisfies(field -> assertThat(field.fieldRef().fieldName()).isEqualTo("title"));
            });
        }

        assertThat(resolved.get()).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("iam.organization");
            assertThat(context.moduleKind()).isEqualTo(ModuleKind.STATIC);
            assertThat(context.currentUser()).satisfies(user -> {
                assertThat(user.tenantId()).isEqualTo("tenant-1");
                assertThat(user.organizationId()).isEqualTo("organization-1");
            });
            assertThat(context.candidate().template()).isEqualTo(ModulePageTemplate.LIST_DETAIL_CARD);
            assertThat(context.candidate().navigator().levels()).singleElement()
                    .satisfies(level -> assertThat(level.key()).isEqualTo("organization"));
        });
    }

    @Test
    void shouldResolveStaticPageNavigatorBackedByPublishedDynamicReferenceModule() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.STATIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(dynamicRecordService.describe("crm.customer")).thenReturn(new DynamicModuleDescriptor(
                "crm.customer", "客户", "customer", List.of(),
                List.of(dynamicEntity("customer", "CRUD", "REFERENCE")), List.of(), List.of(), List.of()));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.contract", "合同")
                .parentModuleAlias(null)
                .actions(List.of(StaticModuleActionDefinition.platformAction(PlatformAction.VIEW)))
                .uiDefinition(ModuleUiDefinition.builder("sales.contract")
                        .page(PageTemplates.listDetailCard(page -> page
                                .navigator(navigator -> navigator.level("customer", level -> level
                                        .microList("crm.customer", "客户", "搜索客户")))
                                .list(list -> list.fields(fields -> fields.field("title")))
                                .detail(detail -> detail.editor(fields -> fields.field("title")))))
                        .build())
                .build();
        StaticModuleDefinitionCatalog catalog = new StaticModuleDefinitionCatalog(List.of(definition));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, actionService, catalog, null, null, null, allowAllPolicy(), List.of(),
                new DeclaredPageNavigatorResolver(),
                new PlatformPageNavigatorSourceCapabilityResolver(catalog, dynamicRecordService));

        PlatformModuleRuntimeContext context = service.context("sales.contract");

        assertThat(context.uiDescriptor().page().navigator().levels()).singleElement()
                .satisfies(level -> assertThat(level.sourceModuleAlias()).isEqualTo("crm.customer"));
    }

    @Test
    void shouldRetainNonNavigatorBindingsWhenNoNavigatorLevelsAreVisible() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("iam.role"))
                .thenReturn(module("iam.role", "角色管理", ModuleKind.STATIC));
        when(actionService.listByModuleAliases(List.of("iam.role"))).thenReturn(List.of());
        PageContextBindingDefinition selectionBinding = PageContextBindingDefinition.resolvedSelection(
                "roleScope", PageContextTarget.FORM_DEFAULT, "ownerScopeType");
        PageContextBindingDefinition sessionBinding = PageContextBindingDefinition.session(
                "tenant", PageContextTarget.FORM_DEFAULT, "tenantId");
        StaticModuleDefinition definition = StaticModuleDefinition.builder("iam", "iam.role", "角色管理")
                .actions(List.of(StaticModuleActionDefinition.platformAction(PlatformAction.MENU)))
                .entities(List.of(new EntityDefinition("role", "iam_role", "Role", List.of(
                        FieldDefinition.string("title", "名称"),
                        FieldDefinition.string("ownerScopeType", "归属范围")))))
                .uiDefinition(ModuleUiDefinition.builder("iam.role")
                        .page(PageTemplates.listDetailCard(page -> page
                                .list(list -> list.fields(fields -> fields.field("title")))
                                .detail(detail -> detail.editor(fields -> fields.field("title")))))
                        .build())
                .pageContextBindings(List.of(selectionBinding, sessionBinding))
                .build();
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, actionService, new StaticModuleDefinitionCatalog(List.of(definition)), null,
                null, null, allowAllPolicy(), List.of(), new DeclaredPageNavigatorResolver());

        ResolvedPageNavigatorDescriptor navigator = service.context("iam.role").uiDescriptor().page().navigator();

        assertThat(navigator).isNotNull();
        assertThat(navigator.levels()).isEmpty();
        assertThat(navigator.contextBindings()).containsExactly(
                ResolvedPageContextBindingDescriptor.from(selectionBinding),
                ResolvedPageContextBindingDescriptor.from(sessionBinding));
    }

    @Test
    void shouldNotResolveNavigatorWhenModuleDoesNotDeclareAPage() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("iam.organization"))
                .thenReturn(module("iam.organization", "组织管理", ModuleKind.STATIC));
        when(actionService.listByModuleAliases(List.of("iam.organization"))).thenReturn(List.of());
        StaticModuleDefinition definition = StaticModuleDefinition.builder("iam", "iam.organization", "组织管理")
                .parentModuleAlias(null)
                .actions(List.of(StaticModuleActionDefinition.platformAction(PlatformAction.VIEW)))
                .build();
        PageNavigatorResolver resolver = context -> {
            throw new AssertionError("navigator resolver must not be called without a page candidate");
        };
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService, actionService, new StaticModuleDefinitionCatalog(List.of(definition)), null,
                null, null, allowAllPolicy(), List.of(), resolver);

        PlatformModuleRuntimeContext runtimeContext = service.context("iam.organization");

        assertThat(runtimeContext.uiDescriptor()).isNotNull();
        assertThat(runtimeContext.uiDescriptor().page()).isNull();
    }

    @Test
    void shouldComposeStaticCapabilitiesFromActionsAndEntities() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        PlatformModule module = module("iam.organization", "组织管理", ModuleKind.STATIC);
        when(moduleService.resolveVisibleModule("iam.organization")).thenReturn(module);
        when(actionService.listByModuleAliases(List.of("iam.organization"))).thenReturn(List.of());
        StaticModuleDefinition definition = StaticModuleDefinition.builder("iam", "iam.organization", "组织管理")
                                                    .parentModuleAlias(null)
                                                    .entry(ModuleEntryType.ROUTE, "/iam/organizations", null)
                                                    .capabilities(Set.of())
                                                    .actions(List.of(
                        StaticModuleActionDefinition.platformAction(PlatformAction.MENU),
                        StaticModuleActionDefinition.platformAction(PlatformAction.VIEW),
                        StaticModuleActionDefinition.platformAction(PlatformAction.CREATE),
                        StaticModuleActionDefinition.platformAction(PlatformAction.UPDATE),
                        StaticModuleActionDefinition.platformAction(PlatformAction.DELETE),
                        StaticModuleActionDefinition.platformAction(PlatformAction.TREE),
                        StaticModuleActionDefinition.platformAction(PlatformAction.ENABLE),
                        StaticModuleActionDefinition.platformAction(PlatformAction.DISABLE),
                        StaticModuleActionDefinition.platformAction(PlatformAction.RECYCLE_BIN_QUERY)
                ))
                                                    .entities(List.of())
                                                    .uiDefinition(ModuleUiDefinition.builder("iam.organization")
                        .page(PageTemplates.listDetailCard(page -> page
                                .list(list -> list.fields(fields -> fields
                                        .title("组织列表")
                                        .field("title", field -> field.label("组织名称"))))
                                .detail(detail -> detail.editor(fields -> fields.field("title")))
                                .traits(traits -> traits.operations(operations -> operations.standardCrud()))))
                        .typedTextConfirmation("delete", "title")
                        .build())
                                                    .build();
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of(definition)),
                null,
                null,
                null,
                allowAllPolicy()
        );

        PlatformModuleRuntimeContext context = service.context("iam.organization");

        assertThat(context.moduleAlias()).isEqualTo("iam.organization");
        assertThat(context.entryType()).isEqualTo(ModuleEntryType.ROUTE);
        assertThat(context.entryRoute()).isEqualTo("/iam/organizations");
        assertThat(context.capabilities()).contains(
                EntityCapability.CRUD,
                EntityCapability.SOFT_DELETE,
                EntityCapability.LIFECYCLE,
                EntityCapability.CACHE,
                EntityCapability.TREE,
                EntityCapability.SORT,
                EntityCapability.ENABLE,
                EntityCapability.RECYCLE_BIN
        );
        assertThat(context.abilities()).contains(
                "crud",
                "softDelete",
                "lifecycle",
                "cache",
                "tree",
                "sort",
                "enable",
                "recycleBin"
        );
        assertThat(context.actions()).extracting(PlatformModuleRuntimeAction::actionCode)
                .containsExactly("menu", "view", "create", "update", "delete", "tree", "enable", "disable",
                        "recycleBinQuery");
        assertThat(context.actions()).allSatisfy(action -> assertThat(action.authorized()).isTrue());
        assertThat(context.uiDescriptor()).isNotNull();
        assertThat(context.uiDescriptor().schemaVersion()).isEqualTo(ResolvedModuleUiDescriptor.SCHEMA_VERSION);
        assertThat(context.uiDescriptor().moduleKind()).isEqualTo(ModuleKind.STATIC);
        assertThat(context.uiDescriptor().title()).isEqualTo("组织管理");
        assertThat(context.uiDescriptor().page().list().fields().fields()).singleElement()
                .satisfies(field -> {
                    assertThat(field.fieldRef().fieldName()).isEqualTo("title");
                    assertThat(field.label()).isEqualTo("组织名称");
                });
        assertThat(context.uiDescriptor().actions()).singleElement()
                .satisfies(action -> {
                    assertThat(action.actionCode()).isEqualTo("delete");
                    assertThat(action.confirmation().mode()).isEqualTo("typedText");
                    assertThat(action.confirmation().requiredField()).isEqualTo("title");
                });
    }

    @Test
    void shouldNotExposeSecondaryEntityCapabilitiesAsModuleAbilities() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.STATIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.contract", "合同")
                                                    .parentModuleAlias(null)
                                                    .entry(ModuleEntryType.ROUTE, "/sales/contracts", null)
                                                    .capabilities(Set.of())
                                                    .actions(List.of(StaticModuleActionDefinition.platformAction(PlatformAction.VIEW)))
                                                    .entities(List.of(
                        entity("contract", Set.of(EntityCapability.CRUD)),
                        entity("contractLine", Set.of(EntityCapability.CRUD, EntityCapability.TREE,
                                EntityCapability.ENABLE))
                ))
                                                    .build();
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of(definition)),
                null,
                null,
                null,
                allowAllPolicy()
        );

        PlatformModuleRuntimeContext context = service.context("sales.contract");

        assertThat(context.mainEntityAlias()).isEqualTo("contract");
        assertThat(context.abilities()).contains("crud");
        assertThat(context.abilities()).doesNotContain("tree", "enable");
    }

    @Test
    void shouldUseConfiguredDirectoryOrderWithoutChangingStaticDeclarationsOrAuthorization() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("iam.organization"))
                .thenReturn(module("iam.organization", "组织管理", ModuleKind.STATIC));
        PlatformModuleAction view = action("iam.organization", PlatformAction.VIEW);
        view.setTitle("持久化标题不应覆盖声明");
        view.setPermissionActionCode("other");
        view.setActionAuth(Boolean.FALSE);
        view.setActionAuthOverride(Boolean.FALSE);
        PlatformModuleAction enable = action("iam.organization", PlatformAction.ENABLE);
        when(actionService.listByModuleAliases(List.of("iam.organization"))).thenReturn(List.of(enable, view));
        ActionExecutionPolicyService policyService = context -> {
            if (PlatformAction.ENABLE.matches(context.actionCode())) {
                throw new PlatformAccessDeniedException("denied");
            }
        };
        StaticModuleDefinition definition = StaticModuleDefinition.builder("iam", "iam.organization", "组织管理")
                                                    .parentModuleAlias(null)
                                                    .actions(List.of(
                                                            StaticModuleActionDefinition.platformAction(PlatformAction.VIEW),
                                                            StaticModuleActionDefinition.platformAction(PlatformAction.ENABLE),
                                                            StaticModuleActionDefinition.platformAction(PlatformAction.TREE)))
                                                    .build();
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of(definition)),
                null,
                null,
                null,
                policyService
        );

        PlatformModuleRuntimeContext context = service.context("iam.organization");

        assertThat(context.actions()).extracting(PlatformModuleRuntimeAction::actionCode)
                .containsExactly("enable", "view", "tree");
        assertThat(context.actions()).filteredOn(action -> "view".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.authorized()).isTrue();
                    assertThat(action.title()).isEqualTo(PlatformAction.VIEW.title());
                    assertThat(action.titleSource().sourceKind()).isEqualTo(net.ximatai.muyun.spring.common.i18n.TextReference.SourceKind.CODE);
                    assertThat(action.titleSource().sourceId()).isEqualTo(PlatformAction.VIEW.titleKey());
                    assertThat(action.permissionActionCode()).isEqualTo(PlatformAction.VIEW.permissionActionCode());
                    assertThat(action.actionAuth()).isFalse();
                    assertThat(action.authorizationDecision()).isEqualTo(ActionAuthorizationResult.DECISION_ALLOWED);
                });
        assertThat(context.actions()).filteredOn(action -> "enable".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.authorized()).isFalse();
                    assertThat(action.authorizationDecision())
                            .isEqualTo(PlatformModuleRuntimeContextService.DECISION_ACCESS_DENIED);
                });
        assertThat(context.capabilities()).contains(EntityCapability.ENABLE);
        assertThat(context.abilities()).contains("enable");
    }

    @Test
    void shouldKeepExplicitlyDisabledStaticActionDisabledWhenMergingRuntimeActions() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("iam.organization"))
                .thenReturn(module("iam.organization", "组织管理", ModuleKind.STATIC));
        PlatformModuleAction view = action("iam.organization", PlatformAction.VIEW);
        PlatformModuleAction treeDisabled = action("iam.organization", PlatformAction.TREE);
        treeDisabled.setEnabled(Boolean.FALSE);
        when(actionService.listByModuleAliases(List.of("iam.organization")))
                .thenReturn(List.of(view, treeDisabled));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("iam", "iam.organization", "组织管理")
                                                    .parentModuleAlias(null)
                                                    .actions(List.of(StaticModuleActionDefinition.platformAction(PlatformAction.TREE)))
                                                    .build();
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of(definition)),
                null,
                null,
                null,
                allowAllPolicy()
        );

        PlatformModuleRuntimeContext context = service.context("iam.organization");

        assertThat(context.actions()).extracting(PlatformModuleRuntimeAction::actionCode)
                .isEmpty();
    }

    @Test
    void shouldUseOneStaticDeclarationAndGovernanceViewAcrossRuntimeHttpAndOpenApi() throws Exception {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.STATIC));
        PlatformModuleAction view = action("sales.contract", PlatformAction.VIEW);
        // Persisted declaration snapshots may be stale; only explicit governance overrides apply.
        view.setActionAuth(Boolean.FALSE);
        view.setDataAuth(Boolean.FALSE);
        view.setPermissionActionCode("stale_permission");
        view.setDataAuthOverride(Boolean.TRUE);
        PlatformModuleAction disabledTree = action("sales.contract", PlatformAction.TREE);
        disabledTree.setEnabled(Boolean.FALSE);
        when(actionService.listByModuleAliases(List.of("sales.contract")))
                .thenReturn(List.of(view, disabledTree));
        when(actionService.findByModuleAliasAndActionCode("sales.contract", "view")).thenReturn(view);
        when(actionService.findByModuleAliasAndActionCode("sales.contract", "tree"))
                .thenReturn(disabledTree);
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.contract", "合同")
                .openApiAvailable(true)
                .actions(List.of(
                        StaticModuleActionDefinition.platformAction(PlatformAction.VIEW),
                        StaticModuleActionDefinition.platformAction(PlatformAction.TREE)))
                .build();
        PlatformModuleRuntimeContextService contextService = new PlatformModuleRuntimeContextService(
                moduleService, actionService, new StaticModuleDefinitionCatalog(List.of(definition)),
                null, null, null, allowAllPolicy());

        RegisteredWebEndpointCatalog endpointCatalog = new RegisteredWebEndpointCatalog();
        endpointCatalog.register(registeredEndpoint("sales.contract.view", "view"));
        endpointCatalog.register(registeredEndpoint("sales.contract.tree", "tree"));
        ActionEndpointContextResolver resolver = new ActionEndpointContextResolver(actionService);
        StaticModuleOpenApiGenerator openApi = new StaticModuleOpenApiGenerator(
                new StaticModuleDefinitionCatalog(List.of(definition)), endpointCatalog, resolver, allowAllPolicy());

        assertThat(contextService.context("sales.contract").actions())
                .extracting(PlatformModuleRuntimeAction::actionCode)
                .containsExactly("view");
        ResolvedWebEndpoint viewEndpoint = endpointCatalog.endpoints().getFirst().definition();
        var declaredPolicy = PlatformAction.VIEW.executionPolicy();
        var effectivePolicy = resolver.resolve(viewEndpoint).actionPolicy();
        assertThat(effectivePolicy.actionAuth()).isEqualTo(declaredPolicy.actionAuth());
        assertThat(effectivePolicy.permissionActionCode()).isEqualTo(declaredPolicy.permissionActionCode());
        assertThat(effectivePolicy.dataAuth()).isTrue();
        assertThat(contextService.context("sales.contract").actions().getFirst().actionAuth())
                .isEqualTo(effectivePolicy.actionAuth());
        assertThat(contextService.context("sales.contract").actions().getFirst().permissionActionCode())
                .isEqualTo(effectivePolicy.permissionActionCode());
        assertThat(resolver.resolve(new org.springframework.mock.web.MockHttpServletRequest(), viewEndpoint)
                .actionPolicy()).isEqualTo(effectivePolicy);
        assertThat(openApi.generate("sales.contract").operations())
                .extracting(PlatformApiDocument.Operation::actionCode)
                .containsExactly("view");
        ResolvedWebEndpoint treeEndpoint = endpointCatalog.endpoints().get(1).definition();
        assertThatThrownBy(() -> resolver.resolve(treeEndpoint))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("not published");
    }

    private RegisteredWebEndpoint registeredEndpoint(String endpointId, String actionCode) throws Exception {
        PlatformAction action = PlatformAction.fromCode(actionCode).orElseThrow();
        ResolvedWebEndpoint definition = new ResolvedWebEndpoint(endpointId, "sales.contract", actionCode,
                actionCode, action, RequestMethod.POST, "/sales.contract/" + actionCode,
                ResolvedWebEndpoint.Source.STATIC_ABILITY);
        CrossConsumerController controller = new CrossConsumerController();
        return new RegisteredWebEndpoint(definition,
                RequestMappingInfo.paths("/sales.contract/" + actionCode).methods(RequestMethod.POST).build(),
                controller, CrossConsumerController.class.getMethod(actionCode));
    }

    static class CrossConsumerController {
        public void view() { }
        public void tree() { }
    }

    @Test
    void shouldUseConfiguredDynamicDirectoryOrderAndKeepDisabledActionsHidden() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        PlatformModuleAction persistedUpdate = action("sales.contract", PlatformAction.UPDATE);
        persistedUpdate.setTitle("编辑合同");
        PlatformModuleAction disabledDelete = action("sales.contract", PlatformAction.DELETE);
        disabledDelete.setEnabled(Boolean.FALSE);
        when(actionService.listByModuleAliases(List.of("sales.contract")))
                .thenReturn(List.of(persistedUpdate, disabledDelete));
        when(dynamicRecordService.describe("sales.contract")).thenReturn(new DynamicModuleDescriptor(
                "sales.contract",
                "合同",
                "contract",
                List.of(
                        dynamicAction(PlatformAction.VIEW),
                        dynamicAction(PlatformAction.UPDATE),
                        dynamicAction(PlatformAction.DELETE)
                ),
                List.of(),
                List.of(),
                List.of(),
                List.of()
        ));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of()),
                dynamicRecordService,
                null,
                null,
                allowAllPolicy()
        );

        PlatformModuleRuntimeContext context = service.context("sales.contract");

        assertThat(context.actions()).allSatisfy(action -> {
            assertThat(action.titleSource().sourceKind()).isEqualTo(net.ximatai.muyun.spring.common.i18n.TextReference.SourceKind.CONFIG);
            assertThat(action.titleSource().originalText()).isEqualTo(action.title());
            assertThat(action.titleSource().sourceId()).startsWith("config/action/sales.contract/");
        });
        assertThat(context.actions()).extracting(PlatformModuleRuntimeAction::actionCode)
                .containsExactly("update", "view");
        assertThat(context.actions()).filteredOn(action -> "update".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> assertThat(action.title()).isEqualTo("编辑合同"));
    }

    @Test
    void shouldNotExposeSecondaryDynamicEntityCapabilitiesAsModuleAbilities() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(dynamicRecordService.describe("sales.contract")).thenReturn(new DynamicModuleDescriptor(
                "sales.contract",
                "合同",
                "contract",
                List.of(dynamicAction(PlatformAction.VIEW)),
                List.of(
                        dynamicEntity("contract", "CRUD"),
                        dynamicEntity("contractLine", "CRUD", "TREE", "ENABLE")
                ),
                List.of(new DynamicRelationDescriptor(
                        "subLines", "contractLine", "contractSubLine", "contractLineId", false, false)),
                List.of(dynamicReference("contractLine", "productId")),
                List.of()
        ));
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of()),
                dynamicRecordService,
                null,
                null,
                allowAllPolicy()
        );

        PlatformModuleRuntimeContext context = service.context("sales.contract");

        assertThat(context.mainEntityAlias()).isEqualTo("contract");
        assertThat(context.abilities()).contains("crud");
        assertThat(context.abilities()).doesNotContain("tree", "enable", "childRelation", "reference",
                "referenceDependency");
    }

    @Test
    void shouldNotUseLegacyUiSnapshotWhenNoPublishedPageRevisionExists() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        PlatformPageConfigSnapshotService snapshotService = mock(PlatformPageConfigSnapshotService.class);
        PlatformPageBootstrapService bootstrapService = mock(PlatformPageBootstrapService.class);
        when(moduleService.resolveVisibleModule("crm.customer"))
                .thenReturn(module("crm.customer", "客户", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("crm.customer"))).thenReturn(List.of());
        when(dynamicRecordService.describe("crm.customer")).thenReturn(new DynamicModuleDescriptor(
                "crm.customer",
                "客户",
                "customer",
                List.of(dynamicAction(PlatformAction.QUERY), dynamicAction(PlatformAction.CREATE)),
                List.of(dynamicEntity("customer", List.of(
                        DynamicFieldDescriptor.from(FieldDefinition.string("name", "客户名称")),
                        DynamicFieldDescriptor.from(FieldDefinition.bool("enabled", "启用状态")),
                        DynamicFieldDescriptor.from(FieldDefinition.timestamp("createdAt", "创建时间")),
                        DynamicFieldDescriptor.from(FieldDefinition.longInteger("storageBytes", "存储大小")),
                        DynamicFieldDescriptor.from(FieldDefinition.string("organizationId", "所属机构"),
                                dynamicReference("customer", "organizationId"))), "CRUD")),
                List.of(),
                List.of(),
                List.of()
        ));
        PlatformUiSet listSet = uiSet("set-list", "crm.customer", "customer_list", PlatformUiSetType.LIST);
        PlatformUiSet formSet = uiSet("set-form", "crm.customer", "customer_form", PlatformUiSetType.FORM);
        PlatformUiConfig listConfig = uiConfig("ui-list-web", "set-list", "客户列表");
        listConfig.setLayoutJson("""
                {"template":"LIST_DETAIL_CARD","traits":[],"navigator":{"contextBindings":[{
                  "source":"NAVIGATOR","sourceKey":"organization","target":"LIST_QUERY","targetKey":"organizationId"
                }],"levels":[{
                  "key":"organization","kind":"TREE","sourceModuleAlias":"base.product"
                }]}}""");
        PlatformUiConfig formConfig = uiConfig("ui-form-web", "set-form", "客户表单");
        PlatformPageConfigSnapshot snapshot = new PlatformPageConfigSnapshot(
                "crm.customer",
                List.of(listSet, formSet),
                List.of(listConfig, formConfig),
                List.of(),
                List.of(),
                List.of()
        );
        PlatformResolvedPageConfig resolvedConfig = new PlatformResolvedPageConfig(List.of(
                resolvedField("ui-list-web", "field-name", null, "name", "客户名称", "160", "left", "text"),
                resolvedField("ui-list-web", "field-enabled", null, "enabled", "启用状态", "120", "center"),
                resolvedField("ui-list-web", "field-created-at", null, "createdAt", "创建时间", "180", "left"),
                resolvedField("ui-list-web", "field-storage-bytes", null, "storageBytes", "存储大小", "120", "right",
                        "file_size"),
                resolvedField("ui-form-web", "field-name", null, "name", "客户名称", null, null),
                resolvedField("ui-form-web", "field-organization", null, "organizationId", "所属机构", null, null)
        ), List.of());
        when(snapshotService.snapshot("crm.customer")).thenReturn(snapshot);
        when(bootstrapService.resolveConfig(snapshot, PlatformUiClientType.WEB)).thenReturn(resolvedConfig);
        AtomicReference<PageNavigatorResolutionContext> resolvedNavigator = new AtomicReference<>();
        PlatformModuleRuntimeContextService service = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of()),
                dynamicRecordService,
                snapshotService,
                bootstrapService,
                allowAllPolicy(),
                List.of(),
                navigatorContext -> {
                    resolvedNavigator.set(navigatorContext);
                    return navigatorContext.candidate().navigator().levels().stream()
                            .map(ResolvedPageNavigatorLevelDescriptor::key)
                            .collect(java.util.stream.Collectors.toUnmodifiableSet());
                }, null, null, null, null
        );

        PlatformModuleRuntimeContext context = service.context("crm.customer");

        assertThat(context.uiDescriptor()).isNull();
        assertThat(service.dynamicExecutionPlan("crm.customer")).isEmpty();
        verify(snapshotService, never()).snapshot("crm.customer");
        verify(bootstrapService, never()).resolveConfig(any(), any());
    }

    @Test
    void shouldResolveRecordActionAvailabilityFromActionAuthDataAuthAndBusinessContributor() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleService.resolveVisibleModule("iam.user"))
                .thenReturn(module("iam.user", "用户管理", ModuleKind.STATIC));
        when(actionService.listByModuleAliases(List.of("iam.user"))).thenReturn(List.of());
        StaticModuleDefinition definition = StaticModuleDefinition.builder("iam", "iam.user", "用户管理")
                                                    .parentModuleAlias(null)
                                                    .actions(List.of(
                        StaticModuleActionDefinition.platformAction(PlatformAction.QUERY),
                        StaticModuleActionDefinition.platformAction(PlatformAction.VIEW),
                        StaticModuleActionDefinition.platformAction(PlatformAction.UPDATE),
                        StaticModuleActionDefinition.recordAction("resetPassword", "重置密码"),
                        new StaticModuleActionDefinition(
                                "touchAny",
                                "touchAny",
                                "全级别动作",
                                EntityActionLevel.ANY,
                                EntityActionAccessMode.AUTH_REQUIRED,
                                true,
                                false,
                                null
                        )
                ))
                                                    .build();
        ScopedModuleAbility scopedAbility = mock(ScopedModuleAbility.class);
        when(scopedAbility.getModuleAlias()).thenReturn("iam.user");
        doAnswer(invocation -> {
            ActionExecutionPolicy policy = invocation.getArgument(0);
            if (PlatformAction.UPDATE.matches(policy.actionCode())) {
                throw new PlatformException("denied");
            }
            return null;
        }).when(scopedAbility).requireRecordScope(any(ActionExecutionPolicy.class), any());
        PlatformModuleRuntimeContextService runtimeContextService = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of(definition)),
                null,
                null,
                null,
                allowAllPolicy()
        );
        PlatformRecordActionAvailabilityService service = new PlatformRecordActionAvailabilityService(
                runtimeContextService,
                null,
                null,
                List.of(scopedAbility),
                List.of((moduleAlias, actionCode, recordId) -> {
                    if ("iam.user".equals(moduleAlias) && "resetPassword".equals(actionCode)) {
                        return java.util.Optional.of(RecordActionAvailabilityDecision.unavailable(
                                "cannot administrate current user's password"));
                    }
                    return java.util.Optional.empty();
                })
        );

        PlatformRecordActionAvailability availability = service.recordActions("iam.user", "user-1");

        assertThat(availability.recordId()).isEqualTo("user-1");
        assertThat(availability.actions()).extracting(PlatformRecordActionAvailability.Action::actionCode)
                .containsExactly("view", "update", "resetPassword", "touchAny")
                .doesNotContain("query");
        assertThat(availability.actions()).filteredOn(action -> "view".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.available()).isTrue();
                    assertThat(action.reason()).isNull();
                });
        assertThat(availability.actions()).filteredOn(action -> "update".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.available()).isFalse();
                    assertThat(action.reason()).isEqualTo("no data auth");
                });
        assertThat(availability.actions()).filteredOn(action -> "resetPassword".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.available()).isFalse();
                    assertThat(action.reason()).isEqualTo("cannot administrate current user's password");
                });
    }

    @Test
    void shouldResolveDynamicRecordActionAvailabilityThroughUnifiedResolver() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        DynamicRecord record = new DynamicRecord(entity("contract",
                Set.of(EntityCapability.CRUD, EntityCapability.REFERENCE)));
        record.setId("contract-1");
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(dynamicRecordService.describe("sales.contract")).thenReturn(new DynamicModuleDescriptor(
                "sales.contract",
                "合同",
                "contract",
                List.of(
                        dynamicAction("export", EntityActionLevel.LIST),
                        dynamicAction("submit", EntityActionLevel.RECORD),
                        dynamicAction("preview", EntityActionLevel.ANY),
                        dynamicAction("archive", EntityActionLevel.BATCH)
                ),
                List.of(dynamicEntity("contract", "CRUD")),
                List.of(),
                List.of(),
                List.of()
        ));
        when(dynamicRecordService.mainEntityAlias("sales.contract")).thenReturn("contract");
        when(dynamicRecordService.select("sales.contract", "contract", "contract-1")).thenReturn(record);
        when(dynamicRecordService.actions("sales.contract")).thenReturn(List.of(
                dynamicAction("export", EntityActionLevel.LIST),
                dynamicAction("submit", EntityActionLevel.RECORD),
                dynamicAction("preview", EntityActionLevel.ANY),
                dynamicAction("archive", EntityActionLevel.BATCH)
        ));
        when(dynamicRecordService.actionAuthorizationAvailability("sales.contract", "contract", "submit",
                Set.of("contract-1"))).thenReturn(DynamicActionAvailability.available("submit"));
        when(dynamicRecordService.actionAuthorizationAvailability("sales.contract", "contract", "preview",
                Set.of("contract-1"))).thenReturn(DynamicActionAvailability.available("preview"));
        when(dynamicRecordService.actionAvailability("sales.contract", "submit", record))
                .thenReturn(DynamicActionAvailability.unavailable("submit", "只有草稿合同可以提交",
                        net.ximatai.muyun.spring.common.i18n.TextReference.configured("config/action/submit/reason", "只有草稿合同可以提交")));
        when(dynamicRecordService.actionAvailability("sales.contract", "preview", record))
                .thenReturn(DynamicActionAvailability.available("preview"));
        ActiveTenantVerifier activeTenantVerifier = mock(ActiveTenantVerifier.class);
        PlatformModuleRuntimeContextService runtimeContextService = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of()),
                dynamicRecordService,
                null,
                null,
                allowAllPolicy()
        );
        PlatformRecordActionAvailabilityService service = new PlatformRecordActionAvailabilityService(
                runtimeContextService,
                dynamicRecordService,
                new net.ximatai.muyun.spring.web.TenantRequestScope(activeTenantVerifier),
                List.of(),
                List.of()
        );

        when(dynamicRecordService.recordActionAvailability("sales.contract", "contract", Set.of("submit", "preview"), List.of("contract-1")))
                .thenReturn(List.of(new net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordActionAvailability("contract-1", Map.of(
                        "submit", DynamicActionAvailability.unavailable("submit", "只有草稿合同可以提交",
                                net.ximatai.muyun.spring.common.i18n.TextReference.configured("config/action/submit/reason", "只有草稿合同可以提交")),
                        "preview", DynamicActionAvailability.available("preview")))));
        PlatformRecordActionAvailability availability;
        try (TenantContext.Scope ignored = TenantContext.use("tenant-a")) {
            availability = service.recordActions("sales.contract", "contract-1");
            assertThat(service.recordActions("sales.contract", List.of("contract-1"))).containsExactly(availability);
        }

        assertThat(availability.recordId()).isEqualTo("contract-1");
        assertThat(availability.actions()).extracting(PlatformRecordActionAvailability.Action::actionCode)
                .containsExactly("submit", "preview");
        assertThat(availability.actions()).filteredOn(action -> "submit".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.available()).isFalse();
                    assertThat(action.reason()).isEqualTo("只有草稿合同可以提交");
                    assertThat(action.reasonSource().sourceId()).isEqualTo("config/action/submit/reason");
                });
        assertThat(availability.actions()).filteredOn(action -> "preview".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> assertThat(action.available()).isTrue());
        verify(activeTenantVerifier, org.mockito.Mockito.times(2)).verifyActiveTenant("tenant-a");
    }

    @Test
    void shouldProjectApprovalUpdateProtectionIntoSingleAndBatchRecordAvailability() {
        PlatformModuleService moduleCatalog = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleCatalog.resolveVisibleModule("test.approval"))
                .thenReturn(module("test.approval", "审批业务", ModuleKind.STATIC));
        when(actionService.listByModuleAliases(List.of("test.approval"))).thenReturn(List.of());
        StaticModuleDefinition definition = StaticModuleDefinition.builder("test", "test.approval", "审批业务")
                .actions(List.of(StaticModuleActionDefinition.platformAction(PlatformAction.VIEW),
                        StaticModuleActionDefinition.platformAction(PlatformAction.UPDATE),
                        StaticModuleActionDefinition.platformAction(PlatformAction.DELETE))).build();
        ApprovalRecordAbility ability = mock(ApprovalRecordAbility.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(ability.getModuleAlias()).thenReturn("test.approval");
        var records = new java.util.ArrayList<net.ximatai.muyun.spring.common.model.standard.StandardApprovalEntity>();
        for (String status : List.of("processing", "approved", "rejected")) {
            var record = new net.ximatai.muyun.spring.common.model.standard.StandardApprovalEntity() {};
            record.setId(status); record.setApprovalStatus(status); records.add(record);
            org.mockito.Mockito.doReturn(record).when(ability).select(status);
        }
        org.mockito.Mockito.doReturn(records).when(ability).list(org.mockito.ArgumentMatchers.any(net.ximatai.muyun.database.core.orm.Criteria.class));
        PlatformModuleRuntimeContextService runtimeContextService = new PlatformModuleRuntimeContextService(
                moduleCatalog, actionService, new StaticModuleDefinitionCatalog(List.of(definition)), null, null, null, allowAllPolicy());
        var service = new PlatformRecordActionAvailabilityService(runtimeContextService, null, null, List.of(ability),
                List.of((module, action, id) -> java.util.Optional.of(RecordActionAvailabilityDecision.allow())));
        var ids = List.of("processing", "approved", "rejected");
        var batch = service.recordActions("test.approval", ids);
        for (int index = 0; index < ids.size(); index++) {
            String id = ids.get(index);
            var single = service.recordActions("test.approval", id);
            assertThat(single).isEqualTo(batch.get(index));
            assertThat(single.actions()).filteredOn(action -> "update".equals(action.actionCode()))
                    .singleElement().satisfies(action -> {
                        assertThat(action.available()).isEqualTo("rejected".equals(id));
                        if (!action.available()) {
                            assertThat(action.reason()).contains("不可直接修改");
                            assertThat(action.reasonSource().sourceId()).isEqualTo("platform.approval.update-unavailable");
                        }
                    });
            assertThat(single.actions()).filteredOn(action -> !"update".equals(action.actionCode()))
                    .allSatisfy(action -> assertThat(action.available()).isTrue());
        }
        // Non-update standard actions must not trigger extra reads for approval-only services.
        for (String id : ids) org.mockito.Mockito.verify(ability, org.mockito.Mockito.times(1)).select(id);
    }

    private interface ApprovalRecordAbility extends net.ximatai.muyun.spring.ability.ApprovalAbility<net.ximatai.muyun.spring.common.model.standard.StandardApprovalEntity> {}

    @Test
    void shouldProjectPlatformManagedProtectionIntoStaticRecordActionAvailability() {
        PlatformModuleService moduleCatalog = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        when(moduleCatalog.resolveVisibleModule("platform.module"))
                .thenReturn(module("platform.module", "模块管理", ModuleKind.STATIC));
        when(actionService.listByModuleAliases(List.of("platform.module"))).thenReturn(List.of());
        StaticModuleDefinition definition = StaticModuleDefinition.builder("platform", "platform.module", "模块管理")
                .parentModuleAlias(null)
                .actions(List.of(
                        StaticModuleActionDefinition.platformAction(PlatformAction.UPDATE),
                        StaticModuleActionDefinition.platformAction(PlatformAction.DELETE),
                        StaticModuleActionDefinition.platformAction(PlatformAction.SORT)))
                .build();
        ManagedModuleAbility managedAbility = mock(ManagedModuleAbility.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        PlatformModule managed = module("platform.module", "模块管理", ModuleKind.STATIC);
        managed.setSystemManaged(Boolean.TRUE);
        when(managedAbility.getModuleAlias()).thenReturn("platform.module");
        org.mockito.Mockito.doReturn(managed).when(managedAbility).select("platform.module");
        PlatformModuleRuntimeContextService runtimeContextService = new PlatformModuleRuntimeContextService(
                moduleCatalog,
                actionService,
                new StaticModuleDefinitionCatalog(List.of(definition)),
                null,
                null,
                null,
                allowAllPolicy());
        PlatformRecordActionAvailabilityService service = new PlatformRecordActionAvailabilityService(
                runtimeContextService, null, null, List.of(managedAbility), List.of());

        PlatformRecordActionAvailability availability = service.recordActions("platform.module", "platform.module");

        assertThat(availability.actions()).filteredOn(action -> "update".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.available()).isFalse();
                    assertThat(action.reason()).isEqualTo("平台托管记录不可编辑");
                });
        assertThat(availability.actions()).filteredOn(action -> "delete".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.available()).isFalse();
                    assertThat(action.reason()).isEqualTo("平台托管记录不可删除");
                });
        assertThat(availability.actions()).filteredOn(action -> "sort".equals(action.actionCode()))
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.available()).isTrue();
                    assertThat(action.reason()).isNull();
                });
    }

    @Test
    void shouldRejectDynamicRecordActionAvailabilityWithoutTenantContext() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        ActiveTenantVerifier activeTenantVerifier = mock(ActiveTenantVerifier.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(dynamicRecordService.describe("sales.contract")).thenReturn(new DynamicModuleDescriptor(
                "sales.contract",
                "合同",
                "contract",
                List.of(dynamicAction("submit", EntityActionLevel.RECORD)),
                List.of(dynamicEntity("contract", "CRUD")),
                List.of(),
                List.of(),
                List.of()
        ));
        PlatformModuleRuntimeContextService runtimeContextService = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of()),
                dynamicRecordService,
                null,
                null,
                allowAllPolicy()
        );
        PlatformRecordActionAvailabilityService service = new PlatformRecordActionAvailabilityService(
                runtimeContextService,
                dynamicRecordService,
                new net.ximatai.muyun.spring.web.TenantRequestScope(activeTenantVerifier),
                List.of(),
                List.of()
        );

        TenantContext.clear();

        assertThatThrownBy(() -> service.recordActions("sales.contract", "contract-1"))
                .isInstanceOf(PlatformException.class)
                .hasMessage("sales.contract requires tenant context");
        verify(activeTenantVerifier, never()).verifyActiveTenant(any());
    }

    @Test
    void shouldUseRuntimeContextActionsForDynamicRecordAvailability() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        ActiveTenantVerifier activeTenantVerifier = mock(ActiveTenantVerifier.class);
        DynamicRecord record = new DynamicRecord(entity("contract",
                Set.of(EntityCapability.CRUD, EntityCapability.REFERENCE)));
        record.setId("contract-1");
        PlatformModuleAction disabledSubmit = action("sales.contract", PlatformAction.UPDATE);
        disabledSubmit.setActionCode("submit");
        disabledSubmit.setEnabled(Boolean.FALSE);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of(disabledSubmit));
        when(dynamicRecordService.describe("sales.contract")).thenReturn(new DynamicModuleDescriptor(
                "sales.contract",
                "合同",
                "contract",
                List.of(
                        dynamicAction("submit", EntityActionLevel.RECORD),
                        dynamicAction("preview", EntityActionLevel.RECORD)
                ),
                List.of(dynamicEntity("contract", "CRUD")),
                List.of(),
                List.of(),
                List.of()
        ));
        when(dynamicRecordService.actions("sales.contract")).thenReturn(List.of(
                dynamicAction("submit", EntityActionLevel.RECORD),
                dynamicAction("preview", EntityActionLevel.RECORD)
        ));
        when(dynamicRecordService.actionAuthorizationAvailability("sales.contract", "contract", "preview",
                Set.of("contract-1"))).thenReturn(DynamicActionAvailability.available("preview"));
        when(dynamicRecordService.select("sales.contract", "contract", "contract-1")).thenReturn(record);
        when(dynamicRecordService.actionAvailability("sales.contract", "preview", record))
                .thenReturn(DynamicActionAvailability.available("preview"));
        PlatformModuleRuntimeContextService runtimeContextService = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of()),
                dynamicRecordService,
                null,
                null,
                allowAllPolicy()
        );
        PlatformRecordActionAvailabilityService service = new PlatformRecordActionAvailabilityService(
                runtimeContextService,
                dynamicRecordService,
                new net.ximatai.muyun.spring.web.TenantRequestScope(activeTenantVerifier),
                List.of(),
                List.of()
        );

        PlatformRecordActionAvailability availability;
        try (TenantContext.Scope ignored = TenantContext.use("tenant-a")) {
            availability = service.recordActions("sales.contract", "contract-1");
        }

        assertThat(availability.actions()).extracting(PlatformRecordActionAvailability.Action::actionCode)
                .containsExactly("preview");
        verify(dynamicRecordService, never()).actionAuthorizationAvailability("sales.contract",
                "contract", "submit", Set.of("contract-1"));
    }

    @Test
    void shouldRejectDynamicRecordActionAvailabilityWhenRecordDoesNotExist() {
        PlatformModuleService moduleService = mock(PlatformModuleService.class);
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        DynamicRecordService dynamicRecordService = mock(DynamicRecordService.class);
        ActiveTenantVerifier activeTenantVerifier = mock(ActiveTenantVerifier.class);
        when(moduleService.resolveVisibleModule("sales.contract"))
                .thenReturn(module("sales.contract", "合同", ModuleKind.DYNAMIC));
        when(actionService.listByModuleAliases(List.of("sales.contract"))).thenReturn(List.of());
        when(dynamicRecordService.describe("sales.contract")).thenReturn(new DynamicModuleDescriptor(
                "sales.contract",
                "合同",
                "contract",
                List.of(dynamicAction("submit", EntityActionLevel.RECORD)),
                List.of(dynamicEntity("contract", "CRUD")),
                List.of(),
                List.of(),
                List.of()
        ));
        when(dynamicRecordService.mainEntityAlias("sales.contract")).thenReturn("contract");
        when(dynamicRecordService.actions("sales.contract"))
                .thenReturn(List.of(dynamicAction("submit", EntityActionLevel.RECORD)));
        when(dynamicRecordService.actionAuthorizationAvailability("sales.contract", "contract", "submit",
                Set.of("missing"))).thenReturn(DynamicActionAvailability.available("submit"));
        PlatformModuleRuntimeContextService runtimeContextService = new PlatformModuleRuntimeContextService(
                moduleService,
                actionService,
                new StaticModuleDefinitionCatalog(List.of()),
                dynamicRecordService,
                null,
                null,
                allowAllPolicy()
        );
        PlatformRecordActionAvailabilityService service = new PlatformRecordActionAvailabilityService(
                runtimeContextService,
                dynamicRecordService,
                new net.ximatai.muyun.spring.web.TenantRequestScope(activeTenantVerifier),
                List.of(),
                List.of()
        );

        try (TenantContext.Scope ignored = TenantContext.use("tenant-a")) {
            assertThatThrownBy(() -> service.recordActions("sales.contract", "missing"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("dynamic record does not exist: missing");
        }
    }


    private PlatformModule module(String alias, String title, ModuleKind moduleKind) {
        PlatformModule module = new PlatformModule();
        module.setAlias(alias);
        module.setApplicationAlias(alias.substring(0, alias.indexOf('.')));
        module.setTitle(title);
        module.setModuleKind(moduleKind);
        module.setEntryType(ModuleEntryType.ROUTE);
        module.setEntryRoute("/iam/organizations");
        return module;
    }

    private interface ScopedModuleAbility extends CrudAbility<PlatformModule>, DataScopeAbility<PlatformModule> {
    }

    private interface ManagedModuleAbility extends PlatformManagedProtectionAbility<PlatformModule> {
    }

    private EntityDefinition entity(String alias, Set<EntityCapability> capabilities) {
        return new EntityDefinition(alias, alias, alias, List.of(FieldDefinition.titleField()), capabilities);
    }

    private PlatformModuleAction action(String moduleAlias, PlatformAction platformAction) {
        PlatformModuleAction action = new PlatformModuleAction();
        action.setModuleAlias(moduleAlias);
        action.setActionCode(platformAction.code());
        action.setPermissionActionCode(platformAction.permissionActionCode());
        action.setTitle(platformAction.title());
        action.setCategory(EntityActionCategory.STANDARD);
        action.setActionLevel(EntityActionLevel.valueOf(platformAction.level().name()));
        action.setAccessMode(EntityActionAccessMode.valueOf(platformAction.accessMode().name()));
        action.setActionAuth(platformAction.actionAuth());
        action.setDataAuth(platformAction.dataAuth());
        action.setDefaultGrantPolicy(platformAction.defaultGrantPolicy());
        action.setEnabled(Boolean.TRUE);
        return action;
    }

    private DynamicActionDescriptor dynamicAction(PlatformAction platformAction) {
        return new DynamicActionDescriptor(
                platformAction.code(),
                platformAction.title(),
                true,
                EntityActionLevel.valueOf(platformAction.level().name()),
                EntityActionCategory.STANDARD,
                EntityActionAccessMode.valueOf(platformAction.accessMode().name()),
                platformAction.actionAuth(),
                platformAction.dataAuth(),
                platformAction.defaultGrantPolicy(),
                platformAction.inheritActionCode(),
                false,
                null,
                EntityActionExecutorType.STANDARD,
                null
        );
    }

    private DynamicActionDescriptor dynamicAction(String code, EntityActionLevel level) {
        return new DynamicActionDescriptor(
                code,
                code,
                true,
                level,
                EntityActionCategory.CUSTOM,
                EntityActionAccessMode.AUTH_REQUIRED,
                true,
                true,
                null,
                null,
                false,
                null,
                EntityActionExecutorType.SERVICE,
                null
        );
    }

    private DynamicEntityDescriptor dynamicEntity(String entityAlias, String... capabilities) {
        return dynamicEntity(entityAlias, List.of(), capabilities);
    }

    private DynamicEntityDescriptor dynamicEntity(String entityAlias,
                                                  List<DynamicFieldDescriptor> fields,
                                                  String... capabilities) {
        return new DynamicEntityDescriptor(
                entityAlias,
                entityAlias,
                Set.of(capabilities),
                fields,
                List.of(),
                List.of(),
                List.of(),
                List.of()
        );
    }

    private DynamicReferenceDescriptor dynamicReference(String sourceEntityAlias, String sourceField) {
        return new DynamicReferenceDescriptor(
                sourceEntityAlias,
                sourceField,
                "base.product",
                "product",
                ReferenceCardinality.ONE,
                List.of()
        );
    }

    private PlatformUiSet uiSet(String id, String moduleAlias, String alias, PlatformUiSetType type) {
        PlatformUiSet uiSet = new PlatformUiSet();
        uiSet.setId(id);
        uiSet.setModuleAlias(moduleAlias);
        uiSet.setAlias(alias);
        uiSet.setTitle(alias);
        uiSet.setSetType(type);
        uiSet.setEnabled(Boolean.TRUE);
        return uiSet;
    }

    private PlatformUiConfig uiConfig(String id, String uiSetId, String title) {
        PlatformUiConfig config = new PlatformUiConfig();
        config.setId(id);
        config.setUiSetId(uiSetId);
        config.setTitle(title);
        config.setLayoutJson("{\"template\":\"LIST_DETAIL_CARD\",\"traits\":[]}");
        config.setClientType(PlatformUiClientType.WEB);
        config.setPublished(Boolean.TRUE);
        config.setEnabled(Boolean.TRUE);
        return config;
    }

    private PlatformResolvedUiField resolvedField(String uiConfigId,
                                                  String fieldId,
                                                  String relationAlias,
                                                  String fieldName,
                                                  String title,
                                                  String width,
                                                  String align) {
        return resolvedField(uiConfigId, fieldId, relationAlias, fieldName, title, width, align, null);
    }

    private PlatformResolvedUiField resolvedField(String uiConfigId,
                                                  String fieldId,
                                                  String relationAlias,
                                                  String fieldName,
                                                  String title,
                                                  String width,
                                                  String align,
                                                  String uiControlAlias) {
        return new PlatformResolvedUiField(
                uiConfigId,
                fieldId,
                relationAlias,
                "customer",
                fieldName,
                fieldName,
                title,
                "string",
                "STORED",
                uiControlAlias,
                true,
                false,
                false,
                null,
                null,
                width == null ? null : Integer.valueOf(width),
                align,
                null
        );
    }

    private ActionExecutionPolicyService allowAllPolicy() {
        return context -> {
        };
    }
}
