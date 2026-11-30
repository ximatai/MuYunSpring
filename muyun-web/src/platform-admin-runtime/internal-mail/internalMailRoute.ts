import { defineAsyncComponent } from 'vue';
import type { PlatformAdminRoute } from '../platformAdminRoutes';
import { internalMailKey } from './internalMailClient';

export const internalMailRoute = {
  route: '/platform/internal-mail',
  moduleAlias: internalMailKey,
  component: defineAsyncComponent(() => import('../../views/InternalMailView.vue')),
  layout: 'workspace',
} satisfies PlatformAdminRoute;

export const linkedMailQueryKey = 'mailId';
export const linkedMailBoxQueryKey = 'mailBox';
