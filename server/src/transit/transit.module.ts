import { HttpModule } from '@nestjs/axios';
import { Module } from '@nestjs/common';
import { PrismaModule } from '../common/database/prisma.module';
import { SeoulArrivalsClient } from './seoul-arrivals.client';
import { TransitController } from './transit.controller';
import { TransitReferenceService } from './transit-reference.service';
import { TransitService } from './transit.service';

@Module({
  imports: [HttpModule.register({ timeout: 2000, maxRedirects: 0 }), PrismaModule],
  controllers: [TransitController],
  providers: [TransitService, TransitReferenceService, SeoulArrivalsClient],
  exports: [TransitReferenceService],
})
export class TransitModule {}
