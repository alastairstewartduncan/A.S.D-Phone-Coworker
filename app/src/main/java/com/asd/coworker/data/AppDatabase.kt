package com.asd.coworker.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<Project>>

    @Query("SELECT * FROM projects WHERE id = :id")
    fun observe(id: Long): Flow<Project?>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun get(id: Long): Project?

    @Insert
    suspend fun insert(project: Project): Long

    @Update
    suspend fun update(project: Project)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE projectId = :projectId ORDER BY id")
    fun observe(projectId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE projectId = :projectId ORDER BY id")
    suspend fun list(projectId: Long): List<MessageEntity>

    @Insert
    suspend fun insert(message: MessageEntity): Long

    @Query("DELETE FROM messages WHERE projectId = :projectId")
    suspend fun clear(projectId: Long)
}

@Dao
interface ScheduleDao {
    @Query("SELECT * FROM schedules ORDER BY name")
    fun observeAll(): Flow<List<Schedule>>

    @Query("SELECT * FROM schedules WHERE id = :id")
    suspend fun get(id: Long): Schedule?

    @Query("SELECT * FROM schedules WHERE projectId = :projectId")
    suspend fun listForProject(projectId: Long): List<Schedule>

    @Insert
    suspend fun insert(schedule: Schedule): Long

    @Update
    suspend fun update(schedule: Schedule)

    @Query("DELETE FROM schedules WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM schedules WHERE projectId = :projectId")
    suspend fun deleteForProject(projectId: Long)
}

@Dao
interface RunDao {
    @Query("SELECT * FROM runs ORDER BY startedAt DESC LIMIT 100")
    fun observeRecent(): Flow<List<RunLog>>

    @Insert
    suspend fun insert(run: RunLog): Long
}

@Dao
interface WorkflowDao {
    @Query("SELECT * FROM workflows ORDER BY name")
    fun observeAll(): Flow<List<Workflow>>

    @Query("SELECT * FROM workflows ORDER BY name")
    suspend fun all(): List<Workflow>

    @Query("SELECT * FROM workflows WHERE onWidget = 1 ORDER BY name")
    suspend fun widgetList(): List<Workflow>

    @Query("SELECT * FROM workflows WHERE id = :id")
    suspend fun get(id: Long): Workflow?

    @Insert
    suspend fun insert(workflow: Workflow): Long

    @Update
    suspend fun update(workflow: Workflow)

    @Query("DELETE FROM workflows WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM workflows WHERE projectId = :projectId")
    suspend fun deleteForProject(projectId: Long)
}

/** v1 → v2: adds workflows and links run logs to them, keeping existing projects and chats. */
private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `workflows` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`projectId` INTEGER NOT NULL, `name` TEXT NOT NULL, `stepsJson` TEXT NOT NULL, " +
                "`onWidget` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_workflows_projectId` ON `workflows` (`projectId`)")
        db.execSQL("ALTER TABLE `runs` ADD COLUMN `workflowId` INTEGER")
    }
}

@Database(
    entities = [Project::class, MessageEntity::class, Schedule::class, RunLog::class, Workflow::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun projects(): ProjectDao
    abstract fun messages(): MessageDao
    abstract fun schedules(): ScheduleDao
    abstract fun runs(): RunDao
    abstract fun workflows(): WorkflowDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "coworker.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
