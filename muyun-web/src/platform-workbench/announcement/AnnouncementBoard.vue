<script setup lang="ts">
import {
  formatPlatformDateTime,
  usePlatformTimeZoneContext,
  normalizeError,
  useLanguageContext,
  userFacingErrorMessage,
} from '@muyun/web-core';
import { UiButton, UiEmpty, UiError, UiIcon, UiRadioGroup, UiSpin } from '@muyun/vue-ui-antdv';
import { computed, nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue';
import type {
  AnnouncementBoardDetail,
  AnnouncementBoardItem,
  AnnouncementClient,
} from './announcementClient';
import NotificationEventTime from '../NotificationEventTime.vue';
import AnnouncementPagination from './AnnouncementPagination.vue';

const props = withDefaults(
  defineProps<{
    client: AnnouncementClient;
    compact?: boolean;
    refreshRevision?: number;
    timeZone?: string;
  }>(),
  { compact: false, refreshRevision: 0, timeZone: undefined },
);
const emit = defineEmits<{ invalidate: [] }>();
const language = useLanguageContext();
const accountTimeZone = usePlatformTimeZoneContext();
const t = (key: string, text: string, args?: Record<string, unknown>) =>
  language.t(`platform.announcement.${key}`, text, args);
const board = ref('all');
const page = ref(1);
const pages = ref(0);
const listRevision = ref(0);
const items = ref<AnnouncementBoardItem[]>([]);
const detail = ref<AnnouncementBoardDetail>();
const selected = ref<AnnouncementBoardItem>();
const reading = ref(false);
const signing = ref(false);
const loading = ref(false);
const listError = ref('');
const actionError = ref('');
const unavailable = ref(false);
const active = ref(true);
const verified = ref(false);
const root = ref<HTMLElement>();
let action: AbortController | undefined;
let statusRequest: AbortController | undefined;
let listDeadline: number | undefined;
let detailDeadline: number | undefined;
let expiryTimer: ReturnType<typeof setTimeout> | undefined;
let restoreVersionId: string | undefined;
const pending = computed(() => props.compact || board.value === 'pending');
const boards = computed(() => [
  { value: 'all', label: t('all', '全部公告') },
  { value: 'pending', label: t('pending', '待签公告') },
]);

watch(
  () =>
    [
      pending.value,
      page.value,
      listRevision.value,
      props.refreshRevision,
      props.client,
      active.value,
    ] as const,
  async ([pendingOnly, pageNum, , , client, isActive], _, onCleanup) => {
    if (!isActive) return;
    listDeadline = undefined;
    armExpiry();
    const request = new AbortController();
    onCleanup(() => request.abort());
    loading.value = true;
    listError.value = '';
    try {
      const result = await client.boardPage(pendingOnly, pageNum, props.compact ? 8 : 20, request.signal);
      if (request.signal.aborted) return;
      pages.value = result.pages;
      if (pageNum > Math.max(1, result.pages)) {
        page.value = Math.max(1, result.pages);
        return;
      }
      items.value = result.records;
      if (!props.compact) {
        listDeadline = expiryDeadline(result.evaluatedAt, result.nextExpiresAt);
        armExpiry();
      }
    } catch (cause) {
      if (!request.signal.aborted) {
        items.value = [];
        listError.value = errorText(cause);
      }
    } finally {
      if (!request.signal.aborted) loading.value = false;
    }
  },
  { immediate: true },
);

watch(
  () => props.refreshRevision,
  () => {
    if (active.value) void revalidate();
  },
);

function resume() {
  if (active.value) return;
  active.value = true;
  document.addEventListener('visibilitychange', armExpiry);
  if (selected.value && !detail.value && !unavailable.value) {
    void open(selected.value, false);
  } else {
    void revalidate();
  }
}

function suspend() {
  active.value = false;
  document.removeEventListener('visibilitychange', armExpiry);
  clearTimeout(expiryTimer);
  listDeadline = undefined;
  detailDeadline = undefined;
  statusRequest?.abort();
  action?.abort();
  reading.value = false;
  signing.value = false;
  verified.value = false;
}

onMounted(() => document.addEventListener('visibilitychange', armExpiry));
onActivated(resume);
onDeactivated(suspend);
onBeforeUnmount(suspend);

// Evaluation occurs on the server before delivery. This deadline tolerates clock skew
// and queries at or after expiry even when a response straddles that instant.
function expiryDeadline(evaluatedAt: string, expiresAt?: string | null) {
  const remaining = expiresAt ? Date.parse(expiresAt) - Date.parse(evaluatedAt) : NaN;
  return Number.isFinite(remaining) && remaining >= 0 ? Date.now() + Math.max(1, remaining) : undefined;
}

function armExpiry() {
  clearTimeout(expiryTimer);
  if (!active.value || typeof document === 'undefined' || document.visibilityState === 'hidden') return;
  const deadline = Math.min(listDeadline ?? Infinity, detailDeadline ?? Infinity);
  if (!Number.isFinite(deadline)) return;
  expiryTimer = setTimeout(
    () => {
      const now = Date.now();
      if (listDeadline !== undefined && now >= listDeadline) {
        listDeadline = undefined;
        listRevision.value++;
      }
      if (detailDeadline !== undefined && now >= detailDeadline) {
        detailDeadline = undefined;
        void revalidate();
      }
      armExpiry();
    },
    Math.min(2_147_483_647, Math.max(0, deadline - Date.now())),
  );
}

function errorText(cause: unknown) {
  return userFacingErrorMessage(normalizeError(cause), language);
}

function formatDate(value: string) {
  return formatPlatformDateTime(value, {
    language,
    timeZone: props.timeZone ?? accountTimeZone?.value,
    precision: 'minute',
  }).text;
}

function signatureState(item: AnnouncementBoardItem) {
  if (item.signedAt) return t('signed', '已签收');
  if (item.signatureRequired) return t('signature-required', '待签收');
  return item.readAt ? t('read', '已读') : '';
}

function changeBoard(next: string) {
  clearSelection();
  items.value = [];
  board.value = next;
  page.value = 1;
}

function clearSelection() {
  action?.abort();
  statusRequest?.abort();
  verified.value = false;
  detailDeadline = undefined;
  armExpiry();
  selected.value = undefined;
  detail.value = undefined;
  reading.value = false;
  signing.value = false;
  actionError.value = '';
  unavailable.value = false;
}

async function backToList() {
  const previous = restoreVersionId;
  clearSelection();
  await nextTick();
  const rows = [...(root.value?.querySelectorAll<HTMLButtonElement>('[data-announcement-version]') ?? [])];
  (rows.find((row) => row.dataset.announcementVersion === previous) ?? rows[0] ?? root.value)?.focus();
}

async function open(item: AnnouncementBoardItem, moveFocus = true) {
  clearSelection();
  const request = new AbortController();
  action = request;
  selected.value = item;
  restoreVersionId = item.versionId;
  const openedAtRevision = props.refreshRevision;
  reading.value = true;
  if (moveFocus) {
    void nextTick(() =>
      root.value?.querySelector<HTMLButtonElement>('.announcement-board__back button')?.focus(),
    );
  }
  try {
    const result = await props.client.read(item, request.signal);
    if (request.signal.aborted) return;
    detail.value = result;
    applyStatus(result.item, result.evaluatedAt);
    if (openedAtRevision !== props.refreshRevision) void revalidate();
  } catch (cause) {
    if (!request.signal.aborted) showActionError(cause);
  } finally {
    if (!request.signal.aborted) reading.value = false;
  }
}

function applyStatus(item: AnnouncementBoardItem, evaluatedAt: string) {
  verified.value = true;
  detailDeadline = expiryDeadline(evaluatedAt, item.expiresAt);
  armExpiry();
  items.value = items.value.map((entry) => (entry.versionId === item.versionId ? item : entry));
}

function showActionError(cause: unknown, refreshList = true) {
  const failure = normalizeError(cause);
  if (failure.status === 404) {
    const unavailableVersion = selected.value?.versionId;
    items.value = items.value.filter((item) => item.versionId !== unavailableVersion);
    detail.value = undefined;
    verified.value = false;
    unavailable.value = true;
    detailDeadline = undefined;
    armExpiry();
    actionError.value = t('version-unavailable', '此版本已不可用，请返回列表查看最新公告。');
    if (refreshList) {
      listRevision.value++;
      emit('invalidate');
    }
  } else {
    actionError.value = errorText(failure);
  }
}

async function revalidate() {
  const current = detail.value;
  if (!current || unavailable.value) return;
  verified.value = false;
  if (signing.value) return;
  statusRequest?.abort();
  const request = new AbortController();
  statusRequest = request;
  actionError.value = '';
  try {
    const status = await props.client.versionStatus(current.item, request.signal);
    if (request.signal.aborted) return;
    detail.value = { ...current, ...status };
    applyStatus(status.item, status.evaluatedAt);
  } catch (cause) {
    if (!request.signal.aborted) showActionError(cause, false);
  }
}

async function sign() {
  const current = detail.value;
  if (!verified.value || !current?.item.signatureRequired || current.item.signedAt || signing.value) return;
  const request = new AbortController();
  action = request;
  signing.value = true;
  actionError.value = '';
  try {
    const item = await props.client.sign(current.item, request.signal);
    if (request.signal.aborted) return;
    detail.value = { ...current, item };
    listRevision.value++;
    emit('invalidate');
  } catch (cause) {
    if (!request.signal.aborted) showActionError(cause);
  } finally {
    if (!request.signal.aborted) {
      signing.value = false;
      if (!verified.value && detail.value) void revalidate();
    }
  }
}
</script>

<template>
  <div
    ref="root"
    tabindex="-1"
    class="announcement-board"
    :class="{ 'announcement-board--compact': compact }"
  >
    <UiRadioGroup v-if="!compact" :value="board" :options="boards" @update:value="changeBoard" />
    <template v-if="selected">
      <div class="announcement-board__detail">
        <div class="announcement-board__back">
          <UiButton type="text" icon-name="left" size="small" @click="backToList">
            {{ t('back-to-list', '返回列表') }}
          </UiButton>
        </div>
        <UiSpin v-if="reading" size="small" />
        <UiError v-if="actionError" :message="actionError" />
        <UiButton
          v-if="actionError && !unavailable && !verified"
          @click="detail ? revalidate() : open(selected)"
        >
          {{ t('retry', '重试') }}
        </UiButton>
        <article v-if="detail">
          <h2>{{ detail.item.title }}</h2>
          <p class="announcement-board__metadata">
            {{ t('version', '第 {number} 版', { number: detail.item.versionNumber }) }}
            · {{ formatDate(detail.item.publishedAt) }}
            <template v-if="detail.item.expiresAt">
              · {{ t('expires-at', '有效期至') }} {{ formatDate(detail.item.expiresAt) }}
            </template>
          </p>
          <p class="announcement-board__body">{{ detail.body }}</p>
          <UiButton
            v-if="detail.item.signatureRequired && !detail.item.signedAt && verified"
            type="primary"
            :loading="signing"
            @click="sign"
          >
            {{ t('sign', '签收此版本') }}
          </UiButton>
          <p v-else-if="detail.item.signedAt" role="status" class="announcement-board__metadata">
            {{ t('signed', '已签收') }} · {{ formatDate(detail.item.signedAt) }}
          </p>
        </article>
      </div>
    </template>
    <template v-else>
      <UiSpin :spinning="loading" size="small">
        <div v-if="listError" class="announcement-board__error">
          <UiError :message="listError" />
          <UiButton @click="listRevision++">{{ t('retry', '重试') }}</UiButton>
        </div>
        <UiEmpty
          v-else-if="!loading && !items.length"
          :class="{ 'announcement-board__empty--compact': compact }"
          :description="pending ? t('empty-pending', '没有待签公告') : t('empty-board', '暂无公告')"
        />
        <ul v-else class="announcement-board__list" :class="{ 'notification-preview-list': compact }">
          <li v-for="item in items" :key="item.versionId">
            <button
              class="announcement-board__row"
              :class="{ 'notification-preview-row notification-preview-action': compact }"
              type="button"
              :data-announcement-version="item.versionId"
              @click="open(item)"
            >
              <span :class="compact ? 'notification-preview-copy' : 'announcement-board__copy'">
                <span :class="compact ? 'notification-preview-title' : 'announcement-board__title'">
                  {{ item.title }}
                </span>
                <span :class="compact ? 'notification-preview-meta' : 'announcement-board__metadata'">
                  <NotificationEventTime :value="item.publishedAt" :time-zone="props.timeZone" />
                  <span v-if="signatureState(item)"> · {{ signatureState(item) }}</span>
                </span>
              </span>
              <UiIcon v-if="compact" class="notification-preview-chevron" name="right" aria-hidden="true" />
            </button>
          </li>
        </ul>
      </UiSpin>
      <AnnouncementPagination v-model:page="page" :pages="pages" :loading="loading" />
    </template>
  </div>
</template>

<style scoped src="../notificationPreviewRows.css"></style>
<style scoped>
.announcement-board {
  display: grid;
  gap: 12px;
  align-content: start;
}
.announcement-board--compact {
  gap: 6px;
}
.announcement-board__empty--compact {
  margin-block: 10px 14px;
}
.announcement-board__detail,
.announcement-board__error {
  display: grid;
  justify-items: start;
  gap: 10px;
}
.announcement-board__detail article {
  width: 100%;
}
.announcement-board__detail h2 {
  margin: 0;
  overflow-wrap: anywhere;
}
.announcement-board__body {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.65;
}
.announcement-board__list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.announcement-board__row:not(.notification-preview-action) {
  width: 100%;
  text-align: start;
  padding: 10px 8px;
  background: transparent;
  border: 0;
  border-bottom: 1px solid var(--muyun-border);
  color: var(--muyun-text);
  cursor: pointer;
}
.announcement-board__copy {
  display: grid;
  gap: 4px;
}
.announcement-board__row:not(.notification-preview-action):hover,
.announcement-board__row:not(.notification-preview-action):focus-visible {
  background: var(--muyun-selected);
}
.announcement-board__title {
  font-weight: 600;
  overflow-wrap: anywhere;
}
.announcement-board__metadata {
  color: var(--muyun-text-secondary);
  font-size: 0.875em;
}
</style>
