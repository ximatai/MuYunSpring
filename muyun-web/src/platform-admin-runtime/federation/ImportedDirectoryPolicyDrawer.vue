<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch, watchEffect } from 'vue';
import { actionResultData, useLanguageContext } from '@muyun/web-core';
import type { WebActionResultEnvelope } from '@muyun/web-contracts';
import {
  type ModulePageDrawerContext,
  ModuleReferenceRecordDetailBrowser,
} from '@muyun/dynamic-page-runtime';
import {
  DrawerOperationBar,
  presentPlatformError,
  ReferenceRecordDetailBrowser,
} from '@muyun/platform-components';
import { UiButton, UiSelect, UiSwitch, UiTree, type UiTreeNode } from '@muyun/vue-ui-antdv';
import DirectoryJobOutcome from './DirectoryJobOutcome.vue';
import { useCurrentUserContext } from '../currentUserContext';

type Node = { key: string; parentKey?: string; title: string };
type Run = { id: string; trigger: string; status: string; finishedAt?: string };
type Policy = {
  version: number;
  tenantId: string;
  provider: string;
  loginEnabled: boolean;
  syncEnabled: boolean;
  expression?: string;
  zoneId: string;
  nextRun?: string;
  nodes: Node[];
  recentRun?: Run;
};
type Draft = { loginEnabled: boolean; syncEnabled: boolean; expression?: string };

const props = defineProps<{ context: ModulePageDrawerContext }>();
const { t, languageTag } = useLanguageContext();
const currentUser = useCurrentUserContext();
const path =
  '/iam.tenant_identity_policy/' +
  encodeURIComponent(String(props.context.record?.id ?? '')) +
  '/imported-settings';
const http = props.context.module.http;
const policy = ref<Policy>();
const draft = ref<Draft>();
const expanded = ref<string[]>([]);
const busy = ref(false);
const estimated = ref<string>();
const estimateFailed = ref(false);
const savedNotice = ref(false);
const standardBrowser = ref<InstanceType<typeof ModuleReferenceRecordDetailBrowser>>();
const outcomeBrowser = ref<InstanceType<typeof ReferenceRecordDetailBrowser>>();
let alive = true;

function resetView() {
  alive = false;
  policy.value = undefined;
  draft.value = undefined;
  standardBrowser.value?.browser.dispose();
  outcomeBrowser.value?.browser.dispose();
}
onBeforeUnmount(resetView);
watch(
  [() => currentUser?.value?.userId, () => currentUser?.value?.tenantId],
  (_, [previousUser]) => {
    if (previousUser !== undefined) resetView();
  },
  { flush: 'sync' },
);
watchEffect(() => props.context.setCloseBlocked(alive && busy.value));

async function request<T>(suffix = '', body?: object) {
  return actionResultData(
    await http.request<T | WebActionResultEnvelope<T>>({
      path: path + suffix,
      method: body ? 'POST' : 'GET',
      ...(body ? { body } : {}),
    }),
  );
}
function setPolicy(next: Policy) {
  policy.value = next;
  draft.value = {
    loginEnabled: next.loginEnabled,
    syncEnabled: next.syncEnabled,
    expression: next.expression ?? undefined,
  };
}
async function run(work: () => Promise<void>) {
  if (!alive || busy.value) return;
  busy.value = true;
  try {
    await work();
  } catch (error) {
    if (alive) presentPlatformError(error, { source: 'imported-directory-policy', phase: 'action' });
  } finally {
    busy.value = false;
  }
}
async function load() {
  const next = await request<Policy>();
  if (!alive) return;
  const keys = new Set(next.nodes.map((node) => node.key));
  const roots = next.nodes
    .filter((node) => !node.parentKey || !keys.has(node.parentKey))
    .map((node) => node.key);
  expanded.value = [
    ...roots,
    ...next.nodes.filter((node) => node.parentKey && roots.includes(node.parentKey)).map((node) => node.key),
  ];
  setPolicy(next);
}
onMounted(() => void run(load));

const tree = computed(() => {
  const roots: UiTreeNode[] = [];
  const nodes = policy.value?.nodes ?? [];
  const index = new Map(nodes.map(({ key, title }) => [key, { key, title, children: [] } as UiTreeNode]));
  for (const { key, parentKey } of nodes) {
    const node = index.get(key)!;
    const parent = parentKey ? index.get(parentKey) : undefined;
    (parent?.children ?? roots).push(node);
  }
  return roots;
});
const canUpdate = computed(
  () => policy.value && props.context.module.can('update', String(props.context.record?.id)) === true,
);
const loginChanged = computed(() =>
  Boolean(draft.value && draft.value.loginEnabled !== policy.value?.loginEnabled),
);
const scheduleChanged = computed(() =>
  Boolean(
    draft.value &&
    (draft.value.syncEnabled !== policy.value?.syncEnabled ||
      draft.value.expression !== (policy.value?.expression ?? undefined)),
  ),
);
const dirty = computed(() => loginChanged.value || scheduleChanged.value);

const frequency = computed(() => {
  const fields = draft.value?.expression?.trim().split(/\s+/) ?? [];
  if (
    fields.length !== 6 ||
    fields[0] !== '0' ||
    fields[3] !== '*' ||
    fields[4] !== '*' ||
    !/^\d+$/.test(fields[1]!) ||
    !/^\d+$/.test(fields[2]!) ||
    Number(fields[1]) > 59 ||
    Number(fields[2]) > 23
  )
    return 'custom';
  if (fields[5] === '*') return 'daily';
  if (['MON-FRI', 'MON,TUE,WED,THU,FRI'].includes(fields[5]!.toUpperCase())) return 'weekdays';
  return 'custom';
});
const time = computed(() => {
  if (frequency.value === 'custom') return '';
  const [, minute, hour] = draft.value!.expression!.trim().split(/\s+/);
  return hour!.padStart(2, '0') + ':' + minute!.padStart(2, '0');
});
function setSchedule(kind: string, hourMinute: string) {
  if (!draft.value || !/^\d\d:\d\d$/.test(hourMinute)) return;
  const [hour, minute] = hourMinute.split(':').map(Number);
  draft.value.expression = `0 ${minute} ${hour} * * ${kind === 'weekdays' ? 'MON-FRI' : '*'}`;
}
const frequencyOptions = computed(() => [
  { value: 'daily', label: t('platform.cron.daily', '每天') },
  { value: 'weekdays', label: t('platform.imported-policy.weekdays', '每周一至周五') },
  ...(frequency.value === 'custom'
    ? [{ value: 'custom', label: t('platform.imported-policy.custom', '自定义排程'), disabled: true }]
    : []),
]);
watch(
  () => [scheduleChanged.value, draft.value?.syncEnabled, draft.value?.expression] as const,
  ([changed, sync, expression], _, onCleanup) => {
    estimated.value = undefined;
    estimateFailed.value = false;
    if (!changed || !sync || !expression || !alive) return;
    let current = true;
    const timer = setTimeout(async () => {
      try {
        const result = await request<{ nextRun: string }>('/next-run', { expression });
        if (current && alive) estimated.value = result.nextRun;
      } catch {
        if (current && alive) estimateFailed.value = true;
      }
    }, 250);
    onCleanup(() => {
      current = false;
      clearTimeout(timer);
    });
  },
);
async function save() {
  if (
    !dirty.value ||
    !draft.value ||
    !policy.value ||
    !canUpdate.value ||
    (scheduleChanged.value && draft.value.syncEnabled && !estimated.value)
  )
    return;
  const next = await request<Policy>('', { ...draft.value, version: policy.value.version });
  if (alive) {
    setPolicy(next);
    savedNotice.value = true;
    props.context.refreshList();
    props.context.refreshDetailExtensions();
  }
}
function discard() {
  if (policy.value) setPolicy(policy.value);
  savedNotice.value = false;
}
function dateTime(value?: string) {
  return value
    ? new Intl.DateTimeFormat(languageTag.value, {
        timeZone: policy.value?.zoneId,
        dateStyle: 'medium',
        timeStyle: 'short',
        hourCycle: 'h23',
      }).format(new Date(value))
    : '—';
}
const stateText = (enabled: boolean) =>
  enabled
    ? t('platform.imported-policy.enabled', '当前已开启')
    : t('platform.imported-policy.disabled', '当前已关闭');
function jobStatus(code: string) {
  switch (code) {
    case 'SUCCEEDED':
      return t('platform.directory-job.completed', '已完成');
    case 'FAILED':
      return t('platform.directory-job.failed', '运行失败');
    case 'RUNNING':
      return t('platform.directory-job.running', '运行中');
    case 'PENDING':
      return t('platform.directory-job.pending', '等候执行');
    case 'RETRY':
      return t('platform.directory-job.retry', '等待重试');
    case 'CANCELLED':
      return t('platform.directory-job.cancelled', '已取消');
    default:
      return code;
  }
}
function openRun(id: string) {
  void outcomeBrowser.value?.browser.open('platform.job_run', id);
}
async function openStandard(id: string) {
  await outcomeBrowser.value?.browser.close();
  if (alive) void standardBrowser.value?.openRecord('platform.job_run', id);
}
</script>

<template>
  <div class="policy-settings" :aria-busy="busy">
    <template v-if="policy && draft">
      <p class="identity">{{ policy.tenantId }} · {{ policy.provider }}</p>
      <div class="workspace">
        <section class="card scope">
          <div class="heading">
            <h3 id="imported-policy-scope">{{ t('platform.imported-policy.scope', '已确认的同步范围') }}</h3>
            <small>{{
              t('platform.imported-policy.node-count', '{count} 个节点', { count: policy.nodes.length })
            }}</small>
          </div>
          <div class="scope-list" role="region" aria-labelledby="imported-policy-scope" tabindex="0">
            <UiTree v-model:expanded-keys="expanded" :nodes="tree" />
          </div>
        </section>
        <div class="controls">
          <section class="card">
            <div class="toggle">
              <div class="heading">
                <h3>{{ t('platform.imported-policy.login', '扫码登录') }}</h3>
                <small>{{ stateText(policy.loginEnabled) }}</small>
                <small v-if="loginChanged" class="pending">{{
                  t('platform.imported-policy.pending', '待保存')
                }}</small>
              </div>
              <UiSwitch
                v-model:checked="draft.loginEnabled"
                :disabled="busy || !canUpdate"
                :aria-label="t('platform.imported-policy.allow-login', '允许扫码登录')"
              />
            </div>
            <p>
              {{
                t(
                  'platform.imported-policy.login-hint',
                  '已在本租户开户或绑定外部身份且仍有效的员工可以扫码登录。',
                )
              }}
            </p>
          </section>
          <section class="card">
            <div class="toggle">
              <div class="heading">
                <h3>{{ t('platform.imported-policy.sync', '定时同步') }}</h3>
                <small>{{ stateText(policy.syncEnabled) }}</small>
                <small v-if="scheduleChanged" class="pending">{{
                  t('platform.imported-policy.pending', '待保存')
                }}</small>
              </div>
              <UiSwitch
                v-model:checked="draft.syncEnabled"
                :disabled="busy || !canUpdate"
                :aria-label="t('platform.imported-policy.allow-sync', '启用定时同步')"
                @update:checked="$event && !draft.expression && setSchedule('daily', '02:00')"
              />
            </div>
            <div class="schedule">
              <label>
                <span>{{ t('platform.imported-policy.frequency', '同步频率') }}</span>
                <UiSelect
                  :value="frequency"
                  :options="frequencyOptions"
                  :allow-clear="false"
                  :aria-label="t('platform.imported-policy.frequency', '同步频率')"
                  :disabled="busy || !canUpdate || !draft.syncEnabled"
                  @update:value="setSchedule(String($event), time || '02:00')"
                />
              </label>
              <label v-if="frequency !== 'custom'">
                <span
                  >{{ t('platform.imported-policy.time', '执行时间') }}（{{
                    policy.zoneId === 'Asia/Shanghai'
                      ? t('platform.imported-policy.beijing', '北京时间')
                      : policy.zoneId
                  }}）</span
                >
                <input
                  type="time"
                  :value="time"
                  :disabled="busy || !canUpdate || !draft.syncEnabled"
                  @change="setSchedule(frequency, ($event.target as HTMLInputElement).value)"
                />
              </label>
              <small v-else-if="draft.expression">{{ draft.expression }} · {{ policy.zoneId }}</small>
            </div>
            <p>
              {{ t('platform.imported-policy.next', '当前下次运行') }}
              <time>{{ dateTime(policy.nextRun) }}</time>
            </p>
            <p v-if="scheduleChanged" class="pending">
              {{ t('platform.imported-policy.estimate', '保存后预计运行') }}
              <time v-if="draft.syncEnabled && estimated">{{ dateTime(estimated) }}</time>
              <span v-else-if="!draft.syncEnabled">{{
                t('platform.imported-policy.no-schedule', '关闭后不再定时运行')
              }}</span>
              <span v-else-if="estimateFailed">{{
                t('platform.imported-policy.estimate-failed', '暂时无法计算，请重新选择执行时间。')
              }}</span>
            </p>
          </section>
          <section class="card">
            <div class="toggle">
              <div>
                <h3>{{ t('platform.imported-policy.latest', '最近作业') }}</h3>
                <template v-if="policy.recentRun">
                  <p>
                    {{
                      policy.recentRun.trigger === 'SCHEDULE'
                        ? t('platform.imported-policy.sync', '定时同步')
                        : t('platform.imported-policy.manual', '手动同步')
                    }}
                    · {{ jobStatus(policy.recentRun.status) }}
                  </p>
                  <p v-if="policy.recentRun.finishedAt">
                    {{ t('platform.imported-policy.finished', '完成于') }}
                    <time :datetime="policy.recentRun.finishedAt">{{
                      dateTime(policy.recentRun.finishedAt)
                    }}</time>
                  </p>
                </template>
                <p v-else>{{ t('platform.imported-policy.no-run', '尚未运行') }}</p>
              </div>
              <UiButton v-if="policy.recentRun" @click="openRun(policy.recentRun.id)">
                {{ t('platform.imported-policy.open-run', '查看结果') }}
              </UiButton>
            </div>
          </section>
        </div>
      </div>
      <DrawerOperationBar>
        <template #summary>
          <span role="status">
            {{
              dirty
                ? t('platform.imported-policy.unsaved', '有未保存的修改')
                : savedNotice
                  ? t('platform.imported-policy.saved', '策略已保存')
                  : ''
            }}
          </span>
        </template>
        <UiButton :disabled="busy || !dirty" @click="discard">
          {{ t('platform.imported-policy.discard', '放弃修改') }}
        </UiButton>
        <UiButton
          type="primary"
          :loading="busy"
          :disabled="!canUpdate || !dirty || (scheduleChanged && draft.syncEnabled && !estimated)"
          @click="run(save)"
        >
          {{ t('platform.imported-policy.save', '保存策略') }}
        </UiButton>
      </DrawerOperationBar>
    </template>
    <UiButton v-else :loading="busy" @click="run(load)">
      {{ t('platform.action.reload', '重新加载') }}
    </UiButton>
    <ReferenceRecordDetailBrowser ref="outcomeBrowser" :http="http">
      <template #detail="{ record }">
        <DirectoryJobOutcome :record="record">
          <UiButton @click="openStandard(String(record.id))">
            {{ t('platform.directory-job.management', '打开作业管理详情') }}
          </UiButton>
        </DirectoryJobOutcome>
      </template>
    </ReferenceRecordDetailBrowser>
    <ModuleReferenceRecordDetailBrowser ref="standardBrowser" :http="http" />
  </div>
</template>

<style scoped>
.policy-settings {
  display: flex;
  flex-direction: column;
  gap: 10px;
  height: min(660px, 74dvh);
  min-height: 0;
  padding: 12px;
}
.identity,
h3,
p {
  margin: 0;
}
.workspace {
  display: grid;
  flex: 1;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  grid-template-rows: minmax(0, 1fr);
  gap: 12px;
  min-height: 0;
}
.controls,
.scope {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-height: 0;
  min-width: 0;
}
.controls {
  overflow: auto;
  scrollbar-width: thin;
}
.card {
  padding: 10px;
  border: 1px solid var(--muyun-border);
  border-radius: 6px;
}
.toggle,
.heading {
  display: flex;
  align-items: center;
  gap: 6px;
}
.heading {
  flex-wrap: wrap;
}
.toggle,
.scope > .heading {
  justify-content: space-between;
}
.toggle :deep(.ant-switch) {
  flex: none;
}
.scope-list {
  flex: 1;
  min-height: 0;
  overflow: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
  scrollbar-gutter: stable;
}
.scope-list :deep(.ui-tree) {
  overflow: visible;
}
.schedule {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
  margin: 8px 0;
}
.schedule label {
  display: grid;
  gap: 4px;
  min-width: 0;
  font-size: 12px;
}
.schedule input {
  width: 100%;
  min-width: 0;
  min-height: 30px;
  border: 1px solid var(--muyun-border);
  border-radius: 4px;
  background: var(--muyun-surface);
  color: var(--muyun-text);
}
.pending {
  color: var(--muyun-warning-text);
}
p {
  margin-top: 4px;
  color: var(--muyun-text-muted);
  font-size: 12px;
}
@media (max-width: 700px), (max-height: 460px) {
  .policy-settings {
    height: auto;
  }
  .workspace {
    grid-template-columns: 1fr;
    grid-template-rows: auto;
  }
  .controls {
    overflow: visible;
  }
  .scope-list {
    max-height: 42dvh;
  }
}
</style>
