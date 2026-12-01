<script setup lang="ts">
import { computed, onScopeDispose, ref, shallowRef, watch, useId } from 'vue';
import { normalizeError, useLanguageContext, userFacingErrorMessage } from '@muyun/web-core';
import {
  UiButton,
  UiEmpty,
  UiError,
  UiIcon,
  UiIconPicker,
  businessIconOptions,
  UiInput,
  UiSelect,
  UiSpin,
  UiSwitch,
} from '@muyun/vue-ui-antdv';
import { RecordDetailDrawer } from '@muyun/platform-components';
import { useWorkspaceViewUnsavedState } from '@muyun/platform-workbench';
import WorkbenchNotifications from '../platform-workbench/WorkbenchNotifications.vue';
import type { NotificationSection } from '../platform-workbench/notificationSections';
import {
  orderedNotificationSources,
  platformNotificationSourceKeys,
  useNotificationSourceConfiguration,
  type BusinessNotificationSourceSettings,
  type NotificationSourceChoice,
  type NotificationSourceChoices,
  type NotificationSourceManagement,
} from '../platform-workbench/notificationSourceConfiguration';
import { previewNotificationSource } from './notificationSourcePreview';

const language = useLanguageContext();
const t = (key: string, fallback: string, values?: Record<string, unknown>) =>
  language.t(`platform.notification-sources.${key}`, fallback, values);
const configuration = useNotificationSourceConfiguration();
const session = computed(() => configuration?.session.value);
const snapshot = shallowRef<NotificationSourceManagement>();
const order = ref<string[]>([]);
const changes = ref<Record<string, BusinessNotificationSourceSettings>>({});
const loading = ref(false);
const saving = ref(false);
const loadError = ref('');
const saveError = ref('');
const notice = ref('');
const conflict = ref(false);
const revision = ref(0);
const dragKey = ref<string>();
const hoveredKey = ref<string>();
const editorKey = ref<string>();
const editor = ref<BusinessNotificationSourceSettings>();
let saveRequest: AbortController | undefined;
let reloadRequest: AbortController | undefined;

type ConfigurableSource = Pick<
  NotificationSection,
  'key' | 'title' | 'iconName' | 'route' | 'configuration'
> &
  Partial<Pick<NotificationSection, 'countLabel' | 'fullEntryMenu'>>;
const sources = computed<ConfigurableSource[]>(() => {
  const installed = configuration?.installed.value ?? [];
  const choices = snapshot.value?.choices ?? [];
  const hostKeys = new Set(installed.map(({ key }) => key));
  return [
    ...installed.filter(
      ({ key, configuration }) =>
        platformNotificationSourceKeys.has(key) ||
        (Boolean(configuration) && choices.some((choice) => choice.key === key)),
    ),
    ...choices.flatMap(({ key, appearance }) =>
      appearance && !hostKeys.has(key) ? [{ key, title: appearance.title, iconName: appearance.icon }] : [],
    ),
  ];
});
const initialOrder = computed(() =>
  orderedNotificationSources(sources.value, snapshot.value?.order ?? []).map(({ key }) => key),
);
const displayed = computed(() => orderedNotificationSources(sources.value, order.value));
const dirty = computed(
  () => Object.keys(changes.value).length > 0 || order.value.join() !== initialOrder.value.join(),
);
const editorSection = computed(() => sources.value.find(({ key }) => key === editorKey.value));
const editorChoices = computed(() => snapshot.value?.choices.find(({ key }) => key === editorKey.value));
function availableChoices(section?: ConfigurableSource, choices?: NotificationSourceChoices) {
  if (section && !section.configuration && choices?.appearance) return choices;
  const targets = section?.configuration;
  return {
    counts: (choices?.counts ?? []).filter(({ id }) => targets && Object.hasOwn(targets.counts, id)),
    displays: (choices?.displays ?? []).filter(({ id, mode }) => {
      if (!targets || !Object.hasOwn(targets.displays, id)) return false;
      const target = targets.displays[id];
      return mode === 'COMPONENT' ? Boolean(target?.component) : Boolean(target?.loadItems);
    }),
  };
}
const editorTargets = computed(() => availableChoices(editorSection.value, editorChoices.value));
const countChoices = computed(() =>
  editorTargets.value.counts.map(({ id, label }) => ({ value: id, label })),
);
const displayChoices = computed(() =>
  editorTargets.value.displays.map((choice) => ({ value: choice.id, label: describeDisplay(choice) })),
);
const fullEntryHint = computed(() => {
  const source = editorSection.value;
  const display = editorTargets.value.displays.find(({ id }) => id === editor.value?.displayTarget);
  if (!source || !display || source.route || fullEntryFor(source, display)) return undefined;
  const declared =
    !source.configuration && (display.fullEntryDeclared ?? Boolean(display.fullEntryModuleAlias));
  return declared
    ? t('full-entry-menu-unavailable', '当前账号或宿主没有可用菜单，无法查看全部。')
    : t('full-entry-not-declared', '此展示方式未声明「查看全部」入口。');
});
const iconChoices = computed(() => businessIconOptions(language));
const validEditor = computed(() =>
  Boolean(
    editor.value &&
    countChoices.value.some(({ value }) => value === editor.value?.countTarget) &&
    displayChoices.value.some(({ value }) => value === editor.value?.displayTarget),
  ),
);

const previewSources = computed(() =>
  displayed.value.flatMap((source) => {
    const editing = editorKey.value === source.key && editor.value;
    const setting = editing || valueFor(source.key);
    if (!editing && setting?.enabled === false) return [];
    const choices = snapshot.value?.choices.find(({ key }) => key === source.key);
    const count = choices?.counts.find(({ id }) => id === setting?.countTarget);
    const display = choices?.displays.find(({ id }) => id === setting?.displayTarget);
    const fullEntryMenu = fullEntryFor(source, display);
    return [
      previewNotificationSource(
        { ...source, fullEntryMenu },
        setting?.title?.trim() || sourceTitle(source, true),
        setting?.icon ?? source.iconName,
        language,
        {
          countLabel: count?.label,
          displayLabel: display && describeDisplay(display),
          staticItems: !source.configuration && Boolean(choices?.appearance),
        },
      ),
    ];
  }),
);

const title = computed(() => t('title', '小铃铛来源配置'));
useWorkspaceViewUnsavedState(
  () => title.value,
  () => dirty.value || Boolean(editor.value),
  () => saving.value,
);
const listHeading = useId();
const previewHeading = useId();
const countField = useId();
const displayField = useId();

function fullEntryFor(source: ConfigurableSource, display?: NotificationSourceChoice) {
  return source.configuration
    ? source.fullEntryMenu
    : (configuration?.fullEntry(display?.fullEntryModuleAlias) ?? source.fullEntryMenu);
}

function describeDisplay({ label, mode }: NotificationSourceChoice) {
  return mode === 'COMPONENT'
    ? t('component-choice', '宿主组件 · {name}', { name: label })
    : t('list-choice', '标准列表 · {name}', { name: label });
}

function sourceTitle(source: ConfigurableSource, useDefault = false) {
  const value = (!useDefault && valueFor(source.key)?.title) || source.title;
  return typeof value === 'string' ? value : value(language);
}

function valueFor(key: string) {
  return changes.value[key] ?? snapshot.value?.business[key];
}

function errorText(error: unknown) {
  return userFacingErrorMessage(normalizeError(error), language);
}

function applySnapshot(result: NotificationSourceManagement) {
  snapshot.value = result;
  order.value = initialOrder.value;
  changes.value = {};
}

watch(
  [() => configuration?.scope.value, () => configuration?.client.value, revision],
  async ([, client], _, onCleanup) => {
    saveRequest?.abort();
    reloadRequest?.abort();
    saving.value = false;
    loading.value = false;
    conflict.value = false;
    loadError.value = '';
    saveError.value = '';
    notice.value = '';
    snapshot.value = undefined;
    changes.value = {};
    order.value = [];
    endDrag();
    closeEditor();
    if (!client) {
      loadError.value = t('host-unavailable', '当前宿主未启用小铃铛配置。');
      return;
    }
    const request = new AbortController();
    onCleanup(() => request.abort());
    loading.value = true;
    try {
      const result = await client.management(request.signal);
      if (!request.signal.aborted) applySnapshot(result);
    } catch (error) {
      if (!request.signal.aborted) loadError.value = errorText(error);
    } finally {
      if (!request.signal.aborted) loading.value = false;
    }
  },
  { immediate: true, flush: 'sync' },
);
onScopeDispose(() => {
  saveRequest?.abort();
  reloadRequest?.abort();
});

function move(sourceKey: string, targetKey: string | undefined) {
  if (saving.value || !targetKey || sourceKey === targetKey) return;
  const keys = displayed.value.map(({ key }) => key);
  const from = keys.indexOf(sourceKey);
  const to = keys.indexOf(targetKey);
  if (from < 0 || to < 0) return;
  keys.splice(from, 1);
  keys.splice(to, 0, sourceKey);
  order.value = keys;
  notice.value = '';
}

function dragStarted(event: DragEvent, key: string) {
  if (saving.value || !event.dataTransfer) return;
  event.dataTransfer.effectAllowed = 'move';
  event.dataTransfer.setData('text/plain', key);
  dragKey.value = key;
}

function dragOver(event: DragEvent, key: string) {
  if (!dragKey.value || saving.value) return;
  event.preventDefault();
  hoveredKey.value = key;
}

function drop(event: DragEvent, key: string) {
  if (!dragKey.value) return;
  event.preventDefault();
  move(dragKey.value, key);
  endDrag();
}

function endDrag() {
  dragKey.value = undefined;
  hoveredKey.value = undefined;
}

function change(key: string, value: BusinessNotificationSourceSettings) {
  const original = snapshot.value?.business[key];
  if (JSON.stringify(original) === JSON.stringify(value)) delete changes.value[key];
  else changes.value[key] = value;
  notice.value = '';
}

function toggle(key: string, enabled: boolean) {
  const value = valueFor(key);
  if (value?.countTarget && value.displayTarget) change(key, { ...value, enabled });
}

function openEditor(key: string) {
  const value = valueFor(key);
  if (!value || saving.value) return;
  editorKey.value = key;
  editor.value = { ...value };
}

function closeEditor() {
  editorKey.value = undefined;
  editor.value = undefined;
}

function applyEditor() {
  if (!editorKey.value || !editor.value || !validEditor.value) return;
  const value = { ...editor.value, title: editor.value.title?.trim() || null };
  change(editorKey.value, value);
  closeEditor();
}

async function save() {
  const client = configuration?.client.value;
  if (!client || !snapshot.value || !dirty.value || saving.value || editor.value || conflict.value) return;
  const request = new AbortController();
  saveRequest = request;
  saving.value = true;
  saveError.value = '';
  notice.value = '';
  try {
    const result = await client.save(
      {
        version: snapshot.value.version,
        order: displayed.value.map(({ key }) => key),
        business: changes.value,
      },
      request.signal,
    );
    if (request.signal.aborted) return;
    applySnapshot(result);
    configuration.refresh();
    notice.value = t('saved', '配置已保存');
  } catch (error) {
    if (!request.signal.aborted) {
      conflict.value = normalizeError(error).status === 409;
      saveError.value = conflict.value
        ? t('conflict', '其他管理员已保存新版本。草稿已保留，请加载新版本后核对并保存。')
        : errorText(error);
    }
  } finally {
    if (!request.signal.aborted) saving.value = false;
  }
}

async function reloadVersion() {
  const client = configuration?.client.value;
  if (!client || !snapshot.value || saving.value || editor.value) return;
  const request = new AbortController();
  reloadRequest = request;
  saving.value = true;
  const previous = snapshot.value;
  const draft = changes.value;
  const previousOrder = initialOrder.value;
  const draftOrder = displayed.value.map(({ key }) => key);
  try {
    const result = await client.management(request.signal);
    if (request.signal.aborted) return;
    snapshot.value = result;
    const latestOrder = initialOrder.value;
    const latestKeys = new Set(latestOrder);
    const survivingOrder = draftOrder.filter((key) => latestKeys.has(key));
    const survivingKeys = new Set(survivingOrder);
    const priorOrder = previousOrder.filter((key) => latestKeys.has(key));
    order.value =
      survivingOrder.join() === priorOrder.join()
        ? latestOrder
        : latestOrder.map((key) => (survivingKeys.has(key) ? survivingOrder.shift()! : key));
    changes.value = {};
    let discarded = 0;
    for (const [key, setting] of Object.entries(draft)) {
      const latest = result.business[key];
      const before = previous.business[key];
      if (!latest || !before) {
        discarded++;
        continue;
      }
      const rebased = {
        enabled: setting.enabled !== before.enabled ? setting.enabled : latest.enabled,
        title: setting.title !== before.title ? setting.title : latest.title,
        icon: setting.icon !== before.icon ? setting.icon : latest.icon,
        countTarget: setting.countTarget !== before.countTarget ? setting.countTarget : latest.countTarget,
        displayTarget:
          setting.displayTarget !== before.displayTarget ? setting.displayTarget : latest.displayTarget,
      };
      const targets = availableChoices(
        sources.value.find((source) => source.key === key),
        result.choices.find((choice) => choice.key === key),
      );
      if (
        !targets.counts.some(({ id }) => id === rebased.countTarget) ||
        !targets.displays.some(({ id }) => id === rebased.displayTarget)
      ) {
        discarded++;
        continue;
      }
      change(key, rebased);
    }
    conflict.value = false;
    saveError.value = '';
    notice.value = discarded
      ? t(
          'version-loaded-discarded',
          '已加载新版本。{count} 项草稿因来源或选项不可用已移除，请核对后保存。',
          {
            count: discarded,
          },
        )
      : t('version-loaded', '已加载新版本并保留草稿，请核对后保存。');
  } catch (error) {
    if (!request.signal.aborted) saveError.value = errorText(error);
  } finally {
    if (!request.signal.aborted) saving.value = false;
  }
}
</script>

<template>
  <main class="notification-settings">
    <div v-if="loadError" class="notification-settings__feedback">
      <UiError :message="loadError" />
      <UiButton @click="revision++">{{ t('retry', '重试') }}</UiButton>
    </div>
    <UiSpin v-if="loading" />
    <div v-else-if="snapshot" class="notification-settings__panels">
      <section class="notification-settings__panel" :aria-labelledby="listHeading">
        <header class="notification-settings__list-header">
          <h1 :id="listHeading">{{ t('sources', '板块来源') }}</h1>
          <UiButton
            type="primary"
            :loading="saving"
            :disabled="!dirty || Boolean(editor) || conflict"
            @click="save"
          >
            {{ t('save', '保存配置') }}
          </UiButton>
        </header>
        <div v-if="saveError" class="notification-settings__feedback">
          <UiError :message="saveError" />
          <UiButton v-if="conflict" :loading="saving" :disabled="Boolean(editor)" @click="reloadVersion">
            {{ t('reload-version', '保留草稿并加载新版本') }}
          </UiButton>
        </div>
        <p v-if="notice" role="status" class="notification-settings__notice">{{ notice }}</p>
        <div v-if="displayed.length" class="notification-settings__list" role="table">
          <div class="notification-settings__row notification-settings__row--heading" role="row">
            <span role="columnheader">{{ t('source-name', '来源名称') }}</span>
            <span role="columnheader">{{ t('ownership', '来源归属') }}</span>
            <span role="columnheader">{{ t('enabled', '启用') }}</span>
          </div>
          <div
            v-for="(source, index) in displayed"
            :key="source.key"
            role="row"
            class="notification-settings__row"
            :class="{
              'notification-settings__row--drop': hoveredKey === source.key && dragKey !== source.key,
            }"
            @dragover="dragOver($event, source.key)"
            @drop="drop($event, source.key)"
          >
            <div class="notification-settings__source" role="cell">
              <button
                type="button"
                class="notification-settings__grip"
                :draggable="!saving"
                :title="t('reorder', '拖动排序，也可使用方向键')"
                :aria-label="t('move-source', '调整 {name} 的顺序', { name: sourceTitle(source) })"
                @dragstart="dragStarted($event, source.key)"
                @dragend="endDrag"
                @keydown.up.prevent="move(source.key, displayed[index - 1]?.key)"
                @keydown.down.prevent="move(source.key, displayed[index + 1]?.key)"
              >
                <UiIcon name="grip-vertical" aria-hidden="true" />
              </button>
              <UiIcon
                :name="valueFor(source.key)?.icon ?? source.iconName"
                class="notification-settings__source-icon"
              />
              <span class="notification-settings__name">{{ sourceTitle(source) }}</span>
            </div>
            <span
              v-if="platformNotificationSourceKeys.has(source.key)"
              class="notification-settings__owner"
              role="cell"
            >
              <UiIcon name="lock" aria-hidden="true" /> {{ t('platform-managed', '平台管理') }}
            </span>
            <span v-else class="notification-settings__owner" role="cell">{{
              t('business', '业务系统')
            }}</span>
            <div class="notification-settings__controls" role="cell">
              <span
                v-if="platformNotificationSourceKeys.has(source.key)"
                class="notification-settings__locked"
              >
                {{ t('host-managed', '宿主启用') }}
              </span>
              <template v-else>
                <UiSwitch
                  :checked="valueFor(source.key)?.enabled"
                  :disabled="
                    saving || !valueFor(source.key)?.countTarget || !valueFor(source.key)?.displayTarget
                  "
                  :aria-label="t('enable-source', '启用 {name}', { name: sourceTitle(source) })"
                  @update:checked="toggle(source.key, $event)"
                />
                <UiButton
                  class="notification-settings__edit"
                  type="text"
                  icon-name="edit"
                  icon-only
                  :title="t('edit', '编辑来源')"
                  :aria-label="t('edit-source', '编辑 {name}', { name: sourceTitle(source) })"
                  :disabled="saving"
                  @click="openEditor(source.key)"
                />
              </template>
              <div class="notification-settings__arrows">
                <UiButton
                  type="text"
                  size="small"
                  icon-name="up"
                  icon-only
                  :aria-label="t('move-up', '上移 {name}', { name: sourceTitle(source) })"
                  :disabled="saving || index === 0"
                  @click="move(source.key, displayed[index - 1]?.key)"
                />
                <UiButton
                  type="text"
                  size="small"
                  icon-name="down"
                  icon-only
                  :aria-label="t('move-down', '下移 {name}', { name: sourceTitle(source) })"
                  :disabled="saving || index === displayed.length - 1"
                  @click="move(source.key, displayed[index + 1]?.key)"
                />
              </div>
            </div>
          </div>
        </div>
        <UiEmpty v-else :description="t('no-sources', '当前宿主没有已注册的来源')" />
      </section>
      <section
        class="notification-settings__panel notification-settings__panel--preview"
        :aria-labelledby="previewHeading"
      >
        <h2 :id="previewHeading">
          {{ t('preview', '面板预览') }} <small>{{ t('sample-data', '示例数据') }}</small>
        </h2>
        <div class="notification-settings__preview">
          <WorkbenchNotifications
            v-if="previewSources.length && session"
            :session="session"
            :menus="[]"
            :sections="previewSources"
            :connected="false"
            preview
            preview-selected-key="platform.announcement_board.pending"
            :preview-editing-key="editorKey"
          />
          <UiEmpty v-else :description="t('no-enabled-sources', '没有可预览的已启用来源')" />
        </div>
      </section>
    </div>
    <RecordDetailDrawer
      :open="Boolean(editor)"
      :title="t('edit', '编辑来源')"
      width="standard"
      dismissal="explicit"
      @close="closeEditor"
    >
      <template v-if="editor && editorSection">
        <div class="notification-settings__fields">
          <label>{{ t('display-name', '显示名称') }}</label>
          <UiInput
            :aria-label="t('display-name', '显示名称')"
            :value="editor.title ?? ''"
            :placeholder="sourceTitle(editorSection, true)"
            @update:value="editor.title = $event.slice(0, 80)"
          />
          <span class="notification-settings__field-label">{{ t('icon', '图标') }}</span>
          <UiIconPicker
            :model-value="editor.icon ?? null"
            :label="t('icon', '图标')"
            :default-option="{ name: editorSection.iconName, label: t('default-icon', '使用来源默认图标') }"
            :options="iconChoices"
            @update:model-value="editor.icon = $event"
          />
          <label :for="countField">{{ t('count-target', '角标统计') }}</label>
          <UiSelect
            :id="countField"
            :value="editor.countTarget"
            :options="countChoices"
            :allow-clear="false"
            @update:value="editor.countTarget = typeof $event === 'string' ? $event : null"
          />
          <label :for="displayField">{{ t('display-target', '面板展示') }}</label>
          <UiSelect
            :id="displayField"
            :value="editor.displayTarget"
            :options="displayChoices"
            :allow-clear="false"
            @update:value="editor.displayTarget = typeof $event === 'string' ? $event : null"
          />
          <p v-if="fullEntryHint" class="notification-settings__field-hint" role="status">
            {{ fullEntryHint }}
          </p>
          <details class="notification-settings__source-details">
            <summary>{{ t('source-info', '来源信息') }}</summary>
            <dl>
              <dt>{{ t('source-key', '来源标识') }}</dt>
              <dd>{{ editorSection.key }}</dd>
            </dl>
          </details>
        </div>
      </template>
      <template #operation>
        <div class="notification-settings__drawer-actions">
          <UiButton @click="closeEditor">{{ t('cancel', '取消') }}</UiButton>
          <UiButton type="primary" :disabled="!validEditor" @click="applyEditor">
            {{ t('apply', '应用') }}
          </UiButton>
        </div>
      </template>
    </RecordDetailDrawer>
  </main>
</template>

<style scoped>
.notification-settings {
  display: grid;
  gap: 16px;
  align-content: start;
  min-width: 0;
  min-height: 100%;
  padding: clamp(10px, 2vw, 24px);
  background: var(--muyun-page-bg);
}
.notification-settings__list-header {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: center;
  justify-content: space-between;
  margin-block-end: 12px;
  padding-inline: 5px;
}
.notification-settings__list-header h1 {
  margin: 0;
  font-size: 19px;
}
.notification-settings__panels {
  display: grid;
  grid-template-columns: minmax(0, 1.23fr) minmax(0, 1fr);
  gap: 16px;
}
.notification-settings__panel {
  min-width: 0;
  padding: 15px;
  border: 1px solid var(--muyun-border);
  border-radius: var(--muyun-radius-md, 8px);
  background: var(--muyun-surface);
}
.notification-settings__panel h2 {
  display: flex;
  align-items: baseline;
  gap: 16px;
  margin: 0 0 12px;
  padding: 4px 5px 14px;
  border-block-end: 1px solid var(--muyun-border);
  font-size: 19px;
}
.notification-settings__panel h2 small {
  color: var(--muyun-text-secondary);
  font-size: 13px;
  font-weight: 400;
}
.notification-settings__panel--preview h2 {
  padding-block-end: 4px;
  border-block-end: 0;
}
.notification-settings__preview {
  min-height: min(574px, 74dvh);
  padding: 4px;
  border-radius: var(--muyun-radius-control, 4px);
  background: color-mix(in srgb, var(--muyun-selected) 55%, var(--muyun-page-bg));
}
.notification-settings__row {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(85px, 0.85fr) minmax(146px, 1fr);
  min-height: clamp(52px, 6.4dvh, 68px);
  align-items: center;
  column-gap: 8px;
  padding-inline: 8px;
  border-block-end: 1px solid var(--muyun-border-subtle);
}
.notification-settings__row--heading {
  min-height: 46px;
  border-radius: var(--muyun-radius-control, 4px);
  background: var(--muyun-selected);
  font-weight: 600;
}
.notification-settings__row--heading > :first-child {
  padding-inline-start: 36px;
}
.notification-settings__row--drop {
  border-block-end-color: var(--muyun-primary);
  background: var(--muyun-hover);
}
.notification-settings__source,
.notification-settings__controls {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 8px;
}
.notification-settings__grip {
  display: grid;
  flex: none;
  width: 25px;
  height: 32px;
  place-items: center;
  border: 0;
  color: var(--muyun-text-muted);
  background: transparent;
  cursor: grab;
}
.notification-settings__grip :deep(svg) {
  width: 18px;
  height: 18px;
}
.notification-settings__source-icon {
  flex: none;
  color: var(--muyun-primary);
  font-size: 18px;
}
.notification-settings__name,
.notification-settings__owner {
  overflow-wrap: anywhere;
}
.notification-settings__owner,
.notification-settings__locked {
  color: var(--muyun-text-secondary);
}
.notification-settings__arrows {
  display: flex;
  margin-inline-start: auto;
}
.notification-settings__arrows :deep(button),
.notification-settings__edit {
  color: var(--muyun-text-secondary);
}
.notification-settings__feedback,
.notification-settings__fields {
  display: grid;
  gap: 10px;
}
.notification-settings__feedback {
  justify-items: start;
}
.notification-settings__panel > .notification-settings__feedback,
.notification-settings__notice {
  margin: 0 0 12px;
}
.notification-settings__notice {
  color: var(--muyun-text-secondary);
}
.notification-settings__source-details {
  margin-block-start: 6px;
  padding-block-start: 12px;
  border-block-start: 1px solid var(--muyun-border);
  color: var(--muyun-text-secondary);
}
.notification-settings__source-details summary {
  width: fit-content;
  cursor: pointer;
}
.notification-settings__source-details dl {
  margin: 8px 0 0;
}
.notification-settings__fields dd {
  margin: 2px 0 0;
  color: var(--muyun-text-secondary);
  overflow-wrap: anywhere;
}
.notification-settings__fields label,
.notification-settings__field-label {
  margin-block-start: 4px;
}
.notification-settings__field-hint {
  margin: 0;
  color: var(--muyun-text-secondary);
  font-size: 13px;
}
.notification-settings__drawer-actions {
  display: flex;
  justify-content: end;
  gap: 8px;
}
@media (hover: hover) and (pointer: fine) {
  .notification-settings__arrows {
    opacity: 0;
  }
  .notification-settings__row:is(:hover, :focus-within) .notification-settings__arrows {
    opacity: 1;
  }
}
@media (max-width: 930px) {
  .notification-settings__panels {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 520px) {
  .notification-settings__row {
    grid-template-columns: minmax(0, 1fr) minmax(68px, 0.46fr) 89px;
    column-gap: 4px;
    padding-inline: 3px;
  }
  .notification-settings__row--heading > :first-child {
    padding-inline-start: 22px;
  }
  .notification-settings__source,
  .notification-settings__controls {
    gap: 4px;
  }
  .notification-settings__locked,
  .notification-settings__owner {
    font-size: 11px;
  }
  .notification-settings__controls {
    flex-wrap: wrap;
    justify-content: end;
    max-width: 96px;
  }
  .notification-settings__grip {
    width: 18px;
  }
}
</style>
