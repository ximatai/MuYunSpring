import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h, ref } from 'vue';
import { afterEach, expect, it } from 'vitest';
import { provideModuleContextConfig, provideLanguageContext, createLanguageContext } from '@muyun/web-core';
import { UiInput, UiSelect } from '@muyun/vue-ui-antdv';
import { provideCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import PermissionQueryView from '@/views/PermissionQueryView.vue';
import RoleTenantPicker from '@/views/RoleTenantPicker.vue';
import { roleHttp, overview, explanation } from './roleFixtures';

const cleanup: (() => void)[] = [];
afterEach(() => {
  cleanup.splice(0).forEach((f) => f());
  document.body.replaceChildren();
});
async function setup(
  system = false,
  initial: { userId?: string; tenantId?: string } = { userId: 'user1', tenantId: 'tenant1' },
  handle?: Parameters<typeof roleHttp>[0],
) {
  const { http, requests } = roleHttp(handle);
  const props = ref(initial);
  const language = createLanguageContext({ languageTag: 'zh-CN' });
  const wrapper = mount(
    defineComponent({
      setup() {
        provideModuleContextConfig({ http });
        provideLanguageContext(language);
        provideCurrentUserContext(ref({ userId: 'admin', system, tenantId: system ? undefined : 'tenant1' }));
        return () => h(PermissionQueryView, props.value);
      },
    }),
    { attachTo: document.body, global: { stubs: { RoleTenantPicker: true } } },
  );
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  return { wrapper, requests, language, props };
}

it('opens a person in the active tenant and inspects an action without executing it', async () => {
  const { wrapper, requests, language } = await setup();
  expect(wrapper.text()).toContain('华东销售组');
  expect(requests[0]?.path).toBe('/iam.permission_query/overview/user1');
  expect(wrapper.get('.source').text()).toContain('华东分公司 / 销售部 / 客户经理');
  expect(requests[0]?.headers?.['X-MuYun-Tenant-Id']).toBeUndefined();
  await wrapper
    .findAll('.entry')
    .find((row) => row.text().includes('查看'))!
    .get('button')
    .trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('通过角色获得此动作');
  expect(wrapper.text()).toContain('未指定记录');
  expect(wrapper.text()).toContain('本部门 · 默认');
  expect(wrapper.get('.evidence').text()).toContain('华东分公司 / 销售部 / 客户经理');
  wrapper.getComponent(UiInput).vm.$emit('update:value', ' record-5 ');
  await flushPromises();
  expect(wrapper.text()).not.toContain('通过角色获得此动作');
  await wrapper.get('.fields button').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('命中记录');
  expect(requests.at(-1)).toMatchObject({
    path: '/iam.role/permissions/explain',
    body: { userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view', recordId: 'record-5' },
  });
  expect(requests.some((r) => r.path.startsWith('/sales.'))).toBe(false);
  language.setLanguage('en');
  await flushPromises();
  expect(wrapper.text()).not.toContain('功能权限通过');
  expect(wrapper.find('.evidence').exists()).toBe(true);
});
it('distinguishes filtered grants and implicit administrator access from an empty role', async () => {
  const model = overview();
  model.tenantAdministrator = true;
  model.roles.push({ id: 'admin', roleKind: 'standard', title: '租户管理员', defaults: {}, actions: [] });
  model.sources.push({ roleId: 'admin', sourceType: 'account', sourceId: 'user1' });
  const { wrapper } = await setup(false, { userId: 'user1' }, (req) =>
    req.path.endsWith('/overview/user1') ? model : undefined,
  );
  expect(wrapper.get('.admin').text()).toContain('管理员身份');
  expect(wrapper.get('.role-overview').text()).toContain('暂无可显示的角色授权');
  expect(wrapper.get('.role-overview').text()).not.toContain('0 项授权');
  const total = wrapper.findAll('.entry').length;
  wrapper.getComponent(UiInput).vm.$emit('update:value', '查看');
  await flushPromises();
  const matches = wrapper.findAll('.entry').length;
  expect(matches).toBeGreaterThan(0);
  expect(matches).toBeLessThan(total);
  expect(wrapper.get('.role-overview summary').text()).toContain(`共 ${total} 项授权，匹配 ${matches} 项`);
});
it('never contacts a tenant-scoped API before system tenant selection and clears prior results on tenant changes', async () => {
  const { wrapper, requests, props } = await setup(true, { userId: 'user1' });
  expect(requests).toEqual([]);
  wrapper.getComponent(RoleTenantPicker).vm.$emit('update:value', 'tenant2');
  await flushPromises();
  expect(requests.map((r) => r.path)).toEqual(['/iam.permission_query/accounts']);
  expect(requests[0]?.headers?.['X-MuYun-Tenant-Id']).toEqual('tenant2');
  wrapper.getComponent(UiSelect).vm.$emit('update:value', 'user1');
  await flushPromises();
  expect(wrapper.text()).toContain('销售负责人');
  props.value = { tenantId: 'tenant3', userId: 'user2' };
  await flushPromises();
  expect(requests.at(-1)?.headers?.['X-MuYun-Tenant-Id']).toEqual('tenant3');
  expect(wrapper.text()).not.toContain('销售负责人');
  expect(wrapper.text()).toContain('没有生效的角色分配');
  wrapper.getComponent(RoleTenantPicker).vm.$emit('update:value', undefined);
  await flushPromises();
  expect(wrapper.find('.overview').exists()).toBe(false);
});
it('ignores late account and record responses, and shows a denial without leaking the previous details', async () => {
  let releaseOverview!: (value: ReturnType<typeof overview>) => void;
  let releaseDiagnosis!: (value: ReturnType<typeof explanation>) => void;
  const replies = [new Promise<ReturnType<typeof overview>>((resolve) => (releaseOverview = resolve))];
  const diagnoses = [new Promise<ReturnType<typeof explanation>>((resolve) => (releaseDiagnosis = resolve))];
  const { wrapper } = await setup(false, {}, (req) => {
    if (req.path.endsWith('/overview/user1')) return replies.shift();
    if (req.path.endsWith('/explain'))
      return (
        diagnoses.shift() ?? {
          ...explanation({ userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view' }),
          decision: 'ACTION_DENIED',
          actionAllowed: false,
          actionRoleIds: [],
          scopes: [],
          recordResult: 'ACTION_DENIED',
        }
      );
  });
  const account = wrapper.getComponent(UiSelect);
  account.vm.$emit('update:value', 'user1');
  await flushPromises();
  account.vm.$emit('update:value', 'user2');
  await flushPromises();
  releaseOverview(overview('user1'));
  await flushPromises();
  expect(wrapper.text()).toContain('没有生效的角色分配');
  account.vm.$emit('update:value', 'user1');
  await flushPromises();
  await wrapper.get('.entry button').trigger('click');
  await flushPromises();
  wrapper.getComponent(UiInput).vm.$emit('update:value', 'new');
  await flushPromises();
  await wrapper.get('.fields button').trigger('click');
  await flushPromises();
  releaseDiagnosis(
    explanation({ userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view', recordId: 'old' }),
  );
  await flushPromises();
  expect(wrapper.text()).toContain('没有可用的动作授权');
  expect(wrapper.text()).toContain('未检查记录');
  expect(wrapper.find('.evidence').exists()).toBe(false);
});
