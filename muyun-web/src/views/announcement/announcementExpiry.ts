import dayjs from 'dayjs';
import utc from 'dayjs/plugin/utc';
import timezone from 'dayjs/plugin/timezone';

dayjs.extend(utc);
dayjs.extend(timezone);

const calendarFormat = 'YYYY-MM-DDTHH:mm:ss';

export function expiryCalendarValue(instant: string, zone: string) {
  return dayjs.utc(instant).tz(zone).format(calendarFormat);
}

export function expiryInstant(calendar: string, zone: string): string | undefined {
  const wall = dayjs.utc(calendar);
  // Check the offsets on both sides of a clock change. A gap has no matching instant;
  // a repeated local time uses its first occurrence.
  const offsets = [wall.subtract(1, 'day'), wall.add(1, 'day')].map((date) => date.tz(zone).utcOffset());
  for (const offset of offsets.sort((a, b) => b - a)) {
    const candidate = wall.subtract(offset, 'minute');
    if (candidate.isValid() && expiryCalendarValue(candidate.toISOString(), zone) === calendar) {
      return candidate.toISOString();
    }
  }
}
