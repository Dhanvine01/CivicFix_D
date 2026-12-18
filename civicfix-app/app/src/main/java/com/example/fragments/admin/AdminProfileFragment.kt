package com.example.fragments.admin

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.FragmentAdminProfileBinding
import com.example.models.User
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.ValidationUtils
import com.example.viewmodels.ProfileActionState
import com.example.viewmodels.ProfileUiState
import com.example.viewmodels.ProfileViewModel
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Phase 9 Administrator Profile & Settings tab.
 * Uses the shared ProfileViewModel for live GET/PUT /api/auth/profile, Server Settings, and Logout.
 */
class AdminProfileFragment : Fragment() {

    private var _binding: FragmentAdminProfileBinding? = null
    private val binding get() = _binding!!

    private val viewModel: ProfileViewModel by viewModels()

    private val navHost: AdminNavigationHost?
        get() = activity as? AdminNavigationHost

    private val deptNavHost: com.example.fragments.dept.DepartmentAdminNavigationHost?
        get() = activity as? com.example.fragments.dept.DepartmentAdminNavigationHost

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAdminProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerAdminProfile,
            applyTop = true,
            applyBottom = false
        )

        setupListeners()
        observeStates()
        viewModel.refreshProfile()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshProfile()
    }

    private fun setupListeners() {
        binding.swipeRefreshAdminProfile.setColorSchemeResources(R.color.admin_slate, R.color.civic_teal)
        binding.swipeRefreshAdminProfile.setOnRefreshListener {
            viewModel.refreshProfile()
        }

        binding.btnAdminProfileEdit.setOnClickListener {
            val user = viewModel.uiState.value.user ?: return@setOnClickListener
            showEditProfileDialog(user)
        }
        binding.btnAdminProfilePassword.setOnClickListener {
            showChangePasswordDialog()
        }
        updateAdminThemeButtonLabel()
        binding.btnAdminProfileTheme.setOnClickListener {
            showAdminThemeSelectionDialog()
        }
        binding.btnAdminProfileLogout.setOnClickListener {
            navHost?.requestLogout() ?: deptNavHost?.requestLogout()
        }
    }

    private fun updateAdminThemeButtonLabel() {
        val mode = com.example.network.ApiClient.getSessionManager().getThemeMode()
        val label = when (mode) {
            com.example.utils.SessionManager.THEME_LIGHT -> getString(R.string.theme_option_light)
            com.example.utils.SessionManager.THEME_DARK -> getString(R.string.theme_option_dark)
            else -> getString(R.string.theme_option_system)
        }
        binding.btnAdminProfileTheme.text = getString(R.string.profile_theme_button) + " ($label)"
    }

    private fun showAdminThemeSelectionDialog() {
        val sessionManager = com.example.network.ApiClient.getSessionManager()
        val current = sessionManager.getThemeMode()
        val options = arrayOf(
            getString(R.string.theme_option_system),
            getString(R.string.theme_option_light),
            getString(R.string.theme_option_dark)
        )
        val checkedIndex = when (current) {
            com.example.utils.SessionManager.THEME_LIGHT -> 1
            com.example.utils.SessionManager.THEME_DARK -> 2
            else -> 0
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.theme_dialog_title)
            .setSingleChoiceItems(options, checkedIndex) { dialog, which ->
                val chosen = when (which) {
                    1 -> com.example.utils.SessionManager.THEME_LIGHT
                    2 -> com.example.utils.SessionManager.THEME_DARK
                    else -> com.example.utils.SessionManager.THEME_SYSTEM
                }
                sessionManager.saveThemeMode(chosen)
                updateAdminThemeButtonLabel()
                dialog.dismiss()
            }
            .show()
    }

    private fun observeStates() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.uiState.collect { renderUiState(it) } }
                launch { viewModel.actionState.collect { renderActionState(it) } }
            }
        }
    }

    private fun renderUiState(state: ProfileUiState) {
        binding.swipeRefreshAdminProfile.isRefreshing = state.isLoading
        binding.tvAdminProfileSyncError.isVisible = !state.errorMessage.isNullOrBlank()
        binding.tvAdminProfileSyncError.text = state.errorMessage.orEmpty()

        val user = state.user ?: return
        val displayName = user.name.takeIf { it.isNotBlank() } ?: getString(R.string.admin_portal_title)
        binding.tvAdminProfileName.text = displayName
        binding.tvAdminProfileInitials.text = computeInitials(displayName)
        binding.tvAdminProfileEmail.text = user.email
        binding.tvAdminProfilePhone.text = user.phone?.takeIf { it.isNotBlank() }
            ?: getString(R.string.profile_phone_not_set)
        binding.tvAdminProfileMemberSince.text = DateFormatter.formatDateOnly(user.createdAt)

        if (user.isDepartmentAdmin) {
            binding.headerAdminProfile.setBackgroundColor(
                androidx.core.content.ContextCompat.getColor(requireContext(), R.color.dept_admin_header)
            )
            val deptLabel = user.department?.name?.let { "DEPT ADMIN • $it" }
                ?: getString(R.string.role_badge_department_admin)
            binding.tvAdminRoleBadge.text = deptLabel
        } else {
            binding.tvAdminRoleBadge.text = getString(R.string.role_badge_super_admin)
        }
    }

    private fun renderActionState(state: ProfileActionState) {
        val busy = state is ProfileActionState.Submitting
        binding.btnAdminProfileEdit.isEnabled = !busy
        binding.btnAdminProfilePassword.isEnabled = !busy

        when (state) {
            is ProfileActionState.Success -> {
                Snackbar.make(binding.rootAdminProfile, state.message, Snackbar.LENGTH_LONG).show()
                viewModel.clearActionState()
            }
            is ProfileActionState.Error -> {
                Snackbar.make(binding.rootAdminProfile, state.message, Snackbar.LENGTH_LONG).show()
                viewModel.clearActionState()
            }
            else -> Unit
        }
    }

    private fun showEditProfileDialog(user: User) {
        val ctx = requireContext()
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }

        val tilName = TextInputLayout(ctx).apply {
            hint = getString(R.string.label_full_name)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etName = TextInputEditText(ctx).apply { setText(user.name) }
        tilName.addView(etName)

        val tilPhone = TextInputLayout(ctx).apply {
            hint = getString(R.string.label_phone_optional)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etPhone = TextInputEditText(ctx).apply {
            setText(user.phone.orEmpty())
            inputType = InputType.TYPE_CLASS_PHONE
        }
        tilPhone.addView(etPhone)

        val marginTop = (12 * resources.displayMetrics.density).toInt()
        container.addView(tilName)
        container.addView(tilPhone, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = marginTop })

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.profile_edit_dialog_title)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.detail_save_changes, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = etName.text?.toString().orEmpty()
                val phone = etPhone.text?.toString().orEmpty()
                var valid = true

                if (!ValidationUtils.isValidName(name)) {
                    tilName.error = getString(R.string.error_name_required)
                    valid = false
                } else {
                    tilName.error = null
                }
                if (!ValidationUtils.isValidOptionalPhone(phone)) {
                    tilPhone.error = getString(R.string.error_phone_invalid)
                    valid = false
                } else {
                    tilPhone.error = null
                }

                if (valid) {
                    dialog.dismiss()
                    viewModel.updateProfileDetails(name, phone)
                }
            }
        }
        dialog.show()
    }

    private fun showChangePasswordDialog() {
        val ctx = requireContext()
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }

        val tilCurrent = TextInputLayout(ctx).apply {
            hint = getString(R.string.profile_current_password_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        }
        val etCurrent = TextInputEditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        tilCurrent.addView(etCurrent)

        val tilNew = TextInputLayout(ctx).apply {
            hint = getString(R.string.profile_new_password_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        }
        val etNew = TextInputEditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        tilNew.addView(etNew)

        val tilConfirm = TextInputLayout(ctx).apply {
            hint = getString(R.string.profile_confirm_new_password_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        }
        val etConfirm = TextInputEditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        tilConfirm.addView(etConfirm)

        val marginTop = (12 * resources.displayMetrics.density).toInt()
        container.addView(tilCurrent)
        container.addView(tilNew, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = marginTop })
        container.addView(tilConfirm, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = marginTop })

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.profile_password_dialog_title)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.profile_update_password_action, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val current = etCurrent.text?.toString().orEmpty()
                val newPwd = etNew.text?.toString().orEmpty()
                val confirm = etConfirm.text?.toString().orEmpty()
                var valid = true

                if (current.isBlank()) {
                    tilCurrent.error = getString(R.string.error_current_password_required)
                    valid = false
                } else {
                    tilCurrent.error = null
                }
                if (!ValidationUtils.isValidPassword(newPwd)) {
                    tilNew.error = getString(R.string.error_password_min)
                    valid = false
                } else {
                    tilNew.error = null
                }
                if (newPwd != confirm) {
                    tilConfirm.error = getString(R.string.error_password_mismatch)
                    valid = false
                } else {
                    tilConfirm.error = null
                }

                if (valid) {
                    dialog.dismiss()
                    viewModel.changePassword(current, newPwd)
                }
            }
        }
        dialog.show()
    }

    private fun computeInitials(name: String): String {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            parts.size >= 2 -> "${parts.first().first()}${parts.last().first()}".uppercase(Locale.getDefault())
            parts.size == 1 -> parts.first().take(2).uppercase(Locale.getDefault())
            else -> "AD"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
