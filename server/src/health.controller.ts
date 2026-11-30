import { Controller, Get } from '@nestjs/common';
import { ApiInternalServerErrorResponse, ApiOkResponse, ApiOperation, ApiProperty, ApiTags } from '@nestjs/swagger';
import { ApiErrorResponse, ApiResponseMeta, apiResponseHeaders } from './common/http/api-response';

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

@ApiTags('health')
@Controller('health')
export class HealthController {
  @Get()
  @ApiOperation({ summary: '서버 응답 상태 확인' })
  @ApiOkResponse({ description: '서버가 요청을 처리할 수 있는 상태', type: HealthResponse, headers: apiResponseHeaders })
  @ApiInternalServerErrorResponse({ description: '서버 오류', type: ApiErrorResponse, headers: apiResponseHeaders })
  check(): HealthStatus {
    return { status: 'ok' };
  }
}
