import { HttpModule } from '@nestjs/axios';
import { Module } from '@nestjs/common';
import { TransitModule } from '../transit/transit.module';
import { KakaoRoutesClient } from './kakao-routes.client';
import { RouteMatcherService } from './route-matcher.service';
import { RoutesController } from './routes.controller';
import { RoutesService } from './routes.service';

@Module({
  imports: [HttpModule.register({ timeout: 2500, maxRedirects: 0, maxContentLength: 5 * 1024 * 1024 }), TransitModule],
  controllers: [RoutesController],
  providers: [RoutesService, KakaoRoutesClient, RouteMatcherService],
})
export class RoutesModule {}
