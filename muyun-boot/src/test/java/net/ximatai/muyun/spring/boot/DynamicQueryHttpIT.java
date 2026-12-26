package net.ximatai.muyun.spring.boot;

import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.department.Department;
import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import net.ximatai.muyun.spring.web.WebPageRequest;
import net.ximatai.muyun.spring.web.WebPageResponse;
import net.ximatai.muyun.spring.web.WebQueryCondition;
import net.ximatai.muyun.spring.web.WebQueryRequest;
import net.ximatai.muyun.spring.web.WebSort;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord;
import net.ximatai.muyun.spring.platform.application.Application;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.employee.Employee;
import net.ximatai.muyun.spring.platform.metadata.MetadataField;
import net.ximatai.muyun.spring.platform.metadata.MetadataFieldChangeSetDraft;
import net.ximatai.muyun.spring.platform.metadata.MetadataFieldForm;
import net.ximatai.muyun.spring.platform.metadata.MetadataFieldOwnership;
import net.ximatai.muyun.spring.platform.metadata.MetadataFieldPropertyDraft;
import net.ximatai.muyun.spring.platform.metadata.MetadataFieldPropertyKind;
import net.ximatai.muyun.spring.platform.metadata.MetadataFieldReferenceConfigDraft;
import net.ximatai.muyun.spring.platform.metadata.MetadataService;
import net.ximatai.muyun.spring.platform.metadata.MetadataRelationChangeSetApplyCommand;
import net.ximatai.muyun.spring.platform.metadata.MetadataRelationChangeSetPreviewCommand;
import net.ximatai.muyun.spring.platform.metadata.ModuleMetadataRelation;
import net.ximatai.muyun.spring.platform.metadata.RelationRole;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevision;
import net.ximatai.muyun.spring.platform.ui.PlatformPresentationRevisionStatus;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.user.PasswordStatus;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.iam.role.Role;
import net.ximatai.muyun.spring.iam.role.RoleAssignmentType;
import net.ximatai.muyun.spring.iam.role.RoleDefaultScope;
import net.ximatai.muyun.spring.iam.role.DataScopePolicy;
import net.ximatai.muyun.spring.iam.role.RoleSharePolicy;
import net.ximatai.muyun.spring.iam.role.TenantScopePolicy;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import net.ximatai.muyun.spring.platform.web.ModuleExecutionPlanCatalog;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.stream.StreamSupport;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DynamicQueryHttpIT extends ApplicationHttpFixture {
    @Test
    void businessCodeConfigurationHttpBindsCompilesPreviewsAndGeneratesThroughTheRealSaveChain() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "codedyn" + suffix, module = application + ".record";
        installDynamicReferenceTarget(application, module, "target");
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("code-contract", "Code contract"));
             var scope = TenantContext.system("prepare code field schema")) {
            var relation = moduleMetadataRelationService.list(Criteria.of().eq("moduleAlias", module).eq("relationRole", RelationRole.MAIN), ALL).getFirst();
            var schema = applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataService.class).select(relation.getMetadataId());
            var field = new MetadataField(); field.setFieldName("documentNo"); field.setColumnName("document_no");
            field.setTitle("单据编码"); field.setFieldSpecAlias("string"); field.setFieldForm(MetadataFieldForm.PHYSICAL);
            field.setFieldOwnership(MetadataFieldOwnership.BUSINESS); field.setEnabled(true);
            var proposal = new MetadataRelationChangeSetPreviewCommand(schema.getVersion(), Map.of(), List.of(
                    new MetadataFieldChangeSetDraft(MetadataFieldChangeSetDraft.Operation.ADD, null, null, field)));
            var check = metadataChangeSetPreviewService.preview(module, relation.getId(), proposal);
            assertThat(check.valid()).withFailMessage("code field schema: %s", check.errors()).isTrue();
            metadataChangeSetApplyService.apply(module, relation.getId(), new MetadataRelationChangeSetApplyCommand(proposal, check.proposalFingerprint()));
        }
        String tenant = insertActiveTenant("code_config_" + suffix);
        openTenantApplication(tenant, application);
        String token = issueSuperAdminSessionToken();
        HttpHeaders headers = bearerHeaders(token); headers.set("X-MuYun-Tenant-Id", tenant);
        try {
            var targets = restTemplate.exchange("/platform.code_rule/targets?moduleAlias=" + module, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(targets.getStatusCode()).withFailMessage("code targets: %s", targets.getBody()).isEqualTo(HttpStatus.OK);
            var field = java.util.stream.StreamSupport.stream(targets.getBody().get(0).path("fields").spliterator(), false)
                    .filter(item -> item.path("fieldName").asText().equals("documentNo")).findFirst().orElseThrow();
            var rule = new net.ximatai.muyun.spring.platform.code.CodeRule();
            rule.setTitle("配置闭环"); rule.setModuleAlias(module); rule.setEntityAlias("target"); rule.setFieldName("documentNo");
            rule.setFieldRole(net.ximatai.muyun.spring.platform.code.CodeFieldRole.PRIMARY); rule.setFieldTrigger(net.ximatai.muyun.spring.ability.code.CodeTrigger.SAVE); rule.setEnabled(false);
            var literal = new net.ximatai.muyun.spring.platform.code.CodeRuleSegment();
            literal.setSegmentType(net.ximatai.muyun.spring.platform.code.CodeSegmentType.CONSTANT); literal.setFixedValue("CFG-");
            var sequence = new net.ximatai.muyun.spring.platform.code.CodeRuleSegment();
            sequence.setSegmentType(net.ximatai.muyun.spring.platform.code.CodeSegmentType.SEQUENCE); sequence.setLength(4);
            rule.setSegments(List.of(literal, sequence));
            var policy = new net.ximatai.muyun.spring.platform.code.CodeSequencePolicy(); policy.setSequenceLength(4); rule.setSequencePolicy(policy);
            var trial = restTemplate.exchange("/platform.code_rule/preview", HttpMethod.POST,
                    new HttpEntity<>(Map.of("rule", rule, "context", Map.of(), "sequenceValue", 1), headers), JsonNode.class);
            assertThat(trial.getStatusCode()).withFailMessage("code trial: %s", trial.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(trial.getBody().path("value").asText()).isEqualTo("CFG-0001");
            // Previewing and saving a disabled draft must not install BUSINESS_CODE on the entity.
            var draftResponse = restTemplate.exchange("/platform.code_rule/saveTree", HttpMethod.POST,
                    new HttpEntity<>(rule, headers), net.ximatai.muyun.spring.platform.code.CodeRule.class);
            assertThat(draftResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
            rule = draftResponse.getBody();
            assertThat(rule.getFieldTrigger()).isEqualTo(net.ximatai.muyun.spring.ability.code.CodeTrigger.SAVE);
            var draftTargets = restTemplate.exchange("/platform.code_rule/targets?moduleAlias=" + module, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(java.util.stream.StreamSupport.stream(draftTargets.getBody().get(0).path("fields").spliterator(), false)
                    .filter(item -> item.path("fieldName").asText().equals("documentNo")).findFirst().orElseThrow().path("role").isNull()).isTrue();
            try (var actor = CurrentUserContext.use(CurrentUser.systemUser("code-contract", "Code contract")); var scope = TenantContext.use(tenant)) {
                var ordinary = dynamicRecordService.newRecord(module, "target").setValue("title", "草稿不影响普通业务");
                dynamicRecordService.create(module, "target", ordinary);
                assertThat(ordinary.getValue("documentNo")).isNull();
            }
            // Activation writes the shared declaration first, then validates the format. A failure rolls both back.
            rule.setEnabled(true);
            rule.getSegments().getFirst().setFixedValue("X".repeat(1000));
            String invalidRequest = java.util.UUID.randomUUID().toString();
            var invalidActivation = restTemplate.exchange("/platform.code_rule/save-requests/" + invalidRequest, HttpMethod.POST, new HttpEntity<>(rule, headers), JsonNode.class);
            assertThat(invalidActivation.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            String receiptQuery = "?moduleAlias=" + module + "&entityAlias=target&fieldName=documentNo";
            var rejectedReceipt = restTemplate.exchange("/platform.code_rule/save-requests/" + invalidRequest + receiptQuery,
                    HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(rejectedReceipt.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(rejectedReceipt.getBody().path("committed").asBoolean()).isFalse();
            var afterFailure = restTemplate.exchange("/platform.code_rule/targets?moduleAlias=" + module, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(java.util.stream.StreamSupport.stream(afterFailure.getBody().get(0).path("fields").spliterator(), false)
                    .filter(item -> item.path("fieldName").asText().equals("documentNo")).findFirst().orElseThrow().path("role").isNull()).isTrue();
            rule.getSegments().getFirst().setFixedValue("CFG-");
            String activationRequest = java.util.UUID.randomUUID().toString();
            var saved = restTemplate.exchange("/platform.code_rule/save-requests/" + activationRequest, HttpMethod.POST, new HttpEntity<>(rule, headers), JsonNode.class);
            assertThat(saved.getStatusCode()).withFailMessage("save code tree: %s", saved.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(saved.getBody().path("fieldRole").asText()).isEqualTo("PRIMARY");
            var committedReceipt = restTemplate.exchange("/platform.code_rule/save-requests/" + activationRequest + receiptQuery,
                    HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(committedReceipt.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(committedReceipt.getBody().path("committed").asBoolean()).isTrue();
            assertThat(committedReceipt.getBody().path("ruleId").asText()).isEqualTo(saved.getBody().path("id").asText());
            var replay = restTemplate.exchange("/platform.code_rule/save-requests/" + activationRequest, HttpMethod.POST,
                    new HttpEntity<>(rule, headers), JsonNode.class);
            assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(replay.getBody().path("version").asInt()).isEqualTo(saved.getBody().path("version").asInt());
            var querySchema = restTemplate.exchange("/platform.code_rule/query/schema", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(querySchema.getStatusCode()).withFailMessage("code standard page: %s", querySchema.getBody()).isEqualTo(HttpStatus.OK);
            try (var actor = CurrentUserContext.use(CurrentUser.systemUser("code-contract", "Code contract"));
                 var scope = TenantContext.use(tenant)) {
                var record = dynamicRecordService.newRecord(module, "target").setValue("title", "配置后的真实单据");
                dynamicRecordService.create(module, "target", record);
                assertThat(dynamicRecordService.select(module, "target", record.getId()).getValue("documentNo")).isEqualTo("CFG-0001");
                var ledger = applicationContext.getBean(net.ximatai.muyun.spring.platform.code.CodeLedgerEntryService.class);
                assertThat(ledger.activeBindings(module, "target", record.getId()).getFirst().getCodeValue()).isEqualTo("CFG-0001");
                String entryId = ledger.activeBindings(module, "target", record.getId()).getFirst().getId();
                var inspection = restTemplate.exchange("/platform.code_rule/ops/ledgerEntry/" + entryId + "/inspect", HttpMethod.POST,
                        new HttpEntity<>(headers), JsonNode.class);
                assertThat(inspection.getStatusCode()).withFailMessage("code ledger inspection: %s", inspection.getBody()).isEqualTo(HttpStatus.OK);
                assertThat(inspection.getBody().path("reason").asText()).isEqualTo("MATCHED");
                var retained = restTemplate.exchange("/platform.code_rule/ops/ledgerEntry/" + entryId + "/release", HttpMethod.POST,
                        new HttpEntity<>(Map.of("reason", "consistent owner"), headers), JsonNode.class);
                assertThat(retained.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(retained.getBody().path("status").asText()).isEqualTo("ACTIVE");
            }
            var activeTargets = restTemplate.exchange("/platform.code_rule/targets?moduleAlias=" + module, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            var boundField = java.util.stream.StreamSupport.stream(activeTargets.getBody().get(0).path("fields").spliterator(), false)
                    .filter(item -> item.path("fieldName").asText().equals("documentNo")).findFirst().orElseThrow();
            Map<String, Object> binding = new java.util.LinkedHashMap<>();
            binding.put("moduleAlias", module); binding.put("entityAlias", "target"); binding.put("fieldName", "documentNo");
            binding.put("trigger", "SAVE"); binding.put("expectedVersion", boundField.path("bindingVersion").asInt());
            try (var actor = CurrentUserContext.use(CurrentUser.systemUser("code-contract", "Code contract")); var scope = TenantContext.system("validate code/reference exclusion")) {
                var relation = moduleMetadataRelationService.list(Criteria.of().eq("moduleAlias", module).eq("relationRole", RelationRole.MAIN), ALL).getFirst();
                var metadataField = applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataFieldService.class).select(boundField.path("metadataFieldId").asText());
                var reference = new net.ximatai.muyun.spring.platform.metadata.MetadataFieldReferenceConfig();
                reference.setMetadataFieldId(metadataField.getId()); reference.setRelationId(relation.getId()); reference.setTargetModuleAlias(module);
                assertThatThrownBy(() -> applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataFieldReferenceConfigService.class).validateDraft(reference, metadataField, relation))
                        .hasMessageContaining("Business code fields cannot become references");
            }
            binding.put("role", "NORMAL");
            var removal = restTemplate.exchange("/platform.code_rule/binding", HttpMethod.POST, new HttpEntity<>(binding, headers), JsonNode.class);
            assertThat(removal.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(removal.getBody().path("textSource").path("sourceId").asText()).isEqualTo("platform.rejection.code-configuration.active-binding");
            binding.put("role", "PRIMARY"); binding.put("trigger", "EXPLICIT");
            var triggerChange = restTemplate.exchange("/platform.code_rule/binding", HttpMethod.POST, new HttpEntity<>(binding, headers), JsonNode.class);
            assertThat(triggerChange.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        } finally { userSessionService.logout(token); org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes(); }
    }

    @Test
    void committedDynamicConfigurationHasQueryableActivationAndVersionBoundRetry() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "actdyn" + suffix, module = application + ".record";
        installDynamicReferenceTarget(application, module, "target");
        String token = issueSuperAdminSessionToken();
        try {
            HttpHeaders headers = bearerHeaders(token);
            String path = "/platform.module/" + module + "/runtime/activation";
            ResponseEntity<JsonNode> status = restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(status.getStatusCode()).withFailMessage("activation status: %s", status.getBody()).isEqualTo(HttpStatus.OK);
            int revision = status.getBody().path("desiredRevision").asInt();
            assertThat(revision).isPositive();
            assertThat(status.getBody().path("status").asText()).isEqualTo("ACTIVE");
            assertThat(status.getBody().path("installedRevision").asInt()).isEqualTo(revision);
            ResponseEntity<JsonNode> stale = restTemplate.exchange(path + "/retry?expectedRevision=" + (revision - 1),
                    HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
            assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            ResponseEntity<JsonNode> retried = restTemplate.exchange(path + "/retry?expectedRevision=" + revision,
                    HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
            assertThat(retried.getStatusCode()).withFailMessage("activation retry: %s", retried.getBody()).isEqualTo(HttpStatus.OK);
            // Simulate an incompatible persisted page after an upgrade: entity compilation succeeds, page compilation fails.
            Map<String, Object> pageRevision = jdbcTemplate.queryForMap("""
                    select r.id, r.ui_tree_json from platform_presentation_revision r
                    join platform_presentation_variant v on v.id = r.variant_id
                    join platform_page_definition p on p.id = v.page_id
                    where p.module_alias = ? and r.status = 'published'
                    """, module);
            jdbcTemplate.update("update platform_presentation_revision set ui_tree_json = ? where id = ?",
                    "{invalid-page}", pageRevision.get("id"));
            var plans = applicationContext.getBean(net.ximatai.muyun.spring.platform.web.ModuleExecutionPlanCatalog.class);
            try {
                ResponseEntity<JsonNode> failed = restTemplate.exchange(path + "/retry?expectedRevision=" + revision,
                        HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
                assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.OK);
                ResponseEntity<JsonNode> failedStatus = restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
                assertThat(failedStatus.getBody().path("status").asText()).withFailMessage("failed activation: %s", failed.getBody()).isEqualTo("FAILED");
                assertThat(plans.find(module)).isEmpty();
                assertThatThrownBy(() -> dynamicRecordService.mainEntity(module).newRecord()).hasMessageContaining("unknown module alias");
            } finally {
                jdbcTemplate.update("update platform_presentation_revision set ui_tree_json = ? where id = ?",
                        pageRevision.get("ui_tree_json"), pageRevision.get("id"));
            }
            restTemplate.exchange(path + "/retry?expectedRevision=" + revision, HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
            assertThat(plans.find(module)).isPresent();
            assertThat(dynamicRecordService.mainEntity(module).newRecord()).isNotNull();
            String tenant = insertActiveTenant("activation_" + suffix), user = "actuser_" + suffix;
            insertUser(tenant, user, user);
            jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", user);
            HttpHeaders denied = bearerHeaders(issueActiveSessionToken(tenant, user, "activation-denied"));
            assertThat(restTemplate.exchange(path + "/retry?expectedRevision=" + revision, HttpMethod.POST,
                    new HttpEntity<>(denied), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        } finally { userSessionService.logout(token); }
    }

    @Test
    void dynamicAggregateRecycleBinRestoresActualCascadeChildrenFromTheSameDeletion() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "aggdyn" + suffix, module = application + ".record";
        String tenant = insertActiveTenant("aggregate_" + suffix), user = "agguser_" + suffix;
        installDynamicReferenceTarget(application, module, "target", true);
        openTenantApplication(tenant, application);
        insertUser(tenant, user, user);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", user);
        ModuleMetadataRelation child;
        try (var ignored = TenantContext.system("configure aggregate deletion fixture")) {
            child = moduleMetadataRelationService.list(Criteria.of().eq("moduleAlias", module)
                    .eq("relationRole", RelationRole.CHILD), ALL).getFirst();
            var fields = applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataFieldService.class);
            var foreignKey = fields.list(Criteria.of().eq("metadataId", child.getMetadataId())
                    .eq("fieldName", child.getForeignKey()), ALL).getFirst();
            var config = new net.ximatai.muyun.spring.platform.metadata.MetadataFieldReferenceConfig();
            config.setMetadataFieldId(foreignKey.getId());
            config.setRelationId(child.getId());
            config.setTargetMetadataId(child.getParentMetadataId());
            config.setTargetUnavailablePolicy(net.ximatai.muyun.spring.ability.reference.ReferenceTargetUnavailablePolicy.CASCADE_DELETE);
            applicationContext.getBean(net.ximatai.muyun.spring.platform.metadata.MetadataFieldReferenceConfigService.class).insert(config);
        }
        String root = insertDynamicReferenceTarget(module, "target", tenant, user, "Aggregate root");
        String childId, operation;
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("fixture", "Fixture"));
             var ignored = TenantContext.use(tenant)) {
            var line = dynamicRecordService.newRecord(module, "line").setValue(child.getForeignKey(), root);
            childId = dynamicRecordService.entity(module, "line").create(line);
            dynamicRecordService.mainEntity(module).delete(root);
            operation = recycleBinFacade.list(dynamicRecordService.mainEntity(module), ALL).getFirst().sourceDeleteOperationId();
        }
        assertThat(jdbcTemplate.queryForObject("select deleted from " + application + "_line where id = ?", Boolean.class, childId)).isTrue();
        grantTenantScopedEmploymentAction(tenant, user, suffix, module, PlatformAction.RECYCLE_BIN_QUERY, RoleDefaultScope.OWNER);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_RESTORE.code());
        }
        HttpHeaders headers = bearerHeaders(issueActiveSessionToken(tenant, user, "aggregate"));
        ResponseEntity<JsonNode> restored = restTemplate.exchange("/" + module + "/recycle-bin/" + operation + "/restore",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertThat(restored.getStatusCode()).withFailMessage("aggregate restore: %s", restored.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select deleted from " + application + "_target where id = ?", Boolean.class, root)).isFalse();
        assertThat(jdbcTemplate.queryForObject("select deleted from " + application + "_line where id = ?", Boolean.class, childId))
                .withFailMessage("aggregate restore: %s", restored.getBody()).isFalse();
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("fixture", "Fixture"));
             var ignored = TenantContext.use(tenant)) {
            dynamicRecordService.mainEntity(module).delete(root);
            operation = recycleBinFacade.list(dynamicRecordService.mainEntity(module), ALL).getFirst().sourceDeleteOperationId();
            String relationCode = dynamicRecordService.relations(module).getFirst().code();
            assertThat(dynamicRecordService.aggregateChildrenForRecycleBin(module, root, relationCode))
                    .extracting(net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord::getId).containsExactly(childId);
            assertThatThrownBy(() -> dynamicRecordService.entity(module, "line").purge(childId))
                    .isInstanceOf(UnsupportedOperationException.class);
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_PURGE.code());
        }
        ResponseEntity<JsonNode> purged = restTemplate.exchange("/" + module + "/recycle-bin/" + operation + "/purge",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertThat(purged.getStatusCode()).withFailMessage("aggregate purge: %s", purged.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select count(*) from " + application + "_target where id = ?", Integer.class, root)).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from " + application + "_line where id = ?", Integer.class, childId)).isZero();
    }

    @Test
    void unscopedRecycleBinPublishesOnlyActionGrantsAndKeepsTenantIsolation() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "noscopedyn" + suffix, module = application + ".record";
        String tenant = insertActiveTenant("recycle_" + suffix);
        String other = insertActiveTenant("away_" + suffix);
        String operator = "operator_" + suffix;
        installDynamicReferenceTarget(application, module, "target",
                Map.of(EntityCapability.RECYCLE_BIN, true, EntityCapability.DATA_SCOPE, false));
        openTenantApplication(tenant, application);
        insertUser(tenant, operator, operator);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", operator);
        var actions = applicationContext.getBean(net.ximatai.muyun.spring.platform.module.PlatformModuleActionService.class);
        var query = actions.requireExecutionPolicy(module, "recycleBinQuery");
        assertThat(query.actionAuth()).isTrue();
        assertThat(query.requiresDataScope()).isFalse();
        var ids = new java.util.HashMap<String, String>();
        var operations = new java.util.HashMap<String, String>();
        for (String targetTenant : List.of(tenant, other)) {
            try (var actor = CurrentUserContext.use(CurrentUser.systemUser("fixture", "Fixture"));
                 var ignored = TenantContext.use(targetTenant)) {
                var row = dynamicRecordService.newRecord(module, "target").setValue("title", targetTenant);
                var service = dynamicRecordService.mainEntity(module);
                ids.put(targetTenant, service.create(row));
                service.delete(ids.get(targetTenant));
                operations.put(targetTenant, recycleBinFacade.list(service, ALL).getFirst().sourceDeleteOperationId());
            }
        }
        var headers = bearerHeaders(issueActiveSessionToken(tenant, operator, "recycle"));
        var request = new HttpEntity<>(Map.of(), headers);
        String root = "/" + module + "/recycle-bin/";
        assertThat(restTemplate.exchange(root + "query", HttpMethod.POST, request, JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        grantTenantScopedEmploymentAction(tenant, operator, suffix, module, PlatformAction.RECYCLE_BIN_QUERY);
        try (var ignored = TenantContext.use(tenant)) {
            assertThatThrownBy(() -> roleService.grantAction("rv_act_role_" + suffix, module, "recycleBinQuery",
                    DataScopePolicy.OWNER, TenantScopePolicy.CURRENT_TENANT))
                    .hasFieldOrPropertyWithValue("code", "iam.role.scope-disabled");
        }
        var page = restTemplate.exchange(root + "query", HttpMethod.POST, request, JsonNode.class);
        assertThat(page.getStatusCode()).as("%s", page.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody().path("records")).hasSize(1);
        var item = page.getBody().path("records").get(0);
        assertThat(item.toString()).contains(tenant).doesNotContain(other);
        var view = restTemplate.exchange(root + "view/" + ids.get(tenant), HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(view.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(view.getBody().path("values").path("title").asText()).isEqualTo(tenant);
        assertThat(restTemplate.exchange(root + "view/" + ids.get(other), HttpMethod.GET, new HttpEntity<>(headers),
                JsonNode.class).getStatusCode().is4xxClientError()).isTrue();
        String restore = root + item.path("sourceDeleteOperationId").asText() + "/restore";
        assertThat(restTemplate.exchange(restore, HttpMethod.POST, request, JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, "recycleBinRestore");
        }
        assertThat(restTemplate.exchange(restore, HttpMethod.POST, request, JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("fixture", "Fixture"));
             var ignored = TenantContext.use(tenant)) {
            var service = dynamicRecordService.mainEntity(module);
            service.delete(ids.get(tenant));
            String purge = root + recycleBinFacade.list(service, ALL).getFirst().sourceDeleteOperationId() + "/purge";
            assertThat(restTemplate.exchange(purge, HttpMethod.POST, request, JsonNode.class).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
            roleService.grantAction("rv_act_role_" + suffix, module, "recycleBinPurge");
            assertThat(restTemplate.exchange(purge, HttpMethod.POST, request, JsonNode.class).getStatusCode())
                    .isEqualTo(HttpStatus.OK);
        }
        for (var action : List.of("restore", "purge")) {
            assertThat(restTemplate.exchange(root + operations.get(other) + "/" + action, HttpMethod.POST,
                    request, JsonNode.class).getStatusCode().is4xxClientError()).isTrue();
        }
        assertThat(jdbcTemplate.queryForList("select id from " + application + "_target where deleted", String.class))
                .containsExactly(ids.get(other));
    }

    @Test
    void dynamicRecycleBinMustUsePublishedCapabilitiesRealStorageAndIndependentPermissions() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "recdyn" + suffix;
        String module = application + ".record";
        String tenant = insertActiveTenant("recycle_" + suffix);
        String otherTenant = insertActiveTenant("recycle_other_" + suffix);
        installDynamicReferenceTarget(application, module, "target", true);
        openTenantApplication(tenant, application);
        String operator = "recycle_user_" + suffix;
        insertUser(tenant, operator, operator);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", operator);
        String visible = insertDynamicReferenceTarget(module, "target", tenant, operator, "Retained visible");
        String hidden = insertDynamicReferenceTarget(module, "target", tenant, "another", "Retained hidden");
        String outside = insertDynamicReferenceTarget(module, "target", otherTenant, operator, "Retained outside");
        Map<String, String> operations = new java.util.HashMap<>();
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("recycle-fixture", "Fixture"))) {
            for (String id : List.of(visible, hidden, outside)) {
                try (var ignored = TenantContext.use(id.equals(outside) ? otherTenant : tenant)) {
                    dynamicRecordService.mainEntity(module).delete(id);
                    recycleBinFacade.list(dynamicRecordService.mainEntity(module), ALL)
                            .forEach(item -> operations.put(item.record().getId(), item.sourceDeleteOperationId()));
                }
            }
        }
        grantTenantScopedEmploymentAction(tenant, operator, suffix, module,
                PlatformAction.RECYCLE_BIN_QUERY, RoleDefaultScope.OWNER);
        HttpHeaders headers = bearerHeaders(issueActiveSessionToken(tenant, operator, "recycle"));
        ResponseEntity<JsonNode> query = restTemplate.exchange("/" + module + "/recycle-bin/query", HttpMethod.POST,
                new HttpEntity<>(Map.of(), headers), JsonNode.class);
        assertThat(query.getStatusCode()).withFailMessage("recycle query: %s", query.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(query.getBody().path("records")).hasSize(1);
        JsonNode item = query.getBody().path("records").get(0);
        assertThat(item.path("record").path("id").asText()).isEqualTo(visible);
        assertThat(item.path("sourceDeleteOperationId").asText()).isEqualTo(operations.get(visible));
        assertThat(item.path("restorable").asBoolean()).isTrue();
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_QUERY.code(),
                    DataScopePolicy.ALL, TenantScopePolicy.CURRENT_TENANT);
        }
        ResponseEntity<JsonNode> all = restTemplate.exchange("/" + module + "/recycle-bin/query", HttpMethod.POST,
                new HttpEntity<>(Map.of(), headers), JsonNode.class);
        assertThat(all.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(all.getBody().path("records")).hasSize(2);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_QUERY.code(),
                    DataScopePolicy.OWNER, TenantScopePolicy.CURRENT_TENANT);
        }
        ResponseEntity<JsonNode> view = restTemplate.exchange("/" + module + "/recycle-bin/view/" + visible,
                HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(view.getStatusCode()).withFailMessage("recycle view: %s", view.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(view.getBody().path("values").path("title").asText()).isEqualTo("Retained visible");
        assertThat(restTemplate.exchange("/" + module + "/recycle-bin/" + operations.get(visible) + "/restore",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_RESTORE.code());
        }
        for (String inaccessible : List.of(hidden, outside)) {
            assertThat(restTemplate.exchange("/" + module + "/recycle-bin/" + operations.get(inaccessible) + "/restore",
                    HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class).getStatusCode().is4xxClientError()).isTrue();
        }
        ResponseEntity<JsonNode> restored = restTemplate.exchange("/" + module + "/recycle-bin/" + operations.get(visible) + "/restore",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertThat(restored.getStatusCode()).withFailMessage("recycle restore: %s", restored.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select deleted from " + application + "_target where id = ?", Boolean.class, visible)).isFalse();
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("recycle-fixture", "Fixture"));
             var ignored = TenantContext.use(tenant)) {
            dynamicRecordService.mainEntity(module).delete(visible);
            recycleBinFacade.list(dynamicRecordService.mainEntity(module), ALL)
                    .forEach(row -> operations.put(row.record().getId(), row.sourceDeleteOperationId()));
        }
        String purgePath = "/" + module + "/recycle-bin/" + operations.get(visible) + "/purge";
        assertThat(restTemplate.exchange(purgePath, HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction("rv_act_role_" + suffix, module, PlatformAction.RECYCLE_BIN_PURGE.code());
        }
        ResponseEntity<JsonNode> purged = restTemplate.exchange(purgePath, HttpMethod.POST,
                new HttpEntity<>(headers), JsonNode.class);
        assertThat(purged.getStatusCode()).withFailMessage("recycle purge: %s", purged.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select count(*) from " + application + "_target where id = ?", Integer.class, visible))
                .withFailMessage("purge outcome: %s", purged.getBody()).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from " + application + "_target where deleted = true", Integer.class)).isEqualTo(2);
    }

    @Test
    void shouldSearchAndPageBeyondTwoHundredRecordsThroughStaticAndDynamicHttpQueries() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String application = "query" + suffix;
        String module = application + ".target";
        String tenant = insertActiveTenant("query_tenant_" + suffix);
        String outsideTenant = insertActiveTenant("query_outside_" + suffix);
        installDynamicReferenceTarget(application, module, "target");
        openTenantApplication(tenant, application);
        String operator = "query_user_" + suffix;
        insertUser(tenant, operator, operator);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", operator);
        grantTenantScopedEmploymentAction(tenant, operator, suffix, module, PlatformAction.VIEW, RoleDefaultScope.OWNER);
        String prefix = "Query " + suffix + " ";
        for (int index = 0; index < 201; index++) {
            String title = prefix + String.format("%03d", index);
            insertDynamicReferenceTarget(module, "target", tenant, operator, title);
            try (var user = CurrentUserContext.use(CurrentUser.systemUser("query-fixture", "Query fixture"));
                 var scope = TenantContext.system("static query fixture")) {
                Application record = new Application();
                record.setAlias(application + "_" + index);
                record.setTitle(title);
                applicationService.insert(record);
            }
        }
        insertDynamicReferenceTarget(module, "target", tenant, "another-owner", prefix + "200");
        insertDynamicReferenceTarget(module, "target", outsideTenant, operator, prefix + "200");
        HttpHeaders dynamicHeaders = bearerHeaders(issueActiveSessionToken(tenant, operator, "query"));
        HttpHeaders staticHeaders = bearerHeaders(issueSuperAdminSessionToken());
        for (String target : List.of("platform.application", module)) {
            HttpHeaders headers = target.equals(module) ? dynamicHeaders : staticHeaders;
            String searchTitle = null;
            Set<String> ids = new LinkedHashSet<>();
            for (int page : List.of(1, 2)) {
                ResponseEntity<JsonNode> response = restTemplate.exchange("/" + target + "/query", HttpMethod.POST,
                        new HttpEntity<>(Map.of("quickSearch", prefix,
                                "page", Map.of("pageNum", page, "pageSize", 200)), headers), JsonNode.class);
                assertThat(response.getStatusCode()).withFailMessage("query %s: %s", target, response.getBody()).isEqualTo(HttpStatus.OK);
                assertThat(response.getBody().path("total").asInt()).isEqualTo(201);
                assertThat(response.getBody().path("records")).hasSize(page == 1 ? 200 : 1);
                response.getBody().path("records").forEach(record -> ids.add(record.path("id").asText()));
                if (page == 2) {
                    JsonNode record = response.getBody().path("records").get(0);
                    searchTitle = (record.has("values") ? record.path("values") : record).path("title").asText();
                    assertThat(searchTitle).startsWith(prefix).isNotEqualTo(prefix);
                }
            }
            assertThat(ids).hasSize(201);
            ResponseEntity<JsonNode> search = restTemplate.exchange("/" + target + "/query", HttpMethod.POST,
                    new HttpEntity<>(Map.of("quickSearch", searchTitle, "page", Map.of("pageNum", 1, "pageSize", 200)), headers), JsonNode.class);
            assertThat(search.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(search.getBody().path("total").asInt()).as("matching total for %s", target).isEqualTo(1);
            assertThat(search.getBody().path("records")).hasSize(1);
        }
    }

    @Test
    void accountRoleDefaultsAndPermissionExplanationMatchScopedDynamicReads() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String tenant = insertActiveTenant("defaults_" + suffix);
        String other = insertActiveTenant("defaults_b_" + suffix);
        String application = "scope" + suffix;
        String module = application + ".target";
        installDynamicReferenceTarget(application, module, "target");
        openTenantApplication(tenant, application);
        String account = "solo_" + suffix;
        String outside = "foreign_" + suffix;
        insertUser(tenant, account, account);
        insertUser(other, outside, outside);
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", account);
        String own = insertDynamicReferenceTarget(module, "target", tenant, account, "Own");
        String hidden = insertDynamicReferenceTarget(module, "target", tenant, "another", "In tenant");
        String foreign = insertDynamicReferenceTarget(module, "target", other, account, "Foreign");
        String roleId = "solo_role_" + suffix;
        try (var scope = TenantContext.use(tenant)) {
            var role = new Role();
            role.setId(roleId);
            role.setTitle("Direct account");
            role.setAssignmentType(RoleAssignmentType.ACCOUNT);
            roleService.insert(role);
            assertThat(role.getSharePolicy()).isEqualTo(RoleSharePolicy.TENANT);
            roleService.grantAction(roleId, module, "view");
            roleService.grantAccountRoleResult(roleId, account, tenant);
        }
        String adminSession = issueSuperAdminSessionToken();
        String memberSession = issueActiveSessionToken(tenant, account, account);
        try {
            HttpHeaders admin = roleScopeHeaders(adminSession, "tenant:" + tenant);
            admin.set(CurrentUserWebFilter.TENANT_HEADER, tenant);
            HttpHeaders member = bearerHeaders(memberSession);
            String explain = "/iam.role/permissions/explain";
            var request = Map.of("userId", account, "moduleAlias", module, "actionCode", "query", "recordId", own);
            assertThat(restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(request, member), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            var matched = restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(request, admin), JsonNode.class);
            assertThat(matched.getStatusCode()).withFailMessage("explanation: %s", matched.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(matched.getBody().path("recordResult").asText()).isEqualTo("MATCHED");
            assertThat(matched.getBody().path("permissionActionCode").asText()).isEqualTo("view");
            JsonNode term = matched.getBody().path("scopes").get(0);
            assertThat(term.path("roleId").asText()).isEqualTo(roleId);
            assertThat(term.path("effective").asText()).isEqualTo("owner");
            assertThat(term.path("configured").asText()).isEqualTo("roleDefault");
            assertThat(term.path("matched").asBoolean()).isTrue();
            assertThat(matched.getBody().toString()).doesNotContain("criteria", "Own", "sql", "password");
            for (String excluded : List.of(hidden, foreign)) {
                var response = restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(Map.of(
                        "userId", account, "moduleAlias", module, "actionCode", "view", "recordId", excluded), admin),
                        JsonNode.class);
                assertThat(response.getBody().path("recordResult").asText()).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
            }
            assertThat(restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(Map.of(
                    "userId", outside, "moduleAlias", module, "actionCode", "view"), admin), JsonNode.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            var denied = restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(Map.of(
                    "userId", account, "moduleAlias", module, "actionCode", "update", "recordId", own), admin), JsonNode.class);
            assertThat(denied.getBody().path("actionAllowed").asBoolean(true)).isFalse();
            assertThat(denied.getBody().path("recordResult").asText()).isEqualTo("ACTION_DENIED");

            String query = "/" + module + "/query";
            var before = restTemplate.exchange(query, HttpMethod.POST, new HttpEntity<>(Map.of(), member), JsonNode.class);
            assertThat(before.getBody().path("records")).hasSize(1);
            assertThat(before.getBody().path("records").get(0).path("id").asText()).isEqualTo(own);
            var role = restTemplate.exchange("/iam.role/view/" + roleId, HttpMethod.GET,
                    new HttpEntity<>(admin), JsonNode.class);
            assertThat(role.getStatusCode()).withFailMessage("role: %s", role.getBody()).isEqualTo(HttpStatus.OK);
            int version = role.getBody().path("version").asInt();
            assertThat(role.getBody().path("defaultReadScope").asText())
                    .withFailMessage("role fields: %s", role.getBody()).isEqualTo("owner");
            var defaults = Map.of("read", "all", "update", "owner", "delete", "owner");
            String replace = "/iam.role/permissionMatrix/" + roleId + "/replace";
            var conflicting = new HttpEntity<>(Map.of("version", version, "defaults", defaults,
                    "actions", List.of(Map.of("moduleAlias", module, "actionCode", "query", "granted", false),
                            Map.of("moduleAlias", module, "actionCode", "view", "granted", true))), admin);
            var conflict = restTemplate.exchange(replace, HttpMethod.POST, conflicting, JsonNode.class);
            assertThat(conflict.getBody().path("code").asText()).isEqualTo("iam.role.duplicate-permission-action");
            var invalid = new HttpEntity<>(Map.of("version", version, "defaults", defaults,
                    "actions", List.of(Map.of("moduleAlias", module, "actionCode", "update",
                            "granted", true, "dataScopePolicy", "organization"))), admin);
            var rejected = restTemplate.exchange(replace, HttpMethod.POST, invalid, JsonNode.class);
            assertThat(rejected.getBody().path("code").asText()).isEqualTo("iam.role.account-role-data-scope-denied");
            var unchanged = restTemplate.exchange(query, HttpMethod.POST, new HttpEntity<>(Map.of(), member), JsonNode.class);
            assertThat(unchanged.getBody().path("records")).hasSize(1);
            var update = new HttpEntity<>(Map.of("version", version, "defaults", defaults,
                    "actions", List.of(Map.of("moduleAlias", module, "actionCode", "update",
                            "granted", true, "dataScopePolicy", "owner"))), admin);
            var saved = restTemplate.exchange(replace, HttpMethod.POST, update, JsonNode.class);
            assertThat(saved.getStatusCode()).withFailMessage("role defaults: %s", saved.getBody()).isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.exchange(replace, HttpMethod.POST, update, JsonNode.class)
                    .getStatusCode().is4xxClientError()).isTrue();
            var after = restTemplate.exchange(query, HttpMethod.POST, new HttpEntity<>(Map.of(), member), JsonNode.class);
            assertThat(after.getBody().path("records")).hasSize(2);
            assertThat(after.getBody().path("records").toString()).doesNotContain(foreign);
            var restricted = restTemplate.exchange(explain, HttpMethod.POST, new HttpEntity<>(Map.of(
                    "userId", account, "moduleAlias", module, "actionCode", "update", "recordId", hidden), admin), JsonNode.class);
            assertThat(restricted.getBody().path("recordResult").asText()).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
            assertThat(restricted.getBody().path("scopes").get(0).path("configured").asText()).isEqualTo("owner");
        } finally {
            userSessionService.logout(memberSession);
            userSessionService.logout(adminSession);
        }
    }

    @Test
    void dynamicSourceSeparatesDeclaredTitlesFromTargetCandidatesAndAccessToTheTargetRecord() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String app = "orders" + suffix, module = app + ".order";
        String directory = "directory" + suffix, target = directory + ".customer";
        String tenant = insertActiveTenant("ref_" + suffix), operator = "user_" + suffix;
        String other = insertActiveTenant("outside_" + suffix);
        insertUser(tenant, operator, operator);
        installDynamicReferenceTarget(directory, target, "customer",
                Map.of(EntityCapability.ENABLE, true), PlatformAction.REFERENCE);
        installDynamicReferenceTarget(app, module, "order", Map.of(), PlatformAction.REFERENCE);
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("source", "Source"));
             var ignored = TenantContext.system("configure order customer projection")) {
            var source = moduleMetadataRelationService.list(Criteria.of().eq("moduleAlias", module)
                    .eq("relationRole", RelationRole.MAIN), ALL).getFirst();
            var customer = moduleMetadataRelationService.list(Criteria.of().eq("moduleAlias", target)
                    .eq("relationRole", RelationRole.MAIN), ALL).getFirst();
            var schema = applicationContext.getBean(MetadataService.class).select(source.getMetadataId());
            var field = new MetadataField();
            field.setFieldName("customerId");
            field.setColumnName("customer_id");
            field.setTitle("Customer");
            field.setFieldSpecAlias("string");
            field.setFieldForm(MetadataFieldForm.PHYSICAL);
            field.setFieldOwnership(MetadataFieldOwnership.BUSINESS);
            field.setEnabled(true);
            var reference = new MetadataFieldReferenceConfigDraft(target, customer.getMetadataId(), "id", "title",
                    null, null, List.of("title:customerTitle"), true);
            var draft = new MetadataFieldPropertyDraft(MetadataFieldPropertyKind.MODULE_REFERENCE, null, reference, null);
            var proposal = new MetadataRelationChangeSetPreviewCommand(schema.getVersion(), Map.of(), List.of(
                    new MetadataFieldChangeSetDraft(MetadataFieldChangeSetDraft.Operation.ADD, null, null, field, draft)));
            var preview = metadataChangeSetPreviewService.preview(module, source.getId(), proposal);
            assertThat(preview.valid()).as("%s", preview.errors()).isTrue();
            metadataChangeSetApplyService.apply(module, source.getId(),
                    new MetadataRelationChangeSetApplyCommand(proposal, preview.proposalFingerprint()));
            var page = pageDefinitionService.list(Criteria.of().eq("moduleAlias", module), ALL).getFirst();
            var variant = presentationVariantService.list(Criteria.of().eq("pageId", page.getId()), ALL).getFirst();
            var published = presentationRevisionService.list(Criteria.of().eq("variantId", variant.getId()), ALL).getFirst();
            var draftPage = new PlatformPresentationRevision();
            draftPage.setVariantId(variant.getId());
            draftPage.setRevisionNo(2);
            draftPage.setTemplateAlias("management");
            draftPage.setTemplateVersion(1);
            draftPage.setUiTreeJson(published.getUiTreeJson().replace("[\"title\"]", "[\"title\",\"customerId\"]"));
            presentationRevisionPublishService.publish(presentationRevisionService.insert(draftPage));
        }
        openTenantApplication(tenant, app);
        openTenantApplication(tenant, directory);
        String id = insertDynamicReferenceTarget(target, "customer", tenant, "another", "Existing customer");
        String foreign = insertDynamicReferenceTarget(target, "customer", other, operator, "Foreign customer");
        String order;
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("fixture", "Fixture"));
             var ignored = TenantContext.use(tenant)) {
            var record = dynamicRecordService.newRecord(module, "order").setValue("title", "Order").setValue("customerId", id);
            record.setAuthUserId(operator);
            order = dynamicRecordService.mainEntity(module).create(record);
        }
        grantTenantScopedEmploymentAction(tenant, operator, suffix, module, PlatformAction.VIEW);
        String role = "rv_act_role_" + suffix;
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction(role, module, "reference", DataScopePolicy.ALL, TenantScopePolicy.CURRENT_TENANT);
        }
        var headers = bearerHeaders(issueActiveSessionToken(tenant, operator, operator));
        var view = "/" + module + "/view/" + order;
        var response = restTemplate.exchange(view, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(response.getStatusCode()).as("%s", response.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("values").path("customerTitle").asText())
                .as("%s", response.getBody()).isEqualTo("Existing customer");
        assertThat(dynamicOrderListRow(module, headers).path("customerTitle").asText()).isEqualTo("Existing customer");
        var picker = "/" + module + "/references/customerId/resolve";
        var translate = new HttpEntity<>(Map.of("mode", "TRANSLATE", "values", List.of(id, foreign)), headers);
        var denied = restTemplate.exchange(picker, HttpMethod.POST, translate, JsonNode.class);
        assertThat(denied.getStatusCode()).as("%s", denied.getBody()).isEqualTo(HttpStatus.FORBIDDEN);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.grantAction(role, target, "reference", DataScopePolicy.ALL, TenantScopePolicy.CURRENT_TENANT);
        }
        var choices = restTemplate.exchange(picker, HttpMethod.POST, translate, JsonNode.class);
        assertThat(choices.getStatusCode()).as("%s", choices.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(choices.getBody().toString()).contains("Existing customer").doesNotContain("Foreign customer");
        assertThat(restTemplate.exchange("/" + target + "/view/" + id, HttpMethod.GET,
                new HttpEntity<>(headers), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        for (String change : List.of("enabled = false", "enabled = true, deleted = true")) {
            jdbcTemplate.update("update " + directory + "_customer set " + change + " where id = ?", id);
            var missing = restTemplate.exchange(view, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(missing.getBody().path("values").path("customerTitle").asText(null)).isNull();
            assertThat(dynamicOrderListRow(module, headers).path("customerTitle").asText(null)).isNull();
        }
        jdbcTemplate.update("update " + app + "_order set customer_id = ? where id = ?", foreign, order);
        var invalid = restTemplate.exchange(view, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(invalid.getBody().toString()).doesNotContain("Foreign customer");
        assertThat(dynamicOrderListRow(module, headers).path("customerTitle").asText(null)).isNull();
    }

    private JsonNode dynamicOrderListRow(String module, HttpHeaders headers) {
        var response = restTemplate.exchange("/" + module + "/query", HttpMethod.POST,
                new HttpEntity<>(Map.of(), headers), JsonNode.class);
        assertThat(response.getStatusCode()).as("%s", response.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("records")).hasSize(1);
        return response.getBody().path("records").get(0).path("values");
    }

    @Test
    void shouldOpenDynamicReferenceDetailWithViewButWithoutMenuPermission() {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        String applicationAlias = "refdyn" + suffix;
        String moduleAlias = applicationAlias + ".target";
        String tenantId = insertActiveTenant("dynamic_view_" + suffix);
        String otherTenantId = insertActiveTenant("dynamic_view_other_" + suffix);
        installDynamicReferenceTarget(applicationAlias, moduleAlias, "target");
        openTenantApplication(tenantId, applicationAlias);
        String viewUserId = "rdv_user_" + suffix;
        insertUser(tenantId, viewUserId, "rdv_user_" + suffix);
        jdbcTemplate.update("update iam_user set password_status = ? where id = ?", "NORMAL", viewUserId);
        String visibleRecordId = insertDynamicReferenceTarget(moduleAlias, "target", tenantId, viewUserId,
                "Visible dynamic target " + suffix);
        String hiddenRecordId = insertDynamicReferenceTarget(moduleAlias, "target", tenantId, "other_user_" + suffix,
                "Hidden dynamic target " + suffix);
        String outsideRecordId = insertDynamicReferenceTarget(moduleAlias, "target", otherTenantId, viewUserId,
                "Outside dynamic target " + suffix);
        assertThat(jdbcTemplate.queryForObject("select auth_user_id from " + applicationAlias + "_target where id = ?",
                String.class, visibleRecordId)).isEqualTo(viewUserId);
        assertThat(jdbcTemplate.queryForObject("select auth_user_id from " + applicationAlias + "_target where id = ?",
                String.class, hiddenRecordId)).isEqualTo("other_user_" + suffix);
        grantTenantScopedEmploymentAction(tenantId, viewUserId, "dynamic_" + suffix, moduleAlias,
                PlatformAction.VIEW, RoleDefaultScope.OWNER);
        try (CurrentUserContext.Scope user = CurrentUserContext.use(
                CurrentUser.tenantUser(viewUserId, "rdv_user_" + suffix, tenantId));
             TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            assertThat(dynamicRecordService.select(moduleAlias, "target", visibleRecordId)).isNotNull();
            assertThat(dynamicRecordService.select(moduleAlias, "target", hiddenRecordId)).isNull();
        }

        HttpHeaders viewHeaders = bearerHeaders(issueActiveSessionToken(tenantId, viewUserId, "dynamic_view"));
        ResponseEntity<JsonNode> descriptor = restTemplate.exchange(
                "/platform.module/" + moduleAlias + "/view-context", HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(descriptor.getStatusCode()).withFailMessage("dynamic descriptor response: %s", descriptor.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(descriptor.getBody()).isNotNull();
        assertThat(descriptor.getBody().path("moduleAlias").asText()).isEqualTo(moduleAlias);
        assertThat(descriptor.getBody().path("mainEntityAlias").asText()).isEqualTo("target");
        assertThat(descriptor.getBody().path("capabilities").toString()).contains("DATA_SCOPE");

        ResponseEntity<JsonNode> visibleDetail = restTemplate.exchange(
                "/" + moduleAlias + "/view/" + visibleRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(visibleDetail.getStatusCode()).withFailMessage("dynamic detail response: %s", visibleDetail.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(visibleDetail.getBody()).isNotNull();
        assertThat(visibleDetail.getBody().path("id").asText()).isEqualTo(visibleRecordId);
        assertThat(visibleDetail.getBody().path("values").path("title").asText())
                .isEqualTo("Visible dynamic target " + suffix);

        ResponseEntity<JsonNode> hiddenDetail = restTemplate.exchange(
                "/" + moduleAlias + "/view/" + hiddenRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(hiddenDetail.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<JsonNode> outsideDetail = restTemplate.exchange(
                "/" + moduleAlias + "/view/" + outsideRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(outsideDetail.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<JsonNode> missingDetail = restTemplate.exchange(
                "/" + moduleAlias + "/view/missing-" + suffix, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(missingDetail.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<JsonNode> menuContext = restTemplate.exchange(
                "/platform.module/" + moduleAlias + "/context", HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(menuContext.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<JsonNode> readonlyActions = restTemplate.exchange(
                "/" + moduleAlias + "/actions/" + visibleRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(readonlyActions.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Iterable<JsonNode>) readonlyActions.getBody().path("actions")).anySatisfy(action -> {
            assertThat(action.path("actionCode").asText()).isEqualTo("update");
            assertThat(action.path("available").asBoolean()).isFalse();
        });

        Map<String, Object> update = Map.of("version", visibleDetail.getBody().path("version").asInt(),
                "values", Map.of("title", "Updated reference target " + suffix));
        ResponseEntity<JsonNode> deniedUpdate = restTemplate.exchange(
                "/" + moduleAlias + "/update/" + visibleRecordId, HttpMethod.POST,
                new HttpEntity<>(update, viewHeaders), JsonNode.class);
        assertThat(deniedUpdate.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        try (TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            roleService.grantAction("rv_act_role_dynamic_" + suffix, moduleAlias, PlatformAction.UPDATE.code(),
                    DataScopePolicy.ROLE_DEFAULT, TenantScopePolicy.CURRENT_TENANT);
        }
        ResponseEntity<JsonNode> writableActions = restTemplate.exchange(
                "/" + moduleAlias + "/actions/" + visibleRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(writableActions.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Iterable<JsonNode>) writableActions.getBody().path("actions")).anySatisfy(action -> {
            assertThat(action.path("actionCode").asText()).isEqualTo("update");
            assertThat(action.path("available").asBoolean()).isTrue();
        });
        ResponseEntity<JsonNode> updated = restTemplate.exchange(
                "/" + moduleAlias + "/update/" + visibleRecordId, HttpMethod.POST,
                new HttpEntity<>(update, viewHeaders), JsonNode.class);
        assertThat(updated.getStatusCode()).withFailMessage("update without menu response: %s", updated.getBody())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<JsonNode> reloaded = restTemplate.exchange(
                "/" + moduleAlias + "/view/" + visibleRecordId, HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(reloaded.getBody().path("values").path("title").asText())
                .isEqualTo("Updated reference target " + suffix);
        assertThat(reloaded.getBody().path("version").asInt())
                .isGreaterThan(visibleDetail.getBody().path("version").asInt());
        ResponseEntity<JsonNode> staleUpdate = restTemplate.exchange(
                "/" + moduleAlias + "/update/" + visibleRecordId, HttpMethod.POST,
                new HttpEntity<>(update, viewHeaders), JsonNode.class);
        assertThat(staleUpdate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<JsonNode> hiddenUpdate = restTemplate.exchange(
                "/" + moduleAlias + "/update/" + hiddenRecordId, HttpMethod.POST,
                new HttpEntity<>(update, viewHeaders), JsonNode.class);
        assertThat(hiddenUpdate.getStatusCode()).withFailMessage("hidden update: %s", hiddenUpdate.getBody())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(jdbcTemplate.queryForObject("select title from " + applicationAlias + "_target where id = ?",
                String.class, hiddenRecordId)).isEqualTo("Hidden dynamic target " + suffix);
        ResponseEntity<JsonNode> stillNoMenu = restTemplate.exchange(
                "/platform.module/" + moduleAlias + "/context", HttpMethod.GET,
                new HttpEntity<>(viewHeaders), JsonNode.class);
        assertThat(stillNoMenu.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void shouldManageRecordPermissionsThroughStandardHttpEndpoints() {
        String tenantId = insertActiveTenant("tenant_permission_http");
        seedUserEmployeeProjectionRecords(tenantId);
        jdbcTemplate.update("update iam_user set password_status = ? where tenant_id = ?", "NORMAL", tenantId);
        String id = projectionUserId(tenantId, "alice");
        String targetId = projectionUserId(tenantId, "bob");
        HttpHeaders headers = bearerHeaders(issueSuperAdminSessionToken());
        ResponseEntity<JsonNode> snapshot = restTemplate.exchange("/iam.user/permissions/" + id,
                HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(snapshot.getStatusCode()).withFailMessage("snapshot: %s", snapshot.getBody()).isEqualTo(HttpStatus.OK);
        int version = snapshot.getBody().path("version").asInt();
        String command = "{\"version\":" + version + ",\"operation\":\"ADD\",\"relation\":\"MEMBER\",\"userIds\":[\"" + targetId + "\"]}";
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> changed = restTemplate.exchange("/iam.user/permissions/" + id,
                HttpMethod.POST, new HttpEntity<>(command, headers), JsonNode.class);
        assertThat(changed.getStatusCode()).withFailMessage("change: %s", changed.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject("select auth_member_ids from iam_user where id = ?", String.class, id)).isEqualTo(targetId);
        ResponseEntity<JsonNode> stale = restTemplate.exchange("/iam.user/permissions/" + id,
                HttpMethod.POST, new HttpEntity<>(command, headers), JsonNode.class);
        assertThat(stale.getStatusCode().is4xxClientError()).isTrue();
    }

    @Test
    void shouldQueryUserListWithBoundEmployeeProjectionThroughRealDatabase() {
        String tenantId = "tenant_projection_it";
        insertActiveTenant(tenantId);
        seedUserEmployeeProjectionRecords(tenantId);
        assertThat(staticModuleDefinitionCatalog.find(UserAccountService.MODULE_ALIAS))
                .get()
                .satisfies(definition -> {
                    assertThat(definition.entities()).isNotEmpty();
                    assertThat(definition.projectionJoins()).isEmpty();
                });
        assertThat(staticRecordReadProjectionService.supportsDefaultListQuery(
                UserAccountService.MODULE_ALIAS, userAccountService)).isTrue();

        WebPageResponse<?> firstPage = staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of().eq("tenantId", tenantId).eq("deleted", Boolean.FALSE),
                PageRequest.of(1, 2),
                userAccountService,
                Sort.asc("username")
        ).orElseThrow();

        assertThat(firstPage.total()).isEqualTo(4);
        assertThat(firstPage.records()).hasSize(2);
        @SuppressWarnings("unchecked")
        Map<String, Object> alice = (Map<String, Object>) firstPage.records().get(0);
        assertThat(alice)
                .containsEntry("id", projectionUserId(tenantId, "alice"))
                .containsEntry("username", projectionUsername(tenantId, "alice"))
                .containsEntry("employeeNo", "E-PROJ-001")
                .containsEntry("employeeTitle", "Alice Employee")
                .containsEntry("version", 0)
                .containsEntry("deletedAt", null);
        assertThat(alice).containsEntry("passwordStatus", PasswordStatus.NORMAL.getCode());
        assertThat(alice).doesNotContainKeys("tenantId", "deleted", "createdAt");
        @SuppressWarnings("unchecked")
        Map<String, Object> bob = (Map<String, Object>) firstPage.records().get(1);
        assertThat(bob)
                .containsEntry("id", projectionUserId(tenantId, "bob"))
                .containsEntry("username", projectionUsername(tenantId, "bob"));
        assertThat(bob.get("employeeNo")).isNull();
        assertThat(bob.get("employeeTitle")).isNull();

        WebPageResponse<?> secondPage = staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of().eq("tenantId", tenantId).eq("deleted", Boolean.FALSE),
                PageRequest.of(2, 2),
                userAccountService,
                Sort.asc("username")
        ).orElseThrow();

        assertThat(secondPage.total()).isEqualTo(4);
        assertThat(secondPage.records()).hasSize(2);
        @SuppressWarnings("unchecked")
        Map<String, Object> charlie = (Map<String, Object>) secondPage.records().get(0);
        assertThat(charlie).containsEntry("username", projectionUsername(tenantId, "charlie"));
        assertThat(charlie.get("employeeNo")).isNull();
        @SuppressWarnings("unchecked")
        Map<String, Object> dave = (Map<String, Object>) secondPage.records().get(1);
        assertThat(dave).containsEntry("username", projectionUsername(tenantId, "dave"));
        assertThat(dave.get("employeeNo")).isNull();

        WebPageResponse<?> sortedByEmployeeTitle = staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of().eq("tenantId", tenantId).eq("deleted", Boolean.FALSE),
                PageRequest.of(1, 4),
                userAccountService,
                Sort.asc("employeeTitle")
        ).orElseThrow();

        assertThat(sortedByEmployeeTitle.records()).hasSize(4);
        @SuppressWarnings("unchecked")
        Map<String, Object> firstByEmployeeTitle = (Map<String, Object>) sortedByEmployeeTitle.records().getFirst();
        assertThat(firstByEmployeeTitle)
                .containsEntry("username", projectionUsername(tenantId, "alice"))
                .containsEntry("employeeTitle", "Alice Employee");

        WebPageResponse<?> filteredByEmployeeNo = staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of()
                        .eq("tenantId", tenantId)
                        .eq("deleted", Boolean.FALSE)
                        .eq("employeeNo", "E-PROJ-001"),
                PageRequest.of(1, 20),
                userAccountService,
                Sort.asc("username")
        ).orElseThrow();

        assertThat(filteredByEmployeeNo.records()).singleElement()
                .satisfies(record -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> output = (Map<String, Object>) record;
                    assertThat(output)
                            .containsEntry("username", projectionUsername(tenantId, "alice"))
                            .containsEntry("employeeNo", "E-PROJ-001");
                });
        assertThatThrownBy(() -> staticRecordReadProjectionService.queryDefaultList(
                UserAccountService.MODULE_ALIAS,
                Criteria.of()
                        .eq("tenantId", tenantId)
                        .eq("deleted", Boolean.FALSE)
                        .eq("employeeTitle", "Alice Employee"),
                PageRequest.of(1, 20),
                userAccountService
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("projection query field is not projected: employeeTitle");

        String token = issueSuperAdminSessionToken();
        HttpHeaders headers = bearerHeaders(token);
        WebQueryRequest httpFilterRequest = new WebQueryRequest(
                new WebPageRequest(1, 20),
                List.of(
                        new WebQueryCondition("tenantId", "EQ", List.of(tenantId)),
                        new WebQueryCondition("employeeNo", "EQ", List.of("E-PROJ-001"))
                ),
                List.of(new WebSort("employeeTitle", false))
        );
        httpFilterRequest = httpFilterRequest.withExternalQueryValues(Map.of("tenantId", tenantId));
        ResponseEntity<JsonNode> httpFiltered = restTemplate.exchange(
                "/iam.user/query", HttpMethod.POST, new HttpEntity<>(httpFilterRequest, headers), JsonNode.class);

        assertThat(httpFiltered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(httpFiltered.getBody()).isNotNull();
        assertThat(httpFiltered.getBody().path("records")).hasSize(1);
        JsonNode httpAlice = httpFiltered.getBody().path("records").get(0);
        assertThat(httpAlice.path("username").asText()).isEqualTo(projectionUsername(tenantId, "alice"));
        assertThat(httpAlice.path("employeeNo").asText()).isEqualTo("E-PROJ-001");
        assertThat(httpAlice.path("employeeTitle").asText()).isEqualTo("Alice Employee");

        var detailHeaders = bearerHeaders(token);
        detailHeaders.set(CurrentUserWebFilter.TENANT_HEADER, tenantId);
        for (String name : List.of("alice", "bob", "charlie", "dave")) {
            var detail = restTemplate.exchange("/iam.user/view/" + projectionUserId(tenantId, name),
                    HttpMethod.GET, new HttpEntity<>(detailHeaders), JsonNode.class);
            assertThat(detail.getStatusCode()).as("view %s: %s", name, detail.getBody()).isEqualTo(HttpStatus.OK);
            JsonNode body = detail.getBody();
            assertThat(body).isNotNull();
            assertThat(body.path("id").asText()).isEqualTo(projectionUserId(tenantId, name));
            for (String hidden : List.of("password", "passwordHash", "employeeId", "employeeOrganizationId",
                    "employeeDepartmentId", "organizationTitle", "departmentTitle")) {
                assertThat(body.has(hidden)).as("detail field %s", hidden).isFalse();
            }
            if ("alice".equals(name)) {
                assertThat(body.path("employeeNo").asText()).isEqualTo("E-PROJ-001");
                assertThat(body.path("employeeTitle").asText()).isEqualTo("Alice Employee");
            } else {
                assertThat(body.hasNonNull("employeeNo")).isFalse();
                assertThat(body.hasNonNull("employeeTitle")).isFalse();
            }
        }

        ResponseEntity<JsonNode> querySchema = restTemplate.exchange(
                "/iam.user/query/schema", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);

        assertThat(querySchema.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(querySchema.getBody()).isNotNull();
        JsonNode schemaFields = querySchema.getBody().path("fields");
        JsonNode employeeNoSchema = fieldSchema(schemaFields, "employeeNo");
        assertThat(employeeNoSchema.path("operators")).isNotEmpty();
        assertThat(employeeNoSchema.path("sortable").asBoolean()).isTrue();
        JsonNode employeeTitleSchema = fieldSchema(schemaFields, "employeeTitle");
        assertThat(employeeTitleSchema.path("operators")).isEmpty();
        assertThat(employeeTitleSchema.path("sortable").asBoolean()).isTrue();

        WebPageResponse<?> employeePage = staticRecordReadProjectionService.queryDefaultList(
                EmployeeService.MODULE_ALIAS,
                Criteria.of().eq("tenantId", tenantId).eq("deleted", Boolean.FALSE),
                PageRequest.of(1, 20),
                employeeService,
                Sort.asc("employeeNo")
        ).orElseThrow();

        assertThat(employeePage.records()).hasSize(2);
        @SuppressWarnings("unchecked")
        Map<String, Object> employeeAlice = (Map<String, Object>) employeePage.records().get(0);
        assertThat(employeeAlice)
                .containsEntry("employeeNo", "E-PROJ-001")
                .containsEntry("username", projectionUsername(tenantId, "alice"))
                .containsEntry("accountBound", true);
        @SuppressWarnings("unchecked")
        Map<String, Object> employeeCharlie = (Map<String, Object>) employeePage.records().get(1);
        assertThat(employeeCharlie)
                .containsEntry("employeeNo", "E-PROJ-003")
                .containsEntry("accountBound", false);
        assertThat(employeeCharlie.get("username")).isNull();

        WebPageResponse<?> unboundEmployees = staticRecordReadProjectionService.queryDefaultList(
                EmployeeService.MODULE_ALIAS,
                Criteria.of()
                        .eq("tenantId", tenantId)
                        .eq("deleted", Boolean.FALSE)
                        .eq("accountBound", Boolean.FALSE),
                PageRequest.of(1, 20),
                employeeService,
                Sort.asc("employeeNo")
        ).orElseThrow();

        assertThat(unboundEmployees.records()).singleElement()
                .satisfies(record -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> output = (Map<String, Object>) record;
                    assertThat(output)
                            .containsEntry("employeeNo", "E-PROJ-003")
                            .containsEntry("accountBound", false);
                });

        WebQueryRequest employeeRequest = new WebQueryRequest(new WebPageRequest(1, 20),
                List.of(new WebQueryCondition("username", "EQ", List.of(projectionUsername(tenantId, "alice")))),
                List.of(new WebSort("employeeNo", false)))
                .withExternalQueryValues(Map.of("organizationId", projectionOrganizationId(tenantId)));
        HttpHeaders employeeHeaders = bearerHeaders(token);
        employeeHeaders.set("X-MuYun-Tenant-Id", tenantId);
        ResponseEntity<JsonNode> employeeHttpPage = restTemplate.exchange(
                "/iam.employee/query", HttpMethod.POST, new HttpEntity<>(employeeRequest, employeeHeaders), JsonNode.class);
        assertThat(employeeHttpPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(employeeHttpPage.getBody()).isNotNull();
        assertThat(employeeHttpPage.getBody().path("records")).hasSize(1);
        JsonNode employeeHttpAlice = employeeHttpPage.getBody().path("records").get(0);
        assertThat(employeeHttpAlice.path("employeeNo").asText()).isEqualTo("E-PROJ-001");
        assertThat(employeeHttpAlice.path("username").asText()).isEqualTo(projectionUsername(tenantId, "alice"));
        assertThat(employeeHttpAlice.path("accountBound").asBoolean()).isTrue();

        ResponseEntity<JsonNode> employeeQuerySchema = restTemplate.exchange(
                "/iam.employee/query/schema", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);

        assertThat(employeeQuerySchema.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(employeeQuerySchema.getBody()).isNotNull();
        JsonNode employeeSchemaFields = employeeQuerySchema.getBody().path("fields");
        JsonNode usernameSchema = fieldSchema(employeeSchemaFields, "username");
        assertThat(usernameSchema.path("operators")).isNotEmpty();
        JsonNode accountBoundSchema = fieldSchema(employeeSchemaFields, "accountBound");
        assertThat(accountBoundSchema.path("valueType").asText()).isEqualTo("BOOLEAN");
        assertThat(accountBoundSchema.path("operators")).isNotEmpty();

        WebQueryRequest httpRejectRequest = new WebQueryRequest(
                new WebPageRequest(1, 20),
                List.of(
                        new WebQueryCondition("tenantId", "EQ", List.of(tenantId)),
                        new WebQueryCondition("employeeTitle", "EQ", List.of("Alice Employee"))
                ),
                List.of()
        );
        httpRejectRequest = httpRejectRequest.withExternalQueryValues(Map.of("tenantId", tenantId));
        ResponseEntity<JsonNode> httpRejected = restTemplate.exchange(
                "/iam.user/query", HttpMethod.POST, new HttpEntity<>(httpRejectRequest, headers), JsonNode.class);

        assertThat(httpRejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(httpRejected.getBody()).isNotNull();
        assertThat(httpRejected.getBody().path("message").asText())
                .contains("query operator is not supported by iam.user: employeeTitle.EQ");
    }

    @Test
    void shouldQueryUserSelectorWithEmployeeOrganizationAndDepartmentProjectionThroughRealDatabase() {
        String tenantId = "tenant_selector_projection_it";
        seedUserEmployeeProjectionRecords(tenantId);
        String token = issueSuperAdminSessionToken();
        HttpHeaders headers = bearerHeaders(token);

        var request = new HttpEntity<>(Map.of("keyword", projectionUsername(tenantId, "alice"),
                "page", Map.of("pageNum", 1, "pageSize", 20)), headers);
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                "/iam.user/selector/query", HttpMethod.POST, request, JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().path("total").asLong()).isEqualTo(1);
        JsonNode records = response.getBody().path("records");
        assertThat(records).hasSize(1);
        JsonNode alice = records.get(0);
        assertThat(alice.path("id").asText()).isEqualTo(projectionUserId(tenantId, "alice"));
        assertThat(alice.path("username").asText()).isEqualTo(projectionUsername(tenantId, "alice"));
        assertThat(alice.path("employeeId").asText()).isEqualTo(projectionEmployeeId(tenantId, "alice"));
        assertThat(alice.path("employeeNo").asText()).isEqualTo("E-PROJ-001");
        assertThat(alice.path("employeeTitle").asText()).isEqualTo("Alice Employee");
        assertThat(alice.path("organizationId").asText()).isEqualTo(projectionOrganizationId(tenantId));
        assertThat(alice.path("organizationTitle").asText()).isEqualTo("Projection Organization");
        assertThat(alice.path("departmentId").asText()).isEqualTo(projectionDepartmentId(tenantId));
        assertThat(alice.path("departmentTitle").asText()).isEqualTo("Projection Department");

        jdbcTemplate.update("update iam_department set enabled = false where id = ?", projectionDepartmentId(tenantId));
        var afterDisable = restTemplate.exchange("/iam.user/selector/query", HttpMethod.POST, request, JsonNode.class);
        assertThat(afterDisable.getStatusCode()).isEqualTo(HttpStatus.OK);
        var projected = afterDisable.getBody().path("records").get(0);
        assertThat(projected.path("organizationTitle").asText()).isEqualTo("Projection Organization");
        assertThat(projected.path("departmentTitle").asText(null)).isNull();
    }

    @Test
    void contributorCountMatchesListScopeForNavigationAndAdditionalConditions() {
        String fixtureKey = "sum_" + Long.toUnsignedString(System.nanoTime(), 36);
        String alias = fixtureKey;
        String tenantId = insertActiveTenant(alias);
        String otherTenantId = insertActiveTenant(alias + "_other");
        String aliceId = fixtureKey + "_alice";
        String bobId = fixtureKey + "_bob";
        String offlineId = fixtureKey + "_offline";
        String otherTenantUserId = fixtureKey + "_other";
        insertUser(tenantId, aliceId, aliceId);
        insertUser(tenantId, bobId, bobId);
        insertUser(tenantId, offlineId, offlineId);
        insertUser(otherTenantId, otherTenantUserId, otherTenantUserId);
        insertActiveSession(tenantId, aliceId, "alice");
        insertActiveSession(tenantId, bobId, "bob");
        insertActiveSession(otherTenantId, otherTenantUserId, "other");

        HttpHeaders headers = bearerHeaders(issueSuperAdminSessionToken());

        JsonNode navigationOnly = querySummaryRecords(headers, tenantId, List.of());
        assertListAndSummary(navigationOnly, 3, 2);

        JsonNode ordinaryCondition = querySummaryRecords(headers, tenantId,
                List.of(summaryCondition("username", "EQ", aliceId)));
        assertListAndSummary(ordinaryCondition, 1, 1);

        JsonNode offlineCondition = querySummaryRecords(headers, tenantId,
                List.of(summaryCondition("username", "EQ", offlineId)));
        assertListAndSummary(offlineCondition, 1, 0);
    }

    private JsonNode querySummaryRecords(HttpHeaders headers, String tenantId, List<Map<String, Object>> conditions) {
        Map<String, Object> request = Map.of(
                "page", Map.of("pageNum", 1, "pageSize", 20),
                "conditions", conditions,
                "sorts", List.of(),
                "externalQueryValues", Map.of("tenantId", tenantId));
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                "/iam.user/query", HttpMethod.POST, new HttpEntity<>(request, headers), JsonNode.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private void assertListAndSummary(JsonNode response, int records, int activeUsers) {
        assertThat(response.path("total").asInt()).isEqualTo(records);
        assertThat(response.path("records")).hasSize(records);
        JsonNode summary = null;
        for (JsonNode item : response.path("summaries")) {
            if ("onlineUsers".equals(item.path("key").asText())) {
                summary = item;
                break;
            }
        }
        assertThat(summary).isNotNull();
        assertThat(summary.path("value").asInt()).isEqualTo(activeUsers);
    }

    private Map<String, Object> summaryCondition(String field, String operator, String value) {
        return Map.of("fieldName", field, "operator", operator, "values", List.of(value));
    }

    private void insertActiveSession(String tenantId, String userId, String code) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String token = "summary-token-" + tenantId + "-" + code;
        jdbcTemplate.update("""
                        insert into iam_user_session (
                            id, tenant_id, user_id, username, token_hash, issued_at, expires_at,
                            max_expires_at, last_seen_at, password_change_required, deleted
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                java.util.UUID.randomUUID().toString().replace("-", ""), tenantId, userId, code, tokenHash(token),
                Timestamp.from(now), Timestamp.from(now.plus(1, ChronoUnit.HOURS)),
                Timestamp.from(now.plus(1, ChronoUnit.DAYS)), Timestamp.from(now), Boolean.FALSE, Boolean.FALSE);
    }

    @Test
    void pageSaveAndApplyRollsBackInvalidConfigurationAndRejectsStaleEdits() {
        installDynamicReferenceTarget("saveapplyit", "saveapplyit.entry", "entry");
        try (CurrentUserContext.Scope user = CurrentUserContext.use(CurrentUser.systemUser("save-apply", "Save apply"));
             TenantContext.Scope scope = TenantContext.system("verify atomic page save")) {
            var page = pageDefinitionService.list(Criteria.of().eq("moduleAlias", "saveapplyit.entry"), ALL).getFirst();
            var variant = presentationVariantService.list(Criteria.of().eq("pageId", page.getId()), ALL).getFirst();
            var published = presentationRevisionService.list(Criteria.of().eq("variantId", variant.getId()), ALL).getFirst();
            var draft = new PlatformPresentationRevision();
            draft.setVariantId(variant.getId());
            draft.setRevisionNo(2);
            draft.setTemplateAlias("management");
            draft.setTemplateVersion(1);
            draft.setUiTreeJson(published.getUiTreeJson());
            String id = presentationRevisionService.insert(draft);
            var candidate = presentationRevisionService.select(id);
            candidate.setUiTreeJson(published.getUiTreeJson().replace("\"title\"", "\"missingField\""));
            assertThatThrownBy(() -> presentationRevisionPublishService.saveAndPublish(id, candidate)).isInstanceOf(RuntimeException.class);
            assertThat(presentationRevisionService.select(id).getUiTreeJson()).isEqualTo(published.getUiTreeJson());
            assertThat(presentationRevisionService.select(id).getVersion()).isEqualTo(candidate.getVersion());
            assertThat(presentationRevisionService.select(published.getId()).getStatus()).isEqualTo(PlatformPresentationRevisionStatus.PUBLISHED);

            var concurrent = presentationRevisionService.select(id);
            concurrent.setTitle("Another editor");
            presentationRevisionService.update(concurrent);
            candidate.setUiTreeJson(published.getUiTreeJson());
            assertThatThrownBy(() -> presentationRevisionPublishService.saveAndPublish(id, candidate)).isInstanceOf(RuntimeException.class);
            assertThat(presentationRevisionService.select(id).getStatus()).isEqualTo(PlatformPresentationRevisionStatus.DRAFT);

            var current = presentationRevisionService.select(id);
            current.setUiTreeJson(published.getUiTreeJson().replace("Dynamic targets", "Updated targets"));
            presentationRevisionPublishService.saveAndPublish(id, current);
            assertThat(presentationRevisionService.select(id).getStatus()).isEqualTo(PlatformPresentationRevisionStatus.PUBLISHED);
            assertThat(presentationRevisionService.select(id).getUiTreeJson()).contains("Updated targets");
            assertThat(presentationRevisionService.select(published.getId()).getStatus()).isEqualTo(PlatformPresentationRevisionStatus.ARCHIVED);
        }
    }
}
