package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.web.*;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.identity.ActingContext;
import net.ximatai.muyun.spring.common.identity.ActingContextHolder;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionEndpoint;
import net.ximatai.muyun.spring.common.platform.AnonymousEndpoint;
import net.ximatai.muyun.spring.common.platform.ActionAuthorizationResult;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpoint;
import net.ximatai.muyun.spring.web.endpoint.RegisteredWebEndpointCatalog;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.lang.NonNull;
import org.slf4j.MDC;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.AsyncHandlerInterceptor;

import java.util.Optional;

public class ActionEndpointInterceptor implements AsyncHandlerInterceptor {
    private static final String ACTION_CONTEXT_SCOPE_ATTRIBUTE =
            ActionEndpointInterceptor.class.getName() + ".ACTION_CONTEXT_SCOPE";
    private static final String ACTING_CONTEXT_SCOPE_ATTRIBUTE =
            ActionEndpointInterceptor.class.getName() + ".ACTING_CONTEXT_SCOPE";
    private static final String ENDPOINT_ID_ATTRIBUTE =
            ActionEndpointInterceptor.class.getName() + ".ENDPOINT_ID";

    private final ActionExecutionPolicyService policyService;
    private final ActionEndpointContextResolver contextResolver;
    private final ActingRequestResolver actingRequestResolver;
    private final RegisteredWebEndpointCatalog endpointCatalog;
    private final StaticCrudActionLogRecorder staticCrudActionLogRecorder;
    private final ModuleTenantScope moduleTenantScope;

    public ActionEndpointInterceptor(ActionExecutionPolicyService policyService,
                                     ActionEndpointContextResolver contextResolver) {
        this(policyService, contextResolver, null, null, null, null);
    }

    public ActionEndpointInterceptor(ActionExecutionPolicyService policyService,
                                     ActionEndpointContextResolver contextResolver,
                                     ActingRequestResolver actingRequestResolver) {
        this(policyService, contextResolver, actingRequestResolver, null, null, null);
    }

    public ActionEndpointInterceptor(ActionExecutionPolicyService policyService,
                                     ActionEndpointContextResolver contextResolver,
                                     ActingRequestResolver actingRequestResolver,
                                     RegisteredWebEndpointCatalog endpointCatalog) {
        this(policyService, contextResolver, actingRequestResolver, endpointCatalog, null, null);
    }

    public ActionEndpointInterceptor(ActionExecutionPolicyService policyService,
                                     ActionEndpointContextResolver contextResolver,
                                     ActingRequestResolver actingRequestResolver,
                                     RegisteredWebEndpointCatalog endpointCatalog,
                                     StaticCrudActionLogRecorder staticCrudActionLogRecorder) {
        this(policyService, contextResolver, actingRequestResolver, endpointCatalog, staticCrudActionLogRecorder, null);
    }

    public ActionEndpointInterceptor(ActionExecutionPolicyService policyService,
                                     ActionEndpointContextResolver contextResolver,
                                     ActingRequestResolver actingRequestResolver,
                                     RegisteredWebEndpointCatalog endpointCatalog,
                                     StaticCrudActionLogRecorder staticCrudActionLogRecorder,
                                     ModuleTenantScope moduleTenantScope) {
        this.policyService = policyService;
        this.contextResolver = contextResolver;
        this.actingRequestResolver = actingRequestResolver;
        this.endpointCatalog = endpointCatalog;
        this.staticCrudActionLogRecorder = staticCrudActionLogRecorder == null ? new StaticCrudActionLogRecorder(null) : staticCrudActionLogRecorder;
        this.moduleTenantScope = moduleTenantScope;
    }

    @Override
    public boolean preHandle(@NonNull HttpServletRequest request,
                             @NonNull HttpServletResponse response,
                             @NonNull Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        Optional<RegisteredWebEndpoint> registered = endpointCatalog == null
                ? Optional.empty()
                : endpointCatalog.find(request, handlerMethod);
        ActionEndpoint endpoint = WebAnnotationSupport.findMergedMethodAnnotation(handlerMethod.getMethod(),
                handlerMethod.getBeanType(), ActionEndpoint.class);
        CustomActionEndpoint customEndpoint = WebAnnotationSupport.findMergedMethodAnnotation(
                handlerMethod.getMethod(), handlerMethod.getBeanType(), CustomActionEndpoint.class);
        if (endpoint != null && customEndpoint != null) {
            throw new IllegalStateException("method cannot declare both standard and custom action endpoint: "
                    + handlerMethod.getBeanType().getName() + "#" + handlerMethod.getMethod().getName());
        }
        boolean anonymous = WebAnnotationSupport.findMergedMethodAnnotation(handlerMethod.getMethod(),
                handlerMethod.getBeanType(), AnonymousEndpoint.class) != null;
        if (anonymous && (registered.isPresent() || endpoint != null || customEndpoint != null)) {
            throw new IllegalStateException("anonymous endpoint cannot also declare a platform action: "
                    + handlerMethod.getBeanType().getName() + "#" + handlerMethod.getMethod().getName());
        }
        if (registered.isPresent() && (endpoint != null || customEndpoint != null)) {
            // The compiled catalog is authoritative for generated and compatibility mappings alike.
            endpoint = null;
            customEndpoint = null;
        }
        if (registered.isEmpty() && endpoint == null && customEndpoint == null) {
            requireLoginForUndeclaredEndpoint(request, handlerMethod, anonymous);
            return true;
        }
        ActingContextHolder.Scope actingScope = null;
        try {
            Optional<ActionExecutionContext> context;
            if (registered.isPresent()) {
                context = Optional.of(contextResolver.resolve(request, registered.get().definition()));
            } else if (endpoint != null) {
                context = contextResolver.resolve(request, handlerMethod, endpoint);
            } else {
                context = contextResolver.resolve(request, handlerMethod, customEndpoint);
            }
            if (context.isEmpty()) {
                throw new IllegalStateException("action endpoint requires module alias: "
                        + handlerMethod.getBeanType().getName() + "#" + handlerMethod.getMethod().getName());
            }
            ActionExecutionContext resolved = context.get();
            registered.ifPresent(value -> {
                request.setAttribute(ENDPOINT_ID_ATTRIBUTE, value.definition().endpointId());
                MDC.put("endpointId", value.definition().endpointId());
            });
            MenuEntryRequestContext.requireModuleAlias(resolved.moduleAlias(), pageEntryParentModuleAlias(handlerMethod));
            putActionLogContext(resolved);
            if (actingRequestResolver != null) {
                Optional<ActingContext> actingContext = actingRequestResolver.resolve(request, resolved);
                if (actingContext.isPresent()) {
                    actingScope = ActingContextHolder.use(actingContext.get());
                    request.setAttribute(ACTING_CONTEXT_SCOPE_ATTRIBUTE, actingScope);
                }
            }
            ActionAuthorizationResult authorization = policyService.authorize(resolved);
            if (moduleTenantScope != null && !isModuleDiscoveryEndpoint(handlerMethod)) {
                moduleTenantScope.requireActiveTenantIfRequired(resolved.moduleAlias());
            }
            if (customEndpoint != null && !customEndpoint.formContext()
                    && customEndpoint.level() == PlatformActionLevel.RECORD
                    && handlerMethod.getBean() instanceof ScopedWeb<?> web
                    && web.service() instanceof DataScopeAbility<?> scoped
                    && (resolved.actionPolicy().requiresDataScope() || scoped.organizationBound())
                    && resolved.moduleAlias().equals(scoped.getModuleAlias())) {
                // A custom record action has no standard CRUD dispatcher to verify its target.
                scoped.requireRecordScope(resolved.actionPolicy(), resolved.recordIds());
            }
            ActionExecutionContext authorized = resolved.withAuthorizationResult(authorization);
            request.setAttribute(ACTION_CONTEXT_SCOPE_ATTRIBUTE, ActionExecutionContextHolder.use(authorized));
            if (handlerMethod.getBean() instanceof CrudWeb<?, ?> && isStaticCrudMutation(authorized)) {
                staticCrudActionLogRecorder.begin(request);
            }
            return true;
        } catch (RuntimeException ex) {
            clearLogContext(request);
            if (actingScope != null) {
                request.removeAttribute(ACTING_CONTEXT_SCOPE_ATTRIBUTE);
                actingScope.close();
            }
            throw ex;
        }
    }

    /**
     * Endpoints outside the module action model are login-only unless they explicitly opt into anonymous
     * access, so an omitted declaration fails closed instead of exposing the handler to anonymous callers.
     */
    private static void requireLoginForUndeclaredEndpoint(HttpServletRequest request, HandlerMethod handlerMethod,
                                                          boolean anonymous) {
        // Error rendering runs without a bound user, so the error controller is exempt only for the container's
        // error dispatch; a direct request to any of its methods still requires login.
        if (anonymous || request.getDispatcherType() == DispatcherType.ERROR
                && ErrorController.class.isAssignableFrom(handlerMethod.getBeanType())) {
            return;
        }
        if (CurrentUserContext.currentUser().isEmpty()) {
            throw new AuthenticationRequiredException("current user context is not available");
        }
    }

    private static String pageEntryParentModuleAlias(HandlerMethod handlerMethod) {
        PlatformPageEntryChild child = handlerMethod.getBeanType().getAnnotation(PlatformPageEntryChild.class);
        return child == null ? null : child.parentModuleAlias();
    }

    private static boolean isModuleDiscoveryEndpoint(HandlerMethod handlerMethod) {
        return WebAnnotationSupport.findMergedMethodAnnotation(handlerMethod.getMethod(), handlerMethod.getBeanType(),
                ModuleDiscoveryEndpoint.class) != null;
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request,
                                @NonNull HttpServletResponse response,
                                @NonNull Object handler,
                                Exception ex) {
        if (handler instanceof HandlerMethod handlerMethod
                && handlerMethod.getBean() instanceof CrudWeb<?, ?>
                && ActionExecutionContextHolder.current().filter(this::isStaticCrudMutation).isPresent()) {
            staticCrudActionLogRecorder.record(request, ActionExecutionContextHolder.current().orElseThrow(), ex);
        }
        closeActionContext(request);
        closeActingContext(request);
        clearLogContext(request);
    }

    @Override
    public void afterConcurrentHandlingStarted(@NonNull HttpServletRequest request,
                                               @NonNull HttpServletResponse response,
                                               @NonNull Object handler) {
        closeActionContext(request);
        closeActingContext(request);
        clearLogContext(request);
    }

    private void closeActionContext(HttpServletRequest request) {
        Object scope = request.getAttribute(ACTION_CONTEXT_SCOPE_ATTRIBUTE);
        request.removeAttribute(ACTION_CONTEXT_SCOPE_ATTRIBUTE);
        if (scope instanceof ActionExecutionContextHolder.Scope contextScope) {
            contextScope.close();
        }
    }

    private void closeActingContext(HttpServletRequest request) {
        Object scope = request.getAttribute(ACTING_CONTEXT_SCOPE_ATTRIBUTE);
        request.removeAttribute(ACTING_CONTEXT_SCOPE_ATTRIBUTE);
        if (scope instanceof ActingContextHolder.Scope actingScope) {
            actingScope.close();
        }
    }

    private void putActionLogContext(ActionExecutionContext context) {
        MDC.put("moduleAlias", context.moduleAlias());
        MDC.put("actionCode", context.actionCode());
    }

    private boolean isStaticCrudMutation(ActionExecutionContext context) {
        return context.platformAction() == net.ximatai.muyun.spring.common.platform.PlatformAction.CREATE
                || context.platformAction() == net.ximatai.muyun.spring.common.platform.PlatformAction.UPDATE
                || context.platformAction() == net.ximatai.muyun.spring.common.platform.PlatformAction.DELETE;
    }

    private void clearLogContext(HttpServletRequest request) {
        request.removeAttribute(ENDPOINT_ID_ATTRIBUTE);
        MDC.remove("endpointId");
        MDC.remove("moduleAlias");
        MDC.remove("actionCode");
    }
}
