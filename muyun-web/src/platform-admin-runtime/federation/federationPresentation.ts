import type { LanguageContext } from '@muyun/web-core';
import { jobRunStatus } from '../jobRunPresentation';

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
  return status === 'SUCCEEDED' ? t('platform.directory-job.completed', '已完成') : jobRunStatus(t, status);
}
