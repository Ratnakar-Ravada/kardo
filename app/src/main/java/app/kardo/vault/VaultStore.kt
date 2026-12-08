package app.kardo.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class VaultStore internal constructor(vaultFile: File, private val wrappingKeys: VaultWrappingKeys) {
    constructor(context: Context) : this(
        File(context.applicationContext.noBackupFilesDir, "vault.kardo"),
        AndroidWrappingKeys,
    )

    private val file = AtomicFile(vaultFile)
    private var pendingCreate: Cipher? = null
    private var pendingUnlock: Cipher? = null
    private var pendingRestore: RestoreRequest? = null

    fun exists(): Boolean = synchronized(fileLock) { file.baseFile.exists() }

    fun prepareCreate(): Cipher = synchronized(fileLock) {
        check(!file.baseFile.exists()) { "A vault already exists." }
        wrappingKeys.encrypt().also { pendingCreate = it }
    }

    fun create(cipher: Cipher): VaultSession = synchronized(fileLock) {
        check(!file.baseFile.exists()) { "A vault already exists." }
        check(cipher === pendingCreate) { "Vault setup was not requested." }
        pendingCreate = null
        createFromData(cipher, VaultData())
    }

    fun prepareUnlock(): Cipher = synchronized(fileLock) {
        wrappingKeys.decrypt(readEnvelope().wrapNonce).also { pendingUnlock = it }
    }

    fun unlock(cipher: Cipher): VaultSession = synchronized(fileLock) {
        check(cipher === pendingUnlock) { "Vault unlock was not requested." }
        pendingUnlock = null
        val envelope = readEnvelope()
        cipher.updateAAD(WRAP_AAD)
        val key = cipher.doFinal(envelope.wrappedKey)
        try {
            check(key.size == KEY_BYTES)
            val data = decodePayload(envelope.payload, key, LOCAL_HEADER)
            VaultSession(this, data, key, envelope.wrapNonce, envelope.wrappedKey, envelope.digest, generation)
        } catch (error: Exception) {
            key.fill(0)
            throw error
        }
    }

    fun export(session: VaultSession, recoveryKey: String): ByteArray = synchronized(fileLock) {
        val data = activeData(session)
        val key = parseRecoveryKey(recoveryKey)
        try {
            BACKUP_HEADER + encodePayload(data, key, BACKUP_HEADER)
        } finally {
            key.fill(0)
        }
    }

    fun prepareRestore(bytes: ByteArray, recoveryKey: String): Cipher = synchronized(fileLock) {
        pendingRestore = null
        val data = readBackup(bytes, recoveryKey)
        val cipher = wrappingKeys.encrypt()
        pendingCreate = null
        pendingUnlock = null
        pendingRestore = RestoreRequest(cipher, data, generation)
        cipher
    }

    fun restorePrepared(cipher: Cipher): VaultSession = synchronized(fileLock) {
        val request = checkNotNull(pendingRestore) { "Vault restore was not requested." }
        check(cipher === request.cipher) { "Vault restore was not requested." }
        pendingRestore = null
        check(request.generation == generation) { "The vault changed. Start the restore again." }
        createFromData(cipher, request.data)
    }

    fun cancelPreparedRestore(cipher: Cipher? = null) = synchronized(fileLock) {
        if (cipher == null || cipher === pendingRestore?.cipher) pendingRestore = null
    }

    internal fun sessionData(session: VaultSession): VaultData = synchronized(fileLock) {
        activeData(session)
    }

    internal fun save(session: VaultSession, data: VaultData) = synchronized(fileLock) {
        activeData(session)
        if (!MessageDigest.isEqual(readEnvelope().digest, session.digest)) {
            throw IllegalStateException("The vault changed. Unlock it again before saving.")
        }
        val updated = VaultDataCodec.snapshot(data)
        val payload = encodePayload(updated, session.key, LOCAL_HEADER)
        session.digest = persist(session.wrapNonce, session.wrappedKey, payload)
        session.generation = generation
        session.contents = updated
    }

    internal fun close(session: VaultSession) = synchronized(fileLock) {
        require(session.store === this)
        session.contents = null
        session.key.fill(0)
    }

    private fun activeData(session: VaultSession): VaultData {
        require(session.store === this) { "This session belongs to a different vault." }
        check(session.generation == generation) { "The vault changed. Unlock it again." }
        return checkNotNull(session.contents) { "Vault is locked." }
    }

    private fun createFromData(cipher: Cipher, data: VaultData): VaultSession {
        val key = randomBytes(KEY_BYTES)
        try {
            val wrapNonce = cipher.iv
            check(wrapNonce.size == NONCE_BYTES)
            cipher.updateAAD(WRAP_AAD)
            val wrappedKey = cipher.doFinal(key)
            check(wrappedKey.size == WRAPPED_KEY_BYTES)
            val digest = persist(wrapNonce, wrappedKey, encodePayload(data, key, LOCAL_HEADER))
            return VaultSession(this, data, key, wrapNonce, wrappedKey, digest, generation)
        } catch (error: Exception) {
            key.fill(0)
            throw error
        }
    }

    private fun persist(wrapNonce: ByteArray, wrappedKey: ByteArray, payload: ByteArray): ByteArray {
        val bytes = LOCAL_HEADER + wrapNonce + wrappedKey + payload
        val digest = digest(bytes)
        val output = file.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        file.finishWrite(output)
        // AtomicFile may log a failed replacement, so verify it before changing in-memory state.
        if (!MessageDigest.isEqual(digest, readEnvelope().digest)) {
            throw IOException("Unable to commit vault changes.")
        }
        generation++
        return digest
    }

    private fun readEnvelope(): Envelope {
        val bytes = file.openRead().use { input ->
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(8_192)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                if (result.size() + read > MAX_LOCAL_BYTES) throw IOException("Vault file is too large.")
                result.write(buffer, 0, read)
            }
            result.toByteArray()
        }
        val wrappedKeyStart = LOCAL_HEADER.size + NONCE_BYTES
        val payloadStart = wrappedKeyStart + WRAPPED_KEY_BYTES
        require(bytes.size in (payloadStart + MIN_PAYLOAD_BYTES)..MAX_LOCAL_BYTES &&
            bytes.copyOfRange(0, LOCAL_HEADER.size).contentEquals(LOCAL_HEADER)) {
            "Invalid vault file."
        }
        return Envelope(
            bytes.copyOfRange(LOCAL_HEADER.size, wrappedKeyStart),
            bytes.copyOfRange(wrappedKeyStart, payloadStart),
            bytes.copyOfRange(payloadStart, bytes.size),
            digest(bytes),
        )
    }

    private object AndroidWrappingKeys : VaultWrappingKeys {
        override fun encrypt(): Cipher {
            val keystore = keyStore()
            val key = wrappingKey(keystore) ?: generateWrappingKey()
            return try {
                startWrap(key)
            } catch (_: KeyPermanentlyInvalidatedException) {
                // The old key is already unusable. An authenticated backup can replace its vault.
                keystore.deleteEntry(WRAPPING_KEY_ALIAS)
                startWrap(generateWrappingKey())
            }
        }

        override fun decrypt(nonce: ByteArray): Cipher {
            val key = wrappingKey(keyStore()) ?: throw KeyPermanentlyInvalidatedException()
            return Cipher.getInstance(CIPHER).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
            }
        }

        private fun startWrap(key: SecretKey): Cipher = Cipher.getInstance(CIPHER).apply {
            init(Cipher.ENCRYPT_MODE, key)
        }

        private fun generateWrappingKey(): SecretKey =
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
                val spec = KeyGenParameterSpec.Builder(
                    WRAPPING_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_BYTES * 8)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(
                        0,
                        KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                    )
                    .build()
                init(spec)
                generateKey()
            }

        private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

        private fun wrappingKey(keystore: KeyStore): SecretKey? =
            keystore.getKey(WRAPPING_KEY_ALIAS, null) as? SecretKey
    }

    private data class Envelope(
        val wrapNonce: ByteArray,
        val wrappedKey: ByteArray,
        val payload: ByteArray,
        val digest: ByteArray,
    )

    private data class RestoreRequest(val cipher: Cipher, val data: VaultData, val generation: Long)

    companion object {
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val WRAPPING_KEY_ALIAS = "app.kardo.vault.wrap.v1"
        private const val RECOVERY_PREFIX = "KARDO1-"
        private const val KEY_BYTES = 32
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val TAG_BYTES = TAG_BITS / 8
        private const val WRAPPED_KEY_BYTES = KEY_BYTES + TAG_BYTES
        private const val MIN_PAYLOAD_BYTES = NONCE_BYTES + TAG_BYTES + 1
        private val LOCAL_HEADER = "KARDOV1".toByteArray(Charsets.US_ASCII)
        private val BACKUP_HEADER = "KARDOB1".toByteArray(Charsets.US_ASCII)
        private val WRAP_AAD = "KARDO-WRAP-1".toByteArray(Charsets.US_ASCII)
        private val fileLock = Any()
        private var generation = 0L
        private val secureRandom = SecureRandom()
        private val recoveryPattern = Regex("KARDO1-[A-Za-z0-9_-]{43}")

        const val MAX_BACKUP_BYTES = 7 + NONCE_BYTES + TAG_BYTES + VaultDataCodec.MAX_PAYLOAD_BYTES
        private const val MAX_LOCAL_BYTES = MAX_BACKUP_BYTES + NONCE_BYTES + WRAPPED_KEY_BYTES

        fun generateRecoveryKey(): String {
            val key = randomBytes(KEY_BYTES)
            return try {
                RECOVERY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(key)
            } finally {
                key.fill(0)
            }
        }

        private fun readBackup(bytes: ByteArray, recoveryKey: String): VaultData {
            require(bytes.size in (BACKUP_HEADER.size + MIN_PAYLOAD_BYTES)..MAX_BACKUP_BYTES &&
                bytes.copyOfRange(0, BACKUP_HEADER.size).contentEquals(BACKUP_HEADER)) {
                "Invalid or unsupported Kardo backup."
            }
            val key = parseRecoveryKey(recoveryKey)
            return try {
                decodePayload(bytes.copyOfRange(BACKUP_HEADER.size, bytes.size), key, BACKUP_HEADER)
            } finally {
                key.fill(0)
            }
        }

        private fun parseRecoveryKey(value: String): ByteArray {
            val text = value.trim()
            require(recoveryPattern.matches(text)) { "Invalid Kardo recovery key." }
            val encoded = text.removePrefix(RECOVERY_PREFIX)
            val key = Base64.getUrlDecoder().decode(encoded)
            if (key.size != KEY_BYTES || Base64.getUrlEncoder().withoutPadding().encodeToString(key) != encoded) {
                key.fill(0)
                throw IllegalArgumentException("Invalid Kardo recovery key.")
            }
            return key
        }

        private fun encodePayload(data: VaultData, key: ByteArray, aad: ByteArray): ByteArray {
            val plaintext = VaultDataCodec.encode(data)
            try {
                require(plaintext.size <= VaultDataCodec.MAX_PAYLOAD_BYTES) {
                    "Vault contents exceed the size limit."
                }
                val nonce = randomBytes(NONCE_BYTES)
                val cipher = payloadCipher(Cipher.ENCRYPT_MODE, key, nonce, aad)
                return nonce + cipher.doFinal(plaintext)
            } finally {
                plaintext.fill(0)
            }
        }

        private fun decodePayload(payload: ByteArray, key: ByteArray, aad: ByteArray): VaultData {
            val nonce = payload.copyOfRange(0, NONCE_BYTES)
            val cipher = payloadCipher(Cipher.DECRYPT_MODE, key, nonce, aad)
            val plaintext = cipher.doFinal(payload, NONCE_BYTES, payload.size - NONCE_BYTES)
            return try {
                VaultDataCodec.decode(plaintext)
            } finally {
                plaintext.fill(0)
            }
        }

        private fun payloadCipher(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray): Cipher =
            Cipher.getInstance(CIPHER).apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
                updateAAD(aad)
            }

        private fun randomBytes(size: Int): ByteArray = ByteArray(size).apply(secureRandom::nextBytes)

        private fun digest(bytes: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(bytes)
    }
}

internal interface VaultWrappingKeys {
    fun encrypt(): Cipher
    fun decrypt(nonce: ByteArray): Cipher
}

class VaultSession internal constructor(
    internal val store: VaultStore,
    data: VaultData,
    internal val key: ByteArray,
    internal val wrapNonce: ByteArray,
    internal val wrappedKey: ByteArray,
    internal var digest: ByteArray,
    internal var generation: Long,
) : AutoCloseable {
    internal var contents: VaultData? = data

    val data: VaultData get() = store.sessionData(this)

    fun save(data: VaultData) = store.save(this, data)

    override fun close() = store.close(this)
}
