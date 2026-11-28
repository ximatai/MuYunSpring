import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, describe, expect, it } from 'vitest';
import { defineComponent, h, isRef, ref, shallowRef, type Ref } from 'vue';
import ModulePageHost from '@/dynamic-page-runtime/ModulePageHost.vue';
import { provideCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import {
  configureModuleContext,
  createHttpClient,
  provideModuleContextConfig,
  type HttpClient,
} from '@muyun/web-core';
import type { CurrentUser } from '@muyun/web-contracts';

const descriptor = {
  pageType: 'dynamic-module' as const,
  openMode: 'dynamic-runner' as const,
  hostType: 'module-page-host' as const,
  tabPolicy: { identity: 'by-menu' as const },
  target: { moduleAlias: 'crm.customer', pageMode: 'LIST' as const },
};

const tenantExplorerStub = defineComponent({
  name: 'TenantScopeExplorer',
  props: ['context', 'selectedId', 'disabled'],
  emits: ['select', 'deselect', 'loaded', 'refresh'],
  template: '<section />',
});
const pageNavigatorStub = defineComponent({
  name: 'PageNavigatorExplorer',
  props: ['level', 'scopeSubtitle'],
  emits: ['select', 'deselect', 'loaded'],
  template: '<section />',
});
const listStub = defineComponent({
  name: 'RecordQueryListPanel',
  props: ['context', 'ready'],
  emits: ['action'],
  template: '<section />',
});
const flatListStub = defineComponent({
  name: 'CrudRecordListExplorer',
  props: ['context'],
  template: '<section />',
});
const treeListStub = defineComponent({
  name: 'TreeRecordExplorer',
  props: ['context'],
  template: '<section />',
});
const workspaceStub = defineComponent({
  name: 'ManagementWorkspace',
  props: ['explorerCount'],
  template: '<section><slot /></section>',
});
const explorerColumnStub = defineComponent({
  name: 'ManagementExplorerColumn',
  template: '<aside><slot /></aside>',
});
const flatLayoutStub = defineComponent({
  name: 'StaticManagementLayout',
  props: ['navigatorCount'],
  template: '<section><slot name="navigator" :index="0" /><slot name="explorer" /><slot /></section>',
});
const actionBarStub = defineComponent({
  name: 'RecordActionBar',
  emits: ['action'],
  template: '<section />',
});
const detailActionsStub = defineComponent({
  name: 'ModuleRecordDetailActions',
  emits: ['cancel'],
  template: '<section />',
});

const pageTemplates = ['LIST_DETAIL_CARD', 'FLAT_MANAGEMENT', 'TREE_MANAGEMENT'] as const;
type PageTemplate = (typeof pageTemplates)[number];

function runtime(
  template: PageTemplate = 'LIST_DETAIL_CARD',
  actions: Array<Record<string, unknown>> = [],
  navigator: 'NONE' | 'SINGLE' | 'NESTED' = 'NONE',
) {
  return {
    moduleAlias: 'crm.customer',
    tenantRequired: true,
    capabilities: [],
    abilities: ['crud'],
    actions,
    uiDescriptor: {
      schemaVersion: '1',
      moduleAlias: 'crm.customer',
      page: {
        template,
        ...(navigator !== 'NONE'
          ? {
              navigator: {
                contextBindings:
                  navigator === 'NESTED'
                    ? [
                        {
                          source: 'NAVIGATOR',
                          sourceKey: 'project',
                          target: 'NAVIGATOR_QUERY',
                          targetKey: 'projectId',
                          targetNavigatorLevelKey: 'task',
                        },
                      ]
                    : [],
                levels: [
                  {
                    key: 'project',
                    kind: 'MICRO_LIST',
                    sourceModuleAlias: 'pm.project',
                    title: '项目',
                  },
                  ...(navigator === 'NESTED'
                    ? [
                        {
                          key: 'task',
                          kind: 'MICRO_LIST',
                          sourceModuleAlias: 'pm.task',
                          title: '任务',
                        },
                      ]
                    : []),
                ],
              },
            }
          : {}),
        list: { fields: { viewCode: 'list', viewKind: 'LIST', fields: [] } },
        detail: { editor: { viewCode: 'form', viewKind: 'FORM', fields: [] } },
      },
    },
  };
}

function render(currentUser: CurrentUser | Ref<CurrentUser | undefined>, transport?: Ref<HttpClient>) {
  return mount(
    defineComponent({
      setup: () => {
        provideCurrentUserContext(isRef(currentUser) ? currentUser : ref(currentUser));
        if (transport)
          provideModuleContextConfig({
            get http() {
              return transport.value;
            },
          });
        return () => h(ModulePageHost, { descriptor });
      },
    }),
    {
      global: {
        stubs: {
          ManagementWorkspace: workspaceStub,
          ManagementExplorerColumn: explorerColumnStub,
          StaticManagementLayout: flatLayoutStub,
          TenantScopeExplorer: tenantExplorerStub,
          PageNavigatorExplorer: pageNavigatorStub,
          RecordQueryListPanel: listStub,
          CrudRecordListExplorer: flatListStub,
          TreeRecordExplorer: treeListStub,
          RecordExplorerPanel: { template: '<section><slot /><slot name="actions" /></section>' },
          RecordActionBar: actionBarStub,
          ModuleRecordDetailActions: detailActionsStub,
          RecordDetailPanel: { template: '<section><slot /><slot name="actions" /></section>' },
        },
      },
    },
  );
}

describe('ModulePageHost tenant scope', () => {
  const originalFetch = globalThis.fetch;
  afterEach(() => {
    globalThis.fetch = originalFetch;
    sessionStorage.clear();
  });

  const tenantUsers = [
    {
      label: 'tenant administrator',
      currentUser: {
        userId: 'tenant-admin-1',
        username: 'tenant-admin',
        tenantId: 'tenant-login',
        organizationId: 'org-1',
        system: false,
      },
    },
    {
      label: 'ordinary tenant user',
      currentUser: {
        userId: 'tenant-user-1',
        username: 'tenant-user',
        tenantId: 'tenant-login',
        organizationId: 'org-2',
        system: false,
      },
    },
  ] satisfies Array<{ label: string; currentUser: CurrentUser }>;

  it.each(tenantUsers.flatMap((user) => pageTemplates.map((template) => ({ ...user, template }))))(
    'binds the logged-in tenant for $label on $template without a tenant selector or empty tenant column',
    async ({ currentUser, template }) => {
      const requests: Request[] = [];
      globalThis.fetch = async (input, init) => {
        const request = new Request(input, init);
        requests.push(request);
        if (request.url.endsWith('/platform.module/crm.customer/context'))
          return Response.json(runtime(template));
        if (request.url.endsWith('/crm.customer/query'))
          return Response.json({
            records: [],
            total: 0,
            pageNum: 1,
            pageSize: 20,
            pages: 0,
            totalKnown: true,
          });
        throw new Error(`Unexpected request: ${request.url}`);
      };
      configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
      const wrapper = render(currentUser);
      await flushPromises();

      expect(wrapper.findComponent(tenantExplorerStub).exists()).toBe(false);
      expect(wrapper.findAllComponents(explorerColumnStub)).toHaveLength(
        template === 'TREE_MANAGEMENT' ? 1 : 0,
      );
      if (template === 'FLAT_MANAGEMENT') {
        expect(wrapper.findComponent(flatLayoutStub).props('navigatorCount')).toBe(0);
      } else {
        expect(wrapper.findComponent(workspaceStub).props('explorerCount')).toBe(
          template === 'TREE_MANAGEMENT' ? 1 : 0,
        );
      }

      const querySurface = wrapper.findComponent({
        name:
          template === 'LIST_DETAIL_CARD'
            ? 'RecordQueryListPanel'
            : template === 'FLAT_MANAGEMENT'
              ? 'CrudRecordListExplorer'
              : 'TreeRecordExplorer',
      });
      expect(querySurface.exists()).toBe(true);
      await querySurface.props('context').crud.query();
      expect(
        requests
          .find((request) => request.url.endsWith('/crm.customer/query'))
          ?.headers.get('X-MuYun-Tenant-Id'),
      ).toBe(currentUser.tenantId);
      expect(requests.some((request) => request.url.includes('/iam.tenant/'))).toBe(false);
      wrapper.unmount();
    },
  );

  it('omits the fixed login tenant while preserving upstream navigator subtitles', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/crm.customer/context'))
        return Response.json(runtime('LIST_DETAIL_CARD', [], 'NESTED'));
      if (request.url.endsWith('/platform.module/pm.project/reference-context'))
        return Response.json({ moduleAlias: 'pm.project', capabilities: [], actions: [] });
      if (request.url.endsWith('/platform.module/pm.task/reference-context'))
        return Response.json({ moduleAlias: 'pm.task', capabilities: [], actions: [] });
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = render({
      userId: 'tenant-user-1',
      username: 'tenant-user',
      tenantId: 'tenant-login',
      system: false,
    });
    await flushPromises();

    let navigators = wrapper.findAllComponents(pageNavigatorStub);
    expect(navigators).toHaveLength(2);
    expect(navigators[0]!.props('scopeSubtitle')).toBeUndefined();
    expect(navigators[1]!.props('scopeSubtitle')).toBeUndefined();

    navigators[0]!.vm.$emit('select', { id: 'project-a', title: '甲项目' });
    await flushPromises();

    navigators = wrapper.findAllComponents(pageNavigatorStub);
    expect(navigators[1]!.props('scopeSubtitle')).toBe('项目：甲项目');
    wrapper.unmount();
  });

  it('does not expose tenant selection to a non-system identity without a tenant id', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/crm.customer/context')) return Response.json(runtime());
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = render({ userId: 'tenant-user-1', username: 'tenant-user', system: false });
    await flushPromises();

    expect(wrapper.findComponent(tenantExplorerStub).exists()).toBe(false);
    expect(wrapper.findComponent(workspaceStub).props('explorerCount')).toBe(0);
    wrapper.unmount();
  });

  it('keeps the selected tenant visible for a system identity', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/crm.customer/context'))
        return Response.json(runtime('LIST_DETAIL_CARD', [], 'SINGLE'));
      if (request.url.endsWith('/platform.module/iam.tenant/reference-context'))
        return Response.json({ moduleAlias: 'iam.tenant', capabilities: [], actions: [] });
      if (request.url.endsWith('/platform.module/pm.project/reference-context'))
        return Response.json({ moduleAlias: 'pm.project', capabilities: [], actions: [] });
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });

    const wrapper = render({ userId: 'system-user-1', username: 'system-user', system: true });
    await flushPromises();
    wrapper.findComponent(tenantExplorerStub).vm.$emit('select', { id: 'tenant-a', title: '甲租户' });
    await flushPromises();

    const navigator = wrapper.findComponent(pageNavigatorStub);
    expect(navigator.exists()).toBe(true);
    expect(navigator.props('scopeSubtitle')).toBe('租户：甲租户');
    wrapper.unmount();
    const restored = render({ userId: 'system-user-1', username: 'system-user', system: true });
    await flushPromises();
    restored
      .findComponent(tenantExplorerStub)
      .vm.$emit('loaded', [{ id: 'tenant-a', title: '甲租户' }], true, 2);
    await flushPromises();
    expect(restored.findComponent(tenantExplorerStub).props('selectedId')).toBe('tenant-a');
    restored.unmount();
    const unavailable = render({ userId: 'system-user-1', username: 'system-user', system: true });
    await flushPromises();
    unavailable
      .findComponent(tenantExplorerStub)
      .vm.$emit('loaded', [{ id: 'tenant-b', title: '乙租户' }], true, 2);
    await flushPromises();
    expect(unavailable.findComponent(tenantExplorerStub).props('selectedId')).toBeUndefined();
    unavailable.unmount();
    const otherUser = render({ userId: 'another-user', username: 'another', system: true });
    await flushPromises();
    otherUser
      .findComponent(tenantExplorerStub)
      .vm.$emit('loaded', [{ id: 'tenant-a', title: '甲租户' }], true, 2);
    await flushPromises();
    expect(otherUser.findComponent(tenantExplorerStub).props('selectedId')).toBeUndefined();
    otherUser.unmount();
  });

  it.each(['identity', 'transport'] as const)(
    'revokes a selected system scope and its pending requests on %s change even while editing',
    async (change) => {
      const requests: Request[] = [];
      let finishOld!: (response: Response) => void;
      globalThis.fetch = async (input, init) => {
        const request = new Request(input, init);
        requests.push(request);
        if (request.url.endsWith('/platform.module/crm.customer/context'))
          return Response.json(runtime('LIST_DETAIL_CARD', [{ actionCode: 'create', authorized: true }]));
        if (request.url.endsWith('/platform.module/iam.tenant/reference-context'))
          return Response.json({ moduleAlias: 'iam.tenant', capabilities: [], actions: [] });
        if (request.url.endsWith('/crm.customer/query'))
          return new Promise<Response>((resolve) => {
            finishOld = resolve;
          });
        throw new Error(`Unexpected request: ${request.url}`);
      };
      const user = ref<CurrentUser | undefined>({ userId: 'system-a', system: true });
      const http = shallowRef<HttpClient>(createHttpClient({ baseUrl: 'http://api.local', token: 'first' }));
      const wrapper = render(user, http);
      try {
        await flushPromises();
        const oldExplorer = wrapper.getComponent(tenantExplorerStub);
        const oldDirectory = oldExplorer.props('context');
        oldExplorer.vm.$emit('select', { id: 'tenant-a', title: '甲租户' });
        await flushPromises();
        const oldList = wrapper.getComponent(listStub);
        const oldBusiness = oldList.props('context');
        const pending = expect(oldBusiness.crud.query()).rejects.toMatchObject({ name: 'AbortError' });
        const request = requests.find((item) => item.url.endsWith('/crm.customer/query'))!;
        expect(request.headers.get('X-MuYun-Tenant-Id')).toBe('tenant-a');
        oldList.vm.$emit('action', { key: 'create', actionCode: 'create' });
        await flushPromises();
        expect(wrapper.getComponent(tenantExplorerStub).props('disabled')).toBe(true);

        if (change === 'identity') user.value = { userId: 'system-b', system: true };
        else http.value = createHttpClient({ baseUrl: 'http://api.local', token: 'second' });
        await flushPromises();

        const explorer = wrapper.getComponent(tenantExplorerStub);
        expect(explorer.props('context')).not.toBe(oldDirectory);
        expect(explorer.props('selectedId')).toBeUndefined();
        expect(explorer.props('disabled')).toBe(false);
        expect(wrapper.getComponent(listStub).props('ready')).toBe(false);
        expect(request.signal.aborted).toBe(true);
        await expect(oldBusiness.crud.query()).rejects.toMatchObject({ name: 'AbortError' });
        await expect(
          oldDirectory.http.request({ method: 'POST', path: '/iam.tenant/navigator/reference/query' }),
        ).rejects.toMatchObject({ name: 'AbortError' });
        finishOld(Response.json({ records: [{ id: 'stale' }] }));
        await pending;
        expect(requests.filter((item) => item.url.endsWith('/crm.customer/query'))).toHaveLength(1);

        explorer.vm.$emit('select', { id: 'tenant-b', title: '乙租户' });
        await flushPromises();
        expect(wrapper.getComponent(tenantExplorerStub).props('selectedId')).toBe('tenant-b');
        expect(wrapper.getComponent(listStub).props('ready')).toBe(true);
        expect(requests.at(-1)?.headers.get('X-MuYun-Tenant-Id')).toBe('tenant-b');
        if (change === 'transport')
          expect(requests.at(-1)?.headers.get('Authorization')).toBe('Bearer second');
      } finally {
        wrapper.unmount();
      }
    },
  );

  it('does not replace an editing tenant session and allows the next selection after cancel', async () => {
    globalThis.fetch = async (input) => {
      const request = new Request(input);
      if (request.url.endsWith('/platform.module/crm.customer/context'))
        return Response.json(runtime('LIST_DETAIL_CARD', [{ actionCode: 'create', authorized: true }]));
      if (request.url.endsWith('/crm.customer/query'))
        return Response.json({ records: [], total: 0, pageNum: 1, pageSize: 20, pages: 0, totalKnown: true });
      throw new Error(`Unexpected request: ${request.url}`);
    };
    configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
    const wrapper = render({ userId: 'admin', username: 'admin', system: true });
    await flushPromises();

    let tenant = wrapper.findComponent({ name: 'TenantScopeExplorer' });
    tenant.vm.$emit('select', { id: 'tenant-a', title: '甲租户' });
    await flushPromises();
    tenant = wrapper.findComponent({ name: 'TenantScopeExplorer' });
    wrapper
      .findComponent({ name: 'RecordQueryListPanel' })
      .vm.$emit('action', { key: 'create', actionCode: 'create' });
    await flushPromises();
    expect(tenant.props('disabled')).toBe(true);

    tenant.vm.$emit('select', { id: 'tenant-b', title: '乙租户' });
    await flushPromises();
    expect(wrapper.findComponent({ name: 'TenantScopeExplorer' }).props('selectedId')).toBe('tenant-a');

    wrapper.findComponent({ name: 'ModuleRecordDetailActions' }).vm.$emit('cancel');
    await flushPromises();
    tenant = wrapper.findComponent({ name: 'TenantScopeExplorer' });
    expect(tenant.props('disabled')).toBe(false);
    tenant.vm.$emit('select', { id: 'tenant-b', title: '乙租户' });
    await flushPromises();
    expect(wrapper.findComponent({ name: 'TenantScopeExplorer' }).props('selectedId')).toBe('tenant-b');
    wrapper.unmount();
  });
});
