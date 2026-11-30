import type { ServerResponse } from 'node:http';
import { Catch, HttpException, HttpStatus, Logger } from '@nestjs/common';
import type { ArgumentsHost, ExceptionFilter } from '@nestjs/common';
import { HttpAdapterHost } from '@nestjs/core';
import { createResponseMeta } from './api-response';
import type { ApiErrorBody, ApiErrorResponse } from './api-response';

const errorsByStatus: Partial<Record<number, Pick<ApiErrorBody, 'code' | 'message'>>> = {
  [HttpStatus.BAD_REQUEST]: { code: 'INVALID_REQUEST', message: '입력값을 확인해 주세요.' },
  [HttpStatus.UNAUTHORIZED]: { code: 'AUTH_REQUIRED', message: '인증이 필요합니다.' },
  [HttpStatus.FORBIDDEN]: { code: 'FORBIDDEN', message: '요청을 처리할 권한이 없습니다.' },
  [HttpStatus.NOT_FOUND]: { code: 'NOT_FOUND', message: '요청한 리소스를 찾을 수 없습니다.' },
  [HttpStatus.CONFLICT]: { code: 'CONFLICT', message: '현재 상태와 요청이 충돌합니다.' },
  [HttpStatus.TOO_MANY_REQUESTS]: { code: 'RATE_LIMITED', message: '잠시 후 다시 시도해 주세요.' },
  [HttpStatus.BAD_GATEWAY]: { code: 'UPSTREAM_UNAVAILABLE', message: '외부 서비스에서 응답을 받지 못했습니다.' },
  [HttpStatus.SERVICE_UNAVAILABLE]: { code: 'SERVICE_UNAVAILABLE', message: '서비스를 일시적으로 사용할 수 없습니다.' },
  [HttpStatus.GATEWAY_TIMEOUT]: { code: 'UPSTREAM_TIMEOUT', message: '외부 서비스 응답 시간이 초과되었습니다.' },
};

const internalError = { code: 'INTERNAL_ERROR', message: '서버 오류가 발생했습니다.' };

type ApiErrorInput = Omit<ApiErrorBody, 'fieldErrors'> & { fieldErrors?: ApiErrorBody['fieldErrors'] };

export class ApiHttpException extends HttpException {
  readonly error: ApiErrorBody;

  constructor(status: HttpStatus, input: ApiErrorInput) {
    const error = { ...input, fieldErrors: input.fieldErrors ?? [] };
    super(error, status);
    this.error = error;
  }
}

@Catch()
export class ApiExceptionFilter implements ExceptionFilter {
  private readonly logger = new Logger(ApiExceptionFilter.name);

  constructor(private readonly adapterHost: HttpAdapterHost) {}

  catch(exception: unknown, host: ArgumentsHost): void {
    const response = host.switchToHttp().getResponse<ServerResponse>();
    const { httpAdapter } = this.adapterHost;

    if (httpAdapter.isHeadersSent(response)) {
      httpAdapter.end(response);
      return;
    }

    const status = exception instanceof HttpException ? exception.getStatus() : HttpStatus.INTERNAL_SERVER_ERROR;
    const meta = createResponseMeta(response);
    if (status === HttpStatus.INTERNAL_SERVER_ERROR) {
      this.logger.error(`Internal server error (requestId=${meta.requestId})`);
    }

    const fallback = status >= 500 ? internalError : { code: 'HTTP_ERROR', message: '요청을 처리하지 못했습니다.' };
    const error = exception instanceof ApiHttpException
      ? exception.error
      : { ...(errorsByStatus[status] ?? fallback), fieldErrors: [] };
    const payload: ApiErrorResponse = { success: false, error, meta };
    httpAdapter.reply(response, payload, status);
  }
}
