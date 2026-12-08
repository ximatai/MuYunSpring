import type { WorkbenchSurfaceTone, WorkbenchThemeColors } from '@muyun/web-contracts';
import type { UiSupportTheme, UiTheme, UiThemeTone } from '@muyun/vue-ui-antdv';

export const workbenchSurfaceTones = [
  'neutral',
  'warm',
  'cool',
] as const satisfies readonly WorkbenchSurfaceTone[];

export function isWorkbenchSurfaceTone(value: unknown): value is WorkbenchSurfaceTone {
  return workbenchSurfaceTones.some((tone) => value === tone);
}

export function isWorkbenchThemeColor(value: unknown): value is string {
  return typeof value === 'string' && value.length === 7 && /^#[0-9a-f]{6}$/i.test(value);
}

type Rgb = [number, number, number];
const white = '#FFFFFF';
const black = '#000000';

function rgb(color: string): Rgb {
  return [1, 3, 5].map((index) => Number.parseInt(color.slice(index, index + 2), 16)) as Rgb;
}

function solidHex(color: string): string | undefined {
  if (color.length === 7 && /^#[0-9a-f]{6}$/i.test(color)) return color;
  if (/^#[0-9a-f]{3}$/i.test(color)) return '#' + [...color.slice(1)].map((digit) => digit + digit).join('');
  const match = /^rgb\(\s*(\d{1,3})(?:\s*,\s*|\s+)(\d{1,3})(?:\s*,\s*|\s+)(\d{1,3})\s*\)$/i.exec(color);
  if (!match) return undefined;
  const channels = match.slice(1).map(Number);
  return channels.every((channel) => channel <= 255)
    ? '#' + channels.map((channel) => channel.toString(16).padStart(2, '0')).join('')
    : undefined;
}

function mix(from: string, to: string, proportion: number) {
  const target = rgb(to);
  return (
    '#' +
    rgb(from)
      .map((channel, index) =>
        Math.round(channel + (target[index] - channel) * proportion)
          .toString(16)
          .padStart(2, '0'),
      )
      .join('')
      .toUpperCase()
  );
}

function luminance(color: string) {
  const [red, green, blue] = rgb(color).map((channel) => {
    const srgb = channel / 255;
    return srgb <= 0.04045 ? srgb / 12.92 : ((srgb + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
}

function contrast(first: string, second: string) {
  const a = luminance(first);
  const b = luminance(second);
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
}

function ensureContrast(color: string, against: readonly string[], extreme: string, minimum = 4.5) {
  for (let step = 0; step < 100; step++) {
    const candidate = mix(color, extreme, step / 100);
    if (against.every((background) => contrast(candidate, background) >= minimum)) return candidate;
  }
  return extreme;
}

function deriveTone(
  seed: string,
  theme: UiTheme,
  role: 'theme' | 'brandAccent',
  backgrounds?: string[],
): UiThemeTone {
  const isDark = theme.appearance === 'dark';
  const surface = solidHex(theme.support.surface) ?? (isDark ? '#172033' : white);
  const foreground =
    role === 'theme'
      ? isDark
        ? black
        : white
      : contrast(seed, white) >= contrast(seed, black)
        ? white
        : black;
  const shade = foreground === black ? white : black;
  const surfaces = [foreground, ...(backgrounds ?? [])];
  const base = ensureContrast(seed, surfaces, shade);
  const hover = ensureContrast(mix(base, foreground, 0.1), surfaces, shade);
  const active = ensureContrast(mix(base, shade, 0.18), surfaces, shade);
  const soft = mix(surface, base, 0.13);
  const disabled = mix(surface, base, 0.24);
  const readable = isDark ? white : black;
  return {
    base,
    onBase: foreground,
    hover,
    active,
    soft,
    softText: ensureContrast(base, [soft], readable),
    border: mix(surface, base, 0.44),
    focus: mix(surface, base, 0.28),
    disabled,
    disabledText: ensureContrast(base, [disabled], readable, 3),
  };
}

const neutralSupport: Record<UiTheme['appearance'], UiSupportTheme> = {
  light: {
    page: '#FFFFFF',
    canvas: '#F3F3F3',
    surface: '#FFFFFF',
    elevated: '#FCFCFC',
    hover: '#F0F0F0',
    border: '#D7D7D7',
    borderSubtle: '#E8E8E8',
    text: '#202020',
    textBody: '#404040',
    textMuted: '#606060',
    icon: '#525252',
    disabled: '#EDEDED',
    disabledText: '#777777',
  },
  dark: {
    page: '#161616',
    canvas: '#1B1B1B',
    surface: '#252525',
    elevated: '#2E2E2E',
    hover: '#363636',
    border: '#505050',
    borderSubtle: '#393939',
    text: '#F5F5F5',
    textBody: '#DDDDDD',
    textMuted: '#B9B9B9',
    icon: '#ABABAB',
    disabled: '#313131',
    disabledText: '#989898',
  },
};
const supportTints = {
  warm: { light: '#E5BF8C', dark: '#775631' },
  cool: { light: '#ABC4E6', dark: '#345583' },
};
const tintableSurfaces = [
  'page',
  'canvas',
  'surface',
  'elevated',
  'hover',
  'border',
  'borderSubtle',
  'disabled',
] as const;

function supportOf(appearance: UiTheme['appearance'], tone: WorkbenchSurfaceTone): UiSupportTheme {
  const support = { ...neutralSupport[appearance] };
  if (tone !== 'neutral') {
    for (const key of tintableSurfaces) {
      support[key] = mix(support[key], supportTints[tone][appearance], 0.18);
    }
  }
  return support;
}

/** Apply tenant color settings while preserving appearance and business status roles. */
export function applyWorkbenchThemeColors(theme: UiTheme, colors?: WorkbenchThemeColors): UiTheme {
  const primary = isWorkbenchThemeColor(colors?.primary) ? colors.primary : undefined;
  const accent = isWorkbenchThemeColor(colors?.accent) ? colors.accent : undefined;
  const surfaceTone = isWorkbenchSurfaceTone(colors?.surfaceTone) ? colors.surfaceTone : undefined;
  if (!primary && !accent && !surfaceTone) return theme;
  const base = surfaceTone ? { ...theme, support: supportOf(theme.appearance, surfaceTone) } : theme;
  const backgrounds = [
    base.support.surface,
    base.support.canvas,
    base.support.page,
    base.support.elevated,
    base.support.hover,
  ].map(solidHex);
  const readableBackgrounds = backgrounds.filter((color): color is string => color !== undefined);
  const existingPrimary = solidHex(theme.theme.base);
  const needsAdaptation =
    surfaceTone &&
    [theme.theme.base, theme.theme.hover, theme.theme.active].some((color) => {
      const hex = solidHex(color);
      return hex && readableBackgrounds.some((background) => contrast(hex, background) < 4.5);
    });
  const primarySeed = primary ?? (needsAdaptation ? existingPrimary : undefined);
  const adjusted =
    primarySeed && readableBackgrounds.length === backgrounds.length
      ? deriveTone(primarySeed, base, 'theme', readableBackgrounds)
      : undefined;
  const readablePrimary =
    adjusted &&
    [adjusted.base, adjusted.hover, adjusted.active].every((color) =>
      [adjusted.onBase, ...readableBackgrounds].every((background) => contrast(color, background) >= 4.5),
    );
  return {
    ...base,
    theme: readablePrimary ? adjusted : theme.theme,
    brandAccent: accent ? deriveTone(accent, base, 'brandAccent') : theme.brandAccent,
  };
}
