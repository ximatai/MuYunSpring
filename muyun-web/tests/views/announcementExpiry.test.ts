import { expect, it } from 'vitest';
import { expiryCalendarValue, expiryInstant } from '@/views/announcement/announcementExpiry';

it('converts announcement expiry across calendar days in the selected account time zone', () => {
  expect(expiryCalendarValue('2026-11-30T01:15:00Z', 'America/New_York')).toBe('2026-11-29T20:15:00');
  expect(expiryInstant('2026-11-29T20:15:00', 'America/New_York')).toBe('2026-11-30T01:15:00.000Z');
});
it('rejects skipped local times and uses the earlier occurrence of repeated times', () => {
  expect(expiryInstant('2026-03-08T02:30:00', 'America/New_York')).toBeUndefined();
  expect(expiryInstant('2026-11-01T01:30:00', 'America/New_York')).toBe('2026-11-01T05:30:00.000Z');
});
