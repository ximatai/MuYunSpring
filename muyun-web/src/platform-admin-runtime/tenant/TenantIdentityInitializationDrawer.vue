<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch, watchEffect } from 'vue';
import { actionResultData, useLanguageContext, withHttpHeaders } from '@muyun/web-core';
import type { PageDescriptor, WebActionResultEnvelope } from '@muyun/web-contracts';
import {
  ModuleReferenceRecordDetailBrowser,
  type ModulePageDrawerContext,
} from '@muyun/dynamic-page-runtime';
import {
  ReferencePicker,
  presentPlatformError,
  type ReferencePickerProvider,
} from '@muyun/platform-components';
import { UiButton, UiInput, UiSelect, UiSpin } from '@muyun/vue-ui-antdv';
import { useCurrentUserContext } from '../currentUserContext';

const props = defineProps<{
  context: ModulePageDrawerContext;
  openPage: (page: PageDescriptor) => void;
  initialProviderId?: string;
  initialDepartmentId?: string;
}>();
const { t } = useLanguageContext();
const currentUser = useCurrentUserContext();
type Option = { id: string; title: string };
type SourceState = {
  policyId?: string;
  initialized: boolean;
  departments: Option[];
  scopeId?: string;
  jobId?: string;
  imported?: boolean;
  selection?: Partial<Record<'department' | Target, string>>;
};
type Impact = { scopeId?: string; runId?: string; statistics?: Record<string, number> };
type Target = 'organization' | 'position' | 'role';
const modules = { organization: 'iam.organization', position: 'iam.position', role: 'iam.role' } as const;

const tenantId = String(props.context.record?.id ?? '');
const http = withHttpHeaders(props.context.module.http, { 'X-MuYun-Tenant-Id': tenantId });
const prefix = `/iam.tenant_identity_policy/initialization/${encodeURIComponent(tenantId)}`;
const providers = ref<Option[]>([]);
const providerId = ref('');
const state = ref<SourceState>();
const departmentId = ref('');
const selections = ref<Record<Target, string | undefined>>({
  organization: undefined,
  position: undefined,
  role: undefined,
});
const approving = ref(false);
const grantCode = ref<string>();
const impact = ref<Impact>();
const previewJob = ref<string>();
const formalJob = ref<string>();
const busy = ref(false);
const loaded = ref(false);
const recordBrowser = ref<InstanceType<typeof ModuleReferenceRecordDetailBrowser>>();
let active = true;
onBeforeUnmount(() => {
  active = false;
});

const available = computed(() => state.value && !state.value.initialized && !state.value.scopeId);
const ready = computed(
  () =>
    available.value &&
    Boolean(
      departmentId.value &&
      selections.value.organization &&
      selections.value.position &&
      selections.value.role,
    ),
);
const approvedReport = computed(
  () =>
    !state.value?.imported &&
    impact.value?.scopeId === state.value?.scopeId &&
    Boolean(impact.value?.runId) &&
    Number.isSafeInteger(impact.value?.statistics?.expectedAccountsCreated) &&
    Number.isSafeInteger(impact.value?.statistics?.expectedAccountsReused),
);
const formalReceipt = computed(() => formalJob.value ?? state.value?.jobId);
const selectedTargets = computed(() => [
  [t('platform.federation.initialization-department', '已授权部门子树'), state.value?.selection?.department],
  [t('platform.federation.initialization-organization', '目标机构'), state.value?.selection?.organization],
  [t('platform.federation.initialization-position', '默认岗位'), state.value?.selection?.position],
  [t('platform.federation.initialization-role', '普通任职角色'), state.value?.selection?.role],
]);

function candidates(target: Target, organizationId?: string): ReferencePickerProvider {
  const cache = new Map<string, Option>();
  return {
    identity: {
      targetModuleAlias: modules[target],
      source: { kind: 'targetReference', id: `${tenantId}:${target}:${organizationId ?? ''}` },
    },
    async searchPage({ keyword, pageNum, pageSize }) {
      const response = await request<{ records: Option[]; total: number }>(`${prefix}/targets`, {
        target,
        organizationId,
        keyword,
        page: pageNum,
        size: pageSize,
      });
      for (const row of response.records) cache.set(row.id, row);
      return response;
    },
    async resolve(ids) {
      return ids.flatMap((id) => {
        const option = cache.get(id);
        return option ? [option] : [];
      });
    },
  };
}
const organizations = candidates('organization');
const positions = candidates('position');
const roles = computed(() => candidates('role', selections.value.organization));

async function request<T>(path: string, body?: object, textReceipt = false): Promise<T> {
  const response = await http.request<T | WebActionResultEnvelope<T>>({
    method: body === undefined ? 'GET' : 'POST',
    path,
    ...(body === undefined ? {} : { body }),
    ...(textReceipt ? { headers: { Accept: 'text/plain' } } : {}),
  });
  return actionResultData(response);
}

async function run(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  try {
    await action();
  } catch (error) {
    if (active) presentPlatformError(error, { source: 'tenant-identity-initialization', phase: 'action' });
  } finally {
    if (active) busy.value = false;
  }
}

function optionValues(options: Option[]) {
  return options.map(({ id, title }) => ({ value: id, label: title }));
}

async function loadSource() {
  const next = await request<SourceState>(`${prefix}/state`, { providerId: providerId.value });
  if (!active) return;
  state.value = next;
  if (!next.departments.some(({ id }) => id === departmentId.value)) departmentId.value = '';
}

function selectSource(value: unknown) {
  if (busy.value) return;
  providerId.value = typeof value === 'string' ? value : '';
  state.value = undefined;
  departmentId.value = '';
  impact.value = undefined;
  previewJob.value = undefined;
  formalJob.value = undefined;
  grantCode.value = undefined;
  approving.value = false;
  if (providerId.value) void run(loadSource);
}

async function grant() {
  const code = String(grantCode.value ?? '').trim();
  if (!code || !providerId.value) return;
  await run(async () => {
    const departmentIds = [...new Set([...(state.value?.departments.map(({ id }) => id) ?? []), code])];
    await request(`${prefix}/grant`, { providerId: providerId.value, departmentIds });
    if (!active) return;
    grantCode.value = undefined;
    approving.value = false;
    await loadSource();
    if (active && state.value?.departments.some(({ id }) => id === code)) departmentId.value = code;
  });
}

function setTarget(target: Target, value: unknown) {
  selections.value[target] = typeof value === 'string' ? value : undefined;
  if (target === 'organization') selections.value.role = undefined;
}

function openManagement(moduleAlias: string, title: string) {
  props.openPage({
    pageType: 'dynamic-module',
    openMode: 'dynamic-runner',
    hostType: 'module-page-host',
    target: { moduleAlias },
    title,
    tabPolicy: { identity: 'by-target', cacheable: true },
  });
}

function policyAction<T>(id: string, action: 'preview' | 'scopeImpact' | 'confirmScope', body = {}) {
  return request<T>(
    `/iam.tenant_identity_policy/${encodeURIComponent(id)}/${action}`,
    body,
    action !== 'scopeImpact',
  );
}

function requireReceipt(value: unknown) {
  if (typeof value !== 'string' || !value.trim())
    throw new Error(t('platform.federation.receipt-missing', '未收到作业编号，请到作业运行核对提交结果。'));
  return value.trim();
}

async function preview() {
  if (!ready.value) return;
  await run(async () => {
    const policyId = requireReceipt(
      await request(
        `${prefix}/stage`,
        {
          providerId: providerId.value,
          departmentId: departmentId.value,
          organizationId: selections.value.organization,
          positionId: selections.value.position,
          roleId: selections.value.role,
        },
        true,
      ),
    );
    if (!active) return;
    await loadSource();
    if (!active) return;
    previewJob.value = requireReceipt(await policyAction(policyId, 'preview'));
  });
}

async function refreshPreview() {
  const policyId = state.value?.policyId;
  if (!policyId) return;
  await run(async () => {
    impact.value = undefined;
    await loadSource();
    if (active && state.value?.scopeId && !state.value.jobId) {
      const next = await policyAction<Impact>(policyId, 'scopeImpact');
      if (active) impact.value = next;
    }
  });
}

async function repeatPreview() {
  const policyId = state.value?.policyId;
  if (!policyId) return;
  await run(async () => {
    impact.value = undefined;
    previewJob.value = requireReceipt(await policyAction(policyId, 'preview'));
  });
}

async function confirm() {
  const policyId = state.value?.policyId;
  if (!policyId || !approvedReport.value || formalReceipt.value) return;
  await run(async () => {
    const report = impact.value;
    impact.value = undefined;
    formalJob.value = requireReceipt(
      await policyAction(policyId, 'confirmScope', {
        scopeId: report?.scopeId,
        runId: report?.runId,
      }),
    );
  });
}

async function discard() {
  const proposal = state.value;
  if (!proposal?.policyId || !proposal.scopeId) return;
  await run(async () => {
    await request(`${prefix}/cancel`, { policyId: proposal.policyId, scopeId: proposal.scopeId });
    if (!active) return;
    impact.value = undefined;
    previewJob.value = undefined;
    formalJob.value = undefined;
    await loadSource();
  });
}

function openJob(id: string) {
  void recordBrowser.value?.openRecord('platform.job_run', id);
}

function closeForActorChange() {
  active = false;
  busy.value = false;
  providers.value = [];
  state.value = undefined;
  impact.value = undefined;
  props.context.setCloseBlocked(false);
  props.context.close();
}

watch(
  () => currentUser?.value?.userId,
  (_, previous) => {
    if (previous !== undefined) closeForActorChange();
  },
  { flush: 'sync' },
);

onMounted(
  () =>
    void run(async () => {
      if (currentUser?.value && !currentUser.value.system) {
        closeForActorChange();
        return;
      }
      const options = await request<Option[]>(`${prefix}/providers`);
      if (active) {
        providers.value = options;
        loaded.value = true;
        const initial = props.initialProviderId;
        if (initial && options.some(({ id }) => id === initial)) {
          providerId.value = initial;
          departmentId.value = props.initialDepartmentId ?? '';
          await loadSource();
        }
      }
    }),
);

watchEffect(() => {
  props.context.setCloseBlocked(busy.value);
  props.context.setOperation(
    available.value
      ? {
          actions: [
            {
              key: 'preview',
              label: t('platform.federation.preview', '预览通讯录'),
              emphasis: 'primary',
              disabled: !ready.value || busy.value,
              loading: busy.value,
              run: preview,
            },
          ],
        }
      : approvedReport.value && !formalReceipt.value
        ? {
            actions: [
              {
                key: 'confirm',
                label: t('platform.federation.initialization-confirm', '确认开户'),
                emphasis: 'primary',
                disabled: busy.value,
                loading: busy.value,
                run: confirm,
              },
            ],
          }
        : undefined,
  );
});
</script>

<template>
  <UiSpin :spinning="busy">
    <section class="initialization-fields">
      <label for="initialization-provider">{{
        t('platform.federation.initialization-source', '外部身份源')
      }}</label>
      <UiSelect
        id="initialization-provider"
        :value="providerId || undefined"
        :options="optionValues(providers)"
        :disabled="busy || Boolean(initialProviderId)"
        @update:value="selectSource"
      />
      <p v-if="loaded && !providers.length">
        {{ t('platform.federation.initialization-no-providers', '暂无可用的通讯录身份源。') }}
      </p>

      <p v-if="state?.imported" role="status">此身份源采用导入的组织映射，请打开「按组织映射开户」。</p>
      <template v-else-if="state?.initialized">
        <p role="status">
          {{
            t(
              'platform.federation.initialization-active',
              '该身份源已有生效同步范围。可在外部登录方式中继续管理。',
            )
          }}
        </p>
        <div class="initialization-actions">
          <UiButton
            @click="
              openManagement(
                'iam.tenant_identity_policy',
                t('platform.federation.initialization-login-settings', '外部登录方式'),
              )
            "
          >
            {{ t('platform.federation.initialization-login-settings', '外部登录方式') }}
          </UiButton>
          <UiButton v-if="formalReceipt" @click="openJob(formalReceipt)">
            {{ t('platform.federation.open-job', '查看作业运行') }}
          </UiButton>
        </div>
      </template>

      <template v-else-if="available">
        <label for="initialization-department">{{
          t('platform.federation.initialization-department', '已授权部门子树')
        }}</label>
        <UiSelect
          id="initialization-department"
          :value="departmentId || undefined"
          :options="optionValues(state!.departments)"
          :disabled="busy || !state!.departments.length || Boolean(initialDepartmentId)"
          @update:value="departmentId = typeof $event === 'string' ? $event : ''"
        />
        <p v-if="!state!.departments.length">
          {{
            t(
              'platform.federation.initialization-no-roots',
              '尚未授权部门。请先核对当前租户应接入的外部部门。',
            )
          }}
        </p>
        <UiButton v-if="!initialProviderId && !approving" :disabled="busy" @click="approving = true">
          {{ t('platform.federation.initialization-approve-root', '授权部门子树') }}
        </UiButton>
        <div v-else-if="approving" class="approval">
          <label for="initialization-root-code">{{
            t('platform.federation.initialization-root-code', '已核实的外部部门编码')
          }}</label>
          <UiInput
            id="initialization-root-code"
            v-model:value="grantCode"
            :maxlength="128"
            :disabled="busy"
          />
          <UiButton :disabled="busy || !String(grantCode ?? '').trim()" @click="grant">
            {{ t('platform.federation.initialization-save-grant', '保存部门授权') }}
          </UiButton>
          <UiButton :disabled="busy" @click="approving = false">{{
            t('platform.action.cancel', '取消')
          }}</UiButton>
        </div>

        <label for="initialization-organization">{{
          t('platform.federation.initialization-organization', '目标机构')
        }}</label>
        <ReferencePicker
          id="initialization-organization"
          :provider="organizations"
          :value="selections.organization"
          :disabled="busy"
          @update:value="setTarget('organization', $event)"
        />
        <label for="initialization-position">{{
          t('platform.federation.initialization-position', '默认岗位')
        }}</label>
        <ReferencePicker
          id="initialization-position"
          :provider="positions"
          :value="selections.position"
          :disabled="busy"
          @update:value="setTarget('position', $event)"
        />
        <label for="initialization-role">{{
          t('platform.federation.initialization-role', '普通任职角色')
        }}</label>
        <ReferencePicker
          id="initialization-role"
          :provider="roles"
          :value="selections.role"
          :disabled="busy || !selections.organization"
          @update:value="setTarget('role', $event)"
        />

        <p>
          {{
            t(
              'platform.federation.initialization-create-hint',
              '可在标准管理页选择当前租户并新建资料，再返回这里继续。',
            )
          }}
        </p>
        <div class="initialization-actions">
          <UiButton
            v-for="entry in [
              ['iam.organization', t('platform.federation.initialization-manage-organizations', '管理机构')],
              [
                'iam.position_category',
                t('platform.federation.initialization-manage-categories', '管理岗位分类'),
              ],
              ['iam.position', t('platform.federation.initialization-manage-positions', '管理岗位')],
              ['iam.role', t('platform.federation.initialization-manage-roles', '管理角色')],
            ]"
            :key="entry[0]"
            :disabled="busy"
            @click="openManagement(entry[0]!, entry[1]!)"
            >{{ entry[1] }}</UiButton
          >
        </div>
      </template>

      <template v-else-if="state?.scopeId">
        <dl v-if="state.selection">
          <template v-for="[label, value] in selectedTargets" :key="label">
            <dt>{{ label }}</dt>
            <dd>{{ value ?? '—' }}</dd>
          </template>
        </dl>
        <p v-if="formalReceipt" role="status">
          {{
            t(
              'platform.federation.initialization-queued',
              '初始化已提交。请查看作业结果。作业失败后可丢弃本方案并重新预览。',
            )
          }}
        </p>
        <template v-else>
          <dl v-if="approvedReport">
            <dt>{{ t('platform.federation.initialization-expected-created', '预计新增账号') }}</dt>
            <dd>{{ impact?.statistics?.expectedAccountsCreated }}</dd>
            <dt>{{ t('platform.federation.initialization-expected-reused', '预计复用账号') }}</dt>
            <dd>{{ impact?.statistics?.expectedAccountsReused }}</dd>
          </dl>
          <p v-else role="status">
            {{
              t('platform.federation.initialization-preview-pending', '请等待预览成功，再刷新查看开户差异。')
            }}
          </p>
        </template>
        <div class="initialization-actions">
          <template v-if="formalReceipt">
            <UiButton @click="openJob(formalReceipt)">{{
              t('platform.federation.open-job', '查看作业运行')
            }}</UiButton>
            <UiButton :disabled="busy" @click="refreshPreview">{{
              t('platform.federation.refresh-report', '刷新报告')
            }}</UiButton>
          </template>
          <template v-else>
            <UiButton v-if="previewJob" @click="openJob(previewJob)">
              {{ t('platform.federation.initialization-preview-job', '查看预览作业') }}
            </UiButton>
            <UiButton :disabled="busy" @click="refreshPreview">{{
              t('platform.federation.refresh-report', '刷新报告')
            }}</UiButton>
            <UiButton :disabled="busy" @click="repeatPreview">{{
              t('platform.federation.preview', '预览通讯录')
            }}</UiButton>
          </template>
          <UiButton :disabled="busy" @click="discard">
            {{ t('platform.federation.initialization-discard', '丢弃初始化方案') }}
          </UiButton>
        </div>
      </template>
    </section>
    <ModuleReferenceRecordDetailBrowser ref="recordBrowser" :http="http" />
  </UiSpin>
</template>

<style scoped>
.initialization-fields,
.approval {
  display: grid;
  gap: 10px;
}
.initialization-fields label {
  font-weight: 600;
}
.initialization-fields p,
.initialization-fields dd {
  margin: 0;
}
.initialization-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
</style>
