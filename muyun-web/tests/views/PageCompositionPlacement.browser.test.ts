import { PlacementHost, placementHttp } from './pageCompositionPlacementFixtures';
import { mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import { page, commands, userEvent } from 'vitest/browser';
import { configureModuleContext, type HttpRequestOptions } from '@/web-core';
import PageCompositionTree from '@/views/PageCompositionTree.vue';
import PageCompositionDescriptorPreview from '@/views/PageCompositionDescriptorPreview.vue';

// The standalone layout host has no workbench header; global success notices
// would overlap its preview controls and pause their timeout under the pointer.
vi.mock('@/platform-components/platformErrorFeedback', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/platform-components/platformErrorFeedback')>()),
  presentPlatformSuccess: vi.fn(),
}));

it('drags a recursively loaded reference path into list and form, then restores it after saving', async () => {
  await page.viewport(1082, 814);
  const requests: HttpRequestOptions[] = [];
  const referenceRequests: string[] = [];
  const base = placementHttp(requests);
  const records = (items: unknown[]) => ({ records: items, pages: 1, totalKnown: true });
  configureModuleContext({
    http: {
      request: async <T>(request: HttpRequestOptions) => {
        if (request.path.includes('/page-reference-fields')) referenceRequests.push(request.path);
        if (request.path === '/platform.metadata/main/fields/query')
          return records([
            { id: 'a', fieldName: 'a', title: '字段甲', fieldOwnership: 'BUSINESS', fieldForm: 'PHYSICAL' },
            { id: 'b', fieldName: 'b', title: '字段乙', fieldOwnership: 'BUSINESS', fieldForm: 'PHYSICAL' },
            {
              id: 'supplierId',
              fieldName: 'supplierId',
              title: '供应商',
              fieldOwnership: 'BUSINESS',
              fieldForm: 'PHYSICAL',
            },
          ]) as T;
        if (request.path === '/platform.module/education.placement/page-reference-fields')
          return {
            moduleAlias: 'education.placement',
            path: '',
            fields: [
              { id: 'a', name: 'a', label: '字段甲' },
              { id: 'b', name: 'b', label: '字段乙' },
              {
                id: 'supplierId',
                name: 'supplierId',
                label: '供应商',
                referenceModuleAlias: 'education.supplier',
                referenceCardinality: 'ONE',
                expandable: true,
              },
            ],
          } as T;
        if (request.path.endsWith('page-reference-fields?path=supplierId'))
          return {
            moduleAlias: 'education.placement',
            path: 'supplierId',
            fields: [
              {
                id: 'supplierId.organizationId',
                name: 'supplierId.organizationId',
                label: '所属组织',
                referenceModuleAlias: 'iam.organization',
                referenceCardinality: 'ONE',
                expandable: true,
                readOnly: true,
              },
            ],
          } as T;
        if (request.path.endsWith('page-reference-fields?path=supplierId.organizationId'))
          return {
            moduleAlias: 'education.placement',
            path: 'supplierId.organizationId',
            fields: [
              {
                id: 'supplierId.organizationId.title',
                name: 'supplierId.organizationId.title',
                label: '组织名称',
                readOnly: true,
              },
            ],
          } as T;
        return base.request<T>(request);
      },
    },
  });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 760 } });
  const source = '[data-ui-tree-key="metadata:field:supplierId.organizationId.title"]';
  try {
    await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
    await page.elementLocator(wrapper.get('[data-ui-tree-key="metadata:field:supplierId"]').element).click();
    await userEvent.keyboard('{ArrowRight}');
    await expect
      .poll(() => wrapper.find('[data-ui-tree-key="metadata:field:supplierId.organizationId"]').exists())
      .toBe(true);
    await page
      .elementLocator(wrapper.get('[data-ui-tree-key="metadata:field:supplierId.organizationId"]').element)
      .click();
    await userEvent.keyboard('{ArrowRight}');
    await expect.poll(() => wrapper.find(source).exists()).toBe(true);
    await commands.treeGesture(source, 'th:has([data-page-composition-layout-key="list:header:a"])', 0.5);
    await expect
      .poll(() =>
        wrapper
          .findComponent(PageCompositionTree)
          .props('listFields')
          .some((field: { fieldName: string }) => field.fieldName === 'supplierId.organizationId.title'),
      )
      .toBe(true);
    await page.getByText('表单', { exact: true }).click();
    await expect.poll(() => wrapper.find('[data-ui-drop-key="edit:field:a"]').exists()).toBe(true);
    // The first placement reparses the descriptor asynchronously; wait for the next drop to be enabled.
    await expect
      .poll(() => wrapper.findComponent(PageCompositionDescriptorPreview).props('placementDisabled'))
      .toBe(false);
    await commands.treeGesture(source, '[data-ui-drop-key="edit:field:a"]', 0.5);
    await expect
      .poll(() =>
        wrapper
          .findComponent(PageCompositionTree)
          .props('formFields')
          .some(
            (field: { fieldName: string; properties?: { readOnly?: boolean } }) =>
              field.fieldName === 'supplierId.organizationId.title' && field.properties?.readOnly === true,
          ),
      )
      .toBe(true);
    await page.getByRole('button', { name: '保存并生效', exact: true }).click();
    await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeDisabled();
    await page.getByRole('button', { name: '刷新：页面结构', exact: true }).click();
    await expect
      .poll(() =>
        wrapper
          .findComponent(PageCompositionTree)
          .props('formFields')
          .some((field: { fieldName: string }) => field.fieldName === 'supplierId.organizationId.title'),
      )
      .toBe(true);
    expect(referenceRequests).toContain(
      '/platform.module/education.placement/page-reference-fields?path=supplierId.organizationId',
    );
  } finally {
    await commands.treeRelease();
    wrapper.unmount();
  }
});

it('renders full-width groups and empty group titles in the page preview', async () => {
  await page.viewport(1082, 814);
  configureModuleContext({ http: placementHttp([]) });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 760 } });
  try {
    await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
    await expect
      .poll(() => !(wrapper.get('input[value="detail"]').element as HTMLInputElement).disabled)
      .toBe(true);
    await expect.poll(() => wrapper.find('[data-testid="page-composer-list-preview"]').exists()).toBe(true);
    await page.elementLocator(wrapper.get('input[value="detail"]').element.closest('label')!).click();
    const selector = '[data-composer-target="detail:group:basic"]';
    await expect.poll(() => wrapper.find(selector).exists()).toBe(true);
    const grid = wrapper.get('.record-detail-fields').element.getBoundingClientRect();
    const heading = wrapper.get(selector).element.getBoundingClientRect();
    const field = wrapper.get('[data-field-name="b"]').element.getBoundingClientRect();
    expect(Math.abs(heading.width - grid.width)).toBeLessThan(2);
    expect(field.top).toBeGreaterThanOrEqual(heading.bottom);
    expect(wrapper.get('[data-composer-target="detail:group:empty"]').text()).toContain('空分组');
    expect(
      wrapper.findAll('.record-detail-fields h3, .record-detail-fields dt').map((node) => node.text()),
    ).toEqual(['字段甲', '基本分组', '自定义乙', '空分组']);
  } finally {
    wrapper.unmount();
  }
});

it.each([760, 480])('uses one tree scrollport and reaches both ends at %ipx height', async (height) => {
  await page.viewport(1082, 814);
  configureModuleContext({ http: placementHttp([], true, 'LIST_CARD', true, 20) });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height } });
  const selector = '.page-composition-tree__ui-tree';
  try {
    await expect.poll(() => wrapper.find('[data-ui-tree-key="ui:field:form:t"]').exists()).toBe(true);
    const tree = wrapper.get(selector).element as HTMLElement;
    const field = wrapper.get('[data-ui-tree-key="ui:field:form:a"]').element;
    const scrollports = [];
    for (let parent = field.parentElement; parent; parent = parent.parentElement) {
      if (
        /(auto|scroll)/.test(getComputedStyle(parent).overflowY) &&
        parent.scrollHeight > parent.clientHeight
      ) {
        scrollports.push(parent);
      }
    }
    expect(scrollports).toEqual([tree]);
    const header = wrapper.get('[data-testid="page-composer-ui-tree"]').element.parentElement!
      .previousElementSibling!;
    const headerTop = header.getBoundingClientRect().top;
    await commands.treeWheel(selector, 5000);
    await expect.poll(() => tree.scrollTop).toBeGreaterThan(0);
    const last = wrapper.findAll(`${selector} [data-ui-tree-key]`).at(-1)!.element;
    await expect
      .poll(() => last.getBoundingClientRect().bottom <= tree.getBoundingClientRect().bottom + 1)
      .toBe(true);
    await commands.treeWheel(selector, -5000);
    await expect.poll(() => tree.scrollTop).toBe(0);
    expect(header.getBoundingClientRect().top).toBe(headerTop);
    await page.elementLocator(field).click();
    const before = tree.scrollTop;
    await commands.treeScrollGesture('[data-ui-tree-key="ui:field:form:a"]', selector);
    await expect.poll(() => tree.scrollTop).toBeGreaterThan(before);
    await userEvent.keyboard('{Escape}');
    await commands.treeRelease();
  } finally {
    wrapper.unmount();
  }
});

it('uses the table cells as the held list-column boundary and has no trailing drop strip', async () => {
  await page.viewport(1087, 814);
  configureModuleContext({ http: placementHttp([]) });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 774 } });
  const model = () => wrapper.findComponent(PageCompositionTree);
  const header = (name: string) => `[data-page-composition-layout-key="list:header:${name}"]`;
  const field = (name: string) => `[data-page-composition-layout-key="list:field:${name}"]`;
  const headerCell = (name: string) => `th:has(${header(name)})`;
  const handle = (name: string) => `[data-composer-drag="list:header:${name}"]`;
  const columnPartBounds = (name: string, part: 'header' | 'field') => {
    const root = wrapper.get('[data-testid="page-composer-list-preview"]').element;
    const cells = [
      ...root.querySelectorAll<HTMLElement>(`[data-page-composition-layout-key="list:${part}:${name}"]`),
    ].map((element) => element.closest<HTMLElement>('th, td')!.getBoundingClientRect());
    return {
      left: Math.min(...cells.map((rect) => rect.left)),
      right: Math.max(...cells.map((rect) => rect.right)),
    };
  };
  const actualColumnBounds = (name: string) => {
    const root = wrapper.get('[data-testid="page-composer-list-preview"]').element;
    const cells = ['header', 'field'].flatMap((part) =>
      [
        ...root.querySelectorAll<HTMLElement>(`[data-page-composition-layout-key="list:${part}:${name}"]`),
      ].map((element) => element.closest<HTMLElement>('th, td')!.getBoundingClientRect()),
    );
    return {
      left: Math.min(...cells.map((rect) => rect.left)),
      top: Math.min(...cells.map((rect) => rect.top)),
      right: Math.max(...cells.map((rect) => rect.right)),
      bottom: Math.max(...cells.map((rect) => rect.bottom)),
    };
  };
  const expectColumnCellsAligned = (name: string) => {
    const headerBounds = columnPartBounds(name, 'header');
    const fieldBounds = columnPartBounds(name, 'field');
    expect(Math.abs(headerBounds.left - fieldBounds.left)).toBeLessThan(2);
    expect(Math.abs(headerBounds.right - fieldBounds.right)).toBeLessThan(2);
  };
  const expectColumnOutline = (name: string) => {
    const expected = actualColumnBounds(name);
    const outline = wrapper.get('.page-composer-column-drag-outline').element;
    const actual = outline.getBoundingClientRect();
    const detail = JSON.stringify({ expected, actual });
    expect(Math.abs(actual.left - (expected.left - 2)), detail).toBeLessThan(2);
    expect(Math.abs(actual.top - (expected.top - 2)), detail).toBeLessThan(2);
    expect(Math.abs(actual.right - (expected.right + 2)), detail).toBeLessThan(2);
    expect(Math.abs(actual.bottom - (expected.bottom + 2)), detail).toBeLessThan(2);
    const style = getComputedStyle(outline);
    expect(style.borderTopWidth).toBe('2px');
    expect(style.borderTopStyle).toBe('solid');
    expect(style.borderTopColor).toBe('rgb(245, 190, 44)');
    expect(wrapper.text()).not.toContain('拖到此处添加末列');
  };
  const settled = async () =>
    expect
      .poll(
        () =>
          wrapper.element
            .getAnimations({ subtree: true })
            .filter((animation: Animation) => animation.playState === 'running').length,
      )
      .toBe(0);
  const columnAnimations = () =>
    wrapper
      .get('[data-testid="page-composer-list-preview"]')
      .element.getAnimations({ subtree: true })
      .filter((animation: Animation) => {
        const target = animation.effect instanceof KeyframeEffect ? animation.effect.target : undefined;
        return target instanceof HTMLElement && target.matches('th, td');
      });
  // Capture the actual FLIP animation before the browser gesture RPC returns. A busy CI
  // worker may otherwise finish its 160 ms lifetime before this test can pause it.
  let holdColumnAnimationMidpoint = false;
  const animate = Element.prototype.animate;
  const animateSpy = vi.spyOn(Element.prototype, 'animate').mockImplementation(function (
    this: Element,
    keyframes,
    options,
  ) {
    const animation = animate.call(this, keyframes, options);
    if (
      holdColumnAnimationMidpoint &&
      this instanceof HTMLElement &&
      this.matches('th, td') &&
      typeof options === 'object' &&
      options?.duration === 160
    ) {
      animation.pause();
      animation.currentTime = 80;
    }
    return animation;
  });
  const assertOutlineAtColumnAnimationMidpoint = async (name: string) => {
    await expect.poll(() => columnAnimations().length).toBeGreaterThan(0);
    const animations = columnAnimations();
    expect(animations.some((animation) => animation.effect?.getTiming().duration === 160)).toBe(true);
    animations.forEach((animation) => {
      animation.pause();
      animation.currentTime = 80;
    });
    await expect
      .poll(() => {
        try {
          expectColumnOutline(name);
          expectColumnCellsAligned(name);
          return true;
        } catch {
          return false;
        }
      })
      .toBe(true);
    holdColumnAnimationMidpoint = false;
    animations.forEach((animation) => animation.play());
  };
  const listColumnOrder = () =>
    wrapper
      .findAll('[data-page-composition-layout-key^="list:header:"]')
      .map((element) => element.attributes('data-page-composition-layout-key')?.split(':').at(-1) ?? '');
  try {
    await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
    await expect.poll(() => wrapper.find(header('a')).exists()).toBe(true);
    expect(wrapper.text()).not.toContain('拖到此处添加末列');
    expect(wrapper.find('[data-composer-target="list:end"]').exists()).toBe(false);

    // A palette field gets a real temporary column, bounded by both its header and preview cell.
    await commands.treeGesture('[data-ui-tree-key="metadata:field:b"]', headerCell('a'), 0.5, 'hold', 0.1);
    await expect.poll(() => wrapper.find('.page-composer-column-drag-outline').exists()).toBe(true);
    await expect.poll(() => actualColumnBounds('b').bottom).toBeGreaterThan(actualColumnBounds('b').top);
    await settled();
    expectColumnOutline('b');
    await commands.treeRelease();
    await expect
      .poll(() =>
        model()
          .props('listFields')
          .map((field: { id: string }) => field.id),
      )
      .toEqual(['b', 'a']);

    // An existing column uses the exact same full-column boundary, then Escape restores the draft.
    await expect
      .element(page.elementLocator(wrapper.get(handle('b')).element))
      .toHaveAttribute('aria-disabled', 'false');
    await settled();
    holdColumnAnimationMidpoint = true;
    await commands.treeGesture(handle('b'), field('a'), 0.5, 'hold', 0.99);
    await expect.poll(() => wrapper.find('.page-composer-column-drag-outline').exists()).toBe(true);
    await assertOutlineAtColumnAnimationMidpoint('b');
    expect(listColumnOrder()).toEqual(['a', 'b']);
    // Crossing the same slot repeatedly exercises moving table-cell hit boxes while FLIP is active.
    await commands.treeMove(field('a'), 0.5, 0.01);
    await expect.poll(() => wrapper.find('.page-composer-column-drag-outline').exists()).toBe(true);
    await expect.poll(listColumnOrder).toEqual(['b', 'a']);
    await settled();
    await commands.treeMove(headerCell('a'), 0.5, 0.99);
    await expect.poll(listColumnOrder).toEqual(['a', 'b']);
    await settled();
    expectColumnOutline('b');
    await userEvent.keyboard('{Escape}');
    await commands.treeRelease();
    await expect.poll(() => wrapper.find('.page-composer-column-drag-outline').exists()).toBe(false);
    expect(
      model()
        .props('listFields')
        .map((field: { id: string }) => field.id),
    ).toEqual(['b', 'a']);

    await settled();
    await expect
      .element(page.elementLocator(wrapper.get(handle('b')).element))
      .toHaveAttribute('aria-disabled', 'false');
    await commands.treeGesture(handle('b'), headerCell('a'), 0.5, 'hold', 0.9);
    await commands.treeRelease();
    await expect
      .poll(() =>
        model()
          .props('listFields')
          .map((field: { id: string }) => field.id),
      )
      .toEqual(['a', 'b']);
  } finally {
    animateSpy.mockRestore();
    await userEvent.keyboard('{Escape}');
    await commands.treeRelease();
    wrapper.unmount();
  }
});

it('keeps an external field under the current two-column list receiver while its temporary third column reflows', async () => {
  await page.viewport(1087, 814);
  configureModuleContext({
    http: placementHttp([], false, 'LIST_CARD', false, 4, undefined, false, ['a', 'b']),
  });
  const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 774 } });
  const invalidDrop = document.createElement('span');
  invalidDrop.id = 'list-external-invalid-drop';
  invalidDrop.style.cssText = 'position:fixed;left:1px;top:1px;width:1px;height:1px;pointer-events:none';
  document.body.append(invalidDrop);
  const header = (name: string) => `[data-page-composition-layout-key="list:header:${name}"]`;
  const headerCell = (name: string) => `th:has(${header(name)})`;
  const field = (name: string) => `[data-page-composition-layout-key="list:field:${name}"]`;
  const previewOrder = () =>
    wrapper
      .findAll('[data-page-composition-layout-key^="list:header:"]')
      .map((element) => element.attributes('data-page-composition-layout-key')?.split(':').at(-1) ?? '');
  const draftOrder = () =>
    wrapper
      .findComponent(PageCompositionTree)
      .props('listFields')
      .map((entry: { id: string }) => entry.id);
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
    await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
    // The customer's two visible columns are already rendered; this hold adds the third.
    await expect.poll(previewOrder).toEqual(['a', 'b']);
    await expect.poll(() => wrapper.find(header('b')).exists()).toBe(true);

    await commands.treeGesture('[data-ui-tree-key="metadata:field:e"]', headerCell('b'), 0.5, 'hold', 0.5);
    await expect.poll(previewOrder).toEqual(['a', 'e', 'b']);
    await settled();

    // Follow the visible table cells, without releasing: first, middle, end, then back to middle.
    await commands.treeMove(header('a'), 0.5, 0.01);
    await expect.poll(previewOrder).toEqual(['e', 'a', 'b']);
    await settled();
    await commands.treeMove(field('a'), 0.5, 0.99);
    await expect.poll(previewOrder).toEqual(['a', 'e', 'b']);
    await settled();
    await commands.treeMove(field('b'), 0.5, 0.99);
    await expect.poll(previewOrder).toEqual(['a', 'b', 'e']);
    await settled();
    await commands.treeMove(field('a'), 0.5, 0.99);
    await expect.poll(previewOrder).toEqual(['a', 'e', 'b']);
    expect(draftOrder()).toEqual(['a', 'b']);

    await userEvent.keyboard('{Escape}');
    await commands.treeRelease();
    await expect.poll(previewOrder).toEqual(['a', 'b']);
    expect(draftOrder()).toEqual(['a', 'b']);
    await settled();

    // Leaving the actual table receiver clears the candidate; the hand-off cache must not append.
    await commands.treeGesture('[data-ui-tree-key="metadata:field:e"]', headerCell('b'), 0.5, 'hold', 0.5);
    await expect.poll(previewOrder).toEqual(['a', 'e', 'b']);
    await commands.treeMove('#list-external-invalid-drop');
    await expect.poll(previewOrder).toEqual(['a', 'b']);
    await commands.treeRelease();
    expect(draftOrder()).toEqual(['a', 'b']);
    await settled();

    await commands.treeGesture('[data-ui-tree-key="metadata:field:e"]', headerCell('b'), 0.5, 'hold', 0.5);
    await expect.poll(previewOrder).toEqual(['a', 'e', 'b']);
    await settled();
    await commands.treeMove(field('b'), 0.5, 0.99);
    await expect.poll(previewOrder).toEqual(['a', 'b', 'e']);
    await settled();
    const columnWidths = () =>
      ['a', 'b', 'e'].flatMap((name) =>
        [headerCell(name), `td:has(${field(name)})`].map(
          (selector) => wrapper.get(selector).element.getBoundingClientRect().width,
        ),
      );
    const heldWidths = columnWidths();
    await commands.treeRelease();
    await expect.poll(draftOrder).toEqual(['a', 'b', 'e']);
    await expect
      .poll(() =>
        wrapper
          .findComponent(PageCompositionDescriptorPreview)
          .props('descriptor')
          .page?.list?.fields.fields?.some((entry) => entry.fieldRef.fieldName === 'e'),
      )
      .toBe(true);
    await settled();
    columnWidths().forEach((width, index) => expect(Math.abs(width - heldWidths[index]!)).toBeLessThan(1));
  } finally {
    await userEvent.keyboard('{Escape}');
    await commands.treeRelease();
    invalidDrop.remove();
    wrapper.unmount();
  }
});

it.each([1440, 980])(
  'places A into B/C precisely and reorders C without changing field facts at %ipx',
  async (width) => {
    await page.viewport(width, 950);
    const requests: HttpRequestOptions[] = [];
    configureModuleContext({ http: placementHttp(requests) });
    const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 900 } });
    const source = (name: string) => `[data-ui-tree-key="metadata:field:${name}"]`;
    const header = (name: string) => `th:has([data-page-composition-layout-key="list:header:${name}"])`;
    const handle = (key: string) => `[data-composer-drag="${key}"]`;
    const target = (key: string) => `[data-composer-target="${key}"][tabindex]`;
    const model = () => wrapper.findComponent(PageCompositionTree);
    const ready = async () => {
      await expect
        .element(page.elementLocator(wrapper.get(handle('list:header:a')).element))
        .toHaveAttribute('aria-disabled', 'false');
      await expect
        .poll(
          () =>
            wrapper
              .get('[data-testid="page-composer-list-preview"]')
              .element.getAnimations({ subtree: true })
              .filter((animation: Animation) => animation.playState === 'running').length,
        )
        .toBe(0);
    };
    try {
      await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeEnabled();
      await expect.poll(() => wrapper.find(header('a')).exists()).toBe(true);
      await ready();
      // A -> C: drop at the left edge of the first column, not the canvas root.
      await commands.treeGesture(source('b'), header('a'), 0.5, 'hold', 0.1);
      await expect.poll(() => wrapper.find('.page-composer-drop-indicator').exists()).toBe(false);
      await commands.treeRelease();
      await expect
        .poll(() =>
          model()
            .props('listFields')
            .map((field: { id: string }) => field.id),
        )
        .toEqual(['b', 'a']);
      await ready();
      // A -> B retains the same before/after contract.
      await commands.treeGesture(source('c'), '[data-ui-tree-key="ui:field:list:a"]', 0.1);
      await expect
        .poll(() =>
          model()
            .props('listFields')
            .map((field: { id: string }) => field.id),
        )
        .toEqual(['b', 'c', 'a']);
      await ready();
      // C -> C from a real handle. Drop to the right of a later column; remove-before-insert matters.
      await commands.treeGesture(handle('list:header:b'), header('a'), 0.5, 'drop', 0.9);
      await expect
        .poll(() =>
          model()
            .props('listFields')
            .map((field: { id: string }) => field.id),
        )
        .toEqual(['c', 'a', 'b']);
      await ready();
      await commands.treeGesture(handle('list:header:c'), header('b'), 0.5, 'escape', 0.9);
      expect(
        model()
          .props('listFields')
          .map((field: { id: string }) => field.id),
      ).toEqual(['c', 'a', 'b']);
      // Blank preview background is not an implicit append target.
      await commands.treeGesture(source('b'), '[data-testid="page-composer-list-preview"]', 0.98);
      expect(
        model()
          .props('listFields')
          .map((field: { id: string }) => field.id),
      ).toEqual(['c', 'a', 'b']);
      await page.getByText('表单', { exact: true }).click();
      await expect
        .element(page.elementLocator(wrapper.get(handle('edit:field:a')).element))
        .toHaveAttribute('aria-disabled', 'false');
      // A -> exact empty group; then C -> root form after an existing field.
      await commands.treeGesture(source('c'), target('edit:container:group:empty'), 0.5);
      await expect
        .poll(() =>
          model()
            .props('formGroups')[1]
            .fields.map((field: { id: string }) => field.id),
        )
        .toEqual(['c']);
      await expect
        .element(page.elementLocator(wrapper.get(handle('edit:field:b')).element))
        .toHaveAttribute('aria-disabled', 'false');
      await commands.treeGesture(
        handle('edit:field:b'),
        '[data-page-composition-layout-key="edit:field:a"]',
        0.5,
        'drop',
        0.9,
      );
      await expect
        .poll(() =>
          model()
            .props('formFields')
            .map((field: { id: string }) => field.id),
        )
        .toEqual(['a', 'b']);
      expect(model().props('formFields')[1].properties).toEqual({ label: '自定义乙', readOnly: true });
      await expect
        .element(page.elementLocator(wrapper.get(handle('edit:group:empty')).element))
        .toHaveAttribute('aria-disabled', 'false');
      await expect
        .poll(
          () =>
            wrapper.element
              .getAnimations({ subtree: true })
              .filter((animation: Animation) => animation.playState === 'running').length,
        )
        .toBe(0);
      await commands.treeGesture(handle('edit:group:empty'), target('edit:group:basic'), 0.1);
      await expect
        .poll(() =>
          model()
            .props('formGroups')
            .map((group: { id: string }) => group.id),
        )
        .toEqual(['empty', 'basic']);
      await expect
        .element(page.elementLocator(wrapper.get(handle('edit:field:a')).element))
        .toHaveAttribute('aria-disabled', 'false');
      // Input values remain editable; dragging uses a dedicated grip.
      await page.getByRole('textbox', { name: '字段甲', exact: true }).fill('示例输入');
      expect(model().props('formFields')[0].fieldName).toBe('a');
      await page.getByRole('button', { name: '保存并生效', exact: true }).click();
      await expect.element(page.getByRole('button', { name: '保存并生效', exact: true })).toBeDisabled();
      await page.getByRole('button', { name: '刷新：页面结构', exact: true }).click();
      await expect
        .poll(() =>
          model()
            .props('listFields')
            .map((field: { id: string }) => field.id),
        )
        .toEqual(['c', 'a', 'b']);
      expect(
        model()
          .props('formGroups')
          .map((group: { id: string }) => group.id),
      ).toEqual(['empty', 'basic']);
      expect(requests.filter((request) => /\/fields\/(insert|update|delete)/.test(request.path))).toEqual([]);
    } finally {
      wrapper.unmount();
    }
  },
);

it.each(['TREE_CARD', 'MICRO_LIST_CARD'])(
  'fills %s title, secondary and quick search using real tree gestures',
  async (mode) => {
    await page.viewport(1440, 950);
    const requests: HttpRequestOptions[] = [];
    configureModuleContext({ http: placementHttp(requests, false, mode) });
    const wrapper = mount(PlacementHost, { attachTo: document.body, props: { height: 900 } });
    const tree = () => wrapper.findComponent(PageCompositionTree);
    try {
      await expect.poll(() => wrapper.find('[data-ui-tree-key="ui:explorer-title"]').exists()).toBe(true);
      await commands.treeGesture(
        '[data-ui-tree-key="metadata:field:a"]',
        '[data-ui-tree-key="ui:explorer-title"]',
      );
      await expect.poll(() => tree().props('explorerTitle')).toBe('字段甲');
      await commands.treeGesture(
        '[data-ui-tree-key="metadata:field:b"]',
        '[data-ui-tree-key="ui:explorer-secondary"]',
      );
      await expect.poll(() => tree().props('explorerSecondary')).toBe('字段乙');
      await commands.treeGesture(
        '[data-ui-tree-key="metadata:field:c"]',
        '[data-ui-tree-key="ui:template:list:quick-search"]',
      );
      await expect
        .poll(() =>
          tree()
            .props('quickSearchFields')
            ?.map((field: { fieldName: string }) => field.fieldName),
        )
        .toContain('c');
      const quick = wrapper.get('[data-ui-tree-key="ui:template:list:quick-search"]');
      await page.elementLocator(quick.element).dblClick();
      await page.getByRole('textbox', { name: '搜索占位提示', exact: true }).fill('按任务名称查找');
      await page.getByRole('button', { name: '关闭', exact: true }).click();
      await page.getByRole('button', { name: '保存并生效', exact: true }).click();
      await expect.poll(() => requests.some((request) => request.path.endsWith('/draft/publish'))).toBe(true);
      const saved = requests.find((request) => request.path.endsWith('/draft/publish'))!;
      const json = JSON.parse((saved.body as { uiTreeJson: string }).uiTreeJson);
      expect(json.mode).toBe(mode);
      expect(json.props.list.searchPlaceholder).toBe('按任务名称查找');
      expect(json.nodes.find((node: { slot: string }) => node.slot === 'explorer')).toMatchObject({
        titleField: 'a',
        secondaryField: 'b',
      });
      expect(json.quickSearchFields).toContain('c');
    } finally {
      wrapper.unmount();
    }
  },
);
