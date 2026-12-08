import { inject, provide, type InjectionKey, type Ref } from 'vue';
import type { CurrentUser } from '@muyun/web-contracts';

const currentUserKey: InjectionKey<Readonly<Ref<CurrentUser | undefined>>> = Symbol('muyun.current-user');
const authenticationScopeKey: InjectionKey<Readonly<Ref<symbol>>> = Symbol('muyun.authentication-scope');

export function provideCurrentUserContext(
  currentUser: Readonly<Ref<CurrentUser | undefined>>,
  authenticationScope?: Readonly<Ref<symbol>>,
) {
  provide(currentUserKey, currentUser);
  if (authenticationScope) provide(authenticationScopeKey, authenticationScope);
}

export function useAuthenticationScope() {
  return inject(authenticationScopeKey, undefined);
}

export function useCurrentUserContext() {
  return inject(currentUserKey, undefined);
}
