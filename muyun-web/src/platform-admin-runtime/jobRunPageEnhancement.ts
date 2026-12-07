import type { ModulePageEnhancement } from '@muyun/dynamic-page-runtime';
import { jobRunStatus } from './jobRunPresentation';

export const jobRunPageEnhancement: ModulePageEnhancement = {
  id: 'platform-job-run-status',
  target: { moduleAlias: 'platform.job_run' },
  detail: {
    availabilityOnlyActions: ['cancel', 'retry'],
    drawerStatus(record, { t }) {
      const status = record.status;
      switch (status) {
        case 'SUCCEEDED':
          return { label: jobRunStatus(t, status), tone: 'success' };
        case 'FAILED':
          return { label: jobRunStatus(t, status), tone: 'error' };
        case 'PARTIAL':
        case 'RETRY':
          return { label: jobRunStatus(t, status), tone: 'warning' };
        case 'RUNNING':
        case 'PENDING':
          return { label: jobRunStatus(t, status), tone: 'processing' };
        case 'CANCELLED':
          return { label: jobRunStatus(t, status), tone: 'default' };
      }
    },
  },
};
