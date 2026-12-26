<script setup lang="ts">
import { computed } from 'vue';
import type { RolePermissionAction } from '@muyun/web-contracts';
import { useLanguageContext } from '@muyun/web-core';
import { UiCheckbox, UiIcon } from '@muyun/vue-ui-antdv';
import { isScopeException, validScope, type PermissionDraft } from './rolePermissionDraft';
import { rolePresentation } from './rolePresentation';

const props = defineProps<{
  draft: PermissionDraft;
  action?: RolePermissionAction;
  moduleTitle: string;
  disabled?: boolean;
  showTitle?: boolean;
}>();
const emit = defineEmits<{
  grant: [action: RolePermissionAction, value: boolean];
  edit: [action: RolePermissionAction];
}>();
const language = useLanguageContext();
const { scopeLabel, actionTitle } = rolePresentation(language);
const title = computed(() => (props.action ? actionTitle(props.action) : ''));
const scope = computed(() => (props.action ? scopeLabel(props.action, props.draft.defaults) : ''));
</script>
<template>
  <div v-if="action" class="cell" :class="{ labeled: showTitle }" :data-action="action.actionCode">
    <UiCheckbox
      :checked="!!action.granted"
      :disabled="disabled"
      :aria-label="moduleTitle + ' · ' + title"
      @change="emit('grant', action, $event)"
    >
      <template v-if="showTitle" #default>{{ title }}</template>
    </UiCheckbox>
    <button
      v-if="scope"
      class="scope-link"
      aria-haspopup="dialog"
      type="button"
      :disabled="disabled"
      :title="scope"
      :aria-label="[moduleTitle, title, scope].join(' · ')"
      :class="{ missing: !validScope(action, draft), override: isScopeException(action) }"
      @click="emit('edit', action)"
    >
      {{ scopeLabel(action, draft.defaults, undefined, true)
      }}<UiIcon v-if="!disabled" name="down" decorative />
    </button>
  </div>
  <span
    v-else-if="!showTitle"
    class="unsupported"
    :title="language.t('platform.role.unsupported', '模块不支持这个动作')"
    >—</span
  >
</template>
<style scoped>
.cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
  align-items: center;
  justify-content: center;
  min-height: 42px;
}
.labeled {
  align-items: flex-start;
}
.scope-link {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  min-height: 22px;
  max-width: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  font: inherit;
  font-size: 12px;
  color: var(--muyun-text-muted);
  cursor: pointer;
  overflow-wrap: anywhere;
  line-height: 1.4;
}
.scope-link:focus-visible,
.scope-link:hover:not(:disabled) {
  text-decoration: underline;
  color: var(--muyun-primary);
}
.scope-link:disabled {
  cursor: default;
}
.scope-link.override {
  color: var(--muyun-primary);
}
.scope-link.missing {
  color: var(--muyun-danger-soft-text, var(--muyun-danger-text));
  font-weight: 600;
}
.unsupported {
  color: var(--muyun-text-muted);
}
</style>
