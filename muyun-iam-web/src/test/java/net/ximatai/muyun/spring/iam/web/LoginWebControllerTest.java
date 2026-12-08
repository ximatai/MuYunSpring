package net.ximatai.muyun.spring.iam.web;

import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import net.ximatai.muyun.spring.web.PlatformWebExceptionHandler;
import net.ximatai.muyun.spring.common.exception.AuthenticationFailedException;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionAuthorizationResult;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.user.UserSessionService;
import net.ximatai.muyun.spring.iam.user.CurrentUserProfile;
import net.ximatai.muyun.spring.iam.user.CurrentUserProfileService;
import net.ximatai.muyun.spring.iam.tenant.TenantBranding;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.iam.tenant.TenantWorkbenchThemePolicy;
import net.ximatai.muyun.spring.platform.web.ActionEndpointContextResolver;
import net.ximatai.muyun.spring.platform.web.ActionEndpointInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LoginWebControllerTest {
    @AfterEach
    void tearDown() {
        CurrentUserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldExposeCurrentUserContext() throws Exception {
        LoginWebController controller = new LoginWebController(mock(UserSessionService.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .addFilters(new CurrentUserWebFilter(() -> Optional.of(
                        CurrentUser.tenantUser("user-1", "Alice", "tenant-a", "org-1"))))
                .build();

        mvc.perform(get("/iam.auth/context"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("user-1"))
                .andExpect(jsonPath("$.username").value("Alice"))
                .andExpect(jsonPath("$.tenantId").value("tenant-a"))
                .andExpect(jsonPath("$.organizationId").value("org-1"));
    }

    @Test
    void shouldReturnUnauthorizedWhenCurrentUserContextIsMissing() throws Exception {
        LoginWebController controller = new LoginWebController(mock(UserSessionService.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new PlatformWebExceptionHandler())
                .build();

        mvc.perform(get("/iam.auth/context"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.code").value(PlatformErrorCodes.AUTH_REQUIRED))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("current user context is not available"));
    }

    @Test
    void shouldExposeOnlyTheCurrentTenantBrandingToWorkbenchStartup() throws Exception {
        TenantService tenantService = mock(TenantService.class);
        when(tenantService.branding("tenant-a"))
                .thenReturn(new TenantBranding("data:image/png;base64,bGlnaHQ=", "data:image/png;base64,ZGFyaw==",
                        "logoWithTitle", "木云工作台", "租户 A"));
        LoginWebController controller = new LoginWebController(mock(UserSessionService.class), tenantService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .addFilters(new CurrentUserWebFilter(() -> Optional.of(
                        CurrentUser.tenantUser("user-1", "Alice", "tenant-a", "org-1"))))
                .build();

        mvc.perform(get("/iam.auth/tenant-branding"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lightLogo").value("data:image/png;base64,bGlnaHQ="))
                .andExpect(jsonPath("$.darkLogo").value("data:image/png;base64,ZGFyaw=="))
                .andExpect(jsonPath("$.mode").value("logoWithTitle"))
                .andExpect(jsonPath("$.title").value("木云工作台"))
                .andExpect(jsonPath("$.subtitle").value("租户 A"));

        verify(tenantService).branding("tenant-a");
    }

    @Test
    void workbenchThemeUsesAuthenticatedTenantDuringExecutionTenantSwitch() throws Exception {
        TenantService tenantService = mock(TenantService.class);
        when(tenantService.workbenchThemePolicy("tenant-a"))
                .thenReturn(new TenantWorkbenchThemePolicy("dark", List.of("dark"),
                        Map.of("dark", new TenantWorkbenchThemePolicy.Colors("#984011", null, "warm"))));
        var controller = new LoginWebController(mock(UserSessionService.class), tenantService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .addFilters(new CurrentUserWebFilter(() -> Optional.of(
                        CurrentUser.tenantUser("user-1", "Alice", "tenant-a", "org-1"))))
                .build();

        try (var executionTenant = TenantContext.use("tenant-b")) {
            mvc.perform(get("/iam.auth/workbench-theme").param("tenantId", "tenant-b"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.defaultSkinId").value("dark"))
                    .andExpect(jsonPath("$.overrides.dark.primary").value("#984011"))
                    .andExpect(jsonPath("$.overrides.dark.surfaceTone").value("warm"));
        }
        verify(tenantService).workbenchThemePolicy("tenant-a");
    }

    @Test
    void workbenchThemeRequiresAuthentication() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new LoginWebController(mock(UserSessionService.class)))
                .setControllerAdvice(new PlatformWebExceptionHandler())
                .build();
        mvc.perform(get("/iam.auth/workbench-theme")).andExpect(status().isUnauthorized());
    }

    @Test
    void shouldExposeActiveLockedTenantBrandingBeforeAuthentication() throws Exception {
        TenantService tenantService = mock(TenantService.class);
        when(tenantService.loginBranding("tenant-a"))
                .thenReturn(new TenantBranding("data:image/png;base64,bGlnaHQ=", null,
                        "logoWithTitle", "租户 A", "租户专属工作台"));
        LoginWebController controller = new LoginWebController(mock(UserSessionService.class), tenantService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        mvc.perform(get("/iam.auth/login-context").param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("tenant-a"))
                .andExpect(jsonPath("$.branding.lightLogo").value("data:image/png;base64,bGlnaHQ="))
                .andExpect(jsonPath("$.branding.title").value("租户 A"))
                .andExpect(jsonPath("$.branding.subtitle").value("租户专属工作台"))
                .andExpect(jsonPath("$.branding.workbenchThemePolicy").doesNotExist());

        verify(tenantService).loginBranding("tenant-a");
    }

    @Test
    void shouldOfferContributedSignInMethodsOnTheLockedTenantEntry() throws Exception {
        TenantService tenantService = mock(TenantService.class);
        when(tenantService.loginBranding("tenant-a")).thenReturn(TenantBranding.empty());
        net.ximatai.muyun.spring.iam.tenant.TenantLoginMethodContributor contributor = tenantId -> java.util.List.of(
                new net.ximatai.muyun.spring.iam.tenant.TenantLoginMethod("welink", "WeLink", "welink"));
        LoginWebController controller = new LoginWebController(mock(UserSessionService.class), tenantService,
                mock(CurrentUserProfileService.class), java.util.List.of(contributor));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        mvc.perform(get("/iam.auth/login-context").param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalLoginMethods[0].providerId").value("welink"))
                .andExpect(jsonPath("$.externalLoginMethods[0].title").value("WeLink"));
    }

    @Test
    void shouldAuthorizePublicLoginContextThroughThePlatformActionChain() throws Exception {
        TenantService tenantService = mock(TenantService.class);
        when(tenantService.loginBranding("tenant-a")).thenReturn(TenantBranding.empty());
        ActionExecutionPolicyService policyService = mock(ActionExecutionPolicyService.class);
        when(policyService.authorize(any(ActionExecutionContext.class)))
                .thenAnswer(invocation -> ActionAuthorizationResult.allowed(invocation.getArgument(0)));
        LoginWebController controller = new LoginWebController(mock(UserSessionService.class), tenantService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .addInterceptors(new ActionEndpointInterceptor(policyService, new ActionEndpointContextResolver()))
                .build();

        mvc.perform(get("/iam.auth/login-context").param("tenantId", "tenant-a"))
                .andExpect(status().isOk());

        org.mockito.ArgumentCaptor<ActionExecutionContext> context =
                org.mockito.ArgumentCaptor.forClass(ActionExecutionContext.class);
        verify(policyService).authorize(context.capture());
        org.assertj.core.api.Assertions.assertThat(context.getValue()).satisfies(value -> {
            org.assertj.core.api.Assertions.assertThat(value.moduleAlias()).isEqualTo("iam.user");
            org.assertj.core.api.Assertions.assertThat(value.actionCode()).isEqualTo("loginContext");
            org.assertj.core.api.Assertions.assertThat(value.actionPolicy().accessMode().name())
                    .isEqualTo("ANONYMOUS_ALLOWED");
            org.assertj.core.api.Assertions.assertThat(value.actionPolicy().actionAuth()).isFalse();
            org.assertj.core.api.Assertions.assertThat(value.actionPolicy().dataAuth()).isFalse();
        });
    }

    @Test
    void shouldProjectPublicLockFeedbackWithoutChangingAuthenticationStatus() throws Exception {
        UserSessionService service = mock(UserSessionService.class);
        var time = java.time.Instant.parse("2026-11-11T00:00:00Z");
        var feedback = new net.ximatai.muyun.spring.iam.user.LoginFailureFeedback(
                time, time.plusSeconds(60), false, null);
        when(service.login(anyString(), anyString(), anyString(), nullable(String.class), nullable(String.class)))
                .thenThrow(new AuthenticationFailedException("invalid username or password", null,
                        java.util.Map.of("loginFailure", feedback)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new LoginWebController(service))
                .setControllerAdvice(new PlatformWebExceptionHandler()).build();
        mvc.perform(post("/iam.auth/login").contentType(APPLICATION_JSON)
                        .content("""
                                {"tenantId":"tenant-a","username":"alice","password":"secret1"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(PlatformErrorCodes.LOGIN_BAD_CREDENTIALS))
                .andExpect(jsonPath("$.details.loginFailure.serverTime").value("2026-11-11T00:00:00Z"))
                .andExpect(jsonPath("$.details.loginFailure.lockedUntil").value("2026-11-11T00:01:00Z"))
                .andExpect(jsonPath("$.details.loginFailure.lockTriggered").value(false))
                .andExpect(jsonPath("$.details.loginFailure.reasonCode").doesNotExist())
                .andExpect(jsonPath("$.details.loginFailure.userId").doesNotExist());
    }

    @Test
    void shouldReturnUnauthorizedWhenLoginCredentialsAreInvalid() throws Exception {
        UserSessionService userSessionService = mock(UserSessionService.class);
        when(userSessionService.login(anyString(), anyString(), anyString(), nullable(String.class), nullable(String.class)))
                .thenThrow(new AuthenticationFailedException("invalid username or password"));
        LoginWebController controller = new LoginWebController(userSessionService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new PlatformWebExceptionHandler())
                .build();

        mvc.perform(post("/iam.auth/login")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"tenantId":"tenant-a","username":"alice","password":"wrong-password"}
                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.code").value(PlatformErrorCodes.LOGIN_BAD_CREDENTIALS))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("invalid username or password"));
    }

    @Test
    void shouldUseDirectPeerAddressInsteadOfUntrustedForwardedForHeader() throws Exception {
        UserSessionService userSessionService = mock(UserSessionService.class);
        LoginWebController controller = new LoginWebController(userSessionService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        mvc.perform(post("/iam.auth/login")
                        .contentType(APPLICATION_JSON)
                        .header("X-Forwarded-For", "203.0.113.66")
                        .header("User-Agent", "Test Browser")
                        .with(request -> {
                            request.setRemoteAddr("192.0.2.10");
                            return request;
                        })
                        .content("""
                                {"tenantId":"tenant-a","username":"alice","password":"secret1"}
                                """))
                .andExpect(status().isOk());

        verify(userSessionService).login("tenant-a", "alice", "secret1", "192.0.2.10", "Test Browser");
    }

    @Test
    void shouldReturnAuthenticationFailedWithoutLeakingInactiveTenantReason() throws Exception {
        UserSessionService userSessionService = mock(UserSessionService.class);
        when(userSessionService.login(anyString(), anyString(), anyString(), nullable(String.class), nullable(String.class)))
                .thenThrow(new AuthenticationFailedException("invalid username or password",
                        new RuntimeException("Tenant is not active: tenant-a")));
        LoginWebController controller = new LoginWebController(userSessionService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new PlatformWebExceptionHandler())
                .build();

        mvc.perform(post("/iam.auth/login")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"tenantId":"tenant-a","username":"alice","password":"secret1"}
                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.code").value(PlatformErrorCodes.LOGIN_BAD_CREDENTIALS))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("invalid username or password"));
    }

    @Test
    void shouldReturnBadRequestWhenLoginRequestIsMalformed() throws Exception {
        UserSessionService userSessionService = mock(UserSessionService.class);
        LoginWebController controller = new LoginWebController(userSessionService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new PlatformWebExceptionHandler())
                .build();

        mvc.perform(post("/iam.auth/login")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"tenantId":"tenant-a","password":"secret1"}
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.code").value(PlatformErrorCodes.VALIDATION_FAILED))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("登录请求缺少用户名"))
                .andExpect(jsonPath("$.targets[0].fieldName").value("username"));
    }

    @Test
    void shouldChangeOwnPasswordForCurrentUser() throws Exception {
        UserSessionService userSessionService = mock(UserSessionService.class);
        LoginWebController controller = new LoginWebController(userSessionService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .addFilters(new CurrentUserWebFilter(() -> Optional.of(
                        CurrentUser.tenantUser("user-1", "Alice", "tenant-a", "org-1"))))
                .build();

        mvc.perform(post("/iam.auth/changeOwnPassword")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"old-secret","newPassword":"new-secret"}
                """))
                .andExpect(status().isOk());

        verify(userSessionService).changeOwnPassword("user-1", "old-secret", "new-secret");
    }

    @Test
    void shouldExposeCurrentUserProfileWithoutUsingEmployeeCrudPermissions() throws Exception {
        CurrentUserProfileService profileService = mock(CurrentUserProfileService.class);
        when(profileService.currentProfile(org.mockito.ArgumentMatchers.any(CurrentUser.class))).thenReturn(
                new CurrentUserProfile("alice", "Asia/Shanghai", null));
        LoginWebController controller = new LoginWebController(mock(UserSessionService.class), mock(TenantService.class),
                profileService, java.util.List.of());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .addFilters(new CurrentUserWebFilter(() -> Optional.of(
                        CurrentUser.tenantUser("user-1", "alice", "tenant-a"))))
                .build();

        mvc.perform(get("/iam.auth/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("alice"))
                .andExpect(jsonPath("$.employee").doesNotExist());
    }
}
