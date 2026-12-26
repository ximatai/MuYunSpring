<script setup lang="ts">
import {
  providePlatformTimeZoneContext,
  usePlatformTimeZoneContext,
  useLanguageContext,
} from '@muyun/web-core';
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type {
  MenuNavigationTarget,
  MenuRecord,
  MenuTreeNode,
  MenuTab,
  PageDescriptor,
  WorkbenchStartupState,
} from '../web-contracts';
import { userPreferences } from '../web-core';
import Workbench from '../platform-workbench/Workbench.vue';
import WorkbenchAccountCenter from '../app/WorkbenchAccountCenter.vue';
import { provideCurrentUserContext } from '../platform-admin-runtime/currentUserContext';
import type { UiThemeSkinId } from '@muyun/vue-ui-antdv';
import { provideWorkbenchTheme, type WorkbenchTheme } from '../app/workbenchTheme';
import { useWorkbenchThemeSession } from '../app/useWorkbenchThemeSession';
import type {
  WorkbenchAccountContext,
  WorkbenchAccountMenuOptions,
  WorkbenchAccountCommandGuard,
} from '../platform-workbench/workbenchAccountMenu';
import { createWorkbenchRecordNavigation } from '../platform-workbench/recordNavigation';
import {
  provideWorkbenchNavigation,
  routeUrlWithOpenOptions,
  type OpenRouteOptions,
} from '../platform-workbench/workbenchNavigation';
import {
  canResolveMenuNavigationTarget,
  getMenuNavigationTarget,
  pageDescriptorToUrl,
  withPageInstanceKey,
  type PageDescriptorResolveOptions,
} from '../platform-workbench/menuNavigation';
import { subscribeAppNotificationSectionChanges } from '../platform-admin-runtime/realtime';
import type { NotificationSection } from '../platform-workbench/notificationSections';
import type { WorkbenchBusinessNotifications } from '../platform-workbench/workbenchBusinessNotifications';
import type { HttpClient } from '@muyun/web-core';
import type { WorkbenchRealtimeStatus } from '../platform-workbench/realtimeStatus';
import {
  activeTabUrlOf,
  arrangeLockedMenuTabs,
  closeMenuTab,
  closeMenuTabs,
  menuTargetUrl,
  openDirectTab,
  openMenuTab,
  reorderMenuTabs,
  removeLockedMenuTabs,
  restoreLockedWorkbenchTabs,
  restoreWorkbenchStartupStateFromUrl,
  updateLockedMenuTabs,
  withWorkbenchTabTitle,
} from '../app/workbenchStartup';
import { restoreLockedTabPreference, saveLockedTabPreference } from '../app/lockedTabPreference';
import { sameWorkbenchRoute, workbenchRouteWriteFor } from '../app/workbenchRouteSync';
import { syncModulePageWorkspaceViewContributions } from '../platform-workbench/modulePageWorkspaceViews';
import { clearWorkspaceViewUnsavedState } from '../platform-workbench/workspaceViewUnsavedState';
import {
  confirmDiscardWorkspaceViewState,
  hasWorkspaceViewDiscardProtection,
} from '../platform-workbench/workspaceViewDiscardGuard';
import type { AppWorkbenchNavigation } from './workbenchNavigation';

const language = useLanguageContext();

defineOptions({ name: 'AppWorkbenchShell', inheritAttrs: false });

const props = withDefaults(
  defineProps<{
    startup: WorkbenchStartupState;
    /** Standard account features; current user is always taken from startup.session. */
    accountContext?: WorkbenchAccountContext;
    accountMenu?: WorkbenchAccountMenuOptions;
    beforeAccountCommand?: WorkbenchAccountCommandGuard;
    skinId?: UiThemeSkinId;
    /** Shared with the host's UiThemeProvider when using a workbench theme catalog. */
    workbenchTheme?: WorkbenchTheme;
    /** Host-owned authenticated menu loader; refreshing preserves all page instances. */
    loadMenus?: () => Promise<MenuTreeNode[]>;
    /** The consumer router's current full path, including search and hash. */
    location: string;
    /** Browser history base for shareable links. Internal locations remain base-relative. */
    workbenchBase?: string;
    resolveOptions?: PageDescriptorResolveOptions;
    /** Employee name from the host-owned current-user profile. */
    currentUserEmployeeName?: string;
    loading?: boolean;
    error?: string;
    realtimeStatus?: WorkbenchRealtimeStatus;
    /** Enabled sections in display order for this host. */
    notificationSections?: readonly NotificationSection[];
    businessNotifications?: WorkbenchBusinessNotifications;
    /** Authenticated client for the current host and tenant, when server settings are enabled. */
    notificationConfigurationHttp?: HttpClient;
    /** Host-owned epoch when the authentication changes without replacing startup.session. */
    notificationScopeKey?: string | number | symbol;
    themeAppearance?: 'light' | 'dark';
  }>(),
  {
    accountContext: undefined,
    accountMenu: undefined,
    beforeAccountCommand: undefined,
    skinId: undefined,
    workbenchTheme: undefined,
    currentUserEmployeeName: undefined,
    workbenchBase: '/',
    resolveOptions: () => ({}),
    loadMenus: undefined,
    loading: false,
    error: undefined,
    realtimeStatus: 'unavailable',
    notificationSections: () => [],
    notificationConfigurationHttp: undefined,
    notificationScopeKey: undefined,
    themeAppearance: 'light',
  },
);

const emit = defineEmits<{
  'update:startup': [value: WorkbenchStartupState];
  navigate: [navigation: AppWorkbenchNavigation];
  refreshPage: [key: string];
  retryLoad: [];
  userCommand: [key: string];
  logout: [reason: 'requested' | 'passwordChanged'];
  'update:skinId': [skinId: UiThemeSkinId];
}>();

const hostTimeZone = usePlatformTimeZoneContext();
providePlatformTimeZoneContext(
  computed(() => props.startup.session.currentUser?.timeZone ?? hostTimeZone?.value),
);

provideWorkbenchTheme(() => props.workbenchTheme);
const themeSession = useWorkbenchThemeSession(
  () => props.accountContext?.token,
  () => props.startup.session,
);
const sessionUser = computed(() =>
  props.workbenchTheme ? themeSession.currentUser.value : props.startup.session.currentUser,
);
const themeSettings = computed(() => (props.workbenchTheme ? themeSession.themeSettings.value : {}));
provideCurrentUserContext(sessionUser, themeSession.authenticationScope);

const notificationScope = computed(() => {
  void props.accountContext?.token;
  void props.notificationScopeKey;
  return Symbol();
});
const resolvedAccountContext = computed(() =>
  props.accountContext ? { ...props.accountContext, currentUser: sessionUser.value } : undefined,
);
async function guardAccountCommand(command: {
  key: string;
  currentUser?: WorkbenchAccountContext['currentUser'];
}) {
  if (
    command.key === 'logout' &&
    !(await confirmDiscardWorkspaceViewState(
      (props.startup.tabs ?? []).map((tab) => tab.key),
      'logout',
      language,
    ))
  )
    return false;
  return props.beforeAccountCommand ? props.beforeAccountCommand(command) : true;
}
const activeTabKey = computed(() => props.startup.activeTabKey);
const lockedTabs = ref<MenuTab[]>([]);
let lockedTabPreferenceRevision = 0;
let lockedTabPreferenceWrite = Promise.resolve();
let isMounted = false;

provideWorkbenchNavigation({
  records: createWorkbenchRecordNavigation(
    () => props.startup.menus,
    () => props.resolveOptions,
    () => props.workbenchBase,
  ),
  refreshMenus: props.loadMenus
    ? async () => {
        const session = props.startup.session;
        const records = await props.loadMenus!();
        if (!isMounted || session !== props.startup.session)
          throw new Error(
            language.t(
              'platform.screen.AppWorkbenchShell.your-sign-in-state-has-changed-please-try',
              '登录状态已变化，请重试',
            ),
          );
        emit('update:startup', { ...props.startup, menus: records });
        return records;
      }
    : undefined,
  canOpenMenu: (menu) => {
    const target = getMenuNavigationTarget(menu);
    return Boolean(
      target && canResolveMenuNavigationTarget(target, props.resolveOptions, props.startup.menus),
    );
  },
  openMenu: (menu) => {
    const target = getMenuNavigationTarget(menu);
    if (target) selectMenu(menu, target);
  },
  openRoute,
  replaceRoute,
  closeCurrentTab,
  openPage,
  replacePage,
  closePage: closeTab,
  setTabName,
});

onMounted(() => {
  isMounted = true;
  syncModulePageWorkspaceViewContributions();
  void restoreLockedTabs();
  restoreFromLocation(props.location);
});

onBeforeUnmount(() => {
  isMounted = false;
});

watch(
  () => props.location,
  (location) => {
    // The host reflects our own navigation in location. Keep the active tab's instance and identity.
    if (!sameWorkbenchRoute(activeTabUrlOf(props.startup), location)) restoreFromLocation(location);
  },
);

function update(startup: WorkbenchStartupState, mode: 'push' | 'replace' | undefined = undefined) {
  emit('update:startup', startup);
  if (mode) syncBrowserUrl(startup, mode);
}

function selectMenu(menu: MenuRecord, target: MenuNavigationTarget) {
  if (!canResolveMenuNavigationTarget(target, props.resolveOptions, props.startup.menus)) return;
  if (target.menuType === 'route' && props.resolveOptions.businessMenuRoutes?.[target.route] !== undefined) {
    const url = menuTargetUrl(menu, target, props.resolveOptions);
    const restored = restoreWorkbenchStartupStateFromUrl(
      props.startup,
      url,
      props.resolveOptions,
      false,
      language,
    );
    if (restored === props.startup || restored.activeTabKey !== `menu:${menu.id}`) return;
    if (target.openMode === 'window') window.open(url, '_blank', 'noopener,noreferrer');
    else update(restored, 'push');
    return;
  }
  if (target.openMode === 'window') {
    window.open(menuTargetUrl(menu, target), '_blank', 'noopener,noreferrer');
    return;
  }
  const result = openMenuTab(props.startup.tabs ?? [], menu, target, props.resolveOptions);
  update({ ...props.startup, tabs: result.tabs, activeTabKey: result.activeTabKey }, 'push');
}

function changeTab(key: string) {
  if (key === props.startup.activeTabKey) return;
  update({ ...props.startup, activeTabKey: key }, 'push');
}

async function refreshPage(key: string) {
  if (!(await confirmDiscardWorkspaceViewState([key], 'refresh', language)) || !isMounted) return;
  if (!(props.startup.tabs ?? []).some((tab) => tab.key === key)) return;
  emit('refreshPage', key);
}

async function closeTab(key: string) {
  if (!(await confirmDiscardWorkspaceViewState([key], 'close', language)) || !isMounted) return;
  const result = closeMenuTab(props.startup.tabs ?? [], props.startup.activeTabKey, key);
  if (lockedTabs.value.some((tab) => tab.key === key)) {
    persistLockedTabs(removeLockedMenuTabs(lockedTabs.value, [key]));
  }
  update({ ...props.startup, tabs: result.tabs, activeTabKey: result.activeTabKey }, 'replace');
  clearWorkspaceViewUnsavedState(key);
}

async function closeTabs(keys: string[]) {
  if (!(await confirmDiscardWorkspaceViewState(keys, 'close', language)) || !isMounted) return;
  const result = closeMenuTabs(props.startup.tabs ?? [], props.startup.activeTabKey, keys);
  const lockedKeys = keys.filter((key) => lockedTabs.value.some((tab) => tab.key === key));
  if (lockedKeys.length > 0) persistLockedTabs(removeLockedMenuTabs(lockedTabs.value, lockedKeys));
  update({ ...props.startup, tabs: result.tabs, activeTabKey: result.activeTabKey }, 'replace');
  keys.forEach(clearWorkspaceViewUnsavedState);
}

function reorderTabs(keys: string[]) {
  const tabs = reorderMenuTabs(
    props.startup.tabs ?? [],
    keys,
    lockedTabs.value.map((tab) => tab.key),
  );
  const nextLockedTabs = tabs.filter((tab) =>
    lockedTabs.value.some((lockedTab) => lockedTab.key === tab.key),
  );
  if (nextLockedTabs.map((tab) => tab.key).join('|') !== lockedTabs.value.map((tab) => tab.key).join('|')) {
    persistLockedTabs(nextLockedTabs);
  }
  update({ ...props.startup, tabs });
}

function toggleTabLock(key: string) {
  const tab = props.startup.tabs?.find((item) => item.key === key);
  if (!tab) return;
  const isLocked = lockedTabs.value.some((item) => item.key === key);
  const currentLockedTabs = lockedTabs.value;
  const nextLockedTabs = isLocked
    ? removeLockedMenuTabs(currentLockedTabs, [key])
    : updateLockedMenuTabs(currentLockedTabs, tab);
  persistLockedTabs(nextLockedTabs);
  update({ ...props.startup, tabs: arrangeLockedMenuTabs(props.startup.tabs ?? [], nextLockedTabs) });
}

function persistLockedTabs(nextLockedTabs: MenuTab[]) {
  const previousLockedTabs = lockedTabs.value;
  const revision = ++lockedTabPreferenceRevision;
  lockedTabs.value = nextLockedTabs;
  void persistLockedTabPreference(nextLockedTabs, previousLockedTabs, revision);
}

async function persistLockedTabPreference(
  nextLockedTabs: MenuTab[],
  previousLockedTabs: MenuTab[],
  revision: number,
) {
  try {
    lockedTabPreferenceWrite = lockedTabPreferenceWrite
      .catch(() => undefined)
      .then(() => saveLockedTabPreference(userPreferences, nextLockedTabs));
    await lockedTabPreferenceWrite;
  } catch {
    if (revision !== lockedTabPreferenceRevision) return;
    lockedTabs.value = previousLockedTabs;
    update({
      ...props.startup,
      tabs: arrangeLockedMenuTabs(props.startup.tabs ?? [], previousLockedTabs, false),
    });
  }
}

function openPage(descriptor: PageDescriptor) {
  const result = openDirectTab(props.startup.tabs ?? [], descriptor, props.resolveOptions);
  update({ ...props.startup, tabs: result.tabs, activeTabKey: result.activeTabKey }, 'push');
  return { created: result.created };
}

function openRoute(path: string, options: OpenRouteOptions = {}) {
  return navigateRoute(
    routeUrlWithOpenOptions(path, options),
    'push',
    props.startup,
    options.tabTitle,
    options.newInstance,
  );
}

function replaceRoute(path: string, options: OpenRouteOptions = {}) {
  const currentTabKey = props.startup.activeTabKey;
  const currentTab = props.startup.tabs?.find((tab) => tab.key === currentTabKey);
  const fullPath = routeUrlWithOpenOptions(path, options);
  if (!currentTabKey || !currentTab)
    return navigateRoute(fullPath, 'replace', props.startup, options.tabTitle);
  const restored = restoreWorkbenchStartupStateFromUrl(
    props.startup,
    fullPath,
    { ...props.resolveOptions, title: options.tabTitle ?? props.resolveOptions.title },
    false,
    language,
  );
  const replacement = restored.tabs?.find((tab) => tab.key === restored.activeTabKey);
  if (!replacement) return { created: false };
  const pageDescriptor =
    replacement.pageDescriptor && currentTab.instanceKey
      ? withPageInstanceKey(replacement.pageDescriptor, currentTab.instanceKey)
      : replacement.pageDescriptor;
  const publicUrl = pageDescriptor
    ? pageDescriptorToUrl(pageDescriptor, props.resolveOptions)
    : replacement.fullPath;
  const tabs = (restored.tabs ?? [])
    .filter((tab) => tab.key !== replacement.key)
    .map((tab) =>
      tab.key === currentTabKey
        ? {
            ...currentTab,
            ...replacement,
            key: currentTabKey,
            instanceKey: currentTab.instanceKey,
            pageDescriptor,
            fullPath: publicUrl,
            restoreState: publicUrl ? { url: publicUrl } : replacement.restoreState,
            title: options.tabTitle ?? replacement.title,
          }
        : tab,
    );
  update({ ...restored, tabs, activeTabKey: currentTabKey }, 'replace');
  return { created: false };
}

/** The synchronous result describes immediate navigation; a guarded close finishes after confirmation. */
function closeCurrentTab(fallbackPath: string) {
  const currentTabKey = props.startup.activeTabKey;
  if (!currentTabKey) return navigateRoute(routeUrlWithOpenOptions(fallbackPath), 'replace', props.startup);
  if (!hasWorkspaceViewDiscardProtection([currentTabKey]))
    return closeCurrentTabNow(fallbackPath, currentTabKey);
  void closeCurrentTabAfterConfirm(fallbackPath, currentTabKey);
  return { created: false };
}

async function closeCurrentTabAfterConfirm(fallbackPath: string, currentTabKey: string) {
  if (!(await confirmDiscardWorkspaceViewState([currentTabKey], 'close', language)) || !isMounted) return;
  if (!(props.startup.tabs ?? []).some((tab) => tab.key === currentTabKey)) return;
  return closeCurrentTabNow(fallbackPath, currentTabKey);
}

function closeCurrentTabNow(fallbackPath: string, currentTabKey: string) {
  const result = closeMenuTab(props.startup.tabs ?? [], props.startup.activeTabKey, currentTabKey);
  clearWorkspaceViewUnsavedState(currentTabKey);
  if (lockedTabs.value.some((tab) => tab.key === currentTabKey)) {
    persistLockedTabs(removeLockedMenuTabs(lockedTabs.value, [currentTabKey]));
  }
  const fallback = result.tabs.find((tab) => {
    const url = tab.fullPath ?? (tab.pageDescriptor ? pageDescriptorToUrl(tab.pageDescriptor) : undefined);
    return url && new URL(url, 'http://muyun.local').pathname === fallbackPath;
  });
  if (fallback) {
    update({ ...props.startup, tabs: result.tabs, activeTabKey: fallback.key }, 'replace');
    return { created: false };
  }
  return navigateRoute(routeUrlWithOpenOptions(fallbackPath), 'replace', {
    ...props.startup,
    tabs: result.tabs,
    activeTabKey: result.activeTabKey,
  });
}

function navigateRoute(
  url: string,
  mode: 'push' | 'replace',
  state: WorkbenchStartupState,
  tabTitle?: string,
  newInstance = false,
) {
  const previousKeys = new Set((state.tabs ?? []).map((tab) => tab.key));
  let restored = restoreWorkbenchStartupStateFromUrl(
    state,
    url,
    {
      ...props.resolveOptions,
      title: tabTitle ?? props.resolveOptions.title,
    },
    newInstance,
    language,
  );
  if (tabTitle && restored.activeTabKey) {
    restored = {
      ...restored,
      tabs: (restored.tabs ?? []).map((tab) =>
        tab.key === restored.activeTabKey ? withWorkbenchTabTitle(tab, tabTitle) : tab,
      ),
    };
  }
  update(restored, mode);
  return { created: Boolean(restored.activeTabKey && !previousKeys.has(restored.activeTabKey)) };
}

function setTabName(instanceKey: string, name: string) {
  const title = name.trim();
  if (!instanceKey || !title) return;
  update({
    ...props.startup,
    tabs: (props.startup.tabs ?? []).map((tab) =>
      tab.instanceKey === instanceKey ? withWorkbenchTabTitle(tab, title) : tab,
    ),
  });
}

function replacePage(pageKey: string, descriptor: PageDescriptor) {
  const tabs = (props.startup.tabs ?? []).map((tab) =>
    tab.key === pageKey
      ? {
          ...tab,
          title: descriptor.title ?? tab.title,
          pageDescriptor: descriptor,
          restoreState: { url: pageDescriptorToUrl(descriptor) },
        }
      : tab,
  );
  const replacement = tabs.find((tab) => tab.key === pageKey);
  if (replacement && lockedTabs.value.some((tab) => tab.key === pageKey)) {
    persistLockedTabs(updateLockedMenuTabs(lockedTabs.value, replacement));
  }
  update(
    {
      ...props.startup,
      tabs,
    },
    'replace',
  );
}

function syncBrowserUrl(state: WorkbenchStartupState, mode: 'push' | 'replace') {
  const navigation = workbenchRouteWriteFor(state, props.location, mode);
  if (navigation) emit('navigate', navigation);
}

function restoreFromLocation(location: string) {
  update(restoreWorkbenchStartupStateFromUrl(props.startup, location, props.resolveOptions, false, language));
}

async function restoreLockedTabs() {
  const restoreRevision = lockedTabPreferenceRevision;
  try {
    const restoredLockedTabs = restoreLockedWorkbenchTabs(
      await restoreLockedTabPreference(userPreferences),
      props.startup.menus,
      props.resolveOptions,
      language,
    );
    if (!isMounted || restoreRevision !== lockedTabPreferenceRevision) return;
    lockedTabs.value = restoredLockedTabs;
    const lockedKeys = new Set(restoredLockedTabs.map((tab) => tab.key));
    const tabs = [
      ...restoredLockedTabs,
      ...(props.startup.tabs ?? []).filter((tab) => !lockedKeys.has(tab.key)),
    ];
    update({ ...props.startup, tabs: arrangeLockedMenuTabs(tabs, restoredLockedTabs) });
  } catch {
    // The workbench remains usable when preference storage is temporarily unavailable.
  }
}
</script>

<template>
  <WorkbenchAccountCenter
    v-slot="account"
    :context="resolvedAccountContext"
    :menu="accountMenu"
    :before-command="guardAccountCommand"
    :skin-id="skinId"
    :workbench-theme="workbenchTheme"
    v-bind="themeSettings"
    @user-command="emit('userCommand', $event)"
    @logout="emit('logout', $event)"
    @update:skin-id="emit('update:skinId', $event)"
  >
    <Workbench
      v-bind="$attrs"
      :startup="startup"
      :current-user-employee-name="currentUserEmployeeName ?? account.profile?.employee?.title"
      :managed-account-menu-items="account.items"
      :loading="loading"
      :error="error"
      :active-tab-key="activeTabKey"
      :locked-tab-keys="lockedTabs.map((tab) => tab.key)"
      :realtime-status="realtimeStatus"
      :notification-sections="notificationSections"
      :business-notifications="businessNotifications"
      :notification-configuration-http="notificationConfigurationHttp"
      :notification-resolve-options="resolveOptions"
      :notification-scope-key="notificationScope"
      :subscribe-notification-section-changes="subscribeAppNotificationSectionChanges"
      :theme-appearance="workbenchTheme?.activeSkin.theme.appearance ?? themeAppearance"
      @select-menu="selectMenu"
      @change-tab="changeTab"
      @close-tab="closeTab"
      @close-tabs="closeTabs"
      @reorder-tabs="reorderTabs"
      @toggle-tab-lock="toggleTabLock"
      @refresh-page="refreshPage"
      @user-command="account.select($event)"
      @account-menu-open="account.refresh()"
      @retry-load="emit('retryLoad')"
    >
      <template v-if="$slots['topbar-actions']" #topbar-actions="context">
        <slot name="topbar-actions" v-bind="context" />
      </template>
      <template #default="{ pageDescriptor }">
        <slot :page-descriptor="pageDescriptor" />
      </template>
    </Workbench>
  </WorkbenchAccountCenter>
</template>
