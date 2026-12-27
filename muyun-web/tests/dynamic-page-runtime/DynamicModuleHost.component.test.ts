import * as platformComponents from '@muyun/platform-components';
import * as errorFeedback from '@/platform-components/platformErrorFeedback';
import type { StandardModulePageDescriptor } from '@muyun/web-contracts';
import { config, flushPromises, mount, shallowMount } from '@vue/test-utils';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { defineComponent, h, ref } from 'vue';
import { provideCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import ModulePageHost from '@/dynamic-page-runtime/ModulePageHost.vue';
import type { ModulePageSessionView } from '@/dynamic-page-runtime/useModulePageSession';
import {
  createModulePageAssistantSurface,
  modulePageAssistantContextRevision,
  prepareAssistantSave,
} from '@/dynamic-page-runtime/modulePageAssistantSurface';
import {
  configureModuleContext,
  createHttpClient,
  createAssistantSurfaceRegistry,
  createLanguageContext,
  codeOperationErrorMessage,
  normalizeError,
  provideLanguageContext,
} from '@muyun/web-core';
import { configureModulePageEnhancements } from '@/dynamic-page-runtime/modulePageEnhancements.ts';
import { createTenantScopeNavigator } from '@/dynamic-page-runtime/tenantScopeNavigator';
import { refreshModulePageList } from '@/dynamic-page-runtime/modulePageListRefresh.ts';

describe('ModulePageHost', () => {
  const originalFetch = globalThis.fetch;
  const originalTeleportStub = config.global.stubs.Teleport;

  beforeEach(() => {
    // The standard host teleports only its inline layer back into the workspace.
    // Keep that layer in this component wrapper so existing behavioral assertions
    // observe the same Host contract rather than browser placement details.
    // Teleport receives its native `to` and `disabled` attributes.  This stub
    // intentionally ignores them while preserving the inline layer for host
    // assertions; otherwise Vue prints the full runtime session for every mount.
    config.global.stubs.Teleport = defineComponent({ inheritAttrs: false, template: '<slot />' });
    // Mount the public Host's internal session and stable renderer while the
    // test-specific leaf stubs keep the interaction surface focused.
    config.global.stubs.ModulePageBusinessSession = false;
    config.global.stubs.ModulePageHostSession = false;
    config.global.stubs.ModulePageHostRuntime = false;
    config.global.stubs.ModulePageTenantNavigator = false;
    config.global.stubs.ModuleHttpProvider = false;
  });

  afterAll(() => {
    config.global.stubs.Teleport = originalTeleportStub;
    delete config.global.stubs.ModulePageBusinessSession;
    delete config.global.stubs.ModulePageHostSession;
    delete config.global.stubs.ModulePageHostRuntime;
    delete config.global.stubs.ModulePageTenantNavigator;
    delete config.global.stubs.ModuleHttpProvider;
  });

  it.each([
    ['main', true],
    ['main', false],
    ['navigator', true],
    ['navigator', false],
  ] as const)('honors the owning module delete confirmation (%s, typed: %s)', async (surface, typed) => {
    const confirm = vi.spyOn(platformComponents, 'confirmAction').mockResolvedValue(false);
    const requests: string[] = [];
    const policy = (field: string) => [
      { actionCode: 'delete', confirmation: { mode: 'typedText', requiredField: field } },
    ];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request.method + ' ' + request.url);
      if (request.url.endsWith('/context'))
        return Response.json({
          moduleAlias: 'demo.confirmation',
          capabilities: [],
          actions: [{ actionCode: 'delete', authorized: true }],
          uiDescriptor: {
            moduleAlias: 'demo.confirmation',
            recordLabelField: 'identity',
            actions: surface === 'navigator' || typed ? policy('identity') : [],
            page: page(),
          },
        });
      throw new Error(`Unexpected request: ${request.method} ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.confirmation', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: { ManagementWorkspace: { template: '<section><slot /><slot name="detail" /></section>' } },
      },
    });
    try {
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      const record = { id: 'record-1', version: 1, identity: 'identity-1', code: 'category-1' };
      const navDelete = vi.fn();
      if (surface === 'main') await session.deleteRecord(record);
      else
        await session.handleNavigatorInlineAction(
          {
            descriptor: { key: 'category', title: '类目', management: {} },
            context: {
              can: () => true,
              crud: { delete: navDelete },
              runtime: { snapshot: () => ({ uiDescriptor: { actions: typed ? policy('code') : [] } }) },
            },
          } as never,
          { key: 'delete' } as never,
          record,
        );
      expect(confirm).toHaveBeenCalledOnce();
      expect(confirm.mock.calls[0]![0].requiredText).toBe(
        typed ? (surface === 'main' ? 'identity-1' : 'category-1') : undefined,
      );
      if (surface === 'main')
        expect(confirm.mock.calls[0]![0].presentation?.().content).toContain('identity-1');
      expect(navDelete).not.toHaveBeenCalled();
      expect(requests.every((request) => request.startsWith('GET '))).toBe(true);
    } finally {
      wrapper.unmount();
      confirm.mockRestore();
    }
  });

  it('requires an authorized organization on create and sends it outside the record', async () => {
    const writes: Request[] = [];
    const feedback = vi.spyOn(errorFeedback, 'presentPlatformError').mockImplementation(normalizeError);
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/context'))
        return Response.json({
          moduleAlias: 'demo.contract',
          capabilities: ['DATA_SCOPE', 'ORGANIZATION_BOUND'],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            moduleAlias: 'demo.contract',
            page: page({
              detail: {
                emptyDescription: '请选择记录',
                createTitle: '新建记录',
                editor: { viewCode: 'default_form', viewKind: 'FORM', fields: [] },
              },
            }),
          },
        });
      if (request.url.endsWith('/context/create-organizations'))
        return Response.json([
          { id: 'east', title: '东区', code: 'E' },
          { id: 'west', title: '西区', code: 'W' },
        ]);
      if (request.url.endsWith('/insert')) {
        writes.push(request);
        return Response.json({ code: 'VALIDATION_FAILED', message: '请核对' }, { status: 422 });
      }
      throw new Error(request.url);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.contract', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: { ManagementWorkspace: { template: '<section><slot /><slot name="detail" /></section>' } },
      },
    });
    try {
      await flushPromises();
      wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('action', { key: 'create' });
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      expect(session.createOrganization?.options.map((item) => item.value)).toEqual(['east', 'west']);
      await session.saveRecord();
      expect(writes).toHaveLength(0);
      session.selectOrganization('west');
      await session.saveRecord();
      expect(writes).toHaveLength(1);
      expect(writes[0].headers.get('X-MuYun-Create-Organization')).toBe('west');
      expect(writes[0].headers.get('X-Muyun-Save-Request')).toBeTruthy();
      expect(await writes[0].json()).not.toHaveProperty('authOrganizationId');
    } finally {
      wrapper.unmount();
      feedback.mockRestore();
    }
  });

  it('retains a rejected draft and displays server feedback locally until the draft changes', async () => {
    const requests: string[] = [];
    const globalFeedback = vi.spyOn(errorFeedback, 'presentPlatformError').mockImplementation(normalizeError);
    let writeGate: Promise<void> | undefined;
    let inserted: Record<string, unknown> | undefined;
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request.method + ' ' + new URL(request.url).pathname);
      if (request.url.endsWith('/context'))
        return Response.json({
          moduleAlias: 'demo.contract',
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            moduleAlias: 'demo.contract',
            page: page({
              detail: {
                emptyDescription: '请选择记录',
                createTitle: '新建记录',
                editor: {
                  viewCode: 'default_form',
                  viewKind: 'FORM',
                  fields: [],
                  createDefaults: { loginEnabled: true, bindingEnabled: false, count: 0 },
                },
              },
            }),
          },
        });
      if (request.method === 'POST' && request.url.endsWith('/demo.contract/insert')) {
        inserted = await request.json();
        await writeGate;
        return Response.json(
          {
            code: 'VALIDATION_FAILED',
            message: '合同金额超出允许范围',
            traceId: 'save-rejection',
            targets: [{ kind: 'field', fieldName: 'amount' }],
          },
          { status: 422 },
        );
      }
      throw new Error(`Unexpected request: ${request.method} ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.contract', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: { ManagementWorkspace: { template: '<section><slot /><slot name="detail" /></section>' } },
      },
    });
    try {
      await flushPromises();
      wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('action', { key: 'create' });
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      expect(session.editingRecord).toMatchObject({ loginEnabled: true, bindingEnabled: false, count: 0 });
      session.editingRecord!.loginEnabled = false;
      session.editingRecord!.amount = 99;
      const originalDraft = session.editingRecord;
      await session.saveRecord();
      expect(inserted).toMatchObject({ loginEnabled: false, bindingEnabled: false, count: 0, amount: 99 });
      expect(session.recordSaveError?.message).toBe('合同金额超出允许范围');
      expect(session.recordSaveError?.targets[0].fieldName).toBe('amount');
      expect(session.editingRecord).toBe(originalDraft);
      expect(session.editingRecord!.amount).toBe(99);
      expect(session.editorMode).toBe('create');
      expect(session.recordSaveNeedsCheck).toBe(false);
      expect(globalFeedback).not.toHaveBeenCalled();
      expect(requests.filter((request) => request === 'POST /demo.contract/insert')).toHaveLength(1);
      session.editingRecord!.amount = 10;
      expect(session.recordSaveError).toBeUndefined();
      let finishWrite!: () => void;
      writeGate = new Promise<void>((resolve) => {
        finishWrite = resolve;
      });
      const pendingSave = session.saveRecord();
      await flushPromises();
      expect(session.saving).toBe(true);
      session.editingRecord!.amount = 11;
      finishWrite();
      await pendingSave;
      expect(session.recordSaveError).toBeUndefined();
      expect(session.editingRecord!.amount).toBe(11);
    } finally {
      wrapper.unmount();
      globalFeedback.mockRestore();
    }
  });

  it('saves job plans through the standard page while omitting read-only ownership and retaining revision', async () => {
    const original = {
      id: 'plan-1',
      tenantId: 'tenant-a',
      jobType: 'platform.workflow-overtime',
      objectKey: 'scan',
      scope: 'TENANT',
      configRevision: 1,
      version: 3,
      scheduleKind: 'FIXED_DELAY',
      intervalMillis: 300000,
      initialDelayMillis: 60000,
      enabled: true,
    };
    let stored = { ...original };
    const writes: Record<string, unknown>[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/context'))
        return Response.json({
          moduleAlias: 'platform.job_plan',
          abilities: ['crud'],
          capabilities: [],
          actions: [{ actionCode: 'update', authorized: true }],
          uiDescriptor: {
            moduleAlias: 'platform.job_plan',
            page: page({
              detail: {
                editor: {
                  viewCode: 'form',
                  viewKind: 'FORM',
                  fields: [
                    ...['tenantId', 'jobType', 'objectKey', 'scope'].map((fieldName) => ({
                      fieldRef: { fieldName },
                      readOnly: { constant: true },
                      valueType: 'STRING',
                    })),
                    {
                      fieldRef: { fieldName: 'configRevision' },
                      valueType: 'INTEGER',
                      readOnly: { formula: { expression: 'PRESENT({id})' } },
                    },
                    ...['intervalMillis', 'initialDelayMillis'].map((fieldName) => ({
                      fieldRef: { fieldName },
                      valueType: 'LONG',
                    })),
                    { fieldRef: { fieldName: 'scheduleKind' }, valueType: 'STRING' },
                  ],
                },
              },
            }),
          },
        });
      if (request.url.endsWith('/actions/plan-1'))
        return Response.json({ actions: [{ actionCode: 'update', available: true }] });
      if (request.url.endsWith('/view/plan-1')) return Response.json(stored);
      if (request.url.endsWith('/update/plan-1')) {
        const payload = (await request.json()) as Record<string, unknown>;
        writes.push(payload);
        stored = { ...stored, intervalMillis: Number(payload.intervalMillis), configRevision: 2 };
        return Response.json(stored);
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'platform.job_plan', pageMode: 'LIST' },
        },
      },
      global: { stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } } },
    });
    try {
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      await session.editRecord(original);
      session.editingRecord!.intervalMillis = 360000;
      await session.saveRecord();
      expect(writes).toHaveLength(1);
      expect(writes[0]).toMatchObject({
        id: 'plan-1',
        version: 3,
        configRevision: 1,
        intervalMillis: 360000,
      });
      for (const field of ['tenantId', 'jobType', 'objectKey', 'scope'])
        expect(writes[0]).not.toHaveProperty(field);
      expect(session.recordSaveError).toBeUndefined();
      await session.editRecord(stored);
      expect(session.editingRecord!.configRevision).toBe(2);
    } finally {
      wrapper.unmount();
    }
  });

  it('carries asynchronous form readiness to the save bar without submitting or losing the draft', async () => {
    let writes = 0;
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/context'))
        return Response.json({
          moduleAlias: 'demo.contract',
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: { moduleAlias: 'demo.contract', page: page() },
        });
      if (request.url.endsWith('/demo.contract/insert')) {
        writes += 1;
        return Response.json({ id: 'saved', title: '设备草稿' });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.contract', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /><slot name="detail" /></section>' },
          RecordDetailPanel: { template: '<section><slot /><slot name="actions" /></section>' },
          RecordModeDrawer: { template: '<section><slot name="form" /><slot name="operation" /></section>' },
          ModulePageRecordContent: false,
        },
      },
    });
    try {
      await flushPromises();
      wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('action', { key: 'create' });
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      session.editingRecord!.title = '设备草稿';
      const draft = session.editingRecord;
      const form = wrapper.findComponent({ name: 'RecordFormSurface' });
      form.vm.$emit('validity-change', { valid: true, pending: true });
      await flushPromises();
      expect(session.mainFormPending).toBe(true);
      expect(wrapper.findComponent({ name: 'ModuleRecordDetailActions' }).props('formPending')).toBe(true);
      await session.saveRecord();
      expect(writes).toBe(0);
      expect(session.editingRecord).toBe(draft);
      form.vm.$emit('validity-change', { valid: false });
      await flushPromises();
      expect(session.mainFormPending).toBe(false);
      expect(session.editingRecord!.title).toBe('设备草稿');
      form.vm.$emit('validity-change', { valid: true });
      await flushPromises();
      await session.saveRecord();
      expect(writes).toBe(1);
    } finally {
      wrapper.unmount();
    }
  });

  it('preserves reading intent through the page-owned query adapter', async () => {
    const languages: Array<string | null> = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/context'))
        return Response.json({
          moduleAlias: 'crm.customer',
          moduleKind: 'dynamic',
          capabilities: [],
          actions: [],
          uiDescriptor: {
            moduleAlias: 'crm.customer',
            page: { template: 'FLAT_MANAGEMENT', navigator: { levels: [] }, detail: {}, explorer: {} },
          },
        });
      if (request.url.endsWith('/query')) languages.push(request.headers.get('X-MuYun-Content-Language'));
      return Response.json({ records: [], total: 0, pageNum: 1, pageSize: 20, pages: 0, totalKnown: true });
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: { stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } } },
    });
    await flushPromises();
    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as ModulePageSessionView;
    await session.context.crud.query({ quickSearch: 'Gerät' }, { contentLanguage: 'de' });
    expect(languages.at(-1)).toBe('de');
    wrapper.unmount();
  });

  it('switches an independently scoped draft between English and Chinese without changing its data or repeating requests', async () => {
    const language = createLanguageContext({ languageTag: 'en' });
    const calls: string[] = [];
    globalThis.fetch = async (input) => {
      const path = new Request(input).url;
      calls.push(path);
      if (path.endsWith('/context'))
        return Response.json({
          moduleAlias: 'crm.customer',
          moduleKind: 'dynamic',
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            moduleAlias: 'crm.customer',
            defaultEditor: {
              fields: [
                {
                  fieldRef: { fieldName: 'name' },
                  label: '原始业务字段',
                  visible: { constant: true },
                  valueType: 'STRING',
                },
                { fieldRef: { fieldName: 'organizationId' }, visible: { constant: true } },
                {
                  fieldRef: { fieldName: 'departmentId' },
                  visible: { constant: true },
                  reference: {
                    targetModuleAlias: 'iam.department',
                    cardinality: 'ONE',
                    candidateDelivery: 'SOURCE_FIELD',
                    pickerMode: 'TREE',
                    candidateDependencies: [{ sourceField: 'organizationId', targetField: 'organizationId' }],
                    resolvePath: '/crm.customer/references/departmentId/resolve',
                  },
                },
              ],
            },
            page: { template: 'FLAT_MANAGEMENT', navigator: { levels: [] }, detail: {}, explorer: {} },
          },
        });
      return Response.json({ records: [], total: 0, pageNum: 1, pageSize: 20, pages: 0 });
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const Host = defineComponent({
      setup() {
        provideLanguageContext(language);
        return () =>
          h(ModulePageHost, {
            descriptor: {
              pageType: 'dynamic-module',
              openMode: 'dynamic-runner',
              hostType: 'module-page-host',
              title: '客户甲',
              tabPolicy: { identity: 'by-menu' },
              target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
            },
          });
      },
    });
    const wrapper = mount(Host, {
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordQueryListPanel: true,
          RecordFormSurface: true,
        },
      },
    });
    await flushPromises();
    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as ModulePageSessionView;
    expect(await session.createRootRecord()).toBe(true);
    session.updateDraftFields(
      [
        { fieldName: 'name', value: '未保存业务值' },
        { fieldName: 'organizationId', value: 'organization-1' },
      ],
      'user',
    );
    await flushPromises();
    expect(session.detailTitle).toBe('Create 客户甲');
    expect(session.recordCreationState()).toMatchObject({
      ready: false,
      reason: 'DRAFT_ACTIVE',
      message: expect.stringContaining('An unsaved draft is open'),
    });
    const draft = { ...session.editingRecord };
    const reference = session.referencePickerConfigs.departmentId!;
    expect(reference.scopedTree?.title).toBe('Select department');
    const referenceProvider = reference.provider;
    const scopedProvider = reference.scopedTree?.provider;
    const requestCount = calls.length;
    language.setLanguage('zh-CN');
    await flushPromises();
    expect(session.detailTitle).toBe('新建客户甲');
    expect(session.recordCreationState()).toMatchObject({
      ready: false,
      reason: 'DRAFT_ACTIVE',
      message: expect.stringContaining('可继续编辑'),
    });
    expect(session.editingRecord).toEqual(draft);
    expect(session.formFields.get('name')?.label).toBe('原始业务字段');
    expect(session.referencePickerConfigs.departmentId?.provider).toBe(referenceProvider);
    expect(session.referencePickerConfigs.departmentId?.scopedTree?.provider).toBe(scopedProvider);
    expect(session.referencePickerConfigs.departmentId?.scopedTree?.title).toBe('选择所属部门');
    // Language refresh is allowed to read text bindings, never business records or candidates.
    expect(
      calls
        .slice(requestCount)
        .filter(
          (path) => !/^\/platform\.module\/[^/]+\/(?:reference-)?context$/.test(new URL(path).pathname),
        ),
    ).toEqual([]);
    expect(calls.some((path) => path.endsWith('/create'))).toBe(false);
    wrapper.unmount();
  });

  it.each(['FLAT_MANAGEMENT', 'LIST_DETAIL_CARD', 'TREE_MANAGEMENT'])(
    'mounts exchange tools in the %s standard toolbar and blocks concurrent mutations',
    async (template) => {
      globalThis.fetch = async () =>
        Response.json({
          moduleAlias: 'crm.customer',
          moduleKind: 'dynamic',
          capabilities: ['EXCHANGE'],
          actions: [
            { actionCode: 'import', authorized: true },
            { actionCode: 'export', authorized: true },
          ],
          uiDescriptor: { moduleAlias: 'crm.customer', page: page({ template }) },
        });
      configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
      const wrapper = shallowMount(ModulePageHost, {
        props: {
          descriptor: {
            pageType: 'dynamic-module',
            openMode: 'dynamic-runner',
            hostType: 'module-page-host',
            tabPolicy: { identity: 'by-menu' },
            target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
          },
        },
        global: {
          stubs: {
            ManagementWorkspace: { template: '<section><slot /></section>' },
            StaticManagementLayout: {
              template: '<section><slot name="explorer-actions" /><slot name="explorer" /></section>',
            },
            RecordQueryListPanel: { template: '<section><slot name="operations" /></section>' },
            RecordDetailPanel: { template: '<section><slot name="actions" /></section>' },
            ModuleDataExchangeSurface: false,
          },
        },
      });
      await flushPromises();
      const exchange = wrapper.findComponent({ name: 'ModuleDataExchangeSurface' });
      expect(exchange.exists()).toBe(true);
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      exchange.vm.$emit('busy', true);
      await flushPromises();
      expect(session.saving).toBe(true);
      exchange.vm.$emit('busy', false);
      await flushPromises();
      expect(session.saving).toBe(false);
      wrapper.unmount();
    },
  );

  it.each([true, false])('executes a placed action only through its issued binding (%s)', async (bound) => {
    const calls: Array<{ path: string; method: string; body: unknown }> = [];
    globalThis.fetch = async (input, options) => {
      const path = new Request(input).url;
      if (path.endsWith('/context'))
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [{ actionCode: 'status', actionLevel: 'LIST', category: 'CUSTOM', authorized: true }],
          uiDescriptor: {
            moduleAlias: 'crm.customer',
            page: page({
              managedActions: true,
              actions: [
                {
                  actionCode: 'status',
                  anchor: 'PAGE',
                  operation: 'INVOKE',
                  ...(bound
                    ? { invocation: { method: 'GET', path: '/crm.customer/sessions/status', input: 'NONE' } }
                    : {}),
                },
              ],
            }),
          },
        });
      calls.push({ path, method: options?.method ?? 'GET', body: options?.body });
      return Response.json({ message: 'done' });
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /></section>' },
        },
      },
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
    });
    await flushPromises();
    const panel = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    const action = panel.props('extraActions')[0];
    expect(action.disabled).toBe(!bound);
    panel.vm.$emit('action', action);
    await flushPromises();
    expect(calls).toEqual(
      bound
        ? [{ path: 'http://api.local/crm.customer/sessions/status', method: 'GET', body: undefined }]
        : [],
    );
    wrapper.unmount();
  });

  afterEach(() => {
    globalThis.fetch = originalFetch;
    vi.unstubAllGlobals();
    configureModulePageEnhancements([]);
    window.localStorage.removeItem('muyun.preference.module-page.detail-surface.crm.customer');
    window.localStorage.removeItem('muyun.preference.module-page.list-page-size.crm.customer');
  });

  it.each([
    ['STATIC', 'FLAT_MANAGEMENT'],
    ['DYNAMIC', 'FLAT_MANAGEMENT'],
    ['STATIC', 'LIST_DETAIL_CARD'],
    ['DYNAMIC', 'LIST_DETAIL_CARD'],
    ['STATIC', 'TREE_MANAGEMENT'],
    ['DYNAMIC', 'TREE_MANAGEMENT'],
  ])('binds custom detail controls to the %s %s record-view session', async (moduleKind, template) => {
    let changed = false;
    const requests: string[] = [];
    configureModulePageEnhancements([
      {
        id: 'hold-control',
        target: { moduleAlias: 'crm.customer' },
        detail: { controls: [{ key: 'hold', actionCode: 'hold', title: 'Hold', component: {} }] },
      },
    ]);
    globalThis.fetch = async (input) => {
      const path = new Request(input).url;
      requests.push(path);
      if (path.endsWith('/context'))
        return Response.json({
          moduleAlias: 'crm.customer',
          moduleKind,
          capabilities: [],
          actions: ['view', 'update', 'hold'].map((actionCode) => ({ actionCode, authorized: true })),
          uiDescriptor: { moduleAlias: 'crm.customer', page: page({ template }) },
        });
      if (path.includes('/actions/'))
        return Response.json({
          actions: ['view', 'update', 'hold'].map((actionCode) => ({
            actionCode,
            available: actionCode !== 'hold' || !changed,
          })),
        });
      if (path.includes('/view/'))
        return Response.json({
          id: path.split('/').at(-1),
          title: 'Record',
          version: changed ? 2 : 1,
          detailOnly: changed ? 'updated detail' : 'initial detail',
        });
      throw new Error(`Unexpected request: ${path}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: { stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } } },
    });
    try {
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      expect(session.enhancementDetailControls).toEqual([]);
      session.handleRowAction({ key: 'view' }, { id: 'record-1', title: 'Record', version: 1 });
      await flushPromises();
      const first = session.enhancementDetailControls[0];
      expect(first).toMatchObject({
        key: 'hold',
        actionCode: 'hold',
        control: { record: { id: 'record-1' } },
      });
      if (template === 'FLAT_MANAGEMENT') {
        expect(session.flatManagementDetailActions.some((action) => action.key === 'hold')).toBe(true);
      }
      changed = true;
      const previousRequests = requests.length;
      first.control!.refresh();
      await new Promise((resolve) => setTimeout(resolve, 20));
      await flushPromises();
      expect(session.enhancementDetailControls[0].control?.record).toMatchObject({
        id: 'record-1',
        version: 2,
        detailOnly: 'updated detail',
      });
      expect(requests.slice(previousRequests).some((path) => path.endsWith('/actions/record-1'))).toBe(true);
      session.handleRowAction({ key: 'view' }, { id: 'record-2', title: 'Record', version: 1 });
      await flushPromises();
      expect(session.enhancementDetailControls[0].control?.record.id).toBe('record-2');
      expect(session.enhancementDetailControls[0].control?.sessionKey).not.toBe(first.control?.sessionKey);
      await session.editRecord({ id: 'record-2', title: 'Record', version: 1 });
      await flushPromises();
      expect(session.enhancementDetailControls).toEqual([]);
    } finally {
      wrapper.unmount();
    }
  });

  it.each([false, true, null])(
    'ordinary editor consumes record update availability (%s)',
    async (available) => {
      const calls: string[] = [];
      globalThis.fetch = async (input) => {
        const path = new Request(input).url;
        calls.push(path);
        if (path.endsWith('/context'))
          return Response.json({
            moduleAlias: 'crm.customer',
            capabilities: [],
            actions: [{ actionCode: 'update', authorized: true }],
            uiDescriptor: { moduleAlias: 'crm.customer', page: page() },
          });
        if (path.endsWith('/actions/record-1'))
          return Response.json({
            actions:
              available == null ? [] : [{ actionCode: 'update', available, reason: '记录当前不可编辑' }],
          });
        if (path.endsWith('/view/record-1'))
          return Response.json({ id: 'record-1', title: '业务记录', version: 1 });
        throw new Error(`Unexpected request: ${path}`);
      };
      configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
      const wrapper = shallowMount(ModulePageHost, {
        props: {
          descriptor: {
            pageType: 'dynamic-module',
            openMode: 'dynamic-runner',
            hostType: 'module-page-host',
            tabPolicy: { identity: 'by-menu' },
            target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
          },
        },
        global: { stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } } },
      });
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      await session.editRecord({ id: 'record-1', title: '业务记录', version: 1 });
      expect(session.editorMode).toBe(available === true ? 'edit' : 'view');
      expect(calls.filter((path) => path.endsWith('/actions/record-1'))).toHaveLength(1);
      expect(calls.some((path) => path.endsWith('/view/record-1'))).toBe(available === true);
      wrapper.unmount();
    },
  );

  it('standard module sessions consume committed changes and defer workflow interactions without losing list state', async () => {
    const { appDataChangeDispatcher } = await import('@/platform-admin-runtime/realtime');
    let version = 1;
    globalThis.fetch = async (input) => {
      const path = new Request(input).url;
      if (path.endsWith('/context'))
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [
            { actionCode: 'view', authorized: true },
            { actionCode: 'update', authorized: true },
          ],
          uiDescriptor: { moduleAlias: 'crm.customer', page: page() },
        });
      if (path.endsWith('/actions/record-1'))
        return Response.json({ actions: [{ actionCode: 'update', available: version === 1 }] });
      if (path.endsWith('/view/record-1'))
        return Response.json({ id: 'record-1', title: `版本 ${version}`, version });
      throw new Error(`Unexpected request: ${path}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrappers = [1, 2].map(() =>
      shallowMount(ModulePageHost, {
        props: {
          descriptor: {
            pageType: 'dynamic-module',
            openMode: 'dynamic-runner',
            hostType: 'module-page-host',
            tabPolicy: { identity: 'by-menu' },
            target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
          },
        },
        global: { stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } } },
      }),
    );
    const settle = async () => {
      await flushPromises();
      await new Promise((resolve) => setTimeout(resolve, 5));
      await flushPromises();
    };
    await settle();
    const sessions = wrappers.map(
      (wrapper) =>
        wrapper.findComponent({ name: 'ModulePageHostRuntime' }).props('session') as ModulePageSessionView,
    );
    sessions.forEach((session) => session.handleRowAction({ key: 'view' }, { id: 'record-1', version: 1 }));
    await settle();
    sessions[0]!.updateWorkflowInteraction({ editing: true, busy: false, dirty: true });
    const reloadKeys = sessions.map((session) => session.reloadKey);
    version = 2;
    const event = {
      changeSetId: 'standard-session-committed',
      changes: [{ type: 'record-updated', moduleAlias: 'crm.customer', recordId: 'record-1' }],
    };
    await appDataChangeDispatcher.dispatch(event);
    await appDataChangeDispatcher.dispatch(event);
    await settle();
    expect(sessions[0]!.selectedRecord?.version).toBe(1);
    expect(sessions[0]!.reloadKey).toBe(reloadKeys[0]);
    expect(sessions[1]!.selectedRecord?.version).toBe(2);
    expect(sessions[1]!.reloadKey).toBe(reloadKeys[1]! + 1);
    expect(sessions[1]!.context.action('update', 'record-1')?.available).toBe(false);
    sessions[0]!.updateWorkflowInteraction({ editing: false, busy: false, dirty: false });
    await settle();
    expect(sessions[0]!.selectedRecord?.version).toBe(2);
    expect(sessions[0]!.reloadKey).toBe(reloadKeys[0]! + 1);
    wrappers.forEach((wrapper) => wrapper.unmount());
  });

  it('refreshes a tenant-bound reference-only title from content facts without changing business values', async () => {
    const { appDataChangeDispatcher } = await import('@/platform-admin-runtime/realtime');
    const language = createLanguageContext({ languageTag: 'en' });
    let translated = 'Initial translated title';
    globalThis.fetch = async (input) => {
      const path = new Request(input).url;
      if (path.endsWith('/context'))
        return Response.json({
          moduleAlias: 'crm.customer',
          tenantRequired: true,
          capabilities: [],
          actions: [{ actionCode: 'view', authorized: true }],
          uiDescriptor: { moduleAlias: 'crm.customer', page: page() },
        });
      if (path.endsWith('/actions/record-1')) return Response.json({ actions: [] });
      if (path.endsWith('/view/record-1'))
        return Response.json({
          id: 'record-1',
          title: '真实原文',
          version: 1,
          $contentTexts: { title: { originalText: '真实原文', readings: { en: translated } } },
        });
      throw new Error(`Unexpected request: ${path}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(
      defineComponent({
        setup() {
          provideLanguageContext(language);
          return () =>
            h(ModulePageHost, {
              descriptor: {
                pageType: 'dynamic-module',
                openMode: 'dynamic-runner',
                hostType: 'module-page-host',
                tabPolicy: { identity: 'by-target' },
                target: { moduleAlias: 'crm.customer' },
              },
              recordOnly: { recordId: 'record-1' },
            });
        },
      }),
      {
        global: {
          stubs: { ModulePageHost: false, ManagementWorkspace: { template: '<section><slot /></section>' } },
        },
      },
    );
    const settle = async () => {
      await flushPromises();
      await new Promise((resolve) => setTimeout(resolve, 5));
      await flushPromises();
    };
    await settle();
    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as ModulePageSessionView;
    expect(session.detailTitle).toBe('Initial translated title');
    translated = 'Updated translated title';
    await appDataChangeDispatcher.dispatch({
      changeSetId: 'reference-only-content-title',
      changes: [{ type: 'business-content-changed', moduleAlias: 'crm.customer' }],
    });
    await settle();
    expect(session.detailTitle).toBe('Updated translated title');
    expect(session.selectedRecord).toMatchObject({ title: '真实原文', version: 1 });
    wrapper.unmount();
  });

  it('collection changes keep retained details on the recycle-bin read path', async () => {
    const { appDataChangeDispatcher } = await import('@/platform-admin-runtime/realtime');
    const reads: string[] = [];
    globalThis.fetch = async (input) => {
      const path = new Request(input).url;
      if (path.endsWith('/context'))
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: ['RECYCLE_BIN'],
          actions: [],
          uiDescriptor: { moduleAlias: 'crm.customer', page: page() },
        });
      reads.push(path);
      if (path.endsWith('/recycle-bin/view/deleted-r'))
        return Response.json({ id: 'deleted-r', title: '保留记录', deleted: true, version: 2 });
      throw new Error(`Unexpected request: ${path}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: { stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } } },
    });
    await flushPromises();
    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as ModulePageSessionView;
    session.handleListModeChange('recycleBin');
    await session.selectListDetailRecord({ id: 'deleted-r', deleted: true, version: 2 });
    await flushPromises();
    await appDataChangeDispatcher.dispatch({
      changeSetId: 'retained-collection-changed',
      changes: [{ type: 'collection-changed', moduleAlias: 'crm.customer' }],
    });
    await flushPromises();
    await new Promise((resolve) => setTimeout(resolve, 5));
    await flushPromises();
    expect(session.detailLoadFailed).toBe(false);
    expect(session.selectedRecord?.title).toBe('保留记录');
    expect(reads).toHaveLength(2);
    expect(reads.every((path) => path.endsWith('/recycle-bin/view/deleted-r'))).toBe(true);
    wrapper.unmount();
  });

  it('workflow changes refresh record actions before the ordinary editor can reopen', async () => {
    let available = true;
    let actionReads = 0;
    globalThis.fetch = async (input) => {
      const path = new Request(input).url;
      if (path.endsWith('/context'))
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [
            { actionCode: 'view', authorized: true },
            { actionCode: 'update', authorized: true },
          ],
          uiDescriptor: { moduleAlias: 'crm.customer', page: page() },
        });
      if (path.endsWith('/actions/record-1')) {
        actionReads += 1;
        return Response.json({ actions: [{ actionCode: 'update', available }] });
      }
      if (path.endsWith('/view/record-1'))
        return Response.json({ id: 'record-1', title: '业务记录', version: 1 });
      throw new Error(`Unexpected request: ${path}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: { stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } } },
    });
    await flushPromises();
    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as ModulePageSessionView;
    session.handleRowAction({ key: 'view' }, { id: 'record-1', title: '业务记录', version: 1 });
    await flushPromises();
    await session.context.recordActions('record-1');
    expect(session.context.action('update', 'record-1')?.available).toBe(true);
    available = false;
    session.handleWorkflowChanged();
    await flushPromises();
    expect(actionReads).toBe(2);
    expect(session.context.action('update', 'record-1')?.available).toBe(false);
    await session.editRecord({ id: 'record-1', title: '业务记录', version: 1 });
    expect(session.editorMode).toBe('view');
    wrapper.unmount();
  });

  it.each(['STATIC', 'DYNAMIC'])(
    'gives %s relation forms a stable wide drawer without changing simple forms',
    async (moduleKind) => {
      let relations: object[] = [];
      globalThis.fetch = async () =>
        Response.json({
          moduleAlias: 'crm.customer',
          moduleKind,
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: { moduleAlias: 'crm.customer', page: page(), detailRelations: relations },
        });
      configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
      window.localStorage.setItem(
        'muyun.preference.module-page.detail-surface.crm.customer',
        JSON.stringify('drawer'),
      );
      for (const [detailRelations, expectedWidth] of [
        [[], 'standard'],
        [[embeddedRelation('lines', 'line', 'amount')], 'extraWide'],
        [[{ ...embeddedRelation('lines', 'line', 'amount'), visible: { constant: false } }], 'standard'],
      ] as const) {
        relations = [...detailRelations];
        const wrapper = shallowMount(ModulePageHost, {
          global: { stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } } },
          props: {
            descriptor: {
              pageType: 'dynamic-module',
              openMode: 'dynamic-runner',
              hostType: 'module-page-host',
              tabPolicy: { identity: 'by-menu' },
              target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
            },
          },
        });
        await flushPromises();
        const drawer = wrapper.findComponent({ name: 'RecordModeDrawer' });
        expect(drawer.props('width')).toBe(expectedWidth);
        wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('action', { key: 'create' });
        await flushPromises();
        expect(drawer.props('width')).toBe(expectedWidth);
        wrapper.unmount();
      }
    },
  );

  it.each(['FLAT_MANAGEMENT', 'LIST_DETAIL_CARD', 'TREE_MANAGEMENT'] as const)(
    'routes %s navigator interaction through PageNavigatorExplorer',
    async (template) => {
      globalThis.fetch = async (input) => {
        const request = new Request(input);
        if (request.url.endsWith('/platform.module/crm.customer/context')) {
          return Response.json({
            moduleAlias: 'crm.customer',
            capabilities: [],
            actions: [{ actionCode: 'create', authorized: true }],
            uiDescriptor: {
              schemaVersion: '1',
              moduleAlias: 'crm.customer',
              page: page({
                template,
                navigator: {
                  contextBindings: [
                    {
                      source: 'NAVIGATOR',
                      sourceKey: 'tenant',
                      target: 'FORM_DEFAULT',
                      targetKey: 'ownerId',
                    },
                    { source: 'NAVIGATOR', sourceKey: 'tenant', target: 'LIST_QUERY', targetKey: 'ownerId' },
                    {
                      source: 'NAVIGATOR',
                      sourceKey: 'organization',
                      target: 'NAVIGATOR_QUERY',
                      targetKey: 'organizationId',
                      targetNavigatorLevelKey: 'tenant',
                    },
                  ],
                  levels: [
                    {
                      key: 'organization',
                      kind: 'MICRO_LIST',
                      sourceModuleAlias: 'iam.organization',
                      title: '组织',
                    },
                    {
                      key: 'tenant',
                      kind: 'MICRO_LIST',
                      sourceModuleAlias: 'iam.tenant',
                      title: '租户',
                    },
                  ],
                },
              }),
            },
          });
        }
        if (request.url.endsWith('/platform.module/iam.tenant/reference-context')) {
          return Response.json({ moduleAlias: 'iam.tenant', capabilities: [], actions: [] });
        }
        if (request.url.endsWith('/platform.module/iam.organization/reference-context')) {
          return Response.json({ moduleAlias: 'iam.organization', capabilities: [], actions: [] });
        }
        if (request.url.endsWith('/crm.customer/query')) {
          return Response.json({
            records: [],
            total: 0,
            pageNum: 1,
            pageSize: 20,
            pages: 0,
            totalKnown: true,
          });
        }
        throw new Error(`Unexpected request: ${request.url}`);
      };
      configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

      const wrapper = mount(ModulePageHost, {
        props: {
          descriptor: {
            pageType: 'dynamic-module',
            openMode: 'dynamic-runner',
            hostType: 'dynamic-module-host',
            tabPolicy: { identity: 'by-menu' },
            target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
          },
        },
        global: {
          stubs: {
            StaticManagementLayout: {
              name: 'StaticManagementLayout',
              props: ['detailSubtitle'],
              template:
                '<section><slot v-for="index in 2" name="navigator" :index="index - 1" /><slot name="explorer" /><slot /></section>',
            },
            ManagementWorkspace: { template: '<section><slot /></section>' },
            ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
            RecordExplorerPanel: { template: '<section><slot /></section>' },
            TreeRecordExplorer: { name: 'TreeRecordExplorer', template: '<div />' },
            CrudRecordListExplorer: { name: 'CrudRecordListExplorer', template: '<div />' },
            RecordQueryListPanel: { name: 'RecordQueryListPanel', template: '<div />' },
            RecordPanelState: { name: 'RecordPanelState', template: '<div />' },
            NavigatorPanelActions: { name: 'NavigatorPanelActions', template: '<div />' },
          },
        },
      });
      await flushPromises();

      const navigators = wrapper.findAllComponents({ name: 'PageNavigatorExplorer' });
      expect(navigators).toHaveLength(2);
      const organization = navigators.find((item) => item.props('level').descriptor.key === 'organization')!;
      const tenant = navigators.find((item) => item.props('level').descriptor.key === 'tenant')!;
      expect(organization.props('ready')).toBe(true);
      expect(tenant.props('ready')).toBe(false);
      expect(tenant.findComponent({ name: 'CrudRecordListExplorer' }).exists()).toBe(false);
      organization.vm.$emit('select', { id: 'organization-1', title: '总部' });
      await flushPromises();
      expect(tenant.props('ready')).toBe(true);
      expect(tenant.findComponent({ name: 'CrudRecordListExplorer' }).exists()).toBe(true);
      expect(tenant.props('externalQueryValues')).toEqual({ organizationId: 'organization-1' });
      tenant.vm.$emit('select', { id: 'team-1', title: '培训工作区' });
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      expect(session.recordFormScopeContext).toBe('租户：培训工作区');
      const create = await session.prepareAssistantCreate();
      create();
      await flushPromises();
      if (template === 'FLAT_MANAGEMENT')
        expect(wrapper.findComponent({ name: 'StaticManagementLayout' }).props('detailSubtitle')).toBe(
          '租户：培训工作区',
        );
      else
        expect(wrapper.findComponent({ name: 'RecordDetailPanel' }).props('subtitle')).toBe(
          '租户：培训工作区',
        );
      expect(session.assistantNavigatorScopes()).toEqual([]);
      wrapper.unmount();
    },
  );

  it('executes a declared detail action block through the standard record action endpoint', async () => {
    const ExtensionDrawer = defineComponent({ name: 'ExtensionDrawer', template: '<section>扩展</section>' });
    configureModulePageEnhancements([
      {
        id: 'customer-flat-detail-extension',
        target: { moduleAlias: 'crm.customer' },
        detail: {
          actions: [
            {
              key: 'configure-extension',
              title: '配置扩展',
              run({ openDrawer }) {
                openDrawer({ title: '配置扩展', component: ExtensionDrawer });
              },
            },
          ],
        },
      },
    ]);
    const requests: Request[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [{ actionCode: 'submit', title: '提交', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page({ template: 'FLAT_MANAGEMENT' }),
          },
        });
      }
      if (request.url.endsWith('/platform.menu/customer-menu/entry?clientType=WEB')) {
        return Response.json({
          entry: { menuId: 'customer-menu', moduleAlias: 'crm.customer', pageMode: 'LIST' },
          clientType: 'WEB',
          mainEntityAlias: 'customer',
          resolvedConfig: {
            uiFields: [],
            queryItems: [],
            actionBlocks: [{ type: 'action', key: 'submit', actionCode: 'submit', title: '提交' }],
          },
          openApiPath: '/crm.customer/openapi',
        });
      }
      if (request.url.endsWith('/crm.customer/actions/customer-1')) {
        return Response.json({
          recordId: 'customer-1',
          actions: [{ actionCode: 'submit', available: true }],
        });
      }
      if (request.url.endsWith('/crm.customer/view/customer-1')) {
        return Response.json({ id: 'customer-1', title: '客户一', version: 1 });
      }
      if (request.url.endsWith('/crm.customer/submit/customer-1')) {
        return Response.json({ changed: true });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          menuId: 'customer-menu',
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          StaticManagementLayout: {
            template: '<section><slot name="explorer" /><slot name="detail-actions" /><slot /></section>',
          },
          RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
          UiModal: { name: 'UiModal', template: '<section><slot /></section>' },
        },
      },
    });
    await flushPromises();

    wrapper.findComponent({ name: 'CrudRecordListExplorer' }).vm.$emit('select', { id: 'customer-1' });
    await flushPromises();

    const actionBar = wrapper
      .findAllComponents({ name: 'RecordActionBar' })
      .find((item) =>
        (item.props('actions') as Array<{ actionCode?: string }>).some(
          (action) => action.actionCode === 'submit',
        ),
      );
    expect(actionBar).toBeDefined();
    actionBar!.vm.$emit('action', { key: 'page-action-block:entry:submit:0', actionCode: 'submit' });
    await flushPromises();

    expect(requests.some((request) => request.url.endsWith('/crm.customer/submit/customer-1'))).toBe(true);

    const flatActionBar = wrapper
      .findAllComponents({ name: 'RecordActionBar' })
      .find((item) =>
        (item.props('actions') as Array<{ key?: string }>).some(
          (action) => action.key === 'configure-extension',
        ),
      );
    expect(flatActionBar).toBeDefined();
    flatActionBar!.vm.$emit('action', { key: 'configure-extension' });
    await flushPromises();
    expect(wrapper.findComponent({ name: 'RecordDetailDrawer' }).props('title')).toBe('配置扩展');
  });

  it('refreshes record actions after permission changes when the user retains record view access', async () => {
    let permissionsChanged = false;
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [
            { actionCode: 'view', actionLevel: 'RECORD', authorized: true },
            { actionCode: 'update', actionLevel: 'RECORD', authorized: true },
            { actionCode: 'managePermissions', actionLevel: 'RECORD', authorized: true },
          ],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page({
              template: 'FLAT_MANAGEMENT',
              managedActions: true,
              actions: [
                { actionCode: 'update', anchor: 'DETAIL' },
                { actionCode: 'managePermissions', anchor: 'DETAIL', operation: 'MANAGE_PERMISSIONS' },
              ],
            }),
          },
        });
      }
      if (request.url.endsWith('/crm.customer/actions/customer-1')) {
        return Response.json({
          recordId: 'customer-1',
          actions: permissionsChanged
            ? [
                { actionCode: 'view', available: true },
                { actionCode: 'update', available: false, reason: '已移除编辑权限' },
                { actionCode: 'managePermissions', available: false, reason: '已移除授权权限' },
              ]
            : [
                { actionCode: 'view', available: true },
                { actionCode: 'update', available: true },
                { actionCode: 'managePermissions', available: true },
              ],
        });
      }
      if (request.url.endsWith('/crm.customer/view/customer-1')) {
        return Response.json({ id: 'customer-1', title: '客户一', version: 1 });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ModulePageHostRuntime: false,
          ModuleHttpProvider: false,
          ManagementWorkspace: { template: '<section><slot /></section>' },
          StaticManagementLayout: {
            template: '<section><slot name="explorer" /><slot name="detail-actions" /><slot /></section>',
          },
          RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
          ModuleRecordDetailActions: false,
          RecordActionBar: false,
        },
      },
    });
    await flushPromises();
    wrapper.findComponent({ name: 'CrudRecordListExplorer' }).vm.$emit('select', { id: 'customer-1' });
    await flushPromises();

    wrapper.findComponent({ name: 'RecordActionBar' }).vm.$emit('action', {
      key: 'page-placement:DETAIL:managePermissions',
      actionCode: 'managePermissions',
    });
    await flushPromises();
    expect(wrapper.findComponent({ name: 'RecordPermissionDialog' }).exists()).toBe(true);

    permissionsChanged = true;
    wrapper.findComponent({ name: 'RecordPermissionDialog' }).vm.$emit('changed');
    await flushPromises();

    const actions = wrapper.findComponent({ name: 'AdaptiveHeaderActionBar' }).props('actions') as Array<{
      actionCode?: string;
      disabled?: boolean;
    }>;
    expect(actions).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ actionCode: 'update', disabled: true }),
        expect.objectContaining({ actionCode: 'managePermissions', disabled: true }),
      ]),
    );
    wrapper.unmount();
  });

  it('clears the detail after permission changes revoke record view access', async () => {
    let permissionsChanged = false;
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [
            { actionCode: 'view', actionLevel: 'RECORD', authorized: true },
            { actionCode: 'managePermissions', actionLevel: 'RECORD', authorized: true },
          ],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page({
              template: 'FLAT_MANAGEMENT',
              managedActions: true,
              actions: [
                { actionCode: 'managePermissions', anchor: 'DETAIL', operation: 'MANAGE_PERMISSIONS' },
              ],
            }),
          },
        });
      }
      if (request.url.endsWith('/crm.customer/actions/customer-1')) {
        return Response.json({
          recordId: 'customer-1',
          actions: permissionsChanged
            ? [{ actionCode: 'view', available: false, reason: '已失去查看权限' }]
            : [
                { actionCode: 'view', available: true },
                { actionCode: 'managePermissions', available: true },
              ],
        });
      }
      if (request.url.endsWith('/crm.customer/view/customer-1')) {
        return permissionsChanged
          ? Response.json({ code: 'ACCESS_DENIED', message: '已失去查看权限' }, { status: 403 })
          : Response.json({ id: 'customer-1', title: '客户一', version: 1 });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ModulePageHostRuntime: false,
          ModuleHttpProvider: false,
          ManagementWorkspace: { template: '<section><slot /></section>' },
          StaticManagementLayout: {
            template: '<section><slot name="explorer" /><slot name="detail-actions" /><slot /></section>',
          },
          RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
          ModuleRecordDetailActions: false,
          RecordActionBar: false,
        },
      },
    });
    await flushPromises();
    wrapper.findComponent({ name: 'CrudRecordListExplorer' }).vm.$emit('select', { id: 'customer-1' });
    await flushPromises();
    wrapper.findComponent({ name: 'RecordActionBar' }).vm.$emit('action', {
      key: 'page-placement:DETAIL:managePermissions',
      actionCode: 'managePermissions',
    });
    await flushPromises();

    permissionsChanged = true;
    wrapper.findComponent({ name: 'RecordPermissionDialog' }).vm.$emit('changed');
    await flushPromises();

    expect(wrapper.findComponent({ name: 'RecordPermissionDialog' }).exists()).toBe(false);
    expect(wrapper.findComponent({ name: 'ModulePageRecordContent' }).exists()).toBe(false);
    wrapper.unmount();
  });

  it('limits flat detail contributions to an active normal record-view lifecycle', async () => {
    const ExtensionDrawer = defineComponent({
      name: 'LifecycleExtensionDrawer',
      template: '<section>扩展</section>',
    });
    configureModulePageEnhancements([
      {
        id: 'customer-flat-lifecycle-extension',
        target: { moduleAlias: 'crm.customer' },
        detail: {
          actions: [
            {
              key: 'configure-extension',
              title: '配置扩展',
              run({ openDrawer }) {
                openDrawer({ title: '配置扩展', component: ExtensionDrawer });
              },
            },
          ],
        },
      },
    ]);
    let finishFirstView!: (response: Response) => void;
    let firstView = true;
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: ['RECYCLE_BIN'],
          actions: [
            { actionCode: 'update', authorized: true },
            { actionCode: 'delete', authorized: true },
            { actionCode: 'recycleBinQuery', authorized: true },
          ],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page({ template: 'FLAT_MANAGEMENT' }),
          },
        });
      }
      if (request.url.endsWith('/platform.menu/customer-menu/entry?clientType=WEB')) {
        return Response.json({
          entry: { menuId: 'customer-menu', moduleAlias: 'crm.customer', pageMode: 'LIST' },
          clientType: 'WEB',
          mainEntityAlias: 'customer',
          resolvedConfig: { uiFields: [], queryItems: [], actionBlocks: [] },
          openApiPath: '/crm.customer/openapi',
        });
      }
      if (request.url.endsWith('/crm.customer/actions/customer-1')) {
        return Response.json({
          recordId: 'customer-1',
          actions: [
            { actionCode: 'update', available: true },
            { actionCode: 'delete', available: true },
          ],
        });
      }
      if (request.url.endsWith('/crm.customer/view/customer-1')) {
        if (firstView) {
          firstView = false;
          return new Promise<Response>((resolve) => (finishFirstView = resolve));
        }
        return Response.json({ id: 'customer-1', title: '客户一', version: 1 });
      }
      if (request.url.includes('/crm.customer/recycle-bin/query'))
        return Response.json({ records: [], total: 0 });
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          menuId: 'customer-menu',
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          StaticManagementLayout: {
            template:
              '<section><slot name="explorer-actions" /><slot name="explorer" /><slot name="explorer-footer" /><slot name="detail-actions" /><slot /></section>',
          },
          RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
          UiModal: { name: 'UiModal', template: '<section><slot /></section>' },
        },
      },
    });
    await flushPromises();

    const explorer = wrapper.findComponent({ name: 'CrudRecordListExplorer' });
    explorer.vm.$emit('select', { id: 'customer-1' });
    await flushPromises();
    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as ModulePageSessionView;
    // The route can supply an ID before the server confirms access to the detail.
    expect(session.detailLoading).toBe(true);
    expect(session.enhancementDetailActions).toEqual([]);
    expect(session.flatManagementDetailActions).toEqual([]);
    finishFirstView(Response.json({}, { status: 403 }));
    await flushPromises();
    expect(session.detailLoadFailed).toBe(true);
    expect(session.enhancementDetailActions).toEqual([]);
    expect(session.flatManagementDetailActions).toEqual([]);
    session.handleDetailAction({ key: 'configure-extension' });
    await flushPromises();
    expect(wrapper.findComponent({ name: 'RecordDetailDrawer' }).exists()).toBe(false);
    session.retryLoadDetail();
    await flushPromises();
    expect(session.detailLoadFailed).toBe(false);
    const actionBar = () => wrapper.findComponent({ name: 'RecordActionBar' });
    expect(actionBar().props('actions')).toEqual(
      expect.arrayContaining([expect.objectContaining({ key: 'configure-extension' })]),
    );

    actionBar().vm.$emit('action', { key: 'edit', actionCode: 'update' });
    await flushPromises();
    expect(actionBar().props('actions')).not.toEqual(
      expect.arrayContaining([expect.objectContaining({ key: 'configure-extension' })]),
    );
    actionBar().vm.$emit('action', { key: 'configure-extension' });
    await flushPromises();
    expect(wrapper.findComponent({ name: 'RecordDetailDrawer' }).exists()).toBe(false);

    actionBar().vm.$emit('action', { key: 'cancel' });
    await flushPromises();
    wrapper.findComponent({ name: 'RecycleBinModeButton' }).vm.$emit('click');
    await flushPromises();
    expect(actionBar().props('actions')).not.toEqual(
      expect.arrayContaining([expect.objectContaining({ key: 'configure-extension' })]),
    );
    actionBar().vm.$emit('action', { key: 'configure-extension' });
    await flushPromises();
    expect(wrapper.findComponent({ name: 'RecordDetailDrawer' }).exists()).toBe(false);
  });

  it('submits a signed local-edit form with its versioned action contract', async () => {
    const requests: Request[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [{ actionCode: 'editBaseInfo', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page({ template: 'FLAT_MANAGEMENT' }),
          },
        });
      }
      if (request.url.endsWith('/platform.menu/customer-menu/entry?clientType=WEB')) {
        return Response.json({
          entry: { menuId: 'customer-menu', moduleAlias: 'crm.customer', pageMode: 'LIST' },
          clientType: 'WEB',
          mainEntityAlias: 'customer',
          resolvedConfig: {
            uiFields: [],
            queryItems: [],
            actionBlocks: [
              {
                type: 'localEdit',
                key: 'base',
                actionCode: 'editBaseInfo',
                title: '编辑资料',
                submitPath: '/crm.customer/editBaseInfo/{recordId}',
                localEditForm: {
                  uiConfigId: 'customer-local-form',
                  fields: [{ fieldName: 'name', fieldTitle: '名称', visible: true }],
                  submitContract: {
                    recordRequired: true,
                    recordVersionRequired: true,
                    fieldNamesRequired: true,
                    uiConfigIdPayloadKey: 'uiConfigId',
                  },
                },
              },
            ],
          },
          openApiPath: '/crm.customer/openapi',
        });
      }
      if (request.url.endsWith('/crm.customer/actions/customer-1'))
        return Response.json({
          recordId: 'customer-1',
          actions: [{ actionCode: 'editBaseInfo', available: true }],
        });
      if (request.url.endsWith('/crm.customer/view/customer-1'))
        return Response.json({ id: 'customer-1', title: '客户一', name: '旧名称', version: 7 });
      if (request.url.endsWith('/crm.customer/editBaseInfo/customer-1'))
        return Response.json({ changed: true });
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          menuId: 'customer-menu',
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          StaticManagementLayout: {
            template: '<section><slot name="explorer" /><slot name="detail-actions" /><slot /></section>',
          },
          RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
          UiModal: { name: 'UiModal', template: '<section><slot /></section>' },
        },
      },
    });
    await flushPromises();
    wrapper.findComponent({ name: 'CrudRecordListExplorer' }).vm.$emit('select', { id: 'customer-1' });
    await flushPromises();
    const actionBar = wrapper
      .findAllComponents({ name: 'RecordActionBar' })
      .find((item) =>
        (item.props('actions') as Array<{ actionCode?: string }>).some(
          (action) => action.actionCode === 'editBaseInfo',
        ),
      );
    actionBar!.vm.$emit('action', { key: 'page-local-edit:entry:base:0', actionCode: 'editBaseInfo' });
    await flushPromises();
    const localForm = wrapper.findComponent({ name: 'RecordFormFields' });
    localForm.vm.$emit('validity-change', { valid: false, errors: { name: '请输入有效数字' } });
    wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
    await flushPromises();
    expect(requests.some((request) => request.url.endsWith('/crm.customer/editBaseInfo/customer-1'))).toBe(
      false,
    );

    localForm.vm.$emit('validity-change', { valid: true, errors: {} });
    wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
    await flushPromises();
    const submit = requests.find((request) => request.url.endsWith('/crm.customer/editBaseInfo/customer-1'));
    expect(submit).toBeDefined();
    expect(await submit!.json()).toEqual({
      recordId: 'customer-1',
      record: { id: 'customer-1', version: 7, values: { name: '旧名称' } },
      fieldNames: ['name'],
      payload: { uiConfigId: 'customer-local-form' },
    });
  });

  it.each([400, 409, 422])(
    'shows a local-edit %s rejection through the host form without duplicate global feedback',
    async (status) => {
      const globalFeedback = vi
        .spyOn(errorFeedback, 'presentPlatformError')
        .mockImplementation(normalizeError);
      let fieldName = 'name';
      const requests: Request[] = [];
      globalThis.fetch = async (input, init) => {
        const request = new Request(input, init);
        requests.push(request);
        if (request.url.endsWith('/platform.module/crm.customer/context')) {
          return Response.json({
            moduleAlias: 'crm.customer',
            capabilities: [],
            actions: [{ actionCode: 'editBaseInfo', authorized: true }],
            uiDescriptor: {
              schemaVersion: '1',
              moduleAlias: 'crm.customer',
              page: page({ template: 'FLAT_MANAGEMENT' }),
            },
          });
        }
        if (request.url.endsWith('/platform.menu/customer-menu/entry?clientType=WEB')) {
          return Response.json({
            entry: { menuId: 'customer-menu', moduleAlias: 'crm.customer', pageMode: 'LIST' },
            clientType: 'WEB',
            mainEntityAlias: 'customer',
            resolvedConfig: {
              uiFields: [],
              queryItems: [],
              actionBlocks: [
                {
                  type: 'localEdit',
                  key: 'base',
                  actionCode: 'editBaseInfo',
                  title: '编辑资料',
                  submitPath: '/crm.customer/editBaseInfo/{recordId}',
                  localEditForm: {
                    uiConfigId: 'customer-local-form',
                    fields: [{ fieldName: 'name', fieldTitle: '名称', visible: true }],
                    submitContract: {
                      recordRequired: true,
                      recordVersionRequired: true,
                      fieldNamesRequired: true,
                      uiConfigIdPayloadKey: 'uiConfigId',
                    },
                  },
                },
              ],
            },
            openApiPath: '/crm.customer/openapi',
          });
        }
        if (request.url.endsWith('/crm.customer/actions/customer-1'))
          return Response.json({
            recordId: 'customer-1',
            actions: [{ actionCode: 'editBaseInfo', available: true }],
          });
        if (request.url.endsWith('/crm.customer/view/customer-1'))
          return Response.json({ id: 'customer-1', title: '客户一', name: '旧名称', version: 7 });
        if (request.url.endsWith('/crm.customer/editBaseInfo/customer-1'))
          return Response.json(
            { message: '名称不允许', targets: [{ kind: 'field', fieldName }] },
            { status },
          );
        throw new Error(`Unexpected request: ${request.url}`);
      };
      configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
      const wrapper = shallowMount(ModulePageHost, {
        props: {
          descriptor: {
            pageType: 'dynamic-module',
            openMode: 'dynamic-runner',
            hostType: 'dynamic-module-host',
            tabPolicy: { identity: 'by-menu' },
            menuId: 'customer-menu',
            target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
          },
        },
        global: {
          stubs: {
            StaticManagementLayout: {
              template: '<section><slot name="explorer" /><slot name="detail-actions" /><slot /></section>',
            },
            RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
            UiModal: { name: 'UiModal', template: '<section><slot /></section>' },
          },
        },
      });
      await flushPromises();
      wrapper.findComponent({ name: 'CrudRecordListExplorer' }).vm.$emit('select', { id: 'customer-1' });
      await flushPromises();
      const actionBar = wrapper
        .findAllComponents({ name: 'RecordActionBar' })
        .find((item) =>
          (item.props('actions') as Array<{ actionCode?: string }>).some(
            (action) => action.actionCode === 'editBaseInfo',
          ),
        );
      actionBar!.vm.$emit('action', { key: 'page-local-edit:entry:base:0', actionCode: 'editBaseInfo' });
      await flushPromises();
      const localForm = wrapper.findComponent({ name: 'RecordFormFields' });
      localForm.vm.$emit('validity-change', { valid: false, errors: { name: '请输入有效数字' } });
      wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
      await flushPromises();
      expect(requests.some((request) => request.url.endsWith('/crm.customer/editBaseInfo/customer-1'))).toBe(
        false,
      );

      localForm.vm.$emit('validity-change', { valid: true, errors: {} });
      wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
      await flushPromises();
      expect(localForm.props('serverErrors')).toEqual({ name: '名称不允许' });
      expect(localForm.props('record')).toMatchObject({ name: '旧名称', version: 7 });
      expect(globalFeedback).not.toHaveBeenCalled();
      localForm.vm.$emit('update:field', 'name', '新名称');
      await flushPromises();
      expect(localForm.props('serverErrors')).toEqual({});
      fieldName = 'unknown';
      wrapper.findComponent({ name: 'UiModal' }).vm.$emit('confirm');
      await flushPromises();
      expect(localForm.props('serverErrors')).toEqual({});
      expect(wrapper.find('[role="alert"]').text()).toBe('名称不允许');
      expect(globalFeedback).not.toHaveBeenCalled();
      localForm.vm.$emit('update:field', 'name', '再次修改');
      await flushPromises();
      expect(wrapper.find('[role="alert"]').exists()).toBe(false);
      wrapper.unmount();
      globalFeedback.mockRestore();
    },
  );

  it('merges frontend-owned list enhancements into the standard descriptor runner', async () => {
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [{ actionCode: 'crm.customer.conversation', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page(),
          },
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });
    configureModulePageEnhancements([
      {
        id: 'customer-conversation',
        target: { moduleAlias: 'crm.customer', viewCode: 'default_list' },
        list: {
          actions: [
            {
              key: 'conversation',
              actionCode: 'crm.customer.conversation',
              title: '对话',
              run: () => undefined,
            },
          ],
          columns: [
            {
              key: 'conversationStatus',
              title: '对话状态',
              cell: { template: '<span>对话状态</span>' },
            },
          ],
          rowActions: [
            {
              key: 'conversation',
              actionCode: 'crm.customer.conversation',
              title: '对话',
              run: () => undefined,
            },
          ],
        },
      },
    ]);

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } },
      },
    });

    await flushPromises();

    expect(wrapper.find('.module-workspace').classes()).toContain('module-workspace--management');
    const panel = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(panel.props('extraActions')).toEqual([
      expect.objectContaining({ key: 'conversation', actionCode: 'crm.customer.conversation' }),
    ]);
    expect(panel.props('additionalColumns')).toEqual([
      expect.objectContaining({ key: 'conversationStatus', title: '对话状态' }),
    ]);
    expect(panel.props('extraRowActionsOf')()).toEqual([
      expect.objectContaining({ key: 'conversation', actionCode: 'crm.customer.conversation' }),
    ]);
    expect(panel.props('pageSize')).toBe(20);
    expect(panel.props('sortable')).toBe(true);
    panel.vm.$emit('pageSizeChange', 50);
    await flushPromises();
    expect(panel.props('pageSize')).toBe(50);
    expect(window.localStorage.getItem('muyun.preference.module-page.list-page-size.crm.customer')).toBe(
      '50',
    );
  });

  it('forwards recycle-bin mode through the standard module runner and clears the active detail', async () => {
    let resolveDetail: ((record: { id: string; title: string }) => void) | undefined;
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/platform.module/platform.application/context')) {
        return Response.json({
          moduleAlias: 'platform.application',
          capabilities: ['RECYCLE_BIN'],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'platform.application',
            page: page(),
          },
        });
      }
      if (request.url.endsWith('/platform.application/view/app-1')) {
        return new Promise<Response>((resolve) => {
          resolveDetail = (record) => resolve(Response.json(record));
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'platform.application', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: { ManagementWorkspace: { template: '<section><slot /></section>' } },
      },
    });
    await flushPromises();

    const panel = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(panel.props('mode')).toBe('normal');
    panel.vm.$emit('rowAction', { key: 'edit' }, { id: 'app-1' });
    await flushPromises();
    expect(wrapper.findComponent({ name: 'RecordDetailPanel' }).exists()).toBe(true);
    expect(wrapper.findComponent({ name: 'RecordModeDrawer' }).exists()).toBe(false);
    await panel.vm.$emit('modeChange', 'recycleBin');
    expect(panel.props('mode')).toBe('recycleBin');
    expect(wrapper.findComponent({ name: 'RecordModeDrawer' }).exists()).toBe(false);
    resolveDetail?.({ id: 'app-1', title: '平台应用' });
    await flushPromises();
    expect(wrapper.findComponent({ name: 'RecordModeDrawer' }).exists()).toBe(false);
  });

  it('renders the flat management template as an inline explorer and detail workspace', async () => {
    const requests: Request[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request);
      if (request.url.endsWith('/platform.module/platform.application/context')) {
        return Response.json({
          moduleAlias: 'platform.application',
          capabilities: ['RECYCLE_BIN'],
          actions: [
            { actionCode: 'create', authorized: true },
            { actionCode: 'update', authorized: true },
            { actionCode: 'delete', authorized: true },
          ],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'platform.application',
            page: {
              template: 'FLAT_MANAGEMENT',
              explorer: {
                title: '应用列表',
                searchPlaceholder: '搜索应用名称、alias 或 ID',
                emptyDescription: '暂无应用',
                recordLabel: '应用',
                fallbackTitle: '未命名应用',
                titleField: 'title',
                mutedWhenDisabled: true,
              },
              detail: {
                emptyDescription: '请选择应用，或新建应用',
                createTitle: '新建应用',
                editor: {
                  viewCode: 'default_form',
                  viewKind: 'FORM',
                  fields: [
                    {
                      fieldRef: { fieldName: 'title' },
                      label: '应用名称',
                      visible: { kind: 'CONSTANT', value: true },
                      required: { kind: 'CONSTANT', value: true },
                      readOnly: { kind: 'CONSTANT', value: false },
                    },
                    {
                      fieldRef: { fieldName: 'payload' },
                      label: '扩展信息',
                      visible: { kind: 'CONSTANT', value: true },
                      required: { kind: 'CONSTANT', value: false },
                      readOnly: { kind: 'CONSTANT', value: false },
                      fieldControl: { alias: 'json', rendererType: 'JSON', valueShape: 'SCALAR' },
                    },
                  ],
                },
              },
              traits: ['STANDARD_CRUD'],
            },
          },
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'platform.application', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: {
            template: '<section><slot name="actions" /><slot /><slot name="footer" /></section>',
          },
          RecordDetailPanel: {
            template: '<section><slot name="status" /><slot name="actions" /><slot /></section>',
          },
          StaticManagementLayout: {
            template:
              '<section><slot name="explorer-actions" /><slot name="explorer" /><slot name="explorer-footer" /><slot name="detail-status" /><slot name="detail-actions" /><slot /></section>',
          },
        },
      },
    });
    await flushPromises();

    const explorer = wrapper.findComponent({ name: 'CrudRecordListExplorer' });
    expect(explorer.exists()).toBe(true);
    expect(explorer.props('emptyDescription')).toBe('暂无应用');
    expect(explorer.props('fallbackTitle')).toBe('未命名应用');
    expect(explorer.props('mode')).toBe('normal');
    expect(
      (explorer.props('itemOf') as (record: { id: string; title: string }) => { secondary?: string })({
        id: 'application-1',
        title: '旧应用',
      }).secondary,
    ).toBeUndefined();
    expect(wrapper.findComponent({ name: 'RecordModeDrawer' }).exists()).toBe(false);

    explorer.vm.$emit('select', { id: 'application-1', title: '旧应用' });
    await flushPromises();
    wrapper.findComponent({ name: 'ModuleActionButton' }).vm.$emit('click');
    await flushPromises();

    const content = wrapper.findComponent({ name: 'ModulePageRecordContent' });
    expect(content.props('formFields')).toEqual(expect.any(Map));
    expect(content.props('formFields').get('title')).toEqual(expect.objectContaining({ label: '应用名称' }));

    const actionBar = wrapper.findComponent({ name: 'RecordActionBar' });
    expect(actionBar.props('recordId')).toBeUndefined();
    expect(actionBar.props('actions')).toEqual(
      expect.arrayContaining([expect.objectContaining({ key: 'save', actionCode: 'create' })]),
    );

    // The shared card content propagates form validity to the host save boundary.
    content.vm.$emit('validity-change', { valid: false, errors: { payload: '请输入有效 JSON' } });
    await flushPromises();
    expect(
      (actionBar.props('actions') as Array<{ key: string; disabled?: boolean }>).find(
        (action) => action.key === 'save',
      )?.disabled,
    ).toBe(false);
    actionBar.vm.$emit('action', { key: 'save', actionCode: 'create' });
    await flushPromises();
    expect(requests.some((request) => request.url.endsWith('/platform.application/create'))).toBe(false);
    expect(content.props('validationRequestKey')).toBe(1);
  });

  it('uses the same record grant for the standard view row action and double-click', async () => {
    let viewRequests = 0;
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [
            { actionCode: 'view', authorized: true },
            { actionCode: 'crm.customer.view_summary', authorized: true },
          ],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page(),
          },
        });
      }
      if (request.url.endsWith('/crm.customer/actions/customer-1')) {
        return Response.json({
          actions: [{ actionCode: 'crm.customer.view_summary', available: false, reason: '无权查看' }],
        });
      }
      if (request.url.endsWith('/crm.customer/view/customer-1')) {
        viewRequests += 1;
        return Response.json({ id: 'customer-1' });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });
    configureModulePageEnhancements([
      {
        id: 'customer-summary',
        target: { moduleAlias: 'crm.customer', viewCode: 'default_list' },
        recordView: {
          authorizationActionCode: 'crm.customer.view_summary',
          drawer: { component: { template: '<section>客户摘要</section>' }, loadRecord: false },
        },
      },
    ]);

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
    });

    await flushPromises();

    const panel = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(panel.props('standardCrudRowActionCodes')).toEqual({});
    panel.vm.$emit('rowAction', { key: 'view' }, { id: 'customer-1' });
    await flushPromises();
    panel.vm.$emit('rowDblclick', { id: 'customer-1' });
    await flushPromises();

    expect(viewRequests).toBe(0);
    expect(wrapper.findComponent({ name: 'RecordModeDrawer' }).props('open')).toBe(false);
  });

  it('opens the platform drawer without a generic detail read when the record grant allows it', async () => {
    let viewRequests = 0;
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [
            { actionCode: 'view', authorized: true },
            { actionCode: 'crm.customer.view_summary', authorized: true },
          ],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page(),
          },
        });
      }
      if (request.url.endsWith('/crm.customer/actions/customer-1')) {
        return Response.json({
          actions: [{ actionCode: 'crm.customer.view_summary', available: true }],
        });
      }
      if (request.url.endsWith('/crm.customer/view/customer-1')) {
        viewRequests += 1;
        return Response.json({ id: 'customer-1' });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });
    configureModulePageEnhancements([
      {
        id: 'customer-summary',
        target: { moduleAlias: 'crm.customer', viewCode: 'default_list' },
        recordView: {
          authorizationActionCode: 'crm.customer.view_summary',
          drawer: { component: { template: '<section>客户摘要</section>' }, loadRecord: false },
        },
      },
    ]);

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
    });

    await flushPromises();

    const panel = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    panel.vm.$emit('rowDblclick', { id: 'customer-1' });
    await flushPromises();

    expect(viewRequests).toBe(0);
    const drawer = wrapper.findComponent({ name: 'RecordModeDrawer' });
    expect(drawer.exists()).toBe(true);
    expect(drawer.props('editAvailable')).toBe(false);
  });

  it('supplies scoped-list selection to extension action state, execution, and drawers', async () => {
    const stateScopes: Array<{ moduleAlias: string; record?: { id?: string } } | undefined> = [];
    let executedScope: { moduleAlias: string; record?: { id?: string } } | undefined;
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/mr.knowledge_file/context')) {
        return Response.json({
          moduleAlias: 'mr.knowledge_file',
          capabilities: [],
          actions: [{ actionCode: 'mr.knowledge_file.agent_chat_ask', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'mr.knowledge_file',
            page: page({
              navigator: {
                contextBindings: [
                  {
                    source: 'NAVIGATOR',
                    sourceKey: 'directory',
                    target: 'LIST_QUERY',
                    targetKey: 'directoryId',
                  },
                  {
                    source: 'NAVIGATOR',
                    sourceKey: 'directory',
                    target: 'FORM_DEFAULT',
                    targetKey: 'directoryId',
                  },
                ],
                levels: [
                  {
                    key: 'directory',
                    kind: 'TREE',
                    sourceModuleAlias: 'mr.knowledge_directory',
                    title: '知识库目录',
                    searchPlaceholder: '搜索目录',
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/mr.knowledge_directory/reference-context')) {
        return Response.json({ moduleAlias: 'mr.knowledge_directory', capabilities: [], actions: [] });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });
    const ScopeDrawer = {
      name: 'ScopeDrawer',
      props: ['context'],
      template: '<span class="scope-drawer">{{ context.scope?.record?.id }}</span>',
    };
    configureModulePageEnhancements([
      {
        id: 'knowledge-file-simulation',
        target: { moduleAlias: 'mr.knowledge_file', viewCode: 'default_list' },
        list: {
          actions: [
            {
              key: 'agent-chat',
              actionCode: 'mr.knowledge_file.agent_chat_ask',
              title: '模拟问答',
              state: ({ scope }) => {
                stateScopes.push(scope);
                return { disabled: scope?.record?.id == null };
              },
              run: ({ scope, openDrawer }) => {
                executedScope = scope;
                openDrawer({ title: '模拟问答', component: ScopeDrawer });
              },
            },
          ],
        },
      },
    ]);

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'mr.knowledge_file', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /></section>' },
          RecordDetailDrawer: { template: '<section><slot /></section>' },
          ScopeDrawer,
        },
      },
    });

    await flushPromises();

    const panel = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(panel.props('extraActions')).toEqual([
      expect.objectContaining({ key: 'agent-chat', disabled: true }),
    ]);
    expect(stateScopes.at(-1)).toMatchObject({ moduleAlias: 'mr.knowledge_directory' });

    wrapper
      .findComponent({ name: 'PageNavigatorExplorer' })
      .vm.$emit('select', { id: 'directory-1', title: '设备资料' });
    await flushPromises();

    expect(panel.props('externalQueryValues')).toEqual({ directoryId: 'directory-1' });
    expect(panel.props('extraActions')).toEqual([
      expect.objectContaining({ key: 'agent-chat', disabled: false }),
    ]);
    panel.vm.$emit('action', { key: 'agent-chat' });
    await flushPromises();

    expect(executedScope).toMatchObject({
      moduleAlias: 'mr.knowledge_directory',
      record: { id: 'directory-1', title: '设备资料' },
    });
    expect(wrapper.find('.scope-drawer').text()).toBe('directory-1');
  });

  it('keeps a list dormant until every declared navigator scope is selected', async () => {
    window.localStorage.setItem('muyun.preference.module-page.detail-surface.crm.customer', '"drawer"');
    let detailRequests = 0;
    const targetRequests: Request[] = [];
    let listPageContextHeader: string | null | undefined;
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page({
              navigator: {
                contextBindings: [
                  { source: 'NAVIGATOR', sourceKey: 'tenant', target: 'LIST_QUERY', targetKey: 'tenantId' },
                  { source: 'NAVIGATOR', sourceKey: 'tenant', target: 'FORM_DEFAULT', targetKey: 'tenantId' },
                  {
                    source: 'NAVIGATOR',
                    sourceKey: 'tenant',
                    target: 'NAVIGATOR_QUERY',
                    targetKey: 'tenantId',
                    targetNavigatorLevelKey: 'organization',
                  },
                  {
                    source: 'NAVIGATOR',
                    sourceKey: 'organization',
                    target: 'LIST_QUERY',
                    targetKey: 'organizationId',
                  },
                  {
                    source: 'NAVIGATOR',
                    sourceKey: 'organization',
                    target: 'FORM_DEFAULT',
                    targetKey: 'organizationId',
                  },
                ],
                levels: [
                  {
                    key: 'tenant',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'iam.tenant',
                    title: '租户',
                    searchPlaceholder: '搜索租户',
                  },
                  {
                    key: 'organization',
                    kind: 'TREE',
                    sourceModuleAlias: 'iam.organization',
                    title: '组织',
                    searchPlaceholder: '搜索组织',
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/purchase.supplier/view-context')) {
        targetRequests.push(request);
        return Response.json({ moduleAlias: 'purchase.supplier', capabilities: [], actions: [] });
      }
      if (request.url.endsWith('/purchase.supplier/view/supplier-1')) {
        targetRequests.push(request);
        return Response.json({ id: 'supplier-1', title: '供应商' });
      }
      if (request.url.endsWith('/platform.module/iam.tenant/reference-context')) {
        return Response.json({ moduleAlias: 'iam.tenant', capabilities: [], actions: [] });
      }
      if (request.url.endsWith('/platform.module/iam.organization/reference-context')) {
        return Response.json({ moduleAlias: 'iam.organization', capabilities: ['tree'], actions: [] });
      }
      if (request.url.endsWith('/crm.customer/view/customer-1')) {
        detailRequests += 1;
        return Response.json({ id: 'customer-1', title: '客户一' });
      }
      if (request.url.endsWith('/crm.customer/query')) {
        listPageContextHeader = request.headers.get('X-MuYun-Page-Context');
        return Response.json({ records: [], total: 0, pageNum: 1, pageSize: 20, pages: 0, totalKnown: true });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () =>
        createHttpClient({
          baseUrl: 'http://api.local',
          token: 'session-token',
          headers: { 'X-MuYun-Tenant-Id': 'session-tenant' },
        }),
    });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /></section>' },
        },
      },
    });
    await flushPromises();

    const explorers = wrapper
      .findAllComponents({ name: 'PageNavigatorExplorer' })
      .filter((explorer) => explorer.props('level').context.moduleAlias === 'iam.tenant');
    const treeExplorer = wrapper
      .findAllComponents({ name: 'PageNavigatorExplorer' })
      .find((explorer) => explorer.props('level').context.moduleAlias === 'iam.organization');
    const panel = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(explorers).toHaveLength(1);
    expect(treeExplorer).toBeDefined();
    expect(panel.props('ready')).toBe(false);

    panel.vm.$emit('select', { id: 'customer-1', title: '客户一' });
    await flushPromises();
    expect(detailRequests).toBe(0);

    panel.vm.$emit('rowDblclick', { id: 'customer-1', title: '客户一' });
    await flushPromises();
    expect(detailRequests).toBe(1);

    explorers[0].vm.$emit('select', { id: 'tenant-1', title: '甲租户' });
    await flushPromises();
    expect(panel.props('externalQueryValues')).toEqual({ tenantId: 'tenant-1' });
    expect(panel.props('ready')).toBe(false);
    expect(treeExplorer?.props('externalQueryValues')).toEqual({ tenantId: 'tenant-1' });

    treeExplorer?.vm.$emit('select', { id: 'organization-1', title: '总部' });
    await flushPromises();
    expect(panel.props('externalQueryValues')).toEqual({
      tenantId: 'tenant-1',
      organizationId: 'organization-1',
    });
    expect(panel.props('ready')).toBe(true);
    await panel.props('context').crud.query();
    expect(listPageContextHeader).toBe('{"tenant":"tenant-1","organization":"organization-1"}');

    const referenceBrowser = wrapper
      .findComponent({ name: 'ModuleReferenceRecordDetailBrowser' })
      .props('browser');
    await referenceBrowser.open('purchase.supplier', 'supplier-1');
    expect(targetRequests).toHaveLength(2);
    for (const request of targetRequests) {
      expect(request.headers.get('X-MuYun-Page-Context')).toBeNull();
      expect(request.headers.get('X-MuYun-Menu-Id')).toBeNull();
      expect(request.headers.get('X-MuYun-Tenant-Id')).toBe('session-tenant');
      expect(request.headers.get('Authorization')).toBe('Bearer session-token');
    }

    explorers[0].vm.$emit('select', { id: 'tenant-2', title: '乙租户' });
    await flushPromises();
    expect(panel.props('externalQueryValues')).toEqual({ tenantId: 'tenant-2' });
    expect(panel.props('ready')).toBe(false);
  });

  it('auto-selects and hides a single navigator while retaining its downstream binding', async () => {
    configureModulePageEnhancements([
      {
        id: 'tenant-range',
        target: { moduleAlias: 'demo.position' },
        navigator: createTenantScopeNavigator({ platformLevel: false }),
      },
    ]);
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/demo.position/context')) {
        return Response.json({
          moduleAlias: 'demo.position',
          capabilities: [],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.position',
            page: page({
              navigator: {
                contextBindings: [
                  { source: 'NAVIGATOR', sourceKey: 'tenant', target: 'LIST_QUERY', targetKey: 'tenantId' },
                  { source: 'NAVIGATOR', sourceKey: 'tenant', target: 'FORM_DEFAULT', targetKey: 'tenantId' },
                ],
                levels: [
                  {
                    key: 'tenant',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'iam.tenant',
                    title: '租户',
                    searchPlaceholder: '搜索租户',
                    singleResultPolicy: 'AUTO_SELECT_AND_HIDE',
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/iam.tenant/reference-context')) {
        return Response.json({ moduleAlias: 'iam.tenant', capabilities: [], actions: [] });
      }
      if (request.url.endsWith('/iam.organization/view/organization-1')) {
        return Response.json({ id: 'organization-1', title: '总部' });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.position', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /></section>' },
        },
      },
    });
    await flushPromises();

    const navigator = wrapper.findComponent({ name: 'PageNavigatorExplorer' });
    const list = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(navigator.props('level').descriptor.title).toBe('\u7ba1\u7406\u8303\u56f4');
    navigator.vm.$emit('loaded', [{ id: 'partial', title: '当前页唯一记录' }], false);
    await flushPromises();
    expect(list.props('externalQueryValues')).not.toEqual({ tenantId: 'partial' });
    expect(wrapper.findComponent({ name: 'PageNavigatorExplorer' }).exists()).toBe(true);
    navigator.vm.$emit('loaded', [{ id: 'xcmg', title: '徐工集团' }], true);
    await flushPromises();

    expect(list.props('externalQueryValues')).toEqual({ tenantId: 'xcmg' });
    expect(wrapper.findComponent({ name: 'CrudRecordListExplorer' }).exists()).toBe(false);
  });

  it('waits for the navigator query and its initial selection before completing page settlement', async () => {
    const requests: string[] = [];
    let releaseQuery!: (response: Response) => void;
    const pendingQuery = new Promise<Response>((resolve) => (releaseQuery = resolve));
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      requests.push(request.url);
      if (request.url.endsWith('/platform.module/demo.position/context')) {
        return Response.json({
          moduleAlias: 'demo.position',
          capabilities: [],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.position',
            page: page({
              navigator: {
                contextBindings: [
                  { source: 'NAVIGATOR', sourceKey: 'tenant', target: 'LIST_QUERY', targetKey: 'tenantId' },
                ],
                levels: [
                  {
                    key: 'tenant',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'iam.tenant',
                    title: '租户',
                    initialSelectionPolicy: 'FIRST_RECORD',
                    management: {},
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/iam.tenant/reference-context')) {
        return Response.json({ moduleAlias: 'iam.tenant', capabilities: ['CRUD'], actions: [] });
      }
      if (request.url.endsWith('/iam.tenant/navigator/reference/query')) return pendingQuery;
      return Response.json({ records: [], total: 0 });
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.position', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          PageNavigatorExplorer: false,
          CrudRecordListExplorer: false,
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /></section>' },
        },
      },
    });
    try {
      await flushPromises();
      expect(wrapper.findComponent({ name: 'PageNavigatorExplorer' }).exists()).toBe(true);
      expect(requests.join('\n')).toContain('http://api.local/iam.tenant/navigator/reference/query');
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as import('@/dynamic-page-runtime/useModulePageSession').ModulePageSessionView;
      let settled = false;
      const settlement = session.settleAssistantPageState(new AbortController().signal).then(() => {
        settled = true;
      });
      await flushPromises();
      expect(settled).toBe(false);
      releaseQuery(
        Response.json({
          records: [
            { id: 'demo', title: '演示租户' },
            { id: 'other', title: '其他租户' },
          ],
          total: 2,
          pageNum: 1,
          pageSize: 200,
          pages: 1,
          totalKnown: true,
        }),
      );
      await settlement;
      expect(session.selectedNavigatorRecords.tenant?.id).toBe('demo');
      expect(wrapper.findComponent({ name: 'RecordQueryListPanel' }).props('externalQueryValues')).toEqual({
        tenantId: 'demo',
      });
    } finally {
      releaseQuery(Response.json({ records: [], total: 0 }));
      wrapper.unmount();
    }
  });

  it('selects the first declared navigator record without hiding a multi-record source', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/demo.position/context')) {
        return Response.json({
          moduleAlias: 'demo.position',
          capabilities: [],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.position',
            page: page({
              navigator: {
                contextBindings: [
                  { source: 'NAVIGATOR', sourceKey: 'tenant', target: 'LIST_QUERY', targetKey: 'tenantId' },
                ],
                levels: [
                  {
                    key: 'tenant',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'iam.tenant',
                    title: '租户',
                    searchPlaceholder: '搜索租户',
                    initialSelectionPolicy: 'FIRST_RECORD',
                    management: {},
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/iam.tenant/reference-context')) {
        return Response.json({
          moduleAlias: 'iam.tenant',
          capabilities: [],
          actions: [
            { actionCode: 'create', authorized: true },
            { actionCode: 'update', authorized: true },
            { actionCode: 'delete', authorized: true },
          ],
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.position', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /><slot name="actions" /></section>' },
        },
      },
    });
    await flushPromises();

    const navigator = wrapper.findComponent({ name: 'PageNavigatorExplorer' });
    const list = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    navigator.vm.$emit('loaded', [
      { id: 'tenant-a', title: '甲租户' },
      { id: 'tenant-b', title: '乙租户' },
    ]);
    await flushPromises();

    expect(list.props('externalQueryValues')).toEqual({ tenantId: 'tenant-a' });
    expect(wrapper.findComponent({ name: 'PageNavigatorExplorer' }).exists()).toBe(true);
    expect(navigator.props('createDisabled')).toBe(false);
    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as ModulePageSessionView;
    const staleCreate = await session.prepareAssistantNavigatorCreate('tenant');
    navigator.vm.$emit('select', { id: 'tenant-b', title: '乙租户' });
    await flushPromises();
    expect(() => staleCreate()).toThrow('导航范围或编辑状态已变化');
    expect(session.assistantNavigatorEditor).toBeUndefined();

    navigator.vm.$emit('deselect');
    await flushPromises();
    expect(list.props('externalQueryValues')).toBeUndefined();

    navigator.vm.$emit('loaded', [
      { id: 'tenant-a', title: '甲租户' },
      { id: 'tenant-b', title: '乙租户' },
    ]);
    await flushPromises();
    expect(list.props('externalQueryValues')).toBeUndefined();
  });

  it.each(['page-button', 'workbench-refresh'])(
    'blocks failed bootstrap and recovers through %s',
    async (retry) => {
      let unavailable = true;
      let entryRequests = 0;
      globalThis.fetch = async (input) => {
        const request = new Request(input);
        if (request.url.endsWith('/platform.menu/organization-menu/entry?clientType=WEB')) {
          entryRequests += 1;
          if (!unavailable)
            return Response.json({
              entry: { moduleAlias: 'iam.organization', pageMode: 'LIST' },
              clientType: 'WEB',
              mainEntityAlias: 'organization',
              resolvedConfig: { uiFields: [], queryItems: [] },
              openApiPath: '/iam.organization/openapi',
            });
          return new Response(JSON.stringify({ message: '页面入口不可用' }), {
            status: 500,
            headers: { 'content-type': 'application/json' },
          });
        }
        if (request.url.endsWith('/platform.module/iam.organization/context')) {
          return Response.json({
            moduleAlias: 'iam.organization',
            capabilities: ['TREE'],
            abilities: ['tree'],
            actions: [],
          });
        }
        throw new Error(`Unexpected request: ${request.url}`);
      };
      configureModuleContext({
        httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
      });

      const wrapper = shallowMount(ModulePageHost, {
        props: {
          descriptor: {
            pageType: 'dynamic-module',
            openMode: 'dynamic-runner',
            hostType: 'dynamic-module-host',
            menuId: 'organization-menu',
            tabPolicy: { identity: 'by-menu' },
            target: { moduleAlias: 'iam.organization', pageMode: 'LIST' },
          },
        },
        global: {
          stubs: {
            RecordPanelState: {
              props: ['description'],
              template: '<div class="record-panel-state">{{ description }}</div>',
            },
          },
        },
      });

      await flushPromises();

      expect(wrapper.text()).toContain('系统异常，操作未完成');
      expect(wrapper.text()).not.toContain('页面入口不可用');
      expect(wrapper.find('management-workspace-stub').exists()).toBe(false);
      expect(wrapper.find('tree-record-explorer-stub').exists()).toBe(false);
      expect(wrapper.find('record-query-list-panel-stub').exists()).toBe(false);
      unavailable = false;
      if (retry === 'page-button')
        await wrapper.findComponent({ name: 'RecordPanelButton' }).trigger('click');
      else wrapper.vm.refreshList();
      await flushPromises();
      expect(entryRequests).toBe(2);
      expect(wrapper.text()).not.toContain('页面入口不可用');
      const session = wrapper.findComponent({ name: 'ModulePageHostRuntime' }).props('session');
      expect(session.pageReady).toBe(true);
      expect(session.pageBootstrapError).toBeUndefined();
    },
  );

  it('uses the bootstrap page mode instead of a stale menu snapshot', async () => {
    const requests: string[] = [];
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      requests.push(request.url);
      if (request.url.endsWith('/platform.menu/customer-menu/entry?clientType=WEB')) {
        return Response.json({
          entry: { moduleAlias: 'crm.customer', pageMode: 'FORM' },
          clientType: 'WEB',
          mainEntityAlias: 'customer',
          resolvedConfig: { uiFields: [], queryItems: [] },
          openApiPath: '/crm.customer/openapi',
        });
      }
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({ moduleAlias: 'crm.customer', capabilities: [], actions: [] });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          menuId: 'customer-menu',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
    });

    await flushPromises();

    expect(wrapper.text()).toContain('FORM入口暂未接入模块页面运行器');
    expect(wrapper.find('record-query-list-panel-stub').exists()).toBe(false);
    expect(requests.some((url) => url.endsWith('/crm.customer/query'))).toBe(false);
  });

  it('allows business-owned module triggers to refresh the active list without remounting it', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/mr.knowledge_file/context')) {
        return Response.json({ moduleAlias: 'mr.knowledge_file', capabilities: [], actions: [] });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'mr.knowledge_file', pageMode: 'LIST' },
        },
      },
    });

    await flushPromises();
    const panel = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(panel.props('reloadKey')).toBe(0);
    expect(refreshModulePageList('mr.other_file')).toBe(false);
    expect(refreshModulePageList('mr.knowledge_file')).toBe(true);
    await flushPromises();

    expect(panel.props('reloadKey')).toBe(1);
    expect(wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm).toBe(panel.vm);
    wrapper.unmount();
    expect(refreshModulePageList('mr.knowledge_file')).toBe(false);
  });

  it('refreshes a tree module through its tree list carrier', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/demo.tree/context')) {
        return Response.json({
          moduleAlias: 'demo.tree',
          capabilities: ['TREE'],
          abilities: ['tree'],
          actions: [],
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.tree', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /><slot name="actions" /></section>' },
        },
      },
    });

    await flushPromises();
    const explorer = wrapper.findComponent({ name: 'TreeRecordExplorer' });
    expect(explorer.props('reloadKey')).toBe(0);
    expect(refreshModulePageList('demo.tree')).toBe(true);
    await flushPromises();

    expect(explorer.props('reloadKey')).toBe(1);
    wrapper.unmount();
  });

  it('applies a tree-management navigator selection to the primary tree query', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/iam.organization/context')) {
        return Response.json({
          moduleAlias: 'iam.organization',
          capabilities: ['TREE'],
          abilities: ['tree'],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'iam.organization',
            page: page({
              template: 'TREE_MANAGEMENT',
              navigator: {
                contextBindings: [
                  { source: 'NAVIGATOR', sourceKey: 'tenant', target: 'LIST_QUERY', targetKey: 'tenantId' },
                  { source: 'NAVIGATOR', sourceKey: 'tenant', target: 'FORM_DEFAULT', targetKey: 'tenantId' },
                ],
                levels: [
                  {
                    key: 'tenant',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'iam.tenant',
                    title: '租户',
                    searchPlaceholder: '搜索租户',
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/iam.tenant/reference-context')) {
        return Response.json({ moduleAlias: 'iam.tenant', capabilities: [], actions: [] });
      }
      if (request.url.endsWith('/iam.organization/view/organization-1')) {
        return Response.json({ id: 'organization-1', title: '总部' });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'iam.organization', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /><slot name="actions" /></section>' },
        },
      },
    });

    await flushPromises();
    expect(wrapper.find('.module-workspace').classes()).toContain('module-workspace--management');
    const tenantExplorer = wrapper.findComponent({ name: 'PageNavigatorExplorer' });
    expect(tenantExplorer).toBeDefined();
    expect(
      wrapper
        .findAllComponents({ name: 'TreeRecordExplorer' })
        .find((explorer) => explorer.props('context').moduleAlias === 'iam.organization'),
    ).toBeUndefined();

    tenantExplorer.vm.$emit('select', { id: 'tenant-1', title: '甲租户' });
    await flushPromises();
    const organizationTree = wrapper
      .findAllComponents({ name: 'TreeRecordExplorer' })
      .find((explorer) => explorer.props('context').moduleAlias === 'iam.organization');
    expect(organizationTree).toBeDefined();
    expect(organizationTree?.props('externalQueryValues')).toEqual({ tenantId: 'tenant-1' });

    organizationTree?.vm.$emit('select', { id: 'organization-1', title: '总部' });
    await flushPromises();
    expect(organizationTree?.props('selectedId')).toBe('organization-1');

    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as import('@/dynamic-page-runtime/useModulePageSession').ModulePageSessionView;
    (await session.prepareAssistantCreate({ asChildOfSelectedRecord: true }))();
    await flushPromises();
    expect(session.editorMode).toBe('create');
    expect(session.editingRecord).toMatchObject({ tenantId: 'tenant-1', parentId: 'organization-1' });
    session.closeTreeCardEditor();
    await flushPromises();
    const staleChild = await session.prepareAssistantCreate({ asChildOfSelectedRecord: true });

    tenantExplorer.vm.$emit('select', { id: 'tenant-2', title: '乙租户' });
    await flushPromises();
    expect(organizationTree?.props('selectedId')).toBeUndefined();
    expect(organizationTree?.props('externalQueryValues')).toEqual({ tenantId: 'tenant-2' });
    expect(staleChild).toThrow('Record creation is unavailable');
  });

  it('preselects a navigator only from its reference-authorized loaded records and consumes the entry once', async () => {
    const requests: Request[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request);
      if (request.url.endsWith('/platform.module/demo.action/context')) {
        return Response.json({
          moduleAlias: 'demo.action',
          capabilities: [],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.action',
            page: page({
              navigator: {
                contextBindings: [],
                levels: [
                  {
                    key: 'module',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'platform.module',
                    title: '模块',
                    searchPlaceholder: '搜索模块',
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/platform.module/reference-context')) {
        return Response.json({ moduleAlias: 'platform.module', capabilities: [], actions: [] });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-params' },
          target: { moduleAlias: 'demo.action', pageMode: 'LIST' },
          params: {
            _muyunNavigatorModuleAlias: 'platform.module',
            _muyunNavigatorRecordId: 'platform.application',
          },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /><slot name="actions" /></section>' },
        },
      },
    });

    await flushPromises();
    const navigator = wrapper
      .findAllComponents({ name: 'PageNavigatorExplorer' })
      .find((explorer) => explorer.props('level').context.moduleAlias === 'platform.module');
    expect(navigator).toBeDefined();
    navigator!.vm.$emit('loaded', [
      { id: 'platform.application', title: '平台应用' },
      { id: 'platform.module', title: '平台模块' },
    ]);
    await flushPromises();
    expect(navigator!.props('selectedId')).toBe('platform.application');

    await wrapper.setProps({
      descriptor: {
        ...wrapper.props('descriptor'),
        params: {
          _muyunNavigatorModuleAlias: 'platform.module',
          _muyunNavigatorRecordId: 'platform.module',
        },
      },
    });
    await flushPromises();
    expect(navigator!.props('selectedId')).toBeUndefined();
    expect(requests.some((request) => request.url.includes('/platform.module/view/'))).toBe(false);
  });

  it('does not let a delayed prior entry resolution overwrite a replacement entry', async () => {
    let resolveFirstEntryQuery: ((response: Response) => void) | undefined;
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/platform.module/demo.action/context')) {
        return Response.json({
          moduleAlias: 'demo.action',
          capabilities: [],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.action',
            page: page({
              navigator: {
                contextBindings: [],
                levels: [
                  {
                    key: 'module',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'platform.module',
                    title: '模块',
                    searchPlaceholder: '搜索模块',
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/platform.module/reference-context')) {
        return Response.json({ moduleAlias: 'platform.module', capabilities: [], actions: [] });
      }
      if (request.url.endsWith('/platform.module/navigator/reference/query')) {
        const body = (await request.clone().json()) as {
          conditions?: Array<{ values?: string[] }>;
        };
        if (body.conditions?.[0]?.values?.[0] === 'module-a') {
          return new Promise<Response>((resolve) => {
            resolveFirstEntryQuery = resolve;
          });
        }
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-params' },
          target: { moduleAlias: 'demo.action', pageMode: 'LIST' },
          params: {
            _muyunNavigatorModuleAlias: 'platform.module',
            _muyunNavigatorRecordId: 'module-a',
          },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /><slot name="actions" /></section>' },
        },
      },
    });

    await flushPromises();
    const navigator = wrapper
      .findAllComponents({ name: 'PageNavigatorExplorer' })
      .find((explorer) => explorer.props('level').context.moduleAlias === 'platform.module');
    expect(navigator).toBeDefined();
    navigator!.vm.$emit('loaded', [{ id: 'other-module', title: '其他模块' }]);
    await flushPromises();
    expect(resolveFirstEntryQuery).toBeDefined();

    await wrapper.setProps({
      descriptor: {
        ...wrapper.props('descriptor'),
        params: {
          _muyunNavigatorModuleAlias: 'platform.module',
          _muyunNavigatorRecordId: 'module-b',
        },
      },
    });
    navigator!.vm.$emit('loaded', [{ id: 'module-b', title: '模块 B' }]);
    await flushPromises();
    expect(navigator!.props('selectedId')).toBe('module-b');

    resolveFirstEntryQuery!(
      Response.json({
        records: [{ id: 'module-a', title: '模块 A' }],
        total: 1,
        pageNum: 1,
        pageSize: 1,
        pages: 1,
        totalKnown: true,
      }),
    );
    await flushPromises();
    expect(navigator!.props('selectedId')).toBe('module-b');
  });

  it('ignores an entry navigator record absent from the authoritative reference result', async () => {
    const requests: Request[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request);
      if (request.url.endsWith('/platform.module/demo.action/context')) {
        return Response.json({
          moduleAlias: 'demo.action',
          capabilities: [],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.action',
            page: page({
              navigator: {
                contextBindings: [],
                levels: [
                  {
                    key: 'module',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'platform.module',
                    title: '模块',
                    searchPlaceholder: '搜索模块',
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/platform.module/reference-context')) {
        return Response.json({ moduleAlias: 'platform.module', capabilities: [], actions: [] });
      }
      if (request.url.endsWith('/platform.module/navigator/reference/query')) {
        return Response.json({ records: [], total: 0, pageNum: 1, pageSize: 1, pages: 0, totalKnown: true });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-params' },
          target: { moduleAlias: 'demo.action', pageMode: 'LIST' },
          params: {
            _muyunNavigatorModuleAlias: 'platform.module',
            _muyunNavigatorRecordId: 'not-authorized',
          },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /><slot name="actions" /></section>' },
        },
      },
    });

    await flushPromises();
    const navigator = wrapper
      .findAllComponents({ name: 'PageNavigatorExplorer' })
      .find((explorer) => explorer.props('level').context.moduleAlias === 'platform.module');
    expect(navigator).toBeDefined();
    navigator!.vm.$emit('loaded', [{ id: 'platform.application', title: '平台应用' }]);
    await flushPromises();
    expect(navigator!.props('selectedId')).toBeUndefined();
    const exactReferenceQuery = requests.find((request) =>
      request.url.endsWith('/platform.module/navigator/reference/query'),
    );
    expect(exactReferenceQuery).toBeDefined();
    expect(await exactReferenceQuery!.json()).toMatchObject({
      page: { pageNum: 1, pageSize: 1 },
      conditions: [{ fieldName: 'id', operator: 'EQ', values: ['not-authorized'] }],
      navigatorHostModuleAlias: 'demo.action',
      navigatorTargetLevelKey: 'module',
    });
  });

  it('does not open a manageable downstream navigator until its declared incoming scope is selected', async () => {
    const parentPickerQueryValues: Array<Record<string, unknown> | undefined> = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/platform.module/demo.tree/context')) {
        return Response.json({
          moduleAlias: 'demo.tree',
          capabilities: ['TREE'],
          abilities: ['tree'],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.tree',
            page: page({
              template: 'TREE_MANAGEMENT',
              navigator: {
                contextBindings: [
                  {
                    source: 'NAVIGATOR',
                    sourceKey: 'tenant',
                    target: 'NAVIGATOR_QUERY',
                    targetKey: 'tenantId',
                    targetNavigatorLevelKey: 'category',
                  },
                ],
                levels: [
                  { key: 'tenant', kind: 'MICRO_LIST', sourceModuleAlias: 'iam.tenant', title: '租户' },
                  {
                    key: 'category',
                    kind: 'TREE',
                    sourceModuleAlias: 'iam.position_category',
                    title: '岗位分类',
                    management: { editorSurface: 'default_form' },
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/iam.tenant/reference-context')) {
        return Response.json({ moduleAlias: 'iam.tenant', capabilities: [], actions: [] });
      }
      if (request.url.endsWith('/platform.module/iam.position_category/reference-context')) {
        return Response.json({
          moduleAlias: 'iam.position_category',
          capabilities: ['TREE'],
          abilities: ['tree'],
          actions: [
            { actionCode: 'create', authorized: true },
            { actionCode: 'update', authorized: true },
            { actionCode: 'delete', authorized: true },
          ],
          uiDescriptor: {
            moduleAlias: 'iam.position_category',
            editorSurfaces: [
              {
                key: 'default_form',
                editor: {
                  viewCode: 'default_form',
                  viewKind: 'FORM',
                  fields: [
                    {
                      fieldRef: { fieldName: 'parentId' },
                      label: '上级分类',
                      visible: { constant: true },
                      required: { constant: false },
                      readOnly: { constant: false },
                    },
                  ],
                },
              },
            ],
          },
        });
      }
      if (request.url.endsWith('/iam.position_category/navigator/reference/tree/query')) {
        const body = (await request.json()) as { externalQueryValues?: Record<string, unknown> };
        parentPickerQueryValues.push(body.externalQueryValues);
        return Response.json({
          records: [{ record: { id: 'category-1', title: '技术岗位' }, children: [] }],
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.tree', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          PageNavigatorExplorer: {
            name: 'PageNavigatorExplorer',
            props: ['level', 'ready', 'createDisabled', 'createDisabledReason'],
            emits: ['create', 'select'],
            template: '<section><slot name="editor" /></section>',
          },
        },
      },
    });
    await flushPromises();

    const explorers = wrapper.findAllComponents({ name: 'PageNavigatorExplorer' });
    const tenant = explorers.find((explorer) => explorer.props('level').descriptor.key === 'tenant');
    const category = explorers.find((explorer) => explorer.props('level').descriptor.key === 'category');
    expect(category?.props('createDisabled')).toBe(true);
    expect(category?.props('ready')).toBe(false);
    expect(category?.props('createDisabledReason')).toBe('请先完成上游范围选择');

    category?.vm.$emit('create');
    await flushPromises();
    const categoryEditor = () =>
      wrapper
        .findAllComponents({ name: 'NavigatorManagementEditor' })
        .find((editor) => editor.props('context').moduleAlias === 'iam.position_category');
    expect(categoryEditor()?.props('open')).toBe(false);

    tenant?.vm.$emit('select', { id: 'tenant-1', title: '甲租户' });
    await flushPromises();
    expect(category?.props('createDisabled')).toBe(false);
    expect(category?.props('ready')).toBe(true);
    category?.vm.$emit('create');
    await flushPromises();
    expect(categoryEditor()?.props('open')).toBe(true);
    const parentPicker = (
      categoryEditor()?.props('pickerConfigs') as {
        parentId?: { loadTree?: () => Promise<unknown> };
      }
    ).parentId;
    await parentPicker?.loadTree?.();
    expect(parentPickerQueryValues).toContainEqual({ tenantId: 'tenant-1' });

    tenant?.vm.$emit('select', { id: 'tenant-2', title: '乙租户' });
    await flushPromises();
    expect(categoryEditor()?.props('open')).toBe(false);
  });

  it('routes a navigator-scoped main tree through its declared resource endpoint', async () => {
    const requestedPaths: string[] = [];
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      const path = new URL(request.url).pathname;
      requestedPaths.push(path);
      if (path === '/platform.module/platform.dictionary_category/context') {
        return Response.json({
          moduleAlias: 'platform.dictionary_category',
          capabilities: ['TREE'],
          sortPartitionFields: ['applicationAlias'],
          actions: [
            'item_create',
            'item_view',
            'item_update',
            'item_delete',
            'item_query',
            'item_tree',
            'item_sort',
          ].map((actionCode) => ({ actionCode, authorized: true })),
          uiDescriptor: {
            schemaVersion: 'module-ui.v6',
            moduleAlias: 'platform.dictionary_category',
            page: page({
              template: 'TREE_MANAGEMENT',
              navigator: {
                levels: [
                  {
                    key: 'category',
                    sourceModuleAlias: 'platform.dictionary_category',
                    kind: 'TREE',
                    title: '字典类目',
                  },
                ],
                contextBindings: [],
              },
              treeResource: {
                resource: 'item',
                scopeNavigatorKey: 'category',
                scopeField: 'categoryId',
                scopeRecordField: 'categoryKind',
                scopeRecordEquals: 'dictionary',
                title: '字典项',
                emptyDescription: '暂无字典项',
                createTitle: '新建字典项',
                sortPartitionFields: ['categoryId'],
              },
            }),
            editorContributions: [childEditor('item', 'title')],
          },
        });
      }
      if (path === '/platform.module/platform.dictionary_category/reference-context') {
        return Response.json({
          moduleAlias: 'platform.dictionary_category',
          capabilities: ['TREE'],
          actions: [],
        });
      }
      if (path === '/platform.dictionary_category/tree-resources/item/category-1/tree') {
        return Response.json({ records: [] });
      }
      if (path === '/platform.dictionary_category/actions/item-1') {
        return Response.json({
          recordId: 'item-1',
          actions: [
            { actionCode: 'view', available: false, reason: 'category action must not govern an item' },
            { actionCode: 'item_view', available: true },
            { actionCode: 'item_update', available: true },
          ],
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-target' },
          target: { moduleAlias: 'platform.dictionary_category', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /><slot name="actions" /></section>' },
        },
      },
    });
    await flushPromises();

    expect(
      wrapper
        .findAllComponents({ name: 'TreeRecordExplorer' })
        .find((explorer) => explorer.props('context').moduleAlias === 'platform.dictionary_category'),
    ).toBeUndefined();
    const categoryNavigator = wrapper.findComponent({ name: 'PageNavigatorExplorer' });
    categoryNavigator.vm.$emit('select', { id: 'folder-1', title: '目录', categoryKind: 'folder' });
    await flushPromises();
    expect(
      wrapper
        .findAllComponents({ name: 'TreeRecordExplorer' })
        .find((explorer) => explorer.props('context').moduleAlias === 'platform.dictionary_category'),
    ).toBeUndefined();
    expect(requestedPaths).not.toContain('/platform.dictionary_category/tree-resources/item/folder-1/tree');

    categoryNavigator.vm.$emit('select', { id: 'category-1', title: '时区', categoryKind: 'dictionary' });
    await flushPromises();

    const tree = wrapper
      .findAllComponents({ name: 'TreeRecordExplorer' })
      .find((explorer) => explorer.props('context').moduleAlias === 'platform.dictionary_category');
    expect(tree).toBeDefined();
    expect(tree!.props('sortPartitionFields')).toEqual(['categoryId']);
    await (
      tree!.props('context') as { abilities: { tree: () => { tree: () => Promise<unknown> } } }
    ).abilities
      .tree()
      .tree();
    const resourceActions = await (
      tree!.props('context') as {
        recordActions: (
          recordId: string,
        ) => Promise<{ actions: Array<{ actionCode: string; available: boolean }> }>;
      }
    ).recordActions('item-1');
    expect(requestedPaths).toContain('/platform.dictionary_category/tree-resources/item/category-1/tree');
    expect(requestedPaths).not.toContain('/platform.dictionary_category/tree');
    expect(resourceActions.actions).toEqual([
      { actionCode: 'view', available: true },
      { actionCode: 'update', available: true },
    ]);
    const firstScopeReloadKey = tree!.props('reloadKey') as number;
    categoryNavigator.vm.$emit('select', { id: 'category-2', title: '语言', categoryKind: 'dictionary' });
    await flushPromises();
    expect(tree!.props('reloadKey')).toBe(firstScopeReloadKey + 1);
    // The host is a navigator, not a tree module itself. TREE_MANAGEMENT still
    // owns a persistent right-side detail card for its tree resource.
    expect(wrapper.findComponent({ name: 'RecordModeDrawer' }).exists()).toBe(false);
  });

  it('rejects business detail drawer enhancements for tree modules instead of silently ignoring them', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/demo.tree/context')) {
        return Response.json({
          moduleAlias: 'demo.tree',
          capabilities: ['TREE'],
          abilities: ['tree'],
          actions: [{ actionCode: 'demo.tree.view_summary', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.tree',
            page: page(),
          },
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({
      httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }),
    });
    configureModulePageEnhancements([
      {
        id: 'tree-summary',
        target: { moduleAlias: 'demo.tree', viewCode: 'default_list' },
        recordView: {
          authorizationActionCode: 'demo.tree.view_summary',
          drawer: { component: { template: '<section>树节点摘要</section>' } },
        },
      },
    ]);

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.tree', pageMode: 'LIST' },
        },
      },
    });

    await flushPromises();

    expect(wrapper.findComponent({ name: 'RecordPanelState' }).props('description')).toBe(
      '模块页面增强 tree-summary 的业务查看呈现仅支持普通列表模块，不支持树模块',
    );
    expect(wrapper.findComponent({ name: 'TreeRecordExplorer' }).exists()).toBe(false);
    expect(refreshModulePageList('demo.tree')).toBe(false);
  });

  it('mounts one navigator extension beside the standard list without exposing its CRUD context', async () => {
    const ScopeTree = {
      name: 'ScopeTree',
      props: ['context'],
      template: '<aside>范围树</aside>',
    };
    const language = createLanguageContext({ languageTag: 'en' });
    const source = codeOperationErrorMessage(language, 'iam.role.scope.platform', '平台角色').source;
    const labelText = {
      source,
      languages: {
        en: {
          text: 'Platform roles',
          requestedTag: 'en',
          resourceTag: 'en',
          missing: false,
          fallback: false,
        },
      },
    };
    const requestHeaders: Headers[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requestHeaders.push(request.headers);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page({
              list: {
                fields: { viewCode: 'default_list', viewKind: 'LIST', fields: [] },
                title: {
                  program: {
                    schemaVersion: 1,
                    profile: 'PAGE_TEXT',
                    referencedFields: ['selection.label'],
                    root: { kind: 'FIELD', field: 'selection.label', arguments: [] },
                  },
                },
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.menu/customer-menu/entry?clientType=WEB')) {
        return Response.json({
          entry: { menuId: 'customer-menu', moduleAlias: 'crm.customer', pageMode: 'LIST' },
          clientType: 'WEB',
          mainEntityAlias: 'customer',
          resolvedConfig: { uiFields: [], queryItems: [], actionBlocks: [] },
          openApiPath: '/crm.customer/openapi',
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    configureModulePageEnhancements([
      {
        id: 'customer-scope-tree',
        target: { moduleAlias: 'crm.customer' },
        navigator: {
          extension: {
            key: 'customer-scope-tree',
            component: ScopeTree,
            selection: {
              kind: 'customerScope',
              initialKey: () => 'platform',
              initialPresentation: () => ({ label: '平台角色', labelText }),
            },
          },
        },
      },
    ]);

    const Owner = defineComponent({
      setup(_, { attrs }) {
        provideLanguageContext(language);
        return () => h(ModulePageHost, { descriptor: attrs.descriptor as StandardModulePageDescriptor });
      },
    });
    const owner = shallowMount(Owner, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          menuId: 'customer-menu',
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ModulePageHost: false,
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordDetailPanel: { template: '<section><slot /><slot name="actions" /></section>' },
        },
      },
    });
    await flushPromises();

    const wrapper = owner.findComponent(ModulePageHost);
    const extension = wrapper.findComponent({ name: 'ScopeTree' });
    expect(extension.exists()).toBe(true);
    expect(extension.props('context')).toEqual(
      expect.objectContaining({
        moduleAlias: 'crm.customer',
        selectionKey: 'platform',
        selectSelectionKey: expect.any(Function),
        refreshList: expect.any(Function),
        reload: expect.any(Function),
      }),
    );
    expect(extension.props('context')).not.toHaveProperty('module');
    expect(
      requestHeaders.some(
        (headers) => headers.get('X-MuYun-Page-Selection') === '{"kind":"customerScope","key":"platform"}',
      ),
    ).toBe(true);
    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as ModulePageSessionView;
    expect(session.modulePageTitle).toBe('Platform roles');
    const calls = requestHeaders.length;
    language.setLanguage('zh-CN');
    await flushPromises();
    expect(session.modulePageTitle).toBe('平台角色');
    expect(requestHeaders.length).toBe(calls);
    language.setLanguage('en');
    await flushPromises();
    expect(session.modulePageTitle).toBe('Platform roles');
    expect(requestHeaders.length).toBe(calls);
    owner.unmount();
  });

  it.each([
    { key: 'platform', ownerScopeType: 'platform', ownerScopeId: null, interrupt: false },
    { key: 'tenant:demo', ownerScopeType: 'tenant', ownerScopeId: 'demo', interrupt: false },
    { key: 'organization:org-1', ownerScopeType: 'organization', ownerScopeId: 'org-1', interrupt: false },
    { key: 'platform', ownerScopeType: 'platform', ownerScopeId: null, interrupt: true },
  ])('preserves resolved selection defaults for $key (interrupted=$interrupt)', async (scope) => {
    const defaults = { ownerScopeType: scope.ownerScopeType, ownerScopeId: scope.ownerScopeId };
    const interrupt = scope.interrupt;
    let resolveDefaults!: (response: Response) => void;
    const pendingDefaults = new Promise<Response>((resolve) => (resolveDefaults = resolve));
    const calls: Headers[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/context'))
        return Response.json({
          moduleAlias: 'iam.role',
          capabilities: [],
          actions: [
            { actionCode: 'create', authorized: true },
            { actionCode: 'update', authorized: true },
          ],
          uiDescriptor: {
            moduleAlias: 'iam.role',
            page: page({
              navigator: {
                levels: [],
                contextBindings: Object.keys(defaults).map((field) => ({
                  source: 'RESOLVED_SELECTION',
                  sourceKey: 'roleScope',
                  target: 'FORM_DEFAULT',
                  targetKey: field,
                })),
              },
            }),
          },
        });
      if (request.url.endsWith('/page-context/form-defaults')) {
        calls.push(request.headers);
        return interrupt ? pendingDefaults : Response.json(defaults);
      }
      if (request.url.endsWith('/iam.role/view/role-1'))
        return Response.json({ id: 'role-1', title: '审批员', version: 1 });
      if (request.url.endsWith('/iam.role/actions/role-1'))
        return Response.json({ actions: [{ actionCode: 'update', available: true }] });
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    configureModulePageEnhancements([
      {
        id: 'role-defaults-test',
        target: { moduleAlias: 'iam.role' },
        navigator: {
          extension: {
            key: 'role-scope',
            component: { template: '<aside />' },
            selection: { kind: 'roleScope', initialKey: () => scope.key },
          },
        },
      },
    ]);
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'iam.role', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /><slot name="detail" /></section>' },
          RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
          ModulePageRecordContent: false,
        },
      },
    });
    await flushPromises();
    if (interrupt) {
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      const pendingCreate = session.createRootRecord();
      await session.editRecord({ id: 'role-1', title: '审批员' });
      expect(session.editorMode).toBe('edit');
      resolveDefaults(Response.json(defaults));
      await expect(pendingCreate).resolves.toBe(false);
      expect(session.editorMode).toBe('edit');
      expect(session.editingRecord?.id).toBe('role-1');
      wrapper.unmount();
      return;
    }
    wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('action', { key: 'create' });
    await flushPromises();
    expect(calls.length).toBeGreaterThan(0);
    expect(
      calls.every(
        (headers) =>
          headers.get('X-MuYun-Page-Selection') === JSON.stringify({ kind: 'roleScope', key: scope.key }),
      ),
    ).toBe(true);
    expect(wrapper.findComponent({ name: 'ModulePageRecordContent' }).props('record')).toMatchObject({
      ownerScopeType: scope.ownerScopeType,
      ...(scope.ownerScopeId === null ? {} : { ownerScopeId: scope.ownerScopeId }),
    });
    wrapper.unmount();
  });

  it.each(['STATIC', 'DYNAMIC'])(
    'summarizes current child preview facts without putting derived child outputs into the draft (%s)',
    async (moduleKind) => {
      const requests: string[] = [];
      let omitChildren = false;
      let failView = false;
      const savedRecord = {
        id: 'saved-invoice',
        total: '257.60',
        lineRows: [{ id: 'old-line', quantity: 12, unitPrice: 17.8, amount: '213.60' }],
      };
      globalThis.fetch = async (input) => {
        const request = new Request(input);
        requests.push(request.url);
        if (request.url.endsWith('/view/saved-invoice')) {
          if (failView) throw new Error('canonical view unavailable');
          return Response.json(omitChildren ? { id: savedRecord.id, total: savedRecord.total } : savedRecord);
        }
        if (request.url.includes('/actions/'))
          return Response.json({ actions: [{ actionCode: 'update', available: true }] });
        if (request.url.endsWith('/reference-context'))
          return Response.json({ moduleAlias: 'demo.product', capabilities: [], actions: [] });
        if (request.url.includes('/fields/status/options'))
          return Response.json([{ code: 'B', title: '已处理', enabled: true }]);
        if (!request.url.endsWith('/context')) throw new Error(`Unexpected request: ${request.url}`);
        return Response.json({
          moduleAlias: 'demo.invoice',
          recordSaveReview: true,
          capabilities: [],
          actions: ['create', 'view', 'update'].map((actionCode) => ({ actionCode, authorized: true })),
          uiDescriptor: {
            moduleAlias: 'demo.invoice',
            moduleKind,
            editorContributions: [
              {
                ...childEditor('line', 'amount'),
                editor: {
                  ...childEditor('line', 'amount').editor,
                  fields: ['quantity', 'unitPrice', 'amount'].map((fieldName) => ({
                    fieldRef: { relationCode: 'line', fieldName },
                    label: fieldName,
                    visible: { constant: true },
                    valueType: 'DECIMAL',
                    inputRequirements: { scale: 2 },
                    readOnly: { constant: fieldName === 'amount' },
                  })),
                },
              },
            ],
            detailRelations: [
              {
                code: 'lineRows',
                title: '明细',
                readOnly: false,
                sourceModuleAlias: 'demo.invoice',
                sourceEntityAlias: 'invoice',
                targetModuleAlias: 'demo.invoice',
                targetEntityAlias: 'line',
                parentBinding: 'lines',
                embeddedField: 'lineRows',
                refreshOnDetailReload: true,
                editing: { mode: 'INLINE', saveMode: 'AGGREGATE_DRAFT' },
              },
            ],
            page: page({
              detail: {
                emptyDescription: '请选择记录',
                createTitle: '新建记录',
                editor: {
                  viewCode: 'default_form',
                  viewKind: 'FORM',
                  fields: [
                    {
                      fieldRef: { fieldName: 'total' },
                      valueType: 'DECIMAL',
                      inputRequirements: { scale: 2 },
                    },
                    {
                      fieldRef: { fieldName: 'privateNote' },
                      label: '人工备注',
                      assistantPolicy: 'DESCRIBE',
                    },
                    { fieldRef: { fieldName: 'categoryId' } },
                    {
                      fieldRef: { fieldName: 'status' },
                      label: '处理状态',
                      readOnly: { constant: true },
                      calculationTiming: 'IMMEDIATE',
                      option: {
                        binding: { sourceType: 'dictionary', source: 'demo.status' },
                        titleField: 'statusTitle',
                        selectionMode: 'SINGLE',
                      },
                    },
                    {
                      fieldRef: { fieldName: 'productId' },
                      reference: {
                        targetModuleAlias: 'demo.product',
                        cardinality: 'ONE',
                        candidateDelivery: 'SOURCE_FIELD',
                        resolvePath: '/references/productId/resolve',
                        candidateDependencies: [
                          { sourceField: 'categoryId', targetField: 'categoryId', required: true },
                        ],
                      },
                    },
                    { fieldRef: { fieldName: 'hasProduct' } },
                  ],
                  formComputeRules: [
                    {
                      code: 'hasProduct',
                      targetField: 'hasProduct',
                      targetValueType: 'BOOLEAN',
                      triggerFields: ['productId'],
                      writePolicy: 'ALWAYS',
                      program: {
                        schemaVersion: 1,
                        profile: 'FORM_COMPUTE',
                        referencedFields: ['hasProduct', 'productId'],
                        root: {
                          kind: 'ASSIGN',
                          operator: '=',
                          arguments: [
                            { kind: 'FIELD', field: 'hasProduct', arguments: [] },
                            {
                              kind: 'FUNCTION',
                              operator: 'PRESENT',
                              arguments: [{ kind: 'FIELD', field: 'productId', arguments: [] }],
                            },
                          ],
                        },
                      },
                    },
                    {
                      code: 'total',
                      targetField: 'total',
                      targetValueType: 'DECIMAL',
                      triggerFields: ['lines.amount'],
                      writePolicy: 'ALWAYS',
                      program: {
                        schemaVersion: 1,
                        profile: 'FORM_COMPUTE',
                        referencedFields: ['total', 'lines.amount'],
                        root: {
                          kind: 'ASSIGN',
                          operator: '=',
                          arguments: [
                            { kind: 'FIELD', field: 'total', arguments: [] },
                            {
                              kind: 'FUNCTION',
                              operator: 'SUM',
                              arguments: [{ kind: 'FIELD', field: 'lines.amount', arguments: [] }],
                            },
                          ],
                        },
                      },
                    },
                  ],
                },
              },
            }),
          },
        });
      };
      configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
      const wrapper = shallowMount(ModulePageHost, {
        props: {
          descriptor: {
            pageType: 'dynamic-module',
            openMode: 'dynamic-runner',
            hostType: 'module-page-host',
            tabPolicy: { identity: 'by-menu' },
            target: { moduleAlias: 'demo.invoice', pageMode: 'LIST' },
          },
        },
        global: {
          stubs: {
            ManagementWorkspace: { template: '<section><slot /><slot name="detail" /></section>' },
            RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
            ModulePageRecordContent: false,
          },
        },
      });
      await flushPromises();
      wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('action', { key: 'create' });
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as import('@/dynamic-page-runtime/useModulePageSession').ModulePageSessionView;
      const content = wrapper.findComponent({ name: 'ModulePageRecordContent' });
      content.vm.$emit('update:field', 'categoryId', 'old');
      content.vm.$emit('update:field', 'productId', 'product');
      await flushPromises();
      expect(content.props('record')).toMatchObject({ productId: 'product', hasProduct: true });
      content.vm.$emit('update:field', 'categoryId', 'new');
      await flushPromises();
      expect(content.props('record')).toMatchObject({ productId: undefined, hasProduct: false });
      const inputs = [
        { quantity: 12, unitPrice: 17.8 },
        { quantity: 5, unitPrice: 8.8 },
      ];
      content.vm.$emit('children-change', 'lineRows', inputs, [
        { ...inputs[0], amount: 213.6 },
        { ...inputs[1], amount: 44 },
      ]);
      await flushPromises();
      expect(content.props('record')).toMatchObject({ total: 257.6, lineRows: inputs });
      // Display-only refreshes still update the summary; the raw input snapshot is unchanged.
      content.vm.$emit('children-change', 'lineRows', inputs, [
        { ...inputs[0], amount: 231.4 },
        { ...inputs[1], amount: 44 },
      ]);
      await flushPromises();
      expect(content.props('record')).toMatchObject({ total: 275.4, lineRows: inputs });
      content.vm.$emit('update:field', 'privateNote', '只供人工核对');
      content.vm.$emit('update:field', 'status', 'B');
      content.vm.$emit('update:field', 'statusTitle', '待处理');
      content.vm.$emit('update:field', 'productId', 'product');
      await flushPromises();
      const resolveName = vi
        .spyOn(session.referencePickerConfigs.productId!.provider!, 'resolve')
        .mockRejectedValue(new Error('reference label access unavailable'));
      session.updateMainFormValidity({ valid: false });
      const review = await session.reviewRecordDraft();
      expect(resolveName).toHaveBeenCalled();
      expect(review.fieldLines.join(' ')).toContain('已选择（名称暂不可用）');
      expect(review.fieldLines.join(' ')).toContain('处理状态：已处理');
      expect(requests.filter((url) => url.includes('/fields/status/options'))).toHaveLength(1);
      expect(review.inputValid).toBe(false);
      expect(review.fieldLines.join(' ')).toContain('275.40');
      expect(review.relationLines.join(' ')).toContain('amount：231.40');
      expect(review.fieldLines.join(' ')).toContain('只供人工核对');
      const surface = createModulePageAssistantSurface(session, vi.fn());
      const registry = createAssistantSurfaceRegistry();
      registry.register({
        pageInstanceKey: 'draft-page',
        surface,
        contextRevision: () => modulePageAssistantContextRevision(session),
      });
      registry.activate('draft-page');
      const reviewInvocation = await registry.invoke(
        { id: 'review', code: 'form.review-draft', input: {} },
        registry.snapshot()!.token,
        undefined,
        { readOnly: true },
      );
      const facts = reviewInvocation.value;
      expect(reviewInvocation.confirmation).toBeUndefined();
      expect(JSON.stringify(facts)).toContain('275.40');
      expect(JSON.stringify(facts)).not.toContain('只供人工核对');
      expect(reviewInvocation.presentation?.lines.join(' ')).toContain('只供人工核对');
      expect(reviewInvocation.contextChanged).toBe(false);
      const discard = await session.prepareRecordDraftDiscard();
      expect(discard.isCurrent()).toBe(true);
      session.updateMainFormValidity({ valid: false });
      expect(discard.isCurrent()).toBe(false);
      await expect(discard.execute()).rejects.toThrow('已变化');
      const stale = await session.prepareRecordDraftDiscard();
      content.vm.$emit('children-change', 'lineRows', inputs, inputs);
      await flushPromises();
      expect(content.props('record').total).toBeUndefined();
      await expect(stale.execute()).rejects.toThrow('已变化');
      expect(session.editorMode).toBe('create');
      content.vm.$emit('children-change', 'lineRows', [], []);
      await flushPromises();
      expect(content.props('record')).toMatchObject({ total: 0, lineRows: [] });
      expect(requests.every((url) => url.endsWith('context') || url.includes('/fields/status/options'))).toBe(
        true,
      );
      await expect(
        registry.invoke(
          { id: 'readonly-discard', code: 'form.prepare-discard', input: {} },
          registry.snapshot()!.token,
          undefined,
          { readOnly: true },
        ),
      ).rejects.toThrow('only permits reading');
      const cancelled = (
        await registry.invoke(
          { id: 'discard-cancel', code: 'form.prepare-discard', input: {} },
          registry.snapshot()!.token,
        )
      ).confirmation!;
      expect(cancelled.confirmLabel).toBe('确认放弃');
      cancelled.cancel();
      await cancelled.confirm();
      expect(cancelled.state).toBe('cancelled');
      expect(session.editorMode).toBe('create');
      const confirmation = (
        await registry.invoke(
          { id: 'discard-confirm', code: 'form.prepare-discard', input: {} },
          registry.snapshot()!.token,
        )
      ).confirmation!;
      expect(confirmation.state).toBe('pending');
      expect(session.editorMode).toBe('create');
      await Promise.all([confirmation.confirm(), confirmation.confirm()]);
      expect(confirmation.state).toBe('succeeded');
      expect(confirmation.result?.title).toBe('已放弃未保存草稿');
      expect(session.editorMode).toBe('view');
      expect(session.editingRecord).toBeUndefined();
      expect(confirmation.continuationReadOnly).toBe(true);
      expect(confirmation.takeContinuation()).toContain('仅只读核实本次草稿及其对应记录的当前状态');
      expect(confirmation.takeContinuation()).toBeUndefined();
      expect(requests.every((url) => url.endsWith('context') || url.includes('/fields/status/options'))).toBe(
        true,
      );
      session.openFlatManagementRecord({ id: savedRecord.id });
      await flushPromises();
      expect(session.editorMode).toBe('view');
      session.updateEmbeddedChildren('lineRows', savedRecord.lineRows, [{ amount: 999 }]);
      await flushPromises();
      expect(wrapper.findComponent({ name: 'ModulePageRecordContent' }).props('record')).toEqual(savedRecord);
      expect(session.editingRecord).toEqual(savedRecord);
      await session.editRecord({ id: savedRecord.id }, 'restore-view');
      await flushPromises();
      session.updateEmbeddedChildren('lineRows', [], []);
      await flushPromises();
      const removedReview = await registry.invoke(
        { id: 'removed-review', code: 'form.review-draft', input: {} },
        registry.snapshot()!.token,
      );
      expect(JSON.stringify(removedReview.value)).toContain('移除：quantity：12.00');
      expect(JSON.stringify(removedReview.value)).toContain('原保存第 1 行：quantity：12.00');
      expect(JSON.stringify(removedReview.value)).toContain('amount：213.60');
      const discardEdit = await session.prepareRecordDraftDiscard();
      const editResult = await discardEdit.execute();
      expect(editResult.detailReady).toBe(true);
      expect(editResult.isCurrent()).toBe(true);
      omitChildren = true;
      session.openFlatManagementRecord({ id: savedRecord.id });
      await flushPromises();
      expect(editResult.isCurrent()).toBe(false);
      expect(session.selectedRecord).not.toHaveProperty('lineRows');
      await session.editRecord({ id: savedRecord.id }, 'restore-view');
      await flushPromises();
      session.updateEmbeddedChildren('lineRows', [], []);
      await flushPromises();
      const incomplete = await session.reviewRecordDraft();
      expect(incomplete.complete).toBe(false);
      expect(incomplete.relations[0]).toMatchObject({ loaded: false, count: null });
      expect(incomplete.relationLines.join(' ')).toContain('明细未完整加载');
      const incompleteFacts = await registry.invoke(
        { id: 'incomplete-review', code: 'form.review-draft', input: {} },
        registry.snapshot()!.token,
      );
      expect(incompleteFacts.value).toMatchObject({ complete: false });
      expect(JSON.stringify(incompleteFacts.value)).toContain('明细未完整加载');
      expect(JSON.stringify(incompleteFacts.value)).not.toContain('当前 null 行');
      session.updateEmbeddedChildren('lineRows', [], []);
      await flushPromises();
      const beforeSave = requests.length;
      await session.saveRecord();
      await expect(prepareAssistantSave(session)).rejects.toThrow('明细未完整加载');
      expect(requests).toHaveLength(beforeSave);
      expect(session.editorMode).toBe('edit');
      const discardWithoutView = await session.prepareRecordDraftDiscard();
      failView = true;
      const unavailable = await discardWithoutView.execute();
      expect(unavailable).toMatchObject({ discarded: true, saved: false, detailReady: false });
      expect(unavailable.isCurrent()).toBe(false);
      wrapper.unmount();
    },
  );

  it('applies signed form-compute rules through the host draft coordinator after a field edit', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/demo.invoice/context')) {
        return Response.json({
          moduleAlias: 'demo.invoice',
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.invoice',
            page: page({
              detail: {
                emptyDescription: '请选择记录',
                createTitle: '新建记录',
                editor: {
                  viewCode: 'default_form',
                  viewKind: 'FORM',
                  fields: [{ fieldRef: { fieldName: 'quantity' } }, { fieldRef: { fieldName: 'amount' } }],
                  formComputeRules: [
                    {
                      code: 'amount-from-quantity',
                      targetField: 'amount',
                      targetValueType: 'DECIMAL',
                      triggerFields: ['quantity'],
                      writePolicy: 'ALWAYS',
                      program: {
                        schemaVersion: 1,
                        profile: 'FORM_COMPUTE',
                        referencedFields: ['quantity'],
                        root: {
                          kind: 'ASSIGN',
                          operator: '=',
                          arguments: [
                            { kind: 'FIELD', field: 'amount', arguments: [] },
                            {
                              kind: 'BINARY',
                              operator: '*',
                              arguments: [
                                { kind: 'FIELD', field: 'quantity', arguments: [] },
                                { kind: 'VALUE', value: 10, arguments: [] },
                              ],
                            },
                          ],
                        },
                      },
                    },
                  ],
                },
              },
            }),
          },
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.invoice', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /><slot name="detail" /></section>' },
          RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
          ModulePageRecordContent: false,
        },
      },
    });
    await flushPromises();

    wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('action', { key: 'create' });
    await flushPromises();
    const content = wrapper.findComponent({ name: 'ModulePageRecordContent' });
    content.vm.$emit('update:field', 'quantity', 4);
    await flushPromises();

    expect(content.props('record')).toMatchObject({ quantity: 4, amount: 40 });
  });

  it('blocks a failing server-issued save validation before it sends a mutation', async () => {
    const requests: Array<{ url: string; method: string }> = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push({ url: request.url, method: request.method });
      if (request.url.endsWith('/platform.module/demo.contract/context')) {
        return Response.json({
          moduleAlias: 'demo.contract',
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'demo.contract',
            page: page({
              detail: {
                emptyDescription: '请选择合同',
                createTitle: '新建合同',
                editor: {
                  viewCode: 'default_form',
                  viewKind: 'FORM',
                  fields: [{ fieldRef: { fieldName: 'contractAmount' } }],
                  formValidationRules: [
                    {
                      code: 'contractAmountPositive',
                      message: '合同金额必须大于 0',
                      targetField: 'contractAmount',
                      inputFields: ['contractAmount'],
                      program: {
                        schemaVersion: 1,
                        profile: 'FORM_VALIDATION',
                        referencedFields: ['contractAmount'],
                        root: {
                          kind: 'BINARY',
                          operator: '>',
                          arguments: [
                            { kind: 'FIELD', field: 'contractAmount', arguments: [] },
                            { kind: 'VALUE', value: 0, arguments: [] },
                          ],
                        },
                      },
                    },
                  ],
                },
              },
            }),
          },
        });
      }
      throw new Error(`Unexpected mutation: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'demo.contract', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /><slot name="detail" /></section>' },
          RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
          ModulePageRecordContent: false,
        },
      },
    });
    await flushPromises();

    wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('action', { key: 'create' });
    await flushPromises();
    const actions = wrapper.findComponent({ name: 'ModuleRecordDetailActions' });
    expect(actions.exists()).toBe(true);
    actions.vm.$emit('save');
    await flushPromises();

    expect(requests.some((request) => request.url.endsWith('/platform.module/demo.contract/context'))).toBe(
      true,
    );
    expect(requests.filter((request) => request.method !== 'GET')).toEqual([]);
    wrapper.unmount();
  });

  it('renders a source-owned card assistant with a reactive read-only record snapshot', async () => {
    const Assistant = defineComponent({
      name: 'TestCardAssistant',
      props: { context: { type: Object, required: true } },
      template: '<aside>assistant</aside>',
    });
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          capabilities: [],
          actions: [
            { actionCode: 'create', authorized: true },
            { actionCode: 'update', authorized: true },
          ],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page({ template: 'FLAT_MANAGEMENT' }),
          },
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    configureModulePageEnhancements([
      {
        id: 'customer-card-assistant',
        target: { moduleAlias: 'crm.customer' },
        card: { assistant: { component: Assistant, placement: { boundary: 'inside', position: 'bottom' } } },
      },
    ]);
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'dynamic-module-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          StaticManagementLayout: {
            template:
              '<section><slot name="explorer-actions" /><slot name="explorer" /><slot name="detail-actions" /><slot name="detail-content-top" /><slot /><slot name="detail-content-bottom" /></section>',
          },
        },
      },
    });
    await flushPromises();

    wrapper.findComponent({ name: 'ModuleActionButton' }).vm.$emit('click');
    await flushPromises();
    const content = wrapper.findComponent({ name: 'ModulePageRecordContent' });
    const assistant = wrapper.findComponent(Assistant);
    expect(assistant.exists()).toBe(true);
    expect(assistant.props('context')).toMatchObject({ mode: 'create', record: {} });

    content.vm.$emit('update:field', 'title', '新客户');
    await flushPromises();
    const updatedContext = wrapper.findComponent(Assistant).props('context') as {
      record: Record<string, unknown>;
    };
    expect(updatedContext.record).toMatchObject({ title: '新客户' });
    expect(Object.isFrozen(updatedContext.record)).toBe(true);
    expect(Reflect.set(updatedContext.record, 'title', '越界修改')).toBe(false);
    expect(content.props('record')).toMatchObject({ title: '新客户' });
  });

  it.each(
    ['STATIC', 'DYNAMIC'].flatMap((kind) =>
      ['human', 'assistant'].flatMap((entry) =>
        [true, false].map((nativeUuid) => [kind, entry, nativeUuid] as const),
      ),
    ),
  )(
    'protects the captured standard %s draft and recovers a lost %s save (native UUID: %s)',
    async (moduleKind, entry, nativeUuid) => {
      if (!nativeUuid) {
        vi.stubGlobal('crypto', {
          getRandomValues: globalThis.crypto.getRandomValues.bind(globalThis.crypto),
        });
      }
      const writes: Array<{ payload: unknown; requestId: string | null; path: string }> = [];
      let lostResponse = false;
      let viewFails = false;
      let receiptCommitted = true;
      let uniqueConflict = false;
      let pendingView: Promise<Response> | undefined;
      window.sessionStorage.clear();
      const user = ref({ userId: 'save-user', system: false });
      const persisted = {
        id: 'saved-record',
        title: '已确认名称',
        version: 1,
        calculatedAmount: '123.45',
        members: [
          { id: 'saved-child-one', name: 'student-1', 'student.title': '陈晨' },
          { id: 'saved-child-two', name: 'student-2', 'student.title': '林晓' },
        ],
      };
      globalThis.fetch = async (input, init) => {
        const request = new Request(input, init);
        const path = new URL(request.url).pathname;
        if (path.endsWith('/context'))
          return Response.json({
            moduleAlias: 'crm.customer',
            moduleKind,
            recordSaveReview: true,
            abilities: ['crud'],
            capabilities: [],
            actions: ['create', 'update', 'view'].map((actionCode) => ({ actionCode, authorized: true })),
            uiDescriptor: {
              schemaVersion: 'module-ui.v6',
              moduleAlias: 'crm.customer',
              editorContributions: [
                {
                  ...childEditor('member', 'name'),
                  editor: {
                    ...childEditor('member', 'name').editor,
                    fields: [
                      {
                        fieldRef: { fieldName: 'name' },
                        label: '学生',
                        reference: {
                          targetModuleAlias: 'education.student',
                          cardinality: 'ONE',
                          titleField: 'student.title',
                        },
                      },
                    ],
                  },
                },
              ],
              detailRelations: [
                {
                  ...embeddedRelation('members', 'member', 'name'),
                  sourceModuleAlias: 'crm.customer',
                  targetModuleAlias: 'crm.customer',
                  title: '成员',
                },
              ],
              page: page({
                detail: {
                  editor: {
                    viewCode: 'form',
                    viewKind: 'FORM',
                    fields: [
                      ...[
                        {
                          fieldName: 'privateNote',
                          label: '人工备注',
                          assistantPolicy: 'DESCRIBE' as const,
                          visible: true,
                        },
                        {
                          fieldName: 'invisibleNote',
                          label: '隐藏备注',
                          assistantPolicy: 'READ_WRITE' as const,
                          visible: false,
                        },
                      ].map(({ fieldName, label, assistantPolicy, visible }) => ({
                        fieldRef: { fieldName },
                        label,
                        assistantPolicy,
                        valueType: 'STRING' as const,
                        visible: { constant: visible },
                        required: { constant: false },
                        readOnly: { constant: false },
                      })),
                      {
                        fieldRef: { fieldName: 'pickupAt' },
                        label: '取货时间',
                        valueType: 'TIMESTAMP',
                        fieldControl: { alias: 'datetime', rendererType: 'DATETIME', valueShape: 'SCALAR' },
                        visible: { kind: 'CONSTANT', value: true },
                        required: { kind: 'CONSTANT', value: false },
                        readOnly: { kind: 'CONSTANT', value: false },
                      },
                      {
                        fieldRef: { fieldName: 'title' },
                        label: '名称',
                        valueType: 'STRING',
                        visible: { kind: 'CONSTANT', value: true },
                        required: { kind: 'CONSTANT', value: false },
                        readOnly: { kind: 'CONSTANT', value: false },
                      },
                    ],
                  },
                },
              }),
            },
          });
        if (path.endsWith('/insert') || path.includes('/update/')) {
          writes.push({
            payload: await request.json(),
            requestId: request.headers.get('X-Muyun-Save-Request'),
            path,
          });
          if (uniqueConflict)
            return Response.json(
              { code: 'CONFLICT_UNIQUE', status: 409, message: '标识已被使用，请修改后重新保存' },
              { status: 409 },
            );
          if (lostResponse) throw new Error('response lost after commit');
          return Response.json(persisted);
        }
        if (path.includes('/save-receipts/'))
          return Response.json({
            committed: receiptCommitted && writes.some((write) => path.endsWith(`/${write.requestId}`)),
            recordId: persisted.id,
            recordVersion: 1,
          });
        if (path.includes('/view/')) {
          if (pendingView) return pendingView;
          if (viewFails) throw new Error('saved view refresh failed');
          return Response.json(persisted);
        }
        if (path.includes('/actions/'))
          return Response.json({ actions: [{ actionCode: 'update', available: true }] });
        return Response.json({ records: [], total: 0 });
      };
      configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
      const hostProps = {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-target' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      } as const;
      const mountHost = () =>
        shallowMount(
          defineComponent({
            setup() {
              provideCurrentUserContext(user);
              return () => h(ModulePageHost, hostProps);
            },
          }),
          {
            global: {
              stubs: {
                ModulePageHost: false,
                ManagementWorkspace: { template: '<section><slot /></section>' },
              },
            },
          },
        );
      let wrapper = mountHost();
      try {
        await flushPromises();
        const session = wrapper
          .findComponent({ name: 'ModulePageHostRuntime' })
          .props('session') as import('@/dynamic-page-runtime/useModulePageSession').ModulePageSessionView;
        (await session.prepareAssistantCreate())();
        await flushPromises();
        session.updateDraftFields([{ fieldName: 'title', value: '旧名称' }], 'assistant');
        await flushPromises();
        session.updateMainFormValidity({ valid: true, pending: true });
        expect((await session.reviewRecordDraft()).inputValid).toBe(false);
        await expect(prepareAssistantSave(session)).rejects.toThrow('请完成表单校验');
        await session.saveRecord();
        expect(writes).toHaveLength(0);
        session.updateMainFormValidity({ valid: true });
        const stale = await prepareAssistantSave(session);
        session.updateDraftFields(
          [
            { fieldName: 'title', value: '已确认名称' },
            { fieldName: 'pickupAt', value: '2026-09-27T07:00:00Z' },
          ],
          'assistant',
        );
        await flushPromises();
        await expect(stale.execute()).rejects.toThrow('草稿已变化');
        expect(writes).toHaveLength(0);
        session.updateEmbeddedChildren(
          'members',
          [{ name: 'student-1' }],
          [{ name: 'student-1', 'student.title': '陈晨' }],
        );
        await flushPromises();
        const childStale = await prepareAssistantSave(session);
        session.updateEmbeddedChildren(
          'members',
          [{ name: 'student-1' }, { name: 'student-2' }],
          [
            { name: 'student-1', 'student.title': '陈晨' },
            { name: 'student-2', 'student.title': '林晓' },
          ],
        );
        await flushPromises();
        await expect(childStale.execute()).rejects.toThrow('草稿已变化');
        expect(writes).toHaveLength(0);
        session.updateDraftFields(
          [
            { fieldName: 'privateNote', value: '只供人工核对' },
            { fieldName: 'invisibleNote', value: '不应显示' },
          ],
          'user',
        );
        await flushPromises();
        const proposal = await prepareAssistantSave(session);
        expect(proposal.presentation.lines).toContain('人工备注：只供人工核对');
        expect(proposal.presentation.lines.join(' ')).not.toContain('隐藏备注');
        expect(proposal.modelSummary).not.toContain('只供人工核对');
        expect(proposal.modelSummary).not.toContain('已确认名称');
        expect(proposal.presentation.lines).toContain('成员：保存 2 行，移除 0 行');
        expect(proposal.presentation.details?.lines.join(' ')).toContain('陈晨');
        expect(proposal.presentation.details?.lines.join(' ')).toContain('林晓');
        expect(proposal.presentation.lines).toContain('名称：已确认名称');
        expect(proposal.presentation.lines.find((line) => line.startsWith('取货时间：'))).not.toContain(
          'T07:00:00Z',
        );
        expect(proposal.continuation?.isCurrent()).toBe(false);
        const savedPresentation = await proposal.execute();
        expect(proposal.continuation?.isCurrent()).toBe(true);
        expect(savedPresentation.lines.join(' ')).not.toContain('记录标识');
        expect(savedPresentation.details).toEqual({
          title: '保存详情',
          lines: [`记录标识：${persisted.id}`],
        });
        expect(writes).toHaveLength(1);
        expect(writes[0]).toMatchObject({
          payload: {
            title: '已确认名称',
            pickupAt: '2026-09-27T07:00:00Z',
            members: [{ name: 'student-1' }, { name: 'student-2' }],
          },
          requestId: expect.any(String),
        });
        expect(session.editorMode).toBe('view');
        (await session.prepareAssistantCreate())();
        await flushPromises();
        expect(proposal.continuation?.isCurrent()).toBe(false);
        const next = await prepareAssistantSave(session);
        lostResponse = true;
        await expect(next.execute()).rejects.toBeDefined();
        expect(next.continuation?.isCurrent()).toBe(false);
        expect((await next.lookup())?.title).toBe('保存成功');
        expect(next.continuation?.isCurrent()).toBe(false);
        expect(writes).toHaveLength(2);
        (await session.prepareAssistantCreate())();
        await flushPromises();
        const refreshFailed = await prepareAssistantSave(session);
        lostResponse = false;
        viewFails = true;
        expect((await refreshFailed.execute()).title).toBe('保存成功');
        expect(refreshFailed.continuation?.isCurrent()).toBe(false);
        expect(writes).toHaveLength(3);
        expect(session.editorMode).toBe('view');
        expect(session.selectedRecord).toEqual({ id: persisted.id });
        expect(session.editingRecord).toBeUndefined();
        expect(session.detailLoadFailed).toBe(true);

        // A fresh draft is submitted by either entrance. The other entrance must
        // recover the original request rather than send another insert.
        viewFails = false;
        session.retryLoadDetail();
        await flushPromises();
        expect(session.selectedRecord).toEqual(persisted);
        (await session.prepareAssistantCreate())();
        await flushPromises();
        session.updateDraftFields([{ fieldName: 'title', value: '提交前草稿' }], 'user');
        const uncertain = await prepareAssistantSave(session);
        lostResponse = true;
        if (entry === 'human') await session.saveRecord();
        else await expect(uncertain.execute()).rejects.toBeDefined();
        expect(writes).toHaveLength(4);
        expect(writes[3]?.requestId).toMatch(
          /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i,
        );
        expect(session.recordSaveNeedsCheck).toBe(true);
        expect(session.placedPageActions).toContainEqual(expect.objectContaining({ title: '核实保存结果' }));
        await expect(prepareAssistantSave(session)).rejects.toBeDefined();
        session.updateDraftFields([{ fieldName: 'title', value: '迟到输入' }], 'user');
        expect(session.editingRecord?.title).toBe('提交前草稿');
        await session.cancelDetailEditing();
        expect(session.editorMode).toBe('create');

        receiptCommitted = false;
        await session.saveRecord();
        expect(session.recordSaveNeedsCheck).toBe(true);
        expect(writes).toHaveLength(4);
        receiptCommitted = true;
        viewFails = true;
        // In particular, lost response + committed receipt + failed view must
        // not promote the captured draft (or old formula values) to saved facts.
        if (entry === 'assistant')
          expect((await uncertain.lookup())?.lines.join(' ')).toContain('当前详情尚未核实');
        else await session.checkRecordSave();
        expect(session.recordSaveNeedsCheck).toBe(false);
        expect(session.editorMode).toBe('view');
        expect(session.selectedRecord).toEqual({ id: persisted.id });
        expect(session.editingRecord).toBeUndefined();
        expect(session.detailLoadFailed).toBe(true);
        await session.saveRecord();
        expect(writes).toHaveLength(4);
        viewFails = false;
        session.retryLoadDetail();
        await flushPromises();
        expect(session.selectedRecord).toEqual(persisted);
        expect(session.selectedRecord?.calculatedAmount).toBe('123.45');
        expect(session.detailLoadFailed).toBe(false);

        (await session.prepareAssistantEdit(persisted.id))();
        await flushPromises();
        session.updateDraftFields([{ fieldName: 'title', value: '待保存修改' }], 'user');
        lostResponse = false;
        if (entry === 'human') await session.saveRecord();
        else await (await prepareAssistantSave(session)).execute();
        expect(writes).toHaveLength(5);
        expect(writes[4]?.path).toContain(`/update/${persisted.id}`);
        expect(writes[4]?.requestId).toEqual(expect.any(String));
        expect(session.selectedRecord).toEqual(persisted);

        (await session.prepareAssistantCreate())();
        await flushPromises();
        session.updateDraftFields([{ fieldName: 'title', value: '刷新前未决草稿' }], 'user');
        const storageWrite = vi.spyOn(Storage.prototype, 'setItem').mockImplementationOnce(() => {
          throw new Error('query reference storage unavailable');
        });
        try {
          await session.saveRecord();
          expect(writes).toHaveLength(5);
          expect(session.recordSaveNeedsCheck).toBe(false);
        } finally {
          storageWrite.mockRestore();
        }
        lostResponse = true;
        await session.saveRecord();
        expect(writes).toHaveLength(6);
        expect(window.sessionStorage.length).toBe(1);
        const stored = window.sessionStorage.getItem(window.sessionStorage.key(0)!)!;
        expect(stored).not.toContain('刷新前未决草稿');
        wrapper.unmount();
        wrapper = mountHost();
        await flushPromises();
        const readSession = () =>
          wrapper.findComponent({ name: 'ModulePageHostRuntime' }).props('session') as ModulePageSessionView;
        const original = readSession();
        let restored = original;
        expect(restored.recordSaveNeedsCheck).toBe(true);
        expect(restored.editingRecord).toBeUndefined();
        expect(restored.placedPageActions).toContainEqual(expect.objectContaining({ title: '核实保存结果' }));
        user.value = { userId: 'another-user', system: false };
        await flushPromises();
        const replacement = readSession();
        expect(replacement).not.toBe(original);
        expect(replacement.recordSaveNeedsCheck).toBe(false);
        user.value = { userId: 'save-user', system: false };
        await flushPromises();
        restored = readSession();
        expect(restored).not.toBe(original);
        expect(restored.recordSaveNeedsCheck).toBe(true);
        await restored.checkRecordSave();
        expect(restored.recordSaveNeedsCheck).toBe(false);
        expect(restored.editingRecord).toBeUndefined();
        expect(writes).toHaveLength(6);
        expect(window.sessionStorage.length).toBe(0);

        (await restored.prepareAssistantCreate())();
        await flushPromises();
        restored.updateDraftFields([{ fieldName: 'title', value: '等待查回的草稿' }], 'user');
        await restored.saveRecord();
        expect(writes).toHaveLength(7);
        let completeView!: (response: Response) => void;
        pendingView = new Promise((resolve) => {
          completeView = resolve;
        });
        const checking = restored.checkRecordSave();
        await flushPromises();
        expect(restored.saving).toBe(true);
        restored.updateDraftFields([{ fieldName: 'title', value: '核实中的迟到输入' }], 'user');
        expect(restored.editingRecord?.title).toBe('等待查回的草稿');
        await restored.saveRecord();
        expect(writes).toHaveLength(7);
        completeView(Response.json(persisted));
        await checking;
        expect(restored.selectedRecord).toEqual(persisted);
        expect(restored.editorMode).toBe('view');
        expect(restored.saving).toBe(false);
        expect(restored.recordSaveNeedsCheck).toBe(false);
        pendingView = undefined;
        lostResponse = false;
        uniqueConflict = true;
        (await restored.prepareAssistantCreate())();
        await flushPromises();
        restored.updateDraftFields([{ fieldName: 'title', value: '冲突草稿' }], 'user');
        if (entry === 'human') await restored.saveRecord();
        else await expect((await prepareAssistantSave(restored)).execute()).rejects.toThrow('标识已被使用');
        expect(restored.recordSaveNeedsCheck).toBe(false);
        expect(window.sessionStorage.length).toBe(0);
        expect(restored.editorMode).toBe('create');
        restored.updateDraftFields([{ fieldName: 'title', value: '修正后的草稿' }], 'user');
        expect(restored.editingRecord?.title).toBe('修正后的草稿');
        uniqueConflict = false;
        if (entry === 'human') await restored.saveRecord();
        else await (await prepareAssistantSave(restored)).execute();
        expect(writes).toHaveLength(9);
        expect(restored.editorMode).toBe('view');
        expect(restored.recordSaveNeedsCheck).toBe(false);
      } finally {
        wrapper.unmount();
      }
    },
  );

  it('loads and saves embedded child relations through the parent standard CRUD contract', async () => {
    const requestedPaths: string[] = [];
    let updatePayload: Record<string, unknown> | undefined;
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requestedPaths.push(new URL(request.url).pathname);
      if (request.url.endsWith('/platform.module/platform.field_ui_control/context')) {
        return Response.json({
          moduleAlias: 'platform.field_ui_control',
          moduleKind: 'STATIC',
          capabilities: ['RECYCLE_BIN'],
          actions: ['create', 'update', 'recycleBinQuery'].map((actionCode) => ({
            actionCode,
            authorized: true,
          })),
          uiDescriptor: {
            schemaVersion: 'module-ui.v6',
            moduleAlias: 'platform.field_ui_control',
            page: page({ template: 'FLAT_MANAGEMENT' }),
            editorContributions: [
              childEditor('field_ui_control_property', 'attributeAlias'),
              childEditor('field_ui_control_binding', 'valueKey'),
            ],
            detailRelations: [
              embeddedRelation('properties', 'field_ui_control_property', 'attributeAlias'),
              {
                ...embeddedRelation('bindings', 'field_ui_control_binding', 'valueKey'),
                visible: {
                  formula: {
                    expression: "{valueShape} == 'COMPOSITE'",
                    program: {
                      schemaVersion: 1,
                      profile: 'WEB_UI',
                      referencedFields: ['valueShape'],
                      root: {
                        kind: 'BINARY',
                        operator: '==',
                        arguments: [
                          { kind: 'FIELD', field: 'valueShape', arguments: [] },
                          { kind: 'VALUE', value: 'COMPOSITE', arguments: [] },
                        ],
                      },
                    },
                  },
                },
              },
            ],
          },
        });
      }
      if (request.url.endsWith('/platform.field_ui_control/view/select')) {
        return Response.json({
          id: 'select',
          alias: 'select',
          title: '下拉',
          valueShape: 'COMPOSITE',
          version: 1,
          properties: [{ id: 'property-1', attributeAlias: 'placeholder', version: 1 }],
          bindings: [{ id: 'binding-1', valueKey: 'options', version: 1 }],
        });
      }
      if (request.url.endsWith('/platform.field_ui_control/recycle-bin/view/deleted-select')) {
        return Response.json({
          id: 'deleted-select',
          alias: 'deleted-select',
          title: '已删除下拉',
          valueShape: 'COMPOSITE',
          version: 2,
        });
      }
      if (new URL(request.url).pathname.endsWith('/platform.field_ui_control/actions/select')) {
        return Response.json({
          recordId: 'select',
          actions: [
            { actionCode: 'update', available: true },
            { actionCode: 'delete', available: true },
          ],
        });
      }
      if (new URL(request.url).pathname.endsWith('/platform.field_ui_control/update/select')) {
        updatePayload = (await request.clone().json()) as Record<string, unknown>;
        return Response.json(updatePayload);
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-target' },
          target: { moduleAlias: 'platform.field_ui_control', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          StaticManagementLayout: {
            template:
              '<section><slot name="explorer-actions" /><slot name="explorer" /><slot name="explorer-footer" /><slot name="detail-actions" /><slot /></section>',
          },
          ModulePageDetailRelations: false,
          ModulePageRecordContent: false,
          ManagedDetailRelationSurface: false,
          ManagedDetailRelationInlineSurface: false,
          RecordDetailExtensionSection: { template: '<section><slot /></section>' },
          RecordQueryListPanel: {
            name: 'RecordQueryListPanel',
            props: ['context'],
            template:
              '<section><slot name="toolbarActions" /><slot name="rowActions" :record="{ id: \'row-1\', version: 1 }" /></section>',
          },
          UiModal: { name: 'UiModal', props: ['open'], template: '<section><slot v-if="open" /></section>' },
        },
      },
    });
    await flushPromises();
    wrapper.findComponent({ name: 'CrudRecordListExplorer' }).vm.$emit('select', { id: 'select' });
    await flushPromises();

    const relations = wrapper.findComponent({ name: 'ModulePageDetailRelations' });
    expect(relations.exists()).toBe(true);
    expect(relations.props('relations')).toMatchObject([{ code: 'properties' }, { code: 'bindings' }]);
    expect(relations.props('parentRecord')).toMatchObject({ id: 'select', alias: 'select' });

    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as import('@/dynamic-page-runtime/useModulePageSession').ModulePageSessionView;
    expect(session.relationDrafts.list()).toEqual([]);
    expect(relations.props('mutationEnabled')).toBe(false);
    expect(wrapper.findAllComponents({ name: 'ManagedDetailRelationInlineSurface' })).toHaveLength(2);

    const createButton = wrapper
      .findAllComponents({ name: 'ModuleActionButton' })
      .find((button) => button.props('actionCode') === 'create');
    expect(createButton).toBeDefined();
    createButton!.vm.$emit('click');
    await flushPromises();

    const createRelations = wrapper.findComponent({ name: 'ModulePageDetailRelations' });
    expect(session.relationDrafts.list().map((entry) => entry.code)).toEqual(['properties']);
    expect(createRelations.props('mutationEnabled')).toBe(true);
    expect(createRelations.props('parentRecord')).not.toHaveProperty('id');

    wrapper.findComponent({ name: 'RecordActionBar' }).vm.$emit('action', { key: 'cancel' });
    await flushPromises();

    expect(session.relationDrafts.list()).toEqual([]);
    wrapper.findComponent({ name: 'CrudRecordListExplorer' }).vm.$emit('select', { id: 'select' });
    await flushPromises();

    wrapper.findComponent({ name: 'RecordActionBar' }).vm.$emit('action', { key: 'edit' });
    await flushPromises();

    const editableRelations = wrapper.findComponent({ name: 'ModulePageDetailRelations' });
    expect(editableRelations.props('mutationEnabled')).toBe(true);
    editableRelations.vm.$emit('children-change', 'properties', [
      { id: 'property-1', attributeAlias: 'rows', version: 1 },
    ]);
    editableRelations.vm.$emit('children-change', 'bindings', []);
    await flushPromises();
    wrapper.findComponent({ name: 'RecordActionBar' }).vm.$emit('action', { key: 'save' });
    await flushPromises();
    await vi.waitFor(() => expect(updatePayload).toBeDefined());

    const updateRequest = requestedPaths.filter((path) => path.endsWith('/update/select'));
    expect(updateRequest).toHaveLength(1);
    expect(updatePayload).toMatchObject({
      properties: [{ id: 'property-1', attributeAlias: 'rows', version: 1 }],
      bindings: [],
    });
    await vi.waitFor(() =>
      expect(wrapper.findComponent({ name: 'RecordActionBar' }).props('actions')).toEqual(
        expect.arrayContaining([expect.objectContaining({ key: 'edit', disabled: false })]),
      ),
    );
    expect(wrapper.findComponent({ name: 'RecordFormSurface' }).exists()).toBe(false);
    expect(requestedPaths).toContain('/platform.field_ui_control/actions/select');
    expect(requestedPaths.some((path) => path.includes('/relations/'))).toBe(false);

    wrapper.findComponent({ name: 'RecycleBinModeButton' }).vm.$emit('click');
    await flushPromises();
    wrapper.findComponent({ name: 'CrudRecordListExplorer' }).vm.$emit('select', { id: 'deleted-select' });
    await flushPromises();

    expect(wrapper.findComponent({ name: 'ModulePageDetailRelations' }).exists()).toBe(false);
    expect(wrapper.findComponent({ name: 'ManagedDetailRelationInlineSurface' }).exists()).toBe(false);
    expect(requestedPaths.some((path) => path.includes('/relations/'))).toBe(false);
  });

  it('unmounts managed relations when a retained record drawer closes', async () => {
    const rect = vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue({
      width: 700,
      height: 600,
      top: 0,
      left: 0,
      right: 700,
      bottom: 600,
      x: 0,
      y: 0,
      toJSON: () => ({}),
    });
    let relationRequests = 0;
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          moduleKind: 'STATIC',
          capabilities: [],
          actions: [
            { actionCode: 'view', authorized: true },
            { actionCode: 'child_query', authorized: true },
          ],
          uiDescriptor: {
            schemaVersion: 'module-ui.v6',
            moduleAlias: 'crm.customer',
            page: page(),
            editorContributions: [childEditor('child', 'title')],
            detailRelations: [
              {
                ...managedRelation('children', 'child', 'title'),
                sourceModuleAlias: 'crm.customer',
                sourceEntityAlias: 'customer',
                targetModuleAlias: 'crm.customer',
                queryContract: {
                  ...managedRelation('children', 'child', 'title').queryContract,
                  actionCode: 'child_query',
                },
                mutationContract: undefined,
                readOnly: true,
              },
            ],
          },
        });
      }
      if (request.url.endsWith('/crm.customer/actions/customer-1')) {
        return Response.json({
          recordId: 'customer-1',
          actions: [{ actionCode: 'view', available: true }],
        });
      }
      if (request.url.endsWith('/crm.customer/view/customer-1')) {
        return Response.json({ id: 'customer-1', title: '客户一号', version: 1 });
      }
      if (request.url.endsWith('/crm.customer/view/customer-1/relations/children/query')) {
        relationRequests += 1;
        return Response.json({ records: [], total: 0, pageNum: 1, pageSize: 20, pages: 0, totalKnown: true });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-target' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          RecordModeDrawer: {
            name: 'RecordModeDrawer',
            props: ['open'],
            emits: ['close'],
            template: '<aside v-if="open"><slot name="view" /></aside>',
          },
          ModulePageDetailRelations: false,
          ManagedDetailRelationSurface: false,
          RecordDetailExtensionSection: { template: '<section><slot /></section>' },
        },
      },
    });
    await flushPromises();

    wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('rowDblclick', { id: 'customer-1' });
    await flushPromises();
    const drawer = wrapper.findComponent({ name: 'RecordModeDrawer' });
    expect(drawer.props('open')).toBe(true);
    expect(wrapper.findComponent({ name: 'ModulePageRecordContent' }).exists()).toBe(true);

    drawer.vm.$emit('close');
    await flushPromises();
    expect(wrapper.findComponent({ name: 'ModulePageRecordContent' }).exists()).toBe(false);
    expect(relationRequests).toBe(0);
    rect.mockRestore();
  });

  it('keeps menu identity on the host module and excludes it from navigator source contexts', async () => {
    const requests: Request[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request);
      if (request.url.endsWith('/platform.module/platform.module/context')) {
        return Response.json({
          moduleAlias: 'platform.module',
          capabilities: [],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'platform.module',
            page: page({
              navigator: {
                levels: [
                  {
                    key: 'application',
                    kind: 'LIST',
                    sourceModuleAlias: 'platform.application',
                    title: '应用',
                  },
                ],
                contextBindings: [],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/platform.application/reference-context')) {
        return Response.json({
          moduleAlias: 'platform.application',
          capabilities: [],
          actions: [],
        });
      }
      if (request.url.endsWith('/platform.module/query')) {
        return Response.json({ records: [], total: 0, pageNum: 1, pageSize: 20, pages: 0, totalKnown: true });
      }
      if (request.url.endsWith('/platform.menu/platform.menu.module.platform.module/entry?clientType=WEB')) {
        return Response.json({
          entry: {
            menuId: 'platform.menu.module.platform.module',
            moduleAlias: 'platform.module',
            pageMode: 'LIST',
          },
          clientType: 'WEB',
          mainEntityAlias: 'module',
          resolvedConfig: { uiFields: [], queryItems: [], actionBlocks: [] },
          openApiPath: '/platform.module/openapi',
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          menuId: 'platform.menu.module.platform.module',
          target: { moduleAlias: 'platform.module', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
        },
      },
    });
    await flushPromises();
    await wrapper.findComponent({ name: 'RecordQueryListPanel' }).props('context').crud.query();

    const hostRequest = requests.find((request) => request.url.endsWith('/platform.module/query'));
    const navigatorRequest = requests.find((request) =>
      request.url.endsWith('/platform.module/platform.application/reference-context'),
    );
    expect(hostRequest?.headers.get('X-MuYun-Menu-Id')).toBe('platform.menu.module.platform.module');
    expect(navigatorRequest?.headers.get('X-MuYun-Menu-Id')).toBeNull();
  });

  it('keeps source-field resolution scoped while ordinary reference pickers remain neutral', async () => {
    const requests: Request[] = [];
    const ownerBodies: unknown[] = [];
    const departmentBodies: unknown[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request);
      if (request.url.endsWith('/platform.module/platform.module/context')) {
        return Response.json({
          moduleAlias: 'platform.module',
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'platform.module',
            page: page({
              detail: {
                emptyDescription: '请选择模块',
                createTitle: '新建模块',
                editor: {
                  viewCode: 'default_form',
                  viewKind: 'FORM',
                  fields: [
                    {
                      fieldRef: { fieldName: 'applicationAlias' },
                      reference: {
                        targetModuleAlias: 'platform.application',
                        cardinality: 'ONE',
                        candidateDelivery: 'TARGET_NAVIGATOR',
                        titleField: 'applicationTitle',
                      },
                      fieldControl: { properties: { presentation: 'DIALOG' } },
                    },
                    {
                      fieldRef: { fieldName: 'secondaryApplicationAlias' },
                      reference: {
                        targetModuleAlias: 'platform.application',
                        cardinality: 'ONE',
                        candidateDelivery: 'TARGET_NAVIGATOR',
                        titleField: 'secondaryApplicationTitle',
                      },
                      fieldControl: { properties: { presentation: 'DIALOG' } },
                    },
                    {
                      fieldRef: { fieldName: 'ownerId' },
                      reference: {
                        targetModuleAlias: 'iam.user',
                        cardinality: 'ONE',
                        candidateDelivery: 'SOURCE_FIELD',
                      },
                    },
                    {
                      fieldRef: { fieldName: 'departmentId' },
                      reference: {
                        targetModuleAlias: 'iam.department',
                        cardinality: 'ONE',
                        candidateDelivery: 'SOURCE_FIELD',
                        pickerMode: 'TREE',
                      },
                    },
                  ],
                },
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.menu/platform.menu.module.platform.module/entry?clientType=WEB')) {
        return Response.json({
          entry: {
            menuId: 'platform.menu.module.platform.module',
            moduleAlias: 'platform.module',
            pageMode: 'LIST',
          },
          clientType: 'WEB',
          mainEntityAlias: 'module',
          resolvedConfig: { uiFields: [], queryItems: [], actionBlocks: [] },
          openApiPath: '/platform.module/openapi',
        });
      }
      if (request.url.endsWith('/platform.module/platform.application/reference-context')) {
        return Response.json({
          moduleAlias: 'platform.application',
          capabilities: [],
          actions: [],
        });
      }
      if (request.url.endsWith('/platform.application/navigator/reference/query')) {
        return Response.json({
          records: [{ id: 'application-1', title: '平台应用', applicationTitle: '来源投影不能作为候选标签' }],
          total: 1,
          pageNum: 1,
          pageSize: 20,
          pages: 1,
          totalKnown: true,
        });
      }
      if (request.url.endsWith('/platform.module/references/ownerId/resolve')) {
        ownerBodies.push(await request.json());
        return Response.json({
          status: 'OK',
          mode: 'QUERY',
          options: [],
          results: [],
          offset: 0,
          limit: 50,
          total: 0,
        });
      }
      if (request.url.endsWith('/platform.module/references/departmentId/resolve')) {
        const body = (await request.json()) as { mode?: string; parentId?: string; formValues?: unknown };
        departmentBodies.push(body);
        const options = body.parentId
          ? [{ id: 'department-child', title: '子部门' }]
          : [{ id: 'department-root', title: '根部门' }];
        return Response.json({
          status: 'OK',
          mode: body.mode,
          options,
          results:
            body.mode === 'TRANSLATE'
              ? [{ input: 'department-root', status: 'RESOLVED', item: options[0], candidates: [] }]
              : [],
          offset: 0,
          limit: 50,
          total: options.length,
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          menuId: 'platform.menu.module.platform.module',
          target: { moduleAlias: 'platform.module', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordDetailPanel: { template: '<section><slot /><slot name="actions" /></section>' },
          RecordModeDrawer: { template: '<section><slot name="form" /></section>' },
          ModulePageRecordContent: false,
        },
      },
    });
    await flushPromises();
    wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm.$emit('action', { key: 'create' });
    await flushPromises();

    const pickerConfigs = wrapper
      .findComponent({ name: 'ModulePageRecordContent' })
      .props('pickerConfigs') as {
      applicationAlias: {
        context: { runtime: { ready: Promise<unknown> }; crud: { query: () => Promise<unknown> } };
        provider: {
          searchPage: (request: {
            keyword: string;
            pageNum: number;
            pageSize: number;
            scope: { selections: unknown[] };
          }) => Promise<unknown>;
        };
      };
      secondaryApplicationAlias: {
        provider: unknown;
      };
      ownerId: {
        provider: {
          searchPage: (request: {
            keyword: string;
            pageNum: number;
            pageSize: number;
            scope: { selections: unknown[] };
          }) => Promise<unknown>;
          resolve: (values: string[]) => Promise<unknown>;
        };
        loadOptions?: undefined;
        loadTree?: undefined;
        resolveOptions?: undefined;
        scopedTree?: unknown;
      };
      departmentId: {
        loadTree: () => Promise<unknown>;
        resolveOptions: (values: string[]) => Promise<unknown>;
        scopedTree: {
          disabled: boolean;
          provider: {
            loadRoot: (request: { keyword: string; signal: AbortSignal }) => Promise<unknown>;
            loadChildren: (request: {
              parent: { id: string };
              cursor?: string;
              signal: AbortSignal;
            }) => Promise<unknown>;
            resolve: (ids: string[]) => Promise<unknown>;
          };
        };
      };
    };
    await pickerConfigs.applicationAlias.context.runtime.ready;
    await pickerConfigs.applicationAlias.context.crud.query();
    await expect(
      pickerConfigs.applicationAlias.provider.searchPage({
        keyword: '',
        pageNum: 1,
        pageSize: 20,
        scope: { selections: [] },
      }),
    ).resolves.toEqual({
      records: [{ id: 'application-1', title: '平台应用', disabled: false }],
      total: 1,
    });
    // Source read projections differ, but the target navigator and its candidate contract do not.
    expect(pickerConfigs.secondaryApplicationAlias.provider).toBe(pickerConfigs.applicationAlias.provider);
    await pickerConfigs.ownerId.provider.searchPage({
      keyword: 'admin',
      pageNum: 1,
      pageSize: 50,
      scope: { selections: [] },
    });
    await pickerConfigs.ownerId.provider.resolve(['user-1']);
    expect(pickerConfigs.ownerId.loadOptions).toBeUndefined();
    expect(pickerConfigs.ownerId.loadTree).toBeUndefined();
    expect(pickerConfigs.ownerId.resolveOptions).toBeUndefined();
    expect(pickerConfigs.ownerId.scopedTree).toBeUndefined();

    // A department picker must not probe its source resolver before its required organization
    // field exists. The form host renders the scope guide from this disabled config.
    expect(pickerConfigs.departmentId.scopedTree.disabled).toBe(true);
    expect(requests.some((request) => request.url.endsWith('/references/departmentId/resolve'))).toBe(false);

    wrapper
      .findComponent({ name: 'ModulePageRecordContent' })
      .vm.$emit('update:field', 'organizationId', 'org-1');
    await flushPromises();
    const scopedDepartment = (
      wrapper
        .findComponent({ name: 'ModulePageRecordContent' })
        .props('pickerConfigs') as typeof pickerConfigs
    ).departmentId.scopedTree;
    expect(scopedDepartment.disabled).toBe(false);
    const controller = new AbortController();
    await scopedDepartment.provider.loadRoot({ keyword: '', signal: controller.signal });
    await scopedDepartment.provider.loadChildren({
      parent: { id: 'department-root' },
      signal: controller.signal,
    });
    await scopedDepartment.provider.loadRoot({ keyword: '研发', signal: controller.signal });
    await scopedDepartment.provider.resolve(['department-root']);
    const legacyDepartment = (
      wrapper
        .findComponent({ name: 'ModulePageRecordContent' })
        .props('pickerConfigs') as typeof pickerConfigs
    ).departmentId;
    await legacyDepartment.loadTree();
    await legacyDepartment.resolveOptions(['department-root']);

    const normalRuntimeRequest = requests.find((request) =>
      request.url.endsWith('/platform.module/platform.application/reference-context'),
    );
    const normalQueryRequest = requests.find((request) =>
      request.url.endsWith('/platform.application/navigator/reference/query'),
    );
    const sourceResolverRequest = requests.find((request) =>
      request.url.endsWith('/platform.module/references/ownerId/resolve'),
    );
    expect(normalRuntimeRequest?.headers.get('X-MuYun-Menu-Id')).toBeNull();
    expect(normalQueryRequest?.headers.get('X-MuYun-Menu-Id')).toBeNull();
    expect(sourceResolverRequest?.headers.get('X-MuYun-Menu-Id')).toBe(
      'platform.menu.module.platform.module',
    );
    expect(ownerBodies).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ mode: 'QUERY', fuzzy: 'admin' }),
        expect.objectContaining({ mode: 'TRANSLATE', values: ['user-1'] }),
      ]),
    );
    expect(departmentBodies).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ mode: 'TREE_CHILDREN', formValues: { organizationId: 'org-1' } }),
        expect.objectContaining({ mode: 'TREE_CHILDREN', parentId: 'department-root' }),
        expect.objectContaining({ mode: 'QUERY', fuzzy: '研发' }),
        expect.objectContaining({ mode: 'TRANSLATE', values: ['department-root'] }),
        expect.objectContaining({ mode: 'TREE', formValues: { organizationId: 'org-1' } }),
      ]),
    );
    wrapper
      .findComponent({ name: 'ModulePageRecordContent' })
      .vm.$emit('update:field', 'id', 'preallocated-main');
    await flushPromises();
    await pickerConfigs.ownerId.provider.resolve(['user-1']);
    expect(ownerBodies.at(-1)).toMatchObject({ formValues: { id: 'preallocated-main' } });
    expect(ownerBodies.at(-1)).not.toHaveProperty('source');
  });

  it.each(['complete', 'fail'])(
    'retains navigator ownership while its detail loads (%s)',
    async (outcome) => {
      let viewAvailable = true;
      let resolveView!: (response: Response) => void;
      const pendingView = new Promise<Response>((resolve) => (resolveView = resolve));
      let resolveFailedMain!: (response: Response) => void;
      const pendingFailedMain = new Promise<Response>((resolve) => (resolveFailedMain = resolve));
      globalThis.fetch = async (input) => {
        const request = new Request(input);
        if (request.url.endsWith('/platform.module/demo.main/context'))
          return Response.json({
            moduleAlias: 'demo.main',
            capabilities: ['TREE'],
            abilities: ['tree'],
            actions: [
              { actionCode: 'update', authorized: true },
              { actionCode: 'view', authorized: true },
            ],
            uiDescriptor: {
              moduleAlias: 'demo.main',
              page: page({
                template: 'TREE_MANAGEMENT',
                navigator: {
                  levels: [
                    {
                      key: 'catalog',
                      kind: 'MICRO_LIST',
                      sourceModuleAlias: 'demo.catalog',
                      title: '分类',
                      management: { editorSurface: 'default_form' },
                    },
                  ],
                },
              }),
            },
          });
        if (request.url.endsWith('/platform.module/demo.catalog/reference-context'))
          return Response.json({
            moduleAlias: 'demo.catalog',
            capabilities: [],
            actions: [{ actionCode: 'update', authorized: true }],
          });
        if (request.url.endsWith('/demo.catalog/view/catalog-1')) return pendingView;
        if (request.url.endsWith('/demo.main/view/main-1'))
          return Response.json({ id: 'main-1', title: '主记录', version: 1 });
        if (request.url.endsWith('/demo.main/view/failed-main')) return pendingFailedMain;
        if (request.url.includes('/actions/'))
          return Response.json({
            actions: [
              { actionCode: 'update', available: true },
              { actionCode: 'view', available: viewAvailable },
            ],
          });
        throw new Error(`Unexpected request: ${request.url}`);
      };
      configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
      const wrapper = shallowMount(ModulePageHost, {
        props: {
          descriptor: {
            pageType: 'dynamic-module',
            openMode: 'dynamic-runner',
            hostType: 'dynamic-module-host',
            tabPolicy: { identity: 'by-menu' },
            target: { moduleAlias: 'demo.main', pageMode: 'LIST' },
          },
        },
        global: {
          stubs: {
            ManagementWorkspace: { template: '<section><slot /></section>' },
            ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
            RecordExplorerPanel: { template: '<section><slot /><slot name="actions" /></section>' },
            PageNavigatorExplorer: {
              name: 'PageNavigatorExplorer',
              emits: ['action'],
              template: '<section><slot name="editor" /></section>',
            },
          },
        },
      });
      await flushPromises();
      wrapper
        .findComponent({ name: 'TreeRecordExplorer' })
        .vm.$emit('select', { id: 'main-1', title: '主记录' });
      await flushPromises();
      const session = wrapper
        .findComponent({ name: 'ModulePageHostRuntime' })
        .props('session') as ModulePageSessionView;
      const surface = createModulePageAssistantSurface(session, vi.fn());
      expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).toContain('record.start-edit');
      viewAvailable = false;
      await expect(session.prepareAssistantView('main-1')).rejects.toThrow('Record action is unavailable');
      expect(session.editorMode).toBe('view');
      viewAvailable = true;
      await expect(session.prepareAssistantView('outside-page')).rejects.toThrow('Record is not available');
      const openView = await session.prepareAssistantView('main-1');
      expect(openView()).toMatchObject({
        editorMode: 'view',
        recordId: 'main-1',
        editable: false,
        dirty: false,
      });
      expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
        'form.patch-draft',
      );
      expect(session.recordDetailReady()).toBe(true);
      expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).toContain('form.describe');
      const staleView = await session.prepareAssistantView('main-1');
      const staleEdit = await session.prepareAssistantEdit('main-1');
      wrapper
        .findComponent({ name: 'PageNavigatorExplorer' })
        .vm.$emit('action', { key: 'edit' }, { id: 'catalog-1', title: '分类一' });
      await flushPromises();
      const editor = wrapper.findComponent({ name: 'NavigatorManagementEditor' });
      expect(editor.props('loading')).toBe(true);
      expect(session.assistantNavigatorEditor).toMatchObject({ key: 'catalog', busy: true });
      expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
        'record.start-edit',
      );
      expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
        'form.patch-draft',
      );
      await expect(session.prepareAssistantEdit('main-1')).rejects.toThrow('A form draft is already active');
      expect(() => staleEdit()).toThrow('编辑状态或范围已变化');
      expect(() => staleView()).toThrow('编辑状态或范围已变化');
      resolveView(
        outcome === 'complete'
          ? Response.json({ id: 'catalog-1', title: '分类一', version: 1 })
          : Response.json({}, { status: 500 }),
      );
      await flushPromises();
      expect(editor.props('loading')).toBe(false);
      expect(editor.props('loadFailed')).toBe(outcome === 'fail');
      expect(session.assistantNavigatorEditor).toMatchObject({ key: 'catalog', busy: outcome === 'fail' });
      expect(session.editorMode).toBe('view');
      expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
        'record.start-edit',
      );
      expect(surface.capabilities().some(({ descriptor }) => descriptor.code === 'form.describe')).toBe(
        outcome === 'complete',
      );
      await expect(session.prepareAssistantEdit('main-1')).rejects.toThrow('A form draft is already active');
      editor.vm.$emit('close');
      await flushPromises();
      expect(session.assistantNavigatorEditor).toBeUndefined();
      expect(() => staleEdit()).toThrow('编辑状态或范围已变化');
      (await session.prepareAssistantEdit('main-1'))();
      expect(session.editorMode).toBe('edit');
      await expect(session.prepareAssistantView('main-1')).rejects.toThrow('A form draft is already active');
      wrapper
        .findComponent({ name: 'PageNavigatorExplorer' })
        .vm.$emit('action', { key: 'edit' }, { id: 'catalog-1', title: '分类一' });
      await flushPromises();
      expect(session.assistantNavigatorEditor).toBeUndefined();
      expect(session.editorMode).toBe('edit');
      const leaveEditor = surface
        .capabilities()
        .find(({ descriptor }) => descriptor.code === 'record.leave-unchanged-editor')!;
      expect(leaveEditor).toBeDefined();
      session.updateReferenceRecordDetailInteraction({ editing: true, busy: false, dirty: false });
      expect(session.canLeaveUnchangedEditor()).toBe(false);
      expect(() => session.leaveUnchangedEditor()).toThrow('编辑状态已变化');
      session.updateReferenceRecordDetailInteraction({ editing: false, busy: true, dirty: false });
      expect(session.canLeaveUnchangedEditor()).toBe(false);
      session.updateReferenceRecordDetailInteraction({ editing: false, busy: false, dirty: true });
      expect(session.canLeaveUnchangedEditor()).toBe(false);
      session.updateReferenceRecordDetailInteraction({ editing: false, busy: false, dirty: false });
      const leave = () =>
        leaveEditor.execute(
          {},
          {
            signal: new AbortController().signal,
            isCurrent: () => true,
            commitInternalState: (commit) => commit(),
            applyEffect: (effect) => effect(),
          },
        );
      // Parsing errors keep the previous draft value but must preserve the user's editor buffer.
      for (const updateValidity of [
        (valid: boolean) => session.updateMainFormValidity({ valid }),
        (valid: boolean) => session.updateRelationDraftValidity(valid),
      ]) {
        updateValidity(false);
        expect(session.sessionDirty).toBe(false);
        expect(surface.capabilities().map(({ descriptor }) => descriptor.code)).not.toContain(
          'record.leave-unchanged-editor',
        );
        await expect(leave()).rejects.toThrow('编辑状态已变化');
        expect(session.editorMode).toBe('edit');
        updateValidity(true);
      }
      await leave();
      expect(session.editorMode).toBe('view');
      expect(session.selectedRecord?.id).toBe('main-1');
      expect(session.sessionDirty).toBe(false);
      wrapper
        .findComponent({ name: 'TreeRecordExplorer' })
        .vm.$emit('select', { id: 'failed-main', title: '加载失败的旧记录' });
      await flushPromises();
      expect(session.detailLoading).toBe(true);
      await session.editRecord({ id: 'main-1', title: '主记录' });
      expect(session.editorMode).toBe('edit');
      expect(session.editingRecord?.id).toBe('main-1');
      resolveFailedMain(Response.json({}, { status: 500 }));
      await flushPromises();
      expect(session.detailLoadFailed).toBe(false);
      expect(session.editingRecord?.id).toBe('main-1');
      await session.closeTreeCardEditor();
      wrapper
        .findComponent({ name: 'TreeRecordExplorer' })
        .vm.$emit('select', { id: 'failed-main', title: '加载失败的旧记录' });
      await flushPromises();
      expect(session.detailLoadFailed).toBe(true);
      await session.editRecord({ id: 'main-1', title: '主记录' });
      expect(session.detailLoadFailed).toBe(false);
      expect(session.editorMode).toBe('edit');
      expect(session.editingRecord?.id).toBe('main-1');
      wrapper.unmount();
    },
  );

  it.each(['user', 'assistant'])('preserves scoped navigator picker behavior (%s)', async (source) => {
    const organizationBodies: Array<Record<string, unknown>> = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      if (request.url.endsWith('/platform.module/platform.menu/context')) {
        return Response.json({
          moduleAlias: 'platform.menu',
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'platform.menu',
            page: page({
              template: 'TREE_MANAGEMENT',
              navigator: {
                levels: [
                  {
                    key: 'scheme',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'platform.menu_scheme',
                    title: '菜单方案',
                    management: { editorSurface: 'menu_scheme_editor' },
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/platform.menu_scheme/reference-context')) {
        return Response.json({
          moduleAlias: 'platform.menu_scheme',
          capabilities: [],
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'platform.menu_scheme',
            editorSurfaces: [
              {
                key: 'menu_scheme_editor',
                editor: {
                  viewCode: 'menu_scheme_editor',
                  viewKind: 'FORM',
                  fields: [
                    {
                      fieldRef: { fieldName: 'tenantId' },
                      reference: { targetModuleAlias: 'iam.tenant', cardinality: 'ONE' },
                    },
                    {
                      fieldRef: { fieldName: 'organizationId' },
                      reference: {
                        targetModuleAlias: 'iam.organization',
                        cardinality: 'ONE',
                        candidateDelivery: 'SOURCE_FIELD',
                        resolvePath:
                          '/platform.module/platform.menu_scheme/references/organizationId/resolve',
                        candidateDependencies: [{ sourceField: 'tenantId', targetField: 'tenantId' }],
                      },
                    },
                  ],
                },
              },
            ],
          },
        });
      }
      if (request.url.endsWith('/platform.module/platform.menu_scheme/references/organizationId/resolve')) {
        const body = (await request.json()) as Record<string, unknown>;
        organizationBodies.push(body);
        const options = body.parentId
          ? [{ id: 'organization-child', title: '下级机构', hasChildren: false }]
          : [{ id: 'organization-root', title: '集团总部', hasChildren: true }];
        return Response.json({
          status: 'OK',
          mode: body.mode,
          options,
          results:
            body.mode === 'TRANSLATE'
              ? [{ input: 'organization-root', status: 'RESOLVED', item: options[0], candidates: [] }]
              : [],
          offset: 0,
          limit: 50,
          total: options.length,
        });
      }
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'platform.menu', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          PageNavigatorExplorer: {
            name: 'PageNavigatorExplorer',
            props: ['level'],
            emits: ['create'],
            template: '<section><slot name="editor" /></section>',
          },
        },
      },
    });
    await flushPromises();

    const navigator = wrapper.findComponent({ name: 'PageNavigatorExplorer' });
    const session = wrapper
      .findComponent({ name: 'ModulePageHostRuntime' })
      .props('session') as ModulePageSessionView;
    expect(session.recordCreationState().ready).toBe(true);
    if (source === 'user') navigator.vm.$emit('create');
    else {
      expect(session.assistantNavigatorCreationTargets()).toEqual([
        { key: 'scheme', title: '菜单方案', moduleAlias: 'platform.menu_scheme' },
      ]);
      (await session.prepareAssistantNavigatorCreate('scheme'))();
    }
    await flushPromises();
    const editor = wrapper.findComponent({ name: 'NavigatorManagementEditor' });
    expect(editor.props('open')).toBe(true);
    expect(session.assistantNavigatorEditor).toMatchObject({
      key: 'scheme',
      moduleAlias: 'platform.menu_scheme',
    });
    expect(session.recordCreationState().ready).toBe(false);
    expect(session.assistantNavigatorScopes()).toEqual([]);
    expect(session.assistantNavigatorCreationTargets()).toEqual([]);
    await expect(session.prepareAssistantNavigatorCreate('scheme')).rejects.toThrow('未保存草稿');

    expect(wrapper.emitted('interaction-state-change')?.at(-1)?.[0]).toMatchObject({
      editing: true,
      dirty: false,
    });

    const organizationPicker = () =>
      (
        editor.props('pickerConfigs') as {
          organizationId: {
            scopedTree: {
              disabled: boolean;
              provider: {
                loadRoot: (request: { keyword: string; signal: AbortSignal }) => Promise<unknown>;
                loadChildren: (request: {
                  parent: { id: string };
                  cursor?: string;
                  signal: AbortSignal;
                }) => Promise<unknown>;
                resolve: (ids: string[]) => Promise<unknown>;
              };
            };
          };
        }
      ).organizationId;

    expect(organizationPicker().scopedTree.disabled).toBe(true);
    expect(organizationBodies).toEqual([]);

    editor.vm.$emit('update-field', 'tenantId', 'tenant-1');
    await flushPromises();
    expect(wrapper.emitted('interaction-state-change')?.at(-1)?.[0]).toMatchObject({
      editing: true,
      dirty: true,
    });
    editor.vm.$emit('update-field', 'tenantId', undefined);
    await flushPromises();
    expect(wrapper.emitted('interaction-state-change')?.at(-1)?.[0]).toMatchObject({
      editing: true,
      dirty: false,
    });
    editor.vm.$emit('update-field', 'tenantId', 'tenant-1');
    await flushPromises();
    expect(organizationPicker().scopedTree.disabled).toBe(false);

    const controller = new AbortController();
    const roots = (await organizationPicker().scopedTree.provider.loadRoot({
      keyword: '',
      signal: controller.signal,
    })) as { records: Array<{ id: string; isLeaf?: boolean }> };
    const children = (await organizationPicker().scopedTree.provider.loadChildren({
      parent: { id: 'organization-root' },
      signal: controller.signal,
    })) as { records: Array<{ id: string; isLeaf?: boolean }> };
    expect(roots.records).toEqual([expect.objectContaining({ id: 'organization-root', isLeaf: false })]);
    expect(children.records).toEqual([expect.objectContaining({ id: 'organization-child', isLeaf: true })]);
    await organizationPicker().scopedTree.provider.loadRoot({ keyword: '集团', signal: controller.signal });
    await organizationPicker().scopedTree.provider.resolve(['organization-root']);

    expect(organizationBodies).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ mode: 'TREE_CHILDREN', formValues: { tenantId: 'tenant-1' } }),
        expect.objectContaining({ mode: 'TREE_CHILDREN', parentId: 'organization-root' }),
        expect.objectContaining({ mode: 'QUERY', fuzzy: '集团' }),
        expect.objectContaining({ mode: 'TRANSLATE', values: ['organization-root'] }),
      ]),
    );
    editor.vm.$emit('update-field', 'id', 'preallocated-navigator');
    await flushPromises();
    await organizationPicker().scopedTree.provider.loadRoot({ keyword: '', signal: controller.signal });
    expect(organizationBodies.at(-1)).toMatchObject({
      formValues: { id: 'preallocated-navigator', tenantId: 'tenant-1' },
    });
    expect(organizationBodies.at(-1)).not.toHaveProperty('source');
    wrapper.unmount();
  });

  it('owns the tenant scope in the left workspace column and keeps business traffic dormant until selection', async () => {
    const requests: Request[] = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requests.push(request);
      if (request.url.endsWith('/platform.module/crm.customer/context')) {
        return Response.json({
          moduleAlias: 'crm.customer',
          tenantRequired: true,
          capabilities: [],
          actions: [],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'crm.customer',
            page: page({
              navigator: {
                contextBindings: [],
                levels: [
                  {
                    key: 'organization',
                    kind: 'TREE',
                    sourceModuleAlias: 'iam.organization',
                    title: '机构',
                  },
                ],
              },
            }),
          },
        });
      }
      if (request.url.endsWith('/platform.module/iam.tenant/reference-context'))
        return Response.json({ moduleAlias: 'iam.tenant', capabilities: [], actions: [] });
      if (request.url.endsWith('/platform.module/iam.organization/reference-context'))
        return Response.json({ moduleAlias: 'iam.organization', capabilities: ['TREE'], actions: [] });
      if (request.url.endsWith('/crm.customer/query'))
        return Response.json({ records: [], total: 0, pageNum: 1, pageSize: 20, pages: 0, totalKnown: true });
      if (request.url.endsWith('/platform.module/references/ownerId/resolve'))
        return Response.json({ values: [] });
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ModulePageHostRuntime: false,
          ModuleHttpProvider: false,
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /></section>' },
        },
      },
    });
    await flushPromises();

    const tenant = wrapper.findComponent({ name: 'TenantScopeExplorer' });
    expect(tenant.exists()).toBe(true);
    expect(tenant.props('selectedId')).toBeUndefined();
    const list = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(list.props('ready')).toBe(false);
    expect(requests.some((request) => request.url.endsWith('/crm.customer/query'))).toBe(false);

    await tenant.props('context').runtime.ready;
    expect(
      requests
        .filter((request) => request.url.endsWith('/platform.module/iam.tenant/reference-context'))
        .every((request) => request.headers.get('X-MuYun-Tenant-Id') === null),
    ).toBe(true);

    tenant.vm.$emit('loaded', [{ id: 'tenant-a', title: '甲租户' }], false);
    await flushPromises();
    expect(wrapper.findComponent({ name: 'TenantScopeExplorer' }).props('selectedId')).toBeUndefined();

    tenant.vm.$emit('select', { id: 'tenant-a', title: '甲租户' });
    await flushPromises();
    const scopedList = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(scopedList.props('ready')).toBe(true);
    await scopedList.props('context').crud.query();
    await scopedList.props('context').http.request({
      method: 'POST',
      path: '/platform.module/references/ownerId/resolve',
      body: {},
    });
    expect(
      requests
        .filter(
          (request) =>
            request.url.endsWith('/crm.customer/query') ||
            request.url.endsWith('/platform.module/references/ownerId/resolve'),
        )
        .map((request) => request.headers.get('X-MuYun-Tenant-Id')),
    ).toEqual(['tenant-a', 'tenant-a']);
    wrapper.unmount();
  });

  it('only auto-selects an initial full one-candidate result and replaces the business session on a switch', async () => {
    const requestHeaders: Array<{ url: string; tenant: string | null }> = [];
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      requestHeaders.push({ url: request.url, tenant: request.headers.get('X-MuYun-Tenant-Id') });
      if (request.url.endsWith('/platform.module/crm.customer/context'))
        return Response.json({
          moduleAlias: 'crm.customer',
          tenantRequired: true,
          capabilities: [],
          actions: [],
          uiDescriptor: { schemaVersion: '1', moduleAlias: 'crm.customer', page: page() },
        });
      if (request.url.endsWith('/platform.module/iam.tenant/reference-context'))
        return Response.json({ moduleAlias: 'iam.tenant', capabilities: [], actions: [] });
      if (request.url.endsWith('/crm.customer/query'))
        return Response.json({ records: [], total: 0, pageNum: 1, pageSize: 20, pages: 0, totalKnown: true });
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = shallowMount(ModulePageHost, {
      props: {
        descriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          tabPolicy: { identity: 'by-menu' },
          target: { moduleAlias: 'crm.customer', pageMode: 'LIST' },
        },
      },
      global: {
        stubs: {
          ModulePageHostRuntime: false,
          ModuleHttpProvider: false,
          ManagementWorkspace: { template: '<section><slot /></section>' },
          ManagementExplorerColumn: { template: '<aside><slot /></aside>' },
          RecordExplorerPanel: { template: '<section><slot /></section>' },
        },
      },
    });
    await flushPromises();
    let tenant = wrapper.findComponent({ name: 'TenantScopeExplorer' });
    tenant.vm.$emit('loaded', [{ id: 'tenant-a', title: '甲租户' }], false, 1);
    await flushPromises();
    expect(tenant.props('selectedId')).toBeUndefined();
    tenant.vm.$emit('loaded', [{ id: 'tenant-a', title: '甲租户' }], true, 1);
    await flushPromises();
    tenant = wrapper.findComponent({ name: 'TenantScopeExplorer' });
    expect(tenant.props('selectedId')).toBe('tenant-a');

    tenant.vm.$emit('loaded', [{ id: 'tenant-b', title: '乙租户' }], false);
    await flushPromises();
    expect(wrapper.findComponent({ name: 'TenantScopeExplorer' }).props('selectedId')).toBe('tenant-a');

    const beforeSwitch = wrapper.findComponent({ name: 'RecordQueryListPanel' }).vm;
    const oldContext = wrapper.findComponent({ name: 'RecordQueryListPanel' }).props('context');
    tenant.vm.$emit('select', { id: 'tenant-b', title: '乙租户' });
    await flushPromises();
    const afterSwitch = wrapper.findComponent({ name: 'RecordQueryListPanel' });
    expect(afterSwitch.vm).not.toBe(beforeSwitch);
    await afterSwitch.props('context').crud.query();
    await expect(oldContext.crud.query()).rejects.toMatchObject({ name: 'AbortError' });
    expect(
      requestHeaders
        .filter((request) => request.url.endsWith('/crm.customer/query'))
        .map((request) => request.tenant),
    ).toEqual(['tenant-b']);
    await wrapper.findComponent({ name: 'TenantScopeExplorer' }).props('context').runtime.ready;
    expect(
      requestHeaders
        .filter((request) => request.url.endsWith('/platform.module/iam.tenant/reference-context'))
        .every((request) => request.tenant === null),
    ).toBe(true);
    wrapper.unmount();
  });
});

function childEditor(resource: string, fieldName: string) {
  return {
    resource,
    editor: {
      viewCode: `${resource}-editor`,
      viewKind: 'FORM',
      fields: [
        {
          fieldRef: { relationCode: resource, fieldName },
          label: fieldName,
          visible: { constant: true },
          required: { constant: true },
          readOnly: { constant: false },
        },
      ],
    },
  };
}

function managedRelation(code: string, resource: string, fieldName: string) {
  return {
    code,
    title: code,
    readOnly: false,
    sourceModuleAlias: 'platform.field_ui_control',
    sourceEntityAlias: 'field_ui_control',
    targetModuleAlias: 'platform.field_ui_control',
    targetEntityAlias: resource,
    parentBinding: 'fieldUiControlAlias',
    refreshOnDetailReload: true,
    queryContract: {
      managedGateway: true,
      actionCode: `${resource}_query`,
      pageable: true,
      queryable: false,
      querySchema: {
        scopeName: resource,
        quickSearch: { enabled: false, fields: [], fieldSchemas: [] },
        fields: [],
        externalCriteria: [],
        defaultSorts: [],
      },
      listProjection: { fields: [{ fieldName, title: fieldName }] },
    },
    mutationContract: {
      createAllowed: true,
      updateAllowed: true,
      deleteAllowed: true,
      createActionCode: `${resource}_create`,
      updateActionCode: `${resource}_update`,
      deleteActionCode: `${resource}_delete`,
    },
  };
}

function embeddedRelation(code: string, resource: string, fieldName: string) {
  return {
    code,
    title: code,
    readOnly: false,
    sourceModuleAlias: 'platform.field_ui_control',
    sourceEntityAlias: 'field_ui_control',
    targetModuleAlias: 'platform.field_ui_control',
    targetEntityAlias: resource,
    parentBinding: 'fieldUiControlAlias',
    embeddedField: code,
    refreshOnDetailReload: false,
    visible: { constant: true },
    listProjection: { fields: [{ fieldName, title: fieldName }] },
    editing: { mode: 'INLINE', saveMode: 'AGGREGATE_DRAFT' },
  };
}

function page(overrides: Record<string, unknown> = {}) {
  return {
    template: 'LIST_DETAIL_CARD',
    list: {
      searchPlaceholder: '搜索记录',
      fields: { viewCode: 'default_list', viewKind: 'LIST', fields: [] },
    },
    detail: {
      emptyDescription: '请选择记录',
      createTitle: '新建记录',
      editor: { viewCode: 'default_form', viewKind: 'FORM', fields: [] },
    },
    traits: ['STANDARD_CRUD'],
    ...overrides,
  };
}
