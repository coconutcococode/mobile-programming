import { ApiProperty } from '@nestjs/swagger';
import { ApiResponseMeta } from '../common/http/api-response';
import type { ApiSuccessResponse } from '../common/http/api-response';

export const firebaseBearerScheme = 'firebase-id-token';
export const bloomBearerScheme = 'bloom-access-token';

export class GoogleTokenExchangeData {
  @ApiProperty({ type: String, description: 'Bloom 회원 API에 사용하는 액세스 JWT' })
  accessToken!: string;

  @ApiProperty({ enum: ['Bearer'], example: 'Bearer' })
  tokenType!: 'Bearer';

  @ApiProperty({ type: 'integer', example: 900, minimum: 1 })
  expiresIn!: number;

  @ApiProperty({ type: String, format: 'date-time' })
  accessTokenExpiresAt!: string;
}

export class GoogleTokenExchangeResponse implements ApiSuccessResponse<GoogleTokenExchangeData> {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: GoogleTokenExchangeData })
  data!: GoogleTokenExchangeData;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}
