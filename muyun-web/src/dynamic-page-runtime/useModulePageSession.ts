import { useCreateOrganization } from '@muyun/platform-components';
import { formCreateDefaults } from './formCreateDefaults';
import { isRecordSaveRejection } from './recordSaveFeedback';
import { moduleRecordTitle, recordPresentationLabel } from '@muyun/web-core';
import { usePageDataChangeHandler } from '../platform-admin-runtime/pageRealtime';
import { displayModuleRuntime, useLanguageContext, presentationLabel } from '@muyun/web-core';
import { createRelationDraftRegistry } from './relationDraftController';
import {
  useModuleRecordDataChanges,
  moduleContentPresentationDependencies,
} from './useModuleRecordDataChanges';
import { createRecordSaveRecovery } from './recordSaveRecovery';
import { createRecordReferenceDisplay } from './recordReferenceDisplay';
import {
  resolvedRecordFieldDisplay,
  recordRelationProjection,
  recordFieldDisplay,
} from './recordDisplayProjection';
import type {
  WebReferenceResolveItem,
  OptionItemDescriptor,
  OperationReceiptReference,
  OperationPresentation,
} from '@muyun/web-contracts';
import type { OperationProposal } from '@muyun/web-core';
import { recordCreationReadiness } from './recordCreationReadiness';
import {
  referenceDraftChanges,
  validateStagedDraft,
  type RecordFormDraftAccess,
} from './recordFormDraftAccess';
import { createModulePageFormState } from './composables/useModulePageFormContributionRuntime';
import { formActionResult, hasFormActionRecordPatch } from './formActionResult';
import { useInputValidationActionStatus } from './inputValidationActionStatus';
import { invokePageAction } from './pageActionInvocation';
import { resolvePlacedPageActions } from './pageActionPlacement';
import { computed, nextTick, onMounted, onUnmounted, ref, shallowRef, toRaw, watch } from 'vue';
import { useCurrentUserContext } from '../platform-admin-runtime/currentUserContext';
import {
  createQueryScopedTreeModuleContext,
  createQueryReferencePickerProvider,
  listDetailWorkspaceMinWidth,
  useWorkspaceDetailSurface,
  createReferenceRecordDetailBrowser,
  confirmAction,
  actionConfirmationRequiredText,
  parentRecordConstraints,
  applyReferenceDependencyClears,
  referenceDependencyFields,
  presentPlatformError,
  presentPlatformMessage,
  recordDraftFingerprint,
  recordPickerModeOf,
  resolveRecordFormFields,
  resolveRecordFormFieldState,
  loadOptionFieldItems,
  optionFieldState,
  settleOptionFieldItems,
  useRecycleBinExplorerMode,
  type RecordFormFieldPickerConfig,
  type RecordPickerRecord,
  type ReferencePickerProvider,
  type ScopedTreePickerCandidate,
  type ScopedTreePickerProvider,
  type CrudRecordListBase,
  type RecordExplorerItemDescriptor,
  type RecordActionItem,
  type RecordQueryListCellComponent,
  type RecordQueryListQueryController,
  type RecordTreeQueryController,
  type ReferenceRecordDetailMutation,
  type StandardCrudRowActionKey,
  type QueryListRecord,
  type RecordFormRecord,
  type ReferencePickerCandidate,
} from '@muyun/platform-components';
import type {
  StandardModulePageDescriptor,
  MenuPageMode,
  ResolvedDetailRelationDescriptor,
  ResolvedFormComputeRuleDescriptor,
  ResolvedFormValidationRuleDescriptor,
  ResolvedModuleUiDescriptor,
  ResolvedPageTreeResourceDescriptor,
  ResolvedPageTextDescriptor,
  ResolvedPageListRelationExpansionDescriptor,
  ResolvedReferenceFieldDescriptor,
  ResolvedViewDescriptor,
  RecordInlineAction,
  RouteQueryValue,
} from '@muyun/web-contracts';
import { hasExecutableDetailRelationQueryContract } from '@muyun/web-contracts';
import { FormulaRuntime } from '../formula/FormulaRuntime';
import {
  createUuid,
  AppError,
  OperationUsageError,
  OperationRejectedError,
  createModuleContext,
  refreshWorkflowRecordActions,
  createReferenceResolveClient,
  createStaticResourceTreeClient,
  userPreferences,
  useModuleContext,
  withHttpHeaders,
  type HttpClient,
  type ModuleContext,
  type ModuleRecordActionAvailability,
  type ModuleTreeClient,
} from '@muyun/web-core';
import { canMutateModuleDetail } from './moduleDetailStateModel';
import {
  assistantVisibleRecordIds,
  assistantEditCancelDestination,
  hasActiveRecordEditor,
  hasAvailableRecordAction,
} from './assistantRecordEditorPolicy';
import { recordMutationPayload } from './recordMutationPayload';
import { createSourceReferencePickerConfigAssembler } from './sourceReferencePickerConfig';
import {
  createReadonlyRecordSnapshot,
  resolveModulePageEnhancement,
  type ModulePageActionContribution,
  type ModulePageActionContext,
  type ModulePageActionStateContext,
  type ModulePageBatchActionContribution,
  type ModulePageColumnContribution,
  type ModulePageDetailDrawer,
  type ModulePageDetailSection,
  type ModulePageDrawer,
  type ModulePageCardAssistantContext,
  type ModulePageWorkspaceDraft,
  type ModulePageFormContribution,
  type ModulePageFormFieldPolicy,
  type ModulePageNavigatorEnhancement,
  type ModulePageNavigatorExtensionContext,
  type ModulePageNavigatorSelection,
  type ModulePageSelectionPresentation,
  type ModulePageListRowExpansionContext,
  type ModulePageRecordActionContribution,
  type ModulePageWorkspaceView,
} from './modulePageEnhancements';
import { useModulePageNavigation } from './modulePageNavigation';
import { resolveModulePageActionControls } from './modulePageActionControls';
import { modulePageListRefreshRegistry } from './modulePageListRefresh';
import {
  normalizeDetailSurfacePreference,
  restoreDetailSurfacePreference,
  saveDetailSurfacePreference,
  type DetailSurfacePreference,
} from './detailSurfacePreference';
import { normalizeListPageSize, restoreListPageSize, saveListPageSize } from './listPageSizePreference';

import { shouldHideSingleResultNavigator } from './navigatorVisibility';
import { type RecordDetailTransitionOptions, useRecordDetailController } from './recordDetailController';
import {
  externalPageContextCriteriaKeys,
  requiredNavigatorListScopeCriteriaKeys,
  resolvePageContextTargetValues,
  reuseEquivalentQueryValues,
} from './pageContextRuntime';
import { FormComputeCoordinator, formComputeChangedFields } from './formComputeCoordinator';
import {
  aggregateChildRelationCodes,
  aggregateChildTriggers,
  childAggregateRows as resolveChildAggregateRows,
} from './childAggregateContext';
import { FormValidationCoordinator } from './formValidationCoordinator';
import { useModulePageBootstrap } from './composables/useModulePageBootstrap';
import {
  useNavigatorRuntime,
  type NavigatorLevelRuntime,
  type NavigatorSortViewState,
} from './composables/useNavigatorRuntime';
import { useModulePageActions } from './composables/useModulePageActions';
import { useRecordEditingSession } from './composables/useRecordEditingSession';
import { useModulePageListSession } from './composables/useModulePageListSession';
import { useModulePageDetailActionRuntime } from './composables/useModulePageDetailActionRuntime';
import { useModulePageDetailExtensionRuntime } from './composables/useModulePageDetailExtensionRuntime';
import { applyReferenceRecordProjection } from './referenceRecordProjection';
import type { ShallowUnwrapRef } from 'vue';
import type { TenantScopeController } from './useTenantScopeController';

/** Business sessions report only tenant policy and consume only layout count.
 * Tenant selection and explorer interaction remain page-lifetime controls. */
type ModulePageSessionTenantPolicy = Pick<
  TenantScopeController,
  'tenantScopeExplorerCount' | 'tenantScopeFixedByIdentity' | 'setRequired'
>;

export interface ModuleRecordOnlyOptions {
  recordId: string;
  renderMode?: 'inline' | 'portal';
  scope?: 'tab' | 'viewport';
  surface?: 'workspace';
  promotion?: import('@muyun/platform-components').DrawerPromotion;
  /** An opaque module-owned scope, resolved and authorized by the server. */
  pageSelection?: { kind: string; key: string };
  /** May restrict standard mutations for an already loaded record. */
  readOnly?(record: Readonly<QueryListRecord>): boolean;
}

export interface ModulePageSessionProps {
  descriptor: StandardModulePageDescriptor;
  requireConfiguredPage?: boolean;
  /** Renders one target record through the standard detail lifecycle without a menu/list session. */
  recordOnly?: ModuleRecordOnlyOptions;
  directRecord?: ModuleContext<QueryListRecord>;
  /** Frozen selection for one disposable business session. */
  tenantScope?: QueryListRecord;
  http?: HttpClient;
  tenantController: ModulePageSessionTenantPolicy;
}

export interface ModulePageSessionEvents {
  (event: 'interaction-state-change', state: { editing: boolean; busy: boolean; dirty?: boolean }): void;
  (
    event: 'record-only-change',
    mutation: { type: 'saved' | 'deleted' | 'unavailable'; record?: QueryListRecord },
  ): void;
  (event: 'record-only-close'): void;
}

export function useModulePageSession(
  props: ModulePageSessionProps,
  emit: ModulePageSessionEvents,
  initialized: () => void,
) {
  const language = useLanguageContext();
  const t = language.t;
  const relationDrafts = createRelationDraftRegistry();
  let disposed = false;
  onUnmounted(() => {
    disposed = true;
  });
  const currentUser = useCurrentUserContext();
  const baseContext =
    props.directRecord ??
    useModuleContext<QueryListRecord>({
      moduleAlias: props.descriptor.target.moduleAlias,
    });
  const moduleRequestPrefix = `/${props.descriptor.target.moduleAlias}`;
  /** The outer Host freezes this value together with the business client. */
  const tenantScopeId = computed(() => (props.tenantScope?.id == null ? '' : String(props.tenantScope.id)));
  const disabledStandardActions = ref<readonly string[]>([]);
  // Resolve the module-wide contribution before creating any module transport.
  // A selection-aware page must attach its initial opaque selection even to the
  // first standard runtime request; view-specific contributions still reconcile
  // below once the descriptor is loaded.
  const initialPageEnhancement = resolveModulePageEnhancement(
    props.descriptor.target.moduleAlias,
    undefined,
    props.descriptor.menuId,
  );
  // Enhancements may carry Vue component constructors. Keep this policy shallow so
  // the host observes policy replacement without proxying application-owned components.
  const navigatorEntryPolicy = shallowRef<ModulePageNavigatorEnhancement>(
    initialPageEnhancement?.navigator ?? {},
  );
  const navigatorExtensionSelection = ref(
    initialSelectionOf(navigatorEntryPolicy.value.extension?.selection),
  );
  const navigatorExtensionPresentation = ref(
    initialPresentationOf(navigatorEntryPolicy.value.extension?.selection),
  );
  const resolvedSelectionFormDefaults = ref<Record<string, unknown>>({});
  let resolvedSelectionFormDefaultsRequest: Promise<void> | undefined;
  // TREE_MANAGEMENT may declare a child resource as its main tree.  Keep the
  // page module as the authorization/runtime owner and switch only the standard
  // CRUD/tree transport after the last navigator range is selected.
  const activeTreeResourceClient = ref<ModuleTreeClient<QueryListRecord>>();
  const treeReloadKey = ref(0);
  const mainTreeSorting = ref(false);
  const selectedTreeRecord = ref<QueryListRecord>();
  const pageContextHeader = ref<string>();
  const recordOnlyPageSelection = props.recordOnly?.pageSelection;
  const pageSelection = computed(() => recordOnlyPageSelection ?? navigatorExtensionSelection.value);
  const pageSelectionHeader = computed(() => {
    const selection = pageSelection.value;
    return selection ? JSON.stringify(selection) : undefined;
  });
  function isHostScopedRequest(path: string): boolean {
    // Reference runtimes are discovery/control traffic. A source module may share
    // the `platform.module` path prefix with the host itself, so the generic
    // prefix check alone would accidentally attach the host menu identity.
    if (path.endsWith('/reference-context')) return false;
    return (
      path === moduleRequestPrefix ||
      path.startsWith(`${moduleRequestPrefix}/`) ||
      path === `/platform.module/${props.descriptor.target.moduleAlias}/context`
    );
  }
  const rawContext =
    props.recordOnly && !recordOnlyPageSelection
      ? baseContext
      : createModuleContext<QueryListRecord>({
          language,
          moduleAlias: props.descriptor.target.moduleAlias,
          runtimeAccess: props.recordOnly ? 'VIEW' : undefined,
          http: withHttpHeaders(
            props.http ?? baseContext.http,
            () => ({
              'X-MuYun-Menu-Id': props.descriptor.menuId,
              'X-MuYun-Page-Context': pageContextHeader.value,
              'X-MuYun-Page-Selection': pageSelectionHeader.value,
            }),
            (request) =>
              !Object.keys(request.headers ?? {}).some(
                (key) => key.toLowerCase() === 'x-muyun-record-context',
              ) && isHostScopedRequest(request.path),
          ),
        });
  const referenceRecordDetailBrowser = createReferenceRecordDetailBrowser(rawContext.http, language);
  onUnmounted(referenceRecordDetailBrowser.dispose);

  const { tenantScopeExplorerCount, tenantScopeFixedByIdentity } = props.tenantController;
  const tenantScopeRequired = computed(() => rawContext.runtime.snapshot()?.tenantRequired === true);
  const tenantScopeReady = computed(() => !tenantScopeRequired.value || Boolean(tenantScopeId.value));
  const tenantScopeSubtitle = computed(() => {
    if (tenantScopeFixedByIdentity.value) return undefined;
    const title = props.tenantScope?.title ?? props.tenantScope?.name ?? tenantScopeId.value;
    return tenantScopeReady.value && title
      ? language.t('platform.screen.useModulePageSession.tenant-value', '租户：{value1}', { value1: title })
      : undefined;
  });

  const context: ModuleContext<QueryListRecord> = {
    ...rawContext,
    crud: {
      async querySchema(options) {
        const schema = await (activeTreeResourceClient.value ?? rawContext.crud).querySchema(options);
        const fields = runtimePage.value?.quickSearchFields;
        return fields == null
          ? schema
          : {
              ...schema,
              quickSearch: {
                ...schema.quickSearch,
                enabled: fields.length > 0,
                fields,
                fieldSchemas: schema.quickSearch.fieldSchemas.filter((field) => fields.includes(field.name)),
              },
            };
      },
      query(request, options) {
        if (activeTreeResourceClient.value) return activeTreeResourceClient.value.query(request, options);
        const conditions = emptyNavigatorListScope.value ?? [];
        return rawContext.crud.query(
          {
            ...request,
            conditions: [...(request?.conditions ?? []), ...conditions],
          },
          options,
        );
      },
      view: (id) => (activeTreeResourceClient.value ?? rawContext.crud).view(id),
      insert: (record, options) =>
        (activeTreeResourceClient.value ?? rawContext.crud).insert(record, options),
      update: (id, record, options) =>
        (activeTreeResourceClient.value ?? rawContext.crud).update(id, record, options),
      saveReceipt: (requestId) => rawContext.crud.saveReceipt!(requestId),
      delete: (id, request) => (activeTreeResourceClient.value ?? rawContext.crud).delete(id, request),
      enable: (id, request) => (activeTreeResourceClient.value ?? rawContext.crud).enable(id, request),
      disable: (id, request) => (activeTreeResourceClient.value ?? rawContext.crud).disable(id, request),
    },
    abilities: {
      ...rawContext.abilities,
      crud: () => activeTreeResourceClient.value ?? rawContext.crud,
      tree: () => activeTreeResourceClient.value ?? rawContext.abilities.tree(),
      enable: () => activeTreeResourceClient.value ?? rawContext.abilities.enable(),
      tryCrud: () => activeTreeResourceClient.value ?? rawContext.abilities.tryCrud(),
      tryTree: () => activeTreeResourceClient.value ?? rawContext.abilities.tryTree(),
      tryEnable: () => activeTreeResourceClient.value ?? rawContext.abilities.tryEnable(),
    },
    can(actionCode, recordId) {
      const resolvedActionCode = treeResourceActionCode(actionCode);
      if (standardActionDisabled(resolvedActionCode)) {
        return false;
      }
      return rawContext.can(resolvedActionCode, recordId);
    },
    action: (actionCode, recordId) =>
      standardActionDisabled(treeResourceActionCode(actionCode))
        ? undefined
        : rawContext.action(treeResourceActionCode(actionCode), recordId),
    runtimeAction: (actionCode) => rawContext.runtimeAction(treeResourceActionCode(actionCode)),
    recordActions: async (recordId) => pageRecordActions(await rawContext.recordActions(recordId)),
    ...(rawContext.recordActionsBatch
      ? {
          recordActionsBatch: async (recordIds: string[]) =>
            (await rawContext.recordActionsBatch!(recordIds)).map(pageRecordActions),
        }
      : {}),
    recordActionsSnapshot: (recordId) => {
      const availability = rawContext.recordActionsSnapshot(recordId);
      return availability ? pageRecordActions(availability) : undefined;
    },
  };

  function standardActionDisabled(actionCode: string) {
    return (
      disabledStandardActions.value.includes(actionCode) ||
      Boolean(
        props.recordOnly?.readOnly &&
        ['update', 'delete', 'enable', 'disable'].includes(actionCode) &&
        selectedRecord.value &&
        props.recordOnly.readOnly(selectedRecord.value),
      )
    );
  }

  /** Apply entry restrictions consistently to direct and resource record actions. */
  function pageRecordActions(availability: ModuleRecordActionAvailability): ModuleRecordActionAvailability {
    const resource = treeResource.value?.resource;
    const prefix = resource ? `${resource}_` : '';
    return {
      ...availability,
      actions: availability.actions
        .filter(
          (action) => action.actionCode.startsWith(prefix) && !standardActionDisabled(action.actionCode),
        )
        .map((action) => ({ ...action, actionCode: action.actionCode.slice(prefix.length) })),
    };
  }

  function treeResourceActionCode(actionCode: string) {
    const resource = treeResource.value?.resource;
    return resource &&
      ['create', 'view', 'update', 'delete', 'query', 'tree', 'sort', 'enable', 'disable'].includes(
        actionCode,
      )
      ? `${resource}_${actionCode}`
      : actionCode;
  }
  const modulePageNavigation = useModulePageNavigation();
  const { presentActionSuccess, runEnhancementAction } = useModulePageActions();
  const detail = useRecordDetailController<QueryListRecord>();
  const {
    invalidatePendingRequests,
    commitLoadedRecord,
    openRecord: loadRecord,
    openRecycleBinRecord,
    settlePendingRecord,
  } = useRecordEditingSession(context, detail, () => {
    detailRelationReloadKey.value += 1;
  });
  async function openRecord(
    record: QueryListRecord,
    mode: 'edit' | 'view',
    options: RecordDetailTransitionOptions = {},
  ) {
    if (mode === 'edit' && !(await recordActionAvailable(String(record.id ?? ''), 'update'))) return;
    return loadRecord(
      record,
      mode,
      options,
      mode === 'view' && enhancementDetailDrawer.value?.loadRecord === false,
    );
  }
  const {
    record: selectedRecord,
    draft: editingRecord,
    mode: editorMode,
    open: detailOpen,
    saving,
    isDirty: detailDirty,
    formSessionKey,
    togglingEnabled,
    loading: detailLoading,
    loadFailed: detailLoadFailed,
  } = detail;
  // Read-side child projections stay separate from aggregate mutation inputs.
  const childDisplayFacts = ref<
    Record<
      string,
      { snapshot: string; rows: QueryListRecord[]; options: Record<string, OptionItemDescriptor[]> }
    >
  >({});
  const recordRelationOptions = computed(() =>
    Object.fromEntries(Object.entries(childDisplayFacts.value).map(([key, value]) => [key, value.options])),
  );
  const incompleteAggregateChildRelations = ref(new Set<string>());
  const recordDisplayRecord = computed(() => {
    const record = editorMode.value === 'view' ? selectedRecord.value : editingRecord.value;
    if (!record) return {};
    const displayRecord = {
      ...record,
      ...Object.fromEntries(
        Object.entries(childDisplayFacts.value)
          .filter(([key, value]) => JSON.stringify(record[key]) === value.snapshot)
          .map(([key, value]) => [key, value.rows]),
      ),
    };
    if (editorMode.value !== 'view') {
      for (const relation of context.runtime.snapshot()?.uiDescriptor?.detailRelations ?? []) {
        if (relation.embeddedField && incompleteAggregateChildRelations.value.has(relation.parentBinding))
          delete displayRecord[relation.embeddedField];
      }
    }
    return displayRecord;
  });
  watch(
    formSessionKey,
    () => {
      childDisplayFacts.value = {};
    },
    { flush: 'sync' },
  );
  const assistantContextRevision = ref(0);
  const assistantInteractionRevision = ref(0);
  const markAssistantUserInteraction = () => {
    assistantInteractionRevision.value += 1;
  };
  const listQueryController = shallowRef<RecordQueryListQueryController>();
  const treeQueryController = shallowRef<RecordTreeQueryController>();
  const navigatorQueryControllers = new Map<
    string,
    RecordQueryListQueryController | RecordTreeQueryController
  >();
  function bindNavigatorQueryController(
    levelKey: string,
    controller: RecordQueryListQueryController | RecordTreeQueryController | undefined,
  ) {
    if (navigatorQueryControllers.get(levelKey) === controller) return;
    if (controller) navigatorQueryControllers.set(levelKey, controller);
    else navigatorQueryControllers.delete(levelKey);
    assistantContextRevision.value += 1;
  }
  function bindListQueryController(controller: RecordQueryListQueryController | undefined) {
    if (listQueryController.value === controller) return;
    listQueryController.value = controller;
    assistantContextRevision.value += 1;
  }
  function bindTreeQueryController(controller: RecordTreeQueryController | undefined) {
    if (treeQueryController.value === controller) return;
    treeQueryController.value = controller;
    assistantContextRevision.value += 1;
  }
  watch(
    () => selectedRecord.value?.version,
    () => {
      assistantContextRevision.value += 1;
    },
    { flush: 'sync' },
  );
  watch(
    [() => selectedRecord.value?.id, editingRecord, editorMode, formSessionKey],
    () => {
      assistantContextRevision.value += 1;
    },
    { deep: true, flush: 'sync' },
  );
  // RecordFormFields owns parser and renderer diagnostics. Persist only its
  // validity fact here; the host remains responsible for the save boundary.
  const deleting = ref(false);
  const activeDetailActionKey = ref<string>();
  const inputValidationStatus = useInputValidationActionStatus();
  const detailEnhancementRunning = ref(false);
  const unresolvedRecordSave = shallowRef<Extract<OperationReceiptReference, { kind: 'record-save' }>>();
  const recordSaveRecoveryFailure = ref<'restore' | 'clear'>();
  const recordSaveRecoveryError = computed(() =>
    recordSaveRecoveryFailure.value === 'restore'
      ? language.t(
          'platform.screen.useModulePageSession.the-previous-save-result-cannot-be-restored-check-it-before',
          '原保存结果暂时无法恢复，请先核实后再保存',
        )
      : recordSaveRecoveryFailure.value === 'clear'
        ? language.t(
            'platform.screen.useModulePageSession.the-save-status-was-received-but-its-recovery-reference-could',
            '保存状态已返回，但恢复记录暂未清理，请核实后继续',
          )
        : '',
  );
  let unresolvedRecordSaveIsCurrent: (() => boolean) | undefined;
  let unresolvedRecordSaveRejected = false;
  const detailActionBusy = computed(
    () =>
      saving.value ||
      deleting.value ||
      togglingEnabled.value ||
      detailEnhancementRunning.value ||
      Boolean(unresolvedRecordSave.value) ||
      Boolean(recordSaveRecoveryError.value),
  );
  const workflowInteraction = ref({ editing: false, busy: false, dirty: false });
  let workflowLeaveGuard: (() => boolean | Promise<boolean>) | undefined;
  function updateWorkflowInteraction(state: { editing: boolean; busy: boolean; dirty: boolean }) {
    const current = workflowInteraction.value;
    if (current.editing !== state.editing || current.busy !== state.busy || current.dirty !== state.dirty)
      workflowInteraction.value = state;
  }
  function setWorkflowLeaveGuard(guard: (() => boolean | Promise<boolean>) | undefined) {
    workflowLeaveGuard = guard;
    if (!guard) updateWorkflowInteraction({ editing: false, busy: false, dirty: false });
  }
  const referenceRecordDetailInteraction = ref({ editing: false, busy: false, dirty: false });
  const mainFormValid = ref(true);
  const mainFormPending = ref(false);
  const relationDraftValid = ref(true);
  const formValidationRequestKey = ref(0);
  const recordSaveError = shallowRef<AppError>();
  watch(
    [editingRecord, formSessionKey],
    () => {
      recordSaveError.value = undefined;
    },
    { deep: true, flush: 'sync' },
  );
  const localEditFormValid = ref(true);
  const recordOnlyAuthorizing = ref(false);
  let recordOnlySession = 0;
  let recordRefreshRevision = 0;
  const pendingRecordOnlyRefresh = shallowRef<{ recordId: string; session: number }>();
  const recordDraftValidityRevision = ref(0);
  function updateMainFormValidity(validity: { valid: boolean; pending?: boolean }) {
    recordDraftValidityRevision.value += 1;
    mainFormValid.value = validity.valid;
    mainFormPending.value = validity.pending === true;
  }
  function updateEmbeddedChildren(
    relationField: string,
    records: QueryListRecord[],
    displayRecords?: QueryListRecord[],
    options: Record<string, OptionItemDescriptor[]> = {},
  ) {
    if (editorMode.value !== 'view' && (saving.value || unresolvedRecordSave.value)) return;
    const previousDisplay = childDisplayFacts.value[relationField]?.rows;
    childDisplayFacts.value = {
      ...childDisplayFacts.value,
      [relationField]: {
        snapshot: JSON.stringify(records),
        rows: displayRecords ?? records,
        options,
      },
    };
    if (!editingRecord.value || editorMode.value === 'view') return;
    if (
      JSON.stringify(editingRecord.value[relationField] ?? []) === JSON.stringify(records) &&
      JSON.stringify(previousDisplay) === JSON.stringify(displayRecords ?? records)
    )
      return;
    const next = { ...editingRecord.value, [relationField]: records };
    const descriptor = context.runtime.snapshot()?.uiDescriptor;
    if (editingRecord.value.id != null && !Object.hasOwn(editingRecord.value, relationField)) {
      incompleteAggregateChildRelations.value = new Set([
        ...incompleteAggregateChildRelations.value,
        ...aggregateChildRelationCodes(relationField, descriptor),
      ]);
    }
    const rules = formComputeRulesOf(descriptor);
    editingRecord.value = applyFormComputeAfterChanges(
      next,
      aggregateChildTriggers(relationField, descriptor, rules),
      rules,
    );
  }
  function updateRelationDraftValidity(valid: boolean) {
    recordDraftValidityRevision.value += 1;
    relationDraftValid.value = valid;
  }
  function updateLocalEditFormValidity(validity: { valid: boolean }) {
    localEditFormValid.value = validity.valid;
  }
  watch([() => editingRecord.value?.id, formSessionKey], () => {
    mainFormValid.value = true;
    mainFormPending.value = false;
    relationDraftValid.value = true;
    incompleteAggregateChildRelations.value = new Set();
  });
  watch(editorMode, (mode) => {
    if (mode !== 'edit') {
      relationDraftValid.value = true;
    }
  });
  const { pageBootstrap, pageBootstrapError, setPageBootstrapFailure, loadPageBootstrap } =
    useModulePageBootstrap(context, () => props.descriptor.menuId, language);
  const {
    formFields,
    detailDisplayFields,
    runtimeUiDescriptor,
    runtimePage,
    runtimePageResolved,
    treeModule,
    navigatorLevels,
    pageContextBindings,
    selectedNavigatorRecords,
    navigatorSingleResultKeys,
    navigatorDismissedSelectionKeys,
    setNavigatorEntrySelection,
    navigatorEntrySelectionPendingFor,
    resolveNavigatorEntrySelection,
    isCurrentNavigatorEntrySelection,
    loadRuntimeDescriptor,
    loadRuntimeForm,
  } = useNavigatorRuntime(context, rawContext.http);
  const navigatorEntryReloadKeys = ref<Record<string, number>>({});
  const navigatorSortingKeys = ref<Record<string, boolean>>({});
  watch(
    () => props.descriptor.params,
    (params) => applyNavigatorEntrySelectionChange(setNavigatorEntrySelection(params)),
    { immediate: true, deep: true },
  );
  const treeResource = computed<ResolvedPageTreeResourceDescriptor | undefined>(
    () => runtimePage.value?.treeResource,
  );
  // The list-ready condition and its request header must observe one synchronous
  // navigator snapshot.  A pre-flush watcher leaves a reactive-tick gap in which
  // a required navigator has selected a record but the next list request still
  // carries no page context.
  watch(
    selectedNavigatorRecords,
    (records) => {
      const values = Object.entries(records).flatMap(([key, record]) =>
        record?.id == null ? [] : [[key, String(record.id)] as const],
      );
      pageContextHeader.value = values.length === 0 ? undefined : JSON.stringify(Object.fromEntries(values));
    },
    { deep: true, immediate: true, flush: 'sync' },
  );
  const treeResourceScopeRecord = computed(() => {
    const resource = treeResource.value;
    return resource ? selectedNavigatorRecords.value[resource.scopeNavigatorKey] : undefined;
  });
  const treeResourceScopeReady = computed(() => {
    const resource = treeResource.value;
    if (!resource) return true;
    const scopeRecord = treeResourceScopeRecord.value;
    if (scopeRecord?.id == null) return false;
    return (
      !resource.scopeRecordField ||
      String(scopeRecord[resource.scopeRecordField] ?? '') === resource.scopeRecordEquals
    );
  });
  const mainTreeScopeReady = computed(() =>
    treeResource.value ? treeResourceScopeReady.value : navigatorListScopeReady.value,
  );
  watch(
    [treeResource, treeResourceScopeRecord, treeResourceScopeReady],
    ([resource, scopeRecord, scopeReady], [previousResource, previousScopeRecord, previousScopeReady]) => {
      const scopeId = scopeRecord?.id == null ? undefined : String(scopeRecord.id);
      activeTreeResourceClient.value =
        resource && scopeId && scopeReady
          ? createStaticResourceTreeClient<QueryListRecord>(
              context.http,
              `/${context.moduleAlias}/tree-resources/${encodeURIComponent(resource.resource)}/${encodeURIComponent(scopeId)}`,
            )
          : undefined;

      const scopeChanged =
        previousResource !== undefined &&
        (resource?.resource !== previousResource?.resource ||
          scopeId !== (previousScopeRecord?.id == null ? undefined : String(previousScopeRecord.id)) ||
          scopeReady !== previousScopeReady);
      if (!scopeChanged) return;

      // The tree explorer keeps a stable context object. A navigator scope switch
      // must therefore explicitly invalidate its old resource tree and detail;
      // otherwise a former scope's node is read through the newly scoped client.
      invalidatePendingRequests();
      treeReloadKey.value += 1;
      selectedTreeRecord.value = undefined;
      detail.close();
      selectedRecord.value = undefined;
      editingRecord.value = undefined;
    },
    { immediate: true },
  );
  const detailRelationReloadKey = ref(0);
  const {
    drawer: enhancementDrawer,
    drawerOpen: enhancementDrawerOpen,
    sectionContext: detailSectionContext,
    recordViewContext,
    openDrawer: openEnhancementDrawer,
    closeDrawer: closeEnhancementDrawer,
    disposeDrawer: disposeEnhancementDrawer,
  } = useModulePageDetailExtensionRuntime({
    module: context,
    scope: () => modulePageActionStateContext().scope,
    refreshList,
    reload: () => {
      reloadModulePage();
      if (!props.recordOnly && selectedRecord.value && editorMode.value === 'view') retryLoadDetail();
    },
    closeDetail: async () => {
      if (!(await mayLeaveDetailSession())) return;
      if (props.recordOnly) closeRecordOnlyDetail();
      else closeDetail();
    },
  });
  const treeSearchKeyword = ref('');
  const flatManagementSearchKeyword = ref('');
  const flatManagementReloadKey = ref(0);
  const flatManagementSorting = ref(false);
  const {
    listMode,
    reloadKey,
    cardAssistantRecords,
    handleLoaded,
    handleFlatManagementLoaded: loadFlatManagementRecords,
    setCardAssistantRecords,
    resetFlatManagementSelection,
    handleListModeChange,
    handleRecycleBinRestore,
    selectListDetailRecord: selectListDetail,
    selectStandaloneListRecord,
    openListRecord: openListRecordSurface,
  } = useModulePageListSession({
    selectedRecord,
    saving,
    resetDetail: () => {
      detail.close();
      editingRecord.value = undefined;
    },
    invalidateDetailLoad: invalidatePendingRequests,
    resetTreeSelection: () => {
      selectedTreeRecord.value = undefined;
    },
    openRecord: (record) => void openRecordView(record),
    openRecycleBinRecord: (record) => {
      markAssistantUserInteraction();
      void openRecycleBinRecord(record);
    },
    markUserInteraction: markAssistantUserInteraction,
  });
  const navigatorManagementDetail = useRecordDetailController<QueryListRecord>();
  const navigatorManagementLevel = ref<NavigatorLevelRuntime>();
  const navigatorManagementTogglingEnabled = ref(false);
  const navigatorManagementFormValid = ref(true);
  const navigatorManagementFormValidationRequestKey = ref(0);
  let navigatorManagementSession = 0;
  const scopeSearchKeyword = ref('');
  const scopeReloadKey = ref(0);
  const detailSurfacePreference = ref<DetailSurfacePreference | undefined>(
    normalizeDetailSurfacePreference(
      userPreferences.get(`module-page.detail-surface.${context.moduleAlias}`, undefined),
    ),
  );
  const listPageSize = ref(
    normalizeListPageSize(userPreferences.get(`module-page.list-page-size.${context.moduleAlias}`, 20)),
  );
  /**
   * A record-only Host is rendered inside the reference-detail browser. Keep that Host mounted
   * while its drawer closes; otherwise clearing the browser's active record would unmount the
   * drawer before Ant Design can play its leave transition.
   */
  const recordOnlyClosePending = ref(false);
  const workspaceElement = ref<HTMLElement>();
  let unregisterListRefresh: (() => void) | undefined;
  let detailSurfacePreferenceRestoreRevision = 0;
  let detailSurfacePreferenceWrite = Promise.resolve();
  let listPageSizePreferenceRestoreRevision = 0;
  let listPageSizePreferenceWrite = Promise.resolve();

  type NavigatorRecord = { id?: string; version?: number };

  const sourceReferencePickerConfigFor = createSourceReferencePickerConfigAssembler();
  const targetReferencePickerProviders = new Map<string, ReferencePickerProvider>();
  const scopedTreeProviders = new Map<
    ReferencePickerProvider,
    {
      provider: ScopedTreePickerProvider;
      live: { options: Parameters<typeof sourceReferencePickerConfigFor>[0] };
    }
  >();

  /**
   * Target-navigator references normally retain the compact legacy picker. A descriptor may
   * explicitly request dialog or dropdown presentation; both use the target's REFERENCE
   * navigator, never ordinary target CRUD.
   */
  function targetReferencePickerConfig(
    reference: ResolvedReferenceFieldDescriptor,
    presentation: 'dialog' | 'dropdown' | undefined,
  ): Pick<RecordFormFieldPickerConfig, 'provider' | 'reloadKey'> {
    if (reference.candidateDelivery !== 'TARGET_NAVIGATOR' || !presentation) return {};
    // `titleField` belongs to the source record's read projection.  A target navigator only
    // knows the target record, so it must use its stable title/code fallback instead of treating
    // that source field as a target candidate label.
    const providerKey = `${reference.targetModuleAlias}:${reference.cardinality}`;
    let provider = targetReferencePickerProviders.get(providerKey);
    if (!provider) {
      provider = createQueryReferencePickerProvider({
        http: rawContext.http,
        reference: {
          targetModuleAlias: reference.targetModuleAlias,
          cardinality: reference.cardinality,
        },
      });
      targetReferencePickerProviders.set(providerKey, provider);
    }
    return { provider, reloadKey: `target-reference:${providerKey}` };
  }

  function referencePickerPresentationOf(field: {
    fieldControl?: { properties?: Readonly<Record<string, string>> };
  }): 'dialog' | 'dropdown' | undefined {
    const presentation = field.fieldControl?.properties?.presentation;
    if (presentation === 'DIALOG') return 'dialog';
    if (presentation === 'DROPDOWN') return 'dropdown';
    return undefined;
  }

  /**
   * The compact picker remains the default for source-owned references.  Only the two IAM trees
   * with an explicit form-field scope gain the optional expanded, lazy tree affordance here.
   */
  function sourceReferencePickerConfigWithScopedTree(
    options: Parameters<typeof sourceReferencePickerConfigFor>[0],
  ): Pick<
    RecordFormFieldPickerConfig,
    'provider' | 'reloadKey' | 'loadOptions' | 'loadTree' | 'resolveOptions' | 'scopedTree'
  > {
    const { reference, pickerFieldName } = options;
    const scopedTree = scopedTreeScopeOf(reference);
    const config: Pick<
      RecordFormFieldPickerConfig,
      'provider' | 'reloadKey' | 'loadOptions' | 'loadTree' | 'resolveOptions' | 'scopedTree'
    > = sourceReferencePickerConfigFor({ ...options, legacyTreeLoaders: Boolean(scopedTree) });
    if (!scopedTree) return config;

    const baseProvider = config.provider!;
    let entry = scopedTreeProviders.get(baseProvider);
    const live = entry?.live ?? { options };
    live.options = options;
    const scopeReady = () => {
      const sourceValue = live.options.formValues()[scopedTree.sourceField];
      return typeof sourceValue === 'string' && sourceValue.trim() !== '';
    };
    const candidate = (
      item: Pick<
        WebReferenceResolveItem,
        'id' | 'title' | 'titleText' | 'titleContent' | 'subtitle' | 'subtitleContent' | 'hasChildren'
      >,
    ): ScopedTreePickerCandidate => ({
      id: item.id,
      title: item.title ?? item.id,
      titleText: item.titleText,
      titleContent: item.titleContent,
      subtitle: item.subtitle,
      subtitleContent: item.subtitleContent,
      // Older source resolvers omit this field, so keep those items expandable until their first
      // lazy load. Newer TREE_CHILDREN responses let the UI avoid a needless empty request.
      isLeaf: item.hasChildren === false,
    });
    const page = (
      response: { options: Array<{ id: string; title?: string }>; total: number; limit: number },
      pageNum: number,
    ) => {
      const pageSize = response.limit || 50;
      const nextPage = pageNum * pageSize < response.total ? String(pageNum + 1) : undefined;
      return {
        records: response.options.map(candidate),
        hasMore: nextPage != null,
        ...(nextPage ? { nextCursor: nextPage } : {}),
      };
    };
    const pageNumber = (cursor: string | undefined) => {
      const parsed = Number(cursor);
      return Number.isInteger(parsed) && parsed > 0 ? parsed : 1;
    };
    if (!entry) {
      const provider: ScopedTreePickerProvider = {
        loadRoot: async ({ keyword }) => {
          if (!scopeReady()) return { records: [] };
          if (keyword) {
            const response = await live.options.referenceResolver().resolve(pickerFieldName, {
              mode: 'QUERY',
              fuzzy: keyword,
              page: { pageNum: 1, pageSize: 50 },
              formValues: live.options.formValues(),
              source: live.options.source(),
            });
            return { records: response.options.map((item) => ({ ...candidate(item), isLeaf: true })) };
          }
          const response = await live.options.referenceResolver().resolve(pickerFieldName, {
            mode: 'TREE_CHILDREN',
            page: { pageNum: 1, pageSize: 50 },
            formValues: live.options.formValues(),
            source: live.options.source(),
          });
          return page(response, 1);
        },
        loadChildren: async ({ parent, cursor }) => {
          if (!scopeReady()) return { records: [] };
          const pageNum = pageNumber(cursor);
          const response = await live.options.referenceResolver().resolve(pickerFieldName, {
            mode: 'TREE_CHILDREN',
            parentId: parent.id,
            page: { pageNum, pageSize: 50 },
            formValues: live.options.formValues(),
            source: live.options.source(),
          });
          return page(response, pageNum);
        },
        resolve: async (ids) => {
          if (!scopeReady()) return [];
          const response = await live.options.referenceResolver().resolve(pickerFieldName, {
            mode: 'TRANSLATE',
            values: ids,
            formValues: live.options.formValues(),
            source: live.options.source(),
          });
          return response.results.flatMap((result) => (result.item ? [candidate(result.item)] : []));
        },
      };
      entry = { provider, live };
      scopedTreeProviders.set(baseProvider, entry);
    }
    config.scopedTree = {
      title: scopedTree.title,
      disabled: !scopeReady(),
      unavailableMessage: scopeReady() ? undefined : scopedTree.unavailableMessage,
      provider: entry.provider,
    };
    return config;
  }

  function scopedTreeScopeOf(reference: ResolvedReferenceFieldDescriptor) {
    const scopes = {
      'iam.department': {
        sourceField: 'organizationId',
        title: language.t('platform.screen.useModulePageSession.select-department', '选择所属部门'),
        unavailableMessage: language.t(
          'platform.screen.useModulePageSession.select-the-organization-before-choosing-a-department',
          '请先选择所属机构，再展开选择部门',
        ),
      },
      'iam.organization': {
        sourceField: 'tenantId',
        title: language.t('platform.screen.useModulePageSession.select-organization', '选择适用机构'),
        unavailableMessage: language.t(
          'platform.screen.useModulePageSession.select-the-tenant-before-choosing-an-organization',
          '请先选择适用租户，再展开选择机构',
        ),
      },
    } as const;
    const scope = scopes[reference.targetModuleAlias as keyof typeof scopes];
    if (!scope) return undefined;
    const dependencies = reference.candidateDependencies ?? [];
    return dependencies.length === 0 ||
      dependencies.some((dependency) => dependency.sourceField === scope.sourceField)
      ? scope
      : undefined;
  }

  const navigatorManagementFormFields = computed(() => {
    const level = navigatorManagementLevel.value;
    if (!level) return resolveRecordFormFields(undefined);
    return resolveRecordFormFields(
      displayModuleRuntime(level.context.runtime)?.uiDescriptor,
      undefined,
      level.descriptor.management?.editorSurface,
    );
  });
  const navigatorManagementPageEnhancement = computed(() => {
    const level = navigatorManagementLevel.value;
    return level ? resolveModulePageEnhancement(level.context.moduleAlias) : undefined;
  });
  const navigatorManagementFormContributions = computed<readonly ModulePageFormContribution[]>(
    () => navigatorManagementPageEnhancement.value?.form?.contributions ?? [],
  );
  const navigatorManagementFormFieldPolicies = computed<readonly ModulePageFormFieldPolicy[]>(
    () => navigatorManagementPageEnhancement.value?.form?.fieldPolicies ?? [],
  );
  const navigatorManagementPickerConfigs = computed<Record<string, RecordFormFieldPickerConfig>>(() => {
    const level = navigatorManagementLevel.value;
    if (!level) return {};
    const configs: Record<string, RecordFormFieldPickerConfig> = {};
    for (const field of navigatorManagementFormFields.value.values()) {
      const reference = field.reference;
      if (!reference) continue;
      const pickerFieldName = field.fieldRef.fieldName;
      const usesSourceReferenceResolver = reference.candidateDelivery === 'SOURCE_FIELD';
      const sourceReferencePickerConfig = usesSourceReferenceResolver
        ? sourceReferencePickerConfigWithScopedTree({
            reference,
            providerScopeKey: `navigator:${level.descriptor.key}`,
            sourceModuleAlias: level.context.moduleAlias,
            pickerFieldName,
            referenceResolver: () =>
              createReferenceResolveClient(
                level.context.http,
                level.context.moduleAlias,
                reference.resolvePath,
              ),
            formValues: () => ({ ...(navigatorManagementDetail.draft.value ?? {}) }),
            reloadRecord: () => navigatorManagementDetail.draft.value,
            source: () =>
              navigatorManagementDetail.mode.value === 'create' ||
              navigatorManagementDetail.draft.value?.id == null
                ? undefined
                : { recordId: String(navigatorManagementDetail.draft.value.id) },
          })
        : {};
      const targetReferencePicker = targetReferencePickerConfig(
        reference,
        referencePickerPresentationOf(field),
      );
      configs[pickerFieldName] = {
        context: createModuleContext({
          http: rawContext.http,
          moduleAlias: reference.targetModuleAlias,
          language,
        }),
        mode: recordPickerModeOf(reference.pickerMode),
        allowClear: !field.required?.constant,
        ...sourceReferencePickerConfig,
        ...targetReferencePicker,
      };
    }
    if (level.tree && navigatorManagementFormFields.value.has('parentId')) {
      configs.parentId = {
        context: level.context,
        mode: 'tree',
        placeholder: language.t(
          'platform.screen.useModulePageSession.leave-blank-for-the-root',
          '根目录留空',
        ),
        allowClear: true,
        // The navigator source itself may be constrained by an upstream selection.
        // Its reference-tree endpoint receives that scope in the query body, so the
        // picker can resolve a just-selected parent back to its display title.
        loadTree: async () => {
          const tree = level.context.abilities.tryTree();
          if (!tree) return [];
          return (
            await tree.tree({
              externalQueryValues: navigatorExplorerQueryValues(level.descriptor.key),
            })
          ).records;
        },
        constraints: navigatorParentConstraints(
          level,
          navigatorManagementDetail.draft.value?.id == null
            ? undefined
            : String(navigatorManagementDetail.draft.value.id),
        ),
      };
    }
    return configs;
  });
  const navigatorManagementTitle = computed(() => {
    const level = navigatorManagementLevel.value;
    if (!level) return language.t('platform.screen.useModulePageSession.management-scope', '管理范围');
    return navigatorManagementDetail.mode.value === 'create'
      ? language.t('platform.screen.ModulePageHostRuntime.create-value', '新建{value1}', {
          value1: level.descriptor.title,
        })
      : language.t('platform.screen.ManagedDetailRelationSurface.edit-value', '编辑{value1}', {
          value1: level.descriptor.title,
        });
  });

  const title = computed(
    () => props.descriptor.title ?? context.runtime.snapshot()?.title ?? context.moduleAlias,
  );
  const detailTitle = computed(() => {
    if (editorMode.value === 'create') {
      return flatManagementPage.value
        ? (flatManagementContent.value?.createTitle ??
            language.t('platform.screen.ModulePageHostRuntime.create-value', '新建{value1}', {
              value1: title.value,
            }))
        : language.t('platform.screen.ModulePageHostRuntime.create-value', '新建{value1}', {
            value1: title.value,
          });
    }
    return (
      recordTitle(editingRecord.value ?? selectedRecord.value) ??
      (singleRecordManagementPage.value
        ? title.value
        : language.t('platform.screen.useModulePageSession.record-details', '记录详情'))
    );
  });
  const {
    detailPageActions,
    localEditOpen,
    localEditSaving,
    localEditBlock,
    localEditDraft,
    localEditDirty,
    localEditFields,
    localEditFieldErrors,
    localEditErrorMessage,
    handleConfiguredAction,
    dismissLocalEdit,
    submitLocalEdit,
  } = useModulePageDetailActionRuntime({
    context,
    pageBootstrap,
    selectedRecord,
    editorMode,
    detail,
    refreshList,
    localEditValid: localEditFormValid,
    presentSuccess: presentModuleActionSuccess,
    presentError: (cause, source) => presentPlatformError(cause, { source, phase: 'action', language }),
    reportRefreshFailure: (cause, source) => reportDetailRefreshFailure(cause, source),
    recordChanged: (record) => {
      if (props.recordOnly) emit('record-only-change', { type: 'saved', record });
    },
  });
  const interactionBusy = computed(
    () =>
      detailActionBusy.value ||
      Boolean(enhancementDrawerOpen.value && enhancementDrawer.value?.closeBlocked) ||
      recordOnlyAuthorizing.value ||
      localEditSaving.value ||
      navigatorManagementDetail.loading.value ||
      navigatorManagementDetail.saving.value ||
      navigatorManagementTogglingEnabled.value ||
      referenceRecordDetailInteraction.value.busy ||
      workflowInteraction.value.busy,
  );
  const interactionEditing = computed(
    () =>
      Boolean(detailOpen.value && editorMode.value !== 'view') ||
      navigatorManagementDetail.open.value ||
      localEditOpen.value ||
      referenceRecordDetailInteraction.value.editing ||
      workflowInteraction.value.editing,
  );
  watch(
    [
      pendingRecordOnlyRefresh,
      interactionBusy,
      interactionEditing,
      detailLoading,
      detailOpen,
      () => selectedRecord.value?.id,
    ],
    flushRecordOnlyRefresh,
  );
  const recordDataChanges = useModuleRecordDataChanges({
    moduleAlias: context.moduleAlias,
    presentationModules: () => [
      ...moduleContentPresentationDependencies(runtimeUiDescriptor.value),
      ...[...formFields.value.values()].flatMap((field) =>
        field.reference ? [field.reference.targetModuleAlias] : [],
      ),
      ...executableDetailRelations.value.map((relation) => relation.targetModuleAlias),
      ...navigatorLevels.value.map((level) => level.context.moduleAlias),
    ],
    recordId: () =>
      detailOpen.value && selectedRecord.value?.id != null ? String(selectedRecord.value.id) : undefined,
    blocked: () =>
      interactionBusy.value ||
      interactionEditing.value ||
      detailLoading.value ||
      saving.value ||
      togglingEnabled.value ||
      (!props.recordOnly && (!tenantScopeReady.value || !runtimePageResolved.value)),
    invalidate: (ids) => context.invalidateRecordActions?.(ids),
    refreshList: () => {
      if (!props.recordOnly) refreshList();
    },
    refreshRecord: async (id, isCurrent) => {
      if (recycleBinDetailActive.value) {
        if (!isCurrent()) return false;
        await openRecycleBinRecord({ id });
        return true;
      }
      await refreshWorkflowRecordActions(context, id).catch((cause) =>
        presentPlatformError(cause, { source: 'module-data-change', phase: 'authorization', language }),
      );
      if (!isCurrent()) return false;
      await loadRecord({ id }, 'view', {}, false, (cause) =>
        reportDetailRefreshFailure(cause, 'module-data-change'),
      );
      if (persistentTreeDetail.value && selectedRecord.value?.id === id)
        selectedTreeRecord.value = selectedRecord.value;
      if (props.recordOnly && isCurrent() && !detailLoadFailed.value && selectedRecord.value)
        emit('record-only-change', { type: 'saved', record: selectedRecord.value });
      return true;
    },
    onError: (cause) =>
      presentPlatformError(cause, { source: 'module-data-change', phase: 'load', language }),
  });
  const workspaceDraft = shallowRef<ModulePageWorkspaceDraft>();
  const workspaceDraftDirty = computed(() => workspaceDraft.value?.dirty() === true);
  function registerWorkspaceDraft(draft: ModulePageWorkspaceDraft | undefined) {
    if (workspaceDraft.value === draft) return;
    workspaceDraft.value = draft;
    assistantContextRevision.value += 1;
  }
  const sessionDirty = computed(
    () =>
      detailDirty.value ||
      workspaceDraftDirty.value ||
      navigatorManagementDetail.isDirty.value ||
      localEditDirty.value ||
      referenceRecordDetailInteraction.value.dirty ||
      workflowInteraction.value.dirty,
  );
  function updateReferenceRecordDetailInteraction(state: {
    editing: boolean;
    busy: boolean;
    dirty?: boolean;
  }) {
    referenceRecordDetailInteraction.value = { ...state, dirty: state.dirty === true };
  }
  // Hosts may protect reload/close without inspecting the runtime's private form drafts.
  watch(
    () => ({
      editing: interactionEditing.value,
      busy: interactionBusy.value,
      dirty: sessionDirty.value,
    }),
    (state) => emit('interaction-state-change', state),
    { immediate: true, flush: 'sync' },
  );

  watch(localEditOpen, () => {
    // The modal may be re-opened for a different record after an invalid edit.
    // Its mounted form immediately recomputes the current validity afterwards.
    localEditFormValid.value = true;
  });
  usePageDataChangeHandler(async (changeSet) => {
    const aliases = new Set(
      changeSet.changes
        .filter((change) => change.type === 'configuration-translations-changed')
        .map((change) => change.moduleAlias),
    );
    if (!aliases.size) return;
    const contexts = new Set([
      context,
      ...navigatorLevels.value.map((level) => level.context),
      referenceRecordDetailBrowser.activeContext.value,
    ]);
    await Promise.all(
      [...contexts]
        .filter((target) => target && aliases.has(target.moduleAlias))
        .map(async (target) => {
          try {
            await target?.runtime.refreshTexts?.();
          } catch (cause) {
            presentPlatformError(cause, { source: 'module-translation-refresh', phase: 'load', language });
          }
        }),
    );
  });

  /** Only server-issued executable contracts may mount a relation-list runner. */
  const executableDetailRelations = computed<ResolvedDetailRelationDescriptor[]>(() =>
    [
      ...(runtimeUiDescriptor.value?.detailRelations ?? []),
      ...(pageBootstrap.value?.resolvedConfig.associationBlocks ?? []).flatMap((block) =>
        block.relation ? [block.relation] : [],
      ),
    ].filter(
      (relation, index, values) =>
        (Boolean(relation.embeddedField) || hasExecutableDetailRelationQueryContract(relation)) &&
        values.findIndex(
          (candidate) =>
            candidate.sourceModuleAlias === relation.sourceModuleAlias && candidate.code === relation.code,
        ) === index,
    ),
  );
  const listRelationExpansions = computed(() => {
    const expansions = runtimeUiDescriptor.value?.page?.list?.relationExpansions ?? [];
    return expansions
      .map((expansion) => {
        const relation = executableDetailRelations.value.find(
          (candidate) => candidate.code === expansion.relationCode && candidate.embeddedField,
        );
        return relation ? { expansion, relation } : undefined;
      })
      .filter(
        (
          value,
        ): value is {
          expansion: ResolvedPageListRelationExpansionDescriptor;
          relation: ResolvedDetailRelationDescriptor;
        } => value != null,
      );
  });
  const expandedListRowKeys = ref<string[]>([]);
  const descriptorRelationExpansionEnabled = computed(() => listRelationExpansions.value.length > 0);

  function updateListRowExpansion(record: QueryListRecord, expanded: boolean) {
    const id = record.id == null ? undefined : String(record.id);
    if (!id) return;
    expandedListRowKeys.value = expanded
      ? [...new Set([...expandedListRowKeys.value, id])]
      : expandedListRowKeys.value.filter((value) => value !== id);
  }

  function listRowExpansionContext(
    record: QueryListRecord,
    expanded: boolean,
  ): ModulePageListRowExpansionContext {
    return {
      module: context,
      record: createReadonlyRecordSnapshot(record) as QueryListRecord,
      expanded,
      refreshList,
    };
  }
  const configuredPageMode = computed<MenuPageMode>(() => props.descriptor.target.pageMode ?? 'LIST');
  const pageMode = computed<MenuPageMode>(
    () => pageBootstrap.value?.entry.pageMode ?? configuredPageMode.value,
  );
  const isListPage = computed(() => pageMode.value === 'LIST');
  const configuredListUiConfigId = computed(() =>
    isListPage.value ? props.descriptor.target.defaultUiConfigId : undefined,
  );
  const listUiConfigId = computed(
    () => pageBootstrap.value?.entry.defaultUiConfigId ?? configuredListUiConfigId.value,
  );
  const listQueryTemplateId = computed(
    () => pageBootstrap.value?.entry.defaultQueryTemplateId ?? props.descriptor.target.defaultQueryTemplateId,
  );
  const activeListView = computed(() => {
    return runtimePage.value?.list?.fields;
  });
  const flatManagementPage = computed(() => runtimePage.value?.template === 'FLAT_MANAGEMENT');
  const showDetailSystemInfo = computed(() => runtimePage.value?.detail?.showSystemInfo !== false);
  // A tree domain owns the explorer; TREE_MANAGEMENT owns the matching detail surface.
  // Keep the capability fallback for older static modules that have not yet declared a page root.
  const treeManagementPage = computed(() => runtimePage.value?.template === 'TREE_MANAGEMENT');
  // TREE_MANAGEMENT keeps the resource detail in its right card even when the page module itself
  // is only the navigator host and the actual tree arrives through a treeResource contribution.
  const persistentTreeDetail = computed(() => treeManagementPage.value || treeModule.value);
  const listDetailMinimumWidth = computed(() =>
    listDetailWorkspaceMinWidth(navigatorExplorerCount.value + tenantScopeExplorerCount.value),
  );
  const visibleNavigatorLevels = computed(() =>
    navigatorEntryPolicy.value.hidden
      ? []
      : navigatorLevels.value
          .filter((level) => {
            // `loaded` is the authoritative result cardinality. Selection may be committed in the
            // same reactive turn, so do not make visibility depend on a second snapshot of it.
            const autoHidden = shouldHideSingleResultNavigator(
              level.descriptor,
              navigatorSingleResultKeys.value.includes(level.descriptor.key),
              currentUser?.value?.tenantId,
            );
            return navigatorEmptySelectionLabel(level.descriptor.key) != null || !autoHidden;
          })
          .map((level) => {
            const title = navigatorEntryPolicy.value.title?.({ levelKey: level.descriptor.key, language });
            return title == null ? level : { ...level, descriptor: { ...level.descriptor, title } };
          }),
  );
  function navigatorEmptySelectionLabel(levelKey: string) {
    return navigatorEntryPolicy.value.emptySelectionLabel?.({
      levelKey,
      currentUser: currentUser?.value,
      selectedNavigatorRecords: selectedNavigatorRecords.value,
      language,
    });
  }
  const navigatorExtension = computed(() => navigatorEntryPolicy.value.extension);
  const navigatorExplorerCount = computed(
    () => visibleNavigatorLevels.value.length + (navigatorExtension.value ? 1 : 0),
  );
  const narrowDetailSurface = useWorkspaceDetailSurface(workspaceElement, listDetailMinimumWidth);
  const navigatorExtensionContext = computed<ModulePageNavigatorExtensionContext>(() => ({
    moduleAlias: context.moduleAlias,
    selectionKey: navigatorExtensionSelection.value?.key,
    selectSelectionKey: selectNavigatorExtensionSelection,
    refreshList,
    reload: reloadModulePage,
  }));
  function initializeNavigatorExtensionSelection(selection: ModulePageNavigatorSelection | undefined) {
    if (!selection) {
      navigatorExtensionSelection.value = undefined;
      navigatorExtensionPresentation.value = undefined;
      return;
    }
    const current = navigatorExtensionSelection.value;
    if (current?.kind === selection.kind && current.key) return;
    navigatorExtensionSelection.value = initialSelectionOf(selection);
    navigatorExtensionPresentation.value = initialPresentationOf(selection);
  }
  function initialSelectionOf(selection: ModulePageNavigatorSelection | undefined) {
    const key = selection?.initialKey?.(currentUser?.value);
    return selection && key ? { kind: selection.kind, key } : undefined;
  }
  function initialPresentationOf(selection: ModulePageNavigatorSelection | undefined) {
    return selection?.initialPresentation?.(currentUser?.value);
  }
  function selectNavigatorExtensionSelection(key: string, presentation?: ModulePageSelectionPresentation) {
    const selection = navigatorExtension.value?.selection;
    const normalizedKey = key.trim();
    if (!selection || !normalizedKey) {
      throw new Error(
        language.t(
          'platform.screen.useModulePageSession.the-navigation-extension-has-no-trusted-selection-or-selection-key',
          '导航扩展未声明可信选择或选择键为空',
        ),
      );
    }
    const current = navigatorExtensionSelection.value;
    if (current?.kind === selection.kind && current.key === normalizedKey) {
      navigatorExtensionPresentation.value = presentation;
      return;
    }
    navigatorExtensionSelection.value = { kind: selection.kind, key: normalizedKey };
    navigatorExtensionPresentation.value = presentation;
    void loadResolvedSelectionFormDefaults();
    refreshList();
  }
  async function loadResolvedSelectionFormDefaults() {
    const selection = navigatorExtensionSelection.value;
    const hasResolvedSelectionDefaults = pageContextBindings.value.some(
      (binding) => binding.source === 'RESOLVED_SELECTION' && binding.target === 'FORM_DEFAULT',
    );
    if (!selection || !hasResolvedSelectionDefaults) {
      resolvedSelectionFormDefaults.value = {};
      return;
    }
    const requestedKey = `${selection.kind}:${selection.key}`;
    const request: Promise<void> = context.http
      .request<Record<string, unknown>>({ path: `${moduleRequestPrefix}/page-context/form-defaults` })
      .then((defaults) => {
        const current = navigatorExtensionSelection.value;
        if (current && `${current.kind}:${current.key}` === requestedKey) {
          resolvedSelectionFormDefaults.value = defaults ?? {};
        }
      })
      .finally(() => {
        if (resolvedSelectionFormDefaultsRequest === request) {
          resolvedSelectionFormDefaultsRequest = undefined;
        }
      });
    resolvedSelectionFormDefaultsRequest = request;
    return request;
  }
  function pageText(descriptor: ResolvedPageTextDescriptor | undefined): string | undefined {
    if (!descriptor) return undefined;
    if (descriptor.text != null) return descriptor.text;
    return new FormulaRuntime().evaluatePageText(descriptor.program, {
      'selection.label': presentationLabel(
        navigatorExtensionPresentation.value?.label ?? '',
        navigatorExtensionPresentation.value?.labelText,
        language,
      ),
      'selection.secondaryLabel': navigatorExtensionPresentation.value?.secondaryLabel ?? '',
    });
  }
  function navigatorLevelIndex(slotIndex: number) {
    return navigatorExtension.value ? slotIndex - 1 : slotIndex;
  }
  function navigatorLevelAt(slotIndex: number) {
    return visibleNavigatorLevels.value[navigatorLevelIndex(slotIndex)];
  }
  function navigatorTreeParentPolicy(level: NavigatorLevelRuntime) {
    return resolveModulePageEnhancement(level.context.moduleAlias)?.navigator?.treeParentPolicy;
  }
  function navigatorParentConstraints(level: NavigatorLevelRuntime, currentId?: string) {
    const constraints = parentRecordConstraints<RecordPickerRecord>(currentId);
    const policy = navigatorTreeParentPolicy(level);
    if (policy) {
      constraints.push({
        code: 'tree-parent-policy',
        message: policy.rejectionMessage,
        messageKey: policy.rejectionMessageKey,
        test: (record) => policy.canUseAsParent(record as Readonly<Record<string, unknown>>),
      });
    }
    return constraints;
  }
  function isLockedNavigator(levelKey: string): boolean {
    return navigatorEntryPolicy.value.lockedEntry?.navigatorKey === levelKey;
  }
  const navigatorScopeUnavailableDescription = computed(() =>
    !tenantScopeReady.value
      ? language.t('platform.screen.recordCreationReadiness.select-a-tenant-first', '请先选择租户')
      : ((navigatorEntryPolicy.value.lockedEntry?.unavailableDescriptionKey
          ? language.t(
              navigatorEntryPolicy.value.lockedEntry.unavailableDescriptionKey,
              navigatorEntryPolicy.value.lockedEntry.unavailableDescription,
            )
          : navigatorEntryPolicy.value.lockedEntry?.unavailableDescription) ??
        language.t(
          'platform.screen.recordCreationReadiness.select-a-business-navigation-scope-first',
          '请先选择业务导航范围',
        )),
  );
  // A hidden locked navigator has no visual explorer to emit `loaded`. Resolve
  // its addressed record directly through the same REFERENCE query contract so
  // the page can become ready without ever exposing a scope picker.
  watch(
    [navigatorLevels, () => props.descriptor.params, () => navigatorEntryPolicy.value.lockedEntry],
    () => {
      navigatorLevels.value.forEach((level) => {
        if (!isLockedNavigator(level.descriptor.key) || !navigatorEntrySelectionPendingFor(level)) return;
        resolveLockedNavigatorEntry(level);
      });
    },
    { immediate: true, deep: true },
  );
  const preferredDetailSurfaceUsesDrawer = computed(
    () => narrowDetailSurface.value || detailSurfacePreference.value === 'drawer',
  );
  // Keep the owning detail surface stable through the extension's closing animation.
  // Moving between card and drawer hosts would remount the extension and discard its draft.
  const enhancementDetailSurface = ref<boolean>();
  watch(
    enhancementDrawer,
    (drawer) => {
      enhancementDetailSurface.value = drawer ? preferredDetailSurfaceUsesDrawer.value : undefined;
    },
    { flush: 'sync' },
  );
  const detailSurfaceUsesDrawer = computed(
    () => enhancementDetailSurface.value ?? preferredDetailSurfaceUsesDrawer.value,
  );
  const flatManagementContent = computed(() => {
    const explorer = runtimePage.value?.explorer;
    const detail = runtimePage.value?.detail;
    return explorer == null || detail == null
      ? undefined
      : {
          explorerTitle: explorer.title,
          explorerSearchPlaceholder: explorer.searchPlaceholder,
          emptyDescription: explorer.emptyDescription,
          detailEmptyDescription: detail.emptyDescription,
          createTitle: detail.createTitle,
          recordLabel: explorer.recordLabel,
          fallbackTitle: explorer.fallbackTitle,
          secondaryField: explorer.secondaryField,
        };
  });
  const recordLabel = computed(
    () =>
      runtimePage.value?.treeResource?.title ??
      (flatManagementPage.value
        ? (flatManagementContent.value?.recordLabel ?? t('platform.record.label', '记录'))
        : (runtimePage.value?.explorer?.recordLabel ?? t('platform.record.label', '记录'))),
  );
  const modulePageTitle = computed(
    () =>
      pageText(runtimePage.value?.list?.title) ??
      runtimePage.value?.treeResource?.title ??
      runtimePage.value?.explorer?.title ??
      (props.descriptor.title
        ? presentationLabel(props.descriptor.title, props.descriptor.titleText, language)
        : undefined) ??
      recordLabel.value,
  );
  const modulePageSubtitle = computed(() => pageText(runtimePage.value?.list?.subtitle));
  const treePanelTitle = computed(() => runtimePage.value?.treeResource?.title ?? modulePageTitle.value);
  const listSearchPlaceholder = computed(
    () =>
      runtimePage.value?.list?.searchPlaceholder ??
      runtimePage.value?.explorer?.searchPlaceholder ??
      t('platform.record.search', '搜索{label}', { label: recordLabel.value }),
  );
  const listEmptyDescription = computed(
    () =>
      runtimePage.value?.treeResource?.emptyDescription ??
      runtimePage.value?.explorer?.emptyDescription ??
      t('platform.record.empty', '暂无{label}', { label: recordLabel.value }),
  );
  const detailEmptyDescription = computed(
    () =>
      runtimePage.value?.treeResource?.emptyDescription ??
      runtimePage.value?.detail?.emptyDescription ??
      t('platform.record.choose', '请选择{label}，或新建{label}', { label: recordLabel.value }),
  );
  const mainTreeScopeDescription = computed(() => {
    const resource = treeResource.value;
    if (!resource || !treeResourceScopeRecord.value?.id)
      return language.t(
        'platform.screen.PageNavigatorExplorer.select-a-navigation-scope-first',
        '请先选择导航范围',
      );
    if (resource.scopeRecordField)
      return language.t(
        'platform.screen.useModulePageSession.this-resource-cannot-be-managed-in-the-current-navigation-scope',
        '当前导航范围不支持维护此资源',
      );
    return language.t(
      'platform.screen.PageNavigatorExplorer.select-a-navigation-scope-first',
      '请先选择导航范围',
    );
  });
  const treeResourceScopeContext = computed(() => {
    const resource = treeResource.value;
    return resource ? navigatorScopeContext([resource.scopeNavigatorKey]) : undefined;
  });
  function navigatorScopeContext(keys: readonly string[]): string | undefined {
    const keySet = new Set(keys);
    const values = navigatorLevels.value.flatMap((level) => {
      if (!keySet.has(level.descriptor.key)) return [];
      const record = selectedNavigatorRecords.value[level.descriptor.key];
      const title = recordTitle(record);
      if (!record || !title) return [];
      const secondaryField = level.descriptor.secondaryField;
      const secondary = explorerRecordText(record, secondaryField);
      const displayTitle = secondary && String(secondary) !== title ? `${title}（${secondary}）` : title;
      return [
        language.t('platform.screen.useModulePageSession.value-value', '{value1}：{value2}', {
          value1: level.descriptor.title,
          value2: displayTitle,
        }),
      ];
    });
    return values.length === 0 ? undefined : values.join(' · ');
  }
  function navigatorPanelScopeContext(levelKey: string): string | undefined {
    const upstream = navigatorScopeContext(
      pageContextBindings.value
        .filter(
          (binding) => binding.target === 'NAVIGATOR_QUERY' && binding.targetNavigatorLevelKey === levelKey,
        )
        .map((binding) => binding.sourceKey),
    );
    return (
      [tenantScopeSubtitle.value, upstream].filter((value): value is string => Boolean(value)).join(' · ') ||
      undefined
    );
  }
  const recordFormScopeContext = computed(() => {
    const navigation = navigatorScopeContext(
      pageContextBindings.value
        .filter(
          (binding) =>
            binding.source === 'NAVIGATOR' &&
            (binding.target === 'FORM_DEFAULT' || binding.target === 'LIST_QUERY'),
        )
        .map((binding) => binding.sourceKey),
    );
    return [tenantScopeSubtitle.value, navigation].filter(Boolean).join(' · ') || undefined;
  });
  const mainTreeScopeContext = computed(() => {
    if (treeResource.value) return treeResourceScopeContext.value;
    return navigatorScopeContext(
      pageContextBindings.value
        .filter((binding) => binding.target === 'LIST_QUERY' && binding.source === 'NAVIGATOR')
        .map((binding) => binding.sourceKey),
    );
  });
  const treeRootTitle = computed(
    () =>
      formFields.value.get('parentId')?.treeRootTitle ??
      language.t('platform.screen.useModulePageSession.root-value', '根{value1}', {
        value1: recordLabel.value,
      }),
  );
  const pageEnhancement = computed(() =>
    resolveModulePageEnhancement(
      context.moduleAlias,
      activeListView.value?.viewCode,
      props.descriptor.menuId,
    ),
  );
  const singleRecordManagementPage = computed(
    () => flatManagementPage.value && pageEnhancement.value?.list?.singleRecord === true,
  );
  const singleRecordScopeEmpty = computed(() => {
    const snapshot = listQueryController.value?.snapshot();
    return singleRecordManagementPage.value && snapshot?.status === 'ready' && snapshot.total === 0;
  });
  const formContributions = computed(() => pageEnhancement.value?.form?.contributions ?? []);
  const formFieldPolicies = computed(() => pageEnhancement.value?.form?.fieldPolicies ?? []);
  let disposePageEnhancement: (() => void) | undefined;
  watch(
    pageEnhancement,
    (enhancement) => {
      disposePageEnhancement?.();
      disabledStandardActions.value = enhancement?.standardActions?.disabled ?? [];
      navigatorEntryPolicy.value = enhancement?.navigator ?? {};
      initializeNavigatorExtensionSelection(navigatorEntryPolicy.value.extension?.selection);
      const dispose = enhancement?.activate?.({ module: context });
      disposePageEnhancement = typeof dispose === 'function' ? dispose : undefined;
    },
    { immediate: true },
  );
  watch(
    () => currentUser?.value,
    () => initializeNavigatorExtensionSelection(navigatorEntryPolicy.value.extension?.selection),
    { immediate: true },
  );
  watch([navigatorExtensionSelection, pageContextBindings], () => void loadResolvedSelectionFormDefaults(), {
    immediate: true,
    deep: true,
  });
  const enhancementActionContributions = computed<ModulePageActionContribution[]>(
    () => pageEnhancement.value?.list?.actions ?? [],
  );
  const enhancementActions = computed<ModulePageActionContribution[]>(() =>
    enhancementActionContributions.value.map(({ state, authorization, ...action }) => {
      const stateContext = modulePageActionStateContext();
      const scopeRecordId = stateContext.scope?.record?.id;
      return {
        ...action,
        ...state?.(stateContext),
        ...(authorization === 'scope-record' && primaryNavigatorContext.value
          ? {
              authorizationContext: primaryNavigatorContext.value,
              authorizationRecordId: scopeRecordId == null ? undefined : String(scopeRecordId),
            }
          : {}),
      };
    }),
  );
  const enhancementColumns = computed<ModulePageColumnContribution[]>(
    () => pageEnhancement.value?.list?.columns ?? [],
  );
  const enhancementCellComponents = computed<RecordQueryListCellComponent[]>(() => [
    ...enhancementColumns.value.map((column) => ({ key: column.key, component: column.cell })),
    ...(pageEnhancement.value?.list?.cellComponents ?? []).map((cell) => ({
      key: cell.key,
      component: cell.cell,
    })),
  ]);
  const enhancementRowActions = computed<ModulePageRecordActionContribution[]>(
    () => pageEnhancement.value?.list?.rowActions ?? [],
  );
  function enhancementRowActionsFor(record: QueryListRecord) {
    return enhancementRowActions.value.map(({ state, ...action }) => ({
      ...action,
      ...state?.(record, modulePageActionStateContext()),
    }));
  }
  const enhancementBatchActions = computed<ModulePageBatchActionContribution[]>(
    () => pageEnhancement.value?.list?.batchActions ?? [],
  );
  const managedPageActions = computed(() => runtimePage.value?.managedActions === true);
  const placedPageActions = computed<RecordActionItem[]>(() => [
    ...(unresolvedRecordSave.value || recordSaveRecoveryError.value
      ? [
          {
            key: '__platform-check-save',
            title: t('platform.action.check-save', '核实保存结果'),
            loading: saving.value,
            disabled: saving.value,
          },
        ]
      : []),
    ...placedActionsAt('PAGE'),
  ]);
  const explorerRefreshAction = computed(() =>
    placedPageActions.value.find((action) => placedOperation(action.key) === 'REFRESH'),
  );
  const explorerCreateAction = computed(() =>
    placedPageActions.value.find((action) => placedOperation(action.key) === 'OPEN_CREATE'),
  );
  const explorerExtraActions = computed(() =>
    placedPageActions.value.filter(
      (action) => action !== explorerRefreshAction.value && action !== explorerCreateAction.value,
    ),
  );
  const availabilityOnlyDetailActions = computed(
    () => pageEnhancement.value?.detail?.availabilityOnlyActions,
  );
  watch(
    () => [availabilityOnlyDetailActions.value, editorMode.value, selectedRecord.value] as const,
    ([actions, mode, record]) => {
      if (!actions?.length || mode !== 'view' || record?.id == null) return;
      const recordId = String(record.id);
      context.invalidateRecordActions?.([recordId]);
      void context.recordActions(recordId).catch(() => undefined);
    },
  );
  const placedDetailActions = computed<RecordActionItem[]>(() => placedActionsAt('DETAIL'));
  const placedFormActions = computed<RecordActionItem[]>(() => placedActionsAt('FORM'));
  const statusSwitchAction = computed(() => {
    const operation = selectedRecord.value?.enabled === false ? 'ENABLE' : 'DISABLE';
    return placedDetailActions.value.find((action) => placedOperation(action.key) === operation);
  });
  const placedDetailButtons = computed(() =>
    managedPageActions.value && !enhancementDetailDrawer.value
      ? placedDetailActions.value.filter(
          (action) => !['ENABLE', 'DISABLE'].includes(placedOperation(action.key) ?? ''),
        )
      : placedDetailActions.value,
  );

  function placedActionsAt(anchor: 'PAGE' | 'DETAIL' | 'FORM') {
    const actions = resolvePlacedPageActions(
      runtimePage.value?.actions ?? [],
      anchor,
      (code) => context.runtimeAction(code),
      detailPageActions.value,
      editorMode.value,
      managedPageActions.value,
      selectedRecord.value ?? undefined,
      language,
    );
    if (anchor === 'DETAIL') {
      const recordId = selectedRecord.value?.id == null ? undefined : String(selectedRecord.value.id);
      const recordFingerprint =
        selectedRecord.value == null ? undefined : recordDraftFingerprint(selectedRecord.value);
      const availability = recordId ? context.recordActionsSnapshot(recordId)?.actions : undefined;
      return actions
        .filter(
          ({ actionCode }) =>
            !actionCode ||
            !availabilityOnlyDetailActions.value?.includes(actionCode) ||
            availability?.some((entry) => entry.actionCode === actionCode && entry.available === true),
        )
        .map((action) => {
          const placement = placedAction(action.key);
          if (!action.key || placement?.statusMode !== 'INPUT_VALIDATION') return action;
          return {
            ...action,
            loading: action.key === activeDetailActionKey.value,
            iconName: inputValidationStatus.isRecordValidated(action.key, recordId, recordFingerprint)
              ? ('check' as const)
              : ('reload' as const),
          };
        });
    }
    if (anchor !== 'FORM') return actions;
    const draft = editingRecord.value;
    const draftFingerprint = draft == null ? undefined : recordDraftFingerprint(draft);
    return actions.map((action) => {
      const placement = placedAction(action.key);
      if (!action.key || placement?.statusMode !== 'INPUT_VALIDATION') return action;
      return {
        ...action,
        iconName: inputValidationStatus.isDraftValidated(action.key, draftFingerprint)
          ? ('check' as const)
          : ('reload' as const),
      };
    });
  }
  const enhancementRowExpansion = computed(() => pageEnhancement.value?.list?.rowExpansion);
  const persistentListQueryControls = computed(() => runtimePage.value?.list?.persistentQueryControls ?? []);
  const listQuerySummaries = computed(() => runtimePage.value?.list?.querySummaries ?? []);
  const listRowExpansionEnabled = computed(
    () => descriptorRelationExpansionEnabled.value || enhancementRowExpansion.value !== undefined,
  );
  // A route or list selection can supply a record ID even when its detail fails to load.
  const detailViewUnavailable = computed(
    () => editorMode.value === 'view' && (detailLoading.value || detailLoadFailed.value),
  );
  const enhancementDetailActions = computed<ModulePageRecordActionContribution[]>(() => {
    if (detailViewUnavailable.value) return [];
    const record = selectedRecord.value;
    return (pageEnhancement.value?.detail?.actions ?? []).map(({ state, ...action }) => {
      const resolvedState = record ? state?.(record, modulePageActionStateContext()) : { visible: false };
      return {
        ...action,
        ...resolvedState,
        disabled: detailActionBusy.value || action.disabled === true || resolvedState?.disabled === true,
      };
    });
  });
  const enhancementDetailSections = computed<ModulePageDetailSection[]>(
    () => pageEnhancement.value?.detail?.sections ?? [],
  );
  const enhancementDetailControls = computed(() =>
    resolveModulePageActionControls({
      controls: pageEnhancement.value?.detail?.controls ?? [],
      record: selectedRecord.value,
      stateContext: modulePageActionStateContext(),
      sessionKey: formSessionKey.value,
      active:
        detailOpen.value &&
        editorMode.value === 'view' &&
        !detailLoading.value &&
        !detailLoadFailed.value &&
        listMode.value !== 'recycleBin' &&
        !flatManagementRecycleBin.active.value,
      busy: detailActionBusy.value || interactionEditing.value || interactionBusy.value,
      refresh: recordDataChanges.refresh,
    }),
  );
  const enhancementDetailDrawer = computed<ModulePageDetailDrawer | undefined>(
    () => pageEnhancement.value?.recordView?.drawer,
  );
  // Relation tables need room before their rows load. Keep the width stable across view/edit
  // and let the shared drawer clamp it to its workspace on smaller screens.
  const detailDrawerWidth = computed(() =>
    enhancementDetailDrawer.value
      ? (enhancementDetailDrawer.value.width ?? 'standard')
      : (pageEnhancement.value?.detail?.width ??
        (executableDetailRelations.value.some((relation) => relation.visible?.constant !== false)
          ? 'extraWide'
          : 'standard')),
  );
  const enhancementCardAssistant = computed(() => pageEnhancement.value?.card?.assistant);
  const cardAssistantContext = computed<ModulePageCardAssistantContext | undefined>(() => {
    if (!enhancementCardAssistant.value) return undefined;
    const record = editingRecord.value ?? selectedRecord.value;
    return {
      module: context,
      mode: editorMode.value,
      ...(record ? { record: createReadonlyRecordSnapshot(toRaw(record) as Record<string, unknown>) } : {}),
      navigatorRecords: Object.freeze(
        Object.fromEntries(
          Object.entries(selectedNavigatorRecords.value).map(([key, item]) => [
            key,
            item ? createReadonlyRecordSnapshot(toRaw(item) as Record<string, unknown>) : undefined,
          ]),
        ),
      ),
      loadedRecords: cardAssistantRecords.value.map((item) =>
        createReadonlyRecordSnapshot(toRaw(item) as Record<string, unknown>),
      ),
      formSessionKey: formSessionKey.value,
      saving: saving.value,
      loading: detailLoading.value,
      loadFailed: detailLoadFailed.value,
      registerWorkspaceDraft,
    };
  });
  function hasCardAssistantAt(boundary: 'inside' | 'outside', position: 'top' | 'bottom') {
    const placement = enhancementCardAssistant.value?.placement;
    return Boolean(
      cardAssistantContext.value && placement?.boundary === boundary && placement.position === position,
    );
  }
  const detailWorkspaceView = computed<ModulePageWorkspaceView | undefined>(() => {
    const type = runtimePage.value?.detail.workspaceView?.type;
    if (!type) return undefined;
    return pageEnhancement.value?.workspaceViews?.find((view) => view.type === type);
  });
  // A resource row or a scoped page selection cannot be restored from the host alias and ID alone.
  const recordLink = computed(() =>
    selectedRecord.value?.id != null &&
    editorMode.value === 'view' &&
    !detailLoading.value &&
    !detailLoadFailed.value &&
    !recycleBinDetailActive.value &&
    !treeResource.value &&
    !pageSelectionHeader.value &&
    !(tenantScopeRequired.value && currentUser?.value?.system) &&
    !props.descriptor.entryParamsJson &&
    !pageBootstrap.value?.entry.entryParamsJson
      ? modulePageNavigation?.recordLink?.(context.moduleAlias, String(selectedRecord.value.id))
      : undefined,
  );
  const detailWorkspaceAvailable = computed(() =>
    Boolean(
      modulePageNavigation &&
      detailWorkspaceView.value &&
      selectedRecord.value?.id != null &&
      editorMode.value === 'view' &&
      !detailLoading.value &&
      !detailLoadFailed.value &&
      !recycleBinDetailActive.value,
    ),
  );
  const listDetailCardPage = computed(
    () => runtimePage.value?.template === 'LIST_DETAIL_CARD' && !enhancementDetailDrawer.value,
  );
  const constrainedManagementPage = computed(
    () =>
      flatManagementPage.value || listDetailCardPage.value || treeManagementPage.value || treeModule.value,
  );
  const standardCrudRowActionKeys = computed<StandardCrudRowActionKey[]>(() =>
    enhancementDetailDrawer.value ? ['view'] : ['view', 'edit', 'delete'],
  );
  const pageBootstrapRequired = computed(() => !props.recordOnly && Boolean(props.descriptor.menuId));
  const pageReady = computed(
    () =>
      (!pageBootstrapRequired.value || pageBootstrap.value !== undefined) &&
      (!isListPage.value || runtimePageResolved.value),
  );
  const unsupportedPageModeText = computed(() =>
    language.t(
      'platform.screen.useModulePageSession.the-value-entry-is-not-supported-by-the-module-page',
      '{value1}入口暂未接入模块页面运行器',
      { value1: pageMode.value },
    ),
  );
  // Management templates own the workbench's available height. Their explorer
  // and detail panes scroll internally instead of leaving a content-sized panel
  // in the tab's document flow.
  const pageLayout = computed(() =>
    constrainedManagementPage.value || visibleNavigatorLevels.value.length > 0
      ? 'workspace'
      : props.descriptor.layout,
  );
  /**
   * Page enhancements may use the leading navigator as their business scope.
   * The selection itself remains the shared multi-level navigator state; do not
   * introduce a separate scope selection for actions or drawers.
   */
  const primaryNavigatorContext = computed<ModuleContext<QueryListRecord> | undefined>(() => {
    return navigatorEntryPolicy.value.hidden ? undefined : navigatorLevels.value[0]?.context;
  });
  const pageContextSourceValues = computed(() => ({
    NAVIGATOR: Object.fromEntries(
      navigatorLevels.value.flatMap((level) => {
        const id = selectedNavigatorRecords.value[level.descriptor.key]?.id;
        return id == null ? [] : [[level.descriptor.key, id]];
      }),
    ),
    SESSION: {
      userId: currentUser?.value?.userId,
      tenantId: tenantScopeId.value || currentUser?.value?.tenantId,
      organizationId: currentUser?.value?.organizationId,
    },
    RESOLVED_SELECTION: resolvedSelectionFormDefaults.value,
  }));
  const emptyNavigatorListScope = computed(() =>
    navigatorEntryPolicy.value.emptyListScope?.({
      currentUser: currentUser?.value,
      selectedNavigatorRecords: selectedNavigatorRecords.value,
    }),
  );
  const navigatorListQueryValues = computed<Record<string, unknown> | undefined>(() => {
    if (navigatorEntryPolicy.value.bypassListScope || emptyNavigatorListScope.value !== undefined) {
      return undefined;
    }
    // SESSION values are resolved by the server; never echo them in a list request.
    return resolvePageContextTargetValues(pageContextBindings.value, 'LIST_QUERY', {
      NAVIGATOR: pageContextSourceValues.value.NAVIGATOR,
    });
  });
  const navigatorListCriteriaKeys = computed(() =>
    navigatorEntryPolicy.value.bypassListScope || emptyNavigatorListScope.value !== undefined
      ? []
      : externalPageContextCriteriaKeys(pageContextBindings.value, 'LIST_QUERY'),
  );
  const requiredNavigatorListScopeKeys = computed(() =>
    navigatorEntryPolicy.value.bypassListScope || emptyNavigatorListScope.value !== undefined
      ? []
      : requiredNavigatorListScopeCriteriaKeys(pageContextBindings.value),
  );
  /**
   * Tree endpoints may require a navigator-provided scope. Do not issue an
   * unscoped request while asynchronous navigator selection is still settling.
   */
  const navigatorListScopeReady = computed(
    () =>
      tenantScopeReady.value &&
      requiredNavigatorListScopeKeys.value.every((key) => navigatorListQueryValues.value?.[key] != null),
  );
  const navigatorCreateDefaults = computed<Record<string, unknown>>(() => {
    const defaults =
      resolvePageContextTargetValues(
        pageContextBindings.value,
        'FORM_DEFAULT',
        pageContextSourceValues.value,
      ) ?? {};
    const resource = runtimePage.value?.treeResource;
    const scopeId = treeResourceScopeRecord.value?.id;
    const tenantDefault =
      tenantScopeRequired.value && tenantScopeId.value ? { tenantId: tenantScopeId.value } : {};
    return resource && scopeId != null
      ? { ...tenantDefault, ...defaults, [resource.scopeField]: scopeId }
      : { ...tenantDefault, ...defaults };
  });
  const pickerQueryValuesByField = computed<Record<string, Record<string, RouteQueryValue>>>(() => {
    const values: Record<string, Record<string, RouteQueryValue>> = {};
    const sourceValues = pageContextSourceValues.value as Record<string, Record<string, unknown>>;
    for (const binding of pageContextBindings.value) {
      if (binding.target !== 'PICKER_QUERY' || !binding.targetPickerFieldKey) continue;
      const value = sourceValues[binding.source]?.[binding.sourceKey];
      if (
        value == null ||
        (typeof value !== 'string' && typeof value !== 'number' && typeof value !== 'boolean')
      )
        continue;
      (values[binding.targetPickerFieldKey] ??= {})[binding.targetKey] = value;
    }
    return values;
  });
  const pickerQueryFieldNames = computed(
    () =>
      new Set(
        pageContextBindings.value
          .filter((binding) => binding.target === 'PICKER_QUERY' && binding.targetPickerFieldKey)
          .map((binding) => binding.targetPickerFieldKey!),
      ),
  );
  const showStatusSwitch = computed(
    () =>
      context.abilities.hasEnable() === true &&
      typeof selectedRecord.value?.enabled === 'boolean' &&
      (!managedPageActions.value || Boolean(statusSwitchAction.value)),
  );
  watch(
    () => [showStatusSwitch.value, selectedRecord.value?.id, selectedRecord.value?.version] as const,
    ([visible, id]) => {
      if (visible && id != null) {
        void context
          .recordActions(String(id))
          .catch((cause) =>
            presentPlatformError(cause, { source: 'module-status', phase: 'authorization', language }),
          );
      }
    },
  );
  const canToggleEnabled = computed(() => {
    const record = selectedRecord.value;
    if (
      !showStatusSwitch.value ||
      recycleBinDetailActive.value ||
      !record?.id ||
      editorMode.value !== 'view' ||
      detailLoading.value ||
      detailLoadFailed.value ||
      detailActionBusy.value
    ) {
      return false;
    }
    if (managedPageActions.value && (!statusSwitchAction.value || statusSwitchAction.value.disabled))
      return false;
    return (
      context
        .recordActionsSnapshot(String(record.id))
        ?.actions.find((action) => action.actionCode === (record.enabled ? 'disable' : 'enable'))
        ?.available === true
    );
  });
  const toggleEnabledDisabledReason = computed(() => {
    const record = selectedRecord.value;
    if (!record?.id || canToggleEnabled.value) return undefined;
    if (statusSwitchAction.value?.disabled) return statusSwitchAction.value.disabledReason;
    const actionCode = record.enabled === false ? 'enable' : 'disable';
    return (
      context.action(actionCode, String(record.id))?.reason ??
      language.t(
        'platform.screen.useModulePageSession.this-action-is-unavailable-for-the-current-record',
        '当前记录不允许执行此操作',
      )
    );
  });

  const flatManagementRecycleBin = useRecycleBinExplorerMode<QueryListRecord>({
    context,
    listReloadKey: flatManagementReloadKey,
    searchKeyword: flatManagementSearchKeyword,
    canChange: () => !detailActionBusy.value,
    resetSelection: resetFlatManagementSelection,
  });
  const flatManagementActions = computed<RecordActionItem[]>(() => {
    if (unresolvedRecordSave.value || recordSaveRecoveryError.value)
      return [
        {
          key: '__platform-check-save',
          title: t('platform.action.check-save', '核实保存结果'),
          loading: saving.value,
          disabled: saving.value,
        },
      ];
    if (flatManagementRecycleBin.active.value) return [];
    if (managedPageActions.value)
      return editorMode.value === 'view'
        ? []
        : [{ key: 'cancel', title: t('platform.action.cancel', '取消'), disabled: detailActionBusy.value }];
    if (editorMode.value !== 'view') {
      return [
        { key: 'cancel', title: t('platform.action.cancel', '取消'), disabled: detailActionBusy.value },
        {
          key: 'save',
          actionCode: editorMode.value === 'create' ? 'create' : 'update',
          title: mainFormPending.value
            ? t('platform.form.preparing', '正在准备表单…')
            : saving.value && activeDetailActionKey.value === 'save'
              ? t('platform.action.saving', '保存中')
              : t('platform.action.save', '保存'),
          loading: mainFormPending.value || (saving.value && activeDetailActionKey.value === 'save'),
          disabled:
            mainFormPending.value ||
            detailActionBusy.value ||
            (workspaceDraft.value != null && !workspaceDraft.value.ready()),
          primary: true,
        },
      ];
    }
    if (singleRecordManagementPage.value && !selectedRecord.value) {
      return [
        {
          key: 'create',
          actionCode: 'create',
          title: flatManagementContent.value?.createTitle ?? t('platform.action.create', '新建'),
          disabled: !singleRecordScopeEmpty.value || !recordCreationState().ready || detailActionBusy.value,
        },
      ];
    }
    return [
      {
        key: 'edit',
        actionCode: 'update',
        title: t('platform.action.edit', '编辑'),
        disabled:
          !selectedRecord.value ||
          detailActionBusy.value ||
          workflowInteraction.value.editing ||
          workflowInteraction.value.busy,
      },
      {
        key: 'delete',
        actionCode: 'delete',
        title: t('platform.action.delete', '删除'),
        disabled:
          !selectedRecord.value ||
          detailActionBusy.value ||
          workflowInteraction.value.editing ||
          workflowInteraction.value.busy,
        loading: activeDetailActionKey.value === 'delete',
        danger: true,
      },
    ];
  });
  /**
   * A detail contribution belongs to the standard record-view lifecycle.  Flat
   * management must not surface it while the platform is editing, creating, or
   * showing a retained record, even when the previous selected record remains
   * in memory.
   */
  function flatManagementAllowsDetailEnhancement() {
    return (
      editorMode.value === 'view' &&
      !flatManagementRecycleBin.active.value &&
      listMode.value !== 'recycleBin' &&
      selectedRecord.value != null
    );
  }
  const flatManagementEnhancementActions = computed<ModulePageRecordActionContribution[]>(() =>
    flatManagementAllowsDetailEnhancement() ? enhancementDetailActions.value : [],
  );
  const flatManagementDetailActions = computed<RecordActionItem[]>(() => {
    if (detailViewUnavailable.value) return recordSaveNeedsCheck.value ? flatManagementActions.value : [];
    return [
      ...flatManagementActions.value,
      ...flatManagementEnhancementActions.value,
      ...(flatManagementAllowsDetailEnhancement() ? enhancementDetailControls.value : []),
      ...detailPageActions.value,
      ...(flatManagementAllowsDetailEnhancement() ? placedDetailButtons.value : []),
      ...(!flatManagementRecycleBin.active.value && editorMode.value !== 'view'
        ? placedFormActions.value.map((action) => ({
            ...action,
            disabled:
              detailActionBusy.value || detailLoading.value || detailLoadFailed.value || action.disabled,
            loading: action.loading || action.key === activeDetailActionKey.value,
          }))
        : []),
    ];
  });
  const recycleBinDetailActive = computed(
    () => flatManagementRecycleBin.active.value || listMode.value === 'recycleBin',
  );
  const detailRelationsAvailable = computed(() => {
    const selectedId = selectedRecord.value?.id;
    const editingId = editingRecord.value?.id;
    return (
      detailOpen.value &&
      !recycleBinDetailActive.value &&
      !detailLoading.value &&
      !detailLoadFailed.value &&
      (editorMode.value === 'create' ||
        (editingId != null && selectedId != null && String(selectedId) === String(editingId)))
    );
  });
  const treeParentPickerConfigs = computed<Record<string, RecordFormFieldPickerConfig>>(() => {
    if (!persistentTreeDetail.value || !formFields.value.has('parentId')) {
      return {} as Record<string, RecordFormFieldPickerConfig>;
    }
    const hasPickerQueryScope = pickerQueryFieldNames.value.has('parentId');
    return {
      parentId: {
        context: treeResource.value
          ? context
          : hasPickerQueryScope
            ? createQueryScopedTreeModuleContext(context, {
                queryValues: () => pickerQueryValuesByField.value.parentId,
                treePath: `/${context.moduleAlias}/tree`,
              })
            : context,
        mode: 'tree',
        placeholder: language.t('platform.screen.useModulePageSession.leave-value-blank', '{value1}留空', {
          value1: treeRootTitle.value,
        }),
        allowClear: true,
        constraints: parentRecordConstraints(
          editingRecord.value?.id == null ? undefined : String(editingRecord.value.id),
        ),
      },
    };
  });
  const referencePickerConfigs = computed<Record<string, RecordFormFieldPickerConfig>>(() => {
    const configs: Record<string, RecordFormFieldPickerConfig> = { ...treeParentPickerConfigs.value };
    for (const field of formFields.value.values()) {
      const reference = field.reference;
      if (!reference) {
        continue;
      }
      const pickerFieldName = field.fieldRef.fieldName;
      if (configs[pickerFieldName]) {
        continue;
      }
      const pickerContext = createModuleContext<RecordPickerRecord>({
        http: rawContext.http,
        moduleAlias: reference.targetModuleAlias,
        runtimeAccess: 'REFERENCE',
      });
      const hasPickerQueryScope = pickerQueryFieldNames.value.has(pickerFieldName);
      const usesSourceReferenceResolver = reference.candidateDelivery === 'SOURCE_FIELD';
      const sourceReferencePickerConfig: Pick<
        RecordFormFieldPickerConfig,
        'provider' | 'reloadKey' | 'loadOptions' | 'loadTree' | 'resolveOptions' | 'scopedTree'
      > = {};
      if (usesSourceReferenceResolver) {
        Object.assign(
          sourceReferencePickerConfig,
          sourceReferencePickerConfigWithScopedTree({
            reference,
            providerScopeKey: 'main',
            sourceModuleAlias: context.moduleAlias,
            pickerFieldName,
            referenceResolver: () =>
              createReferenceResolveClient(context.http, context.moduleAlias, reference.resolvePath),
            formValues: () => ({ ...(editingRecord.value ?? {}) }),
            reloadRecord: () => editingRecord.value,
            source: () =>
              editorMode.value === 'create' || editingRecord.value?.id == null
                ? undefined
                : { recordId: String(editingRecord.value.id) },
          }),
        );
      }
      const targetReferencePicker = targetReferencePickerConfig(
        reference,
        referencePickerPresentationOf(field),
      );
      configs[pickerFieldName] = {
        context: hasPickerQueryScope
          ? createQueryScopedTreeModuleContext(pickerContext, {
              queryValues: () => pickerQueryValuesByField.value[pickerFieldName],
              treePath: `/${reference.targetModuleAlias}/tree`,
            })
          : pickerContext,
        mode: recordPickerModeOf(reference.pickerMode),
        allowClear: !field.required?.constant,
        ...sourceReferencePickerConfig,
        ...targetReferencePicker,
      };
    }
    return configs;
  });

  onMounted(async () => {
    if (props.recordOnly) {
      try {
        await loadRuntimeDescriptor();
        await openRecord({ id: props.recordOnly.recordId }, 'view');
      } catch (cause) {
        setPageBootstrapFailure(
          cause instanceof Error
            ? cause
            : () =>
                language.t(
                  'platform.screen.useModulePageSession.unable-to-load-the-page-runtime',
                  '页面运行时加载失败',
                ),
        );
      }
      if (!disposed) initialized();
      return;
    }
    void restoreDetailSurfaceMode();
    void restoreListPageSizePreference();
    await loadPageBootstrap();
    let resolvedTenantRequirement: boolean | undefined;
    try {
      await loadRuntimeForm(
        isListPage,
        () => Boolean(pageEnhancement.value?.recordView),
        () => {
          setPageBootstrapFailure(() =>
            language.t(
              'platform.screen.useModulePageSession.the-record-view-of-page-enhancement-value-supports-list-modules',
              '模块页面增强 {value1} 的业务查看呈现仅支持普通列表模块，不支持树模块',
              { value1: pageEnhancement.value?.id ?? 'unknown' },
            ),
          );
        },
      );
      resolvedTenantRequirement = rawContext.runtime.snapshot()?.tenantRequired === true;
    } catch (cause) {
      setPageBootstrapFailure(
        cause instanceof Error
          ? cause
          : () =>
              language.t(
                'platform.screen.useModulePageSession.unable-to-load-the-page-runtime',
                '页面运行时加载失败',
              ),
      );
    }
    if (disposed) return;
    if (resolvedTenantRequirement !== undefined)
      props.tenantController.setRequired(resolvedTenantRequirement);
    initialized();
    // The workspace is gated by page readiness, so its element is only present
    // after both descriptors have settled.
    await nextTick();
    if (disposed) return;
    if (isListPage.value && !pageBootstrapError.value) {
      unregisterListRefresh = modulePageListRefreshRegistry.register(context.moduleAlias, refreshList);
    }
  });

  onUnmounted(() => {
    recordOnlySession += 1;
  });

  async function restoreDetailSurfaceMode() {
    const revision = ++detailSurfacePreferenceRestoreRevision;
    try {
      const restored = await restoreDetailSurfacePreference(userPreferences, context.moduleAlias);
      if (revision === detailSurfacePreferenceRestoreRevision) {
        detailSurfacePreference.value = restored;
      }
    } catch {
      // The local preference already initialized the runner; presentation must not block on optional persistence.
    }
  }

  function useDrawerDetailSurface() {
    setDetailSurfacePreference('drawer');
  }

  function usePinnedDetailSurface() {
    setDetailSurfacePreference('pinned');
  }

  function setDetailSurfacePreference(preference: DetailSurfacePreference) {
    detailSurfacePreference.value = preference;
    detailSurfacePreferenceWrite = detailSurfacePreferenceWrite
      .catch(() => undefined)
      .then(() => saveDetailSurfacePreference(userPreferences, context.moduleAlias, preference));
    void detailSurfacePreferenceWrite.catch(() => undefined);
  }

  async function restoreListPageSizePreference() {
    const revision = ++listPageSizePreferenceRestoreRevision;
    try {
      const restored = await restoreListPageSize(userPreferences, context.moduleAlias, listPageSize.value);
      if (revision === listPageSizePreferenceRestoreRevision) {
        listPageSize.value = restored;
      }
    } catch {
      // The local value keeps pagination usable if optional account persistence is unavailable.
    }
  }

  function setListPageSize(pageSize: number) {
    // A user selection wins over an in-flight optional backend restoration.
    listPageSizePreferenceRestoreRevision += 1;
    const preference = normalizeListPageSize(pageSize, listPageSize.value);
    listPageSize.value = preference;
    listPageSizePreferenceWrite = listPageSizePreferenceWrite
      .catch(() => undefined)
      .then(() => saveListPageSize(userPreferences, context.moduleAlias, preference));
    void listPageSizePreferenceWrite.catch(() => undefined);
  }

  onUnmounted(() => {
    disposePageEnhancement?.();
    unregisterListRefresh?.();
    unregisterListRefresh = undefined;
  });

  function handleFlatManagementLoaded(records: QueryListRecord[]) {
    loadFlatManagementRecords(records, flatManagementRecycleBin.active.value);
    if (
      singleRecordManagementPage.value &&
      !selectedRecord.value &&
      editorMode.value === 'view' &&
      records.length === 1
    ) {
      void openRecordView(records[0]);
    }
  }

  function explorerRecordText(record: object, field: string | undefined): string | undefined {
    if (!field) return undefined;
    const value = (record as Record<string, unknown>)[field];
    return value == null || String(value).trim() === ''
      ? undefined
      : recordPresentationLabel(record, field, language);
  }
  function matchesPageQuickSearch(record: object, keyword: string): boolean {
    const fields = runtimePage.value?.quickSearchFields;
    if (fields == null)
      return `${mainTreeTitle(record)} ${mainTreeSecondary(record) ?? ''}`
        .toLowerCase()
        .includes(keyword.toLowerCase());
    return fields.some((field) =>
      (explorerRecordText(record, field) ?? '').toLowerCase().includes(keyword.toLowerCase()),
    );
  }
  function mainTreeTitle(record: object): string {
    return (
      explorerRecordText(record, runtimePage.value?.explorer?.titleField ?? 'title') ??
      language.t('platform.record.unnamed', '未命名记录')
    );
  }
  function mainTreeSecondary(record: object): string | undefined {
    return explorerRecordText(record, runtimePage.value?.explorer?.secondaryField);
  }

  function flatManagementItemOf(
    record: CrudRecordListBase,
    readings: Readonly<Record<string, string>> = {},
  ): RecordExplorerItemDescriptor {
    const secondaryField = flatManagementContent.value?.secondaryField;
    const secondaryValue = explorerRecordText(record, secondaryField);
    return {
      title:
        readings[runtimePage.value?.explorer?.titleField ?? 'title'] ??
        explorerRecordText(record, runtimePage.value?.explorer?.titleField) ??
        recordPresentationLabel(record, 'title', language) ??
        record.alias ??
        record.code ??
        record.id ??
        flatManagementContent.value?.fallbackTitle ??
        language.t('platform.record.unnamed', '未命名记录'),
      // The descriptor deliberately controls whether a compact explorer has a
      // subtitle. Do not fall back to the record ID: it turns an omitted
      // secondary field into accidental technical noise for business pages.
      secondary:
        readings[secondaryField ?? ''] ??
        (secondaryValue == null || String(secondaryValue).trim() === '' ? undefined : String(secondaryValue)),
      muted: record.enabled === false,
    };
  }

  function openFlatManagementRecord(record: QueryListRecord) {
    markAssistantUserInteraction();
    if (flatManagementRecycleBin.active.value) {
      void openRecycleBinRecord(record);
      return;
    }
    void openRecordView(record);
  }

  function handleFlatManagementAction(action: RecordActionItem) {
    if (detailViewUnavailable.value && action.key !== '__platform-check-save') return;
    if (action.key === 'create' && singleRecordScopeEmpty.value) {
      void createRootRecord();
      return;
    }
    if (action.key === '__platform-check-save') {
      void checkRecordSave();
      return;
    }
    markAssistantUserInteraction();
    if (placedFormActions.value.some((item) => item.key === action.key)) {
      handlePlacedFormAction(action);
      return;
    }
    if (placedDetailActions.value.some((item) => item.key === action.key)) {
      void runPlacedRecordAction(action);
      return;
    }
    const record = selectedRecord.value;
    const contribution = flatManagementEnhancementActions.value.find((item) => item.key === action.key);
    if (record && contribution) {
      void runDetailEnhancementAction(contribution, record);
      return;
    }
    if (detailPageActions.value.some((item) => item.key === action.key)) {
      handleConfiguredAction(action);
      return;
    }
    if (action.key === 'cancel') {
      closeTreeCardEditor();
      return;
    }
    if (action.key === 'save') {
      void saveRecord();
      return;
    }
    if (action.key === 'edit' && selectedRecord.value) {
      void editRecord(selectedRecord.value, 'restore-view');
      return;
    }
    if (action.key === 'delete' && selectedRecord.value) {
      void deleteRecord(selectedRecord.value);
    }
  }

  async function runDetailEnhancementAction(
    contribution: ModulePageRecordActionContribution,
    record: QueryListRecord,
  ) {
    if (detailActionBusy.value || contribution.disabled || contribution.visible === false) return;
    detailEnhancementRunning.value = true;
    try {
      const succeeded = await runEnhancementAction(contribution, {
        ...modulePageActionContext(record),
        record,
      });
      if (succeeded && props.recordOnly) await reportRecordOnlyRefresh(record);
    } finally {
      detailEnhancementRunning.value = false;
    }
  }

  async function reportRecordOnlyRefresh(record: QueryListRecord) {
    const recordId = record.id == null ? undefined : String(record.id);
    if (!props.recordOnly || !recordId) return;
    const refresh = await reloadDetailAfterMutation(recordId);
    if (refresh.failure) reportDetailRefreshFailure(refresh.failure, 'module-record-only');
  }

  async function selectListDetailRecord(record: QueryListRecord) {
    if (selectedRecord.value?.id !== record.id && !(await mayLeaveDetailSession())) return;
    if (selectedRecord.value?.id === record.id) return;
    assistantInteractionRevision.value += 1;
    selectListDetail(record, detailSurfaceUsesDrawer.value);
  }

  async function openListRecord(record: QueryListRecord) {
    if (selectedRecord.value?.id !== record.id && !(await mayLeaveDetailSession())) return;
    assistantInteractionRevision.value += 1;
    openListRecordSurface(record);
  }

  /**
   * A selection takes effect at every navigator level: it immediately constrains
   * the list and clears only selections that depend on it.
   */
  function selectNavigatorRecord(
    levelKey: string,
    record: { id?: string },
    source: 'user' | 'assistant' | 'entry' = 'user',
  ) {
    if (!navigatorLevels.value.some((level) => level.descriptor.key === levelKey)) return;
    if (source !== 'entry' && isLockedNavigator(levelKey)) return;
    const previous = selectedNavigatorRecords.value[levelKey];
    const clearing = previous?.id != null && String(previous.id) === String(record.id);
    if (clearing && navigatorEntryPolicy.value.retainSelectedRecord?.(levelKey)) return;
    if (clearing && source !== 'user') return;
    if (source === 'user') assistantInteractionRevision.value += 1;
    const next = { ...selectedNavigatorRecords.value };
    next[levelKey] = clearing ? undefined : (record as QueryListRecord);
    const descendantKeys = navigatorDescendantKeys(levelKey);
    for (const descendantKey of descendantKeys) {
      next[descendantKey] = undefined;
    }
    selectedNavigatorRecords.value = next;
    navigatorDismissedSelectionKeys.value = clearing
      ? [...new Set([...navigatorDismissedSelectionKeys.value, levelKey])]
      : navigatorDismissedSelectionKeys.value.filter((key) => key !== levelKey && !descendantKeys.has(key));
    clearSelectionForScopeChange();
  }

  function clearNavigatorRecord(levelKey: string) {
    if (isLockedNavigator(levelKey)) return;
    const selected = selectedNavigatorRecords.value[levelKey];
    if (!selected) return;
    assistantInteractionRevision.value += 1;
    navigatorDismissedSelectionKeys.value = [
      ...new Set([...navigatorDismissedSelectionKeys.value, levelKey]),
    ];
    const next = { ...selectedNavigatorRecords.value, [levelKey]: undefined };
    for (const descendantKey of navigatorDescendantKeys(levelKey)) {
      next[descendantKey] = undefined;
    }
    selectedNavigatorRecords.value = next;
    clearSelectionForScopeChange();
  }

  function deselectNavigatorRecord(levelKey: string) {
    if (navigatorEntryPolicy.value.retainSelectedRecord?.(levelKey)) return;
    clearNavigatorRecord(levelKey);
  }

  function handleNavigatorLoaded(
    level: NavigatorLevelRuntime,
    records: Array<{ id?: string }>,
    completeUnfilteredResult = false,
  ) {
    preloadNavigatorRecordActions(level, records);
    const key = level.descriptor.key;
    const single = completeUnfilteredResult && records.length === 1 && records[0]?.id != null;
    const alreadyMarkedSingle = navigatorSingleResultKeys.value.includes(key);
    // Explorer `loaded` events are also emitted after a parent layout update. Keep
    // the collection identity when cardinality has not changed; otherwise a
    // single-record child tree can be needlessly re-mounted and reloaded.
    if (single !== alreadyMarkedSingle) {
      navigatorSingleResultKeys.value = single
        ? [...navigatorSingleResultKeys.value, key]
        : navigatorSingleResultKeys.value.filter((candidate) => candidate !== key);
    }
    if (navigatorEntrySelectionPendingFor(level)) {
      resolveNavigatorEntryFromRecords(level, records, completeUnfilteredResult);
      return;
    }
    selectAutomaticNavigatorRecord(level, records, completeUnfilteredResult);
  }

  function resolveLockedNavigatorEntry(level: NavigatorLevelRuntime) {
    resolveNavigatorEntryFromRecords(level, []);
  }

  function resolveNavigatorEntryFromRecords(
    level: NavigatorLevelRuntime,
    records: Array<{ id?: string }>,
    completeUnfilteredResult = false,
  ) {
    const key = level.descriptor.key;
    const scopeIdentity = navigatorEntryScopeIdentity(key);
    void resolveNavigatorEntrySelection(level, records, navigatorExplorerQueryValues(key)).then(
      (resolution) => {
        // A source scope may change while the exact REFERENCE query is in flight.
        // Do not revive its old selection into the new context.
        if (
          !resolution ||
          !isCurrentNavigatorEntrySelection(level, resolution) ||
          scopeIdentity !== navigatorEntryScopeIdentity(key)
        )
          return;
        if (resolution.record && selectedNavigatorRecords.value[key]?.id == null) {
          selectNavigatorRecord(key, resolution.record, 'entry');
          return;
        }
        selectAutomaticNavigatorRecord(level, records, completeUnfilteredResult);
      },
    );
  }

  function selectAutomaticNavigatorRecord(
    level: NavigatorLevelRuntime,
    records: Array<{ id?: string }>,
    completeUnfilteredResult: boolean,
  ) {
    if (isLockedNavigator(level.descriptor.key)) return;
    if (navigatorEmptySelectionLabel(level.descriptor.key) != null) return;
    const key = level.descriptor.key;
    const single = completeUnfilteredResult && records.length === 1 && records[0]?.id != null;
    const selectsSingleResult =
      single &&
      level.descriptor.singleResultPolicy !== undefined &&
      level.descriptor.singleResultPolicy !== 'NONE';
    const selectsFirstRecord =
      records[0]?.id != null && level.descriptor.initialSelectionPolicy === 'FIRST_RECORD';
    if (
      (selectsSingleResult || selectsFirstRecord) &&
      selectedNavigatorRecords.value[key]?.id == null &&
      !navigatorDismissedSelectionKeys.value.includes(key)
    ) {
      selectNavigatorRecord(key, records[0], 'entry');
    }
  }

  function navigatorEntryScopeIdentity(levelKey: string): string {
    const values = navigatorExplorerQueryValues(levelKey);
    return JSON.stringify(
      Object.entries(values ?? {}).sort(([first], [second]) => first.localeCompare(second)),
    );
  }

  /** Applies an entry replacement only to the navigator source(s) it addresses. */
  function applyNavigatorEntrySelectionChange(
    change:
      | {
          previous?: { moduleAlias: string };
          current?: { moduleAlias: string };
        }
      | undefined,
  ) {
    if (!change) return;
    const aliases = new Set(
      [change.previous?.moduleAlias, change.current?.moduleAlias].filter(
        (alias): alias is string => alias != null,
      ),
    );
    const targetKeys = navigatorLevels.value
      .filter((level) => aliases.has(level.descriptor.sourceModuleAlias))
      .map((level) => level.descriptor.key);
    if (targetKeys.length === 0) return;

    const affectedKeys = new Set(targetKeys);
    targetKeys.forEach((key) =>
      navigatorDescendantKeys(key).forEach((descendant) => affectedKeys.add(descendant)),
    );
    const next = { ...selectedNavigatorRecords.value };
    const clearsSelection = [...affectedKeys].some((key) => next[key] !== undefined);
    affectedKeys.forEach((key) => {
      next[key] = undefined;
    });
    selectedNavigatorRecords.value = next;
    navigatorDismissedSelectionKeys.value = navigatorDismissedSelectionKeys.value.filter(
      (key) => !affectedKeys.has(key),
    );
    if (clearsSelection) clearSelectionForScopeChange();
    navigatorEntryReloadKeys.value = {
      ...navigatorEntryReloadKeys.value,
      ...Object.fromEntries(targetKeys.map((key) => [key, (navigatorEntryReloadKeys.value[key] ?? 0) + 1])),
    };
  }

  function navigatorReloadKey(levelKey: string): number {
    return scopeReloadKey.value + (navigatorEntryReloadKeys.value[levelKey] ?? 0);
  }

  function navigatorSorting(level: NavigatorLevelRuntime): boolean {
    return navigatorSortingKeys.value[level.descriptor.key] === true;
  }

  function navigatorSortState(level: NavigatorLevelRuntime): NavigatorSortViewState {
    const active = navigatorSorting(level);
    const disabledReason = scopeSearchKeyword.value.trim()
      ? language.t(
          'platform.screen.ModulePageHostRuntime.clear-the-search-to-reorder-records',
          '清空搜索后可调整排序',
        )
      : navigatorManagementScopeDisabledReason(level);
    return {
      ...level.sort,
      active: active && level.sort.enabled && disabledReason === undefined,
      enabled: level.sort.enabled && disabledReason === undefined,
      disabledReason,
    };
  }

  function toggleNavigatorSorting(level: NavigatorLevelRuntime) {
    const key = level.descriptor.key;
    navigatorSortingKeys.value = {
      ...navigatorSortingKeys.value,
      [key]: !navigatorSorting(level),
    };
  }

  function preloadNavigatorRecordActions(level: NavigatorLevelRuntime, records: Array<{ id?: string }>) {
    if (!navigatorManagementAvailable(level)) return;
    const recordIds = records.flatMap((record) => (record.id == null ? [] : [String(record.id)]));
    if (recordIds.length === 0) return;
    void level.context.recordActionsBatch?.(recordIds).catch(() => {
      // Inline actions remain safely disabled until a later refresh resolves availability.
    });
  }

  function navigatorDescendantKeys(levelKey: string): Set<string> {
    const descendants = new Set<string>();
    const pending = [levelKey];
    while (pending.length > 0) {
      const parent = pending.pop();
      const level = navigatorLevels.value.find((candidate) => candidate.descriptor.key === parent);
      for (const binding of pageContextBindings.value) {
        if (
          binding.source === 'NAVIGATOR' &&
          binding.sourceKey === level?.descriptor.key &&
          binding.target === 'NAVIGATOR_QUERY' &&
          binding.targetNavigatorLevelKey != null &&
          !descendants.has(binding.targetNavigatorLevelKey)
        ) {
          descendants.add(binding.targetNavigatorLevelKey);
          pending.push(binding.targetNavigatorLevelKey);
        }
      }
    }
    return descendants;
  }

  const navigatorExplorerQueryValueCache = new Map<string, Record<string, unknown> | undefined>();
  const navigatorExplorerQueryValuesByLevel = computed(() => {
    const activeLevelKeys = new Set<string>();
    const values = new Map<string, Record<string, unknown> | undefined>();
    for (const level of navigatorLevels.value) {
      const levelKey = level.descriptor.key;
      activeLevelKeys.add(levelKey);
      const resolved = resolvePageContextTargetValues(
        pageContextBindings.value,
        'NAVIGATOR_QUERY',
        pageContextSourceValues.value,
        levelKey,
      );
      const stable = reuseEquivalentQueryValues(navigatorExplorerQueryValueCache.get(levelKey), resolved);
      navigatorExplorerQueryValueCache.set(levelKey, stable);
      values.set(levelKey, stable);
    }
    for (const levelKey of navigatorExplorerQueryValueCache.keys()) {
      if (!activeLevelKeys.has(levelKey)) navigatorExplorerQueryValueCache.delete(levelKey);
    }
    return values;
  });

  function navigatorExplorerQueryValues(levelKey: string): Record<string, unknown> | undefined {
    return navigatorExplorerQueryValuesByLevel.value.get(levelKey);
  }

  /**
   * A manageable navigator is itself a scoped source. Its incoming navigator
   * query bindings must be settled before creation, just like the page list's
   * declared scope. This is intentionally descriptor-driven: no business page
   * needs to name its parent navigator or duplicate the readiness rule.
   */
  function navigatorManagementCriteriaKeys(levelKey: string): string[] {
    return externalPageContextCriteriaKeys(pageContextBindings.value, 'NAVIGATOR_QUERY', levelKey);
  }

  function navigatorManagementScopeReady(level: NavigatorLevelRuntime): boolean {
    if (!tenantScopeReady.value) return false;
    const criteriaKeys = navigatorManagementCriteriaKeys(level.descriptor.key);
    const values = navigatorExplorerQueryValues(level.descriptor.key);
    return criteriaKeys.every((key) => values?.[key] != null);
  }

  function navigatorManagementScopeDisabledReason(level: NavigatorLevelRuntime): string | undefined {
    if (!tenantScopeReady.value)
      return language.t(
        'platform.screen.useModulePageSession.select-a-business-tenant-first',
        '请先选择业务租户',
      );
    return navigatorManagementScopeReady(level)
      ? undefined
      : language.t(
          'platform.screen.useModulePageSession.select-the-upstream-scope-first',
          '请先完成上游范围选择',
        );
  }

  function navigatorManagementAvailable(level: NavigatorLevelRuntime) {
    return level.descriptor.management != null;
  }

  function navigatorInlineActions(
    level: NavigatorLevelRuntime,
    record: NavigatorRecord,
  ): RecordInlineAction[] {
    if (!navigatorManagementAvailable(level)) return [];
    const actions: RecordInlineAction[] = [];
    if (level.tree && level.context.can('create') === true) {
      const readiness = navigatorRecordCreationState(level);
      actions.push({
        key: 'create-child',
        title: language.t('platform.screen.ModuleRecordDetailActions.create-child', '新建子项'),
        iconName: 'plus',
        disabled: !readiness.ready,
        disabledReason: readiness.message,
      });
    }
    if (level.context.can('update') === true) {
      actions.push(
        navigatorRecordAction(
          level,
          record,
          'edit',
          'update',
          language.t('platform.screen.ManagedDetailRelationSurface.edit-value', '编辑{value1}', {
            value1: level.descriptor.title,
          }),
          'edit',
        ),
      );
    }
    if (level.context.can('delete') === true) {
      actions.push(
        navigatorRecordAction(
          level,
          record,
          'delete',
          'delete',
          language.t('platform.screen.ManagedDetailRelationSurface.delete-value', '删除{value1}', {
            value1: level.descriptor.title,
          }),
          'delete',
        ),
      );
    }
    return actions;
  }

  function navigatorRecordAction(
    level: NavigatorLevelRuntime,
    record: NavigatorRecord,
    key: string,
    actionCode: string,
    title: string,
    iconName: 'edit' | 'delete',
  ): RecordInlineAction {
    const recordId = record.id == null ? undefined : String(record.id);
    if (!recordId) {
      return {
        key,
        actionCode,
        title,
        iconName,
        danger: key === 'delete',
        disabled: true,
        disabledReason: language.t(
          'platform.screen.useModulePageSession.the-record-id-is-missing',
          '记录标识缺失',
        ),
      };
    }
    const decision = level.context
      .recordActionsSnapshot(recordId)
      ?.actions.find((candidate) => candidate.actionCode === actionCode);
    if (key === 'edit' && !recordEditInteractionReady())
      return {
        key,
        actionCode,
        title,
        iconName,
        disabled: true,
        disabledReason: language.t(
          'platform.screen.useModulePageSession.finish-the-current-editing-session-or-wait-for-the-operation',
          '请先处理当前编辑会话或等待操作完成',
        ),
      };
    if (!decision) {
      return {
        key,
        actionCode,
        title,
        iconName,
        danger: key === 'delete',
        disabled: true,
        disabledReason: language.t(
          'platform.screen.ModuleActionButton.checking-action-availability',
          '正在校验操作可用性',
        ),
      };
    }
    return {
      key,
      actionCode,
      title,
      iconName,
      danger: key === 'delete',
      disabled: !decision.available,
      disabledReason:
        decision.reason == null
          ? undefined
          : presentationLabel(decision.reason, decision.reasonText, language),
    };
  }

  function navigatorRecordCreationState(level: NavigatorLevelRuntime) {
    const readiness = recordCreationReadiness(
      {
        tenantReady: tenantScopeReady.value,
        pageReady: pageReady.value && level.context.runtime.snapshot() != null,
        permitted: navigatorManagementAvailable(level) && level.context.can('create') === true,
        editing: interactionEditing.value,
        busy: interactionBusy.value,
        scopeReady: navigatorManagementScopeReady(level),
      },
      language,
    );
    return readiness.reason === 'SCOPE_REQUIRED'
      ? { ...readiness, message: navigatorManagementScopeDisabledReason(level) }
      : readiness;
  }

  function createNavigatorRecord(
    level: NavigatorLevelRuntime,
    parentId?: string,
    source: 'user' | 'assistant' = 'user',
  ) {
    if (!navigatorRecordCreationState(level).ready) return;
    if (source === 'user') markAssistantUserInteraction();
    navigatorManagementSession += 1;
    navigatorManagementTogglingEnabled.value = false;
    navigatorManagementFormValid.value = true;
    navigatorManagementLevel.value = level;
    // Incoming navigator bindings constrain this source and must also establish
    // its ownership fields when creating a new source record (for example,
    // tenantId on a tenant-scoped category). Tree child creation adds parentId.
    const sessionFormDefaults = resolvePageContextTargetValues(
      pageContextBindings.value.filter(
        (binding) => binding.source === 'SESSION' && binding.target === 'FORM_DEFAULT',
      ),
      'FORM_DEFAULT',
      pageContextSourceValues.value,
    );
    const defaults = {
      ...(tenantScopeRequired.value && tenantScopeId.value ? { tenantId: tenantScopeId.value } : {}),
      ...(sessionFormDefaults ?? {}),
      ...(navigatorExplorerQueryValues(level.descriptor.key) ?? {}),
      ...(parentId ? { parentId } : {}),
    };
    navigatorManagementDetail.beginCreate(
      formCreateDefaults(
        formViewOf(
          level.context.runtime.snapshot()?.uiDescriptor,
          level.descriptor.management?.editorSurface,
        ),
        defaults,
      ),
    );
    const draft = navigatorManagementDetail.draft.value;
    if (draft) {
      const computeRules =
        formComputeRulesOf(
          level.context.runtime.snapshot()?.uiDescriptor,
          level.descriptor.management?.editorSurface,
        ) ?? [];
      navigatorManagementDetail.draft.value = new FormComputeCoordinator(computeRules).applyOnCreate(draft);
    }
  }

  const navigatorManagementEnabledVisible = computed(() => {
    const level = navigatorManagementLevel.value;
    const record = navigatorManagementDetail.draft.value;
    return Boolean(
      level &&
      navigatorManagementAvailable(level) &&
      record?.id != null &&
      navigatorManagementDetail.mode.value === 'edit' &&
      level.context.abilities.hasEnable() === true,
    );
  });

  function navigatorManagementEnabledActionAvailable(actionCode: 'enable' | 'disable'): boolean {
    const level = navigatorManagementLevel.value;
    const recordId = navigatorManagementDetail.draft.value?.id;
    if (!level || !navigatorManagementAvailable(level) || recordId == null) return false;
    const recordAction = level.context
      .recordActionsSnapshot(String(recordId))
      ?.actions.find((action) => action.actionCode === actionCode);
    return recordAction?.available === true;
  }

  const navigatorManagementEnabledDisabled = computed(() => {
    const record = navigatorManagementDetail.draft.value;
    if (
      !navigatorManagementEnabledVisible.value ||
      !record?.id ||
      typeof record.version !== 'number' ||
      navigatorManagementDetail.loading.value ||
      navigatorManagementDetail.loadFailed.value ||
      navigatorManagementDetail.saving.value ||
      navigatorManagementTogglingEnabled.value
    ) {
      return true;
    }
    return !navigatorManagementEnabledActionAvailable(record.enabled === false ? 'enable' : 'disable');
  });

  const navigatorManagementEnabledDisabledReason = computed(() => {
    const record = navigatorManagementDetail.draft.value;
    if (!record?.id || !navigatorManagementEnabledDisabled.value) return undefined;
    const actionCode = record.enabled === false ? 'enable' : 'disable';
    return navigatorManagementLevel.value?.context.action(actionCode, String(record.id))?.reason;
  });

  async function toggleNavigatorManagementEnabled(enabled: boolean) {
    const level = navigatorManagementLevel.value;
    const record = navigatorManagementDetail.draft.value;
    const id = record?.id == null ? undefined : String(record.id);
    const version = typeof record?.version === 'number' ? record.version : undefined;
    if (
      !level ||
      !navigatorManagementAvailable(level) ||
      !record ||
      !id ||
      version === undefined ||
      navigatorManagementEnabledDisabled.value
    )
      return;

    markAssistantUserInteraction();
    const session = navigatorManagementSession;
    const pendingDraft = { ...record };
    navigatorManagementTogglingEnabled.value = true;
    try {
      const result = enabled
        ? await level.context.crud.enable(id, { version })
        : await level.context.crud.disable(id, { version });
      level.context.invalidateRecordActions?.([id]);
      const refreshed = await level.context.crud.view(id);
      await level.context.recordActions(id).catch(() => undefined);
      if (session !== navigatorManagementSession || navigatorManagementLevel.value !== level) return;
      // Enabling is an independent, versioned mutation. Keep unsaved editor
      // fields intact while accepting the authoritative enabled/version values.
      navigatorManagementDetail.record.value = refreshed;
      navigatorManagementDetail.draft.value = {
        ...refreshed,
        ...pendingDraft,
        enabled: refreshed.enabled,
        version: refreshed.version,
      };
      navigatorManagementDetail.formSessionKey.value += 1;
      scopeReloadKey.value += 1;
      await presentModuleActionSuccess(
        result,
        enabled
          ? language.t('platform.screen.DynamicModuleWorkspaceDetailView.enabled', '已启用')
          : language.t('platform.workflow.disabled', '已停用'),
      );
    } catch (cause) {
      presentPlatformError(cause, { source: 'navigator-management', phase: 'action', language });
    } finally {
      if (session === navigatorManagementSession) navigatorManagementTogglingEnabled.value = false;
    }
  }

  function updateNavigatorManagementDraft(
    fieldName: string,
    value: import('@muyun/platform-components').RecordFormFieldValue,
  ) {
    updateNavigatorManagementDraftFields([{ fieldName, value }]);
  }

  function updateNavigatorManagementDraftFields(
    changes: Parameters<RecordFormDraftAccess['updateDraftFields']>[0],
    source: 'user' | 'assistant' = 'user',
    validate?: Parameters<RecordFormDraftAccess['updateDraftReference']>[4],
  ) {
    const draft = navigatorManagementDetail.draft.value;
    if (!draft || interactionBusy.value) {
      if (source === 'assistant')
        throw new Error(
          language.t(
            'platform.screen.useModulePageSession.the-navigation-form-is-not-ready-wait-or-reopen-the',
            '导航表单尚未就绪，请等待或重新打开编辑器',
          ),
        );
      return;
    }
    if (changes.length === 0) return;
    const level = navigatorManagementLevel.value;
    let next = draft;
    for (const { fieldName, value } of changes)
      next = applyReferenceDependencyClears(next, fieldName, value, navigatorManagementFormFields.value);
    const computed = new FormComputeCoordinator(
      formComputeRulesOf(
        level?.context.runtime.snapshot()?.uiDescriptor,
        level?.descriptor.management?.editorSurface,
      ),
    ).applyAfterChange(
      next,
      formComputeChangedFields(
        draft,
        next,
        changes.map(({ fieldName }) => fieldName),
      ),
    );
    validateStagedDraft(computed, validate);
    if (source === 'user') markAssistantUserInteraction();
    navigatorManagementDetail.draft.value = computed;
  }

  async function editNavigatorRecord(level: NavigatorLevelRuntime, record: NavigatorRecord) {
    const id = record.id == null ? undefined : String(record.id);
    if (
      !navigatorManagementAvailable(level) ||
      !id ||
      level.context.can('update') !== true ||
      !navigatorManagementScopeReady(level) ||
      !recordEditInteractionReady()
    )
      return;
    markAssistantUserInteraction();
    const session = ++navigatorManagementSession;
    navigatorManagementTogglingEnabled.value = false;
    navigatorManagementFormValid.value = true;
    navigatorManagementLevel.value = level;
    navigatorManagementDetail.beginLoad(record as QueryListRecord, 'edit');
    try {
      const loaded = await level.context.crud.view(id);
      await level.context.recordActions(id).catch(() => undefined);
      if (session === navigatorManagementSession && navigatorManagementLevel.value === level) {
        navigatorManagementDetail.resolveLoad(loaded);
      }
    } catch {
      if (session === navigatorManagementSession && navigatorManagementLevel.value === level) {
        navigatorManagementDetail.failLoad();
      }
    } finally {
      if (session === navigatorManagementSession && navigatorManagementLevel.value === level) {
        navigatorManagementDetail.finishLoad();
      }
    }
  }

  async function handleNavigatorInlineAction(
    level: NavigatorLevelRuntime,
    action: RecordInlineAction,
    record: NavigatorRecord,
  ) {
    if (!navigatorManagementAvailable(level)) return;
    if (action.key === 'create-child') {
      createNavigatorRecord(level, record.id == null ? undefined : String(record.id));
    } else if (action.key === 'edit') {
      await editNavigatorRecord(level, record);
    } else if (action.key === 'delete') {
      await deleteNavigatorRecord(level, record);
    }
  }

  async function saveNavigatorRecord() {
    const level = navigatorManagementLevel.value;
    const draft = navigatorManagementDetail.draft.value;
    if (!level || !navigatorManagementAvailable(level) || !draft || navigatorManagementDetail.saving.value)
      return;
    if (!navigatorManagementFormValid.value) {
      navigatorManagementFormValidationRequestKey.value += 1;
      return;
    }
    if (
      !passesFormValidation(
        draft,
        formValidationRulesOf(
          level.context.runtime.snapshot()?.uiDescriptor,
          level.descriptor.management?.editorSurface,
        ),
        true,
        formValidationRulesOf(
          displayModuleRuntime(level.context.runtime)?.uiDescriptor,
          level.descriptor.management?.editorSurface,
        ),
      )
    )
      return;
    const creating = navigatorManagementDetail.mode.value === 'create';
    if (level.context.can(creating ? 'create' : 'update') !== true) return;
    markAssistantUserInteraction();
    navigatorManagementDetail.saving.value = true;
    try {
      const record = recordMutationPayload(
        draft,
        navigatorManagementFormFields.value.values(),
        level.context.runtime.snapshot()?.capabilities,
      );
      const id = record.id == null ? undefined : String(record.id);
      const result =
        !creating && id
          ? await level.context.crud.update(id, record)
          : await level.context.crud.insert(record);
      const savedId = result.record.id == null ? undefined : String(result.record.id);
      let persistedRecord = result.record;
      let refreshFailure: unknown;
      if (savedId) {
        try {
          persistedRecord = await level.context.crud.view(savedId);
        } catch (cause) {
          refreshFailure = cause;
        }
      }
      if (savedId) {
        level.context.invalidateRecordActions?.([savedId]);
        void level.context.recordActions(savedId).catch(() => undefined);
      }
      navigatorManagementDetail.applySaved(persistedRecord);
      scopeReloadKey.value += 1;
      await presentModuleActionSuccess(
        result,
        language.t('platform.screen.DynamicModuleWorkspaceDetailView.saved-successfully', '保存成功'),
      );
      // This is an in-panel, single-record editing session. Once persistence succeeds,
      // returning to the navigator keeps the workspace focused and avoids stale drafts.
      closeNavigatorManagementEditor('background');
      if (refreshFailure) {
        presentPlatformError(refreshFailure, { source: 'navigator-management', phase: 'load', language });
      }
    } catch (cause) {
      presentPlatformError(cause, { source: 'navigator-management', phase: 'action', language });
    } finally {
      navigatorManagementDetail.saving.value = false;
    }
  }

  async function deleteNavigatorRecord(level: NavigatorLevelRuntime, record: NavigatorRecord) {
    const id = record.id == null ? undefined : String(record.id);
    const version = typeof record.version === 'number' ? record.version : undefined;
    if (
      !navigatorManagementAvailable(level) ||
      !id ||
      version === undefined ||
      level.context.can('delete') !== true
    )
      return;
    try {
      if (
        !(await confirmAction(
          {
            presentation: () => ({
              title: language.t('platform.screen.ManagedDetailRelationSurface.delete-value', '删除{value1}', {
                value1: level.descriptor.title,
              }),
              content: language.t(
                'platform.screen.useModulePageSession.delete-this-value',
                '确认删除该{value1}？',
                { value1: level.descriptor.title },
              ),
              okText: language.t('platform.action.delete', '删除'),
            }),
            title: language.t('platform.action.delete', '删除'),
            danger: true,
            requiredText: actionConfirmationRequiredText(
              level.context.runtime.snapshot()?.uiDescriptor,
              'delete',
              record,
            ),
          },
          language,
        ))
      )
        return;
      markAssistantUserInteraction();
      const result = await level.context.crud.delete(id, { version });
      level.context.invalidateRecordActions?.([id]);
      if (selectedNavigatorRecords.value[level.descriptor.key]?.id === id) {
        selectNavigatorRecord(level.descriptor.key, { id });
      }
      scopeReloadKey.value += 1;
      await presentModuleActionSuccess(
        result,
        language.t('platform.screen.DynamicModuleWorkspaceDetailView.deleted-successfully', '删除成功'),
      );
    } catch (cause) {
      presentPlatformError(cause, { source: 'navigator-management', phase: 'action', language });
    }
  }

  /** A scope selection immediately constrains the list; its former detail may no longer be in range. */
  function clearSelectionForScopeChange() {
    closeNavigatorManagementEditor('background');
    invalidatePendingRequests();
    detailLoading.value = false;
    detailLoadFailed.value = false;
    detailOpen.value = false;
    editorMode.value = 'view';
    selectedRecord.value = undefined;
    editingRecord.value = undefined;
    selectedTreeRecord.value = undefined;
  }

  function closeNavigatorManagementEditor(source: 'user' | 'background' = 'user') {
    if (source === 'user') markAssistantUserInteraction();
    navigatorManagementSession += 1;
    navigatorManagementTogglingEnabled.value = false;
    navigatorManagementFormValid.value = true;
    navigatorManagementDetail.close();
    navigatorManagementLevel.value = undefined;
  }

  function selectTreeRecord(record: unknown, source: 'user' | 'assistant' | 'background' = 'user') {
    const next = record as QueryListRecord;
    if (selectedTreeRecord.value?.id != null && String(selectedTreeRecord.value.id) === String(next.id))
      return;
    if (source === 'user') assistantInteractionRevision.value += 1;
    selectedTreeRecord.value = next;
    void openRecord(selectedTreeRecord.value, 'view');
  }

  function clearTreeRecordSelection() {
    if (saving.value) return;
    if (!selectedTreeRecord.value && !selectedRecord.value) return;
    assistantInteractionRevision.value += 1;
    invalidatePendingRequests();
    selectedTreeRecord.value = undefined;
    detail.close();
    selectedRecord.value = undefined;
    editingRecord.value = undefined;
  }

  function handleTreeSorted() {
    if (selectedTreeRecord.value && editorMode.value === 'view' && !saving.value) {
      void openRecord(selectedTreeRecord.value, 'view');
    }
  }

  function handleTreeLoaded(records: unknown[]) {
    setCardAssistantRecords(records as QueryListRecord[]);
    if (selectedTreeRecord.value || editorMode.value !== 'view') return;
    const firstRecord = records.at(0);
    if (firstRecord) selectTreeRecord(firstRecord, 'background');
  }

  const draftReferenceDisplay = createRecordReferenceDisplay(
    {
      language,
      get editingRecord() {
        return editingRecord.value;
      },
      get referencePickerConfigs() {
        return referencePickerConfigs.value;
      },
    },
    () => formSessionKey.value,
  );
  const referenceDisplay = (fieldName: string) => draftReferenceDisplay.current(fieldName);
  function updateReferenceDisplay(fieldName: string, candidates: readonly ReferencePickerCandidate[]) {
    if (editorMode.value !== 'view') draftReferenceDisplay.observe(fieldName, candidates);
  }

  function updateDraftField(
    fieldName: string,
    value: import('@muyun/platform-components').RecordFormFieldValue,
  ) {
    updateDraftFields([{ fieldName, value }], 'user');
  }

  function updateDraftFields(
    changes: Array<{
      fieldName: string;
      value: import('@muyun/platform-components').RecordFormFieldValue;
    }>,
    source: 'user' | 'assistant' = 'user',
    validate?: (record: import('@muyun/platform-components').RecordFormRecord) => void,
  ) {
    if (saving.value || unresolvedRecordSave.value || recordSaveRecoveryError.value) return;
    if (!editingRecord.value || changes.length === 0) return;
    const clearDisplayFields = new Set<string>();
    const rules = formComputeRulesOf(context.runtime.snapshot()?.uiDescriptor);
    let next = editingRecord.value;
    for (const { fieldName, value } of changes) {
      if (next[fieldName] !== value)
        referenceDependencyFields(fieldName, formFields.value).forEach((field) =>
          clearDisplayFields.add(field),
        );
      next = applyReferenceDependencyClears(next, fieldName, value, formFields.value);
    }
    const computed = applyFormComputeAfterChanges(
      next,
      formComputeChangedFields(
        editingRecord.value,
        next,
        changes.map(({ fieldName }) => fieldName),
      ),
      rules,
    );
    validateStagedDraft(computed, validate);
    if (source === 'user') assistantInteractionRevision.value += 1;
    draftReferenceDisplay.clear([...clearDisplayFields]);
    editingRecord.value = computed;
  }

  function updateDraftReference(
    fieldName: string,
    candidate: ReferencePickerCandidate,
    source: 'user' | 'assistant' = 'user',
    changes: Parameters<RecordFormDraftAccess['updateDraftFields']>[0] = [],
    validate?: Parameters<RecordFormDraftAccess['updateDraftReference']>[4],
  ) {
    if (saving.value || unresolvedRecordSave.value || recordSaveRecoveryError.value) return;
    updateDraftFields(referenceDraftChanges(fieldName, candidate, changes), source, validate);
    updateReferenceDisplay(fieldName, [candidate]);
  }

  /**
   * Rules are attached to the resolved FORM view, not to a page/template. This
   * keeps the same calculation semantics for main details and managed
   * navigators while local-edit action forms remain isolated until they publish
   * their own server-issued FORM descriptor.
   */
  function formComputeRulesOf(
    uiDescriptor: ResolvedModuleUiDescriptor | undefined,
    editorSurface?: string,
  ): readonly ResolvedFormComputeRuleDescriptor[] | undefined {
    const view = formViewOf(uiDescriptor, editorSurface);
    return view?.formComputeRules ?? [];
  }

  function formViewOf(
    uiDescriptor: ResolvedModuleUiDescriptor | undefined,
    editorSurface?: string,
  ): ResolvedViewDescriptor | undefined {
    if (editorSurface) {
      return uiDescriptor?.editorSurfaces?.find((surface) => surface.key === editorSurface)?.editor;
    }
    return uiDescriptor?.page?.detail.editor ?? uiDescriptor?.defaultEditor;
  }

  function formValidationRulesOf(
    uiDescriptor: ResolvedModuleUiDescriptor | undefined,
    editorSurface?: string,
  ): readonly ResolvedFormValidationRuleDescriptor[] | undefined {
    return formViewOf(uiDescriptor, editorSurface)?.formValidationRules ?? [];
  }

  function passesFormValidation(
    draft: RecordFormRecord,
    rules: readonly ResolvedFormValidationRuleDescriptor[] | undefined,
    presentFailure = true,
    displayRules: readonly ResolvedFormValidationRuleDescriptor[] | undefined = rules,
  ): boolean {
    const failure = new FormValidationCoordinator(rules).validate(draft, displayRules);
    if (!failure) return true;
    if (presentFailure)
      presentPlatformMessage(failure.message, {
        source: 'module-formula-validation',
        phase: 'validation',
        language,
      });
    return false;
  }

  function applyFormComputeAfterChanges(
    draft: RecordFormRecord,
    changedFields: readonly string[],
    rules: readonly ResolvedFormComputeRuleDescriptor[] | undefined,
  ): RecordFormRecord {
    // Computed child values are read-side facts, stripped from mutation inputs. Only use facts
    // whose input snapshot still matches this draft; they never flow back into the save payload.
    const evaluationDraft = {
      ...draft,
      ...Object.fromEntries(
        Object.entries(childDisplayFacts.value)
          .filter(([key, fact]) => JSON.stringify(draft[key]) === fact.snapshot)
          .map(([key, fact]) => [key, fact.rows]),
      ),
    };
    return new FormComputeCoordinator(rules).applyAfterChange(
      draft,
      changedFields,
      resolveChildAggregateRows(
        evaluationDraft,
        context.runtime.snapshot()?.uiDescriptor,
        incompleteAggregateChildRelations.value,
      ),
    );
  }

  async function createRecord(parentId?: string) {
    if (!recordCreationState().ready) return false;
    const revision = recordCreationContextRevision();
    await (resolvedSelectionFormDefaultsRequest ?? loadResolvedSelectionFormDefaults());
    if (
      !recordCreationState().ready ||
      revision !== recordCreationContextRevision() ||
      (parentId && String(selectedRecord.value?.id) !== parentId)
    )
      return false;
    const defaults = { ...navigatorCreateDefaults.value, ...(parentId ? { parentId } : {}) };
    const created = commitCreateRecord(defaults);
    if (created) assistantInteractionRevision.value += 1;
    return created;
  }

  function commitCreateRecord(defaults: QueryListRecord) {
    invalidatePendingRequests();
    // Only a tree's persistent detail card has a meaningful record to restore.
    // A list drawer creates an independent draft: cancelling it must close the
    // drawer rather than reopen the row that happened to be selected.
    detail.beginCreate(formCreateDefaults(formViewOf(context.runtime.snapshot()?.uiDescriptor), defaults), {
      cancelDestination: persistentTreeDetail.value ? 'restore-view' : 'close',
    });
    if (editingRecord.value) {
      editingRecord.value = new FormComputeCoordinator(
        formComputeRulesOf(context.runtime.snapshot()?.uiDescriptor),
      ).applyOnCreate(
        editingRecord.value,
        resolveChildAggregateRows(
          editingRecord.value,
          context.runtime.snapshot()?.uiDescriptor,
          incompleteAggregateChildRelations.value,
        ),
      );
    }
    return editorMode.value === 'create' && Boolean(editingRecord.value);
  }

  function createRootRecord() {
    return createRecord();
  }

  function recordCreationState() {
    return recordCreationReadiness(
      {
        tenantReady: tenantScopeReady.value,
        pageReady: pageReady.value,
        permitted: context.can('create') === true,
        editing: interactionEditing.value,
        busy: interactionBusy.value,
        scopeReady: treeResource.value ? mainTreeScopeReady.value : navigatorListScopeReady.value,
      },
      language,
    );
  }

  function recordCreationContextRevision() {
    return JSON.stringify({
      contextRevision: assistantContextRevision.value,
      tenantId: tenantScopeId.value,
      selection: navigatorExtensionSelection.value,
      navigators: navigatorLevels.value.map((level) => [
        level.descriptor.key,
        selectedNavigatorRecords.value[level.descriptor.key]?.id ?? null,
      ]),
      treeScopeId: treeResourceScopeRecord.value?.id ?? null,
    });
  }

  async function prepareAssistantCreate(options: { asChildOfSelectedRecord?: boolean } = {}) {
    const readiness = recordCreationState();
    if (!readiness.ready) throw new Error(readiness.message);
    const revision = recordCreationContextRevision();
    const parentId = options.asChildOfSelectedRecord
      ? selectedRecord.value?.id == null
        ? undefined
        : String(selectedRecord.value.id)
      : undefined;
    const childTargetCurrent = () =>
      !options.asChildOfSelectedRecord ||
      (persistentTreeDetail.value &&
        !managedPageActions.value &&
        parentId !== undefined &&
        String(selectedRecord.value?.id) === parentId);
    if (!childTargetCurrent()) throw new Error('Child record creation requires the selected tree record');
    await (resolvedSelectionFormDefaultsRequest ?? loadResolvedSelectionFormDefaults());
    const defaults = { ...navigatorCreateDefaults.value, ...(parentId ? { parentId } : {}) };
    return () => {
      if (
        !recordCreationState().ready ||
        revision !== recordCreationContextRevision() ||
        !childTargetCurrent() ||
        !commitCreateRecord(defaults)
      ) {
        throw new Error('Record creation is unavailable');
      }
      return assistantEditorState();
    };
  }

  function assistantNavigatorCreationTargets() {
    return visibleNavigatorLevels.value
      .filter((level) => navigatorRecordCreationState(level).ready)
      .map((level) => ({
        key: level.descriptor.key,
        title: level.descriptor.title,
        moduleAlias: level.context.moduleAlias,
      }));
  }

  async function prepareAssistantNavigatorCreate(levelKey: string) {
    const level = visibleNavigatorLevels.value.find((candidate) => candidate.descriptor.key === levelKey);
    if (!level || !navigatorRecordCreationState(level).ready)
      throw new Error(
        language.t(
          'platform.screen.useModulePageSession.creation-is-unavailable-in-this-navigator-or-an-unsaved-draft',
          '当前导航区不支持新建，或已有未保存草稿',
        ),
      );
    const revision = assistantNavigatorScopeRevision(levelKey);
    return () => {
      if (
        !visibleNavigatorLevels.value.includes(level) ||
        revision !== assistantNavigatorScopeRevision(levelKey) ||
        !navigatorRecordCreationState(level).ready
      )
        throw new Error(
          language.t(
            'platform.screen.useModulePageSession.the-navigation-scope-or-editing-state-has-changed-prepare-creation',
            '导航范围或编辑状态已变化，请重新准备新建',
          ),
        );
      createNavigatorRecord(level, undefined, 'assistant');
      return { scopeKey: levelKey, moduleAlias: level.context.moduleAlias, saved: false };
    };
  }

  const assistantNavigatorEditor = computed(() => {
    const level = navigatorManagementLevel.value;
    if (!level || !navigatorManagementDetail.open.value) return undefined;
    const form: RecordFormDraftAccess = {
      language,
      get editorMode() {
        return navigatorManagementDetail.mode.value;
      },
      get editingRecord() {
        return navigatorManagementDetail.draft.value;
      },
      get selectedRecord() {
        return navigatorManagementDetail.record.value;
      },
      get formFields() {
        // Enabled is rendered as a separate status action, outside this editor's form.
        const state = createModulePageFormState(
          navigatorManagementDetail.mode.value,
          navigatorManagementDetail.draft.value ?? {},
          navigatorManagementFormFields.value,
          navigatorManagementDetail.formSessionKey.value,
        );
        return new Map(
          [...navigatorManagementFormFields.value].filter(
            ([name]) =>
              name !== 'enabled' &&
              navigatorManagementFormFieldPolicies.value
                .find((policy) => policy.fieldName === name)
                ?.visible?.(state) !== false,
          ),
        );
      },
      get referencePickerConfigs() {
        return navigatorManagementPickerConfigs.value;
      },
      optionState: (fieldName) => optionFieldState(level.context, fieldName),
      contextRevision: () => String(assistantContextRevision.value),
      updateDraftFields: updateNavigatorManagementDraftFields,
      updateDraftReference(fieldName, candidate, source, changes, validate) {
        updateNavigatorManagementDraftFields(
          referenceDraftChanges(fieldName, candidate, changes),
          source,
          validate,
        );
      },
    };
    return {
      key: level.descriptor.key,
      moduleAlias: level.context.moduleAlias,
      loading: navigatorManagementDetail.loading.value,
      loadFailed: navigatorManagementDetail.loadFailed.value,
      busy:
        interactionBusy.value ||
        navigatorManagementDetail.loadFailed.value ||
        navigatorManagementDetail.mode.value === 'view' ||
        !navigatorManagementDetail.draft.value,
      title: level.descriptor.title,
      dirty: navigatorManagementDetail.isDirty.value,
      form,
    };
  });

  watch(
    [
      () => navigatorManagementLevel.value?.descriptor.key,
      navigatorManagementDetail.open,
      navigatorManagementDetail.mode,
      navigatorManagementDetail.loading,
      navigatorManagementDetail.loadFailed,
      navigatorManagementDetail.draft,
      navigatorManagementDetail.saving,
    ],
    () => {
      assistantContextRevision.value += 1;
    },
    { deep: true, flush: 'sync' },
  );

  /**
   * Exposes only the navigator scopes that the mounted page currently lets a user change.
   * The assistant must not derive this from raw navigator descriptors because visibility,
   * locked-entry policy and an active draft all belong to the page session.
   */
  function assistantNavigatorScopes() {
    if (interactionEditing.value || interactionBusy.value || sessionDirty.value) return [];
    return visibleNavigatorLevels.value.filter(
      (level) => !isLockedNavigator(level.descriptor.key) && navigatorManagementScopeReady(level),
    );
  }

  function assistantNavigatorScopeRevision(levelKey: string) {
    return JSON.stringify({
      tenantId: tenantScopeId.value,
      selections: navigatorLevels.value.map((level) => [
        level.descriptor.key,
        selectedNavigatorRecords.value[level.descriptor.key]?.id ?? null,
      ]),
      queryValues: navigatorExplorerQueryValues(levelKey) ?? null,
    });
  }

  function applyAssistantNavigatorSelection(
    levelKey: string,
    record: QueryListRecord,
    expectedRevision: string,
  ) {
    const level = assistantNavigatorScopes().find((candidate) => candidate.descriptor.key === levelKey);
    if (
      !level ||
      record.id == null ||
      assistantNavigatorScopeRevision(levelKey) !== expectedRevision ||
      String(selectedNavigatorRecords.value[levelKey]?.id ?? '') === String(record.id)
    ) {
      return false;
    }
    selectNavigatorRecord(levelKey, record, 'assistant');
    return String(selectedNavigatorRecords.value[levelKey]?.id ?? '') === String(record.id);
  }

  async function settleAssistantPageState(signal: AbortSignal) {
    throwIfAssistantSettlementAborted(signal);
    await nextTick();
    for (let attempt = 0; attempt < 10; attempt += 1) {
      throwIfAssistantSettlementAborted(signal);
      const contextRevision = assistantContextRevision.value;
      const relationRevision = relationDrafts.revision();
      const controller = listQueryController.value;
      const treeController = treeQueryController.value;
      // Initial navigator loads may select FIRST_RECORD and change the main query scope.
      // Settle those sources before treating the page as ready for an operation.
      for (const navigatorController of [...navigatorQueryControllers.values()]) {
        await navigatorController.settle(signal);
        await nextTick();
      }
      await controller?.settle(signal);
      await nextTick();
      await treeController?.settle(signal);
      await nextTick();
      await settlePendingRecord(signal);
      await nextTick();
      const navigator = navigatorManagementLevel.value;
      if (navigator && navigatorManagementDetail.open.value)
        await settleOptionFieldItems(
          navigator.context,
          [...navigatorManagementFormFields.value.keys()],
          signal,
        );
      else if (editorMode.value !== 'view')
        await settleOptionFieldItems(context, [...formFields.value.keys()], signal);
      await relationDrafts.settle();
      await nextTick();
      throwIfAssistantSettlementAborted(signal);
      if (
        controller !== listQueryController.value ||
        treeController !== treeQueryController.value ||
        contextRevision !== assistantContextRevision.value ||
        relationRevision !== relationDrafts.revision()
      )
        continue;
      const status = controller?.snapshot().status;
      if (
        !detailLoading.value &&
        (!navigatorListScopeReady.value || (status !== 'waiting' && status !== 'loading'))
      )
        return;
    }
    throw new Error('Assistant page state did not settle on a stable page session');
  }

  function throwIfAssistantSettlementAborted(signal: AbortSignal) {
    if (signal.aborted) throw new DOMException('Assistant invocation was cancelled', 'AbortError');
  }

  function createChildRecord() {
    const parentId = selectedRecord.value?.id == null ? undefined : String(selectedRecord.value.id);
    if (parentId) createRecord(parentId);
  }

  /** Ordinary editors consume server record decisions, including capability-owned mutation boundaries. */
  async function recordActionAvailable(recordId: string, actionCode: string): Promise<boolean> {
    if (!recordId || context.can(actionCode) !== true) return false;
    const session = recordOnlySession;
    const revision = assistantContextRevision.value;
    const interaction = assistantInteractionRevision.value;
    if (props.recordOnly) recordOnlyAuthorizing.value = true;
    try {
      const availability = await context.recordActions(recordId);
      return (
        revision === assistantContextRevision.value &&
        interaction === assistantInteractionRevision.value &&
        context.can(actionCode) === true &&
        (!props.recordOnly || (session === recordOnlySession && detailOpen.value)) &&
        availability.actions.some((action) => action.actionCode === actionCode && action.available)
      );
    } catch (cause) {
      if (revision === assistantContextRevision.value && session === recordOnlySession) {
        presentPlatformError(cause, { source: 'module-record-action', phase: 'authorization', language });
      }
      return false;
    } finally {
      if (props.recordOnly && session === recordOnlySession) recordOnlyAuthorizing.value = false;
    }
  }

  async function editRecord(record: QueryListRecord, cancelDestination: 'close' | 'restore-view' = 'close') {
    if (!recordEditReady() || context.can('update') !== true) return;
    if (!(await recordActionAvailable(String(record.id ?? ''), 'update')) || !recordEditReady()) return;
    if (selectedRecord.value?.id === record.id && detail.beginEdit({ cancelDestination })) {
      assistantInteractionRevision.value += 1;
      return;
    }
    await loadRecord(record, 'edit', { cancelDestination });
    if (editorMode.value === 'edit') assistantInteractionRevision.value += 1;
  }

  function recordEditInteractionReady() {
    return !interactionEditing.value && !interactionBusy.value && !sessionDirty.value;
  }

  function recordEditReady() {
    return pageReady.value && editorMode.value === 'view' && recordEditInteractionReady();
  }

  function assistantRecordOpenReady() {
    // Row edits may reload a new target; assistant proposals reuse current detail facts.
    return recordEditReady() && !detailLoading.value && !detailLoadFailed.value;
  }

  function prepareAssistantView(recordId: string) {
    // Dedicated record-view contributions own their presentation and authorization contract.
    if (pageEnhancement.value?.recordView) throw new Error('Standard record viewing is unavailable');
    return prepareAssistantRecord(recordId, 'view');
  }

  function prepareAssistantEdit(recordId: string) {
    return prepareAssistantRecord(recordId, 'edit');
  }

  async function prepareAssistantRecord(recordId: string, mode: 'view' | 'edit') {
    const actionCode = mode === 'view' ? 'view' : 'update';
    if (!assistantRecordOpenReady()) throw new Error('A form draft is already active');
    const revision = assistantContextRevision.value;
    const normalizedId = recordId.trim();
    const querySnapshot = listQueryController.value?.snapshot();
    if (querySnapshot?.mode === 'recycleBin') {
      throw new Error('Record editing is unavailable in recycle bin mode');
    }
    const visibleIds = new Set(assistantVisibleRecordIds(selectedRecord.value?.id, querySnapshot));
    if (!normalizedId || !visibleIds.has(normalizedId)) {
      throw new Error(`Record is not available on the current page: ${recordId}`);
    }
    const selected = selectedRecord.value;
    if (context.can(actionCode) !== true) throw new Error('Record action is unavailable');
    if (!(await assistantRecordActionAvailable(normalizedId, actionCode))) {
      throw new Error('Record action is unavailable');
    }
    const loaded =
      selected?.id != null && String(selected.id) === normalizedId
        ? selected
        : await context.crud.view(normalizedId);
    return () => {
      if (
        revision !== assistantContextRevision.value ||
        !assistantRecordOpenReady() ||
        context.can(actionCode) !== true ||
        (mode === 'view' && Boolean(pageEnhancement.value?.recordView)) ||
        !assistantVisibleRecordIds(selectedRecord.value?.id, listQueryController.value?.snapshot()).includes(
          normalizedId,
        )
      )
        throw new Error(
          language.t(
            'platform.screen.useModulePageSession.the-editing-state-or-scope-has-changed-prepare-the-action',
            '编辑状态或范围已变化，请重新准备操作',
          ),
        );
      commitLoadedRecord(loaded, mode, {
        cancelDestination: assistantEditCancelDestination(detailOpen.value, selected?.id, normalizedId),
      });
      return assistantEditorState();
    };
  }

  async function assistantRecordActionAvailable(recordId: string, actionCode: 'view' | 'update') {
    try {
      const availability = await context.recordActions(recordId);
      return hasAvailableRecordAction(availability, actionCode);
    } catch (cause) {
      presentPlatformError(cause, { source: 'module-assistant', phase: 'authorization', language });
      return false;
    }
  }

  function recordDetailReady() {
    return (
      pageReady.value &&
      detailOpen.value &&
      editorMode.value === 'view' &&
      selectedRecord.value?.id != null &&
      !detailLoading.value &&
      !detailLoadFailed.value &&
      !recycleBinDetailActive.value &&
      !pageEnhancement.value?.recordView
    );
  }

  function assistantEditorState() {
    return {
      editorMode: editorMode.value,
      recordId: editingRecord.value?.id == null ? undefined : String(editingRecord.value.id),
      editable: hasActiveRecordEditor(editorMode.value, editingRecord.value),
      dirty: detailDirty.value,
    };
  }

  async function prepareRecordSave(presentValidation = true, requestId?: string) {
    const draft = editingRecord.value;
    const extension = workspaceDraft.value;
    const mode = editorMode.value;
    const session = formSessionKey.value;
    const scope = recordSaveScope.value;
    if (!draft || mode === 'view' || (extension && !extension.ready())) return;
    if (
      incompleteAggregateChildRelations.value.size > 0 ||
      (editorMode.value === 'edit' &&
        executableDetailRelations.value.some(
          (relation) =>
            relation.embeddedField &&
            relation.editing?.saveMode === 'AGGREGATE_DRAFT' &&
            !Array.isArray(draft[relation.embeddedField]),
        ))
    )
      throw new OperationUsageError(
        language.t(
          'platform.screen.useModulePageSession.some-details-have-not-loaded-reopen-the-record-before-editing',
          '明细未完整加载，无法安全保存；请重新打开记录后再修改',
        ),
      );
    if (mainFormPending.value || !mainFormValid.value || !relationDraftValid.value) {
      if (presentValidation) formValidationRequestKey.value += 1;
      return;
    }
    if (
      !passesFormValidation(
        draft,
        formValidationRulesOf(context.runtime.snapshot()?.uiDescriptor),
        presentValidation,
        formValidationRulesOf(displayModuleRuntime(context.runtime)?.uiDescriptor),
      )
    )
      return;
    if (editorMode.value === 'create' ? context.can('create') !== true : context.can('update') !== true) {
      return;
    }
    const organization = createOrganization.value;
    const createOrganizationId = organization?.selected;
    if (organization && !createOrganizationId) {
      if (presentValidation)
        throw new OperationUsageError(language.t('platform.record.organization-select', '请选择归属机构'));
      return;
    }
    const payload = () =>
      recordMutationPayload(draft, formFields.value.values(), context.runtime.snapshot()?.capabilities);
    // Freeze the validation baseline before any asynchronous record-level authorization.
    const record = payload();
    const snapshot = JSON.stringify(record);
    if (props.recordOnly && editorMode.value === 'edit') {
      const recordId = draft.id == null ? undefined : String(draft.id);
      if (!recordId) return;
      if (!(await recordActionAvailable(recordId, 'update'))) return;
    }
    if (
      !canMutateModuleDetail({
        hasRecord: true,
        saving: detailActionBusy.value,
        loading: detailLoading.value,
        loadFailed: detailLoadFailed.value,
      })
    ) {
      return;
    }
    const isCurrent = () =>
      !disposed &&
      scope === recordSaveScope.value &&
      session === formSessionKey.value &&
      mode === editorMode.value &&
      extension === workspaceDraft.value &&
      draft === editingRecord.value &&
      organization === createOrganization.value &&
      createOrganizationId === createOrganization.value?.selected &&
      snapshot === JSON.stringify(payload());
    if (!isCurrent() || mainFormPending.value || !mainFormValid.value || !relationDraftValid.value) return;
    return {
      record,
      mode,
      extension,
      createOrganizationId,
      snapshot,
      isCurrent,
      requestId: reliableRecordSaveAvailable.value ? (requestId ?? createUuid()) : undefined,
    };
  }

  const reliableRecordSaveAvailable = computed(
    () => Boolean(rawContext.crud.saveReceipt) && !activeTreeResourceClient.value,
  );
  const recordSaveScope = computed(() =>
    JSON.stringify([
      currentUser?.value?.userId,
      currentUser?.value?.tenantId,
      tenantScopeId.value,
      context.moduleAlias,
      props.descriptor.menuId,
      props.recordOnly?.recordId,
      pageContextHeader.value,
      pageSelection.value,
      treeResource.value?.resource,
    ]),
  );
  const {
    state: createOrganization,
    select: selectOrganization,
    reload: reloadOrganizations,
  } = useCreateOrganization(
    context.http,
    context.moduleAlias,
    computed(() =>
      editorMode.value === 'create' &&
      context.runtime.snapshot()?.capabilities?.includes('ORGANIZATION_BOUND')
        ? JSON.stringify([recordSaveScope.value, formSessionKey.value])
        : undefined,
    ),
  );

  function recordSaveReference(
    requestId: string,
  ): Extract<OperationReceiptReference, { kind: 'record-save' }> {
    return {
      kind: 'record-save',
      moduleAlias: context.moduleAlias,
      requestId,
      ...(props.recordOnly ? { recordId: props.recordOnly.recordId } : {}),
      ...(tenantScopeId.value ? { tenantId: tenantScopeId.value } : {}),
      ...(props.descriptor.menuId ? { menuId: props.descriptor.menuId } : {}),
      ...(pageContextHeader.value ? { pageContext: JSON.parse(pageContextHeader.value) } : {}),
      ...(pageSelection.value ? { pageSelection: { ...pageSelection.value } } : {}),
    };
  }
  function recordSaveRecovery() {
    // A standalone host without identity context retains only in-memory protection.
    return currentUser?.value?.userId
      ? createRecordSaveRecovery(recordSaveScope.value, window.sessionStorage, language)
      : undefined;
  }
  watch(
    recordSaveScope,
    () => {
      unresolvedRecordSave.value = undefined;
      unresolvedRecordSaveIsCurrent = undefined;
      unresolvedRecordSaveRejected = false;
      recordSaveRecoveryFailure.value = undefined;
      try {
        unresolvedRecordSave.value = recordSaveRecovery()?.restore();
      } catch {
        recordSaveRecoveryFailure.value = 'restore';
      }
    },
    { immediate: true, flush: 'sync' },
  );
  const recordSaveNeedsCheck = computed(
    () => Boolean(unresolvedRecordSave.value) || Boolean(recordSaveRecoveryError.value),
  );
  function clearRecordSaveReference(requestId: string) {
    try {
      recordSaveRecovery()?.clear(requestId);
      if (unresolvedRecordSave.value?.requestId === requestId) {
        unresolvedRecordSave.value = undefined;
        unresolvedRecordSaveIsCurrent = undefined;
        unresolvedRecordSaveRejected = false;
      }
      recordSaveRecoveryFailure.value = undefined;
    } catch {
      recordSaveRecoveryFailure.value = 'clear';
    }
  }
  async function readSavedRecord(recordId: string, isCurrent: () => boolean) {
    if (!isCurrent()) return false;
    try {
      const persisted = await context.crud.view(recordId);
      if (!isCurrent()) return false;
      commitLoadedRecord(persisted, 'view');
      if (persistentTreeDetail.value) selectedTreeRecord.value = persisted;
      if (props.recordOnly) emit('record-only-change', { type: 'saved', record: persisted });
      relationDraftValid.value = true;
      return true;
    } catch (cause) {
      if (!isCurrent()) return false;
      // Submission input and a receipt are not a canonical display projection.
      detail.beginLoad({ id: recordId }, 'view');
      detail.failLoad();
      detail.finishLoad();
      if (persistentTreeDetail.value) selectedTreeRecord.value = { id: recordId };
      reportDetailRefreshFailure(cause, 'module-action');
      return false;
    }
  }
  function recordSavePresentation(recordId: string, viewRefreshed: boolean): OperationPresentation {
    return {
      title: language.t('platform.screen.DynamicModuleWorkspaceDetailView.saved-successfully', '保存成功'),
      lines: [
        language.t('platform.screen.useModulePageSession.value-saved', '{value1}已保存', {
          value1: modulePageTitle.value,
        }),
        ...(!viewRefreshed
          ? [
              language.t(
                'platform.screen.useModulePageSession.submission-is-confirmed-but-the-current-details-have-not-been',
                '提交已确认，当前详情尚未核实；请重新读取详情，不要重复保存。',
              ),
            ]
          : []),
      ],
      details: {
        title: language.t('platform.screen.useModulePageSession.save-details', '保存详情'),
        lines: [
          language.t('platform.screen.useModulePageSession.record-id-value', '记录标识：{value1}', {
            value1: recordId,
          }),
        ],
      },
    };
  }
  async function lookupRecordSave(requestId: string, scope: string) {
    if (saving.value)
      throw new OperationUsageError(
        language.t(
          'platform.screen.useModulePageSession.a-save-result-check-is-already-in-progress',
          '已有保存核实正在执行',
        ),
      );
    saving.value = true;
    try {
      if (disposed || scope !== recordSaveScope.value)
        throw new OperationUsageError(
          language.t(
            'platform.screen.useModulePageSession.the-save-scope-has-changed-return-to-the-original-scope',
            '保存范围已变化，请返回原范围核实',
          ),
        );
      if (unresolvedRecordSaveRejected && unresolvedRecordSave.value?.requestId === requestId) {
        clearRecordSaveReference(requestId);
        return {
          title: language.t('platform.screen.useModulePageSession.action-not-submitted', '操作未提交'),
          lines: [
            language.t(
              'platform.screen.useModulePageSession.the-previous-save-was-rejected-review-the-draft-before-saving',
              '原保存已被明确拒绝，可以重新审阅后保存。',
            ),
          ],
        };
      }
      const receipt = await context.crud.saveReceipt!(requestId);
      if (disposed || scope !== recordSaveScope.value)
        throw new OperationUsageError(
          language.t(
            'platform.screen.useModulePageSession.the-save-scope-has-changed-return-to-the-original-scope',
            '保存范围已变化，请返回原范围核实',
          ),
        );
      if (!receipt.committed || !receipt.recordId) return undefined;
      const targetIsCurrent =
        unresolvedRecordSave.value?.requestId === requestId ? unresolvedRecordSaveIsCurrent : undefined;
      clearRecordSaveReference(requestId);
      const viewRefreshed = targetIsCurrent
        ? await readSavedRecord(receipt.recordId, targetIsCurrent)
        : false;
      if (!props.recordOnly || !viewRefreshed) refreshList();
      return recordSavePresentation(receipt.recordId, viewRefreshed);
    } finally {
      saving.value = false;
    }
  }
  async function checkRecordSave() {
    if (saving.value) return;
    try {
      if (recordSaveRecoveryError.value && !unresolvedRecordSave.value) {
        unresolvedRecordSave.value = recordSaveRecovery()?.restore();
        recordSaveRecoveryFailure.value = undefined;
      }
      const reference = unresolvedRecordSave.value;
      if (!reference) return;
      const result = await lookupRecordSave(reference.requestId, recordSaveScope.value);
      presentPlatformMessage(
        result
          ? result.lines.join(language.t('platform.list.clause-separator', '；'))
          : language.t(
              'platform.screen.useModulePageSession.the-previous-save-result-is-still-unknown-check-again-later',
              '原保存结果仍未确定，请稍后再核实，不要重复提交',
            ),
        result ? { tone: 'success' } : {},
      );
    } catch (cause) {
      presentPlatformError(cause, { source: 'module-save-recovery', phase: 'action', language });
    }
  }

  async function saveRecord(actionKey = 'save') {
    recordSaveError.value = undefined;
    if (recordSaveNeedsCheck.value) return checkRecordSave();
    try {
      const prepared = await prepareRecordSave();
      if (prepared) await submitPreparedRecord(prepared, actionKey);
    } catch (cause) {
      if (!recordSaveError.value)
        presentPlatformError(cause, { source: 'module-action', phase: 'action', language });
    }
  }

  async function submitPreparedRecord(
    prepared: NonNullable<Awaited<ReturnType<typeof prepareRecordSave>>>,
    actionKey: string,
  ) {
    const { record, mode, extension, requestId } = prepared;
    if (!prepared.isCurrent() || (extension && !extension.ready()))
      throw new OperationRejectedError(
        language.t(
          'platform.screen.useModulePageSession.the-draft-has-changed-confirm-it-again',
          '草稿已变化，请重新确认',
        ),
      );
    if (detailActionBusy.value)
      throw new OperationRejectedError(
        language.t(
          'platform.screen.useModulePageSession.a-previous-save-is-unverified-check-its-result-first',
          '已有保存尚未核实，请先查询结果',
        ),
      );
    // Assistant confirmation and page save enter the same mutation path.
    recordSaveError.value = undefined;
    const scope = recordSaveScope.value;
    assistantInteractionRevision.value += 1;
    const interaction = assistantInteractionRevision.value;
    const isCurrent = () => interaction === assistantInteractionRevision.value && prepared.isCurrent();
    saving.value = true;
    activeDetailActionKey.value = actionKey;
    try {
      if (requestId) {
        const reference = recordSaveReference(requestId);
        try {
          recordSaveRecovery()?.save(reference);
        } catch {
          throw new OperationRejectedError(
            language.t(
              'platform.screen.useModulePageSession.the-save-query-reference-could-not-be-retained-nothing-was',
              '无法保留保存查询引用，本次未提交，请稍后重试',
            ),
          );
        }
        unresolvedRecordSave.value = reference;
        unresolvedRecordSaveIsCurrent = isCurrent;
        unresolvedRecordSaveRejected = false;
      }
      const id = record.id == null ? undefined : String(record.id);
      const result = await (
        extension
          ? extension.save({
              record,
              mode,
              recordDirty: detailDirty.value,
              requestId,
              createOrganizationId: prepared.createOrganizationId,
            })
          : mode === 'edit' && id
            ? context.crud.update(id, record, requestId ? { requestId } : undefined)
            : context.crud.insert(
                record,
                prepared.createOrganizationId
                  ? { requestId, createOrganizationId: prepared.createOrganizationId }
                  : requestId
                    ? { requestId }
                    : undefined,
              )
      ).catch((cause: unknown) => {
        if (isCurrent() && cause instanceof AppError && isRecordSaveRejection(cause)) {
          recordSaveError.value = cause;
        }
        if (
          requestId &&
          cause instanceof AppError &&
          [400, 401, 403, 404, 409, 422].includes(cause.status ?? 0)
        ) {
          if (scope === recordSaveScope.value) {
            unresolvedRecordSaveRejected = true;
            clearRecordSaveReference(requestId!);
          }
          throw new OperationRejectedError(cause.message, { cause });
        }
        throw cause;
      });
      // Commit is known before any display or notification request is attempted.
      if (scope !== recordSaveScope.value || disposed) return { result, viewRefreshed: false };
      const savedId = result.record.id == null ? undefined : String(result.record.id);
      if (!savedId)
        throw new Error(
          language.t(
            'platform.screen.useModulePageSession.the-save-response-has-no-record-id-check-the-previous',
            '保存响应缺少记录身份，请先核实原保存结果',
          ),
        );
      if (requestId) clearRecordSaveReference(requestId);
      const viewRefreshed = await readSavedRecord(savedId, isCurrent);
      if (savedId) {
        context.invalidateRecordActions?.([savedId]);
        inputValidationStatus.invalidateRecord(savedId);
        void context.recordActions(savedId).catch(() => undefined);
      }
      if (!props.recordOnly || !viewRefreshed) refreshList();
      await presentModuleActionSuccess(
        result,
        language.t('platform.screen.DynamicModuleWorkspaceDetailView.saved-successfully', '保存成功'),
      ).catch(() => undefined);
      return { result, viewRefreshed };
    } finally {
      activeDetailActionKey.value = undefined;
      saving.value = false;
    }
  }

  const recordSaveReviewAvailable = computed(
    () =>
      reliableRecordSaveAvailable.value &&
      context.runtime.snapshot()?.recordSaveReview === true &&
      !recordSaveNeedsCheck.value &&
      // A workspace extension owns an additional payload not captured by the standard review.
      !workspaceDraft.value,
  );

  function canReviewRecordDraft() {
    return (
      pageReady.value &&
      detailOpen.value &&
      (editorMode.value === 'create' || editorMode.value === 'edit') &&
      Boolean(editingRecord.value) &&
      !interactionBusy.value &&
      !detailLoading.value &&
      !detailLoadFailed.value &&
      !navigatorManagementDetail.open.value &&
      !localEditOpen.value &&
      !referenceRecordDetailInteraction.value.editing
    );
  }

  function recordDraftReviewFingerprint() {
    return JSON.stringify([
      currentUser?.value,
      tenantScopeId.value,
      pageContextHeader.value,
      navigatorExtensionSelection.value,
      formSessionKey.value,
      editorMode.value,
      editingRecord.value,
      selectedRecord.value,
      childDisplayFacts.value,
      [...incompleteAggregateChildRelations.value],
      runtimeUiDescriptor.value,
      mainFormValid.value,
      relationDraftValid.value,
      recordDraftValidityRevision.value,
    ]);
  }

  /** Whole-draft review is a read operation, independent of validation and submission. */
  async function reviewRecordDraft() {
    if (!canReviewRecordDraft())
      throw new OperationUsageError(
        language.t(
          'platform.screen.useModulePageSession.there-is-no-record-draft-to-review',
          '当前没有可审阅的记录草稿',
        ),
      );
    const fingerprint = recordDraftReviewFingerprint();
    const isCurrent = () => canReviewRecordDraft() && fingerprint === recordDraftReviewFingerprint();
    const mode = editorMode.value;
    const record = { ...editingRecord.value! };
    const fields = [...formFields.value.keys()]
      .map((fieldName) =>
        resolveRecordFormFieldState(fieldName, {
          fields: formFields.value,
          pickerConfigs: referencePickerConfigs.value,
          record,
          mode,
        }),
      )
      .filter(
        (field) =>
          field.visible && field.assistantPolicy !== 'HIDDEN' && field.fieldControl?.alias !== 'password',
      );
    const values = await Promise.all(
      fields.map(async (field) => ({
        field,
        // Optional name enrichment must not block reviewing or abandoning a local draft.
        value: await resolvedRecordFieldDisplay(
          field,
          record,
          field.hasOption && field.calculationTiming === 'IMMEDIATE' && !field.optionItems
            ? await loadOptionFieldItems(context, field.fieldName).catch(() => [])
            : field.optionItems,
          language,
        ).catch(() =>
          field.reference
            ? language.t(
                'platform.screen.ManagedDetailRelationInlineSurface.selected-name-unavailable',
                '已选择（名称暂不可用）',
              )
            : language.t('platform.screen.useModulePageSession.display-value-unavailable', '显示值暂不可用'),
        ),
        ...(mode === 'edit'
          ? {
              before: recordFieldDisplay(
                resolveRecordFormFieldState(field.fieldName, {
                  fields: formFields.value,
                  record: selectedRecord.value,
                  mode: 'view',
                }),
                selectedRecord.value ?? {},
                undefined,
                false,
                language,
              ),
            }
          : {}),
      })),
    );
    const relations = recordRelationProjection(
      runtimeUiDescriptor.value,
      executableDetailRelations.value,
      recordDisplayRecord.value,
      {
        language,
        baseline: selectedRecord.value,
        purpose: 'confirmation',
        includeDescribedValues: true,
        includeBaseline: mode === 'edit',
        relationOptions: recordRelationOptions.value,
      },
    );
    if (!isCurrent())
      throw new OperationUsageError(
        language.t(
          'platform.screen.useModulePageSession.the-draft-or-scope-has-changed-review-it-again',
          '草稿或范围已变化，请重新审阅',
        ),
      );
    return {
      mode,
      values,
      relations,
      complete: relations.every((relation) => relation.loaded),
      isCurrent,
      inputValid: !mainFormPending.value && mainFormValid.value && relationDraftValid.value,
      fieldLines: values.map(({ field, value, before }) =>
        language.t('platform.screen.useModulePageSession.value-valuevalue', '{value1}：{value2}{value3}', {
          value1: field.label,
          value2: value,
          value3:
            before !== undefined
              ? language.t(
                  'platform.screen.useModulePageSession.previous-saved-value-value',
                  '（原保存值：{value1}）',
                  { value1: before },
                )
              : '',
        }),
      ),
      relationLines: relations.flatMap((relation) => [
        relation.loaded
          ? language.t(
              'platform.screen.useModulePageSession.value-value-current-rows-value-removed-rows',
              '{value1}：当前 {value2} 行，移除 {value3} 行',
              { value1: relation.title, value2: relation.count, value3: relation.removedCount },
            )
          : language.t(
              'platform.screen.useModulePageSession.value-details-are-not-fully-loaded-and-cannot-be-checked',
              '{value1}：明细未完整加载，内容暂不能核对',
              { value1: relation.title },
            ),
        ...(relation.savedRows
          ? [
              relation.savedCount === null
                ? language.t(
                    'platform.screen.useModulePageSession.the-previous-saved-details-are-not-fully-loaded-and-cannot',
                    '原保存明细未完整加载，暂不能比较',
                  )
                : language.t(
                    'platform.screen.useModulePageSession.previous-saved-details-value-rows',
                    '原保存明细：{value1} 行',
                    { value1: relation.savedCount },
                  ),
              ...relation.savedRows.map((row) =>
                language.t(
                  'platform.screen.useModulePageSession.previous-saved-row-value-value',
                  '原保存第 {value1} 行：{value2}',
                  {
                    value1: row.row,
                    value2: row.values
                      .map((value) =>
                        language.t('platform.screen.useModulePageSession.value-value', '{value1}：{value2}', {
                          value1: value.label,
                          value2: value.value,
                        }),
                      )
                      .join(language.t('platform.list.clause-separator', '；')),
                  },
                ),
              ),
            ]
          : []),
        ...relation.rows.map((row) =>
          language.t('platform.screen.useModulePageSession.row-value-value', '第 {value1} 行：{value2}', {
            value1: row.row,
            value2: row.values
              .map((value) =>
                language.t('platform.screen.useModulePageSession.value-value', '{value1}：{value2}', {
                  value1: value.label,
                  value2: value.value,
                }),
              )
              .join(language.t('platform.list.clause-separator', '；')),
          }),
        ),
        ...relation.removedRows.map((row) =>
          language.t('platform.screen.useModulePageSession.removed-value', '移除：{value1}', {
            value1: row.values
              .map((value) =>
                language.t('platform.screen.useModulePageSession.value-value', '{value1}：{value2}', {
                  value1: value.label,
                  value2: value.value,
                }),
              )
              .join(language.t('platform.list.clause-separator', '；')),
          }),
        ),
      ]),
    };
  }

  /** Confirmation adapters submit this captured local command; it never writes business records. */
  async function prepareRecordDraftDiscard() {
    const review = await reviewRecordDraft();
    return {
      review,
      isCurrent: review.isCurrent,
      async execute() {
        if (!review.isCurrent())
          throw new OperationRejectedError(
            language.t(
              'platform.screen.useModulePageSession.the-draft-or-scope-has-changed-review-the-changes-to',
              '草稿或范围已变化，请重新审阅放弃内容',
            ),
          );
        const expectedInteraction = assistantInteractionRevision.value + 1;
        await cancelDetailEditing();
        await nextTick();
        const fingerprint = recordDraftReviewFingerprint();
        const detailReady = recordDetailReady();
        const settled = !detailOpen.value || detailReady;
        return {
          discarded: true,
          saved: false,
          detailReady,
          isCurrent: () =>
            settled &&
            expectedInteraction === assistantInteractionRevision.value &&
            fingerprint === recordDraftReviewFingerprint() &&
            editorMode.value === 'view' &&
            !interactionBusy.value &&
            !detailLoading.value &&
            !detailLoadFailed.value,
        };
      },
    };
  }

  async function prepareRecordSaveReview(): Promise<OperationProposal & { isSavedViewCurrent(): boolean }> {
    if (!recordSaveReviewAvailable.value)
      throw new Error(
        language.t(
          'platform.screen.useModulePageSession.this-form-does-not-support-saving-from-the-conversation',
          '当前表单不支持对话内保存',
        ),
      );
    const revision = assistantContextRevision.value;
    const identity = JSON.stringify([currentUser?.value, tenantScopeId.value]);
    const prepared = await prepareRecordSave(false);
    if (!prepared?.requestId || prepared.extension || revision !== assistantContextRevision.value)
      throw new Error(
        language.t(
          'platform.screen.useModulePageSession.complete-form-validation-before-preparing-the-save-again',
          '请完成表单校验后重新准备保存',
        ),
      );
    const review = await reviewRecordDraft();
    const relationFacts = review.relations.filter((relation) => relation.loaded);
    const relationLines = review.relationLines;
    const { mode, requestId } = prepared;
    const definition = JSON.stringify(context.runtime.snapshot()?.uiDescriptor);
    const saveScope = recordSaveScope.value;
    let savedContinuation: { interaction: number; recordId: string } | undefined;
    const isCurrent = () =>
      identity === JSON.stringify([currentUser?.value, tenantScopeId.value]) &&
      revision === assistantContextRevision.value &&
      definition === JSON.stringify(context.runtime.snapshot()?.uiDescriptor) &&
      recordSaveReviewAvailable.value &&
      review.isCurrent() &&
      !detailActionBusy.value &&
      prepared.isCurrent();
    const fieldLines = review.fieldLines;
    if (!isCurrent())
      throw new OperationRejectedError(
        language.t(
          'platform.screen.useModulePageSession.the-draft-has-changed-confirm-it-again',
          '草稿已变化，请重新确认',
        ),
      );
    return {
      receiptReference: recordSaveReference(requestId),
      presentation: {
        title: language.t('platform.screen.useModulePageSession.confirm-saving-value', '确认保存{value1}', {
          value1: modulePageTitle.value,
        }),
        ...(relationLines.length
          ? {
              details: {
                title: language.t(
                  'platform.screen.useModulePageSession.view-all-details-and-removed-rows',
                  '查看全部明细与移除内容',
                ),
                lines: relationLines,
              },
            }
          : {}),
        lines: [
          mode === 'create'
            ? language.t('platform.screen.useModulePageSession.create-one-record', '新增一条记录')
            : language.t(
                'platform.screen.useModulePageSession.save-changes-to-the-current-record',
                '保存当前记录的修改',
              ),
          ...relationFacts.map((relation) =>
            language.t(
              'platform.screen.useModulePageSession.value-save-value-rows-remove-value-rows',
              '{value1}：保存 {value2} 行，移除 {value3} 行',
              { value1: relation.title, value2: relation.count, value3: relation.removedCount },
            ),
          ),
          ...fieldLines,
        ],
      },
      expiresAt: Date.now() + 5 * 60_000,
      isCurrent,
      isSavedViewCurrent: () =>
        savedContinuation !== undefined &&
        identity === JSON.stringify([currentUser?.value, tenantScopeId.value]) &&
        savedContinuation.interaction === assistantInteractionRevision.value &&
        String(selectedRecord.value?.id ?? '') === savedContinuation.recordId &&
        editorMode.value === 'view' &&
        !detailActionBusy.value,
      async execute() {
        if (!isCurrent())
          throw new OperationRejectedError(
            language.t(
              'platform.screen.useModulePageSession.the-draft-has-changed-confirm-it-again',
              '草稿已变化，请重新确认',
            ),
          );
        const validated = await prepareRecordSave(true, requestId);
        if (!validated || validated.snapshot !== prepared.snapshot || !isCurrent())
          throw new OperationRejectedError(
            language.t(
              'platform.screen.useModulePageSession.the-save-conditions-have-changed-confirm-them-again',
              '保存条件已变化，请重新确认',
            ),
          );
        const expectedInteraction = assistantInteractionRevision.value + 1;
        const { result, viewRefreshed } = await submitPreparedRecord(validated, 'save');
        if (viewRefreshed && assistantInteractionRevision.value === expectedInteraction) {
          savedContinuation = { interaction: expectedInteraction, recordId: String(result.record.id) };
        }
        return recordSavePresentation(String(result.record.id), viewRefreshed);
      },
      async lookup() {
        return lookupRecordSave(requestId, saveScope);
      },
    };
  }

  async function deleteRecord(record: QueryListRecord, actionKey = 'delete') {
    const id = record.id == null ? undefined : String(record.id);
    const version = typeof record.version === 'number' ? record.version : undefined;
    if (
      !id ||
      version === undefined ||
      detailActionBusy.value ||
      workflowInteraction.value.editing ||
      workflowInteraction.value.busy
    )
      return;
    if (props.recordOnly) {
      if (!(await recordActionAvailable(id, 'delete'))) return;
    }
    deleting.value = true;
    try {
      if (
        !(await confirmAction(
          {
            presentation: () => ({
              title: language.t('platform.screen.ManagedDetailRelationSurface.delete-value', '删除{value1}', {
                value1: recordLabel.value,
              }),
              content: language.t(
                'platform.screen.DynamicModuleWorkspaceDetailView.delete-value',
                '确认删除「{value1}」？',
                { value1: recordTitle(record) ?? id },
              ),
              okText: language.t('platform.action.delete', '删除'),
            }),
            title: language.t('platform.action.delete', '删除'),
            danger: true,
            requiredText: actionConfirmationRequiredText(
              context.runtime.snapshot()?.uiDescriptor,
              'delete',
              record,
            ),
          },
          language,
        ))
      ) {
        return;
      }
      assistantInteractionRevision.value += 1;
      activeDetailActionKey.value = actionKey;
      const result = await context.crud.delete(id, { version });
      context.invalidateRecordActions?.([id]);
      if (selectedRecord.value?.id === id) {
        detail.clearDeleted();
        selectedTreeRecord.value = undefined;
      }
      if (props.recordOnly) emit('record-only-change', { type: 'deleted' });
      refreshList();
      await presentModuleActionSuccess(
        result,
        language.t('platform.screen.DynamicModuleWorkspaceDetailView.deleted-successfully', '删除成功'),
      );
    } catch (cause) {
      presentPlatformError(cause, { source: 'module-action', phase: 'action', language });
    } finally {
      activeDetailActionKey.value = undefined;
      deleting.value = false;
    }
  }

  async function toggleEnabled() {
    const record = selectedRecord.value;
    const id = record?.id == null ? undefined : String(record.id);
    const version = typeof record?.version === 'number' ? record.version : undefined;
    if (!record || !id || version === undefined || !canToggleEnabled.value) return;
    if (props.recordOnly) {
      const actionCode = record.enabled === false ? 'enable' : 'disable';
      if (!(await recordActionAvailable(id, actionCode))) return;
    }

    assistantInteractionRevision.value += 1;
    togglingEnabled.value = true;
    try {
      const enabling = record.enabled === false;
      const result = enabling
        ? await context.crud.enable(id, { version })
        : await context.crud.disable(id, { version });
      context.invalidateRecordActions?.([id]);
      const refresh = await reloadDetailAfterMutation(id);
      refreshList();
      await presentModuleActionSuccess(
        result,
        enabling
          ? language.t('platform.screen.DynamicModuleWorkspaceDetailView.enabled', '已启用')
          : language.t('platform.workflow.disabled', '已停用'),
      );
      if (refresh.failure) reportDetailRefreshFailure(refresh.failure, 'module-action');
    } catch (cause) {
      presentPlatformError(cause, { source: 'module-action', phase: 'action', language });
    } finally {
      togglingEnabled.value = false;
    }
  }

  function isRecordOnlyAccessLoss(cause: unknown) {
    return cause instanceof AppError && (cause.status === 403 || cause.status === 404);
  }

  async function reloadDetailAfterMutation(
    recordId: string,
  ): Promise<{ record?: QueryListRecord; failure?: unknown }> {
    const session = recordOnlySession;
    const mode = editorMode.value;
    const formSession = formSessionKey.value;
    const revision = ++recordRefreshRevision;
    const current = () =>
      !disposed &&
      detailOpen.value &&
      session === recordOnlySession &&
      revision === recordRefreshRevision &&
      String(selectedRecord.value?.id) === recordId &&
      editorMode.value === mode &&
      formSessionKey.value === formSession;
    try {
      const refreshed = await context.crud.view(recordId);
      if (props.recordOnly && !current()) return {};
      detail.resolveLoad(refreshed);
      if (props.recordOnly) emit('record-only-change', { type: 'saved', record: refreshed });
      return { record: refreshed };
    } catch (failure) {
      return props.recordOnly && !current() ? {} : { failure };
    }
  }

  function reportDetailRefreshFailure(cause: unknown, source: string) {
    if (props.recordOnly && isRecordOnlyAccessLoss(cause)) {
      detail.clearDeleted();
      emit('record-only-change', { type: 'unavailable' });
      return;
    }
    presentPlatformError(cause, { source, phase: 'load', language });
  }

  function presentModuleActionSuccess(result: unknown, fallbackMessage: string, source = 'module-action') {
    return presentActionSuccess(result, fallbackMessage, source);
  }

  function handleListAction(action: { key?: string }) {
    if (action.key === '__platform-check-save') {
      handlePlacedPageAction(action);
      return;
    }
    markAssistantUserInteraction();
    if (action.key === 'create') {
      createRecord();
      return;
    }
    const contribution = enhancementActionContributions.value.find((item) => item.key === action.key);
    if (contribution) {
      void runEnhancementAction(contribution, modulePageActionContext());
      return;
    }
    if (placedPageActions.value.some((item) => item.key === action.key)) handlePlacedPageAction(action);
  }

  function placedOperation(key: string | undefined) {
    return placedAction(key)?.operation;
  }

  function placedAction(key: string | undefined) {
    return runtimePage.value?.actions?.find(
      (entry) => `page-placement:${entry.anchor}:${entry.actionCode}` === key,
    );
  }

  function handlePlacedPageAction(action: { key?: string; actionCode?: string }) {
    if (saving.value || !placedPageActions.value.some((item) => item.key === action.key && !item.disabled))
      return;
    if (action.key === '__platform-check-save') {
      void checkRecordSave();
      return;
    }
    markAssistantUserInteraction();
    if (managedPageActions.value) {
      const operation = placedOperation(action.key);
      if (operation === 'OPEN_CREATE') createRecord();
      else if (operation === 'REFRESH') refreshList();
      else if (operation === 'INVOKE') void invokePlacedAction(action.key);
      return;
    }
    if (action.actionCode === 'create') {
      createRecord();
      return;
    }
    if (action.actionCode === 'query') refreshList();
  }

  function handleRowAction(action: { key?: string }, record: QueryListRecord) {
    markAssistantUserInteraction();
    if (action.key === 'view') {
      void openRecordView(record);
      return;
    }
    if (action.key === 'edit') {
      void editRecord(record);
      return;
    }
    if (action.key === 'delete') {
      void deleteRecord(record);
      return;
    }
    const contribution = enhancementRowActions.value.find((item) => item.key === action.key);
    if (contribution) {
      void runEnhancementAction(contribution, { ...modulePageActionContext(record), record });
    }
  }

  /** The sole dispatch point for standard view actions, double-clicks and list-detail selection. */
  async function openRecordView(record: QueryListRecord) {
    markAssistantUserInteraction();
    const viewActionCode = pageEnhancement.value?.recordView?.authorizationActionCode;
    const recordId = record.id == null ? undefined : String(record.id);
    if (viewActionCode && recordId) {
      try {
        const availability = await context.recordActions(recordId);
        if (
          !availability.actions.some((action) => action.actionCode === viewActionCode && action.available)
        ) {
          return;
        }
      } catch (cause) {
        presentPlatformError(cause, { source: 'module-page-view', phase: 'authorization', language });
        return;
      }
    }
    await openRecord(record, 'view');
  }

  const permissionsOpen = ref(false);
  async function permissionsChanged() {
    markAssistantUserInteraction();
    const record = selectedRecord.value;
    if (record?.id) {
      const recordId = String(record.id);
      // A permission mutation changes the record-scoped action contract even when the
      // current user still has VIEW. Refresh it eagerly so the detail and list do
      // not keep offering mutations granted by the previous assignment.
      context.invalidateRecordActions?.([recordId]);
      void context.recordActions(recordId).catch(() => undefined);
    }
    refreshList();
    if (!record?.id) return;
    await loadRecord(record, 'view', {}, false, (cause) => {
      if (
        cause instanceof AppError &&
        (cause.status === 403 ||
          cause.status === 404 ||
          cause.code === 'ACCESS_DENIED' ||
          cause.code === 'RESOURCE_NOT_FOUND')
      ) {
        clearSelectionForScopeChange();
      } else {
        presentPlatformError(cause, { source: 'record-permissions', phase: 'load', language });
      }
    });
  }

  function handleDetailAction(action: { key?: string }) {
    if (detailViewUnavailable.value || workflowInteraction.value.editing || workflowInteraction.value.busy)
      return;
    markAssistantUserInteraction();
    if (detailPageActions.value.some((item) => item.key === action.key)) {
      handleConfiguredAction(action);
      return;
    }
    const record = selectedRecord.value;
    const contribution = enhancementDetailActions.value.find((item) => item.key === action.key);
    if (record && contribution) {
      void runDetailEnhancementAction(contribution, record);
      return;
    }
    if (placedDetailActions.value.some((item) => item.key === action.key)) void runPlacedRecordAction(action);
  }

  async function runPlacedRecordAction(action: { key?: string; actionCode?: string }) {
    const record = selectedRecord.value;
    const recordId = record?.id == null ? undefined : String(record.id);
    const actionCode =
      managedPageActions.value && placedOperation(action.key) !== 'INVOKE'
        ? (
            {
              OPEN_EDIT: 'update',
              DELETE: 'delete',
              ENABLE: 'enable',
              DISABLE: 'disable',
              MANAGE_PERMISSIONS: 'managePermissions',
            } as Record<string, string>
          )[placedOperation(action.key) ?? '']
        : action.actionCode;
    if (
      !record ||
      !recordId ||
      !actionCode ||
      editorMode.value !== 'view' ||
      !placedDetailActions.value.some((item) => item.key === action.key && !item.disabled)
    )
      return;
    if (actionCode === 'managePermissions') {
      permissionsOpen.value = true;
      return;
    }
    if (actionCode === 'update') {
      void editRecord(record, 'restore-view');
      return;
    }
    if (actionCode === 'delete') {
      void deleteRecord(record, action.key);
      return;
    }
    if (actionCode === 'enable' || actionCode === 'disable') {
      if ((actionCode === 'enable') === (record.enabled === false)) await toggleEnabled();
      return;
    }
    if (placedOperation(action.key) === 'INVOKE') await invokePlacedAction(action.key, recordId);
    else {
      const configured = detailPageActions.value.find((item) => item.actionCode === actionCode);
      if (configured) handleConfiguredAction(configured);
    }
  }

  async function invokePlacedAction(key: string | undefined, recordId?: string) {
    if (detailActionBusy.value) return;
    assistantInteractionRevision.value += 1;
    saving.value = true;
    activeDetailActionKey.value = key;
    try {
      const placement = placedAction(key);
      const formContext = placement?.anchor === 'FORM';
      const draft = formContext && !recordId && editingRecord.value ? toRaw(editingRecord.value) : undefined;
      const draftFingerprint = draft == null ? undefined : recordDraftFingerprint(draft);
      const recordFingerprint =
        recordId && selectedRecord.value && String(selectedRecord.value.id) === recordId
          ? recordDraftFingerprint(selectedRecord.value)
          : undefined;
      const validationAttempt =
        key && placement?.statusMode === 'INPUT_VALIDATION'
          ? recordId && recordFingerprint
            ? inputValidationStatus.begin(key, { kind: 'record', recordId, fingerprint: recordFingerprint })
            : draftFingerprint
              ? inputValidationStatus.begin(key, { kind: 'draft', fingerprint: draftFingerprint })
              : undefined
          : undefined;
      const result = await invokePageAction(
        context.http,
        placement?.invocation,
        { recordId, record: draft },
        language,
      );
      let refreshFailure: unknown;
      if (recordId) {
        const refresh = await reloadDetailAfterMutation(recordId);
        refreshFailure = refresh.failure;
        if (validationAttempt?.target.kind === 'record' && refresh.record) {
          inputValidationStatus.succeed(validationAttempt, recordDraftFingerprint(refresh.record));
        }
      } else if (formContext && editingRecord.value) {
        // Form actions may either calculate fields or run a read-only draft diagnostic.
        // Only the former declares the record-patch protocol.
        if (hasFormActionRecordPatch(result)) {
          const { recordPatch } = formActionResult(result, language);
          editingRecord.value = { ...editingRecord.value, ...recordPatch };
        }
        if (validationAttempt?.target.kind === 'draft') {
          inputValidationStatus.succeed(validationAttempt);
        }
      }
      if (!formContext) refreshList();
      await presentModuleActionSuccess(
        result,
        language.t('platform.screen.useModulePageSession.action-completed', '操作成功'),
      );
      if (refreshFailure) reportDetailRefreshFailure(refreshFailure, 'module-page-action');
    } catch (cause) {
      presentPlatformError(cause, { source: 'module-page-action', phase: 'action', language });
    } finally {
      activeDetailActionKey.value = undefined;
      saving.value = false;
    }
  }

  function handlePlacedFormAction(action: { key?: string; actionCode?: string }) {
    if (
      detailActionBusy.value ||
      !placedFormActions.value.some((item) => item.key === action.key && !item.disabled)
    )
      return;
    markAssistantUserInteraction();
    const operation = placedOperation(action.key);
    const customFormInvoke =
      operation === 'INVOKE' && action.actionCode !== 'create' && action.actionCode !== 'update';
    if (
      managedPageActions.value &&
      !customFormInvoke &&
      operation !== (editorMode.value === 'create' ? 'SUBMIT_CREATE' : 'SUBMIT_UPDATE')
    )
      return;
    if (action.actionCode === 'create' || action.actionCode === 'update') {
      void saveRecord(action.key);
      return;
    }
    if (customFormInvoke && action.actionCode) {
      void invokePlacedAction(action.key);
      return;
    }
    void runPlacedRecordAction(action);
  }

  function handleBatchAction(
    action: { key?: string },
    records: QueryListRecord[],
    clearSelection: () => void,
  ) {
    const contribution = enhancementBatchActions.value.find((item) => item.key === action.key);
    if (contribution) {
      markAssistantUserInteraction();
      void runEnhancementAction(contribution, { ...modulePageActionContext(), records, clearSelection });
    }
  }

  /** Opens the declared detail workspace independently of the current card/drawer surface. */
  function openDetailWorkspaceView() {
    const view = detailWorkspaceView.value;
    const record = selectedRecord.value;
    const recordId = record?.id == null ? undefined : String(record.id);
    if (!view || !recordId || !detailWorkspaceAvailable.value || !modulePageNavigation) return;
    markAssistantUserInteraction();
    modulePageNavigation.openWorkspaceTab(view, { recordId }, recordTitle(record) ?? undefined);
  }

  function modulePageActionContext(record?: QueryListRecord): ModulePageActionContext {
    return {
      module: context,
      scope: modulePageActionStateContext().scope,
      refreshList,
      reload: reloadModulePage,
      openDrawer: (definition: ModulePageDrawer) => openEnhancementDrawer(definition, record),
      openWorkspaceTab: (view, input) => {
        if (!modulePageNavigation) {
          throw new Error(
            language.t(
              'platform.screen.DynamicModuleWorkspaceDetailView.a-module-page-work-view-requires-workbench-navigation',
              '模块页面工作视图需要 Workbench 导航承载',
            ),
          );
        }
        modulePageNavigation.openWorkspaceTab(view, input);
      },
      openPage: (descriptor) => {
        if (!modulePageNavigation) {
          throw new Error(
            language.t(
              'platform.screen.DynamicModuleWorkspaceDetailView.module-page-navigation-requires-workbench-navigation',
              '模块页面跳转需要 Workbench 导航承载',
            ),
          );
        }
        modulePageNavigation.openPage(descriptor);
      },
    };
  }

  function modulePageActionStateContext(): ModulePageActionStateContext {
    const actionContext = { module: context, currentUser: currentUser?.value };
    if (navigatorEntryPolicy.value.hidden) {
      return actionContext;
    }
    const primaryNavigator = navigatorLevels.value[0];
    return primaryNavigator
      ? {
          ...actionContext,
          scope: {
            moduleAlias: primaryNavigator.descriptor.sourceModuleAlias,
            record: selectedNavigatorRecords.value[primaryNavigator.descriptor.key],
          },
        }
      : actionContext;
  }

  function reloadModulePage() {
    refreshList();
    if (!persistentTreeDetail.value) {
      treeReloadKey.value += 1;
    }
  }

  /**
   * Public, state-preserving list refresh for business-owned triggers.
   * RecordQueryListPanel observes reloadKey and only re-runs loadRecords().
   */
  function setDataExchangeBusy(value: boolean) {
    saving.value = value;
  }

  function refreshList() {
    // Independent record surfaces have no list observer. Business-owned mutations
    // must refresh the target and notify their source through the same lifecycle.
    if (props.recordOnly) {
      const record = selectedRecord.value;
      if (record?.id != null && detailOpen.value) {
        pendingRecordOnlyRefresh.value = { recordId: String(record.id), session: recordOnlySession };
        flushRecordOnlyRefresh();
      }
      return;
    }
    if (workflowInteraction.value.editing || workflowInteraction.value.busy) return;
    if (persistentTreeDetail.value) {
      treeReloadKey.value += 1;
      return;
    }
    if (flatManagementPage.value) {
      flatManagementRecycleBin.refresh();
      return;
    }
    reloadKey.value += 1;
  }

  function flushRecordOnlyRefresh() {
    const pending = pendingRecordOnlyRefresh.value;
    if (!pending) return;
    const record = selectedRecord.value;
    if (
      disposed ||
      !detailOpen.value ||
      pending.session !== recordOnlySession ||
      !record ||
      String(record.id) !== pending.recordId
    ) {
      pendingRecordOnlyRefresh.value = undefined;
      return;
    }
    if (
      editorMode.value !== 'view' ||
      interactionEditing.value ||
      interactionBusy.value ||
      detailLoading.value
    )
      return;
    pendingRecordOnlyRefresh.value = undefined;
    void reportRecordOnlyRefresh(record);
  }

  /** Refreshes a source view after a target mutation without replaying an in-progress source form. */
  function handleReferenceRecordChange(mutation: ReferenceRecordDetailMutation) {
    if (!props.recordOnly) refreshList();
    const source = selectedRecord.value;
    if (!source?.id) return;
    if (editorMode.value === 'view') {
      void openRecord(source, 'view');
      return;
    }
    const draft = editingRecord.value;
    if (editorMode.value !== 'edit' || !draft) return;
    const projectedDraft = applyReferenceRecordProjection(draft, formFields.value, mutation);
    if (projectedDraft !== draft) editingRecord.value = projectedDraft;
  }

  function closeDetail() {
    if (detailActionBusy.value) return;
    assistantInteractionRevision.value += 1;
    invalidatePendingRequests();
    detail.close();
  }

  /**
   * Drawer gestures do not own a record draft.  They ask this session whether
   * it is safe to leave, so the same draft can later be guarded for card
   * selection and independent workbench tabs as well.
   */
  async function mayLeaveDetailSession() {
    if (workflowLeaveGuard && !(await workflowLeaveGuard())) return false;
    if (interactionBusy.value) return false;
    if (
      enhancementDrawerOpen.value &&
      enhancementDrawer.value?.beforeClose &&
      !(await enhancementDrawer.value.beforeClose())
    )
      return false;
    if (!(await referenceRecordDetailBrowser.confirmLeave())) return false;
    if (interactionBusy.value) return false;
    if (!detailDirty.value && !workspaceDraftDirty.value) return true;
    return confirmAction(
      {
        presentation: () => ({
          title: language.t('platform.screen.useModulePageSession.discard-unsaved-changes', '放弃未保存更改'),
          content: language.t(
            'platform.screen.useModulePageSession.this-record-has-unsaved-changes-that-will-be-lost-when',
            '当前记录存在未保存的更改，关闭后将丢失。是否继续？',
          ),
          okText: language.t('platform.screen.useModulePageSession.discard-changes', '放弃更改'),
        }),
        title: language.t('platform.screen.useModulePageSession.discard-unsaved-changes', '放弃未保存更改'),
        danger: true,
      },
      language,
    );
  }

  function confirmDetailDrawerClose() {
    return mayLeaveDetailSession();
  }

  function captureRecordDraft() {
    return props.recordOnly && editorMode.value === 'edit' ? editingRecord.value : undefined;
  }

  async function restoreRecordDraft(draft: QueryListRecord) {
    const record = selectedRecord.value;
    const id = props.recordOnly?.recordId;
    const canRestore = () =>
      Boolean(
        id &&
        record &&
        selectedRecord.value === record &&
        String(record.id) === id &&
        String(draft.id) === id &&
        detailOpen.value &&
        !detailLoadFailed.value &&
        !detailLoading.value &&
        !interactionBusy.value &&
        !detailDirty.value &&
        !disposed,
      );
    if (!id || !canRestore() || !(await recordActionAvailable(id, 'update')) || !canRestore()) return false;
    // Keep the source version so a concurrent update is rejected by the standard save path.
    detail.beginEdit({ cancelDestination: 'restore-view' });
    editingRecord.value = draft;
    markAssistantUserInteraction();
    return true;
  }

  /** The reference browser owns the record-only session and releases this Host on close. */
  function closeRecordOnlyDetail() {
    if (interactionBusy.value || recordOnlyClosePending.value) return;
    assistantInteractionRevision.value += 1;
    recordOnlyClosePending.value = true;
    detail.close();
  }

  function finishRecordOnlyDetailClose() {
    if (!props.recordOnly || !recordOnlyClosePending.value) return;
    recordOnlyClosePending.value = false;
    emit('record-only-close');
  }

  /** Returns to a detail only when the state machine retained that surface. */
  async function cancelDetailEditing() {
    if (detailActionBusy.value) return;
    assistantInteractionRevision.value += 1;
    invalidatePendingRequests();
    detail.cancelEdit();
    if (!detailOpen.value) return;
    const record = selectedRecord.value;
    if (record?.id != null) {
      await loadRecord(record, 'view');
    }
  }

  function canLeaveUnchangedEditor() {
    return (
      pageReady.value &&
      editorMode.value === 'edit' &&
      !sessionDirty.value &&
      !mainFormPending.value &&
      mainFormValid.value &&
      relationDraftValid.value &&
      !interactionBusy.value &&
      !navigatorManagementDetail.open.value &&
      !localEditOpen.value &&
      !referenceRecordDetailInteraction.value.editing &&
      !detailLoading.value &&
      !detailLoadFailed.value
    );
  }

  function leaveUnchangedEditor() {
    if (!canLeaveUnchangedEditor())
      throw new OperationUsageError(
        language.t(
          'platform.screen.useModulePageSession.the-editing-state-has-changed-review-the-current-draft-first',
          '编辑状态已变化，请先审阅当前草稿',
        ),
      );
    return cancelDetailEditing();
  }

  async function closeTreeCardEditor() {
    if (detailActionBusy.value) return;
    assistantInteractionRevision.value += 1;
    invalidatePendingRequests();
    // Tree management uses a persistent card rather than a drawer, but its
    // cancellation semantics are the same as every other detail surface.
    // In particular a create started from a selected tree node must return to
    // that node's loaded detail instead of leaving the card empty.
    detail.cancelEdit();
    const record = selectedRecord.value;
    if (record?.id != null) {
      await loadRecord(record, 'view');
      selectedTreeRecord.value = selectedRecord.value;
    }
  }

  function retryLoadDetail() {
    const record = selectedRecord.value;
    if (!record || editorMode.value === 'create') return;
    if (flatManagementRecycleBin.active.value || listMode.value === 'recycleBin') {
      markAssistantUserInteraction();
      void openRecycleBinRecord(record);
      return;
    }
    void openRecord(record, editorMode.value);
  }

  function handleWorkflowChanged() {
    assistantContextRevision.value += 1;
    const recordId = selectedRecord.value?.id;
    if (recordId != null) {
      void refreshWorkflowRecordActions(context, String(recordId)).catch((cause) =>
        presentPlatformError(cause, { source: 'module-workflow-change', phase: 'authorization', language }),
      );
    }
    refreshList();
    retryLoadDetail();
  }

  function recordTitle(record: QueryListRecord | undefined) {
    return moduleRecordTitle(record, context.runtime.snapshot()?.uiDescriptor?.recordLabelField, language);
  }

  return {
    language,
    props,
    captureRecordDraft,
    restoreRecordDraft,
    runtimePageResolved,
    runtimePage,
    pageBootstrapError,
    pageReady,
    isListPage,
    constrainedManagementPage,
    flatManagementPage,
    managedPageActions,
    flatManagementRecycleBin,
    flatManagementContent,
    singleRecordManagementPage,
    singleRecordScopeEmpty,
    title,
    flatManagementSearchKeyword,
    editorMode,
    detailTitle,
    navigatorExplorerCount,
    navigatorExtension,
    navigatorExtensionContext,
    navigatorLevelAt,
    navigatorEmptySelectionLabel,
    deselectNavigatorRecord,
    selectedNavigatorRecords,
    navigatorReloadKey,
    scopeSearchKeyword,
    navigatorExplorerQueryValues,
    context,
    navigatorManagementScopeReady,
    navigatorRecordCreationState,
    navigatorManagementScopeDisabledReason,
    navigatorPanelScopeContext,
    navigatorTreeParentPolicy,
    navigatorInlineActions,
    navigatorSortState,
    scopeReloadKey,
    createNavigatorRecord,
    handleNavigatorLoaded,
    selectNavigatorRecord,
    clearNavigatorRecord,
    handleNavigatorInlineAction,
    toggleNavigatorSorting,
    navigatorManagementLevel,
    navigatorManagementDetail,
    navigatorManagementTitle,
    navigatorManagementFormFields,
    navigatorManagementFormValidationRequestKey,
    navigatorManagementPickerConfigs,
    navigatorManagementFormContributions,
    navigatorManagementFormFieldPolicies,
    navigatorManagementEnabledVisible,
    navigatorManagementEnabledDisabled,
    navigatorManagementEnabledDisabledReason,
    navigatorManagementTogglingEnabled,
    closeNavigatorManagementEditor,
    saveNavigatorRecord,
    toggleNavigatorManagementEnabled,
    updateNavigatorManagementDraft,
    navigatorManagementFormValid,
    navigatorListScopeReady,
    selectedRecord,
    recordDisplayRecord,
    recordDetailReady,
    recordRelationOptions,
    flatManagementSorting,
    navigatorListQueryValues,
    flatManagementItemOf,
    matchesPageQuickSearch,
    handleFlatManagementLoaded,
    refreshList,
    openFlatManagementRecord,
    resetFlatManagementSelection,
    navigatorScopeUnavailableDescription,
    recordLink,
    detailWorkspaceAvailable,
    openDetailWorkspaceView,
    flatManagementDetailActions,
    handleFlatManagementAction,
    editingRecord,
    saving,
    detailActionBusy,
    activeDetailActionKey,
    detailDirty,
    sessionDirty,
    updateDraftField,
    updateDraftFields,
    updateDraftReference,
    referenceDisplay,
    updateReferenceDisplay,
    showStatusSwitch,
    canToggleEnabled,
    toggleEnabledDisabledReason,
    togglingEnabled,
    toggleEnabled,
    detailEmptyDescription,
    detailLoading,
    detailLoadFailed,
    rawContext,
    detailDisplayFields,
    formFields,
    formSessionKey,
    relationDrafts,
    optionState: (fieldName: string) => optionFieldState(context, fieldName),
    assistantContextRevision,
    assistantInteractionRevision,
    listQueryController,
    treeQueryController,
    bindListQueryController,
    setDataExchangeBusy,
    bindNavigatorQueryController,
    bindTreeQueryController,
    formValidationRequestKey,
    mainFormPending,
    recordSaveError,
    referencePickerConfigs,
    runtimeUiDescriptor,
    executableDetailRelations,
    detailRelationsAvailable,
    detailRelationReloadKey,
    showDetailSystemInfo,
    enhancementDetailSections,
    detailSectionContext,
    formContributions,
    formFieldPolicies,
    updateMainFormValidity,
    updateEmbeddedChildren,
    updateRelationDraftValidity,
    placedPageActions,
    handlePlacedPageAction,
    createRootRecord,
    recordCreationState,
    prepareAssistantCreate,
    prepareAssistantEdit,
    prepareAssistantView,
    assistantNavigatorScopes,
    assistantNavigatorCreationTargets,
    prepareAssistantNavigatorCreate,
    assistantNavigatorEditor,
    assistantNavigatorScopeRevision,
    applyAssistantNavigatorSelection,
    settleAssistantPageState,
    hasCardAssistantAt,
    enhancementCardAssistant,
    cardAssistantContext,
    listDetailCardPage,
    detailSurfaceUsesDrawer,
    visibleNavigatorLevels,
    listRowExpansionEnabled,
    modulePageTitle,
    modulePageSubtitle,
    expandedListRowKeys,
    reloadKey,
    listMode,
    standardCrudRowActionKeys,
    enhancementActions,
    enhancementColumns,
    enhancementCellComponents,
    enhancementRowActionsFor,
    pageEnhancement,
    enhancementBatchActions,
    listUiConfigId,
    listQueryTemplateId,
    listPageSize,
    persistentListQueryControls,
    listQuerySummaries,
    navigatorListCriteriaKeys,
    listSearchPlaceholder,
    listEmptyDescription,
    handleLoaded,
    handleListModeChange,
    setListPageSize,
    handleRecycleBinRestore,
    selectListDetailRecord,
    openListRecord,
    handleListAction,
    handleRowAction,
    updateListRowExpansion,
    handleBatchAction,
    listRelationExpansions,
    enhancementRowExpansion,
    listRowExpansionContext,
    useDrawerDetailSurface,
    recycleBinDetailActive,
    enhancementDetailActions,
    enhancementDetailControls,
    detailPageActions,
    placedDetailButtons,
    placedFormActions,
    cancelDetailEditing,
    canLeaveUnchangedEditor,
    leaveUnchangedEditor,
    saveRecord,
    checkRecordSave,
    recordSaveNeedsCheck,
    recordSaveRecoveryError,
    prepareRecordSaveReview,
    canReviewRecordDraft,
    reviewRecordDraft,
    prepareRecordDraftDiscard,
    createOrganization,
    selectOrganization,
    reloadOrganizations,
    recordSaveReviewAvailable,
    editRecord,
    deleteRecord,
    handleDetailAction,
    handlePlacedFormAction,
    treeManagementPage,
    treeModule,
    treePanelTitle,
    explorerRefreshAction,
    mainTreeScopeContext,
    recordFormScopeContext,
    treeSearchKeyword,
    treeReloadKey,
    explorerExtraActions,
    mainTreeScopeReady,
    mainTreeSorting,
    explorerCreateAction,
    treeRootTitle,
    selectedTreeRecord,
    mainTreeTitle,
    mainTreeSecondary,
    selectTreeRecord,
    clearTreeRecordSelection,
    handleTreeLoaded,
    handleTreeSorted,
    mainTreeScopeDescription,
    closeTreeCardEditor,
    createChildRecord,
    selectStandaloneListRecord,
    unsupportedPageModeText,
    workspaceElement,
    persistentTreeDetail,
    detailOpen,
    enhancementDetailDrawer,
    detailDrawerWidth,
    closeRecordOnlyDetail,
    closeDetail,
    confirmDetailDrawerClose,
    finishRecordOnlyDetailClose,
    retryLoadDetail,
    handleWorkflowChanged,
    recordViewContext,
    narrowDetailSurface,
    usePinnedDetailSurface,
    referenceRecordDetailBrowser,
    handleReferenceRecordChange,
    workflowInteraction,
    updateWorkflowInteraction,
    setWorkflowLeaveGuard,
    referenceRecordDetailInteraction,
    updateReferenceRecordDetailInteraction,
    permissionsOpen,
    permissionsChanged,
    enhancementDrawer,
    enhancementDrawerOpen,
    closeEnhancementDrawer,
    disposeEnhancementDrawer,
    localEditOpen,
    localEditBlock,
    localEditSaving,
    submitLocalEdit,
    dismissLocalEdit,
    localEditDraft,
    localEditFields,
    localEditFieldErrors,
    localEditErrorMessage,
    updateLocalEditFormValidity,
    pageLayout,
  };
}

export type ModulePageSessionView = ShallowUnwrapRef<ReturnType<typeof useModulePageSession>>;
