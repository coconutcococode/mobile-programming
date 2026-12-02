package com.bloom.core.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import javax.inject.Singleton

/**
 * 계정별 즐겨찾기 캐시. 카카오 응답 중 저장 가능한 값은 placeId 하나(NFR-11),
 * 나머지는 사용자가 입력한 값(별칭·검색어)이다. 주소는 표시용 — 저장 허용 여부는 팀 확정 필요.
 */
@Entity(tableName = "favorites", indices = [Index("accountUid")])
data class FavoriteEntity(
    @PrimaryKey val id: String,
    val accountUid: String,
    val placeId: String,
    val alias: String,
    val searchKeyword: String,
    /** 재검색 조건(#14): 주변에서 저장한 카테고리(PlaceCategory 이름)와 약 100m 로 반올림한 중심. 검색어로 저장했으면 null */
    val category: String?,
    val centerLatitude: Double?,
    val centerLongitude: Double?,
    val updatedAtMillis: Long,
    /** 서버(F01)에 저장된 즐겨찾기 ID. null 이면 아직 서버에 보내지 못한 항목(동기화 대기) */
    val serverId: String? = null,
)

/** 오프라인에서 생긴 변경(추가·별칭 수정·삭제)을 서버로 보내기 전까지 쌓아 두는 계정별 대기열. */
@Entity(tableName = "pending_favorite_changes", indices = [Index("accountUid")])
data class PendingFavoriteChangeEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val accountUid: String,
    val favoriteId: String,
    val type: String, // ADD | RENAME | DELETE — 동기화 정책 확정 후 enum 으로
    val alias: String?,
    val createdAtMillis: Long,
)

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorites WHERE accountUid = :accountUid ORDER BY updatedAtMillis DESC")
    fun observe(accountUid: String): Flow<List<FavoriteEntity>>

    @Upsert
    suspend fun upsert(entity: FavoriteEntity)

    @Query("SELECT * FROM favorites WHERE accountUid = :accountUid AND placeId = :placeId LIMIT 1")
    suspend fun find(accountUid: String, placeId: String): FavoriteEntity?

    @Query("SELECT * FROM favorites WHERE accountUid = :accountUid AND id = :id")
    suspend fun get(accountUid: String, id: String): FavoriteEntity?

    @Query("SELECT COUNT(*) FROM favorites WHERE accountUid = :accountUid")
    suspend fun count(accountUid: String): Int

    /** 아직 서버에 보내지 못한 항목 */
    @Query("SELECT * FROM favorites WHERE accountUid = :accountUid AND serverId IS NULL")
    suspend fun unsent(accountUid: String): List<FavoriteEntity>

    /**
     * 서버 저장 확인을 기록. 보낸 그 장소가 그대로 남아 있을 때만 서버 ID 칸만 바꿈(바꾼 줄 수).
     * 보내는 사이 지웠거나 장소를 바꿨으면 0: 지운 항목을 되살리거나 바꾼 별칭을 되돌리지 않게.
     * 별칭 · 검색 조건은 비교하지 않음: 서버는 같은 장소를 다시 저장하면 기존 항목을 그대로 돌려주고 수정 API 가 없어,
     * 다시 보내도 서버 값은 그대로(저장 뒤 별칭 · 조건 수정은 기기에만 반영)
     */
    @Query("UPDATE favorites SET serverId = :serverId WHERE accountUid = :accountUid AND id = :id AND placeId = :placeId")
    suspend fun markSent(accountUid: String, id: String, placeId: String, serverId: String): Int

    /**
     * 기기 목록이 비어 있을 때만 서버 목록으로 채움(채웠으면 true).
     * @Transaction: 확인과 저장을 한 묶음으로. 중간에 실패하거나 취소되면 모두 되돌려 다음에 다시 복원할 수 있게
     */
    @Transaction
    suspend fun restoreIfEmpty(accountUid: String, entities: List<FavoriteEntity>): Boolean {
        if (count(accountUid) > 0) return false
        entities.forEach { upsert(it) }
        return true
    }

    /** 지운 줄 수. 다른 계정 항목이면 0 */
    @Query("DELETE FROM favorites WHERE accountUid = :accountUid AND id = :id")
    suspend fun delete(accountUid: String, id: String): Int

    @Query("DELETE FROM favorites WHERE accountUid = :accountUid")
    suspend fun clearAccount(accountUid: String)
}

@Dao
interface PendingFavoriteChangeDao {
    @Query("SELECT * FROM pending_favorite_changes WHERE accountUid = :accountUid ORDER BY seq")
    suspend fun getAll(accountUid: String): List<PendingFavoriteChangeEntity>

    @Query("SELECT COUNT(*) FROM pending_favorite_changes WHERE accountUid = :accountUid")
    fun observeCount(accountUid: String): Flow<Int>

    @Upsert
    suspend fun upsert(entity: PendingFavoriteChangeEntity)

    @Query("DELETE FROM pending_favorite_changes WHERE seq = :seq")
    suspend fun delete(seq: Long)
}

/** 최근 목적지(최대 20개). 장소 ID + 사용자가 입력한 검색어만 저장(카카오 데이터 저장 금지, NFR-11). */
@Entity(tableName = "recent_destinations")
data class RecentDestinationEntity(
    @PrimaryKey val placeId: String,
    val query: String,
    val savedAtMillis: Long,
)

@Dao
interface RecentDestinationDao {
    @Query("SELECT * FROM recent_destinations ORDER BY savedAtMillis DESC LIMIT :limit")
    fun observe(limit: Int): Flow<List<RecentDestinationEntity>>

    /** 같은 placeId 면 검색어와 시각만 덮어써서 맨 위로 올림 */
    @Upsert
    suspend fun upsert(entity: RecentDestinationEntity)

    /** 최신 [keep]개만 남기고 삭제 */
    @Query("DELETE FROM recent_destinations WHERE placeId NOT IN (SELECT placeId FROM recent_destinations ORDER BY savedAtMillis DESC LIMIT :keep)")
    suspend fun trim(keep: Int)

    @Query("SELECT MAX(savedAtMillis) FROM recent_destinations")
    suspend fun latestSavedAt(): Long?

    /**
     * 맨 위에 저장 후 [keep]개만 유지.
     * @Transaction: 저장과 자르기를 한 묶음으로 처리. 중간에 취소되면 둘 다 롤백(21개가 남는 일 방지).
     * 시각은 '지금'과 '가장 최근 시각 + 1' 중 큰 값: 기기 시계가 뒤로 가도 방금 고른 곳이 맨 위.
     */
    @Transaction
    suspend fun saveOnTop(placeId: String, query: String, now: Long, keep: Int) {
        val savedAt = latestSavedAt()?.let { maxOf(now, it + 1) } ?: now
        upsert(RecentDestinationEntity(placeId, query, savedAt))
        trim(keep)
    }
}

@Database(
    entities = [FavoriteEntity::class, PendingFavoriteChangeEntity::class, RecentDestinationEntity::class],
    version = 4,
    exportSchema = true,
)
abstract class BloomDatabase : RoomDatabase() {
    abstract fun favoriteDao(): FavoriteDao
    abstract fun pendingFavoriteChangeDao(): PendingFavoriteChangeDao
    abstract fun recentDestinationDao(): RecentDestinationDao
}

/**
 * 버전 1 → 2: 최근 목적지 표 추가. 이미 앱을 설치한 폰의 즐겨찾기 표를 지우지 않도록
 * '처음부터 다시 만들기' 대신 새 표만 만드는 이전 규칙(Migration).
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `recent_destinations` (`placeId` TEXT NOT NULL, `query` TEXT NOT NULL, " +
                "`savedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`placeId`))",
        )
    }
}

/**
 * 버전 2 → 3: 즐겨찾기 표에 재검색 조건 칸(카테고리, 중심 좌표) 추가, 카카오 주소 칸 삭제(카카오 응답은 장소 ID 만 저장, NFR-11).
 * SQLite 는 기기 버전에 따라 칸 삭제(DROP COLUMN)를 못 해서 새 표를 만들어 옮긴 뒤 바꿔 끼움. 기존 별칭, 검색어는 유지
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `favorites_new` (`id` TEXT NOT NULL, `accountUid` TEXT NOT NULL, `placeId` TEXT NOT NULL, " +
                "`alias` TEXT NOT NULL, `searchKeyword` TEXT NOT NULL, `category` TEXT, `centerLatitude` REAL, `centerLongitude` REAL, " +
                "`updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "INSERT INTO `favorites_new` (`id`, `accountUid`, `placeId`, `alias`, `searchKeyword`, `updatedAtMillis`) " +
                "SELECT `id`, `accountUid`, `placeId`, `alias`, `searchKeyword`, `updatedAtMillis` FROM `favorites`",
        )
        db.execSQL("DROP TABLE `favorites`")
        db.execSQL("ALTER TABLE `favorites_new` RENAME TO `favorites`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_favorites_accountUid` ON `favorites` (`accountUid`)")
    }
}

/** 버전 3 → 4: 즐겨찾기 서버 동기화용 서버 ID 칸 추가(기존 항목은 null = 동기화 대기) */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `favorites` ADD COLUMN `serverId` TEXT")
    }
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): BloomDatabase =
        Room.databaseBuilder(context, BloomDatabase::class.java, "bloom.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
            .build()

    @Provides
    fun provideFavoriteDao(db: BloomDatabase): FavoriteDao = db.favoriteDao()

    @Provides
    fun providePendingFavoriteChangeDao(db: BloomDatabase): PendingFavoriteChangeDao = db.pendingFavoriteChangeDao()

    @Provides
    fun provideRecentDestinationDao(db: BloomDatabase): RecentDestinationDao = db.recentDestinationDao()
}
