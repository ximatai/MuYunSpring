<script setup lang="ts">
import { useLanguageContext } from '@muyun/web-core';
import { UiModal } from '@muyun/vue-ui-antdv';
import { permissionKey, type PermissionSummary, type PermissionDraft } from './rolePermissionDraft';
import { rolePresentation } from './rolePresentation';
defineProps<{
  summary: PermissionSummary;
  draft: PermissionDraft;
  saving: boolean;
  title?: string;
  memberCount?: number;
  platform?: boolean;
}>();
const emit = defineEmits<{ save: []; cancel: [] }>();
const language = useLanguageContext();
const t = language.t;
const { actionTitle, scopeTitle, scopeLabel, defaultFields } = rolePresentation(language);
</script>
<template>
  <UiModal
    open
    :title="t('platform.role.review', '核对「{name}」的权限变更', { name: title })"
    :width="630"
    scroll-content
    :confirm-loading="saving"
    :closable="!saving"
    :confirm-disabled="!summary.dirty || !!summary.invalid.length || summary.incomplete"
    :confirm-text="
      summary.sensitive ? t('platform.role.confirm-risk', '确认变更并保存') : t('platform.role.save', '保存')
    "
    @confirm="emit('save')"
    @cancel="emit('cancel')"
  >
    <p>
      {{
        t(
          'platform.role.summary',
          '涉及 {modules} 个模块，新增 {added} 项，撤销 {removed} 项，调整范围 {modified} 项。',
          {
            modules: summary.modules.size,
            added: summary.added,
            removed: summary.removed,
            modified: summary.modified,
          },
        )
      }}
    </p>
    <p v-if="memberCount !== undefined">
      {{ t('platform.role.member-count', '当前共有 {count} 条成员分配记录。', { count: memberCount }) }}
    </p>
    <p v-else-if="platform">
      {{
        t('platform.role.shared-impact', '更改会影响所有使用此角色的租户。请在角色成员中按租户核对分配记录。')
      }}
    </p>
    <p v-if="summary.sensitive" role="alert">
      {{
        t(
          'platform.role.sensitive',
          '包含敏感动作或可能扩大数据访问范围的调整。请先确认涉及的动作、范围和成员。',
        )
      }}
    </p>
    <div v-for="key in summary.defaults" :key="key" class="change">
      <strong>{{ defaultFields()[key] }}</strong
      ><span>{{ scopeTitle(draft.originalDefaults[key]) }} → {{ scopeTitle(draft.defaults[key]) }}</span>
    </div>
    <p v-if="summary.defaults.length">
      {{
        t('platform.role.default-change', '保存后，{count} 个已授权动作将跟随修改后的默认范围。', {
          count: summary.inherited,
        })
      }}
    </p>
    <details v-if="summary.inheritedModules.length">
      <summary>{{ t('platform.role.show-affected', '查看跟随默认范围的模块') }}</summary>
      <ul>
        <li v-for="{ row, actions } in summary.inheritedModules" :key="row.moduleAlias">
          {{ row.title }} · {{ actions.map(actionTitle).join(' / ') }}
        </li>
      </ul>
    </details>
    <div v-for="{ row, action, before } in summary.changes" :key="permissionKey(action)" class="change">
      <strong>{{ row.title }} · {{ actionTitle(action) }}</strong>
      <span
        ><b :class="{ risk: action.sensitive && action.granted }">{{
          !before.granted
            ? t('platform.role.grant', '新增授权')
            : !action.granted
              ? t('platform.role.revoke', '撤销授权')
              : t('platform.role.edit-scope', '调整数据范围')
        }}</b>
        {{ scopeLabel(before, draft.originalDefaults, draft.moduleCatalogs.get(before.moduleAlias))
        }}{{ before.granted && action.granted ? ' → ' : ''
        }}{{ scopeLabel(action, draft.defaults, draft.moduleCatalogs.get(action.moduleAlias)) }}
      </span>
    </div>
    <p>
      {{
        t(
          'platform.role.only-role',
          '这里只修改当前角色。成员可能还通过其他角色、角色组或系统身份获得权限，请用权限查询核实最终结果。',
        )
      }}
    </p>
  </UiModal>
</template>
<style scoped>
p {
  line-height: 1.65;
  font-size: 14px;
  color: var(--muyun-text-muted);
  margin: 12px 0;
}
details {
  margin-bottom: 12px;
  line-height: 1.7;
  font-size: 13px;
}
summary {
  cursor: pointer;
  color: var(--muyun-primary);
}
[role='alert'] {
  background: var(--muyun-danger-bg);
  border-radius: 6px;
  padding: 10px 12px;
  color: var(--muyun-danger-text);
}
.change {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 0;
  border-top: 1px solid var(--muyun-border-color);
  font-size: 14px;
}
b {
  font-weight: 500;
  color: var(--muyun-primary);
  margin-inline-end: 6px;
}
.risk {
  color: var(--muyun-danger-text);
}
</style>
