import { expect, it } from 'vitest';
import { createLanguageContext } from '@muyun/web-core';
import {
  resolveRecordQueryListColumns,
  resolveRecordQueryListDisplayValue,
} from '@/platform-components/recordQueryListColumnModel.ts';
import type { QuerySchemaField, ResolvedViewDescriptor } from '@/web-contracts/index.ts';

it('projects formatted documents to plain text in standard list cells', () => {
  const [column] = resolveRecordQueryListColumns(
    listView([{ fieldRef: { fieldName: 'body' }, valueType: 'RICH_TEXT' }]),
  );
  const body = JSON.stringify({
    type: 'doc',
    content: [
      { type: 'paragraph', content: [{ type: 'text', text: '交接', marks: [{ type: 'bold' }] }] },
      { type: 'paragraph', content: [{ type: 'text', text: '明日检查' }] },
    ],
  });
  expect(resolveRecordQueryListDisplayValue({ body }, column!)).toBe('交接\n明日检查');
});

it.each([
  ['zh-CN', '[图片]'],
  ['en', '[Image]'],
  ['fr', '[Image]'],
] as const)('projects lists and image placeholders in standard list cells (%s)', (languageTag, marker) => {
  const [column] = resolveRecordQueryListColumns(
    listView([{ fieldRef: { fieldName: 'body' }, valueType: 'RICH_TEXT' }]),
  );
  const body =
    '{"type":"doc","content":[{"type":"orderedList","attrs":{"start":3},"content":[{"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"交接"},{"type":"inlineImage","attrs":{"fileId":"chart"}}]},{"type":"bulletList","content":[{"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"核对"}]}]}]}]}]}]}';
  const language = createLanguageContext();
  language.setCatalog({
    ...language.catalog.value,
    languages: language.catalog.value.languages.map((entry) => ({ ...entry, enabled: true })),
  });
  language.setLanguage(languageTag);
  expect(resolveRecordQueryListDisplayValue({ body }, column!, {}, { language })).toBe(
    `3. 交接${marker}\n  • 核对`,
  );
});

it('maps visible resolved list fields into the standard list presentation contract', () => {
  const columns = resolveRecordQueryListColumns(
    listView([
      {
        fieldRef: { fieldName: 'name' },
        label: '名称',
        width: '240px',
        align: 'center',
        maxDisplayLines: 2,
      },
      { fieldRef: { fieldName: 'enabled' }, uiType: 'enabledStatus' },
      {
        fieldRef: { fieldName: 'published' },
        uiType: 'booleanStatus',
        booleanStatus: { trueLabel: '已发布', falseLabel: '未发布', trueTone: 'SUCCESS' },
      },
      { fieldRef: { fieldName: 'tags' }, uiType: 'tagList' },
      {
        fieldRef: { fieldName: 'color' },
        fieldControl: { alias: 'colorPicker', rendererType: 'COLOR_PICKER', valueShape: 'SCALAR' },
      },
      { fieldRef: { fieldName: 'size' }, valuePresentation: 'FILE_SIZE' },
      { fieldRef: { fieldName: 'updatedAt' }, valueType: 'ZONED_TIMESTAMP', align: 'unexpected' },
      { fieldRef: { fieldName: 'internal' }, visible: { constant: false } },
    ]),
  );

  expect(columns).toEqual([
    {
      key: 'name',
      title: '名称',
      type: 'text',
      width: '240px',
      align: 'center',
      titleField: undefined,
      booleanStatus: undefined,
      maxDisplayLines: 2,
    },
    {
      key: 'enabled',
      title: 'enabled',
      type: 'enabledStatus',
      width: undefined,
      align: 'left',
      titleField: undefined,
      booleanStatus: undefined,
      maxDisplayLines: undefined,
    },
    {
      key: 'published',
      title: 'published',
      type: 'booleanStatus',
      width: undefined,
      align: 'left',
      titleField: undefined,
      booleanStatus: { trueLabel: '已发布', falseLabel: '未发布', trueTone: 'SUCCESS' },
      maxDisplayLines: undefined,
    },
    {
      key: 'tags',
      title: 'tags',
      type: 'tagList',
      width: undefined,
      align: 'left',
      titleField: undefined,
      booleanStatus: undefined,
      maxDisplayLines: undefined,
    },
    {
      key: 'color',
      title: 'color',
      type: 'colorPicker',
      width: undefined,
      align: 'left',
      titleField: undefined,
      booleanStatus: undefined,
      maxDisplayLines: undefined,
    },
    {
      key: 'size',
      title: 'size',
      type: 'fileSize',
      width: undefined,
      align: 'left',
      titleField: undefined,
      booleanStatus: undefined,
      maxDisplayLines: undefined,
    },
    {
      key: 'updatedAt',
      title: 'updatedAt',
      type: 'datetime',
      width: undefined,
      align: 'left',
      titleField: undefined,
      booleanStatus: undefined,
      maxDisplayLines: undefined,
    },
  ]);
});

it('retains query-schema fallbacks for legacy descriptors without changing descriptor precedence', () => {
  const queryFields: QuerySchemaField[] = [
    {
      name: 'createdAt',
      valueType: 'INSTANT',
      operators: [],
      optionTitleField: 'createdAtTitle',
    },
    {
      name: 'ownerId',
      valueType: 'STRING',
      operators: [],
      optionTitleField: 'ownerName',
    },
  ];

  expect(
    resolveRecordQueryListColumns(
      listView([
        { fieldRef: { fieldName: 'createdAt' } },
        {
          fieldRef: { fieldName: 'ownerId' },
          option: {
            binding: { sourceType: 'OPTION', source: 'owner' },
            selectionMode: 'SINGLE',
            titleField: 'descriptorOwnerTitle',
          },
        },
      ]),
      queryFields,
    ),
  ).toMatchObject([
    { key: 'createdAt', type: 'datetime', titleField: 'createdAtTitle' },
    { key: 'ownerId', type: 'text', titleField: 'descriptorOwnerTitle' },
  ]);
});

it('returns no columns when a list descriptor is unavailable', () => {
  expect(resolveRecordQueryListColumns(undefined)).toEqual([]);
});

it('uses the declared reference convention when a list descriptor has no option binding', () => {
  expect(
    resolveRecordQueryListColumns(
      listView([
        {
          fieldRef: { fieldName: 'classroomId' },
          reference: { targetModuleAlias: 'education.classroom', cardinality: 'ONE' },
        },
      ]),
    ),
  ).toMatchObject([{ key: 'classroomId', titleField: 'classroomIdTitle' }]);
});

it('preserves the compiled reference and prefers its explicit title field', () => {
  const reference = {
    targetModuleAlias: 'education.classroom',
    cardinality: 'ONE' as const,
    titleField: 'classroomSummary',
  };
  expect(
    resolveRecordQueryListColumns(listView([{ fieldRef: { fieldName: 'classroomId' }, reference }])),
  ).toMatchObject([{ key: 'classroomId', titleField: 'classroomSummary', reference }]);
});

it('omits password controls from assistant projection and shares specialized display semantics', () => {
  expect(
    resolveRecordQueryListColumns(
      listView([
        {
          fieldRef: { fieldName: 'secret' },
          fieldControl: { alias: 'password', rendererType: 'PASSWORD', valueShape: 'SCALAR' },
        },
      ]),
    ),
  ).toMatchObject([{ key: 'secret', assistantReadable: false }]);

  expect(
    resolveRecordQueryListDisplayValue(
      { tags: [{ id: 'one', title: '重要' }] },
      { key: 'tags', title: '标签', type: 'tagList' },
    ),
  ).toBe('重要');
  expect(
    resolveRecordQueryListDisplayValue({ size: 1024 }, { key: 'size', title: '大小', type: 'fileSize' }),
  ).toBe('1 KB');
  expect(
    resolveRecordQueryListDisplayValue(
      { enabled: true },
      {
        key: 'enabled',
        title: '状态',
        type: 'booleanStatus',
        booleanStatus: { trueLabel: '已启用', falseLabel: '已停用' },
      },
    ),
  ).toBe('已启用');

  expect(
    resolveRecordQueryListDisplayValue(
      { updatedAt: '2026-01-01T00:00:00Z' },
      { key: 'updatedAt', title: '更新时间', type: 'datetime' },
      {},
      { timeZone: 'Asia/Shanghai' },
    ),
  ).toBe('2026-01-01 08:00:00');
  expect(
    resolveRecordQueryListDisplayValue(
      { enabled: true },
      { key: 'enabled', title: '状态', type: 'enabledStatus', render: () => '不应覆盖专用展示' },
    ),
  ).toBe('启用');
});

function listView(fields: ResolvedViewDescriptor['fields']): ResolvedViewDescriptor {
  return { viewCode: 'list', viewKind: 'LIST', fields };
}

it('uses exact-source record labels for text and companion columns without changing facts or renderer precedence', async () => {
  const { createLanguageContext } = await import('@muyun/web-core');
  const language = createLanguageContext({ languageTag: 'en' });
  const text = {
    source: {
      sourceKind: 'CONFIG',
      sourceId: 'configuration/title',
      sourceVersion: 'v1',
      originalText: '配置名称',
    },
    languages: {
      en: {
        text: 'Configuration name',
        requestedTag: 'en',
        resourceTag: 'en',
        missing: false,
        fallback: false,
      },
    },
  };
  const record = {
    id: 'configuration',
    title: '配置名称',
    category: 'category-id',
    categoryTitle: '配置名称',
    $texts: { title: text, categoryTitle: text },
  };
  const column = { key: 'title', title: 'Name' };
  const context = { language };
  expect(resolveRecordQueryListDisplayValue(record, column, {}, context)).toBe('Configuration name');
  expect(
    resolveRecordQueryListDisplayValue(
      record,
      { key: 'category', title: 'Category', titleField: 'categoryTitle' },
      {},
      context,
    ),
  ).toBe('Configuration name');
  expect(
    resolveRecordQueryListDisplayValue(record, { ...column, render: () => 'Custom label' }, {}, context),
  ).toBe('Custom label');
  expect(resolveRecordQueryListDisplayValue(record, column, { title: () => 'Legacy label' }, context)).toBe(
    'Legacy label',
  );
  language.setLanguage('zh-CN');
  expect(resolveRecordQueryListDisplayValue(record, column, {}, context)).toBe('配置名称');
  language.setLanguage('en');
  expect(
    resolveRecordQueryListDisplayValue({ ...record, title: 'Edited literal' }, column, {}, context),
  ).toBe('Edited literal');
  expect(record.title).toBe('配置名称');
  expect(record.category).toBe('category-id');
});
