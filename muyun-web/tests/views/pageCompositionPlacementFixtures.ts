import { defineComponent, h } from 'vue';
import type { HttpClient, HttpRequestOptions } from '@/web-core';
import { providePageLayout } from '@/platform-components/pageLayoutContext';
import { cssVariablesOf, defaultUiTheme } from '@/vue-ui-antdv/theme';
import PageCompositionWorkspace from '@/views/PageCompositionWorkspace.vue';
import '@/styles.css';
import 'ant-design-vue/dist/reset.css';

const themeStyle = Object.entries(cssVariablesOf(defaultUiTheme))
  .map(([name, value]) => `${name}:${value}`)
  .join(';');

export const PlacementHost = defineComponent({
  props: { height: { type: Number, required: true } },
  setup(props) {
    providePageLayout('workspace');
    return () =>
      h('div', { style: `height:${props.height}px;margin:10px;${themeStyle}` }, [
        h(PageCompositionWorkspace, { moduleAlias: 'education.placement' }),
      ]);
  },
});

export function placementHttp(
  requests: HttpRequestOptions[],
  withRelations = false,
  mode = 'LIST_CARD',
  flatForm = false,
  formFieldCount = 4,
  rootFields?: string[],
  moreGroups = false,
  listFields = ['a'],
  querySummaries: unknown[] = [],
): HttpClient {
  const fields = Array.from({ length: Math.max(5, formFieldCount + 1) }, (_, index) =>
    String.fromCharCode(97 + index),
  ).map((id, index) => ({
    id,
    fieldName: id,
    title: ['字段甲', '字段乙', '字段丙', '字段丁', '字段戊'][index] ?? `字段${id}`,
    fieldOwnership: 'BUSINESS',
    fieldForm: 'PHYSICAL',
  }));
  const children = ['x', 'y', 'z'].map((id) => ({
    id,
    fieldName: id,
    title: `子字段${id}`,
    fieldOwnership: 'BUSINESS',
    fieldForm: 'PHYSICAL',
  }));
  let tree = {
    template: 'management',
    templateVersion: 1,
    nodes: [
      { slot: 'list', fields: listFields },
      {
        slot: 'form',
        fields: rootFields ?? (flatForm ? fields.slice(0, formFieldCount).map((field) => field.id) : ['a']),
        relations: withRelations
          ? [
              { relation: 'child', title: '子表一', fields: ['x'] },
              { relation: 'other', title: '子表二', fields: ['z'] },
            ]
          : [],
        groups: flatForm
          ? []
          : [
              {
                group: 'basic',
                title: '基本分组',
                fields: [{ field: 'b', props: { label: '自定义乙', readOnly: true } }],
              },
              { group: 'empty', title: '空分组', fields: [] },
              ...(moreGroups
                ? [
                    {
                      group: 'third',
                      title: '第三分组',
                      fields: [
                        { field: 'c', props: {} },
                        { field: 'd', props: {} },
                      ],
                    },
                    { group: 'last', title: '末尾分组', fields: [] },
                  ]
                : []),
            ],
      },
    ],
    ...(querySummaries.length ? { querySummaries } : {}),
  };
  const list = (records: unknown[]) => ({ records, pages: 1, totalKnown: true });
  let applied = false;
  return {
    request: async <T>(request: HttpRequestOptions) => {
      requests.push(request);
      const path = request.path;
      if (path.endsWith('/overview-mode'))
        return {
          overviewMode: mode,
          searchableFields: ['a', 'b', 'c'],
          platformFieldPolicies: [
            { fieldName: 'id', composable: false, readOnly: true },
            { fieldName: 'tenantId', composable: false, readOnly: true },
            { fieldName: 'authUserId', composable: false, readOnly: true },
            { fieldName: 'createdAt', composable: true, readOnly: true },
            { fieldName: 'createdBy', composable: true, readOnly: true, referenceModuleAlias: 'iam.user' },
          ],
          compositionSkeletons: [
            {
              mode,
              title: '列表 + 卡片',
              navigationTitle: '记录列表',
              fieldGroupTitle: '列表展示字段',
              columns: mode === 'LIST_CARD',
              maxIdentityFields: 0,
            },
          ],
        } as T;
      if (path.endsWith('/context')) return { capabilities: [], actions: [] } as T;
      if (path.endsWith('/page-query-summary-catalog'))
        return {
          moduleAlias: 'education.placement',
          fields: [{ fieldName: 'a', title: '字段甲' }],
          contributors: [],
          groupFields: [{ fieldName: 'b', title: '字段乙', kind: 'REFERENCE' }],
        } as T;
      if (path.endsWith('/page-reference-fields'))
        return {
          moduleAlias: 'education.placement',
          path: '',
          fields: fields.map((field) => ({ id: field.id, name: field.fieldName, label: field.title })),
        } as T;
      if (path.endsWith('/metadata-relations/query'))
        return list([
          { id: 'main', metadataId: 'main', relationAlias: '主实体', relationRole: 'main' },
          ...(withRelations
            ? ['child', 'other'].map((id, index) => ({
                id,
                metadataId: id,
                parentMetadataId: 'main',
                relationAlias: id,
                title: ['子表一', '子表二'][index],
                relationRole: 'child',
              }))
            : []),
        ]) as T;
      if (path.endsWith('/fields/query'))
        return list(/\/(child|other)\//.test(path) ? children : fields) as T;
      if (path.endsWith('/pages/query'))
        return list([{ id: 'page', alias: 'management', title: '拖拽验收', mainRelationId: 'main' }]) as T;
      if (path.endsWith('/presentation-variants/query'))
        return list([{ id: 'variant', pageId: 'page' }]) as T;
      if (path.endsWith('/revisions/query'))
        return list(
          JSON.stringify(request.body).includes('published')
            ? applied
              ? [
                  {
                    id: 'published',
                    revisionNo: 1,
                    templateVersion: tree.templateVersion,
                    uiTreeJson: JSON.stringify(tree),
                  },
                ]
              : []
            : [
                {
                  id: 'draft',
                  revisionNo: 2,
                  version: 0,
                  templateVersion: tree.templateVersion,
                  uiTreeJson: JSON.stringify(tree),
                },
              ],
        ) as T;
      if (path.endsWith('/revisions/insert'))
        return { ...(request.body as object), id: 'draft', version: 0 } as T;
      if (path.endsWith('/draft/publish')) {
        applied = true;
        tree = JSON.parse((request.body as { uiTreeJson: string }).uiTreeJson);
        return {
          id: 'draft',
          revisionNo: 1,
          version: 1,
          templateVersion: tree.templateVersion,
          uiTreeJson: JSON.stringify(tree),
        } as T;
      }
      if (path.endsWith('/preview')) {
        const draft = JSON.parse((request.body as { uiTreeJson: string }).uiTreeJson);
        const project = (entry: string | { field: string; props?: Record<string, unknown> }) => {
          const name = typeof entry === 'string' ? entry : entry.field;
          return {
            fieldRef: { fieldName: name },
            label:
              typeof entry === 'string'
                ? fields.find((field) => field.id === name)?.title
                : entry.props?.label,
            uiType: 'input',
            ...(typeof entry === 'string' ? {} : entry.props),
          };
        };
        const form = draft.nodes.find((node: { slot: string }) => node.slot === 'form');
        return {
          uiDescriptor: {
            schemaVersion: '1',
            detailRelations: (form.relations ?? []).map(
              (relation: { relation: string; title: string; fields: string[] }) => ({
                code: relation.relation,
                title: relation.title,
                listProjection: {
                  fields: (relation.fields ?? []).map((fieldName) => ({
                    fieldName,
                    title: `子字段${fieldName}`,
                  })),
                },
              }),
            ),
            moduleAlias: 'education.placement',
            page: {
              template:
                mode === 'TREE_CARD'
                  ? 'TREE_MANAGEMENT'
                  : mode === 'MICRO_LIST_CARD'
                    ? 'FLAT_MANAGEMENT'
                    : 'LIST_DETAIL_CARD',
              explorer:
                mode === 'LIST_CARD'
                  ? undefined
                  : {
                      ...draft.nodes.find((node: { slot: string }) => node.slot === 'explorer'),
                      searchPlaceholder: draft.props?.list?.searchPlaceholder,
                    },
              list: {
                fields: {
                  viewCode: 'list',
                  viewKind: 'LIST',
                  fields:
                    draft.nodes.find((node: { slot: string }) => node.slot === 'list')?.fields.map(project) ??
                    [],
                },
              },
              detail: {
                createTitle: '新建',
                emptyDescription: '无',
                editor: {
                  viewCode: 'editor',
                  viewKind: 'FORM',
                  fields: (form.order
                    ? form.order.flatMap((item: { field?: string; group?: string }) =>
                        item.field
                          ? form.fields.filter(
                              (field: string | { field: string }) =>
                                (typeof field === 'string' ? field : field.field) === item.field,
                            )
                          : form.groups.find((group: { group: string }) => group.group === item.group).fields,
                      )
                    : [
                        ...form.fields,
                        ...(form.groups ?? []).flatMap((group: { fields: unknown[] }) => group.fields),
                      ]
                  ).map(project),
                  formGroups: (form.groups ?? []).map(
                    (group: { group: string; title: string; fields: Array<string | { field: string }> }) => ({
                      groupCode: group.group,
                      title: group.title,
                      fields: group.fields.map((entry) => ({
                        fieldName: typeof entry === 'string' ? entry : entry.field,
                      })),
                    }),
                  ),
                },
              },
            },
          },
        } as T;
      }
      throw new Error(`Unexpected ${path}`);
    },
  };
}
