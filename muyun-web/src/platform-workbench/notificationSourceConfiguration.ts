import { computed, inject, provide, ref, shallowRef, watch, type InjectionKey } from 'vue';
import type { MenuRecord, MenuTreeNode, SessionContext, WebActionResultEnvelope } from '@muyun/web-contracts';
import { actionResultData, normalizeError, platformErrorCodes, type HttpClient } from '@muyun/web-core';
import type { UiIconName } from '@muyun/vue-ui-antdv';
import {
  getMenuNavigationTarget,
  pageDescriptorToUrl,
  resolvePageDescriptor,
  tryPageDescriptorFromUrl,
  type PageDescriptorResolveOptions,
} from './menuNavigation';
import type {
  NotificationSection,
  NotificationSectionCount,
  NotificationSectionItem,
  NotificationSectionRequest,
  NotificationRecordTarget,
} from './notificationSections';
import { useWorkbenchNavigation } from './workbenchNavigation';
import { createWorkspaceViewDescriptor, resolveWorkspaceRecordTab } from './workspaceViews';

export const platformNotificationSourceKeys = new Set([
  'platform.internal_mail',
  'platform.announcement_board.pending',
  'iam.workflow_workbench.todo',
  'platform.retained_reminder.pending',
]);

export interface BusinessNotificationSourceSettings {
  enabled: boolean;
  title?: string | null;
  icon?: UiIconName | null;
  countTarget?: string | null;
  displayTarget?: string | null;
}

export interface NotificationSourceChoice {
  id: string;
  label: string;
  mode?: 'LIST' | 'COMPONENT' | null;
  fullEntryModuleAlias?: string | null;
  fullEntryDeclared?: boolean | null;
}

interface NotificationSourceAppearance {
  title: string;
  icon: UiIconName;
}

interface StandardNotificationSource {
  appearance: NotificationSourceAppearance;
  countLabel: string;
  fullEntryModuleAlias?: string | null;
}

export interface NotificationSourceChoices {
  key: string;
  counts: NotificationSourceChoice[];
  displays: NotificationSourceChoice[];
  appearance?: NotificationSourceAppearance | null;
}

interface NotificationSourceSettings {
  order: string[];
  business: Record<string, BusinessNotificationSourceSettings>;
}

interface EffectiveNotificationSources extends NotificationSourceSettings {
  standard?: Record<string, StandardNotificationSource>;
}

export interface NotificationSourceManagement extends NotificationSourceSettings {
  version: number;
  choices: NotificationSourceChoices[];
}

export type NotificationSourceSave = NotificationSourceSettings & { version: number };

function notificationSourceClient(http: HttpClient) {
  const path = '/platform.notification_source_configuration';
  function standardPath(key: string, count: string, display: string) {
    return `${path}/standard/${[key, count, display].map(encodeURIComponent).join('/')}`;
  }
  return {
    count: (key: string, count: string, display: string, signal: AbortSignal) =>
      http.request<NotificationSectionCount>({ path: `${standardPath(key, count, display)}/count`, signal }),
    items: (key: string, count: string, display: string, signal: AbortSignal) =>
      http
        .request<readonly NotificationSectionItem[]>({
          path: `${standardPath(key, count, display)}/items`,
          signal,
        })
        .then((items) =>
          items.map(({ key, title, description, occurredAt, target }) => ({
            key,
            title,
            description,
            occurredAt,
            target,
          })),
        ),
    effective: (signal: AbortSignal) =>
      http.request<EffectiveNotificationSources>({ path: `${path}/effective`, signal }),
    management: (signal: AbortSignal) => http.request<NotificationSourceManagement>({ path, signal }),
    save: (body: NotificationSourceSave, signal: AbortSignal) =>
      http
        .request<NotificationSourceManagement | WebActionResultEnvelope<NotificationSourceManagement>>({
          method: 'PUT',
          path,
          body,
          signal,
        })
        .then(actionResultData<NotificationSourceManagement>),
  };
}

export function orderedNotificationSources<T extends { key: string }>(
  sources: readonly T[],
  order: string[],
) {
  const positions = new Map(order.map((key, index) => [key, index]));
  return [...sources].sort(
    (first, second) => (positions.get(first.key) ?? Infinity) - (positions.get(second.key) ?? Infinity),
  );
}

function configuredSection(section: NotificationSection, setting?: BusinessNotificationSourceSettings) {
  const targets = section.configuration;
  if (platformNotificationSourceKeys.has(section.key) || !targets) return section;
  if (!setting?.enabled || !setting.countTarget || !setting.displayTarget) return undefined;
  if (
    !Object.hasOwn(targets.counts, setting.countTarget) ||
    !Object.hasOwn(targets.displays, setting.displayTarget)
  )
    return undefined;
  const count = targets.counts[setting.countTarget];
  const presentation = targets.displays[setting.displayTarget];
  if (!count || !presentation) return undefined;
  return {
    ...section,
    title: setting.title ?? section.title,
    iconName: setting.icon ?? section.iconName,
    loadCount: count.loadCount,
    countLabel: count.countLabel ?? section.countLabel,
    // Remove the old discriminant when a host switches between list and component.
    component: undefined,
    loadItems: undefined,
    ...presentation,
  } as NotificationSection;
}

type ConfigurationScope = ReturnType<typeof createNotificationConfigurationScope>;
const key: InjectionKey<ConfigurationScope> = Symbol('NotificationSourceConfiguration');

function createNotificationConfigurationScope(options: {
  http(): HttpClient | undefined;
  sections(): readonly NotificationSection[];
  menus?(): MenuTreeNode[];
  resolveOptions?(): PageDescriptorResolveOptions;
  session(): SessionContext | undefined;
  sessionScope(): unknown;
  connected?(): boolean;
}) {
  const revision = ref(0);
  const effective = shallowRef<EffectiveNotificationSources>();
  let calibration: { snapshot: EffectiveNotificationSources; revision: number } | undefined;
  let denialEpoch = 0;
  const session = computed(options.session);
  const identity = computed(() => {
    const user = session.value?.currentUser;
    return user && !user.passwordChangeRequired
      ? JSON.stringify([user.userId, user.tenantId, user.organizationId, user.system])
      : undefined;
  });
  const scope = computed(() => [session.value, identity.value, options.sessionScope()] as const);
  const client = computed(() => {
    const http = options.http();
    return http && notificationSourceClient(http);
  });
  const installed = computed(() => {
    const seen = new Set<string>();
    return options.sections().filter(({ key }) => {
      if (seen.has(key)) return false;
      seen.add(key);
      return true;
    });
  });
  const navigation = useWorkbenchNavigation();
  function fullEntry(moduleAlias?: string | null): MenuRecord | undefined {
    if (!moduleAlias || !navigation?.openMenu) return undefined;
    function find(nodes: MenuTreeNode[]): MenuRecord | undefined {
      for (const { record, children } of nodes) {
        if (record.enabled === false) continue;
        if (record.moduleAlias === moduleAlias) {
          const target = getMenuNavigationTarget(record);
          if (target && target.menuType !== 'link' && (navigation?.canOpenMenu?.(record) ?? true))
            return record;
        }
        const match = find(children);
        if (match) return match;
      }
    }
    return find(options.menus?.() ?? []);
  }

  function resolveRecordTarget(target: NotificationRecordTarget) {
    if (
      !navigation ||
      typeof target.moduleAlias !== 'string' ||
      typeof target.recordId !== 'string' ||
      !target.recordId.trim() ||
      !fullEntry(target.moduleAlias)
    )
      return undefined;
    if (target.workspaceView !== undefined) {
      const entry = resolveWorkspaceRecordTab(target.moduleAlias, target.workspaceView, target.recordId);
      return entry && createWorkspaceViewDescriptor(entry.view, entry.input);
    }
    const resolveOptions = options.resolveOptions?.();
    const descriptor = resolvePageDescriptor(
      {
        menuType: 'module',
        openMode: 'tab',
        moduleAlias: target.moduleAlias,
        pageMode: 'DETAIL',
        query: { recordId: target.recordId },
      },
      resolveOptions,
    );
    if (descriptor.pageType !== 'dynamic-module') return undefined;
    const restored = tryPageDescriptorFromUrl(
      pageDescriptorToUrl(descriptor, resolveOptions),
      resolveOptions,
    );
    if (restored?.pageType !== 'dynamic-module' || restored.target.moduleAlias !== target.moduleAlias)
      return undefined;
    return { ...descriptor, tabPolicy: { ...descriptor.tabPolicy, identity: 'by-params' as const } };
  }
  if (options.connected) {
    watch(options.connected, (connected) => {
      if (connected) revision.value++;
    });
  }

  watch(
    [scope, client],
    () => {
      calibration = undefined;
      effective.value = undefined;
    },
    { flush: 'sync' },
  );
  watch(
    [scope, client, revision],
    async ([requestScope, requestClient, requestRevision], _, onCleanup) => {
      if (!requestClient || !identity.value) return;
      const request = new AbortController();
      onCleanup(() => request.abort());
      const isCurrent = () =>
        !request.signal.aborted &&
        scope.value === requestScope &&
        client.value === requestClient &&
        revision.value === requestRevision;
      try {
        const next = await requestClient.effective(request.signal);
        if (isCurrent() && JSON.stringify(effective.value) !== JSON.stringify(next)) effective.value = next;
      } catch (failure) {
        if (!isCurrent()) return;
        const { status } = normalizeError(failure);
        if (status === 401 || status === 403 || status === 404) {
          effective.value = undefined;
        } else if (
          calibration?.revision === requestRevision &&
          calibration.snapshot === effective.value &&
          (status === undefined || status === 408 || status === 429 || status >= 500)
        ) {
          calibration = undefined;
          // Only a later read can request calibration again. Ignore late failures from this batch.
          denialEpoch++;
        }
      }
    },
    { immediate: true },
  );

  const displayed = computed(() => {
    const settings = effective.value;
    if (!settings) {
      return installed.value.filter(
        (section) => platformNotificationSourceKeys.has(section.key) || !section.configuration,
      );
    }
    const configured = installed.value.flatMap((section) => {
      const result = configuredSection(
        section,
        Object.hasOwn(settings.business, section.key) ? settings.business[section.key] : undefined,
      );
      return result ? [result] : [];
    });
    const requestClient = client.value;
    const requestScope = scope.value;
    const requestSnapshot = settings;
    function calibrateOnDenial<T>(load: (signal: AbortSignal) => Promise<T>) {
      return async ({ signal }: NotificationSectionRequest) => {
        const epoch = denialEpoch;
        try {
          return await load(signal);
        } catch (failure) {
          const { status, code } = normalizeError(failure);
          if (
            (status === 403 || code === platformErrorCodes.accessDenied) &&
            !signal.aborted &&
            scope.value === requestScope &&
            client.value === requestClient &&
            effective.value === requestSnapshot &&
            denialEpoch === epoch &&
            calibration?.snapshot !== requestSnapshot
          ) {
            // Count and items share this snapshot, even if both in-flight requests are denied.
            const nextRevision = revision.value + 1;
            calibration = { snapshot: requestSnapshot, revision: nextRevision };
            revision.value = nextRevision;
          }
          throw failure;
        }
      };
    }
    const installedKeys = new Set(installed.value.map(({ key }) => key));
    const standard: NotificationSection[] = requestClient
      ? Object.entries(settings.standard ?? {}).flatMap(([key, descriptor]) => {
          if (installedKeys.has(key) || !Object.hasOwn(settings.business, key)) return [];
          const { enabled, title, icon, countTarget, displayTarget } = settings.business[key]!;
          if (!enabled || !countTarget || !displayTarget) return [];
          return [
            {
              key,
              title: title ?? descriptor.appearance.title,
              iconName: icon ?? descriptor.appearance.icon,
              countLabel: () => descriptor.countLabel,
              fullEntryMenu: fullEntry(descriptor.fullEntryModuleAlias),
              resolveRecordTarget: (target: NotificationRecordTarget) =>
                scope.value === requestScope &&
                client.value === requestClient &&
                effective.value === requestSnapshot
                  ? resolveRecordTarget(target)
                  : undefined,
              loadCount: calibrateOnDenial((signal) =>
                requestClient.count(key, countTarget, displayTarget, signal),
              ),
              loadItems: calibrateOnDenial((signal) =>
                requestClient.items(key, countTarget, displayTarget, signal),
              ),
            },
          ];
        })
      : [];
    return orderedNotificationSources([...configured, ...standard], settings.order);
  });
  return { client, displayed, installed, session, scope, fullEntry, refresh: () => revision.value++ };
}

export function provideNotificationSourceConfiguration(
  options: Parameters<typeof createNotificationConfigurationScope>[0],
) {
  const configuration = createNotificationConfigurationScope(options);
  provide(key, configuration);
  return configuration;
}

export function useNotificationSourceConfiguration() {
  return inject(key, undefined);
}
