import type { LanguageContext } from '@muyun/web-core';

export function isOpenJobRun(status: unknown) {
  return status === 'PENDING' || status === 'RUNNING' || status === 'RETRY';
}

export function jobRunStatus(t: LanguageContext['t'], status: unknown): string {
  switch (status) {
    case 'PARTIAL':
      return t('platform.job-run.partial', '部分完成');
    case 'SUCCEEDED':
      return t('platform.job-run.succeeded', '执行成功');
    case 'FAILED':
      return t('platform.job-run.failed', '运行失败');
    case 'RUNNING':
      return t('platform.job-run.running', '运行中');
    case 'PENDING':
      return t('platform.job-run.pending', '等候执行');
    case 'RETRY':
      return t('platform.job-run.retry', '等待重试');
    case 'CANCELLED':
      return t('platform.job-run.cancelled', '已取消');
    default:
      return String(status ?? '—');
  }
}
