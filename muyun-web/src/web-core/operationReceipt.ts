import type { OperationPresentation, OperationReceiptReference } from '@muyun/web-contracts';
import type { HttpClient } from './http';
import { childMetadataReceipt } from './childMetadataReceipt';
import { recordSaveReceipt } from './module/recordSaveReceipt';
import { pagePublicationReceipt } from './pagePublicationReceipt';

export { pagePublicationDigest } from './pagePublicationReceipt';

const policies = {
  'record-save': recordSaveReceipt,
  'child-metadata': childMetadataReceipt,
  'page-publication': pagePublicationReceipt,
} satisfies Record<OperationReceiptReference['kind'], unknown>;

function resolve(value: unknown) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('无效操作查询引用');
  const pointer = value as Record<string, unknown>;
  if (typeof pointer.kind !== 'string' || !Object.hasOwn(policies, pointer.kind))
    throw new Error('不支持的操作查询引用');
  return policies[pointer.kind as keyof typeof policies](pointer);
}

export function parseOperationReceiptReference(value: unknown): OperationReceiptReference {
  return resolve(value).reference;
}

export async function lookupOperationReceipt(
  http: HttpClient,
  input: OperationReceiptReference,
): Promise<OperationPresentation | undefined> {
  return resolve(input).lookup(http);
}
