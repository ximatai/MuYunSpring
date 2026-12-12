import {
  codeOperationErrorMessage,
  platformLanguageContext,
  type LanguageContext,
  emptyAssistantCapabilityInputSchema,
  parseEmptyAssistantCapabilityInput,
  pageAssistantCatalog,
  AssistantCapabilityUsageError,
  type AssistantCapability,
  type ConstructionPlanClient,
} from '@muyun/web-core';

/** Reads the public configuration catalog; does not create or adopt existing modules. */
export function createConstructionReferenceDiscoveryCapabilities(
  client: ConstructionPlanClient,
  language: LanguageContext = platformLanguageContext,
): AssistantCapability[] {
  const loadModules = () => client.businessObjects();
  const term = { type: 'string', maxLength: 120 };
  const maxTerms = 8;
  return [
    {
      effect: 'read',
      descriptor: {
        code: 'construction.describe-design-contract',
        description:
          'Read the standard platform contract BEFORE proposing technical field bindings, even before any module exists. Record names used for reference display must use recordName with titleField enabled; labels are customizable. Bind FIELD/REQUIRED/UNIQUE for that same business name to the same standard field. Do not duplicate it under a business-specific alias. inheritedFields already belong to the platform; declarableCapabilities lists optional capabilities and their managed fields, not enabled capabilities. Existing business changes still require reading current metadata. This catalog is not authorization or a replacement for field specifications and publish preflight.',
        inputSchema: emptyAssistantCapabilityInputSchema(),
      },
      parseInput: parseEmptyAssistantCapabilityInput,
      execute: () => client.designContract(),
    },
    {
      effect: 'read',
      schemaDiscovery: 'eager',
      descriptor: {
        code: 'construction.find-business-objects',
        description:
          'Find existing modules by module or application title/alias. For several names use ONE search array, or list the chosen application once by its observed applicationAlias. Reuse complete results. Follow nextOffset before inferring absence. referenceReady=false means present but not ready for references. Results do not grant record access or authorize changes. Respect explicit create/reuse choices; ask only when unresolved.',
        inputSchema: {
          type: 'object',
          additionalProperties: false,
          properties: {
            applicationAlias: {
              type: 'string',
              pattern: '^[a-z][a-z0-9_]*$',
              maxLength: 64,
              description:
                'Optional exact application alias from observed facts. Omit to search across applications or when the alias is unknown; do not guess an alias or use a placeholder such as all. An empty filtered result does not establish that the application is absent.',
            },
            search: {
              anyOf: [
                term,
                { type: 'array', minItems: 1, maxItems: maxTerms, items: { ...term, minLength: 1 } },
              ],
              description:
                'One name or up to eight separate names. Returns modules matching ANY name, once each. Omit or pass an empty string to list the chosen scope.',
            },
            offset: { type: 'integer', minimum: 0 },
          },
        },
      },
      parseInput(input) {
        const value = input as { applicationAlias?: unknown; search?: unknown; offset?: unknown } | null;
        if (
          !value ||
          typeof value !== 'object' ||
          Array.isArray(value) ||
          Object.keys(value).some((key) => !['applicationAlias', 'search', 'offset'].includes(key))
        )
          throw new AssistantCapabilityUsageError(
            codeOperationErrorMessage(
              language,
              'platform.screen.constructionReferenceDiscovery.invalid-catalog-query-parameters',
              '目录查询参数无效',
            ),
          );
        const applicationAlias = value.applicationAlias;
        if (
          applicationAlias !== undefined &&
          (typeof applicationAlias !== 'string' ||
            applicationAlias.length > 64 ||
            !/^[a-z][a-z0-9_]*$/.test(applicationAlias))
        )
          throw new AssistantCapabilityUsageError(
            codeOperationErrorMessage(
              language,
              'platform.screen.constructionReferenceDiscovery.invalid-application-identifier',
              '应用标识无效',
            ),
          );
        const { search = '', offset = 0 } = value;
        const multiple = Array.isArray(search);
        const terms = multiple ? search : [search];
        if (
          !terms.length ||
          terms.length > maxTerms ||
          terms.some(
            (item) => typeof item !== 'string' || item.length > term.maxLength || (multiple && !item.trim()),
          ) ||
          !Number.isSafeInteger(offset) ||
          Number(offset) < 0
        )
          throw new AssistantCapabilityUsageError(
            codeOperationErrorMessage(
              language,
              'platform.screen.constructionReferenceDiscovery.invalid-catalog-query-parameters',
              '目录查询参数无效',
            ),
          );
        // Ordering and duplicate alternatives cannot turn an unchanged result into new evidence.
        const normalized = [...new Set(terms.map((item: string) => item.trim().toLowerCase()))].sort();
        return {
          applicationAlias,
          search: normalized.length === 1 ? normalized[0]! : normalized,
          offset: Number(offset),
        };
      },
      async execute(input, context) {
        const { applicationAlias, search, offset } = input as {
          applicationAlias?: string;
          search: string | string[];
          offset: number;
        };
        const terms = Array.isArray(search) ? search : [search];
        const catalog = await (context.readCatalog?.(loadModules) ?? loadModules());
        const modules = catalog.filter((module) => {
          if (applicationAlias !== undefined && module.applicationAlias !== applicationAlias) return false;
          const text =
            `${module.title} ${module.alias} ${module.applicationTitle ?? ''} ${module.applicationAlias ?? ''}`.toLowerCase();
          return terms.some((item) => text.includes(item));
        });
        return {
          query: { ...(applicationAlias !== undefined ? { applicationAlias } : {}), search },
          modules: modules.slice(offset, offset + 20).map((module) => ({ ...module })),
          total: modules.length,
          nextOffset: offset + 20 < modules.length ? offset + 20 : null,
        };
      },
    },
    {
      effect: 'read',
      descriptor: {
        code: 'construction.describe-reference-target',
        description:
          'Read real key and display-label candidates for an existing module from discovery or a confirmed initialization receipt. Use these fields in reference proposals; never invent target identifiers. This reads configuration, not business records. Use keyOffset and labelOffset with returned page.nextOffset for larger catalogs; oversized entries are explicitly reported.',
        inputSchema: {
          type: 'object',
          additionalProperties: false,
          required: ['moduleAlias'],
          properties: {
            moduleAlias: { type: 'string', maxLength: 128 },
            keyOffset: { type: 'integer', minimum: 0 },
            labelOffset: { type: 'integer', minimum: 0 },
          },
        },
      },
      parseInput(input) {
        const alias = (input as { moduleAlias?: unknown } | null)?.moduleAlias;
        if (
          typeof alias !== 'string' ||
          alias.length > 128 ||
          !/^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$/.test(alias)
        )
          throw new AssistantCapabilityUsageError(
            codeOperationErrorMessage(
              language,
              'platform.screen.constructionPlanSession.invalid-reference-module-identifier',
              '引用模块标识无效',
            ),
          );
        const { keyOffset = 0, labelOffset = 0 } = input as { keyOffset?: unknown; labelOffset?: unknown };
        if (![keyOffset, labelOffset].every((offset) => Number.isSafeInteger(offset) && Number(offset) >= 0))
          throw new AssistantCapabilityUsageError(
            codeOperationErrorMessage(
              language,
              'platform.screen.constructionFields.invalid-catalog-pagination-offset',
              '目录分页位置无效',
            ),
          );
        return { moduleAlias: alias, keyOffset: Number(keyOffset), labelOffset: Number(labelOffset) };
      },
      async execute(input) {
        const { moduleAlias, keyOffset, labelOffset } = input as {
          moduleAlias: string;
          keyOffset: number;
          labelOffset: number;
        };
        const target = await client.referenceTarget(moduleAlias);
        const keys = pageAssistantCatalog(target.keyFields, keyOffset),
          labels = pageAssistantCatalog(target.labelFields, labelOffset);
        return {
          ...target,
          keyFields: keys.items,
          labelFields: labels.items,
          keyPage: keys.page,
          labelPage: labels.page,
        };
      },
    },
  ];
}
