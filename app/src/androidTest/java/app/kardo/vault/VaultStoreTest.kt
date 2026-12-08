package app.kardo.vault

import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

@RunWith(AndroidJUnit4::class)
class VaultStoreTest {
    @get:Rule
    val files = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    @Test
    fun reopenRetainsEncryptedFieldsAndClosedSessionRejectsAccess() {
        val file = files.root.resolve("vault.kardo")
        val keys = TestWrappingKeys()
        val store = VaultStore(file, keys)
        val card = card()
        val withoutExpiry = card().copy(expiry = "")
        val expected = VaultData(listOf(card, withoutExpiry), card.id)

        val session = store.create(store.prepareCreate())
        session.save(expected)
        session.close()

        assertThrows(IllegalStateException::class.java) { session.data }
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains(card.number))
        val reopened = VaultStore(file, keys)
        reopened.unlock(reopened.prepareUnlock()).use { assertEquals(expected, it.data) }
    }

    @Test
    fun wrongKeyAndMalformedBackupLeaveExistingVaultAndWrappingKeyUntouched() {
        val file = files.root.resolve("vault.kardo")
        val keys = TestWrappingKeys()
        val store = VaultStore(file, keys)
        store.create(store.prepareCreate()).use { session ->
            session.save(VaultData(listOf(card())))
            val key = VaultStore.generateRecoveryKey()
            val backup = store.export(session, key)
            val original = file.readBytes()
            val wrappingAttempts = keys.encryptCalls

            assertThrows(AEADBadTagException::class.java) {
                store.prepareRestore(backup, VaultStore.generateRecoveryKey())
            }
            assertThrows(IllegalArgumentException::class.java) {
                store.prepareRestore(backup.copyOf(10), key)
            }
            assertEquals(wrappingAttempts, keys.encryptCalls)
            assertArrayEquals(original, file.readBytes())
        }
    }

    @Test
    fun validBackupReplacesCorruptVaultOnlyAfterPreparedCommit() {
        val file = files.root.resolve("vault.kardo")
        val store = VaultStore(file, TestWrappingKeys())
        val expected = VaultData(listOf(card()))
        val recovery = VaultStore.generateRecoveryKey()
        val backup = store.create(store.prepareCreate()).use {
            it.save(expected)
            store.export(it, recovery)
        }

        val corrupt = file.readBytes()
        corrupt[corrupt.lastIndex] = (corrupt.last() + 1).toByte()
        file.writeBytes(corrupt)
        assertThrows(AEADBadTagException::class.java) { store.unlock(store.prepareUnlock()) }
        assertArrayEquals(corrupt, file.readBytes())

        val cancelledCipher = store.prepareRestore(backup, recovery)
        store.cancelPreparedRestore()
        assertThrows(IllegalStateException::class.java) { store.restorePrepared(cancelledCipher) }
        assertArrayEquals(corrupt, file.readBytes())

        val prepared = store.prepareRestore(backup, recovery)
        assertArrayEquals(corrupt, file.readBytes())
        store.restorePrepared(prepared).use { assertEquals(expected, it.data) }
        store.unlock(store.prepareUnlock()).use { assertEquals(expected, it.data) }
    }

    @Test
    fun interruptedWriteKeepsPreviousCommittedVault() {
        val file = files.root.resolve("vault.kardo")
        val store = VaultStore(file, TestWrappingKeys())
        val expected = VaultData(listOf(card()))
        store.create(store.prepareCreate()).use { it.save(expected) }

        val atomic = AtomicFile(file)
        atomic.startWrite().use { it.write(byteArrayOf(1, 2, 3)) }

        store.unlock(store.prepareUnlock()).use { assertEquals(expected, it.data) }
    }

    @Test
    fun staleSessionsAndRestoreRequestsCannotOverwriteNewerData() {
        val file = files.root.resolve("vault.kardo")
        val keys = TestWrappingKeys()
        val store = VaultStore(file, keys)
        val competingStore = VaultStore(file, keys)

        store.create(store.prepareCreate()).use { session ->
            val recovery = VaultStore.generateRecoveryKey()
            val backup = store.export(session, recovery)
            val prepared = store.prepareRestore(backup, recovery)
            val updated = VaultData(listOf(card()))
            competingStore.unlock(competingStore.prepareUnlock()).use { it.save(updated) }

            assertThrows(IllegalStateException::class.java) { session.data }
            assertThrows(IllegalStateException::class.java) { store.export(session, recovery) }
            assertThrows(IllegalStateException::class.java) { session.save(VaultData()) }
            assertThrows(IllegalStateException::class.java) { store.restorePrepared(prepared) }
            store.unlock(store.prepareUnlock()).use { assertEquals(updated, it.data) }
        }
    }

    @Test
    fun securityGridRemainsEncryptedAndSurvivesBackupOnAnotherVault() {
        val file = files.root.resolve("grid-vault.kardo")
        val store = VaultStore(file, TestWrappingKeys())
        val source = linkedMapOf("Z" to "0097", "B" to "83", "A" to "0005")
        val original = card().copy(securityGrid = source)
        val expected = mapOf("A" to "0005", "B" to "83", "Z" to "0097")
        val recovery = VaultStore.generateRecoveryKey()
        val backup = store.create(store.prepareCreate()).use { session ->
            session.save(VaultData(listOf(original), original.id))
            source["A"] = "9999"
            assertEquals(expected, session.data.cards.single().securityGrid)
            assertThrows(UnsupportedOperationException::class.java) {
                (session.data.cards.single().securityGrid as MutableMap<String, String>).clear()
            }
            store.export(session, recovery)
        }

        for (encrypted in listOf(file.readBytes(), backup)) {
            val encoded = encrypted.toString(Charsets.ISO_8859_1)
            assertFalse(encoded.contains("\"securityGrid\""))
            assertFalse(encoded.contains(original.number))
        }
        store.unlock(store.prepareUnlock()).use {
            assertEquals(expected, it.data.cards.single().securityGrid)
        }
        val restored = VaultStore(files.root.resolve("restored-grid.kardo"), TestWrappingKeys())
        restored.restorePrepared(restored.prepareRestore(backup, recovery)).use { session ->
            assertEquals(expected, session.data.cards.single().securityGrid)
            assertEquals(original.id, session.data.favoriteId)
        }
        restored.unlock(restored.prepareUnlock()).use {
            assertEquals(expected, it.data.cards.single().securityGrid)
        }
    }

    private fun card(): CardRecord = CardRecord(
        number = "4111111111111111",
        expiry = "09/29",
        holder = "SAMPLE HOLDER",
        owner = "Sample Owner",
        label = "Sample label",
        cvv = "031",
    )

    private class TestWrappingKeys : VaultWrappingKeys {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        var encryptCalls: Int = 0
            private set

        override fun encrypt(): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            encryptCalls++
            init(Cipher.ENCRYPT_MODE, key)
        }

        override fun decrypt(nonce: ByteArray): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        }
    }
}
