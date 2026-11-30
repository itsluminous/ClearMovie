package com.itsluminous.clearmovie.data.voice

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Seals small secrets with a key the app cannot read out (cm-voice-gemini). */
interface SecretCipher {
    /** [plain] sealed: the IV and the ciphertext with its tag. */
    fun seal(plain: ByteArray): ByteArray

    /** What [sealed] holds, or null when it cannot be opened (the key is gone, or the bytes were changed). */
    fun open(sealed: ByteArray): ByteArray?

    /** Deletes the key itself, so nothing sealed with it can be opened again. */
    fun forget()
}

/**
 * [SecretCipher] with an AES-256-GCM key in the Android Keystore under [alias]: made on the phone
 * the first time, never leaves the Keystore (on most phones, its secure hardware), and is never in
 * a backup or a device transfer, so a copied file is of no use elsewhere. A fresh random IV seals
 * each time.
 */
class KeystoreCipher(
    private val alias: String,
) : SecretCipher {
    private fun store(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        (store().getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec
                .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val iv = cipher.iv
        val body = cipher.doFinal(plain)
        return byteArrayOf(VERSION, iv.size.toByte()) + iv + body
    }

    override fun open(sealed: ByteArray): ByteArray? =
        try {
            if (sealed.size < 2 || sealed[0] != VERSION) return null
            val ivSize = sealed[1].toInt()
            if (ivSize !in 12..16 || sealed.size <= 2 + ivSize) return null
            val key = key(create = false) ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 2, ivSize))
            cipher.doFinal(sealed, 2 + ivSize, sealed.size - 2 - ivSize)
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            // The Keystore's own ProviderException and the like: the key cannot be used here now.
            null
        }

    override fun forget() {
        runCatching { store().deleteEntry(alias) }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val VERSION: Byte = 1
    }
}

/**
 * The user's own Gemini API key (cm-voice-gemini), kept in [file] sealed by [cipher]: never in
 * plain text on the phone, never logged, and shown back only by its last four characters. [file]
 * is in the app's no-backup folder, and the manifest's backup and transfer rules leave out every
 * file anyway. Removing it deletes the file and the Keystore key that sealed it.
 */
class GeminiKeyStore(
    private val file: File,
    private val cipher: SecretCipher,
) {
    /** The key, or null when none is saved or it cannot be opened (then it is treated as not there). */
    @Synchronized
    fun get(): String? {
        val sealed =
            runCatching { if (file.isFile && file.length() in 1..MAX_FILE_BYTES) file.readBytes() else null }.getOrNull() ?: return null
        val plain = cipher.open(sealed) ?: return null
        return try {
            String(plain, Charsets.UTF_8).takeIf(GeminiSpeech::validKey)
        } finally {
            plain.fill(0)
        }
    }

    /** Saves [key] in place of any saved before; false (nothing saved) when it cannot be a key, or cannot be written. */
    @Synchronized
    fun save(key: String): Boolean {
        if (!GeminiSpeech.validKey(key)) return false
        val plain = key.toByteArray(Charsets.UTF_8)
        return try {
            val sealed = cipher.seal(plain)
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            // On the disk before it takes the old file's place, so a power cut never leaves an empty key.
            FileOutputStream(part).use { out ->
                out.write(sealed)
                out.fd.sync()
            }
            if (!part.renameTo(file)) {
                part.delete()
                false
            } else {
                true
            }
        } catch (e: GeneralSecurityException) {
            false
        } catch (e: IOException) {
            false
        } catch (e: RuntimeException) {
            false
        } finally {
            plain.fill(0)
        }
    }

    /** Removes the key: its file, and the Keystore key that sealed it. */
    @Synchronized
    fun remove() {
        file.delete()
        File(file.path + ".part").delete()
        cipher.forget()
    }

    private companion object {
        const val MAX_FILE_BYTES = 4096L
    }
}
