import { describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, shallowMount } from '@vue/test-utils';
import { defineComponent, h, KeepAlive, nextTick, ref } from 'vue';
import { createAssistantSurfaceRegistry, provideAssistantSurfaceHost } from '@/web-core';
import { createBusinessRuleWorkspace } from '@/views/businessRuleWorkspace';
import { createConfigurationWorkspace } from '@/app/configurationWorkspace';
import {
  createPageCompositionWorkspace,
  providePageCompositionWorkspace,
} from '@/views/pageCompositionWorkspace';
import {
  createModuleMenuWorkspace,
  provideModuleMenuWorkspace,
} from '@/platform-admin-runtime/module-menu/moduleMenuWorkspace';
import ModuleRuntimeActivationStatus from '@/views/ModuleRuntimeActivationStatus.vue';
import ModuleGovernanceView from '@/views/ModuleGovernanceView.vue';
import MetadataOrchestrationView from '@/views/MetadataOrchestrationView.vue';
import ModuleExperienceProfileOverview from '@/views/ModuleExperienceProfileOverview.vue';
import BusinessRuleGovernanceSurface from '@/views/BusinessRuleGovernanceSurface.vue';
import ModuleBusinessPreview from '@/views/ModuleBusinessPreview.vue';
import CodeConfigurationView from '@/views/CodeConfigurationView.vue';
import PageCompositionWorkspace from '@/views/PageCompositionWorkspace.vue';
import { RecordDetailPanel } from '@/platform-components';
import type { ModuleGovernanceTab } from '@/views/moduleGovernanceWorkspaceView';

const KeepAlivePassthrough = defineComponent({ template: '<slot />' });
const mountGovernanceView = (props: {
  moduleAlias: string;
  moduleTitle?: string;
  governanceTab?: ModuleGovernanceTab;
}) =>
  shallowMount(ModuleGovernanceView, {
    props,
    global: { stubs: { KeepAlive: KeepAlivePassthrough } },
  });

function mountEditorWorkspace(initial: ModuleGovernanceTab) {
  const workspace = createConfigurationWorkspace();
  const moduleAlias = 'education.exam';
  const identity = () => 'admin';
  const enabled = () => true;
  const http = {
    request: vi.fn().mockImplementation(async ({ path }) => {
      if (path.endsWith('/context'))
        return {
          title: '考试',
          actions: [{ actionCode: 'create', authorized: true }],
          uiDescriptor: { page: { template: 'management' } },
        };
      if (path === '/platform.menu_scheme/query')
        return { records: [{ id: 'admin', title: '管理菜单' }], total: 1 };
      if (path.endsWith('/business-rules'))
        return { moduleAlias, baselineFingerprint: 'base', editableFields: [], childFields: [], rules: [] };
      if (path.endsWith('/ui-controls')) return { baselineFingerprint: 'ui', forms: [], rules: [] };
      return { records: [] };
    }),
  };
  const pages = workspace.register((focus) =>
    createPageCompositionWorkspace(http, identity, enabled, undefined, focus),
  );
  const menus = workspace.register((focus) =>
    createModuleMenuWorkspace(http, identity, enabled, undefined, focus),
  );
  const rules = workspace.register((focus) =>
    createBusinessRuleWorkspace(http, identity, enabled, undefined, focus),
  );
  const registry = createAssistantSurfaceRegistry(identity, workspace.contribution.current);
  registry.activate('shell');
  const tab = ref(initial);
  const rendered = ref(true);
  const CachedPage = {
    setup: () => () => h(ModuleGovernanceView, { moduleAlias, governanceTab: tab.value }),
  };
  const wrapper = mount(
    {
      setup() {
        providePageCompositionWorkspace(pages);
        provideModuleMenuWorkspace(menus);
        provideAssistantSurfaceHost({
          registry,
          activePageInstanceKey: () => 'shell',
          capabilities: () => workspace.contribution.capabilities(),
        });
        return () => h(KeepAlive, null, () => (rendered.value ? h(CachedPage) : null));
      },
    },
    {
      global: {
        stubs: {
          RecordRelationTabs: true,
          ModuleRuntimeActivationStatus: true,
          PageCompositionEditor: true,
          ModuleMenuEditor: true,
        },
      },
    },
  );
  return {
    wrapper,
    registry,
    workspace,
    menus,
    pages,
    rules,
    moduleAlias,
    tab,
    rendered,
    dispose() {
      wrapper.unmount();
      workspace.dispose();
    },
  };
}

describe('ModuleGovernanceView', () => {
  it('keeps the visible menu editor in focus when reopening a cached module on a different tab', async () => {
    const { wrapper, registry, workspace, menus, pages, moduleAlias, tab, rendered, dispose } =
      mountEditorWorkspace('ui');
    try {
      await flushPromises();
      expect(workspace.active()).toBe(pages);
      const candidate = menus.session(moduleAlias);
      await candidate.load();
      menus.focus(candidate);
      // The shell hides the page while committing the new route. The cached host then
      // reactivates in the same update as the switch between governance tabs.
      rendered.value = false;
      await nextTick();
      rendered.value = true;
      tab.value = 'menu';
      await flushPromises();
      expect(wrapper.find('.module-menu-governance').exists()).toBe(true);
      expect(workspace.contribution.editor?.()).toMatchObject({ kind: 'menu', moduleAlias, visible: true });
      expect(menus.capabilities().map((item) => item.descriptor.code)).toContain('menu.prepare-add');
      const beforeEdit = registry.snapshot()!.token;
      await candidate.update({ title: '期末考试' });
      await expect(
        registry.invoke({ id: 'stale', code: 'rules.select-module', input: { moduleAlias } }, beforeEdit),
      ).rejects.toMatchObject({ name: 'StaleAssistantInvocationError' });
      const review = await candidate.prepare();
      expect(review.isCurrent()).toBe(true);
      tab.value = 'ui';
      await flushPromises();
      expect(workspace.contribution.editor?.()).toMatchObject({ kind: 'page', visible: true });
      expect(menus.capabilities().map((item) => item.descriptor.code)).not.toContain('menu.prepare-add');
      tab.value = 'menu';
      await flushPromises();
      expect(workspace.contribution.editor?.()).toMatchObject({ kind: 'menu', visible: true });
      expect(menus.describe()?.title).toBe('期末考试');
      expect(review.isCurrent()).toBe(false);
    } finally {
      dispose();
    }
  });

  it.each(['menu', 'ui'] as const)(
    'selects rules from the %s editor without treating lost focus as a page edit',
    async (initial) => {
      const { registry, rules, workspace, moduleAlias, dispose } = mountEditorWorkspace(initial);
      try {
        await flushPromises();
        expect(registry.snapshot()?.context.surface).toBe(
          initial === 'ui' ? 'page-composition' : 'module-menu',
        );
        const selected = await registry.invoke(
          { id: 'select', code: 'rules.select-module', input: { moduleAlias } },
          registry.snapshot()!.token,
          undefined,
          { readOnly: true },
        );
        expect(selected).toMatchObject({ contextChanged: false, readStateChanged: true });
        expect(workspace.active()).toBe(rules);
        expect(rules.session(moduleAlias).ready.value).toBe(true);
      } finally {
        dispose();
      }
    },
  );

  it('keeps one activation monitor mounted across every governance tab', async () => {
    const wrapper = mountGovernanceView({ moduleAlias: 'education.exam' });
    const status = () => wrapper.findComponent(ModuleRuntimeActivationStatus);
    expect(status().props('moduleAlias')).toBe('education.exam');
    for (const governanceTab of ['metadata', 'ui', 'rules'] as const) {
      await wrapper.setProps({ governanceTab });
      expect(status().props('moduleAlias')).toBe('education.exam');
      expect(wrapper.findAllComponents(ModuleRuntimeActivationStatus)).toHaveLength(1);
    }
    wrapper.unmount();
  });
  it('opens the operational business preview tab', () => {
    const wrapper = mountGovernanceView({ moduleAlias: 'education.exam', governanceTab: 'preview' });
    expect(wrapper.findComponent(ModuleBusinessPreview).props('moduleAlias')).toBe('education.exam');
    expect(wrapper.findComponent({ name: 'RecordRelationTabs' }).props('tabs')).toContainEqual({
      key: 'preview',
      title: '业务预览',
    });
  });

  it('keeps business code binding and rule configuration inside module governance', () => {
    const wrapper = mountGovernanceView({ moduleAlias: 'sales.invoice', governanceTab: 'codes' });
    expect(wrapper.findComponent(CodeConfigurationView).props()).toMatchObject({
      moduleAlias: 'sales.invoice',
      embedded: true,
    });
    expect(wrapper.findComponent({ name: 'RecordRelationTabs' }).props('tabs')).toContainEqual({
      key: 'codes',
      title: '业务编码',
    });
    wrapper.unmount();
  });

  it('opens business-rule governance in the same module-scoped workbench', () => {
    const wrapper = mountGovernanceView({ moduleAlias: 'education.exam', governanceTab: 'rules' });
    expect(wrapper.findComponent(BusinessRuleGovernanceSurface).props('moduleAlias')).toBe('education.exam');
    expect(wrapper.findComponent({ name: 'RecordRelationTabs' }).props('tabs')).toContainEqual({
      key: 'rules',
      title: '业务规则',
    });
  });
  it('starts with the existing overview surface and keeps its module scope', () => {
    const wrapper = mountGovernanceView({ moduleAlias: 'education.exam', moduleTitle: '考试管理' });

    expect(wrapper.findComponent(ModuleExperienceProfileOverview).props()).toMatchObject({
      moduleAlias: 'education.exam',
      moduleTitle: '考试管理',
    });
  });

  it('keeps the metadata and page-composer tabs governed', async () => {
    const wrapper = mountGovernanceView({ moduleAlias: 'education.exam', governanceTab: 'metadata' });

    expect(wrapper.findComponent(MetadataOrchestrationView).props()).toMatchObject({
      moduleAlias: 'education.exam',
    });
    expect(wrapper.findComponent(RecordDetailPanel).exists()).toBe(false);

    await wrapper.setProps({ governanceTab: 'ui' });
    expect(wrapper.findComponent(PageCompositionWorkspace).props()).toMatchObject({
      moduleAlias: 'education.exam',
    });
    expect(wrapper.findComponent(RecordDetailPanel).exists()).toBe(false);
  });
});

const { activationRequest } = vi.hoisted(() => ({ activationRequest: vi.fn() }));
vi.mock('@muyun/web-core', async (original) => ({
  ...(await original<typeof import('@muyun/web-core')>()),
  useModuleContext: () => ({ http: { request: activationRequest }, can: () => true }),
}));
vi.mock('@/platform-admin-runtime/pageRealtime', () => ({ usePageDataChangeHandler: vi.fn() }));

it.each(['FAILED', 'PENDING'] as const)(
  'updates the visible activation monitor to %s after a shared save without realtime',
  async (nextStatus) => {
    const { createMetadataWorkspace, provideMetadataWorkspace } = await import('@/views/metadataWorkspace');
    let status = 'ACTIVE';
    const rows = (records: unknown[]) => ({ records, pages: 1, totalKnown: true });
    activationRequest.mockImplementation(async ({ path }: { path: string }) => {
      if (path.endsWith('/runtime/activation'))
        return {
          moduleAlias: 'demo.order',
          status,
          desiredRevision: 2,
          installedRevision: status === 'ACTIVE' ? 2 : 1,
        };
      if (path.endsWith('/metadata-relations/query'))
        return rows([{ id: 'main', metadataId: 'meta', relationRole: 'main' }]);
      if (path.startsWith('/platform.metadata/view/'))
        return { id: 'meta', alias: 'order', title: '订单', version: 1 };
      if (path.endsWith('/fields/query')) return rows([]);
      if (path.endsWith('/field-properties')) return [];
      if (path.endsWith('/capabilities')) return { capabilities: [] };
      if (path.endsWith('/record-count')) return { recordCount: 0 };
      if (path === '/platform.field_spec/query')
        return rows([{ alias: 'string', title: '文本', enabled: true }]);
      if (path.endsWith('change-set-preview'))
        return {
          errors: [],
          warnings: [],
          fieldImpacts: [],
          schemaImpacts: [],
          orderImpacts: [],
          proposalFingerprint: 'checked',
        };
      if (path.endsWith('change-set-apply')) {
        status = nextStatus;
        return {};
      }
      throw new Error('Unexpected request ' + path);
    });
    const workspace = createMetadataWorkspace(
      { request: activationRequest },
      () => 'user',
      () => true,
    );
    const Host = defineComponent({
      setup() {
        provideMetadataWorkspace(workspace);
        return () => h(ModuleGovernanceView, { moduleAlias: 'demo.order' });
      },
    });
    const wrapper = mount(Host, {
      global: {
        stubs: {
          ModuleExperienceProfileOverview: true,
          RecordRelationTabs: true,
          UiActionButton: { template: '<button><slot /></button>' },
          UiPopover: { template: '<div><slot /><slot name="content" /></div>' },
        },
      },
    });
    try {
      await flushPromises();
      expect(wrapper.text()).not.toContain('生效失败');
      expect(wrapper.text()).not.toContain('正在应用修改');
      // The page subscribed before this shared session existed.
      const session = workspace.session('demo.order');
      workspace.focus(session);
      await session.ensureLoaded();
      session.adapter.prepareNewFieldDraft!({ title: '备注', fieldName: 'note', fieldSpecAlias: 'string' })();
      const confirmation = await session.adapter.prepareConfirmation!(new AbortController().signal);
      await confirmation.execute();
      await flushPromises();
      expect(wrapper.text()).toContain(nextStatus === 'FAILED' ? '生效失败' : '正在应用修改');
      expect(wrapper.text()).toContain('重试生效');
    } finally {
      wrapper.unmount();
      workspace.dispose();
      activationRequest.mockReset();
    }
  },
);
