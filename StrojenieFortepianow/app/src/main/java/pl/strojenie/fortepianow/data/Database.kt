package pl.strojenie.fortepianow.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import pl.strojenie.fortepianow.engine.BProfile
import pl.strojenie.fortepianow.engine.MapCodec
import pl.strojenie.fortepianow.engine.OctaveRuleSettings
import pl.strojenie.fortepianow.engine.StretchCurve
import pl.strojenie.fortepianow.engine.Temperament

/* ---------- Encje ---------- */

@Entity(tableName = "klienci")
data class Client(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val phone: String = "",
    val address: String = "",
    val notes: String = ""
)

@Entity(
    tableName = "instrumenty",
    foreignKeys = [ForeignKey(
        entity = Client::class, parentColumns = ["id"], childColumns = ["clientId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("clientId")]
)
data class Instrument(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val clientId: Long,
    val make: String = "",            // marka
    val model: String = "",
    val serial: String = "",          // numer seryjny
    val kind: String = "fortepian",   // fortepian / pianino
    val a4: Double = 440.0,
    val temperament: String = Temperament.EQUAL.name,
    val measuredB: String = "",       // MapCodec: klawisz MIDI -> B
    val overrides: String = "",       // MapCodec: klawisz MIDI -> korekta w centach
    val octaveRules: String = OctaveRuleSettings.DEFAULT.encode(),   // reguły zgrywania oktaw: "bas,niski środek,środek,góra"
    val notes: String = ""
)

@Entity(
    tableName = "wizyty",
    foreignKeys = [ForeignKey(
        entity = Instrument::class, parentColumns = ["id"], childColumns = ["instrumentId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("instrumentId")]
)
data class Visit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val instrumentId: Long,
    val dateMillis: Long,
    val finalA4: Double,
    val pitchRaise: Boolean = false,   // czy było podniesienie stroju
    val notes: String = ""
)

/* ---------- DAO ---------- */

@Dao
interface ClientDao {
    @Insert suspend fun insert(c: Client): Long
    @Update suspend fun update(c: Client)
    @Delete suspend fun delete(c: Client)
    @Query("SELECT * FROM klienci ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<Client>>
    @Query("SELECT * FROM klienci WHERE id = :id")
    suspend fun get(id: Long): Client?
}

@Dao
interface InstrumentDao {
    @Insert suspend fun insert(i: Instrument): Long
    @Update suspend fun update(i: Instrument)
    @Delete suspend fun delete(i: Instrument)
    @Query("SELECT * FROM instrumenty WHERE id = :id")
    suspend fun get(id: Long): Instrument?
    @Query("SELECT * FROM instrumenty WHERE clientId = :clientId ORDER BY make, model")
    fun observeForClient(clientId: Long): Flow<List<Instrument>>
}

@Dao
interface VisitDao {
    @Insert suspend fun insert(v: Visit): Long
    @Delete suspend fun delete(v: Visit)
    @Query("SELECT * FROM wizyty WHERE instrumentId = :instrumentId ORDER BY dateMillis DESC")
    fun observeForInstrument(instrumentId: Long): Flow<List<Visit>>
    @Query("SELECT MAX(dateMillis) FROM wizyty WHERE instrumentId = :instrumentId")
    suspend fun lastVisitMillis(instrumentId: Long): Long?
}

/* ---------- Baza ---------- */

/** Wersja 2: reguły zgrywania oktaw zapisywane przy instrumencie (istniejące dane zostają). */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE instrumenty ADD COLUMN octaveRules TEXT NOT NULL DEFAULT '3,2,1,1'")
    }
}

@Database(entities = [Client::class, Instrument::class, Visit::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun clients(): ClientDao
    abstract fun instruments(): InstrumentDao
    abstract fun visits(): VisitDao

    companion object {
        @Volatile private var instance: AppDatabase? = null
        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, AppDatabase::class.java, "strojenie.db"
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}

/* ---------- Mapowanie instrument <-> krzywa ---------- */

fun Instrument.buildCurve(temperaments: List<Temperament>): StretchCurve =
    StretchCurve.build(
        a4 = a4,
        temperament = temperaments.firstOrNull { it.name == temperament } ?: Temperament.EQUAL,
        profile = BProfile(MapCodec.decode(measuredB)),
        rule = OctaveRuleSettings.parse(octaveRules).toRule(),
        overrides = MapCodec.decode(overrides)
    )

fun Instrument.withTuningData(
    a4: Double, temperament: Temperament,
    measuredB: Map<Int, Double>, overrides: Map<Int, Double>,
    octaveRules: OctaveRuleSettings = OctaveRuleSettings.DEFAULT
): Instrument = copy(
    a4 = a4, temperament = temperament.name,
    measuredB = MapCodec.encode(measuredB), overrides = MapCodec.encode(overrides),
    octaveRules = octaveRules.encode()
)
