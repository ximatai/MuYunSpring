import { flushPromises, shallowMount } from '@vue/test-utils';
import { describe, expect, it } from 'vitest';
import CrudRecordListExplorer from '@/platform-components/CrudRecordListExplorer.vue';
import {
  createLanguageContext,
  provideLanguageContext,
  businessContentLanguageContext,
  type ModuleContext,
} from '@muyun/web-core';
import { defineComponent, h } from 'vue';
import type { WebPageResponse, WebQueryRequest } from '@muyun/web-contracts';

describe('CrudRecordListExplorer', () => {
  it('disables drag ordering under query sorting and advances the interaction signature for every sort change', async () => {
    const requests: Array<WebQueryRequest | undefined> = [];
    const moves: Array<{ id: string; request: unknown }> = [];
    const context = createContext(requests, [{ id: 'first' }, { id: 'second' }], moves);
    const query = context.crud.query;
    context.crud.query = async (request, options) => ({
      ...(await query(request, options)),
      businessContent: { language: options!.contentLanguage!, missingRecords: 0, readings: {} },
    });
    const wrapper = shallowMount(CrudRecordListExplorer, { props: { context, sorting: true } });
    await flushPromises();
    const controller = wrapper.emitted('queryControllerChange')![0]![0] as { interactionRevision(): string };
    const list = () => wrapper.findComponent({ name: 'RecordListExplorer' });
    const selector = () => wrapper.findComponent({ name: 'RecordQuerySortSelector' });
    expect(list().props('sorting')).toBe(true);
    let signature = controller.interactionRevision();
    for (const desc of [false, true]) {
      selector().vm.$emit('change', [{ field: 'title', desc }]);
      await flushPromises();
      expect(controller.interactionRevision()).not.toBe(signature);
      signature = controller.interactionRevision();
      expect(requests.at(-1)?.sorts).toEqual([{ field: 'title', desc }]);
      expect(list().props('sorting')).toBe(false);
      list().vm.$emit('sort', { dragRecord: { id: 'first' }, dropRecord: { id: 'second' }, position: 1 });
      expect(moves).toEqual([]);
    }
    selector().vm.$emit('change', undefined);
    await flushPromises();
    expect(controller.interactionRevision()).not.toBe(signature);
    expect(requests.at(-1)?.sorts).toBeUndefined();
    expect(list().props('sorting')).toBe(true);
    selector().vm.$emit('change', [{ field: 'title', desc: true }]);
    await flushPromises();
    context.crud.query = async () => {
      throw new Error('Default order reload failed');
    };
    selector().vm.$emit('change', undefined);
    await flushPromises();
    // A failed reset retains the previous title-ordered rows, so dragging must stay disabled.
    expect(list().props('sorting')).toBe(false);
    list().vm.$emit('sort', { dragRecord: { id: 'first' }, dropRecord: { id: 'second' }, position: 1 });
    expect(moves).toEqual([]);
    wrapper.unmount();
  });

  it.each(['query', 'schema'])(
    'reissues the first query when language changes while the initial %s is pending',
    async (pending) => {
      const language = createLanguageContext({ languageTag: 'en' });
      const readingLanguage = businessContentLanguageContext(language);
      const raw = { id: 'equipment', title: '设备原名' };
      const response = (tag: string) => ({
        records: [raw],
        total: 1,
        pageNum: 1,
        pageSize: 200,
        pages: 1,
        totalKnown: true,
        businessContent: {
          language: tag,
          missingRecords: 0,
          readings: { equipment: { title: tag === 'de' ? 'Gerät' : 'Equipment' } },
        },
      });
      let resolveEnglish!: (value: ReturnType<typeof response>) => void;
      const english = new Promise<ReturnType<typeof response>>((resolve) => {
        resolveEnglish = resolve;
      });
      const requests: string[] = [];
      const context = createContext([]);
      const readySchema = await context.crud.querySchema();
      let releaseSchema!: () => void;
      const schemaWait = new Promise<void>((resolve) => {
        releaseSchema = resolve;
      });
      if (pending === 'schema')
        context.crud.querySchema = async () => {
          await schemaWait;
          return readySchema;
        };
      context.crud.query = async (_request, options) => {
        requests.push(options!.contentLanguage!);
        return options?.contentLanguage === 'de'
          ? response('de')
          : pending === 'query'
            ? english
            : response('en');
      };
      const wrapper = shallowMount(
        defineComponent({
          setup() {
            provideLanguageContext(language);
            return () => h(CrudRecordListExplorer, { context });
          },
        }),
        { global: { stubs: { CrudRecordListExplorer: false } } },
      );
      await flushPromises();
      readingLanguage.setLanguage('de');
      resolveEnglish(response('en'));
      releaseSchema();
      await flushPromises();
      expect(requests).toEqual(['en', 'de']);
      const controller = wrapper
        .findComponent(CrudRecordListExplorer)
        .emitted('queryControllerChange')![0]![0] as { snapshot(): { contentLanguage?: string } };
      expect(controller.snapshot().contentLanguage).toBe('de');
      expect(wrapper.findComponent({ name: 'RecordListExplorer' }).props('titleOf')(raw)).toBe('Gerät');
      expect(wrapper.findComponent(CrudRecordListExplorer).emitted('loaded')).toHaveLength(1);
      expect(raw.title).toBe('设备原名');
      wrapper.unmount();
    },
  );

  it('reloads the reading language from page one and keeps translated labels outside raw selection data', async () => {
    const language = createLanguageContext({ languageTag: 'en' });
    const readingLanguage = businessContentLanguageContext(language);
    const raw = { id: 'equipment', title: '设备原名' };
    const requests: Array<{ page?: number; language?: string }> = [];
    const context = createContext([]);
    context.crud.query = async (request, options) => {
      requests.push({ page: request?.page?.pageNum, language: options?.contentLanguage });
      return {
        records: [raw],
        total: 1,
        pageNum: 1,
        pageSize: 200,
        pages: 1,
        totalKnown: true,
        businessContent: {
          language: options!.contentLanguage!,
          missingRecords: 2,
          readings: { equipment: { title: options?.contentLanguage === 'de' ? 'Gerät' : 'Equipment' } },
        },
      };
    };
    const wrapper = shallowMount(
      defineComponent({
        setup() {
          provideLanguageContext(language);
          return () =>
            h(CrudRecordListExplorer, {
              context,
              itemOf: (record) => ({ title: String(record.title), secondary: 'DEV-1' }),
            });
        },
      }),
      { global: { stubs: { CrudRecordListExplorer: false } } },
    );
    await flushPromises();
    const explorer = () => wrapper.findComponent({ name: 'RecordListExplorer' });
    expect(explorer().props('titleOf')(raw)).toBe('Equipment');
    expect(explorer().props('itemOf')(raw)).toMatchObject({ title: 'Equipment', secondary: 'DEV-1' });
    expect(wrapper.findComponent({ name: 'BusinessContentQueryNotice' }).props('records')).toEqual([
      { id: 'equipment', version: undefined, label: 'Equipment', secondary: 'DEV-1' },
    ]);
    expect(wrapper.findComponent({ name: 'BusinessContentQueryNotice' }).props('status').missingRecords).toBe(
      2,
    );
    readingLanguage.setLanguage('de');
    await flushPromises();
    expect(requests.at(-1)).toEqual({ page: 1, language: 'de' });
    expect(explorer().props('titleOf')(raw)).toBe('Gerät');
    explorer().vm.$emit('select', raw);
    expect(wrapper.findComponent(CrudRecordListExplorer).emitted('select')?.at(-1)?.[0]).toEqual(raw);
    expect(raw.title).toBe('设备原名');
    wrapper.unmount();
  });

  it('settles server search and reports the matching total without filtering result labels again', async () => {
    let resolveQuery!: (value: {
      records: Array<{ id: string; title: string }>;
      total: number;
      pageNum: number;
      pageSize: number;
      pages: number;
      totalKnown: boolean;
    }) => void;
    const query = new Promise<{
      records: Array<{ id: string; title: string }>;
      total: number;
      pageNum: number;
      pageSize: number;
      pages: number;
      totalKnown: boolean;
    }>((resolve) => {
      resolveQuery = resolve;
    });
    const context = createContext([]);
    context.crud.query = async () => query;
    const wrapper = shallowMount(CrudRecordListExplorer, {
      props: { context, queryQuickSearchEnabled: true },
    });
    const controller = wrapper.emitted('queryControllerChange')?.[0]?.[0] as {
      snapshot(): {
        status: string;
        quickSearchEnabled: boolean;
        total: number;
        totalKnown: boolean;
        truncated: boolean;
      };
      settle(): Promise<{ status: string }>;
      applyQuickSearch(keyword: string): Promise<{
        appliedQuickSearch?: string;
        total: number;
        totalKnown: boolean;
        truncated: boolean;
      }>;
    };

    expect(controller.snapshot().status).toBe('loading');
    expect(controller.snapshot().quickSearchEnabled).toBe(true);
    const settled = controller.settle();
    resolveQuery({
      records: [
        { id: 'tenant-a', title: '演示租户' },
        { id: 'tenant-b', title: '正式租户' },
      ],
      total: 2,
      pageNum: 1,
      pageSize: 200,
      pages: 1,
      totalKnown: true,
    });
    await flushPromises();

    await expect(settled).resolves.toMatchObject({ status: 'ready' });
    expect(controller.snapshot()).toMatchObject({ total: 2, totalKnown: true, truncated: false });

    context.crud.query = async () => ({
      records: [{ id: 'hidden', title: '名称不同但备注匹配' }],
      total: 1,
      pageNum: 1,
      pageSize: 200,
      pages: 1,
      totalKnown: true,
    });
    const search = controller.applyQuickSearch('演示');
    await wrapper.setProps({ keyword: '演示' });
    await expect(search).resolves.toMatchObject({
      appliedQuickSearch: '演示',
      total: 1,
      totalKnown: true,
      truncated: false,
    });
  });

  it('loads complete navigation beyond 200 without pagination and reloads the whole result', async () => {
    const requests: WebQueryRequest[] = [];
    const context = createContext([]);
    context.crud.query = async (request = {}) => {
      requests.push(request);
      const page = request.page?.pageNum ?? 1;
      return {
        records: request.quickSearch
          ? [{ id: 'match-250' }]
          : Array.from({ length: page === 1 ? 200 : 50 }, (_, i) => ({ id: `row-${(page - 1) * 200 + i}` })),
        total: request.quickSearch ? 1 : 250,
        pageNum: page,
        pageSize: 200,
        pages: request.quickSearch ? 1 : 2,
        totalKnown: true,
      };
    };
    const wrapper = shallowMount(CrudRecordListExplorer, { props: { context } });
    await flushPromises();
    expect(requests.map((request) => request.page?.pageNum)).toEqual([1, 2]);
    expect(wrapper.find('.crud-record-list-pagination').exists()).toBe(false);
    expect(wrapper.findComponent({ name: 'RecordListExplorer' }).props('records')).toHaveLength(250);
    expect(wrapper.emitted('loaded')).toHaveLength(1);
    await wrapper.setProps({ reloadKey: 1 });
    await flushPromises();
    expect(requests.map((request) => request.page?.pageNum)).toEqual([1, 2, 1, 2]);
    await wrapper.setProps({ keyword: '备注匹配' });
    await flushPromises();
    expect(requests.at(-1)).toMatchObject({ page: { pageNum: 1 }, quickSearch: '备注匹配' });
    expect(wrapper.findComponent({ name: 'RecordListExplorer' }).props('records')).toEqual([
      { id: 'match-250' },
    ]);
    expect(wrapper.findComponent({ name: 'RecordListExplorer' }).props('keyword')).toBe('');
    await wrapper.setProps({ reloadKey: 2 });
    await flushPromises();
    expect(requests.at(-1)?.quickSearch).toBe('备注匹配');
    wrapper.unmount();
  });

  it('discards stale searches and does not claim a draft keyword was applied', async () => {
    const pending: Array<(value: WebPageResponse<{ id: string }>) => void> = [];
    const context = createContext([]);
    context.crud.query = () => new Promise((resolve) => pending.push(resolve));
    const wrapper = shallowMount(CrudRecordListExplorer, { props: { context } });
    const controller = wrapper.emitted('queryControllerChange')![0][0] as {
      snapshot(): { appliedQuickSearch?: string };
    };
    await flushPromises();
    await wrapper.setProps({ keyword: '旧条件' });
    await flushPromises();
    await wrapper.setProps({ keyword: '新条件', externalQueryValues: { tenantId: 'new' } });
    await flushPromises();
    expect(controller.snapshot().appliedQuickSearch).toBeUndefined();
    const result = (id: string) => ({
      records: [{ id }],
      total: 1,
      pageNum: 1,
      pageSize: 200,
      pages: 1,
      totalKnown: true,
    });
    pending[2](result('new'));
    await flushPromises();
    pending[1](result('old'));
    pending[0](result('initial'));
    await flushPromises();
    expect(controller.snapshot().appliedQuickSearch).toBe('新条件');
    expect(wrapper.findComponent({ name: 'RecordListExplorer' }).props('records')).toEqual([{ id: 'new' }]);
    expect(wrapper.emitted('loaded')).toEqual([[[{ id: 'new' }], 1]]);
    wrapper.unmount();
  });

  it('rebuilds complete navigation after deletion removes the final batch', async () => {
    const requests: number[] = [];
    const context = createContext([]);
    let total = 201;
    context.crud.query = async (request = {}) => {
      const page = request.page?.pageNum ?? 1;
      requests.push(page);
      return {
        records: page <= Math.ceil(total / 200) ? [{ id: 'row' }] : [],
        total,
        pageNum: page,
        pageSize: 200,
        pages: Math.ceil(total / 200),
        totalKnown: true,
      };
    };
    const wrapper = shallowMount(CrudRecordListExplorer, { props: { context } });
    await flushPromises();
    total = 200;
    await wrapper.setProps({ reloadKey: 1 });
    await flushPromises();
    expect(requests).toEqual([1, 2, 1]);
    expect(wrapper.text()).not.toContain('第 1 页');
    wrapper.unmount();
  });

  it('clears stale rows and reports a failed reset instead of a successful empty directory', async () => {
    const context = createContext([], [{ id: 'previous' }]);
    const wrapper = shallowMount(CrudRecordListExplorer, { props: { context } });
    try {
      await flushPromises();
      expect(wrapper.emitted('loaded')?.at(-1)).toEqual([[{ id: 'previous' }], 1]);
      context.crud.query = async () => {
        throw new Error('Directory unavailable');
      };
      await wrapper.setProps({ keyword: 'search' });
      await flushPromises();
      expect(wrapper.findComponent({ name: 'RecordListExplorer' }).props('records')).toEqual([]);
      expect(wrapper.emitted('loaded')?.at(-1)).toEqual([[], undefined, true]);
    } finally {
      wrapper.unmount();
    }
  });

  it('forwards upstream navigator criteria and reloads when they change', async () => {
    const requests: Array<WebQueryRequest | undefined> = [];
    const wrapper = shallowMount(CrudRecordListExplorer, {
      props: {
        context: createContext(requests),
        externalQueryValues: { tenantId: 'tenant-a' },
      },
    });

    await flushPromises();

    expect(requests.at(-1)).toMatchObject({
      page: { pageNum: 1, pageSize: 200 },
      externalQueryValues: { tenantId: 'tenant-a' },
    });

    await wrapper.setProps({ externalQueryValues: { tenantId: 'tenant-b' } });
    await flushPromises();

    expect(requests.at(-1)).toMatchObject({
      externalQueryValues: { tenantId: 'tenant-b' },
    });
    expect(requests).toHaveLength(2);
  });

  it('forwards an explorer deselect event for an externally owned selection', async () => {
    const wrapper = shallowMount(CrudRecordListExplorer, {
      props: {
        context: createContext([]),
        selectedId: 'rule-1',
      },
    });

    await flushPromises();
    wrapper.findComponent({ name: 'RecordListExplorer' }).vm.$emit('deselect');

    expect(wrapper.emitted('deselect')).toEqual([[]]);
    expect(wrapper.emitted('select')).toBeUndefined();
  });

  it('persists flat vertical drops through the standard sort contract', async () => {
    const sortCalls: Array<{ id: string; request: unknown }> = [];
    const wrapper = shallowMount(CrudRecordListExplorer, {
      props: {
        context: createContext([], [{ id: 'first' }, { id: 'second' }], sortCalls),
        sorting: true,
      },
    });

    await flushPromises();
    wrapper.findComponent({ name: 'RecordListExplorer' }).vm.$emit('sort', {
      dragRecord: { id: 'first' },
      dropRecord: { id: 'second' },
      position: 1,
    });
    await flushPromises();

    expect(sortCalls).toEqual([{ id: 'first', request: { previousId: 'second', nextId: null } }]);
    expect(wrapper.emitted('sorted')).toEqual([[]]);
  });

  it('sorts against the complete navigation including records in later transport batches', async () => {
    const sortCalls: Array<{ id: string; request: unknown }> = [];
    const rows = Array.from({ length: 201 }, (_, i) => ({ id: `row-${i}` }));
    const context = createContext([], rows, sortCalls);
    context.crud.query = async (request = {}) => {
      const page = request.page!.pageNum;
      return {
        records: rows.slice((page - 1) * 200, page * 200),
        total: 201,
        pageNum: page,
        pageSize: 200,
        pages: 2,
        totalKnown: true,
      };
    };
    const wrapper = shallowMount(CrudRecordListExplorer, { props: { context, sorting: true } });
    await flushPromises();
    wrapper.findComponent({ name: 'RecordListExplorer' }).vm.$emit('sort', {
      dragRecord: rows[200],
      dropRecord: rows[0],
      position: -1,
    });
    await flushPromises();
    expect(sortCalls).toEqual([{ id: 'row-200', request: { previousId: null, nextId: 'row-0' } }]);
  });

  it('persists platform application moves at both flat-list boundaries', async () => {
    const sortCalls: Array<{ id: string; request: unknown }> = [];
    const records = [
      { id: 'application-first', title: '应用一' },
      { id: 'application-middle', title: '应用二' },
      { id: 'application-last', title: '应用三' },
    ];
    const topBoundaryWrapper = shallowMount(CrudRecordListExplorer, {
      props: {
        context: createContext([], records, sortCalls, [], records.length, 'platform.application'),
        sorting: true,
      },
    });

    await flushPromises();
    topBoundaryWrapper.findComponent({ name: 'RecordListExplorer' }).vm.$emit('sort', {
      dragRecord: records[2],
      dropRecord: records[0],
      position: -1,
    });
    await flushPromises();
    topBoundaryWrapper.unmount();

    const bottomBoundaryWrapper = shallowMount(CrudRecordListExplorer, {
      props: {
        context: createContext([], records, sortCalls, [], records.length, 'platform.application'),
        sorting: true,
      },
    });
    await flushPromises();
    bottomBoundaryWrapper.findComponent({ name: 'RecordListExplorer' }).vm.$emit('sort', {
      dragRecord: records[0],
      dropRecord: records[2],
      position: 1,
    });
    await flushPromises();

    expect(sortCalls).toEqual([
      { id: 'application-last', request: { previousId: null, nextId: 'application-first' } },
      { id: 'application-first', request: { previousId: 'application-last', nextId: null } },
    ]);
    expect(bottomBoundaryWrapper.emitted('sorted')).toEqual([[]]);
    bottomBoundaryWrapper.unmount();
  });

  it('derives drop partitions from the module runtime contract', async () => {
    const wrapper = shallowMount(CrudRecordListExplorer, {
      props: {
        context: createContext([], [], [], ['tenantId', 'scopeType', 'organizationId']),
      },
    });

    await flushPromises();
    const partitionOf = wrapper.findComponent({ name: 'RecordListExplorer' }).props('sortPartitionOf') as (
      record: Record<string, unknown>,
    ) => string;

    const emptyOrganization = partitionOf({
      tenantId: 'tenant-a',
      scopeType: 'TENANT',
      organizationId: '',
    });
    const nullOrganization = partitionOf({
      tenantId: 'tenant-a',
      scopeType: 'TENANT',
      organizationId: null,
    });
    expect(emptyOrganization).not.toBe(nullOrganization);
    expect(partitionOf({ tenantId: 'tenant-a', scopeType: 'TENANT', organizationId: undefined })).not.toBe(
      emptyOrganization,
    );
    expect(partitionOf({ tenantId: 'tenant-a', scopeType: 'TENANT' })).toBeUndefined();
  });

  it('calculates sort neighbors inside the dragged record partition', async () => {
    const sortCalls: Array<{ id: string; request: unknown }> = [];
    const wrapper = shallowMount(CrudRecordListExplorer, {
      props: {
        context: createContext(
          [],
          [
            { id: 'system', scope: 'system' },
            { id: 'tenant-first', scope: 'tenant' },
            { id: 'tenant-second', scope: 'tenant' },
          ],
          sortCalls,
          ['scope'],
        ),
        sorting: true,
      },
    });

    await flushPromises();
    wrapper.findComponent({ name: 'RecordListExplorer' }).vm.$emit('sort', {
      dragRecord: { id: 'tenant-second', scope: 'tenant' },
      dropRecord: { id: 'tenant-first', scope: 'tenant' },
      position: -1,
    });
    await flushPromises();

    expect(sortCalls).toEqual([
      { id: 'tenant-second', request: { previousId: null, nextId: 'tenant-first' } },
    ]);
  });

  it('disables flat sorting while the application list is filtered', async () => {
    const wrapper = shallowMount(CrudRecordListExplorer, {
      props: {
        context: createContext(
          [],
          [{ id: 'application-first', title: '应用一' }],
          [],
          [],
          1,
          'platform.application',
        ),
        sorting: true,
        keyword: '应用',
      },
    });

    await flushPromises();

    expect(wrapper.findComponent({ name: 'RecordListExplorer' }).props('sorting')).toBe(false);
  });
});

function createContext(
  requests: Array<WebQueryRequest | undefined>,
  records: Array<{ id: string; [key: string]: unknown }> = [],
  sortCalls: Array<{ id: string; request: unknown }> = [],
  sortPartitionFields: string[] = [],
  total = records.length,
  moduleAlias = 'iam.organization',
): ModuleContext<{ id: string }> {
  const crud = {
    querySchema: async () => ({
      scopeName: moduleAlias,
      quickSearch: { enabled: false, fields: [], fieldSchemas: [] },
      fields: [
        {
          name: 'title',
          title: '名称',
          sortable: true,
          quickSearch: false,
          valueType: 'STRING',
          operators: ['EQ'],
          defaultOperator: 'EQ',
        },
      ],
      externalCriteria: [],
      defaultSorts: [],
    }),
    query: async (request?: WebQueryRequest) => {
      requests.push(request);
      return {
        records,
        total,
        pageNum: 1,
        pageSize: 200,
        pages: total === 0 ? 0 : Math.ceil(total / 200),
        totalKnown: true,
      };
    },
    sort: async (id: string, request: unknown) => sortCalls.push({ id, request }),
  };
  return {
    moduleAlias,
    runtime: {
      load: async () => ({}),
      ready: Promise.resolve({}),
      snapshot: () => ({ sortPartitionFields }),
    },
    crud,
    abilities: {
      has: () => false,
      crud: () => crud,
    },
    can: () => false,
  } as unknown as ModuleContext<{ id: string }>;
}
it('keeps the list mounted during a sort refresh and retains rows if that refresh fails', async () => {
  const context = createContext([], [{ id: 'first' }, { id: 'second' }]);
  const wrapper = shallowMount(CrudRecordListExplorer, { props: { context, sorting: true } });
  await flushPromises();
  const list = wrapper.findComponent({ name: 'RecordListExplorer' });
  const element = list.element;
  context.crud.query = async () => {
    throw new Error('read unavailable');
  };
  list.vm.$emit('sort', { dragRecord: { id: 'first' }, dropRecord: { id: 'second' }, position: 1 });
  await flushPromises();
  expect(wrapper.findComponent({ name: 'RecordListExplorer' }).element).toBe(element);
  expect(wrapper.findComponent({ name: 'RecordListExplorer' }).props('records')).toHaveLength(2);
  expect(wrapper.emitted('sorted')).toEqual([[]]);
  expect(wrapper.findComponent({ name: 'UiButton' }).exists()).toBe(true);
});
