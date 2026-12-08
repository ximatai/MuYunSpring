<script setup lang="ts">
import {
  AppWorkbenchShell,
  UiThemeProvider,
  createWorkbenchTheme,
  uiThemeSkinById,
  type UiTheme,
  type WorkbenchAccountContext,
  type WorkbenchStartupState,
} from '@ximatai/muyun-web-app';

defineProps<{
  startup: WorkbenchStartupState;
  location: string;
  accountContext: WorkbenchAccountContext;
}>();

const manufacturingTheme: UiTheme = {
  ...uiThemeSkinById('light-blue').theme,
  theme: {
    base: '#514094',
    onBase: '#FFFFFF',
    hover: '#6250A7',
    active: '#412F7D',
    soft: '#F0ECFC',
    softText: '#46347F',
    border: '#D8CEF2',
    focus: '#BBAEE4',
    disabled: '#E2DBF2',
    disabledText: '#62567D',
  },
};
const workbenchTheme = createWorkbenchTheme({
  defaultSkinId: 'light-blue',
  skins: [
    uiThemeSkinById('light-blue'),
    {
      id: 'manufacturing-violet',
      title: 'Manufacturing Violet',
      description: 'Violet accents on light workbench surfaces',
      theme: manufacturingTheme,
    },
  ],
});
</script>

<template>
  <UiThemeProvider :theme="workbenchTheme.activeSkin.theme" scope="global">
    <AppWorkbenchShell
      :startup="startup"
      :location="location"
      :account-context="accountContext"
      :workbench-theme="workbenchTheme"
    />
  </UiThemeProvider>
</template>
