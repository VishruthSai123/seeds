package com.openmausbot.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectionRegistryTest {
    private val air = Connection(id = "air", name = "MacBook Air", host = "air.local", port = 8810)
    private val pro = Connection(id = "pro", name = "MacBook Pro", host = "pro.local", port = 8810)

    @Test
    fun upsertSelectAndRemoveKeepIndependentComputers() {
        val registry = ConnectionRegistry()
            .upsert(air)
            .upsert(pro)

        assertEquals(listOf(air, pro), registry.connections)
        assertEquals(pro, registry.activeConnection)
        assertEquals(air, registry.select(air.id)?.activeConnection)
        assertNull(registry.select("missing"))
        assertEquals(pro, registry.select(air.id)?.remove(air.id)?.activeConnection)
    }

    @Test
    fun matchingUsesAdvertisedRoutesNotTheDisplayName() {
        val sameComputerNewPairing = Connection(
            id = "new-id",
            name = "Renamed laptop",
            host = "air.local",
            port = 8810,
        )
        val registry = ConnectionRegistry(listOf(air, pro), air.id)

        assertEquals(air, registry.matchingConnection(sameComputerNewPairing))
        assertNull(registry.matchingConnection(Connection(name = air.name, host = "third.local", port = 8810)))
    }

    @Test
    fun matchingPrefersTheStableServerIdentityOverTheAddress() {
        val paired = air.copy(serverEnvironmentId = "env-1")
        val arrivingOnTailscale = Connection(
            id = "new-id",
            name = "MacBook Air",
            host = "macbook-air.tail1234.ts.net",
            port = 8810,
            serverEnvironmentId = "env-1",
        )
        val registry = ConnectionRegistry(listOf(paired, pro), paired.id)

        assertEquals(paired, registry.matchingConnection(arrivingOnTailscale))
    }

    @Test
    fun aLanPairingFromBeforeTailscaleUpgradesOnRestore() {
        val lan = Connection(
            id = "old",
            name = "Home Mac",
            host = "192.168.1.42",
            port = 8810,
            activeEndpoint = CompanionEndpoint.create(
                "http://192.168.1.42:8810",
                CompanionEndpointKind.LAN,
                0,
            ),
            allowedRouteKinds = setOf(CompanionEndpointKind.LAN, CompanionEndpointKind.HOSTED),
            allowedLocalRouteURLs = setOf("http://192.168.1.42:8810"),
        )

        val restored = ConnectionRegistry.restoring(listOf(lan), lan.id)

        assertEquals(
            setOf(
                CompanionEndpointKind.LAN,
                CompanionEndpointKind.TAILNET,
                CompanionEndpointKind.HOSTED,
            ),
            restored.activeConnection?.allowedRouteKinds,
        )
    }

    @Test
    fun restoringNormalizesBadPersistedSelectionAndDuplicates() {
        val raw = CompanionJson.encodeToString(
            ConnectionRegistry(connections = listOf(air, air, pro), activeConnectionId = "missing"),
        )
        val decoded = CompanionJson.decodeFromString<ConnectionRegistry>(raw).normalized()

        assertEquals(listOf(air, pro), decoded.connections)
        assertEquals(air, decoded.activeConnection)
    }

    @Test
    fun compatibilityStoreExposesItsSingleConnectionAsARegistry() = kotlinx.coroutines.test.runTest {
        val legacy = object : ConnectionStore {
            override suspend fun load(): Connection = air
            override suspend fun save(connection: Connection) = Unit
            override suspend fun clear() = Unit
        }

        val restored = legacy.loadRegistry()
        assertFalse(restored.migratedLegacyConnection)
        assertEquals(air, restored.registry.activeConnection)
        assertFalse(restored.registry.connections.isEmpty())
    }
}
