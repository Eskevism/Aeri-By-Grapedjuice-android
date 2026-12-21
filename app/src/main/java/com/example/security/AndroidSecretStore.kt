package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import uniffi.ytm_core.SecretStore
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore (`AES/GCM/NoPadding`) secret store backing Rust `platform/vault.rs`.
 * Replaces desktop `keyring` and Windows DPAPI using atomic writes in `noBackupFilesDir`.
 */
class AndroidSecretStore(context: Context) : SecretStore {
  private val secretsDir: File = File(context.noBackupFilesDir, "aeri_secrets").apply { mkdirs() }
  private val lock = Any()

  override fun getSecret(key: String): String? = synchronized(lock) {
    val file = fileFor(key)
    if (!file.exists()) return null
    return runCatching {
      val raw = file.readBytes()
      if (raw.size <= GCM_IV_LEN) return null
      val iv = raw.copyOfRange(0, GCM_IV_LEN)
      val ciphertext = raw.copyOfRange(GCM_IV_LEN, raw.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
      String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()
  }

  override fun setSecret(key: String, value: String): Boolean = synchronized(lock) {
    return runCatching {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
      val iv = cipher.iv
      val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
      val payload = ByteArray(iv.size + encrypted.size).apply {
        System.arraycopy(iv, 0, this, 0, iv.size)
        System.arraycopy(encrypted, 0, this, iv.size, encrypted.size)
      }
      val target = fileFor(key)
      val tmp = File(secretsDir, "${target.name}.tmp")
      tmp.writeBytes(payload)
      if (!tmp.renameTo(target)) {
        target.delete()
        if (!tmp.renameTo(target)) {
          tmp.delete()
          error("Failed atomic rename for secret")
        }
      }
      true
    }.getOrDefault(false)
  }

  override fun deleteSecret(key: String): Boolean = synchronized(lock) {
    val file = fileFor(key)
    return !file.exists() || file.delete()
  }

  private fun fileFor(key: String): File {
    val safeName = Base64.encodeToString(
      key.toByteArray(Charsets.UTF_8),
      Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
    )
    return File(secretsDir, "$safeName.enc")
  }

  private fun getOrCreateKey(): SecretKey {
    val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
    val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    if (existing != null) return existing
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
    val spec = KeyGenParameterSpec.Builder(
      KEY_ALIAS,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    generator.init(spec)
    return generator.generateKey()
  }

  companion object {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "aeri_vault_master_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128
  }
}
