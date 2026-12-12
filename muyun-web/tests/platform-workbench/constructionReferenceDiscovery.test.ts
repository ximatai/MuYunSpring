import { expect, it, vi } from 'vitest';
import { createConstructionReferenceDiscoveryCapabilities } from '@/platform-workbench/constructionReferenceDiscovery';
import { createConstructionPlanSession } from '@/platform-workbench/constructionPlanSession';
import { createAssistantSurfaceRegistry, runAssistantConversation } from '@muyun/web-core';
import type { AssistantTurnInput } from '@muyun/web-contracts';
import type { ConstructionPlanClient } from '@/web-core/constructionPlanClient';

it('exposes authoritative design facts before initialization without rewriting returned field names', async () => {
  const contract = {
    recordName: { fieldName: 'standardName', columnName: 'standard_name', fieldType: 'STRING' },
    inheritedFields: ['id'],
    declarableCapabilities: { capabilities: [], metadataFields: [] },
  };
  const designContract = vi.fn(async () => contract);
  const capabilities = createConstructionReferenceDiscoveryCapabilities({
    designContract,
  } as unknown as ConstructionPlanClient);
  const capability = capabilities.find(
    (item) => item.descriptor.code === 'construction.describe-design-contract',
  )!;
  expect(capability.effect).toBe('read');
  expect(await capability.execute!(capability.parseInput({}), {} as never)).toBe(contract);
  expect(designContract).toHaveBeenCalledOnce();
});

function fixture() {
  const customer = {
    alias: 'qinghe.customer',
    title: '客户',
    applicationAlias: 'qinghe',
    applicationTitle: '青禾文具',
    kind: 'DYNAMIC',
    referenceReady: false,
    explanation: '尚需配置',
  };
  const businessObjects = vi.fn(async () => [
    customer,
    {
      ...customer,
      alias: 'other.customer',
      applicationAlias: 'other',
      applicationTitle: '另一家店',
      referenceReady: true,
    },
    ...Array.from({ length: 21 }, (_, index) => ({
      ...customer,
      alias: `qinghe.product_${index}`,
      title: `商品${index}`,
    })),
  ]);
  const capability = createConstructionReferenceDiscoveryCapabilities({
    businessObjects,
  } as unknown as ConstructionPlanClient).find(
    (entry) => entry.descriptor.code === 'construction.find-business-objects',
  )!;
  const invoke = (input: unknown) => capability.execute!(capability.parseInput(input), {} as never);
  return { capability, invoke, businessObjects };
}

it('finds modules by application business name and preserves paging and unready objects', async () => {
  const f = fixture();
  const first = await f.invoke({ search: '青禾文具' });
  expect(first).toMatchObject({ total: 22, nextOffset: 20 });
  expect(first).toHaveProperty('modules.0.referenceReady', false);
  expect(await f.invoke({ search: '青禾文具', offset: 20 })).toMatchObject({
    total: 22,
    nextOffset: null,
    modules: [{ alias: 'qinghe.product_19' }, { alias: 'qinghe.product_20' }],
  });
});

it('limits same-named modules to the confirmed application without guessing another scope', async () => {
  const f = fixture();
  expect(await f.invoke({ applicationAlias: 'qinghe', search: '客户' })).toMatchObject({
    total: 1,
    modules: [{ alias: 'qinghe.customer', applicationAlias: 'qinghe' }],
  });
  expect(await f.invoke({ applicationAlias: 'missing', search: '客户' })).toEqual({
    query: { applicationAlias: 'missing', search: '客户' },
    total: 0,
    nextOffset: null,
    modules: [],
  });
  expect(await f.invoke({ search: '客户' })).toMatchObject({ total: 2 });
});

it('matches several independent names once per module, then pages within the selected application', async () => {
  const f = fixture();
  const filters = { applicationAlias: 'qinghe', search: [' CUSTOMER ', '客户', '商品', '未找到'] };
  const first = await f.invoke(filters);
  expect(first).toMatchObject({
    query: { applicationAlias: 'qinghe', search: ['customer', '商品', '客户', '未找到'] },
    total: 22,
    nextOffset: 20,
  });
  expect(first).toHaveProperty('modules.0.referenceReady', false);
  expect(first).toHaveProperty('modules.1.alias', 'qinghe.product_0');
  expect(f.businessObjects).toHaveBeenCalledOnce();
  expect(await f.invoke({ ...filters, offset: 20 })).toMatchObject({
    modules: [{ alias: 'qinghe.product_19' }, { alias: 'qinghe.product_20' }],
    total: 22,
    nextOffset: null,
  });
});

it.each([
  null,
  [],
  { applicationAlias: null },
  { applicationAlias: '青禾文具' },
  { applicationAlias: 'qinghe.customer' },
  { offset: 1.5 },
  { search: 42 },
  { searches: ['客户'] },
  { search: [] },
  { search: ['客户', '  '] },
  { search: ['客户', null] },
  { search: ['客户', 'x'.repeat(121)] },
  { search: Array.from({ length: 9 }, (_, index) => String(index)) },
])('rejects invalid discovery input %j before reading', (input) => {
  const f = fixture();
  expect(() => f.capability.parseInput(input)).toThrow();
  expect(f.businessObjects).not.toHaveBeenCalled();
});

it('preserves distinct empty search facts while bounding repeated empty pages of the same search', async () => {
  for (const distinctSearches of [true, false]) {
    const businessObjects = vi.fn(async () => []);
    const capabilities = createConstructionReferenceDiscoveryCapabilities({
      businessObjects,
    } as unknown as ConstructionPlanClient);
    let query = 0;
    const requestTurn = vi.fn(async (input: AssistantTurnInput) => {
      if (input.executionBudget?.phase === 'summary' || query === 7)
        return { text: '已核实目录查询结果。', toolCalls: [] };
      const current = query++;
      return {
        toolCalls: [
          {
            id: `query-${current}`,
            code: 'construction.find-business-objects',
            input: distinctSearches ? { search: `对象${current}` } : { search: '对象', offset: current * 20 },
          },
        ],
      };
    });
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'catalog',
      contextRevision: () => 'stable',
      surface: {
        describe: () => ({ surface: 'workbench', facts: {} }),
        capabilities: () => capabilities,
        requestTurn,
      },
    });
    registry.activate('catalog');
    const result = await runAssistantConversation(registry, '核对需要的对象是否存在');
    expect(result.steps.flatMap((step) => step.results)).toHaveLength(distinctSearches ? 7 : 3);
    expect(businessObjects).toHaveBeenCalledOnce();
    expect(result.termination).toBe(distinctSearches ? 'stopped' : 'step-limit');
    expect(requestTurn.mock.calls.every(([input]) => input.executionBudget!.hardLimit === 12)).toBe(true);
  }
});

it('reports only the normalized applied filters, without paging noise in empty evidence', async () => {
  const f = fixture();
  expect(await f.invoke({ search: ['B', 'a', ' A '] })).toEqual(await f.invoke({ search: ['a', 'b'] }));
  expect(await f.invoke({ search: ['NONE', 'none'] })).toEqual(await f.invoke({ search: 'none' }));
  expect(await f.invoke({ search: '  NONE  ', offset: 0 })).toEqual(
    await f.invoke({ search: 'none', offset: 20 }),
  );
  expect(await f.invoke({ applicationAlias: 'qinghe', search: '  NONE  ' })).toMatchObject({
    query: { applicationAlias: 'qinghe', search: 'none' },
    modules: [],
    total: 0,
  });
});

it('keeps catalog reads local to an unchanged request, even when the workbench rebuilds its tools', async () => {
  const { businessObjects } = fixture();
  const plan = createConstructionPlanSession(
    { businessObjects } as unknown as ConstructionPlanClient,
    () => 'operator',
    () => true,
  );
  const lookup = (search: string) => ({ code: 'construction.find-business-objects', input: { search } });
  let revision = 0;
  const script = [
    [lookup('客户'), lookup('商品')],
    [lookup('青禾文具')],
    [{ code: 'catalog.select', input: {} }],
    [lookup('客户')],
    [{ code: 'draft.edit', input: {} }],
    [lookup('客户')],
    [],
    [lookup('客户')],
    [],
  ];
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'catalog',
    contextRevision: () => String(revision),
    surface: {
      describe: () => ({ surface: 'workbench', facts: {} }),
      capabilities: () => [
        ...plan.capabilities(),
        {
          effect: 'read',
          changesReadState: true,
          descriptor: { code: 'catalog.select', description: 'Select', inputSchema: {} },
          parseInput: (value) => value,
          execute: async (_, context) => context.commitInternalState(() => ({ selected: true })),
        },
        {
          effect: 'draft',
          descriptor: { code: 'draft.edit', description: 'Edit', inputSchema: {} },
          parseInput: (value) => value,
          execute: async (_, context) => context.applyEffect(() => ++revision),
        },
      ],
      requestTurn: async () => ({
        toolCalls: script
          .shift()!
          .map((call, index) => ({ ...call, id: 'call-' + script.length + '-' + index })),
      }),
    },
  });
  registry.activate('catalog');
  const result = await runAssistantConversation(registry, '核对目录');
  expect(result.termination).toBe('stopped');
  expect(result.steps[0]!.results.map((item) => item.output)).toMatchObject([{ total: 2 }, { total: 21 }]);
  expect(result.steps[1]!.results[0]!.output).toMatchObject({ total: 22 });
  expect(businessObjects).toHaveBeenCalledTimes(3);
  await runAssistantConversation(registry, '重新核对');
  expect(businessObjects).toHaveBeenCalledTimes(4);
});

it('does not reuse failed reads or return a mutated page in later searches', async () => {
  const { businessObjects, capability } = fixture();
  businessObjects.mockRejectedValueOnce(new Error('temporarily unavailable'));
  const registry = createAssistantSurfaceRegistry();
  const queries = ['暂不可用', '客户', 'qinghe.customer'];
  registry.register({
    pageInstanceKey: 'catalog',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'workbench', facts: {} }),
      capabilities: () => [capability],
      requestTurn: async () => {
        const search = queries.shift();
        return {
          toolCalls: search ? [{ id: search, code: capability.descriptor.code, input: { search } }] : [],
        };
      },
    },
  });
  registry.activate('catalog');
  const result = await runAssistantConversation(registry, '核对目录', {
    onStep(step) {
      const read = step.results[0];
      if (read?.callId === '客户')
        (read.output as { modules: { title: string }[] }).modules[0]!.title = 'changed';
    },
  });
  expect(result.steps[0]!.results[0]!.error).toBeDefined();
  expect(result.steps[2]!.results[0]!.output).toMatchObject({ modules: [{ title: '客户' }] });
  expect(businessObjects).toHaveBeenCalledTimes(2);
});
