package com.coreinsight.drone.ui.login

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.coreinsight.drone.databinding.ActivityLoginBinding
import com.coreinsight.drone.ui.main.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private val viewModel: LoginViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUi()
        observeState()
    }

    private fun setupUi() {
        binding.btnLogin.setOnClickListener {
            val email = binding.etEmail.text.toString().trim()
            val password = binding.etPassword.text.toString()
            viewModel.login(email, password)
        }

        binding.etEmail.setOnFocusChangeListener { _, _ -> viewModel.clearError() }
        binding.etPassword.setOnFocusChangeListener { _, _ -> viewModel.clearError() }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        binding.progressBar.isVisible = state.isLoading
                        binding.btnLogin.isEnabled = !state.isLoading
                        binding.tvError.isVisible = state.error != null
                        binding.tvError.text = state.error
                    }
                }

                launch {
                    viewModel.loginEvent.collect { event ->
                        when (event) {
                            LoginEvent.NavigateToMain -> navigateToMain()
                            LoginEvent.NavigateToRepair -> navigateToRepair()
                        }
                    }
                }
            }
        }
    }

    private fun navigateToMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun navigateToRepair() {
        startActivity(Intent(this, com.coreinsight.drone.ui.repair.RepairActivity::class.java))
        finish()
    }
}
