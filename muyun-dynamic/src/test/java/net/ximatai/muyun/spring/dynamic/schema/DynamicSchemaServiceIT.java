package net.ximatai.muyun.spring.dynamic.schema;

import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.PlatformAction;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.database.core.orm.MigrationOptions;
import net.ximatai.muyun.database.core.orm.OrmException;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.AggregateOperation;
import net.ximatai.muyun.database.core.orm.AggregateQuery;
import net.ximatai.muyun.database.core.orm.AggregateSelection;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.database.core.orm.SqlRawCondition;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.ability.event.RuntimeEvent;
import net.ximatai.muyun.spring.ability.deletion.DeletionContext;
import net.ximatai.muyun.spring.ability.deletion.DeletionMode;
import net.ximatai.muyun.spring.ability.deletion.DeletionNode;
import net.ximatai.muyun.spring.ability.reference.ReferenceDeletionGuard;
import net.ximatai.muyun.spring.ability.reference.ReferenceTarget;
import net.ximatai.muyun.spring.ability.reference.ReferenceTargets;
import net.ximatai.muyun.spring.ability.reference.ReferenceIntegrityPolicy;
import net.ximatai.muyun.spring.ability.reference.ReferenceTargetUnavailablePolicy;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaResult;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaService;
import net.ximatai.muyun.spring.common.platform.AllowAllDataScopeCriteriaService;
import net.ximatai.muyun.spring.common.platform.AllowAllActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityAssociationViewDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityReferenceDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityRelationDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.DynamicQueryOperator;
import net.ximatai.muyun.spring.dynamic.metadata.FieldType;
import net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinition;
import net.ximatai.muyun.spring.dynamic.refresh.DynamicModuleRefreshResult;
import net.ximatai.muyun.spring.dynamic.refresh.DynamicModuleRuntimeRefresher;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicEntityOperations;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicEntityService;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicEntityServiceTestFactory;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicQueryCondition;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordDao;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordRuntime;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordService;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionExecutionContext;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionExecutionRequest;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionExecutor;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionExecutorRegistry;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicActionOperations;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionLevel;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionCategory;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionExecutorType;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.SqlLogger;
import org.jdbi.v3.core.statement.SqlStatements;
import org.jdbi.v3.core.statement.StatementContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = DynamicSchemaServiceIT.TestApplication.class)
class DynamicSchemaServiceIT {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("muyun.database.default-schema", () -> "public");
    }

    private final DynamicSchemaService schemaService;
    private final IDatabaseOperations<?> operations;
    private final DataSource dataSource;
    private final DynamicTransactionProbe transactionProbe;

    @Autowired
    DynamicSchemaServiceIT(DynamicSchemaService schemaService,
                           IDatabaseOperations<?> operations,
                           DataSource dataSource,
                           DynamicTransactionProbe transactionProbe) {
        this.schemaService = schemaService;
        this.operations = operations;
        this.dataSource = dataSource;
        this.transactionProbe = transactionProbe;
    }

    @Test
    void approvalSummaryCommandMustPreserveTenantVersionBusinessValuesAndChangeEvents() {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String module = "test.approval_" + suffix;
        EntityDefinition entity = new EntityDefinition("entry", "approval_command_" + suffix, "Approval", List.of(
                FieldDefinition.string("title", "Title"))).withCapabilities(EntityCapability.APPROVAL);
        schemaService.ensureTable(entity);
        List<RuntimeEvent> events = new ArrayList<>();
        try (DynamicRecordRuntime runtime = DynamicRecordRuntime.builder(operations).eventPublisher(events::add).build();
             var tenant = TenantContext.use("tenant-approval");
             var actor = net.ximatai.muyun.spring.common.identity.CurrentUserContext.use(
                     CurrentUser.tenantUser("approver", "Approver", "tenant-approval"))) {
            runtime.register(new ModuleDefinition(module, "Approval", List.of(entity)));
            DynamicRecordService records = new DynamicRecordService(runtime);
            DynamicRecord incoming = records.newRecord(module, "entry").setValue("title", "Business");
            incoming.setApprovalStatus("forged");
            String id = records.create(module, "entry", incoming);
            assertThat(records.select(module, "entry", id).getApprovalStatus()).isNull();
            DynamicRecord stale = records.select(module, "entry", id);
            assertThat(records.actionAvailability(module, "update", stale).available()).isTrue();
            Instant submittedAt = Instant.parse("2026-10-07T01:02:03.123456789Z");
            assertThat(records.writeApprovalState(module, "entry", id,
                    net.ximatai.muyun.spring.common.platform.PlatformAction.UPDATE.executionPolicy(),
                    new net.ximatai.muyun.spring.ability.ApprovalState("instance", "processing", "submitter", submittedAt, null)))
                    .isEqualTo(1);
            DynamicRecord saved = records.select(module, "entry", id);
            // A client draft (even a stale pre-submission draft) cannot fake the stored approval boundary.
            assertThat(records.actionAvailability(module, "update", stale).available()).isFalse();
            assertThat(records.actionAvailability(module, "update", stale).messageSource().sourceId())
                    .isEqualTo("platform.approval.update-unavailable");
            assertThat(records.recordActionAvailability(module, "entry", List.of("update", "delete"), List.of(id)))
                    .singleElement().satisfies(availability -> {
                        assertThat(availability.actions().get("update").available()).isFalse();
                        assertThat(availability.actions().get("update").message()).contains("不可直接修改");
                        assertThat(availability.actions().get("update").messageSource().sourceId())
                                .isEqualTo("platform.approval.update-unavailable");
                        assertThat(availability.actions().get("delete").available()).isTrue();
                    });
            assertThat(saved.getApprovalStatus()).isEqualTo("processing");
            assertThat(saved.getApprovalInstanceId()).isEqualTo("instance");
            assertThat(saved.getApprovalSubmittedAt()).isEqualTo(Instant.parse("2026-10-07T01:02:03Z"));
            assertThat(saved.getApprovalCompletedAt()).isNull();
            assertThat(saved.getValue("title")).isEqualTo("Business");
            assertThat(saved.getTenantId()).isEqualTo("tenant-approval");
            assertThat(saved.getVersion()).isEqualTo(stale.getVersion() + 1);
            assertThat(saved.getUpdatedBy()).isEqualTo("approver");
            assertThat(events.getLast().mutationSource()).isEqualTo(net.ximatai.muyun.spring.ability.event.RuntimeMutationSource.SYSTEM);
            assertThat(events.getLast().tenantId()).isEqualTo("tenant-approval");
            assertThat(events.getLast().systemContext()).isTrue();
            assertThat(TenantContext.isSystem()).isFalse();
            assertThatThrownBy(() -> records.writeApprovalBusiness(module, "entry", stale)).isInstanceOf(OptimisticLockException.class);
            saved.setApprovalStatus("forged");
            assertThatThrownBy(() -> records.update(module, "entry", saved)).hasMessageContaining("不可直接修改");
            records.writeApprovalBusiness(module, "entry", saved);
            assertThat(records.select(module, "entry", id).getApprovalStatus()).isEqualTo("processing");
            try (var foreign = TenantContext.use("foreign")) {
                assertThat(records.writeApprovalState(module, "entry", id,
                        net.ximatai.muyun.spring.common.platform.PlatformAction.UPDATE.executionPolicy(),
                        net.ximatai.muyun.spring.ability.ApprovalState.empty())).isZero();
            }
            assertThat(records.select(module, "entry", id).getApprovalStatus()).isEqualTo("processing");
            Instant completedAt = Instant.parse("2026-10-07T02:03:04.987654321Z");
            records.writeApprovalState(module, "entry", id,
                    net.ximatai.muyun.spring.common.platform.PlatformAction.UPDATE.executionPolicy(),
                    new net.ximatai.muyun.spring.ability.ApprovalState("instance", "approved", "submitter", submittedAt, completedAt));
            var completed = records.select(module, "entry", id);
            assertThat(records.actionAvailability(module, "update", completed).available()).isFalse();
            assertThat(records.recordActionAvailability(module, "entry", List.of("update"), List.of(id)))
                    .singleElement().satisfies(availability -> assertThat(availability.actions().get("update").available()).isFalse());
            assertThatThrownBy(() -> records.update(module, "entry", completed)).hasMessageContaining("不可直接修改");
            assertThat(completed.getApprovalSubmittedAt()).isEqualTo(Instant.parse("2026-10-07T01:02:03Z"));
            assertThat(completed.getApprovalCompletedAt()).isEqualTo(Instant.parse("2026-10-07T02:03:04Z"));
            records.writeApprovalState(module, "entry", id,
                    net.ximatai.muyun.spring.common.platform.PlatformAction.UPDATE.executionPolicy(),
                    net.ximatai.muyun.spring.ability.ApprovalState.empty());
            assertThat(records.select(module, "entry", id).getApprovalInstanceId()).isNull();
            assertThat(records.actionAvailability(module, "update", records.select(module, "entry", id)).available()).isTrue();
            assertThat(records.recordActionAvailability(module, "entry", List.of("update"), List.of(id)))
                    .singleElement().satisfies(availability -> assertThat(availability.actions().get("update").available()).isTrue());
        }
    }

    @Test
    void trustedServiceActionCanUpdateProcessingRecordWithoutGrantingOrdinaryEditing() {
        checkApprovalBusinessAction("processing");
    }

    @Test
    void registeredRecordActionCarriesItsActualPolicyAndRestoresTheCallerAfterSuccessAndFailure() {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String module = "test.action_context_" + suffix;
        var entity = new EntityDefinition("entry", "action_context_" + suffix, "Action context",
                List.of(FieldDefinition.string("title", "Title"))).withCapabilities(EntityCapability.DATA_SCOPE);
        schemaService.ensureTable(entity);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var executor = new DynamicActionExecutor() {
            @Override public String executorKey() { return "workflow-context"; }
            @Override public Object execute(DynamicActionExecutionContext context, DynamicActionExecutionRequest request) {
                var actual = net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder.current().orElseThrow();
                assertThat(actual.moduleAlias()).isEqualTo(module);
                assertThat(actual.recordIds()).containsExactly(request.recordId());
                assertThat(actual.actionPolicy().actionCode()).isEqualTo("startCollaboration");
                assertThat(actual.actionPolicy().actionAuth()).isTrue();
                assertThat(actual.actionPolicy().requiresDataScope()).isTrue();
                assertThat(CurrentUserContext.currentUser().orElseThrow().userId()).isEqualTo("operator");
                assertThat(TenantContext.currentTenantId()).contains("action-tenant");
                calls.incrementAndGet();
                if (request.payload().containsKey("fail")) throw new IllegalStateException("domain failed");
                return "started";
            }
        };
        var action = new EntityActionDefinition("entry", "startCollaboration", "Start collaboration", true,
                EntityActionLevel.RECORD, EntityActionCategory.CUSTOM, null, true, true, null, null, null,
                EntityActionExecutorType.SERVICE, executor.executorKey());
        try (var runtime = DynamicRecordRuntime.builder(operations)
                    .actionExecutorRegistry(new DynamicActionExecutorRegistry(List.of(executor))).build();
             var tenant = TenantContext.use("action-tenant");
             var actor = CurrentUserContext.use(CurrentUser.tenantUser("operator", "Operator", "action-tenant"))) {
            runtime.register(ModuleDefinition.builder(module, "Collaboration").entities(List.of(entity)).actions(List.of(action)).build());
            var records = new DynamicRecordService(runtime);
            String id = records.create(module, "entry", records.newRecord(module, "entry").setValue("title", "original"));
            var outer = net.ximatai.muyun.spring.common.platform.ActionExecutionContext.ofPlatformAction(
                    "other.module", PlatformAction.VIEW, java.util.Set.of("other-record"), CurrentUserContext.currentUser());
            try (var caller = net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder.use(outer)) {
                assertThat(records.executeAction(module, action.actionCode(), DynamicActionExecutionRequest.id(id)).value()).isEqualTo("started");
                assertThat(net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder.current()).contains(outer);
                assertThatThrownBy(() -> records.executeAction(module, action.actionCode(), DynamicActionExecutionRequest.id(id).withPayload(Map.of("fail", true))))
                        .hasMessageContaining("domain failed");
                assertThat(net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder.current()).contains(outer);
                var denied = new DynamicRecordService(runtime, context -> { throw new PlatformException("action denied"); },
                        new net.ximatai.muyun.spring.common.platform.AllowAllDataScopeCriteriaService());
                assertThatThrownBy(() -> denied.executeAction(module, action.actionCode(), DynamicActionExecutionRequest.id(id)))
                        .hasMessageContaining("action denied");
                assertThat(calls.get()).isEqualTo(2);
                assertThat(net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder.current()).contains(outer);
            }
            assertThat(net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder.current()).isEmpty();
        }
    }

    @Test
    void trustedServiceActionCanUpdateApprovedRecordWithoutLeakingItsAuthority() {
        checkApprovalBusinessAction("approved");
    }

    private void checkApprovalBusinessAction(String approvalStatus) {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String module = "test.trusted_action_" + suffix;
        var entity = new EntityDefinition("entry", "trusted_action_" + suffix, "Approval action",
                List.of(FieldDefinition.string("title", "Title"))).withCapabilities(EntityCapability.APPROVAL);
        schemaService.ensureTable(entity);
        var retained = new java.util.concurrent.atomic.AtomicReference<DynamicActionOperations>();
        var executor = new DynamicActionExecutor() {
            @Override public String executorKey() { return "complete-business"; }
            @Override public Object execute(DynamicActionExecutionContext context, DynamicActionExecutionRequest request) {
                throw new UnsupportedOperationException("business action requires standard operations");
            }
            @Override public Object execute(DynamicActionExecutionContext context, DynamicActionExecutionRequest request,
                                            DynamicActionOperations actionOperations) {
                retained.set(actionOperations);
                String target = (String) request.payload().getOrDefault("target", request.recordId());
                var record = actionOperations.select(target);
                record.setValue("title", request.payload().getOrDefault("title", "completed"));
                record.setApprovalStatus("forged");
                if (request.payload().containsKey("tenant")) record.setTenantId((String) request.payload().get("tenant"));
                if (request.payload().containsKey("version")) record.setVersion((Integer) request.payload().get("version"));
                return actionOperations.update(record);
            }
        };
        var action = new EntityActionDefinition("entry", "completeBusiness", "Complete business", true,
                EntityActionLevel.RECORD, EntityActionCategory.CUSTOM, null, true, false, null, null, null,
                EntityActionExecutorType.SERVICE, executor.executorKey());
        List<RuntimeEvent> events = new ArrayList<>();
        try (var runtime = DynamicRecordRuntime.builder(operations).eventPublisher(events::add)
                .actionExecutorRegistry(new DynamicActionExecutorRegistry(List.of(executor))).build();
             var tenant = TenantContext.use("trusted-tenant");
             var actor = net.ximatai.muyun.spring.common.identity.CurrentUserContext.use(
                     CurrentUser.tenantUser("operator", "Operator", "trusted-tenant"))) {
            runtime.register(ModuleDefinition.builder(module, "Approval action").entities(List.of(entity))
                    .actions(List.of(action)).build());
            var records = new DynamicRecordService(runtime);
            String id = records.create(module, "entry", records.newRecord(module, "entry").setValue("title", "initial"));
            String otherId = records.create(module, "entry", records.newRecord(module, "entry").setValue("title", "other"));
            var policy = net.ximatai.muyun.spring.common.platform.PlatformAction.UPDATE.executionPolicy();
            for (String target : List.of(id, otherId)) records.writeApprovalState(module, "entry", target, policy,
                    new net.ximatai.muyun.spring.ability.ApprovalState("instance", approvalStatus, "submitter", Instant.now(), null));
            var before = records.select(module, "entry", id);
            assertThatThrownBy(() -> records.executeAction(module, action.actionCode(), DynamicActionExecutionRequest.id(id)))
                    .hasMessageContaining("不可直接修改");
            assertThatThrownBy(() -> records.executeApprovalBusinessAction(module, action.actionCode(), id, Map.of("target", otherId)))
                    .hasMessageContaining("不可直接修改");
            assertThatThrownBy(() -> records.executeApprovalBusinessAction(module, action.actionCode(), id, Map.of("tenant", "foreign")))
                    .hasMessageContaining("租户不可修改");
            assertThatThrownBy(() -> records.executeApprovalBusinessAction(module, action.actionCode(), id,
                    Map.of("version", before.getVersion() - 1))).hasRootCauseInstanceOf(OptimisticLockException.class);
            var denied = new DynamicRecordService(runtime, context -> { throw new PlatformException("action denied"); },
                    new net.ximatai.muyun.spring.common.platform.AllowAllDataScopeCriteriaService());
            assertThatThrownBy(() -> denied.executeApprovalBusinessAction(module, action.actionCode(), id, Map.of()))
                    .hasMessageContaining("action denied");
            try (var foreign = TenantContext.use("foreign")) {
                assertThatThrownBy(() -> records.executeApprovalBusinessAction(module, action.actionCode(), id, Map.of()))
                        .hasMessageContaining("不属于当前租户");
            }
            var otherBefore = records.select(module, "entry", otherId);
            var redirecting = new DynamicRecordService(runtime, new AllowAllActionExecutionPolicyService(),
                    new net.ximatai.muyun.spring.common.platform.AllowAllDataScopeCriteriaService(),
                    new net.ximatai.muyun.spring.dynamic.runtime.DynamicRecordMutationCoordinator() {
                        @Override public void beforeUpdate(String moduleAlias, String entityAlias,
                                                           DynamicRecord stored, DynamicRecord incoming) {
                            incoming.setId(otherId);
                        }
                    });
            assertThatThrownBy(() -> redirecting.executeApprovalBusinessAction(module, action.actionCode(), id, Map.of()))
                    .hasMessageContaining("绑定的记录不可修改");
            var otherAfter = records.select(module, "entry", otherId);
            assertThat(otherAfter.getValue("title")).isEqualTo("other");
            assertThat(otherAfter.getVersion()).isEqualTo(otherBefore.getVersion());
            assertThat(otherAfter.getApprovalStatus()).isEqualTo(approvalStatus);
            assertThat(records.select(module, "entry", id).getValue("title")).isEqualTo("initial");
            assertThat(records.executeApprovalBusinessAction(module, action.actionCode(), id, Map.of()).value()).isEqualTo(1);
            var updated = records.select(module, "entry", id);
            assertThat(updated.getValue("title")).isEqualTo("completed");
            assertThat(updated.getApprovalStatus()).isEqualTo(approvalStatus);
            assertThat(updated.getApprovalInstanceId()).isEqualTo("instance");
            assertThat(updated.getVersion()).isEqualTo(before.getVersion() + 1);
            assertThat(updated.getUpdatedBy()).isEqualTo("operator");
            assertThat(records.select(module, "entry", otherId).getValue("title")).isEqualTo("other");
            assertThat(events).anySatisfy(event -> {
                assertThat(event.mutationSource()).isEqualTo(net.ximatai.muyun.spring.ability.event.RuntimeMutationSource.ACTION);
                assertThat(event.tenantId()).isEqualTo("trusted-tenant");
            });
            assertThatThrownBy(() -> retained.get().update(updated)).hasMessageContaining("不可直接修改");
            assertThatThrownBy(() -> records.executeAction(module, action.actionCode(), DynamicActionExecutionRequest.id(id)))
                    .hasMessageContaining("不可直接修改");
        }
    }

    @Test
    void shouldPersistTypedGenericJsonDefaultsAndPartialUpdatesWithoutDoubleEncoding() {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String module = "demo.json_defaults_" + suffix;
        EntityDefinition entity = new EntityDefinition("entry", "app_json_defaults_" + suffix, "JSON defaults", List.of(
                FieldDefinition.of("payload", FieldType.JSON, "Payload").defaultValue("{\"mode\":\"new\",\"items\":[1,\"two\"]}"),
                FieldDefinition.of("items", FieldType.JSON, "Items").defaultValue("[1,\"two\"]"),
                FieldDefinition.of("text", FieldType.JSON, "Text").defaultValue("\"{\\\"raw\\\":true}\""),
                FieldDefinition.of("number", FieldType.JSON, "Number").defaultValue("0.123456789012345678901"),
                FieldDefinition.of("flag", FieldType.JSON, "Flag").defaultValue("true"),
                FieldDefinition.of("nullable", FieldType.JSON, "Nullable").defaultValue("null"),
                FieldDefinition.of("nullText", FieldType.JSON, "Null text").column("null_text").defaultValue("\"null\"")));
        schemaService.ensureTable(entity);
        try (DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations)) {
            runtime.register(new ModuleDefinition(module, "JSON defaults", List.of(entity)));
            DynamicRecordService records = new DynamicRecordService(runtime);
            String id = records.create(module, "entry", records.newRecord(module, "entry"));
            DynamicRecord stored = records.select(module, "entry", id);
            assertThat(stored.getValue("payload")).isEqualTo(Map.of("mode", "new", "items", List.of(1, "two")));
            assertThat(stored.getValue("items")).isEqualTo(List.of(1, "two"));
            assertThat(stored.getValue("text")).isEqualTo("{\"raw\":true}");
            assertThat(stored.getValue("number")).isEqualTo(new java.math.BigDecimal("0.123456789012345678901"));
            assertThat(stored.getValue("flag")).isEqualTo(true);
            assertThat(stored.getValue("nullable")).isNull();
            assertThat(stored.getValue("nullText")).isEqualTo("null");
            // The original default was raw JSON text. Its SQL JSON value must remain unchanged.
            assertThat(operations.row("SELECT payload::jsonb = CAST(:original AS jsonb) AS same_json FROM "
                    + entity.tableName() + " WHERE id = :id", Map.of("id", id,
                    "original", "{\"mode\":\"new\",\"items\":[1,\"two\"]}")).get("same_json")).isEqualTo(true);
            DynamicRecord patch = records.newRecord(module, "entry")
                    .setValue("payload", Map.of("changed", true))
                    .setValue("items", List.of("updated"))
                    .setValue("text", "plain text")
                    .setValue("nullText", null);
            patch.setId(id); patch.setVersion(stored.getVersion());
            assertThat(records.update(module, "entry", patch)).isEqualTo(1);
            DynamicRecord updated = records.select(module, "entry", id);
            assertThat(updated.getValue("payload")).isEqualTo(Map.of("changed", true));
            assertThat(updated.getValue("items")).isEqualTo(List.of("updated"));
            assertThat(updated.getValue("text")).isEqualTo("plain text");
            assertThat(updated.getValue("nullText")).isNull();
            assertThat(updated.getValue("number")).isEqualTo(stored.getValue("number"));
        }
    }

    @Test
    void shouldEnforceWriteRulesOnRealPartialUpdatesWithoutChangingNullability() {
        var both = new net.ximatai.muyun.spring.common.model.constraint.FieldWriteRules(true, true,
                net.ximatai.muyun.spring.common.model.constraint.TextNormalization.TRIM);
        var insertOnly = new net.ximatai.muyun.spring.common.model.constraint.FieldWriteRules(true, false,
                net.ximatai.muyun.spring.common.model.constraint.TextNormalization.NONE);
        var updateOnly = new net.ximatai.muyun.spring.common.model.constraint.FieldWriteRules(false, true,
                net.ximatai.muyun.spring.common.model.constraint.TextNormalization.NONE);
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        EntityDefinition entity = new EntityDefinition("entry", "app_write_rules_" + suffix, "Write rules",
                List.of(FieldDefinition.string("code", "Code").writeRules(both)
                                .defaultValue("  GENERATED  ").validationRegex("[A-Z]+"),
                        FieldDefinition.string("token", "Token").writeRules(insertOnly),
                        FieldDefinition.string("reason", "Reason").writeRules(updateOnly),
                        FieldDefinition.string("note", "Note")));
        schemaService.ensureTable(entity);
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        String module = "demo.write_rules_" + suffix;
        runtime.register(new ModuleDefinition(module, "Write rules", List.of(entity)));
        DynamicRecordService service = new DynamicRecordService(runtime);
        DynamicRecord inserted = service.newRecord(module, "entry").setValue("token", "secret ");
        inserted.setId("preallocated-" + suffix);
        String id = service.create(module, "entry", inserted);
        assertThat(service.select(module, "entry", id).getValue("code")).isEqualTo("GENERATED");
        assertThat(service.select(module, "entry", id).getValue("token")).isEqualTo("secret ");
        assertThat(service.select(module, "entry", id).getValue("reason")).isNull();

        DynamicRecord patch = service.newRecord(module, "entry").setValue("note", "changed");
        patch.setId(id);
        patch.setVersion(0);
        assertThatThrownBy(() -> service.update(module, "entry", patch)).hasMessageContaining("reason");
        patch.setVersion(0);
        patch.setValue("reason", "edited").setValue("token", null);
        assertThat(service.update(module, "entry", patch)).isEqualTo(1);
        DynamicRecord saved = service.select(module, "entry", id);
        assertThat(saved.getValue("code")).isEqualTo("GENERATED");
        assertThat(saved.getValue("token")).isNull();
        assertThat(patch.explicitFieldCodes()).doesNotContain("code");
        assertThat(patch.getPlatformValues()).doesNotContainKey("code");

        DynamicRecord clear = service.newRecord(module, "entry").setValue("code", null);
        clear.setId(id);
        clear.setVersion(saved.getVersion());
        assertThatThrownBy(() -> service.update(module, "entry", clear)).hasMessageContaining("code");
        assertThat(service.select(module, "entry", id).getValue("code")).isEqualTo("GENERATED");
        assertThatThrownBy(() -> service.create(module, "entry", service.newRecord(module, "entry")))
                .hasMessageContaining("token");
    }

    @Test
    void shouldAggregateOnlyTheFilteredTenantRowsOnRealDatabase() {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        EntityDefinition entity = new EntityDefinition("summary_entry", "app_summary_it_" + suffix, "汇总测试",
                List.of(FieldDefinition.string("code", "编码"), FieldDefinition.decimal("amount", "金额")));
        schemaService.ensureTable(entity);
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        runtime.register(new ModuleDefinition("demo.summary_" + suffix, "汇总测试", List.of(entity)));
        DynamicRecordService service = new DynamicRecordService(runtime);
        String module = "demo.summary_" + suffix;
        try (TenantContext.Scope ignored = TenantContext.use("summary-a-" + suffix)) {
            service.create(module, "summary_entry", service.newRecord(module, "summary_entry")
                    .setValue("code", "included").setValue("amount", new BigDecimal("10.25")));
            service.create(module, "summary_entry", service.newRecord(module, "summary_entry")
                    .setValue("code", "included").setValue("amount", new BigDecimal("20.75")));
            service.create(module, "summary_entry", service.newRecord(module, "summary_entry")
                    .setValue("code", "excluded").setValue("amount", new BigDecimal("99.99")));
            assertAggregateAmount(service, module, new BigDecimal("31.00"));
        }
        try (TenantContext.Scope ignored = TenantContext.use("summary-b-" + suffix)) {
            service.create(module, "summary_entry", service.newRecord(module, "summary_entry")
                    .setValue("code", "included").setValue("amount", new BigDecimal("100.00")));
            assertAggregateAmount(service, module, new BigDecimal("100.00"));
        }
    }

    private static void assertAggregateAmount(DynamicRecordService service, String module, BigDecimal expected) {
        List<Map<String, Object>> result = service.aggregate(module, "summary_entry", Criteria.of().eq("code", "included"),
                AggregateQuery.of(List.of(AggregateSelection.of("amountTotal", AggregateOperation.SUM, "amount"))));
        assertThat(result).singleElement().satisfies(row -> assertThat((BigDecimal) row.get("amountTotal"))
                .isEqualByComparingTo(expected));
    }

    @Test
    void shouldGroupCountAndSumOnlyCurrentTenantFilteredRowsIncludingNullGroup() {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        EntityDefinition entity = new EntityDefinition("group_entry", "app_group_summary_it_" + suffix, "分组汇总测试",
                List.of(FieldDefinition.string("code", "编码"), FieldDefinition.string("status", "状态"),
                        FieldDefinition.decimal("amount", "金额")));
        schemaService.ensureTable(entity);
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        runtime.register(new ModuleDefinition("demo.group_summary_" + suffix, "分组汇总测试", List.of(entity)));
        DynamicRecordService service = new DynamicRecordService(runtime);
        String module = "demo.group_summary_" + suffix;
        try (TenantContext.Scope ignored = TenantContext.use("group-a-" + suffix)) {
            service.create(module, "group_entry", service.newRecord(module, "group_entry")
                    .setValue("code", "included").setValue("status", "draft").setValue("amount", new BigDecimal("10")));
            service.create(module, "group_entry", service.newRecord(module, "group_entry")
                    .setValue("code", "included").setValue("status", "draft").setValue("amount", new BigDecimal("20")));
            service.create(module, "group_entry", service.newRecord(module, "group_entry")
                    .setValue("code", "included").setValue("status", "approved").setValue("amount", new BigDecimal("7.5")));
            service.create(module, "group_entry", service.newRecord(module, "group_entry")
                    .setValue("code", "included").setValue("amount", new BigDecimal("3")));
            service.create(module, "group_entry", service.newRecord(module, "group_entry")
                    .setValue("code", "excluded").setValue("status", "draft").setValue("amount", new BigDecimal("99")));
            List<Map<String, Object>> rows = service.aggregate(module, "group_entry", Criteria.of().eq("code", "included"),
                    AggregateQuery.groupBy(List.of("status"), List.of(AggregateSelection.count("count"),
                            AggregateSelection.of("sum", AggregateOperation.SUM, "amount"))));
            assertThat(rows).extracting(row -> row.get("status"), row -> row.get("count"),
                            row -> ((BigDecimal) row.get("sum")).stripTrailingZeros().toPlainString())
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple("draft", 2L, "30"),
                            org.assertj.core.groups.Tuple.tuple("approved", 1L, "7.5"),
                            org.assertj.core.groups.Tuple.tuple(null, 1L, "3"));
        }
        try (TenantContext.Scope ignored = TenantContext.use("group-b-" + suffix)) {
            service.create(module, "group_entry", service.newRecord(module, "group_entry")
                    .setValue("code", "included").setValue("status", "draft").setValue("amount", new BigDecimal("100")));
            List<Map<String, Object>> rows = service.aggregate(module, "group_entry", Criteria.of().eq("code", "included"),
                    AggregateQuery.groupBy(List.of("status"), List.of(AggregateSelection.count("count"),
                            AggregateSelection.of("sum", AggregateOperation.SUM, "amount"))));
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.get("status")).isEqualTo("draft");
                assertThat(row.get("count")).isEqualTo(1L);
                assertThat((BigDecimal) row.get("sum")).isEqualByComparingTo("100");
            });
        }
    }

    @Test
    void permissionOperationsPersistStandardRelationsAndRejectStaleWrites() {
        EntityDefinition entity = new EntityDefinition("permission_entry", "app_permissions_it", "权限测试",
                List.of(FieldDefinition.string("title", "标题")), Set.of(EntityCapability.DATA_SCOPE));
        schemaService.ensureTable(entity);
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        runtime.register(new ModuleDefinition("demo.permissions", "权限测试", List.of(entity)));
        DynamicRecordService service = new DynamicRecordService(runtime);
        try (var ignored = TenantContext.use("permissions-" + java.util.UUID.randomUUID())) {
            DynamicRecord input = service.newRecord("demo.permissions", "permission_entry").setValue("title", "记录");
            input.setAuthUserId("owner"); input.setAuthMemberIds("old");
            String id = service.create("demo.permissions", "permission_entry", input);
            var gateway = service.entity("demo.permissions", "permission_entry");
            DynamicRecord loaded = gateway.select(id);
            Integer initialVersion = loaded.getVersion();
            net.ximatai.muyun.spring.ability.permission.RecordPermissionChanges.apply(loaded,
                    new net.ximatai.muyun.spring.ability.permission.RecordPermissionChange(initialVersion,
                            net.ximatai.muyun.spring.ability.permission.RecordPermissionChange.Operation.TRANSFER,
                            null, List.of("next"), null, true));
            loaded.setValue("title", "不应随权限写入变更");
            assertThat(gateway.updatePermissions(
                    net.ximatai.muyun.spring.ability.permission.RecordPermissionWrite.from(loaded))).isEqualTo(1);
            DynamicRecord saved = gateway.select(id);
            assertThat(saved.getValue("title")).isEqualTo("记录");
            assertThat(saved.getAuthUserId()).isEqualTo("next");
            assertThat(saved.getAuthMemberIds()).isEqualTo("old,owner");
            saved.setVersion(initialVersion);
            assertThatThrownBy(() -> gateway.updatePermissions(
                    net.ximatai.muyun.spring.ability.permission.RecordPermissionWrite.from(saved)))
                    .isInstanceOf(OptimisticLockException.class);
            assertThat(gateway.select(id).getAuthUserId()).isEqualTo("next");
        }
    }

    @Test
    void readsAndFiltersAuditFieldsFromExistingStandardColumns() {
        EntityDefinition entity = new EntityDefinition("audit_entry", "app_audit_fields_it", "审计测试",
                List.of(FieldDefinition.string("title", "标题")));
        schemaService.ensureTable(entity);
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        runtime.register(new ModuleDefinition("demo.audit_fields", "审计测试", List.of(entity)));
        DynamicRecordService service = new DynamicRecordService(runtime);
        try (var ignored = TenantContext.use("audit-" + java.util.UUID.randomUUID())) {
            DynamicRecord input = service.newRecord("demo.audit_fields", "audit_entry").setValue("title", "记录");
            input.setCreatedBy("audit-user");
            String id = service.create("demo.audit_fields", "audit_entry", input);
            Criteria criteria = new net.ximatai.muyun.spring.dynamic.runtime.DynamicQueryCriteriaBuilder(entity)
                    .build(List.of(new DynamicQueryCondition("createdBy", DynamicQueryOperator.EQ, List.of("audit-user"))));
            DynamicRecordDao dao = new DynamicRecordDao(operations, entity);
            var rows = dao.query(criteria, PageRequest.of(1, 20), Sort.desc("createdAt"));
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.getId()).isEqualTo(id);
                assertThat(row.getValue("createdBy")).isEqualTo("audit-user");
                assertThat(row.getValue("createdAt")).isInstanceOf(Instant.class);
            });
            schemaService.ensureTable(entity);
        }
    }

    @Test
    void shouldCreateDynamicTableAndKeepSecondEnsureSchemaStable() throws Exception {
        EntityDefinition entity = new EntityDefinition(
                "contract",
                "app_contract",
                "Contract",
                List.of(
                        FieldDefinition.string("code", "Code").length(64).required().unique(),
                        FieldDefinition.string("name", "Name").length(128).required(),
                        FieldDefinition.decimal("amount", "Amount").precision(18, 2),
                        FieldDefinition.timestamp("signedAt", "Signed At").column("signed_at").indexed()
                )
        );

        assertThat(schemaService.ensureTable(entity)).isTrue();
        TableShape firstShape;
        try (Connection connection = dataSource.getConnection()) {
            firstShape = tableShape(connection, "app_contract");
        }

        schemaService.ensureTable(entity);

        try (Connection connection = dataSource.getConnection()) {
            TableShape secondShape = tableShape(connection, "app_contract");
            assertThat(secondShape).isEqualTo(firstShape);
            assertThat(secondShape.columns())
                    .contains("id", "tenant_id", "version", "deleted", "created_by", "created_at", "updated_by", "updated_at",
                            "code", "name", "amount", "signed_at");
            assertThat(secondShape.primaryKeys()).containsExactly("id");
            assertThat(secondShape.uniqueIndexColumns()).contains(List.of("tenant_id", "code"));
        }
    }

    @Test
    void shouldReconcileTransactionalDdlAfterAnotherConnectionReloadsTheSharedSchemaCache() throws Exception {
        String tableName = "app_schema_cache_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        EntityDefinition entity = new EntityDefinition("cache_tx", tableName, "Cache Tx",
                List.of(FieldDefinition.string("code", "Code")));
        transactionProbe.ensureTwiceWithCommittedSchemaDiscovery(schemaService, operations, entity, false);
        try (Connection connection = dataSource.getConnection()) {
            assertThat(tableShape(connection, tableName).columns()).contains("id", "code");
        }
    }

    @Test
    void shouldKeepTransactionalSchemaWhenAnotherConnectionDiscoversBeforePlanning() throws Exception {
        String tableName = "app_schema_window_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        EntityDefinition entity = new EntityDefinition("cache_window", tableName, "Cache Window",
                List.of(FieldDefinition.string("code", "Code")));
        var mapper = new DynamicTableMapper() {
            private int calls;
            @Override
            public net.ximatai.muyun.database.core.builder.TableWrapper toTable(EntityDefinition definition) {
                if (++calls == 2) {
                    // Reload the shared cache immediately before the next schema plan is discovered.
                    java.util.concurrent.CompletableFuture.runAsync(() -> {
                        operations.resetDBInfo();
                        operations.getDBInfo();
                    }).join();
                }
                return super.toTable(definition);
            }
        };
        var isolated = new DynamicSchemaService(operations, mapper,
                new net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinitionValidator());
        transactionProbe.ensureTwiceWithCommittedSchemaDiscovery(isolated, operations, entity, false);
        try (Connection connection = dataSource.getConnection()) {
            assertThat(tableShape(connection, tableName).columns()).contains("id", "code");
        }
    }

    @Test
    void shouldRollbackRepeatedSchemaEnsureAfterAnotherConnectionReloadsTheSharedSchemaCache() throws Exception {
        String tableName = "app_schema_rollback_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        EntityDefinition entity = new EntityDefinition("cache_rollback", tableName, "Cache Rollback",
                List.of(FieldDefinition.string("code", "Code")));
        assertThatThrownBy(() -> transactionProbe.ensureTwiceWithCommittedSchemaDiscovery(schemaService, operations, entity, true))
                .isInstanceOf(IllegalStateException.class).hasMessage("rollback repeated schema ensure");
        try (Connection connection = dataSource.getConnection();
             var query = connection.prepareStatement("select count(*) from information_schema.tables where table_schema = 'public' and table_name = ?")) {
            query.setString(1, tableName);
            try (var result = query.executeQuery()) {
                result.next();
                assertThat(result.getInt(1)).isZero();
            }
        }
        assertThat(schemaService.ensureTable(entity)).isTrue();
    }

    @Test
    void shouldRollbackSchemaEnsureInsideSpringTransaction() throws Exception {
        String tableName = "app_schema_tx_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        EntityDefinition entity = new EntityDefinition("schema_tx", tableName, "Schema Tx",
                List.of(FieldDefinition.string("code", "Code")));

        assertThatThrownBy(() -> transactionProbe.ensureTableThenFail(schemaService, entity))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("rollback schema ensure");

        try (Connection connection = dataSource.getConnection();
             java.sql.PreparedStatement statement = connection.prepareStatement("""
                     select count(*) from information_schema.tables
                     where table_schema = 'public' and table_name = ?
                     """)) {
            statement.setString(1, tableName);
            try (java.sql.ResultSet result = statement.executeQuery()) {
                result.next();
                assertThat(result.getInt(1)).isZero();
            }
        }
    }

    @Test
    void shouldApplyChildReferenceDeletionPoliciesThroughDynamicRecordServiceOnRealDatabase() {
        assertChildReferenceDeletionPolicy(ReferenceTargetUnavailablePolicy.CASCADE_DELETE);
        assertChildReferenceDeletionPolicy(ReferenceTargetUnavailablePolicy.RESTRICT);
        assertChildReferenceDeletionPolicy(ReferenceTargetUnavailablePolicy.PRESERVE_HISTORY);
    }

    @Test
    void strictReferenceMustValidateDynamicTargetStateOnPartialUpdatesInRealDatabase() {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String moduleAlias = "sales.strict_" + suffix;
        EntityDefinition target = new EntityDefinition("target", "strict_target_" + suffix, "Target",
                List.of(FieldDefinition.titleField(), FieldDefinition.enabled()),
                Set.of(EntityCapability.REFERENCE, EntityCapability.ENABLE));
        EntityDefinition source = new EntityDefinition("source", "strict_source_" + suffix, "Source",
                List.of(FieldDefinition.string("targetId", "Target").column("target_id"),
                        FieldDefinition.string("note", "Note")));
        ModuleDefinition module = ModuleDefinition.builder(moduleAlias, "Strict references")
                .entities(List.of(target, source))
                .references(List.of(EntityReferenceDefinition.to("source", "targetId", moduleAlias + ".target")
                        .withIntegrity(new ReferenceIntegrityPolicy(ReferenceTargetUnavailablePolicy.PRESERVE_HISTORY, true))))
                .build();
        try (DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
             var ignored = TenantContext.use("strict-tenant-" + suffix)) {
            new DynamicModuleRuntimeRefresher(schemaService, runtime).refresh(module);
            DynamicEntityService targets = runtime.entityService(moduleAlias, "target");
            DynamicEntityService sources = runtime.entityService(moduleAlias, "source");
            String targetId = targets.insert(new DynamicRecord(target).setValue("title", "Available"));
            String sourceId = sources.insert(new DynamicRecord(source).setValue("targetId", targetId).setValue("note", "Original"));
            DynamicRecord update = new DynamicRecord(source).setValue("note", "Updated");
            update.setId(sourceId);
            assertThat(sources.update(update)).isEqualTo(1);
            targets.disable(targetId);
            DynamicRecord denied = new DynamicRecord(source).setValue("note", "Must not persist");
            denied.setId(sourceId);
            assertThatThrownBy(() -> sources.update(denied)).isInstanceOf(PlatformException.class)
                    .satisfies(error -> assertThat(((PlatformException) error).details())
                            .containsEntry("referenceReason", "TARGET_DISABLED"));
            targets.delete(targetId);
            assertThatThrownBy(() -> sources.update(denied)).isInstanceOf(PlatformException.class)
                    .satisfies(error -> assertThat(((PlatformException) error).details())
                            .containsEntry("referenceReason", "TARGET_UNAVAILABLE"));
            assertThat(sources.select(sourceId).getValue("note")).isEqualTo("Updated");
        }
    }

    @Test
    void shouldMoveOnlyRecordsInsideDynamicTreeActionCriteriaScopeOnRealDatabase() {
        List<RuntimeEvent> events = new ArrayList<>();
        DynamicRecordRuntime runtime = DynamicRecordRuntime.builder(operations)
                .eventPublisher(events::add).build();
        new DynamicModuleRuntimeRefresher(schemaService, runtime).refresh(invoiceModule());
        events.clear();
        DynamicRecordService service = new DynamicRecordService(runtime);
        DynamicEntityService invoices = runtime.entityService("sales.invoice", "invoice");
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try (TenantContext.Scope ignored = TenantContext.use("tenant-tree-action-" + suffix)) {
            String parent = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "P-" + suffix).setValue("title", "Parent"));
            String a1 = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "A1-" + suffix).setValue("title", "First").setValue("parentId", parent));
            String a2 = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "A2-" + suffix).setValue("title", "Second").setValue("parentId", parent));
            String b1 = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "B1-" + suffix).setValue("title", "Outside").setValue("parentId", parent));
            // Exhaust the gap so TreeAbility must reorder the scoped sibling set.
            invoices.update(invoices.select(a2).setValue("sortOrder", Integer.MAX_VALUE));
            DynamicRecord bBefore = invoices.select(b1);
            List<String> before = invoices.children(parent).stream().map(DynamicRecord::getId).toList();
            Criteria scope = Criteria.of().in("code", List.of("P-" + suffix, "A1-" + suffix, "A2-" + suffix));

            service.moveInTreeFromAction("sales.invoice", "invoice", a1, a2, null, parent, scope, "tree-scope-it");

            assertThat(invoices.children(parent).stream().map(DynamicRecord::getId).toList())
                    .isNotEqualTo(before);
            assertThat(invoices.children(scope, parent)).extracting(DynamicRecord::getId).containsExactly(a2, a1);
            DynamicRecord bAfter = invoices.select(b1);
            assertThat(bAfter.getValue("sortOrder")).isEqualTo(bBefore.getValue("sortOrder"));
            assertThat(bAfter.getVersion()).isEqualTo(bBefore.getVersion());
            assertThat(events).singleElement().satisfies(event -> {
                assertThat(event.moduleAlias()).isEqualTo("sales.invoice");
                assertThat(event.recordId()).isEqualTo(a1);
                assertThat(event.traceId()).isEqualTo("tree-scope-it");
                assertThat(event.eventType().name()).isEqualTo("AFTER_UPDATE");
                assertThat(event.payload()).containsEntry("operation", "moveInTree");
            });
        }
    }

    @Test
    void shouldRejectEveryOutOfScopeDynamicTreeSortArgumentWithoutMutationOrEvent() {
        List<RuntimeEvent> events = new ArrayList<>();
        DynamicRecordRuntime runtime = DynamicRecordRuntime.builder(operations).eventPublisher(events::add).build();
        new DynamicModuleRuntimeRefresher(schemaService, runtime).refresh(invoiceModule());
        events.clear();
        DynamicRecordService service = new DynamicRecordService(runtime);
        DynamicEntityService invoices = runtime.entityService("sales.invoice", "invoice");
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try (TenantContext.Scope ignored = TenantContext.use("tenant-tree-boundary-" + suffix)) {
            String parent = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "P-" + suffix).setValue("title", "Parent"));
            String moving = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "M-" + suffix).setValue("title", "Moving").setValue("parentId", parent));
            String previous = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "N-" + suffix).setValue("title", "Neighbor").setValue("parentId", parent));
            String foreignParent = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "FP-" + suffix).setValue("title", "Foreign parent"));
            String foreignMoving = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "FM-" + suffix).setValue("title", "Foreign moving").setValue("parentId", foreignParent));
            String foreignPrevious = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "FN-" + suffix).setValue("title", "Foreign previous").setValue("parentId", foreignParent));
            List<String> snapshot = treeSnapshot(invoices);
            Criteria scope = Criteria.of().in("code", List.of("P-" + suffix, "M-" + suffix, "N-" + suffix));
            List<Runnable> attempts = List.of(
                    () -> service.moveInTreeFromAction("sales.invoice", "invoice", foreignMoving, previous, null, parent, scope, "boundary"),
                    () -> service.moveInTreeFromAction("sales.invoice", "invoice", moving, foreignPrevious, null, parent, scope, "boundary"),
                    () -> service.moveInTreeFromAction("sales.invoice", "invoice", moving, previous, foreignMoving, parent, scope, "boundary"),
                    () -> service.moveInTreeFromAction("sales.invoice", "invoice", moving, null, null, foreignParent, scope, "boundary"));
            for (Runnable attempt : attempts) {
                assertThatThrownBy(attempt::run).isInstanceOf(PlatformException.class).hasMessageContaining("outside tree sort scope");
                assertThat(treeSnapshot(invoices)).isEqualTo(snapshot);
                assertThat(events).isEmpty();
            }
        }
    }

    private List<String> treeSnapshot(DynamicEntityService invoices) {
        return invoices.list(Criteria.of(), PageRequest.of(1, Integer.MAX_VALUE), Sort.asc("id"))
                .stream().map(record -> record.getId() + ":" + record.getValue("parentId") + ":"
                        + record.getValue("sortOrder") + ":" + record.getVersion()).toList();
    }

    @Test
    void shouldRejectDynamicTreeSortWhenSortDataScopeDeniesRecords() {
        List<RuntimeEvent> events = new ArrayList<>();
        DynamicRecordRuntime runtime = DynamicRecordRuntime.builder(operations).eventPublisher(events::add).build();
        new DynamicModuleRuntimeRefresher(schemaService, runtime).refresh(invoiceModule());
        events.clear();
        DynamicEntityService invoices = runtime.entityService("sales.invoice", "invoice");
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try (TenantContext.Scope ignored = TenantContext.use("tenant-sort-data-scope-" + suffix)) {
            String parent = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "DSP-" + suffix).setValue("title", "Parent"));
            String moving = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "DSM-" + suffix).setValue("title", "Moving").setValue("parentId", parent));
            String neighbor = invoices.insert(runtime.newRecord("sales.invoice", "invoice").setValue("code", "DSN-" + suffix).setValue("title", "Neighbor").setValue("parentId", parent));
            List<String> before = treeSnapshot(invoices);
            DataScopeCriteriaService denySort = new DataScopeCriteriaService() {
                @Override public DataScopeCriteriaResult resolveReadScope(String module, String action, Criteria criteria, java.util.Optional<CurrentUser> user) {
                    return DataScopeCriteriaResult.restricted(Criteria.of().eq("code", "never"));
                }
                @Override public DataScopeCriteriaResult resolveReadScope(String module, ActionExecutionPolicy policy, Criteria criteria, java.util.Optional<CurrentUser> user) {
                    return DataScopeCriteriaResult.restricted(Criteria.of().eq("code", "never"));
                }
            };
            DynamicRecordService scoped = new DynamicRecordService(runtime, new AllowAllActionExecutionPolicyService(), denySort);
            assertThatThrownBy(() -> scoped.moveInTreeFromAction("sales.invoice", "invoice", moving,
                    neighbor, null, parent, Criteria.of().in("code", List.of("DSP-" + suffix, "DSM-" + suffix, "DSN-" + suffix)), "data-scope"))
                    .isInstanceOf(PlatformException.class).hasMessageContaining("record data permission denied");
            assertThat(treeSnapshot(invoices)).isEqualTo(before);
            assertThat(events).isEmpty();
        }
    }

    private void assertChildReferenceDeletionPolicy(ReferenceTargetUnavailablePolicy policy) {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String moduleAlias = "sales.deletion_" + suffix;
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        new DynamicModuleRuntimeRefresher(schemaService, runtime).refresh(
                deletionPolicyModule(moduleAlias, "app_invoice_deletion_" + suffix,
                        "app_invoice_line_deletion_" + suffix, policy));
        DynamicRecordService service = new DynamicRecordService(runtime);

        PlatformAbilityRuntime.configureReferenceDeletionGuard(dynamicReferenceGuard(runtime));
        try (TenantContext.Scope ignored = TenantContext.use("tenant-deletion-" + suffix)) {
            String invoiceId = service.create(moduleAlias, "invoice",
                    service.newRecord(moduleAlias, "invoice")
                            .setValue("code", "INV-" + policy)
                            .setValue("title", "Invoice " + policy));
            String lineId = service.create(moduleAlias, "invoice_line",
                    service.newRecord(moduleAlias, "invoice_line")
                            .setValue("title", "Line " + policy)
                            .setValue("invoiceId", invoiceId));

            DynamicRecord persistedLine = service.select(moduleAlias, "invoice_line", lineId);
            assertThat(persistedLine.getValue("invoiceId")).isEqualTo(invoiceId);
            assertThat(runtime.entityService(moduleAlias, "invoice_line").collectReferenceIdsByTarget(persistedLine))
                    .containsEntry(ReferenceTarget.of(moduleAlias, "invoice"), Set.of(invoiceId));
            assertThat(service.associationViewPage(moduleAlias, "invoice_line", lineId, "invoice",
                    Criteria.of(), PageRequest.of(1, 10)).getRecords())
                    .extracting(DynamicRecord::getId)
                    .containsExactly(invoiceId);

            if (policy == ReferenceTargetUnavailablePolicy.RESTRICT) {
                assertThatThrownBy(() -> service.delete(moduleAlias, "invoice", invoiceId))
                        .isInstanceOf(PlatformException.class)
                        .hasMessageContaining("该记录仍被其他记录引用");
                assertThat(service.select(moduleAlias, "invoice", invoiceId)).isNotNull();
                assertThat(service.select(moduleAlias, "invoice_line", lineId)).isNotNull();
                return;
            }

            assertThat(service.delete(moduleAlias, "invoice", invoiceId)).isEqualTo(1);
            assertThat(service.select(moduleAlias, "invoice", invoiceId)).isNull();
            if (policy == ReferenceTargetUnavailablePolicy.CASCADE_DELETE) {
                assertThat(service.select(moduleAlias, "invoice_line", lineId)).isNull();
                assertThat(service.selectIgnoreSoftDelete(moduleAlias, "invoice_line", lineId)).isNotNull();
            } else {
                assertThat(service.select(moduleAlias, "invoice_line", lineId))
                        .extracting(record -> record.getValue("invoiceId"))
                        .isEqualTo(invoiceId);
            }
        } finally {
            PlatformAbilityRuntime.resetReferenceDeletionGuard();
        }
    }

    private ReferenceDeletionGuard dynamicReferenceGuard(DynamicRecordRuntime runtime) {
        return new ReferenceDeletionGuard() {
            @Override
            public void validateTargetUnavailable(CrudAbility<?> targetAbility, EntityContract target) {
                runtime.validateReferenceTargetUnavailable(ReferenceTargets.of(targetAbility), target.getId());
            }

            @Override
            public void cascadeTargetUnavailable(CrudAbility<?> targetAbility,
                                                 EntityContract target,
                                                 DeletionContext context,
                                                 DeletionNode node,
                                                 DeletionMode mode) {
                runtime.cascadeReferenceTargetUnavailable(ReferenceTargets.of(targetAbility), target.getId(), context, node);
            }
        };
    }

    @Test
    void shouldRunDynamicAbilitiesOnRealDatabase() {
        ModuleDefinition module = invoiceModule();
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        DynamicModuleRuntimeRefresher refresher = new DynamicModuleRuntimeRefresher(schemaService, runtime);
        refresher.refresh(module);

        DynamicEntityService invoiceService = runtime.entityService("sales.invoice", "invoice");
        DynamicEntityService lineService = runtime.entityService("sales.invoice", "invoice_line");
        String rootId;
        String firstChildId;
        String secondChildId;
        String lineId;

        try (TenantContext.Scope ignored = TenantContext.use("tenant-a")) {
            DynamicRecord root = runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", "INV-ROOT")
                    .setValue("title", "Root invoice");
            rootId = invoiceService.insert(root);

            DynamicRecord firstChild = runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", "INV-CHILD-1")
                    .setValue("title", "First child")
                    .setValue("parentId", rootId);
            firstChildId = invoiceService.insert(firstChild);

            DynamicRecord secondChild = runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", "INV-CHILD-2")
                    .setValue("title", "Second child")
                    .setValue("parentId", rootId);
            secondChildId = invoiceService.insert(secondChild);

            String anotherRootId = invoiceService.insert(runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", "INV-OTHER-ROOT")
                    .setValue("title", "Other root"));
            String anotherChildId = invoiceService.insert(runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", "INV-OTHER-CHILD")
                    .setValue("title", "Other child")
                    .setValue("parentId", anotherRootId));
            List<String> rootOrderBeforeRejectedMove = invoiceService.sortedList(Criteria.of().eq("parentId", rootId))
                    .stream().map(DynamicRecord::getId).toList();
            List<String> otherOrderBeforeRejectedMove = invoiceService.sortedList(Criteria.of().eq("parentId", anotherRootId))
                    .stream().map(DynamicRecord::getId).toList();
            assertThatThrownBy(() -> invoiceService.moveBefore(firstChildId, anotherChildId))
                    .isInstanceOf(PlatformException.class)
                    .hasMessageContaining("same parent");
            assertThatThrownBy(() -> invoiceService.reorder(List.of(firstChildId)))
                    .isInstanceOf(PlatformException.class)
                    .hasMessageContaining("complete scope");
            assertThat(invoiceService.sortedList(Criteria.of().eq("parentId", rootId)).stream()
                    .map(DynamicRecord::getId).toList()).isEqualTo(rootOrderBeforeRejectedMove);
            assertThat(invoiceService.sortedList(Criteria.of().eq("parentId", anotherRootId)).stream()
                    .map(DynamicRecord::getId).toList()).isEqualTo(otherOrderBeforeRejectedMove);

            invoiceService.reorder(List.of(secondChildId, firstChildId));
            assertThat(invoiceService.sortedList(Criteria.of().eq("parentId", rootId)).stream().map(DynamicRecord::getId))
                    .containsExactly(secondChildId, firstChildId);
            assertThat(invoiceService.children(rootId).stream().map(record -> record.getValue("title")))
                    .containsExactly("Second child", "First child");
            assertThat(invoiceService.title(firstChildId)).isEqualTo("First child");
            assertThat(invoiceService.referenceOptions(Criteria.of().eq("parentId", rootId), PageRequest.of(1, 10)).getRecords())
                    .extracting("id")
                    .containsExactlyInAnyOrder(secondChildId, firstChildId);
            assertThat(invoiceService.delete(secondChildId)).isEqualTo(1);
            assertThat(invoiceService.select(secondChildId)).isNull();
            assertThat(invoiceService.selectIgnoreSoftDelete(secondChildId)).isNotNull();
            assertThat(invoiceService.sortedList(Criteria.of().eq("parentId", rootId)).stream().map(DynamicRecord::getId))
                    .containsExactly(firstChildId);
            assertThat(invoiceService.children(rootId).stream().map(DynamicRecord::getId))
                    .containsExactly(firstChildId);
            assertThat(invoiceService.children(secondChildId)).isEmpty();
            assertThat(invoiceService.descendantIds(secondChildId)).isEmpty();
            assertThat(invoiceService.title(secondChildId)).isNull();
            assertThat(invoiceService.referenceOptions(Criteria.of().eq("parentId", rootId), PageRequest.of(1, 10)).getRecords())
                    .extracting("id")
                    .containsExactly(firstChildId);

            DynamicRecord invoiceWithLine = runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", "INV-LINE")
                    .setValue("title", "Invoice with line");
            DynamicRecord line = runtime.newRecord("sales.invoice", "invoice_line")
                    .setValue("title", "Line 001");
            DynamicRecord removedLine = runtime.newRecord("sales.invoice", "invoice_line")
                    .setValue("title", "Line 002");
            invoiceWithLine.setChildren("lines", List.of(line, removedLine));
            String invoiceWithLineId = invoiceService.insert(invoiceWithLine);
            lineId = line.getId();
            String removedLineId = removedLine.getId();

            DynamicRecord loadedLine = invoiceService.select(invoiceWithLineId).getChildren("lines").getFirst();
            assertThat(loadedLine)
                    .extracting(child -> child.getValue("title"), child -> child.getValue("invoiceId"))
                    .containsExactly("Line 001", invoiceWithLineId);
            assertThat(lineService.collectReferenceIdsByTarget(loadedLine))
                    .containsEntry(ReferenceTarget.of("sales.invoice", "invoice"), java.util.Set.of(invoiceWithLineId));
            assertThat(lineService.select(lineId))
                    .extracting(child -> child.getValue("invoiceId"))
                    .isEqualTo(invoiceWithLineId);

            DynamicRecord retainedLine = runtime.newRecord("sales.invoice", "invoice_line")
                    .setValue("title", "Line 001 updated");
            retainedLine.setId(lineId);
            retainedLine.setVersion(0);
            DynamicRecord newLine = runtime.newRecord("sales.invoice", "invoice_line")
                    .setValue("title", "Line 003");
            DynamicRecord invoiceUpdate = runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", "INV-LINE")
                    .setValue("title", "Invoice with line updated");
            invoiceUpdate.setId(invoiceWithLineId);
            invoiceUpdate.setVersion(0);
            invoiceUpdate.setChildren("lines", List.of(retainedLine, newLine));
            assertThat(invoiceService.update(invoiceUpdate)).isEqualTo(1);

            assertThat(invoiceService.select(invoiceWithLineId).getChildren("lines"))
                    .extracting(child -> child.getValue("title"))
                    .containsExactlyInAnyOrder("Line 001 updated", "Line 003");
            assertThat(lineService.select(lineId).getValue("title")).isEqualTo("Line 001 updated");
            assertThat(lineService.select(removedLineId)).isNull();
            assertThat(lineService.selectIgnoreSoftDelete(removedLineId)).isNotNull();

            assertThatThrownBy(() -> invoiceService.insert(runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", "INV-ROOT")
                    .setValue("title", "Duplicate in tenant A")))
                    .isInstanceOf(PlatformException.class)
                    .extracting(error -> ((PlatformException) error).code())
                    .isEqualTo(PlatformErrorCodes.CONFLICT_UNIQUE);

            assertThat(invoiceService.delete(invoiceWithLineId)).isEqualTo(1);
            assertThat(lineService.select(lineId)).isNull();
            assertThat(lineService.selectIgnoreSoftDelete(lineId)).isNotNull();
        }

        try (TenantContext.Scope ignored = TenantContext.use("tenant-b")) {
            assertThat(invoiceService.select(rootId)).isNull();
            assertThat(invoiceService.insert(runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", "INV-ROOT")
                    .setValue("title", "Same code in tenant B"))).hasSize(32);
        }
    }

    @Test
    void shouldRollbackDynamicParentChildInsertWhenTransactionFails() {
        DynamicRecordRuntime runtime = refreshedInvoiceRuntime();
        DynamicEntityService invoiceService = runtime.entityService("sales.invoice", "invoice");
        DynamicEntityService lineService = runtime.entityService("sales.invoice", "invoice_line");
        String code = "INV-TX-" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String lineTitle = "Line TX " + code;
        String tenantId = "tenant-tx-" + code;

        try (TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            invoiceService.selectAllWithCache();
            lineService.selectAllWithCache();

            assertThatThrownBy(() -> transactionProbe.insertInvoiceWithLineThenFail(invoiceService, lineService, runtime, code, lineTitle))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("rollback dynamic insert");

            assertThat(invoiceService.count(Criteria.of().eq("code", code))).isZero();
            assertThat(lineService.count(Criteria.of().eq("title", lineTitle))).isZero();
            assertThat(invoiceService.selectAllWithCache())
                    .extracting(record -> record.getValue("code"))
                    .doesNotContain(code);
            assertThat(lineService.selectAllWithCache())
                    .extracting(record -> record.getValue("title"))
                    .doesNotContain(lineTitle);
        }
    }

    @Test
    void shouldRollbackDynamicParentChildReplaceWhenTransactionFails() {
        DynamicRecordRuntime runtime = refreshedInvoiceRuntime();
        DynamicEntityService invoiceService = runtime.entityService("sales.invoice", "invoice");
        DynamicEntityService lineService = runtime.entityService("sales.invoice", "invoice_line");
        String code = "INV-TX-REPLACE-" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String tenantId = "tenant-tx-" + code;

        try (TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            DynamicRecord invoice = runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", code)
                    .setValue("title", "Before replace");
            DynamicRecord retainedLine = runtime.newRecord("sales.invoice", "invoice_line")
                    .setValue("title", "Retained before " + code);
            DynamicRecord removedLine = runtime.newRecord("sales.invoice", "invoice_line")
                    .setValue("title", "Removed before " + code);
            invoice.setChildren("lines", List.of(retainedLine, removedLine));
            String invoiceId = invoiceService.insert(invoice);
            String retainedLineId = retainedLine.getId();
            String removedLineId = removedLine.getId();
            invoiceService.select(invoiceId);
            invoiceService.selectAllWithCache();
            lineService.select(retainedLineId);
            lineService.select(removedLineId);
            lineService.selectAllWithCache();

            assertThatThrownBy(() -> transactionProbe.replaceInvoiceLinesThenFail(
                    invoiceService,
                    lineService,
                    runtime,
                    invoiceId,
                    retainedLineId,
                    removedLineId,
                    code
            ))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("rollback dynamic replace");

            DynamicRecord loaded = invoiceService.select(invoiceId);
            assertThat(loaded.getValue("title")).isEqualTo("Before replace");
            assertThat(loaded.getChildren("lines"))
                    .extracting(child -> child.getValue("title"))
                    .containsExactlyInAnyOrder("Retained before " + code, "Removed before " + code);
            assertThat(lineService.select(retainedLineId).getValue("title")).isEqualTo("Retained before " + code);
            assertThat(lineService.select(removedLineId)).isNotNull();
            assertThat(lineService.count(Criteria.of().eq("title", "New after " + code))).isZero();
            assertThat(invoiceService.selectAllWithCache())
                    .extracting(record -> record.getValue("title"))
                    .doesNotContain("After replace");
            assertThat(lineService.selectAllWithCache())
                    .extracting(record -> record.getValue("title"))
                    .contains("Retained before " + code, "Removed before " + code)
                    .doesNotContain("Retained after " + code, "New after " + code);
        }
    }

    @Test
    void shouldKeepProjectionReadScopeConsistentWithActiveTenantRowsOnRealDatabase() {
        String moduleAlias = "sales.projection_scope";
        EntityDefinition entity = new EntityDefinition("entry", "app_projection_scope_it", "Entry",
                List.of(FieldDefinition.string("title", "Title")));
        schemaService.ensureTable(entity);
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        runtime.register(new ModuleDefinition(moduleAlias, "Projection scope", List.of(entity)));
        DynamicRecordService service = new DynamicRecordService(runtime);
        DynamicRecordDao dao = new DynamicRecordDao(operations, entity);
        String tenant = "projection-" + java.util.UUID.randomUUID();
        String activeId;
        String deletedId;
        String otherTenantId;
        try (var ignored = TenantContext.use(tenant)) {
            activeId = service.create(moduleAlias, "entry", service.newRecord(moduleAlias, "entry")
                    .setValue("title", "Visible"));
            deletedId = service.create(moduleAlias, "entry", service.newRecord(moduleAlias, "entry")
                    .setValue("title", "Deleted"));
            service.delete(moduleAlias, "entry", deletedId);
            assertThat(service.selectIgnoreSoftDelete(moduleAlias, "entry", deletedId).getDeleted()).isTrue();
        }
        try (var ignored = TenantContext.use(tenant + "-other")) {
            otherTenantId = service.create(moduleAlias, "entry", service.newRecord(moduleAlias, "entry")
                    .setValue("title", "Other tenant"));
        }
        try (var ignored = TenantContext.use(tenant)) {
            assertThat(dao.existsById(activeId)).isTrue();
            assertThat(dao.existsById(deletedId)).isTrue();
            assertThat(dao.existsById(otherTenantId)).isTrue();
            assertThat(dao.existsById(java.util.UUID.randomUUID().toString())).isFalse();

            // Projection adapters execute their own SQL; this callback must carry the same
            // effective scope as the ordinary entity query, including its count query.
            var page = service.withQueryReadScope(moduleAlias, Criteria.of(),
                    scoped -> dao.pageQuery(scoped, PageRequest.of(1, 10)));
            assertThat(page.getTotal()).isEqualTo(1);
            assertThat(page.getRecords()).extracting(DynamicRecord::getId).containsExactly(activeId);
            var deleted = service.withQueryReadScope(moduleAlias, Criteria.of().eq("id", deletedId),
                    scoped -> dao.pageQuery(scoped, PageRequest.of(1, 10)));
            assertThat(deleted.getTotal()).isZero();
            assertThat(deleted.getRecords()).isEmpty();
        }
    }

    @Test
    void boundedActionReadKeepsScopedMatchesAndOmitsCount(@Autowired Jdbi jdbi) {
        String module = "sales.duplicate_scope";
        String table = "app_duplicate_scope_it";
        String actionCode = "checkDuplicate";
        var entity = new EntityDefinition("entry", table, "Entry", List.of(
                FieldDefinition.string("title", "Title"), FieldDefinition.string("bucket", "Bucket")))
                .withCapabilities(EntityCapability.DATA_SCOPE);
        schemaService.ensureTable(entity);
        var action = new EntityActionDefinition("entry", actionCode, "Check duplicate", true,
                EntityActionLevel.RECORD, EntityActionCategory.CUSTOM, null, true, true, null, null, null,
                EntityActionExecutorType.SERVICE, null);
        try (var runtime = DynamicRecordRuntime.builder(operations).build()) {
            runtime.register(ModuleDefinition.builder(module, "Duplicate candidates")
                    .entities(List.of(entity)).actions(List.of(action)).build());
            var entries = runtime.entityService(module, "entry");
            try (var ignored = TenantContext.use("foreign-duplicate-tenant")) {
                entries.insert(runtime.newRecord(module, "entry").setValue("title", "match").setValue("bucket", "visible"));
            }
            try (var ignored = TenantContext.use("local-duplicate-tenant")) {
                String visibleId = entries.insert(runtime.newRecord(module, "entry")
                        .setValue("title", "match").setValue("bucket", "visible"));
                entries.insert(runtime.newRecord(module, "entry").setValue("title", "match").setValue("bucket", "hidden"));
                entries.insert(runtime.newRecord(module, "entry").setValue("title", "different").setValue("bucket", "visible"));
                String deletedId = entries.insert(runtime.newRecord(module, "entry")
                        .setValue("title", "match").setValue("bucket", "visible"));
                entries.delete(deletedId);

                var scope = new AllowAllDataScopeCriteriaService() {
                    @Override
                    public DataScopeCriteriaResult resolveReadScope(String alias, ActionExecutionPolicy policy,
                                                                     Criteria criteria, Optional<CurrentUser> user) {
                        assertThat(alias).isEqualTo(module);
                        assertThat(policy.actionCode()).isEqualTo(actionCode);
                        assertThat(policy.requiresDataScope()).isTrue();
                        return DataScopeCriteriaResult.restricted(Criteria.of().andGroup(criteria.getRoot())
                                .eq("bucket", "visible"));
                    }
                };
                var scoped = new DynamicRecordService(runtime, context -> {
                    assertThat(context.actionCode()).isEqualTo(actionCode);
                    assertThat(context.actionPolicy().actionAuth()).isTrue();
                }, scope);
                var denied = new DynamicRecordService(runtime, context -> {
                    throw new PlatformException("action denied");
                }, scope);
                var criteria = Criteria.of().eq("title", "match");
                var page = PageRequest.of(1, 10);
                var statements = new ArrayList<String>();
                var priorLogger = jdbi.getConfig(SqlStatements.class).getSqlLogger();
                jdbi.setSqlLogger(new SqlLogger() {
                    @Override public void logBeforeExecution(StatementContext context) {
                        String sql = context.getRenderedSql();
                        if (sql.contains(table)) statements.add(sql);
                    }
                });
                try {
                    assertThat(scoped.pageForAction(module, "entry", actionCode, criteria, page).getRecords())
                            .extracting(DynamicRecord::getId).containsExactly(visibleId);
                    assertThat(statements).hasSize(2);
                    assertThat(statements.getFirst()).startsWith("SELECT COUNT(*)");
                    String previousCandidateQuery = statements.getLast();
                    assertThat(previousCandidateQuery).contains("LIMIT :limit OFFSET :offset");
                    statements.clear();
                    assertThat(scoped.listForAction(module, "entry", actionCode, criteria, page))
                            .extracting(DynamicRecord::getId).containsExactly(visibleId);
                    assertThat(statements).containsExactly(previousCandidateQuery);
                    statements.clear();
                    assertThatThrownBy(() -> denied.listForAction(module, "entry", actionCode, criteria, page))
                            .isInstanceOf(PlatformException.class).hasMessage("action denied");
                    assertThat(statements).isEmpty();
                } finally {
                    jdbi.setSqlLogger(priorLogger);
                }
            }
        }
    }

    @Test
    void nullableDynamicSortPartitionMustRemainSeparateFromPopulatedPartitions() {
        EntityDefinition entity = new EntityDefinition("entry", "app_nullable_partition_it", "Entry", List.of(
                FieldDefinition.string("groupId", "Group").column("group_id"), FieldDefinition.sortOrder()))
                .withCapabilities(EntityCapability.CRUD, EntityCapability.SORT)
                .withSortPartitionFields("groupId");
        schemaService.ensureTable(entity);
        var service = DynamicEntityServiceTestFactory.forDataAccess(new DynamicRecordDao(operations, entity), "test.partition");
        try (var tenant = TenantContext.use("partition-" + java.util.UUID.randomUUID())) {
            String first = service.insert(new DynamicRecord(entity));
            String second = service.insert(new DynamicRecord(entity));
            String other = service.insert(new DynamicRecord(entity).setValue("groupId", "other"));
            var before = service.select(other);
            service.reorder(List.of(second, first));
            assertThat(service.sortedList(Criteria.of().isNull("groupId"))).extracting(DynamicRecord::getId)
                    .containsExactly(second, first);
            assertThat(service.select(other).getVersion()).isEqualTo(before.getVersion());
            assertThat(service.select(other).getValue("sortOrder")).isEqualTo(before.getValue("sortOrder"));
        }
    }

    @Test
    void shouldRunDynamicRecordMinimalDataAccessLoopOnRealDatabase() {
        EntityDefinition entity = entity("app_contract_record_it");
        schemaService.ensureTable(entity);
        DynamicRecordDao dao = new DynamicRecordDao(operations, entity);
        DynamicEntityService entityService = DynamicEntityServiceTestFactory.forDataAccess(dao, "sales.contract");

        DynamicRecord record = new DynamicRecord(entity)
                .setValue("code", "C-IT-001")
                .setValue("name", "Integration Contract")
                .setValue("amount", BigDecimal.valueOf(1234, 2));

        String id = entityService.insert(record);

        assertThat(entityService.select(id).getValue("code")).isEqualTo("C-IT-001");
        assertThat(entityService.pageQuery(Criteria.of().eq("code", "C-IT-001"), PageRequest.of(1, 10), Sort.asc("name")).getRecords())
                .hasSize(1);
        assertThat(entityService.pageQuery(Criteria.of().eq("code", "C-IT-001"), PageRequest.of(1, 10)).getTotal())
                .isEqualTo(1);
        assertThat(entityService.count(Criteria.of().eq("code", "C-IT-001"))).isEqualTo(1);

        record.setValue("name", "Updated Contract");
        entityService.update(record);
        assertThat(entityService.select(id).getVersion()).isEqualTo(1);
        assertThat(entityService.select(id).getValue("name")).isEqualTo("Updated Contract");

        DynamicRecord staleUpdate = new DynamicRecord(entity)
                .setValue("name", "Stale Contract");
        staleUpdate.setId(id);
        staleUpdate.setVersion(0);
        assertThatThrownBy(() -> entityService.update(staleUpdate))
                .isInstanceOf(OptimisticLockException.class);

        DynamicRecord staleDelete = new DynamicRecord(entity);
        staleDelete.setId(id);
        staleDelete.setVersion(0);
        assertThatThrownBy(() -> entityService.delete(staleDelete))
                .isInstanceOf(OptimisticLockException.class);

        assertThat(entityService.delete(id)).isEqualTo(1);
        assertThat(entityService.select(id)).isNull();
        assertThat(entityService.count(Criteria.of().eq("code", "C-IT-001"))).isZero();
        assertThat(dao.count(Criteria.of().eq("code", "C-IT-001"))).isEqualTo(1);
    }

    @Test
    void shouldRunComplexCriteriaContractOnRealDatabase() {
        EntityDefinition entity = entity("app_contract_criteria_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8));
        schemaService.ensureTable(entity);
        DynamicEntityService service = DynamicEntityServiceTestFactory.forDataAccess(
                new DynamicRecordDao(operations, entity), "sales.contract.criteria");

        try (TenantContext.Scope ignored = TenantContext.use("tenant-criteria")) {
            insertContract(service, entity, "C-CR-001", "Alpha", "2026-01-01T00:00:00Z", "10.00");
            insertContract(service, entity, "C-CR-002", "Beta", "2026-01-02T00:00:00Z", "20.00");
            insertContract(service, entity, "C-CR-003", "Gamma", "2026-01-03T00:00:00Z", "15.00");
            String deletedId = insertContract(service, entity, "C-CR-004", "Deleted", "2026-01-04T00:00:00Z", "15.00");
            insertContract(service, entity, "C-CR-005", "Blocked", "2026-01-05T00:00:00Z", "15.00");
            insertContract(service, entity, "C-CR-006", "Out of Range", "2026-01-06T00:00:00Z", "99.00");
            insertContract(service, entity, "C-CR-007", "No Signed At", null, "15.00");
            service.delete(deletedId);
        }

        try (TenantContext.Scope ignored = TenantContext.use("tenant-other")) {
            insertContract(service, entity, "C-CR-008", "Other Tenant", "2026-01-08T00:00:00Z", "15.00");
        }

        try (TenantContext.Scope ignored = TenantContext.use("tenant-criteria")) {
            Criteria criteria = Criteria.of()
                    .in("code", List.of("C-CR-001", "C-CR-002", "C-CR-003", "C-CR-004", "C-CR-005", "C-CR-006", "C-CR-007", "C-CR-008"))
                    .notIn("code", List.of("C-CR-003"))
                    .between("amount", new BigDecimal("10.00"), new BigDecimal("30.00"))
                    .isNotNull("signedAt")
                    .raw(SqlRawCondition.of("\"name\" <> :blocked", Map.of("blocked", "Blocked")));

            assertThat(service.pageQuery(criteria, PageRequest.of(1, 1), Sort.desc("amount")).getRecords())
                    .extracting(record -> record.getValue("code"))
                    .containsExactly("C-CR-002");
            assertThat(service.count(criteria)).isEqualTo(2);
            assertThat(service.pageQuery(Criteria.of().in("code", List.of()), PageRequest.of(1, 10)).getRecords())
                    .isEmpty();
            assertThat(service.pageQuery(Criteria.of().notIn("code", List.of()), PageRequest.of(1, 10)).getTotal())
                    .isEqualTo(6);

            assertThatThrownBy(() -> service.count(Criteria.of().eq("missingField", "x")))
                    .isInstanceOf(OrmException.class)
                    .hasMessageContaining("missingField")
                    .extracting("code")
                    .isEqualTo(OrmException.Code.INVALID_CRITERIA);
            assertThatThrownBy(() -> service.count(Criteria.of().raw(SqlRawCondition.of("\"name\" = ?", Map.of()))))
                    .isInstanceOf(OrmException.class)
                    .extracting("code")
                    .isEqualTo(OrmException.Code.INVALID_CRITERIA);
        }
    }

    @Test
    void shouldRefreshModuleThenRunDynamicRecordOnRealDatabase() {
        ModuleDefinition module = new ModuleDefinition(
                "sales.contract",
                "Contract",
                List.of(entity("app_contract_refresh_it"))
        );
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        DynamicModuleRuntimeRefresher refresher = new DynamicModuleRuntimeRefresher(schemaService, runtime);

        DynamicModuleRefreshResult result = refresher.refresh(module);
        DynamicRecordService recordService = new DynamicRecordService(runtime);
        DynamicRecord record = recordService.newRecord("sales.contract", "contract")
                .setValue("code", "C-REFRESH-001")
                .setValue("name", "Refreshed Contract")
                .setValue("amount", BigDecimal.valueOf(5678, 2));

        String id = recordService.create("sales.contract", "contract", record);

        assertThat(result.changed()).isTrue();
        assertThat(result.migrations()).containsKey("contract");
        assertThat(recordService.select("sales.contract", "contract", id).getValue("code")).isEqualTo("C-REFRESH-001");
        assertThat(recordService.count("sales.contract", "contract", Criteria.of().eq("code", "C-REFRESH-001"))).isEqualTo(1);
    }

    @Test
    void shouldQueryDynamicJsonCollectionFieldOnRealDatabase() {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String tableName = "app_contract_json_" + suffix;
        String moduleAlias = "sales.json_" + suffix;
        ModuleDefinition module = new ModuleDefinition(
                moduleAlias,
                "Json Contract",
                List.of(new EntityDefinition(
                        "contract",
                        tableName,
                        "Contract",
                        List.of(
                                FieldDefinition.string("code", "Code").length(64).required().unique(),
                                FieldDefinition.of("tags", FieldType.JSON, "Tags")
                                        .jsonSet()
                                        .queryable(DynamicQueryOperator.CONTAINS, Set.of(
                                                DynamicQueryOperator.CONTAINS,
                                                DynamicQueryOperator.CONTAINS_ANY,
                                                DynamicQueryOperator.CONTAINS_ALL,
                                                DynamicQueryOperator.EMPTY,
                                                DynamicQueryOperator.NOT_EMPTY
                                        ))
                        )
                ))
        );
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        new DynamicModuleRuntimeRefresher(schemaService, runtime).refresh(module);
        DynamicRecordService recordService = new DynamicRecordService(runtime);
        DynamicEntityOperations records = recordService.entity(moduleAlias, "contract");

        try (TenantContext.Scope ignored = TenantContext.use("tenant-json")) {
            records.create(records.newRecord()
                    .setValue("code", "C-JSON-001")
                    .setValue("tags", List.of("vip", "paid")));
            records.create(records.newRecord()
                    .setValue("code", "C-JSON-002")
                    .setValue("tags", List.of("trial")));
            records.create(records.newRecord()
                    .setValue("code", "C-JSON-003")
                    .setValue("tags", List.of()));

            assertThat(records.list(records.queryCriteria(List.of(
                                    DynamicQueryCondition.of("tags", DynamicQueryOperator.CONTAINS, "vip")
                            )), PageRequest.of(1, 10)))
                    .extracting(record -> record.getValue("code"))
                    .containsExactly("C-JSON-001");
            assertThat(records.list(records.queryCriteria(List.of(
                                    DynamicQueryCondition.of("tags", DynamicQueryOperator.CONTAINS_ANY, "vip", "trial")
                            )), PageRequest.of(1, 10), Sort.asc("code")))
                    .extracting(record -> record.getValue("code"))
                    .containsExactly("C-JSON-001", "C-JSON-002");
            assertThat(records.list(records.queryCriteria(List.of(
                                    DynamicQueryCondition.of("tags", DynamicQueryOperator.CONTAINS_ALL, "vip", "paid")
                            )), PageRequest.of(1, 10)))
                    .extracting(record -> record.getValue("code"))
                    .containsExactly("C-JSON-001");
            assertThat(records.list(records.queryCriteria(List.of(
                                    new DynamicQueryCondition("tags", DynamicQueryOperator.EMPTY, List.of())
                            )), PageRequest.of(1, 10)))
                    .extracting(record -> record.getValue("code"))
                    .containsExactly("C-JSON-003");
            assertThat(records.list(records.queryCriteria(List.of(
                                    new DynamicQueryCondition("tags", DynamicQueryOperator.NOT_EMPTY, List.of())
                            )), PageRequest.of(1, 10), Sort.asc("code")))
                    .extracting(record -> record.getValue("code"))
                    .containsExactly("C-JSON-001", "C-JSON-002");
        }
    }

    @Test
    void shouldRunDynamicStableFacadeAbilitiesOnRealDatabase() {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String moduleAlias = "sales.facade_" + suffix;
        ModuleDefinition module = new ModuleDefinition(
                moduleAlias,
                "Facade Contract",
                List.of(facadeContractEntity("app_contract_facade_" + suffix))
        );
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        new DynamicModuleRuntimeRefresher(schemaService, runtime).refresh(module);
        DynamicRecordService recordService = new DynamicRecordService(runtime);

        String activeId;
        String disabledId;
        String deletedId;
        try (TenantContext.Scope ignored = TenantContext.use("tenant-facade-a")) {
            activeId = recordService.create(moduleAlias, "contract", runtime.newRecord(moduleAlias, "contract")
                    .setValue("code", "C-FACADE-001")
                    .setValue("title", "Active Contract"));
            disabledId = recordService.create(moduleAlias, "contract", runtime.newRecord(moduleAlias, "contract")
                    .setValue("code", "C-FACADE-002")
                    .setValue("title", "Disabled Contract"));
            deletedId = recordService.create(moduleAlias, "contract", runtime.newRecord(moduleAlias, "contract")
                    .setValue("code", "C-FACADE-003")
                    .setValue("title", "Deleted Contract"));

            assertThat(recordService.isEnabled(moduleAlias, "contract", activeId)).isTrue();
            assertThat(recordService.disable(moduleAlias, "contract", disabledId)).isEqualTo(1);
            assertThat(recordService.isEnabled(moduleAlias, "contract", disabledId)).isFalse();
            assertThat(recordService.enable(moduleAlias, "contract", disabledId)).isEqualTo(1);
            assertThat(recordService.disable(moduleAlias, "contract", disabledId)).isEqualTo(1);
            assertThat(recordService.delete(moduleAlias, "contract", deletedId)).isEqualTo(1);
        }

        String tenantBId;
        try (TenantContext.Scope ignored = TenantContext.use("tenant-facade-b")) {
            tenantBId = recordService.create(moduleAlias, "contract", runtime.newRecord(moduleAlias, "contract")
                    .setValue("code", "C-FACADE-004")
                    .setValue("title", "Other Tenant Contract"));
        }

        try (TenantContext.Scope ignored = TenantContext.use("tenant-facade-a")) {
            Criteria enabledActive = recordService.enabledCriteria(moduleAlias, "contract", Criteria.of().eq("code", "C-FACADE-001"));
            assertThat(recordService.list(moduleAlias, "contract", enabledActive, PageRequest.of(1, 10)))
                    .extracting(record -> record.getValue("title"))
                    .containsExactly("Active Contract");

            Criteria enabledAll = recordService.enabledCriteria(moduleAlias, "contract", Criteria.of());
            assertThat(recordService.list(moduleAlias, "contract", enabledAll, PageRequest.of(1, 10), Sort.asc("code")))
                    .extracting(record -> record.getValue("code"))
                    .containsExactly("C-FACADE-001");
            assertThat(recordService.isEnabled(moduleAlias, "contract", deletedId)).isFalse();
            assertThat(recordService.enable(moduleAlias, "contract", deletedId)).isZero();
            assertThat(recordService.disable(moduleAlias, "contract", tenantBId)).isZero();
            assertThat(recordService.isEnabled(moduleAlias, "contract", tenantBId)).isFalse();

            assertThat(recordService.projections(
                    moduleAlias,
                    "contract",
                    List.of(disabledId, activeId, deletedId, tenantBId),
                    List.of("code", "title")
            ))
                    .containsExactly(
                            Map.entry(disabledId, Map.of("code", "C-FACADE-002", "title", "Disabled Contract")),
                            Map.entry(activeId, Map.of("code", "C-FACADE-001", "title", "Active Contract"))
                    );
        }
    }

    @Test
    void shouldPreviewAndRefreshDynamicModuleSchemaEvolutionOnRealDatabase() throws Exception {
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String tableName = "app_contract_evolve_" + suffix;
        String moduleAlias = "sales.evolve_" + suffix;
        ModuleDefinition initialModule = new ModuleDefinition(
                moduleAlias,
                "Contract",
                List.of(new EntityDefinition(
                        "contract",
                        tableName,
                        "Contract",
                        List.of(FieldDefinition.string("code", "Code").length(64).required().unique())
                ))
        );
        ModuleDefinition evolvedModule = new ModuleDefinition(
                moduleAlias,
                "Contract",
                List.of(new EntityDefinition(
                        "contract",
                        tableName,
                        "Contract",
                        List.of(
                                FieldDefinition.string("code", "Code").length(64).required().unique(),
                                FieldDefinition.string("name", "Name").length(128),
                                FieldDefinition.decimal("amount", "Amount").precision(18, 2)
                        )
                ))
        );
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        DynamicModuleRuntimeRefresher refresher = new DynamicModuleRuntimeRefresher(schemaService, runtime);
        DynamicRecordService recordService = new DynamicRecordService(runtime);

        refresher.refresh(initialModule);
        String firstId = recordService.create(moduleAlias, "contract", runtime.newRecord(moduleAlias, "contract")
                .setValue("code", "C-EVOLVE-001"));

        DynamicModuleRefreshResult dryRun = refresher.previewRefresh(evolvedModule);

        assertThat(dryRun.changed()).isTrue();
        assertThat(dryRun.dryRun()).isTrue();
        assertThat(dryRun.statementsByEntity().get("contract"))
                .anyMatch(sql -> sql.contains(" add ") && sql.contains("\"name\""))
                .anyMatch(sql -> sql.contains(" add ") && sql.contains("\"amount\""));
        assertThat(runtime.registry().requireEntity(moduleAlias, "contract").fields())
                .extracting(FieldDefinition::fieldName)
                .containsExactly("code");
        try (Connection connection = dataSource.getConnection()) {
            assertThat(columns(connection, tableName)).doesNotContain("name", "amount");
        }

        DynamicModuleRefreshResult refreshed = refresher.refresh(evolvedModule);

        assertThat(refreshed.changed()).isTrue();
        assertThat(runtime.registry().requireEntity(moduleAlias, "contract").fields())
                .extracting(FieldDefinition::fieldName)
                .containsExactly("code", "name", "amount");
        String secondId = recordService.create(moduleAlias, "contract", runtime.newRecord(moduleAlias, "contract")
                .setValue("code", "C-EVOLVE-002")
                .setValue("name", "Evolved Contract")
                .setValue("amount", BigDecimal.valueOf(4567, 2)));
        assertThat(recordService.select(moduleAlias, "contract", firstId).getValue("name")).isNull();
        assertThat((BigDecimal) recordService.select(moduleAlias, "contract", secondId).getValue("amount"))
                .isEqualByComparingTo(BigDecimal.valueOf(4567, 2));
        try (Connection connection = dataSource.getConnection()) {
            assertThat(columns(connection, tableName)).contains("name", "amount");
        }

        ModuleDefinition removedFieldModule = new ModuleDefinition(
                moduleAlias,
                "Contract",
                List.of(new EntityDefinition(
                        "contract",
                        tableName,
                        "Contract",
                        List.of(
                                FieldDefinition.string("code", "Code").length(64).required().unique(),
                                FieldDefinition.decimal("amount", "Amount").precision(18, 2)
                        )
                ))
        );

        DynamicModuleRefreshResult dropDryRun = refresher.previewRefresh(removedFieldModule);

        assertThat(dropDryRun.dryRun()).isTrue();
        assertThat(dropDryRun.hasNonAdditiveChanges()).isTrue();
        assertThat(dropDryRun.statementsByEntity().get("contract"))
                .anyMatch(sql -> sql.contains("drop column \"name\""));
        assertThat(runtime.registry().requireEntity(moduleAlias, "contract").fields())
                .extracting(FieldDefinition::fieldName)
                .containsExactly("code", "name", "amount");
        assertThatThrownBy(() -> refresher.refresh(removedFieldModule, MigrationOptions.strict()))
                .isInstanceOfSatisfying(DynamicSchemaMigrationException.class, exception -> {
                    assertThat(exception.failedEntityAlias()).isEqualTo("contract");
                    assertThat(exception.completedMigrations()).isEmpty();
                    assertThat(exception.getCause()).isInstanceOfSatisfying(OrmException.class,
                            cause -> assertThat(cause.getCode()).isEqualTo(OrmException.Code.STRICT_MIGRATION_REJECTED));
                });
        assertThat(runtime.registry().requireEntity(moduleAlias, "contract").fields())
                .extracting(FieldDefinition::fieldName)
                .containsExactly("code", "name", "amount");

        DynamicModuleRefreshResult dropRefreshed = refresher.refresh(removedFieldModule);

        assertThat(dropRefreshed.migrations().get("contract").hasNonAdditiveChanges()).isTrue();
        assertThat(runtime.registry().requireEntity(moduleAlias, "contract").fields())
                .extracting(FieldDefinition::fieldName)
                .containsExactly("code", "amount");
        try (Connection connection = dataSource.getConnection()) {
            assertThat(columns(connection, tableName)).doesNotContain("name");
        }
    }

    @Test
    void shouldSupportDryRunAndStrictDynamicSchemaMigration() throws Exception {
        EntityDefinition dryRunEntity = entity("app_contract_dry_run_it");

        var dryRun = schemaService.ensureTable(dryRunEntity, MigrationOptions.dryRun());

        assertThat(dryRun.isDryRun()).isTrue();
        assertThat(dryRun.isChanged()).isTrue();
        try (Connection connection = dataSource.getConnection()) {
            assertThat(tableExists(connection, "app_contract_dry_run_it")).isFalse();
        }

        EntityDefinition looseEntity = entity("app_contract_strict_it", false);
        EntityDefinition strictEntity = entity("app_contract_strict_it", true);
        schemaService.ensureTable(looseEntity);

        assertThatThrownBy(() -> schemaService.ensureTable(strictEntity, MigrationOptions.strict()))
                .isInstanceOf(OrmException.class)
                .extracting("code")
                .isEqualTo(OrmException.Code.STRICT_MIGRATION_REJECTED);
    }

    private EntityDefinition entity(String tableName) {
        return entity(tableName, true);
    }

    private EntityDefinition entity(String tableName, boolean nameRequired) {
        FieldDefinition name = FieldDefinition.string("name", "Name").length(128);
        if (nameRequired) {
            name = name.required();
        }
        return new EntityDefinition(
                "contract",
                tableName,
                "Contract",
                List.of(
                        FieldDefinition.string("code", "Code").length(64).required().unique(),
                        name,
                        FieldDefinition.decimal("amount", "Amount").precision(18, 2),
                        FieldDefinition.timestamp("signedAt", "Signed At").column("signed_at").indexed()
                )
        );
    }

    private String insertContract(DynamicEntityService service,
                                  EntityDefinition entity,
                                  String code,
                                  String name,
                                  String signedAt,
                                  String amount) {
        DynamicRecord record = new DynamicRecord(entity)
                .setValue("code", code)
                .setValue("name", name)
                .setValue("amount", new BigDecimal(amount));
        if (signedAt != null) {
            record.setValue("signedAt", Instant.parse(signedAt));
        }
        return service.insert(record);
    }

    private DynamicRecordRuntime refreshedInvoiceRuntime() {
        ModuleDefinition module = invoiceModule();
        DynamicRecordRuntime runtime = new DynamicRecordRuntime(operations);
        new DynamicModuleRuntimeRefresher(schemaService, runtime).refresh(module);
        return runtime;
    }

    private List<String> columns(Connection connection) throws Exception {
        return columns(connection, "app_contract");
    }

    private List<String> columns(Connection connection, String tableName) throws Exception {
        try (var columns = connection.getMetaData().getColumns(null, "public", tableName, null)) {
            java.util.ArrayList<String> names = new java.util.ArrayList<>();
            while (columns.next()) {
                names.add(columns.getString("COLUMN_NAME"));
            }
            return names;
        }
    }

    private List<String> primaryKeys(Connection connection) throws Exception {
        return primaryKeys(connection, "app_contract");
    }

    private List<String> primaryKeys(Connection connection, String tableName) throws Exception {
        try (var keys = connection.getMetaData().getPrimaryKeys(null, "public", tableName)) {
            java.util.ArrayList<String> names = new java.util.ArrayList<>();
            while (keys.next()) {
                names.add(keys.getString("COLUMN_NAME"));
            }
            return names;
        }
    }

    private List<List<String>> uniqueIndexColumns(Connection connection, String tableName) throws Exception {
        try (var indexes = connection.getMetaData().getIndexInfo(null, "public", tableName, true, false)) {
            Map<String, List<String>> columnsByIndex = new LinkedHashMap<>();
            while (indexes.next()) {
                String name = indexes.getString("INDEX_NAME");
                String column = indexes.getString("COLUMN_NAME");
                if (name != null && column != null) {
                    columnsByIndex.computeIfAbsent(name, ignored -> new ArrayList<>()).add(column);
                }
            }
            return new ArrayList<>(columnsByIndex.values());
        }
    }

    private TableShape tableShape(Connection connection, String tableName) throws Exception {
        return new TableShape(
                columns(connection, tableName),
                primaryKeys(connection, tableName),
                uniqueIndexColumns(connection, tableName)
        );
    }

    private record TableShape(List<String> columns, List<String> primaryKeys, List<List<String>> uniqueIndexColumns) {
    }

    private boolean tableExists(Connection connection, String tableName) throws Exception {
        try (var tables = connection.getMetaData().getTables(null, "public", tableName, null)) {
            return tables.next();
        }
    }

    private ModuleDefinition invoiceModule() {
        return ModuleDefinition.builder("sales.invoice", "Invoice")
                .entities(List.of(invoiceEntity(), invoiceLineEntity()))
                .relations(List.of(EntityRelationDefinition.child("lines", "invoice", "invoice_line", "invoiceId")
                        .withAutoPopulate()
                        ))
                .references(List.of(EntityReferenceDefinition.to("invoice_line", "invoiceId", ReferenceTarget.of("sales.invoice", "invoice"))
                        .withIntegrity(new ReferenceIntegrityPolicy(ReferenceTargetUnavailablePolicy.CASCADE_DELETE))))
                .build();
    }

    private ModuleDefinition deletionPolicyModule(String moduleAlias,
                                                  String invoiceTable,
                                                  String lineTable,
                                                  ReferenceTargetUnavailablePolicy policy) {
        return ModuleDefinition.builder(moduleAlias, "Deletion policy invoice")
                .entities(List.of(
                        new EntityDefinition("invoice", invoiceTable, "Invoice", List.of(
                                FieldDefinition.string("code", "Code").required().unique(),
                                FieldDefinition.titleField().required()
                        )).withCapabilities(EntityCapability.CRUD, EntityCapability.REFERENCE),
                        new EntityDefinition("invoice_line", lineTable, "Invoice line", List.of(
                                FieldDefinition.string("invoiceId", "Invoice")
                                        .column("invoice_id").length(64).required().indexed(),
                                FieldDefinition.titleField().required()
                        )).withCapabilities(EntityCapability.CRUD, EntityCapability.REFERENCE)
                ))
                .relations(List.of(EntityRelationDefinition.child("lines", "invoice", "invoice_line", "invoiceId")))
                .references(List.of(EntityReferenceDefinition.to("invoice_line", "invoiceId",
                                ReferenceTarget.of(moduleAlias, "invoice"))
                        .withRuntimeConfig("code", "title", null, null, Set.of())
                        .withIntegrity(new ReferenceIntegrityPolicy(policy))))
                .associationViews(List.of(EntityAssociationViewDefinition.reference(
                        "invoice", "invoice_line", moduleAlias, "invoice", "invoiceId")))
                .build();
    }

    private EntityDefinition invoiceEntity() {
        return new EntityDefinition(
                "invoice",
                "app_invoice_ability_it",
                "Invoice",
                List.of(
                        FieldDefinition.string("code", "Code").length(64).required().unique(),
                        FieldDefinition.titleField().required(),
                        FieldDefinition.parentId(),
                        FieldDefinition.sortOrder()
                )
        ).withCapabilities(EntityCapability.CRUD, EntityCapability.TREE, EntityCapability.SORT,
                EntityCapability.REFERENCE, EntityCapability.DATA_SCOPE);
    }

    private EntityDefinition invoiceLineEntity() {
        return new EntityDefinition(
                "invoice_line",
                "app_invoice_line_ability_it",
                "Invoice Line",
                List.of(
                        FieldDefinition.string("invoiceId", "Invoice").column("invoice_id").length(64).required().indexed(),
                        FieldDefinition.titleField().required()
                )
        ).withCapabilities(EntityCapability.CRUD, EntityCapability.REFERENCE);
    }

    private EntityDefinition facadeContractEntity(String tableName) {
        return new EntityDefinition(
                "contract",
                tableName,
                "Contract",
                List.of(
                        FieldDefinition.string("code", "Code").length(64).required().unique(),
                        FieldDefinition.titleField().required(),
                        FieldDefinition.enabled()
                )
        ).withCapabilities(EntityCapability.CRUD, EntityCapability.REFERENCE, EntityCapability.ENABLE);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableTransactionManagement
    static class TestApplication {

        @Bean
        DataSource dataSource() {
            return org.springframework.boot.jdbc.DataSourceBuilder.create()
                    .url(postgres.getJdbcUrl())
                    .username(postgres.getUsername())
                    .password(postgres.getPassword())
                    .driverClassName(postgres.getDriverClassName())
                    .build();
        }

        @Bean
        DynamicSchemaService dynamicSchemaService(IDatabaseOperations<?> operations) {
            return new DynamicSchemaService(operations);
        }

        @Bean
        DynamicTransactionProbe dynamicTransactionProbe() {
            return new DynamicTransactionProbe();
        }
    }

    static class DynamicTransactionProbe {

        @Transactional
        public void ensureTwiceWithCommittedSchemaDiscovery(DynamicSchemaService schemaService,
                IDatabaseOperations<?> operations, EntityDefinition entity, boolean rollback) {
            schemaService.ensureTable(entity);
            // A separate connection cannot see our uncommitted DDL. Simulate ordinary concurrent
            // schema discovery replacing the process-wide cache between metadata publications.
            java.util.concurrent.CompletableFuture.runAsync(() -> {
                operations.resetDBInfo();
                operations.getDBInfo();
            }).join();
            schemaService.ensureTable(entity);
            if (rollback) throw new IllegalStateException("rollback repeated schema ensure");
        }

        @Transactional
        public void ensureTableThenFail(DynamicSchemaService schemaService, EntityDefinition entity) {
            schemaService.ensureTable(entity);
            throw new RuntimeException("rollback schema ensure");
        }

        @Transactional
        public void insertInvoiceWithLineThenFail(DynamicEntityService invoiceService,
                                                  DynamicEntityService lineService,
                                                  DynamicRecordRuntime runtime,
                                                  String code,
                                                  String lineTitle) {
            DynamicRecord invoice = runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", code)
                    .setValue("title", "Rollback insert");
            DynamicRecord line = runtime.newRecord("sales.invoice", "invoice_line")
                    .setValue("title", lineTitle);
            invoice.setChildren("lines", List.of(line));
            String invoiceId = invoiceService.insert(invoice);

            DynamicRecord loadedInvoice = invoiceService.select(invoiceId);
            DynamicRecord loadedLine = lineService.select(line.getId());
            assertThat(loadedInvoice).isNotNull();
            assertThat(loadedLine).isNotNull();
            assertThat(loadedLine.getValue("invoiceId")).isEqualTo(invoiceId);
            assertThat(invoiceService.selectAllWithCache())
                    .extracting(record -> record.getValue("code"))
                    .contains(code);
            assertThat(lineService.selectAllWithCache())
                    .extracting(record -> record.getValue("title"))
                    .contains(lineTitle);
            throw new RuntimeException("rollback dynamic insert");
        }

        @Transactional
        public void replaceInvoiceLinesThenFail(DynamicEntityService invoiceService,
                                                DynamicEntityService lineService,
                                                DynamicRecordRuntime runtime,
                                                String invoiceId,
                                                String retainedLineId,
                                                String removedLineId,
                                                String code) {
            DynamicRecord currentInvoice = invoiceService.select(invoiceId);
            DynamicRecord currentRetainedLine = lineService.select(retainedLineId);

            DynamicRecord retainedLine = runtime.newRecord("sales.invoice", "invoice_line")
                    .setValue("title", "Retained after " + code);
            retainedLine.setId(retainedLineId);
            retainedLine.setVersion(currentRetainedLine.getVersion());
            DynamicRecord newLine = runtime.newRecord("sales.invoice", "invoice_line")
                    .setValue("title", "New after " + code);
            DynamicRecord invoice = runtime.newRecord("sales.invoice", "invoice")
                    .setValue("code", code)
                    .setValue("title", "After replace");
            invoice.setId(invoiceId);
            invoice.setVersion(currentInvoice.getVersion());
            invoice.setChildren("lines", List.of(retainedLine, newLine));
            invoiceService.update(invoice);

            assertThat(invoiceService.select(invoiceId).getValue("title")).isEqualTo("After replace");
            assertThat(lineService.select(retainedLineId).getValue("title")).isEqualTo("Retained after " + code);
            assertThat(lineService.select(newLine.getId())).isNotNull();
            assertThat(lineService.select(removedLineId)).isNull();
            assertThat(lineService.selectIgnoreSoftDelete(removedLineId)).isNotNull();
            assertThat(invoiceService.selectAllWithCache())
                    .extracting(record -> record.getValue("title"))
                    .contains("After replace");
            assertThat(lineService.selectAllWithCache())
                    .extracting(record -> record.getValue("title"))
                    .contains("Retained after " + code, "New after " + code)
                    .doesNotContain("Removed before " + code);
            throw new RuntimeException("rollback dynamic replace");
        }
    }
}
