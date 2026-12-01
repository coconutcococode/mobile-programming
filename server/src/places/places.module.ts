import { HttpModule } from '@nestjs/axios';
import { Module } from '@nestjs/common';
import { PlacesController } from './places.controller';
import { PlacesService } from './places.service';

@Module({
  imports: [HttpModule.register({ timeout: 2000, maxRedirects: 0 })],
  controllers: [PlacesController],
  providers: [PlacesService],
  exports: [PlacesService],
})
export class PlacesModule {}
