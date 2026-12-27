package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.platform.module.StaticModuleReadProjectionDefinition;

import net.ximatai.muyun.spring.platform.module.StaticReferenceDefinition;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.ability.RecycleBinAbility;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.ability.query.QueryRequest;
import net.ximatai.muyun.spring.ability.reference.ReferencePath;
import net.ximatai.muyun.spring.web.WebPageResponse;
import net.ximatai.muyun.spring.common.option.CodeTitleEnumOptionSourceProvider;
import net.ximatai.muyun.spring.common.option.OptionSourceRegistry;
import net.ximatai.muyun.spring.common.option.OptionField;
import net.ximatai.muyun.spring.common.option.OptionSourceType;
import net.ximatai.muyun.spring.common.model.contract.CodeTitleEnum;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionAuthorizationResult;
import net.ximatai.muyun.spring.ability.FieldReadAbility;
import net.ximatai.muyun.spring.ability.FieldReadPolicy;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaResult;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;
import net.ximatai.muyun.spring.common.security.FieldEncryptionMode;
import net.ximatai.muyun.spring.common.security.FieldMaskingPolicy;
import net.ximatai.muyun.spring.common.security.FieldProtectionDefinition;
import net.ximatai.muyun.spring.common.security.FieldSignatureMode;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccount;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.PasswordStatus;
import net.ximatai.muyun.spring.platform.module.ModuleEntryType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.math.BigDecimal;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaticRecordReadProjectionServiceTest {
    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void shouldAggregateOrdinaryStaticListAcrossFilterTenantDataScopeWithoutPagination() {
        StaticModuleDefinition definition = summaryDefinition();
        NamedParameterJdbcOperations jdbcOperations = mock(NamedParameterJdbcOperations.class);
        when(jdbcOperations.queryForList(any(String.class), any(Map.class))).thenReturn(
                List.of(Map.of("a0", new BigDecimal("12.50"))),
                List.of(Map.of("g0", "OPEN", "a0", 2L, "a1", new BigDecimal("12.50"))));
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of(definition)),
                new RelationProjectionQueryExecutor(jdbcOperations), new RelationProjectionDatabaseTypeProvider());
        ScopedSummaryAbility recordService = mock(ScopedSummaryAbility.class);
        ActionExecutionPolicy policy = ActionExecutionPolicy.standard(PlatformAction.QUERY);
        when(recordService.readScopeByPolicy(eq(policy), any(Criteria.class))).thenAnswer(invocation ->
                DataScopeCriteriaResult.restricted(Criteria.copyOf(invocation.getArgument(1, Criteria.class))
                        .eq("ownerId", "user-a")));
        when(recordService.withDataScopeTenant(any(DataScopeCriteriaResult.class), any(Supplier.class)))
                .thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(recordService.activeCriteria(any(Criteria.class))).thenAnswer(invocation ->
                Criteria.copyOf(invocation.getArgument(0, Criteria.class)).eq("deleted", false));

        QueryRequest request = new QueryRequest(List.of(new net.ximatai.muyun.spring.ability.query.QueryCondition(
                "code", net.ximatai.muyun.spring.ability.query.QueryOperator.EQ, List.of("included"), null)),
                null, Map.of(), List.of(), null, null, Map.of(), null, List.of(), false, null);

        assertThat(service.aggregateDefaultList("demo.summary", request, Criteria.of().eq("tenantId", "tenant-a"),
                recordService, policy, RecordReadVisibility.ACTIVE,
                net.ximatai.muyun.database.core.orm.AggregateQuery.of(List.of(
                        net.ximatai.muyun.database.core.orm.AggregateSelection.of("amountTotal",
                                net.ximatai.muyun.database.core.orm.AggregateOperation.SUM, "amount")))))
                .contains(List.of(Map.of("amountTotal", new BigDecimal("12.50"))));
        assertThat(service.aggregateDefaultList("demo.summary", request, Criteria.of().eq("tenantId", "tenant-a"),
                recordService, policy, RecordReadVisibility.ACTIVE,
                net.ximatai.muyun.database.core.orm.AggregateQuery.groupBy(List.of("status"), List.of(
                        net.ximatai.muyun.database.core.orm.AggregateSelection.count("statusCount"),
                        net.ximatai.muyun.database.core.orm.AggregateSelection.of("statusAmount",
                                net.ximatai.muyun.database.core.orm.AggregateOperation.SUM, "amount")))))
                .contains(List.of(Map.of("status", "OPEN", "statusCount", 2L,
                        "statusAmount", new BigDecimal("12.50"))));

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        var params = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(jdbcOperations, org.mockito.Mockito.times(2)).queryForList(sql.capture(), params.capture());
        assertThat(sql.getAllValues()).allSatisfy(value -> {
            assertThat(value).contains("\"code\"", "\"tenantId\"", "\"ownerId\"", "\"deleted\"")
                    .doesNotContain(" limit ", " offset ");
        });
        assertThat(sql.getAllValues().getFirst()).contains("SUM(\"amount\")");
        assertThat(sql.getAllValues().get(1)).contains("group by \"status\"");
        assertThat(params.getAllValues()).allSatisfy(value ->
                assertThat(value.values()).contains("included", "tenant-a", "user-a", false));
        verify(recordService, org.mockito.Mockito.times(2)).readScopeByPolicy(eq(policy), any(Criteria.class));
        verify(recordService, org.mockito.Mockito.times(2)).withDataScopeTenant(any(DataScopeCriteriaResult.class),
                any(Supplier.class));
    }

    @Test
    void shouldRejectRequestTimeDslCompilationWhenMigratedModulePlanIsMissing() {
        StaticModuleDefinition definition = staticDefinition();
        ModuleExecutionPlanCatalog executionPlans = mock(ModuleExecutionPlanCatalog.class);
        when(executionPlans.find("iam.employee")).thenReturn(Optional.empty());
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of(definition)), executionPlans, null, null);

        assertThatThrownBy(() -> service.projectDefaultList("iam.employee",
                WebPageResponse.fromList(List.of(new ProjectionEmployee())), null))
                .isInstanceOfSatisfying(PlatformException.class, error -> {
                    assertThat(error.code()).isEqualTo(PlatformErrorCodes.CONFIG_MISSING);
                    assertThat(error.httpStatus()).isEqualTo(409);
                    assertThat(error.scope().moduleAlias()).isEqualTo("iam.employee");
                })
                .hasMessageContaining("compiled module execution plan is required")
                .hasMessageContaining("iam.employee");

        StandardModuleWebRuntime runtime = new StandardModuleWebRuntime(executionPlans, service);
        assertThatThrownBy(() -> runtime.requirePlan("iam.employee"))
                .isInstanceOfSatisfying(PlatformException.class, error -> {
                    assertThat(error.code()).isEqualTo(PlatformErrorCodes.CONFIG_MISSING);
                    assertThat(error.httpStatus()).isEqualTo(409);
                    assertThat(error.scope().moduleAlias()).isEqualTo("iam.employee");
                });
    }

    @Test
    void shouldRejectDefaultListFallbackWhenDeclaredReadProjectionHasNoExecutor() {
        StaticModuleDefinition user = userReferenceProjectionDefinition().toBuilder()
                .uiDefinition(TestModulePages.listDetail("iam.user", list -> {
                    list.field("username");
                    list.field("employeeTitle");
                }))
                .build();
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of(user, employeeAccountReferenceDefinition(),
                        employeeReferenceDefinition())));

        assertThatThrownBy(() -> service.supportsDefaultListQuery("iam.user", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("declared static read projection cannot execute")
                .hasMessageContaining("MISSING_EXECUTOR");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void shouldApplyDataScopeBeforeExplicitRecordVisibilityInSharedListPipeline() {
        var descriptor = net.ximatai.muyun.spring.ability.query.QueryDescriptor.builder("iam.sample")
                .field(net.ximatai.muyun.spring.ability.query.QueryField.of("requested",
                        net.ximatai.muyun.spring.ability.query.QueryValueType.BOOLEAN,
                        net.ximatai.muyun.spring.ability.query.QueryOperator.EQ)).build();
        QueryRequest request = new QueryRequest(List.of(new net.ximatai.muyun.spring.ability.query.QueryCondition(
                "requested", net.ximatai.muyun.spring.ability.query.QueryOperator.EQ, List.of(true), null)),
                null, Map.of(), List.of(), null, null, Map.of(), null, List.of(), false, null);
        ModuleExecutionPlanCatalog plans = mock(ModuleExecutionPlanCatalog.class);
        when(plans.find("iam.sample")).thenReturn(Optional.of(new ModuleExecutionPlan("iam.sample", "test",
                ModuleUiDescriptorCompiler.compile(ModuleUiDefinition.builder("iam.sample").build(),
                        net.ximatai.muyun.spring.platform.module.ModuleKind.STATIC, "Sample"),
                new ResolvedModuleReadModel("iam.sample", "sample", List.of()), List.of(), descriptor,
                net.ximatai.muyun.spring.ability.query.QuerySchema.from(descriptor), List.of(), List.of(), false)));
        StaticRecordReadProjectionService service = spy(new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of()), plans, null, null));
        ScopedRecycleBinAbility recordService = mock(ScopedRecycleBinAbility.class);
        PageRequest pageRequest = PageRequest.of(1, 20);
        ActionExecutionPolicy policy = ActionExecutionPolicy.standard(PlatformAction.RECYCLE_BIN_QUERY);
        Criteria compiled = new net.ximatai.muyun.spring.ability.query.QueryCompiler(descriptor).criteria(request);
        Criteria scoped = Criteria.of().eq("authorized", true);
        Criteria retained = Criteria.of().eq("authorized", true).eq("deleted", true);
        WebPageResponse<Map<String, Object>> expected = WebPageResponse.fromList(List.of(Map.of("id", "record-1")));

        doReturn(true).when(service).supportsDefaultListQuery("iam.sample", recordService);
        when(recordService.readScopeByPolicy(eq(policy), any(Criteria.class)))
                .thenReturn(DataScopeCriteriaResult.restricted(scoped));
        when(recordService.withDataScopeTenant(any(DataScopeCriteriaResult.class), any(Supplier.class)))
                .thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(recordService.recycleBinReadCriteria(scoped)).thenReturn(retained);
        doReturn(Optional.of(expected)).when(service).queryDefaultList(
                eq("iam.sample"), eq(retained), eq(pageRequest), eq(recordService), eq(RecordReadVisibility.RETAINED), any(Sort[].class));

        Optional<WebPageResponse<Map<String, Object>>> result = service.queryDefaultList(
                "iam.sample", request, pageRequest, recordService, policy, RecordReadVisibility.RETAINED);

        assertThat(result).contains(expected);
        var query = org.mockito.ArgumentCaptor.forClass(Criteria.class);
        verify(recordService).readScopeByPolicy(eq(policy), query.capture());
        assertThat(query.getValue()).usingRecursiveComparison().isEqualTo(compiled);
        verify(recordService).recycleBinReadCriteria(scoped);
    }

    private interface ScopedRecycleBinAbility
            extends DataScopeAbility<StandardEntity>, RecycleBinAbility<StandardEntity> {
    }

    @Test
    void shouldKeepResponseWhenStaticDefinitionIsMissing() {
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of())
        );
        ProjectionEmployee record = new ProjectionEmployee();
        record.setId("emp-1");
        record.setEmployeeNo("E001");
        WebPageResponse<ProjectionEmployee> response = WebPageResponse.fromList(List.of(record));

        WebPageResponse<?> projected = service.projectDefaultList(
                "iam.employee",
                response,
                null
        );

        assertThat(projected).isSameAs(response);
        assertThat(projected.records()).hasSize(1);
        assertThat(projected.records().get(0)).isSameAs(record);
    }

    @Test
    void shouldProjectResponseByStaticResolvedListView() {
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of(staticDefinition()))
        );
        ProjectionEmployee record = new ProjectionEmployee();
        record.setId("emp-1");
        record.setEmployeeNo("E001");
        record.setTitle("Alice");
        record.setMobile("13800000000");
        WebPageResponse<ProjectionEmployee> response = WebPageResponse.fromList(List.of(record));

        WebPageResponse<?> projected = service.projectDefaultList(
                "iam.employee",
                response,
                null
        );

        assertThat(projected).isNotSameAs(response);
        assertThat(projected.records()).hasSize(1);
        Map<?, ?> output = (Map<?, ?>) projected.records().get(0);
        assertThat(output.get("id")).isEqualTo("emp-1");
        assertThat(output.get("employeeNo")).isEqualTo("E001");
        assertThat(output.get("title")).isEqualTo("Alice");
        assertThat(output.containsKey("mobile")).isFalse();
        assertThat(projected.total()).isEqualTo(response.total());
        assertThat(projected.pageNum()).isEqualTo(response.pageNum());
        assertThat(projected.pageSize()).isEqualTo(response.pageSize());
    }

    @Test
    @SuppressWarnings("rawtypes")
    void shouldPopulateOptionTitleForProjectedStaticResponse() {
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of(userRelationDefinitionWithPasswordStatusColumn())),
                null,
                new RelationProjectionDatabaseTypeProvider(),
                new OptionSourceRegistry(List.of(new CodeTitleEnumOptionSourceProvider()))
        );
        CrudAbility recordService = mock(CrudAbility.class);
        when(recordService.modelClass()).thenReturn(UserAccount.class);
        UserAccount record = new UserAccount();
        record.setId("user-1");
        record.setUsername("alice");
        record.setPasswordStatus(PasswordStatus.NORMAL);

        WebPageResponse<?> projected = service.projectDefaultList(
                "iam.user",
                WebPageResponse.fromList(List.of(record)),
                recordService
        );

        @SuppressWarnings("unchecked")
        Map<String, Object> output = (Map<String, Object>) projected.records().getFirst();
        assertThat(output)
                .containsEntry("passwordStatus", PasswordStatus.NORMAL)
                .containsEntry("passwordStatusTitle", "正常");
    }

    @Test
    void shouldExecuteRelationProjectionSqlWithNestedCriteriaFieldsAndResponseFieldBoundary() {
        NamedParameterJdbcOperations jdbcOperations = mock(NamedParameterJdbcOperations.class);
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of(userRelationDefinition())),
                new RelationProjectionQueryExecutor(jdbcOperations),
                new RelationProjectionDatabaseTypeProvider()
        );
        Criteria criteria = Criteria.of().eq("tenantId", "tenant_a")
                .andGroup(group -> group
                        .eq("passwordStatus", "ACTIVE")
                        .andGroup(nested -> nested.eq("createdAt", java.time.Instant.EPOCH)));
        when(jdbcOperations.queryForList(any(String.class), any(Map.class)))
                .thenReturn(List.of(Map.of(
                        "id", "user-1",
                        "tenantId", "tenant_a",
                        "version", 1,
                        "deletedAt", java.time.Instant.EPOCH,
                        "username", "alice",
                        "employeeNo", "E001",
                        "employeeTitle", "Alice"
                )));
        when(jdbcOperations.queryForObject(any(String.class), any(Map.class), eq(Long.class)))
                .thenReturn(1L);

        WebPageResponse<?> response = service.queryDefaultList(
                "iam.user",
                criteria,
                PageRequest.of(1, 20),
                null,
                Sort.desc("lastLoginAt")
        ).orElseThrow();

        assertThat(response.total()).isEqualTo(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> output = (Map<String, Object>) response.records().getFirst();
        assertThat(output).containsEntry("employeeNo", "E001");
        assertThat(output).containsEntry("version", 1);
        assertThat(output).containsEntry("deletedAt", java.time.Instant.EPOCH);
        assertThat(output).doesNotContainKeys("passwordStatus", "createdAt", "lastLoginAt", "deleted");
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.captor();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> paramsCaptor = ArgumentCaptor.captor();
        org.mockito.Mockito.verify(jdbcOperations).queryForList(sqlCaptor.capture(), paramsCaptor.capture());
        String dataSql = sqlCaptor.getValue();
        assertThat(dataSql).startsWith("select ");
        assertThat(dataSql).contains("\"id\"", "\"username\"",
                "\"employeeNo\"", "\"employeeTitle\"", " from (");
        assertThat(dataSql.substring(0, dataSql.indexOf(" from (")))
                .contains("\"version\"", "\"deletedAt\"")
                .doesNotContain("\"tenantId\"", "\"deleted\"");
        assertThat(dataSql).contains("\"main\".\"password_status\" as \"passwordStatus\"");
        assertThat(dataSql).contains("\"main\".\"created_at\" as \"createdAt\"");
        assertThat(dataSql).contains("\"main\".\"last_login_at\" as \"lastLoginAt\"");
        assertThat(dataSql).contains("left join \"public\".\"iam_employee_account\" \"bound_employee_account\"");
        assertThat(dataSql).contains("left join \"public\".\"iam_employee\" \"bound_employee\"");
        assertThat(dataSql).contains("order by \"lastLoginAt\" desc");
        assertThat(paramsCaptor.getValue()).containsKeys("__limit", "__offset",
                "__join_bound_employee_bound_employee_account_0",
                "__join_bound_employee_bound_employee_0");
    }

    @Test
    void shouldExecuteExplicitRelationProjectionSqlWithoutDefaultListFields() {
        NamedParameterJdbcOperations jdbcOperations = mock(NamedParameterJdbcOperations.class);
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of(
                        userReferenceProjectionDefinition(),
                        employeeAccountReferenceDefinition(),
                        employeeReferenceDefinition()
                )),
                new RelationProjectionQueryExecutor(jdbcOperations),
                new RelationProjectionDatabaseTypeProvider()
        );
        when(jdbcOperations.queryForList(any(String.class), any(Map.class)))
                .thenReturn(List.of(Map.of(
                        "id", "user-1",
                        "username", "alice",
                        "employeeTitle", "Alice"
                )));
        when(jdbcOperations.queryForObject(any(String.class), any(Map.class), eq(Long.class)))
                .thenReturn(1L);

        WebPageResponse<?> response = service.queryExplicitList(
                "iam.user",
                "user_selector",
                List.of("id", "username", "employeeTitle"),
                Criteria.of(),
                PageRequest.of(1, 20),
                null
        ).orElseThrow();

        @SuppressWarnings("unchecked")
        Map<String, Object> output = (Map<String, Object>) response.records().getFirst();
        assertThat(output)
                .containsEntry("id", "user-1")
                .containsEntry("username", "alice")
                .containsEntry("employeeTitle", "Alice")
                .doesNotContainKey("employeeNo");
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.captor();
        org.mockito.Mockito.verify(jdbcOperations).queryForList(sqlCaptor.capture(), any(Map.class));
        String dataSql = sqlCaptor.getValue();
        assertThat(dataSql.substring(0, dataSql.indexOf(" from (")))
                .contains("\"id\"", "\"username\"", "\"employeeTitle\"")
                .doesNotContain("\"employeeNo\"");
    }

    @Test
    @SuppressWarnings("unchecked")
    void plansOnlyTheAuthorizedDetailAndMasksItsReadOnlyProjectionWithoutCountingPages() {
        var user = userReferenceProjectionDefinition().toBuilder()
                .uiDefinition(ModuleUiDefinition.builder("iam.user")
                        .page(PageTemplates.listDetailCard(page -> page
                                .list(slot -> slot.fields(list -> list.field("username")))
                                .detail(detail -> detail.editor(form -> form.field("username")
                                        .field("employeeTitle", field -> field.readOnly())))))
                        .build())
                .build();
        var definitions = List.of(user, employeeAccountReferenceDefinition(), protectedEmployeeReferenceDefinition());
        var catalog = new StaticModuleDefinitionCatalog(definitions);
        var plan = new ModuleExecutionPlanCatalog(catalog).find("iam.user").orElseThrow();
        var original = ActionExecutionContext.ofPlatformAction("iam.user", PlatformAction.VIEW, Set.of("a"),
                Optional.of(CurrentUser.tenantUser("admin", "Admin", "tenant")));
        var action = original.withAuthorizationResult(ActionAuthorizationResult.allowed(original));
        assertThat(RecordReadProjectionPlanner.detail(plan, user, null, "a", original)).isNull();
        assertThat(RecordReadProjectionPlanner.detail(plan, user, null, "b", action)).isNull();
        var restricted = mock(FieldReadAbility.class);
        when(restricted.fieldReadPolicy(action)).thenReturn(FieldReadPolicy.readableFields(List.of("username")));
        assertThat(RecordReadProjectionPlanner.detail(plan, user, restricted, "a", action).outputFields()).isEmpty();
        var projection = RecordReadProjectionPlanner.detail(plan, user, null, "a", action);
        assertThat(projection.outputFields()).extracting(ViewFieldRef::fieldName).containsExactly("employeeTitle");
        NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
        when(jdbc.queryForList(any(String.class), any(Map.class)))
                .thenReturn(List.of(Map.of("employeeTitle", "Sensitive")))
                .thenReturn(List.of(Map.of("employeeTitle", "A"), Map.of("employeeTitle", "B")));
        var reader = new RelationProjectionReadService(new RelationProjectionQueryExecutor(jdbc),
                new RelationProjectionDatabaseTypeProvider());
        var criteria = Criteria.of().eq("id", "a").eq("tenantId", "tenant").eq("deleted", false)
                .eq("authUserId", "admin");
        assertThat(reader.detail(definitions, user, projection, criteria)).containsEntry("employeeTitle", "S*******e");
        assertThat(reader.detail(definitions, user, projection, criteria)).isEmpty();
        verify(jdbc, org.mockito.Mockito.never()).queryForObject(any(String.class), any(Map.class), eq(Long.class));
    }

    @Test
    void shouldMaskRelationProjectionSqlResponseFields() {
        NamedParameterJdbcOperations jdbcOperations = mock(NamedParameterJdbcOperations.class);
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of(
                        userReferenceProjectionDefinition(),
                        employeeAccountReferenceDefinition(),
                        protectedEmployeeReferenceDefinition()
                )),
                new RelationProjectionQueryExecutor(jdbcOperations),
                new RelationProjectionDatabaseTypeProvider()
        );
        when(jdbcOperations.queryForList(any(String.class), any(Map.class)))
                .thenReturn(List.of(Map.of(
                        "id", "user-1",
                        "username", "alice",
                        "employeeTitle", "Sensitive"
                )));
        when(jdbcOperations.queryForObject(any(String.class), any(Map.class), eq(Long.class)))
                .thenReturn(1L);

        WebPageResponse<?> response = service.queryExplicitList(
                "iam.user",
                "user_selector",
                List.of("id", "username", "employeeTitle"),
                Criteria.of(),
                PageRequest.of(1, 20),
                null
        ).orElseThrow();

        @SuppressWarnings("unchecked")
        Map<String, Object> output = (Map<String, Object>) response.records().getFirst();
        assertThat(output).containsEntry("employeeTitle", "S*******e");
    }

    @Test
    void shouldPopulateOptionTitlesForRelationProjectionSqlResponse() {
        NamedParameterJdbcOperations jdbcOperations = mock(NamedParameterJdbcOperations.class);
        StaticRecordReadProjectionService service = new StaticRecordReadProjectionService(
                new StaticModuleDefinitionCatalog(List.of(userRelationDefinitionWithPasswordStatusColumn())),
                new RelationProjectionQueryExecutor(jdbcOperations),
                new RelationProjectionDatabaseTypeProvider(),
                new OptionSourceRegistry(List.of(new CodeTitleEnumOptionSourceProvider()))
        );
        @SuppressWarnings("rawtypes")
        CrudAbility recordService = mock(CrudAbility.class);
        when(recordService.modelClass()).thenReturn(UserAccount.class);
        Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("id", "user-1");
        row.put("username", "alice");
        row.put("passwordStatus", "NORMAL");
        row.put("passwordStatusTitle", null);
        row.put("employeeNo", "E001");
        row.put("employeeTitle", "Alice");
        when(jdbcOperations.queryForList(any(String.class), any(Map.class)))
                .thenReturn(List.of(row));
        when(jdbcOperations.queryForObject(any(String.class), any(Map.class), eq(Long.class)))
                .thenReturn(1L);

        WebPageResponse<?> response = service.queryDefaultList(
                "iam.user",
                Criteria.of(),
                PageRequest.of(1, 20),
                recordService
        ).orElseThrow();

        @SuppressWarnings("unchecked")
        Map<String, Object> output = (Map<String, Object>) response.records().getFirst();
        assertThat(output)
                .containsEntry("passwordStatus", "NORMAL")
                .containsEntry("passwordStatusTitle", "正常")
                .containsEntry("employeeNo", "E001")
                .containsEntry("employeeTitle", "Alice");
    }

    private static StaticModuleDefinition staticDefinition() {
        return StaticModuleDefinition.builder("iam", "iam.employee", "职员管理")
                       .parentModuleAlias(null)
                       .entry(ModuleEntryType.ROUTE, "/iam/employees", null)
                       .capabilities(Set.of(EntityCapability.CRUD))
                       .actions(List.of())
                       .entities(List.of(new EntityDefinition(
                        "employee",
                        "iam_employee",
                        "Employee",
                        List.of(
                                FieldDefinition.string("employeeNo", "职员编号"),
                                FieldDefinition.string("title", "职员姓名"),
                                FieldDefinition.string("mobile", "手机号")
                        )
                )))
                       .uiDefinition(TestModulePages.listDetail("iam.employee", list -> list
                                .field("employeeNo")
                                .field("title"))
                        )
                       .build();
    }

    private static StaticModuleDefinition summaryDefinition() {
        ModuleUiDefinition ui = ModuleUiDefinition.builder("demo.summary")
                .page(PageTemplates.listDetailCard(page -> page
                        .list(list -> list.fields(fields -> fields.field("code").field("amount").field("status"))
                                .querySummaries(summaries -> summaries
                                        .item("amountTotal", item -> item.label("金额合计").sum("amount"))
                                        .item("statusSummary", item -> item.label("状态汇总")
                                                .grouped("status").groupedSum("amount"))))
                        .detail(detail -> detail.editor(editor -> editor.field("code")))))
                .build();
        return StaticModuleDefinition.builder("demo", "demo.summary", "普通汇总")
                .modelClass(SummaryRecord.class)
                .capabilities(Set.of(EntityCapability.CRUD, EntityCapability.DATA_SCOPE))
                .entities(List.of(new EntityDefinition("summary", "demo_summary", "普通汇总", List.of(
                        FieldDefinition.string("code", "编码"), FieldDefinition.decimal("amount", "金额"),
                        FieldDefinition.string("status", "状态"),
                        FieldDefinition.string("ownerId", "归属人").column("owner_id")))))
                .uiDefinition(ui)
                .queryDescriptor(net.ximatai.muyun.spring.ability.query.QueryDescriptor.builder("demo.summary")
                        .field(net.ximatai.muyun.spring.ability.query.QueryField.of("code",
                                net.ximatai.muyun.spring.ability.query.QueryValueType.STRING,
                                net.ximatai.muyun.spring.ability.query.QueryOperator.EQ)).build())
                .build();
    }

    private interface ScopedSummaryAbility extends DataScopeAbility<StandardEntity> {
    }

    static final class SummaryRecord extends StandardEntity {
        String code;
        BigDecimal amount;
        @OptionField(type = OptionSourceType.ENUM, enumType = SummaryStatus.class)
        SummaryStatus status;
        String ownerId;
    }

    enum SummaryStatus implements CodeTitleEnum {
        OPEN("OPEN", "开启");
        private final String code;
        private final String title;
        SummaryStatus(String code, String title) { this.code = code; this.title = title; }
        @Override public String getCode() { return code; }
        @Override public String getTitle() { return title; }
    }

    private static StaticModuleDefinition userRelationDefinition() {
        return userRelationDefinition(false);
    }

    private static StaticModuleDefinition userRelationDefinitionWithPasswordStatusColumn() {
        return userRelationDefinition(true);
    }

    private static StaticModuleDefinition userRelationDefinition(boolean includePasswordStatusColumn) {
        ModuleUiDefinition uiDefinition = TestModulePages.listDetail("iam.user", list -> {
                    list.field("username");
                    if (includePasswordStatusColumn) {
                        list.field("passwordStatus");
                    }
                    list.field("bound_employee", "employeeNo", field -> field.label("职员工号"));
                    list.field("bound_employee", "employeeTitle", field -> field.label("职员姓名"));
                });
        return StaticModuleDefinition.builder("iam", "iam.user", "用户管理")
                       .parentModuleAlias(null)
                       .entry(ModuleEntryType.ROUTE, "/iam/users", null)
                       .capabilities(Set.of(EntityCapability.CRUD))
                       .actions(List.of())
                       .entities(List.of(
                        new EntityDefinition(
                                "user",
                                "iam_user",
                                "User",
                                List.of(
                                        FieldDefinition.string("username", "账号").column("username"),
                                        FieldDefinition.string("passwordStatus", "密码状态").column("password_status"),
                                        FieldDefinition.timestamp("lastLoginAt", "最后登录时间").column("last_login_at")
                                )
                        ),
                        new EntityDefinition(
                                "bound_employee",
                                "iam_employee",
                                "绑定职员",
                                List.of(
                                        FieldDefinition.string("employeeNo", "职员工号").column("employee_no"),
                                        FieldDefinition.string("employeeTitle", "职员姓名").column("title")
                                )
                        )
                ))
                       .uiDefinition(uiDefinition)
                       .projectionJoins(List.of(new RelationProjectionJoinDefinition(
                        "bound_employee",
                        new EntityDefinition(
                                "bound_employee",
                                "iam_employee",
                                "绑定职员",
                                List.of(
                                        FieldDefinition.string("employeeNo", "职员工号").column("employee_no"),
                                        FieldDefinition.string("employeeTitle", "职员姓名").column("title")
                                )
                        ),
                        RelationProjectionCardinality.ONE_TO_ONE,
                        List.of(
                                new RelationProjectionJoinStep(
                                        "public",
                                        "iam_employee_account",
                                        "bound_employee_account",
                                        List.of(
                                                new RelationProjectionJoinCondition("main", "tenant_id",
                                                        "bound_employee_account", "tenant_id"),
                                                new RelationProjectionJoinCondition("main", "id",
                                                        "bound_employee_account", "user_id")
                                        ),
                                        List.of(new RelationProjectionJoinFilter(
                                                "bound_employee_account", "deleted", Boolean.FALSE))
                                ),
                                new RelationProjectionJoinStep(
                                        "public",
                                        "iam_employee",
                                        "bound_employee",
                                        List.of(
                                                new RelationProjectionJoinCondition("bound_employee_account", "tenant_id",
                                                        "bound_employee", "tenant_id"),
                                                new RelationProjectionJoinCondition("bound_employee_account", "employee_id",
                                                        "bound_employee", "id")
                                        ),
                                        List.of(new RelationProjectionJoinFilter(
                                                "bound_employee", "deleted", Boolean.FALSE))
                                )
                        )
                )))
                       .build();
    }

    private static StaticModuleDefinition userReferenceProjectionDefinition() {
        return StaticModuleDefinition.builder("iam", "iam.user", "用户管理")
                       .parentModuleAlias(null)
                       .entry(ModuleEntryType.ROUTE, "/iam/users", null)
                       .capabilities(Set.of(EntityCapability.CRUD))
                       .actions(List.of())
                       .entities(List.of(new EntityDefinition(
                        "user",
                        "iam_user",
                        "User",
                        List.of(FieldDefinition.string("username", "账号").column("username"))
                )))
                       .uiDefinition(TestModulePages.listDetail("iam.user", list -> list.field("username")))
                       .references(List.of())
                       .readProjections(List.of(new StaticModuleReadProjectionDefinition(
                        ReferencePath.inverseOne(EmployeeAccount::getUserId)
                                .then(EmployeeAccount::getEmployeeId)
                                .select(Employee::getTitle),
                        "employeeTitle"
                )))
                       .modelClass(UserAccount.class)
                       .projectionJoins(List.of())
                       .build();
    }

    private static StaticModuleDefinition employeeAccountReferenceDefinition() {
        return StaticModuleDefinition.builder("iam", "iam.employee_account", "职员账号绑定")
                       .parentModuleAlias(null)
                       .entry(ModuleEntryType.MODULE, null, null)
                       .capabilities(Set.of(EntityCapability.CRUD))
                       .actions(List.of())
                       .entities(List.of(new EntityDefinition(
                        "employee_account",
                        "iam_employee_account",
                        "Employee Account",
                        List.of(
                                FieldDefinition.string("employeeId", "职员").column("employee_id"),
                                FieldDefinition.string("userId", "用户").column("user_id")
                        )
                )))
                       .uiDefinition(null)
                       .references(List.of(
                        new StaticReferenceDefinition("employee", "employeeId", "iam.employee"),
                        new StaticReferenceDefinition("user", "userId", "iam.user")
                ))
                       .readProjections(List.of())
                       .modelClass(EmployeeAccount.class)
                       .projectionJoins(List.of())
                       .build();
    }

    private static StaticModuleDefinition employeeReferenceDefinition() {
        return employeeReferenceDefinition(FieldProtectionDefinition.NONE);
    }

    private static StaticModuleDefinition protectedEmployeeReferenceDefinition() {
        return employeeReferenceDefinition(masked());
    }

    private static StaticModuleDefinition employeeReferenceDefinition(FieldProtectionDefinition protection) {
        return StaticModuleDefinition.builder("iam", "iam.employee", "职员管理")
                       .parentModuleAlias(null)
                       .entry(ModuleEntryType.ROUTE, "/iam/employees", null)
                       .capabilities(Set.of(EntityCapability.CRUD))
                       .actions(List.of())
                       .entities(List.of(new EntityDefinition(
                        "employee",
                        "iam_employee",
                        "Employee",
                        List.of(FieldDefinition.string("title", "职员姓名").column("title")
                                .protection(protection))
                )))
                       .uiDefinition(null)
                       .references(List.of())
                       .readProjections(List.of())
                       .modelClass(Employee.class)
                       .projectionJoins(List.of())
                       .build();
    }

    private static FieldProtectionDefinition masked() {
        return new FieldProtectionDefinition(
                FieldEncryptionMode.NONE,
                FieldSignatureMode.NONE,
                FieldMaskingPolicy.MIDDLE
        );
    }

    public static final class ProjectionEmployee {
        private String id;
        private String employeeNo;
        private String title;
        private String mobile;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getEmployeeNo() {
            return employeeNo;
        }

        public void setEmployeeNo(String employeeNo) {
            this.employeeNo = employeeNo;
        }

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }

        public String getMobile() {
            return mobile;
        }

        public void setMobile(String mobile) {
            this.mobile = mobile;
        }
    }

}
