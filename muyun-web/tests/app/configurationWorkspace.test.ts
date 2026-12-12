import { expect, it, vi } from 'vitest';
import { createConfigurationWorkspace } from '@/app/configurationWorkspace';
import { createMetadataWorkspace } from '@/views/metadataWorkspace';
import { createBusinessRuleWorkspace } from '@/views/businessRuleWorkspace';

it('moves focus without discarding sessions and ignores callbacks from a previous identity', () => {
  let owner = 'tenant-a';
  const identity = () => owner;
  const http = { request: vi.fn() };
  const host = createConfigurationWorkspace();
  const metadata = host.register((focus) =>
    createMetadataWorkspace(http, identity, () => true, undefined, focus),
  );
  const rules = host.register((focus) =>
    createBusinessRuleWorkspace(http, identity, () => true, undefined, focus),
  );
  const first = metadata.session('sales.order');
  const second = rules.session('sales.order');
  const invalidate = vi.spyOn(first, 'invalidateConfirmations');
  metadata.focus(first);
  metadata.focus(first);
  expect(invalidate).not.toHaveBeenCalled();
  expect(host.contribution.editor?.()?.kind).toBe('metadata');
  const initial = host.contribution.current().revision;
  rules.focus(second);
  expect(host.contribution.current().revision).not.toBe(initial);
  expect(invalidate).toHaveBeenCalledTimes(1);
  expect(metadata.editor()).toBeUndefined();
  expect(metadata.session('sales.order')).toBe(first);
  expect(host.contribution.editor?.()?.kind).toBe('rules');
  const tools = host.contribution.capabilities().map((tool) => tool.descriptor.code);
  expect(tools).toContain('rules.select-module');
  expect(tools).toContain('configuration.select-metadata-module');
  owner = 'tenant-b';
  host.resetScope();
  expect(host.contribution.editor?.()).toBeUndefined();
  metadata.focus(first);
  expect(host.active()).toBeUndefined();
  expect(metadata.session('sales.order')).not.toBe(first);
  host.dispose();
});

it('accepts another editor without peer wiring and stops consuming its facts on removal', () => {
  const host = createConfigurationWorkspace();
  const add = (key: string) =>
    host.register((focus) => ({
      focus,
      clearFocus: vi.fn(),
      resetScope: vi.fn(),
      dispose: vi.fn(),
      editor: () => ({ title: key, hasUnsavedChanges: false, visible: true }),
      current: () => ({ revision: key, facts: { [key]: true } }),
      capabilities: () => [],
    }));
  const editors = ['a', 'b', 'c', 'd', 'e'].map(add);
  const [first, , , , last] = editors;
  first!.focus();
  last!.focus();
  expect(first!.clearFocus).toHaveBeenCalledOnce();
  expect(host.contribution.current().facts).toEqual({ a: true, b: true, c: true, d: true, e: true });
  const before = host.contribution.current().revision;
  host.unregister(last!);
  last!.focus();
  expect(host.contribution.editor?.()).toBeUndefined();
  expect(host.contribution.current().facts).not.toHaveProperty('e');
  add('e').focus();
  expect(host.contribution.current().revision).not.toBe(before);
  add('a');
  expect(() => host.contribution.current()).toThrow('Duplicate workspace fact');
  host.dispose();
  for (const editor of editors) expect(editor.dispose).toHaveBeenCalledOnce();
});

it('accepts only declared target parameters across editors, including optional refresh', () => {
  const host = createConfigurationWorkspace();
  const http = { request: vi.fn() };
  host.register((focus) =>
    createMetadataWorkspace(
      http,
      () => 'a',
      () => true,
      undefined,
      focus,
    ),
  );
  host.register((focus) =>
    createBusinessRuleWorkspace(
      http,
      () => 'a',
      () => true,
      undefined,
      focus,
    ),
  );
  const targets = host.contribution
    .capabilities()
    .filter(({ descriptor }) =>
      ['rules.select-module', 'configuration.select-metadata-module'].includes(descriptor.code),
    );
  expect(targets).toHaveLength(2);
  for (const target of targets) {
    const valid = { moduleAlias: 'sales.order.item', refresh: true };
    expect(target.descriptor.inputSchema).toMatchObject({
      additionalProperties: false,
      properties: { moduleAlias: { maxLength: 128 }, refresh: { type: 'boolean' } },
    });
    expect(target.parseInput(valid)).toEqual(valid);
    expect(() => target.parseInput({ ...valid, url: '/other' })).toThrow();
    expect(() => target.parseInput({ ...valid, refresh: 1 })).toThrow();
    expect(() => target.parseInput({ moduleAlias: 'order' })).toThrow();
  }
  expect(http.request).not.toHaveBeenCalled();
  host.dispose();
});

it('defers factory focus until registration and reads revisions without projecting domain facts', () => {
  const host = createConfigurationWorkspace();
  let revision = 'initial';
  const current = vi.fn(() => ({ revision, facts: { domain: true } }));
  const editor = host.register((focus) => {
    focus();
    focus();
    return {
      focus,
      current,
      revision: () => revision,
      clearFocus: vi.fn(),
      resetScope: vi.fn(),
      dispose: vi.fn(),
      capabilities: () => [],
    };
  });
  expect(host.active()).toBe(editor);
  const before = host.contribution.revision!();
  revision = 'edited';
  const after = host.contribution.revision!();
  expect(after).not.toBe(before);
  expect(current).not.toHaveBeenCalled();
  expect(host.contribution.current().revision).toBe(after);
  host.unregister(editor);
  editor.focus();
  expect(host.active()).toBeUndefined();
  host.dispose();
});
