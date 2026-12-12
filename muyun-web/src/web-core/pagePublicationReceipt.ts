import { identifier, matches, receiptPolicy } from './receiptPolicy';
import { sha256Hex } from './sha256';

export async function pagePublicationDigest(revision: {
  templateAlias?: string;
  templateVersion?: number;
  uiTreeJson?: string;
}) {
  return sha256Hex(JSON.stringify([revision.templateAlias, revision.templateVersion, revision.uiTreeJson]));
}

export const pagePublicationReceipt = receiptPolicy(
  'page-publication',
  ['variantId', 'revisionId', 'contentDigest'],
  (value) => {
    if (
      !matches(value.variantId, identifier) ||
      !matches(value.revisionId, identifier) ||
      !matches(value.contentDigest, /^[a-f0-9]{64}$/)
    )
      throw new Error('无效页面查询引用');
  },
  async (http, reference) => {
    const e = encodeURIComponent;
    const revision = await http.request<{
      id?: string;
      status?: string;
      templateAlias?: string;
      templateVersion?: number;
      uiTreeJson?: string;
    }>({
      path: `/platform.presentation-variant/${e(reference.variantId)}/revisions/view/${e(reference.revisionId)}`,
    });
    return revision.id === reference.revisionId &&
      ['published', 'archived'].includes(revision.status ?? '') &&
      (await pagePublicationDigest(revision)) === reference.contentDigest
      ? { title: '原页面发布已确认', lines: ['本次确认的修订已经发布；当前业务页面以最新生效修订为准。'] }
      : undefined;
  },
);
