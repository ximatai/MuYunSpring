<script setup lang="ts">
import {
  computed,
  nextTick,
  onActivated,
  onDeactivated,
  onMounted,
  onScopeDispose,
  ref,
  shallowRef,
  useId,
  watch,
} from 'vue';
import type { CurrentUser, WebPageResponse } from '@muyun/web-contracts';
import {
  createUuid,
  normalizeError,
  useLanguageContext,
  useWorkspaceViewUnsavedState,
  usePlatformTimeZoneContext,
  userFacingErrorMessage,
} from '@muyun/web-core';
import {
  UserPicker,
  RecordFieldLabel,
  formatPlatformDateTime,
  RichTextContent,
  RichTextEditor,
  richTextFormat,
  richTextExtendedFormat,
} from '@muyun/platform-components';
import {
  UiButton,
  UiCheckbox,
  UiEmpty,
  UiError,
  UiInput,
  UiSelect,
  UiSpin,
  confirmAction,
} from '@muyun/vue-ui-antdv';
import type { InternalMailClient, MailBox, MailDetail, MailSummary, ReceiptMode } from './internalMailClient';

import {
  isValidRichText,
  richTextDocumentFormat,
  plainTextDocument,
  serializeRichText,
} from '@/platform-components/richTextDocument';

const props = defineProps<{
  client: InternalMailClient;
  currentUser: CurrentUser;
  linkedMailId?: string;
  linkedMailBox: MailBox;
  refreshRevision: number;
}>();
const emit = defineEmits<{ returnToMailbox: [] }>();
const language = useLanguageContext();
const hostTimeZone = usePlatformTimeZoneContext();
const localRevision = ref(0);
const active = ref(false);
const box = ref<MailBox>('inbox');
const page = ref(1);
const list = shallowRef<WebPageResponse<MailSummary>>();
const listFailed = ref(false);
const retry = ref(0);
const detail = shallowRef<MailDetail>();
const activeId = ref<string>();
const workspace = ref<HTMLElement>();
const detailHeading = ref<HTMLElement>();
const rowIdPrefix = useId();
const opening = ref(false);
const busy = ref(false);
const error = ref('');
type DeliveryIntent = {
  request: () => Promise<{ id: string }>;
  complete: () => void | Promise<void>;
};
const pendingDelivery = shallowRef<DeliveryIntent>();
const deliveryLocked = computed(() => busy.value || Boolean(pendingDelivery.value));
const editor = ref<'send' | 'revise'>();
const originalDraft = ref('');
const subject = ref('');
const body = ref('');
const originalRevisionBody = ref('');
const plainTextRevision = ref(false);
const replyBody = ref('');
const sendDraftId = ref(createUuid());
const replyDraftId = ref(createUuid());
const bodyImagesUnsettled = ref(false);
const replyImagesUnsettled = ref(false);
const composeImages = computed(() => {
  if (editor.value === 'revise' && activeId.value) {
    return props.client.draftImages(activeId.value, activeId.value, 'sent', true);
  }
  return editor.value === 'send' ? props.client.draftImages(sendDraftId.value) : undefined;
});
const replyImages = computed(() =>
  activeId.value ? props.client.draftImages(replyDraftId.value, activeId.value, box.value) : undefined,
);
const bodyUnchanged = computed(() => editor.value === 'revise' && body.value === originalRevisionBody.value);
const bodyValid = computed(() => {
  if (bodyUnchanged.value) return true;
  if (editor.value === 'revise' && plainTextRevision.value) {
    return Boolean(body.value.trim()) && body.value.length <= 50_000;
  }
  return isValidRichText(body.value);
});
const replyValid = computed(() => isValidRichText(replyBody.value));
const subjectValid = computed(() => Boolean(subject.value.trim()) && subject.value.trim().length <= 200);
const editorReady = computed(
  () =>
    subjectValid.value &&
    bodyValid.value &&
    !bodyImagesUnsettled.value &&
    (editor.value !== 'send' || allTenant.value || (recipientsReady.value && recipients.value.length > 0)),
);
const replying = ref(false);
const recipients = ref<string[]>([]);
const recipientsReady = ref(true);
const allTenant = ref(false);
const receiptMode = ref<ReceiptMode>('NONE');
const repliesAllowed = ref(true);
const sourceIdentity = computed(() => ({
  targetModuleAlias: 'iam.user',
  source: { kind: 'businessPurpose' as const, id: 'platform.internal_mail.recipients' },
  authorizationScope: props.currentUser.tenantId,
}));
let openRequest: AbortController | undefined;
let disposed = false;

function t(key: string, fallback: string, args?: Record<string, unknown>) {
  return language.t(`platform.workbench.internal-mail.${key}`, fallback, args);
}

const receiptOptions = computed(() => [
  { value: 'NONE', label: t('receipt-none', '无需回执') },
  { value: 'READ', label: t('receipt-read', '已读回执') },
  { value: 'ACKNOWLEDGMENT', label: t('receipt-acknowledgment', '要求签收') },
]);
const message = computed(() => detail.value?.message);
const messageReader = computed(() =>
  activeId.value ? props.client.imageReader(box.value, activeId.value) : undefined,
);
const replyReaders = computed(
  () =>
    new Map(
      activeId.value && message.value
        ? message.value.replies.map((reply) => [
            reply.id,
            props.client.imageReader(box.value, activeId.value!, reply.id),
          ])
        : [],
    ),
);
const dialog = computed(() => message.value?.receipts.length === 1);
const mayRemove = computed(() => box.value === 'inbox' || Boolean(detail.value?.recalledAt));
const draft = computed(() =>
  JSON.stringify([
    subject.value,
    body.value,
    recipients.value,
    allTenant.value,
    receiptMode.value,
    repliesAllowed.value,
  ]),
);
const dirty = computed(
  () =>
    Boolean(pendingDelivery.value) ||
    Boolean(replyBody.value) ||
    replyImagesUnsettled.value ||
    Boolean(editor.value && (draft.value !== originalDraft.value || bodyImagesUnsettled.value)),
);
useWorkspaceViewUnsavedState(
  () => (pendingDelivery.value ? t('delivery-pending', '站内信发送结果待确认') : t('title', '站内信')),
  () => dirty.value,
  () => busy.value,
);

watch(
  [active, box, page, () => props.refreshRevision, localRevision, retry],
  async ([isActive, selectedBox, selectedPage], _, onCleanup) => {
    if (!isActive) return;
    const request = new AbortController();
    onCleanup(() => request.abort());
    listFailed.value = false;
    try {
      const result = await props.client.page(selectedBox, selectedPage, request.signal);
      if (request.signal.aborted || !active.value) return;
      if (result.records.length === 0 && selectedPage > 1 && result.pages < selectedPage) {
        page.value = Math.max(result.pages, 1);
      } else {
        list.value = result;
      }
    } catch {
      if (!request.signal.aborted && active.value) listFailed.value = true;
    }
  },
  { immediate: true },
);

// The shell mounts an active page or activates its KeepAlive entry. Merely restoring inactive tabs
// or refreshing the read-only list must never request a body.
onMounted(() => {
  active.value = true;
});
onActivated(() => {
  active.value = true;
});
onDeactivated(() => {
  active.value = false;
});
let handledTarget: string | undefined;
let focusAfterLinkClears: { id?: string } | undefined;
watch(
  [() => props.linkedMailId, () => props.linkedMailBox, active, busy],
  async ([id, mailbox, isActive, saving], _, onCleanup) => {
    if (!id) {
      handledTarget = undefined;
      if (isActive && !saving && focusAfterLinkClears) {
        const { id: focusId } = focusAfterLinkClears;
        focusAfterLinkClears = undefined;
        await focusMailbox(focusId);
      }
      return;
    }
    const target = `${mailbox}/${id}`;
    if (!isActive || saving || target === handledTarget) return;
    handledTarget = target;
    let cancelled = false;
    onCleanup(() => {
      cancelled = true;
    });
    if (!(await confirmDiscardDraft()) || cancelled || disposed) return;
    selectBox(mailbox);
    await enterThread(id);
  },
);

onScopeDispose(() => {
  disposed = true;
  openRequest?.abort();
});

function clearDetail() {
  openRequest?.abort();
  activeId.value = undefined;
  detail.value = undefined;
  opening.value = false;
  clearReplyDraft();
  pendingDelivery.value = undefined;
  error.value = '';
}

function clearReplyDraft() {
  replyBody.value = '';
  replyDraftId.value = createUuid();
  replyImagesUnsettled.value = false;
  replying.value = false;
}

function selectBox(next: MailBox) {
  if (box.value !== next) {
    box.value = next;
    page.value = 1;
    list.value = undefined;
  }
  editor.value = undefined;
  clearDetail();
}

function goToPage(next: number) {
  page.value = next;
  list.value = undefined;
}

async function confirmDiscardDraft() {
  if (busy.value) return false;
  if (!dirty.value) return true;
  return confirmAction(
    {
      title: t('discard-draft', '放弃草稿'),
      content: pendingDelivery.value
        ? t(
            'confirm-discard-delivery',
            '原发送结果尚未确认。离开将丢失重试标识，请先在发件箱或会话核对原结果。',
          )
        : t('confirm-discard-draft', '当前草稿尚未保存，确认放弃？'),
      okText: t('discard-draft', '放弃草稿'),
      danger: true,
    },
    language,
  );
}

async function open(id: string) {
  if (!active.value) return;
  openRequest?.abort();
  const request = new AbortController();
  openRequest = request;
  activeId.value = id;
  opening.value = true;
  error.value = '';
  try {
    const result = await props.client.open(box.value, id, request.signal);
    if (request.signal.aborted) return;
    detail.value = result;
    localRevision.value++;
  } catch (failure) {
    if (!request.signal.aborted) {
      const cause = normalizeError(failure);
      error.value =
        cause.status === 403
          ? t('mail-unavailable', '该站内信不可查看')
          : userFacingErrorMessage(cause, language);
    }
  } finally {
    if (!request.signal.aborted) opening.value = false;
  }
}

async function enterThread(id: string) {
  focusAfterLinkClears = undefined;
  const request = open(id);
  await nextTick();
  const backButton = workspace.value?.querySelector<HTMLButtonElement>('[data-mail-back]');
  if (!active.value || activeId.value !== id) return;
  backButton?.focus();
  await request;
  await nextTick();
  if (active.value && activeId.value === id && document.activeElement === backButton) {
    detailHeading.value?.focus();
  }
}

async function focusMailbox(id?: string) {
  await nextTick();
  if (!active.value || activeId.value || editor.value) return;
  const row = Array.from(workspace.value?.querySelectorAll<HTMLButtonElement>('[data-mail-id]') ?? []).find(
    (button) => button.dataset.mailId === id,
  );
  (row ?? workspace.value?.querySelector<HTMLButtonElement>('button[aria-pressed="true"]'))?.focus();
}

function returnToMailbox(focusId?: string) {
  clearDetail();
  // The workbench can detach this page while committing the new URL, invalidating local focus.
  if (props.linkedMailId) focusAfterLinkClears = { id: focusId };
  emit('returnToMailbox');
}

async function act(operation: () => Promise<unknown>, success: () => void | Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    await operation();
    if (!disposed) await success();
  } catch (failure) {
    if (!disposed) error.value = userFacingErrorMessage(normalizeError(failure), language);
  } finally {
    busy.value = false;
  }
}

function deliver(intent: DeliveryIntent) {
  return act(async () => {
    try {
      const result = await intent.request();
      if (typeof result?.id !== 'string' || !result.id) throw new Error('Missing internal mail delivery id');
      pendingDelivery.value = undefined;
    } catch (failure) {
      const { status, code } = normalizeError(failure);
      if (
        code !== 'platform.internal-mail.delivery-request-conflict' &&
        (pendingDelivery.value || status == null || status === 408 || status === 429 || status >= 500)
      ) {
        pendingDelivery.value = intent;
      } else {
        pendingDelivery.value = undefined;
      }
      throw failure;
    }
  }, intent.complete);
}

function retryDelivery() {
  if (pendingDelivery.value) return deliver(pendingDelivery.value);
}

function compose() {
  clearDetail();
  sendDraftId.value = createUuid();
  bodyImagesUnsettled.value = false;
  subject.value = '';
  body.value = '';
  recipients.value = [];
  recipientsReady.value = true;
  allTenant.value = false;
  receiptMode.value = 'NONE';
  repliesAllowed.value = true;
  originalDraft.value = draft.value;
  editor.value = 'send';
}

async function back() {
  if (!(await confirmDiscardDraft())) return;
  if (editor.value === 'revise') {
    editor.value = undefined;
    error.value = '';
    await nextTick();
    if (active.value) detailHeading.value?.focus();
    return;
  }
  const previousId = activeId.value;
  editor.value = undefined;
  returnToMailbox(previousId);
  await focusMailbox(previousId);
}

async function startRevision() {
  const id = activeId.value;
  if (!message.value?.mayReviseOrRecall || deliveryLocked.value || !(await confirmDiscardDraft())) return;
  if (!active.value || activeId.value !== id || !message.value?.mayReviseOrRecall || deliveryLocked.value)
    return;
  clearReplyDraft();
  const saved = message.value;
  if (!saved) return;
  subject.value = saved.subject;
  const rich = saved.bodyFormat === richTextFormat || saved.bodyFormat === richTextExtendedFormat;
  const document = rich ? saved.body : serializeRichText(plainTextDocument(saved.body));
  plainTextRevision.value = !rich && !isValidRichText(document);
  body.value = plainTextRevision.value ? saved.body : document;
  originalRevisionBody.value = body.value;
  error.value = '';
  bodyImagesUnsettled.value = false;
  originalDraft.value = draft.value;
  editor.value = 'revise';
}

function submitEditor() {
  if (deliveryLocked.value || !editorReady.value) return;
  const id = activeId.value;
  if (editor.value === 'revise' && id) {
    const changedBody = bodyUnchanged.value ? undefined : body.value;
    const format =
      changedBody === undefined || plainTextRevision.value
        ? undefined
        : message.value?.bodyFormat === richTextExtendedFormat
          ? richTextExtendedFormat
          : richTextDocumentFormat(changedBody);
    return act(
      () => props.client.revise(id, subject.value, changedBody, format),
      async () => {
        editor.value = undefined;
        await open(id);
      },
    );
  }
  const tenantId = props.currentUser.tenantId;
  if (!tenantId || (!allTenant.value && (!recipientsReady.value || recipients.value.length === 0))) return;
  const request = {
    requestId: sendDraftId.value,
    subject: subject.value,
    body: body.value,
    bodyFormat: richTextDocumentFormat(body.value),
    receiptMode: receiptMode.value,
    repliesAllowed: repliesAllowed.value,
    recipients: allTenant.value ? { tenantIds: [tenantId] } : { userIds: [...recipients.value] },
  };
  return deliver({
    request: () => props.client.send(request),
    complete: () => {
      selectBox('sent');
      if (page.value !== 1) goToPage(1);
      localRevision.value++;
    },
  });
}

async function chooseAccounts(body: Parameters<InternalMailClient['candidates']>[0]) {
  const result = await props.client.candidates(body);
  return {
    records: result.records.map(({ id, username }) => ({ id, title: username, account: username })),
    total: result.total,
  };
}

function searchUsers({ keyword, pageNum, pageSize }: { keyword: string; pageNum: number; pageSize: number }) {
  return chooseAccounts({ keyword, page: { pageNum, pageSize } });
}

async function resolveUsers(ids: string[]) {
  if (ids.length === 0) return [];
  return (await chooseAccounts({ ids, page: { pageNum: 1, pageSize: ids.length } })).records;
}

function submitReply(id: string) {
  if (deliveryLocked.value || !replyValid.value || replyImagesUnsettled.value) return;
  const requestId = replyDraftId.value;
  const mailbox = box.value;
  const body = replyBody.value;
  return deliver({
    request: () => props.client.reply(mailbox, id, body, requestId, richTextDocumentFormat(body)),
    complete: async () => {
      clearReplyDraft();
      await open(id);
    },
  });
}

function acknowledge(id: string) {
  return act(
    () => props.client.acknowledge(id),
    () => open(id),
  );
}

async function destructiveAction(id: string, action: 'recall' | 'remove') {
  const fromList = !activeId.value;
  const recall = action === 'recall';
  const selectedBox = box.value;
  const title = recall ? t('recall', '撤回') : t('remove', '删除');
  const confirmed = await confirmAction(
    {
      title,
      content: recall
        ? t('confirm-recall', '确认撤回这封站内信？撤回后收件人将无法打开正文。')
        : t('confirm-remove', '确认从当前信箱删除这条记录？'),
      okText: title,
      danger: true,
    },
    language,
  );
  if (!confirmed || disposed || !active.value || box.value !== selectedBox || deliveryLocked.value) return;
  if (fromList ? activeId.value || editor.value : activeId.value !== id) return;
  await act(
    () => (recall ? props.client.recall(id) : props.client.remove(selectedBox, id)),
    async () => {
      if (recall) await open(id);
      else {
        if (!fromList) returnToMailbox();
        localRevision.value++;
      }
    },
  );
  if (!recall && !error.value) await focusMailbox();
}

function date(value: string) {
  return formatPlatformDateTime(value, {
    language,
    timeZone: props.currentUser.timeZone ?? hostTimeZone?.value,
    precision: 'minute',
  }).text;
}
</script>

<template>
  <section ref="workspace" class="internal-mail" :aria-label="t('title', '站内信')">
    <div class="mail-actions">
      <template v-if="!activeId && !editor">
        <UiButton
          size="small"
          :selected="box === 'inbox'"
          :aria-pressed="box === 'inbox'"
          :disabled="busy"
          @click="selectBox('inbox')"
        >
          {{ t('inbox', '收件箱') }}
        </UiButton>
        <UiButton
          size="small"
          :selected="box === 'sent'"
          :aria-pressed="box === 'sent'"
          :disabled="busy"
          @click="selectBox('sent')"
        >
          {{ t('sent', '发件箱') }}
        </UiButton>
        <UiButton
          size="small"
          type="primary"
          icon-name="edit"
          :aria-label="t('compose', '写信')"
          :disabled="busy"
          @click="compose"
        >
          {{ t('compose', '写信') }}
        </UiButton>
      </template>
      <UiButton v-else data-mail-back size="small" type="link" :disabled="busy" @click="back">
        {{ t('back', '返回') }}
      </UiButton>
      <UiButton
        v-if="activeId && !editor"
        size="small"
        type="link"
        :disabled="deliveryLocked || opening"
        @click="open(activeId)"
      >
        {{ t('refresh-thread', '刷新会话') }}
      </UiButton>
    </div>

    <template v-if="pendingDelivery">
      <UiError :message="t('delivery-unknown', '发送结果尚未确认。重试会继续使用原请求，不会重复发送。')" />
      <UiButton :loading="busy" @click="retryDelivery">
        {{ t('retry-delivery', '重试同一请求') }}
      </UiButton>
    </template>
    <UiError v-else-if="error" :message="error" />

    <form v-if="editor" class="mail-form mail-compose" @submit.prevent="submitEditor">
      <h2 class="mail-title">
        {{ editor === 'send' ? t('compose', '写信') : t('revise', '修改') }}
      </h2>
      <div v-if="editor === 'send'" class="mail-field">
        <RecordFieldLabel required>{{ t('recipient-label', '收件人') }}</RecordFieldLabel>
        <UserPicker
          v-if="!allTenant"
          :value="recipients"
          :source-identity="sourceIdentity"
          :placeholder="t('select-recipients', '选择收件人')"
          :title="t('select-recipients', '选择收件人')"
          :disabled="deliveryLocked"
          :max-selection="100"
          :search-page="searchUsers"
          :resolve-users="resolveUsers"
          multiple
          @update:value="recipients = Array.isArray($event) ? $event : []"
          @validity-change="recipientsReady = $event.valid"
        />
        <UiCheckbox v-model:checked="allTenant" :disabled="deliveryLocked">
          {{ t('all-tenant', '发给当前租户的所有启用账号') }}
        </UiCheckbox>
      </div>
      <label class="mail-field">
        <RecordFieldLabel required>{{ t('subject', '主题') }}</RecordFieldLabel>
        <UiInput
          v-model:value="subject"
          :aria-label="t('subject', '主题')"
          :disabled="deliveryLocked"
          required
        />
      </label>
      <div class="mail-field">
        <RecordFieldLabel required>{{ t('body', '正文') }}</RecordFieldLabel>
        <template v-if="editor === 'revise' && plainTextRevision">
          <textarea
            v-model="body"
            class="mail-plain-body"
            :aria-label="t('body', '正文')"
            :disabled="deliveryLocked"
            :aria-invalid="!bodyValid"
            maxlength="50000"
            rows="8"
            required
          />
          <p class="mail-plain-body-note">
            {{ t('legacy-plain-body', '为保留原有内容，此正文使用纯文本编辑。') }}
          </p>
        </template>
        <RichTextEditor
          v-else
          v-model:value="body"
          :images="composeImages"
          :label="t('body', '正文')"
          :disabled="deliveryLocked"
          :invalid="Boolean(body) && !bodyValid"
          required
          @images-unsettled="bodyImagesUnsettled = $event"
        />
        <p
          v-if="body && !bodyValid && !(editor === 'revise' && plainTextRevision)"
          class="mail-field-error"
          role="alert"
        >
          {{ language.t('platform.rich-text.invalid', '富文本内容无效或超出支持范围') }}
        </p>
      </div>
      <div class="mail-compose-footer">
        <div v-if="editor === 'send'" class="mail-options">
          <label class="mail-receipt-mode">
            <RecordFieldLabel>{{ t('receipt-mode', '回执方式') }}</RecordFieldLabel>
            <UiSelect
              :value="receiptMode"
              :options="receiptOptions"
              :aria-label="t('receipt-mode', '回执方式')"
              :disabled="deliveryLocked"
              :allow-clear="false"
              @update:value="receiptMode = $event as ReceiptMode"
            />
          </label>
          <UiCheckbox v-model:checked="repliesAllowed" :disabled="deliveryLocked">
            {{ t('allow-replies', '允许回复') }}
          </UiCheckbox>
        </div>
        <UiButton
          type="primary"
          html-type="submit"
          :loading="busy"
          :disabled="deliveryLocked || !editorReady"
        >
          {{ editor === 'send' ? t('send', '发送') : t('save-revision', '保存修改') }}
        </UiButton>
      </div>
    </form>

    <template v-else-if="activeId">
      <UiSpin v-if="opening && !detail" />
      <p v-else-if="detail?.recalledAt">{{ t('recalled', '这封站内信已撤回。') }}</p>
      <template v-else-if="message">
        <h2 ref="detailHeading" class="mail-title" tabindex="-1">{{ message.subject }}</h2>
        <div class="mail-thread" :class="{ 'mail-thread-conversation': dialog }">
          <article class="mail-entry" :class="{ 'mail-entry-own': message.sender.id === currentUser.userId }">
            <header>
              <strong>{{ message.sender.username }}</strong>
              <time :datetime="message.sentAt">{{ date(message.sentAt) }}</time>
            </header>
            <RichTextContent
              :body="message.body"
              :body-format="message.bodyFormat"
              :read-image="messageReader"
            />
          </article>
          <article
            v-for="reply in message.replies"
            :key="reply.id"
            class="mail-entry"
            :class="{ 'mail-entry-own': reply.author.id === currentUser.userId }"
          >
            <header>
              <strong>{{ reply.author.username }}</strong>
              <time :datetime="reply.createdAt">{{ date(reply.createdAt) }}</time>
            </header>
            <RichTextContent
              :body="reply.body"
              :body-format="reply.bodyFormat"
              :read-image="replyReaders.get(reply.id)"
            />
          </article>
        </div>

        <details class="mail-receipts">
          <summary>{{ t('recipients', '收件人（{count}）', { count: message.receipts.length }) }}</summary>
          <ul>
            <li v-for="receipt in message.receipts" :key="receipt.recipient.id">
              <span>{{ receipt.recipient.username }}</span>
              <span v-if="message.receiptMode !== 'NONE'">
                {{
                  receipt.readAt
                    ? t('read-at', '已读 · {time}', { time: date(receipt.readAt) })
                    : t('unread', '未读')
                }}
              </span>
              <span v-if="message.receiptMode === 'ACKNOWLEDGMENT'">
                {{
                  receipt.acknowledgedAt
                    ? t('acknowledged-at', '已签收 · {time}', { time: date(receipt.acknowledgedAt) })
                    : t('not-acknowledged', '未签收')
                }}
              </span>
            </li>
          </ul>
        </details>
        <form
          v-if="message.mayReply && replying"
          class="mail-form mail-reply"
          @submit.prevent="submitReply(activeId)"
        >
          <RecordFieldLabel required>{{ t('reply', '回复') }}</RecordFieldLabel>
          <RichTextEditor
            v-model:value="replyBody"
            :images="replyImages"
            :label="t('reply', '回复')"
            :disabled="deliveryLocked"
            :invalid="Boolean(replyBody) && !replyValid"
            required
            autofocus
            @images-unsettled="replyImagesUnsettled = $event"
          />
          <p v-if="replyBody && !replyValid" class="mail-field-error" role="alert">
            {{ language.t('platform.rich-text.invalid', '富文本内容无效或超出支持范围') }}
          </p>
          <UiButton
            size="small"
            type="primary"
            html-type="submit"
            :loading="busy"
            :disabled="deliveryLocked || !replyValid || replyImagesUnsettled"
          >
            {{ t('send-reply', '发送回复') }}
          </UiButton>
        </form>
        <div class="mail-actions">
          <UiButton v-if="message.mayReply && !replying" size="small" @click="replying = true">
            {{ t('reply', '回复') }}
          </UiButton>
          <UiButton
            v-if="message.mayAcknowledge"
            size="small"
            :disabled="deliveryLocked"
            @click="acknowledge(activeId)"
          >
            {{ t('acknowledge', '签收') }}
          </UiButton>
          <template v-if="message.mayReviseOrRecall">
            <UiButton size="small" :disabled="deliveryLocked" @click="startRevision">
              {{ t('revise', '修改') }}
            </UiButton>
            <UiButton size="small" :disabled="deliveryLocked" @click="destructiveAction(activeId, 'recall')">
              {{ t('recall', '撤回') }}
            </UiButton>
          </template>
        </div>
      </template>
      <UiButton
        v-if="detail && mayRemove"
        size="small"
        danger
        :disabled="deliveryLocked"
        @click="destructiveAction(activeId, 'remove')"
      >
        {{ t('remove', '删除') }}
      </UiButton>
    </template>

    <template v-else>
      <template v-if="listFailed">
        <UiError :message="t('load-failed', '暂时无法加载站内信')" />
        <UiButton size="small" @click="retry++">{{ t('retry', '重试') }}</UiButton>
      </template>
      <UiSpin v-else-if="!list" />
      <UiEmpty v-else-if="!list.records.length" :description="t('empty', '当前信箱没有站内信')" />
      <template v-else>
        <ul class="mail-list">
          <li v-for="row in list.records" :key="row.id">
            <UiButton
              :id="`${rowIdPrefix}-${row.id}`"
              type="link"
              class="mail-link"
              :class="{ 'mail-unread': row.unread }"
              :data-mail-id="row.id"
              :disabled="busy"
              @click="enterThread(row.id)"
            >
              {{ row.subject }}
            </UiButton>
            <span>
              {{ row.sender.username }} · <time :datetime="row.activityAt">{{ date(row.activityAt) }}</time>
              <template v-if="row.recalled"> · {{ t('recalled-status', '已撤回') }}</template>
              <template v-else-if="row.unread"> · {{ t('unread', '未读') }}</template>
            </span>
            <UiButton
              v-if="box === 'inbox'"
              type="link"
              size="small"
              class="mail-list-remove"
              danger
              :aria-describedby="`${rowIdPrefix}-${row.id}`"
              :disabled="busy"
              @click="destructiveAction(row.id, 'remove')"
            >
              {{ t('remove', '删除') }}
            </UiButton>
          </li>
        </ul>
        <div v-if="list.pages > 1" class="mail-actions">
          <UiButton size="small" :disabled="busy || page <= 1" @click="goToPage(page - 1)">
            {{ t('previous', '上一页') }}
          </UiButton>
          <UiButton size="small" :disabled="busy || page >= list.pages" @click="goToPage(page + 1)">
            {{ t('next', '下一页') }}
          </UiButton>
        </div>
      </template>
    </template>
  </section>
</template>

<style scoped>
.internal-mail,
.mail-form,
.mail-thread {
  display: grid;
  gap: 12px;
  min-width: 0;
}

.internal-mail {
  width: min(100%, 900px);
  height: 100%;
  min-height: 0;
  box-sizing: border-box;
  overflow: auto;
  overscroll-behavior: contain;
  align-content: start;
  margin-inline: auto;
  padding: clamp(12px, 2vw, 24px);
}

.mail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.mail-title {
  margin: 0;
  font-size: clamp(20px, 3vw, 26px);
  line-height: 1.35;
  color: var(--muyun-text);
  overflow-wrap: anywhere;
}

.mail-compose,
.mail-reply {
  padding: clamp(12px, 2.5vw, 24px);
  border: 1px solid var(--muyun-border);
  border-radius: 10px;
  background: var(--muyun-surface);
}

.mail-compose {
  gap: 18px;
  --muyun-rich-text-min-height: 12em;
}

.mail-field {
  display: grid;
  gap: 6px;
  min-width: 0;
}

.mail-plain-body {
  resize: vertical;
  border: 1px solid var(--muyun-border);
  border-radius: 6px;
  padding: 10px 12px;
  color: inherit;
  background: var(--muyun-surface);
  font: inherit;
}

.mail-plain-body-note {
  margin: 0;
  color: var(--muyun-text-muted);
}

.mail-compose-footer,
.mail-options,
.mail-receipt-mode {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.mail-compose-footer {
  justify-content: space-between;
}
.mail-compose-footer > button {
  margin-inline-start: auto;
}

.mail-receipt-mode :deep(.ant-select) {
  min-width: 8em;
}

.mail-field-error {
  margin: 0;
  color: var(--muyun-danger-text);
}

.mail-list,
.mail-receipts ul {
  display: grid;
  margin: 0;
  padding: 0;
  list-style: none;
}

.mail-list li,
.mail-receipts li {
  display: grid;
  gap: 4px;
  padding: 5px 0;
  border-block-end: 1px solid var(--muyun-border);
  overflow-wrap: anywhere;
}

.mail-list li > span,
.mail-entry header,
.mail-receipts li span + span {
  color: var(--muyun-text-muted);
}

.mail-list li {
  grid-template-columns: minmax(0, 1fr) auto;
}

.mail-list li > span {
  grid-column: 1;
}

.mail-list-remove {
  grid-area: 1 / 2 / span 2;
  align-self: center;
}

.mail-link {
  justify-self: start;
  max-width: 100%;
  height: auto;
  padding: 0;
  text-align: start;
  white-space: normal;
}

.mail-unread {
  font-weight: 600;
}

.mail-entry {
  min-width: 0;
  padding: 12px 16px;
  border: 1px solid var(--muyun-border);
  border-radius: 10px;
  background: var(--muyun-surface);
  overflow-wrap: anywhere;
}

.mail-entry header {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin-bottom: 8px;
  font-size: 12px;
}

.mail-entry header strong {
  font-size: 14px;
  color: var(--muyun-text);
}

.mail-entry p {
  margin: 4px 0 0;
  white-space: pre-wrap;
}

.mail-thread-conversation .mail-entry {
  justify-self: start;
  width: fit-content;
  max-width: min(92%, 70ch);
}

.mail-thread-conversation .mail-entry-own {
  justify-self: end;
  background: var(--muyun-selected);
}

.mail-receipts summary {
  cursor: pointer;
}

.internal-mail > button,
.mail-form > button {
  justify-self: start;
}
</style>
