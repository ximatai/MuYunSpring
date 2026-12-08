import { describe, expect, it } from 'vitest';
import { uiThemeSkinById } from '@/vue-ui-antdv';
import { applyWorkbenchThemeColors, workbenchSurfaceTones } from '@/app/workbenchThemeColors';

function contrast(first: string, second: string) {
  const luminance = (hex: string) =>
    [1, 3, 5]
      .map((offset) => Number.parseInt(hex.slice(offset, offset + 2), 16) / 255)
      .map((value) => (value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4))
      .reduce((result, value, index) => result + value * [0.2126, 0.7152, 0.0722][index], 0);
  const values = [luminance(first), luminance(second)].sort((a, b) => a - b);
  return (values[1] + 0.05) / (values[0] + 0.05);
}

describe('constrained workbench palette', () => {
  it.each(['light-blue', 'dark-graphite'] as const)(
    'keeps %s primary actions and text readable at color extremes',
    (id) => {
      const { theme } = uiThemeSkinById(id);
      for (const seed of ['#000000', '#FFFFFF', '#FF0000', '#00FF00', '#0000FF', '#777777']) {
        const result = applyWorkbenchThemeColors(theme, { primary: seed, accent: seed });
        expect(result.appearance).toBe(theme.appearance);
        for (const role of ['positive', 'warning', 'danger', 'info', 'support'] as const)
          expect(result[role]).toBe(theme[role]);
        for (const role of ['theme', 'brandAccent'] as const) {
          const { base, hover, active, onBase, soft, softText } = result[role];
          for (const surface of [base, hover, active]) {
            expect(contrast(surface, onBase)).toBeGreaterThanOrEqual(4.5);
            if (role === 'theme')
              expect(contrast(surface, theme.support.surface)).toBeGreaterThanOrEqual(4.5);
          }
          expect(contrast(soft, softText)).toBeGreaterThanOrEqual(4.5);
        }
      }
    },
  );

  it('preserves untouched base palettes and ignores non-hex input', () => {
    const { theme } = uiThemeSkinById('dark-graphite');
    expect(applyWorkbenchThemeColors(theme, { primary: 'var(--danger)', accent: '#123456\n' })).toBe(theme);
    expect(applyWorkbenchThemeColors(theme, { accent: '#ffb668' }).theme).toBe(theme.theme);
  });

  it.each(['light-blue', 'light-amber', 'dark-navy', 'dark-graphite'])(
    'supplies distinct readable surfaces while inheriting the skin roles for %s',
    (id) => {
      const { theme } = uiThemeSkinById(id);
      const surfaces = new Set<string>();
      for (const surfaceTone of workbenchSurfaceTones) {
        const result = applyWorkbenchThemeColors(theme, { surfaceTone });
        const support = result.support;
        surfaces.add(support.surface);
        expect(result.appearance).toBe(theme.appearance);
        for (const role of ['brandAccent', 'positive', 'warning', 'danger', 'info'] as const)
          expect(result[role]).toBe(theme[role]);
        expect(support.surface).not.toBe(support.canvas);
        for (const background of [
          support.page,
          support.canvas,
          support.surface,
          support.elevated,
          support.hover,
        ]) {
          for (const foreground of [support.text, support.textBody, support.textMuted])
            expect(contrast(background, foreground)).toBeGreaterThanOrEqual(4.5);
        }
        const overridden = applyWorkbenchThemeColors(theme, { primary: '#6248A0', surfaceTone });
        expect(contrast(overridden.theme.base, overridden.support.surface)).toBeGreaterThanOrEqual(4.5);
      }
      expect(surfaces.size).toBe(3);
    },
  );

  it('adjusts a link color against an RGB product surface and a tinted preset', () => {
    const { theme } = uiThemeSkinById('light-blue');
    const rgbSurface = { ...theme, support: { ...theme.support, surface: 'rgb(224 224 224)' } };
    const withOverride = applyWorkbenchThemeColors(rgbSurface, { primary: '#767676' });
    expect(contrast(withOverride.theme.base, '#E0E0E0')).toBeGreaterThanOrEqual(4.5);
    const borderline = { ...theme, theme: { ...theme.theme, base: '#767676' } };
    const tinted = applyWorkbenchThemeColors(borderline, { surfaceTone: 'warm' });
    expect(contrast(tinted.theme.base, tinted.support.surface)).toBeGreaterThanOrEqual(4.5);
  });
});
