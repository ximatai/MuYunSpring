<script setup lang="ts">
import { ref } from 'vue';
import {
  AppWorkbenchShell,
  ThemeSkinPreferencesDialog,
  UiThemeProvider,
  WorkbenchAccountCenter,
  uiThemeSkinById,
  uiThemeSkins,
  type UiThemeSkinId,
  type WorkbenchAccountContext,
  type WorkbenchStartupState,
} from '@ximatai/muyun-web-app';

defineProps<{ startup: WorkbenchStartupState; location: string; accountContext: WorkbenchAccountContext }>();
const skinId = ref<UiThemeSkinId>('light-blue');
function handleSkin(id: UiThemeSkinId) {
  skinId.value = id;
}
function acceptSlotSkin(id: UiThemeSkinId) {
  return id;
}
</script>

<template>
  <UiThemeProvider :theme="uiThemeSkinById(skinId).theme" scope="global">
    <AppWorkbenchShell
      v-model:skin-id="skinId"
      :startup="startup"
      :location="location"
      :account-context="accountContext"
      @update:skin-id="handleSkin"
    />
  </UiThemeProvider>
  <WorkbenchAccountCenter v-slot="account" :skin-id="skinId" @update:skin-id="handleSkin">
    <output>{{ acceptSlotSkin(account.skinId) }}</output>
  </WorkbenchAccountCenter>
  <ThemeSkinPreferencesDialog
    :open="false"
    :skins="uiThemeSkins"
    :active-skin-id="skinId"
    @select="handleSkin"
  />
</template>
