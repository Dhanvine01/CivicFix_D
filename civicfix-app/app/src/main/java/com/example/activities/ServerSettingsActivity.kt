package com.example.activities

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityServerSettingsBinding
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.ValidationUtils
import com.example.viewmodels.AuthViewModel
import com.example.viewmodels.HealthCheckUiState
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

class ServerSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityServerSettingsBinding
    private val viewModel: AuthViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityServerSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.rootServerSettings, includeIme = true)

        binding.toolbarServer.setNavigationOnClickListener { finish() }
        binding.etServerUrl.setText(viewModel.getCurrentBaseUrl())
        binding.etServerUrl.doAfterTextChanged {
            binding.tilServerUrl.error = null
        }

        binding.chipPresetEmulator.setOnClickListener {
            binding.etServerUrl.setText("http://10.0.2.2:3000/")
            binding.tilServerUrl.error = null
        }

        binding.chipPresetLan.setOnClickListener {
            binding.etServerUrl.setText("http://")
            binding.etServerUrl.setSelection(binding.etServerUrl.text?.length ?: 0)
            binding.tilServerUrl.error = null
        }

        binding.btnTestConnection.setOnClickListener {
            val rawUrl = binding.etServerUrl.text?.toString().orEmpty().trim()
            if (!ValidationUtils.isValidBaseUrl(rawUrl)) {
                binding.tilServerUrl.error = getString(R.string.error_url_invalid)
                return@setOnClickListener
            }
            viewModel.testServerConnection(rawUrl)
        }

        binding.btnSaveServerUrl.setOnClickListener {
            val rawUrl = binding.etServerUrl.text?.toString().orEmpty().trim()
            if (!ValidationUtils.isValidBaseUrl(rawUrl)) {
                binding.tilServerUrl.error = getString(R.string.error_url_invalid)
                return@setOnClickListener
            }
            val saved = viewModel.saveBaseUrl(rawUrl)
            binding.etServerUrl.setText(saved)
            Snackbar.make(
                binding.root,
                getString(R.string.server_saved_message, saved),
                Snackbar.LENGTH_SHORT
            ).show()
            finish()
        }

        observeHealthCheck()
    }

    private fun observeHealthCheck() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.healthState.collect { state ->
                    when (state) {
                        is HealthCheckUiState.Idle -> {
                            binding.btnTestConnection.isEnabled = true
                            binding.btnTestConnection.text = getString(R.string.server_test_button)
                            binding.cardHealthResult.visibility = View.GONE
                        }
                        is HealthCheckUiState.Testing -> {
                            binding.btnTestConnection.isEnabled = false
                            binding.btnTestConnection.text = getString(R.string.server_testing)
                            binding.cardHealthResult.visibility = View.GONE
                        }
                        is HealthCheckUiState.Healthy -> {
                            binding.btnTestConnection.isEnabled = true
                            binding.btnTestConnection.text = getString(R.string.server_test_button)
                            val dbOk = state.health.database?.connected == true
                            showHealthCard(
                                isSuccess = dbOk,
                                text = if (dbOk) {
                                    getString(R.string.server_health_ok)
                                } else {
                                    getString(R.string.server_health_db_down)
                                }
                            )
                        }
                        is HealthCheckUiState.Failed -> {
                            binding.btnTestConnection.isEnabled = true
                            binding.btnTestConnection.text = getString(R.string.server_test_button)
                            showHealthCard(isSuccess = false, text = state.message)
                        }
                    }
                }
            }
        }
    }

    private fun showHealthCard(isSuccess: Boolean, text: String) {
        val bgColor = ContextCompat.getColor(
            this,
            if (isSuccess) R.color.civic_success_bg else R.color.civic_error_bg
        )
        val fgColor = ContextCompat.getColor(
            this,
            if (isSuccess) R.color.civic_success else R.color.civic_error
        )

        binding.cardHealthResult.visibility = View.VISIBLE
        binding.cardHealthResult.setCardBackgroundColor(bgColor)
        binding.cardHealthResult.strokeColor = fgColor
        binding.ivHealthStatus.setImageResource(
            if (isSuccess) R.drawable.ic_check_circle else R.drawable.ic_error_outline
        )
        binding.ivHealthStatus.imageTintList = ColorStateList.valueOf(fgColor)
        binding.tvHealthResult.setTextColor(fgColor)
        binding.tvHealthResult.text = text
    }
}
