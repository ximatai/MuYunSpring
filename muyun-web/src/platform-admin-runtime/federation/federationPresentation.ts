import type { LanguageContext } from '@muyun/web-core';

export function jsonObject(value: unknown): Record<string, unknown> | undefined {
  try {
    const parsed: unknown = typeof value === 'string' ? JSON.parse(value) : value;
    return parsed != null && typeof parsed === 'object' && !Array.isArray(parsed)
      ? (parsed as Record<string, unknown>)
      : undefined;
  } catch {
    return undefined;
  }
}

export function diagnosticPages(value: unknown): string[] | undefined {
  try {
    const parsed: unknown = typeof value === 'string' ? JSON.parse(value) : value;
    return Array.isArray(parsed) && parsed.every((item) => typeof item === 'string') ? parsed : undefined;
  } catch {
    return undefined;
  }
}

export function statistic(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0 ? value : undefined;
}

export function directoryJobStatus(t: LanguageContext['t'], status: unknown): string {
  switch (status) {
    case 'PARTIAL':
      return t('platform.directory-job.partial', '部分完成');
    case 'SUCCEEDED':
      return t('platform.directory-job.completed', '已完成');
    case 'FAILED':
      return t('platform.directory-job.failed', '运行失败');
    case 'RUNNING':
      return t('platform.directory-job.running', '运行中');
    case 'PENDING':
      return t('platform.directory-job.pending', '等候执行');
    case 'RETRY':
      return t('platform.directory-job.retry', '等待重试');
    case 'CANCELLED':
      return t('platform.directory-job.cancelled', '已取消');
    default:
      return String(status ?? '—');
  }
}
