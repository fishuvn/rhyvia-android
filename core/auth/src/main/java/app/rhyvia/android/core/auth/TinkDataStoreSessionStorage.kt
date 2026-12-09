package app.rhyvia.android.core.auth

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException

private val Context.authDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "rhyvia_secure_auth_prefs",
)

/**
 * Encrypted session store backed by Jetpack DataStore + Google Tink (AES256-GCM)
 * with Android Keystore master key.
 *
 * Explicitly avoids deprecated Jetpack EncryptedSharedPreferences.
 * Includes graceful corruption recovery on legacy Android 8-9 OEM Keystores:
 * if decryption or keyset load fails, corrupted ciphertext is wiped cleanly
 * so the app returns to guest mode instead of crash-looping.
 */
class TinkDataStoreSessionStorage(
    private val context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : SessionStorage {
    private val aead: Aead by lazy { initializeAead() }

    private fun initializeAead(): Aead {
        AeadConfig.register()
        return try {
            buildKeysetManager().keysetHandle.getPrimitive(
                RegistryConfiguration.get(),
                Aead::class.java,
            )
        } catch (_: GeneralSecurityException) {
            // Recover cleanly if OEM Keystore invalidated master key
            context.deleteSharedPreferences(KEYSET_PREF_FILE)
            buildKeysetManager().keysetHandle.getPrimitive(
                RegistryConfiguration.get(),
                Aead::class.java,
            )
        }
    }

    private fun buildKeysetManager(): AndroidKeysetManager =
        AndroidKeysetManager
            .Builder()
            .withSharedPref(context, KEYSET_NAME, KEYSET_PREF_FILE)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()

    override suspend fun readSession(): StoredAuthSession? {
        val encoded = context.authDataStore.data.first()[KEY_SESSION] ?: return null
        return try {
            val cipherBytes = Base64.decode(encoded, Base64.NO_WRAP)
            val plainBytes = aead.decrypt(cipherBytes, SESSION_AAD)
            json.decodeFromString(StoredAuthSession.serializer(), plainBytes.decodeToString())
        } catch (_: GeneralSecurityException) {
            clearAll()
            null
        } catch (_: IllegalArgumentException) {
            clearAll()
            null
        } catch (_: SerializationException) {
            clearAll()
            null
        }
    }

    override suspend fun writeSession(session: StoredAuthSession) {
        val plainBytes = json.encodeToString(session).encodeToByteArray()
        val cipherBytes = aead.encrypt(plainBytes, SESSION_AAD)
        val encoded = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        context.authDataStore.edit { prefs ->
            prefs[KEY_SESSION] = encoded
        }
    }

    override suspend fun savePendingPkceVerifier(
        state: String,
        codeVerifier: String,
    ) {
        savePendingPkceAttempt(
            PendingPkceAttempt(
                state = state,
                codeVerifier = codeVerifier,
                expiresAtEpochSec = Long.MAX_VALUE,
            ),
        )
    }

    override suspend fun savePendingPkceAttempt(attempt: PendingPkceAttempt) {
        val payload = json.encodeToString(PendingPkceAttempt.serializer(), attempt).encodeToByteArray()
        val encoded = Base64.encodeToString(aead.encrypt(payload, PKCE_AAD), Base64.NO_WRAP)
        context.authDataStore.edit { prefs ->
            prefs[KEY_PKCE_PENDING] = encoded
        }
    }

    override suspend fun consumePendingPkceVerifier(state: String): String? =
        consumePendingPkceAttempt(expectedState = state, nowEpochSec = 0L)

    override suspend fun consumePendingPkceAttempt(
        expectedState: String?,
        nowEpochSec: Long,
    ): String? {
        if (expectedState != null && expectedState.isBlank()) return null
        val encoded = context.authDataStore.data.first()[KEY_PKCE_PENDING] ?: return null
        val attempt = decryptPendingPkceAttempt(encoded)
        return when {
            attempt == null || attempt.isExpired(nowEpochSec) -> {
                clearPendingPkceKey()
                null
            }
            expectedState != null && attempt.state != expectedState -> null
            else -> {
                clearPendingPkceKey()
                attempt.codeVerifier
            }
        }
    }

    private fun decryptPendingPkceAttempt(encoded: String): PendingPkceAttempt? =
        try {
            val plain = aead.decrypt(Base64.decode(encoded, Base64.NO_WRAP), PKCE_AAD).decodeToString()
            runCatching { json.decodeFromString(PendingPkceAttempt.serializer(), plain) }.getOrNull()
                ?: parseLegacyPendingPkce(plain)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun parseLegacyPendingPkce(plain: String): PendingPkceAttempt? {
        val idx = plain.indexOf(':')
        return if (idx > 0) {
            PendingPkceAttempt(
                state = plain.substring(0, idx),
                codeVerifier = plain.substring(idx + 1),
                expiresAtEpochSec = Long.MAX_VALUE,
            )
        } else {
            null
        }
    }

    private suspend fun clearPendingPkceKey() {
        context.authDataStore.edit { prefs ->
            prefs.remove(KEY_PKCE_PENDING)
        }
    }

    override suspend fun clearAll() {
        context.authDataStore.edit { prefs ->
            prefs.clear()
        }
    }

    private companion object {
        const val KEYSET_NAME = "rhyvia_auth_master_keyset"
        const val KEYSET_PREF_FILE = "rhyvia_tink_keyset_prefs"
        const val MASTER_KEY_URI = "android-keystore://rhyvia_auth_master_key_v1"
        val KEY_SESSION = stringPreferencesKey("encrypted_session_v1")
        val KEY_PKCE_PENDING = stringPreferencesKey("encrypted_pkce_v1")
        val SESSION_AAD = "rhyvia:auth:session:v1".encodeToByteArray()
        val PKCE_AAD = "rhyvia:auth:pkce:v1".encodeToByteArray()
    }
}
