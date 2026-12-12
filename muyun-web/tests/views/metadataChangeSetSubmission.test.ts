import { expect, it, vi } from 'vitest';
import { prepareMetadataChangeSetSubmission } from '@/views/metadataChangeSetSubmission';
import type { MetadataModelChangeSetProposal } from '@/views/metadataModelEditSession';
import {
  createLanguageContext,
  resolveOperationErrorMessage,
  OperationUsageError,
  AppError,
  OperationRejectedError,
  type HttpClient,
  type HttpRequestOptions,
} from '@/web-core';

function fixture() {
  const proposal: MetadataModelChangeSetProposal = {
    relationDrafts: [
      {
        relationId: 'main',
        expectedMetadataVersion: 3,
        fieldDrafts: [
          {
            operation: 'ADD',
            field: { fieldName: 'note', title: '备注', fieldSpecAlias: 'string', required: false },
          },
        ],
      },
    ],
    relationOrders: [],
    fieldOrders: [],
  };
  const preview = {
    proposalFingerprint: 'checked',
    errors: [],
    warnings: [{ message: '需要刷新生效' }],
    fieldImpacts: [{ fieldName: 'note', description: '新增字段' }],
    schemaImpacts: [],
    orderImpacts: [],
  };
  const request = vi.fn<(options: HttpRequestOptions) => Promise<typeof preview>>(async () => preview);
  return { proposal, preview, request, http: { request } as unknown as HttpClient };
}

it('identifies references and dictionary choices by purpose in the review, retaining storage details', async () => {
  const { http, proposal } = fixture();
  proposal.relationDrafts[0].fieldDrafts.push(
    {
      operation: 'ADD',
      field: { fieldName: 'supplierId', title: '供应商', fieldSpecAlias: 'string' },
      property: { kind: 'MODULE_REFERENCE', referenceConfig: { targetModuleAlias: 'demo.supplier' } },
    },
    {
      operation: 'ADD',
      field: { fieldName: 'unit', title: '计量单位', fieldSpecAlias: 'string' },
      property: { kind: 'DICTIONARY', dictionaryConfig: { dictionaryCategoryAlias: 'unit' } },
    },
  );
  const review = await prepareMetadataChangeSetSubmission(
    http,
    'demo.order',
    proposal,
    () => true,
    undefined,
    {
      string: '短文本',
    },
  );
  expect(review.lines).toEqual(
    expect.arrayContaining([
      '新增「供应商」：模块引用',
      '新增「计量单位」：数据字典',
      expect.stringContaining('新增「备注」：短文本'),
    ]),
  );
  expect(review.details.join('\n')).toContain('demo.supplier');
  expect(review.details.join('\n')).toContain('类型 string');
});

it('captures the reviewed payload and fingerprint, with one submission even after a transport failure', async () => {
  const { http, request, proposal } = fixture();
  const submission = await prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => true);
  expect(submission.lines.join('\n')).toContain('新增「备注」');
  expect(submission.lines.join('\n')).toContain('可以不填');
  expect(submission.details.join('\n')).toContain('备注（note）');
  expect(submission.lines.join('\n')).toContain('注意：需要刷新生效');
  proposal.relationDrafts[0].fieldDrafts[0].field!.title = 'later mutation';
  request.mockRejectedValueOnce(new Error('connection lost'));
  await expect(submission.apply()).rejects.toThrow('connection lost');
  await expect(submission.apply()).rejects.toThrow('不要重复保存');
  expect(request).toHaveBeenCalledTimes(2);
  expect(request.mock.calls[1]).toMatchObject([
    {
      body: {
        proposalFingerprint: 'checked',
        proposal: { relationDrafts: [{ fieldDrafts: [{ field: { title: '备注' } }] }] },
      },
    },
  ]);
});

it('rejects changes while preview is pending and between preview and apply', async () => {
  const { http, request, proposal, preview } = fixture();
  let current = true;
  request.mockImplementationOnce(async () => {
    current = false;
    return preview;
  });
  await expect(
    prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => current),
  ).rejects.toThrow('候选或基线已变化');
  current = true;
  const submission = await prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => current);
  current = false;
  await expect(submission.apply()).rejects.toThrow('候选或基线已变化');
  expect(request).toHaveBeenCalledTimes(2);
});

it.each(['errors', 'fingerprint'])('never prepares a submission with invalid %s', async (kind) => {
  const { http, request, proposal, preview } = fixture();
  request.mockResolvedValueOnce({
    ...preview,
    ...(kind === 'errors' ? { errors: [{ message: '字段不合法' }] } : { proposalFingerprint: '' }),
  } as typeof preview);
  await expect(prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => true)).rejects.toThrow(
    kind === 'errors' ? '字段不合法' : '候选指纹',
  );
  expect(request).toHaveBeenCalledOnce();
});

it('distinguishes reference semantics even when the target module and server impact text are identical', async () => {
  const { http, request, proposal } = fixture();
  const draft = proposal.relationDrafts[0].fieldDrafts[0];
  draft.property = {
    kind: 'MODULE_REFERENCE',
    referenceConfig: {
      targetModuleAlias: 'crm.customer',
      targetMetadataId: 'customer-metadata',
      targetKeyField: 'id',
      targetLabelField: 'name',
      cardinality: 'ONE',
      targetUnavailablePolicy: 'PRESERVE_HISTORY',
      requireEnabled: true,
      projectionMappings: ['name:customerName'],
    },
  };
  const first = await prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => true);
  draft.property.referenceConfig = {
    ...draft.property.referenceConfig,
    targetKeyField: 'code',
    targetLabelField: 'shortName',
    requireEnabled: false,
    projectionMappings: ['shortName:customerName', 'phone:customerPhone'],
  };
  const second = await prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => true);
  expect(first.details).toEqual(
    expect.arrayContaining([
      '关联模块：crm.customer',
      '关联元数据：customer-metadata',
      '关联标识字段：id',
      '关联显示字段：name',
      '选择数量：单选',
      '目标不可用时：保留历史引用',
      '启用限制：每次保存时要求目标存在且已启用',
      '引用投影：name:customerName',
    ]),
  );
  expect(second.details).toEqual(
    expect.arrayContaining([
      '关联标识字段：code',
      '关联显示字段：shortName',
      '启用限制：不限制启用状态',
      '引用投影：shortName:customerName；phone:customerPhone',
    ]),
  );
  await first.apply();
  expect(request.mock.calls.at(-1)?.[0].body).toMatchObject({
    proposal: {
      relationDrafts: [
        {
          fieldDrafts: [
            {
              property: {
                referenceConfig: {
                  targetKeyField: 'id',
                  requireEnabled: true,
                  projectionMappings: ['name:customerName'],
                },
              },
            },
          ],
        },
      ],
    },
  });
});

it('shows dictionary selection semantics in the same confirmation details', async () => {
  const { http, proposal } = fixture();
  proposal.relationDrafts[0].fieldDrafts[0].property = {
    kind: 'DICTIONARY',
    dictionaryConfig: {
      dictionaryApplicationAlias: 'sales',
      dictionaryCategoryAlias: 'tags',
      selectionMode: 'multiple',
    },
  };
  const submission = await prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => true);
  expect(submission.details).toEqual(expect.arrayContaining(['选项字典：sales.tags', '选择数量：多选']));
});

it.each([400, 401, 403, 404, 409, 422])(
  'allows an explicit retry after atomic HTTP %s rejection',
  async (status) => {
    const { http, request, proposal } = fixture();
    const submission = await prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => true);
    request.mockRejectedValueOnce(new AppError('配置被拒绝', { code: 'INVALID_CONFIGURATION', status }));
    await expect(submission.apply()).rejects.toBeInstanceOf(OperationRejectedError);
    expect(request).toHaveBeenCalledTimes(2);
    await submission.apply();
    expect(request).toHaveBeenCalledTimes(3);
  },
);

it('preserves unknown server failure instead of claiming a rejected write', async () => {
  const { http, request, proposal } = fixture();
  const submission = await prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => true);
  const error = new AppError('服务器失联', { code: 'HTTP_ERROR', status: 503 });
  request.mockRejectedValueOnce(error);
  await expect(submission.apply()).rejects.toBe(error);
});

it('captures and explains fixed initial values in the shared reviewed submission', async () => {
  const { http, request, proposal } = fixture();
  proposal.relationDrafts[0].fieldDrafts[0].property = {
    kind: 'BASIC',
    fixedDefault: { value: '1', expectedConfigVersion: 3 },
  };
  const submission = await prepareMetadataChangeSetSubmission(http, 'demo.order', proposal, () => true);
  expect(submission.lines.join('\n')).toContain('固定默认值：1');
  expect(submission.details.join('\n')).toContain('不改变已有数据');
  proposal.relationDrafts[0].fieldDrafts[0].property.fixedDefault!.value = '2';
  await submission.apply();
  expect(request.mock.calls.at(-1)?.[0].body).toMatchObject({
    proposal: {
      relationDrafts: [
        { fieldDrafts: [{ property: { fixedDefault: { value: '1', expectedConfigVersion: 3 } } }] },
      ],
    },
  });
});

it('localizes the reviewed change set while preserving raw configuration values and the reviewed fingerprint', async () => {
  const { http, request, proposal } = fixture();
  const language = createLanguageContext({ languageTag: 'en' });
  proposal.relationDrafts[0]!.fieldDrafts[0]!.property = {
    kind: 'BASIC',
    fixedDefault: { value: '业务默认 $1\\path' },
  };
  const original = structuredClone(proposal);
  const submission = await prepareMetadataChangeSetSubmission(
    http,
    'demo.order',
    proposal,
    () => true,
    undefined,
    { string: 'Text' },
    {},
    language,
  );
  expect(submission.lines.join('\n')).toContain(
    'Add “备注”: Text, Optional, Fixed default value: 业务默认 $1\\path',
  );
  expect(submission.details.join('\n')).toContain('备注 (note): type string; Required: No');
  expect(submission.details.join('\n')).toContain('Fixed default value: 业务默认 $1\\path');
  const presentation = structuredClone({ lines: submission.lines, details: submission.details });
  language.setLanguage('zh-CN');
  expect({ lines: submission.lines, details: submission.details }).toEqual(presentation);
  expect(proposal).toEqual(original);
  await submission.apply();
  expect(request).toHaveBeenLastCalledWith(
    expect.objectContaining({ body: { proposal: original, proposalFingerprint: 'checked' } }),
  );
});

it('retains a fixed precheck rejection source without rerunning precheck on language changes', async () => {
  const { http, request, proposal } = fixture();
  const language = createLanguageContext({ languageTag: 'en' });
  let failure: unknown;
  try {
    await prepareMetadataChangeSetSubmission(
      http,
      'demo.order',
      proposal,
      () => false,
      undefined,
      {},
      {},
      language,
    );
  } catch (cause) {
    failure = cause;
  }
  expect(failure).toBeInstanceOf(OperationUsageError);
  expect((failure as Error).message).toContain('precheck and confirm again');
  language.setLanguage('zh-CN');
  expect(resolveOperationErrorMessage(failure as OperationUsageError, language)).toBe(
    '配置候选或基线已变化，请重新预检并确认。',
  );
  expect(request).not.toHaveBeenCalled();
});
