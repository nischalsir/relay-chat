package com.talkora.core.data.e2e

import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.groups.state.SenderKeyRecord
import org.signal.libsignal.protocol.state.IdentityKeyStore
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SessionRecord
import org.signal.libsignal.protocol.state.SignalProtocolStore
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.util.UUID

/**
 * libsignal's view of this phone's keys and sessions, kept in the app's database and sealed with Android Keystore.
 * Used only under [E2e]'s lock and off the main thread.
 */
internal class SignalStore(private val dao: E2eDao, private val local: E2eLocalRow) : SignalProtocolStore {
    private val identity = IdentityKeyPair(Sealer.open(local.identity))

    override fun getIdentityKeyPair(): IdentityKeyPair = identity

    override fun getLocalRegistrationId(): Int = local.registrationId

    /** Trust on first use. A changed key is remembered, so the chat can say so; it does not stop the message. */
    override fun saveIdentity(address: SignalProtocolAddress, identityKey: IdentityKey): IdentityKeyStore.IdentityChange {
        val known = dao.identity(address.name, address.deviceId)
        val key = identityKey.serialize()
        if (known != null && known.key.contentEquals(key)) return IdentityKeyStore.IdentityChange.NEW_OR_UNCHANGED
        dao.putIdentity(E2eIdentityRow(address.name, address.deviceId, key, changed = known != null))
        return if (known == null) IdentityKeyStore.IdentityChange.NEW_OR_UNCHANGED else IdentityKeyStore.IdentityChange.REPLACED_EXISTING
    }

    override fun isTrustedIdentity(address: SignalProtocolAddress, identityKey: IdentityKey, direction: IdentityKeyStore.Direction) = true

    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? =
        dao.identity(address.name, address.deviceId)?.let { IdentityKey(it.key) }

    // One-time pre-keys
    override fun loadPreKey(preKeyId: Int): PreKeyRecord =
        dao.record(PRE, preKeyId)?.let { PreKeyRecord(Sealer.open(it.record)) } ?: throw InvalidKeyIdException("no pre-key $preKeyId")

    override fun storePreKey(preKeyId: Int, record: PreKeyRecord) = dao.putRecord(E2eRecordRow(PRE, preKeyId, Sealer.seal(record.serialize())))

    override fun containsPreKey(preKeyId: Int) = dao.record(PRE, preKeyId) != null

    override fun removePreKey(preKeyId: Int) = dao.removeRecord(PRE, preKeyId)

    // Signed pre-keys
    override fun loadSignedPreKey(signedPreKeyId: Int): SignedPreKeyRecord =
        dao.record(SIGNED, signedPreKeyId)?.let { SignedPreKeyRecord(Sealer.open(it.record)) }
            ?: throw InvalidKeyIdException("no signed pre-key $signedPreKeyId")

    override fun loadSignedPreKeys(): List<SignedPreKeyRecord> = dao.records(SIGNED).map { SignedPreKeyRecord(Sealer.open(it.record)) }

    override fun storeSignedPreKey(signedPreKeyId: Int, record: SignedPreKeyRecord) =
        dao.putRecord(E2eRecordRow(SIGNED, signedPreKeyId, Sealer.seal(record.serialize())))

    override fun containsSignedPreKey(signedPreKeyId: Int) = dao.record(SIGNED, signedPreKeyId) != null

    override fun removeSignedPreKey(signedPreKeyId: Int) = dao.removeRecord(SIGNED, signedPreKeyId)

    // Kyber pre-keys: one-time ones are used once; last-resort ones stay.
    override fun loadKyberPreKey(kyberPreKeyId: Int): KyberPreKeyRecord =
        (dao.record(KYBER, kyberPreKeyId) ?: dao.record(KYBER_LAST, kyberPreKeyId))?.let { KyberPreKeyRecord(Sealer.open(it.record)) }
            ?: throw InvalidKeyIdException("no Kyber pre-key $kyberPreKeyId")

    override fun loadKyberPreKeys(): List<KyberPreKeyRecord> =
        (dao.records(KYBER) + dao.records(KYBER_LAST)).map { KyberPreKeyRecord(Sealer.open(it.record)) }

    override fun storeKyberPreKey(kyberPreKeyId: Int, record: KyberPreKeyRecord) =
        dao.putRecord(E2eRecordRow(KYBER, kyberPreKeyId, Sealer.seal(record.serialize())))

    override fun containsKyberPreKey(kyberPreKeyId: Int) = dao.record(KYBER, kyberPreKeyId) != null || dao.record(KYBER_LAST, kyberPreKeyId) != null

    override fun markKyberPreKeyUsed(kyberPreKeyId: Int, signedPreKeyId: Int, baseKey: ECPublicKey) {
        dao.removeRecord(KYBER, kyberPreKeyId)
    }

    // Sessions
    override fun loadSession(address: SignalProtocolAddress): SessionRecord =
        dao.session(address.name, address.deviceId)?.let { SessionRecord(Sealer.open(it.record)) } ?: SessionRecord()

    override fun loadExistingSessions(addresses: List<SignalProtocolAddress>): List<SessionRecord> = addresses.map { a ->
        dao.session(a.name, a.deviceId)?.let { SessionRecord(Sealer.open(it.record)) } ?: throw NoSessionException("no session with $a")
    }

    override fun getSubDeviceSessions(name: String): List<Int> = dao.sessionDevices(name).filter { it != 1 }

    override fun storeSession(address: SignalProtocolAddress, record: SessionRecord) =
        dao.putSession(E2eSessionRow(address.name, address.deviceId, Sealer.seal(record.serialize())))

    override fun containsSession(address: SignalProtocolAddress): Boolean =
        dao.session(address.name, address.deviceId)?.let { runCatching { SessionRecord(Sealer.open(it.record)).hasSenderChain() }.getOrDefault(false) } ?: false

    override fun deleteSession(address: SignalProtocolAddress) = dao.removeSession(address.name, address.deviceId)

    override fun deleteAllSessions(name: String) = dao.removeSessions(name)

    // Group sender keys: groups do not exist yet.
    private val senderKeys = HashMap<Pair<SignalProtocolAddress, UUID>, SenderKeyRecord>()

    override fun storeSenderKey(sender: SignalProtocolAddress, distributionId: UUID, record: SenderKeyRecord) {
        senderKeys[sender to distributionId] = record
    }

    override fun loadSenderKey(sender: SignalProtocolAddress, distributionId: UUID): SenderKeyRecord? = senderKeys[sender to distributionId]

    companion object {
        const val PRE = "pre"
        const val SIGNED = "signed"
        const val KYBER = "kyber"
        const val KYBER_LAST = "kyber_last"
    }
}
