import { platformLanguageContext, createLanguageContext, provideLanguageContext } from '@muyun/web-core';
import { provideWorkspaceViewHost } from '@/platform-workbench/workspaceViewHost';
import {
  createPageCompositionWorkspace,
  providePageCompositionWorkspace,
} from '@/views/pageCompositionWorkspace';
import { defineComponent, h, ref, KeepAlive, nextTick } from 'vue';
import { createAssistantSurfaceRegistry, provideAssistantSurfaceHost } from '@/web-core';
import { inputComponents } from './pageCompositionComponentFixtures';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AppError, configureModuleContext, type HttpClient, type HttpRequestOptions } from '@/web-core';
import { ManagementTabs } from '@muyun/platform-components';
import PageCompositionDescriptorPreview from '@/views/PageCompositionDescriptorPreview.vue';
import PageCompositionEditor from '@/views/PageCompositionEditor.vue';
import PageCompositionWorkspace from '@/views/PageCompositionWorkspace.vue';
import PageCompositionTree from '@/views/PageCompositionTree.vue';
import { confirmAction, UiSwitch } from '@muyun/vue-ui-antdv';

vi.mock('@muyun/vue-ui-antdv', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@muyun/vue-ui-antdv')>()),
  confirmAction: vi.fn(),
}));

describe('PageCompositionWorkspace publication flow', () => {
  it.each([
    [false, 0],
    [true, 0],
    [false, 16_000],
    [true, 16_000],
  ] as const)(
    'registers one settled KeepAlive surface and cancels late mounting (leave=%s, delay=%s)',
    async (leave, delay) => {
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
      let finish!: () => void;
      const pending = new Promise<void>((resolve) => {
        finish = resolve;
      });
      const fixture = publicationFlowHttp([]);
      const http: HttpClient = {
        request: async (options) => {
          await pending;
          return fixture.request(options);
        },
      };
      configureModuleContext({ http });
      const registry = createAssistantSurfaceRegistry();
      const register = vi.spyOn(registry, 'register');
      registry.register({
        pageInstanceKey: 'shell',
        fallback: true,
        contextRevision: () => '',
        surface: {
          describe: () => ({ surface: 'workbench', facts: {} }),
          capabilities: () => [],
          requestTurn: vi.fn(),
        },
      });
      registry.activate('shell');
      const visible = ref(true);
      const Host = defineComponent({
        setup() {
          provideAssistantSurfaceHost({ registry, activePageInstanceKey: () => 'shell' });
          return () =>
            h(KeepAlive, null, {
              default: () =>
                visible.value ? h(PageCompositionWorkspace, { moduleAlias: 'education.exam' }) : h('div'),
            });
        },
      });
      const wrapper = mount(Host, { global: { stubs: workspaceStubs() } });
      try {
        await flushPromises();
        expect(registry.snapshot()!.token.fallback).toBe(true);
        if (leave) {
          visible.value = false;
          await nextTick();
        }
        await vi.advanceTimersByTimeAsync(delay);
        expect(registry.snapshot()!.token.fallback).toBe(true);
        finish();
        await flushPromises();
        expect(registry.snapshot()!.token.fallback).toBe(leave);
        expect(register).toHaveBeenCalledTimes(leave ? 1 : 2);
        if (!leave) {
          const before = registry.snapshot()!.token;
          const ready = await registry.settleActiveSurface(before);
          expect(ready.token).toEqual(before);
          expect(ready.context.surface).toBe('page-composition');
        }
      } finally {
        wrapper.unmount();
        vi.useRealTimers();
      }
    },
  );

  it('retains a headless candidate through visual handoff and invalidates it on identity change', async () => {
    const requests: HttpRequestOptions[] = [];
    const http = publicationFlowHttp(requests);
    configureModuleContext({ http });
    let identity = 'operator-a';
    const visible = ref(false);
    const workspace = createPageCompositionWorkspace(
      http,
      () => identity,
      () => true,
      () => {
        visible.value = true;
      },
    );
    const registry = createAssistantSurfaceRegistry(() => identity, workspace.current);
    const capabilities = () =>
      workspace.capabilities(async (signal, requireFormal) => {
        await nextTick();
        return (
          await registry.waitForActiveSurface({
            pageInstanceKey: 'shell',
            requireFormal,
            signal,
            timeoutMs: 200,
          })
        ).token;
      });
    registry.register({
      pageInstanceKey: 'shell',
      fallback: true,
      contextRevision: () => '',
      surface: {
        describe: () => ({ surface: 'workbench', facts: {} }),
        capabilities,
        requestTurn: vi.fn(),
      },
    });
    registry.activate('shell');
    const session = workspace.session('education.exam');
    workspace.focus(session);
    await flushPromises();
    session.adapter.prepare({ list: [{ fieldName: 'title' }] })();
    const proposal = await session.adapter.prepareConfirmation(new AbortController().signal);
    expect(proposal.isCurrent()).toBe(true);
    let wouldLoseDraft: (() => boolean) | undefined;
    const Host = defineComponent({
      setup() {
        provideWorkspaceViewHost({
          presentation: 'tab',
          setTitle() {},
          replaceQuery() {},
          dismiss() {},
          close() {},
          registerUnsavedState(_source, dirty) {
            wouldLoseDraft = dirty;
            return () => {};
          },
        });
        providePageCompositionWorkspace(workspace);
        provideAssistantSurfaceHost({
          registry,
          activePageInstanceKey: () => 'shell',
          capabilities,
        });
        return () => (visible.value ? h(PageCompositionWorkspace, { moduleAlias: 'education.exam' }) : null);
      },
    });
    const wrapper = mount(Host, { global: { stubs: workspaceStubs() } });
    try {
      await registry.invoke(
        { id: 'open', code: 'configuration.open-page-editor', input: { moduleAlias: 'education.exam' } },
        registry.snapshot()!.token,
      );
      await flushPromises();
      expect(wrapper.findComponent(PageCompositionTree).props('listFields')).toMatchObject([
        { fieldName: 'title' },
      ]);
      expect(workspace.session('education.exam')).toBe(session);
      expect(wouldLoseDraft?.()).toBe(false);
      const ready = await registry.waitForActiveSurface({
        pageInstanceKey: 'shell',
        requireFormal: true,
        timeoutMs: 100,
      });
      expect(ready.context.surface).toBe('page-composition');
      expect(new Set(ready.capabilities.map((item) => item.code)).size).toBe(ready.capabilities.length);
      await registry.invoke(
        { id: 'describe', code: 'configuration.describe-page-composition', input: {} },
        registry.snapshot()!.token,
      );
      wrapper.unmount();
      expect(session.adapter.candidate().saved).toBe(false);
      expect(session.adapter.describe().editable).toBe(true);
      session.adapter.prepare({ list: [] })();
      expect(proposal.isCurrent()).toBe(false);
      const before = requests.length;
      identity = 'operator-b';
      workspace.current();
      await expect(proposal.execute()).rejects.toThrow();
      expect(requests.length).toBe(before);
      expect(workspace.session('education.exam')).not.toBe(session);
      await flushPromises();
    } finally {
      workspace.dispose();
    }
  });

  it('uses the same generic tools for unrelated modules while preserving each candidate', async () => {
    const fixture = publicationFlowHttp([]);
    const http: HttpClient = {
      request: (options) =>
        fixture.request({
          ...options,
          path: options.path
            .replace('catalog.product', 'education.exam')
            .replace('service.ticket', 'education.exam'),
        }),
    };
    const workspace = createPageCompositionWorkspace(
      http,
      () => 'operator',
      () => true,
    );
    const registry = createAssistantSurfaceRegistry(() => 'operator', workspace.current);
    registry.register({
      pageInstanceKey: 'shell',
      contextRevision: () => '',
      surface: {
        describe: () => ({ surface: 'workbench', facts: {} }),
        capabilities: workspace.capabilities,
        requestTurn: vi.fn(),
      },
    });
    registry.activate('shell');
    const invoke = (code: string, input: unknown) =>
      registry.invoke({ id: code, code, input }, registry.snapshot()!.token);
    try {
      for (const [moduleAlias, label] of [
        ['catalog.product', '商品名称'],
        ['service.ticket', '事项名称'],
      ]) {
        await invoke('configuration.select-page-module', { moduleAlias });
        await invoke('configuration.revise-page-candidate', {
          list: [{ fieldName: 'title', properties: { label } }],
        });
        expect(workspace.session(moduleAlias).adapter.describe().list).toMatchObject([
          { fieldName: 'title', properties: { label } },
        ]);
      }
      await invoke('configuration.select-page-module', { moduleAlias: 'catalog.product' });
      expect(workspace.session('catalog.product').adapter.describe().list).toMatchObject([
        { fieldName: 'title', properties: { label: '商品名称' } },
      ]);
      expect(workspace.session('service.ticket').hasUnsavedChanges.value).toBe(true);
    } finally {
      workspace.dispose();
    }
  });

  it('refreshes a retained headless directory after metadata changes without losing placements', async () => {
    const fields = [
      {
        id: 'field-title',
        fieldName: 'title',
        title: '名称',
        fieldOwnership: 'BUSINESS',
        fieldForm: 'PHYSICAL',
      },
    ];
    const http = publicationFlowHttp([], initialTree(), fields);
    const workspace = createPageCompositionWorkspace(
      http,
      () => 'operator',
      () => true,
    );
    const registry = createAssistantSurfaceRegistry(() => 'operator', workspace.current);
    registry.register({
      pageInstanceKey: 'shell',
      contextRevision: () => '',
      surface: {
        describe: () => ({ surface: 'workbench', facts: {} }),
        capabilities: workspace.capabilities,
        requestTurn: vi.fn(),
      },
    });
    registry.activate('shell');
    const select = () =>
      registry.invoke(
        { id: 'select', code: 'configuration.select-page-module', input: { moduleAlias: 'education.exam' } },
        registry.snapshot()!.token,
      );
    try {
      await select();
      const session = workspace.session('education.exam');
      session.adapter.prepare({ list: [{ fieldName: 'title' }] })();
      fields.push({
        id: 'field-note',
        fieldName: 'note',
        title: '备注',
        fieldOwnership: 'BUSINESS',
        fieldForm: 'PHYSICAL',
      });
      await select();
      expect(session.adapter.describe().fields).toContainEqual(
        expect.objectContaining({ fieldName: 'note' }),
      );
      expect(session.adapter.describe().list).toMatchObject([{ fieldName: 'title' }]);
      expect(session.hasUnsavedChanges.value).toBe(true);
      session.adapter.prepare({ list: [{ fieldName: 'title' }, { fieldName: 'note' }] })();
      expect(session.adapter.describe().list).toHaveLength(2);
    } finally {
      workspace.dispose();
    }
  });

  it.each([undefined, 'education.exam', '考试登记'])(
    'uses the known business title for first page creation with module title %s',
    async (moduleTitle) => {
      const requests: HttpRequestOptions[] = [];
      const base = publicationFlowHttp(requests);
      configureModuleContext({
        http: {
          request: (request) => {
            if (request.path.endsWith('/metadata-relations/query'))
              return Promise.resolve({
                records: [
                  { id: 'relation-1', metadataId: 'metadata-1', relationRole: 'main', title: '考试' },
                ],
                pages: 1,
                totalKnown: true,
              }) as never;
            if (request.path.endsWith('/pages/query'))
              return Promise.resolve({ records: [], pages: 1, totalKnown: true }) as never;
            if (request.path.endsWith('/pages/insert')) {
              requests.push(request);
              return Promise.resolve({ record: { ...(request.body as object), id: 'page-1' } }) as never;
            }
            if (request.path.endsWith('/presentation-variants/insert'))
              return Promise.resolve({ record: { ...(request.body as object), id: 'variant-1' } }) as never;
            return base.request(request);
          },
        },
      });
      const wrapper = mount(PageCompositionWorkspace, {
        props: { moduleAlias: 'education.exam', moduleTitle },
        global: { stubs: workspaceStubs() },
      });
      try {
        await flushPromises();
        await wrapper
          .findAll('button')
          .find((button) => button.text() === '配置页面')!
          .trigger('click');
        await flushPromises();
        expect(requests.find((request) => request.path.endsWith('/pages/insert'))?.body).toMatchObject({
          title: `${moduleTitle === '考试登记' ? moduleTitle : '考试'}管理页`,
        });
        expect(requests.some((request) => request.path.endsWith('/publish'))).toBe(false);
      } finally {
        wrapper.unmount();
      }
    },
  );

  it('does not create child drafts when the catalog denies child creation', async () => {
    const base = publicationFlowHttp([]);
    configureModuleContext({
      http: {
        request: (request) =>
          request.path.endsWith('/component-catalog')
            ? (Promise.resolve({
                relationId: 'main',
                metadataVersion: 2,
                components: [...inputComponents],
                canCreateChild: false,
              }) as never)
            : base.request(request),
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      wrapper.findComponent(ManagementTabs).vm.$emit('update:activeKey', 'components');
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      const before = tree.props('formRelations');
      tree.vm.$emit('source-drop', { kind: 'form' }, { kind: 'child' });
      await flushPromises();
      expect(tree.props('formRelations')).toEqual(before);
      tree.vm.$emit('source-drop', { kind: 'form' }, { kind: 'component', component: 'text' });
      await flushPromises();
      expect(tree.props('formFields')).toHaveLength(1);
    } finally {
      wrapper.unmount();
    }
  });

  it.each(['undo', 'quick-search', 'explorer-title'])(
    'retains pending field identity through %s and refresh',
    async (scenario) => {
      const requests: HttpRequestOptions[] = [];
      let metadataVersion = 2;
      const base = publicationFlowHttp(requests);
      configureModuleContext({
        http: {
          request: (request) => {
            if (request.path.endsWith('/component-catalog'))
              return Promise.resolve({
                components: [...inputComponents],
                canCreateChild: true,
                relationId: 'main',
                metadataVersion,
              }) as never;
            if (request.path.endsWith('/overview-mode'))
              return Promise.resolve({
                ...compositionProfile(),
                overviewMode: scenario === 'explorer-title' ? 'MICRO_LIST_CARD' : 'LIST_CARD',
              }) as never;
            if (request.path.endsWith('/save-composition')) {
              requests.push(request);
              return Promise.reject(new Error('保存失败'));
            }
            return base.request(request);
          },
        },
      });
      const wrapper = mount(PageCompositionWorkspace, {
        props: { moduleAlias: 'education.exam' },
        global: { stubs: workspaceStubs() },
      });
      try {
        await flushPromises();
        const palette = wrapper.findComponent(ManagementTabs);
        palette.vm.$emit('update:activeKey', 'components');
        await flushPromises();
        const tree = wrapper.findComponent(PageCompositionTree);
        tree.vm.$emit('source-drop', { kind: 'form' }, { kind: 'component', component: 'text' });
        await flushPromises();
        const field = tree.props('formFields')[0];
        if (scenario !== 'undo') {
          expect(tree.props('searchableFieldIds')).toContain(field.id);
          tree.vm.$emit('source-drop', { kind: scenario }, { kind: 'field', fieldId: field.id });
          await flushPromises();
          if (scenario === 'quick-search')
            expect(tree.props('quickSearchFields')).toContainEqual({
              fieldName: field.fieldName,
              title: field.title,
            });
          else expect(tree.props('explorerTitle')).toBe(field.title);
        }
        tree.vm.$emit('node-action', 'remove', `ui:field:form:${field.id}`);
        await flushPromises();
        expect(tree.props('formFields')).toHaveLength(0);
        if (scenario === 'undo') {
          await wrapper
            .findAll('button')
            .find((button) => button.text() === '撤销移除')!
            .trigger('click');
          await flushPromises();
          expect(tree.props('formFields')[0]).toMatchObject({ id: field.id, pending: true });
          expect(tree.props('formFields')[0].unavailable).not.toBe(true);
        }
        wrapper.findComponent(ManagementTabs).vm.$emit('update:activeKey', 'fields');
        await flushPromises();
        metadataVersion = 3;
        wrapper.findComponent({ name: 'MetadataSourceTree' }).vm.$emit('refresh');
        await flushPromises();
        if (scenario === 'undo') expect(tree.props('formFields')[0].id).toBe(field.id);
        const save = wrapper
          .findAll('[data-testid="publish-button"]')
          .find((button) => button.text() === '保存并生效')!;
        expect(save.attributes('disabled')).toBeUndefined();
        await save.trigger('click');
        await flushPromises();
        const body = requests.find((request) => request.path.endsWith('/save-composition'))!.body;
        expect(body).toMatchObject({
          expectedMetadataVersion: 3,
          newFields: [{ key: field.id, title: field.title }],
        });
        await save.trigger('click');
        await flushPromises();
        expect(requests.filter((request) => request.path.endsWith('/save-composition'))[1].body).toEqual(
          body,
        );
      } finally {
        wrapper.unmount();
      }
    },
  );

  it('does not offer a pending number as a quick-search field', async () => {
    const base = publicationFlowHttp([]);
    configureModuleContext({
      http: {
        request: (request) =>
          request.path.endsWith('/component-catalog')
            ? (Promise.resolve({
                components: [...inputComponents],
                canCreateChild: true,
                relationId: 'main',
                metadataVersion: 2,
              }) as never)
            : base.request(request),
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      wrapper.findComponent(ManagementTabs).vm.$emit('update:activeKey', 'components');
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('source-drop', { kind: 'form' }, { kind: 'component', component: 'number' });
      await flushPromises();
      const field = tree.props('formFields')[0];
      expect(tree.props('searchableFieldIds')).not.toContain(field.id);
      tree.vm.$emit('source-drop', { kind: 'quick-search' }, { kind: 'field', fieldId: field.id });
      await flushPromises();
      expect(tree.props('quickSearchFields')).toEqual([]);
    } finally {
      wrapper.unmount();
    }
  });

  it('stages a component, reuses its field and retains the same key after a failed save', async () => {
    const requests: HttpRequestOptions[] = [];
    const base = publicationFlowHttp(requests);
    const http: HttpClient = {
      request: (request) => {
        if (request.path.endsWith('/component-catalog'))
          return Promise.resolve({
            components: [...inputComponents],
            canCreateChild: true,
            relationId: 'main',
            metadataVersion: 2,
          }) as never;
        if (request.path.endsWith('/save-composition')) {
          requests.push(request);
          return Promise.reject(new Error('保存失败'));
        }
        return base.request(request);
      },
    };
    configureModuleContext({ http });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    wrapper.findComponent(ManagementTabs).vm.$emit('update:activeKey', 'components');
    await flushPromises();
    const tree = wrapper.findComponent(PageCompositionTree);
    tree.vm.$emit('source-drop', { kind: 'form' }, { kind: 'component', component: 'text' });
    await flushPromises();
    const field = tree.props('formFields')[0];
    expect(field.fieldName).toMatch(/^field[a-f0-9]{32}$/);
    expect(requests.some((request) => request.method === 'POST' && request.path.includes('change-set'))).toBe(
      false,
    );
    const name = wrapper
      .findAll('label')
      .find((label) => label.text().includes('数据项名称'))!
      .find('input');
    await name.setValue('考试名称');
    expect(wrapper.text()).toContain('已有同名数据项');
    await name.setValue('供应商名称');
    expect(wrapper.text()).not.toContain('已有同名数据项');
    const required = wrapper.findAll('label').find((label) => label.text() === '必填')!;
    required.findComponent(UiSwitch).vm.$emit('update:checked', true);
    await flushPromises();
    expect(tree.props('formFields')[0].required).toBe(true);
    tree.vm.$emit('source-drop', { kind: 'list' }, { kind: 'field', fieldId: field.id });
    await flushPromises();
    expect(tree.props('listFields')[0].fieldName).toBe(field.fieldName);
    const save = () =>
      wrapper.findAll('[data-testid="publish-button"]').find((button) => button.text() === '保存并生效')!;
    await save().trigger('click');
    await flushPromises();
    await save().trigger('click');
    await flushPromises();
    const saves = requests.filter((request) => request.path.endsWith('/save-composition'));
    expect(saves).toHaveLength(2);
    expect(saves[0].body).toMatchObject({
      expectedMetadataVersion: 2,
      relationId: 'main',
      newFields: [
        {
          key: field.id,
          title: '供应商名称',
          component: 'text',
          required: true,
          suggestedName: 'gongYingShangMingCheng',
        },
      ],
    });
    expect(saves[1].body).toEqual(saves[0].body);
    vi.mocked(confirmAction).mockResolvedValue(true);
    await wrapper
      .findAll('[data-testid="publish-button"]')
      .find((button) => button.text() === '放弃本次更改')!
      .trigger('click');
    await flushPromises();
    expect(tree.props('formFields')).toEqual([]);
    expect(tree.props('listFields')).toEqual([]);
    wrapper.unmount();
  });

  it('stages a child with its own fields and preserves it after a failed atomic save', async () => {
    const requests: HttpRequestOptions[] = [];
    const base = publicationFlowHttp(requests);
    configureModuleContext({
      http: {
        request: (request) => {
          if (request.path.endsWith('/component-catalog'))
            return Promise.resolve({
              components: [...inputComponents],
              canCreateChild: true,
              relationId: 'main',
              metadataVersion: 2,
            }) as never;
          if (request.path.endsWith('/save-composition')) {
            requests.push(request);
            return Promise.reject(new Error('保存失败'));
          }
          return base.request(request);
        },
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    wrapper.findComponent(ManagementTabs).vm.$emit('update:activeKey', 'components');
    await flushPromises();
    const tree = wrapper.findComponent(PageCompositionTree);
    tree.vm.$emit('source-drop', { kind: 'form' }, { kind: 'child' });
    await flushPromises();
    const child = tree.props('formRelations')[0];
    expect(child.relationCode).toMatch(/^detail_[a-f0-9]{32}$/);
    const name = wrapper
      .findAll('label')
      .find((label) => label.text() === '明细表名称')!
      .find('input');
    await name.setValue('费用明细');
    tree.vm.$emit(
      'source-drop',
      { kind: 'relation', relationId: child.id },
      { kind: 'component', component: 'number' },
    );
    await flushPromises();
    expect(tree.props('formFields')).toEqual([]);
    expect(tree.props('formRelations')[0].fields).toHaveLength(1);
    await wrapper
      .findAll('[data-testid="publish-button"]')
      .find((button) => button.text() === '保存并生效')!
      .trigger('click');
    await flushPromises();
    const save = requests.find((request) => request.path.endsWith('/save-composition'))!;
    expect(save.body).toMatchObject({
      newFields: [],
      newChildren: [
        { key: child.id, title: '费用明细', fields: [{ component: 'number', suggestedName: 'shuZi' }] },
      ],
    });
    expect(tree.props('formRelations')[0].fields).toHaveLength(1);
    wrapper.unmount();
  });

  it('rebinds saved components to persisted fields and uses the new metadata version for continued editing', async () => {
    const requests: HttpRequestOptions[] = [];
    const fields: MetadataFieldFixture[] = [];
    const base = publicationFlowHttp(requests, initialTree(), fields);
    let metadataVersion = 2;
    configureModuleContext({
      http: {
        request: (request) => {
          if (request.path.endsWith('/component-catalog'))
            return Promise.resolve({
              components: [...inputComponents],
              canCreateChild: true,
              relationId: 'main',
              metadataVersion,
            }) as never;
          if (request.path.endsWith('/save-composition')) {
            requests.push(request);
            const body = request.body as {
              revision: { uiTreeJson: string };
              newFields: { key: string; title: string; suggestedName: string }[];
            };
            let savedTree = body.revision.uiTreeJson;
            fields.push(
              ...body.newFields.map((input) => {
                const fieldName = input.suggestedName + (fields.length ? '2' : '');
                savedTree = savedTree.replaceAll(`field${input.key}`, fieldName);
                return {
                  id: `saved-${input.key}`,
                  fieldName,
                  title: input.title,
                  fieldOwnership: 'BUSINESS',
                  fieldForm: 'PHYSICAL',
                };
              }),
            );
            metadataVersion += 1;
            return base.request({
              ...request,
              path: '/platform.presentation_publish/revisions/revision-1/publish',
              body: { ...body.revision, uiTreeJson: savedTree },
            });
          }
          return base.request(request);
        },
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    wrapper.findComponent(ManagementTabs).vm.$emit('update:activeKey', 'components');
    await flushPromises();
    const tree = wrapper.findComponent(PageCompositionTree);
    const save = async () => {
      await wrapper
        .findAll('[data-testid="publish-button"]')
        .find((button) => button.text() === '保存并生效')!
        .trigger('click');
      await flushPromises();
    };
    tree.vm.$emit('source-drop', { kind: 'form' }, { kind: 'component', component: 'text' });
    await flushPromises();
    const firstName = tree.props('formFields')[0].fieldName;
    await save();
    expect(tree.props('formFields')[0]).toMatchObject({ id: fields[0].id, fieldName: 'danHangWenBen' });
    expect(tree.props('formFields')[0].fieldName).not.toBe(firstName);
    expect(tree.props('formFields')[0].pending).not.toBe(true);
    tree.vm.$emit('source-drop', { kind: 'form' }, { kind: 'component', component: 'text' });
    await flushPromises();
    await save();
    const saves = requests.filter((request) => request.path.endsWith('/save-composition'));
    expect(saves).toHaveLength(2);
    expect(saves[1].body).toMatchObject({ expectedMetadataVersion: 3 });
    expect((saves[1].body as { newFields: unknown[] }).newFields).toHaveLength(1);
    expect(tree.props('formFields').map((field) => field.fieldName)).toEqual([
      'danHangWenBen',
      'danHangWenBen2',
    ]);
    wrapper.unmount();
  });

  it('closes the merge drawer on discard and ignores a stale confirmation', async () => {
    vi.mocked(confirmAction).mockResolvedValue(true);
    configureModuleContext({
      http: publicationFlowHttp(
        [],
        JSON.stringify({
          template: 'management',
          templateVersion: 4,
          mode: 'LIST_CARD',
          quickSearchFields: [],
          actions: [],
          nodes: [
            { slot: 'list', title: '列表', fields: [] },
            { slot: 'form', title: '表单', fields: ['title'] },
          ],
        }),
      ),
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam', moduleTitle: '考试' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();
    wrapper.findComponent(PageCompositionTree).vm.$emit('node-action', 'split-layout', 'ui:slot:form');
    await flushPromises();
    const detail = wrapper
      .findAllComponents(PageCompositionTree)
      .find((tree) => tree.props('layoutTitle') === '详情')!;
    detail.vm.$emit('node-action', 'remove', 'ui:field:form:field-title');
    await flushPromises();
    detail.vm.$emit('node-action', 'merge-layout', 'ui:slot:form');
    await flushPromises();
    expect(wrapper.find('aside[title="恢复共用布局"]').attributes('open')).toBe('true');
    await wrapper
      .findAll('[data-testid="publish-button"]')
      .find((button) => button.text() === '放弃本次更改')!
      .trigger('click');
    await flushPromises();
    expect(wrapper.findAllComponents(PageCompositionTree)).toHaveLength(1);
    expect(wrapper.find('aside[title="恢复共用布局"]').attributes('open')).toBe('false');
    // The drawer stub retains its slot; a queued confirmation must also be harmless.
    await wrapper
      .findAll('[data-testid="publish-button"]')
      .find((button) => button.text() === '恢复共用')!
      .trigger('click');
    await flushPromises();
    expect(wrapper.findComponent(PageCompositionTree).props('formFields')).toHaveLength(1);
    wrapper.unmount();
  });

  afterEach(() => {
    vi.clearAllMocks();
    vi.unstubAllGlobals();
  });

  it('splits, saves and reloads independent layouts including an empty detail', async () => {
    const requests: HttpRequestOptions[] = [];
    configureModuleContext({
      http: publicationFlowHttp(
        requests,
        JSON.stringify({
          template: 'management',
          templateVersion: 4,
          mode: 'LIST_CARD',
          quickSearchFields: [],
          actions: [],
          nodes: [
            { slot: 'list', title: '列表', fields: ['title'] },
            { slot: 'form', title: '详情 / 表单', fields: ['title'] },
          ],
        }),
      ),
    });
    const mountWorkspace = () =>
      mount(PageCompositionWorkspace, {
        props: { moduleAlias: 'education.exam', moduleTitle: '考试管理' },
        global: { stubs: workspaceStubs() },
      });
    let wrapper = mountWorkspace();
    await flushPromises();
    await flushPromises();
    vi.mocked(confirmAction).mockResolvedValueOnce(false);
    wrapper.findComponent(PageCompositionTree).vm.$emit('node-action', 'split-layout', 'ui:slot:form');
    await flushPromises();
    expect(confirmAction).toHaveBeenCalledWith(
      expect.objectContaining({ title: '分别编排详情和表单' }),
      platformLanguageContext,
    );
    expect(wrapper.findAllComponents(PageCompositionTree)).toHaveLength(1);
    expect(wrapper.findComponent(PageCompositionTree).props('formFields')).toHaveLength(1);
    const confirmation = deferred<boolean>();
    vi.mocked(confirmAction).mockReturnValueOnce(confirmation.promise);
    wrapper.findComponent(PageCompositionTree).vm.$emit('node-action', 'split-layout', 'ui:slot:form');
    await flushPromises();
    expect(wrapper.findAllComponents(PageCompositionTree)).toHaveLength(1);
    confirmation.resolve(true);
    await flushPromises();
    expect(wrapper.findAllComponents(PageCompositionTree)).toHaveLength(2);
    const detail = wrapper
      .findAllComponents(PageCompositionTree)
      .find((tree) => tree.props('layoutTitle') === '详情')!;
    detail.vm.$emit('node-action', 'remove', 'ui:field:form:field-title');
    await flushPromises();
    const form = wrapper
      .findAllComponents(PageCompositionTree)
      .find((tree) => tree.props('layoutTitle') === '表单')!;
    expect(form.props('formFields')).toHaveLength(1);
    expect(detail.props('formFields')).toHaveLength(0);
    await wrapper
      .findAll('[data-testid="publish-button"]')
      .find((button) => button.text().includes('保存并生效'))!
      .trigger('click');
    await flushPromises();
    const saved = requests.find((request) => request.path.endsWith('/revisions/revision-1/publish'))!;
    expect(saved).toBeDefined();
    expect(saved.body).toMatchObject({ templateVersion: 5 });
    const tree = JSON.parse((saved.body as { uiTreeJson: string }).uiTreeJson);
    expect(tree.nodes.find((node: { slot: string }) => node.slot === 'detail').fields).toEqual([]);
    expect(tree.nodes.find((node: { slot: string }) => node.slot === 'form').fields).toEqual(['title']);
    wrapper.unmount();
    wrapper = mountWorkspace();
    await flushPromises();
    await flushPromises();
    expect(
      wrapper
        .findAllComponents(PageCompositionTree)
        .find((tree) => tree.props('layoutTitle') === '详情')!
        .props('formFields'),
    ).toEqual([]);
    expect(
      wrapper
        .findAllComponents(PageCompositionTree)
        .find((tree) => tree.props('layoutTitle') === '表单')!
        .props('formFields'),
    ).toHaveLength(1);
    wrapper
      .findAllComponents(PageCompositionTree)
      .find((tree) => tree.props('layoutTitle') === '表单')!
      .vm.$emit('node-action', 'merge-layout', 'ui:slot:form');
    await flushPromises();
    await wrapper
      .findAll('[data-testid="publish-button"]')
      .find((button) => button.text() === '恢复共用')!
      .trigger('click');
    await flushPromises();
    expect(wrapper.findAllComponents(PageCompositionTree)).toHaveLength(1);
    expect(wrapper.findComponent(PageCompositionTree).props('formFields')).toHaveLength(1);
    wrapper.unmount();
  });

  it.each(['TREE_CARD', 'MICRO_LIST_CARD'])(
    'persists %s skeleton bindings and deduplicated query fields without changing the form',
    async (mode) => {
      const requests: HttpRequestOptions[] = [];
      const delegate = publicationFlowHttp(requests);
      configureModuleContext({
        http: {
          request: <T>(options: HttpRequestOptions) =>
            options.path.endsWith('/overview-mode')
              ? Promise.resolve({ ...compositionProfile(), overviewMode: mode } as T)
              : delegate.request<T>(options),
        },
      });
      const wrapper = mount(PageCompositionWorkspace, {
        props: { moduleAlias: 'education.exam', moduleTitle: '考试管理' },
        global: { stubs: workspaceStubs() },
      });
      await flushPromises();
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      const before = tree.props('formFields');
      tree.vm.$emit('source-drop', { kind: 'explorer-title' }, metadataDrop());
      tree.vm.$emit('source-drop', { kind: 'explorer-secondary' }, metadataDrop());
      tree.vm.$emit('source-drop', { kind: 'quick-search' }, metadataDrop());
      tree.vm.$emit('source-drop', { kind: 'quick-search' }, metadataDrop());
      await flushPromises();
      expect(tree.props('quickSearchFields')).toEqual([{ fieldName: 'title', title: '考试名称' }]);
      expect(tree.props('formFields')).toEqual(before);
      await wrapper
        .findAll('[data-testid="publish-button"]')
        .find((button) => button.text().includes('保存并生效'))!
        .trigger('click');
      await flushPromises();
      const saved = requests.find((request) => request.path.endsWith('/revisions/revision-1/publish'))!;
      const json = JSON.parse((saved.body as { uiTreeJson: string }).uiTreeJson);
      expect(json.mode).toBe(mode);
      expect(json.quickSearchFields).toEqual(['title']);
      expect(json.nodes.find((node: { slot: string }) => node.slot === 'explorer')).toMatchObject({
        titleField: 'title',
        secondaryField: 'title',
      });
      expect(json.nodes.some((node: { slot: string }) => node.slot === 'list')).toBe(false);
      tree.vm.$emit('node-action', 'remove', 'ui:binding:quick-search:title');
      await flushPromises();
      expect(tree.props('quickSearchFields')).toEqual([]);
      wrapper.unmount();
    },
  );

  it('loads ONE reference directories recursively and restores a read-only path from the saved draft', async () => {
    const requests: HttpRequestOptions[] = [];
    const delegate = publicationFlowHttp(
      requests,
      JSON.stringify({
        template: 'management',
        templateVersion: 1,
        nodes: [
          { slot: 'list', fields: ['supplierId.organizationId.title'] },
          { slot: 'form', fields: ['supplierId.organizationId.title'] },
        ],
      }),
      [
        {
          id: 'supplierId',
          fieldName: 'supplierId',
          title: '供应商',
          fieldOwnership: 'BUSINESS',
          fieldForm: 'PHYSICAL',
        },
      ],
    );
    configureModuleContext({
      http: {
        request: <T>(options: HttpRequestOptions) => {
          if (options.path === '/platform.module/education.exam/page-reference-fields')
            return Promise.resolve({
              moduleAlias: 'education.exam',
              path: '',
              fields: [
                {
                  id: 'supplierId',
                  name: 'supplierId',
                  label: '供应商',
                  referenceModuleAlias: 'education.supplier',
                  referenceCardinality: 'ONE',
                  expandable: true,
                },
              ],
            } as T);
          if (options.path.endsWith('page-reference-fields?path=supplierId'))
            return Promise.resolve({
              moduleAlias: 'education.exam',
              path: 'supplierId',
              fields: [
                {
                  id: 'supplierId.organizationId',
                  name: 'supplierId.organizationId',
                  label: '所属组织',
                  referenceModuleAlias: 'iam.organization',
                  referenceCardinality: 'ONE',
                  expandable: true,
                  readOnly: true,
                },
              ],
            } as T);
          if (options.path.endsWith('page-reference-fields?path=supplierId.organizationId'))
            return Promise.resolve({
              moduleAlias: 'education.exam',
              path: 'supplierId.organizationId',
              fields: [
                {
                  id: 'supplierId.organizationId.title',
                  name: 'supplierId.organizationId.title',
                  label: '组织名称',
                  readOnly: true,
                  systemManaged: true,
                },
              ],
            } as T);
          return delegate.request<T>(options);
        },
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      await flushPromises();
      const palette = wrapper
        .findAllComponents({ name: 'UiTree' })
        .find((candidate) => typeof candidate.props('loadChildren') === 'function')!;
      const root = palette.props('nodes')[0];
      const supplier = root.children.find(
        (node: { key: string }) => node.key === 'metadata:field:supplierId',
      );
      const request = {
        reason: 'expand' as const,
        cursor: undefined,
        requestId: 'test',
        signal: new AbortController().signal,
        node: supplier,
      };
      const first = await palette.props('loadChildren')(supplier, request);
      expect(first.nodes).toMatchObject([{ key: 'metadata:field:supplierId.organizationId', isLeaf: false }]);
      const second = await palette.props('loadChildren')(first.nodes[0], {
        ...request,
        node: first.nodes[0],
      });
      expect(second.nodes).toEqual([]);
      const reloadKey = palette.props('reloadKey');
      await wrapper.get('[aria-label="显示系统字段"]').trigger('click');
      await flushPromises();
      expect(palette.props('reloadKey')).toBe(reloadKey + 1);
      const withSystemFields = await palette.props('loadChildren')(first.nodes[0], {
        ...request,
        node: first.nodes[0],
      });
      expect(withSystemFields.nodes).toMatchObject([
        { key: 'metadata:field:supplierId.organizationId.title', secondary: expect.stringContaining('只读') },
      ]);
      const tree = wrapper.findComponent(PageCompositionTree);
      expect(tree.props('listFields')).toMatchObject([
        {
          fieldName: 'supplierId.organizationId.title',
          platformReadOnly: true,
        },
      ]);
      expect(tree.props('listFields')[0].properties?.readOnly).toBeUndefined();
      expect(tree.props('formFields')).toMatchObject([
        {
          fieldName: 'supplierId.organizationId.title',
          platformReadOnly: true,
          properties: { readOnly: true },
        },
      ]);
      await wrapper
        .findAll('[data-testid="publish-button"]')
        .find((button) => button.text() === '保存并生效')!
        .trigger('click');
      await flushPromises();
      const saved = requests.find((entry) => entry.path.endsWith('/revisions/revision-1/publish'))!;
      expect(JSON.parse((saved.body as { uiTreeJson: string }).uiTreeJson).nodes[0].fields).toEqual([
        'supplierId.organizationId.title',
      ]);
    } finally {
      wrapper.unmount();
    }
  });

  it('configures list query summaries from the catalog and persists their stable keys', async () => {
    const requests: HttpRequestOptions[] = [];
    const delegate = publicationFlowHttp(requests);
    configureModuleContext({
      http: {
        request: <T>(options: HttpRequestOptions) => {
          if (options.path === '/platform.module/education.exam/page-query-summary-catalog')
            return Promise.resolve({
              moduleAlias: 'education.exam',
              fields: [{ fieldName: 'purchaseAmount', title: '采购金额' }],
              contributors: [{ contributorKey: 'supplier-count', title: '供应商数' }],
              groupFields: [{ fieldName: 'supplierId', title: '供应商', kind: 'REFERENCE' }],
            } as T);
          return delegate.request<T>(options);
        },
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('node-action', 'configure', 'ui:template:list:query-summaries');
      await flushPromises();
      expect(wrapper.text()).toContain('当前筛选的完整结果');
      wrapper.findComponent({ name: 'PageQuerySummaryEditor' }).vm.$emit('add', 'SUM');
      await flushPromises();
      let editor = wrapper.findComponent({ name: 'PageQuerySummaryEditor' });
      editor.vm.$emit('update', 0, { source: 'MATCHED_COUNT' });
      await flushPromises();
      expect(editor.props('summaries')).toMatchObject([{ key: 'summary_1', source: 'MATCHED_COUNT' }]);
      expect(editor.props('summaries')[0].fieldName).toBeUndefined();
      editor.vm.$emit('update', 0, { source: 'SUM' });
      await flushPromises();
      expect(editor.props('summaries')).toMatchObject([{ key: 'summary_1', source: 'SUM' }]);
      expect(editor.props('summaries')[0].fieldName).toBeUndefined();
      editor.vm.$emit('update', 0, { fieldName: 'purchaseAmount' });
      editor.vm.$emit('update', 0, { label: '' });
      await flushPromises();
      expect(editor.props('summaries')).toMatchObject([{ key: 'summary_1', label: '', source: 'SUM' }]);
      expect(
        wrapper
          .findAll('[data-testid="publish-button"]')
          .find((button) => button.text() === '保存并生效')!
          .attributes('disabled'),
      ).toBeDefined();
      editor.vm.$emit('update', 0, { label: '采购金额合计' });
      await flushPromises();
      await wrapper
        .findAll('[data-testid="publish-button"]')
        .find((button) => button.text() === '保存并生效')!
        .trigger('click');
      await flushPromises();
      const saved = requests.find((request) => request.path.endsWith('/revisions/revision-1/publish'))!;
      expect(JSON.parse((saved.body as { uiTreeJson: string }).uiTreeJson).querySummaries).toEqual([
        { key: 'summary_1', label: '采购金额合计', source: 'SUM', fieldName: 'purchaseAmount' },
      ]);
      editor.vm.$emit('add', 'MATCHED_COUNT');
      await flushPromises();
      tree.vm.$emit('select', 'ui:summary:summary_2');
      await flushPromises();
      expect(editor.props('selectedKey')).toBe('summary_2');
      editor.vm.$emit('update', 1, { source: 'GROUPED' });
      await flushPromises();
      expect(editor.props('summaries')[1]).toMatchObject({
        source: 'GROUPED',
        label: '按字段分组统计',
      });
      expect(editor.props('summaries')[1].groupByField).toBeUndefined();
      editor.vm.$emit('update', 1, { groupByField: 'supplierId' });
      editor.vm.$emit('update', 1, { fieldName: 'purchaseAmount' });
      await flushPromises();
      expect(editor.props('summaries')[1]).toMatchObject({
        source: 'GROUPED',
        groupByField: 'supplierId',
        label: '按供应商分组采购金额合计',
      });
      editor.vm.$emit('update', 1, { label: '测试 1' });
      editor.vm.$emit('update', 1, { fieldName: undefined });
      await flushPromises();
      expect(editor.props('summaries')[1]).toMatchObject({ label: '测试 1' });
      editor.vm.$emit('update', 1, { label: '按供应商分组统计' });
      editor.vm.$emit('update', 1, { fieldName: 'purchaseAmount' });
      await flushPromises();
      expect(editor.props('summaries')[1].label).toBe('按供应商分组统计');
      tree.vm.$emit('reorder-query-summary', 'summary_2', 0);
      await flushPromises();
      expect(editor.props('summaries').map((summary: { key: string }) => summary.key)).toEqual([
        'summary_2',
        'summary_1',
      ]);
      await wrapper
        .findAll('[data-testid="publish-button"]')
        .find((button) => button.text() === '保存并生效')!
        .trigger('click');
      await flushPromises();
      const reordered = requests.filter((request) => request.path.endsWith('/publish')).at(-1)!;
      expect(
        JSON.parse((reordered.body as { uiTreeJson: string }).uiTreeJson).querySummaries.map(
          (summary: { key: string }) => summary.key,
        ),
      ).toEqual(['summary_2', 'summary_1']);
      tree.vm.$emit('node-action', 'configure', 'ui:template:list:query-summaries');
      await flushPromises();
      editor = wrapper.findComponent({ name: 'PageQuerySummaryEditor' });
      const focusRequest = editor.props('focusRequest');
      editor.vm.$emit('move', 1, -1);
      await flushPromises();
      expect(editor.props('summaries')[0].key).toBe('summary_1');
      expect(editor.props('selectedKey')).toBe('summary_1');
      expect(editor.props('focusRequest')).toBeGreaterThan(focusRequest);
      editor.vm.$emit('remove', 0);
      await flushPromises();
      expect(editor.props('selectedKey')).toBeUndefined();
    } finally {
      wrapper.unmount();
    }
  });

  it('keeps summaries visible as a repairable warning outside LIST_CARD', async () => {
    configureModuleContext({
      http: publicationFlowHttp(
        [],
        JSON.stringify({
          template: 'management',
          templateVersion: 4,
          mode: 'TREE_CARD',
          querySummaries: [{ key: 'count', label: '记录数', source: 'MATCHED_COUNT' }],
          nodes: [],
        }),
      ),
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      await flushPromises();
      expect(wrapper.text()).toContain('汇总统计仅支持列表卡片布局');
      await wrapper
        .findAll('button')
        .find((button) => button.text() === '切回列表卡片')!
        .trigger('click');
      await flushPromises();
      expect(wrapper.text()).not.toContain('汇总统计仅支持列表卡片布局');
      expect(wrapper.findComponent(PageCompositionTree).props('summariesSupported')).toBe(true);
    } finally {
      wrapper.unmount();
    }
  });

  it('saves and publishes a count-only summary while its catalog is loading', async () => {
    const requests: HttpRequestOptions[] = [];
    const catalog = deferred<unknown>();
    const delegate = publicationFlowHttp(
      requests,
      JSON.stringify({
        template: 'management',
        templateVersion: 1,
        mode: 'LIST_CARD',
        querySummaries: [{ key: 'count', label: '记录数', source: 'MATCHED_COUNT' }],
        nodes: [],
      }),
    );
    configureModuleContext({
      http: {
        request: <T>(options: HttpRequestOptions) =>
          options.path === '/platform.module/education.exam/page-query-summary-catalog'
            ? (catalog.promise as Promise<T>)
            : delegate.request<T>(options),
      },
    });
    vi.mocked(confirmAction).mockResolvedValue(true);
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('node-action', 'configure', 'ui:template:list:query-summaries');
      await flushPromises();
      expect(wrapper.findComponent({ name: 'PageQuerySummaryEditor' }).props('loading')).toBe(true);
      const button = (title: string) =>
        wrapper.findAll('[data-testid="publish-button"]').find((item) => item.text() === title)!;
      expect(button('保存并生效').attributes('disabled')).toBeUndefined();
      await button('保存并生效').trigger('click');
      await vi.waitFor(() =>
        expect(requests.some((request) => request.path.endsWith('/revisions/revision-1/publish'))).toBe(true),
      );
      await vi.waitFor(() =>
        expect(
          requests.some(
            (request) => request.path === '/platform.presentation_publish/revisions/revision-1/publish',
          ),
        ).toBe(true),
      );
    } finally {
      wrapper.unmount();
    }
  });

  it('keeps count-only editing, saving and publishing available after catalog failure', async () => {
    const requests: HttpRequestOptions[] = [];
    const delegate = publicationFlowHttp(
      requests,
      JSON.stringify({
        template: 'management',
        templateVersion: 1,
        mode: 'LIST_CARD',
        querySummaries: [{ key: 'count', label: '记录数', source: 'MATCHED_COUNT' }],
        nodes: [],
      }),
    );
    configureModuleContext({
      http: {
        request: <T>(options: HttpRequestOptions) =>
          options.path === '/platform.module/education.exam/page-query-summary-catalog'
            ? Promise.reject(new Error('目录不可用'))
            : delegate.request<T>(options),
      },
    });
    vi.mocked(confirmAction).mockResolvedValue(true);
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('node-action', 'configure', 'ui:template:list:query-summaries');
      await flushPromises();
      const editor = wrapper.findComponent({ name: 'PageQuerySummaryEditor' });
      expect(editor.props('error')).toBe('目录不可用');
      editor.vm.$emit('update', 0, { label: '筛选记录数' });
      await flushPromises();
      expect(editor.props('summaries')).toMatchObject([{ label: '筛选记录数', source: 'MATCHED_COUNT' }]);
      const button = (title: string) =>
        wrapper.findAll('[data-testid="publish-button"]').find((item) => item.text() === title)!;
      expect(button('保存并生效').attributes('disabled')).toBeUndefined();
      await button('保存并生效').trigger('click');
      await vi.waitFor(() =>
        expect(requests.some((request) => request.path.endsWith('/revisions/revision-1/publish'))).toBe(true),
      );
      await vi.waitFor(() =>
        expect(
          requests.some(
            (request) => request.path === '/platform.presentation_publish/revisions/revision-1/publish',
          ),
        ).toBe(true),
      );
    } finally {
      wrapper.unmount();
    }
  });

  it('keeps SUM summaries blocked when their catalog cannot load', async () => {
    const requests: HttpRequestOptions[] = [];
    const delegate = publicationFlowHttp(
      requests,
      JSON.stringify({
        template: 'management',
        templateVersion: 1,
        mode: 'LIST_CARD',
        querySummaries: [{ key: 'sum', label: '金额', source: 'SUM', fieldName: 'amount' }],
        nodes: [],
      }),
    );
    configureModuleContext({
      http: {
        request: <T>(options: HttpRequestOptions) =>
          options.path === '/platform.module/education.exam/page-query-summary-catalog'
            ? Promise.reject(new Error('目录不可用'))
            : delegate.request<T>(options),
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      await flushPromises();
      const button = (title: string) =>
        wrapper.findAll('[data-testid="publish-button"]').find((item) => item.text() === title)!;
      expect(button('保存并生效').attributes('disabled')).toBeDefined();
      await button('保存并生效').trigger('click');
      await button('保存并生效').trigger('click');
      await flushPromises();
      expect(
        requests.some(
          (request) =>
            request.path.endsWith('/revisions/revision-1/publish') ||
            request.path === '/platform.presentation_publish/revisions/revision-1/publish',
        ),
      ).toBe(false);
    } finally {
      wrapper.unmount();
    }
  });

  it('discards a delayed prior-module summary catalog and loads the new module catalog', async () => {
    let resolveFirstCatalog!: (value: unknown) => void;
    const firstCatalog = new Promise((resolve) => {
      resolveFirstCatalog = resolve;
    });
    const draft = JSON.stringify({
      template: 'management',
      templateVersion: 4,
      mode: 'LIST_CARD',
      querySummaries: [{ key: 'sum', label: '金额', source: 'SUM', fieldName: 'amount' }],
      nodes: [],
    });
    const delegate = publicationFlowHttp([], draft);
    configureModuleContext({
      http: {
        request: <T>(options: HttpRequestOptions) => {
          if (options.path === '/platform.module/education.exam/page-query-summary-catalog')
            return firstCatalog as Promise<T>;
          if (options.path === '/platform.module/education.other/page-query-summary-catalog')
            return Promise.resolve({
              moduleAlias: 'education.other',
              fields: [{ fieldName: 'amount', title: '新模块金额' }],
            } as T);
          return delegate.request<T>({
            ...options,
            path: options.path.replaceAll('education.other', 'education.exam'),
          });
        },
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      await wrapper.setProps({ moduleAlias: 'education.other' });
      await flushPromises();
      resolveFirstCatalog({
        moduleAlias: 'education.exam',
        fields: [{ fieldName: 'amount', title: '旧模块金额' }],
      });
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('node-action', 'configure', 'ui:template:list:query-summaries');
      await flushPromises();
      expect(wrapper.findComponent({ name: 'PageQuerySummaryEditor' }).props('catalog')).toMatchObject({
        moduleAlias: 'education.other',
        fields: [{ title: '新模块金额' }],
      });
    } finally {
      wrapper.unmount();
    }
  });

  it('does not treat a follow-up revision number as unapplied changes', async () => {
    const requests: HttpRequestOptions[] = [];
    const delegate = publicationFlowHttp(requests);
    configureModuleContext({
      http: {
        request: <T>(options: HttpRequestOptions) => {
          if (options.path.endsWith('/revisions/query')) {
            const published = JSON.stringify(options.body).includes('published');
            return Promise.resolve(
              page([
                {
                  id: published ? 'published' : 'revision-2',
                  revisionNo: published ? 1 : 2,
                  templateAlias: 'management',
                  templateVersion: 1,
                  version: 0,
                  status: published ? 'published' : 'draft',
                  uiTreeJson: initialTree(),
                },
              ]),
            ) as Promise<T>;
          }
          return delegate.request<T>(options);
        },
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      expect(wrapper.text()).toContain('已生效');
      expect(wrapper.text()).not.toContain('草稿 v');
      const save = () => wrapper.findAll('button').find((button) => button.text() === '保存并生效')!;
      expect(save().attributes('disabled')).toBeDefined();
      wrapper.findComponent(PageCompositionTree).vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
      await flushPromises();
      expect(wrapper.text()).toContain('有未保存修改');
      expect(save().attributes('disabled')).toBeUndefined();
      expect(requests.some((request) => request.path.endsWith('/publish'))).toBe(false);
    } finally {
      wrapper.unmount();
    }
  });

  it('submits the complete tree once without confirmation and prepares the next working copy', async () => {
    const requests: HttpRequestOptions[] = [];
    const http = publicationFlowHttp(requests);
    configureModuleContext({ http });
    vi.mocked(confirmAction).mockResolvedValue(true);

    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam', moduleTitle: '考试管理' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    const publishButton = wrapper
      .findAll('[data-testid="publish-button"]')
      .find((button) => button.text().includes('保存并生效'));
    expect(publishButton?.exists()).toBe(true);

    await publishButton?.trigger('click');
    await vi.waitFor(() => {
      expect(
        requests.some(
          (request) => request.path === '/platform.presentation-variant/variant-1/revisions/insert',
        ),
      ).toBe(true);
    });

    const flow = requests.filter((request) =>
      [
        '/platform.presentation_publish/revisions/revision-1/publish',
        '/platform.presentation-variant/variant-1/revisions/insert',
      ].includes(request.path),
    );
    expect(flow.map((request) => request.path)).toEqual([
      '/platform.presentation_publish/revisions/revision-1/publish',
      '/platform.presentation-variant/variant-1/revisions/insert',
    ]);

    const saveRequest = flow[0];
    const followUpRequest = flow[1];
    expect(saveRequest.method).toBe('POST');
    expect(followUpRequest.method).toBe('POST');
    expect((saveRequest.body as { uiTreeJson: string }).uiTreeJson).toBe(
      (followUpRequest.body as { uiTreeJson: string }).uiTreeJson,
    );
    expect((followUpRequest.body as { status: string }).status).toBe('draft');
    expect(vi.mocked(confirmAction)).not.toHaveBeenCalled();
  });

  it.each([true, false])(
    'keeps the acknowledged publication state when reloading fails (next draft created: %s)',
    async (createNext) => {
      const requests: HttpRequestOptions[] = [];
      const http = publicationFlowHttp(requests);
      const original = http.request;
      let published = false;
      vi.spyOn(http, 'request').mockImplementation((request) => {
        if (published && request.path.endsWith('/pages/query')) return Promise.reject(new Error('刷新失败'));
        if (published && request.path.endsWith('/revisions/insert') && !createNext)
          return Promise.reject(new Error('创建草稿失败'));
        if (published && request.path.endsWith('/revisions/query'))
          return Promise.resolve(page([{ id: 'revision-1', revisionNo: 1, status: 'published' }])) as never;
        if (request.path.endsWith('/publish')) published = true;
        if (request.path.endsWith('/revision-2/publish')) {
          requests.push(request);
          return Promise.resolve({ ...(request.body as object), id: 'revision-2' }) as never;
        }
        return original(request);
      });
      configureModuleContext({ http });
      vi.mocked(confirmAction).mockResolvedValue(true);
      const wrapper = mount(PageCompositionWorkspace, {
        props: { moduleAlias: 'education.exam' },
        global: { stubs: workspaceStubs() },
      });
      try {
        await flushPromises();
        const button = (name: string) => wrapper.findAll('button').find((item) => item.text() === name);
        await button('保存并生效')!.trigger('click');
        await flushPromises();
        expect(wrapper.text()).toContain('已生效');
        expect(wrapper.text()).not.toContain('草稿 v1');
        if (createNext) {
          expect(wrapper.text()).not.toContain('草稿 v2');
          wrapper
            .findComponent(PageCompositionTree)
            .vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
          await flushPromises();
          await button('保存并生效')!.trigger('click');
          await flushPromises();
          expect(requests.some((request) => request.path.endsWith('/revision-2/publish'))).toBe(true);
        } else {
          expect(button('保存并生效')).toBeUndefined();
          expect(button('继续编辑')).toBeDefined();
        }
      } finally {
        wrapper.unmount();
      }
    },
  );

  it.each(['保存并生效'])(
    'preserves local edits after a conflict from %s and explicitly reloads the latest snapshot',
    async (action) => {
      const requests: HttpRequestOptions[] = [];
      const http = publicationFlowHttp(requests);
      const original = http.request;
      let failReload = false;
      vi.spyOn(http, 'request').mockImplementation((request) => {
        if (request.path.endsWith('/revision-1/publish')) {
          requests.push(request);
          return Promise.reject(
            new AppError('数据已被更新，请刷新后重试', { code: 'CONFLICT_VERSION', status: 409 }),
          );
        }
        if (failReload && request.path.endsWith('/pages/query')) return Promise.reject(new Error('读取失败'));
        return original(request);
      });
      configureModuleContext({ http });
      vi.mocked(confirmAction).mockResolvedValue(true);
      const wrapper = mount(PageCompositionWorkspace, {
        props: { moduleAlias: 'education.exam' },
        global: { stubs: workspaceStubs() },
      });
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      const button = (name: string) => wrapper.findAll('button').find((item) => item.text() === name)!;
      tree.vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
      await flushPromises();
      await button(action).trigger('click');
      await flushPromises();
      expect(wrapper.get('[role="alert"]').text()).toContain('本地修改已保留');
      expect(tree.props('listFields')).toHaveLength(1);
      expect(canDiscardChanges(wrapper)).toBe(true);
      expect(button('保存并生效').attributes('disabled')).toBeDefined();
      expect(requests.filter((request) => request.path.endsWith('/publish'))).toHaveLength(1);
      expect(requests.filter((request) => request.path.endsWith('/revision-1/publish'))).toHaveLength(1);

      vi.mocked(confirmAction).mockResolvedValue(false);
      await button('加载最新配置').trigger('click');
      await flushPromises();
      expect(tree.props('listFields')).toHaveLength(1);
      failReload = true;
      vi.mocked(confirmAction).mockResolvedValue(true);
      await button('加载最新配置').trigger('click');
      await flushPromises();
      expect(tree.props('listFields')).toHaveLength(1);
      expect(wrapper.get('[role="alert"]').text()).toContain('本地修改已保留');
      failReload = false;
      await button('加载最新配置').trigger('click');
      await flushPromises();
      expect(wrapper.findComponent(PageCompositionTree).props('listFields')).toEqual([]);
      expect(wrapper.find('[role="alert"]').exists()).toBe(false);
      expect(canDiscardChanges(wrapper)).toBe(false);
      expect(button('保存并生效').attributes('disabled')).toBeUndefined();
      wrapper.unmount();
    },
  );

  it('discards local edits only after confirmation and preserves them when cancelled', async () => {
    configureModuleContext({ http: publicationFlowHttp([]) });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    const tree = wrapper.findComponent(PageCompositionTree);
    tree.vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
    await flushPromises();
    const discard = () => wrapper.findAll('button').find((item) => item.text() === '放弃本次更改')!;
    vi.mocked(confirmAction).mockResolvedValue(false);
    await discard().trigger('click');
    await flushPromises();
    expect(tree.props('listFields')).toHaveLength(1);
    expect(canDiscardChanges(wrapper)).toBe(true);
    vi.mocked(confirmAction).mockResolvedValue(true);
    await discard().trigger('click');
    await flushPromises();
    expect(tree.props('listFields')).toEqual([]);
    expect(canDiscardChanges(wrapper)).toBe(false);
    wrapper.unmount();
  });

  it.each(['success', 'conflict'] as const)(
    'ignores a late save %s after switching modules',
    async (outcome) => {
      const requests: HttpRequestOptions[] = [];
      const http = publicationFlowHttp(requests);
      const original = http.request;
      const pending = deferred<unknown>();
      let saveBody: unknown;
      vi.spyOn(http, 'request').mockImplementation((request) => {
        if (request.path.endsWith('/revision-1/publish')) {
          saveBody = request.body;
          return pending.promise.then((result) => {
            if (result instanceof Error) throw result;
            return result;
          }) as never;
        }
        return original({ ...request, path: request.path.replace('education.next', 'education.exam') });
      });
      configureModuleContext({ http });
      const wrapper = mount(PageCompositionWorkspace, {
        props: { moduleAlias: 'education.exam' },
        global: { stubs: workspaceStubs() },
      });
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
      await flushPromises();
      await wrapper
        .findAll('button')
        .find((item) => item.text() === '保存并生效')!
        .trigger('click');
      await flushPromises();
      expect(saveBody).toBeDefined();
      await wrapper.setProps({ moduleAlias: 'education.next' });
      await flushPromises();
      pending.resolve(
        outcome === 'conflict'
          ? new AppError('旧模块冲突', { code: 'CONFLICT_VERSION', status: 409 })
          : { ...(saveBody as object), id: 'old-revision', version: 2 },
      );
      await flushPromises();
      expect(wrapper.findComponent(PageCompositionTree).props('listFields')).toEqual([]);
      expect(wrapper.find('[role="alert"]').exists()).toBe(false);
      expect(canDiscardChanges(wrapper)).toBe(false);
      expect(
        wrapper
          .findAll('button')
          .find((item) => item.text() === '保存并生效')!
          .attributes('disabled'),
      ).toBeUndefined();
      wrapper.unmount();
    },
  );

  it('ignores an older module load after the workspace switches modules', async () => {
    const requests: HttpRequestOptions[] = [];
    const oldRelations = deferred<unknown>();
    configureModuleContext({
      http: {
        request: <T>(options: HttpRequestOptions) => {
          requests.push(options);
          if (options.path === '/platform.module/platform.module/context')
            return Promise.resolve({ moduleAlias: 'platform.module', capabilities: [], actions: [] } as T);
          if (options.path.endsWith('/overview-mode')) return Promise.resolve(compositionProfile() as T);
          if (options.path.endsWith('/page-reference-fields'))
            return Promise.resolve({ moduleAlias: 'education.new', path: '', fields: [] } as T);
          if (options.path === '/platform.module/education.old/metadata-relations/query')
            return oldRelations.promise as Promise<T>;
          if (options.path === '/platform.module/education.new/metadata-relations/query')
            return Promise.resolve(
              page([
                {
                  id: 'relation-new',
                  metadataId: 'metadata-new',
                  relationAlias: '新主实体',
                  relationRole: 'main',
                },
              ]) as T,
            );
          if (options.path === '/platform.metadata/metadata-new/fields/query')
            return Promise.resolve(page([{ id: 'field-new', fieldName: 'title', title: '新字段' }]) as T);
          if (options.path === '/platform.module/education.new/pages/query')
            return Promise.resolve(page([]) as T);
          throw new Error(`Unexpected request: ${options.method ?? 'GET'} ${options.path}`);
        },
      },
    });

    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.old' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await wrapper.setProps({ moduleAlias: 'education.new' });
    await flushPromises();
    oldRelations.resolve(
      page([
        { id: 'relation-old', metadataId: 'metadata-old', relationAlias: '旧主实体', relationRole: 'main' },
      ]),
    );
    await flushPromises();

    expect(requests.some((request) => request.path === '/platform.module/education.old/pages/query')).toBe(
      false,
    );
    expect(requests.some((request) => request.path === '/platform.module/education.new/pages/query')).toBe(
      true,
    );
    expect(wrapper.text()).toContain('新主实体');
    expect(wrapper.text()).not.toContain('旧主实体');
  });

  it('shows known child metadata as a detail association source', async () => {
    configureModuleContext({ http: publicationFlowHttp([]) });

    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    expect(wrapper.text()).toContain('参考学生');
    expect(wrapper.text()).toContain('子表');
    expect(wrapper.text()).toContain('学生姓名');
  });

  it('toggles system sources without exposing reserved fields or changing the page draft', async () => {
    const requests: HttpRequestOptions[] = [];
    const http = publicationFlowHttp(requests, initialTree(), [
      {
        id: 'field-audit',
        fieldOwnership: 'STANDARD',
        fieldName: 'createdBy',
        title: '创建人',
        systemManaged: true,
      },
      {
        id: 'field-permission',
        fieldOwnership: 'STANDARD',
        fieldName: 'authUserId',
        title: '权限归属',
        systemManaged: true,
      },
      {
        id: 'field-id',
        fieldName: 'id',
        title: 'ID',
        fieldOwnership: 'STANDARD',
        systemManaged: true,
      },
      {
        id: 'field-tenant',
        fieldName: 'tenantId',
        title: '租户',
        fieldOwnership: 'STANDARD',
        systemManaged: true,
      },
      {
        id: 'field-enabled',
        fieldName: 'enabled',
        title: '启用',
        fieldOwnership: 'STANDARD',
        systemManaged: true,
      },
      {
        id: 'field-title',
        fieldName: 'title',
        title: '考试名称',
        fieldOwnership: 'BUSINESS',
        fieldForm: 'PHYSICAL',
      },
    ]);
    const originalRequest = http.request;
    http.request = (options) =>
      options.path === '/platform.metadata/metadata-participant/fields/query'
        ? (Promise.resolve(
            page([
              { id: 'child-sort', fieldName: 'sortOrder', title: '子表排序', systemManaged: true },
              { id: 'child-name', fieldName: 'name', title: '学生姓名' },
            ]),
          ) as never)
        : originalRequest(options);
    configureModuleContext({ http });

    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    const pageTree = wrapper.findComponent(PageCompositionTree);
    const draftBefore = JSON.stringify(pageTree.props());
    const metadataTree = wrapper.findComponent({ name: 'UiTree' });
    expect(
      treeNode(metadataTree.props('nodes'), 'metadata:relation-field:relation-participant:child-sort'),
    ).toBeUndefined();
    expect(treeNode(metadataTree.props('nodes'), 'metadata:field:field-enabled')).toBeUndefined();
    const toggle = wrapper.get('[aria-label="显示系统字段"]');
    await toggle.trigger('click');
    const nodes = metadataTree.props('nodes');
    expect(treeNode(nodes, 'metadata:relation-field:relation-participant:child-sort')).toBeDefined();
    expect(treeNode(nodes, 'metadata:field:field-audit')?.secondary).toContain('只读 · 模块引用');
    expect(treeNode(nodes, 'metadata:field:field-permission')).toBeUndefined();
    expect(treeNode(nodes, 'metadata:field:field-id')).toBeUndefined();
    expect(treeNode(nodes, 'metadata:field:field-tenant')).toBeUndefined();
    expect(treeNode(nodes, 'metadata:field:field-enabled')).toBeDefined();
    expect(treeNode(nodes, 'metadata:field:field-title')).toBeDefined();
    await wrapper.get('[aria-label="隐藏系统字段"]').trigger('click');
    expect(treeNode(metadataTree.props('nodes'), 'metadata:field:field-enabled')).toBeUndefined();
    expect(treeNode(metadataTree.props('nodes'), 'metadata:field:field-title')).toBeDefined();
    expect(
      treeNode(metadataTree.props('nodes'), 'metadata:relation-field:relation-participant:child-sort'),
    ).toBeUndefined();
    expect(
      treeNode(metadataTree.props('nodes'), 'metadata:relation-field:relation-participant:child-name'),
    ).toBeDefined();
    expect(JSON.stringify(pageTree.props())).toBe(draftBefore);
    expect(requests.some((request) => /\/(update|publish|insert)(\/|$)/.test(request.path))).toBe(false);
  });

  it('accepts a metadata field through the dedicated composer-tree drop contract', async () => {
    configureModuleContext({ http: publicationFlowHttp([]) });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    const metadataTree = wrapper.findComponent({ name: 'UiTree' });
    const pageTree = wrapper.findComponent(PageCompositionTree);
    const metadataField = treeNode(metadataTree.props('nodes'), 'metadata:field:field-title');
    expect(metadataField).toBeDefined();
    expect(metadataTree.props('dragOperations')).toEqual(['copy']);

    pageTree.vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
    await flushPromises();

    expect(pageTree.props('listFields')).toMatchObject([{ id: 'field-title', title: '考试名称' }]);
  });

  it.each(['list', 'form', 'group'] as const)(
    'inserts and reorders metadata fields at the indicated %s position',
    async (kind) => {
      configureModuleContext({
        http: publicationFlowHttp(
          [],
          JSON.stringify({
            template: 'management',
            templateVersion: 1,
            nodes: [
              {
                slot: kind === 'list' ? 'list' : 'form',
                fields: kind === 'group' ? [] : ['other'],
                ...(kind === 'group'
                  ? { groups: [{ group: 'target', title: '目标分组', fields: ['other'] }] }
                  : {}),
              },
            ],
          }),
          [
            {
              id: 'field-title',
              fieldName: 'title',
              title: '考试名称',
              fieldOwnership: 'BUSINESS',
              fieldForm: 'PHYSICAL',
            },
            {
              id: 'field-other',
              fieldName: 'other',
              title: '其他字段',
              fieldOwnership: 'BUSINESS',
              fieldForm: 'PHYSICAL',
            },
          ],
        ),
      });
      const wrapper = mount(PageCompositionWorkspace, {
        props: { moduleAlias: 'education.exam' },
        global: { stubs: workspaceStubs() },
      });
      await flushPromises();
      await flushPromises();
      const pageTree = wrapper.findComponent(PageCompositionTree);
      const target = kind === 'group' ? { kind, groupId: 'target' } : { kind };
      const fields = () =>
        kind === 'group'
          ? pageTree.props('formGroups')[0].fields
          : pageTree.props(kind === 'list' ? 'listFields' : 'formFields');

      pageTree.vm.$emit('source-drop', { ...target, index: 0 }, metadataDrop());
      await flushPromises();
      expect(fields().map((field: { id: string }) => field.id)).toEqual(['field-title', 'field-other']);

      pageTree.vm.$emit('source-drop', { ...target, index: 1 }, metadataDrop());
      await flushPromises();
      expect(fields().map((field: { id: string }) => field.id)).toEqual(['field-other', 'field-title']);
      wrapper.unmount();
    },
  );

  it('rejects missing and malformed drops even after a prior metadata drag', async () => {
    configureModuleContext({ http: publicationFlowHttp([]) });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();
    const metadataTree = wrapper.findComponent({ name: 'UiTree' });
    const pageTree = wrapper.findComponent(PageCompositionTree);
    metadataTree.vm.$emit('drag-start', {
      node: treeNode(metadataTree.props('nodes'), 'metadata:field:field-title'),
    });
    for (const dataTransfer of [
      undefined,
      { getData: () => '{' },
      { getData: () => '{"kind":"field","fieldId":{}}' },
    ]) {
      pageTree.vm.$emit('source-drop', { kind: 'list' }, { dataTransfer });
      await flushPromises();
      expect(pageTree.props('listFields')).toEqual([]);
    }
    wrapper.unmount();
  });

  it('accepts a metadata field dropped directly onto the active preview and updates the draft slot', async () => {
    configureModuleContext({ http: publicationFlowHttp([]) });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    const metadataTree = wrapper.findComponent({ name: 'UiTree' });
    await vi.waitFor(() =>
      expect(wrapper.findComponent(PageCompositionDescriptorPreview).exists()).toBe(true),
    );
    const preview = wrapper.findComponent(PageCompositionDescriptorPreview);
    const metadataField = treeNode(metadataTree.props('nodes'), 'metadata:field:field-title');
    expect(metadataField).toBeDefined();
    expect(preview.exists()).toBe(true);

    preview.vm.$emit(
      'placement-drop',
      { kind: 'metadata', metadata: metadataDrop() },
      { container: { kind: 'list' }, position: 'inside' },
    );
    await flushPromises();

    expect(wrapper.findComponent(PageCompositionTree).props('listFields')).toMatchObject([
      { id: 'field-title', title: '考试名称' },
    ]);
    expect(wrapper.findComponent(PageCompositionDescriptorPreview).props('mode')).toBe('detail');
  });

  it('repositions an already placed form field when dropped onto another group', async () => {
    configureModuleContext({
      http: publicationFlowHttp(
        [],
        JSON.stringify({
          template: 'management',
          templateVersion: 1,
          nodes: [
            {
              slot: 'form',
              title: '详情 / 表单',
              fields: [],
              groups: [
                { group: 'source', title: '来源分组', fields: ['title'] },
                { group: 'target', title: '目标分组', fields: [] },
              ],
            },
          ],
        }),
      ),
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    const metadataTree = wrapper.findComponent({ name: 'UiTree' });
    const pageTree = wrapper.findComponent(PageCompositionTree);
    const metadataField = treeNode(metadataTree.props('nodes'), 'metadata:field:field-title');
    expect(metadataField).toBeDefined();

    pageTree.vm.$emit('source-drop', { kind: 'group', groupId: 'target' }, metadataDrop());
    await flushPromises();

    expect(pageTree.props('formGroups')).toMatchObject([
      { id: 'source', fields: [] },
      { id: 'target', fields: [{ id: 'field-title' }] },
    ]);
  });

  it('removes a grouped field and restores its placement through undo', async () => {
    configureModuleContext({
      http: publicationFlowHttp(
        [],
        JSON.stringify({
          template: 'management',
          templateVersion: 1,
          nodes: [
            { slot: 'list', fields: ['title'] },
            { slot: 'form', fields: [], groups: [{ group: 'target', title: '目标分组', fields: ['title'] }] },
          ],
        }),
      ),
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();
    const tree = wrapper.findComponent(PageCompositionTree);
    tree.vm.$emit('node-action', 'remove', 'ui:group-field:form:target:field-title');
    await flushPromises();

    expect(tree.props('formGroups')).toMatchObject([{ id: 'target', fields: [] }]);
    expect(tree.props('formFields')).toEqual([]);
    expect(tree.props('listFields')).toMatchObject([{ id: 'field-title' }]);
    expect(canDiscardChanges(wrapper)).toBe(true);
    const undo = wrapper.findAll('button').find((button) => button.text() === '撤销移除');
    expect(undo).toBeDefined();
    await undo!.trigger('click');
    await flushPromises();
    expect(tree.props('formGroups')).toMatchObject([{ id: 'target', fields: [{ id: 'field-title' }] }]);
    expect(tree.props('formFields')).toEqual([]);
    expect(tree.props('listFields')).toMatchObject([{ id: 'field-title' }]);
    expect(canDiscardChanges(wrapper)).toBe(false);
    wrapper.unmount();
  });

  it('configures a child column by double click, validates and persists page properties', async () => {
    const requests: HttpRequestOptions[] = [];
    const draft = JSON.stringify({
      template: 'management',
      templateVersion: 1,
      nodes: [
        { slot: 'list', fields: [] },
        {
          slot: 'form',
          fields: [],
          relations: [
            {
              relation: '参考学生',
              title: '参考学生',
              fields: [{ field: 'studentName', props: { label: '学生', width: '120px', align: 'right' } }],
            },
          ],
        },
      ],
    });
    configureModuleContext({ http: publicationFlowHttp(requests, draft) });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      const field = tree.props('formRelations')[0].fields[0];
      const key = `ui:relation-field:form:relation-participant:${field.id}`;
      tree.vm.$emit('double-click', key);
      await flushPromises();
      const input = (title: string) =>
        wrapper
          .findAll('label')
          .find((label) => label.text().startsWith(title))!
          .get('input');
      expect((input('列宽').element as HTMLInputElement).value).toBe('120');
      expect((input('展示标题').element as HTMLInputElement).value).toBe('学生');
      expect(wrapper.text()).toContain('对齐');
      expect(wrapper.text()).not.toContain('字段跨度');
      await input('展示标题').setValue('学生姓名');
      await input('列宽').setValue('0');
      const save = () => wrapper.findAll('button').find((button) => button.text() === '保存并生效')!;
      expect(save().attributes('disabled')).toBeDefined();
      tree.vm.$emit('select', 'ui:template:list:quick-search');
      await flushPromises();
      expect(save().attributes('disabled')).toBeDefined();
      tree.vm.$emit('node-action', 'configure', key);
      await flushPromises();
      await input('列宽').setValue('');
      expect(tree.props('formRelations')[0].fields[0].properties?.width).toBeUndefined();
      await input('列宽').setValue('180');
      expect(save().attributes('disabled')).toBeUndefined();
      await save().trigger('click');
      await flushPromises();
      const saved = requests.find((request) => request.path.endsWith('/revision-1/publish'))!.body as {
        uiTreeJson: string;
      };
      expect(JSON.parse(saved.uiTreeJson).nodes[1].relations[0].fields).toEqual([
        { field: 'studentName', props: { label: '学生姓名', width: '180px', align: 'right' } },
      ]);
      await vi.waitFor(() =>
        expect(wrapper.findComponent(PageCompositionDescriptorPreview).exists()).toBe(true),
      );
      wrapper
        .findComponent(PageCompositionDescriptorPreview)
        .vm.$emit('configureRelationField', '参考学生', 'studentName');
      await flushPromises();
      expect((input('列宽').element as HTMLInputElement).value).toBe('180');
    } finally {
      wrapper.unmount();
    }
  });

  it('updates properties directly in the local draft and blocks invalid widths across selection changes', async () => {
    const requests: HttpRequestOptions[] = [];
    configureModuleContext({ http: publicationFlowHttp(requests) });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
      tree.vm.$emit('node-action', 'configure', 'ui:field:list:field-title');
      await flushPromises();
      const input = (title: string) =>
        wrapper
          .findAll('label')
          .find((label) => label.text().startsWith(title))!
          .get('input');
      const button = (title: string) => wrapper.findAll('button').find((button) => button.text() === title)!;
      await input('展示标题').setValue('自定义标题');
      await input('列宽').setValue('bad width');
      expect(tree.props('listFields')[0].properties).toEqual({ label: '自定义标题', width: 'bad width' });
      expect(
        requests.some((request) => request.path.includes('/update/') || request.path.endsWith('/publish')),
      ).toBe(false);
      expect(wrapper.text()).not.toContain('应用到草稿');
      tree.vm.$emit('select', 'ui:template:list:quick-search');
      await flushPromises();
      expect(button('保存并生效').attributes('disabled')).toBeDefined();
      await button('自定义标题').trigger('click');
      expect((input('列宽').element as HTMLInputElement).value).toBe('bad width');
      await input('列宽').setValue('160px');
      expect(button('保存并生效').attributes('disabled')).toBeUndefined();
      tree.vm.$emit('node-action', 'configure', 'ui:template:list:quick-search');
      await flushPromises();
      await input('搜索占位提示').setValue('搜索考试');
      await button('保存并生效').trigger('click');
      await flushPromises();
      const saved = requests.find((request) => request.path.endsWith('/revision-1/publish'))!.body as {
        uiTreeJson: string;
      };
      const treeJson = JSON.parse(saved.uiTreeJson);
      expect(treeJson.props.list.searchPlaceholder).toBe('搜索考试');
      expect(treeJson.nodes[0].fields[0].props).toEqual({ label: '自定义标题', width: '160px' });
    } finally {
      wrapper.unmount();
    }
  });

  it('edits a direct main-reference picker preset and preserves an existing custom alias until changed', async () => {
    const requests: HttpRequestOptions[] = [];
    const draft = JSON.stringify({
      template: 'management',
      templateVersion: 1,
      nodes: [
        { slot: 'list', fields: [] },
        {
          slot: 'form',
          fields: [{ field: 'supplierId', props: { fieldUiControlAlias: 'custom_supplier_picker' } }],
        },
      ],
    });
    const delegate = publicationFlowHttp(requests, draft, [
      {
        id: 'field-supplier',
        fieldName: 'supplierId',
        title: '供应商',
        fieldOwnership: 'BUSINESS',
        fieldForm: 'PHYSICAL',
      },
    ]);
    configureModuleContext({
      http: {
        request: <T>(options: HttpRequestOptions) =>
          options.path === '/platform.module/education.exam/page-reference-fields'
            ? Promise.resolve({
                moduleAlias: 'education.exam',
                path: '',
                fields: [
                  {
                    id: 'field-supplier',
                    name: 'supplierId',
                    label: '供应商',
                    referenceModuleAlias: 'purchase.supplier',
                    referenceCardinality: 'ONE',
                  },
                ],
              } as T)
            : delegate.request<T>(options),
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('node-action', 'configure', 'ui:field:form:field-supplier');
      await flushPromises();
      const pickerLabel = wrapper.findAll('label').find((label) => label.text().startsWith('引用选择形式'))!;
      const picker = pickerLabel.findComponent({ name: 'UiSelect' });

      expect(picker.props('value')).toBe('custom_supplier_picker');
      expect(picker.props('options')).toContainEqual({
        label: '当前自定义控件（custom_supplier_picker）',
        value: 'custom_supplier_picker',
        disabled: true,
      });
      expect(picker.props('options')).toContainEqual({
        label: '平台默认（清除配置）',
        value: '__platform_default_reference_picker__',
      });

      picker.vm.$emit('update:value', 'record_picker_dialog');
      await flushPromises();
      await wrapper
        .findAll('button')
        .find((button) => button.text() === '保存并生效')!
        .trigger('click');
      await flushPromises();

      const saved = requests.find((request) => request.path.endsWith('/revision-1/publish'))!.body as {
        uiTreeJson: string;
      };
      expect(JSON.parse(saved.uiTreeJson).nodes[1].fields).toEqual([
        { field: 'supplierId', props: { fieldUiControlAlias: 'record_picker_dialog' } },
      ]);

      tree.vm.$emit('node-action', 'configure', 'ui:field:form:field-supplier');
      await flushPromises();
      wrapper
        .findAll('label')
        .find((label) => label.text().startsWith('引用选择形式'))!
        .findComponent({ name: 'UiSelect' })
        .vm.$emit('update:value', '__platform_default_reference_picker__');
      await flushPromises();
      await wrapper
        .findAll('button')
        .find((button) => button.text() === '保存并生效')!
        .trigger('click');
      await flushPromises();
      const cleared = requests.filter((request) => request.path.endsWith('/publish')).at(-1)!.body as {
        uiTreeJson: string;
      };
      expect(JSON.parse(cleared.uiTreeJson).nodes[1].fields).toEqual(['supplierId']);
    } finally {
      wrapper.unmount();
    }
  });

  it.each(['ui:group:form:basic', 'ui:relation:form:relation-participant'])(
    'undoes removal of %s with its fields and properties, and expires undo after further edits',
    async (key) => {
      const draft = JSON.stringify({
        template: 'management',
        templateVersion: 1,
        nodes: [
          { slot: 'list', fields: [] },
          {
            slot: 'form',
            fields: [],
            groups: [
              {
                group: 'basic',
                title: '基础信息',
                fields: [{ field: 'title', props: { label: '标题', readOnly: true } }],
              },
            ],
            relations: [{ relation: '参考学生', fields: ['studentName'] }],
          },
        ],
      });
      configureModuleContext({ http: publicationFlowHttp([], draft) });
      const wrapper = mount(PageCompositionWorkspace, {
        props: { moduleAlias: 'education.exam' },
        global: { stubs: workspaceStubs() },
      });
      try {
        await flushPromises();
        const tree = wrapper.findComponent(PageCompositionTree);
        const before = JSON.stringify({
          groups: tree.props('formGroups'),
          relations: tree.props('formRelations'),
        });
        tree.vm.$emit('node-action', 'remove', key);
        await flushPromises();
        const undo = () => wrapper.findAll('button').find((button) => button.text() === '撤销移除');
        expect(undo()).toBeDefined();
        await undo()!.trigger('click');
        expect(
          JSON.stringify({ groups: tree.props('formGroups'), relations: tree.props('formRelations') }),
        ).toBe(before);
        expect(canDiscardChanges(wrapper)).toBe(false);
        tree.vm.$emit('node-action', 'remove', key);
        await flushPromises();
        tree.vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
        await flushPromises();
        expect(undo()).toBeUndefined();
      } finally {
        wrapper.unmount();
      }
    },
  );

  it('undoes a local removal even before the page has been initialized', async () => {
    const http = publicationFlowHttp([]);
    const original = http.request;
    vi.spyOn(http, 'request').mockImplementation((request) =>
      request.path.endsWith('/pages/query') ? (Promise.resolve(page([])) as never) : original(request),
    );
    configureModuleContext({ http });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
      tree.vm.$emit('node-action', 'remove', 'ui:field:list:field-title');
      await flushPromises();
      expect(tree.props('listFields')).toEqual([]);
      await wrapper
        .findAll('button')
        .find((button) => button.text() === '撤销移除')!
        .trigger('click');
      expect(tree.props('listFields')).toHaveLength(1);
    } finally {
      wrapper.unmount();
    }
  });

  it('adds source fields to explicit destinations through node actions without changing metadata', async () => {
    const requests: HttpRequestOptions[] = [];
    configureModuleContext({ http: publicationFlowHttp(requests) });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const source = wrapper.findComponent({ name: 'UiTree' });
      const tree = wrapper.findComponent(PageCompositionTree);
      const field = treeNode(source.props('nodes'), 'metadata:field:field-title');
      source.vm.$emit('action', { key: 'add-list' }, field);
      await flushPromises();
      expect(tree.props('listFields')).toHaveLength(1);
      expect(tree.props('formFields')).toEqual([]);
      source.vm.$emit('action', { key: 'add-form' }, field);
      source.vm.$emit(
        'action',
        { key: 'add-form' },
        treeNode(source.props('nodes'), 'metadata:relation-field:relation-participant:field-student-name'),
      );
      await flushPromises();
      expect(tree.props('formFields')).toHaveLength(1);
      expect(tree.props('formRelations')[0].fields).toMatchObject([{ fieldName: 'studentName' }]);
      expect(
        requests.filter(
          (request) =>
            request.path.includes('/insert') ||
            request.path.includes('/update') ||
            request.path.includes('/delete'),
        ),
      ).toEqual([]);
    } finally {
      wrapper.unmount();
    }
  });

  it('sends the dropped draft to the live preview resolver', async () => {
    const requests: HttpRequestOptions[] = [];
    configureModuleContext({ http: publicationFlowHttp(requests) });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    const metadataTree = wrapper.findComponent({ name: 'UiTree' });
    await vi.waitFor(() =>
      expect(wrapper.findComponent(PageCompositionDescriptorPreview).exists()).toBe(true),
    );
    const preview = wrapper.findComponent(PageCompositionDescriptorPreview);
    const metadataField = treeNode(metadataTree.props('nodes'), 'metadata:field:field-title');
    expect(metadataField).toBeDefined();
    const before = requests.filter((request) => request.path.endsWith('/preview')).length;

    preview.vm.$emit(
      'placement-drop',
      { kind: 'metadata', metadata: metadataDrop() },
      { container: { kind: 'list' }, position: 'inside' },
    );

    await vi.waitFor(
      () => {
        const previewRequests = requests.filter((request) => request.path.endsWith('/preview'));
        expect(previewRequests.length).toBeGreaterThan(before);
        expect(JSON.stringify(previewRequests.at(-1)?.body)).toContain('title');
      },
      { timeout: 1000 },
    );
  });

  it('rehydrates persisted page structure into the editor tree and preview state', async () => {
    const requests: HttpRequestOptions[] = [];
    configureModuleContext({
      http: publicationFlowHttp(
        requests,
        JSON.stringify({
          template: 'management',
          templateVersion: 1,
          props: { list: { searchPlaceholder: '搜索考试标题' } },
          nodes: [
            {
              slot: 'list',
              title: '列表',
              fields: [{ field: 'title', props: { label: '考试标题', width: '180px' } }],
            },
            {
              slot: 'form',
              title: '详情 / 表单',
              fields: [],
              groups: [{ group: 'basic', title: '基础信息', fields: ['title'] }],
            },
          ],
        }),
      ),
    });

    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    const pageTree = wrapper.findComponent(PageCompositionTree);
    expect(pageTree.props('listFields')).toMatchObject([
      { id: 'field-title', title: '考试名称', properties: { label: '考试标题', width: '180px' } },
    ]);
    expect(pageTree.props('formGroups')).toMatchObject([
      { id: 'basic', groupCode: 'basic', title: '基础信息', fields: [{ id: 'field-title' }] },
    ]);
    await vi.waitFor(() =>
      expect(
        requests.some(
          (request) =>
            request.path === '/platform.presentation-variant/variant-1/revisions/revision-1/preview' &&
            JSON.stringify(request.body).includes('搜索考试标题'),
        ),
      ).toBe(true),
    );
  });

  it('selects a grouped field when the live preview reports its runtime field name', async () => {
    configureModuleContext({
      http: publicationFlowHttp(
        [],
        JSON.stringify({
          template: 'management',
          templateVersion: 1,
          nodes: [
            {
              slot: 'form',
              title: '详情 / 表单',
              fields: [],
              groups: [{ group: 'basic', title: '基础信息', fields: ['title'] }],
            },
          ],
        }),
        undefined,
        {
          schemaVersion: '1',
          moduleAlias: 'education.exam',
          page: {
            template: 'FLAT_MANAGEMENT',
            detail: {
              emptyDescription: '暂无详情',
              createTitle: '新建',
              editor: {
                viewCode: 'editor',
                viewKind: 'FORM',
                fields: [{ fieldRef: { fieldName: 'title' }, label: '考试名称', uiType: 'input' }],
              },
            },
          },
        },
      ),
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    const pageTree = wrapper.findComponent(PageCompositionTree);
    pageTree.vm.$emit('select', 'ui:group-field:form:basic:field-title');
    await flushPromises();
    await vi.waitFor(() =>
      expect(wrapper.findComponent(PageCompositionDescriptorPreview).exists()).toBe(true),
    );
    const preview = wrapper.findComponent(PageCompositionDescriptorPreview);
    expect(preview.props('mode')).toBe('edit');

    preview.vm.$emit('selectField', 'form', 'title');
    await flushPromises();

    expect(pageTree.props('selectedKey')).toBe('ui:group-field:form:basic:field-title');
  });

  it('adds groups at the form node and applies tree ordering', async () => {
    configureModuleContext({ http: publicationFlowHttp([]) });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    await flushPromises();
    await flushPromises();

    const pageTree = wrapper.findComponent(PageCompositionTree);
    pageTree.vm.$emit('node-action', 'add-group', 'ui:slot:form');
    pageTree.vm.$emit('node-action', 'add-group', 'ui:groups:form');
    await flushPromises();
    pageTree.vm.$emit('reorder-group', 'group_2', 0);
    await flushPromises();

    expect((pageTree.props('formGroups') as Array<{ id: string }>).map((group) => group.id)).toEqual([
      'group_2',
      'group_1',
    ]);
  });
  it('retains unavailable fields in every slot and saves only explicit repairs', async () => {
    const requests: HttpRequestOptions[] = [];
    configureModuleContext({
      http: publicationFlowHttp(
        requests,
        JSON.stringify({
          template: 'management',
          templateVersion: 1,
          nodes: [
            { slot: 'list', fields: [{ field: 'lost', props: { label: '旧字段' } }] },
            {
              slot: 'form',
              fields: [],
              groups: [{ group: 'basic', title: '分组', fields: ['lost'] }],
              relations: [{ relation: '参考学生', fields: ['lostChild'] }],
            },
          ],
        }),
      ),
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      expect(tree.props('listFields')).toMatchObject([
        { fieldName: 'lost', unavailable: true, properties: { label: '旧字段' } },
      ]);
      expect(tree.props('formGroups')[0].fields).toMatchObject([{ fieldName: 'lost', unavailable: true }]);
      expect(tree.props('formRelations')[0].fields).toMatchObject([
        { fieldName: 'lostChild', unavailable: true },
      ]);
      expect(tree.text()).toContain('来源失效');
      const button = (text: string) =>
        wrapper.findAll('[data-testid="publish-button"]').find((item) => item.text() === text)!;
      expect(button('保存并生效').attributes('disabled')).toBeDefined();
      tree.vm.$emit('node-action', 'remove', 'ui:field:list:missing_lost');
      await flushPromises();
      await button('保存并生效').trigger('click');
      await flushPromises();
      expect(requests.some((request) => request.path.endsWith('/publish'))).toBe(false);
      expect(tree.props('listFields')).toEqual([]);
      expect(tree.props('formGroups')[0].fields).toMatchObject([{ fieldName: 'lost' }]);
      expect(tree.props('formRelations')[0].fields).toMatchObject([{ fieldName: 'lostChild' }]);
      expect(button('保存并生效').attributes('disabled')).toBeDefined();
    } finally {
      wrapper.unmount();
    }
  });

  it('owns independent action entries across regions and preserves the other entry on removal', async () => {
    const requests: HttpRequestOptions[] = [];
    const delegate = publicationFlowHttp(requests);
    configureModuleContext({
      http: {
        request: <T>(request: HttpRequestOptions) =>
          request.path.endsWith('/context')
            ? Promise.resolve({
                actions: [
                  { actionCode: 'create', title: '创建记录', actionLevel: 'LIST', authorized: false },
                ],
              } as T)
            : delegate.request<T>(request),
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit(
        'source-drop',
        { kind: 'action-anchor', anchor: 'page' },
        { kind: 'action', actionCode: 'create' },
      );
      tree.vm.$emit(
        'source-drop',
        { kind: 'action-anchor', anchor: 'form' },
        { kind: 'action', actionCode: 'create' },
      );
      await flushPromises();
      expect(tree.props('actionPlacements')).toEqual([
        { actionCode: 'create', anchor: 'page' },
        { actionCode: 'create', anchor: 'form' },
      ]);
      tree.vm.$emit('double-click', 'ui:action:page:create');
      await flushPromises();
      const titleInput = wrapper.find('input[placeholder="新建"]');
      expect(titleInput.exists()).toBe(true);
      await titleInput.setValue('登记仓库');
      expect(tree.props('actionPlacements')?.[0]).toMatchObject({ title: '登记仓库' });
      tree.vm.$emit(
        'source-drop',
        { kind: 'action-anchor', anchor: 'page' },
        { kind: 'action', actionCode: 'create' },
      );
      await flushPromises();
      expect(tree.props('actionPlacements')).toContainEqual({
        actionCode: 'create',
        anchor: 'page',
        title: '登记仓库',
      });
      tree.vm.$emit('node-action', 'remove', 'ui:action:form:create');
      await flushPromises();
      expect(tree.props('actionPlacements')).toEqual([
        { actionCode: 'create', anchor: 'page', title: '登记仓库' },
      ]);
    } finally {
      wrapper.unmount();
    }
  });

  it('refreshes query eligibility and module actions without losing local placements', async () => {
    const requests: HttpRequestOptions[] = [];
    const delegate = publicationFlowHttp(requests);
    let refreshed = false;
    configureModuleContext({
      http: {
        request: <T>(request: HttpRequestOptions) => {
          if (request.path.endsWith('/overview-mode'))
            return Promise.resolve({
              ...compositionProfile(),
              searchableFields: refreshed ? ['title'] : [],
            } as T);
          if (request.path.endsWith('/context'))
            return Promise.resolve({
              actions: refreshed
                ? [{ actionCode: 'create', title: '创建', authorized: true, actionLevel: 'LIST' }]
                : [],
            } as T);
          return delegate.request<T>(request);
        },
      },
    });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      tree.vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
      await flushPromises();
      expect(tree.props('searchableFieldIds')).toEqual([]);
      refreshed = true;
      wrapper.findAllComponents({ name: 'RecordExplorerPanel' })[0]!.vm.$emit('refresh');
      await flushPromises();
      expect(tree.props('listFields')).toHaveLength(1);
      expect(tree.props('searchableFieldIds')).toContain('field-title');
      expect(tree.props('moduleActions')).toMatchObject([{ actionCode: 'create' }]);
      tree.vm.$emit('source-drop', { kind: 'quick-search' }, metadataDrop());
      await flushPromises();
      expect(tree.props('quickSearchFields')).toMatchObject([{ fieldName: 'title' }]);
      expect(canDiscardChanges(wrapper)).toBe(true);
    } finally {
      wrapper.unmount();
    }
  });

  it('refreshes source facts in place while preserving local page changes and detecting lost sources', async () => {
    const requests: HttpRequestOptions[] = [];
    const fields = [
      {
        id: 'field-title',
        fieldName: 'title',
        title: '考试名称',
        fieldOwnership: 'BUSINESS',
        fieldForm: 'PHYSICAL',
      },
    ];
    const http = publicationFlowHttp(requests, initialTree(), fields);
    configureModuleContext({ http });
    const wrapper = mount(PageCompositionWorkspace, {
      props: { moduleAlias: 'education.exam' },
      global: { stubs: workspaceStubs() },
    });
    try {
      await flushPromises();
      const composer = wrapper.findComponent(PageCompositionTree);
      composer.vm.$emit('source-drop', { kind: 'list' }, metadataDrop());
      await flushPromises();
      const source = wrapper.findAllComponents({ name: 'UiTree' })[0]!;
      const sourceInstance = source.vm;
      const pending = deferred<unknown>();
      const original = http.request;
      vi.spyOn(http, 'request').mockImplementation((request) =>
        request.path === '/platform.metadata/metadata-1/fields/query'
          ? (pending.promise as never)
          : original(request),
      );
      wrapper.findAllComponents({ name: 'RecordExplorerPanel' })[0]!.vm.$emit('refresh');
      await flushPromises();
      expect(wrapper.findAllComponents({ name: 'UiTree' })[0]!.vm).toBe(sourceInstance);
      expect(composer.props('listFields')).toHaveLength(1);
      pending.resolve(page([]));
      await flushPromises();
      expect(wrapper.findAllComponents({ name: 'UiTree' })[0]!.vm).toBe(sourceInstance);
      expect(composer.props('listFields')).toMatchObject([{ fieldName: 'title', unavailable: true }]);
      expect(canDiscardChanges(wrapper)).toBe(true);
      expect(wrapper.text()).toContain('来源失效');
    } finally {
      wrapper.unmount();
    }
  });
});

describe('page composition assistant collaboration', () => {
  function mountAssistant(http: HttpClient) {
    configureModuleContext({ http });
    const moduleAlias = ref('education.exam');
    const visible = ref(true);
    const registry = createAssistantSurfaceRegistry();
    registry.activate('page-1');
    const Harness = defineComponent({
      setup() {
        provideAssistantSurfaceHost({ registry, activePageInstanceKey: () => 'page-1' });
        return () =>
          h(KeepAlive, null, {
            default: () =>
              visible.value ? h(PageCompositionWorkspace, { moduleAlias: moduleAlias.value }) : h('div'),
          });
      },
    });
    return {
      registry,
      moduleAlias,
      visible,
      wrapper: mount(Harness, { global: { stubs: workspaceStubs() } }),
    };
  }

  it('prepares editing in chat without publishing and can continue on the same surface', async () => {
    const requests: HttpRequestOptions[] = [];
    const base = publicationFlowHttp(requests);
    let created = false;
    const { wrapper, registry } = mountAssistant({
      request: (request) => {
        if (request.path.endsWith('/revisions/query') && !created)
          return Promise.resolve({
            records: JSON.stringify(request.body).includes('draft')
              ? []
              : [
                  {
                    id: 'published-1',
                    status: 'published',
                    revisionNo: 1,
                    templateAlias: 'management',
                    templateVersion: 1,
                    uiTreeJson: initialTree(),
                  },
                ],
            pages: 1,
            totalKnown: true,
          }) as never;
        if (request.path.endsWith('/revisions/insert')) created = true;
        return base.request(request);
      },
    });
    try {
      await flushPromises();
      const result = await registry.invoke(
        { id: 'start', code: 'configuration.prepare-page-editing', input: {} },
        registry.snapshot()!.token,
      );
      expect(created).toBe(false);
      await result.confirmation!.confirm();
      expect(result.confirmation!.state).toBe('succeeded');
      expect(created).toBe(true);
      expect(result.confirmation!.takeContinuation()).toContain('继续本次用户需求');
      expect(requests.some((r) => r.path.endsWith('/publish'))).toBe(false);
    } finally {
      wrapper.unmount();
    }
  });

  it('shares child layout candidates with manual editing and publishes only after renewed confirmation', async () => {
    const requests: HttpRequestOptions[] = [];
    const { wrapper, registry } = mountAssistant(publicationFlowHttp(requests));
    const invoke = (code: string, input: unknown = {}) =>
      registry.invoke({ id: code, code, input }, registry.snapshot()!.token);
    try {
      await flushPromises();
      const catalog = await invoke('configuration.describe-page-relations');
      expect(catalog.value).toMatchObject({ items: [{ relationCode: '参考学生', fieldCount: 1 }] });
      const fields = await invoke('configuration.describe-page-relations', { relationCode: '参考学生' });
      expect(fields.value).toMatchObject({ items: [{ fieldName: 'studentName', title: '学生姓名' }] });
      const change = {
        relations: [
          {
            relationCode: '参考学生',
            title: '参加人员',
            fields: [{ fieldName: 'studentName', properties: { label: '姓名', width: '140px' } }],
          },
        ],
      };
      await vi.waitFor(() =>
        expect(wrapper.findComponent(PageCompositionDescriptorPreview).exists()).toBe(true),
      );
      const originalMode = wrapper.findComponent(PageCompositionDescriptorPreview).props('mode');
      await expect(
        invoke('configuration.revise-page-candidate', {
          relations: [{ ...change.relations[0], fields: [{ fieldName: 'invented' }] }],
        }),
      ).rejects.toThrow();
      expect(wrapper.findComponent(PageCompositionDescriptorPreview).props('mode')).toBe(originalMode);
      await invoke('configuration.revise-page-candidate', change);
      await flushPromises();
      expect(wrapper.findComponent(PageCompositionDescriptorPreview).props('mode')).toBe('edit');
      const tree = wrapper.findComponent(PageCompositionTree);
      expect(tree.props('formRelations')[0]).toMatchObject({
        title: '参加人员',
        fields: [{ fieldName: 'studentName', properties: { label: '姓名' } }],
      });
      const first = (await invoke('configuration.prepare-page-publication')).confirmation!;
      expect(first.presentation.lines.join(' ')).toContain('姓名');
      tree.vm.$emit('node-action', 'remove', 'ui:relation:form:relation-participant');
      await flushPromises();
      await first.confirm();
      expect(first.state).toBe('expired');
      expect(requests.some((request) => request.path.endsWith('/publish'))).toBe(false);
      await invoke('configuration.revise-page-candidate', change);
      const next = (await invoke('configuration.prepare-page-publication')).confirmation!;
      await next.confirm();
      expect(next.state).toBe('succeeded');
      const publishes = requests.filter((request) => request.path.endsWith('/publish'));
      expect(publishes).toHaveLength(1);
      expect(
        JSON.parse((publishes[0]!.body as { uiTreeJson: string }).uiTreeJson).nodes.find(
          (node: { slot: string }) => node.slot === 'form',
        ).relations,
      ).toEqual([
        {
          relation: '参考学生',
          title: '参加人员',
          fields: [{ field: 'studentName', props: { label: '姓名', width: '140px' } }],
        },
      ]);
    } finally {
      wrapper.unmount();
    }
  });

  it.each([false, true])(
    'does not acknowledge publication after switching workspace during preflight (request fails: %s)',
    async (fails) => {
      const requests: HttpRequestOptions[] = [];
      const base = publicationFlowHttp(requests);
      const pending = deferred<unknown>();
      let delay = false;
      const { wrapper, registry, moduleAlias } = mountAssistant({
        request: (request) =>
          delay && request.path.endsWith('/preview') ? (pending.promise as never) : base.request(request),
      });
      try {
        await flushPromises();
        await registry.invoke(
          {
            id: 'edit',
            code: 'configuration.revise-page-candidate',
            input: { form: [{ fieldName: 'title' }] },
          },
          registry.snapshot()!.token,
        );
        const result = await registry.invoke(
          { id: 'publish', code: 'configuration.prepare-page-publication', input: {} },
          registry.snapshot()!.token,
        );
        delay = true;
        const confirmation = result.confirmation!;
        const confirming = confirmation.confirm();
        await flushPromises();
        moduleAlias.value = 'education.other';
        await flushPromises();
        if (fails) pending.reject(new Error('preflight failed'));
        else pending.resolve({ uiDescriptor: {} });
        await confirming;
        expect(confirmation.state).toBe(fails ? 'unknown' : 'expired');
        expect(confirmation.result?.title).not.toBe('页面已保存并生效');
        expect(requests.some((request) => request.path.endsWith('/publish'))).toBe(false);
      } finally {
        wrapper.unmount();
      }
    },
  );

  it('acknowledges chat publication when preparing the next editor state fails', async () => {
    const requests: HttpRequestOptions[] = [];
    const base = publicationFlowHttp(requests);
    let published = false;
    const { wrapper, registry } = mountAssistant({
      request: async (request) => {
        if (
          published &&
          (request.path.endsWith('/revisions/insert') || request.path.endsWith('/pages/query'))
        )
          throw new Error('editor refresh failed');
        const result = await base.request(request);
        if (request.path.endsWith('/publish')) published = true;
        return result as never;
      },
    });
    try {
      await flushPromises();
      await registry.invoke(
        {
          id: 'edit',
          code: 'configuration.revise-page-candidate',
          input: { form: [{ fieldName: 'title' }] },
        },
        registry.snapshot()!.token,
      );
      const result = await registry.invoke(
        { id: 'publish', code: 'configuration.prepare-page-publication', input: {} },
        registry.snapshot()!.token,
      );
      await result.confirmation!.confirm();
      expect(result.confirmation!.state).toBe('succeeded');
      expect(result.confirmation!.result?.title).toBe('页面已保存并生效');
      expect(requests.filter((request) => request.path.endsWith('/publish'))).toHaveLength(1);
    } finally {
      wrapper.unmount();
    }
  });

  it('checks an uncertain publication receipt without submitting it again', async () => {
    const requests: HttpRequestOptions[] = [];
    const base = publicationFlowHttp(requests);
    let saved: Record<string, unknown> | undefined;
    const { wrapper, registry } = mountAssistant({
      request: async (request) => {
        if (saved && request.path.endsWith('/revisions/query'))
          return {
            records: [{ ...saved, id: 'revision-1', status: 'published' }],
            pages: 1,
            totalKnown: true,
          } as never;
        const result = await base.request(request);
        if (request.path.endsWith('/publish')) {
          saved = request.body as Record<string, unknown>;
          throw new Error('response lost');
        }
        return result as never;
      },
    });
    try {
      await flushPromises();
      await registry.invoke(
        {
          id: 'edit',
          code: 'configuration.revise-page-candidate',
          input: { form: [{ fieldName: 'title' }] },
        },
        registry.snapshot()!.token,
      );
      const result = await registry.invoke(
        { id: 'publish', code: 'configuration.prepare-page-publication', input: {} },
        registry.snapshot()!.token,
      );
      await result.confirmation!.confirm();
      expect(result.confirmation!.state).toBe('unknown');
      await result.confirmation!.confirm();
      await result.confirmation!.check();
      expect(result.confirmation!.state).toBe('succeeded');
      expect(requests.filter((r) => r.path.endsWith('/publish'))).toHaveLength(1);
    } finally {
      wrapper.unmount();
    }
  });

  it('confirms the shared page candidate in chat and expires confirmation after manual changes', async () => {
    const requests: HttpRequestOptions[] = [];
    const fields = [
      {
        id: 'title-field',
        fieldName: 'title',
        title: '名称',
        fieldOwnership: 'BUSINESS',
        fieldForm: 'PHYSICAL',
      },
    ];
    const { wrapper, registry } = mountAssistant(publicationFlowHttp(requests, initialTree(), fields));
    const invoke = (code: string, input = {}) =>
      registry.invoke({ id: code, code, input }, registry.snapshot()!.token);
    try {
      await flushPromises();
      await invoke('configuration.revise-page-candidate', { form: [{ fieldName: 'title' }] });
      const first = await invoke('configuration.prepare-page-publication');
      expect(requests.filter((r) => r.path.endsWith('/publish'))).toHaveLength(0);
      wrapper
        .findComponent(PageCompositionTree)
        .vm.$emit('node-action', 'remove', 'ui:field:form:title-field');
      await flushPromises();
      expect(first.confirmation!.state).toBe('expired');
      await first.confirmation!.confirm();
      expect(requests.filter((r) => r.path.endsWith('/publish'))).toHaveLength(0);
      await invoke('configuration.revise-page-candidate', { form: [{ fieldName: 'title' }] });
      const next = await invoke('configuration.prepare-page-publication');
      await Promise.all([next.confirmation!.confirm(), next.confirmation!.confirm()]);
      expect(next.confirmation!.state).toBe('succeeded');
      expect(requests.filter((r) => r.path.endsWith('/publish'))).toHaveLength(1);
    } finally {
      wrapper.unmount();
    }
  });

  it('refreshes committed metadata on return, preserves manual properties and blocks stale calls or failed directory reads', async () => {
    const requests: HttpRequestOptions[] = [];
    const fields = [
      {
        id: 'field-title',
        fieldName: 'title',
        title: '考试名称',
        fieldSpecAlias: 'string',
        required: false,
        fieldOwnership: 'BUSINESS',
        fieldForm: 'PHYSICAL',
      },
    ];
    const base = publicationFlowHttp(requests, initialTree(), fields);
    let fail = false;
    const { wrapper, registry, visible } = mountAssistant({
      request: (request) =>
        fail && request.path.endsWith('/overview-mode')
          ? Promise.reject(new Error('字段目录暂时不可用'))
          : base.request(request),
    });
    try {
      await flushPromises();
      await registry.invoke(
        {
          id: 'initial',
          code: 'configuration.revise-page-candidate',
          input: {
            list: [{ fieldName: 'title', properties: { label: '人工保留标题', width: '180px' } }],
            form: [{ fieldName: 'title', properties: { columnSpan: 2 } }],
          },
        },
        registry.snapshot()!.token,
      );
      await flushPromises();
      const previous = registry.snapshot()!.token;
      visible.value = false;
      await flushPromises();
      expect(registry.snapshot()).toBeUndefined();
      Object.assign(fields[0]!, { title: '考试说明', fieldSpecAlias: 'text', required: true });
      fields.push({
        id: 'field-review-note',
        fieldName: 'reviewNote',
        title: '审阅备注',
        fieldSpecAlias: 'string',
        required: false,
        fieldOwnership: 'BUSINESS',
        fieldForm: 'PHYSICAL',
      });
      fail = true;
      visible.value = true;
      await flushPromises();
      expect(wrapper.text()).toContain('字段目录刷新失败');
      const save = () => wrapper.findAll('button').find((button) => button.text() === '保存并生效')!;
      expect(save().attributes('disabled')).toBeDefined();
      expect(
        registry.snapshot()!.capabilities.some((tool) => tool.code === 'configuration.revise-page-candidate'),
      ).toBe(false);
      await expect(
        registry.invoke(
          { id: 'stale', code: 'configuration.revise-page-candidate', input: { list: [] } },
          previous,
        ),
      ).rejects.toThrow();
      fail = false;
      wrapper.findComponent({ name: 'MetadataSourceTree' }).vm.$emit('refresh');
      await flushPromises();
      const directory = await registry.invoke(
        { id: 'directory', code: 'configuration.describe-page-composition', input: {} },
        registry.snapshot()!.token,
      );
      expect(JSON.stringify(directory)).toContain('reviewNote');
      const tree = wrapper.findComponent(PageCompositionTree);
      expect(tree.props('listFields')).toMatchObject([
        {
          fieldName: 'title',
          title: '考试说明',
          fieldSpecAlias: 'text',
          required: true,
          properties: { label: '人工保留标题', width: '180px' },
        },
      ]);
      expect(tree.props('formFields')).toMatchObject([
        { fieldName: 'title', title: '考试说明', required: true, properties: { columnSpan: 2 } },
      ]);
      expect(canDiscardChanges(wrapper)).toBe(true);
      await registry.invoke(
        {
          id: 'arrange',
          code: 'configuration.revise-page-candidate',
          input: {
            list: [{ fieldName: 'title' }, { fieldName: 'reviewNote' }],
            form: [{ fieldName: 'reviewNote' }],
          },
        },
        registry.snapshot()!.token,
      );
      await flushPromises();
      expect(tree.props('listFields')).toMatchObject([
        { fieldName: 'title', properties: { label: '人工保留标题' } },
        { fieldName: 'reviewNote' },
      ]);
      await save().trigger('click');
      await flushPromises();
      const publication = requests.filter((request) => request.path.endsWith('/publish'));
      expect(publication).toHaveLength(1);
      expect(JSON.stringify(publication[0]!.body)).toContain('reviewNote');
      expect(canDiscardChanges(wrapper)).toBe(false);
    } finally {
      wrapper.unmount();
    }
  });

  it('keeps unique authoritative field policies and rejects invalid candidates before recording an effect', async () => {
    const { wrapper, registry } = mountAssistant(
      publicationFlowHttp([], initialTree(), [
        {
          id: 'created-at',
          fieldName: 'createdAt',
          title: '创建时间',
          fieldOwnership: 'STANDARD',
          systemManaged: true,
        },
      ]),
    );
    try {
      await flushPromises();
      const token = registry.snapshot()!.token;
      const directory = await registry.invoke(
        { id: 'directory', code: 'configuration.describe-page-composition', input: {} },
        token,
      );
      expect(directory.value).toMatchObject({
        fields: [{ fieldName: 'createdAt', readOnly: true }],
        fieldsTruncated: false,
      });
      expect((directory.value as { fields: unknown[] }).fields).toHaveLength(1);
      await expect(
        registry.invoke(
          {
            id: 'invalid',
            code: 'configuration.revise-page-candidate',
            input: { form: [{ fieldName: 'createdAt', properties: { readOnly: false } }] },
          },
          token,
        ),
      ).rejects.toMatchObject({ code: 'CAPABILITY_USAGE_INVALID' });
      expect(wrapper.findComponent(PageCompositionTree).props('formFields')).toEqual([]);
      await registry.invoke(
        {
          id: 'valid',
          code: 'configuration.revise-page-candidate',
          input: { form: [{ fieldName: 'createdAt' }] },
        },
        token,
      );
      await flushPromises();
      expect(wrapper.findComponent(PageCompositionTree).props('formFields')).toMatchObject([
        { fieldName: 'createdAt', properties: { readOnly: true } },
      ]);
    } finally {
      wrapper.unmount();
    }
  });

  it.each([false, true])(
    'retries a deferred catalogue refresh after a read completes offscreen=%s',
    async (offscreen) => {
      const requests: HttpRequestOptions[] = [];
      const base = publicationFlowHttp(requests);
      const pending = deferred<unknown>();
      let delay = false;
      let reads = 0;
      const { wrapper, visible } = mountAssistant({
        request: (request) => {
          if (request.path.endsWith('/overview-mode')) {
            reads++;
            if (delay) {
              delay = false;
              return pending.promise as never;
            }
          }
          return base.request(request);
        },
      });
      try {
        await flushPromises();
        delay = true;
        wrapper.findComponent({ name: 'MetadataSourceTree' }).vm.$emit('refresh');
        await flushPromises();
        visible.value = false;
        await flushPromises();
        visible.value = true;
        await flushPromises();
        expect(reads).toBe(2);
        if (offscreen) {
          visible.value = false;
          await flushPromises();
        }
        pending.resolve(compositionProfile());
        await flushPromises();
        if (offscreen) {
          expect(reads).toBe(2);
          visible.value = true;
          await flushPromises();
        }
        expect(reads).toBe(3);
        expect(wrapper.text()).not.toContain('字段目录刷新失败');
      } finally {
        wrapper.unmount();
      }
    },
  );

  it('exposes a visible candidate, preserves manual editing, rejects stale reads and discards without publishing', async () => {
    const requests: HttpRequestOptions[] = [];
    const base = publicationFlowHttp(requests);
    const pending = deferred<unknown>();
    let delay = false;
    const { wrapper, registry } = mountAssistant({
      request: (request) => {
        if (delay && request.path.endsWith('/preview')) return pending.promise as never;
        return base.request(request);
      },
    });
    try {
      await flushPromises();
      const before = registry.snapshot()!;
      expect(before.context.surface).toBe('page-composition');
      await registry.invoke(
        {
          id: 'revise-page',
          code: 'configuration.revise-page-candidate',
          input: {
            list: [{ fieldName: 'title', properties: { label: '候选标题', width: '180px' } }],
            quickSearchFields: ['title'],
          },
        },
        before.token,
      );
      await flushPromises();
      const tree = wrapper.findComponent(PageCompositionTree);
      expect(tree.props('listFields')).toMatchObject([
        { fieldName: 'title', properties: { label: '候选标题' } },
      ]);
      expect(wrapper.get('[data-testid="page-composition-candidate"]').text()).toContain('候选标题');
      expect(
        requests.some((request) => /\/(publish|update|insert|save-composition)$/.test(request.path)),
      ).toBe(false);
      delay = true;
      const preview = registry.invoke(
        { id: 'pending-preview', code: 'configuration.preview-page-candidate', input: {} },
        registry.snapshot()!.token,
      );
      const stale = expect(preview).rejects.toThrow();
      tree.vm.$emit('source-drop', { kind: 'form' }, metadataDrop());
      await flushPromises();
      pending.resolve({ uiDescriptor: {} });
      await stale;
      delay = false;
      const result = await registry.invoke(
        { id: 'current-preview', code: 'configuration.preview-page-candidate', input: {} },
        registry.snapshot()!.token,
      );
      expect(result.value).toMatchObject({
        valid: true,
        candidate: { saved: false, current: { form: [{ fieldName: 'title' }] } },
      });
      expect(tree.props('listFields')).toMatchObject([{ properties: { label: '候选标题' } }]);
      vi.mocked(confirmAction).mockResolvedValueOnce(true);
      await wrapper
        .findAll('button')
        .find((button) => button.text() === '放弃本次更改')!
        .trigger('click');
      await flushPromises();
      expect(wrapper.find('[data-testid="page-composition-candidate"]').exists()).toBe(false);
      expect(requests.some((request) => request.path.endsWith('/publish'))).toBe(false);
    } finally {
      wrapper.unmount();
    }
    expect(registry.snapshot()).toBeUndefined();
  });

  it('does not publish a candidate after the workspace changes during preflight', async () => {
    const requests: HttpRequestOptions[] = [];
    const base = publicationFlowHttp(requests);
    const pending = deferred<unknown>();
    let delay = false;
    const { wrapper, registry, moduleAlias } = mountAssistant({
      request: (request) => {
        if (delay && request.path.endsWith('/preview')) return pending.promise as never;
        return base.request(request);
      },
    });
    try {
      await flushPromises();
      await registry.invoke(
        {
          id: 'candidate',
          code: 'configuration.revise-page-candidate',
          input: { list: [{ fieldName: 'title' }] },
        },
        registry.snapshot()!.token,
      );
      await flushPromises();
      delay = true;
      await wrapper
        .findAll('button')
        .find((button) => button.text() === '保存并生效')!
        .trigger('click');
      await flushPromises();
      moduleAlias.value = 'education.other';
      await flushPromises();
      pending.resolve({ uiDescriptor: {} });
      await flushPromises();
      expect(requests.some((request) => request.path.endsWith('/publish'))).toBe(false);
    } finally {
      wrapper.unmount();
    }
  });

  it('keeps the candidate after failed publish preflight and publishes only after successful manual retry', async () => {
    const requests: HttpRequestOptions[] = [];
    const base = publicationFlowHttp(requests);
    let rejectPreview = true;
    const { wrapper, registry } = mountAssistant({
      request: (request) => {
        if (rejectPreview && request.path.endsWith('/preview'))
          return Promise.reject(new Error('字段来源已变化'));
        return base.request(request);
      },
    });
    try {
      await flushPromises();
      await registry.invoke(
        {
          id: 'candidate',
          code: 'configuration.revise-page-candidate',
          input: { list: [{ fieldName: 'title' }] },
        },
        registry.snapshot()!.token,
      );
      await flushPromises();
      const save = () => wrapper.findAll('button').find((button) => button.text() === '保存并生效')!;
      await save().trigger('click');
      await flushPromises();
      expect(requests.some((request) => request.path.endsWith('/publish'))).toBe(false);
      expect(wrapper.find('[data-testid="page-composition-candidate"]').exists()).toBe(true);
      rejectPreview = false;
      await save().trigger('click');
      await flushPromises();
      expect(requests.filter((request) => request.path.endsWith('/publish'))).toHaveLength(1);
      const publish = requests.find((request) => request.path.endsWith('/publish'))!;
      expect(publish.body).toMatchObject({ id: 'revision-1', version: 0 });
      expect(JSON.stringify(publish.body)).toContain('title');
      expect(wrapper.find('[data-testid="page-composition-candidate"]').exists()).toBe(false);
    } finally {
      wrapper.unmount();
    }
  });
});

// Unsaved state is exposed through the available recovery action, not a summary label.
function canDiscardChanges(wrapper: VueWrapper) {
  return wrapper.findAll('button').some((button) => button.text() === '放弃本次更改');
}

function treeNode(
  nodes: unknown,
  key: string,
): { key: string; title: string; secondary?: unknown } | undefined {
  if (!Array.isArray(nodes)) return undefined;
  for (const node of nodes) {
    if (!node || typeof node !== 'object') continue;
    const candidate = node as { key?: unknown; title?: unknown; secondary?: unknown; children?: unknown };
    if (candidate.key === key && typeof candidate.title === 'string') {
      return { key: candidate.key, title: candidate.title, secondary: candidate.secondary };
    }
    const child = treeNode(candidate.children, key);
    if (child) return child;
  }
  return undefined;
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((nextResolve, nextReject) => {
    resolve = nextResolve;
    reject = nextReject;
  });
  return { promise, resolve, reject };
}

function page(records: unknown[]) {
  return { records, pages: 1, totalKnown: true };
}

type MetadataFieldFixture = {
  id: string;
  fieldName: string;
  title: string;
  fieldOwnership: string;
  fieldForm?: string;
  systemManaged?: boolean;
};

function publicationFlowHttp(
  requests: HttpRequestOptions[],
  draftTree = initialTree(),
  mainFields: MetadataFieldFixture[] = [
    {
      id: 'field-title',
      fieldName: 'title',
      title: '考试名称',
      fieldOwnership: 'BUSINESS',
      fieldForm: 'PHYSICAL',
    },
  ],
  previewDescriptor: unknown = {},
): HttpClient {
  let published = false;
  return {
    request: <T>(options: HttpRequestOptions) => {
      requests.push(options);
      if (options.path.endsWith('/publish') && options.body)
        draftTree = (options.body as { uiTreeJson: string }).uiTreeJson;
      const response = responseFor(options, published, draftTree, mainFields, previewDescriptor);
      if (options.path.endsWith('/publish')) published = true;
      return Promise.resolve(response as T);
    },
  };
}

function responseFor(
  options: HttpRequestOptions,
  published: boolean,
  draftTree = initialTree(),
  mainFields: MetadataFieldFixture[] = [
    {
      id: 'field-title',
      fieldName: 'title',
      title: '考试名称',
      fieldOwnership: 'BUSINESS',
      fieldForm: 'PHYSICAL',
    },
  ],
  previewDescriptor: unknown = {},
) {
  if (options.path.endsWith('/overview-mode')) return compositionProfile();
  if (options.path === '/platform.module/platform.module/context') {
    return { moduleAlias: 'platform.module', capabilities: [], actions: [] };
  }
  if (options.path === '/platform.module/education.exam/context') {
    return { moduleAlias: 'education.exam', capabilities: [], actions: [] };
  }
  if (options.path === '/platform.module/education.exam/page-reference-fields') {
    return {
      moduleAlias: 'education.exam',
      path: '',
      fields: mainFields.map((field) => ({ id: field.id, name: field.fieldName, label: field.title })),
    };
  }
  if (options.path === '/platform.module/education.exam/metadata-relations/query') {
    return {
      records: [
        { id: 'relation-1', metadataId: 'metadata-1', relationAlias: '考试', relationRole: 'main' },
        {
          id: 'relation-participant',
          metadataId: 'metadata-participant',
          parentMetadataId: 'metadata-1',
          relationAlias: '参考学生',
          relationRole: 'child',
        },
      ],
      pages: 1,
      totalKnown: true,
    };
  }
  if (options.path === '/platform.metadata/metadata-1/fields/query') {
    return {
      records: mainFields,
      pages: 1,
      totalKnown: true,
    };
  }
  if (options.path === '/platform.metadata/metadata-participant/fields/query') {
    return {
      records: [
        {
          id: 'field-student-name',
          fieldName: 'studentName',
          title: '学生姓名',
          fieldOwnership: 'BUSINESS',
          fieldForm: 'PHYSICAL',
        },
      ],
      pages: 1,
      totalKnown: true,
    };
  }
  if (options.path === '/platform.module/education.exam/pages/query') {
    return {
      records: [
        {
          id: 'page-1',
          alias: 'management',
          title: '考试管理',
          contractType: 'management',
          mainRelationId: 'relation-1',
        },
      ],
      pages: 1,
      totalKnown: true,
    };
  }
  if (options.path === '/platform.module/education.exam/pages/page-1/presentation-variants/query') {
    return {
      records: [
        { id: 'variant-1', title: 'Web 全局呈现', clientType: 'web', scopeType: 'global', pageId: 'page-1' },
      ],
      pages: 1,
      totalKnown: true,
    };
  }
  if (options.path === '/platform.presentation-variant/variant-1/revisions/query') {
    const draft = published
      ? {
          id: 'revision-2',
          revisionNo: 2,
          templateAlias: 'management',
          templateVersion: JSON.parse(draftTree).templateVersion ?? 1,
          version: 0,
          uiTreeJson: draftTree,
          status: 'draft',
        }
      : {
          id: 'revision-1',
          revisionNo: 1,
          templateAlias: 'management',
          templateVersion: JSON.parse(draftTree).templateVersion ?? 1,
          version: 0,
          uiTreeJson: draftTree,
          status: 'draft',
        };
    const records =
      options.body && JSON.stringify(options.body).includes('published')
        ? published
          ? [{ ...draft, id: 'revision-1', revisionNo: 1, status: 'published' }]
          : []
        : [draft];
    return { records, pages: 1, totalKnown: true };
  }
  if (options.path.endsWith('/publish')) {
    return { ...(options.body as object), id: 'revision-1' };
  }
  if (options.path === '/platform.presentation-variant/variant-1/revisions/insert') {
    return { ...(options.body as object), id: 'revision-2' };
  }
  if (options.path === '/platform.presentation_publish/revisions/revision-1/publish') return 1;
  if (options.path.endsWith('/preview')) {
    return {
      pageId: 'page-1',
      variantId: 'variant-1',
      revisionId: 'revision-1',
      uiDescriptor: previewDescriptor,
    };
  }
  throw new Error(`Unexpected request: ${options.method ?? 'GET'} ${options.path}`);
}

function initialTree() {
  return JSON.stringify({ template: 'management', templateVersion: 1, nodes: [] });
}

function workspaceStubs() {
  return {
    MetadataSourceTree: false,
    ManagementWorkspace: { template: '<div><slot /></div>' },
    ManagementExplorerColumn: { template: '<div><slot /></div>' },
    RecordExplorerPanel: {
      name: 'RecordExplorerPanel',
      template:
        '<div><slot name="title" /><slot /><slot name="utility-actions" /><slot name="actions" /><slot name="footer" /></div>',
    },
    RecordDetailPanel: { template: '<section><slot name="actions" /><slot /></section>' },
    RecordDetailDrawer: { template: '<aside><slot /><footer><slot name="operation" /></footer></aside>' },
    UiButton: {
      props: { disabled: Boolean, loading: Boolean },
      emits: ['click'],
      template:
        '<button data-testid="publish-button" :disabled="disabled" @click="$emit(\'click\')"><slot /></button>',
    },
    UiInput: {
      props: ['value', 'disabled'],
      emits: ['update:value'],
      template:
        '<input :value="value" :disabled="disabled" @input="$emit(\'update:value\', $event.target.value)" />',
    },
    UiSelect: {
      name: 'UiSelect',
      props: ['options', 'value', 'disabled'],
      emits: ['update:value'],
      template: '<select :disabled="disabled" />',
    },
    UiSpin: { template: '<span><slot /></span>' },
    UiSwitch: {
      props: ['checked'],
      emits: ['update:checked'],
      template:
        '<button role="switch" :aria-checked="checked" v-bind="$attrs" @click="$emit(\'update:checked\', !checked)" />',
    },
    UiTabs: { template: '<div><slot /></div>' },
    UiTree: {
      name: 'UiTree',
      props: { nodes: Array, dragOperations: Array, loadChildren: Function, reloadKey: Number },
      emits: ['drag-start', 'external-drop'],
      template: '<div>{{ JSON.stringify(nodes) }}</div>',
    },
    UiEmpty: { template: '<div><slot /></div>' },
  };
}

function metadataDrop() {
  return { kind: 'field', fieldId: 'field-title' };
}

function compositionProfile() {
  return {
    overviewMode: 'LIST_CARD',
    searchableFields: ['title'],
    platformFieldPolicies: [
      { fieldName: 'id', composable: false, readOnly: true },
      { fieldName: 'tenantId', composable: false, readOnly: true },
      { fieldName: 'authUserId', composable: false, readOnly: true },
      { fieldName: 'createdAt', composable: true, readOnly: true },
      { fieldName: 'createdBy', composable: true, readOnly: true, referenceModuleAlias: 'iam.user' },
    ],
    compositionSkeletons: [
      {
        mode: 'LIST_CARD',
        title: '列表 + 卡片',
        navigationTitle: '记录列表',
        fieldGroupTitle: '列表展示字段',
        columns: true,
        maxIdentityFields: 0,
      },
      {
        mode: 'TREE_CARD',
        title: '树 + 卡片',
        navigationTitle: '树导航',
        fieldGroupTitle: '节点展示',
        columns: false,
        maxIdentityFields: 2,
      },
      {
        mode: 'MICRO_LIST_CARD',
        title: '微列表 + 卡片',
        navigationTitle: '记录导航',
        fieldGroupTitle: '条目展示',
        columns: false,
        maxIdentityFields: 2,
      },
    ],
  };
}

it('uses the editor session language and keeps its shared candidate and prepared publication across language changes', async ({
  onTestFinished,
}) => {
  onTestFinished(() => {
    vi.useRealTimers();
  });
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  const language = createLanguageContext({ languageTag: 'en' });
  const otherLanguage = createLanguageContext({ languageTag: 'zh-CN' });
  const requests: HttpRequestOptions[] = [];
  const http = publicationFlowHttp(requests);
  configureModuleContext({ http });
  const workspace = createPageCompositionWorkspace(
    http,
    () => 'identity',
    () => true,
    undefined,
    undefined,
    language,
  );
  const other = createPageCompositionWorkspace(
    http,
    () => 'identity',
    () => true,
    undefined,
    undefined,
    otherLanguage,
  );
  const session = workspace.session('education.exam');
  const otherSession = other.session('education.exam');
  workspace.focus(session);
  await flushPromises();
  session.adapter.prepare({ list: [{ fieldName: 'title', properties: { label: '业务填写标题' } }] })();
  const prepared = await session.adapter.prepareConfirmation(new AbortController().signal);
  const before = session.adapter.describe();
  const revision = session.contextRevision.value;
  const presentation = structuredClone(prepared.presentation);
  const Host = defineComponent({
    setup() {
      // A session-owned editor must not borrow the unrelated outer language.
      provideLanguageContext(otherLanguage);
      return () => h(PageCompositionEditor, { session });
    },
  });
  const wrapper = mount(Host, { global: { stubs: workspaceStubs() } });
  try {
    await flushPromises();
    expect(wrapper.text()).toContain('Save and activate');
    expect(wrapper.text()).not.toContain('保存并生效');
    expect(session.editorModeOptions.value[0]!.label).toBe('Field mode');
    expect(otherSession.editorModeOptions.value[0]!.label).toBe('字段模式');
    // Drain both editors' queued previews before measuring requests attributable to a language change.
    await vi.advanceTimersByTimeAsync(500);
    expect(session.previewLoading.value || otherSession.previewLoading.value).toBe(false);
    const count = requests.length;
    language.setLanguage('zh-CN');
    await flushPromises();
    await vi.advanceTimersByTimeAsync(500);
    expect(wrapper.text()).toContain('保存并生效');
    expect(session.contextRevision.value).toBe(revision);
    expect(session.adapter.describe().list).toEqual(before.list);
    expect(prepared.presentation).toEqual(presentation);
    expect(prepared.isCurrent()).toBe(true);
    expect(requests).toHaveLength(count);
    language.setLanguage('en');
    await flushPromises();
    await vi.advanceTimersByTimeAsync(500);
    expect(requests).toHaveLength(count);
    expect(wrapper.text()).toContain('Save and activate');
    expect(session.adapter.describe().list).toMatchObject([{ properties: { label: '业务填写标题' } }]);
    session.adapter.prepare({ list: [{ fieldName: 'title', properties: { label: '后续修改' } }] })();
    expect(prepared.isCurrent()).toBe(false);
  } finally {
    wrapper.unmount();
    session.dispose();
    otherSession.dispose();
  }
});

it('relocalizes a failed summary catalog safely without another request or a candidate change', async () => {
  const language = createLanguageContext({ languageTag: 'en' });
  const requests: HttpRequestOptions[] = [];
  const base = publicationFlowHttp(requests);
  const http: HttpClient = {
    request: async (options) => {
      if (options.path.endsWith('/page-query-summary-catalog')) {
        requests.push(options);
        throw new AppError('SECRET DATABASE DETAIL', { code: 'INTERNAL_ERROR', status: 500 });
      }
      return base.request(options);
    },
  };
  const workspace = createPageCompositionWorkspace(
    http,
    () => 'identity',
    () => true,
    undefined,
    undefined,
    language,
  );
  const session = workspace.session('education.exam');
  try {
    await flushPromises();
    await session.loadSummaryCatalog(true);
    const original = session.adapter.describe().list;
    const count = requests.length;
    expect(session.summaryCatalogError.value).not.toContain('SECRET');
    expect(session.summaryCatalogError.value).toBe('A system error prevented the operation from completing');
    language.setLanguage('zh-CN');
    expect(session.summaryCatalogError.value).toBe('系统异常，操作未完成');
    expect(requests).toHaveLength(count);
    expect(session.adapter.describe().list).toEqual(original);
  } finally {
    session.dispose();
  }
});
