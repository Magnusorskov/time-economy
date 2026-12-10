package app.timeeconomy.data.sync

import android.content.Context
import androidx.core.content.edit
import app.timeeconomy.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class SupabaseException(val code: Int, message: String) : IOException(message)

data class Account(val email: String, val userId: String)

/**
 * Small Supabase client: email/password auth (with token refresh) and PostgREST reads/upserts.
 * Uses the publishable key; row-level security limits every query to the signed-in user.
 */
@Singleton
class SupabaseApi @Inject constructor(@ApplicationContext context: Context) {

    private val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val apiKey = BuildConfig.SUPABASE_KEY
    private val prefs = context.getSharedPreferences("supabase_auth", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val json = "application/json".toMediaType()
    private val refreshLock = Mutex()

    private val _account = MutableStateFlow(loadAccount())
    val account: StateFlow<Account?> = _account.asStateFlow()

    // ---- auth -----------------------------------------------------------------------------------

    suspend fun signIn(email: String, password: String) = authRequest(
        "$baseUrl/auth/v1/token?grant_type=password",
        JSONObject().put("email", email).put("password", password),
    )

    /** Creates the account. If email confirmation is on in Supabase, sign in after confirming. */
    suspend fun signUp(email: String, password: String) = authRequest(
        "$baseUrl/auth/v1/signup",
        JSONObject().put("email", email).put("password", password),
    )

    fun signOut() {
        prefs.edit { clear() }
        _account.value = null
    }

    private suspend fun authRequest(url: String, body: JSONObject) {
        val response = execute(
            Request.Builder().url(url).header("apikey", apiKey)
                .post(body.toString().toRequestBody(json)).build(),
        )
        val obj = JSONObject(response)
        if (!obj.has("access_token")) throw SupabaseException(400, "Check your email to confirm the account, then sign in.")
        saveTokens(obj)
    }

    private suspend fun accessToken(): String = refreshLock.withLock {
        val token = prefs.getString("access_token", null) ?: throw SupabaseException(401, "Not signed in")
        val expiresAt = prefs.getLong("expires_at", 0)
        if (System.currentTimeMillis() < expiresAt - 60_000) return token
        val refresh = prefs.getString("refresh_token", null) ?: throw SupabaseException(401, "Not signed in")
        val response = try {
            execute(
                Request.Builder().url("$baseUrl/auth/v1/token?grant_type=refresh_token").header("apikey", apiKey)
                    .post(JSONObject().put("refresh_token", refresh).toString().toRequestBody(json)).build(),
            )
        } catch (e: SupabaseException) {
            // Refresh token rejected: the user has to sign in again.
            if (e.code in 400..499) signOut()
            throw SupabaseException(401, "Signed out, please sign in again")
        }
        saveTokens(JSONObject(response))
        prefs.getString("access_token", null)!!
    }

    /** A valid access token for the Realtime socket (refreshed when it's about to expire). */
    suspend fun realtimeToken(): String = accessToken()

    private fun saveTokens(obj: JSONObject) {
        val user = obj.optJSONObject("user")
        prefs.edit {
            putString("access_token", obj.getString("access_token"))
            putString("refresh_token", obj.getString("refresh_token"))
            putLong("expires_at", System.currentTimeMillis() + obj.optLong("expires_in", 3600) * 1000)
            if (user != null) {
                putString("email", user.optString("email"))
                putString("user_id", user.optString("id"))
            }
        }
        _account.value = loadAccount()
    }

    private fun loadAccount(): Account? {
        if (prefs.getString("access_token", null) == null) return null
        return Account(prefs.getString("email", "") ?: "", prefs.getString("user_id", "") ?: "")
    }

    // ---- data -----------------------------------------------------------------------------------

    /** Rows of [table] changed at or after [sinceIso] (ISO timestamp), oldest first. */
    suspend fun changedSince(table: String, sinceIso: String?): JSONArray {
        val url = "$baseUrl/rest/v1/$table".toHttpUrl().newBuilder()
            .addQueryParameter("select", "*")
            .addQueryParameter("order", "updated_at.asc")
            .apply { if (sinceIso != null) addQueryParameter("updated_at", "gte.$sinceIso") }
            .build()
        val body = execute(authorized(Request.Builder().url(url)).get().build())
        return JSONArray(body)
    }

    /** Insert or update rows by primary key. */
    suspend fun upsert(table: String, rows: JSONArray) {
        if (rows.length() == 0) return
        execute(
            authorized(Request.Builder().url("$baseUrl/rest/v1/$table"))
                .header("Prefer", "resolution=merge-duplicates,return=minimal")
                .post(rows.toString().toRequestBody(json))
                .build(),
        )
    }

    /** Insert rows, leaving any that are already there (same primary key) as they are. */
    suspend fun insertNew(table: String, rows: JSONArray) {
        if (rows.length() == 0) return
        execute(
            authorized(Request.Builder().url("$baseUrl/rest/v1/$table"))
                .header("Prefer", "resolution=ignore-duplicates,return=minimal")
                .post(rows.toString().toRequestBody(json))
                .build(),
        )
    }

    private suspend fun authorized(builder: Request.Builder): Request.Builder =
        builder.header("apikey", apiKey).header("Authorization", "Bearer ${accessToken()}")

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching {
                    JSONObject(body).let { it.optString("msg").ifEmpty { it.optString("message") }.ifEmpty { it.optString("error_description") } }
                }.getOrNull().orEmpty().ifEmpty { "HTTP ${response.code}" }
                throw SupabaseException(response.code, message)
            }
            body
        }
    }
}
