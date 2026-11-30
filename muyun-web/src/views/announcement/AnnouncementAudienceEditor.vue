<script setup lang="ts">
import { useLanguageContext, type HttpClient } from '@muyun/web-core';
import { ReferencePicker, type ReferencePickerProvider } from '@muyun/platform-components';
import { UiCheckbox } from '@muyun/vue-ui-antdv';
import { computed } from 'vue';
import {
  announcementManagementAlias,
  type AnnouncementAudience,
} from '@/platform-workbench/announcement/announcementClient';
import type { ReferencePickerCandidate } from '@muyun/platform-components';
import type { WebPageResponse } from '@muyun/web-contracts';

const props = defineProps<{
  value: AnnouncementAudience | null;
  http: HttpClient;
  disabled?: boolean;
  label: string;
}>();
const emit = defineEmits<{ 'update:value': [value: AnnouncementAudience] }>();
const language = useLanguageContext();

const dimensions = [
  {
    name: 'organizationIds',
    moduleAlias: 'iam.organization',
    key: 'organizations',
    text: '机构',
  },
  {
    name: 'departmentIds',
    moduleAlias: 'iam.department',
    key: 'departments',
    text: '部门',
  },
  { name: 'positionIds', moduleAlias: 'iam.position', key: 'positions', text: '岗位' },
  { name: 'userIds', moduleAlias: 'iam.user', key: 'users', text: '用户' },
] as const;
const sources = computed(() =>
  dimensions.map((dimension) => {
    const path = `/${announcementManagementAlias}/audience/${dimension.key}`;
    const provider: ReferencePickerProvider = {
      identity: {
        targetModuleAlias: dimension.moduleAlias,
        source: { kind: 'businessPurpose', id: path },
      },
      searchPage: ({ keyword, pageNum, pageSize }) =>
        props.http
          .request<WebPageResponse<ReferencePickerCandidate>>({
            path: `${path}/search`,
            method: 'POST',
            body: { keyword, page: { pageNum, pageSize } },
          })
          .then(({ records, total }) => ({ records, total })),
      resolve: async (ids) =>
        (
          await props.http.request<WebPageResponse<ReferencePickerCandidate>>({
            path: `${path}/resolve`,
            method: 'POST',
            body: { ids },
          })
        ).records,
    };
    return { ...dimension, provider };
  }),
);
const empty: AnnouncementAudience = {
  everyone: false,
  organizationIds: [],
  departmentIds: [],
  positionIds: [],
  userIds: [],
};

function everyone(checked: boolean) {
  emit('update:value', { ...(props.value ?? empty), everyone: checked });
}

function select(dimension: keyof Omit<AnnouncementAudience, 'everyone'>, ids: string | string[] | undefined) {
  emit('update:value', { ...(props.value ?? empty), [dimension]: ids == null ? [] : [ids].flat() });
}
</script>

<template>
  <fieldset class="announcement-audience">
    <legend>{{ label }}</legend>
    <UiCheckbox :checked="value?.everyone" :disabled="disabled" @update:checked="everyone">
      {{ language.t('platform.announcement.everyone', '租户内所有有效用户') }}
    </UiCheckbox>
    <div v-if="!value?.everyone" class="announcement-audience__scopes">
      <div v-for="dimension in sources" :key="dimension.name">
        <span class="announcement-audience__label">{{
          language.t(`platform.announcement.${dimension.key}`, dimension.text)
        }}</span>
        <ReferencePicker
          multiple
          :max-selection="1000"
          :value="value?.[dimension.name]"
          :provider="dimension.provider"
          :disabled="disabled"
          :title="language.t(`platform.announcement.${dimension.key}`, dimension.text)"
          :placeholder="language.t(`platform.announcement.${dimension.key}`, dimension.text)"
          @update:value="select(dimension.name, $event)"
        />
      </div>
    </div>
  </fieldset>
</template>

<style scoped>
.announcement-audience {
  min-width: 0;
  border: 1px solid var(--muyun-border);
  border-radius: 6px;
  padding: 10px;
}
.announcement-audience legend {
  width: auto;
  margin: 0;
  padding-inline: 4px;
  font-size: inherit;
  color: var(--muyun-text);
}
.announcement-audience__scopes {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(185px, 1fr));
  gap: 10px;
  margin-top: 8px;
}
.announcement-audience__label {
  display: block;
  margin-bottom: 4px;
}
</style>
