<script setup lang="ts">
import {
  useLanguageContext,
  useWorkspaceViewUnsavedState,
  provideRecordReadRefreshGuard,
  createAssistantTurnRequester,
  ModuleHttpProvider,
  useAssistantSurfaceHost,
  useModuleContext,
  createRecordViewContext,
  type AssistantInvocationToken,
} from '@muyun/web-core';
import {
  computed,
  inject,
  provide,
  onActivated,
  onDeactivated,
  onMounted,
  onUnmounted,
  ref,
  shallowRef,
  watch,
} from 'vue';

import type { StandardModulePageDescriptor } from '@muyun/web-contracts';
import {
  RecordDetailDrawer,
  RecordPanelButton,
  RecordPanelState,
  type QueryListRecord,
} from '@muyun/platform-components';
import { useModuleHttpClientSource } from '../web-core/module/moduleContext';
import { usePageDataChange } from '../platform-admin-runtime/pageRealtime';
import ModulePageHostRuntime from './ModulePageHostRuntime.vue';
import { assistantBusinessScopeKey } from './assistantBusinessScope';
import ModulePageBusinessSession from './ModulePageBusinessSession';
import { useTenantScopeController } from './useTenantScopeController';
import type { ModulePageSessionView, ModuleRecordOnlyOptions } from './useModulePageSession';
import {
  createModulePageAssistantSurface,
  modulePageAssistantContextRevision,
  modulePageAssistantInteractionRevision,
} from './modulePageAssistantSurface';

const language = useLanguageContext();
provideRecordReadRefreshGuard();

defineOptions({ name: 'ModulePageHostSession' });
const props = defineProps<{
  descriptor: StandardModulePageDescriptor;
  requireConfiguredPage?: boolean;
  recordOnly?: ModuleRecordOnlyOptions;
  /** Rebuilds only the frozen business session; the tenant controller stays mounted. */
  reloadKey?: number;
}>();
const emit = defineEmits<{
  'interaction-state-change': [state: { editing: boolean; busy: boolean; dirty?: boolean }];
  'record-only-change': [mutation: { type: 'saved' | 'deleted' | 'unavailable'; record?: QueryListRecord }];
  'record-only-close': [];
  'record-only-ready': [record: QueryListRecord];
}>();
const controlHttp = useModuleHttpClientSource(props.descriptor.target.moduleAlias);
const standalone = props.recordOnly?.surface === 'workspace' && !props.recordOnly.pageSelection;
const controlContext = standalone
  ? { moduleAlias: props.descriptor.target.moduleAlias }
  : useModuleContext<QueryListRecord>({ moduleAlias: props.descriptor.target.moduleAlias });
const blocked = ref(false);
const interaction = ref({ dirty: false, busy: false });
useWorkspaceViewUnsavedState(
  () => props.descriptor.title ?? props.descriptor.target.moduleAlias,
  () => interaction.value.dirty,
  () => interaction.value.busy,
);
const configurationChanged = ref(false);
usePageDataChange({
  moduleAlias: props.descriptor.target.moduleAlias,
  predicate: (change) => change.type === 'module-page-configuration-changed',
  handler: () => {
    configurationChanged.value = true;
    reloadConfigurationWhenIdle();
  },
});
function reloadConfigurationWhenIdle() {
  if (!configurationChanged.value || blocked.value) return;
  configurationChanged.value = false;
  startBusinessSession();
}
const tenantController = useTenantScopeController(
  controlContext,
  controlHttp,
  Boolean(props.recordOnly),
  blocked,
  typeof props.descriptor.params?.tenantScopeId === 'string'
    ? props.descriptor.params.tenantScopeId
    : undefined,
);
// The tenant controller cancels the previous transport on identity or client replacement.
const directRecord = computed(() => {
  const owner = tenantController.context.value;
  if (!standalone || !owner) return;
  return createRecordViewContext<QueryListRecord>(
    owner.http,
    props.descriptor.target.moduleAlias,
    () => props.recordOnly?.recordId,
    language,
  );
});
const tenantScope = tenantController.selected;
const inheritedAssistantScope = inject(assistantBusinessScopeKey, undefined);
const effectiveAssistantScope = computed(() =>
  props.recordOnly
    ? (inheritedAssistantScope?.value ?? tenantController.selectedId.value)
    : tenantController.selectedId.value,
);
provide(assistantBusinessScopeKey, effectiveAssistantScope);
const generation = ref(0);
const pending = ref(true);
const failure = ref<string>();
const view = shallowRef<ModulePageSessionView>();
const assistantHost = useAssistantSurfaceHost();
let assistantActive = false;
let assistantPageInstanceKey: string | undefined;
let unregisterAssistantSurface: (() => void) | undefined;
let assistantSurfaceSettlement: AbortController | undefined;
interface TenantScopeSettlement {
  generation: number;
  tenantId: string;
  resolve(): void;
  reject(cause: Error): void;
}
const tenantScopeSettlements = new Set<TenantScopeSettlement>();
const sessionHttp = computed(() =>
  props.recordOnly
    ? (directRecord.value?.http ?? controlHttp.value)
    : (tenantController.session.value?.http ?? tenantController.context.value!.http),
);
const businessTenantPolicy = computed(() => {
  const sourceGeneration = generation.value;
  return {
    tenantScopeExplorerCount: tenantController.tenantScopeExplorerCount,
    tenantScopeFixedByIdentity: tenantController.tenantScopeFixedByIdentity,
    setRequired(required: boolean) {
      if (sourceGeneration === generation.value) tenantController.setRequired(required);
    },
  };
});
const scopeBoundary = computed(() => tenantController.session.value ?? tenantController.context.value);
let identityContext = tenantController.context.value;
function startBusinessSession() {
  generation.value += 1;
  pending.value = true;
  failure.value = undefined;
  settleTenantScopeWaiters();
}
watch(
  [scopeBoundary, () => props.reloadKey],
  () => {
    if (identityContext !== tenantController.context.value) {
      identityContext = tenantController.context.value;
      view.value = undefined;
      if (blocked.value) {
        blocked.value = false;
        interaction.value = { dirty: false, busy: false };
        emit('interaction-state-change', { editing: false, busy: false, dirty: false });
      }
    }
    startBusinessSession();
  },
  { flush: 'sync' },
);
function acceptSession(session: ModulePageSessionView, sourceGeneration: number) {
  if (sourceGeneration !== generation.value) return;
  view.value = session;
  failure.value = undefined;
  pending.value = false;
  if (props.recordOnly && session.selectedRecord && !session.detailLoadFailed) {
    emit('record-only-ready', session.selectedRecord);
  }
}
function rejectSession(session: ModulePageSessionView, message: string, sourceGeneration: number) {
  if (sourceGeneration !== generation.value) return;
  // Keep the stable renderer mounted after an initial business bootstrap error.
  // It owns the tenant explorer, so a system user can select a tenant and retry.
  if (!view.value) view.value = session;
  failure.value = message;
  pending.value = false;
}
function interactionChanged(state: { editing: boolean; busy: boolean; dirty?: boolean }) {
  interaction.value = { dirty: state.dirty === true, busy: state.busy };
  blocked.value = state.editing || state.busy;
  emit('interaction-state-change', state);
  reloadConfigurationWhenIdle();
}
function refreshList() {
  if (pending.value || blocked.value) return;
  if (failure.value) {
    startBusinessSession();
    return;
  }
  view.value?.refreshList();
}
function clearAssistantSurface() {
  assistantSurfaceSettlement?.abort();
  assistantSurfaceSettlement = undefined;
  unregisterAssistantSurface?.();
  unregisterAssistantSurface = undefined;
}
function settleTenantScopeWaiters() {
  for (const settlement of tenantScopeSettlements) {
    if (
      settlement.generation !== generation.value ||
      settlement.tenantId !== tenantController.selectedId.value
    ) {
      tenantScopeSettlements.delete(settlement);
      settlement.reject(new Error('Tenant scope selection was replaced before its session became ready'));
      continue;
    }
    if (failure.value) {
      tenantScopeSettlements.delete(settlement);
      settlement.reject(new Error(`Tenant scope session failed: ${failure.value}`));
      continue;
    }
    if (!pending.value && unregisterAssistantSurface) {
      tenantScopeSettlements.delete(settlement);
      settlement.resolve();
    }
  }
}
function settleAssistantTenantScopeChange(record: QueryListRecord, signal: AbortSignal) {
  const tenantId = record.id == null ? '' : String(record.id);
  const targetGeneration = generation.value;
  if (!tenantId || tenantController.selectedId.value !== tenantId) {
    return Promise.reject(new Error('Tenant scope selection is no longer current'));
  }
  if (signal.aborted) {
    return Promise.reject(new DOMException('Assistant invocation was cancelled', 'AbortError'));
  }
  const targetPageInstanceKey = assistantPageInstanceKey;
  return new Promise<AssistantInvocationToken>((resolve, reject) => {
    let settlement!: TenantScopeSettlement;
    const cleanup = () => signal.removeEventListener('abort', abort);
    const abort = () => {
      tenantScopeSettlements.delete(settlement);
      cleanup();
      reject(new DOMException('Assistant invocation was cancelled', 'AbortError'));
    };
    settlement = {
      generation: targetGeneration,
      tenantId,
      resolve: () => {
        cleanup();
        if (targetGeneration !== generation.value || tenantId !== tenantController.selectedId.value) {
          reject(new Error('Tenant scope selection was replaced before its query settled'));
          return;
        }
        const destination = assistantHost?.registry.snapshot();
        if (
          !destination ||
          destination.token.pageInstanceKey !== targetPageInstanceKey ||
          destination.token.fallback
        ) {
          reject(new Error('Tenant scope target surface is no longer active'));
          return;
        }
        resolve(destination.token);
      },
      reject: (cause) => {
        cleanup();
        reject(cause);
      },
    };
    tenantScopeSettlements.add(settlement);
    signal.addEventListener('abort', abort, { once: true });
    settleTenantScopeWaiters();
  });
}
const assistantTenantScope = {
  ...tenantController,
  settleTenantScopeChange: settleAssistantTenantScopeChange,
};
function syncAssistantSurface() {
  clearAssistantSurface();
  if (
    !assistantHost ||
    !assistantActive ||
    !assistantPageInstanceKey ||
    !view.value ||
    pending.value ||
    failure.value
  ) {
    settleTenantScopeWaiters();
    return;
  }
  const session = view.value;
  const pageInstanceKey = assistantPageInstanceKey;
  const controller = new AbortController();
  assistantSurfaceSettlement = controller;
  void tenantController
    .waitForInitialScope(controller.signal)
    .then(() => session.settleAssistantPageState(controller.signal))
    .then(
      () => {
        if (
          controller.signal.aborted ||
          assistantSurfaceSettlement !== controller ||
          !assistantActive ||
          pageInstanceKey !== assistantPageInstanceKey ||
          session !== view.value ||
          pending.value ||
          failure.value
        ) {
          return;
        }
        assistantSurfaceSettlement = undefined;
        unregisterAssistantSurface = assistantHost.registry.register({
          pageInstanceKey,
          executionScopeKey: () => effectiveAssistantScope.value ?? '',
          settle: (signal) => session.settleAssistantPageState(signal),
          contextRevision: () => modulePageAssistantContextRevision(session),
          interactionRevision: () => modulePageAssistantInteractionRevision(session),
          surface: createModulePageAssistantSurface(
            session,
            createAssistantTurnRequester(sessionHttp.value),
            () => assistantHost.capabilities?.() ?? [],
            assistantTenantScope,
          ),
        });
        settleTenantScopeWaiters();
      },
      (cause) => {
        if (assistantSurfaceSettlement === controller) assistantSurfaceSettlement = undefined;
        if (cause instanceof DOMException && cause.name === 'AbortError') return;
        for (const settlement of tenantScopeSettlements) {
          tenantScopeSettlements.delete(settlement);
          settlement.reject(cause instanceof Error ? cause : new Error(String(cause)));
        }
      },
    );
}
function activateAssistantSurface() {
  assistantActive = true;
  assistantPageInstanceKey = assistantHost?.activePageInstanceKey();
  syncAssistantSurface();
}
function deactivateAssistantSurface() {
  assistantActive = false;
  clearAssistantSurface();
  for (const settlement of tenantScopeSettlements) {
    tenantScopeSettlements.delete(settlement);
    settlement.reject(new Error('Tenant scope session was deactivated before it became ready'));
  }
}
// Restored workbench tabs may establish their identity after the page has mounted.
// Bind that first identity without rebuilding the business session or changing its scope.
watch(
  () => assistantHost?.activePageInstanceKey(),
  (key) => {
    if (!assistantActive || assistantPageInstanceKey || !key) return;
    assistantPageInstanceKey = key;
    syncAssistantSurface();
  },
  { flush: 'post' },
);
watch([view, generation, pending, failure], syncAssistantSurface, { flush: 'post' });
onMounted(activateAssistantSurface);
onActivated(activateAssistantSurface);
onDeactivated(deactivateAssistantSurface);
onUnmounted(() => {
  deactivateAssistantSurface();
});
function confirmLeave() {
  return pending.value || interaction.value.busy ? false : (view.value?.confirmDetailDrawerClose() ?? true);
}
defineExpose({
  refreshList,
  confirmLeave,
  retry: startBusinessSession,
  captureRecordDraft: () => view.value?.captureRecordDraft(),
  restoreRecordDraft: (draft: QueryListRecord) => view.value?.restoreRecordDraft(draft) ?? false,
});
</script>

<template>
  <p v-if="configurationChanged" role="status" class="module-page-configuration-status">
    {{
      language.t(
        'platform.screen.ModulePageHostSession.the-page-configuration-has-changed-your-input-has-been-preserved',
        '页面配置已更新，当前填写内容已保留。结束本次编辑后将加载新配置；保存时仍会校验配置版本。',
      )
    }}
  </p>
  <ModulePageBusinessSession
    :key="generation"
    :generation="generation"
    :descriptor="descriptor"
    :require-configured-page="requireConfiguredPage"
    :record-only="recordOnly"
    :direct-record="directRecord"
    :tenant-scope="tenantScope"
    :tenant-controller="businessTenantPolicy"
    :http="recordOnly ? undefined : sessionHttp"
    @ready="acceptSession"
    @failed="rejectSession"
    @interaction-state-change="interactionChanged"
    @record-only-change="emit('record-only-change', $event)"
    @record-only-close="emit('record-only-close')"
  />
  <ModuleHttpProvider :http="sessionHttp">
    <ModulePageHostRuntime
      v-if="view"
      :session="view"
      :tenant-controller="tenantController"
      :pending="pending"
      :business-error="failure"
      @retry="startBusinessSession"
    />
    <RecordDetailDrawer
      v-else-if="failure && props.recordOnly"
      :open="true"
      title="记录详情"
      :render-mode="props.recordOnly.renderMode"
      :scope="props.recordOnly.scope"
      @close="emit('record-only-close')"
    >
      <RecordPanelState :description="failure" />
      <RecordPanelButton type="link" @click="startBusinessSession">{{
        language.t('platform.screen.ModulePageHostSession.retry', '重试')
      }}</RecordPanelButton>
    </RecordDetailDrawer>
    <section v-else-if="failure" class="module-page-host-session-error" role="alert">
      <RecordPanelState :description="failure" />
      <RecordPanelButton type="link" @click="startBusinessSession">{{
        language.t('platform.screen.ModulePageHostSession.retry', '重试')
      }}</RecordPanelButton>
    </section>
    <RecordPanelState
      v-else-if="!props.recordOnly"
      loading
      :loading-tip="language.t('platform.screen.ModulePageHostSession.loading-page', '加载页面入口')"
      description=""
    />
  </ModuleHttpProvider>
</template>
