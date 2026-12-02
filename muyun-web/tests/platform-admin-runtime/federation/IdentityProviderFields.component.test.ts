import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h, reactive } from 'vue';
import { expect, it, vi } from 'vitest';
import { provideModuleContextConfig } from '@muyun/web-core';
import { UiInput, UiSelect, UiTextArea } from '@muyun/vue-ui-antdv';
import type { ModulePageFormContributionContext } from '@muyun/dynamic-page-runtime';
import IdentityProviderFields from '@/platform-admin-runtime/federation/IdentityProviderFields.vue';
import { identityProviderPageEnhancement } from '@/platform-admin-runtime/federationPageEnhancements';
import RecordFormSurface from '@/dynamic-page-runtime/RecordFormSurface.vue';
import { recordMutationPayload } from '@/dynamic-page-runtime/recordMutationPayload';

function setup(mode: 'create' | 'edit', initial: Record<string, unknown>, identityLocked = false) {
  const request = vi.fn().mockResolvedValue({
    protocols: [{ type: 'welink', requiresApplicationCredentials: true }],
    identityLocked,
  });
  const draft = reactive({ ...initial });
  const context = {
    draft,
    mode,
    fields: [],
    formSessionKey: 1,
    setField: (field: string, value: unknown) => {
      draft[field] = value;
    },
    reportValidity: vi.fn(),
  };
  const wrapper = mount(
    defineComponent({
      setup() {
        provideModuleContextConfig({ httpFactory: () => ({ request }) });
        return () =>
          h(IdentityProviderFields, { context: context as unknown as ModulePageFormContributionContext });
      },
    }),
    { global: { stubs: { UiInput: true, UiSelect: true, UiTextArea: true } } },
  );
  const input = (label: string) =>
    wrapper.findAllComponents(UiInput).find((item) => item.attributes('aria-label') === label)!;
  return { draft, request, wrapper, context, input };
}

it('validates a WeLink create draft and leaves namespace assignment to the server', async () => {
  const { draft, wrapper, request, context, input } = setup('create', { id: 'welink_demo', title: 'WeLink' });
  await flushPromises();
  expect(request).toHaveBeenCalledWith({
    path: '/iam.identity_provider/editor-options',
    query: { providerId: undefined },
  });
  const select = wrapper.getComponent(UiSelect);
  expect(select.props('options')).toEqual([{ label: 'WeLink', value: 'welink' }]);
  select.vm.$emit('update:value', 'welink');
  await flushPromises();
  expect(context.reportValidity.mock.lastCall?.[0].valid).toBe(false);
  expect(wrapper.text()).toContain('请填写此项。');
  input('身份源编码').vm.$emit('update:value', 'invalid-code');
  await flushPromises();
  expect(wrapper.text()).toContain('最多 48 个小写字母');
  input('身份源编码').vm.$emit('update:value', 'welink_demo');
  input('外部企业标识').vm.$emit('update:value', 'enterprise');
  input('应用 Client ID').vm.$emit('update:value', 'client');
  input('密钥环境变量名').vm.$emit('update:value', 'MUYUN_WELINK_CLIENT_SECRET');
  await flushPromises();
  expect(context.reportValidity).toHaveBeenLastCalledWith({ valid: true, errors: {} });
  expect(draft.identityNamespace).toBeUndefined();
});

it('preserves old scalar JSON and incomplete credentials on an ordinary edit', async () => {
  const configuration = '{"minRequestIntervalMillis":100,"pageSize":40}';
  const { draft, wrapper, context, input } = setup('edit', {
    id: 'legacy',
    title: 'WeLink',
    providerType: 'welink',
    clientId: 'old-client',
    externalEnterpriseId: 'enterprise',
    configuration,
  });
  await flushPromises();
  input('身份源名称').vm.$emit('update:value', 'Renamed');
  await flushPromises();
  expect(wrapper.text()).toContain('此记录尚未配齐应用凭据');
  expect(input('请求最小间隔（毫秒）').props('value')).toBe('100');
  expect(context.reportValidity).toHaveBeenLastCalledWith({ valid: true, errors: {} });
  expect(draft.configuration).toBe(configuration);

  input('请求最小间隔（毫秒）').vm.$emit('update:value', '60001');
  await flushPromises();
  expect(wrapper.text()).toContain('0 到 60000 之间的整数');
  expect(wrapper.get('details').attributes()).toHaveProperty('open');
  expect(context.reportValidity.mock.lastCall?.[0].valid).toBe(false);

  input('请求最小间隔（毫秒）').vm.$emit('update:value', '150');
  await flushPromises();
  expect(JSON.parse(String(draft.configuration))).toEqual({ minRequestIntervalMillis: '150', pageSize: 40 });
  expect(context.reportValidity).toHaveBeenLastCalledWith({ valid: true, errors: {} });
});

it('saves only the confirmed protocol draft through the standard form surface', async () => {
  const mockConfiguration = JSON.stringify({
    directory: JSON.stringify({ departments: [], people: [], failPages: [] }),
  });
  const draft = reactive<Record<string, string | number | undefined>>({
    id: 'provider',
    version: 3,
    title: 'Provider',
    providerType: 'mock',
    clientId: 'mock-client',
    configuration: mockConfiguration,
  });
  const form = identityProviderPageEnhancement.form!;
  const fields = new Map(
    form.fieldPolicies!.map(({ fieldName }) => [fieldName, { fieldRef: { fieldName }, uiType: 'input' }]),
  );
  const submit = vi.fn();
  const wrapper = mount(
    defineComponent({
      setup() {
        provideModuleContextConfig({
          httpFactory: () => ({
            request: vi.fn().mockResolvedValue({
              protocols: [
                { type: 'mock', requiresApplicationCredentials: false },
                { type: 'welink', requiresApplicationCredentials: true },
              ],
              identityLocked: false,
            }),
          }),
        });
        let valid = false;
        return () => [
          h(RecordFormSurface, {
            record: draft,
            fields,
            mode: 'edit',
            formSessionKey: 1,
            optionContext: {} as never,
            fileTransferContext: {} as never,
            pickerConfigs: {},
            disabled: false,
            contributions: form.contributions,
            fieldPolicies: form.fieldPolicies,
            'onUpdate:field': (field, value) => Object.assign(draft, { [field]: value }),
            onValidityChange: (state: { valid: boolean }) => (valid = state.valid),
          }),
          h(
            'button',
            {
              onClick: () =>
                valid && submit(JSON.parse(JSON.stringify(recordMutationPayload(draft, fields.values())))),
            },
            '保存',
          ),
        ];
      },
    }),
    { global: { stubs: { UiInput: true, UiSelect: true, UiTextArea: true } } },
  );
  const choose = async (type: string) => {
    wrapper.getComponent(UiSelect).vm.$emit('update:value', type);
    await flushPromises();
  };
  const click = async (label: string) => {
    await wrapper
      .findAll('button')
      .find((button) => button.text() === label)!
      .trigger('click');
    await flushPromises();
  };
  const fill = (label: string, value: string) =>
    wrapper
      .findAllComponents(UiInput)
      .find((input) => input.attributes('aria-label') === label)!
      .vm.$emit('update:value', value);
  await flushPromises();

  await choose('welink');
  expect(draft.configuration).toBe(mockConfiguration);
  await click('保存');
  expect(submit).not.toHaveBeenCalled();
  await click('取消切换');
  expect(wrapper.getComponent(UiTextArea).props('value')).toBe(mockConfiguration);

  await choose('welink');
  await click('确认切换');
  expect(wrapper.findComponent(UiTextArea).exists()).toBe(false);
  expect(draft.configuration).toBeUndefined();
  expect(draft.clientId).toBeUndefined();
  fill('外部企业标识', 'enterprise');
  fill('应用 Client ID', 'welink-client');
  fill('密钥环境变量名', 'MUYUN_WELINK_CLIENT_SECRET');
  fill('根节点父标记', '-1');
  await flushPromises();

  await choose('mock');
  await click('确认切换');
  expect(draft.configuration).toBe(mockConfiguration);
  expect(draft.clientId).toBe('mock-client');

  await choose('welink');
  await click('确认切换');
  await click('保存');
  expect(submit).toHaveBeenCalledExactlyOnceWith({
    id: 'provider',
    version: 3,
    title: 'Provider',
    providerType: 'welink',
    clientId: 'welink-client',
    clientSecretEnvironmentVariable: 'MUYUN_WELINK_CLIENT_SECRET',
    externalEnterpriseId: 'enterprise',
    configuration: '{"rootParentCodes":"-1"}',
  });
});

it('locks the bound identity fields and preserves extension settings on an ordinary edit', async () => {
  const { draft, wrapper, request, context, input } = setup(
    'edit',
    {
      id: 'existing',
      title: 'WeLink',
      providerType: 'welink',
      clientId: 'old-client',
      externalEnterpriseId: 'enterprise',
      clientSecretEnvironmentVariable: 'MUYUN_WELINK_CLIENT_SECRET',
      configuration: '{"scope":"snsapi_login","rootParentCodes":"-1"}',
    },
    true,
  );
  await flushPromises();
  expect(request).toHaveBeenCalledWith({
    path: '/iam.identity_provider/editor-options',
    query: { providerId: 'existing' },
  });
  expect(wrapper.findComponent(UiSelect).exists()).toBe(false);
  expect(wrapper.find('ui-text-area-stub').exists()).toBe(false);
  expect(wrapper.text()).not.toContain('查看扩展 JSON');
  expect(input('应用 Client ID').props('disabled')).toBe(true);
  expect(input('身份命名空间').props('disabled')).toBe(true);
  expect(input('密钥环境变量名').props('disabled')).toBe(false);
  input('请求最小间隔（毫秒）').vm.$emit('update:value', '100');
  await flushPromises();
  expect(JSON.parse(String(draft.configuration))).toEqual({
    scope: 'snsapi_login',
    rootParentCodes: '-1',
    minRequestIntervalMillis: '100',
  });
  expect(draft.identityNamespace).toBeUndefined();
  expect(context.reportValidity).toHaveBeenLastCalledWith({ valid: true, errors: {} });
});
