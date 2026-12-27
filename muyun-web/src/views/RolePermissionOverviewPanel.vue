<script setup lang="ts">
import { computed } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import { UiEmpty, UiInput, UiButton } from '@muyun/vue-ui-antdv';
import type {
  RoleAuthorizationModule,
  RolePermissionDefinition,
  RolePermissionAction,
} from '@muyun/web-contracts';
import { permissionModuleLabels, rolePresentation } from './rolePresentation';
import { permissionKey } from './rolePermissionDraft';
const props = defineProps<{
  roles: RolePermissionDefinition[];
  restrictedAt?: Record<string, string>;
  modules: RoleAuthorizationModule[];
  actions?: RolePermissionAction[];
}>();
const emit = defineEmits<{ diagnose: [action?: RolePermissionAction] }>();
const moduleName = computed(() => permissionModuleLabels(props.modules));
const language = useLanguageContext();
const t = language.t;
const { scopeLabel, actionTitle } = rolePresentation(language);
const keyword = defineModel<string>('keyword', { default: '' });
const groups = computed(() => {
  const q = keyword.value.trim().toLocaleLowerCase();
  const modules = new Map(props.modules.map((m) => [m.moduleAlias, m]));
  return props.roles
    .filter((r) => r.roleKind !== 'group')
    .map((role) => {
      const items = role.actions
        .map((action) => {
          const module = modules.get(action.moduleAlias);
          return { action, name: moduleName.value(action.moduleAlias), app: module?.applicationTitle };
        })
        .filter(
          (item) =>
            !q ||
            [
              role.title,
              item.name,
              item.app,
              item.action.moduleAlias,
              item.action.actionCode,
              actionTitle(item.action),
              scopeLabel(item.action, role.defaults),
            ]
              .join(' ')
              .toLocaleLowerCase()
              .includes(q),
        );
      const sections = new Map<string, { name: string; app?: string; actions: RolePermissionAction[] }>();
      for (const { name, app, action } of items) {
        const section = sections.get(action.moduleAlias);
        if (section) section.actions.push(action);
        else sections.set(action.moduleAlias, { name, app, actions: [action] });
      }
      return { role, count: items.length, sections };
    })
    .filter(({ count, role }) => count || !q || role.title.toLocaleLowerCase().includes(q));
});
const suggestions = computed(() => {
  const q = keyword.value.trim().toLocaleLowerCase();
  if (!props.actions || !q || groups.value.length) return [];
  const known = new Set(props.roles.flatMap((role) => role.actions.map((action) => action.moduleAlias)));
  const matches = props.actions.filter(
    (action) =>
      known.has(action.moduleAlias) &&
      [actionTitle(action), action.actionCode].some((word) => word.toLocaleLowerCase() === q),
  );
  if (matches.length > 3) return [];
  return matches.map((action) => {
    const label = moduleName.value(action.moduleAlias, true);
    return {
      action,
      label: t('platform.role.check-missing', '诊断「{module} · {action}」', {
        module: label,
        action: actionTitle(action),
      }),
    };
  });
});
function grantCount(count: number, total: number) {
  if (!total) return t('platform.role.no-configured-grants', '暂无可显示的角色授权');
  if (count < total)
    return t('platform.role.matching-grants', '共 {total} 项授权，匹配 {count} 项', { total, count });
  return t('platform.role.grants', '{count} 项授权', { count });
}
</script>
<template>
  <div class="role-overview">
    <p>
      {{
        t(
          'platform.role.overview-help',
          '多个来源的范围可合并。字段、身份或应用不可用时，部分授权可能不生效。',
        )
      }}
    </p>
    <UiInput
      v-model:value="keyword"
      allow-clear
      type="search"
      :placeholder="t('platform.role.find-grant', '搜索角色、模块、动作或范围')"
    />
    <details v-for="{ role, count, sections } in groups" :key="role.id" open>
      <summary>{{ role.title }} · {{ grantCount(count, role.actions.length) }}</summary>
      <div v-for="[alias, section] in sections" :key="alias" class="module">
        <strong :title="section.app"
          >{{ section.name }}
          <small v-if="restrictedAt?.[alias]">{{
            t('platform.role.module-restricted', '「{target}」及下级受限', { target: restrictedAt[alias]! })
          }}</small></strong
        >
        <div>
          <div v-for="action in section.actions" :key="permissionKey(action)" class="entry">
            <span>{{ actionTitle(action) }}</span>
            <span v-if="action.dataAuth">{{ scopeLabel(action, role.defaults) }}</span>
            <span
              v-else
              :title="t('platform.role.no-data-check', '此动作未启用数据权限')"
              role="img"
              :aria-label="t('platform.role.no-data-check', '此动作未启用数据权限')"
              >—</span
            >
            <UiButton
              v-if="actions"
              type="link"
              size="small"
              :aria-label="
                [t('platform.role.diagnose', '诊断'), section.name, actionTitle(action)].join(' · ')
              "
              @click="emit('diagnose', action)"
            >
              {{ t('platform.role.diagnose', '诊断') }}
            </UiButton>
          </div>
        </div>
      </div>
    </details>
    <div v-if="!groups.length" class="no-results">
      <UiEmpty :description="t('platform.role.no-grants', '没有匹配的角色授权')" />
      <template v-if="actions">
        <p>
          {{ t('platform.role.inspect-more', '概览只列出角色授权。查询某项操作是否允许，请使用权限诊断。') }}
        </p>
        <UiButton
          v-for="{ action, label } in suggestions"
          :key="action.moduleAlias + ':' + action.actionCode"
          type="link"
          @click="emit('diagnose', action)"
        >
          {{ label }}
        </UiButton>
        <UiButton v-if="!suggestions.length" type="link" @click="emit('diagnose')">
          {{ t('platform.role.pick-diagnosis', '选择模块和动作进行诊断') }}
        </UiButton>
      </template>
    </div>
  </div>
</template>
<style scoped>
.module small {
  display: block;
  color: var(--muyun-warning-text);
  text-wrap: balance;
}
.role-overview {
  container: role-overview / inline-size;
}
p {
  color: var(--muyun-text-muted);
  margin: 0 0 12px;
  line-height: 1.6;
}
.no-results {
  text-align: center;
}
.no-results :deep(button) {
  max-width: 100%;
  height: auto;
  white-space: normal;
  overflow-wrap: anywhere;
}
details {
  margin: 14px 0;
  border-radius: 8px;
  overflow: hidden;
}
summary {
  background: var(--muyun-page-bg);
  cursor: pointer;
  padding: 12px;
  font-weight: 600;
}
.module {
  display: grid;
  grid-template-columns: minmax(100px, 1fr) minmax(0, 3fr);
  align-items: start;
  padding: 6px 14px;
  gap: 6px 16px;
  font-size: 13px;
  border-top: 1px solid var(--muyun-border);
  overflow-wrap: anywhere;
}
.module strong {
  line-height: 32px;
}
.entry {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.4fr) auto;
  align-items: center;
  min-height: 32px;
  gap: 8px;
}
.entry > span:nth-child(2) {
  color: var(--muyun-text-muted);
}
@container role-overview (max-width:520px) {
  .module {
    grid-template-columns: minmax(0, 1fr);
    padding: 6px 8px;
  }
}
</style>
