import { Controller, Headers, HttpCode, HttpStatus, Post } from '@nestjs/common';
import { ApiBearerAuth, ApiOkResponse, ApiOperation, ApiResponse, ApiTags } from '@nestjs/swagger';
import { ApiErrorResponse, apiResponseHeaders } from '../common/http/api-response';
import { firebaseBearerScheme, GoogleTokenExchangeResponse } from './auth.dto';
import { AuthService } from './auth.service';

const errors = { type: ApiErrorResponse, headers: apiResponseHeaders };

@ApiTags('auth')
@Controller('auth')
export class AuthController {
  constructor(private readonly auth: AuthService) {}

  @Post('google')
  @HttpCode(HttpStatus.OK)
  @ApiBearerAuth(firebaseBearerScheme)
  @ApiOperation({ summary: 'A01 Google 로그인 토큰 교환', description: 'Firebase ID 토큰을 검증하고 Bloom 액세스 JWT를 발급합니다.' })
  @ApiOkResponse({ type: GoogleTokenExchangeResponse, headers: apiResponseHeaders })
  @ApiResponse({ status: HttpStatus.UNAUTHORIZED, description: 'Firebase 토큰 누락·만료·폐기 또는 검증 실패', ...errors })
  @ApiResponse({ status: HttpStatus.FORBIDDEN, description: 'Google 로그인 세션 필요', ...errors })
  @ApiResponse({ status: HttpStatus.SERVICE_UNAVAILABLE, description: '서버 인증 설정 또는 Firebase 조회 장애', ...errors })
  google(@Headers('authorization') authorization?: string) {
    return this.auth.exchangeGoogleToken(authorization);
  }
}
