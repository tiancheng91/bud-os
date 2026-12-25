package net.appsvc.bud

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.util.Base64
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The device's wrapping key never leaves AndroidKeyStore. No fallback to plaintext. */
internal class ParentKey(context: Context) {
    private val store = context.getSharedPreferences("bud_credentials", Context.MODE_PRIVATE)
    private val alias = "net.appsvc.bud.deepseek.v1"
    private val provider = "AndroidKeyStore"
    private fun keys() = KeyStore.getInstance(provider).apply { load(null) }
    private fun generate(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, provider).run {
            init(spec)
            generateKey()
        }
    }

    val fingerprint get() = store.getString("fingerprint", null)
    fun replace(bytes: ByteArray) {
        require(bytes.size in 12..256 && bytes.all { it.toInt() in 33..126 })
        val key = keys().getKey(alias, null) as SecretKey? ?: generate()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(bytes)
        check(cipher.iv.size == 12)
        val blob = Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).take(5).joinToString("") { "%02x".format(it) }
        check(store.edit().putString("sealed", blob).putString("fingerprint", id).commit())
    }

    fun <T> withKey(use: (ByteArray) -> T): T {
        val blob = Base64.decode(checkNotNull(store.getString("sealed",null)), Base64.NO_WRAP)
        val key = keys().getKey(alias, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12))
        val clear = cipher.doFinal(blob, 12, blob.size-12)
        return try { use(clear) } finally { clear.fill(0) }
    }

    fun clear() {
        val ks = keys()
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        check(store.edit().clear().commit())
    }
}

/** Only opened from the PIN-protected parent menu. This build never contacts the provider. */
internal object ParentKeyDialog {
    private val io = Executors.newSingleThreadExecutor()
    fun open(activity: Activity): AlertDialog {
        val key = ParentKey(activity.applicationContext)
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSaveEnabled = false
            if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            hint = "输入新密钥"
        }
        fun update(bytes:ByteArray?) {
            io.execute {
                val msg = try {
                    if(bytes==null) { key.clear(); "已清除本机密钥" }
                    else { key.replace(bytes); "已加密保存，仍为模拟模式" }
                } catch (_:IllegalArgumentException) {
                    "密钥长度或格式不正确"
                } catch (_:Exception) {
                    "密钥操作失败，请检查设备密钥库"
                } finally { bytes?.fill(0) }
                activity.runOnUiThread {
                    if(!activity.isDestroyed)Toast.makeText(activity,msg,Toast.LENGTH_LONG).show()
                }
            }
        }
        val state = key.fingerprint?.let { "已保存 · 指纹 $it" } ?: "尚未设置"
        val builder = AlertDialog.Builder(activity).setTitle("DeepSeek 密钥")
            .setMessage("$state\n模拟版不联网调用。请仅用测试值。").setView(input)
            .setNegativeButton("取消",null)
            .setPositiveButton("保存"){_,_->update(input.text.toString().trim().toByteArray())}
        if(key.fingerprint!=null)builder.setNeutralButton("清除"){_,_->update(null)}
        val dialog=builder.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val handler=Handler(Looper.getMainLooper())
        val timeout=Runnable { dialog.dismiss() }
        dialog.setOnDismissListener { handler.removeCallbacks(timeout);input.text.clear() }
        dialog.show()
        handler.postDelayed(timeout,60000)
        return dialog
    }
}
