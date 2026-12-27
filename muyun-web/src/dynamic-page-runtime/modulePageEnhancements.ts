import type { Component } from 'vue';
import { modulePageEnhancementState } from './modulePageEnhancementState';
import type {
  CurrentUser,
  TextPresentation,
  PageDescriptor,
  PageLayoutMode,
  RouteQueryValue,
  WebPageResponse,
  WebQueryCondition,
  WebQueryRequest,
} from '@muyun/web-contracts';
import type { LanguageContext, ModuleContext } from '@muyun/web-core';
import type {
  DrawerWidth,
  RecordActionItem,
  RecordFormFieldState,
  RecordFormFieldValue,
  RecordQueryListColumn,
  QueryListRecord,
} from '@muyun/platform-components';
import type { DrawerTitleAction } from '@muyun/platform-components';
import { mergeRecordActions } from '@muyun/platform-components';

/**
 * Frontend-owned, constrained composition for a descriptor-driven module page.
 *
 * This deliberately lives in application source instead of the backend UI DSL:
 * the descriptor remains the source of data and platform facts, while a business
 * application may contribute small Vue capabilities at named platform regions.
 */
export interface ModulePageEnhancement {
  id: string;
  target: ModulePageEnhancementTarget;
  /**
   * Optional frontend-owned activation hook for a descriptor page. It may load
   * auxiliary, already-authorized platform facts used by the enhancement, but
   * never receives a backend component name or executable descriptor payload.
   */
  activate?(context: ModulePageEnhancementActivationContext): void | (() => void);
  list?: ModuleListEnhancement;
  /**
   * Business record actions shown by default in both the list-row "more"
   * menu and the standard detail drawer operation area. Use the surface-local
   * `list.rowActions` or `detail.actions` only when an action is intentionally
   * limited to one presentation.
   */
  recordActions?: ModulePageRecordActionContribution[];
  detail?: ModuleDetailEnhancement;
  /**
   * Frontend-owned editor content mounted at a typed standard-form boundary.
   * The backend descriptor never selects a component or supplies executable UI.
   */
  form?: ModulePageFormEnhancement;
  /** Frontend-owned assistant persistently mounted in the standard record card. */
  card?: ModuleCardEnhancement;
  /**
   * The presentation selected when a user invokes the standard record-view intent.
   *
   * Both the platform "查看" action and a list double-click enter the same record
   * view flow. Applications may replace only the drawer body, while the runtime
   * retains that flow's action checks, shell and lifecycle.
   */
  recordView?: ModulePageRecordView;
  /** Restricts standard runner actions for one business-owned entry without replacing the runner. */
  standardActions?: ModulePageStandardActionsEnhancement;
  /** Entry-owned adjustments to descriptor-provided navigator presentation and list readiness. */
  navigator?: ModulePageNavigatorEnhancement;
  workspaceViews?: ModulePageWorkspaceView<ModulePageWorkspaceViewInput>[];
}

export interface ModulePageStandardActionsEnhancement {
  disabled?: readonly string[];
}

export interface ModulePageNavigatorEnhancement {
  /** Presentation only; does not alter descriptor bindings or navigator identity. */
  title?(context: { levelKey: string; language: LanguageContext }): string | undefined;
  /** Require an explicit range change instead of toggling a selected record off. */
  retainSelectedRecord?(levelKey: string): boolean;
  /** Presentation for an explicit, selectable unfiltered/default range; no synthetic record is submitted. */
  emptySelectionLabel?(
    context: ModulePageEmptyNavigatorScopeContext & {
      levelKey: string;
      language: LanguageContext;
    },
  ): string | undefined;
  /** Hides descriptor navigators when this entry is not navigated by their business scope. */
  hidden?: boolean;
  /** Business-owned parent admission for a navigator tree; sibling sorting remains standard. */
  treeParentPolicy?: ModulePageNavigatorTreeParentPolicy;
  /**
   * One application-owned navigator surface mounted beside descriptor navigators.
   *
   * This is intentionally a single region: the page runner retains layout,
   * record querying and mutation ownership. An extension may render an
   * authorized business range selector, but it cannot replace the standard
   * list or declare executable page context.
   */
  extension?: ModulePageNavigatorExtension;
  /** Declares one navigator as an entry-owned, immutable page context. */
  lockedEntry?: ModulePageLockedNavigatorEntry;
  /** Allows the standard list to load without navigator-derived list criteria. */
  bypassListScope?: boolean;
  /**
   * Optional business-owned fallback when no navigator item is selected. The platform still owns
   * navigator rendering and request lifecycle; this hook contributes only typed list conditions.
   */
  emptyListScope?(context: ModulePageEmptyNavigatorScopeContext): readonly WebQueryCondition[] | undefined;
}

export interface ModulePageNavigatorTreeParentPolicy {
  canUseAsParent(record: Readonly<Record<string, unknown>>): boolean;
  rejectionMessage: string;
  rejectionMessageKey?: string;
}

export interface ModulePageNavigatorExtension {
  key: string;
  /** Frontend-owned component; backend descriptors never select a component. */
  component: Component;
  /**
   * Optional opaque selection channel owned by the standard page host.
   *
   * A navigator extension may select only a declared `key`; the host serializes
   * the `{ kind, key }` pair into its controlled request header. Extensions
   * never receive a mutable query map or mutation payload.
   */
  selection?: ModulePageNavigatorSelection;
}

export interface ModulePageNavigatorSelection {
  /** Server-registered resolver kind, not a business field name. */
  kind: string;
  /** Resolves the first trusted selection before the standard page starts its requests. */
  initialKey?(currentUser?: CurrentUser): string | undefined;
  /** Presentation-only copy for the initial trusted selection. It is never sent to the server. */
  initialPresentation?(currentUser?: CurrentUser): ModulePageSelectionPresentation | undefined;
}

/** The only display facts a navigator extension may contribute to PAGE_TEXT. */
export interface ModulePageSelectionPresentation {
  labelText?: TextPresentation;
  label: string;
  secondaryLabel?: string;
}

/** Deliberately small host context for one navigator extension surface. */
export interface ModulePageNavigatorExtensionContext {
  moduleAlias: string;
  /** Current opaque selection key, if this extension declared a selection channel. */
  selectionKey?: string;
  /**
   * Replaces the extension's opaque selection key and reloads the standard
   * list. The host owns header serialization and every CRUD request.
   */
  selectSelectionKey(key: string, presentation?: ModulePageSelectionPresentation): void;
  /** Reloads only the standard list while retaining the platform-owned query state. */
  refreshList(): void;
  /** Reloads the page's standard record surfaces. */
  reload(): void;
}

export interface ModulePageLockedNavigatorEntry {
  /** Descriptor navigator key whose selection is supplied by the page address. */
  navigatorKey: string;
  /** Text shown if the addressed record cannot be resolved or authorized. */
  unavailableDescription: string;
  unavailableDescriptionKey?: string;
}

export interface ModulePageEmptyNavigatorScopeContext {
  currentUser?: CurrentUser;
  selectedNavigatorRecords: Readonly<Record<string, QueryListRecord | undefined>>;
}

export interface ModulePageEnhancementTarget {
  moduleAlias: string;
  /** Omit to apply to every list view of the module. */
  viewCode?: string;
  /** Omit to apply to every visible menu entry of the module. */
  menuId?: string;
}

export interface ModulePageEnhancementActivationContext {
  module: ModuleContext<QueryListRecord>;
}

export interface ModuleListEnhancement {
  /** Flat management scopes with at most one record open its standard card directly. */
  singleRecord?: boolean;
  actions?: ModulePageActionContribution[];
  columns?: ModulePageColumnContribution[];
  /** Replaces the visual renderer of a descriptor-owned column without adding a duplicate column. */
  cellComponents?: ModulePageCellComponentContribution[];
  /**
   * Application-owned content for the platform list's expanded-row boundary.
   *
   * This is deliberately separate from descriptor relation expansions: use it
   * for authorized business projections that are not a standard child relation.
   * The runtime owns expansion state and table rendering; the application owns
   * only the trusted Vue component and its auxiliary reads/actions.
   */
  rowExpansion?: ModulePageListRowExpansion;
  /** Width of the list's fixed operation column; defaults to the platform compact width. */
  actionColumnWidth?: string | number;
  rowActions?: ModulePageRecordActionContribution[];
  batchActions?: ModulePageBatchActionContribution[];
}

export interface ModulePageListRowExpansion {
  key: string;
  component: Component;
}

export interface ModulePageListRowExpansionContext {
  module: ModuleContext<QueryListRecord>;
  /** Detached snapshot of the record being expanded. */
  record: Readonly<QueryListRecord>;
  expanded: boolean;
  /** Reloads the standard list without giving the extension ownership of its query state. */
  refreshList(): void;
}

/** Actions appended to the standard record-detail operation area in view mode. */
export interface ModuleDetailEnhancement {
  /** Semantic width override for the standard detail drawer. */
  width?: DrawerWidth;
  /** Read-only status shown in the standard detail drawer header. */
  drawerStatus?(
    record: Readonly<QueryListRecord>,
    language: LanguageContext,
  ): { label: string; tone: 'success' | 'error' | 'warning' | 'processing' | 'default' } | undefined;
  /** Show these standard detail actions only when their record-scoped availability is granted. */
  availabilityOnlyActions?: readonly string[];
  actions?: ModulePageRecordActionContribution[];
  /** Interactive controls available only in the standard record-view operation area. */
  controls?: ModulePageActionControlContribution[];
  sections?: ModulePageDetailSection[];
}

/** A controlled addition to the descriptor-owned standard form, not a replacement editor. */
export interface ModulePageFormEnhancement {
  contributions: ModulePageFormContribution[];
  fieldPolicies?: ModulePageFormFieldPolicy[];
}

/** The platform-owned record-card form surface, regardless of its outer page shell. */
export type ModulePageFormSurface = 'record-card';

/**
 * A contribution can target an entire semantic form section or the immediate
 * boundary before/after one descriptor-owned field. The host owns all other
 * rendering, codecs, permissions, requests and save lifecycle.
 */
export interface ModulePageFormContribution {
  key: string;
  component: Component;
  location: ModulePageFormContributionLocation;
}

export type ModulePageFormContributionLocation =
  | {
      surface: ModulePageFormSurface;
      section: 'before-fields' | 'after-fields';
    }
  | {
      surface: ModulePageFormSurface;
      fieldName: string;
      placement: 'before' | 'after';
    };

/** The only form state exposed to application-owned editor contributions. */
export interface ModulePageFormContributionContext {
  mode: 'create' | 'edit' | 'view';
  /** A detached, deeply frozen draft snapshot. */
  draft: Readonly<Record<string, unknown>>;
  /** Descriptor-resolved field states; never a mutable draft or HTTP client. */
  fields: readonly Readonly<RecordFormFieldState>[];
  /** The field at a field-boundary location, otherwise undefined. */
  field?: Readonly<RecordFormFieldState>;
  /** Read-only query through the host-owned module context and page scope. */
  queryRecords(request?: WebQueryRequest): Promise<WebPageResponse<QueryListRecord>>;
  setField(fieldName: string, value: RecordFormFieldValue): void;
  formSessionKey: number;
  /** Reports only this contribution's validation fact to the standard save boundary. */
  reportValidity(validity: ModulePageFormContributionValidity): void;
}

export interface ModulePageFormContributionValidity {
  valid: boolean;
  errors?: Record<string, string>;
}

/** Read-only facts consumable by a descriptor-field presentation policy. */
export interface ModulePageFormContributionState {
  mode: 'create' | 'edit' | 'view';
  draft: Readonly<Record<string, unknown>>;
  fields: readonly Readonly<RecordFormFieldState>[];
  formSessionKey: number;
}

/**
 * A typed visual policy around one descriptor-owned field. The platform keeps
 * transport, file upload and field codecs inside the standard renderer.
 */
export interface ModulePageFormFieldPolicy {
  fieldName: string;
  visible?(state: ModulePageFormContributionState): boolean;
  imageUploadHint?(state: ModulePageFormContributionState, language?: LanguageContext): string | undefined;
  imageUploadAdvisory?(
    state: ModulePageFormContributionState,
    language?: LanguageContext,
  ): ((file: File) => string | undefined | Promise<string | undefined>) | undefined;
}

/** Frontend-owned auxiliary UI adjacent to the descriptor-owned record card. */
export interface ModuleCardEnhancement {
  assistant: ModulePageCardAssistant;
}

export interface ModulePageCardAssistant {
  /** A source component; backend descriptors never select or name it. */
  component: Component;
  /** The assistant presents the empty-scope state in place of the default empty detail. */
  handlesEmptyDetail?: boolean;
  /** Explicitly anchors the component to the standard record-card boundary. */
  placement: ModulePageCardAssistantPlacement;
}

export interface ModulePageCardAssistantPlacement {
  /** `inside` shares the record-card content scrollbar; `outside` remains a sibling surface. */
  boundary: 'inside' | 'outside';
  /** Position relative to that boundary; never inserted between descriptor-owned fields. */
  position: 'top' | 'bottom';
}

/** A page enhancement may contribute a draft to the owning detail save session. */
export interface ModulePageWorkspaceDraft {
  ready(): boolean;
  dirty(): boolean;
  save(input: {
    record: QueryListRecord;
    mode: 'create' | 'edit';
    recordDirty: boolean;
    requestId?: string;
    createOrganizationId?: string;
  }): Promise<{ record: QueryListRecord }>;
}

export interface ModulePageCardAssistantContext {
  module: ModuleContext<QueryListRecord>;
  mode: 'view' | 'create' | 'edit';
  /** Detached and deeply frozen current record or form draft. It may be absent before selection. */
  record?: Readonly<Record<string, unknown>>;
  /** Detached navigator selection facts, including when the current range has no saved record. */
  navigatorRecords?: Readonly<Record<string, Readonly<Record<string, unknown>> | undefined>>;
  /**
   * Detached snapshot of records already loaded by the standard explorer.
   * This never triggers an auxiliary request and may be bounded by the explorer.
   */
  loadedRecords: readonly Readonly<Record<string, unknown>>[];
  formSessionKey: number;
  saving: boolean;
  loading: boolean;
  loadFailed: boolean;
  registerWorkspaceDraft?(draft: ModulePageWorkspaceDraft | undefined): void;
}

/** Application-owned presentation of the platform's standard record-view intent. */
export interface ModulePageRecordView {
  /**
   * Replaces the descriptor-generated detail body while retaining the platform
   * view drawer, its list entry points, and its lifecycle.
   *
   * A custom drawer body is intentionally read-only from the platform's point
   * of view: generic edit and enable/disable controls are withheld so that the
   * business module owns every operation it exposes in the view.
   */
  drawer: ModulePageDetailDrawer;
  /**
   * Optional record-level business grant required in addition to the standard
   * view entry point. This protects business drawer data without turning its
   * custom endpoints into a second "查看" UI action.
   */
  authorizationActionCode?: string;
}

export interface ModulePageActionContribution extends Omit<RecordActionItem, 'control'> {
  key: string;
  /** Authorizes this toolbar action against the selected scoped-list record instead of the page module. */
  authorization?: 'scope-record';
  /** Derives the action state from the current scoped-list selection when the page has one. */
  state?(
    context: ModulePageActionStateContext,
  ): Partial<Pick<RecordActionItem, 'visible' | 'disabled' | 'disabledReason'>> | undefined;
  run(context: ModulePageActionContext): void | Promise<void>;
}

export interface ModulePageRecordActionContribution extends Omit<RecordActionItem, 'control'> {
  key: string;
  /** Resolves record-specific visibility or enabled state. The optional page context identifies authorized auxiliary facts loaded by activate(). */
  state?(
    record: QueryListRecord,
    context?: ModulePageActionStateContext,
  ): Partial<Pick<RecordActionItem, 'visible' | 'disabled'>> | undefined;
  run(context: ModulePageRecordActionContext): void | Promise<void>;
}

/** Frontend-only control; authorization remains a declared module action fact. */
export interface ModulePageActionControlContribution extends Omit<
  RecordActionItem,
  'control' | 'before' | 'after' | 'pinned' | 'authorizationContext' | 'authorizationRecordId'
> {
  key: string;
  actionCode: string;
  component: Component;
  state?(
    record: Readonly<QueryListRecord>,
    context: ModulePageActionStateContext,
  ): Partial<Pick<RecordActionItem, 'visible' | 'disabled' | 'disabledReason'>> | undefined;
}

export interface ModulePageBatchActionContribution extends Omit<RecordActionItem, 'control'> {
  key: string;
  run(context: ModulePageBatchActionContext): void | Promise<void>;
}

export interface ModulePageDetailSection {
  /** Optional CODE heading resource, resolved only at the display boundary. */
  titleKey?: string;
  key: string;
  title: string;
  /** Optional heading copy owned by the business section but rendered by the platform shell. */
  subtitle?: string;
  /** Reactive subtitle content; receives the same read-only context as the section body. */
  subtitleComponent?: Component;
  component: Component;
}

/** Business content rendered inside the platform-owned standard view drawer. */
export interface ModulePageDetailDrawer {
  /** The component receives only the documented read-only ModulePageRecordViewContext prop. */
  component: Component;
  /** Keeps the platform drawer shell while allowing dense business views more room. */
  width?: DrawerWidth;
  /**
   * Defaults to true. Set false when the business detail body has its own
   * governed read endpoint and only needs the selected list record as context.
   */
  loadRecord?: boolean;
}

export interface ModulePageColumnContribution extends RecordQueryListColumn {
  key: string;
  /** Insert adjacent to a descriptor column. Omit to append after descriptor columns. */
  before?: string;
  after?: string;
  /** A normal Vue component, constrained to one table cell by the platform table shell. */
  cell: Component;
}

export interface ModulePageCellComponentContribution {
  key: string;
  cell: Component;
}

export interface ModulePageDrawer {
  /** Optional CODE heading resource, resolved only at the display boundary. */
  titleKey?: string;
  title: string;
  width?: DrawerWidth;
  /** Outside dismissal still goes through the context close guard and busy state. */
  dismissal?: 'explicit' | 'dismissible';
  /** The component receives only the documented ModulePageDrawerContext prop. */
  component: Component;
}

/** A business-owned action rendered by the platform in a semantic drawer region. */
export type ModulePageDrawerAction = DrawerTitleAction;

/** Facts rendered by the platform-owned fixed operation region of an action drawer. */
export interface ModulePageDrawerOperation {
  summary?: string;
  actions: ModulePageDrawerAction[];
}

/** Matches the Workbench input boundary; `parse` remains responsible for route-value validation. */
export type ModulePageWorkspaceViewInput = object;

/** A business-owned view with stable, serializable identity. */
export interface ModulePageWorkspaceView<
  TInput extends ModulePageWorkspaceViewInput = ModulePageWorkspaceViewInput,
> {
  type: string;
  moduleAlias: string;
  /** Optional business route used for restoration; platform generates a stable workspace route by default. */
  route?: string;
  component: Component;
  titleOf(input: TInput): string;
  titleKey?: string;
  titleArgsOf?(input: TInput): Record<string, unknown>;
  parse(query: Record<string, RouteQueryValue>): TInput | undefined;
  layout?: PageLayoutMode;
}

export interface ModulePageDrawerContext {
  module: ModuleContext<QueryListRecord>;
  record?: QueryListRecord;
  /** The currently selected scope record for a scoped list workspace, if applicable. */
  scope?: ModulePageScopeContext;
  /** Reloads only the current list query and preserves its query and editor state. */
  refreshList(): void;
  /** Invalidates frontend-owned detail sections for the current record. */
  refreshDetailExtensions(): void;
  /** Blocks the drawer shell's close affordances while a contributed operation is in flight. */
  setCloseBlocked(blocked: boolean): void;
  /** Registers the drawer-owned draft confirmation; all shell and programmatic close requests share it. */
  setBeforeClose(guard?: () => boolean | Promise<boolean>): void;
  close(): void;
  reload(): void;
  /** Replaces contextual actions beside the drawer title; actions are cleared with the drawer. */
  setTitleActions(actions: ModulePageDrawerAction[]): void;
  /** Replaces the fixed operation-region facts; the host owns their position and responsive layout. */
  setOperation(operation?: ModulePageDrawerOperation): void;
  /** Replaces the presentation-only subtitle below the platform-owned drawer title. */
  setSubtitle(subtitle?: string): void;
}

/**
 * Context for a custom body inside the platform-owned record-view shell.
 *
 * A record-view body does not own the drawer chrome. In particular it cannot
 * replace title actions or block the shell from closing; those facilities are
 * reserved for an action-opened ModulePageDrawer, whose operation lifecycle is
 * explicitly governed by the platform drawer runtime.
 */
export interface ModulePageRecordViewContext {
  module: ModuleContext<QueryListRecord>;
  record: QueryListRecord;
  scope?: ModulePageScopeContext;
  refreshList(): void;
  refreshDetailExtensions(): void;
  close(): void;
  reload(): void;
}

export interface ModulePageActionContext {
  module: ModuleContext<QueryListRecord>;
  /** The currently selected scope record for a scoped list workspace, if applicable. */
  scope?: ModulePageScopeContext;
  /** Reloads only the current list query and preserves its query and editor state. */
  refreshList(): void;
  openDrawer(drawer: ModulePageDrawer): void;
  openWorkspaceTab<TInput extends ModulePageWorkspaceViewInput>(
    view: ModulePageWorkspaceView<TInput>,
    input: TInput,
  ): void;
  /** Opens an existing, platform-owned page descriptor through the Workbench. */
  openPage(descriptor: PageDescriptor): void;
  reload(): void;
}

/** Read-only scope state supplied by a descriptor-owned scoped list workspace. */
export interface ModulePageScopeContext {
  moduleAlias: string;
  record?: QueryListRecord;
}

/** Small state-only context used while resolving a toolbar action's visibility or enabled state. */
export interface ModulePageActionStateContext {
  module: ModuleContext<QueryListRecord>;
  currentUser?: CurrentUser;
  scope?: ModulePageScopeContext;
}

export interface ModulePageRecordActionContext extends ModulePageActionContext {
  record: QueryListRecord;
}

export interface ModulePageBatchActionContext extends ModulePageActionContext {
  records: QueryListRecord[];
  clearSelection(): void;
}

export interface ModulePageDetailSectionContext {
  module: ModuleContext<QueryListRecord>;
  record: QueryListRecord;
  /** Reloads only the current list query and preserves its query and editor state. */
  refreshList(): void;
  /** Monotonic invalidation fact for frontend-owned detail data. */
  refreshKey: number;
  reload(): void;
}

export interface ModulePageEnhancementRegistry {
  resolve(moduleAlias: string, viewCode?: string, menuId?: string): ModulePageEnhancement | undefined;
  workspaceViews(): readonly ModulePageWorkspaceView<ModulePageWorkspaceViewInput>[];
}

export function createModulePageEnhancementRegistry(
  enhancements: readonly ModulePageEnhancement[],
): ModulePageEnhancementRegistry {
  const enhancementsByTarget = new Map<string, ModulePageEnhancement[]>();
  const workspaceViews: ModulePageWorkspaceView<ModulePageWorkspaceViewInput>[] = [];
  const ids = new Set<string>();
  const workspaceViewTypes = new Set<string>();
  for (const enhancement of enhancements) {
    if (ids.has(enhancement.id)) {
      throw new Error(`重复的模块页面增强：${enhancement.id}`);
    }
    ids.add(enhancement.id);
    assertUniqueContributionKeys(enhancement);
    for (const view of enhancement.workspaceViews ?? []) {
      if (view.moduleAlias !== enhancement.target.moduleAlias) {
        throw new Error(`模块页面增强 ${enhancement.id} 的工作视图模块不一致：${view.type}`);
      }
      if (workspaceViewTypes.has(view.type)) {
        throw new Error(`重复的模块页面工作视图类型：${view.type}`);
      }
      workspaceViewTypes.add(view.type);
      workspaceViews.push(view);
    }
    const key = targetKey(
      enhancement.target.moduleAlias,
      enhancement.target.viewCode,
      enhancement.target.menuId,
    );
    const targetEnhancements = enhancementsByTarget.get(key) ?? [];
    targetEnhancements.push(enhancement);
    enhancementsByTarget.set(key, targetEnhancements);
  }
  // Validate target composition at registration time instead of leaving a
  // conflicting contribution to fail only when a user opens that page.
  for (const targetEnhancements of enhancementsByTarget.values()) {
    const target = targetEnhancements[0].target;
    composeModulePageEnhancements(targetEnhancements, target);
    if (target.viewCode || target.menuId) {
      const fallback = enhancementsByTarget.get(targetKey(target.moduleAlias));
      if (fallback) {
        composeModulePageEnhancements([...fallback, ...targetEnhancements], target);
      }
    }
  }
  return {
    resolve(moduleAlias, viewCode, menuId) {
      const keys = [
        targetKey(moduleAlias),
        viewCode ? targetKey(moduleAlias, viewCode) : undefined,
        menuId ? targetKey(moduleAlias, undefined, menuId) : undefined,
        viewCode && menuId ? targetKey(moduleAlias, viewCode, menuId) : undefined,
      ].filter((key): key is string => key !== undefined);
      const matches = keys.flatMap((key) => enhancementsByTarget.get(key) ?? []);
      if (matches.length === 0) return undefined;
      return composeModulePageEnhancements(matches, {
        moduleAlias,
        viewCode,
        menuId,
      });
    },
    workspaceViews() {
      return workspaceViews;
    },
  };
}

const legacyApplicationOwner = 'legacy-application';

/**
 * Replaces one owner's contribution set while retaining every other owner.
 *
 * This is the composition API for first-party defaults and consuming
 * applications. Multiple owners may contribute to the same module target;
 * their independent regions are merged and conflicting regions fail fast.
 */
export function configureModulePageEnhancementContributions(
  owner: string,
  enhancements: readonly ModulePageEnhancement[],
) {
  const normalizedOwner = owner.trim();
  if (!normalizedOwner) throw new Error('模块页面增强贡献 owner 不能为空');
  const owners = new Map(modulePageEnhancementState.owners);
  owners.set(normalizedOwner, enhancements);
  const registry = createModulePageEnhancementRegistry([...owners.values()].flat());
  // Publish only a fully validated catalog, so a failed replacement cannot
  // poison future registrations or remove other owners' working entries.
  modulePageEnhancementState.owners = owners;
  modulePageEnhancementState.registry.value = registry;
}

/**
 * Legacy application composition API. It replaces only the legacy
 * application's contribution set; first-party and named-owner defaults remain
 * registered. New composition roots should use
 * configureModulePageEnhancementContributions(owner, enhancements).
 */
export function configureModulePageEnhancements(enhancements: readonly ModulePageEnhancement[]) {
  configureModulePageEnhancementContributions(legacyApplicationOwner, enhancements);
}

export function resolveModulePageEnhancement(moduleAlias: string, viewCode?: string, menuId?: string) {
  return modulePageEnhancementState.registry.value?.resolve(moduleAlias, viewCode, menuId);
}

export function modulePageWorkspaceViews(): readonly ModulePageWorkspaceView<ModulePageWorkspaceViewInput>[] {
  return modulePageEnhancementState.registry.value?.workspaceViews() ?? [];
}

function targetKey(moduleAlias: string, viewCode?: string, menuId?: string) {
  return `${moduleAlias}#${viewCode ?? '*'}#${menuId ?? '*'}`;
}

function composeModulePageEnhancements(
  enhancements: readonly ModulePageEnhancement[],
  target: ModulePageEnhancementTarget,
): ModulePageEnhancement {
  const actionColumnWidths = enhancements
    .map((enhancement) => enhancement.list?.actionColumnWidth)
    .filter((width): width is string | number => width !== undefined);
  if (actionColumnWidths.length > 1) {
    throw new Error(
      `模块页面增强目标 ${targetKey(target.moduleAlias, target.viewCode)} 重复声明列表操作列宽`,
    );
  }
  const rowExpansions = enhancements
    .map((enhancement) => enhancement.list?.rowExpansion)
    .filter((expansion): expansion is ModulePageListRowExpansion => expansion !== undefined);
  if (rowExpansions.length > 1) {
    throw new Error(
      `模块页面增强目标 ${targetKey(target.moduleAlias, target.viewCode)} 重复声明列表行展开区域`,
    );
  }
  const recordViews = enhancements
    .map((enhancement) => enhancement.recordView)
    .filter((recordView): recordView is ModulePageRecordView => recordView !== undefined);
  if (recordViews.length > 1) {
    throw new Error(
      `模块页面增强目标 ${targetKey(target.moduleAlias, target.viewCode)} 重复声明业务查看呈现`,
    );
  }
  const cards = enhancements
    .map((enhancement) => enhancement.card)
    .filter((card): card is ModuleCardEnhancement => card !== undefined);
  if (cards.length > 1) {
    throw new Error(
      `模块页面增强目标 ${targetKey(target.moduleAlias, target.viewCode)} 重复声明记录卡片辅助区域`,
    );
  }
  const navigatorExtensions = enhancements
    .map((enhancement) => enhancement.navigator?.extension)
    .filter((extension): extension is ModulePageNavigatorExtension => extension !== undefined);
  if (navigatorExtensions.length > 1) {
    throw new Error(
      `模块页面增强目标 ${targetKey(target.moduleAlias, target.viewCode)} 重复声明导航扩展区域`,
    );
  }
  const list = composeListEnhancement(enhancements, actionColumnWidths[0], rowExpansions[0]);
  const detail = composeDetailEnhancement(enhancements);
  const form = composeFormEnhancement(enhancements);
  const disabledStandardActions = enhancements.flatMap(
    (enhancement) => enhancement.standardActions?.disabled ?? [],
  );
  const navigator = enhancements.reduce<ModulePageNavigatorEnhancement | undefined>(
    (resolved, enhancement) => {
      const contribution = enhancement.navigator;
      if (!contribution) return resolved;
      return {
        title: contribution.title ?? resolved?.title,
        hidden: resolved?.hidden || contribution.hidden,
        treeParentPolicy: contribution.treeParentPolicy ?? resolved?.treeParentPolicy,
        extension: contribution.extension ?? resolved?.extension,
        lockedEntry: contribution.lockedEntry ?? resolved?.lockedEntry,
        bypassListScope: resolved?.bypassListScope || contribution.bypassListScope,
        emptyListScope: contribution.emptyListScope ?? resolved?.emptyListScope,
        emptySelectionLabel: contribution.emptySelectionLabel ?? resolved?.emptySelectionLabel,
        retainSelectedRecord: contribution.retainSelectedRecord ?? resolved?.retainSelectedRecord,
      };
    },
    undefined,
  );
  const composed: ModulePageEnhancement = {
    id: enhancements.map((enhancement) => enhancement.id).join(', '),
    target,
    ...(list ? { list } : {}),
    ...(detail ? { detail } : {}),
    ...(form ? { form } : {}),
    ...(disabledStandardActions.length > 0 ? { standardActions: { disabled: disabledStandardActions } } : {}),
    ...(navigator ? { navigator } : {}),
    ...(cards[0] ? { card: cards[0] } : {}),
    ...(recordViews[0] ? { recordView: recordViews[0] } : {}),
    workspaceViews: enhancements.flatMap((enhancement) => enhancement.workspaceViews ?? []),
  };
  const activations = enhancements
    .map((enhancement) => enhancement.activate)
    .filter((activate): activate is NonNullable<ModulePageEnhancement['activate']> => activate !== undefined);
  if (activations.length > 0) {
    composed.activate = (context) => {
      const cleanups = activations
        .map((activate) => activate(context))
        .filter((cleanup): cleanup is () => void => typeof cleanup === 'function');
      return () => cleanups.reverse().forEach((cleanup) => cleanup());
    };
  }
  assertUniqueContributionKeys(composed);
  return composed;
}

/** Creates an isolated, deeply frozen record for frontend extension boundaries. */
export function createReadonlyRecordSnapshot(
  record: Record<string, unknown>,
): Readonly<Record<string, unknown>> {
  return freezeSnapshot(cloneSnapshot(record)) as Readonly<Record<string, unknown>>;
}

/** @deprecated Use createReadonlyRecordSnapshot for all record extension surfaces. */
export const createReadonlyCardRecordSnapshot = createReadonlyRecordSnapshot;

function cloneSnapshot(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(cloneSnapshot);
  if (value && typeof value === 'object') {
    return Object.fromEntries(
      Object.entries(value as Record<string, unknown>).map(([key, nested]) => [key, cloneSnapshot(nested)]),
    );
  }
  return value;
}

function freezeSnapshot(value: unknown): unknown {
  if (!value || typeof value !== 'object' || Object.isFrozen(value)) return value;
  Object.values(value as Record<string, unknown>).forEach(freezeSnapshot);
  return Object.freeze(value);
}

function composeListEnhancement(
  enhancements: readonly ModulePageEnhancement[],
  actionColumnWidth: string | number | undefined,
  rowExpansion: ModulePageListRowExpansion | undefined,
): ModuleListEnhancement | undefined {
  const list = {
    singleRecord: enhancements.some((enhancement) => enhancement.list?.singleRecord) || undefined,
    actions: enhancements.flatMap((enhancement) => enhancement.list?.actions ?? []),
    columns: enhancements.flatMap((enhancement) => enhancement.list?.columns ?? []),
    cellComponents: enhancements.flatMap((enhancement) => enhancement.list?.cellComponents ?? []),
    rowActions: composeRecordActions(enhancements, (enhancement) => enhancement.list?.rowActions),
    batchActions: enhancements.flatMap((enhancement) => enhancement.list?.batchActions ?? []),
    ...(rowExpansion === undefined ? {} : { rowExpansion }),
    ...(actionColumnWidth === undefined ? {} : { actionColumnWidth }),
  };
  return Object.values(list).some((value) => (Array.isArray(value) ? value.length > 0 : value !== undefined))
    ? list
    : undefined;
}

function composeDetailEnhancement(
  enhancements: readonly ModulePageEnhancement[],
): ModuleDetailEnhancement | undefined {
  const detail = {
    width: enhancements
      .map((enhancement) => enhancement.detail?.width)
      .filter((width) => width !== undefined)
      .at(-1),
    drawerStatus: enhancements
      .map((enhancement) => enhancement.detail?.drawerStatus)
      .filter((status) => status !== undefined)
      .at(-1),
    availabilityOnlyActions: enhancements.flatMap(
      (enhancement) => enhancement.detail?.availabilityOnlyActions ?? [],
    ),
    actions: composeRecordActions(enhancements, (enhancement) => enhancement.detail?.actions),
    controls: enhancements.flatMap((enhancement) => enhancement.detail?.controls ?? []),
    sections: enhancements.flatMap((enhancement) => enhancement.detail?.sections ?? []),
  };
  return detail.width ||
    detail.drawerStatus ||
    detail.availabilityOnlyActions.length > 0 ||
    detail.actions.length > 0 ||
    detail.controls.length > 0 ||
    detail.sections.length > 0
    ? detail
    : undefined;
}

/**
 * Root record actions and surface-local actions share the platform's established
 * `before` / `after` semantics. Applying that merger while composing keeps the
 * same declared root action order in the row menu and detail operation area.
 */
function composeRecordActions(
  enhancements: readonly ModulePageEnhancement[],
  surfaceActions: (
    enhancement: ModulePageEnhancement,
  ) => readonly ModulePageRecordActionContribution[] | undefined,
): ModulePageRecordActionContribution[] {
  const actions = enhancements.flatMap((enhancement) => [
    ...(enhancement.recordActions ?? []),
    ...(surfaceActions(enhancement) ?? []),
  ]);
  return mergeRecordActions([], actions) as ModulePageRecordActionContribution[];
}

function composeFormEnhancement(
  enhancements: readonly ModulePageEnhancement[],
): ModulePageFormEnhancement | undefined {
  const contributions = enhancements.flatMap((enhancement) => enhancement.form?.contributions ?? []);
  const fieldPolicies = enhancements.flatMap((enhancement) => enhancement.form?.fieldPolicies ?? []);
  return contributions.length > 0 || fieldPolicies.length > 0 ? { contributions, fieldPolicies } : undefined;
}

function assertUniqueContributionKeys(enhancement: ModulePageEnhancement) {
  const regions = [
    enhancement.list?.actions ?? [],
    enhancement.list?.columns ?? [],
    enhancement.list?.cellComponents ?? [],
    [...(enhancement.recordActions ?? []), ...(enhancement.list?.rowActions ?? [])],
    enhancement.list?.batchActions ?? [],
    [
      ...(enhancement.recordActions ?? []),
      ...(enhancement.detail?.actions ?? []),
      ...(enhancement.detail?.controls ?? []),
    ],
    enhancement.detail?.sections ?? [],
    enhancement.form?.contributions ?? [],
  ];
  if (
    regions.some(
      (contributions) =>
        new Set(contributions.map((contribution) => contribution.key)).size !== contributions.length,
    )
  ) {
    throw new Error(`模块页面增强 ${enhancement.id} 在同一页面区域存在重复的贡献 key`);
  }
  const fieldPolicies = enhancement.form?.fieldPolicies ?? [];
  for (const control of enhancement.detail?.controls ?? []) {
    if (
      typeof control.key !== 'string' ||
      !control.key.trim() ||
      control.key.startsWith('__platform-') ||
      typeof control.actionCode !== 'string' ||
      !control.actionCode.trim() ||
      !control.component
    ) {
      throw new Error(`模块页面增强 ${enhancement.id} 的操作控件必须声明业务 key 和 actionCode`);
    }
  }
  if (new Set(fieldPolicies.map((policy) => policy.fieldName)).size !== fieldPolicies.length) {
    throw new Error(`模块页面增强 ${enhancement.id} 对同一表单字段重复声明展示策略`);
  }
  const navigatorExtension = enhancement.navigator?.extension;
  if (navigatorExtension && !navigatorExtension.key.trim()) {
    throw new Error(`模块页面增强 ${enhancement.id} 的导航扩展 key 不能为空`);
  }
  assertNoReservedActionKeys(enhancement.id, enhancement.list?.actions ?? [], ['create']);
  assertNoReservedActionKeys(enhancement.id, enhancement.recordActions ?? [], [
    'create',
    'view',
    'edit',
    'update',
    'delete',
  ]);
  assertNoReservedActionKeys(enhancement.id, enhancement.list?.rowActions ?? [], ['view', 'edit', 'delete']);
  assertNoReservedActionKeys(enhancement.id, enhancement.list?.batchActions ?? [], ['create']);
  assertNoReservedActionKeys(enhancement.id, enhancement.detail?.actions ?? [], [
    'create',
    'update',
    'delete',
  ]);
  assertNoReservedActionKeys(enhancement.id, enhancement.detail?.controls ?? [], [
    'create',
    'view',
    'edit',
    'update',
    'delete',
  ]);
}

function assertNoReservedActionKeys(
  enhancementId: string,
  actions: ReadonlyArray<{ key: string }>,
  reservedKeys: readonly string[],
) {
  const conflict = actions.find((action) => reservedKeys.includes(action.key));
  if (conflict) {
    throw new Error(`模块页面增强 ${enhancementId} 不能覆盖平台标准动作：${conflict.key}`);
  }
}
