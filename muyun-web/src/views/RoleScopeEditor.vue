<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import type { DataScopePolicy, RoleDataScopePolicyCatalog, RolePermissionAction } from '@muyun/web-contracts';
import { presentPlatformError } from '@muyun/platform-components';
import { UiModal, UiSelect, UiButton, UiCheckbox } from '@muyun/vue-ui-antdv';
import type { createRoleGrantClient } from './roleGrantClient';
import {
  changeScope,
  defaultKey,
  isScopeException,
  permissionKey,
  type PermissionDraft,
} from './rolePermissionDraft';
import { permissionModuleLabels, rolePresentation } from './rolePresentation';

const props = defineProps<{
  draft: PermissionDraft;
  client: ReturnType<typeof createRoleGrantClient>;
  action?: RolePermissionAction;
  allowPick?: boolean;
}>();
const emit = defineEmits<{ close: [] }>();
const moduleName = computed(() => permissionModuleLabels(props.draft.rows));
const language = useLanguageContext();
const t = language.t;
const { scopeTitle, actionTitle } = rolePresentation(language);
const selection = ref(props.action);
const selectedPolicy = ref<DataScopePolicy>();
const crossTenant = ref(false);
const canSetCrossTenant = computed(
  () => props.draft.catalog.crossTenantAllowed && catalog.value?.crossTenantAllowed === true,
);
const referenceId = ref<string>();
const catalog = ref<RoleDataScopePolicyCatalog>();
const loading = ref(false);
const failed = ref(false);
const choices = computed(() =>
  props.draft.rows.flatMap((row) =>
    row.actions
      .filter((a) => a.granted && a.dataAuth && !isScopeException(a))
      .map((a) => ({
        label: moduleName.value(row.moduleAlias) + ' · ' + actionTitle(a),
        value: permissionKey(a),
        action: a,
      })),
  ),
);
const moduleTitle = computed(() => selection.value && moduleName.value(selection.value.moduleAlias));
const key = computed(() => selection.value && defaultKey(selection.value));
const options = computed(() =>
  (catalog.value ?? props.draft.catalog).options
    .filter((o) => o.code !== 'roleDefault' || key.value)
    .map((o) => ({
      value: o.code,
      label:
        o.code === 'roleDefault' && key.value
          ? t('platform.role.follow', '跟随默认范围（{scope}）', {
              scope: scopeTitle(props.draft.defaults[key.value]),
            })
          : scopeTitle(o.code),
    })),
);
const references = computed(() =>
  (catalog.value?.referenceDependencies ?? []).map((r, i) => ({
    value: String(i),
    label: [r.title, r.targetModuleTitle, r.referenceActionTitle].join(' · '),
    item: r,
  })),
);
const dependency = computed(() => references.value.find((r) => r.value === referenceId.value)?.item);
const canApply = computed(
  () =>
    !!selection.value &&
    options.value.some((o) => o.value === selectedPolicy.value) &&
    (selectedPolicy.value !== 'referenceDependency' || !!dependency.value),
);

watch(
  selection,
  (action, _, onCleanup) => {
    selectedPolicy.value =
      action?.dataScopePolicy === 'none' || props.allowPick ? undefined : action?.dataScopePolicy;
    crossTenant.value = action?.tenantScopePolicy === 'allTenants';
    referenceId.value = undefined;
    catalog.value = undefined;
    failed.value = false;
    loading.value = false;
    if (!action) return;
    const useCatalog = (result: RoleDataScopePolicyCatalog) => {
      catalog.value = result;
      referenceId.value = references.value.find(
        (o) =>
          o.item.referenceFieldId === action.referenceFieldId &&
          o.item.referenceActionCode === action.referenceActionCode,
      )?.value;
    };
    const cached = props.draft.moduleCatalogs.get(action.moduleAlias);
    if (cached) return useCatalog(cached);
    let active = true;
    onCleanup(() => {
      active = false;
    });
    loading.value = true;
    props.client
      .dataScopePolicyCatalog(props.draft.roleId, action.moduleAlias)
      .then((result) => {
        if (!active) return;
        props.draft.moduleCatalogs.set(action.moduleAlias, result);
        useCatalog(result);
      })
      .catch((cause) => {
        if (!active) return;
        failed.value = true;
        presentPlatformError(cause, { language, source: 'role-data-scope', phase: 'load' });
      })
      .finally(() => {
        if (active) loading.value = false;
      });
  },
  { immediate: true },
);
function reset() {
  selectedPolicy.value = 'roleDefault';
  if (canSetCrossTenant.value) crossTenant.value = false;
}
function submit() {
  if (!selection.value || !canApply.value) return;
  if (canSetCrossTenant.value)
    selection.value.tenantScopePolicy = crossTenant.value ? 'allTenants' : 'currentTenant';
  changeScope(
    selection.value,
    selectedPolicy.value,
    selectedPolicy.value === 'referenceDependency' ? dependency.value : undefined,
  );
  emit('close');
}
</script>
<template>
  <UiModal
    open
    :title="
      allowPick ? t('platform.role.add-exception', '添加例外') : t('platform.role.edit-scope', '调整数据范围')
    "
    :confirm-disabled="!canApply"
    :confirm-text="t('platform.role.apply', '应用到草稿')"
    @confirm="submit"
    @cancel="emit('close')"
  >
    <div class="role-fields">
      <UiSelect
        v-if="allowPick"
        show-search
        :allow-clear="false"
        :options="choices"
        :value="selection ? permissionKey(selection) : undefined"
        :placeholder="t('platform.role.choose-action', '选择模块和动作')"
        @update:value="selection = choices.find((c) => c.value === $event)?.action"
      />
      <strong v-else-if="selection">{{ moduleTitle }} · {{ actionTitle(selection) }}</strong>
      <template v-if="selection">
        <p v-if="!key">
          {{ t('platform.role.specific-required', '这个动作需要单独设置范围，不会跟随角色默认值。') }}
        </p>
        <UiSelect
          :aria-label="t('platform.role.range', '数据范围')"
          :options="options"
          :value="selectedPolicy"
          :loading="loading"
          :allow-clear="false"
          :placeholder="t('platform.role.choose-scope', '选择数据范围')"
          @update:value="selectedPolicy = options.find((o) => o.value === $event)?.value"
        />
        <template v-if="selectedPolicy === 'referenceDependency'">
          <UiSelect
            show-search
            :options="references"
            :value="referenceId"
            :placeholder="t('platform.role.choose-link', '选择关联字段与所需权限')"
            @update:value="referenceId = String($event ?? '')"
          />
          <p v-if="dependency">
            {{
              t(
                'platform.role.reference-help',
                '只有能对「{field}」关联的「{module}」记录执行「{action}」时，当前范围才会包含这条记录。',
                {
                  field: dependency.title,
                  module: dependency.targetModuleTitle,
                  action: dependency.referenceActionTitle,
                },
              )
            }}
          </p>
          <p v-else-if="!loading && !failed && !references.length" role="alert">
            {{ t('platform.role.reference-gone', '原关联已不可用，请重新选择范围。') }}
          </p>
        </template>
        <details v-if="canSetCrossTenant || crossTenant" :open="crossTenant">
          <summary>{{ t('platform.role.advanced', '高级设置') }}</summary>
          <UiCheckbox :checked="crossTenant" :disabled="!canSetCrossTenant" @change="crossTenant = $event">
            {{ t('platform.role.allow-cross-tenant', '允许此动作跨租户访问数据') }}
          </UiCheckbox>
          <p v-if="crossTenant" role="alert">
            {{
              t(
                'platform.role.cross-tenant-help',
                '这可能扩大所有使用此角色的成员的数据访问范围。实际访问仍受各自的管理范围和数据规则限制。',
              )
            }}
          </p>
        </details>
        <p v-if="failed" role="alert">
          {{ t('platform.role.reference-failed', '关联范围加载失败。关闭后重试，或选择基本范围。') }}
        </p>
        <UiButton v-if="key && isScopeException(selection)" type="link" @click="reset">
          {{ t('platform.role.reset-scope', '恢复默认范围') }}
        </UiButton>
      </template>
    </div>
  </UiModal>
</template>
<style scoped>
.role-fields {
  display: grid;
  gap: 14px;
  padding: 12px 0;
}
summary {
  cursor: pointer;
  margin-bottom: 8px;
}
p {
  color: var(--muyun-text-muted);
  margin: 0;
  line-height: 1.65;
}
p[role='alert'] {
  color: var(--muyun-danger-soft-text, var(--muyun-danger-text));
}
</style>
