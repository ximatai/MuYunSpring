<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue';
import { useWorkspaceDetailSurface } from '@muyun/platform-components';
import { useLanguageContext } from '@muyun/web-core';
import {
  confirmAction,
  UiButton,
  UiCheckbox,
  UiEmpty,
  UiInput,
  UiModal,
  UiSelect,
} from '@muyun/vue-ui-antdv';
import type { RolePermissionAction } from '@muyun/web-contracts';
import type { createRoleGrantClient } from './roleGrantClient';
import {
  applyShortcut,
  setDefaultScope,
  restoreScope,
  isScopeException,
  defaultKey,
  permissionKey,
  scopeKeys,
  setGranted,
  type PermissionDraft,
  type PermissionRow,
  type PermissionSummary,
  type Shortcut,
  type ScopeKey,
} from './rolePermissionDraft';
import { permissionModuleLabels, rolePresentation } from './rolePresentation';
import RoleScopeEditor from './RoleScopeEditor.vue';
import RolePermissionCell from './RolePermissionCell.vue';

const props = defineProps<{
  draft: PermissionDraft;
  restrictedAt?: Record<string, string>;
  summary: PermissionSummary;
  client: ReturnType<typeof createRoleGrantClient>;
  tab: 'permissions' | 'scopes';
  disabled: boolean;
}>();
const matrix = ref<HTMLElement>();
const narrow = useWorkspaceDetailSurface(matrix, 761);
const moduleName = computed(() => permissionModuleLabels(props.draft.rows));
const language = useLanguageContext();
const t = language.t;
const { scopeTitle, actionTitle, scopeLabel, defaultFields } = rolePresentation(language);
const keyword = defineModel<string>('keyword', { required: true });
const filter = defineModel<string>('filter', { required: true });
const application = defineModel<string>('application', { required: true });
const selected = ref(new Set<string>());
const expanded = ref(new Set<string>());
const editing = shallowRef<RolePermissionAction>();
const addException = ref(false);
const exportView = shallowRef<RolePermissionAction>();
const actionLabels = computed(() => ({
  menu: t('platform.action.menu', '菜单访问'),
  view: t('platform.action.view', '查看'),
  create: t('platform.action.create', '新建'),
  update: t('platform.action.update', '编辑'),
  delete: t('platform.action.delete', '删除'),
  export: t('platform.action.export', '导出'),
}));
const columns = computed(() => Object.entries(actionLabels.value).map(([code, title]) => ({ code, title })));
const filters = computed(() => [
  { value: 'all', label: t('platform.role.all-modules', '全部模块') },
  { value: 'granted', label: t('platform.role.granted', '已授权') },
  { value: 'modified', label: t('platform.role.changed', '有修改') },
]);
const applications = computed(() =>
  Array.from(
    new Map(
      props.draft.rows
        .filter((r) => r.applicationAlias)
        .map((r) => [
          r.applicationAlias!,
          { value: r.applicationAlias!, label: r.applicationTitle || r.applicationAlias! },
        ]),
    ).values(),
  ),
);
const shortcuts = computed(
  () =>
    [
      {
        code: 'read',
        label: t('platform.role.add-read', '添加只读'),
        help: t('platform.role.add-read-info', '勾选{menu}和{view}，保留其他选择', actionLabels.value),
      },
      {
        code: 'edit',
        label: t('platform.role.add-edit', '添加编辑'),
        help: t(
          'platform.role.add-edit-info',
          '勾选{menu}、{view}、{create}和{update}，保留其他选择',
          actionLabels.value,
        ),
      },
      {
        code: 'clear',
        label: t('platform.role.clear', '清空授权'),
        help: t('platform.role.clear-info', '取消所选模块的全部权限，包括更多动作'),
      },
    ] as const,
);
function byCode(row: PermissionRow, code: string) {
  return row.actions.find(
    (a) => a.actionCode === code && (!a.permissionActionCode || a.permissionActionCode === code),
  );
}
const details = computed(() =>
  props.draft.rows.map((row) => {
    const common = columns.value.map((col) => byCode(row, col.code));
    const extra = row.actions.filter((a) => !common.includes(a));
    const view = byCode(row, 'view');
    const menu = byCode(row, 'menu');
    return {
      row,
      common,
      extra,
      view,
      menu,
      exportWarning: byCode(row, 'export')?.granted && !view?.granted,
      menuWarning: view?.granted && menu && !menu.granted,
      invalid: row.actions.some((a) => props.summary.invalid.includes(a)),
    };
  }),
);
const filtered = computed(() => {
  const q = keyword.value.trim().toLocaleLowerCase();
  return details.value.filter(
    ({ row }) =>
      (!application.value || row.applicationAlias === application.value) &&
      (filter.value !== 'granted' || row.actions.some((a) => a.granted)) &&
      (filter.value !== 'modified' || props.summary.modules.has(row.moduleAlias)) &&
      (!q ||
        [
          row.title,
          row.moduleAlias,
          row.applicationTitle,
          row.applicationAlias,
          ...row.actions.map(actionTitle),
        ]
          .join(' ')
          .toLocaleLowerCase()
          .includes(q)),
  );
});
// Rendering is incremental. A bulk operation always targets the filtered business rows, including those below the fold.
const chunk = 24;
const displayLimit = ref(chunk);
const viewport = ref<HTMLElement>();
const displayed = computed(() => filtered.value.slice(0, displayLimit.value));
function showMore() {
  displayLimit.value = Math.min(filtered.value.length, displayLimit.value + chunk);
}
function scroll() {
  const el = viewport.value;
  if (
    el &&
    el.scrollHeight - el.scrollTop - el.clientHeight < 180 &&
    displayLimit.value < filtered.value.length
  )
    showMore();
}
const selectedRows = computed(() =>
  filtered.value.map((d) => d.row).filter((r) => selected.value.has(r.moduleAlias)),
);
const canClear = computed(() =>
  selectedRows.value.some((row) => row.actions.some((action) => action.granted)),
);
watch([keyword, filter, application], () => {
  selected.value.clear();
  displayLimit.value = chunk;
  if (viewport.value) viewport.value.scrollTop = 0;
});
watch(
  () => props.draft,
  () => {
    selected.value.clear();
    expanded.value.clear();
    editing.value = undefined;
    exportView.value = undefined;
    addException.value = false;
  },
);
function toggle(items: Set<string>, key: string, checked: boolean) {
  if (checked) items.add(key);
  else items.delete(key);
}
function selectVisible(value: boolean) {
  for (const { row } of filtered.value) toggle(selected.value, row.moduleAlias, value);
}
async function shortcut(rows: PermissionRow[], code: Shortcut) {
  if (props.disabled) return;
  const draft = props.draft;
  if (code === 'clear') {
    const affected = rows
      .map((row) => ({ row, actions: row.actions.filter((action) => action.granted) }))
      .filter(({ actions }) => actions.length);
    if (!affected.length) return;
    const affectedModules = new Set(affected.map(({ row }) => row.moduleAlias));
    const includesExtra = details.value.some(
      ({ row, extra }) => affectedModules.has(row.moduleAlias) && extra.some((action) => action.granted),
    );
    const confirmed = await confirmAction(
      {
        title: t('platform.role.clear-title', '清空 {modules} 个模块的 {actions} 项授权？', {
          modules: affected.length,
          actions: affected.reduce((total, { actions }) => total + actions.length, 0),
        }),
        content: includesExtra
          ? t('platform.role.clear-body', '包括更多动作中的授权。核对并保存后生效。')
          : t('platform.role.clear-after-save', '核对并保存后生效。'),
        details: {
          title: t('platform.role.clear-detail', '将移除的授权'),
          expanded: affected.length <= 3,
          lines: affected.map(({ row, actions }) =>
            [moduleName.value(row.moduleAlias, true), actions.map(actionTitle).join(' / ')]
              .filter(Boolean)
              .join(' · '),
          ),
        },
        okText: t('platform.role.clear', '清空授权'),
        danger: true,
      },
      language,
    );
    if (!confirmed || props.disabled || draft !== props.draft) return;
  }
  applyShortcut(draft, rows, code);
}
function grant(row: PermissionRow, action: RolePermissionAction, checked: boolean) {
  if (props.disabled) return;
  setGranted(props.draft, action, checked);
  if (!checked) return;
  if (action.dataAuth && !defaultKey(action) && !action.dataScopePolicy) editing.value = action;
  const view = byCode(row, 'view');
  if (action.actionCode === 'export' && view && !view.granted) exportView.value = view;
}
function includeView() {
  if (exportView.value && !props.disabled) setGranted(props.draft, exportView.value, true);
  exportView.value = undefined;
}
const options = computed(() =>
  props.draft.catalog.options
    .filter((o) => o.allowedAsDefault)
    .map((o) => ({ value: o.code, label: scopeTitle(o.code) })),
);
function setDefault(key: ScopeKey, value: unknown) {
  if (!props.disabled) setDefaultScope(props.draft, key, value);
}
const scoped = computed(() =>
  props.draft.rows.flatMap((row) =>
    row.actions.filter((a) => a.granted && a.dataAuth).map((action) => ({ row, action })),
  ),
);
const exceptions = computed(() => scoped.value.filter(({ action }) => isScopeException(action)));
const countFor = (field: ScopeKey) =>
  scoped.value.filter(
    ({ action }) => defaultKey(action) === field && action.dataScopePolicy === 'roleDefault',
  ).length;
</script>

<template>
  <div ref="matrix" class="matrix" :class="{ narrow }">
    <div v-show="tab === 'permissions'" class="permissions">
      <div class="tools">
        <UiInput
          v-model:value="keyword"
          type="search"
          allow-clear
          :placeholder="t('platform.role.find-module', '搜索模块或动作')"
          :aria-label="t('platform.role.find-module', '搜索模块或动作')"
        />
        <UiSelect
          v-if="applications.length > 1"
          class="module-filter"
          show-search
          :value="application || undefined"
          :options="applications"
          :aria-label="t('platform.role.all-apps', '全部应用')"
          :placeholder="t('platform.role.all-apps', '全部应用')"
          @update:value="application = String($event ?? '')"
        />
        <UiSelect
          class="module-filter"
          :options="filters"
          :value="filter"
          :allow-clear="false"
          :aria-label="t('platform.role.filter', '筛选模块')"
          @update:value="filter = String($event)"
        />
        <span>{{ t('platform.role.module-count', '{count} 个模块', { count: filtered.length }) }}</span>
      </div>
      <div v-if="selectedRows.length" class="shortcuts">
        <strong>{{
          t('platform.role.selected-modules', '选中 {count} 个模块', { count: selectedRows.length })
        }}</strong>
        <UiButton class="deselect" type="link" size="small" @click="selected.clear()">
          {{ t('platform.role.clear-selection', '取消选择') }}
        </UiButton>
        <UiButton
          v-for="s in shortcuts"
          :key="s.code"
          size="small"
          :title="s.help"
          :danger="s.code === 'clear'"
          :disabled="disabled || (s.code === 'clear' && !canClear)"
          @click="shortcut(selectedRows, s.code)"
        >
          {{ s.label }}
        </UiButton>
      </div>
      <div v-if="filtered.length" ref="viewport" class="scroll" @scroll.passive="scroll">
        <table>
          <thead>
            <tr>
              <th scope="col" class="module">
                <UiCheckbox
                  class="module-check"
                  :aria-label="t('platform.role.select-visible', '选择当前筛选的全部模块')"
                  :checked="selectedRows.length === filtered.length"
                  :indeterminate="!!selectedRows.length && selectedRows.length < filtered.length"
                  :disabled="disabled"
                  @change="selectVisible"
                >
                  {{ t('platform.role.module', '模块') }}
                </UiCheckbox>
              </th>
              <th v-for="col in columns" :key="col.code" scope="col">{{ col.title }}</th>
              <th scope="col">{{ t('platform.role.more-actions', '更多动作') }}</th>
            </tr>
          </thead>
          <tbody
            v-for="({ row, common, extra, view, menu, exportWarning, menuWarning, invalid }, i) in displayed"
            :key="row.moduleAlias"
            :data-module="row.moduleAlias"
            :class="{ changed: summary.modules.has(row.moduleAlias) }"
          >
            <tr
              v-if="row.applicationAlias && row.applicationAlias !== filtered[i - 1]?.row.applicationAlias"
              class="app"
            >
              <th scope="rowgroup" colspan="8">{{ row.applicationTitle || row.applicationAlias }}</th>
            </tr>
            <tr class="module-row">
              <th scope="row" class="module" :style="{ '--indent': Math.min(3, row.depth) * 12 + 'px' }">
                <UiCheckbox
                  class="module-check"
                  :aria-label="
                    t('platform.role.select-module', '选择模块 {name}', { name: moduleName(row.moduleAlias) })
                  "
                  :checked="selected.has(row.moduleAlias)"
                  :disabled="disabled"
                  @change="toggle(selected, row.moduleAlias, $event)"
                >
                  <span :title="row.moduleAlias">{{ moduleName(row.moduleAlias) }}</span>
                </UiCheckbox>
                <small v-if="restrictedAt?.[row.moduleAlias]" class="module-restriction">{{
                  t('platform.role.module-restricted', '「{target}」及下级受限', {
                    target: restrictedAt[row.moduleAlias]!,
                  })
                }}</small>
              </th>
              <td v-for="(action, j) in common" :key="columns[j]!.code" :class="{ blank: !action }">
                <RolePermissionCell
                  :show-title="narrow"
                  :action="action"
                  :module-title="moduleName(row.moduleAlias)"
                  :draft="draft"
                  :disabled="disabled"
                  @grant="(a, checked) => grant(row, a, checked)"
                  @edit="editing = $event"
                />
              </td>
              <td class="more">
                <UiButton
                  type="text"
                  size="small"
                  :aria-label="
                    moduleName(row.moduleAlias) + ' · ' + t('platform.role.more-actions', '更多动作')
                  "
                  :icon-name="expanded.has(row.moduleAlias) ? 'up' : 'down'"
                  :aria-expanded="expanded.has(row.moduleAlias)"
                  @click="toggle(expanded, row.moduleAlias, !expanded.has(row.moduleAlias))"
                >
                  <template v-if="extra.length">
                    {{ narrow ? t('platform.role.more', '更多') : '' }}
                    {{ extra.filter((a) => a.granted).length }} / {{ extra.length }}
                  </template>
                  <template v-else>{{ t('platform.role.quick', '快捷') }}</template>
                </UiButton>
              </td>
            </tr>
            <tr v-if="exportWarning || menuWarning || invalid" class="notes">
              <td colspan="8">
                <span v-if="invalid">{{
                  t('platform.role.incomplete', '有动作缺少有效范围，请在数据范围中补全。')
                }}</span>
                <span v-if="exportWarning"
                  >{{ t('platform.role.view-required', '导出还需要查看权限，可由其他角色提供。')
                  }}<UiButton
                    v-if="view && !disabled"
                    type="link"
                    size="small"
                    @click="grant(row, view, true)"
                    >{{ t('platform.role.add-view', '补充查看') }}</UiButton
                  ></span
                >
                <span v-if="menuWarning"
                  >{{ t('platform.role.menu-required', '已可查看，当前角色未开放菜单入口。')
                  }}<UiButton
                    v-if="menu && !disabled"
                    type="link"
                    size="small"
                    @click="grant(row, menu, true)"
                    >{{ t('platform.role.add-menu', '补充菜单') }}</UiButton
                  ></span
                >
              </td>
            </tr>
            <tr v-if="expanded.has(row.moduleAlias)" class="details">
              <td colspan="8">
                <div v-if="extra.length" class="other-actions">
                  <RolePermissionCell
                    v-for="a in extra"
                    :key="permissionKey(a)"
                    show-title
                    :action="a"
                    :module-title="moduleName(row.moduleAlias)"
                    :draft="draft"
                    :disabled="disabled"
                    @grant="(action, checked) => grant(row, action, checked)"
                    @edit="editing = $event"
                  />
                </div>
                <div v-if="!disabled" class="row-tools">
                  <span>{{ t('platform.role.current-module', '本模块') }}</span>
                  <UiButton
                    v-for="s in shortcuts"
                    :key="s.code"
                    size="small"
                    type="link"
                    :title="s.help"
                    :danger="s.code === 'clear'"
                    :disabled="s.code === 'clear' && !row.actions.some((a) => a.granted)"
                    @click="shortcut([row], s.code)"
                  >
                    {{ s.label }}
                  </UiButton>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
        <UiButton v-if="displayed.length < filtered.length" type="link" @click="showMore">
          {{
            t('platform.role.more-modules', '加载更多模块（已显示 {shown} / {total}）', {
              shown: displayed.length,
              total: filtered.length,
            })
          }}
        </UiButton>
      </div>
      <UiEmpty v-else :description="t('platform.role.no-modules', '没有匹配的模块')" />
    </div>
    <div v-show="tab === 'scopes'" class="scopes">
      <h3>{{ t('platform.role.defaults', '角色默认范围') }}</h3>
      <p>{{ t('platform.role.default-hint', '仅影响跟随默认范围的动作。') }}</p>
      <div class="default-fields">
        <label v-for="field in scopeKeys" :key="field">
          <span>{{ defaultFields()[field] }}</span>
          <UiSelect
            :disabled="disabled"
            :options="options"
            :allow-clear="false"
            :value="draft.defaults[field]"
            :aria-label="defaultFields()[field]"
            :placeholder="t('platform.role.choose-scope', '选择数据范围')"
            @update:value="setDefault(field, $event)"
          />
          <small>{{
            t('platform.role.follow-count', '{count} 个动作跟随', { count: countFor(field) })
          }}</small>
        </label>
      </div>
      <div class="exception-title">
        <h3>{{ t('platform.role.exceptions', '单独设置') }} · {{ exceptions.length }}</h3>
        <UiButton
          icon-name="plus"
          :disabled="disabled || exceptions.length === scoped.length"
          @click="addException = true"
        >
          {{ t('platform.role.add-exception', '添加例外') }}
        </UiButton>
      </div>
      <p v-if="!disabled && exceptions.some(({ action }) => !defaultKey(action))">
        {{ t('platform.role.exception-help', '必须单独设置的动作不能恢复默认，可在功能权限中取消授权。') }}
      </p>
      <div v-for="{ row, action } in exceptions" :key="permissionKey(action)" class="exception">
        <div>
          <strong>{{ moduleName(row.moduleAlias) }}</strong> · {{ actionTitle(action) }}
        </div>
        <UiButton
          type="link"
          :disabled="disabled"
          :danger="summary.invalid.includes(action)"
          @click="editing = action"
        >
          {{ scopeLabel(action, draft.defaults, draft.moduleCatalogs.get(action.moduleAlias)) }}
        </UiButton>
        <UiButton
          v-if="defaultKey(action)"
          size="small"
          type="text"
          :disabled="disabled"
          @click="restoreScope(action)"
        >
          {{ t('platform.role.reset-scope', '恢复默认范围') }}
        </UiButton>
        <small v-else>{{ t('platform.role.required', '必须单独设置') }}</small>
      </div>
      <UiEmpty
        v-if="!exceptions.length"
        :description="t('platform.role.no-exceptions', '还没有单独设置范围的动作')"
      />
    </div>
    <RoleScopeEditor
      v-if="editing || addException"
      :draft="draft"
      :client="client"
      :action="editing"
      :allow-pick="addException"
      @close="
        editing = undefined;
        addException = false;
      "
    />
    <UiModal
      :open="!!exportView"
      :title="t('platform.role.export-title', '同时开启查看权限？')"
      :confirm-text="t('platform.role.add-view', '补充查看')"
      :cancel-text="t('platform.role.only-export', '只添加导出')"
      @confirm="includeView"
      @cancel="exportView = undefined"
    >
      {{
        t('platform.role.export-help', '导出时还会校验查看权限。若其他角色已提供查看权限，可以只添加导出。')
      }}
    </UiModal>
  </div>
</template>
<style scoped>
.module-restriction {
  text-wrap: balance;
  display: block;
  white-space: normal;
  color: var(--muyun-warning-text);
  overflow-wrap: anywhere;
}
.matrix {
  height: 100%;
  min-height: 0;
}
.permissions,
.scopes {
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.tools,
.shortcuts,
.row-tools,
.exception,
.exception-title {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
.tools {
  padding: 12px 0;
}
.tools > :first-child {
  flex: 1 1 190px;
  max-width: 340px;
  min-width: 0;
}
.tools :deep(.module-filter) {
  min-width: 125px;
}
.tools > span:last-child {
  margin-inline-start: auto;
  color: var(--muyun-text-muted);
  font-size: 13px;
}
.shortcuts {
  margin-bottom: 12px;
  font-size: 13px;
  color: var(--muyun-text-muted);
  padding: 8px 12px;
  background: var(--muyun-selected);
  border-radius: 6px;
}
.deselect {
  margin-inline-end: auto;
}
.shortcuts strong {
  color: var(--muyun-primary);
}
.scroll,
.scopes {
  overflow: auto;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}
table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  table-layout: fixed;
  line-height: 1.5;
  font-size: 13px;
}
th,
td {
  font-weight: 400;
  text-align: center;
  padding: 8px 4px;
  border-bottom: 1px solid var(--muyun-border-subtle);
  overflow-wrap: anywhere;
}
thead th {
  position: sticky;
  top: 0;
  z-index: 2;
  background: var(--muyun-page-bg);
  height: 40px;
  font-weight: 500;
}
thead th:last-child {
  width: 88px;
}
.module {
  text-align: left;
  padding-inline-start: calc(16px + var(--indent, 0px));
  width: 20%;
}
.module .module-check {
  align-items: center;
}
.app th {
  background: var(--muyun-hover-subtle);
  color: var(--muyun-text-muted);
  padding: 6px 16px;
  text-align: left;
  font-size: 12px;
  font-weight: 600;
}
.module-row:hover,
.details {
  background: var(--muyun-hover-subtle);
}
.changed .module {
  box-shadow: inset 3px 0 var(--muyun-primary);
}
.notes td {
  text-align: left;
  color: var(--muyun-text-muted);
  font-size: 12px;
  padding: 4px 16px;
  background: var(--muyun-page-bg);
}
.notes span {
  margin-right: 10px;
}
.details td {
  padding: 10px 20px 10px 40px;
  text-align: left;
}
.other-actions {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
  gap: 10px;
}
.row-tools {
  color: var(--muyun-text-muted);
  margin-top: 4px;
}
.scopes {
  padding: 12px 0;
  display: block;
}
h3 {
  font-size: 16px;
  margin: 0;
  font-weight: 600;
}
p,
small {
  color: var(--muyun-text-muted);
  font-size: 13px;
  line-height: 1.6;
}
p {
  margin: 6px 0 18px;
}
.default-fields {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 190px), 1fr));
  gap: 16px;
  margin-bottom: 28px;
}
.default-fields label {
  display: grid;
  gap: 8px;
  background: var(--muyun-hover-subtle);
  padding: 16px;
  border-radius: 8px;
}
.exception-title {
  justify-content: space-between;
}
.exception {
  padding: 10px 0;
  border-top: 1px solid var(--muyun-border);
  font-size: 14px;
}
.exception > div {
  flex: 1;
  min-width: 130px;
}
.exception > small {
  min-width: 90px;
  text-align: center;
}
.narrow {
  .tools > :first-child {
    max-width: none;
  }
  .tools :deep(.module-filter) {
    flex: 1;
  }
  table,
  thead,
  tbody,
  tr,
  td,
  th {
    display: block;
    width: auto;
  }
  thead {
    position: sticky;
    top: 0;
    z-index: 1;
  }
  thead th:not(.module),
  td.blank {
    display: none;
  }
  .module-row {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(124px, 1fr));
    gap: 6px 12px;
    padding: 10px 12px;
    border-bottom: 1px solid var(--muyun-border);
    position: relative;
  }
  .module-row td,
  .module-row th {
    padding: 0;
    border: none;
    text-align: left;
  }
  .module {
    width: auto;
    grid-column: 1 / -1;
    padding-inline-end: 126px !important;
  }
  .module-row .module .module-check {
    min-height: 26px;
    font-weight: 600;
  }
  .more {
    position: absolute;
    right: 10px;
    top: 10px;
  }
  .changed .module {
    box-shadow: none;
  }
  .changed .module-row {
    box-shadow: inset 3px 0 var(--muyun-primary);
  }
  .details td {
    padding: 12px;
  }
}
</style>
