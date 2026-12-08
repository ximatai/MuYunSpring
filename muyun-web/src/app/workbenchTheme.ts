import { computed, inject, provide, shallowRef, type InjectionKey } from 'vue';
import { userPreferences } from '@muyun/web-core';
import { defaultUiThemeSkinId, uiThemeSkins, type UiThemeSkin } from '@muyun/vue-ui-antdv';
import type { TenantWorkbenchThemePolicy } from '@muyun/web-contracts';
import { themeSkinPreferenceKey } from './themeSkinPreference';
import { applyWorkbenchThemeColors } from './workbenchThemeColors';

export interface WorkbenchThemeCatalog {
  readonly skins: readonly Readonly<UiThemeSkin<string>>[];
  readonly defaultSkinId: string;
}

/** Shared selection for the host's theme provider and the standard account menu. */
export interface WorkbenchTheme {
  readonly skins: WorkbenchThemeCatalog['skins'];
  readonly activeSkin: Readonly<UiThemeSkin<string>>;
  resolveSkin(id: unknown): Readonly<UiThemeSkin<string>>;
  setSkinId(id: string): void;
  /** Base catalog is available to configuration pages even when a policy filters the account menu. */
  readonly catalog?: WorkbenchThemeCatalog;
  readonly unavailablePolicy?: boolean;
  setTenantPolicy?(policy: TenantWorkbenchThemePolicy | undefined, preferredId?: unknown): void;
}

const platformThemeCatalog: WorkbenchThemeCatalog = {
  skins: uiThemeSkins,
  defaultSkinId: defaultUiThemeSkinId,
};

const themeKey: InjectionKey<() => WorkbenchTheme | undefined> = Symbol('workbench-theme');
const themeOwners = new WeakMap<WorkbenchTheme, symbol>();

export function attachWorkbenchThemePolicy(
  theme: WorkbenchTheme,
  owner: symbol,
  policy: TenantWorkbenchThemePolicy | undefined,
  preferredId: unknown,
) {
  themeOwners.set(theme, owner);
  theme.setTenantPolicy?.(policy, preferredId);
}

export function detachWorkbenchThemePolicy(theme: WorkbenchTheme | undefined, owner: symbol) {
  if (!theme || themeOwners.get(theme) !== owner) return;
  themeOwners.delete(theme);
  theme.setTenantPolicy?.(undefined, userPreferences.get(themeSkinPreferenceKey, undefined));
}

export function provideWorkbenchTheme(theme: () => WorkbenchTheme | undefined) {
  provide(themeKey, theme);
}

export function useWorkbenchThemeCatalog() {
  const current = inject(themeKey, () => undefined);
  return computed(() => current()?.catalog ?? platformThemeCatalog);
}

/** Create once for an application host. A supplied catalog replaces the platform catalog. */
export function createWorkbenchTheme(catalog: WorkbenchThemeCatalog = platformThemeCatalog): WorkbenchTheme {
  if (catalog.skins.length === 0) throw new Error('Workbench theme catalog must contain at least one skin');

  const skins = Object.freeze(catalog.skins.map((skin) => Object.freeze({ ...skin })));
  const byId = new Map<string, Readonly<UiThemeSkin<string>>>();
  for (const skin of skins) {
    if (!skin.id.trim()) throw new Error('Workbench theme skin ID must not be blank');
    if (byId.has(skin.id)) throw new Error(`Duplicate workbench theme skin ID: ${skin.id}`);
    byId.set(skin.id, skin);
  }
  const defaultSkin = byId.get(catalog.defaultSkinId);
  if (!defaultSkin) throw new Error(`Unknown default workbench theme skin ID: ${catalog.defaultSkinId}`);

  const baseCatalog = Object.freeze({ skins, defaultSkinId: defaultSkin.id });
  const policy = shallowRef<TenantWorkbenchThemePolicy>();
  const preferred = shallowRef<unknown>(userPreferences.get(themeSkinPreferenceKey, defaultSkin.id));
  const allowed = computed(() => {
    const current = policy.value;
    if (!current || !Array.isArray(current.allowedSkinIds)) return [];
    return skins
      .filter((skin) => current.allowedSkinIds.includes(skin.id))
      .map((skin) => {
        const colors = Object.hasOwn(current.overrides ?? {}, skin.id)
          ? current.overrides?.[skin.id]
          : undefined;
        const theme = applyWorkbenchThemeColors(skin.theme, colors);
        return theme === skin.theme ? skin : Object.freeze({ ...skin, theme });
      });
  });
  const available = computed(() => (allowed.value.length > 0 ? allowed.value : skins));
  const resolveSkin = (id: unknown) => {
    const options = available.value;
    return (
      options.find((skin) => skin.id === id) ??
      allowed.value.find((skin) => skin.id === policy.value?.defaultSkinId) ??
      options.find((skin) => skin.id === defaultSkin.id) ??
      options[0]
    );
  };

  return {
    catalog: baseCatalog,
    get skins() {
      return available.value;
    },
    get activeSkin() {
      return resolveSkin(preferred.value);
    },
    get unavailablePolicy() {
      return !!policy.value && allowed.value.length === 0;
    },
    resolveSkin,
    setSkinId(id) {
      preferred.value = id;
    },
    setTenantPolicy(nextPolicy, preferredId) {
      policy.value = nextPolicy;
      preferred.value = preferredId;
    },
  };
}
