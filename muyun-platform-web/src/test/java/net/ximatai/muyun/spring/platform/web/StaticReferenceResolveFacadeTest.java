package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.CriteriaOperator;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.ability.TreeAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceOption;
import net.ximatai.muyun.spring.ability.reference.ReferencePlan;
import net.ximatai.muyun.spring.ability.reference.ReferenceTo;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;
import net.ximatai.muyun.spring.common.model.standard.StandardTitledEntity;
import net.ximatai.muyun.spring.common.model.capability.TreeCapable;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordService;
import net.ximatai.muyun.spring.platform.metadata.FieldSpec;
import net.ximatai.muyun.spring.platform.metadata.FieldSpecService;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControl;
import net.ximatai.muyun.spring.platform.metadata.FieldUiControlService;
import net.ximatai.muyun.spring.platform.reference.StaticAbilityCatalog;
import net.ximatai.muyun.spring.web.WebReferenceResolveMode;
import net.ximatai.muyun.spring.web.WebReferenceResolveRequest;
import net.ximatai.muyun.spring.web.WebReferenceSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaticReferenceResolveFacadeTest {
    @Test
    void shouldDeliverExplicitSelectionProjectionsWithoutWritingTheSourceRecord() {
        @SuppressWarnings("unchecked") CrudAbility<SelectionOrder> source = mock(CrudAbility.class);
        doReturn(SelectionOrder.class).when(source).modelClass();
        doReturn("sales.selection_order").when(source).getModuleAlias();
        @SuppressWarnings("unchecked") ReferenceAbility<Customer> target = mock(ReferenceAbility.class);
        doReturn(Customer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        when(target.referenceOptions(any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(new ReferenceOption("customer-1", "星云科技")), 1,
                        PageRequest.of(1, 20)));
        when(target.projections(List.of("customer-1"), List.of("status")))
                .thenReturn(Map.of("customer-1", Map.of("status", "ACTIVE")));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.selection_order", "订单")
                .modelClass(SelectionOrder.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(source, target)));

        var response = facade.resolve("sales.selection_order", "customerId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true, null, null, null, null, null));

        assertThat(response.options()).singleElement().satisfies(item ->
                assertThat(item.projections()).containsEntry("status", "ACTIVE"));
        verify(target).projections(List.of("customer-1"), List.of("status"));
    }

    @Test
    void shouldDeliverExplicitMultiHopSelectionProjection() {
        @SuppressWarnings("unchecked") CrudAbility<MultiHopSelectionOrder> source = mock(CrudAbility.class);
        doReturn(MultiHopSelectionOrder.class).when(source).modelClass();
        doReturn("sales.multi_hop_selection_order").when(source).getModuleAlias();
        @SuppressWarnings("unchecked") ReferenceAbility<SelectionCustomer> customer = mock(ReferenceAbility.class);
        doReturn(SelectionCustomer.class).when(customer).modelClass();
        doReturn("crm.customer").when(customer).getModuleAlias();
        when(customer.referenceOptions(any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(new ReferenceOption("customer-1", "星云科技")), 1,
                        PageRequest.of(1, 20)));
        when(customer.projections(List.of("customer-1"), List.of("organizationId")))
                .thenReturn(Map.of("customer-1", Map.of("organizationId", "organization-1")));
        @SuppressWarnings("unchecked") ReferenceAbility<SelectionOrganization> organization = mock(ReferenceAbility.class);
        doReturn(SelectionOrganization.class).when(organization).modelClass();
        doReturn("crm.organization").when(organization).getModuleAlias();
        when(organization.projections(List.of("organization-1"), List.of("regionCode")))
                .thenReturn(Map.of("organization-1", Map.of("regionCode", "CN-31")));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.multi_hop_selection_order", "订单")
                .modelClass(MultiHopSelectionOrder.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)),
                new StaticAbilityCatalog(List.of(source, customer, organization)));

        var response = facade.resolve("sales.multi_hop_selection_order", "customerId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true, null, null, null, null, null));

        assertThat(response.options()).singleElement().satisfies(item ->
                assertThat(item.projections()).containsEntry("organizationId.regionCode", "CN-31"));
        verify(customer).projections(List.of("customer-1"), List.of("organizationId"));
        verify(organization).projections(List.of("organization-1"), List.of("regionCode"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = WebReferenceResolveMode.class, names = {"QUERY", "TRANSLATE"})
    void shouldDistinguishSameTitleCandidatesThroughDeclaredRelatedContext(WebReferenceResolveMode mode) {
        @SuppressWarnings("unchecked") CrudAbility<ContextOrder> source = mock(CrudAbility.class);
        doReturn(ContextOrder.class).when(source).modelClass();
        doReturn("sales.context_order").when(source).getModuleAlias();
        @SuppressWarnings("unchecked") ReferenceAbility<SelectionCustomer> customer = mock(ReferenceAbility.class);
        doReturn(SelectionCustomer.class).when(customer).modelClass();
        doReturn("crm.customer").when(customer).getModuleAlias();
        when(customer.referenceOptions(any(), any(PageRequest.class))).thenReturn(PageResult.of(List.of(
                new ReferenceOption("customer-1", "客户"), new ReferenceOption("customer-2", "客户")), 2, PageRequest.of(1, 20)));
        when(customer.projections(List.of("customer-1", "customer-2"), List.of("organizationId")))
                .thenReturn(Map.of("customer-1", Map.of("organizationId", "org-1"),
                        "customer-2", Map.of("organizationId", "org-2")));
        @SuppressWarnings("unchecked") ReferenceAbility<SelectionOrganization> organization = mock(ReferenceAbility.class);
        doReturn(SelectionOrganization.class).when(organization).modelClass();
        doReturn("crm.organization").when(organization).getModuleAlias();
        when(organization.projections(List.of("org-1", "org-2"), List.of("title")))
                .thenReturn(Map.of("org-1", Map.of("title", "南店"), "org-2", Map.of("title", "北店")));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.context_order", "订单")
                .modelClass(ContextOrder.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(source, customer, organization)));
        var response = facade.resolve("sales.context_order", "customerId", new WebReferenceResolveRequest(
                mode, null, "客户", List.of("customer-1", "customer-2"), List.of(), null,
                new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), false, null, null, null, null, null));
        var items = mode == WebReferenceResolveMode.QUERY ? response.options()
                : response.results().stream().map(result -> result.item()).toList();
        assertThat(items).extracting(item -> item.title()).containsExactly("客户", "客户");
        assertThat(items).extracting(item -> item.subtitle()).containsExactly("南店", "北店");
        assertThat(items).allSatisfy(item -> assertThat(item.projections()).isEmpty());
        verify(organization).projections(List.of("org-1", "org-2"), List.of("title"));
        when(customer.projections(List.of("customer-1", "customer-2"), List.of("organizationId")))
                .thenThrow(new net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException("context denied"));
        var withoutContext = facade.resolve("sales.context_order", "customerId", WebReferenceResolveRequest.empty());
        assertThat(withoutContext.options()).extracting(item -> item.title()).containsExactly("客户", "客户");
        assertThat(withoutContext.options()).allSatisfy(item -> assertThat(item.subtitle()).isNull());
        when(customer.referenceOptions(any(), any(PageRequest.class)))
                .thenThrow(new net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException("candidate denied"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> facade.resolve("sales.context_order", "customerId", WebReferenceResolveRequest.empty()))
                .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = WebReferenceResolveMode.class, names = {"TREE", "TREE_CHILDREN"})
    void shouldOmitDisabledSelectionProjectionsWhileRetainingTreeContext(WebReferenceResolveMode mode) {
        @SuppressWarnings("unchecked") ReferenceAbility<TreeCustomer> target = mock(ReferenceAbility.class,
                withSettings().extraInterfaces(TreeAbility.class));
        doReturn(TreeCustomer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        TreeCustomer customer = new TreeCustomer();
        customer.setId("one");
        customer.setTitle("客户");
        when(target.list(any(), any(PageRequest.class))).thenReturn(List.of(customer));
        when(target.referenceLabelForOutput(customer, null)).thenReturn("客户");
        when(target.referenceOptions(any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(new ReferenceOption("one", "客户")), 1, PageRequest.of(1, 20)));
        when(target.projections(List.of("one"), List.of("title"))).thenReturn(Map.of("one", Map.of("title", "北店")));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.tree_context", "订单")
                .modelClass(TreeContextOrder.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(target)));
        var response = facade.resolve("sales.tree_context", "customerId", new WebReferenceResolveRequest(
                mode, null, null, List.of(), List.of(), null, null, false, null, null, null, null, null));
        var items = mode == WebReferenceResolveMode.TREE ? response.tree().stream().map(node -> node.record()).toList()
                : response.options();
        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item.subtitle()).isEqualTo("北店");
            assertThat(item.projections()).isEmpty();
        });
        verify(target, never()).projections(any(), eq(List.of("sortOrder")));
    }

    @Test
    void shouldHonorServiceDeclaredProtectionForCandidateContext() {
        @SuppressWarnings("unchecked") ReferenceAbility<Customer> target = mock(ReferenceAbility.class,
                withSettings().extraInterfaces(net.ximatai.muyun.spring.ability.security.FieldProtectionAbility.class));
        doReturn(Customer.class).when(target).modelClass();
        @SuppressWarnings("unchecked") net.ximatai.muyun.spring.ability.security.ProtectedFieldAccessor<Customer> accessor =
                mock(net.ximatai.muyun.spring.ability.security.ProtectedFieldAccessor.class);
        when(accessor.fieldName()).thenReturn("title");
        doReturn(new net.ximatai.muyun.spring.ability.security.FieldProtectionPlan<>(List.of(accessor)))
                .when((net.ximatai.muyun.spring.ability.security.FieldProtectionAbility<?>) target).fieldProtectionPlan();
        org.mockito.Mockito.doCallRealMethod().when(target).isReferenceFieldProtected(any());
        assertThat(target.isReferenceFieldProtected("title")).isTrue();
        assertThat(target.isReferenceFieldProtected("unprotected")).isFalse();
        var referenceTarget = net.ximatai.muyun.spring.ability.reference.ReferenceTarget.of("crm", "customer");
        assertThat(net.ximatai.muyun.spring.ability.reference.ReferenceCandidateSubtitleReader.read(referenceTarget,
                List.of("one"), new net.ximatai.muyun.spring.ability.reference.ReferenceSelectionProjection("title"),
                key -> java.util.Optional.of(target))).isEmpty();
        verify(target, never()).projections(any(), any());
    }

    @Test
    void shouldPreserveNullableSelectionProjectionValuesInBothResponseAdapters() {
        Map<String, Object> projections = new LinkedHashMap<>();
        projections.put("organizationId.title", null);
        var web = new net.ximatai.muyun.spring.web.WebReferenceResolveItem("one", "客户", null, projections, null);
        var dynamic = new net.ximatai.muyun.spring.dynamic.runtime.DynamicReferenceResolveItem("one", "客户", null, projections, null);
        projections.clear();
        assertThat(web.projections()).containsEntry("organizationId.title", null);
        assertThat(dynamic.projections()).containsEntry("organizationId.title", null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> web.projections().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> dynamic.projections().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void shouldKeepNullBusinessValuesInReferenceResolveFormContext() {
        Map<String, Object> formValues = new LinkedHashMap<>();
        formValues.put("mobile", null);
        formValues.put("employeeNo", "E-001");
        WebReferenceResolveRequest request = new WebReferenceResolveRequest(
                WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                null, true, formValues, null, null, null, null);

        assertThat(request.formValues()).containsEntry("mobile", null).containsEntry("employeeNo", "E-001");
    }

    @Test
    void shouldResolveStaticCandidatesAndTranslationsThroughReferenceAbility() {
        @SuppressWarnings("unchecked") CrudAbility<Order> source = mock(CrudAbility.class);
        doReturn(Order.class).when(source).modelClass();
        when(source.getModuleAlias()).thenReturn("sales.order");
        @SuppressWarnings("unchecked") ReferenceAbility<Customer> target = mock(ReferenceAbility.class);
        doReturn(Customer.class).when(target).modelClass();
        when(target.getModuleAlias()).thenReturn("crm.customer");
        when(target.referenceOptions(any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(new ReferenceOption("customer-1", "星云科技")), 1,
                        PageRequest.of(1, 20)));

        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(Order.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(source, target)));

        var query = facade.resolve("sales.order", "customerId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.QUERY, null, "星云", List.of(), List.of(), null,
                new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true, null, null, null, null, null));
        var translation = facade.resolve("sales.order", "customerId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.TRANSLATE, null, null, List.of("customer-1"), List.of(), null,
                null, true, null, null, null, null, null));

        assertThat(query.options()).extracting(item -> item.title()).containsExactly("星云科技");
        assertThat(translation.results()).singleElement().extracting(result -> result.item().title())
                .isEqualTo("星云科技");
        ArgumentCaptor<Criteria> criteria = ArgumentCaptor.forClass(Criteria.class);
        ArgumentCaptor<PageRequest> page = ArgumentCaptor.forClass(PageRequest.class);
        verify(target, org.mockito.Mockito.times(2)).referenceOptions(criteria.capture(), page.capture());
        assertThat(criteria.getAllValues().getFirst().getClauses()).singleElement().satisfies(clause -> {
            assertThat(clause.getField()).isEqualTo("title");
            assertThat(clause.getOperator()).isEqualTo(CriteriaOperator.LIKE_IGNORE_CASE);
            assertThat(clause.getValues()).containsExactly("%星云%");
        });
        assertThat(page.getAllValues().getFirst().getOffset()).isZero();
        assertThat(page.getAllValues().getFirst().getLimit()).isEqualTo(20);
        assertThat(criteria.getAllValues().get(1).getClauses()).singleElement().satisfies(clause -> {
            assertThat(clause.getField()).isEqualTo("id");
            assertThat(clause.getOperator()).isEqualTo(CriteriaOperator.IN);
            assertThat(clause.getValues()).containsExactly("customer-1");
        });
    }

    @Test
    void shouldResolveADynamicReferenceTargetThroughTheScopedDynamicService() {
        @SuppressWarnings("unchecked") CrudAbility<Order> source = mock(CrudAbility.class);
        doReturn(Order.class).when(source).modelClass();
        when(source.getModuleAlias()).thenReturn("sales.order");
        DynamicRecordService dynamicRecords = mock(DynamicRecordService.class);
        when(dynamicRecords.mainEntityAlias("crm")).thenReturn("customer");
        when(dynamicRecords.referenceOptions(eq("crm"), eq("customer"), any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(new ReferenceOption("customer-1", "星云科技")), 1,
                        PageRequest.of(1, 50)));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(Order.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(source)), dynamicRecords);

        var response = facade.resolve("sales.order", "customerId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                new net.ximatai.muyun.spring.web.WebPageRequest(1, 50), true, null, null, null, null, null));

        assertThat(response.options()).extracting(item -> item.title()).containsExactly("星云科技");
        verify(dynamicRecords).referenceOptions(eq("crm"), eq("customer"), any(), any(PageRequest.class));
    }

    @Test
    void shouldResolveStaticSourceToDynamicMultiHopSelectionProjectionThroughTheUnifiedTargetResolver() {
        @SuppressWarnings("unchecked") CrudAbility<MultiHopSelectionOrder> source = mock(CrudAbility.class);
        doReturn(MultiHopSelectionOrder.class).when(source).modelClass();
        doReturn("sales.multi_hop_selection_order").when(source).getModuleAlias();
        DynamicRecordService dynamicRecords = mock(DynamicRecordService.class);
        when(dynamicRecords.referenceOptions(eq("crm"), eq("customer"), any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(new ReferenceOption("customer-1", "星云科技")), 1,
                        PageRequest.of(1, 20)));
        @SuppressWarnings("unchecked") ReferenceAbility<?> customer = mock(ReferenceAbility.class);
        when(customer.projections(List.of("customer-1"), List.of("organizationId")))
                .thenReturn(Map.of("customer-1", Map.of("organizationId", "organization-1")));
        @SuppressWarnings("unchecked") ReferenceAbility<?> organization = mock(ReferenceAbility.class);
        when(organization.projections(List.of("organization-1"), List.of("regionCode")))
                .thenReturn(Map.of("organization-1", Map.of("regionCode", "CN-31")));
        net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.configureReferenceTargetResolver(
                new net.ximatai.muyun.spring.ability.reference.ReferenceTargetResolver() {
                    @Override
                    public java.util.Optional<ReferenceAbility<?>> resolve(net.ximatai.muyun.spring.ability.reference.ReferenceTarget target) {
                        return switch (target.qualifiedName()) {
                            case "crm.customer" -> java.util.Optional.of(customer);
                            case "crm.organization" -> java.util.Optional.of(organization);
                            default -> java.util.Optional.empty();
                        };
                    }

                    @Override
                    public java.util.Optional<net.ximatai.muyun.spring.ability.reference.ReferencePlan> referencePlan(
                            net.ximatai.muyun.spring.ability.reference.ReferenceTarget target, String sourceField) {
                        return "crm.customer".equals(target.qualifiedName()) && "organizationId".equals(sourceField)
                                ? java.util.Optional.of(net.ximatai.muyun.spring.ability.reference.ReferencePlan.of(
                                        "organizationId", net.ximatai.muyun.spring.ability.reference.ReferenceTarget.of("crm", "organization"),
                                        net.ximatai.muyun.spring.ability.reference.ReferenceCardinality.ONE))
                                : java.util.Optional.empty();
                    }
                });
        try {
            StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.multi_hop_selection_order", "订单")
                    .modelClass(MultiHopSelectionOrder.class).build();
            StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                    new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(source)), dynamicRecords);

            var response = facade.resolve("sales.multi_hop_selection_order", "customerId", new WebReferenceResolveRequest(
                    WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                    new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true, null, null, null, null, null));

            assertThat(response.options()).singleElement().satisfies(item ->
                    assertThat(item.projections()).containsEntry("organizationId.regionCode", "CN-31"));
        } finally {
            net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.resetReferenceTargetResolver();
        }
    }

    @Test
    void shouldResolveCandidatesInTheEditedRecordTenantEvenForASystemOperator() {
        @SuppressWarnings("unchecked") CrudAbility<Order> source = mock(CrudAbility.class);
        doReturn(Order.class).when(source).modelClass();
        doReturn("sales.order").when(source).getModuleAlias();
        Order order = new Order();
        order.setId("order-1");
        order.setTenantId("tenant-a");
        when(source.select("order-1")).thenReturn(order);
        @SuppressWarnings("unchecked") ReferenceAbility<Customer> target = mock(ReferenceAbility.class);
        doReturn(Customer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        AtomicReference<String> observedTenant = new AtomicReference<>();
        when(target.referenceOptions(any(), any(PageRequest.class))).thenAnswer(ignored -> {
            observedTenant.set(TenantContext.currentTenantId().orElse(null));
            return PageResult.of(List.of(), 0, PageRequest.of(1, 20));
        });
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(Order.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(source, target)));

        try (TenantContext.Scope ignored = TenantContext.system("system operator reference picker")) {
            facade.resolve("sales.order", "customerId", new WebReferenceResolveRequest(
                    WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                    new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true,
                    Map.of("tenantId", "tenant-b"), new WebReferenceSource("order-1"), null, null, null, null));
        }

        assertThat(observedTenant).hasValue("tenant-a");
    }

    @Test
    void shouldResolvePersistedGlobalFieldUiControlReferenceForQueryAndTranslation() {
        @SuppressWarnings("unchecked") CrudAbility<FieldUiControl> source = mock(CrudAbility.class);
        doReturn(FieldUiControl.class).when(source).modelClass();
        doReturn(FieldUiControlService.MODULE_ALIAS).when(source).getModuleAlias();
        FieldUiControl textControl = new FieldUiControl();
        textControl.setId("text");
        when(source.select("text")).thenReturn(textControl);
        @SuppressWarnings("unchecked") ReferenceAbility<FieldSpec> target = mock(ReferenceAbility.class);
        doReturn(FieldSpec.class).when(target).modelClass();
        doReturn(FieldSpecService.MODULE_ALIAS).when(target).getModuleAlias();
        when(target.referenceOptions(any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(new ReferenceOption("string", "文本")), 1,
                        PageRequest.of(1, 20)));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("platform", FieldUiControlService.MODULE_ALIAS,
                        "字段 UI 控件")
                .modelClass(FieldUiControl.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(source, target)));
        WebReferenceSource persistedTextControl = new WebReferenceSource("text");

        var query = facade.resolve(FieldUiControlService.MODULE_ALIAS, "defaultFieldSpecAlias",
                new WebReferenceResolveRequest(WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                        new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true,
                        Map.of(), persistedTextControl, null, null, null, null));
        var translation = facade.resolve(FieldUiControlService.MODULE_ALIAS, "defaultFieldSpecAlias",
                new WebReferenceResolveRequest(WebReferenceResolveMode.TRANSLATE, null, null, List.of("string"), List.of(),
                        null, null, true, Map.of(), persistedTextControl, null, null, null, null));

        assertThat(query.options()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo("string");
            assertThat(item.title()).isEqualTo("文本");
        });
        assertThat(translation.results()).singleElement().satisfies(result -> {
            assertThat(result.item().id()).isEqualTo("string");
            assertThat(result.item().title()).isEqualTo("文本");
        });
        verify(source, never()).select("text");
    }

    @Test
    void shouldReadPersistedReferenceSourceThroughTheReferenceDataScope() {
        @SuppressWarnings("unchecked") CrudAbility<Order> source = mock(CrudAbility.class,
                withSettings().extraInterfaces(DataScopeAbility.class));
        @SuppressWarnings("unchecked") DataScopeAbility<Order> scopedSource = (DataScopeAbility<Order>) source;
        doReturn(Order.class).when(source).modelClass();
        doReturn("sales.order").when(source).getModuleAlias();
        Order order = new Order();
        order.setId("order-1");
        order.setTenantId("tenant-a");
        when(scopedSource.selectForAction(PlatformAction.REFERENCE, "order-1")).thenReturn(order);
        @SuppressWarnings("unchecked") ReferenceAbility<Customer> target = mock(ReferenceAbility.class);
        doReturn(Customer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        when(target.referenceOptions(any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(), 0, PageRequest.of(1, 20)));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(Order.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(source, target)));

        facade.resolve("sales.order", "customerId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true,
                Map.of(), new WebReferenceSource("order-1"), null, null, null, null));

        verify(scopedSource).selectForAction(PlatformAction.REFERENCE, "order-1");
        verify(source, never()).selectActiveRaw("order-1");
    }

    @Test
    void shouldResolveTreeCandidatesInTheEditedRecordTenant() {
        @SuppressWarnings("unchecked") CrudAbility<Order> source = mock(CrudAbility.class);
        doReturn(Order.class).when(source).modelClass();
        doReturn("sales.order").when(source).getModuleAlias();
        Order order = new Order();
        order.setId("order-1");
        order.setTenantId("tenant-a");
        when(source.select("order-1")).thenReturn(order);
        @SuppressWarnings("unchecked") ReferenceAbility<TreeCustomer> target = mock(ReferenceAbility.class,
                withSettings().extraInterfaces(TreeAbility.class));
        doReturn(TreeCustomer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        TreeCustomer customer = new TreeCustomer();
        customer.setId("customer-1");
        customer.setTitle("星云科技");
        AtomicReference<String> observedTenant = new AtomicReference<>();
        when(target.list(any(), any(PageRequest.class))).thenAnswer(ignored -> {
            observedTenant.set(TenantContext.currentTenantId().orElse(null));
            return List.of(customer);
        });
        when(target.referenceLabelForOutput(customer, null)).thenReturn("星**技");
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(Order.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(source, target)));

        try (TenantContext.Scope ignored = TenantContext.system("system operator reference picker")) {
            var response = facade.resolve("sales.order", "customerId", new WebReferenceResolveRequest(
                    WebReferenceResolveMode.TREE, null, null, List.of(), List.of(), null,
                    null, true, Map.of(), new WebReferenceSource("order-1"), null, null, null, null));
            assertThat(response.tree()).singleElement().extracting(node -> node.record().title())
                    .isEqualTo("星**技");
        }

        assertThat(observedTenant).hasValue("tenant-a");
    }

    @Test
    void shouldDeliverStaticTreeTargetForAMetadataDrivenSource() {
        @SuppressWarnings("unchecked") ReferenceAbility<TreeCustomer> target = mock(ReferenceAbility.class,
                withSettings().extraInterfaces(TreeAbility.class));
        doReturn(TreeCustomer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        TreeCustomer root = new TreeCustomer();
        root.setId("customer-1");
        root.setTitle("星云科技");
        when(target.list(any(), any(PageRequest.class))).thenReturn(List.of(root));
        when(target.referenceLabelForOutput(root, null)).thenReturn("星云科技");
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of()), new StaticAbilityCatalog(List.of(target)));

        var response = facade.resolveTargetTree(
                net.ximatai.muyun.spring.ability.reference.ReferenceTarget.of("crm", "customer"), Criteria.of());

        assertThat(response.tree()).singleElement().extracting(node -> node.record().title()).isEqualTo("星云科技");
        when(target.referenceLabelForOutput(root, "code")).thenReturn("C***1");
        var labeled = facade.resolveTargetTree(
                net.ximatai.muyun.spring.ability.reference.ReferenceTarget.of("crm", "customer"), Criteria.of(), "code");
        assertThat(labeled.tree()).singleElement().extracting(node -> node.record().title()).isEqualTo("C***1");
        verify(target, org.mockito.Mockito.times(2)).list(any(), any(PageRequest.class));
    }

    @Test
    void shouldApplyCandidateDependencyToQueryAndValueTranslation() {
        @SuppressWarnings("unchecked") ReferenceAbility<Customer> target = mock(ReferenceAbility.class);
        doReturn(Customer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        when(target.referenceOptions(any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(new ReferenceOption("department-a", "研发部")), 1,
                        PageRequest.of(1, 20)));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(DependentOrder.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(target)));

        facade.resolve("sales.order", "departmentId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true,
                Map.of("organizationId", "organization-a"), null, null, null, null));
        facade.resolve("sales.order", "departmentId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.TRANSLATE, null, null, List.of("department-a"), List.of(), null,
                null, true, Map.of("organizationId", "organization-a"), null, null, null, null));

        ArgumentCaptor<Criteria> criteria = ArgumentCaptor.forClass(Criteria.class);
        verify(target, org.mockito.Mockito.times(2)).referenceOptions(criteria.capture(), any(PageRequest.class));
        assertThat(criteria.getAllValues()).allSatisfy(value -> assertThat(value.getClauses())
                .anySatisfy(clause -> {
                    assertThat(clause.getField()).isEqualTo("organizationId");
                    assertThat(clause.getOperator()).isEqualTo(CriteriaOperator.EQ);
                    assertThat(clause.getValues()).containsExactly("organization-a");
                }));
    }

    @Test
    void shouldReturnNoTreeCandidatesWhenARequiredDependencyIsMissing() {
        @SuppressWarnings("unchecked") ReferenceAbility<TreeCustomer> target = mock(ReferenceAbility.class,
                withSettings().extraInterfaces(TreeAbility.class));
        doReturn(TreeCustomer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(DependentTreeOrder.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(target)));

        var response = facade.resolve("sales.order", "departmentId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.TREE, null, null, List.of(), List.of(), null,
                null, true, Map.of(), null, null, null, null));

        assertThat(response.tree()).isEmpty();
        verify(target).list(any(), any(PageRequest.class));
    }

    @Test
    void shouldPageTreeChildrenInsideTheSourceFieldCandidateAndReferenceRange() {
        @SuppressWarnings("unchecked") ReferenceAbility<TreeCustomer> target = mock(ReferenceAbility.class,
                withSettings().extraInterfaces(TreeAbility.class, DataScopeAbility.class));
        doReturn(TreeCustomer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        when(target.referenceOptions(any(ReferencePlan.class), any(Criteria.class), any(PageRequest.class)))
                .thenReturn(
                        PageResult.of(List.of(new ReferenceOption("department-parent", "研发中心")), 1,
                                PageRequest.of(1, 1)),
                        PageResult.of(List.of(
                                        new ReferenceOption("department-child", "平台研发部"),
                                        new ReferenceOption("department-sibling", "产品研发部")), 73,
                                PageRequest.of(2, 10)),
                        PageResult.of(List.of(new ReferenceOption("department-nested", "基础平台组")), 1,
                                PageRequest.of(1, 1)),
                        PageResult.of(List.of(), 0, PageRequest.of(1, 1)));
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(DependentTreeOrder.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(target)));

        var response = facade.resolve("sales.order", "departmentId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.TREE_CHILDREN, null, null, List.of(), List.of(), null,
                new net.ximatai.muyun.spring.web.WebPageRequest(2, 10), true,
                Map.of("organizationId", "organization-a"), null, null, null, null, null, "department-parent"));

        assertThat(response.mode()).isEqualTo(WebReferenceResolveMode.TREE_CHILDREN);
        assertThat(response.options()).extracting(item -> item.id())
                .containsExactly("department-child", "department-sibling");
        assertThat(response.options()).extracting(item -> item.hasChildren())
                .containsExactly(true, false);
        assertThat(response.offset()).isEqualTo(10);
        assertThat(response.limit()).isEqualTo(10);
        assertThat(response.total()).isEqualTo(73);

        ArgumentCaptor<Criteria> criteria = ArgumentCaptor.forClass(Criteria.class);
        ArgumentCaptor<PageRequest> page = ArgumentCaptor.forClass(PageRequest.class);
        verify(target, org.mockito.Mockito.times(4)).referenceOptions(any(ReferencePlan.class), criteria.capture(), page.capture());
        assertThat(criteria.getAllValues()).allSatisfy(value -> assertThat(value.getClauses())
                .anySatisfy(clause -> {
                    assertThat(clause.getField()).isEqualTo("organizationId");
                    assertThat(clause.getOperator()).isEqualTo(CriteriaOperator.EQ);
                    assertThat(clause.getValues()).containsExactly("organization-a");
                }));
        assertThat(criteria.getAllValues().getFirst().getClauses()).anySatisfy(clause -> {
            assertThat(clause.getField()).isEqualTo("id");
            assertThat(clause.getOperator()).isEqualTo(CriteriaOperator.EQ);
            assertThat(clause.getValues()).containsExactly("department-parent");
        });
        assertThat(criteria.getAllValues().get(1).getClauses()).anySatisfy(clause -> {
            assertThat(clause.getField()).isEqualTo("parentId");
            assertThat(clause.getOperator()).isEqualTo(CriteriaOperator.EQ);
            assertThat(clause.getValues()).containsExactly("department-parent");
        });
        assertThat(page.getAllValues()).extracting(PageRequest::getLimit).containsExactly(1, 10, 1, 1);

        assertThat(criteria.getAllValues().get(2).getClauses()).anySatisfy(clause -> {
            assertThat(clause.getField()).isEqualTo("organizationId");
            assertThat(clause.getOperator()).isEqualTo(CriteriaOperator.EQ);
            assertThat(clause.getValues()).containsExactly("organization-a");
        });
        assertThat(criteria.getAllValues().get(2).getClauses()).anySatisfy(clause -> {
            assertThat(clause.getField()).isEqualTo("parentId");
            assertThat(clause.getOperator()).isEqualTo(CriteriaOperator.EQ);
            assertThat(clause.getValues()).containsExactly("department-child");
        });
        assertThat(criteria.getAllValues().get(3).getClauses()).anySatisfy(clause -> {
            assertThat(clause.getField()).isEqualTo("parentId");
            assertThat(clause.getOperator()).isEqualTo(CriteriaOperator.EQ);
            assertThat(clause.getValues()).containsExactly("department-sibling");
        });
        verify((DataScopeAbility<?>) target, never()).listForAction(
                eq(PlatformAction.REFERENCE), any(Criteria.class), any(PageRequest.class));
    }

    @Test
    void shouldNotTreatFormTenantAsReferenceScopeWithoutAnExplicitPersistedSource() {
        @SuppressWarnings("unchecked") ReferenceAbility<Customer> target = mock(ReferenceAbility.class);
        doReturn(Customer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        AtomicReference<String> observedTenant = new AtomicReference<>();
        when(target.referenceOptions(any(), any(PageRequest.class))).thenAnswer(ignored -> {
            observedTenant.set(TenantContext.currentTenantId().orElse(null));
            return PageResult.of(List.of(), 0, PageRequest.of(1, 20));
        });
        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(Order.class).build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(target)));

        try (TenantContext.Scope ignored = TenantContext.system("system operator reference picker")) {
            facade.resolve("sales.order", "customerId", new WebReferenceResolveRequest(
                    WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                    new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true,
                    Map.of("tenantId", "tenant-b"), null, null, null, null));
        }

        assertThat(observedTenant.get()).isNull();
    }

    @Test
    void shouldResolveAReferenceDeclaredByAnAggregateChildModel() {
        @SuppressWarnings("unchecked") ReferenceAbility<Customer> target = mock(ReferenceAbility.class);
        doReturn(Customer.class).when(target).modelClass();
        doReturn("crm.customer").when(target).getModuleAlias();
        when(target.referenceOptions(any(), any(PageRequest.class)))
                .thenReturn(PageResult.of(List.of(new ReferenceOption("customer-1", "星云科技")), 1,
                        PageRequest.of(1, 20)));

        StaticModuleDefinition definition = StaticModuleDefinition.builder("sales", "sales.order", "订单")
                .modelClass(Order.class)
                .entityModelClasses(Map.of("lines", OrderLine.class))
                .build();
        StaticReferenceResolveFacade facade = new StaticReferenceResolveFacade(
                new StaticModuleDefinitionCatalog(List.of(definition)), new StaticAbilityCatalog(List.of(target)));

        var response = facade.resolve("sales.order", "customerId", new WebReferenceResolveRequest(
                WebReferenceResolveMode.QUERY, null, null, List.of(), List.of(), null,
                new net.ximatai.muyun.spring.web.WebPageRequest(1, 20), true, null, null, null, null, null));

        assertThat(response.options()).extracting(item -> item.title()).containsExactly("星云科技");
    }

    private static final class Order extends StandardEntity {
        @ReferenceTo(moduleAlias = "crm", entityAlias = "customer")
        private String customerId;
    }

    private static final class SelectionOrder extends StandardEntity {
        @ReferenceTo(moduleAlias = "crm", entityAlias = "customer", selectionProjections = "status")
        private String customerId;
    }

    private static final class MultiHopSelectionOrder extends StandardEntity {
        @ReferenceTo(moduleAlias = "crm", entityAlias = "customer", selectionProjections = "organizationId.regionCode")
        private String customerId;
    }

    private static final class TreeContextOrder extends StandardEntity {
        @ReferenceTo(moduleAlias = "crm", entityAlias = "customer", selectionProjections = "sortOrder",
                candidateSubtitleProjection = "title")
        private String customerId;
    }

    private static final class ContextOrder extends StandardEntity {
        @ReferenceTo(moduleAlias = "crm", entityAlias = "customer", candidateSubtitleProjection = "organizationId.title")
        private String customerId;
    }

    private static final class SelectionCustomer extends StandardTitledEntity {
        @ReferenceTo(moduleAlias = "crm", entityAlias = "organization")
        private String organizationId;
    }

    private static final class SelectionOrganization extends StandardTitledEntity {
        private String regionCode;
    }

    private static final class Customer extends StandardTitledEntity {
    }

    private static final class DependentOrder extends StandardEntity {
        @ReferenceTo(moduleAlias = "crm", entityAlias = "customer",
                candidateBindings = @net.ximatai.muyun.spring.ability.reference.ReferenceCandidateBinding(
                        sourceField = "organizationId", targetField = "organizationId"))
        private String departmentId;
    }

    private static final class DependentTreeOrder extends StandardEntity {
        @ReferenceTo(moduleAlias = "crm", entityAlias = "customer",
                candidateBindings = @net.ximatai.muyun.spring.ability.reference.ReferenceCandidateBinding(
                        sourceField = "organizationId", targetField = "organizationId"))
        private String departmentId;
    }

    private static final class TreeCustomer extends StandardTitledEntity implements TreeCapable {
        private String parentId = TreeAbility.ROOT_ID;
        private Integer sortOrder;

        @Override public String getParentId() { return parentId; }
        @Override public void setParentId(String parentId) { this.parentId = parentId; }
        @Override public Integer getSortOrder() { return sortOrder; }
        @Override public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    }

    private static final class OrderLine extends StandardEntity {
        @ReferenceTo(moduleAlias = "crm", entityAlias = "customer")
        private String customerId;
    }
}
