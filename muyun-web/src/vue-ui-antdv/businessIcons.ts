import type { LanguageContext } from '@muyun/web-core';
import iconLabels from '../../../contracts/business-icons.json';
import type { UiIconName } from './components/UiIcon.vue';
import type { UiIconOption } from './types';

const names = Object.keys(iconLabels) as (keyof typeof iconLabels)[];

/** Stable business configuration IDs shared with the platform backend. */
export const businessIconNames: readonly UiIconName[] = Object.freeze(names);

/** Resolve labels using the host's language context. Use inside a computed value to follow language changes. */
export function businessIconOptions(language: Pick<LanguageContext, 't'>): UiIconOption[] {
  return names.map((name) => ({
    name,
    label: language.t(`platform.ui.business-icons.${name}`, iconLabels[name]),
  }));
}
