import { ApiProperty } from '@nestjs/swagger';
import { ApiResponseMeta } from '../common/http/api-response';
import type { ApiSuccessResponse } from '../common/http/api-response';
import { PlaceSearchItem } from './place-search.dto';

export class PlaceDetailData {
  @ApiProperty({ type: PlaceSearchItem })
  place!: PlaceSearchItem;
}

export class PlaceDetailResponse implements ApiSuccessResponse<PlaceDetailData> {
  @ApiProperty({ type: Boolean, example: true })
  success!: true;

  @ApiProperty({ type: PlaceDetailData })
  data!: PlaceDetailData;

  @ApiProperty({ type: ApiResponseMeta })
  meta!: ApiResponseMeta;
}
