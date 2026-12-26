package com.mtgscanner.app

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cards")
data class CardEntity(
    @PrimaryKey val id: String,
    val name: String,
    val manaCost: String,
    val cmc: Double,
    val colors: String,
    val typeLine: String,
    val mainType: String,
    val rarity: String,
    val setCode: String,
    val collectorNumber: String,
    val powerToughness: String,
    val oracleText: String,
    val priceEur: Double,
    val imageUrl: String = "",
    val addedAt: Long = System.currentTimeMillis(),
    val quantity: Int = 1
)

@Entity(tableName = "decks")
data class DeckEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "deck_cards",
    primaryKeys = ["deckId", "cardId"]
)
data class DeckCardEntity(
    val deckId: Long,
    val cardId: String,
    val quantity: Int = 1,
    val addedOrder: Long = System.currentTimeMillis()
)

@Dao
interface CardDao {
    @Query("SELECT * FROM cards ORDER BY name ASC")
    fun getAllCards(): Flow<List<CardEntity>>

    @Query("SELECT * FROM cards WHERE id = :id LIMIT 1")
    suspend fun getCardById(id: String): CardEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrReplace(card: CardEntity)

    @Update
    suspend fun update(card: CardEntity)

    @Delete
    suspend fun delete(card: CardEntity)

    @Query("SELECT * FROM decks ORDER BY createdAt ASC")
    fun getAllDecks(): Flow<List<DeckEntity>>

    @Insert
    suspend fun insertDeck(deck: DeckEntity): Long

    @Query("UPDATE decks SET name = :newName WHERE id = :deckId")
    suspend fun renameDeck(deckId: Long, newName: String)

    @Query("DELETE FROM decks WHERE id = :deckId")
    suspend fun deleteDeck(deckId: Long)

    @Query("SELECT * FROM deck_cards ORDER BY addedOrder ASC")
    fun getAllDeckCards(): Flow<List<DeckCardEntity>>

    @Query("SELECT * FROM deck_cards WHERE deckId = :deckId AND cardId = :cardId LIMIT 1")
    suspend fun getDeckCard(deckId: Long, cardId: String): DeckCardEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDeckCard(entry: DeckCardEntity)

    @Update
    suspend fun updateDeckCard(entry: DeckCardEntity)

    @Query("DELETE FROM deck_cards WHERE deckId = :deckId AND cardId = :cardId")
    suspend fun deleteDeckCard(deckId: Long, cardId: String)

    @Query("DELETE FROM deck_cards WHERE deckId = :deckId")
    suspend fun deleteAllCardsInDeck(deckId: Long)
}

@Database(
    entities = [CardEntity::class, DeckEntity::class, DeckCardEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cardDao(): CardDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mtg_scanner_db"
                ).fallbackToDestructiveMigration().build()
                INSTANCE = instance
                instance
            }
        }
    }
}
