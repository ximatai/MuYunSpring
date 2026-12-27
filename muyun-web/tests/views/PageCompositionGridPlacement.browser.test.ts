import { PlacementHost, placementHttp } from './pageCompositionPlacementFixtures';
import { mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import { page, commands, userEvent } from 'vitest/browser';
import { configureModuleContext, type HttpRequestOptions } from '@/web-core';
import PageCompositionTree from '@/views/PageCompositionTree.vue';

// The standalone layout host has no workbench header; global success notices
// would overlap its preview controls and pause their timeout under the pointer.
vi.mock('@/platform-components/platformErrorFeedback', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/platform-components/platformErrorFeedback')>()),
  presentPlatformSuccess: vi.fn(),
}));

it.each([
  { delay: 0, source: 'a' },
  { delay: 400, source: 'a' },
  { delay: 0, source: 'd' },
  { delay: 0, source: 'e' },
  { delay: 400, source: 'e' },
])('moves $source through fixed grid slots with $delay ms between moves', async ({ delay, source }) => {
  await page.viewport(1082, 814);
  configureModuleContext({ http: placementHttp([], false, 'LIST_CARD', true) });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 790 } });
  const markers: HTMLElement[] = [];
  const external = source === 'e';
  const handle = external
    ? '[data-ui-tree-key="metadata:field:e"]'
    : `[data-composer-drag="edit:field:${source}"]`;
  const readyHandle = '[data-composer-drag="edit:field:a"]';
  const selector = '[data-page-composition-layout-key^="edit:field:"]';
  const order = () =>
    wrapper
      .findAll(selector)
      .map((element) => element.attributes('data-page-composition-layout-key')?.split(':').at(-1));
  const draft = () =>
    wrapper
      .findComponent(PageCompositionTree)
      .props('formFields')
      .map((field: { id: string }) => field.id);
  try {
    await page.getByText('表单', { exact: true }).click();
    await expect.poll(() => wrapper.find(readyHandle).exists()).toBe(true);
    await expect
      .element(page.elementLocator(wrapper.get(readyHandle).element))
      .toHaveAttribute('aria-disabled', 'false');
    // Fixed viewport coordinates, independent of the field that animates through each slot.
    wrapper.findAll(selector).forEach((field, index) => {
      const rect = field.element.getBoundingClientRect();
      const marker = document.createElement('span');
      marker.id = `placement-slot-${index}`;
      marker.style.cssText = `position:fixed;pointer-events:none;left:${rect.x + rect.width / 2}px;top:${rect.y + rect.height / 2}px;width:1px;height:1px`;
      document.body.append(marker);
      markers.push(marker);
    });
    const [left, right] = wrapper
      .findAll(selector)
      .slice(0, 2)
      .map((field) => field.element.getBoundingClientRect());
    const gutter = document.createElement('span');
    gutter.id = 'placement-gutter';
    gutter.style.cssText = `position:fixed;pointer-events:none;left:${(left.right + right.left) / 2}px;top:${left.y + left.height / 2}px;width:1px;height:1px`;
    document.body.append(gutter);
    markers.push(gutter);
    await commands.treeGesture(handle, '#placement-slot-0', 0.5, 'hold');
    await commands.treeMove('#placement-gutter');
    await expect.poll(() => order().indexOf(source)).toBeLessThan(2);

    for (const slot of [0, 1, 2, 3, 3, 2, 1, 0]) {
      await commands.treeMove(`#placement-slot-${slot}`);
      if (delay) await new Promise((resolve) => setTimeout(resolve, delay));
      const expected = ['a', 'b', 'c', 'd'].filter((field) => field !== source);
      expected.splice(slot, 0, source);
      await expect.poll(order).toEqual(expected);
      expect(draft()).toEqual(['a', 'b', 'c', 'd']);
    }
    // Cancel and then commit a separate move: both must agree with the last visible candidate.
    await userEvent.keyboard('{Escape}');
    await commands.treeRelease();
    await expect.poll(order).toEqual(['a', 'b', 'c', 'd']);
    await expect
      .poll(
        () =>
          wrapper.element
            .getAnimations({ subtree: true })
            .filter((animation: Animation) => animation.playState === 'running').length,
      )
      .toBe(0);
    if (external) {
      await commands.treeGesture(handle, '#placement-slot-0', 0.5, 'hold');
      await expect.poll(order).toEqual(['e', 'a', 'b', 'c', 'd']);
      await commands.treeMove(handle);
      await expect.poll(order).toEqual(['a', 'b', 'c', 'd']);
      expect(draft()).toEqual(['a', 'b', 'c', 'd']);
      await commands.treeRelease();
      await expect
        .poll(
          () =>
            wrapper.element
              .getAnimations({ subtree: true })
              .filter((animation: Animation) => animation.playState === 'running').length,
        )
        .toBe(0);
    }
    await commands.treeGesture(handle, '#placement-slot-3', 0.5, 'hold');
    const committed = ['a', 'b', 'c', 'd'].filter((field) => field !== source);
    committed.splice(3, 0, source);
    await expect.poll(order).toEqual(committed);
    await commands.treeRelease();
    await expect.poll(draft).toEqual(committed);
  } finally {
    await userEvent.keyboard('{Escape}');
    await commands.treeRelease();
    markers.forEach((marker) => marker.remove());
    wrapper.unmount();
  }
});

it.each([3, 4, 10])('keeps a new field at the trailing slot after a %i-field grid expands', async (count) => {
  await page.viewport(1082, 980);
  configureModuleContext({ http: placementHttp([], false, 'LIST_CARD', true, count) });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 940 } });
  const names = Array.from({ length: count }, (_, index) => String.fromCharCode(97 + index));
  const added = String.fromCharCode(97 + count);
  const key = (name: string) => `[data-page-composition-layout-key="edit:field:${name}"]`;
  const markers: HTMLElement[] = [];
  const mark = (id: string, rect: DOMRect) => {
    const marker = document.createElement('span');
    marker.id = id;
    marker.style.cssText = `position:fixed;pointer-events:none;left:${rect.x + rect.width / 2}px;top:${rect.y + rect.height / 2}px;width:1px;height:1px`;
    document.body.append(marker);
    markers.push(marker);
    return `#${id}`;
  };
  const order = () =>
    wrapper
      .findAll('[data-page-composition-layout-key^="edit:field:"]')
      .map((field) => field.attributes('data-page-composition-layout-key')?.split(':').at(-1));
  const settled = async () =>
    expect
      .poll(
        () =>
          wrapper.element
            .getAnimations({ subtree: true })
            .filter((animation: Animation) => animation.playState === 'running').length,
      )
      .toBe(0);
  try {
    await page.getByText('表单', { exact: true }).click();
    await expect.poll(() => wrapper.find(key(names[0])).exists()).toBe(true);
    await expect
      .element(page.elementLocator(wrapper.get('[data-composer-drag="edit:field:a"]').element))
      .toHaveAttribute('aria-disabled', 'false');
    const last = names.at(-1)!;
    const originalLast = mark('original-last-slot', wrapper.get(key(last)).element.getBoundingClientRect());
    await commands.treeGesture(`[data-ui-tree-key="metadata:field:${added}"]`, originalLast, 0.5, 'hold');
    await expect.poll(order).toEqual([...names.slice(0, -1), added, last]);
    await settled();
    // Inserting before the last field creates one extra visible slot. That slot must accept
    // the new field at its centre and stay stable when the pointer is over the new card itself.
    const tail = mark('expanded-last-slot', wrapper.get(key(last)).element.getBoundingClientRect());
    for (const destination of [tail, tail, originalLast, tail]) {
      await commands.treeMove(destination);
      await expect
        .poll(order)
        .toEqual(destination === tail ? [...names, added] : [...names.slice(0, -1), added, last]);
    }
    expect(
      wrapper
        .findComponent(PageCompositionTree)
        .props('formFields')
        .map((field: { id: string }) => field.id),
    ).toEqual(names);
    await commands.treeRelease();
    await expect
      .poll(() =>
        wrapper
          .findComponent(PageCompositionTree)
          .props('formFields')
          .map((field: { id: string }) => field.id),
      )
      .toEqual([...names, added]);
  } finally {
    await userEvent.keyboard('{Escape}');
    await commands.treeRelease();
    markers.forEach((marker) => marker.remove());
    wrapper.unmount();
  }
});

it.each(['edit', 'detail'] as const)(
  'interleaves groups and fields through a held %s preview gesture and persists the same tree order',
  async (mode) => {
    await page.viewport(1082, 980);
    const requests: HttpRequestOptions[] = [];
    configureModuleContext({ http: placementHttp(requests) });
    const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 940 } });
    const model = () => wrapper.findComponent(PageCompositionTree);
    const grip = (key: string) => `[data-composer-drag="${mode}:${key}"]`;
    const order = () =>
      model()
        .props('formOrder')!
        .map((item: { kind: string; id: string }) => `${item.kind}:${item.id}`);
    const visibleOrder = () =>
      wrapper
        .findAll(
          mode === 'edit'
            ? '.record-form-grid > header[data-page-composition-layout-key], .record-form-grid > .record-form-field-host[data-page-composition-layout-key]'
            : '.record-detail-fields > [data-page-composition-layout-key]',
        )
        .map((node) => node.attributes('data-page-composition-layout-key'));
    const markers: HTMLElement[] = [];
    try {
      await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
      await expect.poll(() => wrapper.find('[data-testid="page-composer-list-preview"]').exists()).toBe(true);
      if (mode === 'edit') {
        await expect
          .poll(() => !(wrapper.get('input[value="edit"]').element as HTMLInputElement).disabled)
          .toBe(true);
        await page.elementLocator(wrapper.get('input[value="edit"]').element.closest('label')!).click();
      } else {
        await expect
          .poll(() => !(wrapper.get('input[value="detail"]').element as HTMLInputElement).disabled)
          .toBe(true);
        await page.elementLocator(wrapper.get('input[value="detail"]').element.closest('label')!).click();
      }
      await expect.poll(() => wrapper.find(grip('group:empty')).exists()).toBe(true);
      await expect
        .element(page.elementLocator(wrapper.get(grip('group:empty')).element))
        .toHaveAttribute('aria-disabled', 'false');
      expect(model().text()).not.toContain('表单分组');
      const gripBounds = wrapper.get(grip('group:empty')).element.getBoundingClientRect();
      expect(gripBounds.right).toBeLessThanOrEqual(window.innerWidth);

      for (const key of ['field:a', 'group:basic']) {
        const rect = wrapper
          .get(`[data-page-composition-layout-key="${mode}:${key}"]`)
          .element.getBoundingClientRect();
        const marker = document.createElement('div');
        marker.id = `mixed-${markers.length}`;
        marker.style.cssText = `position:fixed;pointer-events:none;left:${rect.left}px;top:${rect.top}px;width:${rect.width}px;height:${rect.height}px`;
        document.body.append(marker);
        markers.push(marker);
      }
      await commands.treeGesture(grip('group:empty'), '#mixed-0', 0.5, 'hold', 0.1);
      await expect
        .poll(visibleOrder)
        .toEqual([`${mode}:group:empty`, `${mode}:field:a`, `${mode}:group:basic`, `${mode}:field:b`]);
      expect(order()).toEqual(['field:a', 'group:basic', 'group:empty']);
      await commands.treeMove('#mixed-1', 0.1);
      await expect
        .poll(visibleOrder)
        .toEqual([`${mode}:field:a`, `${mode}:group:empty`, `${mode}:group:basic`, `${mode}:field:b`]);
      await commands.treeMove('#mixed-0', 0.5, 0.1);
      await expect
        .poll(visibleOrder)
        .toEqual([`${mode}:group:empty`, `${mode}:field:a`, `${mode}:group:basic`, `${mode}:field:b`]);
      await commands.treeRelease();
      await expect.poll(order).toEqual(['group:empty', 'field:a', 'group:basic']);
      await expect
        .element(page.elementLocator(wrapper.get(grip('field:a')).element))
        .toHaveAttribute('aria-disabled', 'false');
      await page.getByRole('button', { name: '保存并生效', exact: true }).click();
      await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeDisabled();
      await page.getByRole('button', { name: '刷新：页面结构', exact: true }).click();
      await expect.poll(order).toEqual(['group:empty', 'field:a', 'group:basic']);
      await expect
        .poll(visibleOrder)
        .toEqual([`${mode}:group:empty`, `${mode}:field:a`, `${mode}:group:basic`, `${mode}:field:b`]);
    } finally {
      await commands.treeRelease();
      markers.forEach((marker) => marker.remove());
      wrapper.unmount();
    }
  },
);

it('keeps a palette field in the extra root cell before a group while crossing into and out of that group', async () => {
  await page.viewport(1082, 980);
  configureModuleContext({ http: placementHttp([]) });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 940 } });
  const markers: HTMLElement[] = [];
  const marker = (selector: string) => {
    const rect = wrapper.get(selector).element.getBoundingClientRect();
    const node = document.createElement('div');
    node.id = `root-tail-${markers.length}`;
    node.style.cssText = `position:fixed;pointer-events:none;left:${rect.left}px;top:${rect.top}px;width:${rect.width}px;height:${rect.height}px`;
    document.body.append(node);
    markers.push(node);
    return `#${node.id}`;
  };
  const visible = () =>
    wrapper
      .findAll('.record-form-field-host[data-page-composition-layout-key]')
      .map((node) => node.attributes('data-page-composition-layout-key'));
  try {
    await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
    await page.getByText('表单', { exact: true }).click();
    await expect.poll(() => wrapper.find('[data-composer-drag="edit:field:a"]').exists()).toBe(true);
    await expect
      .element(page.elementLocator(wrapper.get('[data-composer-drag="edit:field:a"]').element))
      .toHaveAttribute('aria-disabled', 'false');
    const first = marker('.record-form-field-host[data-page-composition-layout-key="edit:field:a"]');
    const group = marker('[data-composer-target="edit:group:basic"]');
    await commands.treeGesture('[data-ui-tree-key="metadata:field:c"]', first, 0.5, 'hold');
    await expect.poll(visible).toEqual(['edit:field:c', 'edit:field:a', 'edit:field:b']);
    await expect
      .poll(
        () =>
          wrapper.element
            .getAnimations({ subtree: true })
            .filter((animation: Animation) => animation.playState === 'running').length,
      )
      .toBe(0);
    const tail = marker('.record-form-field-host[data-page-composition-layout-key="edit:field:a"]');
    await commands.treeMove(tail);
    await expect.poll(visible).toEqual(['edit:field:a', 'edit:field:c', 'edit:field:b']);
    await commands.treeMove(group);
    await expect.poll(visible).toEqual(['edit:field:a', 'edit:field:b', 'edit:field:c']);
    await commands.treeMove(tail);
    await expect.poll(visible).toEqual(['edit:field:a', 'edit:field:c', 'edit:field:b']);
    await commands.treeRelease();
    await expect
      .poll(() =>
        wrapper
          .findComponent(PageCompositionTree)
          .props('formFields')
          .map((field: { id: string }) => field.id),
      )
      .toEqual(['a', 'c']);
  } finally {
    await commands.treeRelease();
    markers.forEach((node) => node.remove());
    wrapper.unmount();
  }
});

it.each([
  { targetKind: 'heading', sourceId: 'a', roots: ['a'] },
  { targetKind: 'field', sourceId: 'a', roots: ['a'] },
  { targetKind: 'space', sourceId: 'a', roots: ['a'] },
  { targetKind: 'empty', sourceId: 'a', roots: ['a'] },
  { targetKind: 'follow', sourceId: 'a', roots: ['a'] },
  { targetKind: 'gap', sourceId: 'a', roots: ['a'] },
  { targetKind: 'empty', sourceId: 'b', roots: ['a'] },
  { targetKind: 'empty', sourceId: 'k', roots: ['a', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k'] },
])(
  'holds existing preview field $sourceId inside a $targetKind group with $roots without switching placement',
  async ({ targetKind, sourceId, roots }) => {
    await page.viewport(1082, 980);
    configureModuleContext({ http: placementHttp([], targetKind === 'gap', 'LIST_CARD', false, 10, roots) });
    const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 940 } });
    const markers: HTMLElement[] = [];
    const mark = (selector: string, emptyColumn = false, below = false) => {
      const rect = wrapper.get(selector).element.getBoundingClientRect();
      if (emptyColumn) {
        const heading = wrapper
          .get('[data-composer-target="edit:group:basic"]')
          .element.getBoundingClientRect();
        rect.x = heading.right - rect.width;
      }
      if (below) rect.y += rect.height + 8;
      const node = document.createElement('div');
      node.id = `existing-group-${markers.length}`;
      node.style.cssText = `position:fixed;pointer-events:none;left:${rect.left}px;top:${rect.top}px;width:${rect.width}px;height:${rect.height}px`;
      document.body.append(node);
      markers.push(node);
      return `#${node.id}`;
    };
    const model = () => wrapper.findComponent(PageCompositionTree);
    const previewFields = () =>
      wrapper
        .findComponent({ name: 'PageCompositionDescriptorPreview' })
        .findComponent({ name: 'RecordFormFields' })
        .props('fields');
    try {
      await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
      await page.getByText('表单', { exact: true }).click();
      const grip = `[data-composer-drag="edit:field:${sourceId}"]`;
      await expect.poll(() => wrapper.find(grip).exists()).toBe(true);
      await expect
        .element(page.elementLocator(wrapper.get(grip).element))
        .toHaveAttribute('aria-disabled', 'false');
      const original = mark(
        `.record-form-field-host[data-page-composition-layout-key="edit:field:${sourceId}"]`,
      );
      const target = mark(
        targetKind === 'heading'
          ? '[data-composer-target="edit:group:basic"]'
          : targetKind === 'field' || targetKind === 'space'
            ? '.record-form-field-host[data-page-composition-layout-key="edit:field:b"]'
            : '[data-composer-target="edit:container:group:empty"]',
        targetKind === 'space',
        targetKind === 'gap',
      );
      const groupId = ['empty', 'follow', 'gap'].includes(targetKind) ? 'empty' : 'basic';
      await commands.treeGesture(grip, target, 0.5, 'hold');
      await expect.poll(() => previewFields().get(sourceId)?.formGroup?.groupCode).toBe(groupId);
      for (let n = 0; n < 3; n++) {
        if (targetKind === 'follow')
          await expect
            .poll(
              () =>
                wrapper.element
                  .getAnimations({ subtree: true })
                  .filter((animation: Animation) => animation.playState === 'running').length,
            )
            .toBe(0);
        await commands.treeMove(
          targetKind === 'follow'
            ? `.record-form-field-host[data-page-composition-layout-key="edit:field:${sourceId}"]`
            : target,
          0.5,
          0.48 + n * 0.02,
        );
        await expect.poll(() => previewFields().get(sourceId)?.formGroup?.groupCode).toBe(groupId);
      }
      expect(
        model()
          .props('formFields')
          .map((field: { id: string }) => field.id),
      ).toEqual(roots);
      await commands.treeMove(original);
      await expect
        .poll(() => previewFields().get(sourceId)?.formGroup?.groupCode)
        .toBe(sourceId === 'b' ? 'basic' : undefined);
      await commands.treeMove(target);
      await expect.poll(() => previewFields().get(sourceId)?.formGroup?.groupCode).toBe(groupId);
      await commands.treeRelease();
      await expect
        .poll(() =>
          model()
            .props('formGroups')
            .find((group: { id: string }) => group.id === groupId)
            ?.fields.some((field: { id: string }) => field.id === sourceId),
        )
        .toBe(true);
      expect(
        model()
          .props('formFields')
          .map((field: { id: string }) => field.id),
      ).toEqual(roots.filter((id) => id !== sourceId));
    } finally {
      await commands.treeRelease();
      markers.forEach((node) => node.remove());
      wrapper.unmount();
    }
  },
);

it.each([false, true])(
  'previews a whole group through four group bodies and back with settled motion %s',
  async (settled) => {
    await page.viewport(1082, 1400);
    configureModuleContext({ http: placementHttp([], false, 'LIST_CARD', false, 4, undefined, true) });
    const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 1360 } });
    const markers: HTMLElement[] = [];
    const groups = ['basic', 'empty', 'third', 'last'];
    const visible = () =>
      wrapper
        .findAll('.record-form-grid > header[data-page-composition-layout-key]')
        .map((node) => node.attributes('data-page-composition-layout-key'));
    const model = () => wrapper.findComponent(PageCompositionTree);
    try {
      await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
      await page.getByText('表单', { exact: true }).click();
      const grip = '[data-composer-drag="edit:group:basic"]';
      await expect.poll(() => wrapper.find(grip).exists()).toBe(true);
      for (const id of groups) {
        const header = wrapper
          .get(`[data-composer-target="edit:group:${id}"]`)
          .element.getBoundingClientRect();
        const body = wrapper
          .get(
            id === 'basic'
              ? '.record-form-field-host[data-page-composition-layout-key="edit:field:b"]'
              : id === 'third'
                ? '.record-form-field-host[data-page-composition-layout-key="edit:field:d"]'
                : `[data-composer-target="edit:container:group:${id}"]`,
          )
          .element.getBoundingClientRect();
        const marker = document.createElement('div');
        marker.id = `group-body-${id}`;
        marker.style.cssText = `position:fixed;pointer-events:none;left:${header.left}px;top:${body.top}px;width:${header.width}px;height:${body.height}px`;
        document.body.append(marker);
        markers.push(marker);
      }
      await commands.treeGesture(grip, '#group-body-empty', 0.5, 'hold');
      for (const index of [1, 2, 3, 3, 2, 1, 0]) {
        if (settled)
          await expect
            .poll(
              () =>
                wrapper.element
                  .getAnimations({ subtree: true })
                  .filter((animation: Animation) => animation.playState === 'running').length,
            )
            .toBe(0);
        await commands.treeMove(`#group-body-${groups[index]}`);
        const expected = groups.filter((id) => id !== 'basic');
        expected.splice(index, 0, 'basic');
        await expect.poll(visible).toEqual(expected.map((id) => `edit:group:${id}`));
        expect(
          model()
            .props('formGroups')
            .map((group: { id: string }) => group.id),
        ).toEqual(groups);
      }
      await commands.treeMove('#group-body-last');
      await commands.treeRelease();
      await expect
        .poll(() =>
          model()
            .props('formGroups')
            .map((group: { id: string }) => group.id),
        )
        .toEqual(['empty', 'third', 'last', 'basic']);
      expect(
        model()
          .props('formGroups')
          .find((group: { id: string }) => group.id === 'basic')
          ?.fields.map((field: { id: string }) => field.id),
      ).toEqual(['b']);
      await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
      await page.getByRole('button', { name: '保存并生效', exact: true }).click();
      await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeDisabled();
      await page.getByRole('button', { name: '刷新：页面结构', exact: true }).click();
      await expect.poll(visible).toEqual(['empty', 'third', 'last', 'basic'].map((id) => `edit:group:${id}`));
    } finally {
      await commands.treeRelease();
      markers.forEach((marker) => marker.remove());
      wrapper.unmount();
    }
  },
);

it('moves a group field after its group through the structure tree and persists the mixed order', async () => {
  await page.viewport(1082, 1000);
  configureModuleContext({ http: placementHttp([]) });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 960 } });
  const node = (key: string) => `[data-ui-tree-key="${key}"]`;
  const model = () => wrapper.findComponent(PageCompositionTree);
  const order = () =>
    model()
      .props('formOrder')!
      .map((item: { kind: string; id: string }) => `${item.kind}:${item.id}`);
  try {
    await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
    await page.getByText('表单', { exact: true }).click();
    await expect.poll(() => wrapper.find(node('ui:group-field:form:basic:b')).exists()).toBe(true);
    await commands.treeGesture(node('ui:group-field:form:basic:b'), node('ui:group:form:basic'), 0.95);
    await expect.poll(order).toEqual(['field:a', 'group:basic', 'field:b', 'group:empty']);
    expect(model().props('formGroups')[0].fields).toEqual([]);
    await expect
      .poll(() => {
        const fields = wrapper
          .findComponent({ name: 'PageCompositionDescriptorPreview' })
          .findComponent({ name: 'RecordFormFields' })
          .props('fields');
        return fields.has('b') && !fields.get('b')?.formGroup;
      })
      .toBe(true);
    await page.getByRole('button', { name: '保存并生效', exact: true }).click();
    await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeDisabled();
    await page.getByRole('button', { name: '刷新：页面结构', exact: true }).click();
    await expect.poll(order).toEqual(['field:a', 'group:basic', 'field:b', 'group:empty']);
    await commands.treeGesture(node('ui:field:form:b'), node('ui:group:form:basic'), 0.5);
    await expect
      .poll(() =>
        model()
          .props('formGroups')[0]
          .fields.map((field: { id: string }) => field.id),
      )
      .toEqual(['b']);
  } finally {
    await commands.treeRelease();
    wrapper.unmount();
  }
});

it('reorders query summaries with a real tree insertion target without opening their editor', async () => {
  await page.viewport(1082, 814);
  const requests: HttpRequestOptions[] = [];
  configureModuleContext({
    http: placementHttp(
      requests,
      false,
      'LIST_CARD',
      false,
      4,
      undefined,
      false,
      ['a'],
      [
        { key: 'count', label: '匹配记录数', source: 'MATCHED_COUNT' },
        { key: 'amount', label: '采购金额合计', source: 'SUM', fieldName: 'a' },
        { key: 'supplier', label: '供应商统计', source: 'GROUPED', groupByField: 'b' },
      ],
    ),
  });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 760 } });
  const tree = () => wrapper.findComponent(PageCompositionTree);
  const count = '[data-ui-tree-key="ui:summary:count"]';
  const supplier = '[data-ui-tree-key="ui:summary:supplier"]';
  try {
    await expect.poll(() => wrapper.find(count).exists() && wrapper.find(supplier).exists()).toBe(true);
    await commands.treeGesture(supplier, count, 0.1, 'hold');
    expect(wrapper.get(count).classes()).toContain('ui-tree-node--drop-before');
    expect(wrapper.get(`${count} .ui-tree-node__drop-indicator--before`).isVisible()).toBe(true);
    await commands.treeRelease();
    await expect
      .poll(() =>
        tree()
          .props('querySummaries')
          ?.map((summary: { key: string }) => summary.key),
      )
      .toEqual(['supplier', 'count', 'amount']);
    expect(
      wrapper
        .findAllComponents({ name: 'RecordDetailDrawer' })
        .find((drawer) => drawer.props('title') === '汇总统计')
        ?.props('open'),
    ).toBe(false);
    await page.getByRole('button', { name: '保存并生效', exact: true }).click();
    await expect.poll(() => requests.some((request) => request.path.endsWith('/draft/publish'))).toBe(true);
    const saved = requests.find((request) => request.path.endsWith('/draft/publish'))!;
    expect(
      JSON.parse((saved.body as { uiTreeJson: string }).uiTreeJson).querySummaries.map(
        (summary: { key: string }) => summary.key,
      ),
    ).toEqual(['supplier', 'count', 'amount']);
  } finally {
    await commands.treeRelease();
    wrapper.unmount();
  }
});
