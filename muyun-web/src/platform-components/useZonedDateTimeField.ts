import { computed, ref } from 'vue';
import { formatPlatformDateTime, resolveBrowserTimeZone, usePlatformTimeZoneContext } from '@muyun/web-core';

/** The browser's own calendar can have a DST gap at a valid wall time in the account's zone. */
export function instantToCalendar(instant: string, zone: string) {
  return formatPlatformDateTime(instant, { timeZone: zone, locale: 'en-CA' }).text.replace(' ', 'T');
}

export function calendarToInstant(calendar: string, zone: string): string | undefined {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$/.test(calendar)) return;
  const wall = Date.parse(calendar + 'Z');
  if (!Number.isFinite(wall)) return;
  // Sample both sides of a clock change and require an exact round trip.
  // A gap has no match. A repeated wall time maps to its earlier instant.
  const offsets = [-1, 1].map((day) => {
    const sample = wall + day * 86_400_000;
    return Date.parse(instantToCalendar(new Date(sample).toISOString(), zone) + 'Z') - sample;
  });
  for (const offset of offsets.sort((a, b) => b - a)) {
    const candidate = new Date(wall - offset).toISOString();
    if (instantToCalendar(candidate, zone) === calendar) return candidate;
  }
}

/** Keep the instant unchanged on a round trip, including a repeated wall time and subsecond precision. */
export function useZonedDateTimeField(
  read: () => string | null | undefined,
  write: (instant: string | null) => void,
) {
  const accountTimeZone = usePlatformTimeZoneContext();
  const zone = computed(() => accountTimeZone?.value || resolveBrowserTimeZone());
  const invalidCalendar = ref('');
  const calendar = computed({
    get() {
      const instant = read();
      return invalidCalendar.value || (instant ? instantToCalendar(instant, zone.value) : '');
    },
    set(value: string) {
      const current = read();
      if (value && current && instantToCalendar(current, zone.value) === value) {
        invalidCalendar.value = '';
        return;
      }
      const instant = value ? calendarToInstant(value, zone.value) : null;
      invalidCalendar.value = instant === undefined ? value : '';
      if (instant !== undefined) write(instant);
    },
  });
  return { zone, calendar, invalidCalendar };
}
