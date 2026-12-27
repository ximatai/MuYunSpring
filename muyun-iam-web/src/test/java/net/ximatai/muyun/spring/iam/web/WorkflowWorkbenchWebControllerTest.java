package net.ximatai.muyun.spring.iam.web;

import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.iam.role.TenantAdminImplicitGrantPolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.spring.common.i18n.LanguageCatalog;
import net.ximatai.muyun.spring.common.i18n.LanguageContext;
import net.ximatai.muyun.spring.common.i18n.TextResolver;
import net.ximatai.muyun.spring.common.i18n.TextResources;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.role.RoleActionExecutionPolicyService;
import net.ximatai.muyun.spring.iam.role.RoleService;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.platform.localization.ConfigurationTextSources;
import net.ximatai.muyun.spring.platform.web.ActionEndpointContextResolver;
import net.ximatai.muyun.spring.platform.web.ActionEndpointInterceptor;
import net.ximatai.muyun.spring.platform.web.PlatformPresentationResponseAdvice;
import net.ximatai.muyun.spring.platform.workflow.WorkflowRuntimeReadFacade;
import net.ximatai.muyun.spring.platform.workflow.WorkflowWorkbenchCard;
import net.ximatai.muyun.spring.platform.workflow.WorkflowWorkbenchPage;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import net.ximatai.muyun.spring.web.PlatformWebExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WorkflowWorkbenchWebControllerTest {
    @AfterEach void cleanup() { CurrentUserContext.clear(); TenantContext.clear(); }

    @Test
    void ordinaryTenantMemberQueriesOnlyAuthenticatedParticipationWithoutRoleGrant() throws Exception {
        var runtime = mock(WorkflowRuntimeReadFacade.class);
        var roles = mock(RoleService.class);
        var applications = mock(TenantApplicationService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new WorkflowWorkbenchWebController(runtime))
                .addFilters(new CurrentUserWebFilter(() -> Optional.of(CurrentUser.tenantUser("member", "Member", "tenant-a"))))
                .addInterceptors(new ActionEndpointInterceptor(
                        new RoleActionExecutionPolicyService(roles, applications,
                                mock(TenantAdminImplicitGrantPolicy.class), mock(PlatformModuleActionService.class)),
                        new ActionEndpointContextResolver()))
                .setControllerAdvice(new PlatformWebExceptionHandler()).build();
        mvc.perform(post("/iam.workflow_workbench/query").param("userId", "another-user"))
                .andExpect(status().isOk());
        verify(applications).requireModuleAvailable("tenant-a", "iam.workflow_workbench");
        verify(runtime).todoCards(eq("member"), any(), any());
        verifyNoInteractions(roles);
    }

    @Test
    void paginatedWorkbenchRoutesLocalizeNodeTitlesAndPreservePagingAndBusinessFacts() throws Exception {
        var mapper = new ObjectMapper();
        var card = mapper.convertValue(Map.of("instanceId", "instance-1", "moduleAlias", "sales.order",
                "recordId", "record-1", "workflowVersionId", "version-1", "nodeKey", "approval",
                "nodeTitle", "旧节点"), WorkflowWorkbenchCard.class);
        var nodeTitle = ConfigurationTextSources.workflowNodeTitle("version-1", "approval", "旧节点");
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("languages", LanguageCatalog.load(getClass().getClassLoader(), "zh-CN"));
        beans.registerSingleton("texts", (TextResolver) (source, arguments, tag) -> new TextResources.Resolution(
                "en".equals(tag) && nodeTitle.equals(source) ? "Previous approval" : source.originalText(),
                tag, tag, false, false));
        var presentation = new PlatformPresentationResponseAdvice(mapper,
                beans.getBeanProvider(TextResolver.class), beans.getBeanProvider(LanguageCatalog.class));
        var runtime = mock(WorkflowRuntimeReadFacade.class);
        when(runtime.workbenchPage(eq("todo"), eq("member"), any(PageRequest.class), any(), isNull()))
                .thenAnswer(call -> new WorkflowWorkbenchPage(PageResult.of(List.of(card), 87, call.getArgument(2)),
                        Map.of("sales.order", "销售订单")));
        var mvc = MockMvcBuilders.standaloneSetup(new WorkflowWorkbenchWebController(runtime))
                .addFilters(new CurrentUserWebFilter(() -> Optional.of(CurrentUser.tenantUser("member", "Member", "tenant-a"))))
                .setControllerAdvice(presentation)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper)).build();

        try (var language = LanguageContext.use("en")) {
            for (String path : List.of("/iam.workflow_workbench/todo/page", "/workflow/runtime/workbench/todo/page")) {
                mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"query":{"page":{"pageNum":3,"pageSize":20}}}
                                        """))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.records[0].nodeTitle").value("Previous approval"))
                        .andExpect(jsonPath("$.records[0].nodeTitleText.source.originalText").value("旧节点"))
                        .andExpect(jsonPath("$.records[0].recordId").value("record-1"))
                        .andExpect(jsonPath("$.records[0].instanceId").value("instance-1"))
                        .andExpect(jsonPath("$.total").value(87))
                        .andExpect(jsonPath("$.pageNum").value(3))
                        .andExpect(jsonPath("$.pageSize").value(20))
                        .andExpect(jsonPath("$.pages").value(5))
                        .andExpect(jsonPath("$.totalKnown").value(true))
                        .andExpect(jsonPath("$.navigation.modules['sales.order']").value("销售订单"));
            }
        }
        assertThat(card.nodeTitle()).isEqualTo("旧节点");
    }

    @Test
    void anonymousUserCannotQueryPersonalWorkbench() throws Exception {
        var runtime = mock(WorkflowRuntimeReadFacade.class);
        var mvc = MockMvcBuilders.standaloneSetup(new WorkflowWorkbenchWebController(runtime))
                .addInterceptors(new ActionEndpointInterceptor(new RoleActionExecutionPolicyService(mock(RoleService.class),
                        mock(TenantApplicationService.class), mock(TenantAdminImplicitGrantPolicy.class),
                        mock(PlatformModuleActionService.class)), new ActionEndpointContextResolver()))
                .setControllerAdvice(new PlatformWebExceptionHandler()).build();
        mvc.perform(post("/iam.workflow_workbench/query")).andExpect(status().isUnauthorized());
        verifyNoInteractions(runtime);
    }
}
