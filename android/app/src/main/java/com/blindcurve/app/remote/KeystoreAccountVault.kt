package com.blindcurve.app.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

internal class KeystoreAccountVault(context: Context, private val origin: String?) : AccountVault {
    private val storage = context.getSharedPreferences("secure_account", Context.MODE_PRIVATE)

    override fun read(): RefreshRecord? {
        val saved = storage.getString(RECORD, null) ?: return null
        if (saved == IN_FLIGHT) throw IOException("Previous refresh did not complete")
        val bytes = Base64.decode(saved, Base64.NO_WRAP)
        require(bytes.size in 29..4096)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val key = store().getKey(ALIAS, null) as? SecretKey ?: throw IOException("Account key unavailable")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV_BYTES))
        cipher.updateAAD(aad())
        val data = JSONObject(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString())
        val token = data.get("refresh") as String
        require(token.matches(REFRESH_TOKEN))
        val savedPermit = data.optString("cachePermit").takeIf(::isUuid)
        val profile = parseProfile(data.getJSONObject("profile").toString())
        return if (savedPermit == null) RefreshRecord(profile, token) else RefreshRecord(profile, token, savedPermit)
    }

    override fun write(record: RefreshRecord) {
        val profile = with(record.profile) {
            JSONObject().put("id", id).put("email", email).put("displayName", displayName).put("role", role)
        }
        val payload = JSONObject().put("refresh", record.refresh).put("profile", profile)
            .put("cachePermit", record.cachePermit).toString()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(aad())
        check(cipher.iv.size == IV_BYTES)
        val encrypted = cipher.iv + cipher.doFinal(payload.encodeToByteArray())
        save(Base64.encodeToString(encrypted, Base64.NO_WRAP))
    }

    override fun markRefreshing() = save(IN_FLIGHT)

    override fun clear() {
        if (storage.edit().remove(RECORD).commit()) return
        // Remove the key as a second way of rendering a record on disk unusable.
        store().deleteEntry(ALIAS)
    }

    private fun save(value: String) {
        if (!storage.edit().putString(RECORD, value).commit()) throw IOException("Account storage unavailable")
    }

    private fun aad() = checkNotNull(origin) { "Backend is unconfigured" }.encodeToByteArray()

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey = store().getKey(ALIAS, null) as? SecretKey
        ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }

    private companion object {
        const val ALIAS = "blindcurve.account.aes.v1"
        const val RECORD = "refresh_record"
        const val IN_FLIGHT = "refresh_in_flight"
        const val IV_BYTES = 12
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
