package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.iam.role.TenantAdminImplicitGrantPolicy;
import net.ximatai.muyun.spring.web.*;

import jakarta.servlet.http.HttpServletRequest;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.ActingContext;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.BusinessPrincipal;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.AnonymousEndpoint;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.ApplicationNotOpenedException;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.platform.ActionEndpoint;
import net.ximatai.muyun.spring.common.platform.ActionAuthorizationResult;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.ability.logging.*;
import net.ximatai.muyun.spring.iam.web.RoleWebController;
import net.ximatai.muyun.spring.iam.web.UserAccountWebController;
import net.ximatai.muyun.spring.iam.web.IamActingRequestResolver;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpoint;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpointCatalog;
import net.ximatai.muyun.spring.web.endpoint.ResolvedWebEndpoint;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionLevel;
import net.ximatai.muyun.spring.platform.module.PlatformModuleAction;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.platform.menu.Menu;
import net.ximatai.muyun.spring.iam.employee.EmployeeDelegationService;
import net.ximatai.muyun.spring.iam.role.RoleActionExecutionPolicyService;
import net.ximatai.muyun.spring.iam.role.RoleService;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.Collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ActionEndpointInterceptorTest {
    private final RecordingPolicyService policyService = new RecordingPolicyService();
    private final ActionEndpointInterceptor interceptor = new ActionEndpointInterceptor(
            policyService,
            new ActionEndpointContextResolver()
    );

    @AfterEach
    void tearDown() {
        CurrentUserContext.clear();
        ActingContextHolder.clear();
        ActionExecutionContextHolder.clear();
        RequestContextHolder.resetRequestAttributes();
        MDC.clear();
    }

    @Test
    void shouldRequireLoginForEndpointWithoutAccessDeclaration() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/undeclared/data");

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new UndeclaredAccessController(), UndeclaredAccessController.class.getMethod("data"))))
                .isInstanceOf(AuthenticationRequiredException.class);
        assertThat(policyService.context).isNull();
    }

    @Test
    void shouldAllowLoggedInUserOnEndpointWithoutAccessDeclaration() throws Exception {
        try (CurrentUserContext.Scope ignored = CurrentUserContext.use(CurrentUser.tenantUser("u1", "User", "t1"))) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/undeclared/data");

            assertThat(interceptor.preHandle(request, new MockHttpServletResponse(),
                    handler(new UndeclaredAccessController(), UndeclaredAccessController.class.getMethod("data"))))
                    .isTrue();
        }
        assertThat(policyService.context).isNull();
    }

    @Test
    void shouldAllowAnonymousCallerOnlyOnExplicitlyAnonymousEndpoint() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/public");

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new UndeclaredAccessController(), UndeclaredAccessController.class.getMethod("publicCatalog"))))
                .isTrue();
    }

    @Test
    void shouldRequireLoginWhenErrorDispatchTargetsOrdinaryController() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/undeclared/data");
        request.setDispatcherType(jakarta.servlet.DispatcherType.ERROR);

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new UndeclaredAccessController(), UndeclaredAccessController.class.getMethod("data"))))
                .isInstanceOf(AuthenticationRequiredException.class);
    }

    @Test
    void shouldNotRequireLoginForContainerErrorController() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setDispatcherType(jakarta.servlet.DispatcherType.ERROR);

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new ContainerErrorController(), ContainerErrorController.class.getMethod("error"))))
                .isTrue();
    }

    @Test
    void shouldRequireLoginForDirectRequestsToErrorControllerMethods() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error/diagnostics");

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new ContainerErrorController(), ContainerErrorController.class.getMethod("diagnostics"))))
                .isInstanceOf(AuthenticationRequiredException.class);
    }

    @Test
    void shouldRejectAnonymousMarkerCombinedWithActionDeclaration() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/conflict");

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new ConflictingAnonymousController(), ConflictingAnonymousController.class.getMethod("query"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("anonymous endpoint cannot also declare a platform action");
    }

    @Test
    void shouldResolveStaticScopedWebActionContext() throws Exception {
        try (CurrentUserContext.Scope ignored = CurrentUserContext.use(CurrentUser.tenantUser("u1", "User", "t1"))) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/query");

            interceptor.preHandle(request, new MockHttpServletResponse(),
                    handler(new StaticScopedWeb(), CrudWeb.class.getMethod("query", WebQueryRequest.class)));

            assertThat(policyService.context).satisfies(context -> {
                assertThat(context.moduleAlias()).isEqualTo("iam.organization");
                assertThat(context.platformAction()).isEqualTo(PlatformAction.QUERY);
                assertThat(context.actionCode()).isEqualTo("query");
                assertThat(context.permissionCode()).isEqualTo("iam.organization:view");
                assertThat(context.recordIds()).isEmpty();
                assertThat(context.currentUser()).get().extracting(CurrentUser::userId).isEqualTo("u1");
                assertThat(context.authorizationResult()).isNotNull();
                assertThat(context.authorizationResult().operatorId()).isEqualTo("u1");
            });
            assertThat(ActionExecutionContextHolder.current()).contains(policyService.context);
            interceptor.afterCompletion(request, new MockHttpServletResponse(),
                    handler(new StaticScopedWeb(), CrudWeb.class.getMethod("query", WebQueryRequest.class)), null);
            assertThat(ActionExecutionContextHolder.current()).isEmpty();
        }
    }

    @Test
    void shouldAuthorizeCompiledEndpointFromRegisteredCatalogWithoutControllerDeclaration() throws Exception {
        StaticScopedWeb endpointHandler = new StaticScopedWeb();
        Method method = CrudWeb.class.getMethod("query", WebQueryRequest.class);
        RegisteredWebEndpointCatalog catalog = new RegisteredWebEndpointCatalog();
        ResolvedWebEndpoint definition = new ResolvedWebEndpoint(
                "platform.application.enable.enable",
                "platform.application",
                "enable",
                "enable",
                PlatformAction.ENABLE,
                RequestMethod.POST,
                "/platform.application/enable/{id}",
                ResolvedWebEndpoint.Source.STATIC_ABILITY
        );
        RequestMappingInfo mapping = RequestMappingInfo.paths(definition.path())
                .methods(definition.method())
                .build();
        catalog.register(new RegisteredWebEndpoint(definition, mapping, endpointHandler, method));
        ActionEndpointInterceptor compiledInterceptor = new ActionEndpointInterceptor(
                policyService,
                new ActionEndpointContextResolver(),
                null,
                catalog
        );
        MockHttpServletRequest request = new MockHttpServletRequest(
                "POST", "/platform.application/enable/app-1");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "app-1"));

        compiledInterceptor.preHandle(request, new MockHttpServletResponse(), handler(endpointHandler, method));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("platform.application");
            assertThat(context.platformAction()).isEqualTo(PlatformAction.ENABLE);
            assertThat(context.recordIds()).containsExactly("app-1");
        });
    }

    @Test
    void shouldExposeAndClearCompiledEndpointIdInLogContext() throws Exception {
        StaticScopedWeb endpointHandler = new StaticScopedWeb();
        Method method = CrudWeb.class.getMethod("query", WebQueryRequest.class);
        RegisteredWebEndpointCatalog catalog = new RegisteredWebEndpointCatalog();
        ResolvedWebEndpoint definition = new ResolvedWebEndpoint(
                "platform.application.enable.enable", "platform.application", "enable", "enable",
                PlatformAction.ENABLE, RequestMethod.POST, "/platform.application/enable/{id}",
                ResolvedWebEndpoint.Source.STATIC_ABILITY);
        RequestMappingInfo mapping = RequestMappingInfo.paths(definition.path()).methods(definition.method()).build();
        catalog.register(new RegisteredWebEndpoint(definition, mapping, endpointHandler, method));
        ActionEndpointInterceptor compiledInterceptor = new ActionEndpointInterceptor(
                policyService, new ActionEndpointContextResolver(), null, catalog);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/platform.application/enable/app-1");

        compiledInterceptor.preHandle(request, new MockHttpServletResponse(), handler(endpointHandler, method));
        assertThat(MDC.get("endpointId")).isEqualTo(definition.endpointId());
        assertThat(MDC.get("moduleAlias")).isEqualTo("platform.application");
        assertThat(MDC.get("actionCode")).isEqualTo("enable");

        compiledInterceptor.afterCompletion(request, new MockHttpServletResponse(), handler(endpointHandler, method), null);
        assertThat(MDC.get("endpointId")).isNull();
        assertThat(MDC.get("moduleAlias")).isNull();
        assertThat(MDC.get("actionCode")).isNull();
    }

    @Test
    void shouldNotLeakCompiledEndpointLogContextWhenResolutionFails() throws Exception {
        StaticScopedWeb endpointHandler = new StaticScopedWeb();
        Method method = CrudWeb.class.getMethod("query", WebQueryRequest.class);
        RegisteredWebEndpointCatalog catalog = new RegisteredWebEndpointCatalog();
        ResolvedWebEndpoint definition = new ResolvedWebEndpoint(
                "platform.application.query.query", "platform.application", "query", "query",
                PlatformAction.QUERY, RequestMethod.POST, "/platform.application/query",
                ResolvedWebEndpoint.Source.STATIC_ABILITY);
        catalog.register(new RegisteredWebEndpoint(definition,
                RequestMappingInfo.paths(definition.path()).methods(definition.method()).build(), endpointHandler, method));
        ActionEndpointContextResolver failingResolver = new ActionEndpointContextResolver() {
            @Override
            public ActionExecutionContext resolve(HttpServletRequest request, ResolvedWebEndpoint endpoint) {
                throw new IllegalStateException("compiled endpoint is unavailable");
            }
        };
        ActionEndpointInterceptor failingInterceptor = new ActionEndpointInterceptor(
                policyService, failingResolver, null, catalog);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/platform.application/query");
        HandlerMethod handler = handler(endpointHandler, method);

        assertThatThrownBy(() -> failingInterceptor.preHandle(request, new MockHttpServletResponse(), handler))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("compiled endpoint is unavailable");
        assertThat(MDC.get("endpointId")).isNull();
        assertThat(MDC.get("moduleAlias")).isNull();
        assertThat(MDC.get("actionCode")).isNull();

        ActionEndpointInterceptor healthyInterceptor = new ActionEndpointInterceptor(
                policyService, new ActionEndpointContextResolver(), null, catalog);
        healthyInterceptor.preHandle(request, new MockHttpServletResponse(), handler);
        assertThat(MDC.get("endpointId")).isEqualTo(definition.endpointId());
        healthyInterceptor.afterCompletion(request, new MockHttpServletResponse(), handler, null);
    }

    @Test
    void shouldRejectStaticEndpointBeforeRolePermissionWhenApplicationIsNotOpened() throws Exception {
        RoleService roleService = mock(RoleService.class);
        TenantApplicationService tenantApplicationService = mock(TenantApplicationService.class);
        org.mockito.Mockito.doThrow(new ApplicationNotOpenedException("tenant_a", "iam"))
                .when(tenantApplicationService).requireModuleAvailable("tenant_a", "iam.organization");
        ActionEndpointInterceptor interceptor = new ActionEndpointInterceptor(
                new RoleActionExecutionPolicyService(roleService, tenantApplicationService,
                        mock(TenantAdminImplicitGrantPolicy.class), mock(PlatformModuleActionService.class)),
                new ActionEndpointContextResolver());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/query");

        try (CurrentUserContext.Scope ignored = CurrentUserContext.use(
                CurrentUser.tenantUser("user-1", "User", "tenant_a"))) {
            assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                    handler(new StaticScopedWeb(), CrudWeb.class.getMethod("query", WebQueryRequest.class))))
                    .isInstanceOf(ApplicationNotOpenedException.class);
        }

        verify(roleService, never()).hasActionPermission("user-1", "iam.organization", "view");
    }

    @Test
    void shouldPreferDynamicModuleAliasFromPathAndCollectRecordIds() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sales.contract/update/contract-1");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of(
                "moduleAlias", "sales.contract",
                "recordId", "contract-1"
        ));
        request.addParameter("ids", "contract-2, contract-3");

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new StaticScopedWeb(), CrudWeb.class.getMethod("update", String.class, EntityContract.class)));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("sales.contract");
            assertThat(context.platformAction()).isEqualTo(PlatformAction.UPDATE);
            assertThat(context.actionCode()).isEqualTo("update");
            assertThat(context.recordIds()).containsExactlyInAnyOrder("contract-1", "contract-2", "contract-3");
        });
    }

    @Test
    void shouldClearActionContextWhenAsyncHandlingStarts() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/update/org-1");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "org-1"));
        HandlerMethod handler = handler(new StaticScopedWeb(), CrudWeb.class.getMethod("update", String.class, EntityContract.class));

        interceptor.preHandle(request, new MockHttpServletResponse(), handler);
        assertThat(ActionExecutionContextHolder.current()).contains(policyService.context);

        interceptor.afterConcurrentHandlingStarted(request, new MockHttpServletResponse(), handler);

        assertThat(ActionExecutionContextHolder.current()).isEmpty();
        assertThat(MDC.get("moduleAlias")).isNull();
        assertThat(MDC.get("actionCode")).isNull();
    }

    @Test
    void shouldClearMdcWhenPageEntryCompatibilityCheckRejectsTheAction() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/query");
        Menu menu = mock(Menu.class);
        when(menu.getId()).thenReturn("menu-1");
        when(menu.getModuleAlias()).thenReturn("crm.customer");
        MenuEntryRequestContext.bind(request, menu);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        WrongPageEntryChildWeb handlerBean = new WrongPageEntryChildWeb();
        Method method = CrudWeb.class.getMethod("query", WebQueryRequest.class);
        RegisteredWebEndpointCatalog catalog = new RegisteredWebEndpointCatalog();
        ResolvedWebEndpoint definition = new ResolvedWebEndpoint("iam.organization.query.post",
                "iam.organization", "query", "query", PlatformAction.QUERY, RequestMethod.POST,
                "/iam.organization/query", ResolvedWebEndpoint.Source.STATIC_ABILITY);
        catalog.register(new RegisteredWebEndpoint(definition,
                RequestMappingInfo.paths(definition.path()).methods(definition.method()).build(), handlerBean, method));
        ActionEndpointInterceptor compiled = new ActionEndpointInterceptor(policyService,
                new ActionEndpointContextResolver(), null, catalog);

        assertThatThrownBy(() -> compiled.preHandle(request, new MockHttpServletResponse(), handler(handlerBean, method)))
                .isInstanceOf(PlatformException.class);

        assertThat(MDC.get("endpointId")).isNull();
        assertThat(MDC.get("moduleAlias")).isNull();
        assertThat(MDC.get("actionCode")).isNull();
    }

    @Test
    void shouldSnapshotCurrentOperatorOrganizationOnStaticCrudAction() {
        RecordingBusinessLogPublisher publisher = new RecordingBusinessLogPublisher();
        StaticCrudActionLogRecorder recorder = new StaticCrudActionLogRecorder(publisher);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sales.contract/update");
        CurrentUser user = CurrentUser.tenantUser("user-1", "Alice", "tenant-a", "organization-a");
        var context = ActionExecutionContext.ofPlatformAction("sales.contract", PlatformAction.UPDATE,
                java.util.Set.of("contract-1"), java.util.Optional.of(user));

        recorder.begin(request);
        recorder.record(request, context, null);

        assertThat(publisher.events).singleElement().isInstanceOfSatisfying(ActionLogEvent.class, event -> {
            assertThat(event.context().operatorId()).isEqualTo("user-1");
            assertThat(event.context().operatorOrganizationId()).isEqualTo("organization-a");
            assertThat(event.details().recordId()).isEqualTo("contract-1");
            assertThat(event.details().mutationSource())
                    .isEqualTo(net.ximatai.muyun.spring.ability.event.RuntimeMutationSource.BUSINESS);
        });
    }

    @Test
    void shouldPublishStaticCrudMutationFactsAndFailOpenOnPublicationFailure() throws Exception {
        RecordingBusinessLogPublisher publisher = new RecordingBusinessLogPublisher();
        StaticCrudActionLogRecorder recorder = new StaticCrudActionLogRecorder(publisher);
        for (PlatformAction action : List.of(PlatformAction.CREATE, PlatformAction.UPDATE, PlatformAction.DELETE)) {
            StaticCrudFixture fixture = staticCrudFixture(action, recorder);
            HandlerMethod handler = handler(fixture.crud(), fixture.method());
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sales.contract/" + action.code());
            fixture.interceptor().preHandle(request, new MockHttpServletResponse(), handler);
            fixture.interceptor().afterCompletion(request, new MockHttpServletResponse(), handler, null);
        }
        assertThat(publisher.events).hasSize(3).allSatisfy(event -> {
            ActionLogEvent action = (ActionLogEvent) event;
            assertThat(action.context().moduleAlias()).isEqualTo("sales.contract");
            assertThat(action.details().executorType()).isEqualTo("STATIC_CRUD");
            assertThat(action.details().outcome()).isEqualTo(ActionLogDetails.ActionOutcome.SUCCESS);
            assertThat(action.details().durationMillis()).isNotNull();
            assertThat(action.details().affectedRecordCount()).isNull();
        });

        StaticCrudFixture failedFixture = staticCrudFixture(PlatformAction.UPDATE, recorder);
        HandlerMethod failedHandler = handler(failedFixture.crud(), failedFixture.method());
        MockHttpServletRequest failedRequest = new MockHttpServletRequest("POST", "/sales.contract/update");
        failedFixture.interceptor().preHandle(failedRequest, new MockHttpServletResponse(), failedHandler);
        failedFixture.interceptor().afterCompletion(failedRequest, new MockHttpServletResponse(), failedHandler,
                new IllegalStateException("failed"));
        assertThat(((ActionLogEvent) publisher.events.getLast()).details().outcome())
                .isEqualTo(ActionLogDetails.ActionOutcome.FAILURE);
        assertThat(((ActionLogEvent) publisher.events.getLast()).details().failureStage()).isEqualTo("CONTROLLER");

        StaticCrudFixture queryFixture = staticCrudFixture(PlatformAction.QUERY, recorder);
        HandlerMethod queryHandler = handler(queryFixture.crud(), CrudWeb.class.getMethod("query", WebQueryRequest.class));
        MockHttpServletRequest queryRequest = new MockHttpServletRequest("POST", "/sales.contract/query");
        queryFixture.interceptor().preHandle(queryRequest, new MockHttpServletResponse(), queryHandler);
        queryFixture.interceptor().afterCompletion(queryRequest, new MockHttpServletResponse(), queryHandler, null);
        assertThat(publisher.events).hasSize(4);

        StaticCrudFixture failureFixture = staticCrudFixture(PlatformAction.UPDATE,
                new StaticCrudActionLogRecorder(new FailingBusinessLogPublisher()));
        HandlerMethod handler = handler(failureFixture.crud(), failureFixture.method());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sales.contract/update");
        failureFixture.interceptor().preHandle(request, new MockHttpServletResponse(), handler);
        failureFixture.interceptor().afterCompletion(request, new MockHttpServletResponse(), handler, new IllegalStateException("failed"));
    }

    private StaticCrudFixture staticCrudFixture(PlatformAction action, StaticCrudActionLogRecorder recorder) throws Exception {
        RegisteredWebEndpointCatalog catalog = new RegisteredWebEndpointCatalog();
        CrudWeb<?, ?> crud = mock(CrudWeb.class);
        Method method = action == PlatformAction.QUERY ? CrudWeb.class.getMethod("query", WebQueryRequest.class)
                : action == PlatformAction.CREATE ? CrudWeb.class.getMethod("insert", EntityContract.class)
                : action == PlatformAction.UPDATE ? CrudWeb.class.getMethod("update", String.class, EntityContract.class)
                : CrudWeb.class.getMethod("delete", String.class, net.ximatai.muyun.spring.web.RecordActionWebRequest.class);
        ResolvedWebEndpoint definition = new ResolvedWebEndpoint("sales.contract." + action.code(), "sales.contract",
                "crud", action.code(), action, RequestMethod.POST, "/sales.contract/" + action.code(),
                ResolvedWebEndpoint.Source.STATIC_ABILITY);
        catalog.register(new RegisteredWebEndpoint(definition,
                RequestMappingInfo.paths(definition.path()).methods(definition.method()).build(), crud, method));
        return new StaticCrudFixture(new ActionEndpointInterceptor(policyService, new ActionEndpointContextResolver(), null, catalog, recorder), crud, method);
    }

    private record StaticCrudFixture(ActionEndpointInterceptor interceptor, CrudWeb<?, ?> crud, Method method) { }

    private static final class RecordingBusinessLogPublisher implements BusinessLogPublisher {
        private final List<BusinessLogEvent> events = new ArrayList<>();
        @Override public BusinessLogWriteResult publish(BusinessLogEvent event) { events.add(event); return new BusinessLogWriteResult(event.eventId(), BusinessLogWriteResult.Status.APPENDED); }
        @Override public List<BusinessLogWriteResult> publishAll(Collection<? extends BusinessLogEvent> events) { return events.stream().map(this::publish).toList(); }
    }
    private static final class FailingBusinessLogPublisher implements BusinessLogPublisher {
        @Override public BusinessLogWriteResult publish(BusinessLogEvent event) { throw new IllegalStateException("down"); }
        @Override public List<BusinessLogWriteResult> publishAll(Collection<? extends BusinessLogEvent> events) { throw new IllegalStateException("down"); }
    }

    @Test
    void shouldResolveActingContextFromRequestHeadersBeforeAuthorization() throws Exception {
        EmployeeDelegationService delegationService = mock(EmployeeDelegationService.class);
        ActingContext actingContext = new ActingContext(
                "delegation-1",
                CurrentUser.tenantUser("assistant-user", "Assistant", "tenant_a"),
                BusinessPrincipal.employee("principal-employee", "org-1", "dept-1"),
                "iam.organization",
                "query");
        when(delegationService.resolveActingContext(
                CurrentUser.tenantUser("assistant-user", "Assistant", "tenant_a"),
                "principal-employee",
                "principal-position",
                "iam.organization",
                "query")).thenReturn(actingContext);
        RecordingPolicyService policyService = new RecordingPolicyService();
        ActionEndpointInterceptor interceptor = new ActionEndpointInterceptor(
                policyService,
                new ActionEndpointContextResolver(),
                new IamActingRequestResolver(delegationService)
        );

        try (CurrentUserContext.Scope ignored = CurrentUserContext.use(
                CurrentUser.tenantUser("assistant-user", "Assistant", "tenant_a"))) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/query");
            request.addHeader(IamActingRequestResolver.PRINCIPAL_EMPLOYEE_ID_HEADER, "principal-employee");
            request.addHeader(IamActingRequestResolver.PRINCIPAL_POSITION_ID_HEADER, "principal-position");
            HandlerMethod handler = handler(new StaticScopedWeb(),
                    CrudWeb.class.getMethod("query", WebQueryRequest.class));

            interceptor.preHandle(request, new MockHttpServletResponse(), handler);

            assertThat(policyService.actingContext).isSameAs(actingContext);
            assertThat(ActingContextHolder.current()).contains(actingContext);
            interceptor.afterCompletion(request, new MockHttpServletResponse(), handler, null);
            assertThat(ActingContextHolder.current()).isEmpty();
        }
    }

    @Test
    void shouldIgnoreIamActingHeadersWhenResolverIsNotConfigured() throws Exception {
        try (CurrentUserContext.Scope ignored = CurrentUserContext.use(
                CurrentUser.tenantUser("assistant-user", "Assistant", "tenant_a"))) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/query");
            request.addHeader(IamActingRequestResolver.PRINCIPAL_EMPLOYEE_ID_HEADER, "principal-employee");

            assertThat(interceptor.preHandle(request, new MockHttpServletResponse(),
                    handler(new StaticScopedWeb(), CrudWeb.class.getMethod("query", WebQueryRequest.class))))
                    .isTrue();
            assertThat(ActingContextHolder.current()).isEmpty();
        }
    }

    @Test
    void shouldClearActingContextWhenAuthorizationFails() throws Exception {
        EmployeeDelegationService delegationService = mock(EmployeeDelegationService.class);
        ActingContext actingContext = actingContext();
        when(delegationService.resolveActingContext(
                CurrentUser.tenantUser("assistant-user", "Assistant", "tenant_a"),
                "principal-employee",
                null,
                "iam.organization",
                "query")).thenReturn(actingContext);
        ActionEndpointInterceptor interceptor = new ActionEndpointInterceptor(
                new ThrowingPolicyService(),
                new ActionEndpointContextResolver(),
                new IamActingRequestResolver(delegationService)
        );

        try (CurrentUserContext.Scope ignored = CurrentUserContext.use(
                CurrentUser.tenantUser("assistant-user", "Assistant", "tenant_a"))) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/query");
            request.addHeader(IamActingRequestResolver.PRINCIPAL_EMPLOYEE_ID_HEADER, "principal-employee");

            assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                    handler(new StaticScopedWeb(), CrudWeb.class.getMethod("query", WebQueryRequest.class))))
                    .isInstanceOf(PlatformException.class)
                    .hasMessageContaining("denied");
            assertThat(ActingContextHolder.current()).isEmpty();
        }
    }

    @Test
    void shouldKeepActingContextEmptyWhenActingResolutionFails() throws Exception {
        EmployeeDelegationService delegationService = mock(EmployeeDelegationService.class);
        when(delegationService.resolveActingContext(
                CurrentUser.tenantUser("assistant-user", "Assistant", "tenant_a"),
                "principal-employee",
                null,
                "iam.organization",
                "query")).thenThrow(new PlatformException("delegation denied"));
        ActionEndpointInterceptor interceptor = new ActionEndpointInterceptor(
                policyService,
                new ActionEndpointContextResolver(),
                new IamActingRequestResolver(delegationService)
        );

        try (CurrentUserContext.Scope ignored = CurrentUserContext.use(
                CurrentUser.tenantUser("assistant-user", "Assistant", "tenant_a"))) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/query");
            request.addHeader(IamActingRequestResolver.PRINCIPAL_EMPLOYEE_ID_HEADER, "principal-employee");

            assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                    handler(new StaticScopedWeb(), CrudWeb.class.getMethod("query", WebQueryRequest.class))))
                    .isInstanceOf(PlatformException.class)
                    .hasMessageContaining("delegation denied");
            assertThat(ActingContextHolder.current()).isEmpty();
        }
    }

    @Test
    void shouldResolveRoleCustomEndpointActionContext() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.role/grant/role-1");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("roleId", "role-1"));
        RoleService roles = mock(RoleService.class);
        when(roles.getModuleAlias()).thenReturn(RoleService.MODULE_ALIAS);
        RoleWebController controller = new RoleWebController(null);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "service", roles);

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, RoleWebController.class.getMethod(
                        "grantAction", String.class, RoleWebController.GrantActionRequest.class)));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("iam.role");
            assertThat(context.platformAction()).isNull();
            assertThat(context.actionCode()).isEqualTo("rolePermissions");
            assertThat(context.permissionCode()).isEqualTo("iam.role:rolePermissions");
            verify(roles).requireRecordScope(context.actionPolicy(), java.util.Set.of("role-1"));
            assertThat(context.actionPolicy().requiresDataScope()).isTrue();
            assertThat(context.recordIds()).containsExactly("role-1");
        });
    }

    @Test
    void shouldResolveAccountRoleGrantsCustomEndpointActionContext() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.role/role-1/account-grants");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("roleId", "role-1"));
        RoleWebController controller = new RoleWebController(null);

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, RoleWebController.class.getMethod(
                        "grantAccountRole", String.class, RoleWebController.AccountRoleGrantRequest.class)));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("iam.role");
            assertThat(context.platformAction()).isNull();
            assertThat(context.actionCode()).isEqualTo("accountRoleGrants");
            assertThat(context.permissionCode()).isEqualTo("iam.role:accountRoleGrants");
            assertThat(context.actionPolicy().requiresDataScope()).isTrue();
            assertThat(context.recordIds()).containsExactly("role-1");
        });
    }

    @Test
    void shouldResolveUserManagementEndpointActionContext() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.user/changePassword/user-1");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "user-1"));
        UserAccountWebController controller = new UserAccountWebController();

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, UserAccountWebController.class.getMethod(
                        "changePassword", String.class, UserAccountWebController.ChangePasswordRequest.class)));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("iam.user");
            assertThat(context.platformAction()).isNull();
            assertThat(context.actionCode()).isEqualTo("changePassword");
            assertThat(context.permissionCode()).isEqualTo("iam.user:changePassword");
            assertThat(context.actionPolicy().requiresDataScope()).isTrue();
            assertThat(context.recordIds()).containsExactly("user-1");
        });
    }

    @Test
    void shouldResolveUserForceLogoutEndpointActionContext() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.user/forceLogout/user-1");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "user-1"));
        UserAccountWebController controller = new UserAccountWebController();

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, UserAccountWebController.class.getMethod("forceLogout", String.class)));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("iam.user");
            assertThat(context.platformAction()).isNull();
            assertThat(context.actionCode()).isEqualTo("forceLogout");
            assertThat(context.permissionCode()).isEqualTo("iam.user:forceLogout");
            assertThat(context.actionPolicy().requiresDataScope()).isTrue();
            assertThat(context.recordIds()).containsExactly("user-1");
        });
    }

    @Test
    void shouldResolveUserSessionEndpointActionContext() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST",
                "/iam.user/user-1/sessions/session-1/revoke");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of(
                "id", "user-1",
                "sessionId", "session-1"
        ));
        UserAccountWebController controller = new UserAccountWebController();

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, UserAccountWebController.class.getMethod(
                        "revokeSession", String.class, String.class, HttpServletRequest.class)));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("iam.user");
            assertThat(context.platformAction()).isNull();
            assertThat(context.actionCode()).isEqualTo("revokeSession");
            assertThat(context.permissionCode()).isEqualTo("iam.user:revokeSession");
            assertThat(context.actionPolicy().requiresDataScope()).isTrue();
            assertThat(context.recordIds()).containsExactly("user-1");
        });
    }

    @Test
    void shouldResolveCustomEndpointModuleAliasFromStaticModuleAnnotation() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/workflow/admin/history/query");
        StaticModuleActionController controller = new StaticModuleActionController();

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, StaticModuleActionController.class.getMethod("query")));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("platform.workflow_admin");
            assertThat(context.actionCode()).isEqualTo("workflowAdminQuery");
            assertThat(context.permissionCode()).isEqualTo("platform.workflow_admin:workflowAdminQuery");
        });
    }

    @Test
    void shouldPreferStaticModuleAnnotationOverPathModuleAlias() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(
                "POST", "/platform.module/sales.contract/actions/query");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of(
                "moduleAlias", "sales.contract"
        ));
        StaticModuleActionController controller = new StaticModuleActionController();

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, StaticModuleActionController.class.getMethod("standardQuery", WebQueryRequest.class)));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("platform.workflow_admin");
            assertThat(context.actionCode()).isEqualTo("query");
            assertThat(context.permissionCode()).isEqualTo("platform.workflow_admin:view");
        });
    }

    @Test
    void shouldResolveContributedActionContextOnTargetModule() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(
                "POST", "/platform.dictionary_category/categories/category-1/items/query");
        ContributedItemActionController controller = new ContributedItemActionController();

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, ContributedItemActionController.class.getMethod("query", WebQueryRequest.class)));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("platform.dictionary_category");
            assertThat(context.actionCode()).isEqualTo("item_query");
            assertThat(context.permissionCode()).isEqualTo("platform.dictionary_category:item_view");
            assertThat(context.platformAction()).isNull();
            assertThat(context.actionPolicy().requiresDataScope()).isTrue();
        });
    }

    @Test
    void shouldUseRegisteredCustomActionPolicyWhenResolvingWebEndpoint() throws Exception {
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        PlatformModuleAction action = new PlatformModuleAction();
        action.setModuleAlias("iam.user");
        action.setActionCode("changePassword");
        action.setPermissionActionCode("update");
        action.setActionLevel(EntityActionLevel.RECORD);
        action.setActionAuth(Boolean.TRUE);
        action.setDataAuth(Boolean.TRUE);
        action.setEnabled(Boolean.TRUE);
        when(moduleActionService.findByModuleAliasAndActionCode("iam.user", "changePassword"))
                .thenReturn(action);
        ActionEndpointInterceptor interceptor = new ActionEndpointInterceptor(
                policyService,
                new ActionEndpointContextResolver(moduleActionService)
        );
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.user/changePassword/user-1");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "user-1"));
        UserAccountWebController controller = new UserAccountWebController();

        interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, UserAccountWebController.class.getMethod(
                        "changePassword", String.class, UserAccountWebController.ChangePasswordRequest.class)));

        assertThat(policyService.context).satisfies(context -> {
            assertThat(context.moduleAlias()).isEqualTo("iam.user");
            assertThat(context.actionCode()).isEqualTo("changePassword");
            assertThat(context.permissionCode()).isEqualTo("iam.user:update");
            assertThat(context.actionPolicy().requiresDataScope()).isTrue();
            assertThat(context.recordIds()).containsExactly("user-1");
        });
    }

    @Test
    void shouldRejectDisabledStaticActionInsteadOfFallingBackToControllerPolicy() throws Exception {
        PlatformModuleActionService moduleActionService = mock(PlatformModuleActionService.class);
        PlatformModuleAction action = new PlatformModuleAction();
        action.setModuleAlias("iam.organization");
        action.setActionCode("query");
        action.setEnabled(Boolean.FALSE);
        when(moduleActionService.findByModuleAliasAndActionCode("iam.organization", "query"))
                .thenReturn(action);
        ActionEndpointInterceptor interceptor = new ActionEndpointInterceptor(
                policyService, new ActionEndpointContextResolver(moduleActionService));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/query");

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new StaticScopedWeb(), CrudWeb.class.getMethod("query", WebQueryRequest.class))))
                .isInstanceOf(PlatformException.class)
                .satisfies(exception -> {
                    PlatformException platformException = (PlatformException) exception;
                    assertThat(platformException.code()).isEqualTo(PlatformErrorCodes.RESOURCE_NOT_FOUND);
                    assertThat(platformException.httpStatus()).isEqualTo(404);
                });
        assertThat(policyService.context).isNull();
    }

    @Test
    void shouldRequireTheResolvedModuleTenantScopeAfterAuthorizingAnAction() throws Exception {
        ModuleTenantScope tenantScope = mock(ModuleTenantScope.class);
        ActionExecutionPolicyService policy = mock(ActionExecutionPolicyService.class);
        ActionAuthorizationResult authorization = ActionAuthorizationResult.allowed(
                ActionExecutionContext.ofPlatformAction("iam.organization", PlatformAction.QUERY,
                        java.util.Set.of(), java.util.Optional.empty()), "TEST_ALLOWED");
        when(policy.authorize(org.mockito.ArgumentMatchers.any(ActionExecutionContext.class))).thenReturn(authorization);
        ActionEndpointInterceptor scopedInterceptor = new ActionEndpointInterceptor(
                policy, new ActionEndpointContextResolver(), null, null, null, tenantScope);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/query");

        scopedInterceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new StaticScopedWeb(), CrudWeb.class.getMethod("query", WebQueryRequest.class)));

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(policy, tenantScope);
        inOrder.verify(policy).authorize(org.mockito.ArgumentMatchers.any(ActionExecutionContext.class));
        inOrder.verify(tenantScope).requireActiveTenantIfRequired("iam.organization");
    }

    @Test
    void shouldPreserveAuthenticationFailureBeforeResolvingModuleTenantScope() throws Exception {
        ModuleTenantScope tenantScope = mock(ModuleTenantScope.class);
        ActionExecutionPolicyService policy = mock(ActionExecutionPolicyService.class);
        when(policy.authorize(org.mockito.ArgumentMatchers.any(ActionExecutionContext.class)))
                .thenThrow(new net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException("login required"));
        ActionEndpointInterceptor scopedInterceptor = new ActionEndpointInterceptor(
                policy, new ActionEndpointContextResolver(), null, null, null, tenantScope);

        assertThatThrownBy(() -> scopedInterceptor.preHandle(new MockHttpServletRequest("POST", "/iam.organization/query"),
                new MockHttpServletResponse(),
                handler(new StaticScopedWeb(), CrudWeb.class.getMethod("query", WebQueryRequest.class))))
                .isInstanceOf(net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException.class)
                .satisfies(exception -> assertThat(((PlatformException) exception).httpStatus()).isEqualTo(401));

        verify(tenantScope, never()).requireActiveTenantIfRequired("iam.organization");
    }

    @Test
    void shouldLeaveModuleDiscoveryEndpointsAvailableBeforeTenantSelection() throws Exception {
        ModuleTenantScope tenantScope = mock(ModuleTenantScope.class);
        ActionEndpointInterceptor scopedInterceptor = new ActionEndpointInterceptor(
                policyService, new ActionEndpointContextResolver(), null, null, null, tenantScope);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/iam.organization/query/schema");

        scopedInterceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new StaticScopedWeb(), CrudWeb.class.getMethod("querySchema", String.class)));

        verify(tenantScope, never()).requireActiveTenantIfRequired("iam.organization");
        assertThat(policyService.context).isNotNull();
    }

    @Test
    void shouldLeavePageReferenceFieldDiscoveryAvailableBeforeTenantSelection() throws Exception {
        ModuleTenantScope tenantScope = mock(ModuleTenantScope.class);
        ActionEndpointInterceptor scopedInterceptor = new ActionEndpointInterceptor(
                policyService, new ActionEndpointContextResolver(), null, null, null, tenantScope);
        PageReferenceFieldCatalogWebController controller =
                new PageReferenceFieldCatalogWebController(mock(PageReferenceFieldCatalogService.class));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/platform.module/education.purchase/page-reference-fields");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,
                java.util.Map.of("moduleAlias", "education.purchase"));

        scopedInterceptor.preHandle(request, new MockHttpServletResponse(),
                handler(controller, PageReferenceFieldCatalogWebController.class
                        .getMethod("list", String.class, String.class)));

        verify(tenantScope, never()).requireActiveTenantIfRequired("education.purchase");
        assertThat(policyService.context).isNotNull();
    }

    @Test
    void shouldAuthorizeReferenceContextAsReferenceWhileLeavingTenantSelectionToThePage() throws Exception {
        ModuleTenantScope tenantScope = mock(ModuleTenantScope.class);
        ActionEndpointInterceptor scopedInterceptor = new ActionEndpointInterceptor(
                policyService, new ActionEndpointContextResolver(), null, null, null, tenantScope);
        PlatformModuleRuntimeContextService runtimeContexts = mock(PlatformModuleRuntimeContextService.class);
        MockHttpServletRequest request = new MockHttpServletRequest("GET",
                "/platform.module/iam.organization/reference-context");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("moduleAlias", "iam.organization"));

        scopedInterceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new PlatformModuleReferenceRuntimeContextWebController(runtimeContexts),
                        PlatformModuleReferenceRuntimeContextWebController.class.getMethod("context", String.class)));

        assertThat(policyService.context).extracting(ActionExecutionContext::platformAction)
                .isEqualTo(PlatformAction.REFERENCE);
        verify(tenantScope, never()).requireActiveTenantIfRequired("iam.organization");
    }

    @Test
    void shouldRejectEndpointMethodWithBothStandardAndCustomActionAnnotations() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/iam.organization/invalid");

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new InvalidDualActionWeb(), InvalidDualActionWeb.class.getMethod("invalid"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("both standard and custom action endpoint");
    }


    @Test
    void shouldSkipActionAuthorizationForLoggedInEndpointWithoutActionAnnotation() throws Exception {
        try (CurrentUserContext.Scope ignored = CurrentUserContext.use(CurrentUser.tenantUser("u1", "User", "t1"))) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/iam.organization/actions");

            interceptor.preHandle(request, new MockHttpServletResponse(),
                    handler(new StaticScopedWeb(), ActionWeb.class.getMethod("actions")));
        }

        assertThat(policyService.context).isNull();
    }

    @Test
    void shouldFailFastWhenActionEndpointCannotResolveModuleAlias() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/query");

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(),
                handler(new Object(), CrudWeb.class.getMethod("query", WebQueryRequest.class))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("action endpoint requires module alias");
    }

    private HandlerMethod handler(Object bean, Method method) {
        return new HandlerMethod(bean, method);
    }

    private ActingContext actingContext() {
        return new ActingContext(
                "delegation-1",
                CurrentUser.tenantUser("assistant-user", "Assistant", "tenant_a"),
                BusinessPrincipal.employee("principal-employee", "org-1", "dept-1"),
                "iam.organization",
                "query");
    }

    private static final class RecordingPolicyService implements ActionExecutionPolicyService {
        private ActionExecutionContext context;
        private ActingContext actingContext;

        @Override
        public void requireAuthorized(ActionExecutionContext context) {
            this.context = context;
        }

        @Override
        public ActionAuthorizationResult authorize(ActionExecutionContext context) {
            ActionAuthorizationResult result = ActionAuthorizationResult.allowed(context, "TEST_ALLOWED");
            this.context = context.withAuthorizationResult(result);
            this.actingContext = ActingContextHolder.current().orElse(null);
            return result;
        }
    }

    private static final class ThrowingPolicyService implements ActionExecutionPolicyService {
        @Override
        public void requireAuthorized(ActionExecutionContext context) {
            throw new PlatformException("denied");
        }

        @Override
        public ActionAuthorizationResult authorize(ActionExecutionContext context) {
            throw new PlatformException("denied");
        }
    }

    private static final class StaticScopedWeb implements ScopedWeb<Object> {
        @Override
        public String webScopeName() {
            return "iam.organization";
        }

        @Override
        public Object service() {
            return new Object();
        }
    }

    private static final class InvalidDualActionWeb implements ScopedWeb<Object> {
        @ActionEndpoint(PlatformAction.UPDATE)
        @net.ximatai.muyun.spring.common.platform.CustomActionEndpoint("custom")
        public void invalid() {
        }

        @Override
        public String webScopeName() {
            return "iam.organization";
        }

        @Override
        public Object service() {
            return new Object();
        }
    }

    @PlatformPageEntryChild(parentModuleAlias = "platform.other")
    private static final class WrongPageEntryChildWeb implements ScopedWeb<Object> {
        @Override
        public String webScopeName() {
            return "iam.organization";
        }

        @Override
        public Object service() {
            return new Object();
        }
    }

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class, alias = "platform.workflow_admin", title = "Workflow Admin")
    private static final class StaticModuleActionController {
        @net.ximatai.muyun.spring.common.platform.CustomActionEndpoint("workflowAdminQuery")
        public void query() {
        }

        @ActionEndpoint(PlatformAction.QUERY)
        public void standardQuery(WebQueryRequest request) {
        }
    }

    private static final class UndeclaredAccessController {
        public String data() {
            return "data";
        }

        @AnonymousEndpoint
        public String publicCatalog() {
            return "catalog";
        }
    }

    private static final class ContainerErrorController implements org.springframework.boot.webmvc.error.ErrorController {
        public String error() {
            return "error";
        }

        public String diagnostics() {
            return "diagnostics";
        }
    }

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class, alias = "platform.workflow_admin", title = "Workflow Admin")
    private static final class ConflictingAnonymousController {
        @AnonymousEndpoint
        @net.ximatai.muyun.spring.common.platform.CustomActionEndpoint("workflowAdminQuery")
        public void query() {
        }
    }

    @PlatformStaticActionContribution(
            targetModule = "platform.dictionary_category",
            resource = "item",
            resourceTitle = "字典项"
    )
    private static final class ContributedItemActionController {
        @ActionEndpoint(PlatformAction.QUERY)
        public void query(WebQueryRequest request) {
        }
    }
}
