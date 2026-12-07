<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch, watchEffect } from 'vue';
import { AppError, actionResultData, useLanguageContext, withHttpHeaders } from '@muyun/web-core';
import type { PageDescriptor, WebActionResultEnvelope } from '@muyun/web-contracts';
import { useCurrentUserContext } from '../currentUserContext';
import { isOpenJobRun } from '../jobRunPresentation';
import DirectoryJobBrowser from '../federation/DirectoryJobBrowser.vue';
import DirectoryJobOutcome from '../federation/DirectoryJobOutcome.vue';
import { directoryJobStatus, jsonObject, statistic } from '../federation/federationPresentation';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import {
  DrawerOperationBar,
  ReferencePicker,
  presentPlatformError,
  type ReferencePickerProvider,
} from '@muyun/platform-components';
import {
  UiButton,
  UiInput,
  UiModal,
  UiSelect,
  UiSpin,
  UiTree,
  UiTreeSelect,
  type UiTreeNode,
  type UiTreeSelectNode,
} from '@muyun/vue-ui-antdv';

type Option = { id: string; title: string };
type Source = {
  policyId?: string;
  departments: Option[];
  initialized: boolean;
  scopeId?: string;
  jobId?: string;
  completedJobId?: string;
  previewJobId?: string;
  activeRootIds?: string[];
  imported?: boolean;
  discardable?: boolean;
  selection?: { position?: string; role?: string };
  importedRequest?: {
    departmentId: string;
    additionalRootIds?: string[];
    positionId: string;
    roleId: string;
    receivingDepartments: Record<string, string>;
  };
};
type Placement = {
  externalId: string;
  organizationId: string;
  organization: string;
  departmentId?: string;
  department?: string;
  direct: boolean;
  organizationParentId?: string;
  departmentParentId?: string;
};
type Options = { targets: Placement[]; receivingDepartments: Placement[] };
type Approval = { scopeId: string; runId: string };
type Filter = { primaryIds?: string[]; outcome?: string; reason?: string };
type Count = { primaryId?: string; outcome: string; reason: string; total: number };
type Person = {
  id: string;
  title: string;
  employeeNumber?: string;
  primaryId?: string;
  outcome: string;
  reason: string;
  memberships: string[];
};
type People = {
  records: Person[];
  total: number;
  counts: Count[];
  targets: Placement[];
  sourceDepartments: (Option & { parentId?: string })[];
};
type Group = { node: UiTreeNode; filter: Filter; total: number };

const props = defineProps<{
  context: ModulePageDrawerContext;
  openPage?: (page: PageDescriptor) => void;
  importedRootId?: string;
  initialProviderId?: string;
  openSettings?: (policyId: string) => void;
}>();
const { t } = useLanguageContext();
const text = (key: string, args?: Record<string, unknown>) =>
  t('platform.imported-personnel.' + key, undefined, args);
const currentUser = useCurrentUserContext();
const tenantId = String(props.context.record?.id ?? '');
const http = withHttpHeaders(props.context.module.http, { 'X-MuYun-Tenant-Id': tenantId });
const prefix = '/iam.tenant_identity_policy/initialization/' + encodeURIComponent(tenantId);
const providers = ref<Option[]>([]);
const providerId = ref<string>();
const rootId = ref<string>();
const proposedRoots = ref<string[]>([]);
const selectedRoots = computed(() => {
  const request = source.value?.importedRequest;
  return request ? [request.departmentId, ...(request.additionalRootIds ?? [])] : [];
});
const confirmedRoots = computed(() => source.value?.activeRootIds ?? selectedRoots.value);
const appendableRoots = computed(() =>
  (source.value?.departments ?? []).filter((root) => !confirmedRoots.value.includes(root.id)),
);
const confirmedRootNames = computed(() =>
  confirmedRoots.value
    .map((id) => source.value?.departments.find((root) => root.id === id)?.title ?? id)
    .join(' / '),
);
const source = ref<Source>();
const options = ref<Options>();
const position = ref<string>();
const role = ref<string>();
const receiving = ref<Record<string, string>>({});
const previewJob = ref<string>();
const formalJob = ref<string>();
const jobRecord = ref<Record<string, unknown>>();
const pollingPaused = ref(false);
const pollRequest = ref(0);
const editing = ref(false);
const previewUnavailable = ref(false);
const approval = ref<Approval>();
const people = ref<People>();
const conflictPerson = ref<Person>();
const acceptedConflicts = ref(false);
watch(approval, () => {
  acceptedConflicts.value = false;
  conflictPerson.value = undefined;
});
const scopeBreakdown = computed(() => {
  const report = people.value;
  const existing = new Set(confirmedRoots.value);
  const added = new Set(selectedRoots.value.filter((id) => !existing.has(id)));
  if (!report || !existing.size || !added.size) return [];
  const nodes = new Map(report.sourceDepartments.map((node) => [node.id, node]));
  function rootOf(id?: string) {
    while (id && !added.has(id) && !existing.has(id)) id = nodes.get(id)?.parentId;
    return id;
  }
  const rows = [
    { key: 'existing-scope', scanned: 0, created: 0, reused: 0, other: 0 },
    { key: 'added-scope', scanned: 0, created: 0, reused: 0, other: 0 },
    { key: 'unknown-scope', scanned: 0, created: 0, reused: 0, other: 0 },
  ];
  for (const count of report.counts) {
    const root = rootOf(count.primaryId);
    const row = !root ? rows[2]! : existing.has(root) ? rows[0]! : rows[1]!;
    row.scanned += count.total;
    if (count.outcome === 'CREATED') row.created += count.total;
    else if (count.outcome === 'REUSED') row.reused += count.total;
    else row.other += count.total;
  }
  return rows.filter((row) => row.key !== 'unknown-scope' || row.scanned > 0);
});
const selected = ref('all');
const expanded = ref(['hold', 'pending', 'missing', 'placed', 'assigned']);
const keyword = ref('');
const page = ref(1);
const busy = ref(false);
const jobBrowser = ref<InstanceType<typeof DirectoryJobBrowser>>();
let active = true;
onBeforeUnmount(() => {
  active = false;
});
watch(
  () => currentUser?.value?.userId,
  (_, previous) => {
    if (previous === undefined) return;
    active = false;
    busy.value = false;
    source.value = undefined;
    providers.value = [];
    options.value = undefined;
    resetReview();
    jobBrowser.value?.dispose();
  },
  { flush: 'sync' },
);
watchEffect(() => props.context.setCloseBlocked(busy.value));

async function request<T>(path: string, body?: object, receipt = false) {
  const result = await http.request<T | WebActionResultEnvelope<T>>({
    path,
    method: body ? 'POST' : 'GET',
    ...(body ? { body } : {}),
    ...(receipt ? { headers: { Accept: 'text/plain' } } : {}),
  });
  return actionResultData(result);
}
const call = <T,>(action: string, body?: object, receipt = false) =>
  request<T>(prefix + '/' + action, body, receipt);
const policyAction = <T,>(id: string, action: string, body: object = {}, receipt = false) =>
  request<T>('/iam.tenant_identity_policy/' + encodeURIComponent(id) + '/' + action, body, receipt);

async function run(work: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  try {
    await work();
  } catch (error) {
    if (active) presentPlatformError(error, { source: 'imported-personnel-initialization', phase: 'action' });
  } finally {
    if (active) busy.value = false;
  }
}
function asOptions(items: Option[]) {
  return items.map(({ id, title }) => ({ value: id, label: title }));
}
function picker(target: 'position' | 'role'): ReferencePickerProvider {
  const cache = new Map<string, Option>();
  return {
    identity: {
      targetModuleAlias: 'iam.' + target,
      source: { kind: 'targetReference', id: tenantId + ':' + target },
    },
    async searchPage({ keyword, pageNum, pageSize }) {
      const result = await call<{ records: Option[]; total: number }>('targets', {
        target,
        keyword,
        page: pageNum,
        size: pageSize,
      });
      for (const item of result.records) cache.set(item.id, item);
      return result;
    },
    async resolve(ids) {
      return ids.flatMap((id) => {
        const cached = cache.get(id);
        if (cached) return [cached];
        const title = source.value?.selection?.[target];
        const selectedId = source.value?.importedRequest?.[target === 'position' ? 'positionId' : 'roleId'];
        return id === selectedId && title ? [{ id, title }] : [];
      });
    },
  };
}
const positions = picker('position');
const roles = picker('role');
const receipt = computed(() => formalJob.value ?? source.value?.jobId);
const jobStatus = computed(() =>
  typeof jobRecord.value?.status === 'string' ? jobRecord.value.status : undefined,
);
const jobOpen = computed(() => !jobStatus.value || isOpenJobRun(jobStatus.value));
const blockedPreview = computed(() => {
  if (
    receipt.value ||
    jobStatus.value !== 'PARTIAL' ||
    jobRecord.value?.resultCode !== 'DIRECTORY_UNKNOWN_STATUS'
  )
    return undefined;
  const statistics = jsonObject(jobRecord.value.statisticsJson);
  const unknown = statistic(statistics?.unknownStatus);
  if (!unknown) return undefined;
  return { unknown, scanned: statistic(statistics?.people) };
});
const previewRunning = computed(() =>
  Boolean(previewJob.value && !previewUnavailable.value && jobOpen.value),
);
const failedFormalJob = computed(() =>
  Boolean(
    receipt.value &&
    source.value?.discardable &&
    jobStatus.value &&
    jobStatus.value !== 'SUCCEEDED' &&
    !jobOpen.value,
  ),
);
const editable = computed(() => editing.value || !source.value?.scopeId);
const draftChanged = computed(() => {
  const request = source.value?.importedRequest;
  if (!request) return true;
  const added = (request.additionalRootIds ?? []).filter((id) => !source.value?.activeRootIds?.includes(id));
  const originalReceiving = request.receivingDepartments;
  return (
    rootId.value !== request.departmentId ||
    position.value !== request.positionId ||
    role.value !== request.roleId ||
    proposedRoots.value.length !== added.length ||
    proposedRoots.value.some((id) => !added.includes(id)) ||
    Object.keys(receiving.value).length !== Object.keys(originalReceiving).length ||
    Object.entries(receiving.value).some(([id, value]) => originalReceiving[id] !== value)
  );
});
async function readJob(id: string, signal?: AbortSignal) {
  const record = actionResultData(
    await http.request<Record<string, unknown>>({
      path: '/platform.job_run/view/' + encodeURIComponent(id),
      signal,
    }),
  );
  if (active && !signal?.aborted && observedJob.value === id) jobRecord.value = record;
}
const observedJob = computed(() => receipt.value ?? previewJob.value);

watch([observedJob, pollRequest], ([id], [previousId], onCleanup) => {
  if (id !== previousId) jobRecord.value = undefined;
  pollingPaused.value = false;
  if (!id) return;
  const stopped = new AbortController();
  const deadline = Date.now() + 120_000;
  let timer: ReturnType<typeof setTimeout>;
  onCleanup(() => {
    clearTimeout(timer);
    stopped.abort();
  });
  async function check() {
    if (!active || stopped.signal.aborted) return;
    if (Date.now() >= deadline) {
      pollingPaused.value = true;
      return;
    }
    if (!busy.value) {
      try {
        await readJob(id!, stopped.signal);
        if (!active || stopped.signal.aborted) return;
        if (!jobOpen.value) {
          if (receipt.value === id) {
            const provider = providerId.value;
            const next = await call<Source>('state', { providerId: provider });
            if (active && !stopped.signal.aborted && providerId.value === provider && receipt.value === id) {
              formalJob.value = id;
              source.value = next;
            }
          } else if (jobStatus.value === 'SUCCEEDED') await run(refresh);
          else previewUnavailable.value = true;
          return;
        }
      } catch (error) {
        if (active && !stopped.signal.aborted) {
          if (receipt.value !== id && error instanceof AppError && error.status === 404) {
            previewJob.value = undefined;
            previewUnavailable.value = true;
          } else {
            pollingPaused.value = true;
          }
        }
        return;
      }
    }
    timer = setTimeout(check, 2000);
  }
  if (id === previousId) void check();
  else timer = setTimeout(check, 1500);
});

function openManagement(moduleAlias: string, title: string) {
  if (moduleAlias === 'iam.department') refreshDepartmentsOnFocus = true;
  props.openPage?.({
    pageType: 'dynamic-module',
    openMode: 'dynamic-runner',
    hostType: 'module-page-host',
    target: { moduleAlias },
    params: { tenantScopeId: tenantId },
    title,
    tabPolicy: { identity: 'by-params', cacheable: true },
  });
}

const managementLinks = [
  ['iam.position', 'manage-position'],
  ['iam.role', 'manage-role'],
] as const;
const directOrganizations = computed(() => {
  const groups = new Map<string, { id: string; title: string }>();
  for (const target of options.value?.targets ?? [])
    if (target.direct)
      groups.set(target.organizationId, { id: target.organizationId, title: target.organization });
  return [...groups.values()];
});
function resetReview() {
  people.value = undefined;
  approval.value = undefined;
  selected.value = 'all';
  previewJob.value = undefined;
  previewUnavailable.value = false;
  formalJob.value = undefined;
  keyword.value = '';
  page.value = 1;
}
async function loadProvider(id: string) {
  providerId.value = id;
  rootId.value = undefined;
  proposedRoots.value = [];
  options.value = undefined;
  receiving.value = {};
  resetReview();
  const next = await call<Source>('state', { providerId: id });
  if (!active) return;
  source.value = next;
  editing.value = false;
  restoreDraft();
  if (next.scopeId && next.imported && !next.jobId) {
    previewJob.value = next.previewJobId;
    if (!previewJob.value) await refresh();
  } else if (next.initialized && next.imported && !next.scopeId && rootId.value) {
    if (props.importedRootId && appendableRoots.value.some(({ id }) => id === props.importedRootId))
      proposedRoots.value = [props.importedRootId];
    await readOptions(rootId.value);
  } else if (!next.initialized && !next.scopeId) {
    const suggested = next.departments.find(({ id }) => id === props.importedRootId);
    if (suggested) await loadRoot(suggested.id);
    else if (next.departments.length === 1) await loadRoot(next.departments[0]!.id);
  }
}
async function loadRoot(id: string) {
  rootId.value = id;
  options.value = undefined;
  receiving.value = {};
  resetReview();
  await readOptions(id);
}
async function readOptions(id: string) {
  const provider = providerId.value;
  const additionalRoots = proposedRoots.value;
  const next = await call<Options>('imported-options', {
    providerId: provider,
    rootId: id,
    additionalRootIds: additionalRoots,
  });
  if (
    active &&
    providerId.value === provider &&
    rootId.value === id &&
    proposedRoots.value === additionalRoots
  )
    options.value = next;
}
const receivingTrees = computed(() => {
  const byOrganization = new Map<string, Map<string, UiTreeSelectNode>>();
  const departments = options.value?.receivingDepartments ?? [];
  for (const department of departments) {
    if (!department.departmentId || !department.department) continue;
    const nodes = byOrganization.get(department.organizationId) ?? new Map<string, UiTreeSelectNode>();
    nodes.set(department.departmentId, { value: department.departmentId, title: department.department });
    byOrganization.set(department.organizationId, nodes);
  }
  const trees = new Map<string, UiTreeSelectNode[]>();
  for (const department of departments) {
    const nodes = byOrganization.get(department.organizationId);
    const node = nodes?.get(department.departmentId ?? '');
    if (!node) continue;
    const parent = nodes?.get(department.departmentParentId ?? '');
    if (parent) (parent.children ??= []).push(node);
    else {
      const roots = trees.get(department.organizationId) ?? [];
      roots.push(node);
      trees.set(department.organizationId, roots);
    }
  }
  return trees;
});

const refreshingDepartments = ref(false);
let refreshDepartmentsOnFocus = false;
async function refreshReceivingDepartments() {
  const root = rootId.value;
  if (!refreshDepartmentsOnFocus || !root || refreshingDepartments.value || busy.value) return;
  refreshDepartmentsOnFocus = false;
  refreshingDepartments.value = true;
  try {
    await readOptions(root);
  } catch (error) {
    refreshDepartmentsOnFocus = true;
    if (active) presentPlatformError(error, { source: 'imported-personnel-initialization', phase: 'action' });
  } finally {
    refreshingDepartments.value = false;
  }
}

onMounted(
  () =>
    void run(async () => {
      if (currentUser?.value && !currentUser.value.system) return;
      const next = await call<Option[]>('providers');
      if (!active) return;
      providers.value = next;
      const initial = props.initialProviderId ?? (next.length === 1 ? next[0]?.id : undefined);
      if (initial && next.some(({ id }) => id === initial)) await loadProvider(initial);
    }),
);
function restoreDraft() {
  const request = source.value?.importedRequest;
  if (!request) return;
  rootId.value = request.departmentId;
  position.value = request.positionId;
  role.value = request.roleId;
  receiving.value = { ...request.receivingDepartments };
  proposedRoots.value = source.value?.scopeId
    ? (request.additionalRootIds ?? []).filter((id) => !source.value?.activeRootIds?.includes(id))
    : [];
}
async function beginEdit() {
  if (!rootId.value) return;
  await readOptions(rootId.value);
  if (active) editing.value = true;
}
async function returnToPreview() {
  restoreDraft();
  editing.value = false;
  if (!receipt.value && !people.value && !previewRunning.value) await refresh();
}
async function generatePreview(id: string) {
  const scopeId = source.value?.scopeId;
  if (!scopeId) return;
  const job = await policyAction<string>(
    id,
    'preview?expectedScopeId=' + encodeURIComponent(scopeId),
    {},
    true,
  );
  if (!active) return;
  approval.value = undefined;
  people.value = undefined;
  previewUnavailable.value = false;
  previewJob.value = job;
}
async function start() {
  const provider = providerId.value;
  if (!provider) return;
  const query = new URLSearchParams({
    expectedScopeId: source.value?.scopeId ?? '',
    startPreview: 'true',
  });
  await call<string>(
    'stage-imported?' + query,
    {
      providerId: provider,
      departmentId: rootId.value,
      additionalRootIds: proposedRoots.value,
      positionId: position.value,
      roleId: role.value,
      receivingDepartments: receiving.value,
    },
    true,
  );
  if (active) await loadProvider(provider);
}
async function refresh() {
  const id = source.value?.policyId;
  if (!id) return;
  const report = await policyAction<Partial<Approval>>(id, 'scopeImpact');
  if (active && report?.scopeId && report.scopeId === source.value?.scopeId && report.runId) {
    approval.value = { scopeId: report.scopeId, runId: report.runId };
    await readPeople();
    previewUnavailable.value = false;
  } else if (active) {
    approval.value = undefined;
    people.value = undefined;
    previewUnavailable.value = true;
  }
}
function resumeJobPolling() {
  pollRequest.value++;
}
async function readPeople(filter: Filter = groups.value.get(selected.value)?.filter ?? {}) {
  if (!approval.value) return;
  const next = await call<People>('imported-people', {
    policyId: source.value?.policyId,
    ...approval.value,
    ...filter,
    keyword: keyword.value.trim() || undefined,
    page: page.value,
    size: 25,
  });
  if (active) people.value = next;
}
async function reviewGroup(key: string) {
  selected.value = key;
  keyword.value = '';
  page.value = 1;
  await readPeople();
}
async function confirm() {
  if (!approval.value || !source.value?.policyId) return;
  if (totals.value.CONFLICT > 0 && !acceptedConflicts.value) return;
  const requested = approval.value;
  const id = source.value.policyId;
  const report = await policyAction<Partial<Approval>>(id, 'scopeImpact');
  if (!active) return;
  if (report?.scopeId !== requested.scopeId || report.runId !== requested.runId) {
    await refresh();
    return;
  }
  formalJob.value = await policyAction<string>(id, 'confirmScope', requested, true);
}
const outcomeLabel = (outcome: string) => text('outcome.' + outcome);
const reasonLabel = (reason: string) => text('reason.' + reason);
const placementById = computed(
  () => new Map(people.value?.targets.map((target) => [target.externalId, target])),
);
const directoryById = computed(() => new Map(people.value?.sourceDepartments.map((row) => [row.id, row])));
function sourcePath(id?: string) {
  if (!id) return text('no-primary');
  const titles: string[] = [];
  const seen = new Set<string>();
  for (
    let current = directoryById.value.get(id);
    current && !seen.has(current.id);
    current = directoryById.value.get(current.parentId ?? '')
  ) {
    titles.unshift(current.title);
    seen.add(current.id);
  }
  return titles.join(' / ') || id;
}
function placed(row: { outcome: string }) {
  return row.outcome === 'CREATED' || row.outcome === 'REUSED';
}
function targetTitle(target?: Placement) {
  return target?.department ? target.organization + ' / ' + target.department : '—';
}
const totals = computed(() => {
  const counts = { CREATED: 0, REUSED: 0, PENDING: 0, SKIPPED: 0, CONFLICT: 0 };
  for (const row of people.value?.counts ?? []) {
    const key = row.reason === 'DIRECT_UNASSIGNED' ? 'PENDING' : (row.outcome as keyof typeof counts);
    if (key in counts) counts[key] += row.total;
  }
  return counts;
});
const groups = computed(() => {
  const index = new Map<string, Group>();
  const count = (accept: (row: Count) => boolean) =>
    (people.value?.counts ?? []).filter(accept).reduce((sum, row) => sum + row.total, 0);
  const add = (key: string, title: string, filter: Filter, total: number, children?: UiTreeNode[]) => {
    const node = { key, title, tag: String(total), children };
    index.set(key, { node, filter, total });
    return node;
  };
  const missing = [
    ...new Set(
      people.value?.counts
        .filter((row) => row.reason === 'PRIMARY_NOT_IMPORTED')
        .map((row) => row.primaryId ?? '') ?? [],
    ),
  ];
  const missingNodes = missing.filter(Boolean).map((id) =>
    add(
      'missing:' + id,
      sourcePath(id),
      {
        reason: 'PRIMARY_NOT_IMPORTED',
        primaryIds: [id],
      },
      count((row) => row.reason === 'PRIMARY_NOT_IMPORTED' && row.primaryId === id),
    ),
  );
  const direct = (reason: string) => {
    const byOrg = new Map<string, { title: string; ids: string[] }>();
    for (const target of placementById.value.values()) {
      if (!target.direct) continue;
      const group = byOrg.get(target.organizationId) ?? { title: target.organization, ids: [] };
      group.ids.push(target.externalId);
      byOrg.set(target.organizationId, group);
    }
    return [...byOrg].flatMap(([id, item]) => {
      const total = count((row) => row.reason === reason && item.ids.includes(row.primaryId ?? ''));
      return total ? [add(reason + ':' + id, item.title, { reason, primaryIds: item.ids }, total)] : [];
    });
  };
  const pendingNodes = direct('DIRECT_UNASSIGNED');
  const assignedNodes = direct('DIRECT_ASSIGNED');
  const otherReasons = ['PRIMARY_UNKNOWN', 'NOT_ACTIVE', 'PLACEMENT_UNAVAILABLE'].flatMap((reason) => {
    const total = count((row) => row.reason === reason);
    return total ? [add(reason, reasonLabel(reason), { reason }, total)] : [];
  });
  const hold = add(
    'hold',
    text('unplaced'),
    { outcome: 'UNPLACED' },
    totals.value.PENDING + totals.value.SKIPPED + totals.value.CONFLICT,
    [
      add(
        'pending',
        text('direct-unassigned'),
        { reason: 'DIRECT_UNASSIGNED' },
        totals.value.PENDING,
        pendingNodes,
      ),
      add(
        'missing',
        text('missing-department'),
        { reason: 'PRIMARY_NOT_IMPORTED' },
        count((row) => row.reason === 'PRIMARY_NOT_IMPORTED'),
        missingNodes,
      ),
      add('conflict', text('conflict'), { outcome: 'CONFLICT' }, totals.value.CONFLICT),
      ...otherReasons,
    ],
  );
  const targets = [...placementById.value.values()].filter((target) => target.departmentId);
  const byKey = new Map<string, { key: string; title: string; parent?: string; ids: string[] }>();
  for (const target of placementById.value.values()) {
    const orgKey = 'org:' + target.organizationId;
    if (!byKey.has(orgKey))
      byKey.set(orgKey, {
        key: orgKey,
        title: target.organization,
        parent: 'org:' + target.organizationParentId,
        ids: [],
      });
    if (!target.departmentId) continue;
    const key = 'department:' + target.departmentId;
    const department = byKey.get(key) ?? {
      key,
      title: target.department!,
      parent: 'department:' + target.departmentParentId,
      ids: [],
    };
    if (!byKey.has(key)) byKey.set(key, department);
    department.ids.push(target.externalId);
  }
  const children = new Map<string, string[]>();
  for (const item of byKey.values()) {
    const target = targets.find((entry) => 'department:' + entry.departmentId === item.key);
    const parent =
      item.parent && byKey.has(item.parent)
        ? item.parent
        : target
          ? 'org:' + target.organizationId
          : 'placed';
    const list = children.get(parent) ?? [];
    list.push(item.key);
    children.set(parent, list);
  }
  function place(key: string): { ids: string[]; node: UiTreeNode } {
    const item = byKey.get(key)!;
    const nested = (children.get(key) ?? []).map(place);
    const ids = [...item.ids, ...nested.flatMap((child) => child.ids)];
    const total = count((row) => placed(row) && ids.includes(row.primaryId ?? ''));
    return {
      ids,
      node: add(
        key,
        item.title,
        { outcome: 'PLACED', primaryIds: ids },
        total,
        nested.map((child) => child.node),
      ),
    };
  }
  const assignedTotal = assignedNodes.reduce((sum, node) => sum + Number(node.tag), 0);
  const nodes = [
    add(
      'all',
      text('all-people'),
      {},
      count(() => true),
    ),
    hold,
    ...(assignedTotal
      ? [
          add(
            'assigned',
            text('direct-assigned'),
            { reason: 'DIRECT_ASSIGNED' },
            assignedTotal,
            assignedNodes,
          ),
        ]
      : []),
    add(
      'placed',
      text('placed'),
      { outcome: 'PLACED' },
      totals.value.CREATED + totals.value.REUSED,
      (children.get('placed') ?? []).map((key) => place(key).node),
    ),
  ];
  return Object.assign(index, { nodes });
});
</script>

<template>
  <div
    class="imported-personnel"
    :class="{ 'showing-preview': people && !receipt && !editing }"
    :aria-busy="busy"
  >
    <div class="workspace" :class="{ 'workspace-result': receipt && !editing }">
      <section v-if="!receipt || editing" class="settings">
        <h3>{{ text('placement') }}</h3>
        <div v-if="people && !editing" class="tree">
          <UiTree
            v-model:expanded-keys="expanded"
            :nodes="groups.nodes"
            :selected-key="selected"
            @select="!busy && run(() => reviewGroup($event.key))"
          />
        </div>
        <div v-else class="fields">
          <label for="imported-source">{{ text('source') }}</label>
          <UiSelect
            id="imported-source"
            :value="providerId"
            :options="asOptions(providers)"
            :disabled="busy || Boolean(initialProviderId)"
            :allow-clear="false"
            @update:value="run(() => loadProvider(String($event)))"
          />
          <template v-if="source?.initialized && source.imported">
            <span>{{ text('confirmed-roots') }}</span>
            <strong class="confirmed-roots">{{ confirmedRootNames }}</strong>
            <template v-if="editable && appendableRoots.length">
              <label for="imported-additional-roots">{{ text('append-roots') }}</label>
              <UiSelect
                id="imported-additional-roots"
                mode="multiple"
                :value="proposedRoots"
                :options="asOptions(appendableRoots)"
                :disabled="busy"
                @update:value="
                  run(async () => {
                    proposedRoots = Array.isArray($event) ? $event.map(String) : [];
                    options = undefined;
                    if (rootId) await readOptions(rootId);
                  })
                "
              />
              <small class="preparation">{{ text('append-roots-help') }}</small>
            </template>
          </template>
          <template v-else>
            <label for="imported-root">{{ text('approved-root') }}</label>
            <UiSelect
              id="imported-root"
              :value="rootId"
              :options="asOptions(source?.departments ?? [])"
              :disabled="busy || !source || !editable || source.initialized"
              :allow-clear="false"
              @update:value="run(() => loadRoot(String($event)))"
            />
          </template>
        </div>
        <div v-if="options?.targets.length && editable" class="fields">
          <label for="imported-position">{{ text('default-position') }}</label>
          <ReferencePicker
            id="imported-position"
            :provider="positions"
            :value="position"
            :disabled="busy || proposedRoots.length > 0"
            @update:value="position = typeof $event === 'string' ? $event : undefined"
          />
          <label for="imported-role">{{ text('employment-role') }}</label>
          <ReferencePicker
            id="imported-role"
            :provider="roles"
            :value="role"
            :disabled="busy || proposedRoots.length > 0"
            @update:value="role = typeof $event === 'string' ? $event : undefined"
          />
          <div class="preparation">
            <strong>{{ text('preparation') }}</strong>
            <p v-if="!position || !role">{{ text('missing-prerequisites') }}</p>
            <div v-if="openPage" class="management-links">
              <UiButton
                v-for="[moduleAlias, label] in managementLinks"
                :key="moduleAlias"
                size="small"
                :disabled="busy"
                @click="openManagement(moduleAlias, text(label))"
              >
                {{ text(label) }}
              </UiButton>
              <UiButton size="small" :disabled="busy || !rootId" @click="run(() => readOptions(rootId!))">
                {{ text('refresh-prerequisites') }}
              </UiButton>
            </div>
          </div>
        </div>
      </section>
      <section class="review">
        <header v-if="!receipt || editing" class="preview-heading">
          <h3>{{ text(editable ? 'configuration' : 'preview') }}</h3>
          <UiButton
            v-if="previewJob && !editing"
            type="link"
            size="small"
            :disabled="busy"
            @click="jobBrowser?.openDetail(previewJob)"
          >
            {{ text('view-preview-job') }}
          </UiButton>
        </header>
        <template v-if="receipt && !editing">
          <template v-if="jobRecord && !jobOpen">
            <DirectoryJobOutcome :record="jobRecord" />
            <p v-if="failedFormalJob" role="status">{{ text('restart-formal-with-preview') }}</p>
          </template>
          <div v-else class="job-waiting" role="status">
            <span v-if="!pollingPaused" aria-hidden="true"><UiSpin /></span>
            <div>
              <h3>
                {{
                  !pollingPaused && jobStatus === 'RETRY'
                    ? directoryJobStatus(t, jobStatus)
                    : text(
                        pollingPaused
                          ? 'job-refresh-paused'
                          : jobStatus === 'RUNNING'
                            ? 'job-running'
                            : jobStatus === 'PENDING'
                              ? 'job-queued'
                              : 'job-accepted',
                      )
                }}
              </h3>
              <p>{{ text(pollingPaused ? 'job-refresh-help' : 'job-submitted') }}</p>
            </div>
          </div>
        </template>
        <template v-else-if="people && !editing">
          <p v-if="source?.selection?.position || source?.selection?.role" class="plan-settings">
            {{ source.selection.position }} · {{ source.selection.role }}
          </p>
          <dl class="metrics">
            <div v-for="(total, key) in totals" :key="key">
              <dt>{{ outcomeLabel(key) }}</dt>
              <dd>{{ total }}</dd>
            </div>
          </dl>
          <dl v-if="scopeBreakdown.length" class="scope-breakdown">
            <div v-for="row in scopeBreakdown" :key="row.key">
              <dt>{{ text(row.key) }}</dt>
              <dd>{{ text('scope-counts', row) }}</dd>
            </div>
          </dl>
          <div class="list-tools">
            <strong>{{
              text('group-count', {
                group: groups.get(selected)?.node.title,
                matched: people.total,
                total: groups.get(selected)?.total,
              })
            }}</strong>
            <UiInput
              v-model:value="keyword"
              :aria-label="text('search-people')"
              :placeholder="text('search-placeholder')"
              :disabled="busy"
              allow-clear
              @keydown.enter.prevent="
                run(() => {
                  page = 1;
                  return readPeople();
                })
              "
            />
            <UiButton
              :disabled="busy"
              @click="
                run(() => {
                  page = 1;
                  return readPeople();
                })
              "
              >{{ text('search') }}</UiButton
            >
          </div>
          <div class="results" role="region" :aria-label="text('preview-details')" tabindex="0">
            <table>
              <thead>
                <tr>
                  <th>{{ text('source-column') }}</th>
                  <th>{{ text('placement-column') }}</th>
                  <th>{{ text('outcome-column') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="person in people.records" :key="person.id">
                  <td>
                    <strong>{{ person.title }}</strong
                    ><small>{{ person.employeeNumber || person.id }}</small
                    ><small>{{ sourcePath(person.primaryId) }}</small>
                  </td>
                  <td>
                    {{ placed(person) ? targetTitle(placementById.get(person.primaryId ?? '')) : '—' }}
                    <small
                      v-for="membership in person.memberships.filter(
                        (id) =>
                          id !== person.primaryId &&
                          placementById.get(id)?.departmentId &&
                          !placementById.get(id)?.direct,
                      )"
                      :key="membership"
                    >
                      {{ text(placed(person) ? 'secondary' : 'secondary-source') }} ·
                      {{ targetTitle(placementById.get(membership)) }}
                    </small>
                  </td>
                  <td>
                    <strong>{{
                      outcomeLabel(person.reason === 'DIRECT_UNASSIGNED' ? 'PENDING' : person.outcome)
                    }}</strong>
                    <small>{{ reasonLabel(person.reason) }}</small>
                    <UiButton
                      v-if="person.outcome === 'CONFLICT'"
                      type="link"
                      size="small"
                      @click="conflictPerson = person"
                    >
                      {{ text('handle-conflict') }}
                    </UiButton>
                  </td>
                </tr>
                <tr v-if="!people.records.length">
                  <td colspan="3">{{ text('no-people') }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="pager">
            <span>{{ text('page', { page, total: Math.max(1, Math.ceil(people.total / 25)) }) }}</span>
            <UiButton
              size="small"
              :disabled="busy || page <= 1"
              @click="
                run(() => {
                  page--;
                  return readPeople();
                })
              "
              >{{ text('previous-page') }}</UiButton
            >
            <UiButton
              size="small"
              :disabled="busy || page * 25 >= people.total"
              @click="
                run(() => {
                  page++;
                  return readPeople();
                })
              "
              >{{ text('next-page') }}</UiButton
            >
          </div>
        </template>
        <p v-else-if="source?.scopeId && !source.imported">{{ text('other-draft') }}</p>
        <div v-else-if="blockedPreview && !editing" class="blocked-preview" role="status">
          <h4>{{ text('preview-blocked') }}</h4>
          <p v-if="blockedPreview.scanned !== undefined">
            {{ text('preview-scanned', { count: blockedPreview.scanned }) }}
          </p>
          <p>{{ text('preview-unknown-status', { count: blockedPreview.unknown }) }}</p>
          <p>{{ text('preview-retry-after-source-check') }}</p>
        </div>
        <div v-else-if="source?.scopeId && !editing" role="status">
          <p v-if="jobStatus">{{ directoryJobStatus(t, jobStatus) }}</p>
          <p v-if="pollingPaused">{{ text('job-refresh-paused') }}</p>
          <p v-else-if="previewUnavailable">{{ text('preview-unavailable') }}</p>
          <p v-else-if="!jobStatus">{{ text('awaiting-preview') }}</p>
        </div>
        <p v-else-if="source?.initialized && !source.imported">{{ text('other-active-scope') }}</p>
        <template v-else-if="options?.targets.length">
          <p>{{ text('receiving-help') }}</p>
          <p v-if="directOrganizations.length && !options.receivingDepartments.length">
            {{ text('missing-receiving-departments') }}
          </p>
          <div v-for="organization in directOrganizations" :key="organization.id" class="receiving">
            <label :for="'receive-' + organization.id">{{
              text('receiving-department', { organization: organization.title })
            }}</label>
            <div @focusin="refreshReceivingDepartments">
              <UiTreeSelect
                :id="'receive-' + organization.id"
                :value="receiving[organization.id]"
                :placeholder="text('defer-provisioning')"
                :disabled="busy"
                :loading="refreshingDepartments"
                :tree-data="receivingTrees.get(organization.id) ?? []"
                search-field="title"
                show-search
                @update:value="
                  typeof $event === 'string'
                    ? (receiving[organization.id] = $event)
                    : delete receiving[organization.id]
                "
              />
            </div>
          </div>
          <div v-if="openPage && directOrganizations.length" class="management-links">
            <UiButton
              size="small"
              :disabled="busy"
              @click="openManagement('iam.department', text('manage-department'))"
              >{{ text('manage-department') }}</UiButton
            >
          </div>
        </template>
        <p v-else-if="options">{{ text('no-mappings') }}</p>
        <p v-else>{{ text('select-source-and-root') }}</p>
      </section>
    </div>
    <DrawerOperationBar>
      <template v-if="approval && people && !receipt && !editing" #summary>
        <span>{{ text('review-summary', { created: totals.CREATED, reused: totals.REUSED }) }}</span>
        <template v-if="totals.CONFLICT">
          {{ text(acceptedConflicts ? 'conflict-skip-acknowledged' : 'conflict-confirm-hint') }}
          <UiButton
            v-if="acceptedConflicts"
            type="link"
            size="small"
            :disabled="busy"
            @click="acceptedConflicts = false"
            >{{ text('undo-conflict-skip') }}</UiButton
          >
          <UiButton
            v-else
            type="link"
            size="small"
            :disabled="busy"
            @click="run(() => reviewGroup('conflict'))"
            >{{ text('view-conflicts') }}</UiButton
          >
        </template>
      </template>
      <slot name="secondary-actions" />
      <UiButton
        v-if="
          !editing && source?.scopeId && source.imported && (!receipt || failedFormalJob) && !previewRunning
        "
        :disabled="busy"
        @click="run(beginEdit)"
      >
        {{ text('back-to-settings') }}
      </UiButton>
      <UiButton v-if="editing && source?.scopeId" :disabled="busy" @click="run(returnToPreview)">
        {{ text(receipt ? 'return-result' : 'return-preview') }}
      </UiButton>
      <UiButton
        v-if="!editing && source?.scopeId && source.imported && !approval && !receipt && !previewRunning"
        type="primary"
        :loading="busy"
        @click="
          run(() => (previewUnavailable && source?.policyId ? generatePreview(source.policyId) : refresh()))
        "
        >{{ text(previewUnavailable ? 'regenerate-preview' : 'refresh-preview') }}</UiButton
      >
      <UiButton
        v-if="options?.targets.length && editable && (!source?.initialized || source.imported)"
        type="primary"
        :disabled="!position || !role || (editing && !draftChanged && !failedFormalJob)"
        :loading="busy"
        @click="run(start)"
        >{{ text('start-preview') }}</UiButton
      >
      <UiButton
        v-if="approval && people && !receipt && !editing"
        type="primary"
        :loading="busy"
        :disabled="totals.CREATED + totals.REUSED === 0 || (totals.CONFLICT > 0 && !acceptedConflicts)"
        @click="run(confirm)"
        >{{ text('confirm-provisioning') }}</UiButton
      >
      <UiButton v-if="receipt && !editing" :disabled="busy" @click="jobBrowser?.openDetail(receipt)">
        {{ text('view-job') }}
      </UiButton>
      <UiButton v-if="observedJob && !editing && jobOpen" :disabled="busy" @click="resumeJobPolling">
        {{ text('refresh-status') }}
      </UiButton>
      <UiButton
        v-if="jobStatus === 'SUCCEEDED' && receipt && !editing && source?.policyId && openSettings"
        :disabled="busy"
        @click="openSettings(source.policyId)"
      >
        {{ text('open-policy-settings') }}
      </UiButton>
    </DrawerOperationBar>
    <DirectoryJobBrowser ref="jobBrowser" :http="http" show-record-fields />
    <UiModal
      v-if="conflictPerson"
      :open="true"
      :title="text('handle-conflict')"
      :confirm-text="text('skip-batch-conflicts')"
      :closable="!busy"
      @cancel="conflictPerson = undefined"
      @confirm="
        acceptedConflicts = true;
        conflictPerson = undefined;
      "
    >
      <p>
        <strong>{{ conflictPerson.title }}</strong> · {{ reasonLabel(conflictPerson.reason) }}
      </p>
      <p>{{ text('conflict-resolution-help') }}</p>
    </UiModal>
  </div>
</template>

<style scoped>
.preview-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px 8px;
}
.workspace.workspace-result {
  grid-template-columns: minmax(0, 1fr);
  align-items: start;
}
.job-waiting {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 16px;
}
.job-waiting h3 {
  margin-bottom: 4px;
}
.job-waiting p {
  color: var(--muyun-text-muted);
}

.scope-breakdown {
  display: grid;
  gap: 4px;
}
.scope-breakdown > div {
  display: flex;
  flex-wrap: wrap;
  column-gap: 8px;
}
.scope-breakdown dt {
  font-weight: 600;
}
.scope-breakdown dd {
  color: var(--muyun-text-muted);
}
.confirmed-roots {
  overflow-wrap: anywhere;
}
.preparation {
  grid-column: 1 / -1;
  display: grid;
  gap: 6px;
}
.preparation p {
  margin: 0;
}
.management-links {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.imported-personnel {
  container-type: inline-size;
  display: grid;
  grid-template-rows: minmax(0, 1fr) auto;
  gap: 12px;
  padding: 12px;
}
.imported-personnel.showing-preview {
  max-height: min(690px, 68dvh);
}
.workspace {
  display: grid;
  grid-template-columns: minmax(270px, 38%) minmax(0, 1fr);
  gap: 12px;
  min-height: 0;
}
.settings,
.review {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  min-height: 0;
  padding: 10px;
  border: 1px solid var(--muyun-border);
  border-radius: 6px;
}
.settings,
.review {
  overflow: auto;
  scrollbar-width: thin;
}
.tree {
  display: flex;
  flex: 1;
  min-height: 0;
}
.tree :deep(.ui-tree) {
  flex: 1;
  scrollbar-width: thin;
}
h3,
h4,
p,
dl,
dd {
  margin: 0;
}
.fields,
.receiving {
  display: grid;
  align-items: center;
  grid-template-columns: max-content minmax(0, 1fr);
  gap: 5px 8px;
}
.receiving {
  padding: 6px 0;
}
.metrics {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 6px;
}
.metrics div {
  border: 1px solid var(--muyun-border-subtle);
  border-radius: 4px;
  padding: 5px 7px;
}
.metrics dt,
small {
  color: var(--muyun-text-muted);
  font-size: 12px;
}
.blocked-preview {
  display: grid;
  gap: 6px;
  padding: 12px;
  border-radius: 6px;
  background: var(--muyun-warning-soft-surface, var(--muyun-surface-muted));
  color: var(--muyun-warning-soft-text, var(--muyun-text));
}
.plan-settings {
  color: var(--muyun-text-muted);
  font-size: 12px;
}
.metrics dd {
  font-size: 20px;
  font-weight: 600;
}
.list-tools {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(120px, 30%) auto;
  align-items: center;
  gap: 6px;
}
.results {
  flex: 1;
  min-height: 0;
  overflow: auto;
  scrollbar-width: thin;
  scrollbar-gutter: stable;
}
table {
  width: 100%;
  border-spacing: 0;
}
th,
td {
  border-bottom: 1px solid var(--muyun-border-subtle);
  padding: 6px;
  text-align: left;
  vertical-align: top;
}
thead {
  position: sticky;
  top: 0;
  z-index: 1;
  background: var(--muyun-surface, #fff);
}
td small {
  display: block;
  margin-top: 2px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 8px;
}
@container (max-width: 850px) {
  .fields,
  .receiving {
    grid-template-columns: minmax(0, 1fr);
  }
}
@container (max-width: 640px) {
  .workspace {
    grid-template-columns: 1fr;
    overflow: auto;
  }
  .settings,
  .review {
    overflow: visible;
  }
  .tree {
    max-height: 35dvh;
  }
  .results {
    max-height: 45dvh;
  }
}
</style>
