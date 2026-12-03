package io.github.ibudaoa.maps

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class MapKeyStatus(val label: String) {
    LOADING("正在读取配置"),
    MISSING("请填写高德 Android Key"),
    UNREADABLE("无法读取配置，请重新填写"),
    CONFIGURED("已保存"),
    RESTART_REQUIRED("新 Key 已保存，重启应用后生效"),
}

internal object MapKeys {
    private const val ALIAS = "ibudaoa.maps.key.v1"
    private const val IV_BYTES = 12
    private const val STORED_BYTES = IV_BYTES + 32 + 16
    private val keyPattern = Regex("[a-fA-F0-9]{32}")
    private val mutex = Mutex()
    private var status = MapKeyStatus.LOADING
    @Volatile private var active: String? = null

    fun current(): String? = active

    fun normalize(input: String): String? = input.trim().takeIf(keyPattern::matches)

    suspend fun load(context: Context): MapKeyStatus = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (status == MapKeyStatus.LOADING) {
                status = runCatching {
                    active = readStored(context)
                    if (active == null) MapKeyStatus.MISSING else MapKeyStatus.CONFIGURED
                }.getOrDefault(MapKeyStatus.UNREADABLE)
            }
            status
        }
    }

    fun replacement(input: String, saved: String?): String? =
        normalize(input)?.takeIf { it != saved }

    suspend fun readSaved(context: Context): String? = withContext(Dispatchers.IO) {
        mutex.withLock { readStored(context) }
    }

    private fun readStored(context: Context): String? {
        val stored = storage(context)
        if (!stored.baseFile.exists() && !File(stored.baseFile.path + ".bak").exists()) return null

        val bytes = ByteArray(STORED_BYTES)
        DataInputStream(stored.openRead()).use {
            it.readFully(bytes)
            require(it.read() == -1)
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey(false), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        val plaintext = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
        return try {
            checkNotNull(normalize(plaintext.toString(Charsets.US_ASCII)))
        } finally {
            plaintext.fill(0)
        }
    }

    suspend fun save(context: Context, input: String): MapKeyStatus = withContext(Dispatchers.IO) {
        val key = requireNotNull(normalize(input))
        mutex.withLock {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey(true))
            check(cipher.iv.size == IV_BYTES)
            val plaintext = key.toByteArray(Charsets.US_ASCII)
            val encrypted = try { cipher.doFinal(plaintext) } finally { plaintext.fill(0) }
            val stored = storage(context)
            val stream = stored.startWrite()
            try {
                stream.write(cipher.iv)
                stream.write(encrypted)
                stored.finishWrite(stream)
            } catch (error: Exception) {
                stored.failWrite(stream)
                throw error
            }
            if (active == null) active = key
            status = if (active == key) MapKeyStatus.CONFIGURED else MapKeyStatus.RESTART_REQUIRED
            status
        }
    }

    private fun storage(context: Context) = AtomicFile(File(context.noBackupFilesDir, "map-key-v1.aead"))

    private fun encryptionKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, store.type).apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
        }.generateKey()
    }
}

@Suppress("DEPRECATION")
internal fun installedSigningSha1(context: Context): String? = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    val signer = checkNotNull(info.signingInfo).apkContentsSigners.single()
    MessageDigest.getInstance("SHA-1").digest(signer.toByteArray())
        .joinToString(":") { String.format(Locale.ROOT, "%02X", it.toInt() and 0xff) }
}.getOrNull()
