package org.polyfrost.polyplus.client.party

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.apache.logging.log4j.LogManager
import org.polyfrost.polyplus.client.PolyPlusClient
import org.polyfrost.polyplus.client.network.eos.EosP2PSocketId
import org.polyfrost.polyplus.client.network.eos.EosProductUserId
import org.polyfrost.polyplus.client.network.eos.EosSdkBridge
import org.polyfrost.polyplus.client.network.http.PartyApi
import org.polyfrost.polyplus.client.network.p2p.EosStatus
import org.polyfrost.polyplus.client.network.p2p.P2PSessionManager
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal object PartyRaveTransport {
    private val LOGGER = LogManager.getLogger("PolyPlus/PartyRave")

    val MSG_SOCKET = EosP2PSocketId("polyplus-party-rave")
    val PACK_SOCKET = EosP2PSocketId("polyplus-party-rave-packs")

    private const val VERSION: Byte = 1
    private const val MSG_HELLO: Byte = 0x01
    private const val MSG_DATA: Byte = 0x02

    private const val PACK_REQUEST: Byte = 0x10
    private const val PACK_HEAD: Byte = 0x11
    private const val PACK_DATA: Byte = 0x12
    private const val PACK_END: Byte = 0x13
    private const val PACK_MISS: Byte = 0x14

    private const val MAX_MSG_PAYLOAD = 60 * 1024
    private const val CHUNK_SIZE = 1100
    private const val QUEUE_CAP_BYTES = 96 * 1024
    private const val DRAIN_WAIT_MS = 20L
    private const val DRAIN_MAX_WAITS = 3000
    private const val PASS_MARGIN_MS = 60_000L
    private const val DOWNLOAD_TIMEOUT_MS = 120_000L

    private const val MSG_WINDOW_MS = 1000L
    private const val MSG_LIMIT_PER_WINDOW = 60
    private const val PACK_REQ_WINDOW_MS = 10_000L
    private const val PACK_REQ_LIMIT_PER_WINDOW = 10
    private const val MAX_PENDING_DOWNLOADS = 4

    @Volatile private var bridge: EosSdkBridge? = null
    @Volatile private var verifiedParty: String? = null
    @Volatile private var pass: String? = null
    @Volatile private var passParty: String? = null
    @Volatile private var passExpires = 0L

    private val verifiedPuids = ConcurrentHashMap.newKeySet<String>()
    private val helloSentAt = ConcurrentHashMap<String, Long>()
    private val msgWindows = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val packReqWindows = ConcurrentHashMap<String, ArrayDeque<Long>>()

    @Volatile private var messageHandler: ((senderUuid: String, payload: ByteArray) -> Unit)? = null

    private val sharedPacks = ConcurrentHashMap<String, ByteArray>()
    private val serving = ConcurrentHashMap<String, Job>()
    private val downloads = ConcurrentHashMap<String, ActiveDownload>()
    private val activeTransfers = AtomicInteger()

    private class ActiveDownload(
        val sha256Hex: String,
        val ownerPuid: EosProductUserId,
        val destination: Path,
        val tempFile: Path,
        val onProgress: (Long, Long) -> Unit,
        val onComplete: (Result<Path>) -> Unit,
    ) {
        @Volatile var cancelled = false
        @Volatile var totalSize = -1L
        @Volatile var receivedBytes = 0L
        @Volatile var lastActivityMs = System.currentTimeMillis()
        var out: java.io.OutputStream? = null
        var job: Job? = null
    }

    fun setMessageHandler(handler: ((senderUuid: String, payload: ByteArray) -> Unit)?) {
        messageHandler = handler
    }

    fun isReady(): Boolean =
        P2PSessionManager.status.value == EosStatus.Ready &&
            bridge != null &&
            PartyRepository.party.value != null

    fun tick() {
        val current = P2PSessionManager.activeBridge
        if (current !== bridge) {
            bridge = current
            verifiedPuids.clear()
            helloSentAt.clear()
            current?.addConnectionRequestHandler(MSG_SOCKET, ::onConnectionRequest)
            current?.addConnectionRequestHandler(PACK_SOCKET, ::onConnectionRequest)
        }
        val partyId = PartyRepository.party.value?.id
        if (partyId != verifiedParty) {
            verifiedParty = partyId
            verifiedPuids.clear()
            helloSentAt.clear()
            msgWindows.clear()
            packReqWindows.clear()
            pass = null
            passParty = null
            passExpires = 0L
            if (partyId == null) {
                reset()
            }
        }
        val now = System.currentTimeMillis()
        for ((key, dl) in downloads) {
            if (!dl.cancelled && now - dl.lastActivityMs > DOWNLOAD_TIMEOUT_MS) {
                failDownload(key, dl, IllegalStateException("Resource pack download timed out"))
            }
        }
    }

    fun reset() {
        verifiedPuids.clear()
        helloSentAt.clear()
        msgWindows.clear()
        packReqWindows.clear()
        sharedPacks.clear()
        serving.values.forEach { it.cancel() }
        serving.clear()
        for ((key, dl) in downloads) {
            failDownload(key, dl, CancellationException("Party session reset"))
        }
        downloads.clear()
    }

    private fun memberByPuid(puid: String): String? =
        PartyRepository.others().firstOrNull { it.eosProductUserId.equals(puid, ignoreCase = true) }?.player

    private fun puidForMember(uuid: String): EosProductUserId? {
        val raw = PartyRepository.others().firstOrNull { PartyRepository.samePlayer(it.player, uuid) }?.eosProductUserId
            ?: return null
        return EosProductUserId(raw)
    }

    private fun onConnectionRequest(remote: EosProductUserId) {
        val b = bridge ?: return
        if (memberByPuid(remote.raw) == null) {
            LOGGER.debug("Ignoring party rave connection from non-member {}", remote)
            return
        }
        b.acceptConnection(MSG_SOCKET, remote)
        b.acceptConnection(PACK_SOCKET, remote)
    }

    fun sendToMember(targetUuid: String, payload: ByteArray): Boolean {
        if (payload.size > MAX_MSG_PAYLOAD) return false
        val b = bridge ?: return false
        val party = PartyRepository.party.value ?: return false
        val remote = puidForMember(targetUuid) ?: return false

        b.acceptConnection(MSG_SOCKET, remote)
        maybeSendHello(b, party.id, remote)

        val buf = ByteBuffer.allocate(2 + payload.size)
        buf.put(VERSION).put(MSG_DATA).put(payload).flip()
        b.sendPacket(MSG_SOCKET, remote, buf, EosSdkBridge.PacketReliability.ReliableOrdered)
        return true
    }

    fun broadcast(payload: ByteArray): Int {
        if (payload.size > MAX_MSG_PAYLOAD) return 0
        var sent = 0
        for (member in PartyRepository.others()) {
            if (member.online && sendToMember(member.player, payload)) {
                sent++
            }
        }
        return sent
    }

    private fun maybeSendHello(b: EosSdkBridge, partyId: String, remote: EosProductUserId) {
        val now = System.currentTimeMillis()
        val last = helloSentAt[remote.raw] ?: 0L
        if (now - last < 15_000L) return
        helloSentAt[remote.raw] = now
        PolyPlusClient.SCOPE.launch {
            val token = ownPass(partyId) ?: return@launch
            val tokenBytes = token.toByteArray(Charsets.UTF_8)
            val buf = ByteBuffer.allocate(4 + tokenBytes.size)
            buf.put(VERSION).put(MSG_HELLO).putShort(tokenBytes.size.toShort()).put(tokenBytes).flip()
            b.sendPacket(MSG_SOCKET, remote, buf, EosSdkBridge.PacketReliability.ReliableOrdered)
        }
    }

    fun registerSharedPack(sha256Hex: String, bytes: ByteArray) {
        val key = sha256Hex.lowercase()
        require(bytes.size <= PackArchiveValidator.MAX_ARCHIVE_BYTES) {
            "Pack exceeds maximum size (${PackArchiveValidator.MAX_ARCHIVE_BYTES} bytes)"
        }
        sharedPacks[key] = bytes
    }

    fun unregisterSharedPack(sha256Hex: String) {
        sharedPacks.remove(sha256Hex.lowercase())
    }

    fun clearSharedPacks() {
        sharedPacks.clear()
        serving.values.forEach { it.cancel() }
        serving.clear()
    }

    fun requestPack(
        ownerUuid: String,
        sha256Hex: String,
        destination: Path,
        onProgress: (Long, Long) -> Unit,
        onComplete: (Result<Path>) -> Unit,
    ): AutoCloseable {
        val key = sha256Hex.lowercase()
        if (!isValidSha256(key)) {
            onComplete(Result.failure(IllegalArgumentException("Invalid SHA-256 hash")))
            return AutoCloseable {}
        }
        if (downloads.size >= MAX_PENDING_DOWNLOADS) {
            onComplete(Result.failure(IllegalStateException("Too many concurrent pack downloads")))
            return AutoCloseable {}
        }
        val b = bridge
        val party = PartyRepository.party.value
        val ownerPuid = puidForMember(ownerUuid)
        if (b == null || party == null || ownerPuid == null) {
            onComplete(Result.failure(IllegalStateException("Party transport is unavailable")))
            return AutoCloseable {}
        }

        val parent = destination.parent
        if (parent != null) Files.createDirectories(parent)
        val tempFile = Files.createTempFile(parent, "rave-pack-", ".tmp")
        val dl = ActiveDownload(key, ownerPuid, destination, tempFile, onProgress, onComplete)
        val existing = downloads.putIfAbsent(key, dl)
        if (existing != null) {
            Files.deleteIfExists(tempFile)
            onComplete(Result.failure(IllegalStateException("Download already in progress for $key")))
            return AutoCloseable {}
        }

        dl.job = PolyPlusClient.SCOPE.launch(Dispatchers.IO) {
            try {
                b.acceptConnection(PACK_SOCKET, ownerPuid)
                maybeSendHello(b, party.id, ownerPuid)
                val hashBytes = key.toByteArray(Charsets.US_ASCII)
                val req = ByteBuffer.allocate(3 + hashBytes.size)
                req.put(VERSION).put(PACK_REQUEST).put(hashBytes.size.toByte()).put(hashBytes).flip()
                b.sendPacket(PACK_SOCKET, ownerPuid, req, EosSdkBridge.PacketReliability.ReliableOrdered)
            } catch (t: Throwable) {
                failDownload(key, dl, t)
            }
        }

        return AutoCloseable {
            dl.cancelled = true
            dl.job?.cancel()
            failDownload(key, dl, CancellationException("Download cancelled"))
        }
    }

    fun handlePacket(received: EosSdkBridge.Received): Boolean {
        if (received.socket != MSG_SOCKET && received.socket != PACK_SOCKET) return false
        val buf = received.data
        if (buf.remaining() < 2) return true
        val version = buf.get()
        if (version != VERSION) return true
        val type = buf.get()
        val senderUuid = memberByPuid(received.remote.raw) ?: return true

        if (received.socket == MSG_SOCKET) {
            when (type) {
                MSG_HELLO -> handleHello(received.remote, buf)
                MSG_DATA -> {
                    if (!allowRate(msgWindows, senderUuid, MSG_WINDOW_MS, MSG_LIMIT_PER_WINDOW)) return true
                    val len = buf.remaining()
                    if (len in 1..MAX_MSG_PAYLOAD) {
                        val payload = ByteArray(len)
                        buf.get(payload)
                        messageHandler?.invoke(senderUuid, payload)
                    }
                }
            }
            return true
        }

        when (type) {
            PACK_REQUEST -> {
                if (!allowRate(packReqWindows, senderUuid, PACK_REQ_WINDOW_MS, PACK_REQ_LIMIT_PER_WINDOW)) return true
                handlePackRequest(received.remote, buf)
            }
            PACK_HEAD -> handlePackHead(received.remote, buf)
            PACK_DATA -> handlePackData(received.remote, buf)
            PACK_END -> handlePackEnd(received.remote, buf)
            PACK_MISS -> handlePackMiss(received.remote, buf)
        }
        return true
    }

    private fun handleHello(remote: EosProductUserId, buf: ByteBuffer) {
        if (buf.remaining() < 2) return
        val len = buf.short.toInt() and 0xFFFF
        if (buf.remaining() < len) return
        val tokenBytes = ByteArray(len)
        buf.get(tokenBytes)
        val token = String(tokenBytes, Charsets.UTF_8)
        val partyId = PartyRepository.party.value?.id ?: return
        PolyPlusClient.SCOPE.launch {
            if (VoicePassVerifier.verify(token, partyId, remote.raw)) {
                verifiedPuids.add(remote.raw)
            }
        }
    }

    private fun handlePackRequest(remote: EosProductUserId, buf: ByteBuffer) {
        val b = bridge ?: return
        if (buf.remaining() < 1) return
        val len = buf.get().toInt() and 0xFF
        if (buf.remaining() < len) return
        val hashBytes = ByteArray(len)
        buf.get(hashBytes)
        val sha256Hex = String(hashBytes, Charsets.US_ASCII).lowercase()
        if (!isValidSha256(sha256Hex)) return

        val bytes = sharedPacks[sha256Hex]
        if (bytes == null) {
            sendPackStatus(b, remote, PACK_MISS, sha256Hex)
            return
        }

        val jobKey = "${remote.raw}:$sha256Hex"
        serving.remove(jobKey)?.cancel()
        serving[jobKey] = PolyPlusClient.SCOPE.launch(Dispatchers.IO) {
            activeTransfers.incrementAndGet()
            try {
                val headHash = sha256Hex.toByteArray(Charsets.US_ASCII)
                val head = ByteBuffer.allocate(3 + headHash.size + 8)
                head.put(VERSION).put(PACK_HEAD).put(headHash.size.toByte()).put(headHash).putLong(bytes.size.toLong()).flip()
                b.sendPacket(PACK_SOCKET, remote, head, EosSdkBridge.PacketReliability.ReliableOrdered)

                var offset = 0
                while (offset < bytes.size) {
                    if (!awaitDrain(b)) return@launch
                    val count = minOf(CHUNK_SIZE, bytes.size - offset)
                    val pkt = ByteBuffer.allocate(3 + headHash.size + count)
                    pkt.put(VERSION).put(PACK_DATA).put(headHash.size.toByte()).put(headHash).put(bytes, offset, count).flip()
                    b.sendPacket(PACK_SOCKET, remote, pkt, EosSdkBridge.PacketReliability.ReliableOrdered)
                    offset += count
                }
                sendPackStatus(b, remote, PACK_END, sha256Hex)
            } finally {
                activeTransfers.decrementAndGet()
                serving.remove(jobKey)
            }
        }
    }

    private fun sendPackStatus(b: EosSdkBridge, remote: EosProductUserId, type: Byte, sha256Hex: String) {
        val hashBytes = sha256Hex.toByteArray(Charsets.US_ASCII)
        val pkt = ByteBuffer.allocate(3 + hashBytes.size)
        pkt.put(VERSION).put(type).put(hashBytes.size.toByte()).put(hashBytes).flip()
        b.sendPacket(PACK_SOCKET, remote, pkt, EosSdkBridge.PacketReliability.ReliableOrdered)
    }

    private fun readSha(buf: ByteBuffer): String? {
        if (buf.remaining() < 1) return null
        val len = buf.get().toInt() and 0xFF
        if (buf.remaining() < len) return null
        val bytes = ByteArray(len)
        buf.get(bytes)
        return String(bytes, Charsets.US_ASCII).lowercase()
    }

    private fun handlePackHead(remote: EosProductUserId, buf: ByteBuffer) {
        val sha = readSha(buf) ?: return
        if (buf.remaining() < 8) return
        val dl = downloads[sha] ?: return
        if (dl.ownerPuid != remote || dl.cancelled) return
        val total = buf.long
        if (total <= 0L || total > PackArchiveValidator.MAX_ARCHIVE_BYTES) {
            failDownload(sha, dl, IllegalArgumentException("Pack size $total exceeds allowed cap"))
            return
        }
        dl.totalSize = total
        dl.lastActivityMs = System.currentTimeMillis()
        dl.out = Files.newOutputStream(dl.tempFile).buffered()
        dl.onProgress(0L, total)
    }

    private fun handlePackData(remote: EosProductUserId, buf: ByteBuffer) {
        val sha = readSha(buf) ?: return
        val dl = downloads[sha] ?: return
        if (dl.ownerPuid != remote || dl.cancelled) return
        val out = dl.out ?: return
        val chunkLen = buf.remaining()
        if (dl.receivedBytes + chunkLen > PackArchiveValidator.MAX_ARCHIVE_BYTES ||
            (dl.totalSize > 0 && dl.receivedBytes + chunkLen > dl.totalSize)
        ) {
            failDownload(sha, dl, IllegalStateException("Pack transfer exceeded advertised size"))
            return
        }
        val chunk = ByteArray(chunkLen)
        buf.get(chunk)
        out.write(chunk)
        dl.receivedBytes += chunkLen
        dl.lastActivityMs = System.currentTimeMillis()
        dl.onProgress(dl.receivedBytes, dl.totalSize)
    }

    private fun handlePackEnd(remote: EosProductUserId, buf: ByteBuffer) {
        val sha = readSha(buf) ?: return
        val dl = downloads.remove(sha) ?: return
        if (dl.ownerPuid != remote || dl.cancelled) return
        PolyPlusClient.SCOPE.launch(Dispatchers.IO) {
            try {
                dl.out?.close()
                dl.out = null
                val validation = PackArchiveValidator.validate(dl.tempFile, expectedSha256Hex = sha)
                validation.fold(
                    onSuccess = {
                        try {
                            Files.move(dl.tempFile, dl.destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                        } catch (_: Throwable) {
                            Files.move(dl.tempFile, dl.destination, StandardCopyOption.REPLACE_EXISTING)
                        }
                        dl.onComplete(Result.success(dl.destination))
                    },
                    onFailure = { err ->
                        Files.deleteIfExists(dl.tempFile)
                        dl.onComplete(Result.failure(err))
                    },
                )
            } catch (t: Throwable) {
                Files.deleteIfExists(dl.tempFile)
                dl.onComplete(Result.failure(t))
            }
        }
    }

    private fun handlePackMiss(remote: EosProductUserId, buf: ByteBuffer) {
        val sha = readSha(buf) ?: return
        val dl = downloads[sha] ?: return
        if (dl.ownerPuid != remote) return
        failDownload(sha, dl, IllegalStateException("Owner no longer shares pack $sha"))
    }

    private fun failDownload(key: String, dl: ActiveDownload, error: Throwable) {
        downloads.remove(key, dl)
        runCatching { dl.out?.close() }
        dl.out = null
        runCatching { Files.deleteIfExists(dl.tempFile) }
        dl.onComplete(Result.failure(error))
    }

    private suspend fun awaitDrain(b: EosSdkBridge): Boolean {
        var waits = 0
        while (b.outboundQueueBytes() >= QUEUE_CAP_BYTES) {
            if (waits++ >= DRAIN_MAX_WAITS) return false
            delay(DRAIN_WAIT_MS)
        }
        return true
    }

    private fun allowRate(
        windows: ConcurrentHashMap<String, ArrayDeque<Long>>,
        key: String,
        windowMs: Long,
        limit: Int,
    ): Boolean {
        val now = System.currentTimeMillis()
        val deque = windows.computeIfAbsent(key) { ArrayDeque() }
        synchronized(deque) {
            while (deque.isNotEmpty() && now - deque.first() > windowMs) {
                deque.removeFirst()
            }
            if (deque.size >= limit) return false
            deque.addLast(now)
            return true
        }
    }

    private fun isValidSha256(hex: String): Boolean =
        hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }

    private suspend fun ownPass(partyId: String): String? {
        val now = System.currentTimeMillis()
        val current = pass
        if (current != null && passParty == partyId && passExpires - now > PASS_MARGIN_MS) {
            return current
        }
        val fresh = PartyApi.voicePass().getOrNull() ?: return null
        if (PartyRepository.party.value?.id != partyId) return null
        pass = fresh.pass
        passParty = partyId
        passExpires = VoicePassVerifier.expiresAt(fresh.pass) ?: (now + PASS_MARGIN_MS * 2)
        return fresh.pass
    }
}
