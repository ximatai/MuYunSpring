import { createLanguageContext, platformLanguageContext } from '@/web-core';
import { describe, expect, it, vi } from 'vitest';
import { assistantQueryResult } from '@/dynamic-page-runtime/assistantQueryCapabilities';
import { nextTick, ref, watch } from 'vue';
import {
  createModulePageAssistantSurface,
  modulePageAssistantContextRevision,
  modulePageAssistantInteractionRevision,
} from '@muyun/dynamic-page-runtime';
import { createAssistantSurfaceRegistry, AssistantCapabilityUsageError } from '@muyun/web-core';
import type { ModulePageSessionView } from '@/dynamic-page-runtime/useModulePageSession';
import type { AssistantTurnInput } from '@muyun/web-contracts';
import { createRelationDraftRegistry } from '@/dynamic-page-runtime/relationDraftController';

function viewFixture(): ModulePageSessionView {
  return {
    modulePageTitle: 'Daily report',
    context: { moduleAlias: 'work.daily_report', can: vi.fn(() => false) },
    editorMode: 'edit',
    selectedRecord: { id: 'record-1', version: 2 },
    editingRecord: { id: 'record-1', version: 2, summary: 'before', computed: 'old' },
    detailDirty: false,
    formSessionKey: 3,
    assistantContextRevision: 7,
    assistantInteractionRevision: 3,
    recordCreationState: vi.fn(() => ({ ready: true })),
    assistantNavigatorScopes: vi.fn(() => []),
    assistantNavigatorCreationTargets: vi.fn(() => []),
    selectedNavigatorRecords: {},
    settleAssistantPageState: vi.fn(async () => {}),
    formFields: new Map([
      [
        'summary',
        {
          fieldName: 'summary',
          label: 'Summary',
          required: true,
          readOnly: false,
          visible: true,
          controlType: 'text',
          columnSpan: 1,
          hasOption: false,
        },
      ],
      [
        'computed',
        {
          fieldName: 'computed',
          label: 'Computed',
          required: false,
          readOnly: { constant: true },
          visible: true,
          controlType: 'text',
          columnSpan: 1,
          hasOption: false,
        },
      ],
    ]),
    updateDraftField: vi.fn(),
    updateDraftFields: vi.fn(),
    updateDraftReference: vi.fn(),
  } as unknown as ModulePageSessionView;
}

describe('module page assistant surface', () => {
  it('declares the selected row schemas and retains the main save boundary when form focus changes', async () => {
    const view = viewFixture();
    view.recordSaveReviewAvailable = true;
    view.canReviewRecordDraft = () => true;
    const rows = new Map(['a', 'b'].map((key) => [key, { ...viewFixture(), contextRevision: () => 'one' }]));
    for (const [key, row] of rows) {
      row.editingRecord!.summary = `row-${key}`;
      vi.mocked(row.updateDraftFields).mockImplementation((changes) => {
        for (const change of changes) row.editingRecord![change.fieldName] = change.value;
      });
    }
    view.relationDrafts = createRelationDraftRegistry();
    const unregister = view.relationDrafts.register({
      code: 'lines',
      title: '明细',
      revision: () => 'one',
      settle: async () => {},
      rowKeys: () => [...rows.keys()],
      form: (key) => rows.get(key),
      add: vi.fn(),
      remove: vi.fn(),
    });
    const requestTurn = vi.fn<(input: AssistantTurnInput) => Promise<{ toolCalls: [] }>>(async () => ({
      toolCalls: [],
    }));
    const extensions = Array.from({ length: 18 }, (_, n) => ({
      effect: 'read' as const,
      descriptor: { code: `extension-${n}`, description: 'Extension', inputSchema: {} },
      parseInput: (input: unknown) => input,
      execute: vi.fn(async () => ({})),
    }));
    const surface = createModulePageAssistantSurface(view, requestTurn, () => extensions);
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'rows',
      contextRevision: () => modulePageAssistantContextRevision(view),
      surface,
    });
    registry.activate('rows');
    const input = async () => {
      await registry.requestTurn({ message: '填写当前对象' }, registry.snapshot()!.token);
      return requestTurn.mock.calls.at(-1)![0];
    };
    expect((await input()).capabilities.map(({ code }) => code)).toEqual([
      'assistant.load-capabilities',
      'form.patch-draft',
      'relation.add-row',
      'form.review-draft',
    ]);
    for (const key of ['a', 'b']) {
      await registry.invoke(
        { id: `select-${key}`, code: 'relation.select-row', input: { relationCode: 'lines', rowKey: key } },
        registry.snapshot()!.token,
      );
      const current = await input();
      expect(current.context.facts.activeRelationRow).toMatchObject({
        relationCode: 'lines',
        rowKey: key,
        form: {
          source: 'unsaved-draft',
          fields: expect.arrayContaining([
            expect.objectContaining({ fieldName: 'summary', currentValue: `row-${key}` }),
          ]),
        },
      });
      expect(current.context.facts.currentForm).toMatchObject({
        source: 'unsaved-draft',
        fields: expect.arrayContaining([
          expect.objectContaining({ fieldName: 'summary', currentValue: 'before' }),
        ]),
      });
      expect(current.capabilities.map(({ code }) => code)).toEqual([
        'assistant.load-capabilities',
        'relation.form.patch-draft',
        'form.review-draft',
      ]);
      expect(JSON.stringify(current.context.facts.capabilityIndex)).toContain('form.prepare-save');
      expect(JSON.stringify(current.context.facts.capabilityIndex)).toContain('form.prepare-discard');
      await registry.invoke(
        {
          id: `patch-${key}`,
          code: 'relation.form.patch-draft',
          input: { changes: [{ fieldName: 'summary', value: key }] },
        },
        registry.snapshot()!.token,
      );
      expect(rows.get(key)!.updateDraftFields).toHaveBeenCalledWith(
        [{ fieldName: 'summary', value: key }],
        'assistant',
      );
      expect((await input()).context.facts.activeRelationRow).toMatchObject({
        form: {
          fields: expect.arrayContaining([
            expect.objectContaining({ fieldName: 'summary', currentValue: key }),
          ]),
        },
      });
    }
    expect(view.updateDraftFields).not.toHaveBeenCalled();
    unregister();
    const main = await input();
    expect(main.context.facts).not.toHaveProperty('activeRelationRow');
    expect(main.capabilities.map(({ code }) => code)).toContain('form.patch-draft');
    await expect(
      registry.invoke(
        {
          id: 'removed-row',
          code: 'relation.form.patch-draft',
          input: { changes: [{ fieldName: 'summary', value: 'stale' }] },
        },
        registry.snapshot()!.token,
      ),
    ).rejects.toThrow();
  });

  it('shares the live form fact budget and applies row protections and loading guards', async () => {
    const view = viewFixture();
    view.editingRecord!.summary = 'main-value-'.repeat(700);
    view.formFields.get('summary')!.label = 'main-label-'.repeat(650);
    const row = { ...viewFixture(), contextRevision: () => 'row' };
    row.editingRecord!.summary = 'row-value-'.repeat(700);
    row.editingRecord!.hidden = 'secret-row';
    row.editingRecord!.described = 'private-row';
    row.formFields.set('hidden', { fieldRef: { fieldName: 'hidden' }, assistantPolicy: 'HIDDEN' });
    row.formFields.set('described', { fieldRef: { fieldName: 'described' }, assistantPolicy: 'DESCRIBE' });
    view.relationDrafts = createRelationDraftRegistry();
    view.relationDrafts.register({
      code: 'lines',
      title: '明细',
      revision: () => 'one',
      settle: async () => {},
      rowKeys: () => ['a'],
      form: () => row,
      add: vi.fn(),
      remove: vi.fn(),
    });
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'form',
      contextRevision: () => modulePageAssistantContextRevision(view),
      surface: createModulePageAssistantSurface(view, vi.fn()),
    });
    registry.activate('form');
    await registry.invoke(
      { id: 'select', code: 'relation.select-row', input: { relationCode: 'lines', rowKey: 'a' } },
      registry.snapshot()!.token,
    );
    let facts = registry.snapshot()!.context.facts;
    expect(facts.currentForm).not.toEqual({ factsOmitted: true });
    expect(facts.activeRelationRow).toMatchObject({ form: { factsOmitted: true } });
    row.editingRecord!.summary = 'fresh-row';
    facts = registry.snapshot()!.context.facts;
    expect(JSON.stringify(facts.activeRelationRow)).toContain('fresh-row');
    expect(JSON.stringify(facts.activeRelationRow)).not.toMatch(/secret-row|private-row/);
    view.detailLoadFailed = true;
    facts = registry.snapshot()!.context.facts;
    expect(facts.currentForm).toBeUndefined();
    expect(facts.activeRelationRow).toBeUndefined();
  });

  it('projects live protected form facts without resolving or trusting a stale draft reference title', () => {
    const view = referenceViewFixture([]);
    view.formFields.get('tenantId')!.reference!.titleField = 'tenantTitle';
    view.editingRecord = {
      ...view.editingRecord,
      tenantId: 'private-new-id',
      tenantTitle: 'stale-title',
      hidden: 'secret-value',
      described: 'private-value',
    };
    view.formFields.set('hidden', { fieldRef: { fieldName: 'hidden' }, assistantPolicy: 'HIDDEN' });
    view.formFields.set('described', { fieldRef: { fieldName: 'described' }, assistantPolicy: 'DESCRIBE' });
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const current = () => surface.describe().facts.currentForm;
    expect(current()).toMatchObject({
      source: 'unsaved-draft',
      fields: expect.arrayContaining([
        expect.objectContaining({ fieldName: 'summary', currentValue: 'before' }),
        expect.objectContaining({
          fieldName: 'tenantId',
          currentValue: '已选择（名称按需核实）',
          currentValueUnavailable: true,
          assistantWriteMode: 'referenceSelection',
        }),
      ]),
    });
    expect(JSON.stringify(current())).not.toMatch(/private-new-id|stale-title|secret-value|private-value/);
    expect(view.referencePickerConfigs.tenantId!.provider!.resolve).not.toHaveBeenCalled();
    view.editingRecord!.summary = '人工新值';
    expect(JSON.stringify(current())).toContain('人工新值');
    view.detailLoadFailed = true;
    expect(current()).toBeUndefined();
  });

  it('reuses a current editor reference display without querying or exposing reference identifiers', () => {
    const view = referenceViewFixture([]);
    let display: string | undefined = '已核实客户';
    Object.assign(view, { referenceDisplay: () => display });
    view.editingRecord!.tenantId = 'internal-customer-id';
    const current = () => JSON.stringify(createModulePageAssistantSurface(view, vi.fn()).describe());
    expect(current()).toContain('已核实客户');
    expect(current()).not.toContain('internal-customer-id');
    expect(view.referencePickerConfigs.tenantId!.provider!.resolve).not.toHaveBeenCalled();
    display = undefined;
    expect(current()).toContain('名称按需核实');
    expect(current()).not.toContain('已核实客户');
    view.formFields.get('tenantId')!.assistantPolicy = 'DESCRIBE';
    display = '不得主动披露';
    expect(current()).not.toContain('不得主动披露');
  });

  it('omits oversized live field facts while preserving explicit field reads in the index', () => {
    const view = viewFixture();
    view.formFields = new Map(
      Array.from({ length: 100 }, (_, index) => [
        `field-${index}`,
        { fieldRef: { fieldName: `field-${index}` }, label: '长字段说明'.repeat(80) },
      ]),
    );
    const surface = createModulePageAssistantSurface(view, vi.fn());
    expect(surface.describe().facts.currentForm).toEqual({ factsOmitted: true });
    expect(surface.capabilities().some(({ descriptor }) => descriptor.code === 'form.describe')).toBe(true);
  });
  it('supplies current form facts and prioritizes field commands over eager extensions and save proposals', async () => {
    const view = referenceViewFixture([]);
    view.recordSaveReviewAvailable = true;
    const requestTurn = vi.fn<(input: AssistantTurnInput) => Promise<{ toolCalls: [] }>>(async () => ({
      toolCalls: [],
    }));
    const extensions = Array.from({ length: 18 }, (_, n) => ({
      effect: 'read' as const,
      schemaDiscovery: 'eager' as const,
      descriptor: { code: `extension-${n}`, description: 'Extension', inputSchema: {} },
      parseInput: (input: unknown) => input,
      execute: vi.fn(async () => ({})),
    }));
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'form',
      contextRevision: () => String(view.assistantContextRevision),
      surface: createModulePageAssistantSurface(view, requestTurn, () => extensions),
    });
    registry.activate('form');
    await registry.requestTurn({ message: '填写当前草稿' }, registry.snapshot()!.token);
    const input = requestTurn.mock.calls[0]![0];
    expect(input.capabilities.map(({ code }) => code)).toEqual([
      'assistant.load-capabilities',
      'form.patch-draft',
      'reference.resolve-and-patch',
      'extension-0',
    ]);
    expect(input.capabilities.find(({ code }) => code === 'form.patch-draft')!.inputSchema).toMatchObject({
      required: ['changes'],
    });
    expect(input.context.facts.capabilityIndex).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ code: 'extension-1' }),
        expect.objectContaining({ code: 'form.prepare-save' }),
      ]),
    );
    expect(input.context.facts.currentForm).toMatchObject({
      source: 'unsaved-draft',
      fields: expect.arrayContaining([
        expect.objectContaining({ fieldName: 'summary', label: 'Summary', currentValue: 'before' }),
      ]),
    });
    expect(extensions.every((item) => item.execute.mock.calls.length === 0)).toBe(true);
  });

  it.each([undefined, true, false])(
    'projects visible enablement %s without defaulting ordinary booleans or changing the draft',
    async (enabled) => {
      const view = viewFixture();
      view.editingRecord = { ...view.editingRecord, enabled };
      view.formFields.set('enabled', {
        fieldRef: { fieldName: 'enabled' },
        uiType: 'enabledStatus',
        label: '启用状态',
      } as never);
      view.formFields.set('checked', {
        fieldRef: { fieldName: 'checked' },
        uiType: 'switch',
        label: '选择',
      } as never);
      const before = structuredClone(view.editingRecord);
      const surface = createModulePageAssistantSurface(view, vi.fn());
      const describe = () =>
        surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.describe')!;
      const result = (await describe().execute({}, executionContext())) as {
        fields: Array<{ fieldName: string; currentValue?: unknown }>;
      };
      expect(result.fields.find(({ fieldName }) => fieldName === 'enabled')!.currentValue).toBe(
        enabled !== false,
      );
      expect(result.fields.find(({ fieldName }) => fieldName === 'checked')).not.toHaveProperty(
        'currentValue',
      );
      expect(view.editingRecord).toEqual(before);
      expect(view.updateDraftFields).not.toHaveBeenCalled();
      view.editorMode = 'view';
      view.recordDetailReady = () => true;
      view.detailDisplayFields = view.formFields;
      view.selectedRecord = before;
      const saved = (await describe().execute({}, executionContext())) as {
        fields: Array<{ fieldName: string; currentValue?: unknown }>;
      };
      expect(saved.fields.find(({ fieldName }) => fieldName === 'enabled')!.currentValue).toBe(enabled);
    },
  );

  it('leaves only unchanged editors through the standard cancel operation and rechecks stale calls', async () => {
    const view = viewFixture();
    view.canLeaveUnchangedEditor = () =>
      view.editorMode === 'edit' && !view.sessionDirty && !view.detailActionBusy;
    view.sessionDirty = false;
    view.leaveUnchangedEditor = vi.fn(async () => {
      view.editorMode = 'view';
    });
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const leave = () =>
      surface.capabilities().find(({ descriptor }) => descriptor.code === 'record.leave-unchanged-editor');
    const stale = leave()!;
    expect(stale).toBeDefined();
    view.sessionDirty = true;
    expect(leave()).toBeUndefined();
    await expect(stale.execute({}, executionContext())).rejects.toThrow('编辑状态已变化');
    expect(view.leaveUnchangedEditor).not.toHaveBeenCalled();
    view.sessionDirty = false;
    view.detailActionBusy = true;
    expect(leave()).toBeUndefined();
    view.detailActionBusy = false;
    const result = await leave()!.execute({}, executionContext());
    expect(result).toEqual({ editing: false, saved: false });
    expect(view.leaveUnchangedEditor).toHaveBeenCalledOnce();
    expect(view.editorMode).toBe('view');
    expect(leave()).toBeUndefined();
  });
  it('keeps main record creation declared after selection without confusing navigator creation', async () => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.editingRecord = undefined;
    view.recordDetailReady = () => true;
    view.detailDisplayFields = view.formFields;
    const create = vi.fn(async () => () => {
      view.editorMode = 'create';
      return { editing: true, saved: false };
    });
    const createNavigator = vi.fn();
    Object.assign(view, {
      prepareAssistantCreate: create,
      assistantNavigatorCreationTargets: () => [{ key: 'catalog', title: '目录' }],
      prepareAssistantNavigatorCreate: createNavigator,
    });
    const requestTurn = vi.fn<(input: AssistantTurnInput) => Promise<{ toolCalls: [] }>>(async () => ({
      toolCalls: [],
    }));
    const extensions = Array.from({ length: 18 }, (_, index) => ({
      effect: 'read' as const,
      ...(index < 2 ? { schemaDiscovery: 'eager' as const } : {}),
      descriptor: { code: `extension-${index}`, description: '工作区入口', inputSchema: {} },
      parseInput: (input: unknown) => input,
      execute: vi.fn(),
    }));
    const surface = createModulePageAssistantSurface(view, requestTurn, () => extensions);
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'selected-record',
      contextRevision: () => modulePageAssistantContextRevision(view),
      surface,
    });
    registry.activate('selected-record');
    const request = async (readOnly = false) => {
      await registry.requestTurn(
        { message: '继续建立下一个记录' },
        registry.snapshot()!.token,
        undefined,
        undefined,
        { readOnly },
      );
      return requestTurn.mock.calls.at(-1)![0];
    };
    const input = await request();
    expect(input.capabilities.map(({ code }) => code)).toEqual([
      'assistant.load-capabilities',
      'form.describe',
      'record.start-create',
      'extension-0',
    ]);
    expect(input.capabilities.find(({ code }) => code === 'record.start-create')!.inputSchema).toEqual(
      surface.capabilities().find(({ descriptor }) => descriptor.code === 'record.start-create')!.descriptor
        .inputSchema,
    );
    expect(input.context.facts.capabilityIndex).toEqual(
      expect.arrayContaining([expect.objectContaining({ code: 'navigator.start-create' })]),
    );
    expect(create).not.toHaveBeenCalled();
    expect(createNavigator).not.toHaveBeenCalled();
    expect((await request(true)).capabilities.map(({ code }) => code)).not.toContain('record.start-create');
    view.recordCreationState = () => ({
      ready: false,
      reason: 'CREATE_PERMISSION_REQUIRED',
      message: '当前范围不允许新增',
    });
    expect((await request()).capabilities.map(({ code }) => code)).not.toContain('record.start-create');
    view.recordCreationState = () => ({ ready: true });
    await registry.invoke(
      { id: 'create', code: 'record.start-create', input: {} },
      registry.snapshot()!.token,
    );
    expect(create).toHaveBeenCalledOnce();
    expect(createNavigator).not.toHaveBeenCalled();
    expect(view.editorMode).toBe('create');
    expect((await request()).capabilities.map(({ code }) => code)).not.toContain('record.start-create');
  });

  it('opens an authorized navigator draft through its standard management entry', async () => {
    const view = viewFixture();
    view.editorMode = 'view';
    Object.assign(view, {
      assistantNavigatorCreationTargets: () => [{ key: 'catalog', title: '目录' }],
      prepareAssistantNavigatorCreate: vi.fn(async () => vi.fn(() => ({ created: true }))),
    });
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const create = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'navigator.start-create')!;
    expect(create).toBeDefined();
    expect(() => create.parseInput({ scopeKey: 'invented' })).toThrow();
    await create.execute(create.parseInput({ scopeKey: 'catalog' }), {
      ...executionContext(),
      applyEffect<T>(effect: () => T, settled?: () => unknown) {
        const result = effect();
        settled?.();
        return result;
      },
    });
    expect(view.prepareAssistantNavigatorCreate).toHaveBeenCalledWith('catalog');
    expect(view.settleAssistantPageState).toHaveBeenCalled();
    expect(surface.describe().facts?.navigatorCreationTargets).toEqual([{ key: 'catalog', title: '目录' }]);
  });

  it('routes the shared form contract to the active navigator without touching the main record', async () => {
    const view = viewFixture();
    view.editorMode = 'view';
    const update = vi.fn();
    Object.assign(view, {
      assistantNavigatorEditor: {
        key: 'catalog',
        moduleAlias: 'work.catalog',
        title: '目录',
        dirty: false,
        form: {
          editorMode: 'create',
          editingRecord: { title: '新目录' },
          formFields: new Map([
            ['title', { ...view.formFields.get('summary'), fieldName: 'title', label: '名称' }],
          ]),
          referencePickerConfigs: {},
          contextRevision: () => '1',
          updateDraftFields: update,
          updateDraftReference: vi.fn(),
        },
      },
    });
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const capabilities = surface.capabilities();
    const describe = capabilities.find(({ descriptor }) => descriptor.code === 'form.describe')!;
    expect(describe).toBeDefined();
    await expect(describe.execute({}, executionContext())).resolves.toMatchObject({
      fields: [expect.objectContaining({ fieldName: 'title' })],
    });
    const patch = capabilities.find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;
    await patch.execute(
      patch.parseInput({ changes: [{ fieldName: 'title', value: '新的目录' }] }),
      executionContext(),
    );
    expect(update).toHaveBeenCalledWith([{ fieldName: 'title', value: '新的目录' }], 'assistant');
    expect(view.updateDraftFields).not.toHaveBeenCalled();
    await expect(
      patch.execute(
        patch.parseInput({ changes: [{ fieldName: 'summary', value: '错误目标' }] }),
        executionContext(),
      ),
    ).rejects.toThrow('not editable');
    expect(capabilities.map(({ descriptor }) => descriptor.code)).not.toContain('record.start-create');
    expect(capabilities.map(({ descriptor }) => descriptor.code)).not.toContain('form.prepare-save');
    expect(surface.describe().facts).toMatchObject({
      moduleAlias: 'work.daily_report',
      editorMode: 'create',
      editing: true,
      editorOwner: { kind: 'NAVIGATOR', key: 'catalog', moduleAlias: 'work.catalog', title: '目录' },
    });
    expect(surface.describe().facts?.selectedRecordId).toBeUndefined();
    const revision = modulePageAssistantContextRevision(view);
    Object.assign(view.assistantNavigatorEditor!, { key: 'other' });
    expect(modulePageAssistantContextRevision(view)).not.toBe(revision);
  });

  it('projects a narrow page context and patches through the standard field entry', async () => {
    const view = viewFixture();
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const patch = surface
      .capabilities()
      .find((capability) => capability.descriptor.code === 'form.patch-draft')!;

    const input = patch.parseInput({
      changes: [{ fieldName: 'summary', value: 'after' }],
    });
    await patch.execute(input, executionContext());

    expect(view.updateDraftFields).toHaveBeenCalledWith(
      [{ fieldName: 'summary', value: 'after' }],
      'assistant',
    );
    expect(surface.describe().facts).toEqual(
      expect.objectContaining({
        moduleAlias: 'work.daily_report',
        editorMode: 'edit',
        editing: true,
      }),
    );
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain('page.describe');
  });

  it('exposes declared capacity and rejects oversized patches without changing the draft', async () => {
    const view = viewFixture();
    const field = view.formFields.get('summary')!;
    field.inputRequirements = { requiredOnInsert: false, requiredOnUpdate: false, maxLength: 2 };
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.describe')!;
    const result = (await describe.execute(describe.parseInput({}), executionContext())) as {
      fields: unknown[];
    };
    expect(result.fields).toContainEqual(
      expect.objectContaining({
        fieldName: 'summary',
        inputRequirements: expect.objectContaining({ maxLength: 2 }),
      }),
    );
    const patch = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;
    await expect(
      patch.execute(
        patch.parseInput({ changes: [{ fieldName: 'summary', value: 'abc' }] }),
        executionContext(),
      ),
    ).rejects.toThrow('最多允许 2 个字符');
    expect(view.updateDraftFields).not.toHaveBeenCalled();
  });

  it('accepts normalized model values without requiring literal user quotes', async () => {
    const view = viewFixture();
    view.formFields.set('hireDate', {
      fieldName: 'hireDate',
      label: '入职日期',
      required: false,
      readOnly: false,
      visible: true,
      controlType: 'dateInput',
      valueType: 'DATE',
      fieldControl: { alias: 'date', rendererType: 'DATE', valueShape: 'SCALAR' },
      columnSpan: 1,
      hasOption: false,
    } as never);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const patch = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;
    expect(JSON.stringify(patch.descriptor.inputSchema)).not.toContain('evidence');
    // The model resolves a request such as “入职日期填明天”; the page validates its typed result.
    await patch.execute(
      patch.parseInput({ changes: [{ fieldName: 'hireDate', value: '2026-09-22' }] }),
      executionContext(),
    );
    expect(view.updateDraftFields).toHaveBeenCalledWith(
      [{ fieldName: 'hireDate', value: '2026-09-22' }],
      'assistant',
    );
  });

  it('allows clearing optional fields but rejects invalid values before applying a batch', async () => {
    const view = viewFixture();
    view.formFields.get('summary')!.required = { constant: false };
    const patch = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;
    await patch.execute(
      patch.parseInput({ changes: [{ fieldName: 'summary', value: null }] }),
      executionContext(),
    );
    expect(view.updateDraftFields).toHaveBeenCalledWith(
      [{ fieldName: 'summary', value: undefined }],
      'assistant',
    );
    vi.mocked(view.updateDraftFields).mockClear();
    for (const value of [[], { guessed: true }]) {
      await expect(
        patch.execute(patch.parseInput({ changes: [{ fieldName: 'summary', value }] }), executionContext()),
      ).rejects.toThrow('Invalid value for form field: summary');
    }
    view.formFields.get('summary')!.required = { constant: true };
    await expect(
      patch.execute(
        patch.parseInput({ changes: [{ fieldName: 'summary', value: null }] }),
        executionContext(),
      ),
    ).rejects.toThrow('Form field is required: summary');
    expect(view.updateDraftFields).not.toHaveBeenCalled();
  });

  it('rejects unknown and read-only fields before changing any draft value', async () => {
    const view = viewFixture();
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const patch = surface
      .capabilities()
      .find((capability) => capability.descriptor.code === 'form.patch-draft')!;
    const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.describe')!;

    const description = (await describe.execute(describe.parseInput({}), executionContext())) as {
      fields: Array<{ fieldName: string; assistantWritable: boolean }>;
    };
    expect(description.fields).toContainEqual(
      expect.objectContaining({ fieldName: 'computed', assistantWritable: false }),
    );

    await expect(
      patch.execute(
        patch.parseInput({ changes: [{ fieldName: 'computed', value: 'override' }] }),
        executionContext(),
      ),
    ).rejects.toThrow('Form field is not editable by the assistant: computed');
    expect(view.updateDraftFields).not.toHaveBeenCalled();
  });

  it('keeps structured fields read-only and accepts typed boolean changes without language heuristics', async () => {
    const view = viewFixture();
    view.formFields.set('settings', {
      fieldName: 'settings',
      label: '配置',
      required: false,
      readOnly: false,
      visible: true,
      controlType: 'textarea',
      valueType: 'JSON',
      columnSpan: 1,
      hasOption: false,
    } as never);
    view.formFields.set('enabled', {
      fieldName: 'enabled',
      label: '启用状态',
      required: false,
      readOnly: false,
      visible: true,
      controlType: 'switch',
      valueType: 'BOOLEAN',
      fieldControl: { alias: 'switch', rendererType: 'SWITCH', valueShape: 'SCALAR' },
      columnSpan: 1,
      hasOption: false,
    } as never);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.describe')!;
    const patch = surface
      .capabilities()
      .find((capability) => capability.descriptor.code === 'form.patch-draft')!;

    const description = (await describe.execute(describe.parseInput({}), executionContext())) as {
      fields: Array<{ fieldName: string; assistantWritable: boolean }>;
    };
    expect(description.fields).toContainEqual(
      expect.objectContaining({ fieldName: 'settings', assistantWritable: false }),
    );

    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'page-1',
      contextRevision: () => modulePageAssistantContextRevision(view),
      surface,
    });
    registry.activate('page-1');
    const token = registry.snapshot()!.token;
    // Both enable and “取消勾选” arrive as typed booleans, independent of wording.
    for (const value of [true, false]) {
      await registry.invoke(
        {
          id: String(value),
          code: patch.descriptor.code,
          input: { changes: [{ fieldName: 'enabled', value }] },
        },
        token,
      );
      expect(view.updateDraftFields).toHaveBeenLastCalledWith([{ fieldName: 'enabled', value }], 'assistant');
    }
    await expect(
      registry.invoke(
        {
          id: 'invalid',
          code: patch.descriptor.code,
          input: { changes: [{ fieldName: 'enabled', value: '取消勾选' }] },
        },
        token,
      ),
    ).rejects.toThrow('Invalid value for form field: enabled');
  });

  it('uses an opaque session revision instead of serializing draft values', () => {
    const view = viewFixture();
    const before = modulePageAssistantContextRevision(view);
    view.editingRecord = { ...view.editingRecord!, summary: 'secret manual edit' };

    expect(modulePageAssistantContextRevision(view)).toBe(before);
    expect(before).toContain('"page":7');
    expect(before).not.toContain('secret manual edit');

    view.assistantContextRevision += 1;

    expect(modulePageAssistantContextRevision(view)).not.toBe(before);
  });

  it('describes an unmet navigator scope without exposing internal identifiers', () => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.recordCreationState = vi.fn(() => ({
      ready: false,
      reason: 'SCOPE_REQUIRED',
      message: '请选择机构',
    }));
    view.visibleNavigatorLevels = [{ descriptor: { key: 'organization', title: '机构' } }] as never;
    view.selectedNavigatorRecords = {};

    expect(createModulePageAssistantSurface(view, vi.fn()).describe().facts).toMatchObject({
      creation: { ready: false, reason: 'SCOPE_REQUIRED' },
      navigatorScopes: [{ key: 'organization', title: '机构', selected: null }],
    });
  });

  it('preserves visible scope facts while a draft disables scope selection', () => {
    const view = viewFixture();
    view.visibleNavigatorLevels = [
      {
        descriptor: { key: 'application', title: '应用' },
        context: {
          runtime: {
            snapshot: () => ({
              uiDescriptor: { defaultEditor: { fields: [{ fieldRef: { fieldName: 'title' } }] } },
            }),
          },
        },
      },
    ] as never;
    view.selectedNavigatorRecords = {
      application: { id: 'private-id', title: '青禾文具店' },
      hidden: { id: 'hidden-id', title: 'Hidden scope' },
    };
    view.assistantNavigatorScopes = vi.fn(() => []);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    expect(surface.describe().facts.navigatorScopes).toEqual([
      { key: 'application', title: '应用', selected: '青禾文具店', changeable: false },
    ]);
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain('scope.search');
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
      'scope.select-navigator',
    );
    view.editorMode = 'view';
    view.assistantNavigatorScopes = vi.fn(() => view.visibleNavigatorLevels!);
    expect(surface.describe().facts.navigatorScopes).toEqual([
      {
        key: 'application',
        title: '应用',
        selected: '青禾文具店',
        changeable: true,
        selectionCapability: 'scope.select-navigator',
      },
    ]);
    const selection = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'scope.select-navigator');
    expect(selection?.descriptor.description).toContain('应用导航范围');
    expect(selection?.descriptor.description).toContain('打开新增草稿之前选择');
    expect(
      surface.capabilities().find(({ descriptor }) => descriptor.code === 'record.start-create')?.descriptor
        .description,
    ).toContain('归属继承 facts.navigatorScopes');
    view.visibleNavigatorLevels = [];
    expect(surface.describe().facts).not.toHaveProperty('navigatorScopes');
  });

  it('projects a selected navigator business alias only through its authorized visible field contract', () => {
    const view = viewFixture();
    let field = {
      fieldRef: { fieldName: 'alias' },
      assistantPolicy: 'READ_ONLY',
      visible: { constant: true },
    };
    view.visibleNavigatorLevels = [
      {
        descriptor: { key: 'owner', title: '归属' },
        context: {
          moduleAlias: 'work.owner',
          runtime: {
            snapshot: () => ({
              uiDescriptor: { defaultEditor: { fields: [field, { fieldRef: { fieldName: 'title' } }] } },
            }),
          },
        },
      },
    ] as never;
    view.selectedNavigatorRecords = {
      owner: { id: 'internal-id', alias: 'known_owner', title: '业务归属', password: 'hidden' },
    };
    view.assistantNavigatorScopes = vi.fn(() => []);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const scope = () => (surface.describe().facts.navigatorScopes as Array<Record<string, unknown>>)[0];
    expect(surface.describe().facts.navigatorScopes).toEqual([
      {
        key: 'owner',
        title: '归属',
        moduleAlias: 'work.owner',
        selected: '业务归属',
        selectedAlias: 'known_owner',
        changeable: false,
      },
    ]);
    expect(JSON.stringify(surface.describe().facts.navigatorScopes)).not.toMatch(
      /internal-id|password|hidden/,
    );
    for (const policy of ['HIDDEN', 'DESCRIBE']) {
      field = { ...field, assistantPolicy: policy };
      expect(scope()).not.toHaveProperty('selectedAlias');
    }
    field = { ...field, assistantPolicy: 'READ_ONLY', visible: { constant: false } };
    expect(scope()).not.toHaveProperty('selectedAlias');
    delete view.selectedNavigatorRecords.owner;
    expect(scope()).toMatchObject({ selected: null });
    expect(scope()).not.toHaveProperty('selectedAlias');
  });

  it('uses only readable display fields for navigator title fallback, including alias-only records', () => {
    const view = viewFixture();
    let displayFields: Array<Record<string, unknown>> = [
      { fieldRef: { fieldName: 'alias' }, assistantPolicy: 'READ_ONLY' },
    ];
    view.visibleNavigatorLevels = [
      {
        descriptor: { key: 'owner', title: '归属' },
        context: {
          runtime: {
            snapshot: () => ({
              uiDescriptor: {
                page: { detail: { display: { fields: displayFields } } },
                defaultEditor: { fields: [{ fieldRef: { fieldName: 'title' } }] },
              },
            }),
          },
        },
      },
    ] as never;
    view.selectedNavigatorRecords = { owner: { alias: 'business_owner', title: 'editor-only-secret' } };
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const scope = () => (surface.describe().facts.navigatorScopes as Array<Record<string, unknown>>)[0];
    expect(scope()).toMatchObject({ selected: 'business_owner', selectedAlias: 'business_owner' });
    for (const restriction of [
      { assistantPolicy: 'HIDDEN' },
      { assistantPolicy: 'DESCRIBE' },
      { visible: { constant: false } },
      { fieldControl: { alias: 'password' } },
    ]) {
      displayFields = [{ fieldRef: { fieldName: 'alias' }, ...restriction }];
      expect(scope()).toMatchObject({ selected: null });
      expect(scope()).not.toHaveProperty('selectedAlias');
      expect(JSON.stringify(scope())).not.toMatch(/business_owner|editor-only-secret/);
    }
    displayFields = [];
    expect(scope()).toMatchObject({ selected: null });
    expect(scope()).not.toHaveProperty('selectedAlias');
  });

  it.each(['record.start-create', 'record.start-create-child'])(
    'requires explicit matching navigator ownership before %s creates any draft',
    async (code) => {
      const view = viewFixture();
      view.editorMode = 'view';
      view.prepareAssistantCreate = vi.fn(async () => () => ({
        editorMode: 'create' as const,
        editable: true,
        recordId: undefined,
        dirty: false,
      }));
      view.persistentTreeDetail = true;
      view.managedPageActions = false;
      view.visibleNavigatorLevels = [
        {
          descriptor: { key: 'application', title: '应用' },
          context: {
            runtime: {
              snapshot: () => ({
                uiDescriptor: {
                  defaultEditor: {
                    fields: [{ fieldRef: { fieldName: 'title' } }, { fieldRef: { fieldName: 'alias' } }],
                  },
                },
              }),
            },
          },
        },
      ] as never;
      view.selectedNavigatorRecords = {
        application: { id: 'owner-private-id', title: '培训工作区', alias: 'training' },
      };
      const surface = createModulePageAssistantSurface(view, vi.fn());
      const create = surface.capabilities().find(({ descriptor }) => descriptor.code === code)!;
      expect(create).toBeDefined();
      expect(() => create.parseInput({})).toThrow('expectedNavigatorScopes');
      for (const malformed of [null, [], { application: '' }, { application: '培训工作区', hidden: 'value' }])
        expect(() => create.parseInput({ expectedNavigatorScopes: malformed })).toThrow();
      const input = create.parseInput({ expectedNavigatorScopes: { application: '其他工作区' } });
      await expect(create.execute(input, executionContext())).rejects.toMatchObject({
        code: 'PRECONDITION_FAILED',
      });
      expect(view.prepareAssistantCreate).not.toHaveBeenCalled();
      expect(view.editorMode).toBe('view');
      await create.execute(
        create.parseInput({ expectedNavigatorScopes: { application: 'training' } }),
        executionContext(),
      );
      expect(view.prepareAssistantCreate).toHaveBeenCalledOnce();
      expect(JSON.stringify(create.descriptor.inputSchema)).not.toContain('owner-private-id');
      const previous = create.parseInput({ expectedNavigatorScopes: { application: '培训工作区' } });
      view.selectedNavigatorRecords.application = { id: 'next', title: '另一工作区', alias: 'next' };
      await expect(create.execute(previous, executionContext())).rejects.toMatchObject({
        code: 'PRECONDITION_FAILED',
      });
      expect(view.prepareAssistantCreate).toHaveBeenCalledOnce();
      expect(surface.describe().facts.creation).toMatchObject({
        moduleAlias: view.context.moduleAlias,
        title: view.modulePageTitle,
      });
    },
  );

  it('keeps same-page reactive changes inside the serialized assistant turn', () => {
    const view = viewFixture();
    let listRevision = 1;
    let queryInteraction = 'page-1';
    view.selectedNavigatorRecords = {};
    view.listQueryController = {
      revision: () => listRevision,
      interactionRevision: () => queryInteraction,
      snapshot: vi.fn(),
      applyQuickSearch: vi.fn(),
      settle: vi.fn(),
    };
    const before = modulePageAssistantInteractionRevision(view);

    listRevision += 1;
    expect(modulePageAssistantInteractionRevision(view)).toBe(before);

    view.assistantContextRevision += 1;
    expect(modulePageAssistantInteractionRevision(view)).toBe(before);

    view.assistantInteractionRevision += 1;
    const afterPageInteraction = modulePageAssistantInteractionRevision(view);
    expect(afterPageInteraction).not.toBe(before);

    view.selectedNavigatorRecords.organization = { id: 'org-a' };
    const afterNavigator = modulePageAssistantInteractionRevision(view);
    expect(afterNavigator).toBe(afterPageInteraction);

    queryInteraction = 'page-2';
    expect(modulePageAssistantInteractionRevision(view)).not.toBe(afterNavigator);
  });

  it('keeps empty trees readable and offers selection only after nodes become available', async () => {
    const view = viewFixture();
    view.editorMode = 'view';
    let nodes: { selectionKey: string; title: string }[] = [];
    view.treeQueryController = {
      revision: () => nodes.length,
      settle: vi.fn(async () => {}),
      snapshot: () => ({ status: 'ready', nodes, truncated: false }),
      select: vi.fn(() => nodes[0]!),
    };
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const empty = surface.capabilities();
    expect(empty.map(({ descriptor }) => descriptor.code)).not.toContain('tree.select-record');
    const describe = empty.find(({ descriptor }) => descriptor.code === 'tree.describe')!;
    await expect(describe.execute(describe.parseInput({}), executionContext())).resolves.toMatchObject({
      nodes: [],
    });

    nodes = [{ selectionKey: '1:0', title: '供应商通讯录' }];
    const select = surface.capabilities().find(({ descriptor }) => descriptor.code === 'tree.select-record')!;
    expect(select.parseInput({ selectionKey: '1:0' })).toEqual({ selectionKey: '1:0' });
    expect(() => select.parseInput({ selectionKey: 'invented' })).toThrow(AssistantCapabilityUsageError);
    nodes = [];
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
      'tree.select-record',
    );
  });

  it('describes and selects an exact record through the mounted tree controller', async () => {
    const view = viewFixture();
    view.editorMode = 'view';
    let treeRevision = 1;
    view.treeQueryController = {
      revision: () => treeRevision,
      settle: vi.fn(async () => {}),
      snapshot: vi.fn(() => ({
        status: 'ready' as const,
        nodes: [{ selectionKey: '1:0', title: '综合管理部' }],
        truncated: false,
      })),
      select: vi.fn(() => ({ selectionKey: '1:0', title: '综合管理部' })),
    };
    const capabilities = createModulePageAssistantSurface(view, vi.fn()).capabilities();
    const describe = capabilities.find(({ descriptor }) => descriptor.code === 'tree.describe')!;
    const select = capabilities.find(({ descriptor }) => descriptor.code === 'tree.select-record')!;

    await expect(describe.execute(describe.parseInput({}), executionContext())).resolves.toMatchObject({
      nodes: [{ selectionKey: '1:0', title: '综合管理部' }],
    });
    await expect(
      select.execute(select.parseInput({ selectionKey: '1:0' }), executionContext()),
    ).resolves.toEqual({ selectionKey: '1:0', title: '综合管理部' });
    expect(view.treeQueryController.select).toHaveBeenCalledWith('1:0');

    const beforeReload = modulePageAssistantContextRevision(view);
    treeRevision += 1;
    expect(modulePageAssistantContextRevision(view)).not.toBe(beforeReload);
  });

  it('adapts the mounted standard list query controller without owning query state', async () => {
    const view = viewFixture();
    const snapshot = {
      mode: 'normal' as const,
      status: 'ready' as const,
      quickSearchEnabled: true,
      quickSearchFields: [{ name: 'title', title: 'Title', valueType: 'STRING' as const }],
      pageNum: 1,
      pageSize: 20,
      total: 1,
      totalKnown: true,
      rows: [
        {
          id: 'record-1',
          cells: [{ fieldName: 'title', title: 'Title', value: 'Daily report' }],
        },
      ],
      truncated: false,
    };
    view.listQueryController = {
      revision: () => 4,
      snapshot: () => snapshot,
      applyQuickSearch: vi.fn(async () => ({ ...snapshot, appliedQuickSearch: 'daily' })),
      settle: vi.fn(async () => ({ ...snapshot, appliedQuickSearch: 'daily' })),
    };
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === 'query.describe')!;
    const apply = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'query.apply-quick-search')!;

    await expect(describe.execute(describe.parseInput({}), executionContext())).resolves.toEqual(
      assistantQueryResult(snapshot),
    );
    await expect(apply.execute(apply.parseInput({ keyword: 'daily' }), executionContext())).resolves.toEqual(
      expect.objectContaining({ appliedQuickSearch: 'daily' }),
    );
    expect(view.listQueryController.applyQuickSearch).toHaveBeenCalledWith('daily');
    expect(modulePageAssistantContextRevision(view)).toContain('"page":7');
  });

  it('waits for a flat query controller to publish its final search result', async () => {
    const view = viewFixture();
    let snapshot = {
      mode: 'normal' as const,
      status: 'loading' as 'loading' | 'ready',
      quickSearchEnabled: true,
      quickSearchFields: [{ name: 'title', title: 'Title', valueType: 'STRING' as const }],
      appliedQuickSearch: 'daily',
      pageNum: 1,
      pageSize: 20,
      total: 0,
      totalKnown: true,
      rows: [] as Array<{ id?: string; cells: Array<{ fieldName: string; title: string; value: unknown }> }>,
      truncated: false,
    };
    const settle = vi.fn(async () => {
      snapshot = {
        ...snapshot,
        status: 'ready',
        total: 1,
        rows: [
          {
            id: 'record-1',
            cells: [{ fieldName: 'title', title: 'Title', value: 'Daily report' }],
          },
        ],
      };
      return snapshot;
    });
    view.listQueryController = {
      revision: () => 1,
      snapshot: () => snapshot,
      applyQuickSearch: vi.fn(async () => snapshot),
      settle,
    };
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const apply = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'query.apply-quick-search')!;

    await expect(apply.execute(apply.parseInput({ keyword: 'daily' }), executionContext())).resolves.toEqual(
      expect.objectContaining({ status: 'ready', rows: [expect.objectContaining({ id: 'record-1' })] }),
    );
    expect(settle).toHaveBeenCalledOnce();
  });

  it('keeps the assistant context stable when an internal query revision does not change its projection', () => {
    const view = viewFixture();
    let internalRevision = 1;
    const snapshot = {
      mode: 'normal' as const,
      status: 'ready' as const,
      quickSearchEnabled: false,
      quickSearchFields: [],
      pageNum: 1,
      pageSize: 20,
      total: 0,
      totalKnown: true,
      rows: [],
      truncated: false,
    };
    view.listQueryController = {
      revision: () => internalRevision,
      snapshot: () => snapshot,
      applyQuickSearch: vi.fn(),
      settle: vi.fn(async () => snapshot),
    };
    const before = modulePageAssistantContextRevision(view);

    internalRevision += 1;

    expect(modulePageAssistantContextRevision(view)).toBe(before);
  });

  it('revises the assistant context only when the model-visible query projection changes', () => {
    const view = viewFixture();
    let status: 'ready' | 'loading' = 'ready';
    let rows = [
      {
        id: 'record-1',
        cells: [{ fieldName: 'title', title: 'Title', value: 'Before' }],
      },
    ];
    const snapshot = () => ({
      mode: 'normal' as const,
      status,
      quickSearchEnabled: true,
      quickSearchFields: [{ name: 'title', title: 'Title', valueType: 'STRING' as const }],
      pageNum: 1,
      pageSize: 20,
      total: 1,
      totalKnown: true,
      rows,
      truncated: false,
    });
    view.listQueryController = {
      revision: () => 1,
      snapshot,
      applyQuickSearch: vi.fn(),
      settle: vi.fn(async () => snapshot()),
    };
    const before = modulePageAssistantContextRevision(view);

    status = 'loading';
    expect(modulePageAssistantContextRevision(view)).not.toBe(before);
    expect(createModulePageAssistantSurface(view, vi.fn()).describe().facts.query).toMatchObject({
      status: 'loading',
      rows: [],
    });
    status = 'ready';
    expect(modulePageAssistantContextRevision(view)).toBe(before);

    rows[0]!.cells[0]!.value = 'Enriched display value';
    expect(modulePageAssistantContextRevision(view)).not.toBe(before);

    rows = [
      {
        id: 'record-2',
        cells: [{ fieldName: 'title', title: 'Title', value: 'After' }],
      },
    ];
    expect(modulePageAssistantContextRevision(view)).not.toBe(before);
  });

  it('selects an exact authorized tenant scope without exposing internal identifiers to the model', async () => {
    const view = viewFixture();
    const query = vi.fn().mockResolvedValue({
      records: [{ id: 'tenant-secret-id', title: '演示租户', alias: 'demo', enabled: true }],
      total: 1,
    });
    const changeTenantScope = vi.fn();
    const surface = createModulePageAssistantSurface(view, vi.fn(), undefined, {
      blocked: { value: false },
      selected: { value: undefined },
      tenantScopeContext: { value: { crud: { query } } },
      tenantScopeExplorerVisible: { value: true },
      changeTenantScope,
    } as never);
    const select = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'scope.select-tenant')!;

    await expect(
      select.execute(select.parseInput({ title: '演示租户' }), executionContext()),
    ).resolves.toEqual({ scope: 'tenant', selectedTitle: '演示租户', changed: true });
    expect(query).toHaveBeenCalledWith(
      expect.objectContaining({ quickSearch: '演示租户', page: { pageNum: 1, pageSize: 20 } }),
    );
    expect(changeTenantScope).toHaveBeenCalledWith(
      expect.objectContaining({ id: 'tenant-secret-id', title: '演示租户' }),
    );
  });

  it('selects an exact tree navigator scope through its authorized page-context transport', async () => {
    const view = viewFixture();
    const tree = vi.fn().mockResolvedValue({
      records: [
        {
          record: { id: 'org-secret-id', title: '戏码台', code: 'DEMO', enabled: true },
          children: [],
        },
      ],
    });
    const level = {
      descriptor: { key: 'organization', title: '机构' },
      tree: true,
      context: { abilities: { tree: () => ({ tree }) } },
    };
    view.assistantNavigatorScopes = vi.fn(() => [level]) as never;
    view.assistantNavigatorScopeRevision = vi.fn(() => 'scope-revision-1');
    view.navigatorExplorerQueryValues = vi.fn(() => ({ tenantId: 'tenant-secret-id' }));
    view.selectedNavigatorRecords = {};
    view.applyAssistantNavigatorSelection = vi.fn(() => true);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const select = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'scope.select-navigator')!;

    await expect(
      select.execute(
        select.parseInput({ scopeKey: 'organization', title: '戏码台 DEMO' }),
        executionContext(),
      ),
    ).resolves.toEqual({ scopeKey: 'organization', selectedTitle: '戏码台', changed: true });
    expect(tree).toHaveBeenCalledWith({
      externalQueryValues: { tenantId: 'tenant-secret-id' },
      navigatorHostModuleAlias: 'work.daily_report',
      navigatorTargetLevelKey: 'organization',
    });
    expect(view.applyAssistantNavigatorSelection).toHaveBeenCalledWith(
      'organization',
      expect.objectContaining({ id: 'org-secret-id', title: '戏码台', code: 'DEMO' }),
      'scope-revision-1',
    );
  });

  it('settles the reactive list revision produced by a navigator scope effect', async () => {
    const view = viewFixture();
    const selectedId = ref('');
    let listRevision = 0;
    const stop = watch(selectedId, () => {
      listRevision += 1;
    });
    const snapshot = {
      mode: 'normal' as const,
      status: 'ready' as const,
      quickSearchEnabled: true,
      quickSearchFields: [],
      pageNum: 1,
      pageSize: 20,
      total: 0,
      totalKnown: true,
      rows: [],
      truncated: false,
    };
    view.listQueryController = {
      revision: () => listRevision,
      snapshot: () => snapshot,
      applyQuickSearch: vi.fn(),
      settle: vi.fn(async () => snapshot),
    };
    view.assistantNavigatorScopes = vi.fn(() => [
      {
        descriptor: { key: 'organization', title: '机构' },
        tree: true,
        context: {
          abilities: {
            tree: () => ({
              tree: vi.fn().mockResolvedValue({
                records: [{ record: { id: 'org-a', title: '戏码台' }, children: [] }],
              }),
            }),
          },
        },
      },
    ]) as never;
    view.assistantNavigatorScopeRevision = vi.fn(() => 'scope-revision-1');
    view.navigatorExplorerQueryValues = vi.fn(() => undefined);
    view.selectedNavigatorRecords = {};
    view.applyAssistantNavigatorSelection = vi.fn((_scopeKey, record) => {
      view.selectedNavigatorRecords.organization = record;
      selectedId.value = String(record.id);
      return true;
    });
    view.settleAssistantPageState = async () => {
      await nextTick();
    };
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'page-1',
      contextRevision: () => modulePageAssistantContextRevision(view),
      surface: createModulePageAssistantSurface(view, vi.fn()),
    });
    registry.activate('page-1');

    await expect(
      registry.invoke(
        {
          id: 'scope-1',
          code: 'scope.select-navigator',
          input: { scopeKey: 'organization', title: '戏码台' },
        },
        registry.snapshot()!.token,
      ),
    ).resolves.toEqual({
      value: { scopeKey: 'organization', selectedTitle: '戏码台', changed: true },
      contextChanged: true,
    });
    expect(listRevision).toBe(1);

    view.selectedNavigatorRecords = {};
    view.settleAssistantPageState = async () => {
      await nextTick();
      view.selectedNavigatorRecords.organization = { id: 'org-b', title: '另一机构' };
    };
    await expect(
      registry.invoke(
        {
          id: 'scope-2',
          code: 'scope.select-navigator',
          input: { scopeKey: 'organization', title: '戏码台' },
        },
        registry.snapshot()!.token,
      ),
    ).rejects.toMatchObject({
      name: 'AssistantEffectInterruptedError',
      execution: 'effect-applied',
      cause: expect.objectContaining({
        message: 'Navigator scope selection was replaced before its query settled',
      }),
    });
    stop();
  });

  it('rejects a late tenant result after the business tenant scope changes', async () => {
    const view = viewFixture();
    let resolveQuery!: (value: unknown) => void;
    const selected = { value: undefined as undefined | { id: string; title: string } };
    const changeTenantScope = vi.fn();
    const query = vi.fn(
      () =>
        new Promise((resolve) => {
          resolveQuery = resolve;
        }),
    );
    const surface = createModulePageAssistantSurface(view, vi.fn(), undefined, {
      blocked: { value: false },
      selected,
      tenantScopeContext: { value: { crud: { query } } },
      tenantScopeExplorerVisible: { value: true },
      changeTenantScope,
    } as never);
    const capability = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'scope.select-tenant')!;
    const invocation = capability.execute(capability.parseInput({ title: '演示租户' }), executionContext());
    selected.value = { id: 'another-tenant', title: '另一个租户' };
    resolveQuery({ records: [{ id: 'tenant-a', title: '演示租户' }], total: 1 });

    await expect(invocation).rejects.toThrow('Tenant scope selection is no longer current');
    expect(changeTenantScope).not.toHaveBeenCalled();
  });

  it('uses the list navigator transport and rejects a late result from an old upstream scope', async () => {
    const view = viewFixture();
    let resolveQuery!: (value: unknown) => void;
    let revision = 'scope-revision-1';
    const query = vi.fn(
      () =>
        new Promise((resolve) => {
          resolveQuery = resolve;
        }),
    );
    const level = {
      descriptor: { key: 'category', title: '分类' },
      tree: false,
      context: { crud: { query } },
    };
    view.assistantNavigatorScopes = vi.fn(() => [level]) as never;
    view.assistantNavigatorScopeRevision = vi.fn(() => revision);
    view.navigatorExplorerQueryValues = vi.fn(() => ({ organizationId: 'org-a' }));
    view.selectedNavigatorRecords = {};
    view.applyAssistantNavigatorSelection = vi.fn(() => true);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const capability = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'scope.select-navigator')!;
    const invocation = capability.execute(
      capability.parseInput({ scopeKey: 'category', title: '常规分类' }),
      executionContext(),
    );
    revision = 'scope-revision-2';
    resolveQuery({ records: [{ id: 'category-a', title: '常规分类' }], total: 1 });

    await expect(invocation).rejects.toThrow('Navigator scope selection is no longer current');
    expect(query).toHaveBeenCalledWith({
      externalQueryValues: { organizationId: 'org-a' },
      navigatorHostModuleAlias: 'work.daily_report',
      navigatorTargetLevelKey: 'category',
      page: { pageNum: 1, pageSize: 20 },
      quickSearch: '常规分类',
    });
    expect(view.applyAssistantNavigatorSelection).not.toHaveBeenCalled();
  });

  it('does not advertise navigator selection when the page session exposes no switchable scope', () => {
    const view = viewFixture();
    view.assistantNavigatorScopes = vi.fn(() => []);

    expect(
      createModulePageAssistantSurface(view, vi.fn())
        .capabilities()
        .map(({ descriptor }) => descriptor.code),
    ).not.toContain('scope.select-navigator');
  });

  it('rejects a scope record whose only displayable value is its internal identifier', async () => {
    const view = viewFixture();
    const level = {
      descriptor: { key: 'organization', title: '机构' },
      tree: true,
      context: {
        abilities: {
          tree: () => ({
            tree: vi.fn().mockResolvedValue({
              records: [{ record: { id: 'guessed-internal-id' }, children: [] }],
            }),
          }),
        },
      },
    };
    view.assistantNavigatorScopes = vi.fn(() => [level]) as never;
    view.assistantNavigatorScopeRevision = vi.fn(() => 'scope-revision-1');
    view.navigatorExplorerQueryValues = vi.fn(() => undefined);
    view.selectedNavigatorRecords = {};
    view.applyAssistantNavigatorSelection = vi.fn(() => true);
    const capability = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'scope.select-navigator')!;

    await expect(
      capability.execute(
        capability.parseInput({ scopeKey: 'organization', title: 'guessed-internal-id' }),
        executionContext(),
      ),
    ).rejects.toThrow('title is not a unique exact match');
    expect(view.applyAssistantNavigatorSelection).not.toHaveBeenCalled();
  });

  it('opens standard create and visible-record edit sessions without exposing save', async () => {
    const view = viewFixture();
    view.editingRecord = { id: 'record-1', version: 2 };
    view.editorMode = 'view';
    view.context.can = vi.fn(() => true);
    view.prepareAssistantCreate = vi.fn(async () => () => ({
      editorMode: 'create' as const,
      recordId: undefined,
      editable: true,
      dirty: false,
    }));
    view.prepareAssistantEdit = vi.fn(async (recordId: string) => () => ({
      editorMode: 'edit' as const,
      recordId,
      editable: true,
      dirty: false,
    }));
    const snapshot = {
      mode: 'normal' as const,
      status: 'ready' as const,
      quickSearchEnabled: false,
      quickSearchFields: [],
      pageNum: 1,
      pageSize: 20,
      total: 1,
      totalKnown: true,
      rows: [{ id: 'record-2', cells: [] }],
      truncated: false,
    };
    view.listQueryController = {
      revision: () => 0,
      snapshot: () => snapshot,
      applyQuickSearch: vi.fn(),
      settle: vi.fn(async () => snapshot),
    };
    const capabilities = createModulePageAssistantSurface(view, vi.fn()).capabilities();
    const create = capabilities.find(({ descriptor }) => descriptor.code === 'record.start-create')!;
    const edit = capabilities.find(({ descriptor }) => descriptor.code === 'record.start-edit')!;

    await expect(create.execute(create.parseInput({}), executionContext())).resolves.toMatchObject({
      editorMode: 'create',
      editable: true,
    });
    await expect(
      edit.execute(edit.parseInput({ recordId: 'record-2' }), executionContext()),
    ).resolves.toMatchObject({ editorMode: 'edit', recordId: 'record-2', editable: true });
    expect(() => edit.parseInput({ recordId: 'record-outside-page' })).toThrow(
      'record.start-edit requires a recordId from the current page',
    );
    expect(capabilities.map(({ descriptor }) => descriptor.code)).not.toContain('record.save');
  });

  it('opens readonly details with view permission and never exposes draft writes', async () => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.context.can = vi.fn((action) => action === 'view');
    view.prepareAssistantView = vi.fn(async (recordId: string) => () => ({
      editorMode: 'view' as const,
      recordId,
      editable: false,
      dirty: false,
    }));
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const capabilities = surface.capabilities();
    const open = capabilities.find(({ descriptor }) => descriptor.code === 'record.open-view')!;
    expect(open.effect).toBe('page');
    await expect(
      open.execute(open.parseInput({ recordId: 'record-1' }), executionContext()),
    ).resolves.toMatchObject({ editorMode: 'view', editable: false, dirty: false });
    expect(view.prepareAssistantView).toHaveBeenCalledWith('record-1');
    expect(open.present?.({})).toMatchObject({ lines: ['当前为只读查看，未修改记录。'] });
    expect(() => open.parseInput({ recordId: 'outside' })).toThrow();
    expect(() => open.parseInput({ recordId: 'record-1', edit: true })).toThrow();
    for (const code of ['record.start-edit', 'form.patch-draft', 'form.prepare-save']) {
      expect(capabilities.map(({ descriptor }) => descriptor.code)).not.toContain(code);
    }
    view.pageEnhancement = { recordView: {} } as ModulePageSessionView['pageEnhancement'];
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain('record.open-view');
    view.pageEnhancement = undefined;
    view.editorMode = 'edit';
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain('record.open-view');
    view.editorMode = 'view';
    view.context.can = vi.fn(() => false);
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain('record.open-view');
  });

  it('prepares a child only through the selected standard tree session', async () => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.persistentTreeDetail = true;
    view.managedPageActions = false;
    view.prepareAssistantCreate = vi.fn(async () => () => ({
      editorMode: 'create' as const,
      recordId: undefined,
      editable: true,
      dirty: false,
    }));
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const child = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'record.start-create-child')!;
    expect(child).toBeDefined();
    await child.execute(child.parseInput({}), executionContext());
    expect(view.prepareAssistantCreate).toHaveBeenCalledWith({ asChildOfSelectedRecord: true });
    view.selectedRecord = undefined;
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
      'record.start-create-child',
    );
    view.selectedRecord = { id: 'record-1' };
    view.persistentTreeDetail = false;
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
      'record.start-create-child',
    );
    view.persistentTreeDetail = true;
    view.managedPageActions = true;
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
      'record.start-create-child',
    );
  });

  it('settles editor transitions before exposing their post-effect page state', async () => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.context.can = vi.fn((action: string) => action === 'create');
    view.prepareAssistantCreate = vi.fn(async () => () => ({
      editorMode: 'create' as const,
      recordId: undefined,
      editable: true,
      dirty: false,
    }));
    const settle = vi.fn(async () => {});
    view.settleAssistantPageState = settle;
    const create = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'record.start-create')!;
    let pendingSettlement: (() => Promise<void>) | undefined;
    const context = {
      ...executionContext(),
      cancellationSignal: new AbortController().signal,
      applyEffect<T>(effect: () => T, settlement?: () => Promise<void>) {
        const result = effect();
        pendingSettlement = settlement;
        return result;
      },
    };

    await create.execute(create.parseInput({}), context);
    await pendingSettlement?.();

    expect(settle).toHaveBeenCalledWith(context.cancellationSignal);
  });

  it('does not expose create before the page business scope is ready', () => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.context.can = vi.fn(() => true);
    view.recordCreationState = vi.fn(() => ({
      ready: false,
      reason: 'SCOPE_REQUIRED',
      message: '请选择机构',
    }));

    const capabilityCodes = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .map(({ descriptor }) => descriptor.code);

    expect(capabilityCodes).not.toContain('record.start-create');
  });

  it('invalidates a pending editor transition when the user changes context after it starts', async () => {
    const view = viewFixture();
    view.editingRecord = { id: 'record-1', version: 2 };
    view.editorMode = 'view';
    view.context.can = vi.fn((action: string) => action === 'create');
    let resolveCreate!: () => void;
    const commit = vi.fn(() => ({
      editorMode: 'create' as const,
      recordId: undefined,
      editable: true,
      dirty: false,
    }));
    view.prepareAssistantCreate = vi.fn(
      () =>
        new Promise<typeof commit>((resolve) => {
          resolveCreate = () => resolve(commit);
        }),
    );
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'page-1',
      contextRevision: () => modulePageAssistantContextRevision(view),
      surface: createModulePageAssistantSurface(view, vi.fn()),
    });
    registry.activate('page-1');
    const invocation = registry.invoke(
      { id: 'create-1', code: 'record.start-create', input: {} },
      registry.snapshot()!.token,
    );
    await Promise.resolve();
    view.assistantContextRevision += 1;
    resolveCreate();

    await expect(invocation).rejects.toThrow('Assistant invocation no longer matches');
    expect(commit).not.toHaveBeenCalled();
  });

  it('settles an asynchronous query effect before binding its post-effect revision', async () => {
    const view = viewFixture();
    let revision = 0;
    const snapshot = {
      mode: 'normal' as const,
      status: 'ready' as const,
      quickSearchEnabled: true,
      quickSearchFields: [{ name: 'title', title: 'Title', valueType: 'STRING' as const }],
      pageNum: 1,
      pageSize: 20,
      total: 0,
      totalKnown: true,
      rows: [],
      truncated: false,
    };
    view.listQueryController = {
      revision: () => revision,
      snapshot: () => snapshot,
      applyQuickSearch: vi.fn(async () => {
        revision += 1;
        await Promise.resolve();
        return { ...snapshot, appliedQuickSearch: 'daily' };
      }),
      settle: vi.fn(async () => ({ ...snapshot, appliedQuickSearch: 'daily' })),
    };
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'page-1',
      contextRevision: () => modulePageAssistantContextRevision(view),
      surface: createModulePageAssistantSurface(view, vi.fn()),
    });
    registry.activate('page-1');
    const token = registry.snapshot()!.token;

    await expect(
      registry.invoke(
        { id: 'query-1', code: 'query.apply-quick-search', input: { keyword: 'daily' } },
        token,
      ),
    ).resolves.toEqual({
      value: expect.objectContaining({ appliedQuickSearch: 'daily' }),
      contextChanged: true,
    });
  });

  it('does not expose quick-search mutation when the standard list disables it', () => {
    const view = viewFixture();
    view.listQueryController = {
      revision: () => 1,
      snapshot: () => ({
        mode: 'normal',
        status: 'ready',
        quickSearchEnabled: false,
        quickSearchFields: [],
        pageNum: 1,
        pageSize: 20,
        total: 0,
        totalKnown: true,
        rows: [],
        truncated: false,
      }),
      applyQuickSearch: vi.fn(),
      settle: vi.fn(async () => view.listQueryController!.snapshot()),
    };

    const capabilityCodes = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .map(({ descriptor }) => descriptor.code);

    expect(capabilityCodes).toContain('query.describe');
    expect(capabilityCodes).not.toContain('query.apply-quick-search');
  });

  it('reads only declared detail fields without requiring an edit session and invalidates closed details', async () => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.selectedRecord = {
      id: 'record-1',
      version: 2,
      remark: '正式备注',
      hidden: 'secret',
      described: 'private',
      password: 'password-secret',
    };
    view.editingRecord = { id: 'record-1', remark: 'stale draft' };
    view.detailDisplayFields = new Map<
      string,
      import('@muyun/platform-components').RecordFormFieldDescriptor
    >([
      ['remark', { fieldRef: { fieldName: 'remark' }, label: '备注' }],
      ['hidden', { fieldRef: { fieldName: 'hidden' }, assistantPolicy: 'HIDDEN' }],
      ['described', { fieldRef: { fieldName: 'described' }, assistantPolicy: 'DESCRIBE' }],
      [
        'password',
        {
          fieldRef: { fieldName: 'password' },
          fieldControl: { alias: 'password', rendererType: 'INPUT', valueShape: 'SCALAR' },
        },
      ],
    ]);
    view.recordDetailReady = vi.fn(() => true);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const capabilities = surface.capabilities();
    expect(capabilities.map(({ descriptor }) => descriptor.code)).not.toContain('form.patch-draft');
    const describe = capabilities.find(({ descriptor }) => descriptor.code === 'form.describe')!;
    const result = await describe.execute({}, executionContext());
    expect(result).toMatchObject({
      editable: false,
      fields: [
        { fieldName: 'remark', currentValue: '正式备注', assistantWritable: false },
        { fieldName: 'described', assistantWritable: false },
      ],
    });
    expect(JSON.stringify(result)).not.toMatch(/secret|private|stale draft/);
    expect(surface.describe().facts.currentForm).toMatchObject({
      fields: (result as { fields: unknown[] }).fields,
      source: 'saved-record',
    });
    expect(JSON.stringify(surface.describe().facts.currentForm)).not.toMatch(/secret|private|stale draft/);
    expect(view.updateDraftFields).not.toHaveBeenCalled();
    view.recordDetailReady = () => false;
    expect(surface.describe().facts.currentForm).toBeUndefined();
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain('form.describe');
    await expect(describe.execute({}, executionContext())).rejects.toThrow('不可读取');
  });

  it('projects only current authorized display values for departed-page observations', () => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.selectedRecord = {
      id: 'private-id',
      version: 42,
      remark: '正式备注',
      hidden: 'secret',
      described: 'private',
      password: 'password-secret',
      customer: 'reference-id',
      customerTitle: '晴岚文具店',
    };
    view.detailDisplayFields = new Map([
      ['remark', { fieldRef: { fieldName: 'remark' }, label: '备注' }],
      ['hidden', { fieldRef: { fieldName: 'hidden' }, assistantPolicy: 'HIDDEN' }],
      ['described', { fieldRef: { fieldName: 'described' }, assistantPolicy: 'DESCRIBE' }],
      [
        'password',
        {
          fieldRef: { fieldName: 'password' },
          fieldControl: { alias: 'password', rendererType: 'INPUT', valueShape: 'SCALAR' },
        },
      ],
    ]);
    view.recordDetailReady = () => true;
    view.listQueryController = {
      revision: () => 1,
      snapshot: () => ({
        mode: 'normal',
        status: 'ready',
        quickSearchEnabled: true,
        appliedQuickSearch: '',
        quickSearchFields: [],
        pageNum: 1,
        pageSize: 20,
        total: 100,
        totalKnown: true,
        truncated: true,
        rows: [
          {
            id: 'list-private-id',
            cells: [
              { fieldName: 'remark', title: '备注', value: '列表备注' },
              { fieldName: 'hidden', title: '保密', value: 'secret' },
              { fieldName: 'id', title: '内部标识', value: 'explicit-id' },
            ],
          },
        ],
      }),
      applyQuickSearch: vi.fn(),
      settle: vi.fn(),
    };
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const text = surface.observationSummary!()!;
    expect(text).toContain('来源页面：Daily report');
    expect(text).toContain('备注：正式备注');
    expect(text).toContain('备注：列表备注');
    expect(text).toContain('观察已截断');
    expect(text).not.toMatch(
      /secret|private|reference-id|explicit-id|stale draft|assistantWritable|capability/,
    );
    expect(view.listQueryController!.settle).not.toHaveBeenCalled();
    view.editorMode = 'edit';
    expect(surface.observationSummary!()).toBeUndefined();
    view.editorMode = 'view';
    view.recordDetailReady = () => false;
    view.listQueryController = undefined;
    expect(surface.observationSummary!()).toBeUndefined();
  });

  it('bounds the total current values projected for a large form', async () => {
    const view = viewFixture();
    const draft = { ...view.editingRecord } as Record<string, unknown>;
    for (let index = 0; index < 5; index += 1) {
      const fieldName = `longText${index}`;
      draft[fieldName] = 'x'.repeat(2_000);
      view.formFields.set(fieldName, {
        fieldName,
        label: `Long text ${index}`,
        required: false,
        readOnly: false,
        visible: true,
        controlType: 'text',
        columnSpan: 1,
        hasOption: false,
      } as never);
    }
    view.editingRecord = draft;
    const describe = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'form.describe')!;

    const description = (await describe.execute(describe.parseInput({}), executionContext())) as {
      currentValuesTruncated: boolean;
      fields: Array<{ fieldName: string; currentValue?: unknown }>;
    };

    expect(description.currentValuesTruncated).toBe(true);
    expect(
      description.fields.filter(
        ({ fieldName, currentValue }) => fieldName.startsWith('longText') && currentValue !== undefined,
      ),
    ).toHaveLength(3);
  });

  it('does not expose record editing while the list is in recycle-bin mode', () => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.editingRecord = { id: 'deleted-record' };
    view.context.can = vi.fn(() => true);
    view.listQueryController = {
      revision: () => 0,
      snapshot: () => ({
        mode: 'recycleBin',
        status: 'ready',
        quickSearchEnabled: false,
        quickSearchFields: [],
        pageNum: 1,
        pageSize: 20,
        total: 1,
        totalKnown: true,
        rows: [{ id: 'deleted-record', cells: [] }],
        truncated: false,
      }),
      applyQuickSearch: vi.fn(),
      settle: vi.fn(async () => view.listQueryController!.snapshot()),
    };

    const capabilityCodes = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .map(({ descriptor }) => descriptor.code);
    expect(capabilityCodes).not.toContain('record.start-edit');
    expect(capabilityCodes).not.toContain('record.start-create');
  });

  it('does not expose editor transitions from a failed edit session', () => {
    const view = viewFixture();
    view.editorMode = 'edit';
    view.editingRecord = undefined;
    view.detailLoading = false;
    view.detailLoadFailed = true;
    view.context.can = vi.fn(() => true);

    const capabilityCodes = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .map(({ descriptor }) => descriptor.code);

    expect(capabilityCodes).not.toContain('record.start-create');
    expect(capabilityCodes).not.toContain('record.start-edit');
  });

  it('hides password fields and rejects direct reference identifiers', async () => {
    const view = viewFixture();
    view.formFields.set('apiKey', {
      fieldName: 'apiKey',
      label: 'API key',
      required: true,
      readOnly: false,
      visible: true,
      controlType: 'text',
      fieldControl: { alias: 'password' },
      columnSpan: 1,
      hasOption: false,
    } as never);
    view.formFields.set('ownerId', {
      fieldName: 'ownerId',
      label: 'Owner',
      required: false,
      readOnly: false,
      visible: true,
      controlType: 'recordPicker',
      reference: { cardinality: 'ONE', targetModuleAlias: 'platform.user' },
      columnSpan: 1,
      hasOption: false,
    } as never);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.describe')!;
    const patch = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;

    const description = (await describe.execute(describe.parseInput({}), executionContext())) as {
      fields: Array<{ fieldName: string; assistantWritable: boolean }>;
    };
    expect(description.fields).not.toContainEqual(expect.objectContaining({ fieldName: 'apiKey' }));
    expect(description.fields).toContainEqual(
      expect.objectContaining({ fieldName: 'ownerId', assistantWritable: false }),
    );
    await expect(
      patch.execute(
        patch.parseInput({ changes: [{ fieldName: 'ownerId', value: 'guessed-id' }] }),
        executionContext(),
      ),
    ).rejects.toThrow('Form field is not editable by the assistant: ownerId');
  });

  it.each([
    { title: '详情授权名称', expected: '详情授权名称' },
    { title: undefined, expected: '已选择（名称暂不可用）' },
  ])('reads detail reference projection $title without querying candidates', async ({ title, expected }) => {
    const view = referenceViewFixture([]);
    view.formFields.get('tenantId')!.reference!.titleField = 'tenantTitle';
    view.editorMode = 'view';
    view.recordDetailReady = () => true;
    view.detailDisplayFields = view.formFields;
    view.selectedRecord = { id: 'record-1', tenantId: 'tenant-internal', tenantTitle: title };
    const provider = view.referencePickerConfigs.tenantId!.provider!;
    vi.mocked(provider.resolve).mockResolvedValue([]);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.describe')!;
    const result = await describe.execute({}, executionContext());
    expect(result).toMatchObject({
      editable: false,
      currentValuesTruncated: false,
      fields: expect.arrayContaining([
        expect.objectContaining({ fieldName: 'tenantId', currentValue: expected, assistantWritable: false }),
      ]),
    });
    expect(provider.resolve).not.toHaveBeenCalled();
    expect(provider.searchPage).not.toHaveBeenCalled();
    expect(JSON.stringify(result)).not.toContain('tenant-internal');
    expect(view.updateDraftReference).not.toHaveBeenCalled();
  });

  it('reads authorized reference labels without reselecting or exposing candidate internals', async () => {
    const view = referenceViewFixture([]);
    view.formFields.get('tenantId')!.reference!.titleField = 'tenantTitle';
    view.selectedRecord = { id: 'record-1', tenantId: 'previous-tenant', tenantTitle: '旧投影名称' };
    view.editingRecord!.tenantId = 'tenant-internal';
    view.editingRecord!.tenantTitle = '旧投影名称';
    const resolve = vi.fn(async () => [
      { id: 'tenant-internal', title: '示范租户', subtitle: '华东', projections: { secret: 'private' } },
    ]);
    view.referencePickerConfigs.tenantId!.provider!.resolve = resolve;
    const describe = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'form.describe')!;
    const result = await describe.execute({}, executionContext());
    expect(resolve).toHaveBeenCalledWith(['tenant-internal']);
    expect(JSON.stringify(result)).toContain('示范租户');
    expect(JSON.stringify(result)).not.toMatch(/tenant-internal|private|secret|旧投影名称/);
    expect(view.updateDraftReference).not.toHaveBeenCalled();
    view.formFields.get('tenantId')!.assistantPolicy = 'DESCRIBE';
    resolve.mockClear();
    expect(JSON.stringify(await describe.execute({}, executionContext()))).not.toContain('示范租户');
    expect(resolve).not.toHaveBeenCalled();
  });

  it('bounds reference reads, keeps other facts on resolution failure and rejects stale reads', async () => {
    const view = referenceViewFixture([]);
    view.editingRecord!.tenantId = Array.from({ length: 21 }, (_, i) => `internal-${i}`);
    const resolve = vi.fn<() => Promise<Array<{ id: string; title: string }>>>();
    view.referencePickerConfigs.tenantId!.provider!.resolve = resolve;
    const describe = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'form.describe')!;
    expect(await describe.execute({}, executionContext())).toMatchObject({ currentValuesTruncated: true });
    expect(resolve).not.toHaveBeenCalled();
    view.editingRecord!.tenantId = 'internal-1';
    resolve.mockRejectedValueOnce(new Error('private transport diagnostic'));
    const result = await describe.execute({}, executionContext());
    expect(result).toMatchObject({
      fields: expect.arrayContaining([
        expect.objectContaining({ fieldName: 'tenantId', currentValueUnavailable: true }),
        expect.objectContaining({ fieldName: 'summary', currentValue: 'before' }),
      ]),
    });
    expect(JSON.stringify(result)).not.toMatch(/private transport|internal-1/);
    let finish!: (value: Array<{ id: string; title: string }>) => void;
    resolve.mockImplementationOnce(
      () =>
        new Promise((done) => {
          finish = done;
        }),
    );
    const pending = describe.execute({}, executionContext());
    view.assistantContextRevision += 1;
    finish([{ id: 'internal-1', title: '旧范围名称' }]);
    await expect(pending).rejects.toThrow('表单或范围已变化');
  });

  it('searches authorized reference candidates and applies only an opaque searched selection', async () => {
    const view = viewFixture();
    const candidate = {
      id: 'tenant-1',
      title: '示范租户',
      subtitle: ' 华东业务 '.trim(),
      projections: { privateToken: 'never-send-this', ownerId: 'owner-internal-1' },
      affectPatch: { tenantName: '示范租户' },
    };
    const searchPage = vi.fn().mockResolvedValue({ records: [candidate], total: 1 });
    view.formFields.set('tenantId', {
      fieldName: 'tenantId',
      label: 'Tenant',
      required: false,
      readOnly: false,
      visible: true,
      controlType: 'recordPicker',
      reference: { cardinality: 'ONE', targetModuleAlias: 'iam.tenant' },
      columnSpan: 1,
      hasOption: false,
    } as never);
    view.referencePickerConfigs = {
      tenantId: {
        provider: {
          identity: {
            targetModuleAlias: 'iam.tenant',
            source: { kind: 'targetReference', id: 'tenant-reference' },
          },
          searchPage,
          resolve: vi.fn(),
        },
      },
    } as never;
    expect(view.referencePickerConfigs.tenantId).toBeDefined();
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.describe')!;
    const search = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.search-options')!;
    expect(() => search.parseInput({ fieldName: 'tenantId', keyword: '', recordId: 'forged' })).toThrow();
    const patch = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.patch-draft')!;

    const description = (await describe.execute(describe.parseInput({}), executionContext())) as {
      fields: Array<Record<string, unknown>>;
    };
    expect(description.fields).toContainEqual(
      expect.objectContaining({
        fieldName: 'tenantId',
        assistantWritable: true,
        assistantWriteMode: 'referenceSelection',
        referenceCardinality: 'ONE',
        referenceTargetModuleAlias: 'iam.tenant',
      }),
    );

    const result = (await search.execute(
      search.parseInput({ fieldName: 'tenantId', keyword: '示范' }),
      executionContext(),
    )) as { options: Array<{ selectionKey: string; title: string }> };
    const selectionKey = result.options[0]!.selectionKey;

    expect(searchPage).toHaveBeenCalledWith({
      keyword: '示范',
      pageNum: 1,
      pageSize: 10,
      scope: { selections: [] },
    });
    expect(result.options).toEqual([{ selectionKey, title: '示范租户', subtitle: '华东业务' }]);
    expect(JSON.stringify(result)).not.toContain('never-send-this');
    expect(JSON.stringify(result)).not.toContain('owner-internal-1');
    expect(JSON.stringify(result)).not.toContain('tenant-1');
    await expect(
      patch.execute(patch.parseInput({ selectionKey: 'guessed-id' }), executionContext()),
    ).rejects.toThrow('Reference selection is no longer available');

    expect(await patch.execute(patch.parseInput({ selectionKey }), executionContext())).toEqual({
      changedField: 'tenantId',
      selectedTitle: '示范租户',
      selectedSubtitle: '华东业务',
    });
    expect(view.updateDraftReference).toHaveBeenCalledWith('tenantId', candidate, 'assistant');
  });

  it('invalidates searched reference selections when the page context changes', async () => {
    const view = viewFixture();
    view.formFields.set('tenantId', {
      fieldName: 'tenantId',
      label: 'Tenant',
      required: false,
      readOnly: false,
      visible: true,
      controlType: 'recordPicker',
      reference: { cardinality: 'ONE', targetModuleAlias: 'iam.tenant' },
      columnSpan: 1,
      hasOption: false,
    } as never);
    view.referencePickerConfigs = {
      tenantId: {
        provider: {
          identity: {
            targetModuleAlias: 'iam.tenant',
            source: { kind: 'targetReference', id: 'tenant-reference' },
          },
          searchPage: vi.fn().mockResolvedValue({
            records: [{ id: 'tenant-1', title: '示范租户' }],
            total: 1,
          }),
          resolve: vi.fn(),
        },
      },
    } as never;
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const search = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.search-options')!;
    const patch = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.patch-draft')!;
    const result = (await search.execute(
      search.parseInput({ fieldName: 'tenantId', keyword: '示范' }),
      executionContext(),
    )) as { options: Array<{ selectionKey: string }> };

    view.assistantContextRevision += 1;

    await expect(
      patch.execute(patch.parseInput({ selectionKey: result.options[0]!.selectionKey }), executionContext()),
    ).rejects.toThrow('Reference selection is no longer available');
    expect(view.updateDraftReference).not.toHaveBeenCalled();
  });

  it('resolves and patches a unique exact reference title through the standard picker source', async () => {
    const candidate = {
      id: 'tenant-1',
      title: 'Demo Tenant',
      affectPatch: { tenantName: 'Demo Tenant' },
    };
    const view = referenceViewFixture([candidate]);
    const resolveAndPatch = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.resolve-and-patch')!;

    const result = await resolveAndPatch.execute(
      resolveAndPatch.parseInput({ fieldName: 'tenantId', title: '  demo tenant  ' }),
      executionContext(),
    );

    const provider = view.referencePickerConfigs?.tenantId?.provider;
    if (!provider) throw new Error('reference provider fixture is missing');
    expect(provider.searchPage).toHaveBeenCalledWith({
      keyword: 'demo tenant',
      pageNum: 1,
      pageSize: 10,
      scope: { selections: [] },
    });
    expect(view.updateDraftReference).toHaveBeenCalledWith('tenantId', candidate, 'assistant');
    expect(result).toEqual({ changedField: 'tenantId', selectedTitle: 'Demo Tenant' });
  });

  it('does not patch a reference when text resolution is fuzzy, ambiguous, or identifier-only', async () => {
    const cases = [
      { records: [{ id: 'tenant-1', title: 'Demo Tenant' }], total: 1, title: 'Demo' },
      {
        records: [
          { id: 'tenant-1', title: 'Demo Tenant' },
          { id: 'tenant-2', title: 'Demo Tenant' },
        ],
        total: 2,
        title: 'Demo Tenant',
      },
      {
        records: [{ id: 'tenant-1', title: 'tenant-1', identifierFallback: true }],
        total: 1,
        title: 'tenant-1',
      },
    ];

    for (const testCase of cases) {
      const view = referenceViewFixture([]);
      const provider = view.referencePickerConfigs?.tenantId?.provider;
      if (!provider) throw new Error('reference provider fixture is missing');
      provider.searchPage = vi.fn().mockResolvedValue(testCase);
      const resolveAndPatch = createModulePageAssistantSurface(view, vi.fn())
        .capabilities()
        .find(({ descriptor }) => descriptor.code === 'reference.resolve-and-patch')!;

      await expect(
        resolveAndPatch.execute(
          resolveAndPatch.parseInput({ fieldName: 'tenantId', title: testCase.title }),
          executionContext(),
        ),
      ).rejects.toThrow('Reference title is not a unique exact match');
      expect(view.updateDraftReference).not.toHaveBeenCalled();
    }
  });

  it('invalidates an earlier searched selection when a later deterministic resolution starts', async () => {
    const view = referenceViewFixture([{ id: 'tenant-1', title: 'Demo Tenant' }]);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const search = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.search-options')!;
    const resolveAndPatch = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.resolve-and-patch')!;
    const patch = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.patch-draft')!;
    const searchResult = (await search.execute(
      search.parseInput({ fieldName: 'tenantId', keyword: 'Demo' }),
      executionContext(),
    )) as { options: Array<{ selectionKey: string }> };
    const provider = view.referencePickerConfigs?.tenantId?.provider;
    if (!provider) throw new Error('reference provider fixture is missing');
    provider.searchPage = vi.fn().mockResolvedValue({ records: [], total: 0 });

    await expect(
      resolveAndPatch.execute(
        resolveAndPatch.parseInput({ fieldName: 'tenantId', title: 'Missing Tenant' }),
        executionContext(),
      ),
    ).rejects.toThrow('No reference candidates matched this title');
    await expect(
      patch.execute(
        patch.parseInput({ selectionKey: searchResult.options[0]!.selectionKey }),
        executionContext(),
      ),
    ).rejects.toThrow('Reference selection is no longer available');
    expect(view.updateDraftReference).not.toHaveBeenCalled();
  });

  it('does not expose identifier fallback titles as reference candidates', async () => {
    const view = referenceViewFixture([
      { id: 'internal-tenant-id', title: 'internal-tenant-id', identifierFallback: true },
      { id: 'tenant-2', title: '安全标题' },
    ]);
    const search = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.search-options')!;

    const result = await search.execute(
      search.parseInput({ fieldName: 'tenantId', keyword: '' }),
      executionContext(),
    );

    expect(result).toEqual(
      expect.objectContaining({
        options: [expect.objectContaining({ title: '安全标题' })],
        truncated: true,
      }),
    );
    expect(JSON.stringify(result)).not.toContain('internal-tenant-id');
  });

  it('does not let a late reference search replace selections from a newer search', async () => {
    let resolveFirst!: (value: { records: Array<{ id: string; title: string }>; total: number }) => void;
    let resolveSecond!: (value: { records: Array<{ id: string; title: string }>; total: number }) => void;
    const first = new Promise<{ records: Array<{ id: string; title: string }>; total: number }>((resolve) => {
      resolveFirst = resolve;
    });
    const second = new Promise<{ records: Array<{ id: string; title: string }>; total: number }>(
      (resolve) => {
        resolveSecond = resolve;
      },
    );
    const view = referenceViewFixture([]);
    const provider = view.referencePickerConfigs?.tenantId?.provider;
    if (!provider) throw new Error('reference provider fixture is missing');
    provider.searchPage = vi.fn().mockReturnValueOnce(first).mockReturnValueOnce(second);
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const olderSearch = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.search-options')!;
    const newerSearch = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.search-options')!;

    const olderPending = olderSearch.execute(
      olderSearch.parseInput({ fieldName: 'tenantId', keyword: '旧' }),
      executionContext(),
    );
    const newerPending = newerSearch.execute(
      newerSearch.parseInput({ fieldName: 'tenantId', keyword: '新' }),
      executionContext(),
    );
    resolveSecond({ records: [{ id: 'new-id', title: '新候选' }], total: 1 });
    const newerResult = (await newerPending) as { options: Array<{ selectionKey: string }> };
    resolveFirst({ records: [{ id: 'old-id', title: '旧候选' }], total: 1 });

    await expect(olderPending).rejects.toThrow('Reference search is no longer current');
    const patch = surface
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.patch-draft')!;
    await patch.execute(
      patch.parseInput({ selectionKey: newerResult.options[0]!.selectionKey }),
      executionContext(),
    );
    expect(view.updateDraftReference).toHaveBeenCalledWith(
      'tenantId',
      expect.objectContaining({ id: 'new-id' }),
      'assistant',
    );
  });

  it('exposes authorized tree queries and blocks scoped trees missing their dependency', () => {
    const view = referenceViewFixture([]);
    const tenantField = view.formFields.get('tenantId')!;
    view.formFields.set('tenantId', {
      ...tenantField,
      reference: { ...tenantField.reference!, pickerMode: 'TREE' },
    });

    const capabilityCodes = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .map(({ descriptor }) => descriptor.code);

    expect(capabilityCodes).toContain('reference.search-options');
    expect(capabilityCodes).toContain('reference.patch-draft');

    const regularView = referenceViewFixture([]);
    regularView.referencePickerConfigs = {
      ...regularView.referencePickerConfigs,
      tenantId: {
        ...regularView.referencePickerConfigs?.tenantId,
        scopedTree: { disabled: true } as never,
      },
    } as never;
    const scopedCapabilityCodes = createModulePageAssistantSurface(regularView, vi.fn())
      .capabilities()
      .map(({ descriptor }) => descriptor.code);
    expect(scopedCapabilityCodes).not.toContain('reference.search-options');
    expect(scopedCapabilityCodes).not.toContain('reference.patch-draft');
  });

  it('rejects a provider response that introduces scoped navigation', async () => {
    const view = referenceViewFixture([]);
    const provider = view.referencePickerConfigs?.tenantId?.provider;
    if (!provider) throw new Error('reference provider fixture is missing');
    provider.searchPage = vi.fn().mockResolvedValue({
      records: [],
      total: 0,
      navigation: [{ id: 'region', title: 'Region', items: [] }],
    });
    const search = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'reference.search-options')!;

    await expect(
      search.execute(search.parseInput({ fieldName: 'tenantId', keyword: '' }), executionContext()),
    ).rejects.toThrow('Reference field requires scoped navigation');
  });

  it('validates values with the standard field type and declared option candidates', async () => {
    const view = viewFixture();
    view.formFields.set('workDate', {
      fieldName: 'workDate',
      label: 'Work date',
      required: true,
      readOnly: false,
      visible: true,
      controlType: 'dateInput',
      fieldControl: { alias: 'date', rendererType: 'DATE', valueShape: 'SCALAR' },
      valueType: 'DATE',
      columnSpan: 1,
      hasOption: false,
    } as never);
    view.formFields.set('status', {
      fieldName: 'status',
      label: 'Status',
      required: true,
      readOnly: false,
      visible: true,
      controlType: 'select',
      fieldControl: { alias: 'select', rendererType: 'SELECT', valueShape: 'SCALAR' },
      option: {
        selectionMode: 'SINGLE',
        binding: { sourceType: 'enum', source: 'Status' },
        inlineItems: [{ code: 'DONE', title: 'Done', enabled: true }],
      },
      columnSpan: 1,
      hasOption: true,
    } as never);
    view.formFields.set('submittedAt', {
      fieldName: 'submittedAt',
      label: 'Submitted at',
      required: true,
      readOnly: false,
      visible: true,
      controlType: 'dateTimeInput',
      fieldControl: { alias: 'datetime', rendererType: 'DATETIME', valueShape: 'SCALAR' },
      valueType: 'TIMESTAMP',
      columnSpan: 1,
      hasOption: false,
    } as never);
    const patch = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;

    expect(() =>
      patch.parseInput({
        changes: [
          { fieldName: 'status', value: 'DONE' },
          { fieldName: 'status', value: 'DONE' },
        ],
      }),
    ).toThrow('form.patch-draft field names must be unique');

    await expect(
      patch.execute(
        patch.parseInput({ changes: [{ fieldName: 'workDate', value: '2026-02-30' }] }),
        executionContext(),
      ),
    ).rejects.toThrow('Invalid value for form field: workDate');
    await expect(
      patch.execute(
        patch.parseInput({ changes: [{ fieldName: 'status', value: 'INVENTED' }] }),
        executionContext(),
      ),
    ).rejects.toThrow('Invalid value for form field: status');
    await expect(
      patch.execute(
        patch.parseInput({ changes: [{ fieldName: 'submittedAt', value: '2026-02-30T12:00' }] }),
        executionContext(),
      ),
    ).rejects.toThrow('Invalid value for form field: submittedAt');
    await patch.execute(
      patch.parseInput({
        changes: [
          { fieldName: 'status', value: 'DONE' },
          { fieldName: 'workDate', value: '2026-09-19' },
        ],
      }),
      executionContext(),
    );
    expect(view.updateDraftFields).toHaveBeenCalledWith(
      [
        { fieldName: 'status', value: 'DONE' },
        { fieldName: 'workDate', value: '2026-09-19' },
      ],
      'assistant',
    );
  });
});

function executionContext() {
  return {
    signal: new AbortController().signal,
    isCurrent: () => true,
    commitInternalState<T>(commit: () => T) {
      return commit();
    },
    applyEffect<T>(effect: () => T) {
      return effect();
    },
  };
}

function referenceViewFixture(
  records: Array<{
    id: string;
    title: string;
    identifierFallback?: boolean;
  }>,
): ModulePageSessionView {
  const view = viewFixture();
  view.formFields.set('tenantId', {
    fieldName: 'tenantId',
    label: 'Tenant',
    required: false,
    readOnly: false,
    visible: true,
    controlType: 'recordPicker',
    reference: { cardinality: 'ONE', targetModuleAlias: 'iam.tenant' },
    columnSpan: 1,
    hasOption: false,
  } as never);
  view.referencePickerConfigs = {
    tenantId: {
      provider: {
        identity: {
          targetModuleAlias: 'iam.tenant',
          source: { kind: 'targetReference', id: 'tenant-reference' },
        },
        searchPage: vi.fn().mockResolvedValue({ records, total: records.length }),
        resolve: vi.fn(),
      },
    },
  } as never;
  return view;
}

it('separates field description, value projection and draft writing policies', async () => {
  const view = viewFixture();
  view.formFields.set('summary', { ...view.formFields.get('summary')!, assistantPolicy: 'DESCRIBE' });
  view.formFields.set('computed', { ...view.formFields.get('computed')!, assistantPolicy: 'HIDDEN' });
  const surface = createModulePageAssistantSurface(view, vi.fn());
  const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.describe')!;
  const result = await describe.execute({}, executionContext());
  expect(JSON.stringify(result)).toContain('summary');
  expect(JSON.stringify(result)).not.toContain('before');
  expect(JSON.stringify(result)).not.toContain('computed');
  const patch = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;
  await expect(
    patch.execute({ changes: [{ fieldName: 'summary', value: 'no' }] }, executionContext()),
  ).rejects.toThrow('not editable');
});

it('reports actual direct and derived draft changes without exposing hidden values', async () => {
  const view = viewFixture();
  view.updateDraftFields = vi.fn(() => {
    view.editingRecord = { ...view.editingRecord, summary: 'after', computed: 'derived' };
  });
  const surface = createModulePageAssistantSurface(view, vi.fn());
  const patch = surface.capabilities().find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;
  const result = await patch.execute(
    { changes: [{ fieldName: 'summary', value: 'after' }] },
    executionContext(),
  );
  expect(result).toMatchObject({
    draftSummary: {
      saved: false,
      changes: [
        { fieldName: 'summary', source: 'assistant', before: 'before', after: 'after' },
        { fieldName: 'computed', source: 'derived', before: 'old', after: 'derived' },
      ],
    },
  });
});

it.each(['enum', 'dictionary'] as const)(
  'shows option titles in draft receipts without changing %s wire values',
  async (sourceType) => {
    const view = viewFixture();
    view.formFields.set('status', {
      fieldName: 'status',
      label: '状态',
      controlType: 'select',
      fieldControl: { alias: 'select', rendererType: 'SELECT', valueShape: 'SCALAR' },
      option: {
        selectionMode: 'SINGLE',
        binding: { sourceType, source: 'Status' },
        inlineItems: [
          { code: 'OLD', title: '历史状态', enabled: false },
          { code: 'DONE', title: '已完成', enabled: true },
        ],
      },
    } as never);
    view.editingRecord = { ...view.editingRecord, status: 'OLD' };
    view.updateDraftFields = vi.fn((changes) => {
      for (const { fieldName, value } of changes) view.editingRecord![fieldName] = value;
    });
    const patch = createModulePageAssistantSurface(view, vi.fn())
      .capabilities()
      .find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;
    const result = await patch.execute(
      patch.parseInput({ changes: [{ fieldName: 'status', value: 'DONE' }] }),
      executionContext(),
    );
    expect(view.updateDraftFields).toHaveBeenCalledWith(
      [{ fieldName: 'status', value: 'DONE' }],
      'assistant',
    );
    expect(patch.present!(result).lines).toContain('状态：历史状态 → 已完成');
  },
);

it('lists tenant candidates without selecting one or exposing record identifiers', async () => {
  const view = viewFixture();
  view.recordCreationState = () => ({ ready: false, reason: 'TENANT_REQUIRED', message: '请先选择租户' });
  const query = vi.fn().mockResolvedValue({
    records: [{ id: 'private-id', title: 'Demo', alias: 'demo', secret: 'hidden' }],
    total: 25,
  });
  const changeTenantScope = vi.fn();
  const selected = { value: undefined as { id: string } | undefined };
  const surface = createModulePageAssistantSurface(view, vi.fn(), undefined, {
    blocked: { value: false },
    selected,
    tenantScopeExplorerVisible: { value: true },
    tenantScopeContext: { value: { crud: { query } } },
    changeTenantScope,
  } as never);
  expect(surface.describe().facts).toMatchObject({ creation: { reason: 'TENANT_REQUIRED' }, tenant: null });
  const search = surface.capabilities().find(({ descriptor }) => descriptor.code === 'scope.search')!;
  const result = await search.execute(search.parseInput({ scopeKey: 'tenant', page: 2 }), executionContext());
  expect(query).toHaveBeenCalledWith({ page: { pageNum: 2, pageSize: 20 } });
  expect(result).toMatchObject({ candidates: [{ title: 'Demo', label: 'Demo demo' }], hasMore: false });
  expect(JSON.stringify(result)).not.toMatch(/private-id|hidden/);
  // The next user turn contains only the clicked label. Its live surface must retain the lookup key.
  expect(surface.describe().facts).toMatchObject({
    scopeCandidates: [
      {
        scopeKey: 'tenant',
        selectionKey: expect.any(String),
        title: 'Demo',
        label: 'Demo demo',
      },
    ],
  });
  expect(JSON.stringify(surface.describe().facts)).not.toMatch(/private-id|hidden/);
  expect(changeTenantScope).not.toHaveBeenCalled();
  expect(() => search.parseInput({ scopeKey: 'unknown' })).toThrow();
  const select = surface
    .capabilities()
    .find(({ descriptor }) => descriptor.code === 'scope.select-candidate')!;
  const key = (result as { candidates: Array<{ selectionKey: string }> }).candidates[0]!.selectionKey;
  expect(select.descriptor.inputSchema).toMatchObject({
    properties: { selectionKey: { enum: [key] } },
  });
  // Repeating a lookup must not invalidate the same authorized candidate from an earlier tool result.
  const repeated = await search.execute(
    search.parseInput({ scopeKey: 'tenant', page: 2 }),
    executionContext(),
  );
  expect(repeated).toMatchObject({ candidates: [{ selectionKey: key }] });
  await select.execute(select.parseInput({ selectionKey: key }), executionContext());
  expect(query).toHaveBeenCalledTimes(2);
  expect(changeTenantScope).toHaveBeenCalledWith(expect.objectContaining({ id: 'private-id' }));
  selected.value = { id: 'different-tenant' };
  expect(surface.describe().facts).toMatchObject({ scopeCandidates: [] });
  await expect(select.execute(select.parseInput({ selectionKey: key }), executionContext())).rejects.toThrow(
    'expired',
  );
  expect(changeTenantScope).toHaveBeenCalledTimes(1);
});

it.each(['HIDDEN', 'DESCRIBE'] as const)(
  'protects display-only explorer values with %s policy in list and tree capabilities',
  async (assistantPolicy) => {
    const view = viewFixture();
    view.editorMode = 'view';
    view.runtimePage = {
      explorer: { titleField: 'summary', secondaryField: 'privateValue' },
      detail: {
        display: { fields: [{ fieldRef: { fieldName: 'privateValue' }, assistantPolicy }] },
        editor: { fields: [{ fieldRef: { fieldName: 'summary' } }] },
      },
    } as NonNullable<ModulePageSessionView['runtimePage']>;
    expect(view.formFields.has('privateValue')).toBe(false);
    const snapshot = {
      mode: 'normal' as const,
      status: 'ready' as const,
      quickSearchEnabled: true,
      quickSearchFields: [{ name: 'privateValue', title: 'Private', valueType: 'STRING' as const }],
      pageNum: 1,
      pageSize: 20,
      total: 1,
      totalKnown: true,
      rows: [
        {
          id: 'record-1',
          cells: [
            { fieldName: 'title', title: 'Title', value: 'Public' },
            { fieldName: 'secondary', title: 'Private', value: 'protected-value' },
          ],
        },
      ],
      truncated: false,
      standardQuery: {
        fields: [
          {
            name: 'privateValue',
            title: 'Private',
            valueType: 'STRING' as const,
            operators: ['EQ' as const],
            sortable: true,
          },
        ],
        conditions: [
          {
            kind: 'CONDITION' as const,
            fieldName: 'privateValue',
            operator: 'EQ' as const,
            values: ['protected-value'],
          },
        ],
        sorts: [{ field: 'privateValue', desc: false }],
      },
    };
    view.listQueryController = {
      revision: () => 1,
      snapshot: () => snapshot,
      applyQuickSearch: vi.fn(async () => snapshot),
      settle: vi.fn(async () => snapshot),
    };
    const node = { selectionKey: 'node-1', title: 'Public', secondary: 'protected-value' };
    view.treeQueryController = {
      revision: () => 1,
      snapshot: () => ({ status: 'ready', nodes: [node], truncated: false }),
      settle: vi.fn(async () => {}),
      select: vi.fn(() => node),
    };
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const list = surface.capabilities().find(({ descriptor }) => descriptor.code === 'query.describe')!;
    const result = await list.execute({}, executionContext());
    expect(JSON.stringify(result)).not.toMatch(/protected-value|privateValue/);
    expect(result).toMatchObject({ rows: [{ values: ['Public'] }] });
    expect(surface.describe().facts.query).toMatchObject({ rows: [{ values: ['Public'] }] });
    expect(JSON.stringify(surface.describe())).not.toMatch(/protected-value|privateValue/);
    const protectedRevision = modulePageAssistantContextRevision(view);
    snapshot.rows[0]!.cells[1]!.value = 'changed-protected-value';
    expect(modulePageAssistantContextRevision(view)).toBe(protectedRevision);
    const tree = surface.capabilities().find(({ descriptor }) => descriptor.code === 'tree.describe')!;
    expect(await tree.execute({}, executionContext())).toMatchObject({
      nodes: [{ selectionKey: 'node-1', title: 'Public' }],
    });
    expect(JSON.stringify(await tree.execute({}, executionContext()))).not.toContain('protected-value');
    view.runtimePage!.explorer!.titleField = 'privateValue';
    expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain('tree.describe');
  },
);

it('describes precision-safe numeric input and makes rejected values repairable', async () => {
  const view = viewFixture();
  view.formFields.set('amount', {
    fieldName: 'amount',
    label: '金额',
    required: true,
    readOnly: false,
    visible: true,
    controlType: 'numberInput',
    valueType: 'DECIMAL',
    columnSpan: 1,
    hasOption: false,
  } as never);
  const capabilities = createModulePageAssistantSurface(view, vi.fn()).capabilities();
  const describeForm = capabilities.find(({ descriptor }) => descriptor.code === 'form.describe')!;
  const described = (await describeForm.execute({}, executionContext())) as {
    fields: Array<{ fieldName: string; valueHint?: string }>;
  };
  expect(described.fields.find((field) => field.fieldName === 'amount')?.valueHint).toContain('JSON string');
  const patch = capabilities.find(({ descriptor }) => descriptor.code === 'form.patch-draft')!;
  await expect(
    patch.execute(patch.parseInput({ changes: [{ fieldName: 'amount', value: 100 }] }), executionContext()),
  ).rejects.toBeInstanceOf(AssistantCapabilityUsageError);
  expect(view.updateDraftFields).not.toHaveBeenCalled();
  await patch.execute(
    patch.parseInput({ changes: [{ fieldName: 'amount', value: '9007199254740993.12' }] }),
    executionContext(),
  );
  expect(view.updateDraftFields).toHaveBeenCalledWith(
    [{ fieldName: 'amount', value: '9007199254740993.12' }],
    'assistant',
  );
});

it('bounds visible list facts and preserves the explicit route to omitted records', async () => {
  const view = viewFixture();
  const snapshot = {
    mode: 'normal' as const,
    status: 'ready' as const,
    quickSearchEnabled: true,
    quickSearchFields: [],
    pageNum: 1,
    pageSize: 20,
    total: 12,
    totalKnown: true,
    rows: Array.from({ length: 12 }, (_, index) => ({
      id: String(index),
      cells: [{ fieldName: 'title', title: 'Title', value: 'Entry ' + index }],
    })),
    truncated: false,
  };
  view.listQueryController = {
    revision: () => 1,
    snapshot: () => snapshot,
    applyQuickSearch: vi.fn(),
    settle: vi.fn(async () => snapshot),
  };
  const surface = createModulePageAssistantSurface(view, vi.fn());
  const query = () => surface.describe().facts.query as { rows: unknown[]; truncated: boolean };
  expect(query()).toMatchObject({
    total: 12,
    totalKnown: true,
    truncated: true,
    detailsCapability: 'query.describe',
    columns: [{ fieldName: 'title', title: 'Title' }],
  });
  expect(query().rows).toHaveLength(10);
  const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === 'query.describe')!;
  expect(await describe.execute({}, executionContext())).toMatchObject({
    rows: expect.arrayContaining([{ id: '11', values: ['Entry 11'] }]),
  });
  snapshot.rows = [{ id: 'large', cells: [{ fieldName: 'title', title: 'Title', value: 'x'.repeat(4100) }] }];
  expect(query()).toMatchObject({ rows: [], truncated: true });
});

it.each(['reference.resolve-and-patch', 'reference.patch-draft'])(
  'reports only actual public source backfills for %s, with historical snapshot semantics',
  async (code) => {
    const candidate = {
      id: 'tenant-1',
      title: 'Demo Tenant',
      affectPatch: {
        summary: '17.80',
        computed: 'read-only',
        hidden: 'secret',
        described: 'private',
        missing: 'undeclared',
      },
    };
    const view = referenceViewFixture([candidate]);
    view.formFields.set('hidden', { fieldRef: { fieldName: 'hidden' }, assistantPolicy: 'HIDDEN' });
    view.formFields.set('described', { fieldRef: { fieldName: 'described' }, assistantPolicy: 'DESCRIBE' });
    vi.mocked(view.updateDraftReference).mockImplementation((name, selected) => {
      view.editingRecord = {
        ...view.editingRecord,
        [name]: selected.id,
        ...selected.affectPatch,
        computed: 'formula-result',
      };
    });
    const surface = createModulePageAssistantSurface(view, vi.fn());
    const capability = surface.capabilities().find((item) => item.descriptor.code === code)!;
    let input: unknown = { fieldName: 'tenantId', title: 'Demo Tenant' };
    if (code === 'reference.patch-draft') {
      const search = surface
        .capabilities()
        .find((item) => item.descriptor.code === 'reference.search-options')!;
      const result = (await search.execute(
        search.parseInput({ fieldName: 'tenantId', keyword: 'Demo' }),
        executionContext(),
      )) as { options: Array<{ selectionKey: string }> };
      input = { selectionKey: result.options[0]!.selectionKey };
    }
    const receipt = await capability.execute(capability.parseInput(input), executionContext());
    expect(receipt).toMatchObject({
      selectionSnapshot: {
        source: 'authorized-reference-selection',
        saved: false,
        fields: [{ fieldName: 'summary', label: 'Summary', value: '17.80' }],
      },
    });
    expect(JSON.stringify(receipt)).not.toMatch(
      /tenant-1|read-only|formula-result|secret|private|undeclared/,
    );
    view.editingRecord!.summary = '人工修改';
    expect(JSON.stringify(receipt)).toContain('17.80');
    expect(JSON.stringify(surface.describe().facts.currentForm)).toContain('人工修改');
  },
);

it('offers only mounted editable row keys in current context without reading reference sources', () => {
  const view = viewFixture();
  view.runtimeUiDescriptor = {
    editorContributions: [
      { resource: 'child', editor: { fields: [{ fieldRef: { fieldName: 'summary' }, label: '明细名称' }] } },
    ],
  } as never;
  view.executableDetailRelations = [
    { code: 'lines', title: '明细', embeddedField: 'lines', targetEntityAlias: 'child' },
  ] as never;
  view.recordDisplayRecord = { lines: [{ __draftKey: 'persisted:child-1', summary: '当前明细' }] };
  view.relationDrafts = createRelationDraftRegistry();
  const unregister = view.relationDrafts.register({
    code: 'lines',
    title: '明细',
    revision: () => 'one',
    settle: async () => {},
    rowKeys: () => ['persisted:child-1'],
    form: () => ({ ...view, contextRevision: () => 'one' }),
    add: vi.fn(),
    remove: vi.fn(),
  });
  view.canReviewRecordDraft = () => true;
  view.recordSaveReviewAvailable = false;
  const surface = createModulePageAssistantSurface(view, vi.fn());
  const facts = () => surface.describe().facts.relations;
  const tools = () => surface.capabilities().map(({ descriptor }) => descriptor);
  expect(tools().map((tool) => tool.code)).toEqual(
    expect.arrayContaining(['relation.describe', 'form.review-draft']),
  );
  expect(JSON.stringify([facts(), tools()])).not.toContain('form.prepare-save');
  view.recordSaveReviewAvailable = true;
  expect(tools().map((tool) => tool.code)).toContain('form.prepare-save');
  expect(facts()).toMatchObject([
    { assistantWritable: true, rows: [{ rowKey: 'persisted:child-1', values: [{ value: '当前明细' }] }] },
  ]);
  unregister();
  expect(JSON.stringify(facts())).not.toContain('persisted:child-1');
  view.editorMode = 'view';
  expect(JSON.stringify(facts())).not.toContain('rowKey');
});

it('does not claim source backfills when the shared editor rejects the selection', async () => {
  const candidate = { id: 'tenant-1', title: 'Demo Tenant', affectPatch: { summary: '17.80' } };
  const view = referenceViewFixture([candidate]);
  const capability = createModulePageAssistantSurface(view, vi.fn())
    .capabilities()
    .find((item) => item.descriptor.code === 'reference.resolve-and-patch')!;
  const receipt = await capability.execute(
    capability.parseInput({ fieldName: 'tenantId', title: 'Demo Tenant' }),
    executionContext(),
  );
  expect(receipt).not.toHaveProperty('selectionSnapshot');
  expect(view.editingRecord!.summary).toBe('before');
});

it('marks a partial live form value and explicit field read as truncated', async () => {
  const view = viewFixture();
  view.editingRecord!.summary = '前'.repeat(2000) + '必须保留的尾部限制';
  const surface = createModulePageAssistantSurface(view, vi.fn());
  const facts = surface.describe().facts.currentForm as {
    currentValuesTruncated: boolean;
    fields: Array<{ fieldName: string; currentValue?: unknown; currentValueTruncated?: boolean }>;
  };
  expect(facts.fields.find((field) => field.fieldName === 'summary')!.currentValue).toHaveLength(2000);
  expect(facts.currentValuesTruncated).toBe(true);
  expect(facts.fields.find((field) => field.fieldName === 'summary')!.currentValueTruncated).toBe(true);
  expect(facts.fields.find((field) => field.fieldName === 'computed')).not.toHaveProperty(
    'currentValueTruncated',
  );
  const describe = surface
    .capabilities()
    .find((capability) => capability.descriptor.code === 'form.describe')!;
  expect(await describe.execute({}, executionContext())).toMatchObject({
    currentValuesTruncated: true,
    fields: expect.arrayContaining([
      expect.objectContaining({ fieldName: 'summary', currentValueTruncated: true }),
    ]),
  });
});

it.each([
  { value: '字'.repeat(2000), expected: '字'.repeat(2000), truncated: false },
  { value: ['字'.repeat(201), '完整'], expected: ['字'.repeat(200), '完整'], truncated: true },
  {
    value: Array.from({ length: 20 }, () => '字'.repeat(200)),
    expected: Array.from({ length: 20 }, () => '字'.repeat(200)),
    truncated: false,
  },
  { value: Array.from({ length: 21 }, () => '条目'), expected: undefined, truncated: true },
])(
  'marks string/array capacity without changing submitted values ($truncated)',
  ({ value, expected, truncated }) => {
    const view = viewFixture();
    view.editingRecord!.summary = value;
    const facts = createModulePageAssistantSurface(view, vi.fn()).describe().facts.currentForm as {
      currentValuesTruncated: boolean;
      fields: Array<{ fieldName: string; currentValue?: unknown; currentValueTruncated?: boolean }>;
    };
    expect(facts.currentValuesTruncated).toBe(truncated);
    const field = facts.fields.find((field) => field.fieldName === 'summary')!;
    expect(field.currentValue).toEqual(expected);
    if (truncated) expect(field.currentValueTruncated).toBe(true);
    else expect(field).not.toHaveProperty('currentValueTruncated');
    expect(view.editingRecord!.summary).toEqual(value);
  },
);

it('marks a clipped authorized reference display without exposing its identifier', () => {
  const view = referenceViewFixture([]);
  view.editingRecord!.tenantId = 'internal-reference-id';
  Object.assign(view, { referenceDisplay: () => '名'.repeat(501) });
  const facts = createModulePageAssistantSurface(view, vi.fn()).describe().facts.currentForm;
  expect(facts).toMatchObject({
    currentValuesTruncated: true,
    fields: expect.arrayContaining([
      expect.objectContaining({
        fieldName: 'tenantId',
        currentValue: '名'.repeat(500),
        currentValueTruncated: true,
      }),
    ]),
  });
  expect(JSON.stringify(facts)).not.toContain('internal-reference-id');
});

it('marks partial draft change receipts while retaining the complete editor value', async () => {
  const view = viewFixture();
  vi.mocked(view.updateDraftFields).mockImplementation((changes) => {
    for (const change of changes) view.editingRecord![change.fieldName] = change.value;
  });
  const patch = createModulePageAssistantSurface(view, vi.fn())
    .capabilities()
    .find((capability) => capability.descriptor.code === 'form.patch-draft')!;
  const value = '字'.repeat(2001);
  const result = await patch.execute(
    patch.parseInput({ changes: [{ fieldName: 'summary', value }] }),
    executionContext(),
  );
  expect(result).toMatchObject({
    changedFields: ['summary'],
    draftSummary: { saved: false, truncated: true, changes: [{ after: '字'.repeat(2000) }] },
  });
  expect(view.editingRecord!.summary).toBe(value);
});

it.each(['main', 'row', 'navigator'] as const)(
  'keeps %s assistant field reads in the owning language and preserves draft identities',
  async (owner) => {
    const language = createLanguageContext({ languageTag: 'en' });
    const globalTag = platformLanguageContext.languageTag.value;
    const view = viewFixture();
    view.language = language;
    const field = {
      fieldRef: { fieldName: 'ownerId' },
      label: '原始业务字段',
      visible: { constant: true },
      reference: { targetModuleAlias: 'iam.user', cardinality: 'ONE' as const },
    };
    view.formFields = new Map([['ownerId', field]]);
    view.referencePickerConfigs = {};
    const rowForm = {
      editorMode: 'edit' as const,
      editingRecord: {},
      formFields: new Map([['ownerId', field]]),
      referencePickerConfigs: {},
      contextRevision: () => 'one',
      updateDraftFields: vi.fn(),
      updateDraftReference: vi.fn(),
    };
    view.executableDetailRelations = [
      {
        code: 'lines',
        title: '原始明细名称',
        embeddedField: 'lines',
        targetEntityAlias: 'line',
        readOnly: false,
        sourceModuleAlias: 'work.daily_report',
        sourceEntityAlias: 'main',
        targetModuleAlias: 'work.daily_report',
        parentBinding: 'parentId',
        refreshOnDetailReload: false,
      },
    ];
    view.runtimeUiDescriptor = {
      schemaVersion: '1',
      moduleAlias: 'work.daily_report',
      editorContributions: [
        { resource: 'line', editor: { viewCode: 'line-form', viewKind: 'FORM', fields: [field] } },
      ],
    };
    view.editingRecord!.lines = [{ ownerId: 'private-owner' }];
    if (owner === 'row') {
      view.relationDrafts = createRelationDraftRegistry();
      view.relationDrafts.register({
        code: 'lines',
        title: '原始明细名称',
        revision: () => 'one',
        settle: async () => {},
        rowKeys: () => ['row-one'],
        form: () => rowForm,
        add: vi.fn(),
        remove: vi.fn(),
      });
    }
    if (owner === 'navigator')
      Object.assign(view, {
        assistantNavigatorEditor: {
          key: 'catalog',
          moduleAlias: 'work.catalog',
          title: '原始目录名称',
          dirty: false,
          form: rowForm,
        },
      });
    const surface = createModulePageAssistantSurface(view, vi.fn());
    if (owner === 'row') {
      const select = surface
        .capabilities()
        .find(({ descriptor }) => descriptor.code === 'relation.select-row')!;
      await select.execute(
        select.parseInput({ relationCode: 'lines', rowKey: 'row-one' }),
        executionContext(),
      );
    }
    const current = () => {
      const facts = surface.describe().facts;
      return (owner === 'row' ? (facts.activeRelationRow as { form: unknown }).form : facts.currentForm) as {
        fields: Array<{ fieldName: string; currentValue: string }>;
      };
    };
    expect(current().fields.find((item) => item.fieldName === 'ownerId')?.currentValue).toBe('Not selected');
    if (owner !== 'navigator')
      expect(JSON.stringify(surface.describe().facts.relations)).toContain('Selected (name unavailable)');
    const code = owner === 'row' ? 'relation.form.describe' : 'form.describe';
    const describe = surface.capabilities().find(({ descriptor }) => descriptor.code === code)!;
    const read = (await describe.execute({}, executionContext())) as ReturnType<typeof current>;
    expect(read.fields.find((item) => item.fieldName === 'ownerId')?.currentValue).toBe('Not selected');
    language.setLanguage('zh-CN');
    expect(current().fields.find((item) => item.fieldName === 'ownerId')?.currentValue).toBe('未选择');
    expect(view.editingRecord?.lines).toEqual([{ ownerId: 'private-owner' }]);
    expect(rowForm.editingRecord).toEqual({});
    expect(rowForm.updateDraftFields).not.toHaveBeenCalled();
    expect(view.updateDraftFields).not.toHaveBeenCalled();
    expect(platformLanguageContext.languageTag.value).toBe(globalTag);
  },
);
