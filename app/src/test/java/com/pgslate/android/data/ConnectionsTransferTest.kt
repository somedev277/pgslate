package com.pgslate.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionsTransferTest {
    @Test
    fun matchByIdOrEndpoint() {
        val existing = listOf(
            ConnectionProfile(
                id = "1",
                name = "Prod",
                host = "10.0.0.1",
                port = 5432,
                database = "app",
                user = "postgres",
                password = "secret",
                ssl = true,
                group = "Prod",
            ),
        )
        val sameHost = ConnectionProfile(
            id = "other",
            name = "Prod PC",
            host = "10.0.0.1",
            port = 5432,
            database = "app",
            user = "postgres",
            password = "",
        )
        val differentDb = sameHost.copy(database = "staging")

        assertNotNull(ConnectionsTransfer.findMatch(existing, sameHost))
        assertNull(ConnectionsTransfer.findMatch(existing, differentDb))
    }

    @Test
    fun mergePreservesPasswordWhenIncomingEmpty() {
        val existing = listOf(
            ConnectionProfile(
                id = "1",
                name = "Prod",
                host = "10.0.0.1",
                port = 5432,
                database = "app",
                user = "postgres",
                password = "secret",
                ssl = true,
                group = "Prod",
            ),
        )
        val incoming = listOf(
            ConnectionProfile(
                id = "new-id",
                name = "Prod Renamed",
                host = "10.0.0.1",
                port = 5432,
                database = "app",
                user = "postgres",
                password = "",
                ssl = true,
                group = "Prod",
            ),
            ConnectionProfile(
                id = "2",
                name = "Local",
                host = "localhost",
                port = 5432,
                database = "dev",
                user = "admin",
                password = "123",
            ),
        )

        val skipPlan = ConnectionsTransfer.prepareMerge(existing, incoming, overwriteExisting = false)
        assertEquals(1, skipPlan.added)
        assertEquals(0, skipPlan.updated)
        assertEquals(1, skipPlan.skipped)
        assertEquals(2, skipPlan.updatedList.size)

        val overwritePlan = ConnectionsTransfer.prepareMerge(existing, incoming, overwriteExisting = true)
        assertEquals(1, overwritePlan.added)
        assertEquals(1, overwritePlan.updated)
        assertEquals(0, overwritePlan.skipped)
        val mergedProd = overwritePlan.updatedList.first { it.id == "1" }
        assertEquals("Prod Renamed", mergedProd.name)
        assertEquals("secret", mergedProd.password)
    }
}
