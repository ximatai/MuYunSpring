<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, shallowRef } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import { UiButton, UiCheckbox, UiEmpty, UiInput, UiModal, UiSpin } from '@muyun/vue-ui-antdv';
import { presentPlatformError } from '@muyun/platform-components';
import type { RoleAssignmentType, RoleMemberPerson, RoleMemberSubject } from '@muyun/web-contracts';
import type { createRoleGrantClient } from './roleGrantClient';
import { membershipLabels } from './roleMembership';

const props = defineProps<{
  client: ReturnType<typeof createRoleGrantClient>;
  roleId: string;
  type: RoleAssignmentType;
  targetTenantId?: string;
  assigned: Set<string>;
}>();
const emit = defineEmits<{ cancel: []; add: [items: RoleMemberSubject[]] }>();
const language = useLanguageContext();
const t = language.t;
const { job } = membershipLabels(language);
const query = ref('');
const results = shallowRef<RoleMemberPerson[]>([]);
const pageNum = ref(1);
const pages = ref(1);
const selection = ref(new Map<string, RoleMemberSubject>());
const loading = ref(false);
const failed = ref(false);
let revision = 0;
let timer: ReturnType<typeof setTimeout> | undefined;
async function search(page = 1) {
  const request = ++revision;
  loading.value = true;
  failed.value = false;
  const body = {
    page: { pageNum: page, pageSize: 25 },
    targetTenantId: props.targetTenantId,
    keyword: query.value.trim() || undefined,
  };
  try {
    if (props.type === 'account') {
      const response = await props.client.accountRoleCandidates(props.roleId, body);
      if (request !== revision) return;
      results.value = response.records.map((user) => ({
        id: user.id,
        title: [user.employeeTitle, user.username].filter(Boolean).join(' · ') || user.id,
        employeeNo: user.employeeNo,
        positions: [{ ...user, userId: user.id, active: true }],
      }));
      pages.value = response.pages;
    } else {
      const response = await props.client.employeeCandidates(props.roleId, body);
      if (request !== revision) return;
      results.value = response.records;
      pages.value = response.pages;
    }
    pageNum.value = page;
  } catch (cause) {
    if (request !== revision) return;
    failed.value = true;
    presentPlatformError(cause, { source: 'role-members', phase: 'load', language });
  } finally {
    if (request === revision) loading.value = false;
  }
}
function schedule(value: unknown) {
  query.value = String(value ?? '');
  if (timer) clearTimeout(timer);
  revision++;
  loading.value = true;
  timer = setTimeout(() => void search(), 220);
}
function check(item: RoleMemberSubject, checked: boolean) {
  if (props.assigned.has(item.id) || !item.active) return;
  if (checked) selection.value.set(item.id, item);
  else selection.value.delete(item.id);
}
onMounted(() => void search());
onBeforeUnmount(() => {
  revision++;
  if (timer) clearTimeout(timer);
});
</script>
<template>
  <UiModal
    open
    :width="580"
    :title="
      type === 'account'
        ? t('platform.role.add-account', '添加账号')
        : t('platform.role.add-employee', '添加职员')
    "
    :confirm-disabled="!selection.size"
    :confirm-text="t('platform.role.add-number', '加入草稿（{count}）', { count: selection.size })"
    @cancel="emit('cancel')"
    @confirm="emit('add', Array.from(selection.values()))"
  >
    <UiInput
      type="search"
      autofocus
      allow-clear
      :value="query"
      :placeholder="
        type === 'account'
          ? t('platform.role.search-user', '输入账号名搜索')
          : t('platform.role.find-employee', '搜索职员姓名或工号')
      "
      @update:value="schedule"
    />
    <p v-if="type === 'employment'">
      {{
        t('platform.role.pick-job', '只有一条有效任职时，勾选职员即可。有多条任职时请选择需要授权的岗位。')
      }}
    </p>
    <div class="results">
      <UiSpin v-if="loading" :tip="t('platform.role.loading-members', '正在读取成员')" />
      <UiButton v-else-if="failed" @click="search()">{{ t('platform.role.retry', '重新加载') }}</UiButton>
      <template v-else>
        <div v-for="person in results" :key="person.id" class="person">
          <template v-if="person.positions.length === 1">
            <UiCheckbox
              :checked="assigned.has(person.positions[0]!.id) || selection.has(person.positions[0]!.id)"
              :disabled="assigned.has(person.positions[0]!.id) || !person.positions[0]!.active"
              @change="check(person.positions[0]!, $event)"
            >
              {{ person.title }} <small>{{ person.employeeNo }}</small>
            </UiCheckbox>
            <small v-if="type === 'employment'">{{ job(person.positions[0]!) }}</small>
            <small v-else>{{ person.positions[0]!.departmentTitle }}</small>
          </template>
          <template v-else>
            <strong>{{ person.title }} · {{ person.employeeNo }}</strong>
            <small v-if="!person.positions.length">{{
              t('platform.role.no-position', '暂无有效任职')
            }}</small>
            <UiCheckbox
              v-for="position in person.positions"
              :key="position.id"
              :checked="assigned.has(position.id) || selection.has(position.id)"
              :disabled="assigned.has(position.id) || !position.active"
              @change="check(position, $event)"
            >
              {{ job(position) }}
            </UiCheckbox>
          </template>
        </div>
        <UiEmpty v-if="!results.length" :description="t('platform.role.no-people', '没有匹配的人员')" />
      </template>
    </div>
    <div v-if="pages > 1" class="pages">
      <UiButton
        :disabled="loading || pageNum <= 1"
        icon-name="left"
        :aria-label="t('platform.role.previous', '上一页')"
        @click="search(pageNum - 1)"
      />
      {{ pageNum }} / {{ pages }}
      <UiButton
        :disabled="loading || pageNum >= pages"
        icon-name="right"
        :aria-label="t('platform.role.next', '下一页')"
        @click="search(pageNum + 1)"
      />
    </div>
  </UiModal>
</template>
<style scoped>
.results {
  height: clamp(115px, 42vh, 430px);
  overflow: auto;
  margin-top: 12px;
  scrollbar-gutter: stable;
}
p,
small {
  color: var(--muyun-text-muted);
  font-size: 13px;
  margin: 12px 0 0;
}
.person {
  padding: 12px 4px;
  border-top: 1px solid var(--muyun-border-color);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.person > small {
  padding-inline-start: 24px;
  margin: 0;
}
.person > strong {
  font-size: 14px;
}
.pages {
  display: flex;
  justify-content: end;
  align-items: center;
  gap: 10px;
  margin-top: 12px;
}
</style>
