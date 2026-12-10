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

    @Query("SELECT * FROM projects ORDER BY name")
    suspend fun all(): List<Project>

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

@Dao
interface AgentDao {
    @Query("SELECT * FROM agents ORDER BY name")
    fun observeAll(): Flow<List<AgentProfile>>

    @Query("SELECT * FROM agents ORDER BY name")
    suspend fun all(): List<AgentProfile>

    @Query("SELECT * FROM agents WHERE id = :id")
    suspend fun get(id: Long): AgentProfile?

    @Insert
    suspend fun insert(agent: AgentProfile): Long

    @Update
    suspend fun update(agent: AgentProfile)

    @Query("DELETE FROM agents WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE projects SET agentId = NULL WHERE agentId = :id")
    suspend fun detachFromProjects(id: Long)
}

@Dao
interface SkillDao {
    @Query("SELECT * FROM skills ORDER BY name")
    fun observeAll(): Flow<List<Skill>>

    @Query("SELECT * FROM skills ORDER BY name")
    suspend fun all(): List<Skill>

    @Query("SELECT * FROM skills WHERE id = :id")
    suspend fun get(id: Long): Skill?

    @Query("SELECT * FROM skills WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<Skill>

    @Insert
    suspend fun insert(skill: Skill): Long

    @Update
    suspend fun update(skill: Skill)

    @Query("DELETE FROM skills WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface UsageDao {
    @Insert
    suspend fun insert(record: UsageRecord): Long

    @Query("SELECT * FROM token_usage WHERE projectId = :projectId AND messageId IS NOT NULL")
    fun observeForProject(projectId: Long): Flow<List<UsageRecord>>

    @Query("SELECT COALESCE(SUM(tokensIn), 0) AS tokensIn, COALESCE(SUM(tokensOut), 0) AS tokensOut, COUNT(*) AS turns FROM token_usage WHERE projectId = :projectId")
    fun observeProjectTotal(projectId: Long): Flow<UsageTotal>

    @Query("SELECT COALESCE(SUM(tokensIn), 0) AS tokensIn, COALESCE(SUM(tokensOut), 0) AS tokensOut, COUNT(*) AS turns FROM token_usage WHERE at >= :since")
    fun observeTotalSince(since: Long): Flow<UsageTotal>

    @Query("SELECT provider, model, SUM(tokensIn) AS tokensIn, SUM(tokensOut) AS tokensOut, COUNT(*) AS turns FROM token_usage GROUP BY provider, model ORDER BY SUM(tokensIn) + SUM(tokensOut) DESC")
    fun observeByModel(): Flow<List<ModelUsage>>

    @Query("SELECT provider, model, SUM(tokensIn) AS tokensIn, SUM(tokensOut) AS tokensOut, COUNT(*) AS turns FROM token_usage WHERE at >= :since GROUP BY provider, model")
    suspend fun byModelSince(since: Long): List<ModelUsage>

    @Query("SELECT provider, model, SUM(tokensIn) AS tokensIn, SUM(tokensOut) AS tokensOut, COUNT(*) AS turns FROM token_usage WHERE at >= :since GROUP BY provider, model")
    fun observeByModelSince(since: Long): Flow<List<ModelUsage>>

    @Query("SELECT provider, model, source, SUM(tokensIn) AS tokensIn, SUM(tokensOut) AS tokensOut, COUNT(*) AS turns FROM token_usage GROUP BY provider, model, source")
    fun observeByModelAndSource(): Flow<List<ModelSourceUsage>>

    @Query("SELECT projectId, SUM(tokensIn) AS tokensIn, SUM(tokensOut) AS tokensOut, COUNT(*) AS turns FROM token_usage GROUP BY projectId")
    fun observeByProject(): Flow<List<ProjectUsage>>

    @Query("DELETE FROM token_usage")
    suspend fun clear()

    @Query("DELETE FROM token_usage WHERE projectId = :projectId")
    suspend fun clearProject(projectId: Long)
}

@Dao
interface McpDao {
    @Query("SELECT * FROM mcp_servers ORDER BY name")
    fun observeAll(): Flow<List<McpServer>>

    @Query("SELECT * FROM mcp_servers WHERE enabled = 1")
    suspend fun enabled(): List<McpServer>

    @Insert
    suspend fun insert(server: McpServer): Long

    @Update
    suspend fun update(server: McpServer)

    @Query("DELETE FROM mcp_servers WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface TriggerDao {
    @Query("SELECT * FROM triggers")
    fun observeAll(): Flow<List<Trigger>>

    @Query("SELECT * FROM triggers WHERE enabled = 1")
    suspend fun enabled(): List<Trigger>

    @Query("SELECT * FROM triggers WHERE id = :id")
    suspend fun get(id: Long): Trigger?

    @Insert
    suspend fun insert(trigger: Trigger): Long

    @Update
    suspend fun update(trigger: Trigger)

    @Query("DELETE FROM triggers WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT id FROM triggers")
    suspend fun forAllIds(): List<Long>

    @Query("SELECT * FROM triggers WHERE workflowId = :workflowId")
    suspend fun forWorkflow(workflowId: Long): List<Trigger>
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks WHERE projectId = :projectId ORDER BY status DESC, CASE WHEN due = '' THEN 1 ELSE 0 END, due, id")
    fun observeForProject(projectId: Long): Flow<List<TaskItem>>

    @Query("SELECT * FROM tasks WHERE projectId = :projectId ORDER BY status DESC, id")
    suspend fun forProject(projectId: Long): List<TaskItem>

    @Query("SELECT COUNT(*) FROM tasks WHERE status = 'OPEN'")
    fun observeOpenCount(): Flow<Int>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun get(id: Long): TaskItem?

    @Insert
    suspend fun insert(task: TaskItem): Long

    @Update
    suspend fun update(task: TaskItem)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM tasks WHERE projectId = :projectId")
    suspend fun deleteForProject(projectId: Long)
}

/** v5 → v6: project tasks. */
private val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tasks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `projectId` INTEGER NOT NULL, " +
                "`title` TEXT NOT NULL, `details` TEXT NOT NULL, `owner` TEXT NOT NULL, `due` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`source` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_projectId` ON `tasks` (`projectId`)")
    }
}

/** v4 → v5: standalone chats, MCP servers and workflow triggers. */
private val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `projects` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'project'")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `mcp_servers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`url` TEXT NOT NULL, `auth` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `askFirst` INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `triggers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `workflowId` INTEGER NOT NULL, " +
                "`type` TEXT NOT NULL, `config` TEXT NOT NULL, `autoRun` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `lastFired` INTEGER)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_triggers_workflowId` ON `triggers` (`workflowId`)")
    }
}

/** v3 → v4: token usage log. */
private val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `token_usage` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`projectId` INTEGER, `source` TEXT NOT NULL, `provider` TEXT NOT NULL, `model` TEXT NOT NULL, " +
                "`tokensIn` INTEGER NOT NULL, `tokensOut` INTEGER NOT NULL, `messageId` INTEGER, `at` INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_token_usage_projectId` ON `token_usage` (`projectId`)")
    }
}

/** v2 → v3: agents and skills, and links from projects to them. */
private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `agents` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL, `description` TEXT NOT NULL, `instructions` TEXT NOT NULL, " +
                "`provider` TEXT, `model` TEXT, `toolAccess` TEXT NOT NULL, `skillIds` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `skills` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL, `description` TEXT NOT NULL, `content` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
        )
        db.execSQL("ALTER TABLE `projects` ADD COLUMN `agentId` INTEGER")
        db.execSQL("ALTER TABLE `projects` ADD COLUMN `skillIds` TEXT NOT NULL DEFAULT '[]'")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `attachments` TEXT")
    }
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
    entities = [
        Project::class, MessageEntity::class, Schedule::class, RunLog::class, Workflow::class,
        AgentProfile::class, Skill::class, UsageRecord::class, McpServer::class, Trigger::class, TaskItem::class,
    ],
    version = 6,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun projects(): ProjectDao
    abstract fun messages(): MessageDao
    abstract fun schedules(): ScheduleDao
    abstract fun runs(): RunDao
    abstract fun workflows(): WorkflowDao
    abstract fun agents(): AgentDao
    abstract fun skills(): SkillDao
    abstract fun usage(): UsageDao
    abstract fun mcp(): McpDao
    abstract fun triggers(): TriggerDao
    abstract fun tasks(): TaskDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "coworker.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .build()
    }
}
