import type { ServerResponse } from 'node:http';
import { HttpStatus } from '@nestjs/common';
import type { CallHandler, ExecutionContext, NestInterceptor } from '@nestjs/common';
import { map } from 'rxjs';
import { createResponseMeta } from './api-response';
import type { ApiSuccessResponse } from './api-response';

export class ApiResponseInterceptor<T> implements NestInterceptor<T, ApiSuccessResponse<T> | T> {
  intercept(context: ExecutionContext, next: CallHandler<T>) {
    const response = context.switchToHttp().getResponse<ServerResponse>();
    return next.handle().pipe(
      map((data): ApiSuccessResponse<T> | T => {
        if (response.statusCode === HttpStatus.NO_CONTENT) return data;

        return { success: true, data, meta: createResponseMeta(response) };
      }),
    );
  }
}
