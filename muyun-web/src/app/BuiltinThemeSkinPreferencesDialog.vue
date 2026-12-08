<script setup lang="ts">
import type { UiThemeSkin, UiThemeSkinId } from '@muyun/vue-ui-antdv';
import ThemeSkinPreferencesDialog from './ThemeSkinPreferencesDialog.vue';
import type { ThemeSkinPreferenceFailure } from './themeSkinPreference';

defineOptions({ name: 'ThemeSkinPreferencesDialog' });

const props = withDefaults(
  defineProps<{
    open: boolean;
    skins: readonly UiThemeSkin[];
    activeSkinId: UiThemeSkinId;
    saving?: boolean;
    error?: string;
    failure?: ThemeSkinPreferenceFailure;
  }>(),
  { saving: false, error: undefined, failure: undefined },
);
const emit = defineEmits<{
  close: [];
  select: [skinId: UiThemeSkinId];
}>();
</script>

<template>
  <ThemeSkinPreferencesDialog v-bind="props" @close="emit('close')" @select="emit('select', $event)" />
</template>
