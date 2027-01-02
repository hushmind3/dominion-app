package com.dominion.mobile.data.remote.engine

import com.dominion.mobile.data.model.MemoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoriesSyncTest {
    private fun mem(id: String, text: String, char: String = "preset_my_id") =
        MemoryItem(id = id, characterId = char, text = text, createdAt = 100L, serverBacked = false)

    @Test
    fun firstSyncPushesExistingLocalMemoriesInOrder() {
        val local = listOf(mem("mem_a", "로컬 기억 A"), mem("mem_b", "로컬 기억 B"))
        var n = 0
        val (lamport, ops) = MemoriesSync.buildOps(local, emptyMap(), 0L, "t") { "op-${++n}" }
        assertEquals(2L, lamport)
        assertEquals(listOf("mem_a", "mem_b"), ops.map { it.id })
        assertEquals(listOf(1L, 2L), ops.map { it.lamport })
        assertTrue(ops.none { it.deleted })
    }

    @Test
    fun changedAndRemovedMemoriesBecomeUpsertAndTombstone() {
        val baseline = mapOf(
            "mem_a" to MemoriesSync.BaselineEntry("옛 텍스트", "preset_my_id"),
            "mem_b" to MemoriesSync.BaselineEntry("지울 기억", "preset_my_id"),
            "mem_c" to MemoriesSync.BaselineEntry("그대로", "preset_my_id")
        )
        val local = listOf(
            mem("mem_a", "새 텍스트"),
            mem("mem_c", "그대로"),
            mem("mem_d", "새로 추가")
        )
        var n = 0
        val (lamport, ops) = MemoriesSync.buildOps(local, baseline, 5L, "t") { "op-${++n}" }
        assertEquals(8L, lamport)
        val upserts = ops.filter { !it.deleted }
        val tombstones = ops.filter { it.deleted }
        assertEquals(setOf("mem_a", "mem_d"), upserts.map { it.id }.toSet())
        assertEquals(listOf("mem_b"), tombstones.map { it.id })
        assertEquals("지울 기억", tombstones.single().text)
        assertEquals(listOf(6L, 7L, 8L), ops.map { it.lamport })
        assertFalse(ops.any { it.id == "mem_c" })
    }

    @Test
    fun unsyncableLocalValueDoesNotBecomeDeletion() {
        val baseline = mapOf("mem_a" to MemoriesSync.BaselineEntry("원래", "preset_my_id"))
        val local = listOf(mem("mem_a", "   "))
        val (lamport, ops) = MemoriesSync.buildOps(local, baseline, 3L, "t")
        assertEquals(3L, lamport)
        assertTrue(ops.isEmpty())
    }

    @Test
    fun mergeAppliesRemoteWinnerTombstonesAndMapsCharacters() {
        val local = listOf(
            mem("mem_a", "로컬 편집"),
            mem("mem_b", "로컬에 남은 B"),
            mem("mem_local", "아직 PC에 없는 로컬")
        )
        val pushed = listOf(
            EngineMemoryPush("mem_a", "로컬 편집", "preset_my_id", 4, "op-a", "t", false),
            EngineMemoryPush("mem_local", "아직 PC에 없는 로컬", "preset_my_id", 5, "op-l", "t", false)
        )
        val result = EngineMemorySyncResult(
            lamport = 6,
            items = listOf(
                EngineMemoryItem("mem_a", "PC가 이긴 텍스트", "", 6, "pc", "t"),
                EngineMemoryItem("mem_pc", "PC에서 온 기억", "", 2, "pc", "t"),
                EngineMemoryItem("mem_other", "다른 캐릭터 기억", "preset_momo", 3, "phone", "t"),
                EngineMemoryItem("mem_unknown", "모르는 캐릭터", "ghost", 4, "phone", "t")
            ),
            deletedIds = setOf("mem_b")
        )
        val merged = MemoriesSync.merge(
            local, result, pushed,
            ownerCharacterId = "preset_my_id",
            knownCharacterIds = setOf("preset_my_id", "preset_momo"),
            nowMillis = 999L
        )
        val byId = merged.memories.associateBy { it.id }
        // Remote winner replaced the local edit.
        assertEquals("PC가 이긴 텍스트", byId.getValue("mem_a").text)
        assertEquals("preset_my_id", byId.getValue("mem_a").characterId)
        assertEquals(100L, byId.getValue("mem_a").createdAt)
        // Tombstone removed the local copy.
        assertFalse(byId.containsKey("mem_b"))
        // Local-only/unsynced kept; characters mapped for PC items.
        assertEquals("아직 PC에 없는 로컬", byId.getValue("mem_local").text)
        assertEquals("preset_my_id", byId.getValue("mem_pc").characterId)
        assertEquals("preset_momo", byId.getValue("mem_other").characterId)
        assertEquals("preset_my_id", byId.getValue("mem_unknown").characterId)
        assertEquals("PC에서 동기화", byId.getValue("mem_pc").source)
        // PC items and known items are in baseline; tombstoned and pending ones are not.
        assertEquals(
            setOf("mem_a", "mem_pc", "mem_other", "mem_unknown"),
            merged.baseline.keys
        )
        assertFalse(merged.baseline.containsKey("mem_local"))
    }

    @Test
    fun mergeIsDeterministicAndConvergesWhenAppliedTwice() {
        val local = listOf(mem("mem_a", "폰 편집"))
        val pushed = listOf(EngineMemoryPush("mem_a", "폰 편집", "preset_my_id", 2, "op-a", "t", false))
        val result = EngineMemorySyncResult(
            lamport = 2,
            items = listOf(
                EngineMemoryItem("mem_a", "폰 편집", "preset_my_id", 2, "phone", "t"),
                EngineMemoryItem("mem_b", "PC 기억", "", 1, "pc", "t")
            ),
            deletedIds = emptySet()
        )
        val first = MemoriesSync.merge(local, result, pushed, "preset_my_id", setOf("preset_my_id"), 1L)
        val second = MemoriesSync.merge(first.memories, result, emptyList(), "preset_my_id", setOf("preset_my_id"), 2L)
        assertEquals(first.memories, second.memories)
        assertEquals(first.baseline, second.baseline)
        // Nothing changed -> no ops on the next round.
        val (_, ops) = MemoriesSync.buildOps(first.memories, first.baseline, 2L, "t")
        assertTrue(ops.isEmpty())
    }
}
