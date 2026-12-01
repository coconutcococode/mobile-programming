import { Injectable, Module } from '@nestjs/common';
import type { OnModuleDestroy } from '@nestjs/common';
import { PrismaMariaDb } from '@prisma/adapter-mariadb';
import { PrismaClient } from '../../generated/prisma/client';

@Injectable()
export class PrismaService implements OnModuleDestroy {
  private connection?: PrismaClient;

  get client(): PrismaClient {
    if (!this.connection) {
      const url = new URL(process.env.DATABASE_URL ?? '');
      for (const [name, value] of Object.entries({ connectTimeout: '1200', acquireTimeout: '1800' })) {
        if (!url.searchParams.has(name)) url.searchParams.set(name, value);
      }
      this.connection = new PrismaClient({ adapter: new PrismaMariaDb(url.toString()) });
    }
    return this.connection;
  }

  async onModuleDestroy() {
    await this.connection?.$disconnect();
  }
}

@Module({ providers: [PrismaService], exports: [PrismaService] })
export class PrismaModule {}
