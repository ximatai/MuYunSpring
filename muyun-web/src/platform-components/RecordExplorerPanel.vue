<script setup lang="ts">
import { useLanguageContext } from '@muyun/web-core';
import { computed, inject, nextTick, ref, watch } from 'vue';
import { UiButton, UiInput } from '@muyun/vue-ui-antdv';
import { MANAGEMENT_EXPLORER_COLUMN_CONTEXT } from './managementExplorerContext';
import ManagementPanelHeader from './ManagementPanelHeader.vue';
import RecordExplorerTools from './RecordExplorerTools.vue';

const language = useLanguageContext();

defineOptions({ name: 'RecordExplorerPanel' });

const props = withDefaults(
  defineProps<{
    title: string;
    /** Embedded in a drawer or an existing surface; spacing belongs to the host. */
    embedded?: boolean;
    subtitle?: string;
    refreshTitle?: string;
    refreshable?: boolean;
    refreshDisabled?: boolean;
    searchKeyword?: string;
    searchPlaceholder?: string;
    searchable?: boolean;
    collapseAction?: boolean;
    utilityPlacement?: 'header' | 'toolbar';
  }>(),
  {
    embedded: false,
    refreshTitle: undefined,
    refreshable: true,
    refreshDisabled: false,
    subtitle: undefined,
    searchKeyword: '',
    searchPlaceholder: undefined,
    searchable: true,
    collapseAction: true,
    utilityPlacement: 'header',
  },
);

const resolvedSearchPlaceholder = computed(
  () =>
    props.searchPlaceholder ??
    language.t('platform.screen.RecordExplorerPanel.searchPlaceholder', '搜索名称、编码或 ID'),
);

const emit = defineEmits<{
  'update:searchKeyword': [keyword: string];
  refresh: [];
}>();

defineSlots<{
  default?: () => unknown;
  footer?: () => unknown;
  title?: () => unknown;
  'title-extra'?: () => unknown;
  'utility-actions'?: () => unknown;
  actions?: () => unknown;
  editor?: () => unknown;
}>();

const searchExpanded = ref(props.searchKeyword.trim().length > 0);
const searchRoot = ref<HTMLElement>();
const searchVisible = computed(() => props.searchable && searchExpanded.value);
const explorerColumn = inject(MANAGEMENT_EXPLORER_COLUMN_CONTEXT, undefined);

watch(
  () => props.searchKeyword,
  (keyword) => {
    if (keyword.trim()) searchExpanded.value = true;
  },
);

function toggleSearch() {
  if (searchExpanded.value) {
    emit('update:searchKeyword', '');
    searchExpanded.value = false;
    return;
  }
  searchExpanded.value = true;
  focusSearchInput();
}

function handleSearchEscape() {
  emit('update:searchKeyword', '');
  searchExpanded.value = false;
}

async function focusSearchInput() {
  await nextTick();
  searchRoot.value?.querySelector('input')?.focus();
}
</script>

<template>
  <section class="record-explorer-panel" :class="{ 'record-explorer-panel--embedded': embedded }">
    <ManagementPanelHeader
      class="record-explorer-panel-header"
      :title="title"
      :subtitle="subtitle"
      :title-action-icon="refreshable && utilityPlacement === 'header' ? 'reload' : undefined"
      :title-action-title="
        refreshTitle ??
        language.t('platform.screen.RecordExplorerPanel.refresh-value', '刷新{value1}', { value1: title })
      "
      :title-action-disabled="refreshDisabled"
      @title-action="!refreshDisabled && emit('refresh')"
    >
      <template v-if="$slots.title" #title><slot name="title" /></template>
      <template v-if="$slots['title-extra']" #status>
        <slot name="title-extra" />
      </template>
      <template #actions>
        <div class="record-explorer-panel-actions">
          <RecordExplorerTools
            v-if="utilityPlacement === 'header'"
            :title="title"
            :searchable="searchable"
            :search-expanded="searchExpanded"
            :refreshable="false"
            :refresh-disabled="refreshDisabled"
            :refresh-title="
              refreshTitle ??
              language.t('platform.screen.RecordExplorerPanel.refresh-value', '刷新{value1}', {
                value1: title,
              })
            "
            @search="toggleSearch"
            @refresh="emit('refresh')"
            ><slot name="utility-actions"
          /></RecordExplorerTools>
          <UiButton
            v-if="collapseAction && explorerColumn?.collapsible.value && !explorerColumn.collapsed.value"
            class="record-explorer-panel-action"
            icon-name="menu-collapse"
            icon-only
            size="small"
            type="text"
            :title="
              language.t('platform.screen.RecordExplorerPanel.collapse-value', '收起{value1}', {
                value1: title,
              })
            "
            :aria-label="
              language.t('platform.screen.RecordExplorerPanel.collapse-value', '收起{value1}', {
                value1: title,
              })
            "
            @click="explorerColumn.collapse"
          />
          <slot name="actions" />
        </div>
      </template>
    </ManagementPanelHeader>

    <div v-if="utilityPlacement === 'toolbar'" class="record-explorer-toolbar">
      <slot name="utility-actions" />
      <RecordExplorerTools
        :title="title"
        :searchable="searchable"
        :search-expanded="searchExpanded"
        :refreshable="refreshable"
        :refresh-disabled="refreshDisabled"
        :refresh-title="
          refreshTitle ??
          language.t('platform.screen.RecordExplorerPanel.refresh-value', '刷新{value1}', { value1: title })
        "
        @search="toggleSearch"
        @refresh="emit('refresh')"
      />
    </div>
    <Transition name="record-explorer-search">
      <div v-if="searchVisible" ref="searchRoot" class="record-explorer-search">
        <UiInput
          :value="searchKeyword"
          allow-clear
          :placeholder="resolvedSearchPlaceholder"
          autofocus
          @update:value="emit('update:searchKeyword', $event)"
          @keydown.esc="handleSearchEscape"
        />
      </div>
    </Transition>

    <div class="record-explorer-panel-content">
      <slot />
    </div>

    <footer v-if="$slots.footer" class="record-explorer-panel-footer">
      <slot name="footer" />
    </footer>

    <slot name="editor" />
  </section>
</template>

<style scoped>
.record-explorer-panel {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  padding: var(--muyun-management-panel-padding-block, 10px)
    var(--muyun-management-panel-padding-inline, 12px);
  border: 1px solid var(--muyun-border);
  border-radius: 8px;
  background: var(--muyun-surface);
  overflow: hidden;
}

.record-explorer-panel--embedded {
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
}

.record-explorer-panel-header {
  flex: 0 0 auto;
  margin-bottom: var(--muyun-management-panel-content-gap, 8px);
}

.record-explorer-toolbar {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: var(--muyun-management-panel-content-gap, 8px);
}

.record-explorer-panel-actions {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 4px;
}

/* Header utilities share one compact hit area and one hover treatment. */
:deep(.record-explorer-panel-action.ant-btn) {
  width: 22px;
  min-width: 22px;
  height: 22px;
  padding: 0;
  border: 1px solid transparent;
  border-radius: 4px;
  color: var(--muyun-text-muted);
}

:deep(.record-explorer-panel-action.ant-btn-text:not(.ui-button--selected):not(:disabled):hover),
:deep(.record-explorer-panel-action.ant-btn-text:not(.ui-button--selected):not(:disabled):focus-visible) {
  border-color: var(--muyun-border-subtle);
  background: var(--muyun-hover);
  color: var(--muyun-text);
}

/* Creation in an explorer header is navigation, not the page primary action. */
:deep(.record-explorer-panel-create-action.ant-btn) {
  width: 28px;
  min-width: 28px;
  height: 28px;
  padding: 0;
  border-radius: 999px;
}

.record-explorer-search {
  display: flex;
  flex: 0 0 auto;
  min-width: 0;
  margin-bottom: var(--muyun-management-panel-content-gap, 8px);
  overflow: hidden;
}

.record-explorer-search-enter-active,
.record-explorer-search-leave-active {
  max-height: 40px;
  transition:
    max-height 0.16s ease,
    margin-bottom 0.16s ease,
    opacity 0.16s ease,
    transform 0.16s ease;
}

.record-explorer-search-enter-from,
.record-explorer-search-leave-to {
  max-height: 0;
  margin-bottom: 0;
  opacity: 0;
  transform: translateY(-4px);
}

.record-explorer-search-enter-to,
.record-explorer-search-leave-from {
  max-height: 40px;
  margin-bottom: var(--muyun-management-panel-content-gap, 8px);
  opacity: 1;
  transform: translateY(0);
}

.record-explorer-search :deep(.ant-input) {
  width: 100%;
}

.record-explorer-panel-content {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}

.record-explorer-panel-content > :slotted(*) {
  flex: 1 1 auto;
  min-height: 0;
}

.record-explorer-panel-footer {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  min-height: 32px;
  margin-top: var(--muyun-management-panel-content-gap, 8px);
  padding-top: 8px;
  border-top: 1px solid var(--muyun-border-subtle);
}
</style>
