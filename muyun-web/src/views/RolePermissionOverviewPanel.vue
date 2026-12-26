<script setup lang="ts">
import { computed, ref } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import { UiEmpty, UiInput, UiButton } from '@muyun/vue-ui-antdv';
import type {
  RoleAuthorizationModule,
  RolePermissionDefinition,
  RolePermissionAction,
} from '@muyun/web-contracts';
import { rolePresentation } from './rolePresentation';
import { permissionKey } from './rolePermissionDraft';
const props = defineProps<{
  roles: RolePermissionDefinition[];
  modules: RoleAuthorizationModule[];
  inspect?: boolean;
}>();
const emit = defineEmits<{ diagnose: [action: RolePermissionAction] }>();
const language = useLanguageContext();
const t = language.t;
const { scopeLabel, actionTitle } = rolePresentation(language);
const keyword = ref('');
const groups = computed(() => {
  const q = keyword.value.trim().toLocaleLowerCase();
  const modules = new Map(props.modules.map((m) => [m.moduleAlias, m]));
  return props.roles
    .filter((r) => r.roleKind !== 'group')
    .map((role) => {
      const items = role.actions
        .map((action) => {
          const module = modules.get(action.moduleAlias);
          return { action, name: module?.title || action.moduleAlias, app: module?.applicationTitle };
        })
        .filter(
          (item) =>
            !q ||
            [
              role.title,
              item.name,
              item.app,
              actionTitle(item.action),
              scopeLabel(item.action, role.defaults),
            ]
              .join(' ')
              .toLocaleLowerCase()
              .includes(q),
        );
      return { role, items };
    })
    .filter(({ items, role }) => items.length || !q || role.title.toLocaleLowerCase().includes(q));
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
          '按来源角色展示已配置的权限。可用范围按授权来源合并，字段、身份或应用不可用时部分范围可能不生效。',
        )
      }}
    </p>
    <UiInput
      v-model:value="keyword"
      allow-clear
      type="search"
      :placeholder="t('platform.role.find-grant', '搜索角色、模块、动作或范围')"
    />
    <details v-for="{ role, items } in groups" :key="role.id" open>
      <summary>{{ role.title }} · {{ grantCount(items.length, role.actions.length) }}</summary>
      <div v-for="{ action, name, app } in items" :key="permissionKey(action)" class="entry">
        <span :title="app">{{ name }}</span>
        <strong>{{ actionTitle(action) }}</strong>
        <span>{{
          scopeLabel(action, role.defaults) || t('platform.role.no-data-check', '此动作未启用数据权限')
        }}</span>
        <UiButton v-if="inspect" type="link" size="small" @click="emit('diagnose', action)">
          {{ t('platform.role.diagnose', '诊断') }}
        </UiButton>
      </div>
    </details>
    <UiEmpty v-if="!groups.length" :description="t('platform.role.no-grants', '没有匹配的角色授权')" />
  </div>
</template>
<style scoped>
.role-overview {
  container: role-overview / inline-size;
}
p {
  color: var(--muyun-text-muted);
  margin: 0 0 12px;
  line-height: 1.6;
}
details {
  margin: 14px 0;
  border: 1px solid var(--muyun-border-color);
  border-radius: 8px;
  overflow: hidden;
}
summary {
  background: var(--muyun-surface-muted);
  cursor: pointer;
  padding: 12px;
  font-weight: 600;
}
.entry {
  display: grid;
  grid-template-columns: minmax(100px, 1fr) minmax(90px, 1fr) minmax(125px, 1.2fr) auto;
  align-items: center;
  padding: 10px 14px;
  gap: 10px;
  font-size: 13px;
  border-top: 1px solid var(--muyun-border-color);
  overflow-wrap: anywhere;
}
.entry > span:nth-child(3) {
  color: var(--muyun-text-muted);
}
@container role-overview (max-width:520px) {
  .entry {
    grid-template-columns: 1fr 1fr;
  }
}
</style>
