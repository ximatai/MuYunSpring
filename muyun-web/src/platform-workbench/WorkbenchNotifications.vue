<script setup lang="ts">
import { computed, nextTick, ref, useId, watch } from 'vue';
import {
  useLanguageContext,
  type NotificationSectionChangeHandler,
  type RealtimeSubscription,
} from '@muyun/web-core';
import type {
  MenuTreeNode,
  SessionContext,
  WebBusinessNotification,
  WebBusinessNotificationAction,
} from '@muyun/web-contracts';
import { UiButton, UiIcon, UiPopover, UiTooltip, useUiBlockingOverlayState } from '@muyun/vue-ui-antdv';
import type { NotificationSection } from './notificationSections';
import { useNotificationSections } from './useNotificationSections';
import {
  provideWorkbenchNavigation,
  useWorkbenchNavigation,
  type WorkbenchNavigation,
} from './workbenchNavigation';
import NotificationInlinePopover from './NotificationInlinePopover.vue';
import WorkbenchNotificationContent from './WorkbenchNotificationContent.vue';
import ImmediateNotificationPanel from './ImmediateNotificationPanel.vue';

const props = defineProps<{
  session?: SessionContext;
  scopeKey?: string | number | symbol;
  menus: MenuTreeNode[];
  sections: readonly NotificationSection[];
  subscribe?: (handler: NotificationSectionChangeHandler) => RealtimeSubscription;
  connected: boolean;
  immediateNotifications?: readonly WebBusinessNotification[];
  runNoticeAction?: (
    notice: WebBusinessNotification,
    action: WebBusinessNotificationAction,
  ) => Promise<boolean>;
  isNoticeActionDisabled?: (
    notice: WebBusinessNotification,
    action: WebBusinessNotificationAction,
  ) => boolean;
  preview?: boolean;
  previewSelectedKey?: string;
}>();

const emit = defineEmits<{ dismissNotice: [id: string]; focusFallback: [] }>();
const language = useLanguageContext();
const navigation = useWorkbenchNavigation();
const context = computed(() => {
  const currentUser = props.session?.currentUser;
  return currentUser && !currentUser.passwordChangeRequired
    ? { currentUser, menus: props.menus, language }
    : undefined;
});
const scope = computed(() => [props.session, props.scopeKey]);
const {
  states,
  total: sectionTotal,
  hasFailure,
  scopeRevision,
  invalidate,
  calibrateOnEntry,
} = useNotificationSections({
  context: () => context.value,
  scope: () => scope.value,
  sections: () => props.sections,
  subscribe: () => props.subscribe,
  connected: () => props.connected,
});
const immediateNotices = computed(() =>
  context.value && !props.preview ? (props.immediateNotifications ?? []) : [],
);
const immediateCount = computed(() => immediateNotices.value.length);
const immediateKey = 'platform.immediate-notifications';
const immediateSection: NotificationSection = {
  key: immediateKey,
  title: (language) => language.t('platform.workbench.notification.immediate', '即时提醒'),
  iconName: 'notification',
  countLabel: (language) => language.t('platform.workbench.notification.immediate-count', '本次会话'),
  loadCount: async () => immediateCount.value,
  loadItems: async () => [],
};
const tabs = computed(() => {
  if (!immediateCount.value) return states.value;
  return [
    ...states.value,
    {
      section: immediateSection,
      count: immediateCount.value,
      failed: false,
      accessDenied: false,
      refreshing: false,
      panelRevision: 0,
    },
  ];
});
const total = computed(() => sectionTotal.value + immediateCount.value);
const title = computed(() => language.t('platform.workbench.notification.title', '消息通知'));
const closeLabel = computed(() => language.t('platform.workbench.notification.close', '收起'));
const unavailable = computed(() =>
  language.t('platform.workbench.notification.count-unavailable', '数量暂不可用'),
);
const buttonLabel = computed(() => {
  const label = total.value
    ? language.t('platform.workbench.notification.total', '消息通知，共 {count} 项', { count: total.value })
    : title.value;
  return hasFailure.value
    ? language.t('platform.workbench.notification.partial-total', '{label}，部分数量暂不可用', { label })
    : label;
});
const open = ref(props.preview === true);
const overlayOpen = useUiBlockingOverlayState();
const panelVisible = computed(() => open.value && (props.preview || !overlayOpen.value));
const selectedKey = ref<string>();
const selected = computed(
  () =>
    tabs.value.find(({ section }) => section.key === (selectedKey.value ?? props.previewSelectedKey)) ??
    tabs.value[0],
);
const invalidateSelected = computed(() => {
  const state = selected.value;
  return () => {
    if (state && states.value.includes(state)) invalidate(state.section.key);
  };
});
const panelId = useId();
const sectionTitleId = useId();
const sectionContentId = useId();
const panel = ref<HTMLElement>();
const trigger = ref<HTMLElement>();
const hoveredSection = ref<string>();
const focusedSection = ref<string>();
let lastPanelFocus: HTMLElement | undefined;

watch(
  scopeRevision,
  () => {
    open.value = props.preview === true;
    selectedKey.value = undefined;
    lastPanelFocus = undefined;
  },
  { flush: 'sync' },
);
watch(
  () => tabs.value.length,
  (length) => {
    if (props.preview) open.value = length > 0;
    else if (!length) open.value = false;
  },
);

watch(immediateNotices, async (notices, previous) => {
  if (!previous.length) return;
  const currentIds = new Set(notices.map(({ id }) => id));
  if (previous.every(({ id }) => currentIds.has(id))) return;
  const active = document.activeElement;
  const focusedInPanel = panel.value?.contains(active);
  const focusedOnTrigger = trigger.value?.contains(active);
  if (!notices.length && selectedKey.value === immediateKey) {
    selectedKey.value = tabs.value[0]?.section.key;
    if (open.value && selectedKey.value) calibrateOnEntry(selectedKey.value);
  }
  if (!focusedInPanel && !focusedOnTrigger) return;

  const revision = scopeRevision.value;
  await nextTick();
  if (scopeRevision.value !== revision || active?.isConnected || document.activeElement !== document.body)
    return;
  if (!tabs.value.length) {
    emit('focusFallback');
  } else if (panelVisible.value) {
    panel.value
      ?.querySelector<HTMLButtonElement>('.notification-section[aria-pressed="true"]')
      ?.focus({ preventScroll: true });
  } else {
    trigger.value?.querySelector('button')?.focus({ preventScroll: true });
  }
});

watch(overlayOpen, async (blocked) => {
  const target = lastPanelFocus;
  if (blocked || !target) return;

  // A modal may try to return focus before the popup is visible again.
  await nextTick();
  const active = document.activeElement;
  if (
    panelVisible.value &&
    panel.value?.contains(target) &&
    (active === document.body || !active?.getClientRects().length)
  ) {
    target.focus({ preventScroll: true });
  }
});

watch(
  panel,
  (element, _, onCleanup) => {
    if (!element) {
      lastPanelFocus = undefined;
      hoveredSection.value = undefined;
      focusedSection.value = undefined;
      return;
    }
    if (props.preview) return;
    const focusWhenVisible = () => {
      const active = document.activeElement;
      if (!panelVisible.value || (active !== document.body && !trigger.value?.contains(active))) return true;
      element.focus({ preventScroll: true });
      return document.activeElement === element;
    };
    if (focusWhenVisible() || typeof ResizeObserver === 'undefined') return;
    // The popover can mount its content before it becomes focusable.
    const observer = new ResizeObserver(() => {
      if (focusWhenVisible()) observer.disconnect();
    });
    observer.observe(element);
    onCleanup(() => observer.disconnect());
  },
  { flush: 'post' },
);

function rememberPanelFocus(event: FocusEvent) {
  if (event.target instanceof HTMLElement) lastPanelFocus = event.target;
}

function sectionTitle(section: NotificationSection) {
  return typeof section.title === 'string' ? section.title : section.title(language);
}

function hoverSection(event: PointerEvent, key: string) {
  if (event.pointerType !== 'touch') hoveredSection.value = key;
}

function focusSection(event: FocusEvent, key: string) {
  if (event.target instanceof HTMLElement && event.target.matches(':focus-visible')) {
    focusedSection.value = key;
  }
}

function setOpen(next: boolean | undefined) {
  if (next && !open.value && selected.value) calibrateOnEntry(selected.value.section.key);
  open.value = next === true;
}

function selectSection(key: string) {
  if (selected.value?.section.key === key) return;
  selectedKey.value = key;
  calibrateOnEntry(key);
}

function openSection(key: string) {
  if (overlayOpen.value || !tabs.value.some((state) => state.section.key === key && !state.accessDenied))
    return false;
  selectSection(key);
  setOpen(true);
  return true;
}
defineExpose({ openSection, focusTrigger });

async function runImmediateAction(notice: WebBusinessNotification, action: WebBusinessNotificationAction) {
  if ((await props.runNoticeAction?.(notice, action)) && action.kind === 'navigate') closeAfterNavigation();
}

function focusTrigger() {
  trigger.value?.querySelector('button')?.focus({ preventScroll: true });
}

function closeAndFocusTrigger() {
  open.value = false;
  focusTrigger();
}

function closeAfterNavigation() {
  if (panel.value?.contains(document.activeElement) || document.activeElement === document.body) {
    closeAndFocusTrigger();
  } else {
    open.value = false;
  }
}

// Standard rows and embedded panels share the workbench's navigation and popup lifecycle.
function panelNavigation(host: WorkbenchNavigation): WorkbenchNavigation {
  return {
    ...host,
    openPage(descriptor) {
      const result = host.openPage(descriptor);
      closeAfterNavigation();
      return result;
    },
    openRoute(route, options) {
      const result = host.openRoute(route, options);
      closeAfterNavigation();
      return result;
    },
  };
}
const panelNavigator = !props.preview && navigation ? panelNavigation(navigation) : undefined;
const canOpenRoute = computed(() => props.preview || Boolean(panelNavigator));
function openPanelRoute(route: string) {
  panelNavigator?.openRoute(route);
}
if (panelNavigator) provideWorkbenchNavigation(panelNavigator);
</script>

<template>
  <component
    :is="preview ? NotificationInlinePopover : UiPopover"
    v-if="tabs.length"
    :key="scopeRevision"
    :open="open"
    placement="bottomRight"
    bare
    :suspended="overlayOpen"
    @update:open="setOpen"
  >
    <span
      ref="trigger"
      class="workbench-notification-trigger"
      :class="{ 'workbench-notification-trigger--preview': preview }"
    >
      <UiButton
        class="workbench-tool notification-trigger-button"
        type="text"
        :aria-label="buttonLabel"
        :title="buttonLabel"
        aria-haspopup="dialog"
        :aria-expanded="panelVisible"
        :aria-controls="panelVisible ? panelId : undefined"
        @click="preview && setOpen(!open)"
        @keydown.esc.stop="closeAndFocusTrigger"
      >
        <UiIcon name="notification" aria-hidden="true" />
        <span v-if="total" class="notification-trigger-count" aria-hidden="true">
          {{ total > 99 ? '99+' : total }}
        </span>
      </UiButton>
    </span>
    <template #content>
      <section
        v-if="open && selected && context"
        :id="panelId"
        ref="panel"
        class="workbench-notifications"
        :class="{ 'workbench-notifications--preview': preview }"
        role="dialog"
        :aria-label="title"
        tabindex="-1"
        @focusin="rememberPanelFocus"
        @keydown.esc.stop="closeAndFocusTrigger"
      >
        <div class="notification-sections" role="group" :aria-label="title">
          <UiTooltip
            v-for="state in tabs"
            :key="state.section.key"
            :title="sectionTitle(state.section)"
            placement="left"
            :open="panelVisible && (hoveredSection ?? focusedSection) === state.section.key"
          >
            <UiButton
              class="notification-section"
              type="text"
              :aria-pressed="selected === state"
              :aria-label="sectionTitle(state.section)"
              :aria-controls="sectionContentId"
              :aria-description="
                state.failed
                  ? unavailable
                  : state.count !== undefined
                    ? `${state.section.countLabel(language)} ${state.count}`
                    : undefined
              "
              @pointerenter="hoverSection($event, state.section.key)"
              @pointerleave="hoveredSection = undefined"
              @focus="focusSection($event, state.section.key)"
              @blur="focusedSection = undefined"
              @click="selectSection(state.section.key)"
            >
              <span class="notification-section-content" aria-hidden="true">
                <UiIcon :name="state.section.iconName" />
                <span
                  v-if="state.failed || state.count"
                  class="notification-section-count"
                  :class="{ 'notification-section-count--failed': state.failed }"
                >
                  {{ state.failed ? '!' : (state.count ?? 0) > 99 ? '99+' : state.count }}
                </span>
              </span>
            </UiButton>
          </UiTooltip>
        </div>
        <div class="notification-surface">
          <header>
            <h2 :id="sectionTitleId" :title="sectionTitle(selected.section)">
              {{ sectionTitle(selected.section) }}
            </h2>
            <UiButton
              v-if="selected.section.route && canOpenRoute && !selected.accessDenied"
              class="notification-open-page"
              type="link"
              size="small"
              @click="openPanelRoute(selected.section.route)"
            >
              {{ language.t('platform.workbench.notification.open-page', '查看全部') }}
            </UiButton>
            <UiButton
              class="notification-close"
              type="text"
              size="small"
              icon-name="close"
              icon-only
              :aria-label="closeLabel"
              :title="closeLabel"
              @click="closeAndFocusTrigger"
            />
          </header>
          <div
            :id="sectionContentId"
            :key="selected.section.key"
            class="notification-content"
            role="region"
            :aria-labelledby="sectionTitleId"
            tabindex="0"
          >
            <div
              v-if="selected.section.key !== immediateKey"
              class="notification-count-status"
              aria-live="polite"
            >
              <span>{{ selected.section.countLabel(language) }}</span>
              <template v-if="selected.failed">
                <span class="notification-count-unavailable">{{ unavailable }}</span>
                <UiButton size="small" type="link" @click="invalidate(selected.section.key)">
                  {{ language.t('platform.workbench.notification.retry', '重试') }}
                </UiButton>
              </template>
              <span v-else-if="selected.count === undefined && selected.refreshing">
                {{ language.t('platform.workbench.notification.loading', '正在加载') }}
              </span>
              <span v-else-if="selected.count !== undefined" class="notification-count-value">
                {{ selected.count }}
              </span>
            </div>
            <ImmediateNotificationPanel
              v-if="selected.section.key === immediateKey && runNoticeAction && isNoticeActionDisabled"
              :notifications="immediateNotices"
              :is-action-disabled="isNoticeActionDisabled"
              :run="runImmediateAction"
              @dismiss="emit('dismissNotice', $event)"
            />
            <WorkbenchNotificationContent
              v-else-if="!selected.accessDenied"
              :section="selected.section"
              :context="context"
              :refresh-revision="selected.panelRevision"
              :invalidate="invalidateSelected"
              :open-route="canOpenRoute ? openPanelRoute : undefined"
            />
          </div>
        </div>
      </section>
    </template>
  </component>
</template>

<style scoped>
.workbench-notification-trigger {
  display: inline-flex;
}
.workbench-notification-trigger .notification-trigger-button {
  display: inline-flex;
  position: relative;
  align-items: center;
  justify-content: center;
  min-width: 36px;
  height: 36px;
  padding-inline: 6px;
  font-size: 17px;
}
.workbench-notification-trigger .notification-trigger-button[aria-expanded='true'] {
  border-color: color-mix(in srgb, var(--muyun-primary) 30%, var(--muyun-border));
  background: var(--muyun-selected);
  color: var(--muyun-primary);
}
.notification-trigger-count {
  position: absolute;
  inset-block-start: -2px;
  inset-inline-end: -2px;
  box-sizing: border-box;
  min-width: 14px;
  padding-inline: 3px;
  border-radius: 8px;
  background: var(--muyun-danger-bg);
  color: var(--muyun-danger-text);
  font-size: 10px;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
  line-height: 14px;
  text-align: center;
  pointer-events: none;
}
.workbench-notifications {
  --notification-height: min(460px, 68dvh);
  --notification-inset: 14px;
  display: grid;
  grid-template-columns: 52px minmax(0, 1fr);
  width: min(420px, calc(100vw - 24px));
  margin-inline: 8px;
}
.workbench-notifications--preview {
  --notification-height: min(500px, 68dvh);
  width: min(480px, 100%);
  margin-inline: 0;
}
.workbench-notification-trigger--preview .notification-trigger-button[aria-expanded] {
  padding-inline: 0;
  border-color: transparent;
  background: transparent;
  color: var(--muyun-primary);
  font-size: 25px;
}
.workbench-notification-trigger--preview .notification-trigger-count {
  background: var(--muyun-primary);
  color: var(--muyun-surface);
}
.notification-surface {
  display: flex;
  flex-direction: column;
  min-width: 0;
  height: var(--notification-height);
  border: 1px solid var(--muyun-border);
  border-radius: var(--muyun-radius-md, 8px);
  border-start-start-radius: 0;
  background: var(--muyun-surface);
  box-shadow: 0 6px 20px rgb(0 0 0 / 14%);
}
.notification-surface header {
  display: flex;
  align-items: center;
  gap: 4px;
  flex: none;
  min-height: 43px;
  padding: 4px 7px 4px var(--notification-inset);
  border-block-end: 1px solid var(--muyun-border);
}
.notification-surface h2 {
  flex: 1 1 0;
  min-width: 0;
  margin: 0;
  overflow: hidden;
  color: var(--muyun-text);
  font-size: 15px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.notification-surface .notification-open-page {
  flex: 0 0 auto;
  min-width: 0;
  max-width: 60%;
  height: auto;
  min-height: 28px;
  padding-inline: 5px;
  overflow-wrap: anywhere;
  white-space: normal;
}
.notification-surface .notification-close {
  flex: none;
  width: 32px;
  height: 32px;
  color: var(--muyun-text-secondary);
}
.notification-content {
  flex: 1;
  min-width: 0;
  min-height: 0;
  padding: 8px calc(var(--notification-inset) - 6px) 8px;
  overflow: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
}
.notification-content:focus-visible {
  outline: 2px solid var(--muyun-primary);
  outline-offset: -3px;
}
.notification-sections {
  display: grid;
  align-self: start;
  max-height: var(--notification-height);
  border-start-start-radius: var(--muyun-radius-md, 8px);
  border-end-start-radius: var(--muyun-radius-md, 8px);
  background: var(--muyun-page-bg);
  overflow: auto;
  overscroll-behavior: contain;
  /* A classic scrollbar between the tabs and the card would open a gap. */
  scrollbar-width: none;
}
.notification-sections .notification-section {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 44px;
  padding: 0;
  border: 1px solid transparent;
  border-block-start-color: var(--notification-section-border, var(--muyun-border));
  border-inline-start-color: var(--notification-section-border, var(--muyun-border));
  border-radius: 0;
  background: var(--muyun-surface);
  color: var(--muyun-text-secondary);
  font-size: 17px;
}
.notification-sections .notification-section:first-child {
  border-start-start-radius: var(--muyun-radius-md, 8px);
}
.notification-sections .notification-section:last-child {
  border-block-end-color: var(--notification-section-border, var(--muyun-border));
  border-end-start-radius: var(--muyun-radius-md, 8px);
}
.notification-section-content {
  display: grid;
  place-items: center;
  line-height: 1;
}
.notification-sections .notification-section:focus-visible {
  outline: 2px solid var(--muyun-primary);
  outline-offset: -3px;
}
.notification-sections .notification-section[aria-pressed='true'] {
  --notification-section-border: var(--muyun-theme-border);
  background: var(--muyun-primary);
  color: var(--muyun-surface);
}
.notification-sections .notification-section[aria-pressed='false']:hover {
  --notification-section-border: var(--muyun-theme-border);
  background: var(--muyun-hover);
  color: var(--muyun-text);
}
.notification-section-count {
  position: absolute;
  inset-block-start: 1px;
  inset-inline-end: 2px;
  min-width: 14px;
  padding-inline: 2px;
  border-radius: 8px;
  background: color-mix(in srgb, var(--muyun-danger-text) 82%, var(--muyun-text));
  color: var(--muyun-surface);
  font-size: 10px;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
  line-height: 12px;
  text-align: center;
}
.notification-section .notification-section-count--failed {
  background: var(--muyun-danger-bg);
  color: var(--muyun-danger-text);
}
.notification-count-status {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px 6px;
  min-height: 20px;
  margin-block-end: 2px;
  padding-inline: 6px;
  color: var(--muyun-text-secondary);
  font-size: var(--muyun-font-size-helper, 12px);
}
.notification-count-value {
  min-width: 18px;
  padding-inline: 4px;
  border-radius: 9px;
  background: var(--muyun-hover);
  color: var(--muyun-text-body);
  font-variant-numeric: tabular-nums;
  font-weight: 600;
  line-height: 18px;
  text-align: center;
}
.notification-count-unavailable {
  color: var(--muyun-danger-text);
}
</style>
