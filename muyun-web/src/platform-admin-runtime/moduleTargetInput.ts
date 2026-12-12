import { codeOperationErrorMessage, OperationUsageError, type LanguageContext } from '@muyun/web-core';

/** The provider sees a simple string. The adapter enforces the module alias grammar locally. */
export function moduleTargetInput(language: LanguageContext, allowRefresh = false) {
  const properties = {
    moduleAlias: {
      type: 'string',
      maxLength: 128,
      description: 'Exact existing module alias from observed facts. Do not guess an alias.',
    },
    ...(allowRefresh ? { refresh: { type: 'boolean' } } : {}),
  };
  return {
    schema: { type: 'object', additionalProperties: false, required: ['moduleAlias'], properties },
    parse(input: unknown) {
      const value = input as Record<string, unknown>;
      if (
        !value ||
        typeof value !== 'object' ||
        Array.isArray(value) ||
        Object.keys(value).some((key) => !Object.hasOwn(properties, key)) ||
        typeof value.moduleAlias !== 'string' ||
        value.moduleAlias.length > properties.moduleAlias.maxLength ||
        !/^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$/.test(value.moduleAlias)
      )
        throw new OperationUsageError(
          codeOperationErrorMessage(
            language,
            'platform.screen.metadataWorkspace.provide-a-real-module-alias',
            '请提供真实模块标识',
          ),
        );
      if (value.refresh !== undefined && typeof value.refresh !== 'boolean')
        throw new OperationUsageError(
          codeOperationErrorMessage(
            language,
            'platform.screen.metadataWorkspace.the-refresh-option-must-be-a-boolean',
            '刷新选项必须为布尔值',
          ),
        );
      return { moduleAlias: value.moduleAlias, refresh: allowRefresh && value.refresh === true };
    },
  };
}
