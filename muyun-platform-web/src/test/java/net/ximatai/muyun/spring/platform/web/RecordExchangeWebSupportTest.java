package net.ximatai.muyun.spring.platform.web;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import net.ximatai.muyun.database.core.orm.*;
import net.ximatai.muyun.spring.common.model.capability.SortCapable;
import org.springframework.aop.framework.ProxyFactory;

import net.ximatai.muyun.spring.ability.*;
import net.ximatai.muyun.spring.ability.child.*;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.i18n.TextResolver;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;
import net.ximatai.muyun.spring.common.option.OptionSourceRegistry;
import net.ximatai.muyun.spring.common.platform.*;
import net.ximatai.muyun.spring.dynamic.metadata.*;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicEntityOperations;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordService;
import net.ximatai.muyun.spring.platform.content.BusinessContentQueryService;
import net.ximatai.muyun.spring.platform.exchange.*;
import net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationDescriptor;
import net.ximatai.muyun.spring.web.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.util.*;

class RecordExchangeWebSupportTest {
    @Test
    void matchingKeyFactsIncludeSingleFieldTenantUniqueDeclarations() {
        for (boolean unique : List.of(false, true)) {
            var fixture = new Fixture(true, false, unique);
            fixture.support.template(fixture.web, new RecordExchangeService.Export("DATA", "en", "UTC"));
            var captured = org.mockito.ArgumentCaptor.forClass(RecordExchangeAccess.class);
            verify(fixture.exchange).template(captured.capture(), any());
            assertThat(captured.getValue().definition().main().field("title").matchingKey()).isEqualTo(unique);
        }
    }

    @Test
    void queryExportUsesStableIdentitiesFromNonemptyPublishedStaticProjections() {
        var fixture = new Fixture(true);
        when(fixture.actions.resolveActionCode("test.exchange", "query", Set.of()))
                .thenReturn(
                        ActionExecutionContext.ofPlatformAction(
                                "test.exchange", PlatformAction.QUERY, Set.of(), Optional.empty()));
        when(fixture.web.query(any()))
                .thenReturn(
                        WebPageResponse.fromList(
                                List.of(Map.of("id", "static-id", "title", "Published title"))));
        fixture.support.export(
                fixture.web,
                new RecordExchangeWebSupport.ExportRequest(
                        null, null, new RecordExchangeService.Export("DATA", "en", "UTC")));
        verify(fixture.exchange).export(any(), eq(List.of("static-id")), any());
    }

    @Test
    void selectedIdentitiesNarrowTheCompiledQueryBeforeItsCountAndPageLimit() {
        var fixture = new Fixture(true);
        when(fixture.actions.resolveActionCode("test.exchange", "query", Set.of()))
                .thenReturn(
                        ActionExecutionContext.ofPlatformAction(
                                "test.exchange", PlatformAction.QUERY, Set.of(), Optional.empty()));
        when(fixture.web.query(any()))
                .thenAnswer(
                        invocation -> {
                            WebQueryRequest query = invocation.getArgument(0);
                            assertThat(query.conditions()).isEmpty();
                            var restricted = ListQueryRestriction.apply(query, Criteria.of());
                            Object node = restricted.getRoot();
                            while (node instanceof CriteriaGroup group) node = group.getEntries().getFirst().getNode();
                            var clause = (CriteriaClause) node;
                            assertThat(clause.getField()).isEqualTo("id");
                            assertThat(clause.getValues()).containsExactly("chosen");
                            assertThat(query.quickSearch()).isEqualTo("equipment");
                            assertThat(query.criteria()).isNotNull();
                            return WebPageResponse.fromList(List.of(Map.of("id", "chosen")));
                        });
        var input =
                new WebQueryRequest(
                        null,
                        false,
                        List.of(),
                        WebQueryCriteria.group(
                                WebQueryGroupOperator.OR,
                                List.of(
                                        new WebQueryCondition(
                                                "title", "contains", List.of("equipment")))),
                        Map.of(),
                        List.of(),
                        null,
                        null,
                        Map.of(),
                        false,
                        "equipment",
                        List.of(),
                        null,
                        null,
                        null);
        fixture.support.export(
                fixture.web,
                new RecordExchangeWebSupport.ExportRequest(
                        List.of("chosen"),
                        input,
                        new RecordExchangeService.Export("READING", "de", "UTC")));
        verify(fixture.exchange).export(any(), eq(List.of("chosen")), any());
        verify(fixture.web, times(1)).query(any());
    }

    @Test
    void aCustomListCannotSubstituteAnotherRecordForAnAuthorizedSelection() {
        var fixture = new Fixture(true);
        when(fixture.actions.resolveActionCode("test.exchange", "query", Set.of()))
                .thenReturn(ActionExecutionContext.ofPlatformAction(
                        "test.exchange", PlatformAction.QUERY, Set.of(), Optional.empty()));
        when(fixture.web.query(any())).thenReturn(WebPageResponse.fromList(List.of(Map.of("id", "different"))));
        var request = new RecordExchangeWebSupport.ExportRequest(
                List.of("chosen"), new WebQueryRequest(null, List.of(), List.of()), null);
        assertThatThrownBy(() -> fixture.support.export(fixture.web, request))
                .isInstanceOf(PlatformAccessDeniedException.class);
        verify(fixture.exchange, never()).export(any(), any(), any());
    }

    @Test
    void overlappingPagesAreRejectedEvenWhenEveryRecordIsFilteredOut() {
        var fixture = new Fixture(true);
        when(fixture.actions.resolveActionCode("test.exchange", "query", Set.of()))
                .thenReturn(ActionExecutionContext.ofPlatformAction(
                        "test.exchange", PlatformAction.QUERY, Set.of(), Optional.empty()));
        when(((CrudAbility<?>) fixture.web.service()).count(any(Criteria.class))).thenReturn(0L);
        when(fixture.web.query(any())).thenAnswer(invocation -> {
            var page = invocation.<WebQueryRequest>getArgument(0).page();
            var rows = java.util.stream.IntStream.range(0, page.pageNum() == 1 ? page.pageSize() : 1)
                    .mapToObj(i -> Map.of("id", "row-" + i)).toList();
            return new WebPageResponse<>(rows, page.pageSize() + 1, page.pageNum(), page.pageSize(), 2, true, null);
        });
        assertThatThrownBy(() -> fixture.support.export(fixture.web,
                new RecordExchangeWebSupport.ExportRequest(null, null, null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Duplicate");
        verify(fixture.exchange, never()).export(any(), any(), any());
    }

    @Test
    void aSmallerServerPageWithUnknownTotalDoesNotTruncateTheExport() {
        var fixture = new Fixture(true);
        when(fixture.actions.resolveActionCode("test.exchange", "query", Set.of()))
                .thenReturn(ActionExecutionContext.ofPlatformAction(
                        "test.exchange", PlatformAction.QUERY, Set.of(), Optional.empty()));
        when(fixture.web.query(any())).thenAnswer(call -> {
            var page = call.<WebQueryRequest>getArgument(0).page();
            var rows = page.pageNum() <= 2 ? List.of(Map.of("id", "row-" + page.pageNum())) : List.of();
            return new WebPageResponse<>(rows, 0, page.pageNum(), 1, 0, false, null);
        });
        fixture.support.export(fixture.web, new RecordExchangeWebSupport.ExportRequest(null, null, null));
        verify(fixture.exchange).export(any(), eq(List.of("row-1", "row-2")), any());
        verify(fixture.web, times(3)).query(any());
    }

    @Test
    void inactiveStaticSelectionIsRejectedEvenIfTheQueryWouldExcludeIt() {
        var fixture = new Fixture(true);
        var request = new RecordExchangeWebSupport.ExportRequest(
                List.of("active", "deleted"), new WebQueryRequest(null, List.of(), List.of()), null);
        assertThatThrownBy(() -> fixture.support.export(fixture.web, request))
                .isInstanceOf(PlatformAccessDeniedException.class);
        verify(fixture.web, never()).query(any());
        verify(fixture.exchange, never()).export(any(), any(), any());
    }

    @Test
    void listRestrictionFollowsTheExactRequestAndIsRestoredAfterExceptions() {
        var outer = new WebQueryRequest(null, List.of(), List.of());
        var inner = new WebQueryRequest(null, List.of(), List.of());
        ListQueryRestriction.within(outer, Criteria.of().eq("id", "one"), () -> {
            assertThat(ListQueryRestriction.apply(inner, Criteria.of()).isEmpty()).isTrue();
            assertThatThrownBy(() -> ListQueryRestriction.within(inner, Criteria.of().eq("id", "two"), () -> {
                assertThat(ListQueryRestriction.apply(outer, Criteria.of()).isEmpty()).isTrue();
                throw new IllegalArgumentException("stop");
            })).hasMessage("stop");
            assertThat(ListQueryRestriction.apply(outer, Criteria.of()).isEmpty()).isFalse();
            return null;
        });
        assertThat(ListQueryRestriction.apply(outer, Criteria.of()).isEmpty()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void selectedExportRejectsTheWholeSelectionBeforeProducingAnyRows() {
        var fixture = new Fixture(true);
        var service = mock(DynamicEntityOperations.class);
        when(fixture.web.service()).thenReturn(service);
        when(service.countForAction(eq("export"), any(Criteria.class))).thenReturn(1L);

        var request = new RecordExchangeWebSupport.ExportRequest(List.of("first", "hidden"), null, null);
        assertThatThrownBy(() -> fixture.support.export(fixture.web, request))
                .isInstanceOf(PlatformAccessDeniedException.class);
        verify(fixture.policies).requireAuthorized(argThat(context -> "export".equals(context.actionCode())));
        verify(fixture.exchange, never()).export(any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryExportIntersectsTheStaticExportScopeInOriginalQueryOrder() {
        var fixture = new Fixture(true);
        when(fixture.actions.resolveActionCode("test.exchange", "query", Set.of()))
                .thenReturn(ActionExecutionContext.ofPlatformAction("test.exchange", PlatformAction.QUERY,
                        Set.of(), Optional.empty()));
        when(fixture.web.query(any())).thenReturn(WebPageResponse.fromList(
                List.of(Map.of("id", "second"), Map.of("id", "hidden"), Map.of("id", "first"))));
        DataScopeAbility<Sample> service = mock(DataScopeAbility.class);
        when(fixture.web.service()).thenReturn(service);
        var scope = DataScopeCriteriaResult.restricted(Criteria.of().in("id", List.of("first", "second")));
        when(service.readScopeByPolicy(eq(PlatformAction.EXPORT.executionPolicy()), any())).thenReturn(scope);
        when(service.withDataScopeTenant(eq(scope), any()))
                .thenAnswer(call -> ((java.util.function.Supplier<?>) call.getArgument(1)).get());
        var first = new Sample();
        first.setId("first");
        var second = new Sample();
        second.setId("second");
        when(service.list(eq(scope.criteria()), any(PageRequest.class))).thenReturn(List.of(first, second));

        fixture.support.export(fixture.web, new RecordExchangeWebSupport.ExportRequest(null, null, null));

        verify(fixture.exchange).export(any(), eq(List.of("second", "first")), any());
    }

    @Test
    void staticChildReadsUseTheirProducerViewIdentityAndNeverInheritTheParentExportGrant() {
        var fixture = new Fixture(true, true);
        var root = mock(RootAbility.class);
        var child = mock(OwnedAbility.class);
        when(root.count(any(Criteria.class))).thenReturn(1L);
        when(root.getModuleAlias()).thenReturn("test.exchange");
        when(child.getModuleAlias()).thenReturn("test.exchange_line");
        when(fixture.web.service()).thenReturn(root);
        var relation =
                new ChildRelation<Sample, Sample>(
                        "lines", child, (row, parent) -> {}, "parentId", row -> List.of());
        when(root.childRelations()).thenReturn(List.of(relation));
        var record = new Sample();
        record.setId("child-id");
        record.setTitle("Secret child title");
        when(child.selectChildRows(
                        any(), any(net.ximatai.muyun.database.core.orm.PageRequest.class)))
                .thenReturn(List.of(record));
        var view =
                ActionExecutionContext.ofPlatformAction(
                        "test.exchange",
                        PlatformAction.VIEW,
                        Set.of("parent-id"),
                        Optional.empty());
        when(fixture.actions.resolveActionCode("test.exchange", "view", Set.of("parent-id")))
                .thenReturn(view);
        var producer =
                ActionExecutionContext.ofPlatformAction(
                        "test.exchange_line",
                        PlatformAction.VIEW,
                        Set.of("child-id"),
                        Optional.empty());
        when(fixture.actions.resolveFieldReadContext("test.exchange_line", Set.of("child-id")))
                .thenReturn(producer);
        var newProducer =
                ActionExecutionContext.ofPlatformAction(
                        "test.exchange_line", PlatformAction.VIEW, Set.of(), Optional.empty());
        when(fixture.actions.resolveFieldReadContext("test.exchange_line", Set.of()))
                .thenReturn(newProducer);
        when(child.fieldReadPolicy(any()))
                .thenAnswer(
                        invocation -> {
                            ActionExecutionContext context = invocation.getArgument(0);
                            assertThat(context.moduleAlias()).isEqualTo("test.exchange_line");
                            assertThat(context.actionCode()).isEqualTo("view");
                            assertThat(context.authorizationResult()).isNull();
                            return FieldReadPolicy.readableFields(Set.of());
                        });
        when(fixture.actions.resolveActionCode("test.exchange", "update", Set.of("parent-id")))
                .thenReturn(
                        ActionExecutionContext.ofPlatformAction(
                                "test.exchange",
                                PlatformAction.UPDATE,
                                Set.of("parent-id"),
                                Optional.empty()));
        when(fixture.exchange.export(any(), any(), any()))
                .thenAnswer(
                        invocation -> {
                            RecordExchangeAccess access = invocation.getArgument(0);
                            assertThat(
                                            access.children("line", "parent-id", 100)
                                                    .getFirst()
                                                    .values())
                                    .doesNotContainKey("title");
                            assertThatThrownBy(
                                            () ->
                                                    access.requireNewRowRead(
                                                            "line", "parent-id", Set.of("title")))
                                    .isInstanceOf(PlatformAccessDeniedException.class);
                            return new byte[] {1};
                        });
        var outer =
                ActionExecutionContext.ofPlatformAction(
                        "test.exchange", PlatformAction.EXPORT, Set.of(), Optional.empty());
        try (var ignored = ActionExecutionContextHolder.use(outer)) {
            fixture.support.export(
                    fixture.web,
                    new RecordExchangeWebSupport.ExportRequest(
                            List.of("parent-id"),
                            null,
                            new RecordExchangeService.Export("DATA", "en", "UTC")));
            assertThat(ActionExecutionContextHolder.current()).contains(outer);
        }
        verify(child).fieldReadPolicy(producer);
        verify(child).fieldReadPolicy(newProducer);
        verify(root, never()).fieldReadPolicy(any());
    }

    @Test
    void fileChildrenRejectLegacyVisibilityOverridesBeforeAnyBoundedStorageRead() {
        for (var child : List.of(new LegacyChildReader(), new LegacySortedChildReader())) {
            assertThat(child.selectChildRows(Criteria.of())).extracting(Sample::getId).containsExactly("visible");
            for (boolean proxied : List.of(false, true)) {
                var access = childAccess(proxied ? (ChildAbility<Sample>) new ProxyFactory(child).getProxy() : child);
                assertThatThrownBy(() -> access.children("line", "parent-id", 100))
                        .isInstanceOf(PlatformAccessDeniedException.class);
                verifyNoInteractions(child.getDao());
            }
        }
    }

    @Test
    void explicitlyMigratedChildReaderKeepsVisibilityAndFilePageBoundThroughSpringProxy() {
        var child = new BoundedChildReader();
        var access = childAccess((ChildAbility<Sample>) new ProxyFactory(child).getProxy());
        assertThat(access.children("line", "parent-id", 17)).extracting(RecordExchangeAccess.Row::id)
                .containsExactly("visible");
        assertThat(child.page.getLimit()).isEqualTo(17);
        assertThat(child.criteria.isEmpty()).isFalse();
        verifyNoInteractions(child.getDao());
    }

    private RecordExchangeAccess childAccess(ChildAbility<Sample> child) {
        var fixture = new Fixture(true, true);
        var root = mock(RootAbility.class);
        when(fixture.web.service()).thenReturn(root);
        when(root.childRelations()).thenReturn(List.of(new ChildRelation<Sample, Sample>(
                "lines", child, (row, parent) -> {}, "parentId", row -> List.of())));
        when(fixture.actions.resolveActionCode("test.exchange", "view", Set.of("parent-id")))
                .thenReturn(ActionExecutionContext.ofPlatformAction("test.exchange", PlatformAction.VIEW,
                        Set.of("parent-id"), Optional.empty()));
        when(fixture.actions.resolveFieldReadContext(eq("test.exchange_line"), anySet()))
                .thenAnswer(call -> ActionExecutionContext.ofPlatformAction("test.exchange_line",
                        PlatformAction.VIEW, call.getArgument(1), Optional.empty()));
        fixture.support.template(fixture.web, new RecordExchangeService.Export("DATA", "en", "UTC"));
        var captured = org.mockito.ArgumentCaptor.forClass(RecordExchangeAccess.class);
        verify(fixture.exchange).template(captured.capture(), any());
        return captured.getValue();
    }

    static class LegacyChildReader extends AbstractAbilityService<Sample> implements ChildAbility<Sample> {
        LegacyChildReader() { super("test.exchange_line", Sample.class, mock(BaseDao.class)); }
        @Override public List<Sample> selectChildRows(Criteria criteria) { return visibleRows(); }
        static List<Sample> visibleRows() {
            var row = new Sample(); row.setId("visible"); row.setTitle("Allowed row");
            return List.of(row);
        }
    }
    static class LegacySortedChildReader extends AbstractAbilityService<Sample>
            implements ChildAbility<Sample>, SortAbility<Sample> {
        LegacySortedChildReader() { super("test.exchange_line", Sample.class, mock(BaseDao.class)); }
        @Override public List<Sample> sortedList(Criteria criteria) { return LegacyChildReader.visibleRows(); }
    }
    static class BoundedChildReader extends LegacyChildReader {
        PageRequest page;
        Criteria criteria;
        @Override public List<Sample> selectChildRows(Criteria criteria, PageRequest page) {
            this.criteria = criteria; this.page = page;
            return selectChildRows(criteria);
        }
    }

    interface RootAbility extends ChildrenAbility<Sample>, FieldReadAbility {}

    interface OwnedAbility extends ChildAbility<Sample>, FieldReadAbility {}

    public static class Sample extends StandardEntity implements SortCapable {
        private Integer sortOrder;
        public Integer getSortOrder() { return sortOrder; }
        public void setSortOrder(Integer value) { sortOrder = value; }
        private String title;

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }
    }

    @Test
    void queryExportAuthorizesTheListActionWithoutInventingARecordIdentity() {
        var fixture = new Fixture(true);
        var context = mock(ActionExecutionContext.class);
        when(fixture.actions.resolveActionCode("test.exchange", "query", Set.of()))
                .thenReturn(context);
        when(fixture.web.query(any())).thenReturn(WebPageResponse.fromList(List.of()));
        when(fixture.exchange.export(any(), eq(List.of()), any())).thenReturn(new byte[] {1});
        var result =
                fixture.support.export(
                        fixture.web,
                        new RecordExchangeWebSupport.ExportRequest(
                                List.of(),
                                null,
                                new RecordExchangeService.Export("DATA", "en", "UTC")));
        assertThat(result).containsExactly(1);
        verify(fixture.policies).requireAuthorized(context);
        verify(fixture.policies, never()).requireRecordAction(any());
        verify(fixture.web).query(any());
    }

    @Test
    void undeclaredExchangeFailsBeforeAnyFileOrBusinessExecution() {
        var fixture = new Fixture(false);
        assertThatThrownBy(
                        () ->
                                fixture.support.template(
                                        fixture.web,
                                        new RecordExchangeService.Export("DATA", "en", "UTC")))
                .isInstanceOf(PlatformAccessDeniedException.class);
        verifyNoInteractions(fixture.exchange, fixture.policies);
    }

    private static class Fixture {
        final RecordExchangeService exchange = mock(RecordExchangeService.class);
        final ActionEndpointContextResolver actions = mock(ActionEndpointContextResolver.class);
        final ActionExecutionPolicyService policies = mock(ActionExecutionPolicyService.class);

        @SuppressWarnings("rawtypes")
        final CrudWeb web = mock(CrudWeb.class);

        final RecordExchangeWebSupport support;

        Fixture(boolean enabled) {
            this(enabled, false);
        }

        Fixture(boolean enabled, boolean children) { this(enabled, children, false); }

        @SuppressWarnings("unchecked")
        Fixture(boolean enabled, boolean children, boolean tenantUnique) {
            when(exchange.exportQuery(any(), any(), any())).thenAnswer(call -> {
                java.util.function.Supplier<List<String>> select = call.getArgument(1);
                return exchange.export(call.getArgument(0), select.get(), call.getArgument(2));
            });
            var service = mock(CrudAbility.class);
            when(service.count(any(Criteria.class))).thenReturn(1L);
            when(web.service()).thenReturn(service);
            when(web.webScopeName()).thenReturn("test.exchange");
            when(actions.resolveActionCode("test.exchange", "export", Set.of()))
                    .thenReturn(ActionExecutionContext.ofPlatformAction(
                            "test.exchange", PlatformAction.EXPORT, Set.of(), Optional.empty()));
            var module = mock(StaticModuleDefinition.class);
            when(module.capabilities())
                    .thenReturn(enabled ? Set.of(EntityCapability.EXCHANGE) : Set.of());
            var entities = new ArrayList<EntityDefinition>();
            entities.add(
                    new EntityDefinition(
                            "main", "public", "test_exchange", "Main",
                            List.of(FieldDefinition.string("title", "Title")), Set.of(EntityCapability.CRUD), List.of(),
                            tenantUnique ? List.of(new net.ximatai.muyun.spring.common.model.constraint.TenantUniqueConstraintDefinition(List.of("title"), "unique title")) : List.of()));
            if (children)
                entities.add(
                        new EntityDefinition(
                                "line",
                                "test_exchange_line",
                                "Line",
                                List.of(FieldDefinition.string("title", "Title"))));
            when(module.entities()).thenReturn(entities);
            when(module.modelClass()).thenReturn((Class) Sample.class);
            var statics = mock(StaticModuleDefinitionCatalog.class);
            when(statics.find("test.exchange")).thenReturn(Optional.of(module));
            var ui = mock(ResolvedModuleUiDescriptor.class);
            when(ui.moduleAlias()).thenReturn("test.exchange");
            if (children)
                when(ui.detailRelations())
                        .thenReturn(
                                List.of(
                                        new ResolvedDetailRelationDescriptor(
                                                "lines",
                                                "Lines",
                                                false,
                                                "test.exchange",
                                                "main",
                                                "test.exchange",
                                                "line",
                                                "parentId",
                                                null,
                                                true)));
            var fields = new ArrayList<ResolvedModuleReadField>();
            fields.add(new ResolvedModuleReadField("main", null, "title", false));
            if (children) fields.add(new ResolvedModuleReadField("line", "lines", "title", false));
            var plan =
                    new ModuleExecutionPlan(
                            "test.exchange",
                            "one",
                            ui,
                            new ResolvedModuleReadModel("test.exchange", "main", fields),
                            List.of());
            var plans = mock(ModuleExecutionPlanCatalog.class);
            when(plans.find("test.exchange")).thenReturn(Optional.of(plan));
            var beans = new DefaultListableBeanFactory();
            support =
                    new RecordExchangeWebSupport(
                            exchange,
                            statics,
                            plans,
                            mock(DynamicRecordService.class),
                            actions,
                            policies,
                            new ObjectMapper(),
                            mock(RecordExchangeReferenceSupport.class),
                            mock(BusinessContentQueryService.class),
                            beans.getBeanProvider(OptionSourceRegistry.class),
                            beans.getBeanProvider(TextResolver.class),
                            beans.getBeanProvider(
                                    org.springframework.core.ResolvableType.forClass(
                                            CrudWeb.class)));
        }
    }
}
