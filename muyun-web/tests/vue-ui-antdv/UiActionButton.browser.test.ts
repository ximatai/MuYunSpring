import { mount } from '@vue/test-utils';
import { expect, it } from 'vitest';
import UiActionButton from '@/vue-ui-antdv/components/UiActionButton.vue';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

it('aligns a Lucide action with an adjacent Ant action at the same density', () => {
  const buttons = (['safety', 'search'] as const).map((iconName) =>
    mount(UiActionButton, {
      props: { iconName, density: 'compact' },
      slots: { default: iconName === 'safety' ? '管理角色' : '权限查询' },
      attachTo: document.body,
    }),
  );
  try {
    const [role, query] = buttons.map((wrapper) => {
      const button = wrapper.get('button').element.getBoundingClientRect();
      const icon = wrapper.get('svg').element.getBoundingClientRect();
      const label = wrapper
        .findAll('span')
        .find((el) => el.text())!
        .element.getBoundingClientRect();
      return { size: icon.height, gap: label.left - icon.right, offset: label.top - button.top };
    });
    expect(role!.size).toBeCloseTo(query!.size, 0);
    expect(role!.gap).toBeGreaterThan(0);
    expect(role!.gap).toBeCloseTo(query!.gap, 0);
    expect(role!.offset).toBeCloseTo(query!.offset, 0);
  } finally {
    buttons.forEach((wrapper) => wrapper.unmount());
  }
});
