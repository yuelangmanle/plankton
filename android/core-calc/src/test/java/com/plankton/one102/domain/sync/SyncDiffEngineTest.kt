package com.plankton.one102.domain.sync

import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.Point
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.Taxonomy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SyncDiffEngineTest {

    private fun sampleDataset(id: String, title: String, count: Int, updatedAt: String): Dataset {
        val p1 = Point(id = "p1", label = "SS1", vConcMl = 30.0, vOrigL = 10.0)
        val s1 = Species(
            id = "s1",
            nameCn = "臂尾轮虫",
            nameLatin = "Brachionus",
            taxonomy = Taxonomy(lvl1 = "轮虫类"),
            avgWetWeightMg = 0.0025,
            countsByPointId = mapOf("p1" to count),
        )
        return Dataset(
            id = id,
            titlePrefix = title,
            createdAt = "2026-12-01T00:00:00Z",
            updatedAt = updatedAt,
            points = listOf(p1),
            species = listOf(s1),
        )
    }

    @Test
    fun `hashDataset ignores updatedAt so identical content matches`() {
        val a = sampleDataset("ds-1", "吊钟水库", 12, "2026-12-01T08:00:00Z")
        val b = sampleDataset("ds-1", "吊钟水库", 12, "2026-12-02T09:30:00Z")
        val c = sampleDataset("ds-1", "吊钟水库", 15, "2026-12-02T09:30:00Z")

        assertEquals(SyncDiffEngine.hashDataset(a), SyncDiffEngine.hashDataset(b))
        assertNotEquals(SyncDiffEngine.hashDataset(a), SyncDiffEngine.hashDataset(c))
    }

    @Test
    fun `diffManifests classifies identical remoteOnly localOnly and conflict`() {
        val sameHash = SyncDiffEngine.hashWetWeight(
            SyncWetWeightPayload(nameCn = "无节幼体", wetWeightMg = 0.003, updatedAt = "2026-12-01T00:00:00Z"),
        )
        val local = SyncManifest(
            items = listOf(
                SyncItemDescriptor(SyncCategory.WET_WEIGHT, "default::无节幼体", "无节幼体", "", "2026-12-01T00:00:00Z", sameHash),
                SyncItemDescriptor(SyncCategory.DATASET, "ds-conflict", "水库A", "本机5点位", "2026-12-01T08:00:00Z", "hash-local"),
                SyncItemDescriptor(SyncCategory.TAXONOMY, "本机特有种", "本机特有种", "", "2026-12-01T08:00:00Z", "hash-only-local"),
            ),
        )
        val remote = SyncManifest(
            items = listOf(
                SyncItemDescriptor(SyncCategory.WET_WEIGHT, "default::无节幼体", "无节幼体", "", "2026-12-02T00:00:00Z", sameHash),
                SyncItemDescriptor(SyncCategory.DATASET, "ds-conflict", "水库A", "对方6点位", "2026-12-02T10:00:00Z", "hash-remote"),
                SyncItemDescriptor(SyncCategory.DATASET, "ds-remote", "水库B", "对方3点位", "2026-12-02T10:00:00Z", "hash-only-remote"),
            ),
        )

        val entries = SyncDiffEngine.diffManifests(local, remote)
        assertEquals(4, entries.size)
        // Conflicts first, then REMOTE_ONLY, then LOCAL_ONLY, then IDENTICAL
        assertEquals(SyncDiffStatus.CONFLICT, entries[0].status)
        assertEquals(ConflictChoice.UNDECIDED, entries[0].conflictChoice)
        assertEquals(SyncDiffStatus.REMOTE_ONLY, entries[1].status)
        assertEquals(true, entries[1].selected)
        assertEquals(SyncDiffStatus.LOCAL_ONLY, entries[2].status)
        assertEquals(false, entries[2].selected)
        assertEquals(SyncDiffStatus.IDENTICAL, entries[3].status)

        val summary = SyncDiffEngine.summarize(entries)
        assertEquals(1, summary.conflicts)
        assertEquals(1, summary.undecidedConflicts)
        assertEquals(1, summary.remoteOnly)
        assertEquals(1, summary.localOnly)
        assertEquals(1, summary.identical)

        val resolved = SyncDiffEngine.resolveAllConflictsByNewer(entries)
        assertEquals(ConflictChoice.USE_REMOTE, resolved[0].conflictChoice)
        assertEquals(0, SyncDiffEngine.summarize(resolved).undecidedConflicts)
    }

    @Test
    fun `parseConnectionCode handles uri and ip pin formats`() {
        val p1 = SyncDiffEngine.parseConnectionCode("plankton-sync://192.168.43.1:18625?pin=482910")
        assertNotNull(p1)
        assertEquals("192.168.43.1", p1?.host)
        assertEquals(18625, p1?.port)
        assertEquals("482910", p1?.pin)

        val p2 = SyncDiffEngine.parseConnectionCode("192.168.1.25:19000 123456")
        assertNotNull(p2)
        assertEquals("192.168.1.25", p2?.host)
        assertEquals(19000, p2?.port)
        assertEquals("123456", p2?.pin)

        assertNull(SyncDiffEngine.parseConnectionCode("   "))
    }
}
