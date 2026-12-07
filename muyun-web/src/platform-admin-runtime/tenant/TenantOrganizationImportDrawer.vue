<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watchEffect } from 'vue';
import { actionResultData, useLanguageContext, withHttpHeaders } from '@muyun/web-core';
import type { WebActionResultEnvelope } from '@muyun/web-contracts';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { DrawerOperationBar, presentPlatformError } from '@muyun/platform-components';
import { UiButton, UiCheckbox, UiInput, UiModal, UiRadioGroup, UiSelect, UiTree } from '@muyun/vue-ui-antdv';
import type { UiTreeLoadRequest, UiTreeNode } from '@muyun/vue-ui-antdv';

type Kind = 'ORGANIZATION' | 'DEPARTMENT';
type Node = { id: string; parentId?: string; title: string };
type Option = { id: string; title: string };
type Discovery = { available: boolean; nodes: Node[]; approvedRoots: string[] };
type ExistingMapping = { kind: Kind; targetTitle?: string; organizationId?: string };
type Mapping = { kind: Kind; reuse: boolean; name: string; organizationId?: string };
type ImportSelection = {
  providerId: string;
  rootId: string;
  nodes: { id: string; kind: Kind; title?: string; organizationId?: string }[];
};
type Row = {
  id: string;
  parentId?: string;
  kind: Kind;
  title: string;
  action: 'CREATE' | 'REUSE' | 'CONFLICT';
  targetTitle?: string;
  issue?: string;
};
type Report = { rows: Row[]; fingerprint?: string };
type Result = { createdOrganizations: number; createdDepartments: number; reused: number };
const props = defineProps<{
  context: ModulePageDrawerContext;
  openPersonnel?: (rootId: string) => void;
  deferPersonnel?: () => void;
  initialSource?: { providerId: string; rootId?: string };
  selectScope?: (source: { providerId: string; rootId: string; path: Node[] }) => void;
}>();
const { t } = useLanguageContext();
const tenantId = String(props.context.record?.id ?? '');
const path = `/iam.tenant_identity_policy/initialization/${encodeURIComponent(tenantId)}`;
const http = withHttpHeaders(props.context.module.http, { 'X-MuYun-Tenant-Id': tenantId });
const providers = ref<Option[]>([]);
const organizations = ref<Option[]>([]);
const providerId = ref('');
const rootId = ref('');
const browsing = ref(false);
const browseRoots = ref<Option[]>([]);
const browseRootId = ref<string>();
const browseNodes = ref<Node[]>([]);
const browseSearch = ref('');
const browseExpanded = ref<string[]>([]);
const browseCandidate = ref('');
const fixedImportRoot = computed(() => (props.selectScope ? undefined : props.initialSource?.rootId));
const discovery = ref(false);
const discoveryBranches = ref(new Map<string, Node[]>());
const approvedRoots = ref<string[]>();
const browseIndex = computed(
  () =>
    new Map(
      [...browseNodes.value, ...[...discoveryBranches.value.values()].flat()].map((node) => [node.id, node]),
    ),
);
const chosenApproval = computed(() => approvedRoots.value?.includes(rootId.value));
function browsePath(node: Node) {
  const parts = [node.title];
  const seen = new Set([node.id]);
  let parent = node.parentId ? browseIndex.value.get(node.parentId) : undefined;
  while (parent && !seen.has(parent.id)) {
    parts.unshift(parent.title);
    seen.add(parent.id);
    parent = parent.parentId ? browseIndex.value.get(parent.parentId) : undefined;
  }
  return parts.join(' / ');
}
const browseChoices = computed(() => {
  const query = browseSearch.value.trim().toLowerCase();
  return browseNodes.value
    .filter(
      (node) =>
        !query || browsePath(node).toLowerCase().includes(query) || node.id.toLowerCase().includes(query),
    )
    .map((node) => ({
      key: node.id,
      parentKey: query ? undefined : node.parentId,
      title: query ? browsePath(node) : node.title,
    }));
});
function discoveryNode(node: Node): UiTreeNode {
  return {
    key: node.id,
    title: node.title,
    isLeaf: discoveryBranches.value.get(node.id)?.length === 0,
    tag: approvedRoots.value?.includes(node.id)
      ? t('platform.directory-import.approved-root', '已授权')
      : undefined,
  };
}
const discoveryChoices = computed(() => browseNodes.value.map(discoveryNode));
async function loadDiscoveryBranch(node: UiTreeNode, { signal }: UiTreeLoadRequest) {
  let children = discoveryBranches.value.get(node.key);
  if (!children) {
    const next = await request<Discovery>('organization-discovery', {
      providerId: providerId.value,
      rootId: node.key,
    });
    if (signal.aborted || !mounted || !browsing.value)
      return { mode: 'replace' as const, nodes: [], hasMore: false };
    children = next.nodes;
    discoveryBranches.value.set(node.key, children);
    approvedRoots.value = next.approvedRoots;
  }
  return { mode: 'replace' as const, nodes: children.map((child) => discoveryNode(child)), hasMore: false };
}
function resetBrowseSelection(root?: string) {
  browseRootId.value = root;
  browseNodes.value = [];
  browseSearch.value = '';
  browseExpanded.value = [];
  browseCandidate.value = '';
}
async function loadBrowse(root?: string) {
  resetBrowseSelection(root);
  const next = await request<{ roots: Option[]; nodes: Node[] }>('organization-browse', {
    providerId: providerId.value,
    rootId: root,
  });
  if (!mounted) return;
  browseRoots.value = next.roots;
  browseNodes.value = next.nodes;
  browseExpanded.value = root ? [root] : [];
  if (!root && next.roots.length === 1) await loadBrowse(next.roots[0]!.id);
}
function openBrowse() {
  browseRoots.value = [];
  browsing.value = true;
  discovery.value = false;
  discoveryBranches.value.clear();
  resetBrowseSelection();
  void run(async () => {
    const next = await request<Discovery>('organization-discovery', { providerId: providerId.value });
    if (!mounted) return;
    approvedRoots.value = next.approvedRoots;
    if (!next.available || !next.nodes.length) {
      await loadBrowse();
      return;
    }
    discovery.value = true;
    browseNodes.value = next.nodes;
    browseCandidate.value = rootId.value;
  });
}

const rootPath = ref<Node[]>([]);
const tree = ref<Node[]>([]);
const selected = ref(new Set<string>());
const expanded = ref(new Set<string>());
const mappings = ref(new Map<string, Mapping>());
const existing = ref<Record<string, ExistingMapping>>({});
const current = ref('');
const search = ref('');
const busy = ref(false);
const loaded = ref(false);
const report = ref<Report>();
const result = ref<Result>();
let submitted: ImportSelection | undefined;
let mounted = true;
onBeforeUnmount(() => {
  mounted = false;
});
watchEffect(() => props.context.setCloseBlocked(busy.value));

async function request<T>(endpoint: string, body?: object): Promise<T> {
  return actionResultData(
    await http.request<T | WebActionResultEnvelope<T>>({
      path: path + '/' + endpoint,
      ...(body ? { method: 'POST', body } : {}),
    }),
  );
}
async function run(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  try {
    await action();
  } catch (error) {
    if (mounted) presentPlatformError(error, { source: 'directory-organization-import', phase: 'action' });
  } finally {
    if (mounted) busy.value = false;
  }
}
function options(items: Option[]) {
  return items.map(({ id, title }) => ({ value: id, label: title }));
}
const kinds = computed(() => [
  { value: 'ORGANIZATION', label: t('platform.directory-import.organization', '机构') },
  { value: 'DEPARTMENT', label: t('platform.directory-import.department', '部门') },
]);
const landing = computed(() => [
  { value: 'create', label: t('platform.directory-import.create-organization', '新建机构') },
  {
    value: 'reuse',
    label: t('platform.directory-import.reuse-organization', '复用已有机构'),
    disabled: !organizations.value.length,
  },
]);

function resetRoot() {
  rootPath.value = [];
  tree.value = [];
  current.value = '';
  selected.value.clear();
  expanded.value.clear();
  mappings.value.clear();
  existing.value = {};
  report.value = undefined;
  result.value = undefined;
  search.value = '';
}
async function readRoot(id: string, fromBrowse = false) {
  const verified = await request<Node[]>('organization-root', {
    providerId: providerId.value,
    rootId: id.trim(),
  });
  if (!mounted) return;
  if (fromBrowse) {
    resetRoot();
    rootId.value = id;
    browsing.value = false;
  }
  rootPath.value = verified;
}
function verify(id = rootId.value, fromBrowse = false) {
  void run(() => readRoot(id, fromBrowse));
}
function useScope() {
  const root = rootPath.value.at(-1);
  if (root) props.selectScope?.({ providerId: providerId.value, rootId: root.id, path: rootPath.value });
}
function authorize() {
  void run(async () => {
    const root = rootPath.value.at(-1);
    if (!root) return;
    const source = { providerId: providerId.value, rootId: root.id };
    if (!chosenApproval.value)
      await request('grant', { providerId: source.providerId, departmentIds: [root.id], append: true });
    await readAuthorizedTree(source);
  });
}
async function readAuthorizedTree(source: { providerId: string; rootId: string }) {
  const directory = await request<{ nodes: Node[]; mappings?: Record<string, ExistingMapping> }>(
    'organization-tree',
    source,
  );
  const items: Option[] = [];
  for (let page = 1; ; page++) {
    const next = await request<{ records: Option[]; total: number }>('targets', {
      target: 'organization',
      page,
      size: 100,
    });
    items.push(...next.records);
    if (items.length >= next.total || !next.records.length) break;
  }
  if (!mounted) return;
  organizations.value = items;
  tree.value = directory.nodes;
  existing.value = directory.mappings ?? {};
  expanded.value.add(source.rootId);
}
async function loadFixedRoot(id: string) {
  await readRoot(id);
  if (mounted && fixedImportRoot.value)
    await readAuthorizedTree({ providerId: providerId.value, rootId: id });
}
function reloadFixedRoot() {
  const id = fixedImportRoot.value;
  if (id) void run(() => loadFixedRoot(id));
}
onMounted(
  () =>
    void run(async () => {
      try {
        const choices = await request<Option[]>('providers');
        if (!mounted) return;
        providers.value = choices;
        const initial = props.initialSource;
        if (initial && choices.some(({ id }) => id === initial.providerId)) {
          providerId.value = initial.providerId;
          if (initial.rootId) {
            rootId.value = initial.rootId;
            await loadFixedRoot(initial.rootId);
          }
        } else if (choices.length === 1) providerId.value = choices[0]!.id;
      } finally {
        if (mounted) loaded.value = true;
      }
    }),
);

const byId = computed(() => new Map(tree.value.map((node) => [node.id, node])));
const children = computed(() => {
  const contents = new Map<string, Node[]>();
  for (const node of tree.value.slice(1)) {
    const siblings = contents.get(node.parentId ?? '') ?? [];
    siblings.push(node);
    contents.set(node.parentId ?? '', siblings);
  }
  return contents;
});
const branches = computed(() => {
  const all = new Map<string, string[]>();
  for (const node of [...tree.value].reverse()) {
    all.set(node.id, [
      node.id,
      ...(children.value.get(node.id) ?? []).flatMap((child) => all.get(child.id) ?? []),
    ]);
  }
  return all;
});
function nodePath(node: Node) {
  const parts = [node.title];
  for (
    let parent = byId.value.get(node.parentId ?? '');
    parent;
    parent = byId.value.get(parent.parentId ?? '')
  ) {
    parts.unshift(parent.title);
  }
  return parts.join(' / ');
}
const visible = computed(() => {
  const text = search.value.trim().toLowerCase();
  if (text)
    return tree.value
      .filter((node) => node.title.toLowerCase().includes(text) || node.id.includes(text))
      .map((node) => ({ node, depth: 0 }));
  const rows: { node: Node; depth: number }[] = [];
  function visit(node: Node, depth: number) {
    rows.push({ node, depth });
    if (expanded.value.has(node.id))
      for (const child of children.value.get(node.id) ?? []) visit(child, depth + 1);
  }
  const root = tree.value[0];
  if (root) visit(root, 0);
  return rows;
});
const selectionCounts = computed(
  () =>
    new Map(
      tree.value.map(({ id }) => [
        id,
        (branches.value.get(id) ?? []).filter((nodeId) => selected.value.has(nodeId)).length,
      ]),
    ),
);
function checked(id: string) {
  return selectionCounts.value.get(id) === branches.value.get(id)?.length;
}
function toggleBranch(id: string) {
  current.value = id;
  const check = !checked(id);
  for (const node of branches.value.get(id) ?? []) {
    if (check) selected.value.add(node);
    else selected.value.delete(node);
  }
}
function toggleExpansion(id: string) {
  if (expanded.value.has(id)) expanded.value.delete(id);
  else expanded.value.add(id);
}
function mapping(node: Node): Mapping {
  const kind = node.id === tree.value[0]?.id && !organizations.value.length ? 'ORGANIZATION' : 'DEPARTMENT';
  const saved = existing.value[node.id];
  return (
    mappings.value.get(node.id) ?? {
      kind: saved?.kind ?? kind,
      reuse: saved?.kind === 'ORGANIZATION' && !!saved.organizationId,
      name: saved?.targetTitle ?? node.title,
      organizationId: saved?.organizationId,
    }
  );
}
function change(node: Node, values: Partial<Mapping>) {
  mappings.value.set(node.id, { ...mapping(node), ...values });
}
const projection = computed(() => {
  const effective = new Map<string, Kind>();
  const parents = new Map<string, Node>();
  for (const node of tree.value) {
    if (!selected.value.has(node.id)) continue;
    let parent = byId.value.get(node.parentId ?? '');
    while (parent && !selected.value.has(parent.id)) parent = byId.value.get(parent.parentId ?? '');
    if (parent) parents.set(node.id, parent);
    effective.set(
      node.id,
      parent && effective.get(parent.id) === 'DEPARTMENT' ? 'DEPARTMENT' : mapping(node).kind,
    );
  }
  return { effective, parents };
});
const active = computed(() =>
  selected.value.has(current.value) ? byId.value.get(current.value) : undefined,
);
const activeParent = computed(() =>
  active.value ? projection.value.parents.get(active.value.id) : undefined,
);
const activeKind = computed(() =>
  active.value ? projection.value.effective.get(active.value.id) : undefined,
);
function target(node: Node) {
  return (
    mapping(node).organizationId ??
    (organizations.value.length === 1 ? organizations.value[0]?.id : undefined)
  );
}
const selection = computed<ImportSelection>(() => ({
  providerId: providerId.value,
  rootId: tree.value[0]?.id ?? '',
  nodes: tree.value
    .filter((node) => selected.value.has(node.id))
    .map((node) => {
      const kind = projection.value.effective.get(node.id)!;
      const top = !projection.value.parents.has(node.id);
      return {
        id: node.id,
        kind,
        title: kind === 'ORGANIZATION' ? mapping(node).name : undefined,
        organizationId: top && (kind === 'DEPARTMENT' || mapping(node).reuse) ? target(node) : undefined,
      };
    }),
}));
function preview() {
  void run(async () => {
    const plan = selection.value;
    const next = await request<Report>('organization-preview', plan);
    if (mounted) {
      submitted = plan;
      report.value = next;
    }
  });
}
function confirm() {
  const fingerprint = report.value?.fingerprint;
  if (!fingerprint || !submitted) return;
  void run(async () => {
    const next = await request<Result>('organization-import', { selection: submitted, fingerprint });
    if (mounted) result.value = next;
  });
}
const rows = computed(() => {
  const grouped = new Map<string, Row[]>();
  for (const row of report.value?.rows ?? []) {
    const key = row.parentId ?? '';
    const list = grouped.get(key) ?? [];
    list.push(row);
    grouped.set(key, list);
  }
  const flattened: { row: Row; depth: number }[] = [];
  function visit(parent: string, depth: number) {
    for (const row of grouped.get(parent) ?? []) {
      flattened.push({ row, depth });
      visit(row.id, depth + 1);
    }
  }
  visit('', 0);
  return flattened;
});
const counts = computed(() =>
  (report.value?.rows ?? []).reduce(
    (out, row) => {
      if (row.action === 'CONFLICT') out.conflicts++;
      else if (row.action === 'REUSE') out.reused++;
      else if (row.kind === 'ORGANIZATION') out.organizations++;
      else out.departments++;
      return out;
    },
    { organizations: 0, departments: 0, reused: 0, conflicts: 0 },
  ),
);
</script>

<template>
  <div class="org-import" :class="{ 'org-import--review': tree.length }" :aria-busy="busy">
    <section v-if="!tree.length" class="source-entry">
      <p v-if="loaded && !providers.length">
        {{ t('platform.federation.initialization-no-providers', '暂无可用的通讯录身份源。') }}
      </p>
      <template v-else>
        <p v-if="!selectScope && !openPersonnel">
          {{ t('platform.directory-import.scope-only', '此处导入组织架构，人员开户需另行配置。') }}
        </p>
        <label class="picker">
          <span>{{ t('platform.federation.initialization-source', '外部身份源') }}</span>
          <UiSelect
            :value="providerId || undefined"
            :options="options(providers)"
            :disabled="busy || Boolean(initialSource?.providerId)"
            :loading="!loaded"
            @update:value="
              providerId = String($event ?? '');
              browsing = false;
              browseRoots = [];
              approvedRoots = undefined;
              resetBrowseSelection();
              rootId = '';
              resetRoot();
            "
          />
        </label>
        <div v-if="providerId && !fixedImportRoot" class="root-field">
          <label class="picker">
            <span>{{ t('platform.directory-import.source-root', '导入起点') }}</span>
            <UiInput
              :value="rootId"
              :disabled="busy"
              :placeholder="t('platform.federation.initialization-root-code', '已核实的外部部门编码')"
              @update:value="
                rootId = String($event ?? '');
                resetRoot();
              "
              @keydown.enter="!busy && rootId.trim() && verify()"
            />
          </label>
          <UiButton icon-name="search" :disabled="busy" @click="openBrowse">
            {{ t('platform.directory-import.browse', '浏览目录') }}
          </UiButton>
        </div>
        <p v-if="rootPath.length" class="root-path" role="status">
          {{ rootPath.map(({ title }) => title).join(' / ') }}
          <span v-if="chosenApproval !== undefined" class="root-approval">
            {{
              chosenApproval
                ? t('platform.directory-import.approved-root', '已授权')
                : t('platform.directory-import.pending-root', '待授权')
            }}
          </span>
        </p>
        <UiModal
          :open="browsing"
          :title="t('platform.directory-import.browse-title', '选择导入起点')"
          :confirm-text="t('platform.directory-import.browse-confirm', '使用此部门')"
          :confirm-disabled="busy || !browseCandidate"
          :closable="!busy"
          :width="560"
          scroll-content
          @cancel="!busy && (browsing = false)"
          @confirm="browseCandidate && verify(browseCandidate, true)"
        >
          <div class="browse-entry" :aria-busy="busy">
            <p v-if="busy" role="status">{{ t('platform.screen.UiTree.loading', '加载中…') }}</p>
            <p v-else-if="!discovery && !browseRoots.length">
              {{ t('platform.directory-import.browse-empty', '暂无可浏览的目录。可输入已核实的部门编码。') }}
            </p>
            <template v-if="discovery">
              <p>
                {{
                  t('platform.directory-import.application-scope', '展开分支，查看当前外部应用可读取的部门。')
                }}
              </p>
              <UiTree
                v-model:expanded-keys="browseExpanded"
                class="browse-tree"
                :nodes="discoveryChoices"
                :load-children="loadDiscoveryBranch"
                :selected-key="browseCandidate"
                :motion="false"
                @select="!busy && (browseCandidate = $event.key)"
              />
              <p v-if="browseCandidate && browseIndex.has(browseCandidate)">
                {{ browsePath(browseIndex.get(browseCandidate)!) }}
              </p>
            </template>
            <template v-else-if="browseRoots.length">
              <label class="picker">
                <span>{{ t('platform.directory-import.browse-scope', '可浏览的目录起点') }}</span>
                <UiSelect
                  :value="browseRootId"
                  :options="options(browseRoots)"
                  :disabled="busy"
                  :placeholder="t('platform.directory-import.browse-root', '选择目录分支')"
                  @update:value="
                    $event == null ? resetBrowseSelection() : run(() => loadBrowse(String($event)))
                  "
                />
              </label>
              <template v-if="browseNodes.length">
                <UiInput
                  v-model:value="browseSearch"
                  :aria-label="t('platform.directory-import.search', '搜索部门名称或编码')"
                  :placeholder="t('platform.directory-import.search', '搜索部门名称或编码')"
                  allow-clear
                />
                <UiTree
                  v-model:expanded-keys="browseExpanded"
                  class="browse-tree"
                  :nodes="browseChoices"
                  :selected-key="browseCandidate"
                  :motion="false"
                  @select="!busy && (browseCandidate = $event.key)"
                />
              </template>
            </template>
          </div>
        </UiModal>
      </template>
    </section>

    <template v-else>
      <section class="source">
        <div>
          <strong>{{ t('platform.directory-import.directory-scope', '外部目录范围') }}</strong>
          <p>{{ rootPath.map(({ title }) => title).join(' / ') }}</p>
        </div>
        <span>{{ context.record?.title }} · {{ tenantId }}</span>
      </section>
      <div v-if="!report" class="workspace">
        <section class="pane" aria-labelledby="import-tree-heading">
          <div class="pane-head">
            <h3 id="import-tree-heading">
              {{ t('platform.directory-import.select-nodes', '选择要导入的节点') }}
            </h3>
            <p>
              {{
                t('platform.directory-import.cascade-hint', '勾选即纳入整个分支，展开后可取消不需要的下级。')
              }}
            </p>
            <UiInput
              :value="search"
              :aria-label="t('platform.directory-import.search', '搜索部门名称或编码')"
              :placeholder="t('platform.directory-import.search', '搜索部门名称或编码')"
              allow-clear
              :disabled="busy"
              @update:value="search = String($event ?? '')"
            />
          </div>
          <p v-if="!visible.length" class="empty">
            {{ t('platform.directory-import.no-matches', '未找到匹配部门。') }}
          </p>
          <ul class="nodes">
            <li
              v-for="{ node, depth } in visible"
              :key="node.id"
              :class="{ focused: current === node.id, 'root-node': node.id === tree[0]?.id }"
              :style="{ '--tree-level': depth }"
            >
              <button
                v-if="children.has(node.id) && !search.trim()"
                class="caret"
                type="button"
                :aria-expanded="expanded.has(node.id)"
                :aria-label="
                  (expanded.has(node.id)
                    ? t('platform.directory-import.collapse', '折叠')
                    : t('platform.directory-import.expand', '展开')) +
                  ' ' +
                  node.title
                "
                @click="toggleExpansion(node.id)"
              >
                <span class="chevron" aria-hidden="true"></span>
              </button>
              <span v-else class="caret-spacer" aria-hidden="true"></span>
              <UiCheckbox
                class="node-check"
                :aria-label="node.title"
                :checked="checked(node.id)"
                :disabled="busy"
                :indeterminate="Boolean(selectionCounts.get(node.id)) && !checked(node.id)"
                @change="toggleBranch(node.id)"
              />
              <button
                class="node-name"
                type="button"
                :aria-current="current === node.id ? 'true' : undefined"
                @click="current = node.id"
              >
                <span class="node-title">{{ node.title }}</span
                ><small v-if="search.trim()">{{ nodePath(node) }}</small>
                <small v-if="existing[node.id]">{{
                  t('platform.directory-import.already-imported', '已导入')
                }}</small>
              </button>
              <span
                v-if="selected.has(node.id)"
                class="node-type"
                :class="{ organization: projection.effective.get(node.id) === 'ORGANIZATION' }"
              >
                {{ kinds.find((kind) => kind.value === projection.effective.get(node.id))?.label }}
              </span>
            </li>
          </ul>
        </section>
        <section class="pane" aria-labelledby="import-mapping-heading">
          <div class="pane-head">
            <h3 id="import-mapping-heading">{{ t('platform.directory-import.mapping', '配置导入类型') }}</h3>
            <p>{{ t('platform.directory-import.hierarchy', '机构下可挂机构或部门，部门下只挂部门。') }}</p>
          </div>
          <p v-if="!active" class="empty">
            {{ t('platform.directory-import.select-one', '在左侧点击已勾选的节点进行配置。') }}
          </p>
          <div v-else :key="active.id" class="mappings">
            <div class="mapping">
              <div class="mapping-head">
                <h3>{{ active.title }}</h3>
                <small>{{ active.id }}</small>
              </div>
              <p>{{ nodePath(active) }}</p>
              <p v-if="existing[active.id]?.targetTitle" class="placement-note">
                {{ t('platform.directory-import.already-imported', '已导入') }} ·
                {{ existing[active.id]?.targetTitle }}
              </p>
              <p v-if="activeParent" class="placement-note">
                {{ t('platform.directory-import.parent', '导入上级') }} · {{ activeParent.title }}
              </p>
              <div
                v-if="!activeParent || projection.effective.get(activeParent.id) === 'ORGANIZATION'"
                class="choice"
              >
                <UiRadioGroup
                  size="small"
                  :aria-label="t('platform.directory-import.mapping', '配置导入类型')"
                  :value="activeKind"
                  :options="kinds"
                  :disabled="busy"
                  @update:value="
                    change(active, { kind: $event === 'ORGANIZATION' ? 'ORGANIZATION' : 'DEPARTMENT' })
                  "
                />
              </div>
              <p v-else>
                {{ t('platform.directory-import.department-only', '上级按部门导入，此节点也按部门导入。') }}
              </p>
              <UiRadioGroup
                v-if="!activeParent && activeKind === 'ORGANIZATION'"
                size="small"
                :options="landing"
                :disabled="busy"
                :value="mapping(active).reuse ? 'reuse' : 'create'"
                @update:value="change(active, { reuse: $event === 'reuse' })"
              />
              <label
                v-if="activeKind === 'ORGANIZATION' && (activeParent || !mapping(active).reuse)"
                class="picker"
              >
                <span>{{ t('platform.directory-import.organization-name', '拟建机构名称') }}</span>
                <UiInput
                  :value="mapping(active).name"
                  :disabled="busy"
                  @update:value="change(active, { name: String($event ?? '') })"
                />
              </label>
              <label
                v-if="!activeParent && (activeKind === 'DEPARTMENT' || mapping(active).reuse)"
                class="picker"
              >
                <span>{{ t('platform.federation.initialization-organization', '目标机构') }}</span>
                <UiSelect
                  :value="target(active)"
                  :options="options(organizations)"
                  :disabled="busy || organizations.length === 1"
                  @update:value="
                    change(active, { organizationId: typeof $event === 'string' ? $event : undefined })
                  "
                />
              </label>
            </div>
          </div>
        </section>
      </div>

      <section v-else class="review">
        <template v-if="result">
          <h3 role="status">{{ t('platform.directory-import.complete', '组织导入完成') }}</h3>
          <p>
            {{
              t(
                'platform.directory-import.personnel-next-help',
                '组织已导入。请在人员开户中确认该分支是否需要加入同步范围。',
              )
            }}
          </p>
          <div class="metrics">
            <div>
              <strong>{{ result.createdOrganizations }}</strong
              ><span>{{ t('platform.directory-import.created-orgs', '已新建机构') }}</span>
            </div>
            <div>
              <strong>{{ result.createdDepartments }}</strong
              ><span>{{ t('platform.directory-import.created-depts', '已新建部门') }}</span>
            </div>
            <div>
              <strong>{{ result.reused }}</strong
              ><span>{{ t('platform.directory-import.reused', '复用节点') }}</span>
            </div>
          </div>
        </template>
        <template v-else>
          <h3 class="review-title">{{ t('platform.directory-import.review', '核对导入结果') }}</h3>
          <div class="metrics">
            <div>
              <strong>{{ counts.organizations }}</strong
              ><span>{{ t('platform.directory-import.pending-orgs', '拟新建机构') }}</span>
            </div>
            <div>
              <strong>{{ counts.departments }}</strong
              ><span>{{ t('platform.directory-import.pending-depts', '拟导入部门') }}</span>
            </div>
            <div>
              <strong>{{ counts.reused }}</strong
              ><span>{{ t('platform.directory-import.reused', '复用节点') }}</span>
            </div>
            <div>
              <strong>{{ counts.conflicts }}</strong
              ><span>{{ t('platform.directory-import.conflicts', '冲突') }}</span>
            </div>
          </div>
          <div
            class="review-results"
            role="region"
            :aria-label="t('platform.directory-import.details', '组织导入明细')"
            tabindex="0"
          >
            <ul class="outcome-list">
              <li
                v-for="{ row, depth } in rows"
                :key="row.id"
                :style="{ paddingInlineStart: 8 + 16 * depth + 'px' }"
              >
                <div>
                  <strong>{{ row.title }}</strong>
                  <p v-if="row.targetTitle">{{ row.targetTitle }}</p>
                  <p v-if="row.issue" class="error">
                    {{ t('platform.directory-import.issue.' + row.issue, row.issue) }}
                  </p>
                </div>
                <small :class="{ error: row.action === 'CONFLICT' }">
                  {{
                    row.action === 'CONFLICT'
                      ? t('platform.directory-import.conflicts', '冲突')
                      : row.action === 'REUSE'
                        ? t('platform.directory-import.reused-node', '复用')
                        : row.kind === 'ORGANIZATION'
                          ? t('platform.directory-import.create-organization', '新建机构')
                          : t('platform.directory-import.create-department', '新建部门')
                  }}
                </small>
              </li>
            </ul>
          </div>
        </template>
      </section>
    </template>

    <footer>
      <DrawerOperationBar>
        <template v-if="tree.length && !report" #summary>
          {{ t('platform.directory-import.selected', '已勾选节点') }} · {{ selected.size }}
        </template>
        <slot v-if="!result || !deferPersonnel" name="secondary-actions" />
        <UiButton
          v-if="!tree.length && fixedImportRoot"
          type="primary"
          :loading="busy"
          @click="reloadFixedRoot"
        >
          {{ t('platform.directory-import.load-approved', '继续组织导入') }}
        </UiButton>
        <UiButton
          v-else-if="!tree.length && rootPath.length && selectScope"
          type="primary"
          :loading="busy"
          :disabled="busy"
          @click="useScope"
        >
          {{ t('platform.directory-provisioning.use-scope', '使用此目录范围') }}
        </UiButton>
        <UiButton
          v-else-if="!tree.length && rootPath.length && !fixedImportRoot"
          type="primary"
          :loading="busy"
          @click="authorize"
        >
          {{
            chosenApproval
              ? t('platform.directory-import.load-approved', '继续组织导入')
              : t('platform.directory-import.authorize', '授权此部门及下级并加载目录')
          }}
        </UiButton>
        <UiButton
          v-else-if="!tree.length && providerId && !fixedImportRoot"
          type="primary"
          :disabled="!rootId.trim()"
          :loading="busy"
          @click="verify()"
        >
          {{ t('platform.directory-import.verify', '核对部门') }}
        </UiButton>
        <template v-else-if="tree.length && !report">
          <UiButton v-if="!fixedImportRoot" :disabled="busy" @click="resetRoot">
            {{ t('platform.directory-import.change-root', '更换目录范围') }}
          </UiButton>
          <UiButton :disabled="busy || !selected.size" @click="selected.clear()">
            {{ t('platform.directory-import.clear', '清空选择') }}
          </UiButton>
          <UiButton type="primary" :disabled="!selected.size" :loading="busy" @click="preview">
            {{ t('platform.directory-import.preview', '预览导入结果') }}
          </UiButton>
        </template>
        <template v-else-if="!result">
          <UiButton v-if="report" :disabled="busy" @click="report = undefined">
            {{ t('platform.directory-import.back', '返回修改') }}
          </UiButton>
          <UiButton
            v-if="report"
            type="primary"
            :disabled="!report.fingerprint"
            :loading="busy"
            @click="confirm"
          >
            {{ t('platform.directory-import.confirm', '确认导入组织') }}
          </UiButton>
        </template>
        <UiButton v-if="result && deferPersonnel" @click="deferPersonnel()">
          {{ t('platform.directory-provisioning.defer-personnel', '稍后开户') }}
        </UiButton>
        <UiButton v-if="result && openPersonnel" type="primary" @click="openPersonnel(tree[0]!.id)">
          {{ t('platform.directory-import.next-personnel', '下一步：核对人员同步范围') }}
        </UiButton>
      </DrawerOperationBar>
    </footer>
  </div>
</template>

<style scoped>
.root-field {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: end;
  gap: 8px;
}
.root-path {
  overflow-wrap: anywhere;
}
.root-approval {
  margin-inline-start: 8px;
  font-weight: 600;
}
.browse-entry {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 8px;
}
.browse-tree {
  max-height: 28dvh;
  padding: 4px;
  overflow-x: hidden;
  overflow-y: auto;
  overscroll-behavior-y: contain;
  border: 1px solid var(--muyun-border-subtle);
  border-radius: var(--muyun-radius-control, 4px);
  scrollbar-width: thin;
}

.org-import {
  display: flex;
  flex-direction: column;
  min-height: 0;
  padding: 12px;
  gap: 12px;
}
.org-import--review {
  max-height: min(660px, 68dvh);
}
.source-entry {
  display: grid;
  gap: 12px;
  align-content: start;
  flex: 1;
}
.source,
.mapping-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.source {
  flex: 0 0 auto;
  flex-wrap: wrap;
}
h2,
h3,
p,
ul {
  margin: 0;
}
h2,
h3 {
  font-size: var(--muyun-font-size-section, 14px);
  font-weight: 700;
}
p,
small,
.source > span {
  color: var(--muyun-text-muted);
  font-size: var(--muyun-font-size-helper, 12px);
  line-height: 1.5;
}
.source p {
  margin-top: 3px;
}
.source {
  margin: 0;
  padding: 8px 12px;
  border-radius: var(--muyun-radius-sm, 4px);
  background: color-mix(in srgb, var(--muyun-primary) 6%, var(--muyun-surface));
}
.workspace {
  display: grid;
  flex: 1;
  grid-template-columns: minmax(0, 1.18fr) minmax(0, 1fr);
  gap: 12px;
  min-height: 0;
  padding: 0;
}
.pane {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  border: 1px solid var(--muyun-border);
  border-radius: var(--muyun-radius-md, 8px);
}
.pane-head {
  display: grid;
  flex: 0 0 auto;
  gap: 5px;
  padding: 10px 12px;
  border-bottom: 1px solid var(--muyun-border-subtle);
}
.nodes,
.mappings,
.review-results {
  min-height: 0;
  overflow: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
  scrollbar-color: color-mix(in srgb, var(--muyun-text-muted) 32%, transparent) transparent;
}
.nodes {
  padding: 4px 6px;
  list-style: none;
  scrollbar-gutter: stable;
}
.nodes li {
  display: flex;
  align-items: center;
  gap: 5px;
  min-height: 32px;
  padding-inline: calc(4px + var(--tree-level, 0) * 16px) 6px;
  border-radius: var(--muyun-radius-control, 4px);
}
.nodes li:hover {
  background: color-mix(in srgb, var(--muyun-text-muted) 5%, transparent);
}
.nodes li.focused {
  background: color-mix(in srgb, var(--muyun-primary) 10%, transparent);
}
.root-node .node-title {
  font-weight: 700;
}
.caret,
.caret-spacer {
  flex: none;
  width: 23px;
  height: 26px;
}
.caret,
.node-name {
  appearance: none;
  border: 0;
  border-radius: var(--muyun-radius-control, 4px);
  background: transparent;
  color: inherit;
  cursor: pointer;
}
.caret {
  display: grid;
  place-items: center;
  padding: 0;
  color: var(--muyun-text-muted);
}
.caret:hover {
  background: color-mix(in srgb, var(--muyun-primary) 10%, transparent);
}
.caret:focus-visible,
.node-name:focus-visible {
  outline: 2px solid var(--muyun-primary);
  outline-offset: -2px;
}
.chevron {
  width: 6px;
  height: 6px;
  border-top: 1.5px solid currentColor;
  border-right: 1.5px solid currentColor;
  transform: rotate(45deg);
}
.caret[aria-expanded='true'] .chevron {
  transform: rotate(135deg);
}
.node-check {
  flex: none;
  margin: 0;
}
.node-name {
  display: grid;
  flex: 1;
  min-width: 0;
  padding: 4px;
  text-align: left;
}
.node-title {
  color: var(--muyun-text-body);
  font-size: 13px;
  overflow-wrap: anywhere;
}
.node-name small {
  overflow-wrap: anywhere;
}
.node-type {
  padding: 1px 6px;
  border: 1px solid var(--muyun-border-subtle);
  border-radius: var(--muyun-radius-sm, 4px);
  color: var(--muyun-text-muted);
  font-size: 11px;
  white-space: nowrap;
}
.node-type.organization {
  border-color: var(--muyun-success-border);
  background: var(--muyun-success-bg);
  color: var(--muyun-success-text);
}
.mappings {
  padding: 10px 12px;
}
.mapping {
  display: grid;
  gap: 8px;
  padding: 0 0 8px;
}
.mapping-head small {
  font-variant-numeric: tabular-nums;
}
.placement-note {
  color: var(--muyun-text-secondary);
}
.choice {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.picker {
  color: var(--muyun-text-body);
  font-size: 12px;
  display: grid;
  gap: 4px;
}
.error {
  color: var(--muyun-danger-text);
}
.empty {
  padding: 12px;
}
.review {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 12px;
  min-height: 0;
  padding: 0;
}
.review-title,
.metrics {
  flex: none;
}
.review-results {
  flex: 1 1 auto;
  padding-inline-end: 5px;
  scrollbar-gutter: stable;
  scrollbar-color: color-mix(in srgb, var(--muyun-text-muted) 55%, transparent) transparent;
}
.review-results:focus-visible {
  outline: 2px solid var(--muyun-primary);
  outline-offset: -2px;
}
.metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}
.metrics div {
  display: grid;
  padding: 8px 12px;
  border: 1px solid var(--muyun-border-subtle);
  border-radius: var(--muyun-radius-sm, 4px);
}
.metrics strong {
  color: var(--muyun-primary);
  font-size: 20px;
}
.metrics span {
  color: var(--muyun-text-muted);
  font-size: 12px;
}
.outcome-list {
  padding: 3px 5px;
  list-style: none;
}
.outcome-list li {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  padding: 5px 9px;
  font-size: 13px;
}
footer {
  flex: 0 0 auto;
  padding: 10px 20px;
  border-top: 1px solid var(--muyun-border-subtle);
}
@media (max-width: 720px) {
  .org-import--review {
    max-height: none;
  }
  .workspace {
    grid-template-columns: 1fr;
  }
  .nodes,
  .mappings {
    max-height: 300px;
  }
  .review-results {
    max-height: 50dvh;
  }
}
</style>
