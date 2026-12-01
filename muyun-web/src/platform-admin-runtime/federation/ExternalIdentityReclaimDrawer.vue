<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch, watchEffect } from 'vue';
import { AppError, actionResultData, useLanguageContext, withHttpHeaders } from '@muyun/web-core';
import type { WebActionResultEnvelope } from '@muyun/web-contracts';
import {
  ModuleReferenceRecordDetailBrowser,
  type ModulePageDrawerContext,
} from '@muyun/dynamic-page-runtime';
import { presentPlatformError } from '@muyun/platform-components';
import { UiButton, UiCheckbox, UiDataTable, UiSelect, UiSpin, UiTextArea } from '@muyun/vue-ui-antdv';
import { useCurrentUserContext } from '../currentUserContext';

const props = defineProps<{ context: ModulePageDrawerContext }>();
const language = useLanguageContext();
const actor = useCurrentUserContext();
const t = (key: string, fallback: string) => language.t(`platform.federation.reclaim-${key}`, fallback);
const root = '/iam.external_identity/reclaim';
const scopedTenant = props.context.scope?.record?.id;
const http = scopedTenant
  ? withHttpHeaders(props.context.module.http, { 'X-MuYun-Tenant-Id': String(scopedTenant) })
  : props.context.module.http;
const pageSize = 20;
const limit = 200;

type Source = { id: string; title: string };
type Candidate = {
  id: string;
  version: number;
  title?: string;
  externalUserId: string;
  bindingSource: string;
};
type ReviewPointer = { id: string; providerId: string; createdAt: string; jobRunId?: string };
type CandidatePage = { sources: Source[]; records: Candidate[]; total: number; recent: ReviewPointer[] };
type ReviewRow = {
  bindingId: string;
  userId: string;
  decision: 'ELIGIBLE' | 'EXCEPTION_REQUIRED' | 'PROTECTED';
  reason: string;
  outcome?: string;
  outcomeReason?: string;
  abandonmentApproved?: boolean;
};
type Review = {
  id: string;
  providerId: string;
  reason: string;
  expiresAt: string;
  jobRunId?: string;
  canAbandon: boolean;
  rows: ReviewRow[];
};

const sources = ref<Source[]>([]);
const recent = ref<ReviewPointer[]>([]);
const source = ref('');
const page = ref(1);
const total = ref(0);
const records = ref<Candidate[]>([]);
const selected = ref(new Map<string, Candidate>());
const abandonment = ref(new Set<string>());
const note = ref('');
const review = ref<Review>();
const reviewUnavailable = ref(false);
const busy = ref(false);
const recordBrowser = ref<InstanceType<typeof ModuleReferenceRecordDetailBrowser>>();
let active = true;
onBeforeUnmount(() => {
  active = false;
});
watch(
  () => [actor?.value?.userId, actor?.value?.tenantId],
  (next, previous) => {
    if (previous[0] && (next[0] !== previous[0] || next[1] !== previous[1])) {
      active = false;
      review.value = undefined;
      records.value = [];
      recent.value = [];
      selected.value.clear();
      busy.value = false;
      props.context.setCloseBlocked(false);
      props.context.close();
    }
  },
  { flush: 'sync' },
);

const columns = computed(() => [
  { key: 'explicit', title: t('select', '选择'), width: 65 },
  { key: 'title', title: t('name', '外部显示名') },
  { key: 'externalUserId', title: t('external-id', '外部用户标识') },
]);
const reviewColumns = computed(() => [
  { key: 'bindingId', title: t('binding', '绑定记录') },
  { key: 'protection', title: t('protection', '保护检查') },
  { key: 'result', title: t('result', '执行结果') },
]);
const sourceTitle = (id: string) => sources.value.find((item) => item.id === id)?.title ?? id;
const readyToPreview = computed(() => selected.value.size > 0 && !!note.value.trim());
const readyToConfirm = computed(
  () =>
    !!review.value?.rows.some((row) => row.decision === 'ELIGIBLE' || abandonment.value.has(row.bindingId)),
);

async function request<T>(
  path: string,
  options: {
    body?: object;
    query?: Record<string, string | number>;
    receipt?: boolean;
  } = {},
) {
  return actionResultData(
    await http.request<T | WebActionResultEnvelope<T>>({
      method: options.body === undefined ? 'GET' : 'POST',
      path: root + path,
      ...(options.body === undefined ? {} : { body: options.body }),
      ...(options.query === undefined ? {} : { query: options.query }),
      ...(options.receipt ? { headers: { Accept: 'text/plain' } } : {}),
    }),
  );
}

async function run(action: () => Promise<void>) {
  if (busy.value || !active) return;
  busy.value = true;
  try {
    await action();
  } catch (error) {
    if (active)
      presentPlatformError(error, { language, source: 'external-identity-reclaim', phase: 'action' });
  } finally {
    if (active) busy.value = false;
  }
}

function setSelection(row: Candidate, checked: boolean) {
  if (checked && selected.value.size < limit) selected.value.set(row.id, row);
  else if (!checked) selected.value.delete(row.id);
}
function setAbandonment(id: string, checked: boolean) {
  if (checked) abandonment.value.add(id);
  else abandonment.value.delete(id);
}

async function loadSources() {
  const data = await request<CandidatePage>('/candidates');
  if (!active) return;
  sources.value = data.sources;
  recent.value = data.recent;
}

async function loadPage(next: number) {
  if (!source.value) return;
  const data = await request<CandidatePage>('/candidates', {
    query: { providerId: source.value, page: next, size: pageSize },
  });
  if (!active) return;
  records.value = data.records;
  page.value = next;
  total.value = data.total;
}

function chooseSource(value: unknown) {
  if (busy.value) return;
  reviewUnavailable.value = false;
  source.value = typeof value === 'string' ? value : '';
  selected.value.clear();
  records.value = [];
  total.value = 0;
  page.value = 1;
  void run(() => loadPage(1));
}

async function preview() {
  if (!readyToPreview.value) return;
  await run(async () => {
    const next = await request<Review>('/preview', {
      body: {
        providerId: source.value,
        reason: note.value.trim(),
        bindings: [...selected.value.values()].map(({ id, version }) => ({ id, version })),
      },
    });
    if (!active) return;
    review.value = next;
    reviewUnavailable.value = false;
    abandonment.value.clear();
  });
}

async function openReview(id: string) {
  await run(async () => {
    const providerId = review.value?.providerId ?? recent.value.find((item) => item.id === id)?.providerId;
    let next: Review;
    try {
      next = await request<Review>(`/${encodeURIComponent(id)}`);
    } catch (error) {
      await recoverUnavailableReview(error, id, providerId);
      return;
    }
    if (!active) return;
    if (review.value?.id !== id || next.jobRunId) abandonment.value.clear();
    review.value = next;
  });
}

async function confirm() {
  if (!review.value || review.value.jobRunId || !readyToConfirm.value) return;
  const { id, providerId } = review.value;
  await run(async () => {
    const approved = [...abandonment.value];
    const suffix = approved.length ? 'confirmWithAbandonment' : 'confirm';
    let receipt: string;
    try {
      receipt = await request<string>(`/${encodeURIComponent(id)}/${suffix}`, {
        body: { abandonBindingIds: approved },
        receipt: true,
      });
    } catch (error) {
      await recoverUnavailableReview(error, id, providerId);
      return;
    }
    if (typeof receipt !== 'string' || !receipt.trim())
      throw new Error(
        language.t('platform.federation.receipt-missing', '未收到作业编号，请到作业运行核对提交结果。'),
      );
    if (!active || review.value?.id !== id) return;
    review.value = { ...review.value, jobRunId: receipt.trim() };
    props.context.refreshList();
  });
}

async function recoverUnavailableReview(error: unknown, id: string, providerId: string | undefined) {
  if (!(error instanceof AppError) || error.status !== 410) throw error;
  if (!active) return;
  reviewUnavailable.value = true;
  recent.value = recent.value.filter((item) => item.id !== id);
  await returnToSelection(providerId);
}

async function returnToSelection(providerId: string | undefined) {
  review.value = undefined;
  abandonment.value.clear();
  selected.value.clear();
  records.value = [];
  total.value = 0;
  page.value = 1;
  source.value = '';
  await loadSources();
  if (active && providerId && sources.value.some((item) => item.id === providerId)) {
    source.value = providerId;
    await loadPage(1);
  }
}

async function back() {
  await run(() => returnToSelection(review.value?.providerId));
}

const reasons = computed<Record<string, string>>(() => ({
  ACCOUNT_UNAVAILABLE: t('account-unavailable', '账号不可用'),
  ACTIVE_SESSION: t('active-session', '存在活跃会话'),
  BUSINESS_REFERENCE: t('business-reference', '存在业务引用'),
  REFERENCE_CHECK_UNAVAILABLE: t('reference-unavailable', '无法核实业务引用'),
  LOGIN_HISTORY: t('login-history', '已有登录历史'),
  ALTERNATIVE_SIGN_IN: t('alternative', '有其他登录方式'),
  LAST_SIGN_IN_METHOD: t('last-sign-in', '最后可用登录方式'),
  PERMISSION_WITHDRAWN: t('permission-withdrawn', '执行权限已撤回'),
  BINDING_CHANGED: t('binding-changed', '绑定已变更'),
  ABANDONMENT_APPROVED: t('abandonment-approved', '已核实并批准放弃登录路径'),
  ROW_ROLLED_BACK: t('rolled-back', '本条改动已回滚'),
}));
const outcomes = computed<Record<string, string>>(() => ({
  RECLAIMED: t('reclaimed', '已回收'),
  ALREADY_RECLAIMED: t('already-reclaimed', '此前已回收'),
  PROTECTED: t('protected', '保护跳过'),
  STALE: t('stale', '陈旧跳过'),
  FAILED: t('failed', '失败'),
}));
const reviewTitle = (row: ReviewRow) => selected.value.get(row.bindingId)?.externalUserId ?? row.bindingId;

onMounted(() => void run(loadSources));
watchEffect(() => {
  props.context.setCloseBlocked(busy.value);
  props.context.setOperation(
    review.value?.jobRunId
      ? undefined
      : {
          actions: [
            {
              key: review.value ? 'confirm' : 'preview',
              label: review.value ? t('confirm', '确认回收') : t('preview', '预览回收'),
              emphasis: 'primary',
              loading: busy.value,
              disabled: busy.value || !(review.value ? readyToConfirm.value : readyToPreview.value),
              run: review.value ? confirm : preview,
            },
          ],
        },
  );
});
</script>

<template>
  <UiSpin :spinning="busy">
    <section class="reclaim-section">
      <template v-if="!review">
        <p v-if="reviewUnavailable" role="status">
          {{ t('review-unavailable', '此回收预览已过期或不可用。请重新选择绑定并预览。') }}
        </p>
        <label
          >{{ t('provider', '外部身份源') }}
          <UiSelect
            :value="source || undefined"
            :options="sources.map((item) => ({ value: item.id, label: item.title }))"
            :disabled="busy"
            @update:value="chooseSource"
          />
        </label>
        <UiDataTable
          v-if="source"
          :rows="records"
          :columns="columns"
          row-key="id"
          :pagination="{
            current: page,
            total,
            pageSize,
            showSizeChanger: false,
            onChange: (next: number) => run(() => loadPage(next)),
          }"
        >
          <template #cell="{ record, column, value }">
            <UiCheckbox
              v-if="column.key === 'explicit'"
              :checked="selected.has(String(record.id))"
              :aria-label="String(record.externalUserId)"
              :disabled="busy || (selected.size >= limit && !selected.has(String(record.id)))"
              @update:checked="setSelection(record as Candidate, $event)"
            />
            <template v-else>{{ value }}</template>
          </template>
        </UiDataTable>
        <div v-if="source" class="reclaim-controls">
          <span role="status">{{ t('selected', '已选绑定') }} {{ selected.size }}</span>
          <UiButton :disabled="!selected.size || busy" @click="selected.clear()">{{
            t('clear', '清空选择')
          }}</UiButton>
        </div>
        <label
          >{{ t('reason', '回收原因') }}
          <UiTextArea v-model:value="note" :disabled="busy" :maxlength="500" :rows="2" />
        </label>
        <details v-if="recent.length">
          <summary>{{ t('recent', '最近的回收预览和结果') }}</summary>
          <div class="reclaim-controls">
            <UiButton v-for="item in recent" :key="item.id" :disabled="busy" @click="openReview(item.id)">
              {{ sourceTitle(item.providerId) }} · {{ new Date(item.createdAt).toLocaleString() }}
            </UiButton>
          </div>
        </details>
      </template>
      <template v-else>
        <p>{{ sourceTitle(review.providerId) }} · {{ review.reason }}</p>
        <p v-if="!review.jobRunId">
          {{ t('expires', '预览有效至') }} {{ new Date(review.expiresAt).toLocaleString() }}
        </p>
        <p
          v-if="
            review.canAbandon &&
            !review.jobRunId &&
            review.rows.some((row) => row.decision === 'EXCEPTION_REQUIRED')
          "
        >
          {{ t('abandonment-hint', '仅勾选已核实从未使用且允许放弃最后登录方式的旧同步绑定。') }}
        </p>
        <UiDataTable
          :rows="review.rows"
          :columns="reviewColumns"
          row-key="bindingId"
          :pagination="{ pageSize: 20, showSizeChanger: false }"
        >
          <template #cell="{ record, column }">
            <template v-if="column.key === 'bindingId'">{{ reviewTitle(record as ReviewRow) }}</template>
            <template v-else-if="column.key === 'protection'">
              {{ reasons[String(record.reason)] ?? record.reason }}
              <UiCheckbox
                v-if="review.canAbandon && !review.jobRunId && record.decision === 'EXCEPTION_REQUIRED'"
                :checked="abandonment.has(String(record.bindingId))"
                :disabled="busy"
                @update:checked="setAbandonment(String(record.bindingId), $event)"
              >
                {{ t('approve-abandonment', '已核实并批准') }}
              </UiCheckbox>
            </template>
            <template v-else-if="record.outcome">
              {{ outcomes[String(record.outcome)] ?? record.outcome }}
              <small v-if="reasons[String(record.outcomeReason)]">
                · {{ reasons[String(record.outcomeReason)] }}</small
              >
            </template>
            <template v-else>—</template>
          </template>
        </UiDataTable>
        <div class="reclaim-controls">
          <UiButton :disabled="busy" @click="back">{{ t('back', '返回选择') }}</UiButton>
          <UiButton :disabled="busy" @click="openReview(review.id)">{{ t('refresh', '刷新结果') }}</UiButton>
          <UiButton
            v-if="review.jobRunId"
            @click="recordBrowser?.openRecord('platform.job_run', review.jobRunId)"
          >
            {{ language.t('platform.federation.open-job', '查看作业运行') }}
          </UiButton>
        </div>
        <p v-if="review.jobRunId" role="status">
          {{ t('queued', '回收作业已提交') }} · {{ review.jobRunId }}
        </p>
      </template>
    </section>
    <ModuleReferenceRecordDetailBrowser ref="recordBrowser" :http="http" />
  </UiSpin>
</template>

<style scoped>
.reclaim-section {
  display: grid;
  gap: 12px;
}
.reclaim-section label {
  display: grid;
  gap: 5px;
}
.reclaim-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.reclaim-section p {
  margin: 0;
}
</style>
