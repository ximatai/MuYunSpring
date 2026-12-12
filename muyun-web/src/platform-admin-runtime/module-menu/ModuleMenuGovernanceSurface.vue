<script setup lang="ts">
import { useLanguageContext } from '@muyun/web-core';
import { onBeforeUnmount } from 'vue';
import { useConfigurationEditorLifecycle } from '../../views/configurationEditorNavigation';
import { useModuleContext, useAssistantSurfaceHost, createAssistantTurnRequester } from '@muyun/web-core';
import { useWorkbenchNavigation } from '@muyun/platform-workbench';
import { useModuleMenuWorkspace } from './moduleMenuWorkspace';
import { useCurrentUserContext } from '../currentUserContext';
import { createModuleMenuReceiptStore } from './moduleMenuReceiptStore';
import { createModuleMenuClient } from './moduleMenuClient';
import { createModuleMenuSession } from './moduleMenuSession';
import ModuleMenuEditor from './ModuleMenuEditor.vue';

const viewLanguage = useLanguageContext();
const props = defineProps<{ moduleAlias: string }>();
const workspace = useModuleMenuWorkspace();
const language = workspace?.language ?? viewLanguage;
const user = useCurrentUserContext();
const identity = () =>
  JSON.stringify([
    user?.value?.userId,
    user?.value?.tenantId,
    user?.value?.organizationId,
    user?.value?.system,
  ]);
const owner = identity();
const context = useModuleContext({ moduleAlias: 'platform.module' });
const host = useAssistantSurfaceHost();
const navigation = useWorkbenchNavigation();
let active = false;
let generation = 0;
let unregister: (() => void) | undefined;
const session =
  workspace?.session(props.moduleAlias) ??
  createModuleMenuSession(
    createModuleMenuClient(context.http),
    props.moduleAlias,
    { valid: () => Boolean(user?.value?.userId) && identity() === owner, active: () => active },
    createModuleMenuReceiptStore(
      owner,
      props.moduleAlias,
      () => Boolean(user?.value?.userId) && identity() === owner,
      undefined,
      undefined,
      language,
    ),
    navigation?.refreshMenus,
    language,
  );
async function activate() {
  active = true;
  const current = ++generation;
  workspace?.focus(session);
  workspace?.showEditor(session);
  if (!session.ready.value) await session.load();
  if (!active || generation !== current) return;
  const key = host?.activePageInstanceKey();
  if (key)
    unregister = host?.registry.register({
      pageInstanceKey: key,
      contextRevision: () => `${props.moduleAlias}:${session.pageRevision.value}`,
      surface: {
        describe: () => ({
          surface: 'module-menu',
          title: language.t(
            'platform.screen.ModuleMenuGovernanceSurface.add-a-business-menu-entry',
            '添加业务菜单入口',
          ),
          facts: workspace?.describe() ?? { moduleAlias: props.moduleAlias },
        }),
        capabilities: () => host?.capabilities?.() ?? [],
        requestTurn: createAssistantTurnRequester(context.http),
      },
    });
}
function deactivate() {
  active = false;
  generation++;
  unregister?.();
  unregister = undefined;
  workspace?.hideEditor(session);
}
useConfigurationEditorLifecycle(activate, deactivate);
onBeforeUnmount(() => {
  if (!workspace) session.dispose();
});
</script>
<template>
  <section class="module-menu-governance">
    <h2>{{ language.t('platform.governance.tab.menu', '业务入口') }}</h2>
    <ModuleMenuEditor :session="session" show-save />
  </section>
</template>
<style scoped>
.module-menu-governance {
  overflow: auto;
  padding: 20px;
  max-width: 760px;
}
</style>
