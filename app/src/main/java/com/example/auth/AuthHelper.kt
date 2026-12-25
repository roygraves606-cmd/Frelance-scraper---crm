package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.security.MessageDigest
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import coil.compose.AsyncImage
import com.example.R
import com.example.ensureFirebaseInitialized
import com.example.ui.theme.LocalCrmColors
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val AUTH_TAG = "Auth"
private const val AUTO_SIGN_IN_TIMEOUT_MS = 3_000L
private const val INTERACTIVE_CREDENTIAL_TIMEOUT_MS = 45_000L
private const val FIREBASE_EXCHANGE_TIMEOUT_MS = 20_000L
private const val REGISTERED_DEBUG_SHA1 = "4B:3B:61:C6:87:53:31:24:54:B2:27:14:DF:AD:5E:36:A8:7F:86:86"

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun getAppSigningSha1(context: Context): String? = runCatching {
    val pm = context.packageManager
    val pkg = context.packageName
    val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
    } else {
        @Suppress("DEPRECATION")
        val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
        @Suppress("DEPRECATION")
        info.signatures?.firstOrNull()?.toByteArray()
    } ?: return@runCatching null
    val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
    digest.joinToString(":") { byte -> "%02X".format(byte) }
}.getOrNull()

private fun extractGoogleIdToken(credential: Credential): String? {
    return when {
        credential is GoogleIdTokenCredential -> credential.idToken.takeIf { it.isNotBlank() }
        credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL -> {
            runCatching { GoogleIdTokenCredential.createFrom(credential.data).idToken }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        }
        else -> null
    }
}

internal fun formatGoogleSignInError(error: Throwable, appSha1: String? = null): String {
    val raw = error.localizedMessage ?: error.message.orEmpty()
    val lower = raw.lowercase()
    val shaMismatch = appSha1 != null && !appSha1.equals(REGISTERED_DEBUG_SHA1, ignoreCase = true)
    return when {
        shaMismatch && (error is GetCredentialCancellationException ||
            "developer_error" in lower || "28444" in lower || "[10]" in lower || "[16]" in lower ||
            "developer console is not set up" in lower || "cannot find a matching credential" in lower) ->
            "This APK's signing SHA-1 ($appSha1) is not registered in Firebase. Install FreelanceCRM-debug.apk (or add this SHA-1 in Firebase Console) or try Browser Sign-In below."
        "developer_error" in lower || "28444" in lower || "[10]" in lower || "developer console is not set up" in lower ->
            "Google Sign-In configuration mismatch (SHA-1${appSha1?.let { ": $it" }.orEmpty()}). Install FreelanceCRM-debug.apk or try Browser Sign-In below."
        "[16]" in lower || "cannot find a matching credential" in lower ->
            "Google Play Services could not match your account for this build${appSha1?.let { " (SHA-1: $it)" }.orEmpty()}. Try Browser Sign-In below."
        error is GetCredentialCancellationException ->
            "Google Sign-In closed before finishing (${raw.ifBlank { "cancelled by Play Services" }}). If this happened right after tapping your email, try Browser Sign-In below or use FreelanceCRM-debug.apk."
        error is NoCredentialException ->
            "No Google account credential found on this device. Add a Google account in Android Settings or try Browser Sign-In below."
        error is GetCredentialProviderConfigurationException || error is GetCredentialUnsupportedException ->
            "Google Credential Manager is unavailable on this device. Try Browser Sign-In below."
        error is TimeoutCancellationException || "network" in lower || "[7]" in lower ->
            "Sign-in timed out while contacting Google/Firebase. Check your internet connection and retry."
        raw.isNotBlank() -> raw
        else -> "Google Sign-In failed. Please try again."
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope,
) {
    ensureFirebaseInitialized(context)
    val firebaseAuth = runCatching { Firebase.auth }.getOrNull()
    if (firebaseAuth?.currentUser != null) {
        onAuthSuccess()
        return
    }
    val activity = context.findActivity() ?: run {
        onUnauthenticated()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    scope.launch {
        try {
            val cred = withTimeout(AUTO_SIGN_IN_TIMEOUT_MS) {
                credentialManager.getCredential(activity, request).credential
            }
            val token = extractGoogleIdToken(cred)
            if (token != null && firebaseAuth != null) {
                withTimeout(FIREBASE_EXCHANGE_TIMEOUT_MS) {
                    firebaseAuth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                }
                if (firebaseAuth.currentUser != null) {
                    onAuthSuccess()
                } else {
                    onUnauthenticated()
                }
            } else {
                onUnauthenticated()
            }
        } catch (e: TimeoutCancellationException) {
            Log.d(AUTH_TAG, "Silent auto sign-in timed out; falling back to manual sign-in")
            onUnauthenticated()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {},
) {
    ensureFirebaseInitialized(context)
    val firebaseAuth = runCatching { Firebase.auth }.getOrNull()
    if (firebaseAuth == null) {
        onAuthError("Firebase authentication is not initialized.")
        return
    }
    if (firebaseAuth.currentUser != null) {
        onAuthSuccess()
        return
    }
    val activity = context.findActivity() ?: run {
        onAuthError("Unable to launch Google Sign-In without an Activity context")
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id).trim()
    } catch (_: Exception) {
        onAuthError("Google Sign-In configuration missing: default_web_client_id not found")
        return
    }
    if (clientId.isBlank()) {
        onAuthError("Google Sign-In configuration is blank: default_web_client_id")
        return
    }

    val primarySignInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val primaryRequest = GetCredentialRequest.Builder()
        .addCredentialOption(primarySignInOption)
        .build()

    scope.launch {
        try {
            val credential = try {
                withTimeout(INTERACTIVE_CREDENTIAL_TIMEOUT_MS) {
                    credentialManager.getCredential(activity, primaryRequest).credential
                }
            } catch (primaryError: GetCredentialException) {
                if (primaryError is GetCredentialCancellationException) {
                    throw primaryError
                }
                Log.w(
                    AUTH_TAG,
                    "GetSignInWithGoogleOption failed (${primaryError::class.simpleName}: ${primaryError.message}); trying GetGoogleIdOption fallback",
                    primaryError,
                )
                val fallbackGoogleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(clientId)
                    .setAutoSelectEnabled(false)
                    .build()
                val fallbackRequest = GetCredentialRequest.Builder()
                    .addCredentialOption(fallbackGoogleIdOption)
                    .build()
                withTimeout(INTERACTIVE_CREDENTIAL_TIMEOUT_MS) {
                    credentialManager.getCredential(activity, fallbackRequest).credential
                }
            }

            val token = extractGoogleIdToken(credential)
            if (token != null) {
                val authResult = withTimeout(FIREBASE_EXCHANGE_TIMEOUT_MS) {
                    firebaseAuth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                }
                if (authResult.user != null || firebaseAuth.currentUser != null) {
                    onAuthSuccess()
                } else {
                    onAuthError("Google sign-in completed, but Firebase user session remained empty. Please try again.")
                }
            } else {
                onAuthError("Unexpected credential type returned (${credential.type}).")
            }
        } catch (e: GetCredentialCancellationException) {
            val appSha1 = getAppSigningSha1(context)
            Log.w(AUTH_TAG, "Google Sign-In flow cancelled or dismissed (sha1=$appSha1): ${e.message}", e)
            onAuthCancelled()
            onAuthError(formatGoogleSignInError(e, appSha1))
        } catch (e: TimeoutCancellationException) {
            Log.e(AUTH_TAG, "Google Sign-In timed out", e)
            onAuthError(formatGoogleSignInError(e, getAppSigningSha1(context)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val appSha1 = getAppSigningSha1(context)
            Log.e(AUTH_TAG, "Google Sign-In failed (sha1=$appSha1)", e)
            onAuthError(formatGoogleSignInError(e, appSha1))
        }
    }
}

fun onGoogleBrowserSignInClicked(
    context: Context,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
) {
    ensureFirebaseInitialized(context)
    val firebaseAuth = runCatching { Firebase.auth }.getOrNull()
    if (firebaseAuth == null) {
        onAuthError("Firebase authentication is not initialized.")
        return
    }
    if (firebaseAuth.currentUser != null) {
        onAuthSuccess()
        return
    }
    val activity = context.findActivity() ?: run {
        onAuthError("Unable to launch browser sign-in without an Activity context")
        return
    }
    val provider = OAuthProvider.newBuilder("google.com").build()
    firebaseAuth.startActivityForSignInWithProvider(activity, provider)
        .addOnSuccessListener { result ->
            if (result.user != null || firebaseAuth.currentUser != null) {
                onAuthSuccess()
            } else {
                onAuthError("Browser sign-in completed, but Firebase user session was empty.")
            }
        }
        .addOnFailureListener { e ->
            val appSha1 = getAppSigningSha1(context)
            Log.e(AUTH_TAG, "Browser Google Sign-In failed (sha1=$appSha1)", e)
            onAuthError(formatGoogleSignInError(e, appSha1))
        }
}

fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {},
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(AUTH_TAG, "Failed to clear credential state: ${e.message}")
            } finally {
                runCatching { Firebase.auth.signOut() }
                onSignOutComplete()
            }
        }
    }
}

@Composable
fun AuthScreen(
    onAuthSuccess: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val scrollState = rememberScrollState()
    var isLoading by remember { mutableStateOf(false) }
    var isCheckingAuto by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val crmColors = LocalCrmColors.current

    LaunchedEffect(Unit) {
        ensureFirebaseInitialized(context)
        runCatching { Firebase.auth.pendingAuthResult }.getOrNull()
            ?.addOnSuccessListener { result ->
                if (result?.user != null || runCatching { Firebase.auth.currentUser }.getOrNull() != null) {
                    isCheckingAuto = false
                    isLoading = false
                    onAuthSuccess()
                }
            }
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                isCheckingAuto = false
                onAuthSuccess()
            },
            onUnauthenticated = {
                isCheckingAuto = false
            },
            scope = scope,
        )
    }

    LaunchedEffect(errorMessage) {
        if (errorMessage != null) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                        MaterialTheme.colorScheme.background,
                    )
                )
            )
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Contacts,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Text(
                text = stringResource(R.string.auth_headline),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
            )

            Text(
                text = stringResource(R.string.auth_subhead),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val previewPainter = if (LocalInspectionMode.current) {
                painterResource(R.drawable.img_auth_hero)
            } else {
                null
            }
            AsyncImage(
                model = R.drawable.img_auth_hero,
                contentDescription = "Freelance CRM illustration",
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(20.dp)),
            )

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FeatureHighlightRow(
                    icon = Icons.Filled.Contacts,
                    title = "Pipeline & Follow-up Radar",
                    subtitle = "Track approached, pending, and won clients synced across devices",
                )
                FeatureHighlightRow(
                    icon = Icons.Filled.AutoAwesome,
                    title = "ML Kit Card Scan & AI Pitches",
                    subtitle = "Scan business cards offline and draft tailored outreach with Gemma 4 4B",
                )
                FeatureHighlightRow(
                    icon = Icons.Filled.Map,
                    title = "Lead Finder & Gmail Contact Sync",
                    subtitle = "Extract business contacts, dial in one tap, and auto-save to Gmail",
                )
            }

            if (errorMessage != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = crmColors.statusRejected.copy(alpha = 0.1f)
                    ),
                    border = BorderStroke(1.dp, crmColors.statusRejected.copy(alpha = 0.4f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auth_error_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = crmColors.statusRejected,
                        )
                        androidx.compose.material3.OutlinedButton(
                            onClick = {
                                errorMessage = null
                                isLoading = true
                                onGoogleBrowserSignInClicked(
                                    context = context,
                                    onAuthSuccess = {
                                        isLoading = false
                                        onAuthSuccess()
                                    },
                                    onAuthError = { msg ->
                                        isLoading = false
                                        errorMessage = msg
                                    },
                                )
                            },
                            enabled = !isLoading,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("google_browser_sign_in_button"),
                        ) {
                            Text("Sign in via Google Browser")
                        }
                    }
                }
            }

            Button(
                onClick = {
                    errorMessage = null
                    isLoading = true
                    onGoogleSignInClicked(
                        context = context,
                        credentialManager = credentialManager,
                        onAuthSuccess = {
                            isLoading = false
                            onAuthSuccess()
                        },
                        onAuthError = { msg ->
                            isLoading = false
                            errorMessage = msg
                        },
                        scope = scope,
                        onAuthCancelled = {
                            isLoading = false
                        },
                    )
                },
                enabled = !isLoading && !isCheckingAuto,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("google_sign_in_button"),
            ) {
                if (isLoading || isCheckingAuto) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (isCheckingAuto) "Checking session…" else "Signing in…",
                        style = MaterialTheme.typography.labelLarge,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.sign_in_with_google),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun FeatureHighlightRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, LocalCrmColors.current.cardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
