<script setup lang="ts">
import { useBusinessCodeForm } from './useBusinessCodeForm';
import RecordFieldLabel from './RecordFieldLabel.vue';
import RecordRichTextEditor from './RecordRichTextEditor.vue';
import RichTextContent from './RichTextContent.vue';
import { isValidRichText, richTextDocumentFormat } from './richTextDocument';
import { recordRichTextReader } from './recordRichTextImages';
import DurationSecondsInput from './DurationSecondsInput.vue';
import CronExpressionInput from './CronExpressionInput.vue';
import { validateCronExpression, type CronInputValidity } from './cronExpression';
import RecordContentSourceField from './RecordContentSourceField.vue';
import { computed, onMounted, ref, watch } from 'vue';
import {
  UiButton,
  UiColorPicker,
  UiInput,
  UiHelp,
  UiSelect,
  UiSwitch,
  UiTextArea,
  UiTreeSelect,
} from '@muyun/vue-ui-antdv';
import type { OptionValue, OptionValueList } from '@muyun/web-contracts';
import { useLanguageContext, type ModuleContext } from '@muyun/web-core';
import RecordStatusSwitch from './RecordStatusSwitch.vue';
import RecordStatusTag from './RecordStatusTag.vue';
import RecordPicker from './RecordPicker.vue';
import RecordMultiPicker from './RecordMultiPicker.vue';
import ReferencePicker from './ReferencePicker.vue';
import DictionaryPicker, {
  type DictionaryPickerMode,
  type DictionaryPickerValidity,
} from './DictionaryPicker.vue';
import DictionaryRadioGroup from './DictionaryRadioGroup.vue';
import type { ReferencePickerValidity } from './referencePickerModel';
import ScopedTreePicker from './ScopedTreePicker.vue';
import RecordFileReferenceTransfer from './RecordFileReferenceTransfer.vue';
import SingleImageFileReferenceField from './SingleImageFileReferenceField.vue';
import FileSizeText from './FileSizeText.vue';
import RecordContentSectionHeading from './RecordContentSectionHeading.vue';
import {
  recordFormInputConstraintError,
  recordFormRequiredError,
  resolveRecordFormFieldNames,
  resolveRecordFormFieldState,
  resolveRecordBooleanStatusValue,
  resolveRecordEnabledStatusValue,
  resolveReferenceSelectionContext,
  referenceDisplayProjections,
  decodeDateTimeLocalEditorValue,
  decodeJsonEditorValue,
  decodeNumberEditorValue,
  formatDateTimeLocalEditorValue,
  formatJsonEditorValue,
  type RecordFormFieldDescriptor,
  type RecordFormFieldFallback,
  type RecordFormFieldPickerConfig,
  type RecordFormFieldState,
  type RecordFormFieldValue,
  type RecordFormRecord,
  type RecordFormSelectionContext,
} from './recordFormFieldModel';
import { hasOptionHierarchy, optionItemsToOptions, optionItemsToTree } from './optionFieldOptions';
import { loadOptionFieldItems, optionFieldState } from './optionFieldOptionCache';
import { resolveRecordDetailDisplayValue } from './recordDetailFieldModel';

defineOptions({ name: 'RecordFormFields' });
const language = useLanguageContext();

export interface RecordFormValidity {
  valid: boolean;
  errors: Record<string, string>;
  /** An asynchronous form dependency is still being refreshed. */
  pending?: boolean;
}

const props = withDefaults(
  defineProps<{
    record: RecordFormRecord;
    mode?: 'create' | 'edit' | 'view';
    fieldNames?: string[];
    excludeFieldNames?: string[];
    fields?: Map<string, RecordFormFieldDescriptor>;
    fallback?: Record<string, RecordFormFieldFallback>;
    pickerConfigs?: Record<string, RecordFormFieldPickerConfig>;
    optionContext?: ModuleContext<unknown>;
    /**
     * Resolves option fields against a managed child entity while retaining the parent module context.
     * Ordinary module forms intentionally leave this absent.
     */
    optionEntityAlias?: string;
    codeParentRecord?: RecordFormRecord;
    contentRelation?: import('@muyun/web-core').BusinessContentRelationScope;
    fileTransferContext?: ModuleContext<unknown>;
    formSessionKey?: string | number;
    validationRequestKey?: number;
    /** Server rejections are display facts; the owning session clears them when its draft changes. */
    serverErrors?: Readonly<Record<string, string>>;
    /** Stable DOM keys for a parent-owned layout transition; absent in ordinary form surfaces. */
    layoutTransitionPrefix?: string;
    disabled?: boolean;
    showLabels?: boolean;
    compact?: boolean;
    disabledOf?: (fieldName: string, field: RecordFormFieldState) => boolean;
    placeholderOf?: (fieldName: string, field: RecordFormFieldState) => string | undefined;
    imageUploadHintOf?: (fieldName: string, field: RecordFormFieldState) => string | undefined;
    imageUploadAdvisoryOf?: (
      fieldName: string,
      field: RecordFormFieldState,
    ) => ((file: File) => string | undefined | Promise<string | undefined>) | undefined;
  }>(),
  {
    mode: 'view',
    fieldNames: undefined,
    fields: undefined,
    excludeFieldNames: () => [],
    fallback: () => ({}),
    pickerConfigs: () => ({}),
    optionContext: undefined,
    optionEntityAlias: undefined,
    codeParentRecord: undefined,
    fileTransferContext: undefined,
    formSessionKey: undefined,
    validationRequestKey: 0,
    serverErrors: undefined,
    layoutTransitionPrefix: undefined,
    disabled: false,
    showLabels: true,
    compact: false,
    disabledOf: undefined,
    placeholderOf: undefined,
    imageUploadHintOf: undefined,
    imageUploadAdvisoryOf: undefined,
  },
);

const emit = defineEmits<{
  'update:field': [fieldName: string, value: RecordFormFieldValue];
  'validity-change': [validity: RecordFormValidity];
  /** Read-only reference projections for a parent-owned display surface; never a mutation input. */
  'reference-projections-change': [fieldName: string, projections: Record<string, unknown>];
  'reference-display-change': [
    fieldName: string,
    candidates: readonly import('./referencePickerModel').ReferencePickerCandidate[],
  ];
}>();

const resolvedFieldNames = computed(
  () =>
    props.fieldNames ??
    resolveRecordFormFieldNames(props.fields, props.fallback, { exclude: props.excludeFieldNames }),
);

const codeForms = useBusinessCodeForm({
  record: () => props.record,
  parent: () => props.codeParentRecord,
  context: () => props.optionContext,
  entityAlias: () => props.optionEntityAlias,
  fields: () => props.fields,
  fieldNames: () => resolvedFieldNames.value,
  mode: () => props.mode,
  session: () => props.formSessionKey,
  language,
});
const codePolicyError = computed(() =>
  codeForms.loading.value ? undefined : codeForms.error.value || Object.values(codeForms.errors.value)[0],
);
function codeHint(field: RecordFormFieldState) {
  if (field.businessCode?.trigger === 'EXPLICIT')
    return language.t('platform.form.code.explicit', '由业务操作生成编号');
  const policy = codeForms.policies.value.get(field.fieldName);
  if (policy?.mode === 'MANUAL') return language.t('platform.form.code.manual', '请手工填写业务编号');
  if (policy?.mode === 'AUTO_WITH_MANUAL_EDIT')
    return field.required
      ? language.t('platform.form.code.edit-existing', '可手工调整已有编号，不可清空')
      : language.t('platform.form.code.auto-editable', '留空时自动编号，也可手工填写');
  return language.t('platform.form.code.on-save', '保存时生成编号');
}
function codeStatus(field: RecordFormFieldState) {
  if (codeForms.loading.value) return language.t('platform.form.code.loading', '正在读取编号策略…');
  if (codeForms.error.value) return language.t('platform.form.code.unavailable', '编号策略读取失败');
  if (codeForms.errorOf(field.fieldName))
    return language.t('platform.form.code.unconfigured-short', '未配置编号规则');
  return undefined;
}

function codeHasValue(field: RecordFormFieldState) {
  const value = props.record[field.fieldName];
  return value != null && String(value).trim() !== '';
}

const fieldStates = computed<RecordFormFieldState[]>(() =>
  resolvedFieldNames.value.map(fieldState).filter((field) => field.visible),
);
const optionStates = computed(
  () =>
    new Map(
      [...(props.fields?.values() ?? [])]
        .filter((field) => field.option && !field.option.inlineItems?.length && props.optionContext)
        .map((field) => [
          field.fieldRef.fieldName,
          optionFieldState(props.optionContext!, field.fieldRef.fieldName, props.optionEntityAlias),
        ]),
    ),
);
const loadingOptionFields = computed(
  () =>
    new Set([...optionStates.value].filter(([, state]) => state.status === 'loading').map(([name]) => name)),
);
const optionFieldErrors = computed(() =>
  Object.fromEntries(
    [...optionStates.value]
      .filter(([, state]) => state.status === 'error')
      .map(([name]) => [name, 'platform.form.options-failed']),
  ),
);
const INHERIT_OPTION_VALUE = '__muyun_inherit__';
const editorFieldErrors = ref<Record<string, string>>({});
// Malformed editor input stays local while the last valid business draft remains unchanged.
const invalidEditorInputs = ref<Record<string, string>>({});
const referenceFieldValidity = ref<Record<string, ReferencePickerValidity>>({});
const cronFieldValidity = ref<Record<string, CronInputValidity>>({});
const dictionaryFieldValidity = ref<Record<string, DictionaryPickerValidity>>({});
const referenceSelectionContext = ref<RecordFormSelectionContext>({});
const referenceSelectionSourceIds = ref<Record<string, string | undefined>>({});
type ScopedTreePickerHandle = { open: (keyword?: string) => void };
const scopedTreePickers = new Map<string, ScopedTreePickerHandle>();
const referenceSelectionValues = computed(() =>
  [...(props.fields ?? new Map<string, RecordFormFieldDescriptor>())]
    .filter(([, field]) => field.reference?.cardinality === 'ONE')
    .map(([fieldName]) => [fieldName, recordPickerFieldValue(fieldName)] as const),
);
const touchedFields = ref<Record<string, boolean>>({});
const requiredFieldErrors = computed<Record<string, string>>(() => {
  const errors: Record<string, string> = {};
  for (const field of fieldStates.value) {
    const error = recordFormRequiredError(field, props.record[field.fieldName], language);
    if (error) errors[field.fieldName] = error;
  }
  return errors;
});
const unsettledRichText = ref<Record<string, boolean>>({});

const formValidity = computed<RecordFormValidity>(() => {
  const errors = {
    ...requiredFieldErrors.value,
    ...translatedErrors(optionFieldErrors.value),
    ...Object.fromEntries(
      Object.entries(translatedErrors(editorFieldErrors.value)).filter(([name]) =>
        fieldStates.value.some((field) => field.fieldName === name && !fieldDisabled(field)),
      ),
    ),
    ...codeForms.errors.value,
  };
  const pending =
    codeForms.loading.value ||
    loadingOptionFields.value.size > 0 ||
    fieldStates.value.some((field) => field.visible && unsettledRichText.value[field.fieldName]) ||
    fieldStates.value.some(
      (field) =>
        field.fieldControl?.alias === 'cron' &&
        !fieldDisabled(field) &&
        cronFieldValidity.value[field.fieldName]?.pending,
    );
  for (const field of fieldStates.value) {
    const cronError = cronFieldError(field);
    if (cronError) errors[field.fieldName] = cronError;
    const constraintError =
      !field.readOnly && field.visible
        ? recordFormInputConstraintError(field, props.record[field.fieldName], language)
        : undefined;
    if (constraintError) errors[field.fieldName] = constraintError;
    const dictionaryRendererError = dictionaryRendererErrorOf(field);
    if (dictionaryRendererError) errors[field.fieldName] = dictionaryRendererError;
    const dictionaryPickerError = dictionaryPickerErrorOf(field);
    if (dictionaryPickerError) errors[field.fieldName] = dictionaryPickerError;
    const referenceError = referenceFieldError(field);
    if (referenceError) errors[field.fieldName] = referenceError;
    if (field.controlType === 'unsupported') {
      errors[field.fieldName] =
        field.rendererDiagnostic ?? language.t('platform.form.unsupported', '该字段控件当前不可编辑');
    }
  }
  return {
    valid: !pending && !codeForms.error.value && Object.keys(errors).length === 0,
    errors,
    ...(pending ? { pending: true } : {}),
  };
});

onMounted(() => {
  void loadOptionFields();
  initializeRequiredColorFields();
});
watch([() => props.fields, () => props.optionEntityAlias, () => props.optionContext], () => {
  void loadOptionFields(true);
  initializeRequiredColorFields();
});
watch([() => props.record.id, () => props.formSessionKey], () => {
  // A new record/session must never inherit parser failures from its predecessor.
  touchedFields.value = {};
  editorFieldErrors.value = {};
  invalidEditorInputs.value = {};
  referenceFieldValidity.value = {};
  dictionaryFieldValidity.value = {};
  cronFieldValidity.value = {};
  clearReferenceSelectionContext();
});
watch(
  () => fieldStates.value.map((field) => field.fieldName),
  (names) => {
    // Hidden controls unmount and discard their raw edit; their last valid draft value survives.
    const visible = new Set(names);
    for (const name of Object.keys(editorFieldErrors.value)) {
      if (!visible.has(name)) clearEditorFieldError(name);
    }
  },
);
watch(referenceSelectionValues, (values) => {
  for (const [fieldName, value] of values) {
    if (
      referenceSelectionSourceIds.value[fieldName] != null &&
      referenceSelectionSourceIds.value[fieldName] !== value
    ) {
      updateReferenceSelectionContext(fieldName, undefined);
    }
  }
});
watch(formValidity, (validity) => emit('validity-change', validity), { immediate: true, flush: 'sync' });

function fieldState(fieldName: string): RecordFormFieldState {
  return codeForms.field(
    resolveRecordFormFieldState(fieldName, {
      fields: props.fields,
      fallback: props.fallback,
      pickerConfigs: props.pickerConfigs,
      placeholderOf: props.placeholderOf,
      record: props.record,
      mode: props.mode,
      selectionContext: referenceSelectionContext.value,
    }),
  );
}

function optionFieldValue(fieldName: string) {
  const value = props.record[fieldName];
  if (Array.isArray(value)) {
    return value.map(optionWireValue).filter((item): item is OptionValue => item !== undefined);
  }
  return optionWireValue(value);
}

function scalarFieldValue(fieldName: string) {
  const value = props.record[fieldName];
  return value === undefined || value === null ? undefined : String(value);
}

/** Mutation responses may retain the display projection ({ code, title }); editors consume its wire code. */
function optionWireValue(value: unknown): OptionValue | undefined {
  if (typeof value === 'string' || typeof value === 'number') {
    return value;
  }
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    const code = (value as Record<string, unknown>).code;
    return typeof code === 'string' || typeof code === 'number' ? code : undefined;
  }
  return undefined;
}

/** Record pickers accept identity scalars even when a response includes an enriched reference object. */
function recordPickerFieldValue(fieldName: string) {
  const value = props.record[fieldName];
  if (typeof value === 'string' || typeof value === 'number') {
    return String(value);
  }
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    const record = value as Record<string, unknown>;
    const identity = record.id ?? record.alias ?? record.code;
    return typeof identity === 'string' || typeof identity === 'number' ? String(identity) : undefined;
  }
  return undefined;
}

function editorFieldValue(field: RecordFormFieldState) {
  if (Object.hasOwn(invalidEditorInputs.value, field.fieldName))
    return invalidEditorInputs.value[field.fieldName];
  const value = props.record[field.fieldName];
  if (field.controlType === 'dateTimeInput') {
    return formatDateTimeLocalEditorValue(value);
  }
  if (field.fieldControl?.rendererType === 'JSON') {
    return formatJsonEditorValue(value);
  }
  return value === undefined || value === null ? undefined : String(value);
}

function fileSizeValue(fieldName: string) {
  const value = props.record[fieldName];
  return typeof value === 'number' || typeof value === 'string' || typeof value === 'bigint'
    ? value
    : undefined;
}

function stringArrayFieldValue(fieldName: string) {
  const value = props.record[fieldName];
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === 'string') : [];
}

function optionFieldItems(field: RecordFormFieldState) {
  return field.optionItems ?? optionStates.value.get(field.fieldName)?.items ?? [];
}

function optionFieldOptions(field: RecordFormFieldState) {
  return field.options ?? optionItemsToOptions(optionFieldItems(field), language);
}

function isOverrideField(field: RecordFormFieldState) {
  return field.overrideOf != null && (field.valueType === 'BOOLEAN' || field.controlType === 'select');
}

function overrideEditorValue(field: RecordFormFieldState): OptionValue {
  if (field.valueType === 'BOOLEAN') {
    const value = props.record[field.fieldName];
    return value === true ? 'true' : value === false ? 'false' : INHERIT_OPTION_VALUE;
  }
  const value = optionWireValue(props.record[field.fieldName]);
  if (value != null) return value;
  return INHERIT_OPTION_VALUE;
}

function overrideOptions(field: RecordFormFieldState) {
  const inheritedValue = field.overrideOf == null ? undefined : props.record[field.overrideOf];
  const options =
    field.valueType === 'BOOLEAN'
      ? [
          { label: language.t('platform.form.enabled', '开启'), value: 'true' },
          { label: language.t('platform.form.disabled', '关闭'), value: 'false' },
        ]
      : optionFieldOptions(field);
  return [
    {
      label: language.t('platform.form.inherit', '继承（{label}）', {
        label: overrideInheritedLabel(field, inheritedValue),
      }),
      value: INHERIT_OPTION_VALUE,
    },
    ...options,
  ];
}

function overrideInheritedLabel(field: RecordFormFieldState, value: unknown): string {
  if (field.valueType === 'BOOLEAN')
    return value === true
      ? language.t('platform.form.enabled', '开启')
      : language.t('platform.form.disabled', '关闭');
  const code = optionWireValue(value);
  return (
    optionFieldOptions(field).find((option) => option.value === code)?.label ??
    (code == null ? language.t('platform.form.unset', '未设置') : String(code))
  );
}

function optionFieldTree(field: RecordFormFieldState) {
  return optionItemsToTree(optionFieldItems(field), language);
}

function optionFieldIsTree(field: RecordFormFieldState) {
  return hasOptionHierarchy(optionFieldItems(field));
}

function optionFieldLoading(field: RecordFormFieldState) {
  return loadingOptionFields.value.has(field.fieldName);
}

function optionFieldError(field: RecordFormFieldState) {
  return translatedErrors(optionFieldErrors.value)[field.fieldName] ?? dictionaryRendererErrorOf(field);
}

function optionFieldLoadError(field: RecordFormFieldState) {
  return translatedErrors(optionFieldErrors.value)[field.fieldName];
}

function dictionaryRendererErrorOf(field: RecordFormFieldState) {
  if (field.controlType !== 'dictionaryRadioGroup' || optionFieldLoading(field)) return undefined;
  const items = optionFieldItems(field);
  if (items.some((item) => Boolean(item.parentCode))) {
    return language.t(
      'platform.form.hierarchy-radio',
      '层级字典不支持 radio 单选组，请在页面编排中改用下拉或弹框。',
    );
  }
  const configured = Number(field.fieldControl?.properties?.maxOptions ?? '12');
  const maxOptions = Number.isSafeInteger(configured) && configured > 0 ? configured : 12;
  const enabledCount = items.filter((item) => item.enabled).length;
  if (enabledCount > maxOptions) {
    return language.t(
      'platform.form.radio-limit',
      '当前有 {count} 个启用候选，radio 单选组最多支持 {max} 个；请调整页面配置。',
      { count: enabledCount, max: maxOptions },
    );
  }
  return undefined;
}

function dictionaryPickerValue(fieldName: string): string | string[] | undefined {
  const value = optionFieldValue(fieldName);
  if (Array.isArray(value)) return value.map(String);
  return value == null ? undefined : String(value);
}

function dictionaryRadioValue(fieldName: string): string | undefined {
  const value = optionFieldValue(fieldName);
  return Array.isArray(value) || value == null ? undefined : String(value);
}

function updateDictionaryPickerValue(field: RecordFormFieldState, value: string | string[] | undefined) {
  updateSelectField(field, value ?? null);
}

function dictionaryPickerMode(field: RecordFormFieldState): DictionaryPickerMode | undefined {
  const descriptor = props.fields?.get(field.fieldName);
  if (descriptor?.option?.binding.sourceType !== 'dictionary') return undefined;
  const alias = field.fieldControl?.alias;
  if (
    alias === 'dictionary_dropdown' ||
    alias === 'dictionary_multi_dropdown' ||
    field.controlType === 'select'
  )
    return 'dropdown';
  if (alias === 'dictionary_dialog' || alias === 'dictionary_multi_dialog') return 'dialog';
  return undefined;
}

function dictionaryPickerErrorOf(field: RecordFormFieldState) {
  // Dictionary completion is local to its picker, while the form owns save blocking and messaging.
  const validity = dictionaryFieldValidity.value[field.fieldName];
  if (!dictionaryPickerMode(field) || fieldDisabled(field) || !validity || validity.valid) return undefined;
  return (
    validity.message ??
    language.t('platform.form.complete-selection', '请完成{label}的选择', { label: field.label })
  );
}

function retryOptionField(field: RecordFormFieldState) {
  const descriptor = props.fields?.get(field.fieldName);
  if (descriptor) {
    void loadOptionField(descriptor);
  }
}

function optionFieldMultiple(field: RecordFormFieldState) {
  return field.optionSelectionMode === 'MULTIPLE';
}

async function loadOptionFields(forceRefresh = false) {
  if (!props.optionContext || !props.fields) {
    return;
  }
  // Start every resource together so a slow field cannot leave another field's old
  // candidates selectable after the form's source or descriptor has changed.
  await Promise.all(
    [...props.fields.values()]
      .filter((field) => field.option && !field.option.inlineItems?.length)
      .map((field) => loadOptionField(field, forceRefresh)),
  );
}

async function loadOptionField(field: RecordFormFieldDescriptor, forceRefresh = false) {
  if (!props.optionContext || !field.option) return;
  try {
    await loadOptionFieldItems(
      props.optionContext,
      field.fieldRef.fieldName,
      props.optionEntityAlias,
      props.optionContext.moduleAlias,
      forceRefresh,
    );
  } catch {
    // The shared resource publishes failure for every consumer and permits an explicit retry.
  }
}

function booleanFieldValue(fieldName: string) {
  // A business boolean is opt-in.  Treating an absent value as enabled makes a fresh
  // aggregate-row checkbox look checked although its payload has never set it to true.
  return props.record[fieldName] === true;
}

function enabledStatusFieldValue(fieldName: string) {
  return resolveRecordEnabledStatusValue(props.record[fieldName]);
}

function businessBooleanStatusValue(fieldName: string) {
  return resolveRecordBooleanStatusValue(props.record[fieldName]);
}

function fieldDisabled(field: RecordFormFieldState) {
  return props.disabled || field.readOnly || props.disabledOf?.(field.fieldName, field) === true;
}

function richTextImageContext(field: RecordFormFieldState) {
  if (field.valueType !== 'RICH_TEXT' || props.contentRelation || props.optionEntityAlias) return;
  return resolvedFileTransferContext();
}

function resolvedFileTransferContext() {
  return props.fileTransferContext ?? props.optionContext;
}

function updateField(fieldName: string, value: RecordFormFieldValue) {
  touchedFields.value = { ...touchedFields.value, [fieldName]: true };
  emit('update:field', fieldName, value);
}

function bindScopedTreePicker(fieldName: string, picker: ScopedTreePickerHandle | null) {
  if (picker) scopedTreePickers.set(fieldName, picker);
  else scopedTreePickers.delete(fieldName);
}

function openScopedTreePicker(field: RecordFormFieldState) {
  const scopedTree = field.pickerConfig?.scopedTree;
  if (!scopedTree || fieldDisabled(field) || scopedTree.disabled) return;
  scopedTreePickers.get(field.fieldName)?.open();
}

function applyPickerSelection(
  fieldName: string,
  record: import('./recordPickerConstraints').RecordPickerRecord | undefined,
) {
  if (!record?.affectPatch) return;
  for (const [patchField, patchValue] of Object.entries(record.affectPatch)) {
    if (patchField !== fieldName) {
      emit('update:field', patchField, patchValue as RecordFormFieldValue);
    }
  }
}

function pickerRecordOf(candidate: import('./referencePickerModel').ReferencePickerCandidate) {
  return {
    ...(candidate.projections ?? {}),
    // Projections remain convenient read facts, but can never replace the persisted identity.
    id: candidate.id,
    title: candidate.title,
    projections: candidate.projections ? { ...candidate.projections } : undefined,
    affectPatch: candidate.affectPatch ? { ...candidate.affectPatch } : undefined,
  };
}

function applyReferencePickerSelection(
  fieldName: string,
  candidates: import('./referencePickerModel').ReferencePickerCandidate[],
) {
  for (const candidate of candidates) applyPickerSelection(fieldName, pickerRecordOf(candidate));
  emit('reference-display-change', fieldName, candidates);
}

function updateReferencePickerSelectionContext(
  fieldName: string,
  candidates: import('./referencePickerModel').ReferencePickerCandidate[],
) {
  emit('reference-display-change', fieldName, candidates);
  // Resolution updates read-only projections only. A resolve response must never replay patches.
  updateReferenceSelectionContext(fieldName, candidates[0] ? pickerRecordOf(candidates[0]) : undefined);
}

/**
 * Reference projections are transient presentation facts. They are kept out of the form draft
 * and are only mapped through a descriptor-declared path for WEB_UI formula evaluation.
 */
function updateReferenceSelectionContext(
  fieldName: string,
  record: import('./recordPickerConstraints').RecordPickerRecord | undefined,
) {
  const reference = props.fields?.get(fieldName)?.reference;
  if (!reference || reference.cardinality !== 'ONE') return;
  const next = { ...referenceSelectionContext.value };
  for (const projection of reference.selectionProjections ?? []) {
    if (projection.path.length > 0) {
      delete next[`${fieldName}.${projection.path.join('.')}`];
    }
  }
  Object.assign(next, resolveReferenceSelectionContext(fieldName, reference, record));
  referenceSelectionContext.value = next;
  referenceSelectionSourceIds.value = {
    ...referenceSelectionSourceIds.value,
    [fieldName]: record?.id,
  };
  emit('reference-projections-change', fieldName, referenceDisplayProjections(reference, record));
}

function clearReferenceSelectionContext() {
  referenceSelectionContext.value = {};
  referenceSelectionSourceIds.value = {};
}

function applyMultiPickerSelection(
  fieldName: string,
  records: import('./recordPickerConstraints').RecordPickerRecord[],
) {
  for (const record of records) {
    applyPickerSelection(fieldName, record);
  }
}

function updateEditorField(field: RecordFormFieldState, value: string) {
  try {
    const decoded = decodeEditorValue(field, value);
    clearEditorFieldError(field.fieldName);
    emit('update:field', field.fieldName, decoded);
  } catch (error) {
    invalidEditorInputs.value = { ...invalidEditorInputs.value, [field.fieldName]: value };
    setEditorFieldError(field.fieldName, error instanceof Error ? error.message : 'platform.form.invalid');
  }
}

function decodeEditorValue(field: RecordFormFieldState, value: string): RecordFormFieldValue {
  if (field.controlType === 'richText') {
    if (value && !isValidRichText(value)) throw new Error('platform.rich-text.invalid');
    return value || null;
  }
  if (field.controlType === 'numberInput') {
    const decoded = decodeNumberEditorValue(value, field.valueType);
    if (decoded === undefined && value.trim()) throw new Error('platform.form.number');
    return decoded;
  }
  if (field.controlType === 'dateTimeInput') {
    const decoded = decodeDateTimeLocalEditorValue(value);
    if (decoded === undefined && value.trim()) throw new Error('platform.form.datetime');
    return decoded;
  }
  if (field.fieldControl?.rendererType === 'JSON') {
    try {
      return decodeJsonEditorValue(value);
    } catch {
      throw new Error('platform.form.json');
    }
  }
  return value;
}

function translatedErrors(errors: Record<string, string>) {
  return Object.fromEntries(Object.entries(errors).map(([field, key]) => [field, language.t(key, key)]));
}

function setEditorFieldError(fieldName: string, message: string) {
  editorFieldErrors.value = { ...editorFieldErrors.value, [fieldName]: message };
}

function clearEditorFieldError(fieldName: string) {
  const inputs = { ...invalidEditorInputs.value };
  delete inputs[fieldName];
  invalidEditorInputs.value = inputs;
  if (!editorFieldErrors.value[fieldName]) return;
  const errors = { ...editorFieldErrors.value };
  delete errors[fieldName];
  editorFieldErrors.value = errors;
}

function editorFieldError(field: RecordFormFieldState) {
  return (
    translatedErrors(editorFieldErrors.value)[field.fieldName] ??
    cronFieldError(field) ??
    props.serverErrors?.[field.fieldName] ??
    (!field.readOnly &&
    field.visible &&
    (touchedFields.value[field.fieldName] || props.validationRequestKey > 0)
      ? requiredFieldError(field)
      : undefined) ??
    recordFormInputConstraintError(field, props.record[field.fieldName], language)
  );
}

function cronFieldError(field: RecordFormFieldState) {
  if (field.fieldControl?.alias !== 'cron') return undefined;
  const state = cronFieldValidity.value[field.fieldName];
  return fieldDisabled(field) || !state || state.valid || state.pending
    ? undefined
    : (state.message ??
        language.t('platform.cron.invalid', 'Cron 表达式无效，请检查六个字段；也可使用计划助手生成。'));
}
function validateCronForField(expression: string) {
  if (!props.optionContext) return Promise.reject(new Error('Cron validator requires a module transport'));
  return validateCronExpression(props.optionContext.http, expression);
}

function requiredFieldError(field: RecordFormFieldState) {
  return requiredFieldErrors.value[field.fieldName];
}

function referenceFieldError(field: RecordFormFieldState) {
  const validity = referenceFieldValidity.value[field.fieldName];
  if (
    fieldDisabled(field) ||
    !field.pickerConfig?.provider ||
    field.pickerConfig.mode === 'tree' ||
    (field.controlType !== 'recordPicker' && field.controlType !== 'recordMultiPicker') ||
    !validity ||
    validity.valid
  )
    return undefined;
  return (
    validity.message ??
    language.t('platform.form.complete-selection', '请完成{label}的选择', { label: field.label })
  );
}

function fieldShowsError(field: RecordFormFieldState) {
  return (
    !fieldDisabled(field) &&
    field.visible &&
    Boolean(
      editorFieldError(field) ||
      optionFieldError(field) ||
      dictionaryRendererErrorOf(field) ||
      referenceFieldError(field),
    )
  );
}

function fieldInvalid(field: RecordFormFieldState) {
  return Boolean(
    requiredFieldError(field) ||
    optionFieldError(field) ||
    dictionaryRendererErrorOf(field) ||
    editorFieldError(field) ||
    referenceFieldError(field),
  );
}

/** Required color fields must persist the same default color that the picker presents. */
function initializeRequiredColorFields() {
  for (const field of fieldStates.value) {
    const value = scalarFieldValue(field.fieldName);
    if (field.controlType === 'colorPicker' && field.required && (!value || !value.trim())) {
      emit('update:field', field.fieldName, '#1677FF');
    }
  }
}

function updateSelectField(field: RecordFormFieldState, value: OptionValue | OptionValueList | null) {
  if (Array.isArray(value)) {
    emit('update:field', field.fieldName, value);
    return;
  }
  emit('update:field', field.fieldName, value ?? undefined);
}

function updateOverrideField(field: RecordFormFieldState, value: OptionValue | OptionValueList | null) {
  if (value === INHERIT_OPTION_VALUE || value == null) {
    emit('update:field', field.fieldName, undefined);
    return;
  }
  if (field.valueType === 'BOOLEAN') {
    emit('update:field', field.fieldName, value === 'true');
    return;
  }
  updateSelectField(field, value);
}

function fieldContainerTag(field: RecordFormFieldState) {
  // Composite controls own labelled groups. An implicit label would activate their first input
  // when another part is clicked, redirecting focus and dismissing its dropdown.
  return field.fieldControl?.alias === 'duration_seconds' || field.fieldControl?.alias === 'cron'
    ? 'div'
    : 'label';
}

function groupOf(field: RecordFormFieldState | undefined) {
  return field?.formGroup;
}

function groupStartsAt(field: RecordFormFieldState, index: number) {
  return groupOf(field)?.groupCode !== groupOf(fieldStates.value[index - 1])?.groupCode;
}

function groupEndsAt(field: RecordFormFieldState, index: number) {
  return (
    groupOf(field) != null && groupOf(field)?.groupCode !== groupOf(fieldStates.value[index + 1])?.groupCode
  );
}
</script>

<template>
  <div
    v-if="mode !== 'view' && (codeForms.loading.value || codePolicyError)"
    class="record-form-policy-status"
    :role="codePolicyError ? 'alert' : 'status'"
    aria-live="polite"
  >
    <span :class="{ 'record-form-field-error': codePolicyError }">{{
      codePolicyError || language.t('platform.form.code.loading', '正在读取编号策略…')
    }}</span>
    <UiButton v-if="codePolicyError" type="link" @click="codeForms.retry()">
      {{ language.t('platform.form.retry', '重试') }}
    </UiButton>
  </div>
  <template v-for="(field, index) in fieldStates" :key="`${field.fieldName}:${formSessionKey ?? ''}`">
    <slot name="before-field" :field="field" />
    <template v-if="groupOf(field) && groupStartsAt(field, index)">
      <div v-if="!groupOf(fieldStates[index - 1])" class="record-form-group-divider" aria-hidden="true" />
      <RecordContentSectionHeading
        class="record-form-group-heading"
        :tabindex="layoutTransitionPrefix ? 0 : undefined"
        :data-composer-target="
          layoutTransitionPrefix ? `${layoutTransitionPrefix}:group:${groupOf(field)?.groupCode}` : undefined
        "
        :data-ui-drop-key="
          layoutTransitionPrefix ? `${layoutTransitionPrefix}:group:${groupOf(field)?.groupCode}` : undefined
        "
        :title="groupOf(field)?.title ?? ''"
        :subtitle="groupOf(field)?.subtitle"
        :data-page-composition-layout-key="
          layoutTransitionPrefix ? `${layoutTransitionPrefix}:group:${groupOf(field)?.groupCode}` : undefined
        "
      >
        <template v-if="$slots['group-actions']" #actions>
          <slot name="group-actions" :group="groupOf(field)" />
        </template>
      </RecordContentSectionHeading>
    </template>
    <div
      class="record-form-field-host"
      :class="{
        'record-form-field-host--actions': $slots['field-actions'],
        'record-form-field-host--code': field.businessCode && mode !== 'view',
        'record-form-field-host--code-unlabelled': field.businessCode && mode !== 'view' && !showLabels,
        'record-form-field-full-row': field.columnSpan === 2,
      }"
      :data-page-composition-layout-key="
        $slots['field-actions'] && layoutTransitionPrefix
          ? `${layoutTransitionPrefix}:field:${field.fieldName}`
          : undefined
      "
    >
      <span v-if="$slots['field-actions']" class="record-form-field-actions"
        ><slot name="field-actions" :field="field"
      /></span>
      <div v-if="field.businessCode && mode !== 'view'" class="record-form-code-help">
        <UiHelp :label="`${field.label}：${language.t('platform.form.code.details', '编号说明')}`">
          <div class="record-form-code-details">
            <strong>{{ field.label }}</strong>
            <span v-if="field.businessCode.primary" class="record-form-code-primary">{{
              language.t('platform.form.code.primary', '主编码')
            }}</span>
            <p>{{ codeHint(field) }}</p>
            <p v-if="codeForms.policies.value.get(field.fieldName)?.preview">
              {{ language.t('platform.form.code.candidate', '参考编号') }}：{{
                codeForms.policies.value.get(field.fieldName)?.preview
              }}
            </p>
            <p
              v-if="codeForms.errorOf(field.fieldName)"
              :class="{ 'record-form-field-error': !codeForms.loading.value }"
            >
              {{ codeForms.errorOf(field.fieldName) }}
            </p>
            <UiButton v-if="codeForms.error.value" type="link" @click="codeForms.retry()">
              {{ language.t('platform.form.retry', '重试') }}
            </UiButton>
          </div>
        </UiHelp>
      </div>
      <component
        :is="fieldContainerTag(field)"
        class="record-form-field"
        :data-page-composition-layout-key="
          !$slots['field-actions'] && layoutTransitionPrefix
            ? `${layoutTransitionPrefix}:field:${field.fieldName}`
            : undefined
        "
        :class="{
          'record-form-field--invalid': fieldShowsError(field),
          'record-form-field--code': field.businessCode && mode !== 'view',
          'record-form-field-full-row': field.columnSpan === 2,
          'record-form-field--compact': compact,
          'record-form-field--validation-pulse': validationRequestKey > 0 && fieldInvalid(field),
        }"
        @focusout="touchedFields[field.fieldName] = true"
      >
        <div
          v-if="
            (showLabels && field.controlType !== 'imageFileTransfer') ||
            optionFieldError(field) ||
            (!field.readOnly && editorFieldError(field))
          "
          class="record-form-field-heading"
          :class="{
            'record-form-field-heading--unlabelled': !showLabels || field.controlType === 'imageFileTransfer',
          }"
        >
          <RecordFieldLabel
            v-if="showLabels && field.controlType !== 'imageFileTransfer'"
            :required="field.required"
          >
            {{ field.label }}
          </RecordFieldLabel>
          <div v-if="optionFieldError(field)" class="record-form-field-error">
            <span>{{ optionFieldError(field) }}</span>
            <UiButton
              v-if="optionFieldLoadError(field)"
              type="link"
              :disabled="optionFieldLoading(field)"
              @click="retryOptionField(field)"
            >
              {{ language.t('platform.form.retry', '重试') }}
            </UiButton>
          </div>
          <div v-if="!field.readOnly && editorFieldError(field)" class="record-form-field-error" role="alert">
            {{ editorFieldError(field) }}
          </div>
        </div>
        <div class="record-form-field-control">
          <span v-if="field.calculationPending" class="record-form-field-calculation-pending">
            {{ resolveRecordDetailDisplayValue(field, record) }}</span
          >
          <span
            v-else-if="field.readOnly && field.calculationTiming === 'IMMEDIATE'"
            class="record-form-field-calculation-preview"
          >
            {{
              resolveRecordDetailDisplayValue(field, record, {
                draft: mode !== 'view',
                optionItems: optionFieldItems(field),
              })
            }}
          </span>
          <span
            v-else-if="field.businessCode && field.readOnly && mode !== 'view'"
            class="record-form-code-value"
            :class="{
              'record-form-field-error':
                !codeHasValue(field) && codeStatus(field) && !codeForms.loading.value,
            }"
            role="status"
          >
            <template v-if="codeHasValue(field)">{{ record[field.fieldName] }}</template>
            <template v-else-if="codeStatus(field)">{{ codeStatus(field) }}</template>
            <template v-else-if="codeForms.policies.value.get(field.fieldName)?.preview"
              >{{ language.t('platform.form.code.candidate', '参考编号') }}：{{
                codeForms.policies.value.get(field.fieldName)?.preview
              }}</template
            >
            <template v-else>{{ codeHint(field) }}</template>
          </span>
          <RecordStatusSwitch
            v-else-if="field.controlType === 'enabledStatus'"
            :enabled="enabledStatusFieldValue(field.fieldName)"
            :disabled="fieldDisabled(field)"
            :show-label="false"
            @change="updateField(field.fieldName, $event)"
          />
          <RecordStatusTag
            v-else-if="field.controlType === 'booleanStatus'"
            :enabled="businessBooleanStatusValue(field.fieldName)"
            :enabled-label="field.booleanStatus?.trueLabel"
            :disabled-label="field.booleanStatus?.falseLabel"
            :enabled-tone="field.booleanStatus?.trueTone"
            :disabled-tone="field.booleanStatus?.falseTone"
          />
          <UiSelect
            v-else-if="isOverrideField(field)"
            :invalid="fieldShowsError(field)"
            :value="overrideEditorValue(field)"
            :options="overrideOptions(field)"
            :disabled="fieldDisabled(field)"
            :loading="field.controlType === 'select' && optionFieldLoading(field)"
            :allow-clear="false"
            @update:value="updateOverrideField(field, $event)"
          />
          <UiSwitch
            v-else-if="field.controlType === 'switch'"
            :checked="booleanFieldValue(field.fieldName)"
            :disabled="fieldDisabled(field)"
            @change="updateField(field.fieldName, $event)"
          />
          <template v-else-if="field.controlType === 'recordPicker' && field.pickerConfig">
            <ReferencePicker
              v-if="
                field.pickerConfig.provider &&
                (field.pickerConfig.mode !== 'tree' || !field.pickerConfig.scopedTree)
              "
              :invalid="fieldShowsError(field)"
              :value="recordPickerFieldValue(field.fieldName)"
              :provider="field.pickerConfig.provider"
              :reload-key="field.pickerConfig.reloadKey"
              :mode="field.referencePickerPresentation"
              :columns="field.pickerConfig.columns"
              :placeholder="field.placeholder"
              :disabled="fieldDisabled(field)"
              :allow-clear="field.pickerConfig.allowClear"
              @update:value="updateField(field.fieldName, $event)"
              @select="applyReferencePickerSelection(field.fieldName, $event)"
              @validity-change="referenceFieldValidity[field.fieldName] = $event"
              @selection-resolved="updateReferencePickerSelectionContext(field.fieldName, $event)"
            />
            <RecordPicker
              v-else
              :invalid="fieldShowsError(field)"
              :value="recordPickerFieldValue(field.fieldName)"
              :context="field.pickerConfig.context"
              :load-options="field.pickerConfig.loadOptions"
              :load-page="field.pickerConfig.loadPage"
              :load-tree="field.pickerConfig.loadTree"
              :resolve-options="field.pickerConfig.resolveOptions"
              :reload-key="field.pickerConfig.reloadKey"
              :mode="field.pickerConfig.mode"
              :placeholder="field.placeholder"
              :disabled="fieldDisabled(field)"
              :allow-clear="field.pickerConfig.allowClear"
              :constraints="field.pickerConfig.constraints"
              :title-of="field.pickerConfig.titleOf"
              :description-of="field.pickerConfig.descriptionOf"
              :filter-option="field.pickerConfig.filterOption"
              @update:value="updateField(field.fieldName, $event)"
              @select="applyPickerSelection(field.fieldName, $event)"
              @selection-resolved="updateReferenceSelectionContext(field.fieldName, $event)"
            />
            <div v-if="field.pickerConfig.scopedTree" class="record-form-scoped-tree-trigger">
              <UiButton
                size="small"
                :disabled="fieldDisabled(field) || field.pickerConfig.scopedTree.disabled"
                @click="openScopedTreePicker(field)"
              >
                {{ language.t('platform.form.expand', '展开选择') }}
              </UiButton>
              <small v-if="field.pickerConfig.scopedTree.unavailableMessage">
                {{ field.pickerConfig.scopedTree.unavailableMessage }}
              </small>
              <ScopedTreePicker
                :ref="
                  (picker) => bindScopedTreePicker(field.fieldName, picker as ScopedTreePickerHandle | null)
                "
                input-hidden
                :value="recordPickerFieldValue(field.fieldName)"
                :provider="field.pickerConfig.scopedTree.provider"
                :title="field.pickerConfig.scopedTree.title ?? field.label"
                :disabled="fieldDisabled(field) || field.pickerConfig.scopedTree.disabled"
                @update:value="updateField(field.fieldName, $event)"
                @select="applyPickerSelection(field.fieldName, $event)"
              />
            </div>
          </template>
          <ReferencePicker
            v-else-if="
              field.controlType === 'recordMultiPicker' &&
              field.pickerConfig?.provider &&
              (field.pickerConfig.mode !== 'tree' || !field.pickerConfig.scopedTree)
            "
            :invalid="fieldShowsError(field)"
            :value="stringArrayFieldValue(field.fieldName)"
            :provider="field.pickerConfig.provider"
            :reload-key="field.pickerConfig.reloadKey"
            multiple
            :mode="field.referencePickerPresentation"
            :columns="field.pickerConfig.columns"
            :placeholder="field.placeholder"
            :disabled="fieldDisabled(field)"
            :allow-clear="field.pickerConfig.allowClear"
            @update:value="updateField(field.fieldName, $event)"
            @select="applyReferencePickerSelection(field.fieldName, $event)"
            @validity-change="referenceFieldValidity[field.fieldName] = $event"
          />
          <RecordMultiPicker
            v-else-if="field.controlType === 'recordMultiPicker' && field.pickerConfig"
            :invalid="fieldShowsError(field)"
            :value="stringArrayFieldValue(field.fieldName)"
            :context="field.pickerConfig.context"
            :load-options="field.pickerConfig.loadOptions"
            :load-page="field.pickerConfig.loadPage"
            :load-tree="field.pickerConfig.loadTree"
            :resolve-options="field.pickerConfig.resolveOptions"
            :reload-key="field.pickerConfig.reloadKey"
            :mode="field.pickerConfig.mode"
            :placeholder="field.placeholder"
            :disabled="fieldDisabled(field)"
            :allow-clear="field.pickerConfig.allowClear"
            :constraints="field.pickerConfig.constraints"
            :title-of="field.pickerConfig.titleOf"
            :description-of="field.pickerConfig.descriptionOf"
            :filter-option="field.pickerConfig.filterOption"
            @update:value="updateField(field.fieldName, $event)"
            @select="applyMultiPickerSelection(field.fieldName, $event)"
          />
          <DictionaryPicker
            v-else-if="dictionaryPickerMode(field)"
            :invalid="fieldShowsError(field)"
            :value="dictionaryPickerValue(field.fieldName)"
            :items="optionFieldItems(field)"
            :selection-mode="field.optionSelectionMode ?? 'SINGLE'"
            :mode="dictionaryPickerMode(field)!"
            :title="language.t('platform.form.select', '选择{label}', { label: field.label })"
            :placeholder="field.placeholder ?? language.t('platform.form.search-select', '搜索并选择')"
            :disabled="fieldDisabled(field) || optionFieldLoading(field)"
            :allow-clear="!field.required"
            @update:value="updateDictionaryPickerValue(field, $event)"
            @validity-change="dictionaryFieldValidity[field.fieldName] = $event"
          />
          <DictionaryRadioGroup
            v-else-if="field.controlType === 'dictionaryRadioGroup'"
            :value="dictionaryRadioValue(field.fieldName)"
            :items="optionFieldItems(field)"
            :max-options="field.fieldControl?.properties?.maxOptions"
            :disabled="
              fieldDisabled(field) || optionFieldLoading(field) || Boolean(dictionaryRendererErrorOf(field))
            "
            @update:value="updateSelectField(field, $event ?? null)"
          />
          <SingleImageFileReferenceField
            v-else-if="
              field.controlType === 'imageFileTransfer' &&
              field.fileReference &&
              resolvedFileTransferContext()
            "
            :label="field.label"
            :required="field.required"
            :value="record[field.fieldName]"
            :record="record"
            :context="resolvedFileTransferContext()!"
            :definition="field.fileReference"
            :upload-hint="imageUploadHintOf?.(field.fieldName, field)"
            :upload-advisory="imageUploadAdvisoryOf?.(field.fieldName, field)"
            :form-session-key="formSessionKey"
            :disabled="fieldDisabled(field)"
            :disabled-hint="field.disabledHint"
            @update:value="updateField(field.fieldName, $event)"
            @update:record-id="updateField('id', $event)"
          />
          <RecordFileReferenceTransfer
            v-else-if="
              field.controlType === 'fileTransfer' && field.fileReference && resolvedFileTransferContext()
            "
            :value="record[field.fieldName]"
            :record="record"
            :context="resolvedFileTransferContext()!"
            :definition="field.fileReference"
            :form-session-key="formSessionKey"
            :disabled="fieldDisabled(field)"
            :disabled-hint="field.disabledHint"
            @update:value="updateField(field.fieldName, $event)"
            @update:record-id="updateField('id', $event)"
          />
          <UiTreeSelect
            v-else-if="field.controlType === 'select' && optionFieldIsTree(field)"
            :invalid="fieldShowsError(field)"
            :value="optionFieldValue(field.fieldName)"
            :tree-data="optionFieldTree(field)"
            :mode="optionFieldMultiple(field) ? 'multiple' : undefined"
            :placeholder="field.placeholder"
            :disabled="fieldDisabled(field)"
            :allow-clear="!field.required"
            :loading="optionFieldLoading(field)"
            @update:value="updateSelectField(field, $event)"
          />
          <UiSelect
            v-else-if="
              field.controlType === 'select' && (field.hasOption || optionFieldOptions(field).length > 0)
            "
            :invalid="fieldShowsError(field)"
            :value="optionFieldValue(field.fieldName)"
            :options="optionFieldOptions(field)"
            :mode="optionFieldMultiple(field) ? 'multiple' : undefined"
            :placeholder="field.placeholder"
            :disabled="fieldDisabled(field)"
            :allow-clear="!field.required"
            :loading="optionFieldLoading(field)"
            @update:value="updateSelectField(field, $event)"
          />
          <CronExpressionInput
            v-else-if="field.controlType === 'input' && field.fieldControl?.alias === 'cron'"
            :value="record[field.fieldName] == null ? undefined : String(record[field.fieldName])"
            :validator="validateCronForField"
            :disabled="fieldDisabled(field)"
            :invalid="fieldShowsError(field)"
            :aria-label="field.label"
            :show-feedback="false"
            @update:value="updateField(field.fieldName, $event)"
            @validity-change="cronFieldValidity[field.fieldName] = $event"
          />
          <template v-else-if="field.controlType === 'richText'">
            <template v-if="mode === 'view' || field.readOnly">
              <RichTextContent
                v-if="editorFieldValue(field)"
                :body="editorFieldValue(field) ?? ''"
                :body-format="richTextDocumentFormat(editorFieldValue(field) ?? '')"
                :read-image="recordRichTextReader(richTextImageContext(field), record.id, field.fieldName)"
              />
              <span v-else>-</span>
            </template>
            <RecordRichTextEditor
              v-else
              :value="editorFieldValue(field) ?? ''"
              :label="field.label"
              :required="field.required"
              :invalid="fieldShowsError(field)"
              :disabled="fieldDisabled(field)"
              :placeholder="field.placeholder"
              :record="record"
              :field-name="field.fieldName"
              :context="richTextImageContext(field)"
              :session-key="formSessionKey"
              :creating="mode === 'create'"
              @update:value="updateEditorField(field, $event)"
              @update:record-id="updateField('id', $event)"
              @images-unsettled="unsettledRichText[field.fieldName] = $event"
            />
          </template>
          <UiTextArea
            v-else-if="field.controlType === 'textarea'"
            :invalid="fieldShowsError(field)"
            :value="editorFieldValue(field)"
            :disabled="fieldDisabled(field)"
            :placeholder="field.placeholder"
            @update:value="updateEditorField(field, $event)"
          />
          <DurationSecondsInput
            v-else-if="
              field.controlType === 'numberInput' && field.fieldControl?.alias === 'duration_seconds'
            "
            :value="record[field.fieldName]"
            :aria-label="field.label"
            :disabled="fieldDisabled(field)"
            :invalid="fieldShowsError(field)"
            @update:value="updateField(field.fieldName, $event)"
            @error-change="
              $event ? setEditorFieldError(field.fieldName, $event) : clearEditorFieldError(field.fieldName)
            "
          />
          <UiInput
            v-else-if="field.controlType === 'numberInput'"
            :invalid="fieldShowsError(field)"
            :value="editorFieldValue(field)"
            type="number"
            step="any"
            :disabled="fieldDisabled(field)"
            :placeholder="field.placeholder"
            @update:value="updateEditorField(field, $event)"
          />
          <UiInput
            v-else-if="field.controlType === 'dateInput'"
            :invalid="fieldShowsError(field)"
            :value="editorFieldValue(field)"
            type="date"
            :disabled="fieldDisabled(field)"
            :placeholder="field.placeholder"
            @update:value="updateEditorField(field, $event)"
          />
          <UiInput
            v-else-if="field.controlType === 'dateTimeInput'"
            :invalid="fieldShowsError(field)"
            :value="editorFieldValue(field)"
            type="datetime-local"
            step="1"
            :disabled="fieldDisabled(field)"
            :placeholder="field.placeholder"
            @update:value="updateEditorField(field, $event)"
          />
          <UiColorPicker
            v-else-if="field.controlType === 'colorPicker'"
            :value="scalarFieldValue(field.fieldName)"
            :disabled="fieldDisabled(field)"
            @update:value="updateField(field.fieldName, $event)"
          />
          <FileSizeText
            v-else-if="field.valuePresentation === 'FILE_SIZE'"
            :value="fileSizeValue(field.fieldName)"
          />
          <div
            v-else-if="field.controlType === 'unsupported'"
            class="record-form-field-diagnostic"
            role="alert"
          >
            {{ field.rendererDiagnostic }}
          </div>
          <UiInput
            v-else
            :invalid="fieldShowsError(field)"
            :value="scalarFieldValue(field.fieldName)"
            :type="field.fieldControl?.alias === 'password' ? 'password' : 'text'"
            :disabled="fieldDisabled(field)"
            :placeholder="field.placeholder"
            @update:value="updateField(field.fieldName, $event)"
          />
          <div
            v-if="
              field.businessCode &&
              (!field.readOnly || codeHasValue(field)) &&
              mode !== 'view' &&
              codeStatus(field)
            "
            :class="{ 'record-form-field-error': !codeForms.loading.value }"
            role="status"
          >
            {{ codeStatus(field) }}
          </div>
        </div>
      </component>
      <RecordContentSourceField
        v-if="field.content && field.content.policy !== 'KEEP_ORIGINAL'"
        :record="record"
        :field-name="field.fieldName"
        :content="field.content"
        :context="optionContext"
        :relation="contentRelation"
        :mode="mode"
        :disabled="disabled || field.readOnly"
        :session-key="formSessionKey"
        :compact="compact"
        @change="emit('update:field', '$contentLanguages', $event as unknown as RecordFormFieldValue)"
      />
    </div>
    <slot name="after-field" :field="field" />
    <div v-if="groupEndsAt(field, index)" class="record-form-group-divider" aria-hidden="true" />
  </template>
</template>

<style scoped>
.record-form-policy-status {
  grid-column: 1 / -1;
}

.record-form-field-host {
  display: grid;
  align-content: start;
  gap: 8px;
  min-width: 0;
}
.record-form-field-host--actions,
.record-form-field-host--code {
  position: relative;
}
.record-form-code-help {
  position: absolute;
  inset-inline-end: 0;
  top: 0;
  z-index: 1;
}
.record-form-field-host--actions > .record-form-code-help {
  inset-inline-end: 26px;
}
.record-form-field--code .record-form-field-heading,
.record-form-field-host--code-unlabelled > .record-form-field {
  padding-inline-end: 30px;
}
.record-form-field-host--actions.record-form-field-host--code-unlabelled > .record-form-field {
  padding-inline-end: 56px;
}
.record-form-field-host--actions > .record-form-field {
  padding-inline-end: 26px;
}
.record-form-field-actions {
  position: absolute;
  inset-inline-end: 0;
  top: 0;
  z-index: 1;
}

.record-form-field {
  display: grid;
  align-content: start;
  gap: var(--muyun-record-form-label-gap, 6px);
  color: var(--muyun-text-muted);
  font-size: var(--muyun-font-size-body, 13px);
  line-height: var(--muyun-line-height-body, 21px);
}

.record-form-field-heading {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 2px 12px;
  min-width: 0;
}
.record-form-field-heading > .record-field-label {
  flex: 0 0 auto;
  max-width: 100%;
}
.record-form-field-heading > .record-form-field-error {
  flex: 1 1 auto;
  justify-content: flex-end;
  text-align: right;
  overflow-wrap: anywhere;
  min-width: 0;
}
.record-form-field-heading--unlabelled {
  order: 1;
}
.record-form-field-heading--unlabelled > .record-form-field-error {
  justify-content: flex-start;
  text-align: left;
}

.record-form-field-full-row {
  grid-column: 1 / -1;
}

.record-form-field--compact {
  gap: 2px;
  min-width: 120px;
}

.record-form-group-divider {
  grid-column: 1 / -1;
  height: 1px;
  margin: 4px 0 0;
  background: var(--muyun-border-subtle);
}

.record-form-group-heading {
  grid-column: 1 / -1;
}

.record-form-field-error {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--muyun-danger-base);
  font-size: var(--muyun-font-size-helper, 12px);
  line-height: var(--muyun-line-height-helper, 18px);
}

.record-form-field-calculation-preview {
  display: inline-block;
  padding: 5px 11px;
}

.record-form-field-control {
  position: relative;
  min-width: 0;
}

.record-form-scoped-tree-trigger {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}

.record-form-scoped-tree-trigger small {
  color: var(--muyun-text-secondary);
  font-size: var(--muyun-font-size-helper, 12px);
  line-height: var(--muyun-line-height-helper, 18px);
}

.record-form-field-control :deep(.ant-select),
.record-form-field-control :deep(.ant-picker) {
  width: 100%;
}

.record-form-field--validation-pulse .record-form-field-control::after {
  position: absolute;
  z-index: 1;
  inset: 0;
  border: 1px solid transparent;
  border-radius: var(--muyun-radius-control, 4px);
  content: '';
  pointer-events: none;
  animation: record-form-validation-pulse 720ms ease-out;
}

@keyframes record-form-validation-pulse {
  25%,
  75% {
    border-color: var(--muyun-danger-base);
    box-shadow: 0 0 0 2px var(--muyun-danger-soft);
  }
}

.record-form-field-diagnostic {
  border: 1px solid var(--muyun-danger-base);
  border-radius: 4px;
  color: var(--muyun-danger-base);
  line-height: 1.5;
  padding: 8px 10px;
}

@media (max-width: 720px) {
}
.record-form-code-primary {
  margin-inline-start: 6px;
  font-size: 11px;
  color: var(--muyun-text-muted);
}
.record-form-code-details {
  max-width: min(300px, calc(100vw - 48px));
  overflow-wrap: anywhere;
  line-height: 1.6;
}
.record-form-code-details p {
  margin: 6px 0 0;
}
.record-form-code-value {
  min-height: 30px;
  display: flex;
  align-items: center;
  overflow-wrap: anywhere;
}
</style>
