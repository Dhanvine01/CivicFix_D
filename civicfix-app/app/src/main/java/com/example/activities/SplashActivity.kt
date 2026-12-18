package com.example.activities

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.databinding.ActivitySplashBinding
import com.example.utils.EdgeToEdgeHelper
import com.example.viewmodels.AuthViewModel
import com.example.viewmodels.SplashUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SplashActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySplashBinding
    private val viewModel: AuthViewModel by viewModels()
    private var hasNavigated = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivitySplashBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.rootSplash)

        binding.btnSplashRetry.setOnClickListener {
            viewModel.verifySessionOnLaunch()
        }

        binding.btnSplashServerSettings.visibility = View.GONE

        binding.btnSplashLogin.setOnClickListener {
            viewModel.signOutForReauth()
        }

        observeSplashState()
        lifecycleScope.launch {
            delay(350)
            viewModel.verifySessionOnLaunch()
        }
    }

    override fun onResume() {
        super.onResume()
        if (binding.errorCard.visibility == View.VISIBLE) {
            viewModel.verifySessionOnLaunch()
        }
    }

    private fun observeSplashState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.splashState.collect { state ->
                    if (hasNavigated) return@collect
                    when (state) {
                        is SplashUiState.Checking -> {
                            binding.loadingContainer.visibility = View.VISIBLE
                            binding.errorCard.visibility = View.GONE
                        }
                        is SplashUiState.NavigateToLogin -> {
                            hasNavigated = true
                            startActivity(RoleRouter.createLoginIntent(this@SplashActivity))
                            finish()
                        }
                        is SplashUiState.NavigateToRoleHome -> {
                            hasNavigated = true
                            startActivity(RoleRouter.createRoleHomeIntent(this@SplashActivity, state.user))
                            finish()
                        }
                        is SplashUiState.ConnectionError -> {
                            binding.loadingContainer.visibility = View.GONE
                            binding.errorCard.visibility = View.VISIBLE
                            binding.tvSplashError.text = state.message
                        }
                    }
                }
            }
        }
    }
}
