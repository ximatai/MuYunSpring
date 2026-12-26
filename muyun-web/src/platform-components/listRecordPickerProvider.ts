import type { MenuRecord } from '@muyun/web-contracts';
import {
  createModuleContext,
  createPageBootstrapClient,
  moduleRecordTitle,
  withHttpHeaders,
  type HttpClient,
  type LanguageContext,
} from '@muyun/web-core';
import type {
  ReferencePickerCandidate,
  ReferencePickerPageRequest,
  ReferencePickerProvider,
} from './referencePickerModel';
import type { RecordPickerRecord } from './recordPickerConstraints';

/** Restore a selection by re-running its published list, without retaining business data. */
export interface ListRecordSelection {
  id: string;
  page: ReferencePickerPageRequest;
}
export interface ListRecordPickerProvider extends ReferencePickerProvider {
  selectionOf(id: string): ListRecordSelection | undefined;
}

/** Locate an existing record using the operator's own published business list, never a reference grant. */
export async function createListRecordPickerProvider(
  http: HttpClient,
  menu: MenuRecord,
  language: LanguageContext,
  active: () => boolean = () => true,
): Promise<ListRecordPickerProvider | undefined> {
  const { moduleAlias, id } = menu;
  if (!moduleAlias || !id || menu.entryParamsJson || menu.defaultQueryTemplateId) return;
  const { entry } = await createPageBootstrapClient(http).byMenu(id);
  if (
    !active() ||
    entry.moduleAlias !== moduleAlias ||
    (entry.menuId && entry.menuId !== id) ||
    entry.pageMode !== 'LIST' ||
    entry.entryParamsJson ||
    entry.defaultQueryTemplateId
  )
    return;
  const context = createModuleContext<RecordPickerRecord>({
    http: withHttpHeaders(http, { 'X-MuYun-Menu-Id': id }),
    moduleAlias,
    language,
  });
  const runtime = await context.runtime.ready;
  const page = runtime.uiDescriptor?.page;
  if (
    !active() ||
    runtime.moduleAlias !== moduleAlias ||
    context.can('query') !== true ||
    context.can('view') !== true ||
    page?.navigator ||
    page?.treeResource
  )
    return;
  const uiConfigId = entry.defaultUiConfigId ?? menu.defaultUiConfigId;
  const schema = await context.crud.querySchema({ uiConfigId });
  const fields = page?.quickSearchFields ?? schema.quickSearch.fields;
  if (!active() || !fields.length || !schema.quickSearch.enabled || schema.externalCriteria?.length) return;
  let searchRevision = 0;
  const known = new Map<string, { candidate: ReferencePickerCandidate; page: ReferencePickerPageRequest }>();
  return {
    identity: { targetModuleAlias: moduleAlias, source: { kind: 'businessPurpose', id: 'menu-list:' + id } },
    selectionOf(id) {
      const row = known.get(id);
      return row && { id, page: row.page };
    },
    async searchPage(request) {
      const { keyword, pageNum, pageSize } = request;
      if (!active()) return { records: [], total: 0 };
      const revision = ++searchRevision;
      const result = await context.crud.query({
        uiConfigId,
        page: { pageNum, pageSize },
        ...(keyword ? { quickSearch: keyword, quickSearchFields: fields } : {}),
      });
      if (!active() || revision !== searchRevision) return { records: [], total: 0 };
      const records = result.records.flatMap((record) => {
        if (!record.id) return [];
        const title =
          moduleRecordTitle(record, runtime.uiDescriptor?.recordLabelField, language) || record.id;
        // Disabled business data remains inspectable when the ordinary list returns it.
        const candidate = {
          id: record.id,
          title,
          subtitle: record.code && record.code !== title ? record.code : undefined,
        };
        known.set(record.id, { candidate, page: request });
        return [candidate];
      });
      return { records, total: result.total };
    },
    async resolve(ids) {
      return ids.flatMap((key) => known.get(key)?.candidate ?? []);
    },
  };
}
