package com.onelastcut.orders

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import com.onelastcut.core.model.KeyLevel
import java.security.KeyStore

private const val NUMBER = 9_999

/** Makes, uses and loses one key in this device's Android Keystore, which JVM tests cannot reach. */
class KeystoreInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = runCatching { exerciseKeystore() }
        val report = result.fold({ "Keystore checks passed: $it" }, { it.stackTraceToString() })
        val code = if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED
        finish(code, Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "$report\n") })
    }

    private fun exerciseKeystore(): String {
        val keys = KeystoreKeys(targetContext)
        val body = "one approval".toByteArray()
        val made = keys.create(NUMBER, null)
        check(made is KeyCreation.Created) { "$made" }
        check(made.level != KeyLevel.NONE)
        check((made.level == KeyLevel.STRONGBOX) == (made.fallback == null)) { "${made.level}, ${made.fallback}" }
        val signed = keys.sign(made.alias, body)
        check(signed is Signing.Signed) { "$signed" }
        check(signatureMatches(made.spki, body, signed.der))
        check(!signatureMatches(made.spki, body + 0, signed.der))
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        check(store.getKey(made.alias, null).encoded == null) { "The private key can be exported" }
        store.deleteEntry(made.alias)
        check(keys.sign(made.alias, body) == Signing.KeyMissing)
        val ordinary = keys.create(NUMBER, "test")
        check(ordinary is KeyCreation.Created && ordinary.level != KeyLevel.STRONGBOX && ordinary.fallback == "test")
        store.deleteEntry(ordinary.alias)
        return "${made.level}, fallback: ${made.fallback}"
    }
}
