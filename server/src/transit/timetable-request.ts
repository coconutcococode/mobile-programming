import { HttpStatus } from '@nestjs/common';
import { ApiHttpException } from '../common/http/api-exception.filter';
import type { ApiFieldError } from '../common/http/api-response';
import { readTransitId } from './arrival-target';
import type { TimetableSubwayTarget } from './timetable.dto';

export interface TimetableLookup {
  targets: TimetableSubwayTarget[];
  date: Date;
}

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function readDate(value: unknown): Date | undefined {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return undefined;
  const date = new Date(value + 'T00:00:00Z');
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value ? date : undefined;
}

function readTarget(value: unknown, field: string, errors: ApiFieldError[]): TimetableSubwayTarget | undefined {
  if (!isObject(value)) {
    errors.push({ field, code: 'INVALID_VALUE', message: '시간표 조회 대상을 객체로 입력해 주세요.' });
    return undefined;
  }

  const { lineId, stationId, patternId, stopSequence, ...unexpected } = value;
  for (const key of Object.keys(unexpected)) {
    errors.push({ field: `${field}.${key}`, code: 'UNSUPPORTED_FIELD', message: '지원하지 않는 대상 필드입니다.' });
  }

  const target: TimetableSubwayTarget = {
    lineId: readTransitId(lineId, `${field}.lineId`, 32, errors),
    stationId: readTransitId(stationId, `${field}.stationId`, 64, errors),
    patternId: readTransitId(patternId, `${field}.patternId`, 96, errors),
  };
  if (stopSequence !== undefined) {
    if (typeof stopSequence !== 'number' || !Number.isInteger(stopSequence) || stopSequence < 1 || stopSequence > 4294967295) {
      errors.push({
        field: `${field}.stopSequence`, code: 'INVALID_VALUE', message: '정차 순번을 양의 정수로 입력해 주세요.',
      });
    } else {
      target.stopSequence = stopSequence;
    }
  }
  return target;
}

export function parseTimetableRequest(body: unknown, query: Record<string, unknown>): TimetableLookup {
  const errors: ApiFieldError[] = Object.keys(query).map((field) => ({
    field, code: 'UNSUPPORTED_FIELD', message: '지원하지 않는 쿼리입니다.',
  }));
  const invalid = () => new ApiHttpException(HttpStatus.BAD_REQUEST, {
    code: 'INVALID_REQUEST', message: '입력값을 확인해 주세요.', fieldErrors: errors,
  });
  if (!isObject(body)) {
    errors.push({ field: 'body', code: 'INVALID_VALUE', message: '요청 본문을 JSON 객체로 입력해 주세요.' });
    throw invalid();
  }

  const { targets: values, serviceDate, ...unexpected } = body;
  for (const field of Object.keys(unexpected)) {
    errors.push({ field, code: 'UNSUPPORTED_FIELD', message: '지원하지 않는 본문 필드입니다.' });
  }
  const date = readDate(serviceDate);
  if (!date) {
    errors.push({
      field: 'serviceDate', code: serviceDate === undefined ? 'REQUIRED' : 'INVALID_VALUE',
      message: '운행일을 유효한 YYYY-MM-DD 날짜로 입력해 주세요.',
    });
  }

  const targets: TimetableSubwayTarget[] = [];
  if (!Array.isArray(values) || values.length < 1 || values.length > 5) {
    errors.push({
      field: 'targets', code: values === undefined ? 'REQUIRED' : 'INVALID_VALUE',
      message: '시간표 조회 대상을 1~5개 입력해 주세요.',
    });
  } else {
    for (const [index, value] of values.entries()) {
      const target = readTarget(value, `targets[${index}]`, errors);
      if (target) targets.push(target);
    }
  }
  if (!date || errors.length) throw invalid();
  return { targets, date };
}
