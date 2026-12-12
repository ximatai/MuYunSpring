import { moduleTargetInput } from '../platform-admin-runtime/moduleTargetInput';
import { platformLanguageContext, type LanguageContext } from '@muyun/web-core';
import { waitForConfigurationEditor } from './configurationEditorNavigation';
import { inject, provide, shallowRef, type InjectionKey } from 'vue';
import {
  createAssistantTurnRequester,
  type AssistantCapability,
  type AssistantConfigurationEditor,
  type AssistantWorkspaceContribution,
  type HttpClient,
} from '@muyun/web-core';
import { createPageCompositionSession, type PageCompositionSession } from './pageCompositionSession';
import { createPageCompositionAssistantSurface } from './pageCompositionAssistantSurface';

/** Owns one candidate per module and identity, independently of the rendered governance tab. */
export function createPageCompositionWorkspace(
  http: HttpClient,
  identity: () => string,
  enabled: () => boolean,
  openEditor?: (alias: string) => void,
  onFocus?: () => void,
  language: LanguageContext = platformLanguageContext,
) {
  const targetInput = moduleTargetInput(language);
  let owner = identity();
  const sessions = new Map<string, PageCompositionSession>();
  const active = shallowRef<PageCompositionSession>();
  const visible = shallowRef<PageCompositionSession>();
  function dispose() {
    sessions.forEach((value) => value.dispose());
    sessions.clear();
    active.value = undefined;
    visible.value = undefined;
  }
  function resetScope() {
    if (identity() !== owner) {
      dispose();
      owner = identity();
    }
  }
  function session(moduleAlias: string, moduleTitle?: string) {
    resetScope();
    let value = sessions.get(moduleAlias);
    if (!value) {
      const scope = owner;
      value = createPageCompositionSession(
        http,
        { moduleAlias, moduleTitle },
        {
          language,
          valid: () => identity() === scope,
          active: () => active.value === value,
        },
      );
      sessions.set(moduleAlias, value);
    }
    return value;
  }
  function clearFocus() {
    if (active.value) active.value.contextRevision.value++;
    active.value = undefined;
  }
  function focus(value: PageCompositionSession) {
    resetScope();
    if (sessions.get(value.moduleAlias) !== value) return;
    onFocus?.();
    if (active.value !== value) {
      clearFocus();
      active.value = value;
    }
  }
  function surface() {
    return (
      active.value &&
      createPageCompositionAssistantSurface(active.value.adapter, createAssistantTurnRequester(http))
    );
  }
  function revision() {
    resetScope();
    return JSON.stringify([
      owner,
      active.value?.moduleAlias,
      active.value?.contextRevision.value,
      visible.value?.moduleAlias,
    ]);
  }

  return {
    session,
    focus,
    resetScope,
    clearFocus,
    dispose,
    showEditor(value: PageCompositionSession) {
      resetScope();
      if (sessions.get(value.moduleAlias) === value) visible.value = value;
    },
    hideEditor(value: PageCompositionSession) {
      if (visible.value === value) visible.value = undefined;
    },
    editor(): AssistantConfigurationEditor | undefined {
      resetScope();
      const value = active.value;
      if (!value) return;
      return {
        kind: 'page',
        openingCapability: openEditor ? 'configuration.open-page-editor' : undefined,
        moduleAlias: value.moduleAlias,
        title: value.adapter.describe().title,
        hasUnsavedChanges: value.hasUnsavedChanges.value,
        visible: visible.value === value,
        open: openEditor
          ? () => {
              resetScope();
              if (active.value === value) openEditor(value.moduleAlias);
            }
          : undefined,
      };
    },
    revision,
    current() {
      return {
        revision: revision(),
        facts: { pageConfiguration: surface()?.describe() },
      };
    },
    capabilities(
      settleNavigation?: Parameters<AssistantWorkspaceContribution['capabilities']>[0],
    ): AssistantCapability[] {
      resetScope();
      if (!enabled()) return [];
      return [
        {
          effect: 'configuration-draft',
          editorIntent: 'select-target',
          descriptor: {
            code: 'configuration.select-page-module',
            description:
              'Select an existing module’s shared page candidate without opening its editor. Read the current page description, revise and preview it, then request publication confirmation. Existing unsaved changes are retained. No construction plan is required.',
            inputSchema: targetInput.schema,
          },
          parseInput(input: unknown) {
            return targetInput.parse(input).moduleAlias;
          },
          async execute(alias: string, context) {
            const retained = sessions.has(alias);
            const value = session(alias);
            // Loading belongs to the retained session; only focus is an invocation effect.
            await waitForConfigurationEditor(() => !value.isMutating.value, context.signal, language);
            const install = retained ? await value.prepareCatalogRefresh() : undefined;
            context.applyEffect(() => {
              install?.();
              focus(value);
            });
            return value.adapter.describe();
          },
        } satisfies AssistantCapability<string>,
        ...(openEditor && settleNavigation
          ? [
              {
                effect: 'page',
                descriptor: {
                  code: 'configuration.open-page-editor',
                  description:
                    'Open the standard page composition editor to adjust forms, lists and detail layouts for an existing module. Use moduleAlias from the current page or discovered modules. No metadata selection is required. Does not change metadata or publish.',
                  inputSchema: targetInput.schema,
                },
                parseInput: (input: unknown) => targetInput.parse(input).moduleAlias,
                async execute(moduleAlias, context) {
                  context.applyEffect(
                    () => openEditor(moduleAlias),
                    () => settleNavigation(context.cancellationSignal ?? context.signal, true),
                  );
                  return { moduleAlias, opened: true, saved: false };
                },
              } satisfies AssistantCapability<string>,
            ]
          : []),
        ...(surface()?.capabilities() ?? []),
      ];
    },
  };
}
export type PageCompositionWorkspace = ReturnType<typeof createPageCompositionWorkspace>;
const key: InjectionKey<PageCompositionWorkspace> = Symbol('page-composition-workspace');
export function providePageCompositionWorkspace(value: PageCompositionWorkspace) {
  provide(key, value);
}
export function usePageCompositionWorkspace() {
  return inject(key, undefined);
}
