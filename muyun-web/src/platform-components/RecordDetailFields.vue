<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { UiSwitch } from '@muyun/vue-ui-antdv';
import RichTextContent from './RichTextContent.vue';
import type { OptionItemDescriptor } from '@muyun/web-contracts';
import { richTextDocumentFormat } from './richTextDocument';
import { recordRichTextReader } from './recordRichTextImages';
import type { ModuleContext } from '@muyun/web-core';
import { useLanguageContext } from '@muyun/web-core';
import RecordStatusTag from './RecordStatusTag.vue';
import RecordContentSourceField from './RecordContentSourceField.vue';
import RecordContentSectionHeading from './RecordContentSectionHeading.vue';
import RecordImageFileReferencePreview from './RecordImageFileReferencePreview.vue';
import FileSizeText from './FileSizeText.vue';
import {
  resolveRecordFormFieldNames,
  resolveRecordFormFieldState,
  resolveRecordBooleanStatusValue,
  type RecordFormFieldDescriptor,
  type RecordFormFieldFallback,
  type RecordFormFieldState,
  type RecordFormRecord,
} from './recordFormFieldModel';
import { resolveRecordDetailDisplayValue, type RecordDetailDisplayResolver } from './recordDetailFieldModel';
import { loadOptionFieldItems } from './optionFieldOptionCache';
import ReadonlyReferenceValue from './ReadonlyReferenceValue.vue';
import { readonlyReferenceSummaryOf } from './readonlyReferenceDisplay';

defineOptions({ name: 'RecordDetailFields' });
const language = useLanguageContext();

const props = withDefaults(
  defineProps<{
    record: RecordFormRecord;
    fieldNames?: string[];
    excludeFieldNames?: string[];
    fields?: Map<string, RecordFormFieldDescriptor>;
    fallback?: Record<string, RecordFormFieldFallback>;
    optionContext?: ModuleContext<unknown>;
    contentRelation?: import('@muyun/web-core').BusinessContentRelationScope;
    fileTransferContext?: ModuleContext<unknown>;
    displayOf?: RecordDetailDisplayResolver;
    emptyText?: string;
    /**
     * Enables field-level inspection without changing the default read-only detail surface.
     * Consumers receive the stable descriptor fieldName rather than reconstructing it from DOM.
     */
    interactionMode?: 'none' | 'selectable';
    selectedFieldName?: string;
    /** Stable DOM keys for a parent-owned layout transition; absent in ordinary detail surfaces. */
    layoutTransitionPrefix?: string;
  }>(),
  {
    fieldNames: undefined,
    fields: undefined,
    excludeFieldNames: () => [],
    fallback: () => ({}),
    optionContext: undefined,
    fileTransferContext: undefined,
    displayOf: undefined,
    emptyText: '-',
    interactionMode: 'none',
    selectedFieldName: undefined,
    layoutTransitionPrefix: undefined,
  },
);

const emit = defineEmits<{
  select: [fieldName: string];
  configure: [fieldName: string];
}>();

const resolvedFieldNames = computed(
  () =>
    props.fieldNames ??
    resolveRecordFormFieldNames(props.fields, props.fallback, { exclude: props.excludeFieldNames }),
);

const fieldStates = computed<RecordFormFieldState[]>(() =>
  resolvedFieldNames.value.map(fieldState).filter((field) => field.visible),
);
const optionItems = ref<Record<string, OptionItemDescriptor[]>>({});

onMounted(() => void loadOptionFields());
watch(
  () => [props.fields, props.optionContext],
  () => void loadOptionFields(true),
);

function fieldState(fieldName: string): RecordFormFieldState {
  return resolveRecordFormFieldState(fieldName, {
    fields: props.fields,
    fallback: props.fallback,
    record: props.record,
  });
}

function statusFieldValue(field: RecordFormFieldState) {
  const value = props.record[field.fieldName];
  return field.controlType === 'booleanStatus' ? resolveRecordBooleanStatusValue(value) : value !== false;
}

function displayValue(field: RecordFormFieldState) {
  return resolveRecordDetailDisplayValue(field, props.record, {
    displayOf: props.displayOf,
    emptyText: props.emptyText,
    optionItems: optionItems.value[field.fieldName],
    language,
    originalValue: Boolean(props.optionContext && field.content && field.content.policy !== 'KEEP_ORIGINAL'),
  });
}

function hasCustomDisplayValue(field: RecordFormFieldState) {
  const value = props.displayOf?.(field.fieldName, props.record[field.fieldName], props.record, field);
  return value !== undefined && value !== null && value !== '';
}

function hasOptionTitle(field: RecordFormFieldState) {
  const value = field.optionTitleField ? props.record[field.optionTitleField] : undefined;
  return value !== undefined && value !== null && value !== '';
}

let optionLoadRevision = 0;
async function loadOptionFields(forceRefresh = false) {
  const revision = ++optionLoadRevision;
  if (!props.optionContext || !props.fields) return;
  const context = props.optionContext;
  const fields = props.fields;
  for (const field of props.fields.values()) {
    if (!field.option || field.option.inlineItems?.length) continue;
    try {
      const items = await loadOptionFieldItems(
        context,
        field.fieldRef.fieldName,
        undefined,
        context.moduleAlias,
        forceRefresh,
      );
      if (revision !== optionLoadRevision || props.optionContext !== context || props.fields !== fields)
        return;
      optionItems.value = {
        ...optionItems.value,
        [field.fieldRef.fieldName]: items,
      };
    } catch {
      // Keep the raw value as a safe fallback; the editable form exposes a retry affordance.
    }
  }
}

function colorValue(field: RecordFormFieldState) {
  const value = props.record[field.fieldName];
  return typeof value === 'string' && /^#[0-9A-F]{6}$/i.test(value) ? value : undefined;
}

function fileSizeValue(field: RecordFormFieldState) {
  const value = props.record[field.fieldName];
  return typeof value === 'number' || typeof value === 'string' || typeof value === 'bigint'
    ? value
    : undefined;
}

function isInteractiveField(field: RecordFormFieldState) {
  return props.interactionMode === 'selectable' && field.fieldName;
}

function selectField(field: RecordFormFieldState) {
  if (isInteractiveField(field)) emit('select', field.fieldName);
}

function configureField(field: RecordFormFieldState) {
  if (isInteractiveField(field)) emit('configure', field.fieldName);
}
function groupStartsAt(index: number) {
  const group = fieldStates.value[index]?.formGroup;
  return group && group.groupCode !== fieldStates.value[index - 1]?.formGroup?.groupCode;
}

function groupEndsAt(index: number) {
  const group = fieldStates.value[index]?.formGroup;
  return group && group.groupCode !== fieldStates.value[index + 1]?.formGroup?.groupCode;
}
</script>

<template>
  <div class="record-detail-fields">
    <template v-for="(field, index) in fieldStates" :key="field.fieldName">
      <slot name="before-field" :field="field" />
      <template v-if="groupStartsAt(index)">
        <div
          v-if="!fieldStates[index - 1]?.formGroup"
          class="record-detail-group-divider"
          aria-hidden="true"
        />
        <RecordContentSectionHeading
          class="record-detail-group-heading"
          :title="field.formGroup?.title ?? ''"
          :subtitle="field.formGroup?.subtitle"
          :tabindex="layoutTransitionPrefix ? 0 : undefined"
          :data-composer-target="
            layoutTransitionPrefix
              ? `${layoutTransitionPrefix}:group:${field.formGroup?.groupCode}`
              : undefined
          "
          :data-ui-drop-key="
            layoutTransitionPrefix
              ? `${layoutTransitionPrefix}:group:${field.formGroup?.groupCode}`
              : undefined
          "
          :data-page-composition-layout-key="
            layoutTransitionPrefix
              ? `${layoutTransitionPrefix}:group:${field.formGroup?.groupCode}`
              : undefined
          "
        >
          <template v-if="$slots['group-actions']" #actions
            ><slot name="group-actions" :group="field.formGroup"
          /></template>
        </RecordContentSectionHeading>
      </template>
      <div
        class="record-detail-field"
        :class="{
          'record-detail-field-full-row': field.columnSpan === 2,
          'record-detail-field--interactive': isInteractiveField(field),
          'record-detail-field--selected': isInteractiveField(field) && selectedFieldName === field.fieldName,
        }"
        :data-field-name="field.fieldName"
        :data-page-composition-layout-key="
          layoutTransitionPrefix ? `${layoutTransitionPrefix}:field:${field.fieldName}` : undefined
        "
        :role="isInteractiveField(field) ? 'button' : undefined"
        :tabindex="isInteractiveField(field) ? 0 : undefined"
        @click="selectField(field)"
        @dblclick="configureField(field)"
        @keydown.enter="selectField(field)"
        @keydown.space.prevent="configureField(field)"
      >
        <slot name="field-actions" :field="field" />
        <dl class="record-detail-field-values">
          <dt>{{ field.label }}</dt>
          <dd>
            <RecordStatusTag
              v-if="field.controlType === 'enabledStatus' || field.controlType === 'booleanStatus'"
              :enabled="statusFieldValue(field)"
              :enabled-label="field.booleanStatus?.trueLabel"
              :disabled-label="field.booleanStatus?.falseLabel"
              :enabled-tone="field.booleanStatus?.trueTone"
              :disabled-tone="field.booleanStatus?.falseTone"
            />
            <UiSwitch
              v-else-if="field.controlType === 'switch'"
              :checked="props.record[field.fieldName] === true"
              disabled
            />
            <RecordImageFileReferencePreview
              v-else-if="
                field.controlType === 'imageFileTransfer' && field.fileReference && fileTransferContext
              "
              :value="props.record[field.fieldName]"
              :record="props.record"
              :context="fileTransferContext"
              :definition="field.fileReference"
            />
            <span v-else-if="field.controlType === 'colorPicker'" class="record-color-value">
              <i :style="{ backgroundColor: colorValue(field) }" aria-hidden="true" />
              {{ displayValue(field) }}
            </span>
            <FileSizeText
              v-else-if="field.valuePresentation === 'FILE_SIZE'"
              :value="fileSizeValue(field)"
              :empty-text="props.emptyText"
            />
            <ReadonlyReferenceValue
              v-else-if="field.reference && !hasCustomDisplayValue(field) && !hasOptionTitle(field)"
              :reference="field.reference"
              :value="props.record[field.fieldName]"
              :summary="readonlyReferenceSummaryOf(props.record, field.referenceTitleField, language)"
              :empty-text="props.emptyText"
            />
            <RecordContentSourceField
              v-else-if="field.content && field.content.policy !== 'KEEP_ORIGINAL'"
              :record="record"
              :field-name="field.fieldName"
              :content="field.content"
              :context="optionContext"
              :relation="contentRelation"
              mode="view"
              :display-text="displayValue(field)"
            />
            <RichTextContent
              v-else-if="
                field.controlType === 'richText' && !hasCustomDisplayValue(field) && record[field.fieldName]
              "
              :body="String(record[field.fieldName])"
              :body-format="richTextDocumentFormat(String(record[field.fieldName]))"
              :read-image="
                contentRelation
                  ? undefined
                  : recordRichTextReader(fileTransferContext ?? optionContext, record.id, field.fieldName)
              "
            />
            <span v-else>{{ displayValue(field) }}</span>
          </dd>
        </dl>
      </div>
      <div v-if="groupEndsAt(index)" class="record-detail-group-divider" aria-hidden="true" />
    </template>
    <slot name="after-fields" />
  </div>
</template>

<style scoped>
.record-detail-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 18px;
  margin: 0;
}

.record-detail-field-values {
  margin: 0;
}
.record-detail-group-heading,
.record-detail-group-divider {
  grid-column: 1 / -1;
}
.record-detail-group-divider {
  height: 1px;
  margin: 4px 0 0;
  background: var(--muyun-border-subtle);
}

.record-detail-field {
  min-width: 0;
}

.record-detail-field-full-row {
  grid-column: 1 / -1;
}

.record-detail-field--interactive {
  cursor: pointer;
  outline: 1px solid transparent;
  outline-offset: 2px;
}

.record-detail-field--interactive:hover,
.record-detail-field--interactive:focus-visible,
.record-detail-field--selected {
  outline: 2px solid var(--muyun-primary);
  background: var(--muyun-primary-surface, var(--muyun-hover));
}

dt {
  color: var(--muyun-text-muted);
  font-size: var(--muyun-font-size-body, 13px);
  line-height: var(--muyun-line-height-body, 21px);
}

dd {
  overflow-wrap: anywhere;
  margin: 4px 0 0;
  color: var(--muyun-text-body);
  font-size: var(--muyun-font-size-body, 13px);
  line-height: var(--muyun-line-height-body, 21px);
}

.record-color-value {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.record-color-value i {
  width: 14px;
  height: 14px;
  border: 1px solid rgb(15 23 42 / 18%);
  border-radius: 50%;
}

@media (max-width: 900px) {
  .record-detail-fields {
    grid-template-columns: 1fr;
  }
}
</style>
