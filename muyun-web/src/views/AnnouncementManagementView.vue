<script setup lang="ts">
import {
  normalizeError,
  platformErrorCodes,
  resolveBrowserTimeZone,
  usePlatformTimeZoneContext,
  useLanguageContext,
  useModuleHttpClient,
  userFacingErrorMessage,
  useWorkspaceViewUnsavedState,
} from '@muyun/web-core';
import {
  confirmAction,
  UiButton,
  UiCheckbox,
  UiDatePicker,
  UiError,
  UiInput,
  UiModal,
  UiSpin,
  UiTextArea,
} from '@muyun/vue-ui-antdv';
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import AnnouncementAudienceEditor from './announcement/AnnouncementAudienceEditor.vue';
import {
  DateTimeText,
  RecordDetailDrawer,
  RecordFieldLabel,
  RecordQueryListSurface,
} from '@muyun/platform-components';
import { expiryCalendarValue, expiryInstant } from './announcement/announcementExpiry';
import {
  createAnnouncementClient,
  type AnnouncementContent,
  type AnnouncementManagementAccess,
  type AnnouncementManagementDetail,
  type AnnouncementManagementItem,
  type AnnouncementReceipt,
  type AnnouncementVersionDetail,
} from '@/platform-workbench/announcement/announcementClient';

const language = useLanguageContext();
const t = (key: string, text: string, args?: Record<string, unknown>) =>
  language.t(`platform.announcement.${key}`, text, args);
const http = useModuleHttpClient();
const client = createAnnouncementClient(http);
const access = ref<AnnouncementManagementAccess>();
const accessError = ref('');
const items = ref<AnnouncementManagementItem[]>([]);
const page = ref(1);
const pages = ref(0);
const total = ref(0);
const pageSize = ref(20);
const listLoading = ref(false);
const listError = ref('');
const listRevision = ref(0);
const activeId = ref<string>();
const detail = ref<AnnouncementManagementDetail>();
const draft = ref<AnnouncementContent>();
const cleanDraft = ref('');
const editorOpen = ref(false);
const loading = ref(false);
const saving = ref(false);
const editorError = ref('');
const draftStale = ref(false);
const draftConflicts = ref<(keyof AnnouncementContent)[]>([]);
const conflictFields = computed(() => ({
  title: t('title', '标题'),
  body: t('body', '正文'),
  expiresAt: t('expires-at', '有效期至'),
  visibility: t('visible-audience', '可见范围'),
  signatureRequired: t('require-signature', '要求签收'),
  signatureAudience: t('signature-audience', '应签范围'),
}));
const activeVersionId = ref<string>();
const release = ref<AnnouncementVersionDetail>();
const receipts = ref<AnnouncementReceipt[]>([]);
const receiptPage = ref(1);
const receiptPages = ref(0);
const receiptTotal = ref(0);
const receiptPageSize = ref(12);
const historyLoading = ref(false);
const historyError = ref('');
const historyRevision = ref(0);
const withdrawOpen = ref(false);
const withdrawalReason = ref('');
let editorRequest: AbortController | undefined;
let disposed = false;

const invalidExpiry = ref('');
const dirty = computed(
  () =>
    Boolean(invalidExpiry.value) || (draft.value != null && JSON.stringify(draft.value) !== cleanDraft.value),
);
const editorFieldsDisabled = computed(() => !access.value?.edit || saving.value || loading.value);
const pendingDraftConflict = computed(() => draftStale.value || draftConflicts.value.length > 0);
const columns = computed(() => [
  { key: 'title', title: t('title', '标题'), dataIndex: 'title' },
  { key: 'version', title: language.t('platform.screen.RecordMetaSection.version', '版本') },
  { key: 'updatedAt', title: language.t('platform.screen.RecordMetaSection.updated-at', '更新时间') },
]);
const receiptColumns = computed(() => [
  { key: 'userId', dataIndex: 'userId', title: t('users', '用户') },
  { key: 'readAt', title: t('read-at', '阅读时间') },
  { key: 'signedAt', title: t('signed-at', '签收时间') },
]);
useWorkspaceViewUnsavedState(
  () => t('manage-announcement', '管理公告'),
  () => dirty.value,
  () => saving.value,
);
const currentVersion = computed(() =>
  detail.value?.versions.find(({ id }) => id === detail.value?.item.currentVersionId),
);
const accountTimeZone = usePlatformTimeZoneContext();
const zone = computed(() => accountTimeZone?.value || resolveBrowserTimeZone());
const expiresAt = computed({
  get: () =>
    invalidExpiry.value ||
    (draft.value?.expiresAt ? expiryCalendarValue(draft.value.expiresAt, zone.value) : ''),
  set: (value: string) => {
    if (!draft.value) return;
    if (value && draft.value.expiresAt && expiryCalendarValue(draft.value.expiresAt, zone.value) === value) {
      invalidExpiry.value = '';
      return;
    }
    const instant = value ? expiryInstant(value, zone.value) : null;
    invalidExpiry.value = instant === undefined ? value : '';
    if (instant !== undefined) draft.value.expiresAt = instant;
  },
});

function errorText(cause: unknown) {
  return userFacingErrorMessage(normalizeError(cause), language);
}

async function loadAccess() {
  accessError.value = '';
  try {
    access.value = await client.access();
  } catch (cause) {
    accessError.value = errorText(cause);
  }
}
void loadAccess();

watch(
  [page, pageSize, listRevision],
  async ([requestedPage, size], _, onCleanup) => {
    const request = new AbortController();
    onCleanup(() => request.abort());
    listLoading.value = true;
    listError.value = '';
    try {
      const result = await client.managementPage(requestedPage, size, request.signal);
      if (request.signal.aborted) return;
      pages.value = result.pages;
      total.value = result.total;
      if (requestedPage > Math.max(1, result.pages)) {
        page.value = Math.max(1, result.pages);
        return;
      }
      items.value = result.records;
    } catch (cause) {
      if (!request.signal.aborted) listError.value = errorText(cause);
    } finally {
      if (!request.signal.aborted) listLoading.value = false;
    }
  },
  { immediate: true },
);

watch(
  [activeId, activeVersionId, receiptPage, receiptPageSize, historyRevision],
  async ([id, versionId, pageNum, size], _, onCleanup) => {
    if (!id || !versionId) return;
    const request = new AbortController();
    onCleanup(() => request.abort());
    historyLoading.value = true;
    historyError.value = '';
    try {
      const [version, result] = await Promise.all([
        client.version(id, versionId, request.signal),
        client.receipts(id, versionId, pageNum, size, request.signal),
      ]);
      if (request.signal.aborted) return;
      if (pageNum > Math.max(1, result.pages)) {
        receiptPage.value = Math.max(1, result.pages);
        return;
      }
      release.value = version;
      receipts.value = result.records;
      receiptPages.value = result.pages;
      receiptTotal.value = result.total;
    } catch (cause) {
      if (!request.signal.aborted) historyError.value = errorText(cause);
    } finally {
      if (!request.signal.aborted) historyLoading.value = false;
    }
  },
);

function blankDraft(): AnnouncementContent {
  return {
    title: '',
    body: '',
    expiresAt: null,
    visibility: null,
    signatureRequired: false,
    signatureAudience: null,
  };
}

function setDraft(next: AnnouncementContent) {
  draftStale.value = false;
  draftConflicts.value = [];
  invalidExpiry.value = '';
  draft.value = structuredClone(next);
  cleanDraft.value = JSON.stringify(next);
}

function resetHistory() {
  activeVersionId.value = undefined;
  release.value = undefined;
  receipts.value = [];
  receiptPage.value = 1;
  receiptPages.value = 0;
  historyError.value = '';
  historyLoading.value = false;
}

async function discardChanges() {
  if (!dirty.value && !pendingDraftConflict.value) return true;
  return confirmAction({
    title: t('discard-title', '放弃未保存的草稿改动？'),
    okText: t('discard', '放弃改动'),
  });
}

async function openEditor(id?: string) {
  if (saving.value || !(await discardChanges())) return;
  editorRequest?.abort();
  resetHistory();
  detail.value = undefined;
  draft.value = undefined;
  editorError.value = '';
  draftStale.value = false;
  draftConflicts.value = [];
  activeId.value = id;
  editorOpen.value = true;
  if (id) await reloadEditor(id);
  else setDraft(blankDraft());
}

async function reloadEditor(id: string) {
  editorRequest?.abort();
  const request = new AbortController();
  editorRequest = request;
  loading.value = true;
  editorError.value = '';
  try {
    const next = await client.managementDetail(id, request.signal);
    if (request.signal.aborted) return;
    detail.value = next;
    setDraft(next.draft);
  } catch (cause) {
    if (!request.signal.aborted) editorError.value = errorText(cause);
  } finally {
    if (!request.signal.aborted) loading.value = false;
  }
}

async function allowClose() {
  return !saving.value && !withdrawOpen.value && (await discardChanges());
}

function closeEditor() {
  invalidExpiry.value = '';
  editorRequest?.abort();
  resetHistory();
  loading.value = false;
  editorOpen.value = false;
  detail.value = undefined;
  draft.value = undefined;
  activeId.value = undefined;
}

onBeforeUnmount(() => {
  disposed = true;
  editorRequest?.abort();
});

async function mutate(operation: () => Promise<AnnouncementManagementItem>, kind?: 'save' | 'withdraw') {
  if (saving.value) return;
  saving.value = true;
  editorError.value = '';
  try {
    const result = await operation();
    if (disposed) return;
    activeId.value = result.id;
    listRevision.value++;
    if (kind === 'withdraw') withdrawOpen.value = false;
    if (draft.value) cleanDraft.value = JSON.stringify(draft.value);
    // Apply the authoritative revision immediately, even if the follow-up detail request fails.
    if (detail.value) detail.value = { ...detail.value, item: result };
    await reloadEditor(result.id);
    historyRevision.value++;
  } catch (cause) {
    if (!disposed) {
      const failure = normalizeError(cause);
      draftStale.value =
        kind === 'save' && (failure.status === 409 || failure.code === platformErrorCodes.conflictVersion);
      editorError.value = draftStale.value
        ? t('draft-conflict', '其他人已更新此草稿。你的改动仍在，请先合并最新草稿。')
        : errorText(failure);
    }
  } finally {
    saving.value = false;
  }
}

function saveDraft() {
  const next = draft.value;
  if (!next?.title.trim() || invalidExpiry.value || pendingDraftConflict.value || editorFieldsDisabled.value)
    return;
  const authored = { ...next, body: next.body ?? '' };
  const item = detail.value?.item;
  if (!item && activeId.value) return;
  void mutate(
    () => (item ? client.save(item, authored) : client.create(authored)),
    item ? 'save' : undefined,
  );
}

async function mergeLatestDraft() {
  const id = activeId.value;
  if (!id || !draft.value || loading.value) return;
  const baseline = JSON.parse(cleanDraft.value) as AnnouncementContent;
  editorRequest?.abort();
  const request = new AbortController();
  editorRequest = request;
  loading.value = true;
  try {
    const latest = await client.managementDetail(id, request.signal);
    const local = draft.value;
    if (request.signal.aborted || !local) return;
    const merged = { ...local };
    function merge<K extends keyof AnnouncementContent>(key: K) {
      // Also retain an invalid date field the user may have typed after the rejected save.
      const edited =
        (key === 'expiresAt' && invalidExpiry.value) ||
        JSON.stringify(local[key]) !== JSON.stringify(baseline[key]);
      if (!edited) merged[key] = latest.draft[key];
      else if (
        JSON.stringify(baseline[key]) !== JSON.stringify(latest.draft[key]) &&
        (JSON.stringify(local[key]) !== JSON.stringify(latest.draft[key]) ||
          (key === 'expiresAt' && invalidExpiry.value))
      ) {
        draftConflicts.value.push(key);
      }
    }
    (Object.keys(conflictFields.value) as (keyof AnnouncementContent)[]).forEach(merge);
    detail.value = latest;
    draft.value = merged;
    cleanDraft.value = JSON.stringify(latest.draft);
    draftStale.value = false;
    editorError.value = '';
    listRevision.value++;
  } catch (cause) {
    if (!request.signal.aborted) editorError.value = errorText(cause);
  } finally {
    if (!request.signal.aborted) loading.value = false;
  }
}

function resolveDraftConflict<K extends keyof AnnouncementContent>(key: K, useLatest: boolean) {
  if (!draft.value || !detail.value) return;
  if (useLatest) {
    draft.value[key] = structuredClone(JSON.parse(cleanDraft.value)[key]) as AnnouncementContent[K];
    if (key === 'expiresAt') invalidExpiry.value = '';
  }
  draftConflicts.value = draftConflicts.value.filter((field) => field !== key);
}

async function publish() {
  const item = detail.value?.item;
  if (
    !item?.draftPending ||
    dirty.value ||
    pendingDraftConflict.value ||
    !access.value?.publish ||
    saving.value
  )
    return;
  if (
    await confirmAction({
      title: t('publish-title', '发布新版本？'),
      content: t('publish-description', '发布时会固定本版本的应签人员。'),
      okText: t('publish', '发布版本'),
    })
  )
    await mutate(() => client.publish(item));
}

function beginWithdrawal() {
  withdrawalReason.value = '';
  editorError.value = '';
  withdrawOpen.value = true;
}

function withdraw() {
  const item = detail.value?.item;
  if (!item?.currentVersionId || !access.value?.withdraw || dirty.value || !withdrawalReason.value.trim())
    return;
  void mutate(() => client.withdraw(item, withdrawalReason.value), 'withdraw');
}

function viewVersion(id: string) {
  if (activeVersionId.value === id) return;
  resetHistory();
  activeVersionId.value = id;
}
</script>

<template>
  <div class="announcement-management">
    <RecordQueryListSurface
      :title="t('manage-announcement', '管理公告')"
      :columns="columns"
      :rows="items"
      clickable-rows
      :selected-row-key="activeId"
      :loading="listLoading"
      :empty-description="t('empty-management', '暂无公告记录')"
      :table-visible="!listError"
      :pageable="!listError && total > 0"
      :page-num="page"
      :pages="pages"
      :total="total"
      :page-size="pageSize"
      :pagination-disabled="listLoading"
      @row-click="openEditor(String($event.id))"
      @page-change="page = $event"
      @page-size-change="
        pageSize = $event;
        page = 1;
      "
    >
      <template #operations>
        <UiButton v-if="access?.edit" type="primary" icon-name="plus" @click="openEditor()">
          {{ t('new-draft', '新建公告') }}
        </UiButton>
      </template>
      <template #beforeTable>
        <div v-if="accessError" class="announcement-management__error">
          <UiError :message="accessError" />
          <UiButton @click="loadAccess">{{ t('retry', '重试') }}</UiButton>
        </div>
        <div v-if="listError" class="announcement-management__error">
          <UiError :message="listError" />
          <UiButton @click="listRevision++">{{ t('retry', '重试') }}</UiButton>
        </div>
      </template>
      <template #cell="{ column, record }">
        <UiButton v-if="column.key === 'title'" type="link" @click.stop="openEditor(String(record.id))">
          {{ record.title }}
        </UiButton>
        <template v-else-if="column.key === 'version'">
          <span v-if="record.currentVersionNumber">{{
            t('version', '第 {number} 版', { number: record.currentVersionNumber })
          }}</span>
          <span v-if="record.draftPending">{{ t('unpublished-draft', '有未发布草稿') }}</span>
        </template>
        <DateTimeText v-else :value="String(record.updatedAt)" precision="minute" />
      </template>
    </RecordQueryListSurface>
    <RecordDetailDrawer
      :open="editorOpen"
      width="wide"
      dismissal="guarded"
      :title="activeId ? t('manage-announcement', '管理公告') : t('new-draft', '新建公告')"
      :before-close="allowClose"
      @close="closeEditor"
    >
      <UiSpin :spinning="loading || saving">
        <div class="announcement-management__editor">
          <div v-if="editorError && !withdrawOpen" class="announcement-management__error">
            <UiError :message="editorError" />
            <UiButton v-if="draftStale" :disabled="loading" @click="mergeLatestDraft">
              {{ t('merge-latest-draft', '查看并合并最新草稿') }}
            </UiButton>
            <UiButton v-else-if="activeId && !dirty" @click="reloadEditor(activeId)">
              {{ t('reload', '重新加载') }}
            </UiButton>
          </div>
          <section v-if="detail && draftConflicts.length" class="announcement-management__history">
            <h3>{{ t('draft-conflict-fields', '请选择各冲突字段要保留的值') }}</h3>
            <div v-for="field in draftConflicts" :key="field">
              <h4>{{ conflictFields[field] }}</h4>
              <p>{{ t('latest-draft-value', '最新草稿的值') }}</p>
              <AnnouncementAudienceEditor
                v-if="field === 'visibility' || field === 'signatureAudience'"
                :value="detail.draft[field]"
                :http="http"
                :label="conflictFields[field]"
                disabled
              />
              <DateTimeText v-else-if="field === 'expiresAt'" :value="detail.draft.expiresAt" />
              <p v-else class="announcement-management__body">{{ detail.draft[field] }}</p>
              <UiButton @click="resolveDraftConflict(field, false)">
                {{ t('keep-local-draft-value', '保留我的值') }}
              </UiButton>
              <UiButton @click="resolveDraftConflict(field, true)">
                {{ t('use-latest-draft-value', '采用最新值') }}
              </UiButton>
            </div>
          </section>
          <template v-if="draft">
            <label>
              <RecordFieldLabel required>{{ t('title', '标题') }}</RecordFieldLabel>
              <UiInput
                v-model:value="draft.title"
                required
                :maxlength="180"
                :disabled="editorFieldsDisabled"
              />
            </label>
            <label>
              <RecordFieldLabel>{{ t('body', '正文') }}</RecordFieldLabel>
              <UiTextArea
                :value="draft.body ?? ''"
                :disabled="editorFieldsDisabled"
                :rows="7"
                :maxlength="100000"
                @update:value="draft.body = $event"
              />
            </label>
            <label>
              <RecordFieldLabel>{{ t('expires-at', '有效期至') }} ({{ zone }})</RecordFieldLabel>
              <UiDatePicker
                v-model:value="expiresAt"
                mode="datetime"
                precision="second"
                :invalid="Boolean(invalidExpiry)"
                :disabled="editorFieldsDisabled"
              />
            </label>
            <UiError
              v-if="invalidExpiry"
              :message="t('invalid-expiry', '所选时间在当前时区不存在，请重新选择。')"
            />
            <AnnouncementAudienceEditor
              v-model:value="draft.visibility"
              :http="http"
              :disabled="editorFieldsDisabled"
              :label="t('visible-audience', '可见范围')"
            />
            <UiCheckbox v-model:checked="draft.signatureRequired" :disabled="editorFieldsDisabled">
              {{ t('require-signature', '要求签收') }}
            </UiCheckbox>
            <AnnouncementAudienceEditor
              v-if="draft.signatureRequired"
              v-model:value="draft.signatureAudience"
              :http="http"
              :disabled="editorFieldsDisabled"
              :label="t('signature-audience', '应签范围')"
            />
          </template>
          <section v-if="detail?.versions.length" class="announcement-management__history">
            <h3>{{ t('history', '发布历史') }}</h3>
            <ul class="announcement-management__list">
              <li v-for="version in detail.versions" :key="version.id">
                <UiButton type="link" @click="viewVersion(version.id)">
                  {{ t('version', '第 {number} 版', { number: version.versionNumber }) }} ·
                  {{ version.title }}
                </UiButton>
                <span v-if="version.withdrawnAt">{{ t('withdrawn', '已撤下') }}</span>
                <span v-else-if="version.supersededAt">{{ t('superseded', '已被新版本替代') }}</span>
              </li>
            </ul>
            <UiSpin :spinning="historyLoading">
              <div v-if="historyError" class="announcement-management__error">
                <UiError :message="historyError" />
                <UiButton @click="historyRevision++">{{ t('retry', '重试') }}</UiButton>
              </div>
              <article v-else-if="release">
                <h4>{{ release.version.title }}</h4>
                <p>
                  <DateTimeText :value="release.version.publishedAt" precision="minute" /> ·
                  {{ release.publisherLabel || release.publishedBy }}
                  <template v-if="release.version.expiresAt">
                    · {{ t('expires-at', '有效期至') }}
                    <DateTimeText :value="release.version.expiresAt" precision="minute" />
                  </template>
                </p>
                <p class="announcement-management__body">{{ release.content.body }}</p>
                <p v-if="release.version.withdrawnAt">
                  {{ t('withdrawn', '已撤下') }} ·
                  <DateTimeText :value="release.version.withdrawnAt" precision="minute" /> ·
                  {{ release.withdrawerLabel || release.withdrawnBy }}
                  <br />
                  {{ release.withdrawalReason }}
                </p>
                <p>
                  {{
                    t('receipt-summary', '签收 {signed} / {required} · 阅读 {read}', {
                      signed: release.signedCount,
                      required: release.requiredCount,
                      read: release.readCount,
                    })
                  }}
                </p>
                <RecordQueryListSurface
                  v-if="receipts.length"
                  embedded
                  :fill-height="false"
                  :header-visible="false"
                  :columns="receiptColumns"
                  :rows="receipts"
                  row-key="userId"
                  :pageable="receiptPages > 1"
                  :pages="receiptPages"
                  :total="receiptTotal"
                  :page-num="receiptPage"
                  :page-size="receiptPageSize"
                  :page-size-options="[12, 24, 48]"
                  :pagination-disabled="historyLoading"
                  @page-change="receiptPage = $event"
                  @page-size-change="
                    receiptPageSize = $event;
                    receiptPage = 1;
                  "
                >
                  <template #cell="{ column, record }">
                    <template v-if="column.key === 'userId'">
                      {{ record.userLabel || record.userId }}
                    </template>
                    <template v-else-if="column.key === 'signedAt' && !record.signatureRequired">
                      {{ t('no-signature', '无需签收') }}
                    </template>
                    <DateTimeText
                      v-else
                      :value="record[column.key] as AnnouncementReceipt['signedAt']"
                      precision="minute"
                    />
                  </template>
                </RecordQueryListSurface>
              </article>
            </UiSpin>
          </section>
        </div>
      </UiSpin>
      <template #operation>
        <div class="announcement-management__actions">
          <UiButton
            v-if="currentVersion && !currentVersion.withdrawnAt && access?.withdraw"
            danger
            :disabled="saving || loading || dirty || pendingDraftConflict"
            @click="beginWithdrawal"
          >
            {{ t('withdraw', '撤下当前版本') }}
          </UiButton>
          <UiButton
            v-if="detail?.item.draftPending && access?.publish"
            :disabled="saving || loading || dirty || pendingDraftConflict"
            @click="publish"
          >
            {{ t('publish', '发布版本') }}
          </UiButton>
          <UiButton
            v-if="draft && access?.edit"
            type="primary"
            :disabled="loading || !draft.title.trim() || Boolean(invalidExpiry) || pendingDraftConflict"
            :loading="saving"
            @click="saveDraft"
          >
            {{ t('save-draft', '保存草稿') }}
          </UiButton>
        </div>
      </template>
    </RecordDetailDrawer>

    <UiModal
      :open="withdrawOpen"
      :title="t('withdraw', '撤下当前版本')"
      :confirm-text="t('withdraw-confirm', '撤下')"
      :confirm-disabled="!withdrawalReason.trim()"
      :confirm-loading="saving"
      :closable="!saving"
      @confirm="withdraw"
      @cancel="!saving && (withdrawOpen = false)"
    >
      <div class="announcement-management__editor">
        <UiError v-if="editorError" :message="editorError" />
        <label>
          <RecordFieldLabel required>{{ t('withdraw-reason', '撤下原因') }}</RecordFieldLabel>
          <UiTextArea v-model:value="withdrawalReason" required :maxlength="2000" :disabled="saving" />
        </label>
      </div>
    </UiModal>
  </div>
</template>

<style scoped>
.announcement-management__editor,
.announcement-management__error,
.announcement-management__history {
  display: grid;
  align-content: start;
  gap: 12px;
}
.announcement-management {
  height: 100%;
  min-height: 0;
}
.announcement-management__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  justify-content: flex-end;
}
.announcement-management__editor label {
  display: grid;
  gap: 4px;
}
.announcement-management__list {
  list-style: none;
  margin: 0;
  padding: 0;
}
.announcement-management__body {
  white-space: pre-wrap;
}
</style>
