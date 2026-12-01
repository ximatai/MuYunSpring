import { readFileSync } from 'node:fs';
import * as Vue from 'vue';
import { flushPromises, mount } from '@vue/test-utils';
import { expect, it } from 'vitest';
import catalog from '../../../../contracts/business-icons.json';
import type * as Consumer from '../../../src/consumer';

it('uses the installed icon picker and localized business catalog in a category form', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk: Pick<
    typeof Consumer,
    'UiIconPicker' | 'businessIconNames' | 'businessIconOptions' | 'createLanguageContext'
  > & { ExplorerConsumer: Vue.Component } = new Function(
    'Vue',
    `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`,
  )(Vue);
  expect(sdk.UiIconPicker).toBeDefined();
  expect(sdk.businessIconNames).toEqual(Object.keys(catalog));
  const language = sdk.createLanguageContext({ languageTag: 'zh-CN' });
  const options = sdk.businessIconOptions(language);
  expect(options.map(({ name }) => name)).toEqual(sdk.businessIconNames);
  expect(options.find(({ name }) => name === 'mail')?.label).toBe('信封');
  language.setLanguage('en');
  expect(sdk.businessIconOptions(language).find(({ name }) => name === 'mail')?.label).toBe('Envelope');

  const wrapper = mount(sdk.ExplorerConsumer, { attachTo: document.body });
  const form = wrapper.get('form[aria-label="项目分类"]');
  const trigger = form.get('button[aria-expanded]');
  try {
    expect(trigger.attributes('aria-label')).toBe('分类图标 · 选择图标');
    expect(trigger.findAll('svg')).toHaveLength(1); // Only the disclosure caret.
    expect(form.get('output').text()).toBe('未设置');
    await trigger.trigger('click');
    await flushPromises();
    expect(form.get('[role="group"]').findAll('button')).toHaveLength(sdk.businessIconNames.length);
    await form.get('button[aria-label="信封"]').trigger('click');
    expect(form.get('output').text()).toBe('mail');
    expect(trigger.find('svg[data-icon="mail"]').exists()).toBe(true);

    await trigger.trigger('click');
    await wrapper.setProps({ categoryIconDisabled: true });
    expect(trigger.attributes('disabled')).toBeDefined();
    expect(form.find('[role="group"]').exists()).toBe(false);
    await trigger.trigger('click');
    expect(form.get('output').text()).toBe('mail');

    await wrapper.setProps({ categoryIconDisabled: false, categoryIconReadonly: true });
    expect(trigger.attributes('disabled')).toBeUndefined();
    expect(trigger.attributes('aria-disabled')).toBe('true');
    await trigger.trigger('click');
    expect(form.find('[role="group"]').exists()).toBe(false);
    expect(form.get('output').text()).toBe('mail');
  } finally {
    wrapper.unmount();
  }
});
