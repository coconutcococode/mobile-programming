const assert = require('node:assert/strict');
const { test } = require('node:test');
const { of } = require('rxjs');
const { parseFavoriteSave } = require('../dist/favorites/favorite-request.js');
const { FavoritesService } = require('../dist/favorites/favorites.service.js');
const { Prisma } = require('../dist/generated/prisma/client.js');
const { parsePlaceNearbyBody } = require('../dist/places/place-nearby-body.js');
const { PlacesService } = require('../dist/places/places.service.js');

const selectedId = 'saved-cafe';
const originalCenter = { latitude: 37.56649, longitude: 126.978 };
const roundedCenter = { latitude: 37.566, longitude: 126.978 };

function cafe(id, distance, latitude = '37.5709') {
  return { id, place_name: id, x: '126.978', y: latitude, distance: String(distance), category_group_code: 'CE7' };
}

function createLookup(t, fetchPage) {
  const previousKey = process.env.KAKAO_REST_API_KEY;
  process.env.KAKAO_REST_API_KEY = 'test-only-key';
  t.after(() => {
    if (previousKey === undefined) delete process.env.KAKAO_REST_API_KEY;
    else process.env.KAKAO_REST_API_KEY = previousKey;
  });

  const calls = [];
  const places = new PlacesService({
    get(url, { params }) {
      assert.equal(new URL(url).pathname, '/v2/local/search/category.json');
      calls.push(params);
      return of({ data: fetchPage(params) });
    },
  });
  const input = parseFavoriteSave({
    placeId: selectedId, alias: '카페', lookupType: 'NEARBY', category: 'CAFE', center: originalCenter,
  }, {});
  assert.deepEqual(input.center, roundedCenter);
  const favorites = new FavoritesService({ client: { favoritePlace: {
    async findUnique({ where }) {
      assert.deepEqual(where, { id: 'favorite-id', firebaseUid: 'account' });
      return {
        id: where.id, source: 'KAKAO', placeId: input.placeId, alias: input.alias, lookupType: input.lookupType,
        searchKeyword: null, nearbyCategory: input.category, centerLatitude: new Prisma.Decimal(input.center.latitude),
        centerLongitude: new Prisma.Decimal(input.center.longitude), createdAt: new Date(0), updatedAt: new Date(0),
      };
    },
  } } }, places);
  return { calls, places, favorites };
}

test('nearby recall includes a place moved outside 500 m by center rounding', async (t) => {
  const { calls, places, favorites } = createLookup(t, ({ y, radius }) => {
    const distance = Math.round(Math.abs(37.5709 - y) * 111_195);
    return { documents: distance <= radius ? [cafe(selectedId, distance)] : [], meta: { is_end: true } };
  });
  const discovery = await places.nearby(parsePlaceNearbyBody({ center: originalCenter, category: 'CAFE', sort: 'DISTANCE' }, {}));
  assert.equal(discovery.items[0].placeId, selectedId);

  const { place } = await favorites.recall('account', 'favorite-id');
  assert.equal(place.placeId, selectedId);
  assert.equal(place.distanceMeters, undefined);
  assert.deepEqual(calls.map(({ y, radius }) => [y, radius]), [[37.56649, 500], [37.566, 580]]);
});

test('nearby recall finds a saved ID on a later page while discovery returns only ten places', async (t) => {
  const nearer = Array.from({ length: 15 }, (_, i) => cafe('cafe-' + i, 10 + i));
  const { calls, places, favorites } = createLookup(t, ({ y, page }) => {
    if (y === originalCenter.latitude) {
      return { documents: [...nearer.slice(0, 9), cafe(selectedId, 100), ...nearer.slice(9).map((item, i) => (
        { ...item, distance: String(101 + i) }
      ))].slice(0, 15), meta: { is_end: false } };
    }
    return page === 1
      ? { documents: nearer, meta: { is_end: false } }
      : { documents: [cafe(selectedId, 100)], meta: { is_end: false } };
  });
  const discovery = await places.nearby({ center: originalCenter, category: 'CAFE', sort: 'DISTANCE' });
  assert.equal(discovery.items.length, 10);
  assert.equal(discovery.items[9].placeId, selectedId);
  const { place } = await favorites.recall('account', 'favorite-id');
  assert.equal(place.placeId, selectedId);
  assert.deepEqual(calls.map(({ radius, page }) => [radius, page]), [[500, 1], [580, 1], [580, 2]]);
});

test('nearby recall returns PLACE_NOT_FOUND after the last page for a missing ID', async (t) => {
  const { calls, favorites } = createLookup(t, () => ({
    documents: [cafe('another-cafe', 21)], meta: { is_end: true },
  }));
  await assert.rejects(favorites.recall('account', 'favorite-id'), (error) => (
    error.getStatus() === 404 && error.getResponse().code === 'PLACE_NOT_FOUND'
  ));
  assert.equal(calls.length, 1);
});
