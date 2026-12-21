package com.unxmaster.homepulse

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.pm.PackageInfoCompat
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KeyAlias = "homepulse.google.weather"
private const val KeyStoreName = "AndroidKeyStore"
private const val CipherName = "AES/GCM/NoPadding"
private const val IvBytes = 12

class GoogleWeatherClient(private val context: Context) {
    private val credential = stringPreferencesKey("google_weather_credential")
    private val certificate by lazy {
        val signatures = PackageInfoCompat.getSignatures(context.packageManager, context.packageName)
        // Google requires the SHA-1 signing certificate fingerprint without separators.
        MessageDigest.getInstance("SHA-1").digest(signatures.last().toByteArray()).toHexString().uppercase()
    }

    val repositories = context.boardStore.data.map { it[credential] }.distinctUntilChanged().map { encrypted ->
        encrypted?.let { WeatherRepository { url -> download(url, it) } }
    }

    suspend fun saveKey(value: String?) = withContext(Dispatchers.IO) {
        val encrypted = value?.let { withKeyStore { encrypt(it) } }
        context.boardStore.edit {
            if (encrypted == null) it.remove(credential) else it[credential] = encrypted
        }
        Unit
    }

    private fun withKeyStore(action: () -> String): String = try {
        action()
    } catch (error: GeneralSecurityException) {
        throw WeatherKeyException(error)
    } catch (error: ProviderException) {
        throw WeatherKeyException(error)
    } catch (error: SecurityException) {
        throw WeatherKeyException(error)
    } catch (error: IllegalArgumentException) {
        throw WeatherKeyException(error)
    }

    private fun secretKey(): SecretKey? = KeyStore.getInstance(KeyStoreName).run {
        load(null)
        getKey(KeyAlias, null) as? SecretKey
    }

    private fun encrypt(value: String): String {
        val secret = secretKey() ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KeyStoreName).run {
            init(
                KeyGenParameterSpec.Builder(KeyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
        val cipher = Cipher.getInstance(CipherName)
        cipher.init(Cipher.ENCRYPT_MODE, secret)
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(encrypted: String): String {
        val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
        if (bytes.size <= IvBytes) throw GeneralSecurityException("Invalid weather credential")
        val cipher = Cipher.getInstance(CipherName)
        val secret = secretKey() ?: throw GeneralSecurityException("Missing weather credential key")
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, bytes, 0, IvBytes))
        return cipher.doFinal(bytes, IvBytes, bytes.size - IvBytes).decodeToString()
    }

    private suspend fun download(url: String, encrypted: String) = withContext(Dispatchers.IO) {
        val key = withKeyStore { decrypt(encrypted) }
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("X-Goog-Api-Key", key)
            connection.setRequestProperty("X-Android-Package", context.packageName)
            connection.setRequestProperty("X-Android-Cert", certificate)
            val status = connection.responseCode
            if (status !in 200..299) throw WeatherApiException(status)
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
