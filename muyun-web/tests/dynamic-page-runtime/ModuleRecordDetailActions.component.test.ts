import { defineComponent, h, ref } from 'vue';
import { flushPromises, mount, shallowMount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import type { ModuleContext } from '@muyun/web-core';
import type { QueryListRecord } from '@muyun/platform-components';
import ModuleRecordDetailActions from '@/dynamic-page-runtime/ModuleRecordDetailActions.vue';

it.each(['create', 'edit', 'view'] as const)(
  'offers only result lookup while a %s save is uncertain',
  async (mode) => {
    const wrapper = shallowMount(ModuleRecordDetailActions, {
      props: {
        context: { can: () => true } as unknown as ModuleContext<QueryListRecord>,
        mode,
        saveNeedsCheck: true,
        saving: true,
        formActions: [{ key: 'save', title: '提交', actionCode: 'create' }],
      },
    });
    const bar = wrapper.findComponent({ name: 'RecordActionBar' });
    expect(bar.props('actions')).toEqual([
      expect.objectContaining({ title: '核实保存结果', disabled: false }),
    ]);
    bar.vm.$emit('action', bar.props('actions')[0]);
    expect(wrapper.emitted('checkSave')).toHaveLength(1);
    expect(wrapper.emitted('save')).toBeUndefined();
    await wrapper.setProps({ checkingSave: true });
    expect(bar.props('actions')).toEqual([expect.objectContaining({ title: '核实中', disabled: true })]);
  },
);

it('keeps record actions unavailable until the detail loads and restores them after a retry', async () => {
  const wrapper = shallowMount(ModuleRecordDetailActions, {
    props: {
      context: { can: () => true } as unknown as ModuleContext<QueryListRecord>,
      mode: 'view',
      record: { id: 'employee' },
      detailLoading: true,
      actions: [{ key: 'roles', title: '管理角色', run() {} }],
      configuredActions: [{ key: 'assigned', title: '分配' }],
    },
  });
  const bar = () => wrapper.findComponent({ name: 'RecordActionBar' });
  expect(bar().exists()).toBe(false);
  await wrapper.setProps({ detailLoading: false, detailLoadFailed: true });
  expect(bar().exists()).toBe(false);
  await wrapper.setProps({ saveNeedsCheck: true });
  expect(bar().props('actions')).toEqual([expect.objectContaining({ key: '__platform-check-save' })]);
  await wrapper.setProps({ saveNeedsCheck: false, detailLoadFailed: false });
  expect(
    bar()
      .props('actions')
      .map((action: { key: string }) => action.key),
  ).toEqual(['roles', 'assigned', '__platform-edit', '__platform-delete']);
  wrapper.unmount();
});

it('keeps placed save actions mode-specific and disabled during saving or failed detail loads', async () => {
  const context = { can: () => true } as unknown as ModuleContext<QueryListRecord>;
  const wrapper = shallowMount(ModuleRecordDetailActions, {
    props: {
      context,
      mode: 'edit',
      record: { id: '1' },
      formActions: [
        { key: 'placed-create', actionCode: 'create', title: '创建' },
        { key: 'placed-update', actionCode: 'update', title: '提交' },
      ],
    },
  });
  const actions = () =>
    wrapper.findComponent({ name: 'RecordActionBar' }).props('actions') as {
      key: string;
      disabled?: boolean;
    }[];
  try {
    expect(actions().some((action) => action.key === 'placed-create')).toBe(false);
    expect(actions().find((action) => action.key === 'placed-update')?.disabled).not.toBe(true);
    await wrapper.setProps({ saving: true });
    expect(actions().find((action) => action.key === 'placed-update')?.disabled).toBe(true);
    await wrapper.setProps({ saving: false, detailLoadFailed: true });
    expect(actions().find((action) => action.key === 'placed-update')?.disabled).toBe(true);
  } finally {
    wrapper.unmount();
  }
});

it('uses managed entries as the only configurable buttons while retaining cancel', async () => {
  const context = { can: () => true } as unknown as ModuleContext<QueryListRecord>;
  const wrapper = shallowMount(ModuleRecordDetailActions, {
    props: {
      context,
      mode: 'edit',
      managedActions: true,
      record: { id: '1' },
      formActions: [{ key: 'save-entry', actionCode: 'update', title: '提交修改' }],
    },
  });
  const actions = () => wrapper.findComponent({ name: 'RecordActionBar' }).props('actions');
  try {
    expect(actions().map((item: { key: string }) => item.key)).toEqual(['__platform-cancel', 'save-entry']);
    await wrapper.setProps({ saving: true, activeActionKey: 'save-entry' });
    expect(actions().find((item: { key: string }) => item.key === 'save-entry')).toMatchObject({
      disabled: true,
      loading: true,
    });
    await wrapper.setProps({ saving: false, activeActionKey: undefined });
    await wrapper.setProps({ formActions: [] });
    expect(actions().map((item: { key: string }) => item.key)).toEqual(['__platform-cancel']);
    await wrapper.setProps({
      mode: 'view',
      configuredActions: [{ key: 'delete-entry', actionCode: 'delete', title: '删除' }],
    });
    expect(actions().map((item: { key: string }) => item.key)).toEqual(['delete-entry']);
    await wrapper.setProps({ saving: true, activeActionKey: 'delete-entry' });
    expect(actions().find((item: { key: string }) => item.key === 'delete-entry')).toMatchObject({
      disabled: true,
      loading: true,
    });
  } finally {
    wrapper.unmount();
  }
});

it('locks peer detail actions while showing loading on the action that owns the session', async () => {
  const context = { can: () => true } as unknown as ModuleContext<QueryListRecord>;
  const wrapper = shallowMount(ModuleRecordDetailActions, {
    props: {
      context,
      mode: 'view',
      record: { id: '1' },
      saving: true,
      activeActionKey: 'test-connection',
      configuredActions: [{ key: 'test-connection', title: '测试连接' }],
    },
  });
  const actions = () =>
    wrapper.findComponent({ name: 'RecordActionBar' }).props('actions') as {
      key: string;
      disabled?: boolean;
      loading?: boolean;
    }[];
  try {
    expect(actions().find((action) => action.key === 'test-connection')).toMatchObject({
      loading: true,
      disabled: true,
    });
    expect(actions().find((action) => action.key === '__platform-edit')?.disabled).toBe(true);
    expect(actions().find((action) => action.key === '__platform-delete')).toMatchObject({
      disabled: true,
      loading: false,
    });
  } finally {
    wrapper.unmount();
  }
});

it('keeps the delete loading indicator on the delete button while locking its peers', () => {
  const context = { can: () => true } as unknown as ModuleContext<QueryListRecord>;
  const wrapper = shallowMount(ModuleRecordDetailActions, {
    props: {
      context,
      mode: 'view',
      record: { id: '1' },
      saving: true,
      activeActionKey: 'delete',
      configuredActions: [{ key: 'test-connection', title: '测试连接' }],
    },
  });
  const actions = wrapper.findComponent({ name: 'RecordActionBar' }).props('actions') as {
    key: string;
    disabled?: boolean;
    loading?: boolean;
  }[];
  try {
    expect(actions.find((action) => action.key === '__platform-edit')?.disabled).toBe(true);
    expect(actions.find((action) => action.key === '__platform-delete')).toMatchObject({
      disabled: true,
      loading: true,
    });
    expect(actions.find((action) => action.key === 'test-connection')).toMatchObject({
      disabled: true,
      loading: false,
    });
  } finally {
    wrapper.unmount();
  }
});

it('shows a wait state for both standard and configured saves until form dependencies settle', async () => {
  const wrapper = shallowMount(ModuleRecordDetailActions, {
    props: {
      context: { can: () => true } as unknown as ModuleContext<QueryListRecord>,
      mode: 'edit',
      formPending: true,
      formActions: [{ key: 'placed-update', actionCode: 'update', title: '提交' }],
    },
  });
  const actions = () =>
    wrapper.findComponent({ name: 'RecordActionBar' }).props('actions') as {
      key: string;
      title: string;
      loading?: boolean;
      disabled?: boolean;
    }[];
  try {
    expect(actions().filter((action) => action.key !== '__platform-cancel')).toEqual([
      expect.objectContaining({ title: '正在准备表单…', loading: true, disabled: true }),
      expect.objectContaining({ key: 'placed-update', loading: true, disabled: true }),
    ]);
    expect(actions().find((action) => action.key === '__platform-cancel')?.disabled).toBe(false);
    await wrapper.setProps({ formPending: false });
    expect(actions().find((action) => action.key === '__platform-save')).toMatchObject({
      loading: false,
      disabled: false,
    });
  } finally {
    wrapper.unmount();
  }
});

it('copies only a loaded standard detail link through the host and offers manual copy if denied', async () => {
  const clipboard = vi.fn().mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('denied'));
  const previous = Object.getOwnPropertyDescriptor(navigator, 'clipboard');
  Object.defineProperty(navigator, 'clipboard', { value: { writeText: clipboard }, configurable: true });
  const state = ref({ detailLoading: true, recycleBinActive: false, showStandardViewActions: true });
  const wrapper = mount(
    defineComponent({
      setup() {
        return () =>
          h(ModuleRecordDetailActions, {
            context: { moduleAlias: 'sales.contract' } as ModuleContext<QueryListRecord>,
            record: { id: 'contract' },
            mode: 'view',
            managedActions: true,
            recordLink: 'https://test.invalid/sales.contract/contract',
            ...state.value,
          });
      },
    }),
    { global: { stubs: { AdaptiveHeaderActionBar: true, UiModal: true } } },
  );
  const bar = () => wrapper.findComponent({ name: 'AdaptiveHeaderActionBar' });
  try {
    expect(bar().exists()).toBe(false);
    state.value.detailLoading = false;
    await flushPromises();
    expect(bar().props('actions')).toEqual([
      expect.objectContaining({ title: '复制详情链接', actionLevel: 'secondary' }),
    ]);
    for (let i = 0; i < 2; i++) {
      bar().vm.$emit('action', bar().props('actions')[0]);
      await flushPromises();
      expect(clipboard).toHaveBeenCalledWith('https://test.invalid/sales.contract/contract');
      expect(wrapper.findComponent({ name: 'UiModal' }).exists()).toBe(i === 1);
    }
    state.value.recycleBinActive = true;
    await flushPromises();
    expect(bar().exists()).toBe(false);
    expect(wrapper.findComponent({ name: 'UiModal' }).exists()).toBe(false);
    state.value = { recycleBinActive: false, detailLoading: false, showStandardViewActions: false };
    await flushPromises();
    expect(bar().exists()).toBe(false);
  } finally {
    wrapper.unmount();
    if (previous) Object.defineProperty(navigator, 'clipboard', previous);
    else Reflect.deleteProperty(navigator, 'clipboard');
  }
});
