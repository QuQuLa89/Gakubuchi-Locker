package com.gakubuchilocker.listeners

import com.gakubuchilocker.GakubuchiLockerPlugin
import com.gakubuchilocker.database.DatabaseManager
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.damage.DamageSource
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.entity.EntityDamageByBlockEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.util.Vector
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FrameEventListenerTest {
    private class Fixture(val owner: Boolean = false, val op: Boolean = false) {
        val plugin = mock(GakubuchiLockerPlugin::class.java)
        val db = mock(DatabaseManager::class.java)
        val player = mock(Player::class.java)
        val frame = mock(ItemFrame::class.java)
        val modes = mutableMapOf<UUID, GakubuchiLockerPlugin.PendingMode>()
        val listener = FrameEventListener(plugin)
        val playerId = UUID.randomUUID()

        init {
            `when`(plugin.db).thenReturn(db)
            `when`(plugin.pendingMode).thenReturn(modes)
            `when`(player.uniqueId).thenReturn(playerId)
            `when`(player.isOp).thenReturn(op)
            `when`(frame.uniqueId).thenReturn(UUID.randomUUID())
            `when`(db.isLocked(frame.uniqueId)).thenReturn(true)
            `when`(db.getOwner(frame.uniqueId)).thenReturn(if (owner) playerId else UUID.randomUUID())
        }
    }

    @Test
    fun `offhand event does not repeat lock operations or messages`() {
        val f = Fixture()
        clearInvocations(f.player, f.frame)
        val event = PlayerInteractEntityEvent(f.player, f.frame, EquipmentSlot.OFF_HAND)
        f.listener.onPlayerInteractEntity(event)
        verify(f.player, never()).sendMessage(org.mockito.ArgumentMatchers.anyString())
        verify(f.db, never()).unlockFrame(f.frame)
        assertTrue(event.isCancelled)
    }

    @Test
    fun `unlock mode permits owners and operators and rejects other players`() {
        for (owner in listOf(false, true)) {
            for (op in listOf(false, true)) {
                val f = Fixture(owner, op)
                f.modes[f.playerId] = GakubuchiLockerPlugin.PendingMode.UNLOCK
                val event = PlayerInteractEntityEvent(f.player, f.frame, EquipmentSlot.HAND)
                f.listener.onPlayerInteractEntity(event)
                assertTrue(event.isCancelled)
                if (owner || op) verify(f.db).unlockFrame(f.frame) else verify(f.db, never()).unlockFrame(f.frame)
            }
        }
    }

    @Test
    fun `normal interactions permit only owners and operators on locked frames`() {
        for (owner in listOf(false, true)) {
            for (op in listOf(false, true)) {
                val f = Fixture(owner, op)
                val event = PlayerInteractEntityEvent(f.player, f.frame, EquipmentSlot.HAND)
                f.listener.onPlayerInteractEntity(event)
                assertEquals(!owner && !op, event.isCancelled)
                val atEvent = PlayerInteractAtEntityEvent(f.player, f.frame, Vector(), EquipmentSlot.HAND)
                f.listener.onPlayerInteractAtEntity(atEvent)
                assertEquals(!owner && !op, atEvent.isCancelled)
                verify(f.db, never()).unlockFrame(f.frame)
            }
        }
    }

    @Test
    fun `block explosion damage on locked frame is cancelled`() {
        val f = Fixture()
        val block = mock(Block::class.java)
        val blockState = mock(BlockState::class.java)
        val damageSource = mock(DamageSource::class.java)
        val event =
            EntityDamageByBlockEvent(
                block,
                blockState,
                f.frame,
                EntityDamageEvent.DamageCause.BLOCK_EXPLOSION,
                damageSource,
                10.0,
            )
        f.listener.onEntityDamage(event)
        assertTrue(event.isCancelled)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `environmental and non-player entity damage on locked frame is cancelled`() {
        val f = Fixture()
        val damageSource = mock(DamageSource::class.java)
        val fireEvent =
            EntityDamageEvent(
                f.frame,
                EntityDamageEvent.DamageCause.FIRE,
                damageSource,
                1.0,
            )
        f.listener.onEntityDamage(fireEvent)
        assertTrue(fireEvent.isCancelled)

        val projectile = mock(Projectile::class.java)
        val projectileEvent =
            EntityDamageByEntityEvent(
                projectile,
                f.frame,
                EntityDamageEvent.DamageCause.PROJECTILE,
                damageSource,
                2.0,
            )
        f.listener.onEntityDamage(projectileEvent)
        assertTrue(projectileEvent.isCancelled)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `entity damage on locked frame permits only owners and operators`() {
        val damageSource = mock(DamageSource::class.java)
        for (owner in listOf(false, true)) {
            for (op in listOf(false, true)) {
                val f = Fixture(owner, op)
                val event =
                    EntityDamageByEntityEvent(
                        f.player,
                        f.frame,
                        EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                        damageSource,
                        1.0,
                    )
                f.listener.onEntityDamage(event)
                val expectedCancelled = !owner && !op
                assertEquals(expectedCancelled, event.isCancelled)
                if (expectedCancelled) {
                    verify(f.player).sendMessage(anyString())
                } else {
                    verify(f.player, never()).sendMessage(anyString())
                }
            }
        }
    }

    @Test
    fun `block explosion damage on unlocked frame is not cancelled`() {
        val f = Fixture()
        val pdc = mock(PersistentDataContainer::class.java)
        `when`(f.db.isLocked(f.frame.uniqueId)).thenReturn(false)
        `when`(f.frame.persistentDataContainer).thenReturn(pdc)

        val block = mock(Block::class.java)
        val blockState = mock(BlockState::class.java)
        val damageSource = mock(DamageSource::class.java)
        val event =
            EntityDamageByBlockEvent(
                block,
                blockState,
                f.frame,
                EntityDamageEvent.DamageCause.BLOCK_EXPLOSION,
                damageSource,
                10.0,
            )
        f.listener.onEntityDamage(event)
        assertFalse(event.isCancelled)
    }

    @Test
    fun `lock and unlock failure sends error message instead of success message`() {
        val lockFixture = Fixture(owner = true)
        val pdc = mock(PersistentDataContainer::class.java)
        `when`(lockFixture.frame.persistentDataContainer).thenReturn(pdc)
        `when`(lockFixture.db.isLocked(lockFixture.frame.uniqueId)).thenReturn(false)
        `when`(lockFixture.db.lockFrame(lockFixture.frame, lockFixture.playerId)).thenReturn(false)
        lockFixture.modes[lockFixture.playerId] = GakubuchiLockerPlugin.PendingMode.LOCK

        val lockEvent = PlayerInteractEntityEvent(lockFixture.player, lockFixture.frame, EquipmentSlot.HAND)
        lockFixture.listener.onPlayerInteractEntity(lockEvent)
        verify(lockFixture.player).sendMessage("§c[Gakubuchi] §f額縁のロックに失敗しました。")
        verify(lockFixture.player, never()).sendMessage("§a[Gakubuchi] §f額縁をロックしました！ §7(/gakubuchilock off で終了)")

        val unlockFixture = Fixture(owner = true)
        `when`(unlockFixture.db.unlockFrame(unlockFixture.frame)).thenReturn(false)
        unlockFixture.modes[unlockFixture.playerId] = GakubuchiLockerPlugin.PendingMode.UNLOCK

        val unlockEvent = PlayerInteractEntityEvent(unlockFixture.player, unlockFixture.frame, EquipmentSlot.HAND)
        unlockFixture.listener.onPlayerInteractEntity(unlockEvent)
        verify(unlockFixture.player).sendMessage("§c[Gakubuchi] §f額縁のロック解除に失敗しました。")
        verify(
            unlockFixture.player,
            never(),
        ).sendMessage("§a[Gakubuchi] §f額縁のロックを解除しました！ §7(/gakubuchiunlock off で終了)")
    }
}
