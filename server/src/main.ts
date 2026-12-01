import 'reflect-metadata';
import 'dotenv/config';
import { Module } from '@nestjs/common';
import { HttpAdapterHost, NestFactory } from '@nestjs/core';
import { DocumentBuilder, SwaggerModule } from '@nestjs/swagger';
import { ApiExceptionFilter } from './common/http/api-exception.filter';
import { ApiResponseInterceptor } from './common/http/api-response.interceptor';
import { setApiResponseHeaders } from './common/http/api-response';
import { HealthController } from './health.controller';
import { PlacesModule } from './places/places.module';
import { TransitModule } from './transit/transit.module';
import { RoutesModule } from './routes/routes.module';
import { bloomBearerScheme, firebaseBearerScheme } from './auth/auth.dto';
import { AuthModule } from './auth/auth.module';
import { FavoritesModule } from './favorites/favorites.module';

@Module({ imports: [PlacesModule, TransitModule, RoutesModule, AuthModule, FavoritesModule], controllers: [HealthController] })
class AppModule {}

async function bootstrap() {
  const app = await NestFactory.create(AppModule);
  app.setGlobalPrefix('gmp/v1');
  app.use(setApiResponseHeaders);
  app.useGlobalInterceptors(new ApiResponseInterceptor());
  app.useGlobalFilters(new ApiExceptionFilter(app.get(HttpAdapterHost)));

  const config = new DocumentBuilder()
    .setTitle('Bloom API')
    .setDescription('Bloom Android 앱과 서버의 API 명세')
    .setVersion('1')
    .addBearerAuth({ type: 'http', scheme: 'bearer', bearerFormat: 'JWT', description: 'A01 교환용 Firebase ID 토큰' }, firebaseBearerScheme)
    .addBearerAuth({ type: 'http', scheme: 'bearer', bearerFormat: 'JWT', description: 'Bloom 회원 API용 액세스 JWT' }, bloomBearerScheme)
    .build();
  const document = SwaggerModule.createDocument(app, config);
  SwaggerModule.setup('docs', app, document, { useGlobalPrefix: true });

  await app.listen(Number(process.env.PORT ?? 3000), '0.0.0.0');
}

void bootstrap();
