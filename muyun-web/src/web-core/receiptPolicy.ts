import type { OperationPresentation, OperationReceiptReference } from '@muyun/web-contracts';
import type { HttpClient } from './http';

type Pointer<K extends OperationReceiptReference['kind']> = Extract<OperationReceiptReference, { kind: K }>;

export const identifier = /^[a-zA-Z0-9_-]{1,80}$/;
export function matches(value: unknown, pattern: RegExp) {
  return typeof value === 'string' && pattern.test(value);
}
export function requireModuleRequest(value: Record<string, unknown>) {
  if (
    !matches(value.moduleAlias, /^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$/) ||
    String(value.moduleAlias).length > 128 ||
    !matches(value.requestId, /^[a-zA-Z0-9-]{16,80}$/)
  )
    throw new Error('无效操作查询引用');
}

/** Validate before binding a read. A stored pointer never supplies the query path or a write handler. */
export function receiptPolicy<K extends OperationReceiptReference['kind']>(
  kind: K,
  fields: readonly (string & keyof Pointer<K>)[],
  validate: (value: Record<string, unknown>) => void,
  lookup: (http: HttpClient, reference: Pointer<K>) => Promise<OperationPresentation | undefined>,
) {
  const keys = new Set<string>(['kind', ...fields]);
  return (value: Record<string, unknown>) => {
    if (value.kind !== kind || Object.keys(value).some((key) => !keys.has(key)))
      throw new Error('操作查询引用不能携带执行参数');
    validate(value);
    const reference = structuredClone(value) as Pointer<K>;
    return { reference, lookup: (http: HttpClient) => lookup(http, reference) };
  };
}
