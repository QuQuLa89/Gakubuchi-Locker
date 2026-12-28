package com.gakubuchilocker.database

import com.gakubuchilocker.GakubuchiLockerPlugin
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.entity.ItemFrame
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.io.TempDir
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DatabaseManagerTest {
    private fun createPlugin(dataFolder: File, logger: Logger = mock(Logger::class.java)): GakubuchiLockerPlugin {
        val plugin = mock(GakubuchiLockerPlugin::class.java)
        val ownerKey = NamespacedKey("gakubuchilocker", "owner")
        `when`(plugin.dataFolder).thenReturn(dataFolder)
        `when`(plugin.logger).thenReturn(logger)
        `when`(plugin.ownerKey).thenReturn(ownerKey)
        return plugin
    }

    private fun createFrame(entityUuid: UUID = UUID.randomUUID()): Pair<ItemFrame, PersistentDataContainer> {
        val world = mock(World::class.java)
        `when`(world.name).thenReturn("world")
        val frame = mock(ItemFrame::class.java)
        val pdc = mock(PersistentDataContainer::class.java)
        `when`(frame.uniqueId).thenReturn(entityUuid)
        `when`(frame.location).thenReturn(Location(world, 1.0, 64.0, 2.0))
        `when`(frame.persistentDataContainer).thenReturn(pdc)
        return frame to pdc
    }

    @Test
    fun `enableWalMode configures busy_timeout to 5000ms`(@TempDir tempDir: File) {
        val plugin = createPlugin(tempDir)
        val db = DatabaseManager(plugin)
        try {
            val connectionField = DatabaseManager::class.java.getDeclaredField("connection").apply {
                isAccessible = true
            }
            val connection = connectionField.get(db) as Connection
            connection.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA busy_timeout;").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(5000, rs.getInt(1))
                }
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `loadCache safely skips malformed UUID rows and keeps valid rows`(@TempDir tempDir: File) {
        val validEntityId = UUID.randomUUID()
        val validOwnerId = UUID.randomUUID()
        val dbFile = File(tempDir, "gakubuchi.db")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE locked_frames (
                        entity_uuid TEXT PRIMARY KEY,
                        world       TEXT    NOT NULL,
                        x           INTEGER NOT NULL,
                        y           INTEGER NOT NULL,
                        z           INTEGER NOT NULL,
                        owner_uuid  TEXT    NOT NULL
                    )
                    """.trimIndent(),
                )
                stmt.execute(
                    "INSERT INTO locked_frames (entity_uuid, world, x, y, z, owner_uuid) " +
                        "VALUES ('$validEntityId', 'world', 0, 64, 0, '$validOwnerId')",
                )
                stmt.execute(
                    "INSERT INTO locked_frames (entity_uuid, world, x, y, z, owner_uuid) " +
                        "VALUES ('not-a-uuid', 'world', 1, 64, 0, '$validOwnerId')",
                )
                stmt.execute(
                    "INSERT INTO locked_frames (entity_uuid, world, x, y, z, owner_uuid) " +
                        "VALUES ('${UUID.randomUUID()}', 'world', 2, 64, 0, 'broken-owner')",
                )
            }
        }

        val logger = mock(Logger::class.java)
        val plugin = createPlugin(tempDir, logger)
        val db = DatabaseManager(plugin)
        try {
            assertTrue(db.isLocked(validEntityId))
            assertEquals(validOwnerId, db.getOwner(validEntityId))
            verify(logger, times(2)).warning(anyString())
        } finally {
            db.close()
        }
    }

    @Test
    fun `lockFrame does not update cache or PDC when SQLite write fails`(@TempDir tempDir: File) {
        val logger = mock(Logger::class.java)
        val plugin = createPlugin(tempDir, logger)
        val db = DatabaseManager(plugin)
        db.close()

        val ownerId = UUID.randomUUID()
        val (frame, pdc) = createFrame()

        assertFalse(db.lockFrame(frame, ownerId))
        assertFalse(db.isLocked(frame.uniqueId))
        assertNull(db.getOwner(frame.uniqueId))
        verify(pdc, never()).set(plugin.ownerKey, PersistentDataType.STRING, ownerId.toString())
        verify(logger).severe(anyString())
    }

    @Test
    fun `unlockFrame does not remove cache or PDC when SQLite delete fails`(@TempDir tempDir: File) {
        val logger = mock(Logger::class.java)
        val plugin = createPlugin(tempDir, logger)
        val db = DatabaseManager(plugin)

        val ownerId = UUID.randomUUID()
        val (frame, pdc) = createFrame()
        assertTrue(db.lockFrame(frame, ownerId))
        assertTrue(db.isLocked(frame.uniqueId))
        verify(pdc).set(plugin.ownerKey, PersistentDataType.STRING, ownerId.toString())

        db.close()

        assertFalse(db.unlockFrame(frame))
        assertTrue(db.isLocked(frame.uniqueId))
        assertEquals(ownerId, db.getOwner(frame.uniqueId))
        verify(pdc, never()).remove(plugin.ownerKey)
        verify(logger).severe(anyString())
    }
}
