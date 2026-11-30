import { Controller, Get } from '@nestjs/common';
import { ApiInternalServerErrorResponse, ApiOkResponse, ApiOperation, ApiProperty, ApiTags } from '@nestjs/swagger';
import { ApiErrorResponse, ApiResponseMeta } from './common/http/api-response';

class HealthStatus {
  @ApiProperty({ enum: ['ok'], example: 'ok' })
  status!: 'ok';
}

class HealthResponse {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: HealthStatus })
  data!: HealthStatus;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}

const responseHeaders = {
  'X-Request-Id': {
    description: '응답 meta.requestId와 같은 요청 추적 ID',
    schema: { type: 'string', format: 'uuid' },
  },
  'Cache-Control': {
    description: '응답 저장 정책',
    schema: { type: 'string', example: 'no-store' },
  },
};

@ApiTags('health')
@Controller('health')
export class HealthController {
  @Get()
  @ApiOperation({ summary: '서버 응답 상태 확인' })
  @ApiOkResponse({ description: '서버가 요청을 처리할 수 있는 상태', type: HealthResponse, headers: responseHeaders })
  @ApiInternalServerErrorResponse({ description: '서버 오류', type: ApiErrorResponse, headers: responseHeaders })
  check(): HealthStatus {
    return { status: 'ok' };
  }
}
