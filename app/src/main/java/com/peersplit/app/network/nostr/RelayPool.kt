package com.peersplit.app.network.nostr

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * Manages a pool of decentralized, public Nostr relays for redundancy and high availability.
 */
class RelayPool(
    private val relayUrls: List<String> = DEFAULT_RELAYS
) {
    companion object {
        private const val TAG = "RelayPool"
        private const val MAX_SEEN_EVENT_IDS = 5000

        val DEFAULT_RELAYS = listOf(
            "wss://relay.damus.io",
            "wss://nos.lol",
            "wss://relay.primal.net",
            "wss://nostr.mom",
            "wss://relay.snort.social"
        )
    }

    private val sharedHttpClient by lazy { NostrClient.defaultClient() }
    private val clients = Collections.synchronizedList(mutableListOf<NostrClient>())
    private val collectorJobs = Collections.synchronizedList(mutableListOf<Job>())
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Bounded LRU set of seen event IDs across all relays
    private val seenEventIds: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(1024, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
                    return size > MAX_SEEN_EVENT_IDS
                }
            }
        )
    )
    private val subscribedGroups = Collections.synchronizedSet(mutableSetOf<String>())

    private val _incomingEvents = MutableSharedFlow<NostrEvent>(replay = 0, extraBufferCapacity = 256)
    val incomingEvents: SharedFlow<NostrEvent> = _incomingEvents.asSharedFlow()

    private val _ackedEventIds = MutableSharedFlow<String>(replay = 0, extraBufferCapacity = 256)
    val ackedEventIds: SharedFlow<String> = _ackedEventIds.asSharedFlow()

    private val _relayAcks = MutableSharedFlow<Pair<String, String>>(replay = 0, extraBufferCapacity = 256)
    val relayAcks: SharedFlow<Pair<String, String>> = _relayAcks.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    fun isConnected(): Boolean = _isConnected.value

    fun connectAll() {
        synchronized(clients) {
            if (clients.isNotEmpty()) {
                clients.forEach { it.connect() }
                return
            }

            val existingGroups = synchronized(subscribedGroups) { subscribedGroups.toList() }

            relayUrls.forEach { url ->
                val client = NostrClient(url, sharedHttpClient)
                clients.add(client)
                existingGroups.forEach { groupId -> client.subscribeGroup(groupId) }
                client.connect()

                collectorJobs.add(scope.launch {
                    client.isConnectedFlow.collect {
                        val anyConnected = synchronized(clients) { clients.any { it.isConnected() } }
                        _isConnected.value = anyConnected
                    }
                })

                collectorJobs.add(scope.launch {
                    client.eventsFlow.collect { event ->
                        // Deduplicate across relays using bounded LRU set
                        if (seenEventIds.add(event.id)) {
                            Log.d(TAG, "RelayPool emitting unique event ${event.id.take(8)}")
                            _incomingEvents.emit(event)
                        }
                    }
                })

                collectorJobs.add(scope.launch {
                    client.acksFlow.collect { eventId ->
                        _ackedEventIds.emit(eventId)
                        _relayAcks.emit(url to eventId)
                    }
                })
            }
        }
    }

    /**
     * Subscribes all relays in the pool to a specific group's updates.
     */
    fun subscribeGroup(groupId: String) {
        subscribedGroups.add(groupId)
        val snapshot = synchronized(clients) { clients.toList() }
        snapshot.forEach { client ->
            client.subscribeGroup(groupId)
        }
    }

    /**
     * Broadcasts a signed event to all relays in the pool.
     */
    fun broadcast(event: NostrEvent): Boolean {
        val snapshot = synchronized(clients) { clients.toList() }
        var anySent = false
        snapshot.forEach { client ->
            if (client.publishEvent(event)) {
                anySent = true
            }
        }
        return anySent
    }

    fun disconnectAll() {
        val jobsSnapshot = synchronized(collectorJobs) {
            val list = collectorJobs.toList()
            collectorJobs.clear()
            list
        }
        jobsSnapshot.forEach { it.cancel() }

        val snapshot = synchronized(clients) {
            val list = clients.toList()
            clients.clear()
            list
        }
        snapshot.forEach { it.disconnect() }
        _isConnected.value = false
    }
}
