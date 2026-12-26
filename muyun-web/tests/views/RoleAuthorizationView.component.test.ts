import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { afterEach, expect, it, vi } from 'vitest';
import {
  configureModuleContext,
  createHttpClient,
  createLanguageContext,
  provideLanguageContext,
} from '@muyun/web-core';
import RoleAuthorizationView from '@/views/RoleAuthorizationView.vue';

afterEach(() => vi.unstubAllGlobals());

it('updates column titles without losing the edited account permissions and scope defaults', async () => {
  const requests: string[] = [];
  const saves: unknown[] = [];
  vi.stubGlobal('fetch', async (input: RequestInfo | URL, init?: RequestInit) => {
    const path = new URL(String(input)).pathname;
    requests.push(path);
    if (path.startsWith('/iam.role/view/')) {
      return Response.json({
        id: 'role-1',
        title: '业务角色原名',
        roleKind: 'standard',
        assignmentType: 'account',
        version: 3,
        defaultReadScope: 'owner',
        defaultUpdateScope: 'owner',
        defaultDeleteScope: 'owner',
      });
    }
    if (path.includes('/authorizationModules/')) {
      return Response.json({ records: [{ moduleAlias: 'sales.customer', title: '客户' }] });
    }
    if (path.endsWith('/replace')) {
      saves.push(JSON.parse(String(init?.body)));
      return Response.json(1);
    }
    if (path.includes('/permissionMatrix/')) {
      return Response.json({
        modules: [
          {
            moduleAlias: 'sales.customer',
            actions: [
              {
                moduleAlias: 'sales.customer',
                actionCode: 'view',
                title: '业务动作原名',
                granted: false,
                dataAuth: true,
                defaultScopeCategory: 'READ',
              },
            ],
          },
        ],
      });
    }
    if (path.includes('/dataScopePolicyCatalog/')) {
      return Response.json({
        options: [
          { code: 'owner', title: '本人', allowedAsDefault: true },
          { code: 'roleDefault', title: '使用角色默认范围', allowedAsDefault: false },
          { code: 'member', title: '相关人', allowedAsDefault: true },
        ],
        referenceDependencies: [],
      });
    }
    return Response.json({ moduleAlias: 'iam.role', capabilities: [], actions: [], uiDescriptor: {} });
  });
  configureModuleContext({ httpFactory: () => createHttpClient({ baseUrl: 'http://api.local' }) });
  const language = createLanguageContext({ languageTag: 'en' });
  const table = defineComponent({
    name: 'UiDataTable',
    props: ['columns', 'rows'],
    setup(props, { slots }) {
      return () => h('section', slots.cell?.({ column: { key: 'granted' }, record: props.rows[0] }));
    },
  });
  const Harness = defineComponent({
    setup() {
      provideLanguageContext(language);
      return () => h(RoleAuthorizationView, { roleId: 'role-1' });
    },
  });
  const wrapper = mount(Harness, {
    global: {
      stubs: {
        RecordDetailPanel: {
          template: '<section><header><slot name="operation" /></header><slot /></section>',
        },
        RecordExplorerPanel: { template: '<section><slot /></section>' },
        UiDataTable: table,
        RecordTreeSelector: true,
        UiSelect: {
          name: 'UiSelect',
          props: ['value', 'options'],
          emits: ['update:value'],
          template: '<button class="scope" @click="$emit(\'update:value\', \'member\')">{{value}}</button>',
        },
        UiCheckbox: {
          emits: ['change'],
          template: '<button @click="$emit(\'change\', true)">edit</button>',
        },
        UiButton: { template: '<button><slot /></button>' },
      },
    },
  });
  try {
    await flushPromises();
    await flushPromises();
    const grid = wrapper.findComponent(table);
    expect(grid.exists()).toBe(true);
    const titles = () => grid.props('columns').map((column: { title: string }) => column.title);
    expect(titles()).toEqual(['Actions', 'Permissions', 'Data scope']);
    const rows = grid.props('rows');
    await grid.find('button').trigger('click');
    expect(wrapper.findAll('button.scope')).toHaveLength(3);
    expect(wrapper.getComponent({ name: 'UiSelect' }).props('options')).toEqual([
      { value: 'owner', label: '本人' },
      { value: 'member', label: '相关人' },
    ]);
    await wrapper.find('button.scope').trigger('click');
    const loadedRequests = [...requests];
    language.setLanguage('zh-CN');
    await flushPromises();
    expect(titles()).toEqual(['动作', '授权', '数据范围']);
    expect(grid.props('rows')).toBe(rows);
    expect(rows[0]).toMatchObject({
      actionCode: 'view',
      title: '业务动作原名',
      granted: true,
      dataScopePolicy: 'roleDefault',
    });
    language.setLanguage('en');
    await flushPromises();
    expect(titles()).toEqual(['Actions', 'Permissions', 'Data scope']);
    expect(grid.props('rows')).toBe(rows);
    expect(wrapper.findAll('button.scope').map((button) => button.text())).toEqual([
      'member',
      'owner',
      'owner',
    ]);
    expect(requests).toEqual(loadedRequests);
    const confirm = wrapper.get('header button');
    await confirm.trigger('click');
    await flushPromises();
    expect(saves).toEqual([
      {
        version: 3,
        defaults: { read: 'member', update: 'owner', delete: 'owner' },
        actions: [
          {
            moduleAlias: 'sales.customer',
            actionCode: 'view',
            granted: true,
            dataScopePolicy: 'roleDefault',
          },
        ],
      },
    ]);
    expect(confirm.attributes('disabled')).toBeDefined();
    await wrapper.findAll('button.scope')[1].trigger('click');
    await confirm.trigger('click');
    await flushPromises();
    expect(saves[1]).toEqual({
      version: 4,
      defaults: { read: 'member', update: 'member', delete: 'owner' },
      actions: [],
    });
  } finally {
    wrapper.unmount();
  }
});
