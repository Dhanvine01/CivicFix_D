package com.example.activities

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityLoginBinding
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.ValidationUtils
import com.example.viewmodels.AuthUiState
import com.example.viewmodels.AuthViewModel
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private val viewModel: AuthViewModel by viewModels()
    private var pendingShareToken: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.rootLogin, includeIme = true)

        pendingShareToken = intent.getStringExtra(RoleRouter.EXTRA_PENDING_SHARE_TOKEN)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val revokedReason = intent.getStringExtra(RoleRouter.EXTRA_AUTH_REVOKED_REASON)
            ?: com.example.network.SessionExpiryBus.consumeRevocationMessage()
        if (!revokedReason.isNullOrBlank()) {
            showErrorBanner(revokedReason, showServerShortcut = false)
        } else if (intent.getBooleanExtra(RoleRouter.EXTRA_SESSION_EXPIRED, false)) {
            Snackbar.make(binding.root, R.string.error_session_expired, Snackbar.LENGTH_LONG).show()
        }

        setupInputs()
        setupActions()
        observeAuthState()
    }

    override fun onResume() {
        super.onResume()
        refreshServerUrlLabel()
    }

    private fun refreshServerUrlLabel() {
        // Server URL details remain hidden on login screen; accessible only via the top-right settings icon
        binding.tvActiveServerUrl.visibility = View.GONE
    }

    private fun setupInputs() {
        binding.etEmail.doAfterTextChanged {
            binding.tilEmail.error = null
            hideErrorBanner()
        }
        binding.etPassword.doAfterTextChanged {
            binding.tilPassword.error = null
            hideErrorBanner()
        }
        binding.etPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptLogin()
                true
            } else {
                false
            }
        }
    }

    private fun setupActions() {
        binding.btnLogin.setOnClickListener { attemptLogin() }

        binding.btnGoToRegister.setOnClickListener {
            val regIntent = Intent(this, RegisterActivity::class.java).apply {
                if (!pendingShareToken.isNullOrBlank()) {
                    putExtra(RoleRouter.EXTRA_PENDING_SHARE_TOKEN, pendingShareToken)
                }
            }
            startActivity(regIntent)
        }

        binding.btnOpenServerSettings.setOnClickListener {
            startActivity(Intent(this, ServerSettingsActivity::class.java))
        }

        binding.btnErrorConfigureServer.visibility = View.GONE

        binding.btnLoginPublicTransparency.setOnClickListener {
            startActivity(Intent(this, AccountabilityActivity::class.java))
        }

        binding.btnLoginGuidance.setOnClickListener {
            startActivity(Intent(this, GrievanceGuidanceActivity::class.java))
        }

        val currentLang = com.example.network.ApiClient.getSessionManager().getAppLanguage()
        binding.btnLoginLanguage.text = com.example.utils.LocaleHelper.getDisplayLabel(currentLang)
        binding.btnLoginLanguage.setOnClickListener {
            showLanguageSelectionDialog()
        }
    }

    private fun showLanguageSelectionDialog() {
        val sessionManager = com.example.network.ApiClient.getSessionManager()
        val current = com.example.utils.LocaleHelper.normalizeLanguageTag(sessionManager.getAppLanguage())
        val options = arrayOf(
            getString(R.string.language_option_english),
            getString(R.string.language_option_kannada)
        )
        val checkedIndex = if (current == com.example.utils.LocaleHelper.LANG_KANNADA) 1 else 0

        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.language_dialog_title)
            .setSingleChoiceItems(options, checkedIndex) { dialog, which ->
                val selectedTag = if (which == 1) {
                    com.example.utils.LocaleHelper.LANG_KANNADA
                } else {
                    com.example.utils.LocaleHelper.LANG_ENGLISH
                }
                sessionManager.saveAppLanguage(selectedTag)
                dialog.dismiss()
                com.example.utils.LocaleHelper.applyLanguage(selectedTag)
            }
            .show()
    }

    private fun attemptLogin() {
        val email = binding.etEmail.text?.toString().orEmpty().trim()
        val password = binding.etPassword.text?.toString().orEmpty()

        var valid = true
        if (!ValidationUtils.isValidEmail(email)) {
            binding.tilEmail.error = getString(R.string.error_email_invalid)
            valid = false
        }
        if (password.isEmpty()) {
            binding.tilPassword.error = getString(R.string.error_password_required)
            valid = false
        }
        if (!valid) return

        hideErrorBanner()
        viewModel.login(email = email, password = password)
    }

    private fun observeAuthState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.authState.collect { state ->
                    when (state) {
                        is AuthUiState.Idle -> setLoading(false)
                        is AuthUiState.Loading -> setLoading(true)
                        is AuthUiState.Authenticated -> {
                            setLoading(false)
                            RoleRouter.navigateAfterAuth(
                                activity = this@LoginActivity,
                                user = state.user,
                                pendingShareToken = pendingShareToken
                            )
                        }
                        is AuthUiState.Error -> {
                            setLoading(false)
                            state.fieldErrors.forEach { err ->
                                when (err.field.lowercase()) {
                                    "email" -> binding.tilEmail.error = err.message
                                    "password" -> binding.tilPassword.error = err.message
                                }
                            }
                            showErrorBanner(state.message, showServerShortcut = state.isNetworkError)
                        }
                    }
                }
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        binding.btnLogin.isEnabled = !loading
        binding.btnLogin.text = if (loading) "" else getString(R.string.login_button)
        binding.progressLogin.visibility = if (loading) View.VISIBLE else View.GONE
        binding.btnGoToRegister.isEnabled = !loading
        binding.etEmail.isEnabled = !loading
        binding.etPassword.isEnabled = !loading
    }

    private fun showErrorBanner(message: String, showServerShortcut: Boolean) {
        binding.cardLoginError.visibility = View.VISIBLE
        binding.tvLoginError.text = message
        binding.btnErrorConfigureServer.visibility = View.GONE
        @Suppress("UNUSED_VARIABLE") val unused = showServerShortcut
    }

    private fun hideErrorBanner() {
        binding.cardLoginError.visibility = View.GONE
    }
}
