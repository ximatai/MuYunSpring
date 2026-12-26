import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, expect, it, vi } from 'vitest';
import { defineComponent, h } from 'vue';
import { provideWorkbenchNavigation } from '@muyun/platform-workbench';
import type { ModulePageDrawerContext, ModulePageRecordActionContext } from '@muyun/dynamic-page-runtime';
import type { PersonRoles, Role, RoleAssignmentType } from '@muyun/web-contracts';
import { confirmAction, UiCheckbox, UiInput, UiModal, UiSelect } from '@muyun/vue-ui-antdv';
import RoleMembersPanel from '@/views/RoleMembersPanel.vue';
import RoleTenantPicker from '@/views/RoleTenantPicker.vue';
import RoleMemberPicker from '@/views/RoleMemberPicker.vue';
import { personRoleActions } from '@/platform-admin-runtime/role/personRoleActions';
import { permissionQueryWorkspaceView } from '@/views/permissionQueryWorkspaceView';
import PersonRolesDrawer from '@/platform-admin-runtime/role/PersonRolesDrawer.vue';
import { createRoleGrantClient } from '@/views/roleGrantClient';
import { roleHttp, assignment } from './roleFixtures';

vi.mock('@muyun/vue-ui-antdv', async (load) => ({
  ...(await load<typeof import('@muyun/vue-ui-antdv')>()),
  confirmAction: vi.fn(async () => true),
}));
const cleanup: (() => void)[] = [];
afterEach(() => {
  cleanup.splice(0).forEach((f) => f());
  document.body.replaceChildren();
  vi.clearAllMocks();
});

async function click(wrapper: VueWrapper, name: string) {
  const button = wrapper.findAll('button').find((b) => b.text() === name);
  expect(button).toBeDefined();
  await button!.trigger('click');
  await flushPromises();
}
async function roster(fields: Role = {}) {
  const { http, requests } = roleHttp();
  const wrapper = mount(RoleMembersPanel, {
    props: {
      role: { version: 4, title: '销售负责人', assignmentType: 'employment', ...fields, id: 'sales' },
      client: createRoleGrantClient(http),
      readonly: false,
    },
    attachTo: document.body,
    global: { stubs: { RoleTenantPicker: true } },
  });
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  return { wrapper, requests };
}

it('collects position IDs for one-job and multi-job employees and preserves pending removals across filters', async () => {
  const { wrapper, requests } = await roster();
  await click(wrapper, '移除');
  await click(wrapper, '添加成员');
  const picker = wrapper.getComponent(RoleMemberPicker);
  const positions = picker.findAllComponents(UiCheckbox);
  expect(positions).toHaveLength(3);
  expect(positions[0]!.props('disabled')).toBe(true);
  expect(positions[1]!.text()).toContain('渠道经理');
  expect(positions[2]!.text()).toContain('李四');
  expect(document.body.textContent).toContain('暂无有效任职');
  positions[1]!.vm.$emit('change', true);
  positions[2]!.vm.$emit('change', true);
  await flushPromises();
  picker.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
  expect(wrapper.text()).toContain('新增 2 · 移除 1');
  wrapper.getComponent(UiInput).vm.$emit('update:value', '李四');
  await flushPromises();
  expect(wrapper.findAll('.row')).toHaveLength(1);
  expect(requests.filter((r) => r.method === 'POST' && r.path.endsWith('-members'))).toHaveLength(0);
  await click(wrapper, '保存成员变更');
  expect(requests.find((r) => r.method === 'POST' && r.path.endsWith('-members'))?.body).toEqual({
    version: 4,
    changes: [
      { roleId: 'sales', subjectId: 'pos2' },
      { roleId: 'sales', subjectId: 'pos3' },
      { roleId: 'sales', subjectId: 'pos1', removeGrantId: 'grant1' },
    ],
  });
  expect(wrapper.emitted('dirty')?.at(-1)).toEqual([false]);
});

it('requires the target tenant before requesting a shared roster and locks it while the draft is dirty', async () => {
  const { wrapper, requests } = await roster({ ownerScopeType: 'platform', sharePolicy: 'platform' });
  expect(requests).toEqual([]);
  const picker = wrapper.getComponent(RoleTenantPicker);
  picker.vm.$emit('update:value', 'tenant-A');
  await flushPromises();
  expect(requests[0]?.query).toEqual({ targetTenantId: 'tenant-A' });
  await click(wrapper, '移除');
  expect(picker.props('disabled')).toBe(true);
  await click(wrapper, '保存成员变更');
  expect(requests.find((r) => r.method === 'POST')?.query).toEqual({ targetTenantId: 'tenant-A' });
  expect(picker.props('disabled')).toBe(false);
  const other = await roster({ ownerScopeType: 'platform', sharePolicy: 'private' });
  expect(other.wrapper.text()).toContain('平台私有角色不能分配');
  expect(other.requests).toEqual([]);
});

it.each(['account', 'employment'] as const)(
  'edits only the permitted %s assignments in the person drawer',
  async (type: RoleAssignmentType) => {
    const id = type === 'account' ? 'user1' : 'e1';
    const moduleAlias = type === 'account' ? 'iam.user' : 'iam.employee';
    const path = `/${moduleAlias}/${id}/roles`;
    const subject = { ...assignment().subject, id: type === 'account' ? id : 'pos1' };
    const person: PersonRoles = {
      tenantId: 't',
      userId: 'user1',
      subjects: [subject],
      choices: [
        { id: 'sales', title: '销售负责人', roleKind: 'standard', ownerScopeType: 'tenant' },
        {
          id: 'second',
          title: '销售支持',
          roleKind: type === 'employment' ? 'group' : 'standard',
          ownerScopeType: 'tenant',
        },
      ],
      assignments: [
        assignment({ type, subject }),
        assignment({ type, subject, grantId: 'directory', source: 'directory' }),
        assignment({ type, subject, grantId: 'via', groupId: 'region', groupTitle: '华东销售组' }),
        assignment({
          type,
          subject,
          grantId: 'managed',
          roleId: 'admin',
          roleTitle: '系统管理员',
          systemManaged: true,
        }),
        assignment({
          type: type === 'account' ? 'employment' : 'account',
          roleTitle: '跨来源角色',
          grantId: 'alt',
        }),
      ],
    };
    const { http, requests } = roleHttp((req) =>
      req.path === path ? (req.method === 'POST' ? 2 : person) : undefined,
    );
    const operation = vi.fn<ModulePageDrawerContext['setOperation']>();
    const close = vi.fn<ModulePageDrawerContext['setBeforeClose']>();
    const refresh = vi.fn();
    const block = vi.fn();
    const context = {
      record: { id, tenantId: 't' },
      module: { moduleAlias, http, can: () => true },
      setOperation: operation,
      setBeforeClose: close,
      refreshDetailExtensions: refresh,
      setCloseBlocked: block,
    } as unknown as ModulePageDrawerContext;
    const wrapper = mount(PersonRolesDrawer, { props: { context }, attachTo: document.body });
    cleanup.push(() => wrapper.unmount());
    await flushPromises();
    expect(wrapper.getComponent(UiSelect).props('value')).toEqual(['sales']);
    expect(wrapper.findAll('.origin')).toHaveLength(4);
    for (const label of ['目录同步', '华东销售组', '系统维护', '跨来源角色'])
      expect(wrapper.text()).toContain(label);
    wrapper.getComponent(UiSelect).vm.$emit('update:value', ['second']);
    await flushPromises();
    expect(operation.mock.lastCall?.[0]?.summary).toContain('2');
    vi.mocked(confirmAction).mockResolvedValueOnce(false);
    expect(await close.mock.lastCall?.[0]?.()).toBe(false);
    expect(requests).toHaveLength(1);
    await operation.mock.lastCall![0]!.actions.find((a) => a.key === 'save')!.run();
    await flushPromises();
    expect(requests.filter((r) => r.method === 'POST').map((r) => r.body)).toEqual([
      {
        changes: [
          { subjectId: subject.id, roleId: 'sales', removeGrantId: 'grant1' },
          { subjectId: subject.id, roleId: 'second' },
        ],
      },
    ]);
    expect(refresh).toHaveBeenCalledOnce();
    expect(block.mock.calls).toEqual([[true], [false]]);
    expect(await close.mock.lastCall?.[0]?.()).toBe(true);
  },
);

it('opens an inspection tab in the selected membership tenant', async () => {
  const { http } = roleHttp();
  const openPage = vi.fn();
  const wrapper = mount(
    defineComponent({
      setup() {
        provideWorkbenchNavigation({ openPage } as never);
        return () =>
          h(RoleMembersPanel, {
            role: { id: 'sales', title: '销售负责人', assignmentType: 'employment', tenantId: 't1' },
            client: createRoleGrantClient(http),
            readonly: true,
            canInspect: true,
          });
      },
    }),
  );
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  await click(wrapper, '权限查询');
  expect(openPage).toHaveBeenCalledWith(
    expect.objectContaining({
      target: expect.objectContaining({
        moduleAlias: 'iam.permission_query',
        query: expect.objectContaining({ userId: 'user1', tenantId: 't1' }),
      }),
    }),
  );
});
it.each(['iam.user', 'iam.employee'])(
  'guards the %s detail shortcuts and opens the linked account in its own tenant',
  async (moduleAlias) => {
    const { http, requests } = roleHttp((req) =>
      req.path === '/iam.employee/e1/roles' ? { userId: 'user1', tenantId: 't1' } : undefined,
    );
    const can = vi.fn(() => false);
    const openDrawer = vi.fn();
    const openWorkspaceTab = vi.fn();
    const record = moduleAlias === 'iam.employee' ? { id: 'e1' } : { id: 'user1', tenantId: 't1' };
    const context = {
      module: { http, can, moduleAlias },
      record,
      openDrawer,
      openWorkspaceTab,
    } as unknown as ModulePageRecordActionContext;
    const [assign, inspect] = personRoleActions;
    await assign!.run(context);
    await inspect!.run(context);
    expect(openDrawer).not.toHaveBeenCalled();
    expect(openWorkspaceTab).not.toHaveBeenCalled();
    expect(requests).toHaveLength(0);
    can.mockReturnValue(true);
    await assign!.run(context);
    await inspect!.run(context);
    expect(can).toHaveBeenCalledWith('manageRoles', record.id);
    expect(openDrawer).toHaveBeenCalledWith(expect.objectContaining({ component: PersonRolesDrawer }));
    expect(openWorkspaceTab).toHaveBeenCalledWith(permissionQueryWorkspaceView, {
      userId: 'user1',
      tenantId: 't1',
    });
    expect(requests.map((r) => r.path)).toEqual(
      moduleAlias === 'iam.employee' ? ['/iam.employee/e1/roles'] : [],
    );
    expect(inspect!.state?.({ ...record, enabled: false })).toEqual({ visible: false });
    for (const action of personRoleActions) {
      expect(
        action.state?.({ id: 'system' }, { module: context.module, currentUser: { system: true } as never }),
      ).toEqual({ visible: moduleAlias !== 'iam.user' });
    }
  },
);
