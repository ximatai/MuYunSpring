import { mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import { page } from 'vitest/browser';
import ExternalIdentityBindings from '@/app/ExternalIdentityBindings.vue';
import LoginView from '@/app/LoginView.vue';
import { WELINK_ORIGIN, WELINK_SCRIPT } from '@/app/weLinkQrCode';
import type { AuthClient, ExternalLoginClient, LoginContextClient } from '@/web-core';
import type { ExternalLoginStart } from '@muyun/web-contracts';
import '@/styles.css';
import 'ant-design-vue/dist/reset.css';

it.each([320, 375])('keeps the full scan frame visible in login and binding at %spx', async (width) => {
  await page.viewport(width, 650);
  window.history.replaceState({}, '', '/?_muyunTenantId=scan-browser');
  const method = { providerId: 'welink', title: 'WeLink', providerType: 'welink' } as const;
  const authorizationUrl = `${WELINK_ORIGIN}/sso/oauth2/sns_authorize`;
  const start: ExternalLoginStart = {
    transactionId: 'browser-fixture',
    state: 'local-state',
    browserProof: 'local-proof',
    authorizationUrl,
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
    qrCode: {
      providerType: 'welink',
      scriptUrl: WELINK_SCRIPT,
      messageOrigin: WELINK_ORIGIN,
      authorizationUrl,
      clientId: 'fixture',
      redirectUri: window.location.href,
      scope: 'snsapi_login',
      state: 'local-state',
    },
  };
  window.wlQrcodeLogin = (options) => {
    const frame = document.createElement('iframe');
    frame.srcdoc = '<p>Synthetic scan frame</p>';
    frame.width = String(options.width);
    frame.height = String(options.height);
    document.getElementById(options.id)?.append(frame);
  };
  const external = {
    startLogin: vi.fn().mockResolvedValue(start),
    startBind: vi.fn().mockResolvedValue(start),
    identities: vi.fn().mockResolvedValue({ bindings: [], bindableProviders: [method] }),
  } as unknown as ExternalLoginClient;
  const context = {
    loginContext: vi.fn().mockResolvedValue({ externalLoginMethods: [method] }),
  } as unknown as LoginContextClient;
  const login = mount(LoginView, {
    attachTo: document.body,
    props: { authClient: {} as AuthClient, loginContextClient: context, externalLoginClient: external },
  });
  const assertVisibleFrame = async () => {
    await expect
      .poll(() => {
        const frame = document.querySelector('.welink-qr iframe');
        const viewport = frame?.closest('.welink-qr-viewport');
        if (!frame || !viewport) return false;
        const rect = frame.getBoundingClientRect();
        const bounds = viewport.getBoundingClientRect();
        return (
          rect.width > 200 &&
          rect.left >= bounds.left - 1 &&
          rect.right <= bounds.right + 1 &&
          rect.right <= width &&
          document.documentElement.scrollWidth <= width
        );
      })
      .toBe(true);
  };
  try {
    await page.getByRole('button', { name: '使用 WeLink 登录' }).click();
    await assertVisibleFrame();
    await expect.poll(() => document.activeElement?.className).toBe('login-scan-title');
    await page.getByRole('button', { name: '返回账号密码登录' }).click();
    await expect.poll(() => document.activeElement?.getAttribute('autocomplete')).toBe('username');
    login.unmount();
    const binding = mount(ExternalIdentityBindings, {
      attachTo: document.body,
      props: { token: 'fixture-session', client: external, accountName: '现有测试账号' },
    });
    try {
      await page.getByRole('button', { name: '去绑定' }).click();
      await assertVisibleFrame();
      await page.getByRole('button', { name: /取\s*消/ }).click();
      await expect.poll(() => document.activeElement?.textContent?.trim()).toBe('去绑定');
      expect(window.sessionStorage.getItem('muyun.externalLogin.pending')).toBeNull();
    } finally {
      binding.unmount();
    }
  } finally {
    if (login.exists()) login.unmount();
    delete window.wlQrcodeLogin;
    window.sessionStorage.clear();
    window.history.replaceState({}, '', '/');
  }
});
