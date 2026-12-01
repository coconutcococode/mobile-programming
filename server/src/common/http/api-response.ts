import { randomUUID } from 'node:crypto';
import type { IncomingMessage, ServerResponse } from 'node:http';
import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';

const requestIdHeader = 'X-Request-Id';

export const apiResponseHeaders = {
  [requestIdHeader]: {
    description: '응답 meta.requestId와 같은 요청 추적 ID',
    schema: { type: 'string', format: 'uuid' },
  },
  'Cache-Control': {
    description: '응답 저장 정책',
    schema: { type: 'string', example: 'no-store' },
  },
};

export class ApiResponseMeta {
  @ApiProperty({ format: 'uuid', example: 'c9b9690a-420e-4fdf-9550-a736c132b2ea' })
  requestId!: string;

  @ApiProperty({ type: String, format: 'date-time', example: '2026-11-30T09:00:00.000Z' })
  timestamp!: string;
}

export class ApiFieldError {
  @ApiProperty({ example: 'query' })
  field!: string;

  @ApiProperty({ example: 'REQUIRED' })
  code!: string;

  @ApiProperty({ example: '검색어를 입력해 주세요.' })
  message!: string;
}

export class ApiErrorBody {
  @ApiProperty({ example: 'INTERNAL_ERROR' })
  code!: string;

  @ApiProperty({ example: '서버 오류가 발생했습니다.' })
  message!: string;

  @ApiProperty({ type: [ApiFieldError], example: [] })
  fieldErrors!: ApiFieldError[];

  @ApiPropertyOptional({ type: 'object', additionalProperties: true })
  details?: Record<string, unknown>;
}

export class ApiErrorResponse {
  @ApiProperty({ type: Boolean, example: false })
  success!: false;

  @ApiProperty({ type: ApiErrorBody })
  error!: ApiErrorBody;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}

export interface ApiSuccessResponse<T> {
  success: true;
  data: T;
  meta: ApiResponseMeta;
}

function getRequestId(response: ServerResponse): string {
  const existing = response.getHeader(requestIdHeader);
  if (typeof existing === 'string') return existing;

  const generated = randomUUID();
  response.setHeader(requestIdHeader, generated);
  return generated;
}

export function setApiResponseHeaders(
  _request: IncomingMessage,
  response: ServerResponse,
  next: () => void,
): void {
  getRequestId(response);
  response.setHeader('Cache-Control', 'no-store');
  next();
}

export function createResponseMeta(response: ServerResponse): ApiResponseMeta {
  return {
    requestId: getRequestId(response),
    timestamp: new Date().toISOString(),
  };
}
