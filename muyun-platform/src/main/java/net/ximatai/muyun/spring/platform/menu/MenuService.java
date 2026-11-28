package net.ximatai.muyun.spring.platform.menu;

import java.util.Map;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.spring.ability.AbstractAbilityService;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.MenuVisibilityPolicyService;
import net.ximatai.muyun.spring.ability.BaseDao;
import net.ximatai.muyun.spring.ability.EnableAbility;
import net.ximatai.muyun.spring.ability.PlatformManagedProtectionAbility;
import net.ximatai.muyun.spring.ability.SoftDeleteAbility;
import net.ximatai.muyun.spring.ability.TreeAbility;
import net.ximatai.muyun.spring.ability.action.BusinessExceptions;
import net.ximatai.muyun.spring.ability.initialdata.InitialDataAbility;
import net.ximatai.muyun.spring.ability.initialdata.InitialDataOptions;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import net.ximatai.muyun.spring.platform.module.ModuleEntryType;
import net.ximatai.muyun.spring.platform.module.PlatformModule;
import net.ximatai.muyun.spring.platform.ui.PlatformQueryTemplate;
import net.ximatai.muyun.spring.platform.ui.PlatformQueryTemplateService;
import net.ximatai.muyun.spring.platform.ui.PlatformUiConfig;
import net.ximatai.muyun.spring.platform.ui.PlatformUiConfigService;
import net.ximatai.muyun.spring.platform.ui.PlatformUiSet;
import net.ximatai.muyun.spring.platform.ui.PlatformUiSetService;
import net.ximatai.muyun.spring.platform.ui.PlatformUiSetType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryDescriptors;
import net.ximatai.muyun.spring.ability.reference.ReferencerAbility;

@Service
public class MenuService extends AbstractAbilityService<Menu> implements
        net.ximatai.muyun.spring.platform.localization.RecordTextSourceAbility<Menu>,
        SoftDeleteAbility<Menu>,
        EnableAbility<Menu>,
        TreeAbility<Menu>,
        ReferencerAbility<Menu>,
        PlatformManagedProtectionAbility<Menu>,
        InitialDataAbility<Menu>,
        QueryAbility<Menu> {
    public static final String MODULE_ALIAS = "platform.menu";
    public static final String ADMIN_PLATFORM_GROUP_ID = "platform.menu.group.platform";
    public static final String ADMIN_MODELING_GROUP_ID = "platform.menu.group.config";
    public static final String ADMIN_CONFIG_GROUP_ID = ADMIN_MODELING_GROUP_ID;
    public static final String ADMIN_IDENTITY_GROUP_ID = "platform.menu.group.identity";
    public static final String ADMIN_BUSINESS_SUPPORT_GROUP_ID = "platform.menu.group.business";
    public static final String ADMIN_LOG_MANAGEMENT_GROUP_ID = "platform.menu.group.logs";
    public static final String ADMIN_OPS_GROUP_ID = "platform.menu.group.ops";
    public static final String ADMIN_SETTINGS_GROUP_ID = "platform.menu.group.settings";

    private final MenuSchemeService schemeService;
    private final PlatformModuleService moduleService;
    private final MenuVisibilityPolicyService visibilityPolicyService;
    private final PlatformUiConfigService uiConfigService;
    private final PlatformUiSetService uiSetService;
    private final PlatformQueryTemplateService queryTemplateService;

    public MenuService(BaseDao<Menu, String> menuDao, MenuSchemeService schemeService, PlatformModuleService moduleService) {
        this(menuDao, schemeService, moduleService, Optional.empty(),
                (PlatformUiConfigService) null, null, null);
    }

    public MenuService(BaseDao<Menu, String> menuDao,
                       MenuSchemeService schemeService,
                       PlatformModuleService moduleService,
                       Optional<MenuVisibilityPolicyService> visibilityPolicyService) {
        this(menuDao, schemeService, moduleService, visibilityPolicyService,
                (PlatformUiConfigService) null, null, null);
    }

    @Autowired
    public MenuService(BaseDao<Menu, String> menuDao,
                       MenuSchemeService schemeService,
                       PlatformModuleService moduleService,
                       Optional<MenuVisibilityPolicyService> visibilityPolicyService,
                       ObjectProvider<PlatformUiConfigService> uiConfigServiceProvider,
                       ObjectProvider<PlatformUiSetService> uiSetServiceProvider,
                       ObjectProvider<PlatformQueryTemplateService> queryTemplateServiceProvider) {
        this(menuDao, schemeService, moduleService, visibilityPolicyService,
                uiConfigServiceProvider == null ? null : uiConfigServiceProvider.getIfAvailable(),
                uiSetServiceProvider == null ? null : uiSetServiceProvider.getIfAvailable(),
                queryTemplateServiceProvider == null ? null : queryTemplateServiceProvider.getIfAvailable());
    }

    public MenuService(BaseDao<Menu, String> menuDao,
                       MenuSchemeService schemeService,
                       PlatformModuleService moduleService,
                       Optional<MenuVisibilityPolicyService> visibilityPolicyService,
                       PlatformUiConfigService uiConfigService,
                       PlatformUiSetService uiSetService,
                       PlatformQueryTemplateService queryTemplateService) {
        super(MODULE_ALIAS, Menu.class, menuDao);
        this.schemeService = schemeService;
        this.moduleService = moduleService;
        this.visibilityPolicyService = visibilityPolicyService.orElseGet(MenuVisibilityPolicyService::denyAll);
        this.uiConfigService = uiConfigService;
        this.uiSetService = uiSetService;
        this.queryTemplateService = queryTemplateService;
    }

    @Override
    public QueryDescriptor queryDescriptor() {
        return QueryDescriptors.fromModel(MODULE_ALIAS, Menu.class, java.util.List.of("id", "schemeId", "parentId", "title", "moduleAlias", "route", "externalUrl", "pageMode", "defaultUiConfigId", "defaultQueryTemplateId", "enabled", "sortOrder", "createdAt", "updatedAt"),
                net.ximatai.muyun.database.core.orm.Sort.asc("sortOrder"),
                net.ximatai.muyun.database.core.orm.Sort.asc("title"));
    }

    @Override
    public void beforeInsert(Menu menu) {
        normalizeAndValidate(menu);
    }

    @Override
    public void beforeUpdate(Menu menu) {
        validateImmutableScheme(menu);
        normalizeAndValidate(menu);
    }

    /**
     * Menu targets are a soft platform link: normal writes validate them in
     * {@link #normalizeTarget(Menu)}, while trusted bootstrap data may precede
     * registration of the referenced platform modules.
     */
    @Override
    public void validateReferenceIntegrity(Menu existing, Menu menu) {
        // MenuService owns the stronger entry-type-aware validation in beforeInsert/beforeUpdate.
    }

    @Override
    public InitialDataOptions initialDataOptions() {
        return InitialDataOptions.system("platform.admin-menu-groups", 13);
    }

    @Override
    public List<Menu> initialData() {
        return List.of(
                group(ADMIN_PLATFORM_GROUP_ID, TreeAbility.ROOT_ID, "平台管理", 10),
                group(ADMIN_MODELING_GROUP_ID, ADMIN_PLATFORM_GROUP_ID, "平台建模", 10),
                group(ADMIN_IDENTITY_GROUP_ID, ADMIN_PLATFORM_GROUP_ID, "组织与权限", 20),
                group(ADMIN_BUSINESS_SUPPORT_GROUP_ID, ADMIN_PLATFORM_GROUP_ID, "业务支撑", 30),
                group(ADMIN_LOG_MANAGEMENT_GROUP_ID, ADMIN_PLATFORM_GROUP_ID, "日志管理", 40),
                group(ADMIN_OPS_GROUP_ID, ADMIN_PLATFORM_GROUP_ID, "运行运维", 50),
                group(ADMIN_SETTINGS_GROUP_ID, ADMIN_PLATFORM_GROUP_ID, "平台设置", 60)
        );
    }

    private Menu group(String id, String parentId, String title, int sortOrder) {
        Menu menu = new Menu();
        menu.setId(id);
        menu.setSchemeId(MenuSchemeService.ADMIN_SCHEME_ID);
        menu.setParentId(parentId);
        menu.setTitle(title);
        menu.setEnabled(Boolean.TRUE);
        menu.setSortOrder(sortOrder);
        return menu;
    }

    @Override
    public net.ximatai.muyun.spring.ability.SortPartition<Menu> sortPartition() {
        return net.ximatai.muyun.spring.ability.SortPartitions.of(
                menu -> scopedTreeCriteria(schemeScope(menu.getSchemeId()), menu.getParentId()),
                net.ximatai.muyun.spring.ability.SortPartitions.compose(
                        net.ximatai.muyun.spring.ability.SortPartitions.byFieldsWithMessage(
                                "Menu sort can only move records within the same scheme", "schemeId"),
                        net.ximatai.muyun.spring.ability.SortPartitions.byFieldsWithMessage(
                        "Tree sort can only move records within the same parent", "parentId")));
    }

    @Override
    public List<String> sortPartitionFields() {
        return List.of("schemeId");
    }

    @Override
    public void validateTreeMoveBusinessPartition(Menu moving, Menu targetParent) {
        net.ximatai.muyun.spring.ability.SortPartitions.byFieldsWithMessage(
                "Menu sort can only move records within the same scheme", "schemeId")
                .requireSamePartition(moving, targetParent);
    }

    @Override
    public List<Menu> children(String parentId) {
        if (TreeAbility.ROOT_ID.equals(parentId)) {
            rejectRootChildrenLookup("rootMenus(schemeId)");
        }
        return TreeAbility.super.children(parentId);
    }

    public List<Menu> rootMenus(String schemeId) {
        return children(schemeId, TreeAbility.ROOT_ID);
    }

    public List<Menu> children(String schemeId, String parentId) {
        if (schemeId == null || schemeId.isBlank() || parentId == null || parentId.isBlank()) {
            return List.of();
        }
        if (isSystemScheme(schemeId)) {
            try (TenantContext.Scope ignored = TenantContext.bypassTenantFilter("read system menu scheme")) {
                return TreeAbility.super.children(schemeScope(schemeId), parentId);
            }
        }
        return TreeAbility.super.children(schemeScope(schemeId), parentId);
    }

    /** Module-owned discovery text projected only for already visible menu entries. */
    public String navigationModuleDescription(Menu menu) {
        return navigationEntry(menu).moduleDescription();
    }

    /** Resolves the delivery type of this menu independently of the target module's default entry. */
    public ModuleEntryType navigationEntryType(Menu menu) {
        return navigationEntry(menu).entryType();
    }

    public record NavigationEntry(ModuleEntryType entryType, boolean routeOverride, String moduleDescription) {}

    /** Resolves the delivery facts of a menu after visibility has been established. */
    public NavigationEntry navigationEntry(Menu menu) {
        if (menu == null || !hasText(menu.getModuleAlias())) {
            return new NavigationEntry(null, false, null);
        }
        PlatformModule module = moduleService.resolveVisibleModule(menu.getModuleAlias());
        if (module == null) {
            return new NavigationEntry(null, false, null);
        }
        ModuleEntryType moduleType = moduleEntryType(module);
        boolean routeOverride = moduleType == ModuleEntryType.MODULE && hasText(menu.getRoute());
        return new NavigationEntry(routeOverride ? ModuleEntryType.ROUTE : moduleType, routeOverride, module.getDescription());
    }

    public List<Menu> visibleRootMenus(String schemeId) {
        return visibleChildren(schemeId, TreeAbility.ROOT_ID, new LinkedHashSet<>());
    }

    public List<Menu> currentUserVisibleRootMenus() {
        CurrentUser user = CurrentUserContext.currentUser()
                .orElseThrow(() -> new AuthenticationRequiredException("current user is required"));
        MenuScheme scheme = schemeService.resolveCurrentUserScheme(user);
        return visibleRootMenus(scheme.getId());
    }

    public Menu currentUserVisibleMenu(String menuId) {
        if (menuId == null || menuId.isBlank()) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.menu.menuid-is-required",
                    "menuId is required"));
        }
        CurrentUser user = CurrentUserContext.currentUser()
                .orElseThrow(() -> new AuthenticationRequiredException("current user is required"));
        MenuScheme scheme = schemeService.resolveCurrentUserScheme(user);
        return findVisibleMenu(scheme.getId(), TreeAbility.ROOT_ID, menuId, new LinkedHashSet<>());
    }

    public Menu currentUserVisibleModuleMenu(String moduleAlias) {
        return currentUserVisibleModuleMenu(moduleAlias, false);
    }

    /** Finds a visible entry that can supply standard page configuration. */
    public Menu currentUserVisibleStandardModuleMenu(String moduleAlias) {
        return currentUserVisibleModuleMenu(moduleAlias, true);
    }

    private Menu currentUserVisibleModuleMenu(String moduleAlias, boolean standardOnly) {
        String validAlias = PlatformNameRules.requireModuleAlias(moduleAlias);
        CurrentUser user = CurrentUserContext.currentUser()
                .orElseThrow(() -> new AuthenticationRequiredException("current user is required"));
        MenuScheme scheme = schemeService.resolveCurrentUserScheme(user);
        return findVisibleModuleMenu(scheme.getId(), TreeAbility.ROOT_ID, validAlias, standardOnly, new LinkedHashSet<>());
    }

    public List<Menu> visibleChildren(String schemeId, String parentId) {
        return visibleChildren(schemeId, parentId, new LinkedHashSet<>());
    }

    private List<Menu> visibleChildren(String schemeId, String parentId, Set<String> visiting) {
        return children(schemeId, parentId).stream()
                .filter(menu -> isVisibleMenu(schemeId, menu, visiting))
                .toList();
    }

    private boolean isVisibleMenu(String schemeId, Menu menu, Set<String> visiting) {
        if (menu == null || !Boolean.TRUE.equals(menu.getEnabled())) {
            return false;
        }
        if (!visiting.add(menu.getId())) {
            return false;
        }
        try {
            if (isModuleEntryMenu(menu)) {
                return visibilityPolicyService.canViewModuleMenu(menu.getModuleAlias(), CurrentUserContext.currentUser());
            }
            return !visibleChildren(schemeId, menu.getId(), visiting).isEmpty();
        } finally {
            visiting.remove(menu.getId());
        }
    }

    private Menu findVisibleMenu(String schemeId, String parentId, String targetMenuId, Set<String> visiting) {
        for (Menu menu : visibleChildren(schemeId, parentId, visiting)) {
            if (Objects.equals(menu.getId(), targetMenuId)) {
                return menu;
            }
            Menu found = findVisibleMenu(schemeId, menu.getId(), targetMenuId, visiting);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private Menu findVisibleModuleMenu(String schemeId, String parentId, String moduleAlias,
                                       boolean standardOnly, Set<String> visiting) {
        for (Menu menu : visibleChildren(schemeId, parentId, visiting)) {
            if (Objects.equals(menu.getModuleAlias(), moduleAlias)
                    && (!standardOnly || navigationEntryType(menu) == ModuleEntryType.MODULE)) {
                return menu;
            }
            Menu found = findVisibleModuleMenu(schemeId, menu.getId(), moduleAlias, standardOnly, visiting);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private boolean isModuleEntryMenu(Menu menu) {
        return hasText(menu.getModuleAlias());
    }

    private void normalizeAndValidate(Menu menu) {
        MenuScheme scheme = requireScheme(menu.getSchemeId());
        menu.setTenantId(scheme.getTenantId());
        normalizeTarget(menu);
        validateParentScheme(menu);
    }

    private MenuScheme requireScheme(String schemeId) {
        if (schemeId == null || schemeId.isBlank()) {
            throw BusinessExceptions.warningText("platform.menu.scheme-required", TextReference.code(
                    "platform.rejection.menu.menu-requires-schemeid",
                    "Menu requires schemeId"));
        }
        MenuScheme scheme = schemeService.select(schemeId);
        if (scheme == null) {
            throw BusinessExceptions.warningText("platform.menu.scheme-not-found", TextReference.code(
                    "platform.rejection.menu.menu-requires-existing-scheme",
                    "Menu requires existing scheme: {value1}"), Map.of("value1", String.valueOf(schemeId)));
        }
        return scheme;
    }

    private void normalizeTarget(Menu menu) {
        if (!hasText(menu.getModuleAlias())) {
            menu.setModuleAlias(null);
            requireNoOpenMode(menu);
            requireBlank(menu.getRoute(), TextReference.code(
                    "platform.rejection.menu.container-route-denied",
                    "Container menu cannot have route"));
            requireBlank(menu.getExternalUrl(), TextReference.code(
                    "platform.rejection.menu.container-url-denied",
                    "Container menu cannot have externalUrl"));
            requireBlankEntry(menu, TextReference.code(
                    "platform.rejection.menu.container-entry-denied",
                    "Container menu cannot have low-code entry config"));
            return;
        }
        requireOpenMode(menu);
        PlatformModule module = requireModuleEntry(menu);
        syncModuleEntry(menu, module);
    }

    private void requireOpenMode(Menu menu) {
        if (menu.getOpenMode() == null) {
            throw BusinessExceptions.warningText("platform.menu.open-mode-required", TextReference.code(
                    "platform.rejection.menu.module-entry-menu-requires-openmode",
                    "Module entry menu requires openMode"));
        }
    }

    private void requireNoOpenMode(Menu menu) {
        if (menu.getOpenMode() != null) {
            throw BusinessExceptions.warningText("platform.menu.container-open-mode-denied", TextReference.code(
                    "platform.rejection.menu.container-menu-cannot-have-openmode",
                    "Container menu cannot have openMode"));
        }
    }

    private void normalizeModuleEntry(Menu menu, String moduleAlias) {
        if (menu.getPageMode() == null) {
            menu.setPageMode(MenuPageMode.LIST);
        }
        // References belong to the menu scheme, including system operators editing a tenant scheme.
        try (TenantContext.Scope ignored = TenantContext.use(menu.getTenantId())) {
            validateDefaultUiConfig(menu, moduleAlias);
            validateDefaultQueryTemplate(menu, moduleAlias);
        }
    }

    private PlatformModule requireModuleEntry(Menu menu) {
        String moduleAlias = PlatformNameRules.requireModuleAlias(menu.getModuleAlias());
        PlatformModule module = moduleService.resolveVisibleModule(moduleAlias);
        if (module == null) {
            throw BusinessExceptions.warningText("platform.menu.module-not-found", TextReference.code(
                    "platform.rejection.menu.module-entry-menu-requires-existing-module",
                    "Module entry menu requires existing module: {value1}"), Map.of("value1", String.valueOf(moduleAlias)));
        }
        menu.setModuleAlias(moduleAlias);
        return module;
    }

    private void syncModuleEntry(Menu menu, PlatformModule module) {
        switch (moduleEntryType(module)) {
            case MODULE -> {
                if (hasText(menu.getRoute())) {
                    requireBlank(menu.getExternalUrl(), TextReference.code(
                            "platform.rejection.menu.route-url-denied",
                            "Route menu cannot have externalUrl"));
                    String route = menu.getRoute().trim();
                    if (!isValidRouteOverride(route)) {
                        throw PlatformErrors.badRequestText(TextReference.code(
                                "platform.rejection.menu.route-override-path",
                                "Menu route must be a literal workbench path: {value1}"), Map.of("value1", route));
                    }
                    requireBlankEntryPresentation(menu);
                    menu.setRoute(route);
                    menu.setExternalUrl(null);
                    return;
                }
                menu.setRoute(null);
                menu.setExternalUrl(null);
                normalizeModuleEntry(menu, module.getAlias());
            }
            case ROUTE -> {
                menu.setRoute(module.getEntryRoute());
                menu.setExternalUrl(null);
                clearModulePresentation(menu);
            }
            case LINK -> {
                menu.setRoute(null);
                menu.setExternalUrl(module.getEntryExternalUrl());
                clearModulePresentation(menu);
                menu.setEntryParamsJson(null);
            }
        }
    }

    /** A menu override identifies an exact registered workbench path. */
    public static boolean isValidRouteOverride(String route) {
        return route != null && route.length() <= 256
                && route.matches("(?:/[a-zA-Z0-9_-]+(?:\\.[a-zA-Z0-9_-]+)*)+");
    }

    private ModuleEntryType moduleEntryType(PlatformModule module) {
        return module.getEntryType() == null ? ModuleEntryType.MODULE : module.getEntryType();
    }

    private void requireBlankEntryPresentation(Menu menu) {
        if (menu.getPageMode() != null || hasText(menu.getDefaultUiConfigId()) || hasText(menu.getDefaultQueryTemplateId())) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.menu.route-override-presentation",
                    "Menu route cannot specify standard page mode or default UI/query configuration"));
        }
        clearModulePresentation(menu);
    }

    private void clearModulePresentation(Menu menu) {
        menu.setPageMode(null);
        menu.setDefaultUiConfigId(null);
        menu.setDefaultQueryTemplateId(null);
    }

    private void validateDefaultUiConfig(Menu menu, String moduleAlias) {
        if (menu.getDefaultUiConfigId() == null || menu.getDefaultUiConfigId().isBlank()) {
            menu.setDefaultUiConfigId(null);
            return;
        }
        if (uiConfigService == null || uiSetService == null) {
            return;
        }
        PlatformUiConfig uiConfig = uiConfigService.requireVisibleUiConfig(menu.getDefaultUiConfigId());
        PlatformUiSet uiSet = uiSetService.requireVisibleUiSet(uiConfig.getUiSetId());
        if (!Objects.equals(uiConfig.getTenantId(), uiSet.getTenantId())
                || !Objects.equals(uiSet.getModuleAlias(), moduleAlias)) {
            throw BusinessExceptions.warningText("platform.menu.default-ui-module-mismatch", TextReference.code(
                    "platform.rejection.menu.menu-default-ui-config-must-belong-to-module",
                    "Menu default UI config must belong to module: {value1}"), Map.of("value1", String.valueOf(moduleAlias)));
        }
        if (uiSet.getSetType() != uiSetType(menu.getPageMode())) {
            throw BusinessExceptions.warningText("platform.menu.default-ui-type-mismatch", TextReference.code(
                    "platform.rejection.menu.menu-default-ui-config-type-must-match-page-mode",
                    "Menu default UI config type must match page mode: {value1}"), Map.of("value1", String.valueOf(menu.getPageMode())));
        }
        if (!Boolean.TRUE.equals(uiSet.getEnabled()) || !Boolean.TRUE.equals(uiConfig.getEnabled())) {
            throw BusinessExceptions.warningText("platform.menu.default-ui-disabled", TextReference.code(
                    "platform.rejection.menu.menu-default-ui-config-must-be-enabled",
                    "Menu default UI config must be enabled: {value1}"), Map.of("value1", String.valueOf(menu.getDefaultUiConfigId())));
        }
        if (!Boolean.TRUE.equals(uiConfig.getPublished())) {
            throw BusinessExceptions.warningText("platform.menu.default-ui-unpublished", TextReference.code(
                    "platform.rejection.menu.menu-default-ui-config-must-be-published",
                    "Menu default UI config must be published: {value1}"), Map.of("value1", String.valueOf(menu.getDefaultUiConfigId())));
        }
        menu.setDefaultUiConfigId(uiConfig.getId());
    }

    private void validateDefaultQueryTemplate(Menu menu, String moduleAlias) {
        if (menu.getDefaultQueryTemplateId() == null || menu.getDefaultQueryTemplateId().isBlank()) {
            menu.setDefaultQueryTemplateId(null);
            return;
        }
        if (queryTemplateService == null) {
            return;
        }
        PlatformQueryTemplate template = queryTemplateService.requireVisibleQueryTemplate(menu.getDefaultQueryTemplateId());
        if (!Objects.equals(template.getModuleAlias(), moduleAlias)) {
            throw BusinessExceptions.warningText("platform.menu.default-query-module-mismatch", TextReference.code(
                    "platform.rejection.menu.menu-default-query-template-must-belong-to-module",
                    "Menu default query template must belong to module: {value1}"), Map.of("value1", String.valueOf(moduleAlias)));
        }
        if (!Boolean.TRUE.equals(template.getEnabled())) {
            throw BusinessExceptions.warningText("platform.menu.default-query-disabled", TextReference.code(
                    "platform.rejection.menu.menu-default-query-template-must-be-enabled",
                    "Menu default query template must be enabled: {value1}"), Map.of("value1", String.valueOf(menu.getDefaultQueryTemplateId())));
        }
        if (!Boolean.TRUE.equals(template.getPublished())) {
            throw BusinessExceptions.warningText("platform.menu.default-query-unpublished", TextReference.code(
                    "platform.rejection.menu.menu-default-query-template-must-be-published",
                    "Menu default query template must be published: {value1}"), Map.of("value1", String.valueOf(menu.getDefaultQueryTemplateId())));
        }
        menu.setDefaultQueryTemplateId(template.getId());
    }

    private void validateParentScheme(Menu menu) {
        validateTreePlacementInScopeOrThrow(menu, schemeScope(menu.getSchemeId()),
                () -> PlatformErrors.badRequestText(TextReference.code(
                        "platform.rejection.menu.parent-scope",
                        "Menu parent must belong to the same scheme")));
    }

    private void requireBlank(String value, TextReference source) {
        if (value != null && !value.isBlank()) {
            throw BusinessExceptions.warningText("platform.menu.container-target-denied", source);
        }
    }

    private void requireBlankEntry(Menu menu, TextReference source) {
        if (menu.getPageMode() != null
                || hasText(menu.getDefaultUiConfigId())
                || hasText(menu.getDefaultQueryTemplateId())
                || hasText(menu.getEntryParamsJson())) {
            throw BusinessExceptions.warningText("platform.menu.container-entry-config-denied", source);
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private PlatformUiSetType uiSetType(MenuPageMode pageMode) {
        if (pageMode == MenuPageMode.FORM) {
            return PlatformUiSetType.FORM;
        }
        if (pageMode == MenuPageMode.DETAIL) {
            return PlatformUiSetType.DETAIL;
        }
        return PlatformUiSetType.LIST;
    }

    private void validateImmutableScheme(Menu menu) {
        Menu existing = selectIncludingDeleted(menu.getId());
        rejectChangedText(existing, menu, TextReference.code(
                "platform.rejection.menu.menu-scheme-cannot-be-changed",
                "Menu scheme cannot be changed"), Menu::getSchemeId);
    }

    private Criteria schemeScope(String schemeId) {
        return Criteria.of().eq("schemeId", schemeId);
    }

    private boolean isSystemScheme(String schemeId) {
        try (TenantContext.Scope ignored = TenantContext.bypassTenantFilter("resolve menu scheme scope")) {
            MenuScheme scheme = schemeService.select(schemeId);
            return scheme != null && scheme.getScopeType() == MenuScopeType.SYSTEM;
        }
    }

    @Override
    public java.util.Map<String, net.ximatai.muyun.spring.common.i18n.TextReference> recordTextSources(Menu record) {
        if (record.getTitle() == null || record.getTitle().isBlank()) return java.util.Map.of();
        var source = net.ximatai.muyun.spring.platform.localization.ConfigurationTextSources.menuTitle(record.getId(), record.getTitle());
        return source == null ? java.util.Map.of() : java.util.Map.of("title", source);
    }
}
