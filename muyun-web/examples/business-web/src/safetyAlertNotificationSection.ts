import type { MenuTreeNode, NotificationSection } from '@ximatai/muyun-web-app';
import SafetyAlertNotificationPanel from './components/SafetyAlertNotificationPanel.vue';
import { demoAlerts } from './fixtures/safetyAlerts';

const moduleAlias = 'business.safety_alert';

function hasAlertsMenu(menus: MenuTreeNode[]): boolean {
  return menus.some(
    ({ record, children }) =>
      record.enabled !== false && (record.moduleAlias === moduleAlias || hasAlertsMenu(children)),
  );
}

export const safetyAlertNotificationSection: NotificationSection = {
  key: moduleAlias,
  title: (language) => language.t('business.example.safety-alerts'),
  countLabel: (language) => language.t('business.example.safety-alerts-count'),
  iconName: 'notification',
  isVisible: ({ currentUser, menus }) => Boolean(currentUser.tenantId) && hasAlertsMenu(menus),
  async loadCount({ currentUser }) {
    return demoAlerts(currentUser.tenantId).length;
  },
  component: SafetyAlertNotificationPanel,
};
