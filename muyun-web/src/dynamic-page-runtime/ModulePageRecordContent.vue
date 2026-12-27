<script setup lang="ts">
import { computed, ref } from 'vue';
import { userFacingErrorMessage, type AppError } from '@muyun/web-core';
import { recordSaveFieldErrors } from './recordSaveFeedback';
import { useLanguageContext } from '@muyun/web-core';
import type { OptionItemDescriptor } from '@muyun/web-contracts';
import {
  RecordDetailExtensionSection,
  RecordDetailFields,
  WorkflowRecordPanel,
  RecordMetaSection,
  type QueryListRecord,
  type RecordFormFieldPickerConfig,
  type RecordFormFieldValue,
  type RecordFormRecord,
  type RecordFormFieldDescriptor,
} from '@muyun/platform-components';
import type { HttpClient, ModuleContext } from '@muyun/web-core';
import type { ResolvedDetailRelationDescriptor, ResolvedModuleUiDescriptor } from '@muyun/web-contracts';
import type {
  ModulePageDetailSection,
  ModulePageDetailSectionContext,
  ModulePageFormContribution,
  ModulePageFormFieldPolicy,
} from './modulePageEnhancements';
import ModulePageDetailRelations from './ModulePageDetailRelations.vue';
import { CreateOrganizationField } from '@muyun/platform-components';
import type { CreateOrganizationState } from '@muyun/platform-components';
import RecordFormSurface from './RecordFormSurface.vue';

const language = useLanguageContext();

defineOptions({ name: 'ModulePageRecordContent' });

const props = defineProps<{
  context: ModuleContext<QueryListRecord>;
  /** Neutral transport for reference target modules. */
  crossModuleHttp?: HttpClient;
  mode: 'view' | 'edit' | 'create';
  record: QueryListRecord;
  selectedRecord?: QueryListRecord;
  detailDisplayFields: Map<string, RecordFormFieldDescriptor>;
  formFields: Map<string, RecordFormFieldDescriptor>;
  formSessionKey: number;
  createOrganization?: CreateOrganizationState;
  validationRequestKey: number;
  pickerConfigs: Record<string, RecordFormFieldPickerConfig>;
  saving?: boolean;
  saveError?: AppError;
  uiDescriptor?: ResolvedModuleUiDescriptor;
  relations: ResolvedDetailRelationDescriptor[];
  relationsAvailable: boolean;
  relationReloadKey: number;
  showSystemInfo: boolean;
  extensionSections: ModulePageDetailSection[];
  detailSectionContext(record: QueryListRecord): ModulePageDetailSectionContext;
  formContributions?: readonly ModulePageFormContribution[];
  formFieldPolicies?: readonly ModulePageFormFieldPolicy[];
}>();

const emit = defineEmits<{
  'select-organization': [id: string];
  'reload-organizations': [];
  'update:field': [fieldName: string, value: RecordFormFieldValue];
  'validity-change': [validity: { valid: boolean; pending?: boolean }];
  'reference-display-change': [
    fieldName: string,
    candidates: readonly import('@muyun/platform-components').ReferencePickerCandidate[],
  ];
  'children-change': [
    relationField: string,
    records: QueryListRecord[],
    displayRecords: QueryListRecord[],
    options: Record<string, OptionItemDescriptor[]>,
  ];
  'relations-validity-change': [valid: boolean];
  'workflow-interaction-change': [state: { editing: boolean; busy: boolean; dirty: boolean }];
  'workflow-changed': [];
}>();

const serverFieldErrors = computed(() => recordSaveFieldErrors(props.saveError, props.formFields, language));
const saveErrorMessage = computed(() =>
  props.saveError ? userFacingErrorMessage(props.saveError, language) : undefined,
);
const childErrorLocations = computed(
  () =>
    props.saveError?.targets.flatMap((target) => {
      if (target.rowIndex == null || !target.relationAlias) return [];
      const relation = props.relations.find(
        (candidate) =>
          candidate.code === target.relationAlias || candidate.embeddedField === target.relationAlias,
      );
      if (!relation) return [];
      const field = relation.listProjection?.fields.find(
        (candidate) => candidate.fieldName === target.fieldName,
      );
      return [
        language.t('platform.form.server-error-row', '{relation}第 {row} 行：{field}', {
          relation: relation.title,
          row: target.rowIndex + 1,
          field: field?.title ?? target.fieldName ?? '',
        }),
      ];
    }) ?? [],
);
const workflowPanel = ref<{ mayLeave: () => Promise<boolean> }>();
defineExpose({ mayLeave: () => workflowPanel.value?.mayLeave() ?? Promise.resolve(true) });

function updateField(fieldName: string, value: RecordFormFieldValue) {
  emit('update:field', fieldName, value);
}

function updateChildren(
  relationField: string,
  records: QueryListRecord[],
  displayRecords: QueryListRecord[],
  options: Record<string, OptionItemDescriptor[]>,
) {
  emit('children-change', relationField, records, displayRecords, options);
}
</script>

<template>
  <template v-if="mode === 'view'">
    <RecordDetailFields
      :record="record as RecordFormRecord"
      :fields="detailDisplayFields"
      :option-context="context"
      :file-transfer-context="context"
      :exclude-field-names="['enabled']"
    />
    <WorkflowRecordPanel
      ref="workflowPanel"
      @interaction-change="emit('workflow-interaction-change', $event)"
      v-if="
        record.id &&
        (context.abilities.has('workflow') === true || context.abilities.has('approval') === true)
      "
      :context="context"
      :record-id="String(record.id)"
      @changed="emit('workflow-changed')"
    />
    <RecordDetailExtensionSection
      v-for="section in extensionSections"
      :key="section.key"
      :title="section.titleKey ? language.t(section.titleKey, section.title) : section.title"
      :subtitle="section.subtitle"
    >
      <template v-if="section.subtitleComponent" #subtitle>
        <component :is="section.subtitleComponent" :context="detailSectionContext(record)" />
      </template>
      <component :is="section.component" :context="detailSectionContext(record)" />
    </RecordDetailExtensionSection>
  </template>
  <div v-if="mode !== 'view' && saveError" class="module-record-save-error" role="alert">
    {{ saveErrorMessage }}
    <ul v-if="childErrorLocations.length">
      <li v-for="location in childErrorLocations" :key="location">{{ location }}</li>
    </ul>
    <small v-if="saveError.traceId">{{ saveError.traceId }}</small>
  </div>
  <CreateOrganizationField
    v-if="mode === 'create' && createOrganization"
    :state="createOrganization"
    :disabled="saving"
    @select="emit('select-organization', $event)"
    @retry="emit('reload-organizations')"
  />
  <RecordFormSurface
    v-if="mode !== 'view'"
    :server-errors="serverFieldErrors"
    :record="record as RecordFormRecord"
    :fields="formFields"
    :mode="mode"
    :form-session-key="formSessionKey"
    :validation-request-key="validationRequestKey"
    :option-context="context"
    :file-transfer-context="context"
    :picker-configs="pickerConfigs"
    :disabled="saving"
    :exclude-field-names="['enabled']"
    :contributions="formContributions"
    :field-policies="formFieldPolicies"
    @update:field="updateField"
    @validity-change="emit('validity-change', $event)"
    @reference-display-change="
      (fieldName, candidates) => emit('reference-display-change', fieldName, candidates)
    "
  />
  <ModulePageDetailRelations
    v-if="uiDescriptor && relationsAvailable"
    :source-context="context"
    :cross-module-http="crossModuleHttp"
    :ui-descriptor="uiDescriptor"
    :relations="relations"
    :parent-record="(mode === 'view' ? selectedRecord : record) ?? record"
    :parent-mode="mode"
    :mutation-enabled="mode !== 'view'"
    :reload-key="relationReloadKey"
    :validation-request-key="validationRequestKey"
    @children-change="updateChildren"
    @validity-change="emit('relations-validity-change', $event)"
  />
  <RecordMetaSection v-if="mode !== 'create' && showSystemInfo" :record="record" show-sort-order />
</template>

<style scoped>
.module-record-save-error {
  color: var(--muyun-danger-base);
  padding: 8px 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.module-record-save-error small {
  display: block;
}
</style>
