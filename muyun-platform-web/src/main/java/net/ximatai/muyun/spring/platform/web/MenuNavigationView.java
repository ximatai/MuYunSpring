package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.platform.menu.Menu;
import net.ximatai.muyun.spring.platform.menu.MenuOpenMode;
import net.ximatai.muyun.spring.platform.menu.MenuPageMode;
import net.ximatai.muyun.spring.platform.menu.MenuService;
import net.ximatai.muyun.spring.platform.module.ModuleEntryType;

import java.time.Instant;

/**
 * Read-only menu payload used by the workbench navigation endpoint.
 *
 * <p>The menu table deliberately stores target fields rather than a second, duplicated entry type.
 * This projection resolves the menu's effective delivery type from its target module
 * and any menu-specific route.</p>
 */
public record MenuNavigationView(
        String id,
        String tenantId,
        Integer version,
        Boolean deleted,
        Instant deletedAt,
        String deletedBy,
        String createdBy,
        Instant createdAt,
        String updatedBy,
        Instant updatedAt,
        String title,
        Integer sortOrder,
        String parentId,
        Boolean enabled,
        String schemeId,
        MenuOpenMode openMode,
        String moduleAlias,
        String route,
        String externalUrl,
        MenuPageMode pageMode,
        String defaultUiConfigId,
        String defaultQueryTemplateId,
        String entryParamsJson,
        ModuleEntryType entryType,
        boolean routeOverride,
        String moduleDescription
) {
    public static MenuNavigationView from(Menu menu, ModuleEntryType entryType, String moduleDescription) {
        return from(menu, new MenuService.NavigationEntry(entryType, false, moduleDescription));
    }

    public static MenuNavigationView from(Menu menu, MenuService.NavigationEntry entry) {
        return new MenuNavigationView(
                menu.getId(),
                menu.getTenantId(),
                menu.getVersion(),
                menu.getDeleted(),
                menu.getDeletedAt(),
                menu.getDeletedBy(),
                menu.getCreatedBy(),
                menu.getCreatedAt(),
                menu.getUpdatedBy(),
                menu.getUpdatedAt(),
                menu.getTitle(),
                menu.getSortOrder(),
                menu.getParentId(),
                menu.getEnabled(),
                menu.getSchemeId(),
                menu.getOpenMode(),
                menu.getModuleAlias(),
                menu.getRoute(),
                menu.getExternalUrl(),
                menu.getPageMode(),
                menu.getDefaultUiConfigId(),
                menu.getDefaultQueryTemplateId(),
                menu.getEntryParamsJson(),
                entry.entryType(),
                entry.routeOverride(),
                entry.moduleDescription()
        );
    }
}
