package io.github.devasenan134.cauldron.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import io.github.devasenan134.cauldron.BuildConfig
import io.github.devasenan134.cauldron.CauldronApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom

/** Browser sign-in with a one-use code bound to a verifier stored only on this device. */
object MobileSignIn {
    private const val SCHEME = "io.github.devasenan134.cauldron.auth"
    private const val LIFETIME = 5 * 60 * 1000L
    private val tokenPattern = Regex("[A-Za-z0-9_-]{43}")
    private val random = SecureRandom()
    private val lock = Mutex()
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun verifier(): String = encode(ByteArray(32).also(random::nextBytes))
    private fun challenge(value: String): String = encode(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.US_ASCII)))
    private fun prefs(context: Context) = context.getSharedPreferences("mobile-sign-in", Context.MODE_PRIVATE)
    private suspend fun clear(context: Context) = withContext(Dispatchers.IO) { prefs(context).edit().clear().commit() }

    suspend fun begin(app: CauldronApp, context: Context) = lock.withLock {
        busy.value = true
        error.value = null
        try {
            val saved = prefs(app)
            if (saved.getString("code", null) != null && isFresh(app)) {
                exchange(app)
                return@withLock
            }
            val origin = Uri.parse(app.api.origin)
            require(origin.scheme == "https" || (BuildConfig.DEBUG && origin.scheme == "http")) { "A secure server address is required." }
            val secret = verifier()
            val flow = app.api.startMobileSignIn(challenge(secret)).flowId
            require(tokenPattern.matches(flow)) { "Invalid sign-in response." }
            val stored = withContext(Dispatchers.IO) {
                saved.edit().clear().putString("flow", flow).putString("verifier", secret)
                    .putLong("created", System.currentTimeMillis()).commit()
            }
            check(stored) { "Could not save sign-in state." }
            val url = Uri.parse("${app.api.origin}/mobile-sign-in").buildUpon().appendQueryParameter("flow", flow).build()
            CustomTabsIntent.Builder().build().launchUrl(context, url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error.value = message(e)
        } finally {
            busy.value = false
        }
    }

    fun receive(app: CauldronApp, intent: Intent?) {
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        if (uri.scheme != SCHEME || uri.host != "callback" || !uri.path.isNullOrEmpty()) return
        val flow = runCatching { uri.getQueryParameter("flow") }.getOrNull() ?: return
        val code = runCatching { uri.getQueryParameter("code") }.getOrNull() ?: return
        if (!tokenPattern.matches(flow) || !tokenPattern.matches(code)) return
        app.scope.launch {
            lock.withLock {
                if (app.session.state.first { it !is Session.State.Loading } is Session.State.SignedIn) return@withLock
                val saved = prefs(app)
                if (!isFresh(app) || saved.getString("flow", null) != flow) {
                    error.value = "This sign-in expired. Start again in Cauldron."
                    return@withLock
                }
                busy.value = true
                error.value = null
                try {
                    withContext(Dispatchers.IO) { saved.edit().putString("code", code).commit() }
                    exchange(app)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error.value = message(e)
                } finally {
                    busy.value = false
                }
            }
        }
    }

    private fun isFresh(context: Context): Boolean {
        val age = System.currentTimeMillis() - prefs(context).getLong("created", 0)
        return age in 0 until LIFETIME
    }

    private suspend fun exchange(app: CauldronApp) {
        val saved = prefs(app)
        val flow = requireNotNull(saved.getString("flow", null))
        val code = requireNotNull(saved.getString("code", null))
        val secret = requireNotNull(saved.getString("verifier", null))
        app.session.state.first { it !is Session.State.Loading }
        val me = try {
            app.api.finishMobileSignIn(flow, code, secret)
        } catch (e: ApiException) {
            if (e.code in 400..499) clear(app)
            throw e
        }
        app.session.signedIn(me)
        clear(app)
        app.scope.launch { app.updates.checkNowAndThen() }
    }

    private fun message(e: Exception): String = when (e) {
        is ApiException -> when (e.code) {
            403 -> "This Google account could not be verified or is not on the guest list. Ask the owner for access."
            404 -> "The Cauldron server does not support this sign-in yet. Contact the server owner."
            400, 410 -> "This sign-in expired. Start again in Cauldron."
            else -> "Cauldron sign-in is unavailable (${e.code}). Try again later."
        }
        is java.io.IOException -> "Can't reach Cauldron. Check your connection and try again."
        else -> "Could not open secure sign-in. Check that a browser is installed and try again."
    }

}
