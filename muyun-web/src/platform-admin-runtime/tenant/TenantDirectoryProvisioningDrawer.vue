<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { actionResultData, useLanguageContext, withHttpHeaders } from '@muyun/web-core';
import type { PageDescriptor, WebActionResultEnvelope } from '@muyun/web-contracts';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { DrawerOperationBar, RecordDetailDrawer, presentPlatformError } from '@muyun/platform-components';
import { UiButton, UiRadioGroup, UiSelect } from '@muyun/vue-ui-antdv';
import { useCurrentUserContext } from '../currentUserContext';
import DirectoryJobBrowser from '../federation/DirectoryJobBrowser.vue';
import ImportedDirectoryPolicyDrawer from '../federation/ImportedDirectoryPolicyDrawer.vue';
import TenantOrganizationImportDrawer from './TenantOrganizationImportDrawer.vue';
import TenantImportedPersonnelDrawer from './TenantImportedPersonnelDrawer.vue';
import TenantIdentityInitializationDrawer from './TenantIdentityInitializationDrawer.vue';

type Option = { id: string; title: string };
type DirectoryScope = { providerId: string; rootId: string; path: Option[] };
type Status = {
  policyId?: string;
  initialized: boolean;
  imported: boolean;
  scopeId?: string;
  departments: Option[];
  activeRootIds?: string[];
  completedJobId?: string;
  jobId?: string;
};
type Step = 'overview' | 'scope' | 'authorization' | 'organization' | 'mapped' | 'single';

const props = defineProps<{ context: ModulePageDrawerContext; openPage: (page: PageDescriptor) => void }>();
const { t } = useLanguageContext();
const text = (key: string) => t(`platform.directory-provisioning.${key}`);
const tenantId = String(props.context.record?.id ?? '');
const http = withHttpHeaders(props.context.module.http, { 'X-MuYun-Tenant-Id': tenantId });
const prefix = `/iam.tenant_identity_policy/initialization/${encodeURIComponent(tenantId)}`;
const currentUser = useCurrentUserContext();
const providers = ref<Option[]>([]);
const providerId = ref('');
const status = ref<Status>();
const selected = ref<DirectoryScope>();
const authorizedRoot = ref('');
const step = ref<Step>('overview');
const mode = ref<'mapped' | 'single'>('mapped');
const busy = ref(false);
const childBusy = ref(false);
const preparedMappings = ref(false);
const resumingAuthorization = ref(false);
const jobBrowser = ref<InstanceType<typeof DirectoryJobBrowser>>();
let mounted = true;
onBeforeUnmount(() => {
  mounted = false;
});
watch(
  () => currentUser?.value?.userId,
  (_, previous) => {
    if (previous === undefined) return;
    mounted = false;
    props.context.setCloseBlocked(false);
    props.context.close();
  },
  { flush: 'sync' },
);

const activeRoots = computed(() => status.value?.activeRootIds ?? []);
const approved = computed(() => status.value?.departments.some(({ id }) => id === selected.value?.rootId));
const resumable = computed(() => status.value?.departments ?? []);
const alternateMode = computed(() => !status.value?.initialized && !preparedMappings.value);
const activeJob = computed(
  () => status.value?.completedJobId ?? (status.value?.initialized ? status.value.jobId : undefined),
);
const childContext: ModulePageDrawerContext = {
  ...props.context,
  setCloseBlocked(blocked) {
    childBusy.value = blocked;
    props.context.setCloseBlocked(busy.value || blocked || Boolean(settingsPolicyId.value));
  },
};

const settingsPolicyId = ref<string>();
const settingsBusy = ref(false);
let beforeSettingsClose: (() => boolean | Promise<boolean>) | undefined;
function openSettings(policyId: string) {
  settingsPolicyId.value = policyId;
  props.context.setCloseBlocked(true);
}
const settingsContext: ModulePageDrawerContext = {
  ...props.context,
  setCloseBlocked(blocked) {
    settingsBusy.value = blocked;
  },
  setBeforeClose(guard) {
    beforeSettingsClose = guard;
  },
  close() {
    settingsPolicyId.value = undefined;
    settingsBusy.value = false;
    beforeSettingsClose = undefined;
    props.context.setCloseBlocked(busy.value || childBusy.value);
  },
};

function options(list: Option[]) {
  return list.map(({ id, title }) => ({ value: id, label: title }));
}
const modes = computed(() => [
  { value: 'mapped', label: text('mode-mapped') },
  { value: 'single', label: text('mode-single') },
]);
const visibleSteps = computed<Step[]>(() =>
  mode.value === 'single'
    ? ['scope', 'authorization', 'single']
    : ['scope', 'authorization', 'organization', 'mapped'],
);
function switchTo(next: Step) {
  props.context.setOperation(undefined);
  props.context.setBeforeClose(undefined);
  props.context.setTitleActions([]);
  props.context.setSubtitle(undefined);
  childBusy.value = false;
  step.value = next;
}
async function request<T>(action: string, body?: object) {
  return actionResultData(
    await http.request<T | WebActionResultEnvelope<T>>({
      path: `${prefix}/${action}`,
      ...(body ? { method: 'POST', body } : {}),
    }),
  );
}
async function run(action: () => Promise<void>) {
  if (busy.value || childBusy.value) return;
  busy.value = true;
  props.context.setCloseBlocked(true);
  try {
    await action();
  } catch (error) {
    if (mounted) presentPlatformError(error, { source: 'tenant-directory-provisioning', phase: 'action' });
  } finally {
    if (mounted) {
      busy.value = false;
      props.context.setCloseBlocked(childBusy.value || Boolean(settingsPolicyId.value));
    }
  }
}
async function loadStatus() {
  const next = await request<Status>('state', { providerId: providerId.value });
  if (mounted) status.value = next;
}
function chooseProvider(value: unknown) {
  if (busy.value) return;
  providerId.value = typeof value === 'string' ? value : '';
  status.value = undefined;
  mode.value = 'mapped';
  selected.value = undefined;
  authorizedRoot.value = '';
  if (providerId.value) void run(loadStatus);
}
onMounted(
  () =>
    void run(async () => {
      if (currentUser?.value && !currentUser.value.system) return;
      const list = await request<Option[]>('providers');
      if (!mounted) return;
      providers.value = list;
      if (list.length === 1) {
        providerId.value = list[0]!.id;
        await loadStatus();
      }
    }),
);

async function readScope(rootId: string) {
  return request<Option[]>('organization-root', { providerId: providerId.value, rootId });
}
async function prepareScope(candidate: DirectoryScope, resuming = false) {
  const existingRoot = resuming && activeRoots.value.includes(candidate.rootId);
  if (status.value?.initialized && !existingRoot) {
    if (candidate.path.some(({ id }) => activeRoots.value.includes(id)))
      throw new Error(text('scope-overlap'));
    for (const id of activeRoots.value) {
      const path = await readScope(id);
      if (!mounted) return;
      if (path.some((part) => part.id === candidate.rootId)) throw new Error(text('scope-overlap'));
    }
  }
  let mapped = false;
  if (status.value?.departments.some(({ id }) => id === candidate.rootId)) {
    const tree = await request<{ mappings: Record<string, { targetTitle?: string }> }>('organization-tree', {
      providerId: candidate.providerId,
      rootId: candidate.rootId,
    });
    mapped = Object.values(tree.mappings ?? {}).some(({ targetTitle }) => Boolean(targetTitle));
  }
  if (!mounted) return;
  selected.value = candidate;
  preparedMappings.value = mapped;
  resumingAuthorization.value = resuming;
  if (status.value?.initialized || mapped || resuming) mode.value = 'mapped';
  switchTo('authorization');
}
function continueAuthorized() {
  void run(async () => {
    const rootId = authorizedRoot.value;
    const path = await readScope(rootId);
    if (mounted) await prepareScope({ providerId: providerId.value, rootId, path }, true);
  });
}
function authorizeOrContinue() {
  void run(async () => {
    const scope = selected.value;
    if (!scope) return;
    if (!approved.value) {
      await request('grant', { providerId: scope.providerId, departmentIds: [scope.rootId], append: true });
    }
    if (mounted)
      switchTo(mode.value === 'single' ? 'single' : preparedMappings.value ? 'mapped' : 'organization');
  });
}
function returnToOverview() {
  selected.value = undefined;
  authorizedRoot.value = '';
  mode.value = 'mapped';
  switchTo('overview');
  void run(loadStatus);
}
function resumeExisting() {
  selected.value = undefined;
  mode.value = status.value?.imported ? 'mapped' : 'single';
  switchTo(mode.value);
}
</script>

<template>
  <div class="directory-provisioning">
    <ol v-if="step !== 'overview'" class="provisioning-steps">
      <li
        v-for="(item, index) in visibleSteps"
        :key="item"
        :aria-current="item === step ? 'step' : undefined"
      >
        <span class="step-number" aria-hidden="true">{{ index + 1 }}</span>
        <span>{{ text(item) }}</span>
      </li>
    </ol>
    <template v-if="step === 'overview'">
      <div v-if="providers.length" class="overview-source">
        <label v-if="providers.length > 1" for="provisioning-provider">{{ text('source') }}</label>
        <span v-else>{{ text('source') }}</span>
        <strong v-if="providers.length === 1">{{ providers[0]?.title }}</strong>
        <UiSelect
          v-else
          id="provisioning-provider"
          class="overview-provider-select"
          :value="providerId || undefined"
          :options="options(providers)"
          :placeholder="text('choose-source')"
          :disabled="busy"
          @update:value="chooseProvider"
        />
      </div>
      <p v-if="!busy && !providers.length">{{ text('no-sources') }}</p>
      <template v-if="status">
        <section v-if="status.initialized" class="provisioning-section overview-card">
          <header class="overview-section-header">
            <h3>{{ text('active-scope') }}</h3>
            <div class="overview-actions">
              <UiButton
                v-if="activeJob"
                type="link"
                :disabled="busy"
                @click="jobBrowser?.openSummary(activeJob)"
              >
                {{ text('last-job') }}
              </UiButton>
              <UiButton
                v-if="status.policyId && status.activeRootIds?.length"
                type="link"
                :disabled="busy"
                @click="openSettings(status.policyId)"
              >
                {{ text('policy-settings') }}
              </UiButton>
              <UiButton v-if="!status.scopeId" type="link" :disabled="busy" @click="resumeExisting">
                {{ text(status.imported ? 'view-mapped' : 'view-single') }}
              </UiButton>
            </div>
          </header>
          <ul v-if="activeRoots.length" class="overview-scope-list">
            <li v-for="id in activeRoots" :key="id">
              {{ status.departments.find((item) => item.id === id)?.title ?? id }}
            </li>
          </ul>
          <p v-else>{{ text('single-active') }}</p>
        </section>
        <section v-if="status.scopeId" class="provisioning-section overview-card">
          <header class="overview-section-header">
            <h3>{{ text('personnel-in-progress') }}</h3>
            <UiButton type="primary" :disabled="busy" @click="resumeExisting">
              {{ text('continue-personnel') }}
            </UiButton>
          </header>
        </section>
        <template v-else-if="!status.initialized || status.imported">
          <section v-if="resumable.length" class="provisioning-section overview-card">
            <h3>{{ text('authorized-scopes') }}</h3>
            <div class="overview-resume">
              <label class="overview-resume-field">
                <span class="overview-resume-label">{{ text('choose-authorized') }}</span>
                <UiSelect
                  class="overview-resume-select"
                  :placeholder="text('choose-authorized')"
                  :value="authorizedRoot || undefined"
                  :options="options(resumable)"
                  :disabled="busy"
                  @update:value="authorizedRoot = String($event ?? '')"
                />
              </label>
              <UiButton type="primary" :disabled="!authorizedRoot || busy" @click="continueAuthorized">
                {{ text('continue-scope') }}
              </UiButton>
            </div>
          </section>
          <div class="overview-footer">
            <UiButton
              :type="resumable.length ? 'default' : 'primary'"
              :disabled="busy"
              @click="switchTo('scope')"
            >
              {{ text(status.initialized ? 'append-scope' : 'choose-scope') }}
            </UiButton>
          </div>
        </template>
      </template>
      <div v-else-if="providerId && !busy" class="overview-footer">
        <UiButton @click="run(loadStatus)">{{ text('reload') }}</UiButton>
      </div>
    </template>
    <template v-else-if="step === 'scope'">
      <section v-if="!status?.initialized" class="provisioning-section">
        <h3>{{ text('ownership') }}</h3>
        <UiRadioGroup v-model:value="mode" :options="modes" :disabled="busy || childBusy" />
        <p>{{ text(mode === 'mapped' ? 'mapped-help' : 'single-help') }}</p>
      </section>
      <TenantOrganizationImportDrawer
        :context="childContext"
        :initial-source="{ providerId, rootId: selected?.rootId }"
        :select-scope="(scope) => run(() => prepareScope(scope))"
      >
        <template #secondary-actions>
          <UiButton :disabled="busy || childBusy" @click="returnToOverview">
            {{ text('back-overview') }}
          </UiButton>
        </template>
      </TenantOrganizationImportDrawer>
    </template>
    <template v-else-if="step === 'authorization' && selected">
      <section class="provisioning-section">
        <h3>{{ text('selected-scope') }}</h3>
        <p>{{ selected.path.map(({ title }) => title).join(' / ') }}</p>
        <p v-if="preparedMappings">{{ text('organizations-imported') }}</p>
        <p v-else>{{ text(approved ? 'scope-authorized' : 'scope-authorization-help') }}</p>
      </section>
      <section v-if="alternateMode && resumingAuthorization" class="provisioning-section">
        <h3>{{ text('ownership') }}</h3>
        <UiRadioGroup v-model:value="mode" :options="modes" :disabled="busy" />
        <p>{{ text(mode === 'mapped' ? 'mapped-help' : 'single-help') }}</p>
      </section>
      <DrawerOperationBar>
        <UiButton :disabled="busy || childBusy" @click="returnToOverview">
          {{ text('back-overview') }}
        </UiButton>
        <UiButton :disabled="busy" @click="switchTo('scope')">{{ text('change-scope') }}</UiButton>
        <UiButton v-if="approved && preparedMappings" :disabled="busy" @click="switchTo('organization')">
          {{ text('supplement-organization') }}
        </UiButton>
        <UiButton type="primary" :loading="busy" @click="authorizeOrContinue">{{
          text(
            !approved
              ? 'confirm-authorization'
              : mode === 'single' || preparedMappings
                ? 'continue-personnel'
                : 'continue-organization',
          )
        }}</UiButton>
      </DrawerOperationBar>
    </template>
    <TenantOrganizationImportDrawer
      v-else-if="step === 'organization' && selected"
      :context="childContext"
      :initial-source="selected"
      :open-personnel="() => switchTo('mapped')"
      :defer-personnel="returnToOverview"
    >
      <template #secondary-actions>
        <UiButton :disabled="busy || childBusy" @click="returnToOverview">
          {{ text('back-overview') }}
        </UiButton>
      </template>
    </TenantOrganizationImportDrawer>
    <TenantImportedPersonnelDrawer
      v-else-if="step === 'mapped'"
      :context="childContext"
      :open-page="openPage"
      :initial-provider-id="providerId"
      :open-settings="openSettings"
      :imported-root-id="selected?.rootId"
    >
      <template #secondary-actions>
        <UiButton :disabled="busy || childBusy" @click="returnToOverview">
          {{ text('back-overview') }}
        </UiButton>
      </template>
    </TenantImportedPersonnelDrawer>
    <TenantIdentityInitializationDrawer
      v-else-if="step === 'single'"
      :context="childContext"
      :open-page="openPage"
      :initial-provider-id="providerId"
      :initial-department-id="selected?.rootId"
    />
    <DrawerOperationBar v-if="step === 'single'">
      <UiButton :disabled="busy || childBusy" @click="returnToOverview">
        {{ text('back-overview') }}
      </UiButton>
    </DrawerOperationBar>
    <RecordDetailDrawer
      v-if="settingsPolicyId"
      :open="true"
      :title="text('policy-settings')"
      width="wide"
      dismissal="explicit"
      :before-close="() => !settingsBusy && (beforeSettingsClose?.() ?? true)"
      @close="settingsContext.close()"
    >
      <ImportedDirectoryPolicyDrawer
        :context="settingsContext"
        :policy-target="{ policyId: settingsPolicyId, tenantId }"
      />
    </RecordDetailDrawer>
    <DirectoryJobBrowser ref="jobBrowser" :http="http" show-record-fields />
  </div>
</template>

<style scoped>
.directory-provisioning {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 12px;
  padding: 12px;
}
.provisioning-steps {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
  margin: 0;
  padding: 6px 0 10px;
  list-style: none;
  color: var(--muyun-text-muted);
}
.provisioning-steps li {
  display: inline-flex;
  align-items: baseline;
  gap: 5px;
}
.provisioning-steps [aria-current] {
  color: var(--muyun-primary);
  font-weight: 600;
}
.step-number {
  font-variant-numeric: tabular-nums;
}
.step-number::after {
  content: '.';
}
.directory-provisioning :deep(.drawer-operation-bar-actions) {
  flex-wrap: wrap;
}
.provisioning-section {
  display: grid;
  justify-items: start;
  gap: 8px;
  border: 1px solid var(--muyun-border);
  border-radius: 6px;
  padding: 12px;
}
.overview-card {
  justify-items: stretch;
  min-width: 0;
  background: var(--muyun-surface);
}
.overview-source,
.overview-section-header,
.overview-actions,
.overview-resume,
.overview-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  min-width: 0;
}
.overview-source > :is(label, span) {
  color: var(--muyun-text-muted);
}
.overview-source :deep(.overview-provider-select) {
  width: min(100%, 16rem);
}
.overview-section-header {
  justify-content: space-between;
}
.overview-actions {
  gap: 4px 12px;
}
.overview-actions :deep(.ant-btn) {
  padding-inline: 0;
}
.overview-resume-field {
  flex: 1 1 15rem;
  max-width: min(100%, 28rem);
  min-width: 0;
}
.overview-resume-label {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
}
.overview-resume-field :deep(.overview-resume-select) {
  width: 100%;
}
.overview-scope-list {
  list-style: none;
  padding: 0;
  max-block-size: 11rem;
  overflow: auto;
}
.overview-scope-list li {
  padding-block: 6px;
  border-block-start: 1px solid var(--muyun-border-subtle);
}
.overview-footer {
  justify-content: flex-end;
}
h3,
p,
ul {
  margin: 0;
  overflow-wrap: anywhere;
}
h3 {
  font-size: var(--muyun-font-size-section, 14px);
}
</style>
