package org.polyfrost.polyplus.api.party

import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.polyfrost.oneconfig.api.notifications.v1.Notification
import org.polyfrost.oneconfig.api.notifications.v1.NotificationAction
import org.polyfrost.oneconfig.api.notifications.v1.Notifications
import org.polyfrost.oneconfig.api.notifications.v1.NotificationsManager
import org.polyfrost.polyplus.client.PolyPlusClient
import org.polyfrost.polyplus.client.network.http.responses.Party
import org.polyfrost.polyplus.client.party.PartyRaveTransport
import org.polyfrost.polyplus.client.party.PartyRepository
import org.polyfrost.polyplus.client.social.PlayerNamesRepository
import org.polyfrost.polyplus.client.utils.ClientPlatform
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

data class RavePartyMember(
    val uuid: String,
    val name: String?,
    val online: Boolean,
    val eosProductUserId: String?,
)

data class RavePartySnapshot(
    val partyId: String,
    val leaderUuid: String,
    val selfUuid: String,
    val members: List<RavePartyMember>,
)

/**
 * Public party-scoped messaging, lifecycle, notification, and validated resource-pack transfer API
 * exposed by PolyPlus for external integrations such as Cue My Music Rave.
 */
object PartyRaveApi {
    private val partyListeners = CopyOnWriteArrayList<(RavePartySnapshot?) -> Unit>()
    private val leftListeners = CopyOnWriteArrayList<(String) -> Unit>()
    @Volatile private var initialized = false

    private fun ensureListeners() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            PartyRepository.party.onEach { party ->
                val snap = party?.toSnapshot()
                if (party != null) {
                    PlayerNamesRepository.resolve(party.members.map { it.player })
                }
                for (listener in partyListeners) listener(snap)
            }.launchIn(PolyPlusClient.SCOPE)

            PartyRepository.left.onEach { reason ->
                val name = reason.name
                for (listener in leftListeners) listener(name)
            }.launchIn(PolyPlusClient.SCOPE)
        }
    }

    fun currentParty(): RavePartySnapshot? = PartyRepository.party.value?.toSnapshot()

    fun isTransportReady(): Boolean = PartyRaveTransport.isReady()

    fun addPartyListener(listener: (RavePartySnapshot?) -> Unit): AutoCloseable {
        ensureListeners()
        partyListeners.add(listener)
        return AutoCloseable { partyListeners.remove(listener) }
    }

    fun addPartyLeftListener(listener: (String) -> Unit): AutoCloseable {
        ensureListeners()
        leftListeners.add(listener)
        return AutoCloseable { leftListeners.remove(listener) }
    }

    fun setMessageHandler(handler: ((senderUuid: String, payload: ByteArray) -> Unit)?) {
        PartyRaveTransport.setMessageHandler(handler)
    }

    fun sendToMember(targetUuid: String, payload: ByteArray): Boolean =
        PartyRaveTransport.sendToMember(targetUuid, payload)

    fun broadcast(payload: ByteArray): Int =
        PartyRaveTransport.broadcast(payload)

    fun registerSharedPack(sha256Hex: String, bytes: ByteArray) =
        PartyRaveTransport.registerSharedPack(sha256Hex, bytes)

    fun unregisterSharedPack(sha256Hex: String) =
        PartyRaveTransport.unregisterSharedPack(sha256Hex)

    fun clearSharedPacks() =
        PartyRaveTransport.clearSharedPacks()

    fun requestPack(
        ownerUuid: String,
        sha256Hex: String,
        destination: Path,
        onProgress: (receivedBytes: Long, totalBytes: Long) -> Unit,
        onComplete: (Result<Path>) -> Unit,
    ): AutoCloseable = PartyRaveTransport.requestPack(ownerUuid, sha256Hex, destination, onProgress, onComplete)

    fun sendNotification(
        message: String,
        durationMs: Float,
        primaryLabel: String? = null,
        onPrimary: (() -> Unit)? = null,
        dismissLabel: String? = null,
        onDismiss: (() -> Unit)? = null,
    ): Any? {
        val builder = Notifications.builder("PolyPlus", message).duration(durationMs)
        if (primaryLabel != null && onPrimary != null) {
            builder.action(NotificationAction(primaryLabel, primary = true, onClick = { ClientPlatform.runOnMain(onPrimary) }))
        }
        if (dismissLabel != null) {
            builder.action(NotificationAction(dismissLabel, onClick = {
                if (onDismiss != null) ClientPlatform.runOnMain(onDismiss)
            }))
        }
        return builder.send()
    }

    fun retireNotification(handle: Any?) {
        val notification = handle as? Notification ?: return
        NotificationsManager.remove(notification)
    }

    private fun Party.toSnapshot(): RavePartySnapshot {
        val self = PartyRepository.localId()
        val names = PlayerNamesRepository.names.value
        return RavePartySnapshot(
            partyId = id,
            leaderUuid = leader,
            selfUuid = self,
            members = members.map { m ->
                RavePartyMember(
                    uuid = m.player,
                    name = names[m.player],
                    online = m.online,
                    eosProductUserId = m.eosProductUserId,
                )
            },
        )
    }
}
