package com.example.fragments.citizen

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
import com.example.databinding.FragmentCitizenProfileBinding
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
 * Phase 7 Citizen Profile tab.
 * Syncs live account info via GET /api/auth/profile, supports Edit Profile & Change Password
 * via PUT /api/auth/profile, exposes Server URL configuration, and handles Sign Out.
 */
class CitizenProfileFragment : Fragment() {

    private var _binding: FragmentCitizenProfileBinding? = null
    private val binding get() = _binding!!

    private val viewModel: ProfileViewModel by viewModels()

    private val navHost: CitizenNavigationHost?
        get() = activity as? CitizenNavigationHost

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCitizenProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerProfile,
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
        binding.swipeRefreshProfile.setColorSchemeResources(R.color.civic_navy, R.color.civic_teal)
        binding.swipeRefreshProfile.setOnRefreshListener {
            viewModel.refreshProfile()
        }

        binding.btnProfileEdit.setOnClickListener {
            val currentUser = viewModel.uiState.value.user ?: return@setOnClickListener
            showEditProfileDialog(currentUser)
        }

        binding.btnProfileChangePassword.setOnClickListener {
            showChangePasswordDialog()
        }

        binding.btnProfileCommunityHub.setOnClickListener {
            startActivity(com.example.activities.CommunityHubActivity.createIntent(requireContext()))
        }

        binding.btnProfileCivicMemory.setOnClickListener {
            startActivity(com.example.activities.CivicMemoryActivity.createIntent(requireContext()))
        }

        binding.btnProfileAccountability.setOnClickListener {
            startActivity(android.content.Intent(requireContext(), com.example.activities.AccountabilityActivity::class.java))
        }

        binding.btnProfileNotifications.setOnClickListener {
            navHost?.openNotificationsTab()
        }

        binding.btnProfileOfflineDrafts.setOnClickListener {
            startActivity(
                android.content.Intent(
                    requireContext(),
                    com.example.activities.OfflineDraftsActivity::class.java
                )
            )
        }

        binding.btnProfileGuidance.setOnClickListener {
            startActivity(
                android.content.Intent(
                    requireContext(),
                    com.example.activities.GrievanceGuidanceActivity::class.java
                )
            )
        }

        updateLanguageButtonLabel()
        binding.btnProfileLanguage.setOnClickListener {
            showLanguageSelectionDialog()
        }

        updateThemeButtonLabel()
        binding.btnProfileTheme.setOnClickListener {
            showThemeSelectionDialog()
        }

        binding.btnProfileLogout.setOnClickListener {
            navHost?.requestLogout()
        }
    }

    private fun updateThemeButtonLabel() {
        val mode = com.example.network.ApiClient.getSessionManager().getThemeMode()
        val label = when (mode) {
            com.example.utils.SessionManager.THEME_LIGHT -> getString(R.string.theme_option_light)
            com.example.utils.SessionManager.THEME_DARK -> getString(R.string.theme_option_dark)
            else -> getString(R.string.theme_option_system)
        }
        binding.btnProfileTheme.text = getString(R.string.profile_theme_button) + " ($label)"
    }

    private fun showThemeSelectionDialog() {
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
                updateThemeButtonLabel()
                dialog.dismiss()
            }
            .show()
    }

    private fun updateLanguageButtonLabel() {
        val currentTag = com.example.network.ApiClient.getSessionManager().getAppLanguage()
        binding.btnProfileLanguage.text = getString(R.string.profile_language_button) +
            " (" + com.example.utils.LocaleHelper.getDisplayLabel(currentTag) + ")"
    }

    private fun showLanguageSelectionDialog() {
        val sessionManager = com.example.network.ApiClient.getSessionManager()
        val current = com.example.utils.LocaleHelper.normalizeLanguageTag(sessionManager.getAppLanguage())
        val options = arrayOf(
            getString(R.string.language_option_english),
            getString(R.string.language_option_kannada)
        )
        val checkedIndex = if (current == com.example.utils.LocaleHelper.LANG_KANNADA) 1 else 0

        MaterialAlertDialogBuilder(requireContext())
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

    private fun observeStates() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { renderUiState(it) }
                }
                launch {
                    viewModel.actionState.collect { renderActionState(it) }
                }
            }
        }
    }

    private fun renderUiState(state: ProfileUiState) {
        binding.swipeRefreshProfile.isRefreshing = state.isLoading

        binding.tvProfileSyncError.isVisible = !state.errorMessage.isNullOrBlank()
        binding.tvProfileSyncError.text = state.errorMessage.orEmpty()

        val user = state.user ?: return
        val displayName = user.name.takeIf { it.isNotBlank() } ?: getString(R.string.citizen_portal_title)
        binding.tvProfileName.text = if (user.isManuallyTrusted) "$displayName  ✓ Trusted" else displayName
        binding.tvProfileInitials.text = computeInitials(displayName)
        binding.tvProfileEmail.text = user.email
        binding.tvProfilePhone.text = user.phone?.takeIf { it.isNotBlank() }
            ?: getString(R.string.profile_phone_not_set)
        binding.tvProfileMemberSince.text = DateFormatter.formatDateOnly(user.createdAt)
        binding.tvProfileAccountStatus.isVisible = user.isActive || user.isManuallyTrusted
        if (user.isManuallyTrusted) {
            binding.tvProfileAccountStatus.text = "Trusted Citizen ✓"
        } else if (user.manualTrustStatus == "under_review") {
            binding.tvProfileAccountStatus.text = "Trust Under Review"
        } else if (user.manualTrustStatus == "revoked") {
            binding.tvProfileAccountStatus.text = "Trust Revoked"
        }
    }

    private fun renderActionState(state: ProfileActionState) {
        val busy = state is ProfileActionState.Submitting
        binding.btnProfileEdit.isEnabled = !busy
        binding.btnProfileChangePassword.isEnabled = !busy

        when (state) {
            is ProfileActionState.Success -> {
                Snackbar.make(binding.rootCitizenProfile, state.message, Snackbar.LENGTH_LONG).show()
                viewModel.clearActionState()
            }
            is ProfileActionState.Error -> {
                Snackbar.make(binding.rootCitizenProfile, state.message, Snackbar.LENGTH_LONG).show()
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
            else -> "CF"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
