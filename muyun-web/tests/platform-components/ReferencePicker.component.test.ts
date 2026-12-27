import { flushPromises, mount, shallowMount } from '@vue/test-utils';
import { reactive, defineComponent, h } from 'vue';
import {
  createLanguageContext,
  provideLanguageContext,
  createCodeTextPresentation,
  businessContentLanguageContext,
} from '@/web-core';
import { expect, it, vi } from 'vitest';
import { AppError } from '@/web-core';
import { missingReferencePickerDependencies } from '@/platform-components/referencePickerReadError';
import ReferencePicker from '@/platform-components/ReferencePicker.vue';
import { createBusinessDirectoryReferenceProvider } from '../../examples/business-web/src/fixtures/businessDirectoryReference';
import type {
  ReferencePickerCandidate,
  ReferencePickerProvider,
  ReferencePickerTreeNode,
} from '@/platform-components/referencePickerModel';

const records = [
  { id: 'record-1', title: '第一条', projections: { code: 'A-01' } },
  { id: 'record-2', title: '第二条', projections: { code: 'A-02' } },
];

it('restores retained history after cancelling removals before another dropdown selection', async () => {
  const wrapper = mountPicker({
    mode: 'dropdown',
    multiple: true,
    value: ['missing', 'record-1'],
    provider: provider({ resolve: async () => [records[0]!] }),
  });
  await flushPromises();
  wrapper.findComponent({ name: 'UiButton' }).vm.$emit('click');
  await flushPromises();
  wrapper.findComponent({ name: 'ReferenceSelectionPanel' }).vm.$emit('remove', 'missing');
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('cancel');
  await flushPromises();
  wrapper.findComponent({ name: 'UiSelect' }).vm.$emit('update:value', ['missing', 'record-1', 'record-2']);
  expect(wrapper.emitted('update:value')?.at(-1)).toEqual([['missing', 'record-1', 'record-2']]);
  wrapper.unmount();
});

it('reviews all selected values independently of candidate pages and commits removals only on confirmation', async () => {
  const historical = [
    records[0]!,
    { id: 'outside-page', title: '页外人员', subtitle: '研发部' },
    { id: 'missing', title: 'missing', unavailable: true },
  ];
  const wrapper = mountPicker({
    provider: provider({ resolve: vi.fn().mockResolvedValue(historical) }),
    multiple: true,
    value: historical.map((candidate) => candidate.id),
  });
  await flushPromises();
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  expect(input.props('selectionItems')).toEqual([
    { key: 'record-1', label: '第一条' },
    { key: 'outside-page', label: '页外人员 · 研发部' },
    { key: 'missing', label: 'missing（不可用）' },
  ]);
  input.vm.$emit('browse', '');
  await flushPromises();
  let panel = wrapper.findComponent({ name: 'ReferenceSelectionPanel' });
  expect(panel.props('candidates').map((candidate: ReferencePickerCandidate) => candidate.id)).toEqual([
    'record-1',
    'outside-page',
    'missing',
  ]);
  panel.vm.$emit('remove', 'outside-page');
  expect(wrapper.emitted('update:value')).toBeUndefined();
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('cancel');
  input.vm.$emit('browse', '');
  await flushPromises();
  panel = wrapper.findComponent({ name: 'ReferenceSelectionPanel' });
  expect(panel.props('candidates')).toHaveLength(3);
  panel.vm.$emit('remove', 'missing');
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
  expect(wrapper.emitted('update:value')?.at(-1)).toEqual([['record-1', 'outside-page']]);
  wrapper.unmount();
});

it('retains selected IDs when a multi-value search draft is erased and restores the entry after cancellation', async () => {
  const wrapper = mountPicker({ multiple: true, value: ['record-1'] });
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  input.vm.$emit('draft-change', '查找');
  input.vm.$emit('draft-change', '');
  expect(wrapper.emitted('update:value')).toBeUndefined();
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([{ valid: true, status: 'ready' }]);
  input.vm.$emit('draft-change', '查找');
  input.vm.$emit('browse', '查找');
  await flushPromises();
  const version = input.props('selectionVersion');
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('cancel');
  await flushPromises();
  expect(input.props('selectionVersion')).toBeGreaterThan(version);
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([{ valid: true, status: 'ready' }]);
  wrapper.unmount();
});

function provider(overrides: Partial<ReferencePickerProvider> = {}): ReferencePickerProvider {
  return {
    identity: { targetModuleAlias: 'demo.record', source: { kind: 'sourceField', id: 'ownerId' } },
    searchPage: vi.fn().mockResolvedValue({ records, total: 42 }),
    resolve: vi.fn().mockResolvedValue([]),
    ...overrides,
  };
}

function deferred<T>() {
  let resolve!: (value: T | PromiseLike<T>) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise;
    reject = rejectPromise;
  });
  return { promise, resolve, reject };
}

function mountPicker(overrides: Record<string, unknown> = {}) {
  return shallowMount(ReferencePicker, {
    props: { provider: provider(), columns: [{ key: 'code', title: '编码' }], ...overrides },
    global: {
      stubs: {
        UiSelect: {
          name: 'UiSelect',
          props: [
            'value',
            'options',
            'mode',
            'disabled',
            'allowClear',
            'showSearch',
            'filterOption',
            'loading',
          ],
          emits: ['search', 'update:value'],
          template: '<div><slot name="suffixAction" /></div>',
        },
        UiModal: {
          name: 'UiModal',
          props: ['open', 'closable'],
          emits: ['confirm', 'cancel'],
          template: '<section v-if="open"><slot /></section>',
        },
        UiButton: {
          name: 'UiButton',
          emits: ['click'],
          template: '<button @click="$emit(\'click\')"><slot /></button>',
        },
        UiTree: {
          name: 'UiTree',
          props: [
            'nodes',
            'selectedKey',
            'checkable',
            'checkStrictly',
            'checkedKeys',
            'canCheck',
            'emptyDescription',
          ],
          emits: ['select', 'deselect', 'update:checkedKeys', 'check'],
          template: '<div />',
        },
        RecordExplorerPanel: { name: 'RecordExplorerPanel', template: '<section><slot /></section>' },
      },
    },
  });
}

function mountPickerWithInput(overrides: Record<string, unknown> = {}) {
  return mount(ReferencePicker, {
    props: { provider: provider(), columns: [{ key: 'code', title: '编码' }], ...overrides },
    global: {
      stubs: {
        UiSearchInput: {
          name: 'UiSearchInput',
          props: ['value'],
          emits: ['update:value', 'search', 'blur'],
          template: `
            <div>
              <input :value="value" @input="$emit('update:value', $event.target.value)" @blur="$emit('blur', $event)" />
              <button @click="$emit('search', value)">搜索</button>
            </div>
          `,
        },
        UiSelect: { name: 'UiSelect', template: '<div><slot name="suffixAction" /></div>' },
        UiModal: {
          name: 'UiModal',
          props: ['open'],
          emits: ['cancel'],
          template: '<section v-if="open"><slot /></section>',
        },
        UiDataTable: { name: 'UiDataTable', template: '<section />' },
        UiButton: { name: 'UiButton', template: '<button><slot /></button>' },
        UiTree: {
          name: 'UiTree',
          props: [
            'nodes',
            'selectedKey',
            'checkable',
            'checkStrictly',
            'checkedKeys',
            'canCheck',
            'emptyDescription',
          ],
          emits: ['select', 'deselect', 'update:checkedKeys', 'check'],
          template: '<div />',
        },
        RecordExplorerPanel: { name: 'RecordExplorerPanel', template: '<section><slot /></section>' },
      },
    },
  });
}

it('uses source-owned pagination and commits a single ID only after confirmation', async () => {
  const candidateProvider = provider();
  const wrapper = mountPicker({ provider: candidateProvider });
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '第二');
  await flushPromises();

  expect(candidateProvider.searchPage).toHaveBeenCalledWith({
    keyword: '第二',
    pageNum: 1,
    pageSize: 20,
    scope: { selections: [] },
  });
  const table = wrapper.findComponent({ name: 'UiDataTable' });
  expect(table.props('rows')).toEqual([
    { id: 'record-1', title: '第一条', subtitle: undefined, code: 'A-01' },
    { id: 'record-2', title: '第二条', subtitle: undefined, code: 'A-02' },
  ]);
  table.vm.$emit('rowClick', records[1]);
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
  await flushPromises();
  expect(wrapper.emitted('update:value')).toEqual([['record-2']]);
  expect(wrapper.emitted('select')).toEqual([[[records[1]]]]);
});

it('keeps identity fields authoritative when a projection uses a reserved field name', async () => {
  const wrapper = mountPicker({
    provider: provider({
      searchPage: vi.fn().mockResolvedValue({
        records: [{ id: 'record-1', title: '正确标题', projections: { id: 'wrong', title: '错误标题' } }],
        total: 1,
      }),
    }),
  });
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiDataTable' }).props('rows')).toEqual([
    { id: 'record-1', title: '正确标题', subtitle: undefined },
  ]);
});

it('keeps a multiple draft across pages and cancellation never changes external value', async () => {
  const searchPage = vi.fn(async ({ pageNum }: { pageNum: number }) =>
    pageNum === 1 ? { records: [records[0]], total: 40 } : { records: [records[1]], total: 40 },
  );
  const wrapper = mountPicker({ provider: provider({ searchPage }), multiple: true, value: ['record-1'] });
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  let table = wrapper.findComponent({ name: 'UiDataTable' });
  (table.props('selection') as { onChange(ids: string[]): void }).onChange(['record-1']);
  (table.props('pagination') as { onChange(page: number): void }).onChange(2);
  await flushPromises();
  table = wrapper.findComponent({ name: 'UiDataTable' });
  (table.props('selection') as { onChange(ids: string[]): void }).onChange(['record-1', 'record-2']);
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('cancel');
  await flushPromises();
  expect(wrapper.emitted('update:value')).toBeUndefined();
  expect(searchPage).toHaveBeenLastCalledWith({
    keyword: '',
    pageNum: 2,
    pageSize: 20,
    scope: { selections: [] },
  });
});

it('uses a complete authorized tree for an empty dialog and selects a single node without radios', async () => {
  const loadTree = vi.fn().mockResolvedValue([
    {
      record: { id: 'department-root', title: '总部' },
      children: [{ record: { id: 'department-rd', title: '研发部' } }],
    },
  ]);
  const candidateProvider = provider({ loadTree });
  const wrapper = mountPicker({ provider: candidateProvider });

  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();

  const tree = wrapper.findComponent({ name: 'UiTree' });
  expect(loadTree).toHaveBeenCalledWith({ scope: { selections: [] } });
  expect(candidateProvider.searchPage).not.toHaveBeenCalled();
  expect(tree.props('nodes')).toEqual([
    {
      key: 'department-root',
      title: '总部',
      secondary: undefined,
      disabled: undefined,
      isLeaf: false,
      children: [
        {
          key: 'department-rd',
          title: '研发部',
          secondary: undefined,
          disabled: undefined,
          isLeaf: true,
        },
      ],
    },
  ]);
  expect(tree.props('checkable')).toBe(false);
  expect(tree.props('checkStrictly')).toBe(false);

  tree.vm.$emit('select', { key: 'department-rd' });
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');

  expect(wrapper.emitted('update:value')).toEqual([['department-rd']]);
  expect(wrapper.emitted('select')).toEqual([[[{ id: 'department-rd', title: '研发部' }]]]);
});

it('uses checked-key updates as the sole strict-tree draft input and keeps parent and child selections independent', async () => {
  const loadTree = vi.fn().mockResolvedValue([
    {
      record: { id: 'department-root', title: '总部' },
      children: [{ record: { id: 'department-rd', title: '研发部' } }],
    },
  ]);
  const wrapper = mountPicker({ provider: provider({ loadTree }), multiple: true, maxSelection: 2 });

  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  const tree = wrapper.findComponent({ name: 'UiTree' });
  tree.vm.$emit('update:checkedKeys', ['department-root', 'department-rd']);
  tree.vm.$emit('check', { checkedKeys: ['department-root'] });
  await flushPromises();
  expect(tree.props('checkedKeys')).toEqual(['department-root', 'department-rd']);

  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('cancel');
  expect(wrapper.emitted('update:value')).toBeUndefined();
  expect(wrapper.emitted('select')).toBeUndefined();
});

it('switches a tree dialog to paged keyword search without building a local tree from query rows', async () => {
  const loadTree = vi.fn().mockResolvedValue([{ record: { id: 'department-root', title: '总部' } }]);
  const searchPage = vi.fn().mockResolvedValue({ records: [records[1]], total: 1 });
  const wrapper = mountPicker({ provider: provider({ loadTree, searchPage }) });

  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  wrapper.findComponent({ name: 'UiSearchInput' }).vm.$emit('search', '第二');
  await flushPromises();

  expect(searchPage).toHaveBeenCalledWith({
    keyword: '第二',
    pageNum: 1,
    pageSize: 20,
    scope: { selections: [] },
  });
  expect(wrapper.findComponent({ name: 'UiDataTable' }).props('rows')).toEqual([
    { id: 'record-2', title: '第二条', subtitle: undefined, code: 'A-02' },
  ]);
  expect(loadTree).toHaveBeenCalledOnce();
});

it('ignores a stale tree after a dependency reload starts a replacement tree request', async () => {
  const stale = deferred<ReferencePickerTreeNode[]>();
  const replacement = deferred<ReferencePickerTreeNode[]>();
  const loadTree = vi.fn().mockReturnValueOnce(stale.promise).mockReturnValueOnce(replacement.promise);
  const wrapper = mountPicker({ provider: provider({ loadTree }), reloadKey: 'class-1' });

  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  await wrapper.setProps({ reloadKey: 'class-2' });
  await flushPromises();

  stale.resolve([{ record: { id: 'stale-department', title: '旧部门' } }]);
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiTree' }).exists()).toBe(false);
  expect(wrapper.get('[role=status]').text()).toBeTruthy();

  replacement.resolve([{ record: { id: 'current-department', title: '新部门' } }]);
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiTree' }).props('nodes')).toEqual([
    {
      key: 'current-department',
      title: '新部门',
      secondary: undefined,
      disabled: undefined,
      isLeaf: true,
    },
  ]);
});

it('invalidates pending tree and historical resolution work on unmount', async () => {
  const tree = deferred<ReferencePickerTreeNode[]>();
  const resolution = deferred<ReferencePickerCandidate[]>();
  const wrapper = mountPicker({
    value: 'department-rd',
    provider: provider({
      loadTree: vi.fn().mockReturnValue(tree.promise),
      resolve: vi.fn().mockReturnValue(resolution.promise),
    }),
  });
  await flushPromises();
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  wrapper.unmount();
  tree.resolve([{ record: { id: 'department-rd', title: '研发部' } }]);
  resolution.resolve([{ id: 'department-rd', title: '研发部' }]);
  await flushPromises();

  expect(wrapper.emitted('selection-resolved')).toBeUndefined();
});

it('keeps an initially persisted ID neutral until deferred resolution succeeds', async () => {
  const resolution = deferred<ReferencePickerCandidate[]>();
  const resolve = vi.fn().mockReturnValue(resolution.promise);
  const wrapper = mountPicker({ value: 'gone', provider: provider({ resolve }) });
  await flushPromises();
  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('gone');
  expect(wrapper.findComponent({ name: 'UiError' }).exists()).toBe(false);

  resolution.resolve([{ id: 'gone', title: '已解析记录' }]);
  await flushPromises();
  expect(wrapper.emitted('selection-resolved')).toEqual([[[{ id: 'gone', title: '已解析记录' }]]]);
  expect(wrapper.emitted('select')).toBeUndefined();
  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('已解析记录');
});

it('drops dependent navigation filters while preserving the multiple selection draft', async () => {
  const candidateProvider = provider({
    searchPage: vi.fn().mockResolvedValue({
      records,
      total: 2,
      navigation: [
        { id: 'region', title: '区域', items: [{ id: 'east', title: '华东' }] },
        { id: 'site', title: '站点', dependsOn: ['region'], items: [{ id: 'sh', title: '上海' }] },
      ],
    }),
  });
  const wrapper = mountPicker({ provider: candidateProvider, multiple: true });
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  wrapper.findComponent({ name: 'UiDataTable' }).props('selection').onChange(['record-1']);
  const trees = wrapper.findAllComponents({ name: 'UiTree' });
  trees[0]!.vm.$emit('select', { key: 'east' });
  await flushPromises();
  wrapper.findAllComponents({ name: 'UiTree' })[1]!.vm.$emit('select', { key: 'sh' });
  await flushPromises();
  wrapper.findAllComponents({ name: 'UiTree' })[0]!.vm.$emit('select', { key: 'east' });
  await flushPromises();
  expect(candidateProvider.searchPage).toHaveBeenLastCalledWith({
    keyword: '',
    pageNum: 1,
    pageSize: 20,
    scope: { selections: [{ axisId: 'region', itemId: 'east' }] },
  });
  expect(wrapper.findComponent({ name: 'UiDataTable' }).props('selection').selectedRowKeys).toEqual([
    'record-1',
  ]);
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
  expect(wrapper.emitted('update:value')).toEqual([[['record-1']]]);
});

it('allows replacing a single selected value when maxSelection is one', async () => {
  const wrapper = mountPicker({ value: 'record-1', maxSelection: 1 });
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  wrapper.findComponent({ name: 'UiDataTable' }).vm.$emit('rowDblclick', records[1]);
  expect(wrapper.emitted('update:value')).toEqual([['record-2']]);
});

it('isolates late pages when reloadKey changes and exposes full pagination from a dropdown', async () => {
  let finishOld: ((page: { records: typeof records; total: number }) => void) | undefined;
  const searchPage = vi
    .fn()
    .mockImplementationOnce(
      () =>
        new Promise<{ records: typeof records; total: number }>((resolve) => {
          finishOld = resolve;
        }),
    )
    .mockResolvedValue({ records: [records[1]], total: 40 });
  const wrapper = mountPicker({ provider: provider({ searchPage }), reloadKey: 'a', mode: 'dropdown' });
  wrapper.findComponent({ name: 'UiSelect' }).vm.$emit('search', '旧请求');
  await flushPromises();
  await wrapper.setProps({ reloadKey: 'b' });
  await flushPromises();
  finishOld!({ records, total: 2 });
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiSelect' }).props('options')).toEqual([
    { value: 'record-2', label: '第二条', disabled: false },
  ]);
  await wrapper.find('button').trigger('click');
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiModal' }).props('open')).toBe(true);
});

it('loads a dropdown on mount and resets its remembered projection when source identity changes', async () => {
  const candidateProvider = reactive(
    provider({
      searchPage: vi
        .fn()
        .mockResolvedValueOnce({ records: [records[0]], total: 1 })
        .mockResolvedValueOnce({ records: [records[1]], total: 1 }),
    }),
  );
  const wrapper = mountPicker({ provider: candidateProvider, mode: 'dropdown' });
  await flushPromises();
  expect(candidateProvider.searchPage).toHaveBeenCalledTimes(1);
  candidateProvider.identity.source.id = 'changed-source';
  await flushPromises();
  expect(candidateProvider.searchPage).toHaveBeenCalledTimes(2);
  expect(wrapper.findComponent({ name: 'UiSelect' }).props('options')).toEqual([
    { value: 'record-2', label: '第二条', disabled: false },
  ]);
});

it('keeps a resolver-authorized selected label in dropdown options when it is outside the current page', async () => {
  const wrapper = mountPicker({
    value: 'record-1',
    mode: 'dropdown',
    provider: provider({
      resolve: vi.fn().mockResolvedValue([records[0]]),
      searchPage: vi.fn().mockResolvedValue({ records: [records[1]], total: 40 }),
    }),
  });
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiSelect' }).props('options')).toEqual([
    { value: 'record-2', label: '第二条', disabled: false },
    { value: 'record-1', label: '第一条', disabled: false },
  ]);
});

it('keeps a rejected historical resolution neutral even when a page later contains its ID', async () => {
  const resolution = deferred<ReferencePickerCandidate[]>();
  const wrapper = mountPicker({
    value: 'record-1',
    mode: 'dropdown',
    provider: provider({
      resolve: vi.fn().mockReturnValue(resolution.promise),
      searchPage: vi.fn().mockResolvedValue({ records: [records[0]], total: 1 }),
    }),
  });
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiSelect' }).props('options')).toEqual([
    { value: 'record-1', label: 'record-1', disabled: true },
  ]);

  resolution.reject(new Error('历史投影不可读'));
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiSelect' }).props('options')).toEqual([
    { value: 'record-1', label: 'record-1', disabled: true },
  ]);
  expect(wrapper.findComponent({ name: 'UiError' }).props('message')).toBe('历史投影不可读');
  expect(wrapper.text()).toContain('重试');
  wrapper.findComponent({ name: 'UiSelect' }).vm.$emit('update:value', 'new-unresolved-id');
  await flushPromises();
  expect(wrapper.emitted('update:value')).toBeUndefined();
});

it('does not offer a local retry for an explicit permission denial', async () => {
  const wrapper = mountPicker({
    value: 'record-1',
    provider: provider({
      resolve: vi.fn().mockRejectedValue(new AppError('无权读取历史引用', { status: 403 })),
    }),
  });
  await flushPromises();

  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('record-1');
  expect(wrapper.findComponent({ name: 'UiError' }).props('message')).toBe('无权读取历史引用');
  expect(wrapper.text()).not.toContain('重试');
});

it('keeps the ID while asking the user to complete a declared dependency', async () => {
  const wrapper = mountPicker({
    value: 'record-1',
    provider: provider({
      resolve: vi.fn().mockRejectedValue(missingReferencePickerDependencies(['classId'])),
    }),
  });
  await flushPromises();

  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('record-1');
  expect(wrapper.findComponent({ name: 'UiError' }).props('message')).toBe('请先补齐引用所需的依赖字段');
  expect(wrapper.text()).not.toContain('重试');
});

it('does not turn a 401 into picker-local feedback', async () => {
  const wrapper = mountPicker({
    value: 'record-1',
    provider: provider({ resolve: vi.fn().mockRejectedValue(new AppError('登录已失效', { status: 401 })) }),
  });
  await flushPromises();

  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('record-1');
  expect(wrapper.findComponent({ name: 'UiError' }).exists()).toBe(false);
});

it('keeps a failed 401 candidate page non-committable without showing local feedback', async () => {
  const wrapper = mountPicker({
    value: 'record-1',
    provider: provider({
      searchPage: vi.fn().mockRejectedValue(new AppError('登录已失效', { status: 401 })),
    }),
  });
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();

  expect(wrapper.findComponent({ name: 'UiError' }).exists()).toBe(false);
  expect((wrapper.vm as unknown as { canCommit: () => boolean }).canCommit()).toBe(false);
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
  expect(wrapper.emitted('update:value')).toBeUndefined();
});

it('marks an ID unavailable only when a successful resolver response omits it', async () => {
  const resolution = deferred<ReferencePickerCandidate[]>();
  const wrapper = mountPicker({
    value: 'missing',
    mode: 'dropdown',
    provider: provider({
      resolve: vi.fn().mockReturnValue(resolution.promise),
      searchPage: vi.fn().mockResolvedValue({ records: [], total: 0 }),
    }),
  });
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiSelect' }).props('options')).toEqual([
    { value: 'missing', label: 'missing', disabled: true },
  ]);

  resolution.resolve([]);
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiSelect' }).props('options')).toEqual([
    { value: 'missing', label: 'missing（不可用）', disabled: true },
  ]);
  expect(wrapper.emitted('selection-resolved')).toEqual([
    [[{ id: 'missing', title: 'missing', unavailable: true }]],
  ]);
});

it('clears a prior source title while the replacement source resolves', async () => {
  const replacement = deferred<ReferencePickerCandidate[]>();
  const candidateProvider = reactive(
    provider({
      resolve: vi
        .fn()
        .mockResolvedValueOnce([{ id: 'record-1', title: '旧来源标题' }])
        .mockReturnValueOnce(replacement.promise),
    }),
  );
  const wrapper = mountPicker({ value: 'record-1', provider: candidateProvider });
  await flushPromises();
  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('旧来源标题');

  candidateProvider.identity.source.id = 'changed-source';
  await flushPromises();
  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('record-1');

  replacement.resolve([{ id: 'record-1', title: '新来源标题' }]);
  await flushPromises();
  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('新来源标题');
});

it('ignores a stale deferred resolver after a source switch', async () => {
  const staleResolution = deferred<ReferencePickerCandidate[]>();
  const replacement = deferred<ReferencePickerCandidate[]>();
  const candidateProvider = reactive(
    provider({
      resolve: vi.fn().mockReturnValueOnce(staleResolution.promise).mockReturnValueOnce(replacement.promise),
    }),
  );
  const wrapper = mountPicker({ value: 'record-1', provider: candidateProvider });
  await flushPromises();
  candidateProvider.identity.source.id = 'changed-source';
  await flushPromises();

  staleResolution.resolve([{ id: 'record-1', title: '过期来源标题' }]);
  await flushPromises();
  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('record-1');

  replacement.resolve([{ id: 'record-1', title: '当前来源标题' }]);
  await flushPromises();
  expect(wrapper.findComponent({ name: 'ObjectPickerInput' }).props('value')).toBe('当前来源标题');
});

it('allows cancelling a loading dialog and ignores its late candidate page', async () => {
  let finish: ((page: { records: typeof records; total: number }) => void) | undefined;
  const wrapper = mountPicker({
    provider: provider({
      searchPage: vi.fn().mockImplementation(
        () =>
          new Promise<{ records: typeof records; total: number }>((resolve) => {
            finish = resolve;
          }),
      ),
    }),
  });
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  const modal = wrapper.findComponent({ name: 'UiModal' });
  expect(modal.props('closable')).toBe(true);
  modal.vm.$emit('cancel');
  finish!({ records, total: 2 });
  await flushPromises();
  expect(modal.props('open')).toBe(false);
  expect((wrapper.vm as unknown as { page: { records: unknown[] } }).page.records).toEqual([]);
});

it('clears a prior page before a failed scoped search so stale candidates cannot be committed', async () => {
  const searchPage = vi
    .fn()
    .mockResolvedValueOnce({ records: [records[0]], total: 1 })
    .mockRejectedValueOnce(new Error('新范围不可读取'));
  const wrapper = mountPicker({ provider: provider({ searchPage }) });
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', 'first');
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiDataTable' }).props('rows')).toHaveLength(1);
  wrapper.findComponent({ name: 'UiSearchInput' }).vm.$emit('search', 'second');
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiDataTable' }).exists()).toBe(false);
  expect(wrapper.find('.reference-picker-error').exists()).toBe(true);
  expect((wrapper.vm as unknown as { canCommit: () => boolean }).canCommit()).toBe(false);
  expect(wrapper.emitted('update:value')).toBeUndefined();
});

it('resets an open draft to external IDs on reload and applies max selection to existing dropdown values', async () => {
  const candidateProvider = provider({
    resolve: vi.fn().mockResolvedValue([records[0], { id: 'history-2', title: '历史二' }]),
    searchPage: vi.fn().mockResolvedValue({ records: [records[1]], total: 1 }),
  });
  const wrapper = mountPicker({
    provider: candidateProvider,
    mode: 'dropdown',
    multiple: true,
    maxSelection: 2,
    value: ['record-1', 'history-2'],
    reloadKey: 'before',
  });
  await flushPromises();
  wrapper.findComponent({ name: 'UiSelect' }).vm.$emit('update:value', ['record-1', 'history-2', 'record-2']);
  await flushPromises();
  expect(wrapper.emitted('update:value')).toEqual([[['record-1', 'history-2']]]);
  await wrapper.setProps({ reloadKey: 'after' });
  await flushPromises();
  expect((wrapper.vm as unknown as { draftIds: string[] }).draftIds).toEqual(['record-1', 'history-2']);
});

it('permits removing a persisted multiple value while requiring a current candidate for additions', async () => {
  const wrapper = mountPicker({
    provider: provider({
      resolve: vi.fn().mockResolvedValue([records[0], { id: 'history-2', title: '历史二' }]),
      searchPage: vi.fn().mockResolvedValue({ records: [records[1]], total: 1 }),
    }),
    mode: 'dropdown',
    multiple: true,
    value: ['record-1', 'history-2'],
  });
  await flushPromises();
  wrapper.findComponent({ name: 'UiSelect' }).vm.$emit('update:value', ['record-1', 'record-2']);
  await flushPromises();
  expect(wrapper.emitted('update:value')).toEqual([[['record-1', 'record-2']]]);
  wrapper.findComponent({ name: 'UiSelect' }).vm.$emit('update:value', ['missing']);
  await flushPromises();
  expect(wrapper.emitted('update:value')).toEqual([[['record-1', 'record-2']]]);
});

it('refreshes the compact display when confirming the existing reference again', async () => {
  const wrapper = mountPicker({
    value: 'record-1',
    provider: provider({ resolve: vi.fn().mockResolvedValue([records[0]]) }),
  });
  await flushPromises();
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  const version = input.props('selectionVersion');
  input.vm.$emit('browse', '');
  await flushPromises();
  wrapper.findComponent({ name: 'UiDataTable' }).vm.$emit('rowClick', records[0]);
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
  await flushPromises();
  expect(wrapper.emitted('update:value')).toEqual([['record-1']]);
  expect(input.props('selectionVersion')).toBe(version + 1);
  expect(input.props('value')).toBe('第一条');
});

it('completes one available blurred draft through the standard selection commit', async () => {
  const candidateProvider = provider({
    searchPage: vi.fn().mockResolvedValue({ records: [records[0]], total: 1 }),
    resolve: vi.fn().mockResolvedValue([records[0]]),
  });
  const wrapper = mountPicker({ provider: candidateProvider });
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });

  input.vm.$emit('draft-change', '第一');
  input.vm.$emit('blur', '第一');
  await flushPromises();

  expect(candidateProvider.searchPage).toHaveBeenCalledWith({
    keyword: '第一',
    pageNum: 1,
    pageSize: 20,
    scope: { selections: [] },
  });
  expect(wrapper.emitted('update:value')).toEqual([['record-1']]);
  expect(wrapper.emitted('select')).toEqual([[[records[0]]]]);
  expect(input.props('selectionVersion')).toBe(1);
});

it('restores the compact display when blurred completion resolves to the same ID', async () => {
  const candidateProvider = provider({
    searchPage: vi.fn().mockResolvedValue({ records: [records[0]], total: 1 }),
    resolve: vi.fn().mockResolvedValue([records[0]]),
  });
  const wrapper = mountPicker({ provider: candidateProvider, value: 'record-1' });
  await flushPromises();
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  const previousVersion = input.props('selectionVersion');
  input.vm.$emit('draft-change', 'A-01');
  input.vm.$emit('blur', 'A-01');
  await flushPromises();

  expect(wrapper.emitted('update:value')).toEqual([['record-1']]);
  expect(wrapper.emitted('select')).toEqual([[[records[0]]]]);
  expect(input.props('selectionVersion')).toBe(previousVersion + 1);
  expect(input.props('value')).toBe('第一条');
});

it('opens the queried page for multiple results and never replaces an existing multiple value', async () => {
  const candidateProvider = provider({
    searchPage: vi.fn().mockResolvedValue({ records: [records[1]], total: 2 }),
    resolve: vi.fn().mockResolvedValue([records[0]]),
  });
  const wrapper = mountPicker({ provider: candidateProvider, multiple: true, value: ['record-1'] });
  await flushPromises();
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  input.vm.$emit('draft-change', '第二');
  input.vm.$emit('blur', '第二');
  await flushPromises();

  expect(candidateProvider.searchPage).toHaveBeenCalledTimes(1);
  expect(wrapper.findComponent({ name: 'UiModal' }).props('open')).toBe(true);
  expect(wrapper.findComponent({ name: 'UiDataTable' }).props('rows')).toEqual([
    { id: 'record-2', title: '第二条', subtitle: undefined, code: 'A-02' },
  ]);
  expect(wrapper.emitted('update:value')).toBeUndefined();
});

it('marks a zero-result draft without extra message and clears the mark on editing', async () => {
  const candidateProvider = provider({ searchPage: vi.fn().mockResolvedValue({ records: [], total: 0 }) });
  const wrapper = mountPicker({ provider: candidateProvider });
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  input.vm.$emit('draft-change', '不存在');
  input.vm.$emit('blur', '不存在');
  await flushPromises();

  expect(input.props('unmatched')).toBe(true);
  expect(wrapper.text()).not.toContain('未找到匹配的可选记录');
  input.vm.$emit('draft-change', '新输入');
  await flushPromises();
  expect(input.props('unmatched')).toBe(false);
  expect(wrapper.findComponent({ name: 'UiModal' }).props('open')).toBe(false);
  expect(wrapper.emitted('update:value')).toBeUndefined();
});

it('keeps the unmatched warning on an actual compact input after cancelling browse', async () => {
  const candidateProvider = provider({ searchPage: vi.fn().mockResolvedValue({ records: [], total: 0 }) });
  const wrapper = mountPickerWithInput({ provider: candidateProvider });
  try {
    const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
    await wrapper.get('input').setValue('不存在');
    await wrapper.get('input').trigger('blur', { relatedTarget: document.body });
    await flushPromises();

    expect(input.props('unmatched')).toBe(true);
    input.vm.$emit('browse', '不存在');
    await flushPromises();
    wrapper.findComponent({ name: 'UiModal' }).vm.$emit('cancel');
    await flushPromises();

    expect(input.props('unmatched')).toBe(true);
    expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([
      { valid: false, status: 'unmatched', message: '未找到可选择的记录' },
    ]);
  } finally {
    wrapper.unmount();
  }
});

it('retries a failed blurred completion with its original keyword', async () => {
  const candidateProvider = provider({
    searchPage: vi
      .fn()
      .mockRejectedValueOnce(new Error('候选暂时不可读'))
      .mockResolvedValueOnce({ records: [records[0]], total: 1 }),
  });
  const wrapper = mountPicker({ provider: candidateProvider });
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  input.vm.$emit('draft-change', '第一');
  input.vm.$emit('blur', '第一');
  await flushPromises();
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([
    { valid: false, status: 'error', message: '候选暂时不可读' },
  ]);
  await wrapper.find('.reference-picker-error button').trigger('click');
  await flushPromises();

  expect(candidateProvider.searchPage).toHaveBeenNthCalledWith(2, {
    keyword: '第一',
    pageNum: 1,
    pageSize: 20,
    scope: { selections: [] },
  });
  expect(wrapper.emitted('update:value')).toEqual([['record-1']]);
});

it.each([{ disabled: true }, { unavailable: true }])(
  'does not auto-complete a disabled or unavailable singleton %#',
  async (candidateState) => {
    const candidateProvider = provider({
      searchPage: vi.fn().mockResolvedValue({
        records: [{ ...records[0], ...candidateState }],
        total: 1,
      }),
    });
    const wrapper = mountPicker({ provider: candidateProvider });
    const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
    input.vm.$emit('draft-change', '第一');
    input.vm.$emit('blur', '第一');
    await flushPromises();

    expect(wrapper.emitted('update:value')).toBeUndefined();
    expect(wrapper.findComponent({ name: 'UiModal' }).props('open')).toBe(false);
    expect(input.props('unmatched')).toBe(true);
  },
);

it('ignores a stale blurred completion after another draft is entered', async () => {
  const oldPage = deferred<{ records: typeof records; total: number }>();
  const candidateProvider = provider({
    searchPage: vi
      .fn()
      .mockReturnValueOnce(oldPage.promise)
      .mockResolvedValueOnce({ records: [records[1]], total: 1 }),
  });
  const wrapper = mountPicker({ provider: candidateProvider });
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  input.vm.$emit('draft-change', '旧');
  input.vm.$emit('blur', '旧');
  await flushPromises();
  input.vm.$emit('draft-change', '新');
  input.vm.$emit('blur', '新');
  await flushPromises();
  oldPage.resolve({ records: [records[0]], total: 1 });
  await flushPromises();

  expect(wrapper.emitted('update:value')).toEqual([['record-2']]);
  expect(wrapper.emitted('select')).toEqual([[[records[1]]]]);
});

it('invalidates a pending blurred completion when its provider changes or unmounts', async () => {
  const pending = deferred<{ records: typeof records; total: number }>();
  const candidateProvider = provider({ searchPage: vi.fn().mockReturnValue(pending.promise) });
  const wrapper = mountPicker({ provider: candidateProvider });
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  input.vm.$emit('draft-change', '旧');
  input.vm.$emit('blur', '旧');
  await flushPromises();
  await wrapper.setProps({ provider: provider() });
  wrapper.unmount();
  pending.resolve({ records: [records[0]], total: 1 });
  await flushPromises();

  expect(wrapper.emitted('update:value')).toBeUndefined();
});

it('synchronously marks a retained ID invalid while its display draft is unconfirmed', async () => {
  const completion = deferred<{ records: typeof records; total: number }>();
  const wrapper = mountPicker({
    value: 'record-1',
    provider: provider({
      resolve: vi.fn().mockResolvedValue([records[0]]),
      searchPage: vi.fn().mockReturnValue(completion.promise),
    }),
  });
  await flushPromises();
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });

  input.vm.$emit('draft-change', '未确认草稿');
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([
    { valid: false, status: 'editing', message: '请完成引用选择' },
  ]);
  expect(wrapper.emitted('update:value')).toBeUndefined();

  input.vm.$emit('blur', '未确认草稿');
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([
    { valid: false, status: 'resolving', message: '正在确认引用选择' },
  ]);
  completion.resolve({ records: [], total: 0 });
  await flushPromises();
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([
    { valid: false, status: 'unmatched', message: '未找到可选择的记录' },
  ]);
});

it('clears an ID only once when deleting its compact display and keeps a forbidden blank invalid', () => {
  const clearable = mountPicker({ value: 'record-1' });
  const clearableInput = clearable.findComponent({ name: 'ObjectPickerInput' });
  clearableInput.vm.$emit('draft-change', '');
  clearableInput.vm.$emit('clear');
  expect(clearable.emitted('update:value')).toEqual([[undefined]]);
  expect(clearable.emitted('select')).toEqual([[[]]]);
  expect(clearable.emitted('validity-change')?.at(-1)).toEqual([{ valid: true, status: 'ready' }]);

  const protectedPicker = mountPicker({ value: 'record-1', allowClear: false });
  protectedPicker.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('draft-change', '');
  expect(protectedPicker.emitted('update:value')).toBeUndefined();
  expect(protectedPicker.emitted('validity-change')?.at(-1)).toEqual([
    { valid: false, status: 'editing', message: '请完成引用选择' },
  ]);
});

it('restores matching text as ready and does not let dialog cancellation validate another draft', async () => {
  const candidateProvider = provider({
    resolve: vi.fn().mockResolvedValue([records[0]]),
    searchPage: vi.fn().mockResolvedValue({ records, total: 2 }),
  });
  const wrapper = mountPicker({ value: 'record-1', provider: candidateProvider });
  await flushPromises();
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  input.vm.$emit('draft-change', '第一条');
  input.vm.$emit('blur', '第一条');
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([{ valid: true, status: 'ready' }]);

  input.vm.$emit('draft-change', '待确认');
  input.vm.$emit('browse', '待确认');
  await flushPromises();
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('cancel');
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([
    { valid: false, status: 'editing', message: '请完成引用选择' },
  ]);
});

it('keeps matching selected text ready through the actual compact input update and blur', async () => {
  const wrapper = mountPickerWithInput({
    value: 'record-1',
    provider: provider({ resolve: vi.fn().mockResolvedValue([records[0]]) }),
  });
  try {
    await flushPromises();
    const validityEventsBeforeEdit = wrapper.emitted('validity-change')?.length;
    await wrapper.get('input').setValue('第一条');
    await wrapper.get('input').trigger('blur', { relatedTarget: document.body });
    expect(wrapper.emitted('validity-change')).toHaveLength(validityEventsBeforeEdit ?? 0);
    expect(wrapper.emitted('update:value')).toBeUndefined();
  } finally {
    wrapper.unmount();
  }
});

it('preserves an unresolved draft when the parent re-emits the same ID array', async () => {
  const wrapper = mountPicker({ multiple: true, value: ['record-1'] });
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  input.vm.$emit('draft-change', '待确认');
  await wrapper.setProps({ value: ['record-1'] });
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([
    { valid: false, status: 'editing', message: '请完成引用选择' },
  ]);
});

it('returns an invalidated completion to editing when its provider resets', async () => {
  const pending = deferred<{ records: typeof records; total: number }>();
  const wrapper = mountPicker({
    provider: provider({ searchPage: vi.fn().mockReturnValue(pending.promise) }),
  });
  const input = wrapper.findComponent({ name: 'ObjectPickerInput' });
  input.vm.$emit('draft-change', '待确认');
  input.vm.$emit('blur', '待确认');
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([
    { valid: false, status: 'resolving', message: '正在确认引用选择' },
  ]);
  await wrapper.setProps({ provider: provider() });
  expect(wrapper.emitted('validity-change')?.at(-1)).toEqual([
    { valid: false, status: 'editing', message: '请完成引用选择' },
  ]);
});

it('keeps results in provider order while replacing selected entries with authorized labels', async () => {
  const wrapper = mountPicker({
    mode: 'dropdown',
    multiple: true,
    value: ['outside', 'record-1'],
    provider: provider({
      resolve: async () => [
        { id: 'record-1', title: '已解析' },
        { id: 'outside', title: '其他页' },
      ],
      searchPage: async () => ({ records, total: 2 }),
    }),
  });
  await flushPromises();
  const field = wrapper.getComponent({ name: 'UiSelect' });
  expect(field.props('options')).toEqual([
    { value: 'record-1', label: '已解析', disabled: false },
    { value: 'record-2', label: '第二条', disabled: false },
    { value: 'outside', label: '其他页', disabled: false },
  ]);
  await wrapper.setProps({ value: ['record-2'] });
  await flushPromises();
  expect(field.props('options')).toEqual([
    { value: 'record-1', label: '第一条', disabled: false },
    { value: 'record-2', label: 'record-2（不可用）', disabled: true },
  ]);
  wrapper.unmount();
});

it('shows belonging context for same-title candidates in dropdowns and the detailed table', async () => {
  const candidates = [
    { id: 'south', title: '客户', subtitle: '南店' },
    { id: 'north', title: '客户', subtitle: '北店' },
  ];
  const wrapper = mountPicker({
    value: 'north',
    mode: 'dropdown',
    provider: provider({
      resolve: vi.fn().mockResolvedValue([candidates[1]]),
      searchPage: vi.fn().mockResolvedValue({ records: candidates, total: 2 }),
    }),
  });
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiSelect' }).props('options')).toEqual([
    { value: 'south', label: '客户 · 南店', disabled: false },
    { value: 'north', label: '客户 · 北店', disabled: false },
  ]);
  await wrapper.find('button').trigger('click');
  await flushPromises();
  expect(wrapper.findComponent({ name: 'UiDataTable' }).props('columns')).toContainEqual({
    key: 'subtitle',
    title: '说明',
  });
});

it('reprojects configuration tree labels and selected names without duplicating context or rereading candidates', async () => {
  const language = createLanguageContext({ languageTag: 'en' });
  language.registerResources('en', { 'test.reference.config': 'Configuration' });
  const candidate = {
    id: 'config',
    title: '配置',
    subtitle: 'Public context',
    titleText: createCodeTextPresentation('test.reference.config', '配置', language),
  };
  const source = provider({
    resolve: vi.fn().mockResolvedValue([candidate]),
    loadTree: vi.fn().mockResolvedValue([{ record: candidate }]),
  });
  const wrapper = shallowMount(
    defineComponent({
      setup() {
        provideLanguageContext(language);
        return () => h(ReferencePicker, { value: 'config', provider: source });
      },
    }),
    {
      global: { stubs: { ReferencePicker: false, UiModal: { template: '<section><slot /></section>' } } },
    },
  );
  try {
    await flushPromises();
    const picker = wrapper.findComponent(ReferencePicker);
    const input = picker.findComponent({ name: 'ObjectPickerInput' });
    expect(input.props('value')).toBe('Configuration · Public context');
    input.vm.$emit('browse', '');
    await flushPromises();
    const tree = picker.findComponent({ name: 'UiTree' });
    expect(tree.props('nodes')[0]).toMatchObject({
      key: 'config',
      title: 'Configuration',
      secondary: 'Public context',
    });
    const reads = vi.mocked(source.resolve).mock.calls.length;
    const treeReads = vi.mocked(source.loadTree!).mock.calls.length;
    language.setLanguage('zh-CN');
    await flushPromises();
    expect(input.props('value')).toBe('配置 · Public context');
    expect(tree.props('nodes')[0]).toMatchObject({
      key: 'config',
      title: '配置',
      secondary: 'Public context',
    });
    expect(source.resolve).toHaveBeenCalledTimes(reads);
    expect(source.loadTree).toHaveBeenCalledTimes(treeReads);
    expect(picker.emitted('update:value')).toBeUndefined();
    expect(candidate.title).toBe('配置');
  } finally {
    wrapper.unmount();
  }
});

it('changes business reading labels in an open picker while preserving search, selected ID and draft patches', async () => {
  const language = createLanguageContext({ languageTag: 'en' });
  const content = businessContentLanguageContext(language);
  const candidate = {
    id: 'a',
    title: '设备',
    subtitle: '分类',
    titleContent: { originalText: '设备', readings: { en: 'Equipment', de: 'Gerät' } },
    subtitleContent: { originalText: '分类', readings: { en: 'Category', de: 'Kategorie' } },
    affectPatch: { titleSnapshot: '设备' },
  };
  const source = provider({
    resolve: vi.fn().mockResolvedValue([candidate]),
    searchPage: vi.fn().mockResolvedValue({ records: [candidate], total: 1 }),
  });
  const wrapper = shallowMount(
    defineComponent({
      setup() {
        provideLanguageContext(language);
        return () => h(ReferencePicker, { value: 'a', provider: source });
      },
    }),
    { global: { stubs: { ReferencePicker: false, UiModal: { template: '<section><slot /></section>' } } } },
  );
  try {
    await flushPromises();
    const picker = wrapper.findComponent(ReferencePicker);
    const input = picker.findComponent({ name: 'ObjectPickerInput' });
    expect(input.props('value')).toBe('Equipment · Category');
    input.vm.$emit('browse', 'Equipment');
    await flushPromises();
    const search = picker.findComponent({ name: 'UiSearchInput' });
    search.vm.$emit('update:value', '未提交搜索');
    await flushPromises();
    const reads = vi.mocked(source.searchPage).mock.calls.length;
    content.setLanguage('de');
    await flushPromises();
    expect(search.props('value')).toBe('未提交搜索');
    expect(input.props('value')).toBe('Gerät · Kategorie');
    expect(source.searchPage).toHaveBeenCalledTimes(reads);
    expect(source.resolve).toHaveBeenCalledTimes(1);
    expect(picker.emitted('update:value')).toBeUndefined();
    expect(language.languageTag.value).toBe('en');
    expect(candidate.affectPatch).toEqual({ titleSnapshot: '设备' });
    expect(candidate.title).toBe('设备');
  } finally {
    wrapper.unmount();
  }
});

it('supports cross-directory pagination while resolving unsearched, hidden and invalid historical IDs separately', async () => {
  const source = createBusinessDirectoryReferenceProvider('all');
  const searchPage = vi.fn(source.searchPage);
  const resolve = vi.fn(source.resolve);
  const initial = ['west-24', 'retired-service', 'hidden-service', 'deleted-service'];
  const wrapper = mountPicker({
    provider: { ...source, searchPage, resolve },
    multiple: true,
    pageSize: 10,
    value: initial,
  });
  await flushPromises();
  expect(searchPage).not.toHaveBeenCalled();
  expect(resolve).toHaveBeenCalledWith(initial);
  expect(wrapper.emitted('select')).toBeUndefined();
  expect(wrapper.emitted('selection-resolved')?.at(-1)?.[0]).toEqual([
    expect.objectContaining({ id: 'west-24', title: '西部服务 24' }),
    expect.objectContaining({ id: 'retired-service', disabled: true }),
    { id: 'hidden-service', title: 'hidden-service', unavailable: true },
    { id: 'deleted-service', title: 'deleted-service', unavailable: true },
  ]);
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  wrapper.findAllComponents({ name: 'UiTree' })[0]!.vm.$emit('select', { key: 'east' });
  await flushPromises();
  let table = wrapper.findComponent({ name: 'UiDataTable' });
  expect(table.props('pagination').total).toBe(24);
  table.props('pagination').onChange(2);
  await flushPromises();
  table = wrapper.findComponent({ name: 'UiDataTable' });
  expect(table.props('rows')[0].id).toBe('east-11');
  table.props('selection').onChange([...initial, 'east-11']);
  wrapper.findAllComponents({ name: 'UiTree' })[0]!.vm.$emit('select', { key: 'west' });
  await flushPromises();
  table = wrapper.findComponent({ name: 'UiDataTable' });
  expect(table.props('pagination').current).toBe(1);
  expect(table.props('rows')[0].id).toBe('west-1');
  table.props('selection').onChange([...table.props('selection').selectedRowKeys, 'west-1']);
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
  expect(wrapper.emitted('update:value')).toEqual([[[...initial, 'east-11', 'west-1']]]);
  expect((wrapper.emitted('select')?.[0]?.[0] as ReferencePickerCandidate[]).map(({ id }) => id)).toEqual([
    ...initial,
    'east-11',
    'west-1',
  ]);
});

it('retains history for display but rejects removed disabled and unavailable IDs when selected again', async () => {
  const wrapper = mountPicker({
    provider: createBusinessDirectoryReferenceProvider('all'),
    multiple: true,
    value: ['retired-service', 'hidden-service'],
  });
  await flushPromises();
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  const table = wrapper.findComponent({ name: 'UiDataTable' });
  expect(table.props('selection').selectedRowKeys).toEqual(['retired-service', 'hidden-service']);
  table.props('selection').onChange(['east-1']);
  await flushPromises();
  expect(table.props('selection').disabledOf({ id: 'retired-service' })).toBe(true);
  expect(table.props('selection').disabledOf({ id: 'hidden-service' })).toBe(true);
  table.props('selection').onChange(['east-1', 'retired-service', 'hidden-service']);
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
  expect(wrapper.emitted('update:value')).toEqual([[['east-1']]]);
});

it('isolates historical titles, candidates and late responses when a retained provider changes authorization scope', async () => {
  const oldPage = deferred<{ records: ReferencePickerCandidate[]; total: number }>();
  const oldResolution = deferred<ReferencePickerCandidate[]>();
  const currentSource = createBusinessDirectoryReferenceProvider('east');
  const source = reactive(
    provider({
      identity: { ...currentSource.identity, authorizationScope: 'all' },
      searchPage: vi.fn().mockReturnValueOnce(oldPage.promise).mockImplementation(currentSource.searchPage),
      resolve: vi.fn().mockReturnValueOnce(oldResolution.promise).mockImplementation(currentSource.resolve),
    }),
  );
  const wrapper = mountPicker({ provider: source, multiple: true, value: ['west-24'] });
  wrapper.findComponent({ name: 'ObjectPickerInput' }).vm.$emit('browse', '');
  await flushPromises();
  source.identity.authorizationScope = 'east';
  await flushPromises();
  expect(wrapper.emitted('selection-resolved')?.at(-1)?.[0]).toEqual([
    { id: 'west-24', title: 'west-24', unavailable: true },
  ]);
  const resolvedEvents = wrapper.emitted('selection-resolved')?.length;
  oldPage.resolve({ records: [{ id: 'west-1', title: '旧授权候选' }], total: 1 });
  oldResolution.resolve([{ id: 'west-24', title: '旧授权历史标题' }]);
  await flushPromises();
  expect(wrapper.emitted('selection-resolved')).toHaveLength(resolvedEvents!);
  const table = wrapper.findComponent({ name: 'UiDataTable' });
  expect(table.props('rows').every((row: { id: string }) => row.id.startsWith('east-'))).toBe(true);
  table.props('selection').onChange(['west-24', 'west-1', 'east-1']);
  wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
  expect(wrapper.emitted('update:value')).toEqual([[['west-24', 'east-1']]]);
  expect(wrapper.text()).not.toContain('旧授权');
});

it('debounces dropdown discovery and drops previous results and timers across authorization scopes', async () => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  const old = deferred<{ records: ReferencePickerCandidate[]; total: number }>();
  const searchPage = vi
    .fn()
    .mockReturnValueOnce(old.promise)
    .mockResolvedValue({ records, total: records.length });
  const wrapper = mountPicker({
    mode: 'dropdown',
    provider: provider({ searchPage }),
    dropdownSearchDelay: 200,
  });
  try {
    const field = wrapper.getComponent({ name: 'UiSelect' });
    expect(searchPage).toHaveBeenCalledTimes(1);
    field.vm.$emit('search', 'A');
    field.vm.$emit('search', 'A-01');
    old.resolve({ records, total: 2 });
    await flushPromises();
    expect(field.props('options')).toHaveLength(0);
    await vi.advanceTimersByTimeAsync(200);
    expect(searchPage).toHaveBeenCalledTimes(2);
    expect(searchPage).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: 'A-01', pageNum: 1 }));
    expect(field.props('options')).toHaveLength(2);
    field.vm.$emit('search', 'previous tenant');
    await wrapper.setProps({ reloadKey: 'next-tenant' });
    await vi.advanceTimersByTimeAsync(210);
    expect(searchPage).toHaveBeenCalledTimes(3);
    expect(searchPage).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: '', pageNum: 1 }));
    field.vm.$emit('search', 'disabled');
    await wrapper.setProps({ disabled: true });
    await vi.advanceTimersByTimeAsync(210);
    expect(searchPage).toHaveBeenCalledTimes(3);
    expect(field.props('loading')).toBe(false);
  } finally {
    wrapper.unmount();
    vi.useRealTimers();
  }
});
