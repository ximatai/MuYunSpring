import { computed, inject, provide, ref, shallowRef, watch, type InjectionKey } from 'vue';
import type { SessionContext, WebActionResultEnvelope } from '@muyun/web-contracts';
import { actionResultData, normalizeError, type HttpClient } from '@muyun/web-core';
import type { UiIconName } from '@muyun/vue-ui-antdv';
import type { NotificationSection } from './notificationSections';

export const notificationSourceIcons = [
  'mail',
  'announcement',
  'check',
  'notification',
  'safety',
  'help',
  'user',
  'settings',
  'app',
] as const satisfies readonly UiIconName[];

type NotificationSourceIcon = (typeof notificationSourceIcons)[number];

export const platformNotificationSourceKeys = new Set([
  'platform.internal_mail',
  'platform.announcement_board.pending',
  'iam.workflow_workbench.todo',
  'platform.retained_reminder.pending',
]);

export interface BusinessNotificationSourceSettings {
  enabled: boolean;
  title?: string | null;
  icon?: NotificationSourceIcon | null;
  countTarget?: string | null;
  displayTarget?: string | null;
}

export interface NotificationSourceChoice {
  id: string;
  label: string;
  mode?: 'LIST' | 'COMPONENT';
}

export interface NotificationSourceChoices {
  key: string;
  counts: NotificationSourceChoice[];
  displays: NotificationSourceChoice[];
}

interface EffectiveNotificationSources {
  order: string[];
  business: Record<string, BusinessNotificationSourceSettings>;
}

export interface NotificationSourceManagement extends EffectiveNotificationSources {
  version: number;
  choices: NotificationSourceChoices[];
}

export type NotificationSourceSave = EffectiveNotificationSources & { version: number };

function notificationSourceClient(http: HttpClient) {
  const path = '/platform.notification_source_configuration';
  return {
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
  if (platformNotificationSourceKeys.has(section.key)) return section;
  if (!setting) return section.configuration ? undefined : section;
  if (!setting.enabled || !setting.countTarget || !setting.displayTarget) return undefined;
  const targets = section.configuration;
  if (
    !targets ||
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
  session(): SessionContext | undefined;
  sessionScope(): unknown;
  connected?(): boolean;
}) {
  const revision = ref(0);
  const effective = shallowRef<EffectiveNotificationSources>();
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
  const installed = computed(options.sections);
  if (options.connected) {
    watch(options.connected, (connected) => {
      if (connected) revision.value++;
    });
  }

  watch(
    [scope, client],
    () => {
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
        if (status === 401 || status === 403 || status === 404) effective.value = undefined;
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
    return orderedNotificationSources(installed.value, settings.order).flatMap((section) => {
      const result = configuredSection(
        section,
        Object.hasOwn(settings.business, section.key) ? settings.business[section.key] : undefined,
      );
      return result ? [result] : [];
    });
  });
  return { client, displayed, installed, session, scope, refresh: () => revision.value++ };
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
