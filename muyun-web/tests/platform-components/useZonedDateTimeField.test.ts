import { expect, it } from 'vitest';
import { instantToCalendar, calendarToInstant } from '@/platform-components/useZonedDateTimeField';

it('converts announcement expiry across calendar days in the selected account time zone', () => {
  expect(instantToCalendar('2026-11-30T01:15:00Z', 'America/New_York')).toBe('2026-11-29T20:15:00');
  expect(calendarToInstant('2026-11-29T20:15:00', 'America/New_York')).toBe('2026-11-30T01:15:00.000Z');
});
it('rejects skipped local times and uses the earlier occurrence of repeated times', () => {
  expect(calendarToInstant('2026-03-08T02:30:00', 'America/New_York')).toBeUndefined();
  expect(calendarToInstant('2026-11-01T01:30:00', 'America/New_York')).toBe('2026-11-01T05:30:00.000Z');
});

it('handles valid Shanghai times even during a New York browser clock change', () => {
  expect(instantToCalendar('2027-03-13T18:30:00Z', 'Asia/Shanghai')).toBe('2027-03-14T02:30:00');
  expect(calendarToInstant('2027-03-14T02:30:00', 'Asia/Shanghai')).toBe('2027-03-13T18:30:00.000Z');
  expect(calendarToInstant('2027-02-31T16:30:00', 'Asia/Shanghai')).toBeUndefined();
});
