package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.platform.module.StaticModuleDefinitionRegistrar;

import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;

import net.ximatai.muyun.spring.platform.support.TestMemoryDao;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.ability.TreeAbility;
import net.ximatai.muyun.spring.ability.PlatformManagedMutationContext;
import net.ximatai.muyun.spring.ability.initialdata.InitialDataAbility;
import net.ximatai.muyun.spring.iam.web.DepartmentWebController;
import net.ximatai.muyun.spring.iam.web.EmployeeWebController;
import net.ximatai.muyun.spring.iam.web.OrganizationWebController;
import net.ximatai.muyun.spring.iam.user.LoginLockoutPolicy;
import net.ximatai.muyun.spring.iam.user.PasswordSecurityPolicyResolver;
import net.ximatai.muyun.spring.iam.web.PasswordPolicyRuleWebController;
import net.ximatai.muyun.spring.iam.web.PasswordSecurityPolicyWebController;
import net.ximatai.muyun.spring.iam.web.PositionWebController;
import net.ximatai.muyun.spring.iam.web.TenantWebController;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionAccessMode;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.platform.initialdata.InitialDataConflictException;
import net.ximatai.muyun.spring.platform.initialdata.InitialDataDeclaration;
import net.ximatai.muyun.spring.platform.initialdata.InitialDataExecutor;
import net.ximatai.muyun.spring.platform.menu.Menu;
import net.ximatai.muyun.spring.platform.menu.DefaultTenantMenuProvisioner;
import net.ximatai.muyun.spring.platform.menu.MenuOpenMode;
import net.ximatai.muyun.spring.platform.menu.MenuPageMode;
import net.ximatai.muyun.spring.platform.menu.MenuScheme;
import net.ximatai.muyun.spring.platform.menu.MenuSchemeService;
import net.ximatai.muyun.spring.platform.menu.MenuScopeType;
import net.ximatai.muyun.spring.platform.menu.MenuService;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class PlatformMenuInitialDataDeclarationProviderTest {
    private final TestMemoryDao<MenuScheme> schemeDao = new TestMemoryDao<>();
    private final TestMemoryDao<Menu> menuDao = new TestMemoryDao<>();
    private final TestMemoryDao<PlatformModule> moduleDao = new TestMemoryDao<>();
    private final MenuSchemeService schemeService = new MenuSchemeService(schemeDao);
    private final PlatformModuleService moduleService = new PlatformModuleService(moduleDao, event -> {});
    private final MenuService menuService = new MenuService(
            menuDao,
            schemeService,
            moduleService,
            Optional.of((moduleAlias, currentUser) -> true)
    );

    @AfterEach
    void tearDown() {
        CurrentUserContext.clear();
        TenantContext.clear();
    }

    @Test
    void actionDeclarationContributesMenuAndActionsToTheDomainModule() {
        try (var context = context(StandaloneRouteModule.class, StandaloneRouteActions.class, SecondStandaloneEntry.class)) {
            var definition = new StaticModuleDefinitionScanner(context).scan().getFirst();
            assertThat(definition.moduleAlias()).isEqualTo("platform.standalone_route");
            assertThat(definition.actions()).extracting(action -> action.actionCode())
                    .containsExactlyInAnyOrder("menu", "personalPage");
            var menuAction = definition.actions().stream().filter(action -> action.actionCode().equals("menu"))
                    .findFirst().orElseThrow();
            assertThat(menuAction.executionPolicy().accessMode()).isEqualTo(ActionAccessMode.LOGIN_REQUIRED);
            assertThat(menuAction.actionAuth()).isFalse();
            registerStaticModules(context);
            initializePlatformMenus(context);
            var provider = new PlatformMenuInitialDataDeclarationProvider(menuService, context);
            assertThat(provider.declaredMenuIds()).containsExactlyInAnyOrder(
                    "platform.menu.module.platform.standalone_route", "standalone.secondary");
            for (String menuId : provider.declaredMenuIds()) {
                assertThat(menuService.select(menuId)).satisfies(menu -> {
                    assertThat(menu.getModuleAlias()).isEqualTo("platform.standalone_route");
                    assertThat(menu.getRoute()).isEqualTo("/platform/standalone-route");
                    assertThat(menu.getPageMode()).isNull();
                });
            }
        }
    }

    @Test
    void actionDeclarationRejectsUnknownAndAmbiguousMenuOwners() {
        try (var context = context(StandaloneRouteActions.class)) {
            var menus = new PlatformMenuInitialDataDeclarationProvider(menuService, context);
            assertThatThrownBy(menus::declaredMenuIds)
                    .hasMessageContaining("@PlatformStaticActionDeclaration target module is not scanned: platform.standalone_route");
            assertThatThrownBy(() -> new StaticModuleDefinitionScanner(context).scan())
                    .hasMessageContaining("@PlatformStaticActionDeclaration target module is not scanned");
        }
        try (var context = context(StandaloneRouteActions.class, StandaloneRouteModule.class, AmbiguousRouteModule.class)) {
            var menus = new PlatformMenuInitialDataDeclarationProvider(menuService, context);
            assertThatThrownBy(menus::declaredMenuIds)
                    .hasMessageContaining("Ambiguous @PlatformMenu target module: platform.standalone_route");
        }
    }

    @Test
    void actionDeclarationPreservesDuplicateMenuAndPolicyConflicts() {
        try (var context = context(StandaloneRouteModule.class, StandaloneRouteActions.class, DuplicateStandaloneEntry.class)) {
            var menus = new PlatformMenuInitialDataDeclarationProvider(menuService, context);
            assertThatThrownBy(menus::declaredMenuIds)
                    .hasMessageContaining("Duplicate contributed menu id: platform.menu.module.platform.standalone_route");
        }
        try (var context = context(StandaloneRouteModule.class, StandaloneRouteActions.class, ConflictingStandaloneEntry.class)) {
            assertThatThrownBy(() -> new StaticModuleDefinitionScanner(context).scan())
                    .hasMessageContaining("action conflicts with target module: platform.standalone_route.menu");
        }
    }

    @Test
    void oneCanonicalModuleCanDeclareMultipleNamedEntriesWithoutDuplicateModulesOrActions() {
        try (var context = context(NamedEntriesWeb.class)) {
            var definitions = new StaticModuleDefinitionScanner(context).scan();
            assertThat(definitions).hasSize(1);
            assertThat(definitions.getFirst().actions()).extracting(action -> action.actionCode()).containsExactly("menu");
            registerStaticModules(context);
            initializePlatformMenus(context);
            assertThat(menuService.select("read.current")).satisfies(menu -> {
                assertThat(menu.getModuleAlias()).isEqualTo("platform.named_read");
                assertThat(menu.getEntryParamsJson()).isEqualTo("{\"view\":\"current\"}");
            });
            assertThat(menuService.select("read.history").getEntryParamsJson()).isEqualTo("{\"view\":\"history\"}");
            assertThat(new PlatformMenuInitialDataDeclarationProvider(menuService, context).declaredMenuIds())
                    .containsExactlyInAnyOrder("read.current", "read.history");
        }
    }

    @Test
    void routeEntriesRetainBusinessViewParameters() {
        try (var context = context(NamedRouteEntriesWeb.class)) {
            registerStaticModules(context); initializePlatformMenus(context);
            assertThat(menuService.select("read.route.current")).satisfies(menu -> {
                assertThat(menu.getRoute()).isEqualTo("/platform/read");
                assertThat(menu.getPageMode()).isNull();
                assertThat(menu.getEntryParamsJson()).isEqualTo("{\"view\":\"current\"}");
            });
        }
    }

    @Test
    void oneModuleCanDeclareStandardAndRoutedEntries() {
        try (var context = context(SeparatePresentationsWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);
            assertThat(moduleService.resolveVisibleModule("platform.presentations").getEntryType())
                    .isEqualTo(net.ximatai.muyun.spring.platform.module.ModuleEntryType.MODULE);
            assertThat(menuService.select("read.standard")).satisfies(menu -> {
                assertThat(menu.getRoute()).isNull();
                assertThat(menu.getPageMode()).isEqualTo(MenuPageMode.LIST);
            });
            assertThat(menuService.select("read.board")).satisfies(menu -> {
                assertThat(menu.getModuleAlias()).isEqualTo("platform.presentations");
                assertThat(menu.getRoute()).isEqualTo("/app/read-board");
                assertThat(menu.getPageMode()).isNull();
                assertThat(menuService.navigationEntry(menu).routeOverride()).isTrue();
            });
        }
    }

    @Test
    void rejectsPresentationConfigurationThatTheDeclaredEntryCannotConsume() {
        for (var type : List.of(RouteUiConfigWeb.class, RouteQueryConfigWeb.class, ExternalParamsWeb.class,
                InvalidRouteOverrideWeb.class, NativeRouteOverrideWeb.class)) {
            try (var context = context(type)) {
                var provider = new PlatformMenuInitialDataDeclarationProvider(menuService, context);
                assertThatThrownBy(provider::declarations).isInstanceOf(IllegalStateException.class);
                assertThat(menuDao.query(Criteria.of(), PageRequest.of(1, 20))).isEmpty();
            }
        }
    }

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.standalone_route", title = "Standalone route", route = "/platform/standalone-route")
    static class StandaloneRouteModule {}

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.standalone_route", title = "Ambiguous route")
    static class AmbiguousRouteModule {}

    @PlatformStaticActionDeclaration(module = "platform.standalone_route")
    @PlatformMenu(parent = PlatformMenuGroups.BUSINESS_SUPPORT, accessMode = ActionAccessMode.LOGIN_REQUIRED)
    static class StandaloneRouteActions {
        @CustomActionEndpoint(value = "personalPage", title = "Personal page", level = PlatformActionLevel.LIST,
                accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false)
        public void page() {}
    }

    @PlatformStaticActionDeclaration(module = "platform.standalone_route")
    @PlatformMenu(id = "standalone.secondary", parent = PlatformMenuGroups.BUSINESS_SUPPORT,
            accessMode = ActionAccessMode.LOGIN_REQUIRED)
    static class SecondStandaloneEntry {}

    @PlatformStaticActionDeclaration(module = "platform.standalone_route")
    @PlatformMenu(parent = PlatformMenuGroups.BUSINESS_SUPPORT, accessMode = ActionAccessMode.LOGIN_REQUIRED)
    static class DuplicateStandaloneEntry {}

    @PlatformStaticActionDeclaration(module = "platform.standalone_route")
    @PlatformMenu(id = "standalone.restricted", parent = PlatformMenuGroups.BUSINESS_SUPPORT)
    static class ConflictingStandaloneEntry {}

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.route_ui", title = "Invalid route", route = "/platform/read")
    @PlatformMenu(parent = PlatformMenuGroups.MODELING, defaultUiConfigId = "unused-ui")
    static class RouteUiConfigWeb {}

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.route_query", title = "Invalid route", route = "/platform/read")
    @PlatformMenu(parent = PlatformMenuGroups.MODELING, defaultQueryTemplateId = "unused-query")
    static class RouteQueryConfigWeb {}

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.external_params", title = "Invalid external", externalUrl = "https://example.com")
    @PlatformMenu(parent = PlatformMenuGroups.MODELING, entryParamsJson = "{\"view\":\"current\"}")
    static class ExternalParamsWeb {}

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.named_read", title = "Read views")
    @PlatformMenu(id = "read.current", parent = PlatformMenuGroups.MODELING, title = "Current", entryParamsJson = "{\"view\":\"current\"}")
    @PlatformMenu(id = "read.history", parent = PlatformMenuGroups.MODELING, title = "History", entryParamsJson = "{\"view\":\"history\"}")
    static class NamedEntriesWeb {}

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.named_route", title = "Read views", route = "/platform/read")
    @PlatformMenu(id = "read.route.current", parent = PlatformMenuGroups.MODELING, entryParamsJson = "{\"view\":\"current\"}")
    static class NamedRouteEntriesWeb {}

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.presentations", title = "Read views")
    @PlatformMenu(id = "read.standard", parent = PlatformMenuGroups.MODELING)
    @PlatformMenu(id = "read.board", parent = PlatformMenuGroups.MODELING, route = "/app/read-board")
    static class SeparatePresentationsWeb {}

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.invalid_override", title = "Invalid route")
    @PlatformMenu(parent = PlatformMenuGroups.MODELING, route = "/app/read?menu=other")
    static class InvalidRouteOverrideWeb {}

    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.native_route", title = "Native route", route = "/app/native")
    @PlatformMenu(parent = PlatformMenuGroups.MODELING, route = "/app/custom")
    static class NativeRouteOverrideWeb {}

    @Test
    void shouldRegisterPlatformAdminSchemeGroupsAndModuleMenus() {
        try (GenericApplicationContext context = context(PlatformModuleWeb.class, IamRoleWeb.class, HiddenModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            MenuScheme scheme = schemeService.select(MenuSchemeService.ADMIN_SCHEME_ID);
            assertThat(scheme).satisfies(value -> {
                assertThat(value.getAlias()).isEqualTo(MenuSchemeService.ADMIN_SCHEME_ALIAS);
                assertThat(value.getScopeType()).isEqualTo(MenuScopeType.SYSTEM);
                assertThat(value.getOrganizationId()).isNull();
                assertThat(value.getTitle()).isEqualTo("平台超管");
            });
            assertThat(menuService.rootMenus(scheme.getId()))
                    .extracting(Menu::getId)
                    .containsExactly(PlatformMenuGroups.PLATFORM);
            assertThat(menuService.children(scheme.getId(), PlatformMenuGroups.PLATFORM))
                    .extracting(Menu::getId)
                    .containsExactly(
                            PlatformMenuGroups.MODELING,
                            PlatformMenuGroups.IDENTITY,
                            PlatformMenuGroups.BUSINESS_SUPPORT,
                            PlatformMenuGroups.LOG_MANAGEMENT,
                            PlatformMenuGroups.OPS,
                            PlatformMenuGroups.SETTINGS
                    );
            assertThat(menuService.children(scheme.getId(), PlatformMenuGroups.PLATFORM))
                    .extracting(Menu::getId)
                    .allSatisfy(id -> assertThat(id.length()).isLessThanOrEqualTo(PlatformAbilityFields.TREE_PARENT_LENGTH));
            assertThat(menuService.children(scheme.getId(), PlatformMenuGroups.MODELING))
                    .extracting(Menu::getModuleAlias)
                    .containsExactly("platform.module");
            Menu platformModuleMenu = moduleMenu("platform.module");
            assertThat(platformModuleMenu.getId())
                    .isEqualTo("platform.menu.module.platform.module");
            assertThat(platformModuleMenu).satisfies(menu -> {
                assertThat(menu.getSystemManaged()).isTrue();
                assertThat(menu.getOpenMode()).isEqualTo(MenuOpenMode.TAB);
                assertThat(menu.getModuleAlias()).isEqualTo("platform.module");
                assertThat(menu.getRoute()).isNull();
                assertThat(menu.getPageMode()).isEqualTo(MenuPageMode.LIST);
                assertThat(menu.getTitle()).isEqualTo("模块管理");
                assertThat(menu.getSortOrder()).isEqualTo(20);
            });
            assertThat(menuService.children(scheme.getId(), PlatformMenuGroups.IDENTITY))
                    .extracting(Menu::getModuleAlias)
                    .containsExactly("iam.role");
            assertThat(moduleMenu("platform.hidden")).isNull();
        }
    }

    @Test
    void shouldCopyRealDeclaredMenuPathsWithoutCopyingManualSystemEntries() {
        try (GenericApplicationContext context = context(PlatformModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);
            Menu manual = menu("manual-system-entry", MenuSchemeService.ADMIN_SCHEME_ID,
                    PlatformMenuGroups.MODELING);
            manual.setTitle("人工入口");
            manual.setModuleAlias("platform.module");
            manual.setOpenMode(MenuOpenMode.TAB);
            menuService.insert(manual);
            new PlatformMenuContributionReconciliationTask(menuService,
                    new PlatformMenuInitialDataDeclarationProvider(menuService, context)).run();

            new DefaultTenantMenuProvisioner(schemeService, menuService).afterTenantCreated("demo");

            try (TenantContext.Scope ignored = TenantContext.use("demo")) {
                String schemeId = DefaultTenantMenuProvisioner.tenantAdminSchemeId("demo");
                assertThat(menuService.list(Criteria.of().eq("schemeId", schemeId)))
                        .hasSize(3)
                        .allSatisfy(menu -> assertThat(menu.getEnabled()).isTrue())
                        .extracting(Menu::getTitle).doesNotContain("人工入口");
                assertThat(menuService.list(Criteria.of().eq("schemeId", schemeId)
                        .eq("moduleAlias", "platform.module"))).hasSize(1);
            }
        }
    }

    @Test
    void shouldDisableSystemManagedMenuWhoseCodeContributionWasRemoved() {
        try (GenericApplicationContext context = context(PlatformModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);
            Menu stale = new Menu();
            stale.setId("platform.menu.module.retired");
            stale.setSchemeId(MenuSchemeService.ADMIN_SCHEME_ID);
            stale.setParentId(PlatformMenuGroups.MODELING);
            stale.setTitle("已撤销模块");
            stale.setEnabled(Boolean.TRUE);
            stale.setSystemManaged(Boolean.TRUE);
            PlatformManagedMutationContext.runAsPlatformManaged(() -> menuService.insert(stale));

            new PlatformMenuContributionReconciliationTask(
                    menuService, new PlatformMenuInitialDataDeclarationProvider(menuService, context)).run();

            assertThat(menuService.select(stale.getId()).getEnabled()).isFalse();
            assertThat(moduleMenu("platform.module").getEnabled()).isTrue();
        }
    }

    @Test
    void shouldRenameTheDefaultCodeMenuAndPreserveAnOperatorTitle() {
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            context.registerBean(net.ximatai.muyun.spring.platform.web.code.CodeRuleWebController.class,
                    () -> new net.ximatai.muyun.spring.platform.web.code.CodeRuleWebController(null, null, null));
            context.refresh();
            registerStaticModules(context);
            initializePlatformMenus(context);
            Menu code = moduleMenu("platform.code_rule");
            assertThat(code.getTitle()).isEqualTo("业务编码");
            assertThat(code.getRoute()).isEqualTo("/platform/code-rule");
            var task = new PlatformMenuContributionReconciliationTask(menuService,
                    new PlatformMenuInitialDataDeclarationProvider(menuService, context));
            PlatformManagedMutationContext.runAsPlatformManaged(() -> {
                code.setTitle("编码规则"); menuService.update(code);
            });
            task.run();
            assertThat(code.getTitle()).isEqualTo("业务编码");
            PlatformManagedMutationContext.runAsPlatformManaged(() -> {
                code.setTitle("单据编号设置"); menuService.update(code);
            });
            task.run();
            assertThat(code.getTitle()).isEqualTo("单据编号设置");
        }
    }

    @Test
    void shouldMigrateLegacyBusinessLogTitlesWithoutOverwritingCustomizedTitles() {
        try (GenericApplicationContext context = context(
                LegacyLoginLogWeb.class, LegacyBusinessActivityLogWeb.class, LegacyRequestErrorLogWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            Menu login = moduleMenu("iam.login_audit_log");
            Menu activity = moduleMenu("platform.business_activity_log");
            Menu error = moduleMenu("platform.request_error_log");
            Menu legacyGroup = menu("platform.menu.group.security", MenuSchemeService.ADMIN_SCHEME_ID,
                    PlatformMenuGroups.PLATFORM);
            legacyGroup.setTitle("安全与审计");
            Menu preservedEntry = menu("platform.menu.module.legacy-security", MenuSchemeService.ADMIN_SCHEME_ID,
                    legacyGroup.getId());
            preservedEntry.setTitle("保留入口");
            PlatformManagedMutationContext.runAsPlatformManaged(() -> {
                menuService.insert(legacyGroup);
                menuService.insert(preservedEntry);
                login.setTitle("登录审计");
                menuService.update(login);
                activity.setTitle("业务活动日志");
                menuService.update(activity);
                error.setTitle("自定义异常记录");
                menuService.update(error);
            });

            new PlatformMenuContributionReconciliationTask(
                    menuService, new PlatformMenuInitialDataDeclarationProvider(menuService, context)).run();

            assertThat(login.getTitle()).isEqualTo("登录日志");
            assertThat(activity.getTitle()).isEqualTo("操作日志");
            assertThat(error.getTitle()).isEqualTo("自定义异常记录");
            assertThat(menuService.select(legacyGroup.getId())).isNull();
            assertThat(menuService.select(preservedEntry.getId()).getParentId())
                    .isEqualTo(PlatformMenuGroups.SETTINGS);
        }
    }

    @Test
    void shouldRetireTheStandaloneMetadataManagementMenu() {
        try (GenericApplicationContext context = context(MetadataWebController.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);
            Menu retiredMenu = new Menu();
            retiredMenu.setId("platform.menu.module.platform.metadata");
            retiredMenu.setSchemeId(MenuSchemeService.ADMIN_SCHEME_ID);
            retiredMenu.setParentId(PlatformMenuGroups.MODELING);
            retiredMenu.setModuleAlias("platform.metadata");
            retiredMenu.setTitle("元数据管理");
            retiredMenu.setOpenMode(MenuOpenMode.TAB);
            retiredMenu.setPageMode(MenuPageMode.LIST);
            retiredMenu.setEnabled(Boolean.TRUE);
            retiredMenu.setSystemManaged(Boolean.TRUE);
            PlatformManagedMutationContext.runAsPlatformManaged(() -> menuService.insert(retiredMenu));

            PlatformMenuInitialDataDeclarationProvider provider =
                    new PlatformMenuInitialDataDeclarationProvider(menuService, context);
            new PlatformMenuContributionReconciliationTask(menuService, provider).run();

            assertThat(provider.declaredMenuIds())
                    .doesNotContain("platform.menu.module.platform.metadata");
            assertThat(menuService.select(retiredMenu.getId()).getEnabled()).isFalse();
        }
    }

    @Test
    void shouldRegisterLogManagementAndUnifiedPasswordSecurityAsPlatformSecondaryMenus() {
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            context.registerBean(PasswordSecurityPolicyWebController.class,
                    () -> new PasswordSecurityPolicyWebController(
                            mock(PasswordSecurityPolicyResolver.class),
                            mock(net.ximatai.muyun.spring.iam.user.PasswordSecurityWorkspaceService.class),
                            mock(net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService.class),
                            mock(ActionEndpointContextResolver.class)));
            context.refresh();
            registerStaticModules(context);
            initializePlatformMenus(context);

            assertThat(menuService.select("platform.menu.group.security")).isNull();
            assertThat(menuService.select(PlatformMenuGroups.LOG_MANAGEMENT)).satisfies(menu -> {
                assertThat(menu.getTitle()).isEqualTo("日志管理");
                assertThat(menu.getParentId()).isEqualTo(PlatformMenuGroups.PLATFORM);
            });
            assertThat(moduleMenu("iam.password_security_policy")).satisfies(menu -> {
                assertThat(menu.getTitle()).isEqualTo("密码安全");
                assertThat(menu.getParentId()).isEqualTo(PlatformMenuGroups.SETTINGS);
                assertThat(menu.getRoute()).isNull();
                assertThat(menu.getPageMode()).isEqualTo(MenuPageMode.LIST);
            });
        }
    }

    @Test
    void shouldUsePlatformMenuAnnotationOpenMode() {
        try (GenericApplicationContext context = context(WindowModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            assertThat(moduleMenu("platform.window")).satisfies(menu -> {
                assertThat(menu.getOpenMode()).isEqualTo(MenuOpenMode.WINDOW);
            });
        }
    }

    @Test
    void shouldRegisterRouteMenuWhenStaticModuleDeclaresRoute() {
        try (GenericApplicationContext context = context(RouteModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            assertThat(moduleMenu("platform.route")).satisfies(menu -> {
                assertThat(menu.getOpenMode()).isEqualTo(MenuOpenMode.TAB);
                assertThat(menu.getModuleAlias()).isEqualTo("platform.route");
                assertThat(menu.getRoute()).isEqualTo("/platform/routes");
                assertThat(menu.getPageMode()).isNull();
            });
        }
    }

    @Test
    void shouldRegisterOrganizationMenuAsStandardModuleEntry() {
        try (GenericApplicationContext context = context(OrganizationWebController.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            assertThat(moduleMenu("iam.organization")).satisfies(menu -> {
                assertThat(menu.getOpenMode()).isEqualTo(MenuOpenMode.TAB);
                assertThat(menu.getModuleAlias()).isEqualTo("iam.organization");
                assertThat(menu.getRoute()).isNull();
                assertThat(menu.getPageMode()).isEqualTo(MenuPageMode.LIST);
            });
        }
    }

    @Test
    void shouldRegisterTenantMenuAsStandardModuleEntry() {
        try (GenericApplicationContext context = context(TenantWebController.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            assertThat(moduleMenu("iam.tenant")).satisfies(menu -> {
                assertThat(menu.getOpenMode()).isEqualTo(MenuOpenMode.TAB);
                assertThat(menu.getModuleAlias()).isEqualTo("iam.tenant");
                assertThat(menu.getRoute()).isNull();
                assertThat(menu.getExternalUrl()).isNull();
                assertThat(menu.getPageMode()).isEqualTo(MenuPageMode.LIST);
            });
        }
    }

    @Test
    void shouldRegisterFieldUiControlMenuAsStandardModuleEntry() {
        PlatformStaticModule module = FieldUiControlWebController.class
                .getAnnotation(PlatformStaticModule.class);

        assertThat(module).isNotNull();
        assertThat(module.alias()).isEqualTo("platform.field_ui_control");
        assertThat(module.route()).isBlank();
        assertThat(module.externalUrl()).isBlank();
    }

    @Test
    void shouldKeepModuleMenuUnchangedWhenReinitializing() {
        try (GenericApplicationContext context = context(PlatformModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);
            Menu existing = moduleMenu("platform.module");
            Integer version = existing.getVersion();

            initializePlatformMenus(context);

            assertThat(moduleMenu("platform.module")).satisfies(menu -> {
                assertThat(menu.getPageMode()).isEqualTo(MenuPageMode.LIST);
                assertThat(menu.getVersion()).isEqualTo(version);
            });
        }
    }

    @Test
    void shouldPreserveOperatorFieldsWhenRegisteredMenusExist() {
        try (GenericApplicationContext context = context(PlatformModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            Menu existing = moduleMenu("platform.module");
            existing.setTitle("旧标题");
            existing.setSortOrder(999);
            menuService.update(existing);

            initializePlatformMenus(context);

            assertThat(menuService.rootMenus(MenuSchemeService.ADMIN_SCHEME_ID)).hasSize(1);
            assertThat(menuService.children(MenuSchemeService.ADMIN_SCHEME_ID, PlatformMenuGroups.PLATFORM))
                    .hasSize(6);
            assertThat(menuService.children(MenuSchemeService.ADMIN_SCHEME_ID, PlatformMenuGroups.MODELING))
                    .singleElement()
                    .satisfies(menu -> {
                        assertThat(menu.getTitle()).isEqualTo("旧标题");
                        assertThat(menu.getSortOrder()).isEqualTo(999);
                    });
        }
    }

    @Test
    void shouldRepairManagedMenuStructureDrift() {
        try (GenericApplicationContext context = context(PlatformModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            Menu group = menuDao.findById(PlatformMenuGroups.MODELING);
            group.setParentId("wrong-parent");
            group.setOpenMode(MenuOpenMode.TAB);
            group.setRoute("/wrong");
            Menu moduleMenu = moduleMenu("platform.module");
            moduleMenu.setOpenMode(MenuOpenMode.TAB);
            moduleMenu.setExternalUrl("https://example.com");

            initializePlatformMenus(context);

            assertThat(menuService.select(PlatformMenuGroups.MODELING)).satisfies(repaired -> {
                assertThat(repaired.getSchemeId()).isEqualTo(MenuSchemeService.ADMIN_SCHEME_ID);
                assertThat(repaired.getParentId()).isEqualTo(PlatformMenuGroups.PLATFORM);
                assertThat(repaired.getOpenMode()).isNull();
                assertThat(repaired.getRoute()).isNull();
            });
            assertThat(moduleMenu("platform.module")).satisfies(repaired -> {
                assertThat(repaired.getSchemeId()).isEqualTo(MenuSchemeService.ADMIN_SCHEME_ID);
                assertThat(repaired.getParentId()).isEqualTo(PlatformMenuGroups.MODELING);
                assertThat(repaired.getOpenMode()).isEqualTo(MenuOpenMode.TAB);
                assertThat(repaired.getModuleAlias()).isEqualTo("platform.module");
                assertThat(repaired.getExternalUrl()).isNull();
            });
        }
    }

    @Test
    void shouldRejectManagedMenuSchemeDrift() {
        try (GenericApplicationContext context = context(PlatformModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            Menu moduleMenu = moduleMenu("platform.module");
            moduleMenu.setSchemeId("wrong-scheme");

            assertThatThrownBy(() -> initializePlatformMenus(context))
                    .isInstanceOf(InitialDataConflictException.class)
                    .hasMessageContaining(moduleMenu.getId() + ".schemeId");
        }
    }

    @Test
    void shouldRejectSoftDeletedManagedMenu() {
        try (GenericApplicationContext context = context(PlatformModuleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            Menu moduleMenu = moduleMenu("platform.module");
            moduleMenu.setDeleted(Boolean.TRUE);

            assertThatThrownBy(() -> initializePlatformMenus(context))
                    .isInstanceOf(InitialDataConflictException.class)
                    .hasMessageContaining("soft-deleted: " + moduleMenu.getId());
        }
    }

    @Test
    void shouldExposeRegisteredPlatformAdminMenusToSystemUser() {
        try (GenericApplicationContext context = context(PlatformModuleWeb.class, IamRoleWeb.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            try (CurrentUserContext.Scope ignored = CurrentUserContext.use(
                    CurrentUser.systemUser("system-user", "System"))) {
                List<Menu> roots = menuService.currentUserVisibleRootMenus();

                assertThat(roots).extracting(Menu::getId)
                        .containsExactly(PlatformMenuGroups.PLATFORM);
            }
        }
    }

    @Test
    void shouldDeclareMenusForCoreAdministrationEntryPoints() {
        assertMenu(ApplicationWebController.class, PlatformMenuGroups.MODELING, "应用管理", 10);
        assertMenu(MenuManagementWebController.class, PlatformMenuGroups.SETTINGS, "菜单管理", 10);
        assertMenu(OrganizationWebController.class, PlatformMenuGroups.IDENTITY, "", 20);
        assertMenu(DepartmentWebController.class, PlatformMenuGroups.IDENTITY, "部门管理", 30);
        assertMenu(PositionWebController.class, PlatformMenuGroups.IDENTITY, "岗位管理", 40);
        assertMenu(EmployeeWebController.class, PlatformMenuGroups.IDENTITY, "职员管理", 50);
    }

    @Test
    void shouldDeclareThreeRouteMenusForAdministrativeLogging() {
        assertRouteMenu(BusinessActivityLogWebController.class, "platform.business_activity_log",
                PlatformMenuGroups.LOG_MANAGEMENT, "操作日志", 20, "/platform/logs/activity");
        assertRouteMenu(RequestErrorLogWebController.class, "platform.request_error_log",
                PlatformMenuGroups.LOG_MANAGEMENT, "异常日志", 30, "/platform/logs/errors");
        assertRouteMenu(net.ximatai.muyun.spring.iam.web.LoginAuditLogWebController.class, "iam.login_audit_log",
                PlatformMenuGroups.LOG_MANAGEMENT, "登录日志", 10, "/iam/logs/login");
    }

    @Test
    void shouldDeclareTheCanonicalPositionMenuIdentity() {
        try (GenericApplicationContext context = context(PositionWebController.class)) {
            PlatformMenuInitialDataDeclarationProvider provider =
                    new PlatformMenuInitialDataDeclarationProvider(menuService, context);

            assertThat(provider.declaredMenuIds()).contains("platform.menu.module.iam.position")
                    .doesNotContain("platform.menu.module.iam.position_category");
        }
    }

    @Test
    void shouldRejectPlatformMenuWithoutStaticModule() {
        try (GenericApplicationContext context = context(InvalidMenuWeb.class)) {
            assertThatThrownBy(() -> initializePlatformMenus(context))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("@PlatformMenu requires @PlatformStaticModule");
        }
    }

    @Test
    void shouldDelayMenuDeclarationExistingLookupUntilExecution() {
        MenuScheme scheme = new MenuScheme();
        scheme.setId(MenuSchemeService.ADMIN_SCHEME_ID);
        scheme.setAlias(MenuSchemeService.ADMIN_SCHEME_ALIAS);
        scheme.setScopeType(MenuScopeType.SYSTEM);
        schemeDao.insert(scheme);
        Menu platform = menu(
                PlatformMenuGroups.PLATFORM,
                MenuSchemeService.ADMIN_SCHEME_ID,
                TreeAbility.ROOT_ID
        );
        menuDao.insert(platform);
        Menu parent = menu(
                PlatformMenuGroups.MODELING,
                MenuSchemeService.ADMIN_SCHEME_ID,
                PlatformMenuGroups.PLATFORM
        );
        menuDao.insert(parent);
        PlatformModule module = new PlatformModule();
        module.setAlias("platform.module");
        module.setApplicationAlias("platform");
        module.setTitle("平台模块");
        moduleDao.insert(module);
        Menu existing = menu(
                "platform.menu.module.platform.module",
                MenuSchemeService.ADMIN_SCHEME_ID,
                PlatformMenuGroups.MODELING
        );
        existing.setModuleAlias("old.module");
        menuDao.insert(existing);
        Menu desired = menu(
                "platform.menu.module.platform.module",
                MenuSchemeService.ADMIN_SCHEME_ID,
                PlatformMenuGroups.MODELING
        );
        desired.setModuleAlias("platform.module");
        desired.setOpenMode(MenuOpenMode.TAB);

        InitialDataDeclaration<Menu> declaration = InitialDataDeclaration.reconcileManaged(menuService, desired);

        assertThat(existing.getModuleAlias()).isEqualTo("old.module");

        new InitialDataExecutor(List.of(), List.of(() -> List.of(declaration))).initializeAll();

        assertThat(existing.getModuleAlias()).isEqualTo("platform.module");
    }

    @Test
    void shouldKeepPasswordComplexityRulesWithoutStandaloneMenu() {
        try (GenericApplicationContext context = context(PasswordPolicyRuleWebController.class)) {
            registerStaticModules(context);
            initializePlatformMenus(context);

            assertThat(moduleMenu("iam.password_policy_rule")).isNull();
        }
    }

    private void initializePlatformMenus(GenericApplicationContext context) {
        new InitialDataExecutor(List.<InitialDataAbility<?>>of(schemeService, menuService), List.of(
                new PlatformMenuInitialDataDeclarationProvider(menuService, context)
        )).initializeAll();
    }

    private void registerStaticModules(GenericApplicationContext context) {
        new StaticModuleDefinitionRegistrar(
                moduleService,
                mock(PlatformModuleActionService.class),
                new StaticModuleDefinitionScanner(context).scan(),
                List.of()
        ).registerAll();
    }

    @SafeVarargs
    private GenericApplicationContext context(Class<?>... beanClasses) {
        GenericApplicationContext context = new GenericApplicationContext();
        for (Class<?> beanClass : beanClasses) {
            context.registerBean(beanClass);
        }
        context.refresh();
        return context;
    }

    private Menu menu(String id, String schemeId, String parentId) {
        Menu menu = new Menu();
        menu.setId(id);
        menu.setSchemeId(schemeId);
        menu.setParentId(parentId);
        menu.setTitle("模块管理");
        menu.setEnabled(Boolean.TRUE);
        menu.setSortOrder(20);
        return menu;
    }

    private Menu moduleMenu(String moduleAlias) {
        return menuDao.query(Criteria.of().eq("moduleAlias", moduleAlias), PageRequest.of(1, 1))
                .stream()
                .findFirst()
                .orElse(null);
    }

    private void assertMenu(Class<?> controllerType, String parent, String title, int order) {
        PlatformMenu menu = controllerType.getAnnotation(PlatformMenu.class);
        assertThat(menu).isNotNull();
        assertThat(menu.parent()).isEqualTo(parent);
        assertThat(menu.title()).isEqualTo(title);
        assertThat(menu.order()).isEqualTo(order);
    }

    private void assertRouteMenu(Class<?> controllerType, String moduleAlias, String parent, String title,
                                 int order, String route) {
        assertMenu(controllerType, parent, title, order);
        PlatformStaticModule module = controllerType.getAnnotation(PlatformStaticModule.class);
        assertThat(module).isNotNull();
        assertThat(module.alias()).isEqualTo(moduleAlias);
        assertThat(module.route()).isEqualTo(route);
    }

    @RestController
    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class, alias = "platform.module", title = "平台模块")
    @PlatformMenu(parent = PlatformMenuGroups.MODELING, title = "模块管理", order = 20)
    @RequestMapping("/platform.module")
    static class PlatformModuleWeb {
    }

    @RestController
    @PlatformStaticModule(application = net.ximatai.muyun.spring.iam.application.IamApplication.class, alias = "iam.role", title = "角色管理")
    @PlatformMenu(parent = PlatformMenuGroups.IDENTITY, order = 10)
    @RequestMapping("/iam.role")
    static class IamRoleWeb {
    }

    @RestController
    @PlatformStaticModule(application = net.ximatai.muyun.spring.iam.application.IamApplication.class,
            alias = "iam.login_audit_log", title = "登录日志", route = "/iam/logs/login")
    @PlatformMenu(parent = PlatformMenuGroups.LOG_MANAGEMENT, title = "登录日志", order = 10)
    static class LegacyLoginLogWeb {
    }

    @RestController
    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.business_activity_log", title = "操作日志", route = "/platform/logs/activity")
    @PlatformMenu(parent = PlatformMenuGroups.LOG_MANAGEMENT, title = "操作日志", order = 20)
    static class LegacyBusinessActivityLogWeb {
    }

    @RestController
    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class,
            alias = "platform.request_error_log", title = "异常日志", route = "/platform/logs/errors")
    @PlatformMenu(parent = PlatformMenuGroups.LOG_MANAGEMENT, title = "异常日志", order = 30)
    static class LegacyRequestErrorLogWeb {
    }

    @RestController
    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class, alias = "platform.hidden", title = "隐藏模块")
    @RequestMapping("/platform.hidden")
    static class HiddenModuleWeb {
    }

    @RestController
    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class, alias = "platform.window", title = "窗口模块")
    @PlatformMenu(parent = PlatformMenuGroups.MODELING, openMode = MenuOpenMode.WINDOW)
    @RequestMapping("/platform.window")
    static class WindowModuleWeb {
    }

    @RestController
    @PlatformStaticModule(application = net.ximatai.muyun.spring.platform.application.PlatformApplication.class, alias = "platform.route", title = "路由模块",
            route = "/platform/routes")
    @PlatformMenu(parent = PlatformMenuGroups.MODELING)
    @RequestMapping("/platform.route")
    static class RouteModuleWeb {
    }

    @RestController
    @PlatformMenu(parent = PlatformMenuGroups.MODELING)
    static class InvalidMenuWeb {
    }
}
