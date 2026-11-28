package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.platform.PlatformPermissionCode;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.openapi.OpenApi31Projector;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.platform.module.PlatformModuleAction;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpoint;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpointCatalog;
import net.ximatai.muyun.spring.web.endpoint.ResolvedWebEndpoint;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StaticModuleOpenApiGeneratorTest {
    private StaticModuleOpenApiGenerator generator;

    @Test
    void shouldExposeFinalValueRulesAndDistinctWriteOperationsWithoutInventingMandatoryInput() {
        var rules = new net.ximatai.muyun.spring.common.model.constraint.FieldWriteRules(false, true, null);
        var entity = new EntityDefinition("task", "task", "任务", List.of(
                FieldDefinition.string("code", "编码").required().writeRules(rules)));
        var module = StaticModuleDefinition.builder("demo", "demo.task", "任务").entities(List.of(entity)).build();
        var schemas = new StaticModuleOpenApiSchemaFactory().schemas(module);
        assertThat(schemas.get("PlatformWebError").properties()).containsKeys("textSource", "messageText");
        assertThat(schemas.get("Task").required()).containsExactly("code");
        assertThat(schemas.get("TaskCreate").writeOperation())
                .isEqualTo(net.ximatai.muyun.spring.common.model.constraint.WriteOperation.INSERT);
        assertThat(schemas.get("TaskUpdate").writeOperation())
                .isEqualTo(net.ximatai.muyun.spring.common.model.constraint.WriteOperation.UPDATE);
        assertThat(schemas.get("TaskUpdate").partialUpdate()).isFalse();
        assertThat(schemas.get("TaskCreate").properties().get("$contentLanguages").type()).isEqualTo("object");
        assertThat(schemas.get("TaskUpdate").properties()).containsKey("$contentLanguages");
        assertThat(schemas.get("Task").properties()).doesNotContainKey("$contentLanguages");
        assertThat(schemas.get("TaskUpdate").required()).isEmpty();
        assertThat(schemas.get("TaskUpdate").properties().get("code").required()).isFalse();
        assertThat(schemas.get("TaskUpdate").properties().get("code").writeRules()).isEqualTo(rules.withNonNull(true));
        assertThat(schemas.get("TaskCreate").properties().get("code").nullable()).isTrue();
        assertThat(schemas.get("TaskUpdate").properties().get("code").nullable()).isTrue();
        assertThat(schemas.get("Task").properties().get("code").nullable()).isFalse();
        assertThat(schemas.get("TaskUpdate").required()).doesNotContain("id", "version");
        assertThat(schemas.get("TaskUpdate").properties().get("version").required()).isFalse();
        assertThat(schemas.get("RecordActionWebRequest").required()).contains("version");
        var endpoints = new RegisteredWebEndpointCatalog();
        register(endpoints, endpoint("demo.task.update", "demo.task", "update", PlatformAction.UPDATE,
                RequestMethod.POST, "/demo.task/update/{id}"));
        var document = new StaticModuleOpenApiGenerator(new StaticModuleDefinitionCatalog(List.of(module)), endpoints)
                .generate("demo.task");
        @SuppressWarnings("unchecked")
        var paths = (Map<String, Object>) OpenApi31Projector.project(document).get("paths");
        @SuppressWarnings("unchecked")
        var pathItem = (Map<String, Object>) paths.get("/demo.task/update/{id}");
        @SuppressWarnings("unchecked")
        var updateOperation = (Map<String, Object>) pathItem.get("post");
        assertThat(updateOperation.get("parameters")).isEqualTo(List.of(Map.of(
                "name", "id", "in", "path", "required", true, "schema", Map.of("type", "string"))));
    }

    @Test void shouldDescribeBusinessSourcesAsReadMetadataInsteadOfBusinessRecordPayloads() {
        var entity = new EntityDefinition("main", "main", "Main", List.of(FieldDefinition.text("title", "Title")));
        var module = StaticModuleDefinition.builder("demo", "demo.content", "Content").entities(List.of(entity)).build();
        var endpoints = new RegisteredWebEndpointCatalog();
        register(endpoints, endpoint("demo.content.contentSources", "demo.content", "contentSources", PlatformAction.VIEW,
                RequestMethod.GET, "/demo.content/view/{id}/content"));
        register(endpoints, endpoint("demo.content.contentHistory", "demo.content", "contentHistory", PlatformAction.VIEW,
                RequestMethod.GET, "/demo.content/view/{id}/content/{field}/history"));
        var document = new StaticModuleOpenApiGenerator(new StaticModuleDefinitionCatalog(List.of(module)), endpoints).generate("demo.content");
        assertThat(document.operations()).extracting(operation -> operation.responseSchema())
                .containsExactlyInAnyOrder("BusinessContentSources", "BusinessContentRevisionList");
        assertThat(document.schemas().get("BusinessContentRevision").properties()).containsKeys("authorId", "revisionAuthorId", "authoredAt", "revisionKind");
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldGenerateDocumentFromAcceptedStaticEndpointCatalog() {
        RegisteredWebEndpointCatalog endpointCatalog = new RegisteredWebEndpointCatalog();
        register(endpointCatalog, endpoint("education.teacher.query", "education.teacher", "query",
                PlatformAction.QUERY, RequestMethod.POST, "/education.teacher/query"));
        register(endpointCatalog, endpoint("education.teacher.enable", "education.teacher", "enable",
                PlatformAction.ENABLE, RequestMethod.POST, "/education.teacher/enable/{id}"));
        register(endpointCatalog, endpoint("education.student.query", "education.student", "query",
                PlatformAction.QUERY, RequestMethod.POST, "/education.student/query"));
        generator = new StaticModuleOpenApiGenerator(
                new StaticModuleDefinitionCatalog(List.of(
                        StaticModuleDefinition.builder("education", "education.teacher", "教师")
                                .entities(List.of(new EntityDefinition("teacher", "teacher", "教师",
                                        List.of(FieldDefinition.titleField()))))
                                .build())),
                endpointCatalog);

        var document = generator.generate("education.teacher");

        assertThat(document.moduleAlias()).isEqualTo("education.teacher");
        assertThat(document.title()).isEqualTo("教师");
        assertThat(document.basePath()).isEqualTo("/education.teacher");
        assertThat(document.operations())
                .extracting(operation -> operation.path())
                .containsExactly("/education.teacher/query", "/education.teacher/enable/{id}")
                .doesNotContain("/education.teacher/openapi");
        assertThat(document.operations())
                .filteredOn(operation -> PlatformAction.ENABLE.code().equals(operation.actionCode()))
                .singleElement()
                .extracting(operation -> operation.requestSchema(), operation -> operation.responseSchema())
                .containsExactly("RecordActionWebRequest", "integer");
        assertThat(document.operations().getFirst().permissionCode()).isEqualTo(
                PlatformPermissionCode.action("education.teacher",
                        PlatformAction.permissionActionCodeOf(PlatformAction.QUERY.code())));
        assertThat(document.schemas().get("TreeSortWebRequest").properties())
                .containsKey("scope");
        assertThat(document.schemas().get("TreeSortScopeRequest").properties())
                .containsKeys("externalQueryValues", "navigatorHostModuleAlias", "navigatorTargetLevelKey");
        assertThat(document.operations().getFirst().errorCodes())
                .contains(PlatformErrorCodes.VALIDATION_FAILED, PlatformErrorCodes.INTERNAL_ERROR);
        assertThat(document.errors()).containsKeys(PlatformErrorCodes.VALIDATION_FAILED,
                PlatformErrorCodes.CONFLICT_VERSION, PlatformErrorCodes.RESOURCE_NOT_FOUND,
                PlatformErrorCodes.INTERNAL_ERROR);
    }

    @Test
    void shouldDescribeSortWireContractFromRegisteredCapabilityFacts() {
        RegisteredWebEndpointCatalog endpointCatalog = new RegisteredWebEndpointCatalog();
        register(endpointCatalog, endpoint("education.teacher.sort", "education.teacher", "sort",
                PlatformAction.SORT, RequestMethod.POST, "/education.teacher/sort/{id}"));
        generator = new StaticModuleOpenApiGenerator(
                new StaticModuleDefinitionCatalog(List.of(
                        StaticModuleDefinition.builder("education", "education.teacher", "教师").build())),
                endpointCatalog);

        var operation = generator.generate("education.teacher").operations().getFirst();

        assertThat(operation.requestSchema()).isEqualTo("SortWebRequest");
        assertThat(operation.responseSchema()).isEqualTo("integer");
        assertThat(operation.actionCode()).isEqualTo(PlatformAction.SORT.code());
    }

    @Test
    void shouldHideStaticActionPathsDeniedToCurrentCaller() {
        RegisteredWebEndpointCatalog endpointCatalog = new RegisteredWebEndpointCatalog();
        register(endpointCatalog, endpoint("education.teacher.query", "education.teacher", "query",
                PlatformAction.QUERY, RequestMethod.POST, "/education.teacher/query"));
        register(endpointCatalog, endpoint("education.teacher.enable", "education.teacher", "enable",
                PlatformAction.ENABLE, RequestMethod.POST, "/education.teacher/enable/{id}"));
        ActionExecutionPolicyService authorizationService = mock(ActionExecutionPolicyService.class);
        doThrow(new PlatformAccessDeniedException("action permission denied"))
                .when(authorizationService)
                .authorize(org.mockito.ArgumentMatchers.argThat(context -> context != null
                        && "enable".equals(context.actionCode())));
        generator = new StaticModuleOpenApiGenerator(
                new StaticModuleDefinitionCatalog(List.of(
                        StaticModuleDefinition.builder("education", "education.teacher", "教师").build())),
                endpointCatalog, new ActionEndpointContextResolver(), authorizationService);

        var document = generator.generate("education.teacher");

        assertThat(document.operations()).extracting(operation -> operation.path())
                .contains("/education.teacher/query")
                .doesNotContain("/education.teacher/enable/{id}");
    }

    @Test
    void shouldHideDisabledStaticActionPathsFromOpenApi() {
        RegisteredWebEndpointCatalog endpointCatalog = new RegisteredWebEndpointCatalog();
        register(endpointCatalog, endpoint("education.teacher.query", "education.teacher", "query",
                PlatformAction.QUERY, RequestMethod.POST, "/education.teacher/query"));
        register(endpointCatalog, endpoint("education.teacher.enable", "education.teacher", "enable",
                PlatformAction.ENABLE, RequestMethod.POST, "/education.teacher/enable/{id}"));
        PlatformModuleActionService actionService = mock(PlatformModuleActionService.class);
        PlatformModuleAction disabledEnable = new PlatformModuleAction();
        disabledEnable.setModuleAlias("education.teacher");
        disabledEnable.setActionCode("enable");
        disabledEnable.setEnabled(Boolean.FALSE);
        when(actionService.findByModuleAliasAndActionCode("education.teacher", "enable"))
                .thenReturn(disabledEnable);
        generator = new StaticModuleOpenApiGenerator(
                new StaticModuleDefinitionCatalog(List.of(
                        StaticModuleDefinition.builder("education", "education.teacher", "教师").build())),
                endpointCatalog, new ActionEndpointContextResolver(actionService),
                new net.ximatai.muyun.spring.common.platform.AllowAllActionExecutionPolicyService());

        var document = generator.generate("education.teacher");

        assertThat(document.operations()).extracting(operation -> operation.path())
                .contains("/education.teacher/query")
                .doesNotContain("/education.teacher/enable/{id}");
    }

    @Test
    void shouldDescribeStaticCrudWireContracts() {
        RegisteredWebEndpointCatalog endpointCatalog = new RegisteredWebEndpointCatalog();
        register(endpointCatalog, endpoint("education.teacher.query", "education.teacher", "query",
                PlatformAction.QUERY, RequestMethod.POST, "/education.teacher/query"));
        register(endpointCatalog, endpoint("education.teacher.insert", "education.teacher", "insert",
                PlatformAction.CREATE, RequestMethod.POST, "/education.teacher/insert"));
        register(endpointCatalog, endpoint("education.teacher.delete", "education.teacher", "delete",
                PlatformAction.DELETE, RequestMethod.POST, "/education.teacher/delete/{id}"));
        generator = new StaticModuleOpenApiGenerator(
                new StaticModuleDefinitionCatalog(List.of(
                        StaticModuleDefinition.builder("education", "education.teacher", "教师")
                                .entities(List.of(new EntityDefinition("teacher", "teacher", "教师",
                                        List.of(FieldDefinition.titleField(),
                                                FieldDefinition.longInteger("employeeNumber", "工号"),
                                                FieldDefinition.decimal("annualSalary", "年薪")))))
                                .build())),
                endpointCatalog);

        var document = generator.generate("education.teacher");

        assertThat(document.schemas().get("WebQueryRequest").properties().get("page").type())
                .isEqualTo("WebPageRequest");
        assertThat(document.schemas().get("WebQueryCriteria").properties().get("children").itemType())
                .isEqualTo("WebQueryCriteriaNode");
        assertThat(document.schemas().get("WebQueryCriteria").required())
                .containsExactly("kind", "operator", "children");
        assertThat(document.schemas().get("WebQueryCriteriaNode").required())
                .containsExactly("kind");
        assertThat(document.schemas().get("WebPageRequest").properties()).containsKeys("pageNum", "pageSize");
        assertThat(document.schemas().get("TeacherPageResponse").properties())
                .containsKeys("records", "total", "pageNum", "pageSize", "pages", "totalKnown", "navigation");
        assertThat(document.schemas().get("Teacher").properties())
                .containsKeys("id", "tenantId", "version", "deleted", "createdAt", "updatedAt");
        assertThat(document.schemas().get("Teacher").properties().get("version").optionSource())
                .contains("Optimistic lock");
        assertThat(document.schemas().get("Teacher").properties().get("employeeNumber"))
                .extracting(property -> property.type(), property -> property.format())
                .containsExactly("string", "int64");
        assertThat(document.schemas().get("Teacher").properties().get("annualSalary"))
                .extracting(property -> property.type(), property -> property.format())
                .containsExactly("string", "decimal");
        assertThat(document.operations()).filteredOn(operation -> PlatformAction.CREATE.code().equals(operation.actionCode()))
                .singleElement().extracting(operation -> operation.successStatus()).isEqualTo(201);
        assertThat(document.operations()).filteredOn(operation -> PlatformAction.CREATE.code().equals(operation.actionCode()))
                .singleElement().extracting(operation -> operation.requestSchema()).isEqualTo("TeacherCreate");
        assertThat(document.operations()).filteredOn(operation -> PlatformAction.DELETE.code().equals(operation.actionCode()))
                .singleElement().extracting(operation -> operation.requestSchema()).isEqualTo("RecordActionWebRequest");
        assertThat(document.operations()).filteredOn(operation -> PlatformAction.QUERY.code().equals(operation.actionCode()))
                .singleElement().extracting(operation -> operation.requestExample()).isEqualTo(Map.of());
        @SuppressWarnings("unchecked")
        var paths = (java.util.Map<String, Object>) OpenApi31Projector.project(document).get("paths");
        @SuppressWarnings("unchecked")
        var insert = (java.util.Map<String, Object>) paths.get("/education.teacher/insert");
        assertThat(insert).containsKey("post");
    }

    @Test
    void shouldExposeOpenApiFromAnnotationManagedEndpoint() {
        generator = new StaticModuleOpenApiGenerator(
                new StaticModuleDefinitionCatalog(List.of(
                        StaticModuleDefinition.builder("education", "education.teacher", "教师").build())),
                new RegisteredWebEndpointCatalog());
        StaticModuleOpenApiEndpoint endpoint = new StaticModuleOpenApiEndpoint(generator);
        endpoint.register("education.teacher", "/education.teacher/openapi");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/gateway/api/education.teacher/openapi");
        request.setContextPath("/gateway/api");

        try (TenantContext.Scope ignored = TenantContext.use("tenant-a")) {
            var document = endpoint.openApi(request);
            assertThat(document).containsEntry("openapi", "3.1.1")
                    .containsEntry("servers", List.of(Map.of("url", "/gateway/api")))
                    .containsEntry("x-muyun-module-alias", "education.teacher")
                    .containsEntry("x-muyun-module-base-path", "/education.teacher");
        }
    }

    @Test
    void shouldRejectNonModuleOpenApiPath() {
        generator = new StaticModuleOpenApiGenerator(
                new StaticModuleDefinitionCatalog(List.of(
                        StaticModuleDefinition.builder("education", "education.notice", "通知").build())),
                new RegisteredWebEndpointCatalog());
        StaticModuleOpenApiEndpoint endpoint = new StaticModuleOpenApiEndpoint(generator);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/education.notice/other");

        try (TenantContext.Scope ignored = TenantContext.use("tenant-a")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> endpoint.openApi(request))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("unknown static module OpenAPI mapping");
        }
    }

    @Test
    void shouldResolveCustomOpenApiPathFromRegisteredModuleMapping() {
        generator = new StaticModuleOpenApiGenerator(
                new StaticModuleDefinitionCatalog(List.of(
                        StaticModuleDefinition.builder("iam", "iam.organization", "组织").build())),
                new RegisteredWebEndpointCatalog());
        StaticModuleOpenApiEndpoint endpoint = new StaticModuleOpenApiEndpoint(generator);
        endpoint.register("iam.organization", "/organizations/openapi");

        Map<String, Object> document = endpoint.openApi(new MockHttpServletRequest("GET", "/organizations/openapi"));

        assertThat(document).containsEntry("x-muyun-module-alias", "iam.organization");
    }

    private void register(RegisteredWebEndpointCatalog catalog, ResolvedWebEndpoint definition) {
        RegisteredWebEndpoint endpoint = mock(RegisteredWebEndpoint.class);
        when(endpoint.definition()).thenReturn(definition);
        catalog.register(endpoint);
    }

    private ResolvedWebEndpoint endpoint(String endpointId,
                                         String moduleAlias,
                                         String operationCode,
                                         PlatformAction action,
                                         RequestMethod method,
                                         String path) {
        return new ResolvedWebEndpoint(endpointId, moduleAlias, "standard", operationCode, action,
                method, path, ResolvedWebEndpoint.Source.STATIC_ABILITY);
    }

}
