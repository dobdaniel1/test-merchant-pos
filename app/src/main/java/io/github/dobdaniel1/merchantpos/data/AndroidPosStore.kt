package io.github.dobdaniel1.merchantpos.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Settings in app-private preferences. The terminal key is encrypted with an AES key that never leaves the Android Keystore. */
class AndroidPosStore(context: Context) : PosStore {
    private val prefs = context.getSharedPreferences("pos", Context.MODE_PRIVATE)

    override var terminal: TerminalConfig?
        get() {
            val sealed = prefs.getString("key", null) ?: return null
            val key = runCatching { open(sealed) }.getOrNull() ?: return null
            return TerminalConfig(
                url = prefs.getString("url", null) ?: return null,
                terminalId = prefs.getString("terminal_id", null) ?: return null,
                merchantId = prefs.getString("merchant_id", null) ?: return null,
                key = key,
            )
        }
        set(value) = prefs.edit {
            if (value == null) {
                remove("url"); remove("terminal_id"); remove("merchant_id"); remove("key")
            } else {
                putString("url", value.url)
                putString("terminal_id", value.terminalId)
                putString("merchant_id", value.merchantId)
                putString("key", seal(value.key))
            }
        }

    override var lastStan: Int
        get() = prefs.getInt("last_stan", 0)
        // commit, not apply: the STAN must be on disk before the request that uses it leaves.
        set(value) = prefs.edit(commit = true) { putInt("last_stan", value) }

    override val pendingReversals: List<PendingReversal>
        get() = prefs.getStringSet("pending_reversals", emptySet()).orEmpty().mapNotNull { entry ->
            entry.split("|").takeIf { it.size == 3 }?.let { PendingReversal(it[0], it[1], it[2]) }
        }

    override fun addPending(reversal: PendingReversal) = updatePending { it + encode(reversal) }

    override fun removePending(reversal: PendingReversal) = updatePending { it - encode(reversal) }

    private fun encode(r: PendingReversal) = "${r.terminalId}|${r.stan}|${r.businessDate}"

    private fun updatePending(change: (Set<String>) -> Set<String>) {
        val current = prefs.getStringSet("pending_reversals", emptySet()).orEmpty()
        prefs.edit(commit = true) { putStringSet("pending_reversals", change(current)) }
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    private fun seal(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        val out = cipher.iv + cipher.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun open(sealed: String): String {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        }
        return String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "terminal-key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
