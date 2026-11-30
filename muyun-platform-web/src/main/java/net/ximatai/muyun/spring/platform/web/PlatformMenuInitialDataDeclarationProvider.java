package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.platform.initialdata.InitialDataDeclaration;
import net.ximatai.muyun.spring.platform.initialdata.InitialDataDeclarationProvider;
import net.ximatai.muyun.spring.platform.menu.Menu;
import net.ximatai.muyun.spring.platform.menu.MenuPageMode;
import net.ximatai.muyun.spring.platform.menu.MenuSchemeService;
import net.ximatai.muyun.spring.platform.menu.MenuService;
import net.ximatai.muyun.spring.platform.module.ModuleEntryType;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotationUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public class PlatformMenuInitialDataDeclarationProvider implements InitialDataDeclarationProvider {
    private final MenuService menuService;
    private final ApplicationContext applicationContext;

    public PlatformMenuInitialDataDeclarationProvider(MenuService menuService,
                                                      ApplicationContext applicationContext) {
        this.menuService = menuService;
        this.applicationContext = applicationContext;
    }

    @Override
    public String name() {
        return "platform.menu-contributions";
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public List<InitialDataDeclaration<?>> declarations() {
        return contributedMenus(MenuSchemeService.ADMIN_SCHEME_ID);
    }

    /** Stable identities of all code-declared system menu entries visible to this application. */
    Set<String> declaredMenuIds() {
        return menuContributions().stream()
                .map(contribution -> menuId(contribution.module(), contribution.menu()))
                .collect(Collectors.toUnmodifiableSet());
    }

    private List<InitialDataDeclaration<?>> contributedMenus(String schemeId) {
        List<InitialDataDeclaration<?>> declarations = new ArrayList<>();
        for (MenuContribution contribution : menuContributions()) {
            declarations.add(moduleMenu(schemeId, contribution.module(), contribution.menu()));
        }
        return declarations;
    }

    private List<MenuContribution> menuContributions() {
        List<MenuContribution> contributions = new ArrayList<>();
        var beanNames = new java.util.LinkedHashSet<>(List.of(applicationContext.getBeanNamesForAnnotation(PlatformMenu.class)));
        beanNames.addAll(List.of(applicationContext.getBeanNamesForAnnotation(PlatformMenus.class)));
        var ids = new java.util.HashSet<String>();
        for (String beanName : beanNames) {
            Object bean = applicationContext.getBean(beanName);
            Class<?> beanClass = AopUtils.getTargetClass(bean);
            PlatformStaticModule module = menuOwner(beanClass);
            for (var menu : PlatformMenuDeclarations.of(beanClass)) {
                if (!ids.add(menuId(module, menu)))
                    throw new IllegalStateException("Duplicate contributed menu id: " + menuId(module, menu));
                contributions.add(new MenuContribution(module, menu));
            }
        }
        return contributions;
    }

    private PlatformStaticModule menuOwner(Class<?> beanClass) {
        var module = AnnotationUtils.findAnnotation(beanClass, PlatformStaticModule.class);
        var contribution = AnnotationUtils.findAnnotation(beanClass, PlatformStaticActionDeclaration.class);
        if (contribution == null) {
            if (module != null) return module;
            throw new IllegalStateException("@PlatformMenu requires @PlatformStaticModule or "
                    + "@PlatformStaticActionDeclaration: " + beanClass.getName());
        }
        if (module != null) {
            throw new IllegalStateException("Static action endpoint origin annotations are mutually exclusive: "
                    + beanClass.getName());
        }
        String moduleAlias = PlatformNameRules.requireModuleAlias(contribution.module());
        var owners = Arrays.stream(applicationContext.getBeanNamesForAnnotation(PlatformStaticModule.class))
                .map(applicationContext::getBean)
                .map(AopUtils::getTargetClass)
                .map(type -> AnnotationUtils.findAnnotation(type, PlatformStaticModule.class))
                .filter(owner -> owner != null && moduleAlias.equals(owner.alias()))
                .toList();
        if (owners.isEmpty()) {
            throw new IllegalStateException("@PlatformStaticActionDeclaration target module is not scanned: "
                    + moduleAlias + " <- " + beanClass.getName());
        }
        if (owners.size() > 1) {
            throw new IllegalStateException("Ambiguous @PlatformMenu target module: " + moduleAlias
                    + " <- " + beanClass.getName());
        }
        return owners.getFirst();
    }

    private InitialDataDeclaration<Menu> moduleMenu(String schemeId, PlatformStaticModule module, PlatformMenu menu) {
        String menuId = menuId(module, menu);
        Menu desired = new Menu();
        desired.setId(menuId);
        desired.setSchemeId(schemeId);
        String targetModuleAlias = menu.moduleAlias().isBlank() ? module.alias() : menu.moduleAlias().trim();
        boolean redirectsToCanonicalModule = !targetModuleAlias.equals(module.alias());
        String route = redirectsToCanonicalModule ? "" : module.route().trim();
        String externalUrl = redirectsToCanonicalModule ? "" : module.externalUrl().trim();
        validateModuleEntry(module, route, externalUrl);
        desired.setModuleAlias(targetModuleAlias);
        if (!menu.route().isBlank()) {
            var targetType = menuService.navigationEntryType(desired);
            if (!route.isBlank() || !externalUrl.isBlank()
                    || targetType != null && targetType != ModuleEntryType.MODULE)
                throw new IllegalStateException("@PlatformMenu route requires a standard target module: " + menuId);
            route = menu.route().trim();
        }
        if ((!route.isBlank() || !externalUrl.isBlank())
                && (!menu.defaultUiConfigId().isBlank() || !menu.defaultQueryTemplateId().isBlank()))
            throw new IllegalStateException("Default UI/query configuration requires a standard module entry: " + menuId);
        if (!externalUrl.isBlank() && !menu.entryParamsJson().isBlank())
            throw new IllegalStateException("Business entry parameters require a local module entry: " + menuId);
        desired.setOpenMode(menu.openMode());
        desired.setParentId(menu.parent());
        desired.setTitle(menu.title().isBlank() ? module.title() : menu.title().trim());
        desired.setSystemManaged(Boolean.TRUE);
        desired.setRoute(route.isBlank() ? null : route);
        desired.setExternalUrl(externalUrl.isBlank() ? null : externalUrl);
        desired.setPageMode(route.isBlank() && externalUrl.isBlank() ? MenuPageMode.LIST : null);
        desired.setDefaultUiConfigId(optional(menu.defaultUiConfigId()));
        desired.setDefaultQueryTemplateId(optional(menu.defaultQueryTemplateId()));
        desired.setEntryParamsJson(optional(menu.entryParamsJson()));
        desired.setEnabled(menu.enabled());
        desired.setSortOrder(menu.order());
        return InitialDataDeclaration.reconcileManaged(menuService, desired);
    }

    private void validateModuleEntry(PlatformStaticModule module, String route, String externalUrl) {
        if (!route.isBlank() && !externalUrl.isBlank()) {
            throw new IllegalStateException("@PlatformStaticModule cannot declare both route and externalUrl: "
                    + module.alias());
        }
    }

    private String moduleMenuId(String moduleAlias) {
        return "platform.menu.module." + moduleAlias;
    }

    private String menuId(PlatformStaticModule module, PlatformMenu menu) {
        return menu.id().isBlank() ? moduleMenuId(module.alias()) : menu.id().trim();
    }

    private String optional(String value) { return value.isBlank() ? null : value.trim(); }

    private record MenuContribution(PlatformStaticModule module, PlatformMenu menu) {
    }
}
