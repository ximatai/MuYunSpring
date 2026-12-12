import { identifier, matches, receiptPolicy, requireModuleRequest } from './receiptPolicy';

export const childMetadataReceipt = receiptPolicy(
  'child-metadata',
  ['moduleAlias', 'requestId', 'relationId'],
  (value) => {
    requireModuleRequest(value);
    if (!matches(value.relationId, identifier)) throw new Error('无效操作查询引用');
  },
  async (http, reference) => {
    const e = encodeURIComponent;
    const result = await http.request<{ relationId: string } | null>({
      path: `/platform.module/${e(reference.moduleAlias)}/metadata-relations/${e(reference.relationId)}/child-metadata-creations/${e(reference.requestId)}`,
    });
    return result?.relationId
      ? { title: '原明细创建已确认', lines: ['原请求已建立明细；请读取当前元数据继续配置。'] }
      : undefined;
  },
);
