package com.dominion.mobile.data.remote

import com.google.gson.Gson
import org.junit.Test
import org.junit.Assert.*

class NotebookReplicaTest {
    private val path = "MEMORY.md"
    private fun pc(rev: Long, value: String) = SyncResponse("room:r",
        sharedPaths.associateWith { if (it == path) PageVersion(rev, value) else PageVersion(0, "") }, 1)

    @Test fun offlineConflictSurvivesRestartAndRequiresChoice() {
        val draft = NotebookReplica().accept(pc(1, "A")).edit(path, "B")
        val disk = Gson().fromJson(Gson().toJson(draft), NotebookReplica::class.java)
        val conflict = disk.accept(pc(2, "C"))
        assertTrue(conflict.conflict(path))
        assertEquals("B", conflict.text(path))
        assertTrue(conflict.request().writes.isEmpty())
        assertEquals("", conflict.copy(useInChat = true).context())
        val chosen = conflict.edit(path, "B")
        assertEquals(2L, chosen.request().writes.getValue(path).rev)
        assertTrue(chosen.accept(pc(3, "B")).edits.isEmpty())
    }
    @Test fun deletionAndReplyReplay() {
        val fresh = NotebookReplica().accept(pc(1, "A"))
        assertEquals("", fresh.context())
        val cleared = fresh.edit(path, "").accept(pc(2, ""))
        assertEquals(cleared, cleared.accept(pc(2, "")))
        assertTrue(runCatching { cleared.accept(pc(1,"A")) }.isFailure)
        assertTrue(runCatching { cleared.accept(pc(2,"").copy(scope="owner")) }.isFailure)
        assertTrue(runCatching { cleared.edit("../x","bad") }.isFailure)
    }
    @Test fun newPcStartsAtZeroAndNeverOverwritesExistingText() {
        val phone = NotebookReplica(useInChat = true).accept(pc(15, "portable"))
            .edit("USER.md", "pref")
        val newPc = phone.reconnect("second")
        assertEquals(0L, newPc.request().writes.getValue(path).rev)
        assertFalse(newPc.useInChat)
        val merged = newPc.accept(pc(1, "other PC").copy(scope="agent:new"))
        assertTrue(merged.conflict(path))
        assertEquals("portable", merged.text(path))
        assertEquals("other PC", merged.remote.getValue(path).text)
        assertTrue(runCatching { merged.reconnect("third") }.isFailure)
        assertTrue(NotebookReplica(useInChat=true).edit(path,"offline").context().contains("offline"))
    }
    @Test fun fullSyncUsesDeltasAndPreservesPrivateDocuments() {
        val doc="projects/앱/ARCHITECTURE.md"
        val basic=NotebookReplica().edit(doc,"설계").edit("notes/기획.md","초안")
        assertTrue(basic.request().writes.isEmpty())
        val full=basic.copy(allDocs=true)
        assertEquals(2,full.request().version)
        val merged=full.accept(SyncResponse("room:r",mapOf(doc to PageVersion(1,"설계")),2))
        assertEquals(1L,merged.request().known[doc])
        assertEquals("설계",merged.accept(SyncResponse("room:r",emptyMap(),2)).text(doc))
        assertEquals("초안",merged.edits["notes/기획.md"]?.text)
        assertFalse(validNote("notes/../x.md"))
    }
    @Test fun learnOnlyFromVerifiedSuccessWithoutCopyingPayload() {
        val raw=CloudTask(java.util.UUID.randomUUID().toString(),"done",1,"private result",
            evidence=listOf(CloudToolReceipt(1,"web.search","ok",100,"private URL","private content")))
        val on=NotebookReplica(learn=true,useInChat=true)
        assertEquals(on,on.learnFrom(raw.copy(status="failed")))
        assertEquals(on,on.learnFrom(raw.copy(evidence=emptyList())))
        val done=on.learnFrom(raw)
        assertEquals(done,done.learnFrom(raw))
        assertTrue(done.context("검색").contains("web.search"))
        assertFalse(done.edits.toString().contains("private"))
        assertFalse(done.context("날씨").contains("web.search"))
    }
}
