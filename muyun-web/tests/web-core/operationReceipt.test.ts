import { createHash } from 'node:crypto';
import { expect, it, vi } from 'vitest';
import {
  lookupOperationReceipt,
  pagePublicationDigest,
  parseOperationReceiptReference,
  restoreAssistantOperationReceipt,
} from '@/web-core';
import type { OperationReceiptReference } from '@/web-contracts';

const reference: OperationReceiptReference = {
  kind: 'record-save',
  moduleAlias: 'sales.order',
  requestId: 'original-request-123',
  tenantId: 'tenant-a',
  menuId: 'platform.menu.module.platform.application',
  pageContext: { application: 'app-a' },
  pageSelection: { kind: 'organization', key: 'department-a' },
};
it('queries the original record request using current authorization without replaying writes', async () => {
  const request = vi.fn(async () => ({ committed: true, recordId: 'record' }));
  expect(await lookupOperationReceipt({ request } as never, reference)).toMatchObject({
    title: '原保存已确认',
  });
  expect(request).toHaveBeenCalledExactlyOnceWith({
    path: '/sales.order/save-receipts/original-request-123',
    headers: {
      'X-MuYun-Tenant-Id': 'tenant-a',
      'X-MuYun-Menu-Id': 'platform.menu.module.platform.application',
      'X-MuYun-Page-Context': JSON.stringify({ application: 'app-a' }),
      'X-MuYun-Page-Selection': JSON.stringify({ kind: 'organization', key: 'department-a' }),
    },
  });
  expect(() =>
    parseOperationReceiptReference({ ...reference, pageContext: { application: { payload: 1 } } }),
  ).toThrow();
  expect(() =>
    parseOperationReceiptReference({
      ...reference,
      pageSelection: { kind: 'organization', key: 'a', payload: {} },
    }),
  ).toThrow();
  expect(() => parseOperationReceiptReference({ ...reference, payload: { total: 1 } })).toThrow();
  expect(() => parseOperationReceiptReference({ ...reference, moduleAlias: '../outside' })).toThrow();
});
it('matches immutable publication content on LAN HTTP, including an archived revision', async () => {
  const originalCrypto = globalThis.crypto;
  vi.stubGlobal('crypto', { getRandomValues: originalCrypto.getRandomValues.bind(originalCrypto) });
  try {
    const revision = {
      id: 'rev',
      status: 'archived',
      templateAlias: 'management',
      templateVersion: 2,
      uiTreeJson: '{"nodes":[]}',
    };
    const pointer: OperationReceiptReference = {
      kind: 'page-publication',
      variantId: 'variant',
      revisionId: 'rev',
      contentDigest: await pagePublicationDigest(revision),
    };
    expect(pointer.contentDigest).toBe(
      createHash('sha256')
        .update(
          JSON.stringify([revision.templateAlias, revision.templateVersion, revision.uiTreeJson]),
          'utf8',
        )
        .digest('hex'),
    );
    const request = vi.fn(async () => revision);
    expect(await lookupOperationReceipt({ request } as never, pointer)).toBeDefined();
    expect(request.mock.calls[0]).toEqual([
      { path: '/platform.presentation-variant/variant/revisions/view/rev' },
    ]);
    revision.templateVersion = 3;
    expect(await lookupOperationReceipt({ request } as never, pointer)).toBeUndefined();
    revision.templateVersion = 2;
    revision.status = 'draft';
    expect(await lookupOperationReceipt({ request } as never, pointer)).toBeUndefined();
  } finally {
    vi.stubGlobal('crypto', originalCrypto);
  }
});
it('recovered confirmations only query, coalesce clicks and ignore late results after scope change', async () => {
  let scope = true;
  let finish!: (value: { title: string; lines: string[] }) => void;
  const lookup = vi.fn(
    () =>
      new Promise<{ title: string; lines: string[] }>((resolve) => {
        finish = resolve;
      }),
  );
  const restored = restoreAssistantOperationReceipt(reference, lookup, () => scope);
  await restored.confirm();
  expect(lookup).not.toHaveBeenCalled();
  expect(restored.state).toBe('unknown');
  const first = restored.check();
  expect(restored.check()).toBe(first);
  await Promise.resolve();
  scope = false;
  finish({ title: 'saved', lines: [] });
  await first;
  expect(restored.state).toBe('unknown');
  expect(restored.result).toBeUndefined();
  await restored.check();
  expect(lookup).toHaveBeenCalledOnce();
  expect(restored.takeContinuation()).toBeUndefined();
});
it('keeps missing and denied receipts unknown, then can query again in the authorized scope', async () => {
  const lookup = vi
    .fn()
    .mockResolvedValueOnce(undefined)
    .mockRejectedValueOnce(new Error('403'))
    .mockResolvedValueOnce({ title: 'saved', lines: [] });
  const restored = restoreAssistantOperationReceipt(reference, lookup, () => true);
  await restored.check();
  expect(restored.state).toBe('unknown');
  await restored.check();
  expect(restored.state).toBe('unknown');
  await restored.check();
  expect(restored.state).toBe('succeeded');
});

it('queries the original child creation instead of guessing from a same-named relation', async () => {
  const request = vi.fn().mockResolvedValueOnce(null).mockResolvedValueOnce({ relationId: 'created-child' });
  const pointer: OperationReceiptReference = {
    kind: 'child-metadata',
    moduleAlias: 'sales.order',
    relationId: 'main',
    requestId: 'original-request-123',
  };
  expect(await lookupOperationReceipt({ request } as never, pointer)).toBeUndefined();
  expect(await lookupOperationReceipt({ request } as never, pointer)).toMatchObject({
    title: '原明细创建已确认',
  });
  expect(request).toHaveBeenLastCalledWith({
    path: '/platform.module/sales.order/metadata-relations/main/child-metadata-creations/original-request-123',
  });
});

it('restores independent record identity only for authorized receipt reads', async () => {
  const input = { ...reference, recordId: 'record-1' };
  const request = vi.fn(async () => ({ committed: true, recordId: 'record-1' }));
  expect(parseOperationReceiptReference(input)).toMatchObject({ recordId: 'record-1' });
  await lookupOperationReceipt({ request } as never, input);
  expect(request).toHaveBeenCalledWith(
    expect.objectContaining({
      headers: expect.objectContaining({
        'X-MuYun-Record-Context': JSON.stringify({ moduleAlias: 'sales.order', recordId: 'record-1' }),
      }),
    }),
  );
  expect(() => parseOperationReceiptReference({ ...input, recordId: '../record' })).toThrow();
  expect(() => parseOperationReceiptReference({ ...input, recordId: { tenantId: 'forged' } })).toThrow();
});

it('rejects unknown kinds and foreign fields before a lookup can reach the transport', async () => {
  const request = vi.fn();
  for (const value of [
    { ...reference, kind: 'constructor' },
    { ...reference, kind: 'other-operation' },
    { ...reference, kind: 'child-metadata', relationId: 'parent' },
    {
      kind: 'page-publication',
      variantId: 'page',
      revisionId: 'revision',
      contentDigest: '0'.repeat(64),
      body: {},
    },
  ]) {
    await expect(lookupOperationReceipt({ request }, value as OperationReceiptReference)).rejects.toThrow();
  }
  expect(request).not.toHaveBeenCalled();
});
