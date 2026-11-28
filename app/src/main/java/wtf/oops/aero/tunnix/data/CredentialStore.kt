package wtf.oops.aero.tunnix.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import wtf.oops.aero.tunnix.EventLog
import wtf.oops.aero.tunnix.core.Adc
import wtf.oops.aero.tunnix.core.AdcResult
import wtf.oops.aero.tunnix.core.AuthorizedUser
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The imported ADC file and the custom tunnel password, encrypted with a key that never leaves the
 * phone's keystore. The ADC's refresh token reaches the whole Google Cloud account behind it.
 */
class CredentialStore(context: Context) {
    private val box = SecretBox("tunnix-credentials")
    private val adcFile = File(context.noBackupFilesDir, "adc.sealed")
    private val passwordFile = File(context.noBackupFilesDir, "password.sealed")
    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)

    /** What the app shows about the signed-in account; none of it is secret. */
    data class Account(val email: String?, val clientId: String, val quotaProjectInFile: String?)

    private val _account = MutableStateFlow(readAccount())
    val account: StateFlow<Account?> = _account.asStateFlow()

    private val _hasCustomPassword = MutableStateFlow(passwordFile.exists())
    val hasCustomPassword: StateFlow<Boolean> = _hasCustomPassword.asStateFlow()

    @Synchronized
    fun save(adcJson: String, user: AuthorizedUser, email: String?) {
        write(adcFile, box.seal(adcJson.toByteArray()))
        // The email belongs to this sign-in only: readAccount() drops it when the fingerprint doesn't
        // match the stored file, as after a crash between these two writes.
        prefs.edit(commit = true) {
            putString(KEY_EMAIL, email)
            putString(KEY_FINGERPRINT, fingerprint(user))
        }
        _account.value = Account(email, user.clientId, user.quotaProjectId)
    }

    /** The saved sign-in, or null when there is none or it can no longer be decrypted. */
    @Synchronized
    fun user(): AuthorizedUser? {
        val text = read(adcFile) ?: return null
        return (Adc.parse(text) as? AdcResult.Valid)?.user
    }

    @Synchronized
    fun clear() {
        adcFile.delete()
        prefs.edit { clear() }
        _account.value = null
    }

    /** The password set in the app, or null to keep the one the Cloud Shell server has. */
    @Synchronized
    fun customPassword(): String? = read(passwordFile)

    @Synchronized
    fun setCustomPassword(password: String?) {
        if (password == null) passwordFile.delete() else write(passwordFile, box.seal(password.toByteArray()))
        _hasCustomPassword.value = password != null
    }

    private fun readAccount(): Account? {
        val user = user() ?: return null
        val email = prefs.getString(KEY_EMAIL, null).takeIf { prefs.getString(KEY_FINGERPRINT, null) == fingerprint(user) }
        return Account(email, user.clientId, user.quotaProjectId)
    }

    /** Tells sign-ins apart (they all share gcloud's client ID) without keeping anything secret. */
    private fun fingerprint(user: AuthorizedUser): String =
        MessageDigest.getInstance("SHA-256").digest(user.refreshToken.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    private fun read(file: File): String? {
        if (!file.exists()) return null
        return try {
            String(box.open(file.readBytes()))
        } catch (e: Exception) {
            // Some keystores fail with runtime exceptions rather than GeneralSecurityException. Either
            // way the key or the file is unusable (e.g. after the data moved to another phone), so
            // the secret has to be entered again.
            EventLog.warn(TAG, "Can't read ${file.name}; it needs to be entered again", e)
            null
        }
    }

    private fun write(file: File, bytes: ByteArray) {
        val partial = File(file.path + ".tmp")
        partial.writeBytes(bytes)
        if (!partial.renameTo(file)) throw IOException("could not save ${file.name}")
    }

    private companion object {
        const val TAG = "credentials"
        const val KEY_EMAIL = "email"
        const val KEY_FINGERPRINT = "fingerprint"
    }
}

/** AES-GCM with a key generated inside the Android keystore. */
private class SecretBox(private val alias: String) {

    fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(plain)
    }

    fun open(sealed: ByteArray): ByteArray {
        if (sealed.isEmpty()) throw GeneralSecurityException("empty")
        val ivSize = sealed[0].toInt()
        if (ivSize <= 0 || 1 + ivSize > sealed.size) throw GeneralSecurityException("corrupt")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 1, ivSize))
        return cipher.doFinal(sealed, 1 + ivSize, sealed.size - 1 - ivSize)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
