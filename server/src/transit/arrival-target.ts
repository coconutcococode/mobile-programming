import { HttpStatus } from '@nestjs/common';
import { ApiHttpException } from '../common/http/api-exception.filter';
import type { ApiFieldError } from '../common/http/api-response';
import type { ArrivalTarget } from './transit.dto';

export function readTransitId(value: unknown, field: string, limit: number, errors: ApiFieldError[]): string {
  if (typeof value === 'string' && value.trim() === value && value.length > 0 && value.length <= limit && !/\p{Cc}/u.test(value)) {
    return value;
  }
  errors.push({
    field,
    code: value === undefined ? 'REQUIRED' : 'INVALID_VALUE',
    message: `${field}에 공공 식별자를 입력해 주세요.`,
  });
  return '';
}

export function parseArrivalTarget(value: unknown, query: Record<string, unknown>): ArrivalTarget {
  const fieldErrors: ApiFieldError[] = Object.keys(query).map((field) => ({
    field, code: 'UNSUPPORTED_FIELD', message: '지원하지 않는 쿼리입니다.',
  }));
  const invalid = () => new ApiHttpException(HttpStatus.BAD_REQUEST, {
    code: 'INVALID_REQUEST', message: '입력값을 확인해 주세요.', fieldErrors,
  });
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    fieldErrors.push({ field: 'body', code: 'INVALID_VALUE', message: '요청 본문을 JSON 객체로 입력해 주세요.' });
    throw invalid();
  }

  const body = value as Record<string, unknown>;
  const { mode } = body;
  if (mode !== 'BUS' && mode !== 'SUBWAY') {
    fieldErrors.push({
      field: 'mode', code: mode === undefined ? 'REQUIRED' : 'INVALID_VALUE', message: 'BUS 또는 SUBWAY를 입력해 주세요.',
    });
    throw invalid();
  }
  const fields = mode === 'BUS' ? ['routeId', 'stopId', 'stopSequence'] : ['lineId', 'stationId', 'patternId'];
  for (const field of Object.keys(body)) {
    if (field !== 'mode' && !fields.includes(field)) {
      fieldErrors.push({ field, code: 'UNSUPPORTED_FIELD', message: '해당 수단에서 지원하지 않는 필드입니다.' });
    }
  }

  if (mode === 'BUS') {
    const routeId = readTransitId(body.routeId, 'routeId', 64, fieldErrors);
    const stopId = readTransitId(body.stopId, 'stopId', 64, fieldErrors);
    const { stopSequence } = body;
    if (typeof stopSequence !== 'number' || !Number.isInteger(stopSequence) || stopSequence < 1 || stopSequence > 4294967295) {
      fieldErrors.push({
        field: 'stopSequence',
        code: stopSequence === undefined ? 'REQUIRED' : 'INVALID_VALUE',
        message: '정차 순번을 양의 정수로 입력해 주세요.',
      });
      throw invalid();
    }
    if (fieldErrors.length) throw invalid();
    return { mode, routeId, stopId, stopSequence };
  }

  const lineId = readTransitId(body.lineId, 'lineId', 32, fieldErrors);
  const stationId = readTransitId(body.stationId, 'stationId', 64, fieldErrors);
  const patternId = readTransitId(body.patternId, 'patternId', 96, fieldErrors);
  if (fieldErrors.length) throw invalid();
  return { mode, lineId, stationId, patternId };
}
