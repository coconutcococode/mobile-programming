import { HttpStatus } from '@nestjs/common';
import { ApiHttpException } from '../common/http/api-exception.filter';

export type TimetableDayType = 'WEEKDAY' | 'SATURDAY' | 'HOLIDAY';

export async function timetableDayType(date: Date): Promise<TimetableDayType | undefined> {
  try {
    const { isHoliday } = await import('@hyunbinseo/holidays-kr');
    const holiday = await isHoliday(date.toISOString().slice(0, 10));
    if (holiday || date.getUTCDay() === 0) return 'HOLIDAY';
    return date.getUTCDay() === 6 ? 'SATURDAY' : 'WEEKDAY';
  } catch (error) {
    if (error instanceof RangeError) return undefined;
    throw new ApiHttpException(HttpStatus.SERVICE_UNAVAILABLE, {
      code: 'SERVICE_UNAVAILABLE', message: '시간표를 불러올 수 없습니다.',
    });
  }
}

export function departureTime(date: Date, seconds: number): string {
  // This UTC midnight encodes the calendar day. The stored seconds are the elapsed Seoul wall-clock time.
  const local = new Date(date.getTime() + seconds * 1000).toISOString().slice(0, 19);
  return local + '+09:00';
}
