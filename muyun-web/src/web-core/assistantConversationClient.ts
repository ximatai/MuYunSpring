import { lookupOperationReceipt } from './operationReceipt';
import type { OperationReceiptReference, OperationPresentation } from '@muyun/web-contracts';
import type { HttpClient } from './http';
import type { AssistantConversationMessage } from '@muyun/web-contracts';

/** Display-only CODE text; never model history, command inputs or proof of execution. */
export type AssistantControlText =
  | {
      source: import('@muyun/web-contracts').TextReference;
      args?: Record<string, string | number | boolean | null | AssistantControlText>;
    }
  | { parts: Array<string | AssistantControlText> };

export interface AssistantConfigurationTask {
  goal: string;
  mode: 'conversation' | 'visual';
}
/** Optional, non-executable domain links. The wire format remains flat for archived transcripts. */
export interface AssistantConversationReferences {
  configurationTask?: AssistantConfigurationTask;
  planId?: string;
}
export interface AssistantConversationContent extends AssistantConversationReferences {
  /** Scope of model history, not conversation ownership or permission. */
  executionScopeKey?: string;
  title: string;
  messages: Array<{
    role: 'user' | 'assistant' | 'status';
    text: string;
    controlText?: AssistantControlText;
    operationReceipt?: { reference: OperationReceiptReference; executionScopeKey: string };
  }>;
  history: AssistantConversationMessage[];
  pendingRequest?: string;
}
export interface AssistantConversationSnapshot {
  id: string;
  revision: number;
  updatedAt: string;
  content: AssistantConversationContent;
}
export interface AssistantConversationSummary {
  id: string;
  title: string;
  updatedAt: string;
}
export interface AssistantConversationClient {
  lookupOperation?(reference: OperationReceiptReference): Promise<OperationPresentation | undefined>;
  list(scopeKey: string, page: number): Promise<AssistantConversationSummary[]>;
  read(id: string, scopeKey: string): Promise<AssistantConversationSnapshot>;
  save(
    id: string,
    scopeKey: string,
    expectedRevision: number,
    content: AssistantConversationContent,
  ): Promise<AssistantConversationSnapshot>;
}
export function createAssistantConversationClient(http: HttpClient): AssistantConversationClient {
  const path = '/platform.assistant-conversations';
  return {
    lookupOperation: (reference) => lookupOperationReceipt(http, reference),
    list: (scopeKey, page) => http.request({ path, query: { scopeKey, page } }),
    read: (id, scopeKey) => http.request({ path: `${path}/${encodeURIComponent(id)}`, query: { scopeKey } }),
    save: (id, scopeKey, expectedRevision, content) =>
      http.request({
        path: `${path}/${encodeURIComponent(id)}`,
        method: 'PUT',
        query: { scopeKey },
        body: { expectedRevision, content },
      }),
  };
}
