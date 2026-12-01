import { HttpStatus, Injectable } from '@nestjs/common';
import { PrismaService } from '../common/database/prisma.module';
import { ApiHttpException } from '../common/http/api-exception.filter';
import { Prisma } from '../generated/prisma/client';
import type { FavoritePlace } from '../generated/prisma/client';
import { nearbyRadiusMeters } from '../places/place-nearby.dto';
import { PlacesService } from '../places/places.service';
import type { PlaceDetailData } from '../places/place-detail.dto';
import { favoriteCenterScale, favoriteLimit } from './favorites.dto';
import type { FavoriteItem, SaveFavorite } from './favorites.dto';

const saveAttempts = 3;
// Each coordinate shifts by at most half a storage step. A degree spans at most 112 km.
const recallRadiusMeters = nearbyRadiusMeters + Math.ceil(Math.SQRT2 * 112_000 / (2 * favoriteCenterScale));

function unavailable() {
  return new ApiHttpException(HttpStatus.SERVICE_UNAVAILABLE, {
    code: 'SERVICE_UNAVAILABLE', message: '즐겨찾기 정보를 일시적으로 불러올 수 없습니다.',
  });
}

function favoriteItem(row: FavoritePlace): FavoriteItem {
  const { id, source, placeId, alias, lookupType, searchKeyword, nearbyCategory, centerLatitude, centerLongitude } = row;
  const center = centerLatitude !== null && centerLongitude !== null
    ? { latitude: centerLatitude.toNumber(), longitude: centerLongitude.toNumber() }
    : undefined;
  return {
    id, source, placeId, alias, lookupType, searchKeyword: searchKeyword ?? undefined, category: nearbyCategory ?? undefined, center,
    createdAt: row.createdAt.toISOString(), updatedAt: row.updatedAt.toISOString(),
  };
}

@Injectable()
export class FavoritesService {
  constructor(private readonly db: PrismaService, private readonly places: PlacesService) {}

  async save(firebaseUid: string, input: SaveFavorite) {
    const { placeId, alias, lookupType } = input;
    const source = input.source ?? 'KAKAO';
    const identity = { firebaseUid, source, placeId };
    const lookup = lookupType === 'SEARCH'
      ? { searchKeyword: input.searchKeyword }
      : { nearbyCategory: input.category, centerLatitude: input.center.latitude, centerLongitude: input.center.longitude };

    for (let attempt = 1; attempt <= saveAttempts; attempt += 1) {
      try {
        const row = await this.db.client.$transaction(async ({ favoritePlace }) => {
          const existing = await favoritePlace.findUnique({ where: { firebaseUid_source_placeId: identity } });
          if (existing) return existing;

          const count = await favoritePlace.count({ where: { firebaseUid } });
          if (count >= favoriteLimit) {
            throw new ApiHttpException(HttpStatus.CONFLICT, {
              code: 'FAVORITE_LIMIT_REACHED', message: '즐겨찾기는 최대 50개까지 저장할 수 있습니다.',
            });
          }
          return favoritePlace.create({ data: { ...identity, alias, lookupType, ...lookup } });
        }, { isolationLevel: Prisma.TransactionIsolationLevel.Serializable });
        return { favorite: favoriteItem(row) };
      } catch (error) {
        if (error instanceof ApiHttpException) throw error;
        if (error instanceof Prisma.PrismaClientKnownRequestError && ['P2002', 'P2034'].includes(error.code)) continue;
        throw unavailable();
      }
    }
    throw unavailable();
  }

  async list(firebaseUid: string) {
    const rows = await this.query(() => this.db.client.favoritePlace.findMany({
      where: { firebaseUid },
      orderBy: [{ updatedAt: 'desc' }, { id: 'desc' }],
      take: favoriteLimit,
    }));
    return { items: rows.map(favoriteItem) };
  }

  async recall(firebaseUid: string, favoriteId: string): Promise<PlaceDetailData> {
    const row = await this.query(() => this.db.client.favoritePlace.findUnique({
      where: { id: favoriteId, firebaseUid },
    }));
    if (!row) {
      throw new ApiHttpException(HttpStatus.NOT_FOUND, {
        code: 'FAVORITE_NOT_FOUND', message: '즐겨찾기를 찾을 수 없습니다.',
      });
    }
    const favorite = favoriteItem(row);
    if (favorite.lookupType === 'SEARCH' && favorite.searchKeyword) {
      return this.places.detail({ placeId: favorite.placeId, query: favorite.searchKeyword });
    }
    if (favorite.lookupType === 'NEARBY' && favorite.category && favorite.center) {
      return this.places.nearbyDetail({
        placeId: favorite.placeId, category: favorite.category, center: favorite.center, radiusMeters: recallRadiusMeters,
      });
    }
    throw unavailable();
  }

  private async query<T>(work: () => Promise<T>): Promise<T> {
    try {
      return await work();
    } catch {
      throw unavailable();
    }
  }
}
