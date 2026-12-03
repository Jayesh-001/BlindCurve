package com.blindcurve.app.remote

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HazardPersistenceTest {
    @Test fun interruptedReplacementPreservesOldChunksAndInvalidationClearsThem() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-hazards-${UUID.randomUUID()}.db"
        val original = "x".repeat(70_000).encodeToByteArray()
        val row = CachedRegion(owner = "fixture", latitude = 0.0, longitude = 0.0, radiusMeters = 500.0,
            acceptedVersion = 1, payloadSha256 = snapshotDigest(original))
        fun open() = Room.databaseBuilder(context, HazardCacheDatabase::class.java, name).build()
        try {
            val database = open()
            try {
                database.replace(row, original)
                try {
                    database.withTransaction {
                        database.cache().deleteChunks()
                        database.cache().setRegion(row.copy(acceptedVersion = 2))
                        throw IOException("Fixture interruption")
                    }
                } catch (_: IOException) {
                    // Opening the same database below verifies transaction rollback.
                }
            } finally {
                database.close()
            }
            val reopened = open()
            try {
                assertEquals(row, reopened.cache().region())
                assertEquals(original.decodeToString(), reopened.readPayload(row))
                val invalidated = row.removeSnapshot().copy(versionFloor = 2)
                reopened.replace(invalidated, null)
                assertEquals(invalidated, reopened.cache().region())
                assertNull(reopened.readPayload(invalidated))
                assertTrue(reopened.cache().chunks().isEmpty())
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }
}
