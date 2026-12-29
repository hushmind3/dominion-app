package com.dominion.mobile.data.remote.engine

import android.content.Context
import com.dominion.mobile.data.local.EncryptedRecordStore
import java.util.UUID

/** Storage abstraction so pairing/policy tests stay pure JVM without Android Keystore. */
interface EngineSessionStorage {
    fun load(): EngineSession?
    fun save(session: EngineSession)
    fun clear()
    fun deviceId(): String
}

/** Record stored for the phone's stable, non-hardware pairing identity. */
data class EngineDeviceIdentity(val deviceId: String = "")

/**
 * Encrypted engine session storage. Reuses the existing [EncryptedRecordStore]
 * (AndroidKeyStore AES-256-GCM, alias `dominion_engine_session.aes.v1`); no new
 * dependency is introduced and the token never touches plain SharedPreferences.
 */
class EngineConnectionStore(context: Context) : EngineSessionStorage {
    private val appContext = context.applicationContext
    private val sessionStore = EncryptedRecordStore(appContext, "dominion_engine_session", EngineSession::class.java)
    private val identityStore = EncryptedRecordStore(appContext, "dominion_engine_device", EngineDeviceIdentity::class.java)

    @Synchronized
    override fun load(): EngineSession? = runCatching { sessionStore.load()?.validated() }.getOrNull()

    @Synchronized
    override fun save(session: EngineSession) {
        sessionStore.save(session.validated())
    }

    @Synchronized
    override fun clear() {
        runCatching { sessionStore.clear() }
    }

    /** First call creates a random UUIDv4; never derived from hardware identifiers. */
    @Synchronized
    override fun deviceId(): String {
        val existing = runCatching { identityStore.load()?.deviceId }.getOrNull()
        if (existing != null && runCatching { UUID.fromString(existing).toString() == existing }.getOrDefault(false)) {
            return existing
        }
        val created = UUID.randomUUID().toString()
        identityStore.save(EngineDeviceIdentity(created))
        return created
    }
}
