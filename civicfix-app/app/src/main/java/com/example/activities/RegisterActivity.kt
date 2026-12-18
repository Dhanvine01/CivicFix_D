package com.example.activities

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
import com.example.databinding.ActivityRegisterBinding
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.ValidationUtils
import com.example.viewmodels.AuthUiState
import com.example.viewmodels.AuthViewModel
import kotlinx.coroutines.launch

class RegisterActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRegisterBinding
    private val viewModel: AuthViewModel by viewModels()
    private var pendingShareToken: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityRegisterBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.rootRegister, includeIme = true)

        pendingShareToken = intent.getStringExtra(RoleRouter.EXTRA_PENDING_SHARE_TOKEN)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        binding.toolbarRegister.setNavigationOnClickListener { finish() }
        binding.btnBackToLogin.setOnClickListener { finish() }
        binding.btnRegister.setOnClickListener { attemptRegister() }

        setupInputs()
        observeAuthState()
    }

    private fun setupInputs() {
        binding.etName.doAfterTextChanged { binding.tilName.error = null; hideErrorBanner() }
        binding.etRegEmail.doAfterTextChanged { binding.tilRegEmail.error = null; hideErrorBanner() }
        binding.etPhone.doAfterTextChanged { binding.tilPhone.error = null; hideErrorBanner() }
        binding.etRegPassword.doAfterTextChanged { binding.tilRegPassword.error = null; hideErrorBanner() }
        binding.etConfirmPassword.doAfterTextChanged { binding.tilConfirmPassword.error = null; hideErrorBanner() }

        binding.etConfirmPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptRegister()
                true
            } else {
                false
            }
        }
    }

    private fun attemptRegister() {
        val name = binding.etName.text?.toString().orEmpty().trim()
        val email = binding.etRegEmail.text?.toString().orEmpty().trim()
        val phone = binding.etPhone.text?.toString().orEmpty().trim()
        val password = binding.etRegPassword.text?.toString().orEmpty()
        val confirmPassword = binding.etConfirmPassword.text?.toString().orEmpty()

        var valid = true
        if (!ValidationUtils.isValidName(name)) {
            binding.tilName.error = getString(R.string.error_name_required)
            valid = false
        }
        if (!ValidationUtils.isValidEmail(email)) {
            binding.tilRegEmail.error = getString(R.string.error_email_invalid)
            valid = false
        }
        if (!ValidationUtils.isValidOptionalPhone(phone)) {
            binding.tilPhone.error = getString(R.string.error_phone_invalid)
            valid = false
        }
        if (!ValidationUtils.isValidPassword(password)) {
            binding.tilRegPassword.error = getString(R.string.error_password_min)
            valid = false
        }
        if (confirmPassword != password) {
            binding.tilConfirmPassword.error = getString(R.string.error_password_mismatch)
            valid = false
        }

        if (!valid) return

        hideErrorBanner()
        viewModel.register(
            name = name,
            email = email,
            password = password,
            phone = phone.takeIf { it.isNotEmpty() }
        )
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
                                activity = this@RegisterActivity,
                                user = state.user,
                                pendingShareToken = pendingShareToken
                            )
                        }
                        is AuthUiState.Error -> {
                            setLoading(false)
                            if (state.code == "EMAIL_ALREADY_REGISTERED") {
                                binding.tilRegEmail.error = state.message
                            }
                            state.fieldErrors.forEach { err ->
                                when (err.field.lowercase()) {
                                    "name" -> binding.tilName.error = err.message
                                    "email" -> binding.tilRegEmail.error = err.message
                                    "phone" -> binding.tilPhone.error = err.message
                                    "password" -> binding.tilRegPassword.error = err.message
                                }
                            }
                            showErrorBanner(state.message)
                        }
                    }
                }
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        binding.btnRegister.isEnabled = !loading
        binding.btnRegister.text = if (loading) "" else getString(R.string.register_button)
        binding.progressRegister.visibility = if (loading) View.VISIBLE else View.GONE
        binding.etName.isEnabled = !loading
        binding.etRegEmail.isEnabled = !loading
        binding.etPhone.isEnabled = !loading
        binding.etRegPassword.isEnabled = !loading
        binding.etConfirmPassword.isEnabled = !loading
    }

    private fun showErrorBanner(message: String) {
        binding.cardRegisterError.visibility = View.VISIBLE
        binding.tvRegisterError.text = message
    }

    private fun hideErrorBanner() {
        binding.cardRegisterError.visibility = View.GONE
    }
}
