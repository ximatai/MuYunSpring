import { identifier, matches, receiptPolicy, requireModuleRequest } from '../receiptPolicy';

export const recordSaveReceipt = receiptPolicy(
  'record-save',
  ['moduleAlias', 'requestId', 'tenantId', 'menuId', 'pageContext', 'pageSelection', 'recordId'],
  (v) => {
    requireModuleRequest(v);
    if (
      (v.tenantId !== undefined && !matches(v.tenantId, identifier)) ||
      (v.menuId !== undefined && !matches(v.menuId, /^[a-zA-Z0-9_.:-]{1,128}$/)) ||
      (v.recordId !== undefined && !matches(v.recordId, identifier))
    )
      throw new Error('无效操作查询引用');
    const scopeValue = (value: unknown) =>
      typeof value === 'string' &&
      value.trim().length > 0 &&
      value.length <= 512 &&
      Array.from(value).every(
        (character) => character.charCodeAt(0) >= 32 && character.charCodeAt(0) !== 127,
      );
    if (
      v.pageContext !== undefined &&
      (!v.pageContext ||
        typeof v.pageContext !== 'object' ||
        Array.isArray(v.pageContext) ||
        Object.keys(v.pageContext).length > 16 ||
        Object.entries(v.pageContext).some(
          ([key, value]) => !/^[A-Za-z0-9_.:-]{1,80}$/.test(key) || !scopeValue(value),
        ))
    )
      throw new Error('无效页面范围查询引用');
    if (v.pageSelection !== undefined) {
      const selection = v.pageSelection as Record<string, unknown>;
      if (
        !selection ||
        typeof selection !== 'object' ||
        Array.isArray(selection) ||
        Object.keys(selection).some((key) => !['kind', 'key'].includes(key)) ||
        typeof selection.kind !== 'string' ||
        !/^[A-Za-z0-9_.:-]{1,80}$/.test(selection.kind) ||
        !scopeValue(selection.key)
      )
        throw new Error('无效页面选择查询引用');
    }
  },
  async (http, reference) => {
    const e = encodeURIComponent;
    const result = await http.request<{ committed: boolean; recordId?: string }>({
      path: `/${e(reference.moduleAlias)}/save-receipts/${e(reference.requestId)}`,
      headers: {
        ...(reference.tenantId ? { 'X-MuYun-Tenant-Id': reference.tenantId } : {}),
        ...(reference.menuId ? { 'X-MuYun-Menu-Id': reference.menuId } : {}),
        ...(reference.recordId
          ? {
              'X-MuYun-Record-Context': JSON.stringify({
                moduleAlias: reference.moduleAlias,
                recordId: reference.recordId,
              }),
            }
          : {}),
        ...(reference.pageContext ? { 'X-MuYun-Page-Context': JSON.stringify(reference.pageContext) } : {}),
        ...(reference.pageSelection
          ? { 'X-MuYun-Page-Selection': JSON.stringify(reference.pageSelection) }
          : {}),
      },
    });
    return result.committed && result.recordId
      ? {
          title: '原保存已确认',
          lines: ['原请求已提交；当前记录内容可能已有后续修改。', `记录标识：${result.recordId}`],
        }
      : undefined;
  },
);
