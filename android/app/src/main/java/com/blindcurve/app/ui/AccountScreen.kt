package com.blindcurve.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blindcurve.app.R
import com.blindcurve.app.remote.AccountException
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.SignOutStatus
import com.blindcurve.app.remote.registrationValidation
import java.io.IOException
import kotlinx.coroutines.launch

private enum class AccountForm {
    GUEST,
    SIGN_IN,
    REGISTER,
}

@Composable
internal fun AccountScreen(session: AccountSession) {
    val state by session.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var form by rememberSaveable { mutableStateOf(AccountForm.GUEST) }
    var email by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    val profile = state.profile
    val busy = state.loading || pending != null

    fun clearPassword() {
        password = ""
        showPassword = false
    }

    fun changeForm(next: AccountForm) {
        clearPassword()
        if (next == AccountForm.GUEST) {
            email = ""
            displayName = ""
        }
        error = null
        notice = null
        form = next
    }

    fun runAccountAction(label: String, action: suspend () -> Unit) {
        if (pending != null || session.state.value.loading) return
        focusManager.clearFocus()
        pending = label
        error = null
        notice = null
        scope.launch {
            try {
                action()
            } catch (failure: AccountException) {
                error = failure.message ?: "Account request failed. Try again."
            } catch (_: IOException) {
                error = "Could not reach the account service. Try again."
            } finally {
                pending = null
            }
        }
    }

    LaunchedEffect(state.expired) {
        if (state.expired) {
            clearPassword()
            form = AccountForm.SIGN_IN
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            AccountMessage(pending ?: "Restoring account")
        }
        if (state.expired) {
            AccountMessage("Your session expired. Sign in again to use your account.")
        }
        when (state.signOut) {
            SignOutStatus.CHECKING -> AccountMessage("Signed out on this device. Checking server sign-out.")
            SignOutStatus.CONFIRMED -> AccountMessage("Signed out.")
            SignOutStatus.LOCAL_ONLY -> AccountMessage("Signed out on this device. The server could not confirm sign-out.")
            null -> Unit
        }
        error?.let { AccountMessage(it, isError = true) }
        notice?.let { AccountMessage(it) }

        when {
            profile != null -> {
                Text(profile.displayName, style = MaterialTheme.typography.headlineSmall)
                Text(profile.email)
                OutlinedButton(
                    onClick = {
                        runAccountAction("Refreshing profile") { session.refreshProfile() }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Refresh profile") }
                Button(
                    onClick = {
                        runAccountAction("Signing out") {
                            session.logout()
                            changeForm(AccountForm.GUEST)
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Sign out") }
            }
            state.loading && pending == null -> Unit
            form == AccountForm.GUEST -> {
                Text(
                    stringResource(R.string.account_guest_title, stringResource(R.string.app_name)),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text("Trip tracking and destination search are available without an account.")
                Button(
                    onClick = { changeForm(AccountForm.SIGN_IN) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Sign in") }
                OutlinedButton(
                    onClick = { changeForm(AccountForm.REGISTER) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Create an account") }
            }
            else -> {
                val registering = form == AccountForm.REGISTER
                val actionLabel = if (registering) "Create account" else "Sign in"
                Text(actionLabel, style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keepFocusedFieldVisible(),
                )
                if (registering) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("Display name") },
                        enabled = !busy,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().keepFocusedFieldVisible(),
                    )
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (showPassword) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        TextButton(
                            onClick = { showPassword = !showPassword },
                            enabled = !busy,
                        ) { Text(if (showPassword) "Hide password" else "Show password") }
                    },
                    supportingText = if (registering) {
                        { Text("Use at least 12 characters. The limit is 72 UTF-8 bytes.") }
                    } else {
                        null
                    },
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keepFocusedFieldVisible(),
                )
                Button(
                    onClick = {
                        if (registering) {
                            val problem = registrationValidation(email, displayName, password)
                            if (problem != null) {
                                error = problem
                                return@Button
                            }
                        }
                        val submittedPassword = password
                        clearPassword()
                        if (registering) {
                            runAccountAction("Creating account") {
                                session.register(email.trim(), displayName.trim(), submittedPassword)
                                displayName = ""
                                changeForm(AccountForm.SIGN_IN)
                                notice = "Account created. Sign in to continue."
                            }
                        } else {
                            runAccountAction("Signing in") {
                                session.login(email.trim(), submittedPassword)
                                changeForm(AccountForm.GUEST)
                            }
                        }
                    },
                    enabled = !busy && (registering || email.isNotBlank() && password.isNotEmpty()),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(actionLabel) }
                TextButton(
                    onClick = {
                        changeForm(if (registering) AccountForm.SIGN_IN else AccountForm.REGISTER)
                    },
                    enabled = !busy,
                ) { Text(if (registering) "Use an existing account" else "Create an account") }
                TextButton(
                    onClick = { changeForm(AccountForm.GUEST) },
                    enabled = !busy,
                ) { Text("Continue as a guest") }
            }
        }
    }
}

@Composable
private fun AccountMessage(message: String, isError: Boolean = false) {
    Text(
        message,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
}
