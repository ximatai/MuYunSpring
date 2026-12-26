import { expect, it, vi } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import '@/styles.css';
import { mount } from '@vue/test-utils';
import { defineComponent, h, nextTick, ref } from 'vue';
import { UiSidePanelHost } from '@muyun/vue-ui-antdv';
import RecordModeDrawer from '@/platform-components/RecordModeDrawer.vue';
import RecordDetailDrawer from '@/platform-components/RecordDetailDrawer.vue';

it('pushes the owning record drawer and restores it when an action drawer closes', async () => {
  const childOpen = ref(false);
  const wrapper = mount(
    defineComponent({
      setup: () => () =>
        h(
          RecordModeDrawer,
          { open: true, title: 'Device', mode: 'view', renderMode: 'inline', width: 'standard' },
          {
            default: () =>
              h(RecordDetailDrawer, {
                open: childOpen.value,
                title: 'Upgrade',
                renderMode: 'portal',
                scope: 'viewport',
                width: 'standard',
              }),
          },
        ),
    }),
    { attachTo: document.body },
  );
  try {
    await nextTick();
    const parent = wrapper.findAll('.ant-drawer-content-wrapper')[0]!;
    childOpen.value = true;
    await nextTick();
    await expect.poll(() => (parent.element as HTMLElement).style.transform).toContain('translateX');
    childOpen.value = false;
    await nextTick();
    await expect.poll(() => (parent.element as HTMLElement).style.transform).toBe('');
  } finally {
    wrapper.unmount();
  }
});

it.each(['viewport', 'tab'] as const)(
  'suspends only the covered parent and restores the trigger after guarded keyboard dismissal in %s',
  async (scope) => {
    const child = ref(false);
    const close = vi.fn();
    const guard = vi.fn().mockResolvedValueOnce(false).mockResolvedValue(true);
    const wrapper = mount(
      defineComponent({
        setup: () => () =>
          h(UiSidePanelHost, { style: { height: '720px' } }, () =>
            h(
              RecordDetailDrawer,
              {
                open: true,
                title: 'Employee',
                renderMode: 'inline',
                dismissal: 'dismissible',
                onClose: close,
              },
              {
                operation: () =>
                  h(
                    'button',
                    {
                      onClick: () => {
                        child.value = true;
                      },
                    },
                    'Manage roles',
                  ),
                default: () =>
                  h(
                    RecordDetailDrawer,
                    {
                      open: child.value,
                      title: 'Roles',
                      renderMode: 'portal',
                      scope,
                      dismissal: 'guarded',
                      beforeClose: guard,
                      onClose: () => {
                        child.value = false;
                      },
                    },
                    () => h('button', 'Edit roles'),
                  ),
              },
            ),
          ),
      }),
      { attachTo: document.body },
    );
    try {
      const trigger = page.getByRole('button', { name: 'Manage roles' });
      await expect.element(trigger).toBeVisible();
      const triggerElement = trigger.element() as HTMLButtonElement;
      await trigger.click();
      const edit = page.getByRole('button', { name: 'Edit roles' });
      await edit.click();
      expect(!!edit.element().closest('.ui-side-panel-host')).toBe(scope === 'tab');
      expect(triggerElement.closest('[inert]')).toBeTruthy();
      expect(getComputedStyle(triggerElement).visibility).toBe('hidden');
      await userEvent.keyboard('{Escape}');
      await expect.poll(() => guard.mock.calls.length).toBe(1);
      expect(child.value).toBe(true);
      expect(triggerElement.closest('[inert]')).toBeTruthy();
      await userEvent.keyboard('{Escape}');
      await expect.poll(() => child.value).toBe(false);
      expect(close).not.toHaveBeenCalled();
      await expect.element(trigger, { timeout: 1800 }).toHaveFocus();
      expect(triggerElement.closest('[inert]')).toBeNull();
    } finally {
      wrapper.unmount();
    }
  },
);
