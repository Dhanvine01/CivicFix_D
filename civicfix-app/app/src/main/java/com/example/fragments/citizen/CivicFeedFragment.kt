package com.example.fragments.citizen

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.activities.FeedIssueDetailActivity
import com.example.activities.SharedIssueRouterActivity
import com.example.adapters.FeedIssueAdapter
import com.example.databinding.FragmentCivicFeedBinding
import com.example.models.Issue
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.MediaUrlHelper
import com.example.utils.ShareLinkHelper
import com.example.utils.ValidationUtils
import com.example.viewmodels.CivicFeedFilterState
import com.example.viewmodels.CivicFeedUiState
import com.example.viewmodels.CivicFeedViewModel
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch

class CivicFeedFragment : Fragment() {

    private var _binding: FragmentCivicFeedBinding? = null
    private val binding get() = _binding!!

    private val viewModel: CivicFeedViewModel by viewModels()
    private lateinit var adapter: FeedIssueAdapter

    private val statusFilterOptions = listOf(
        "Pending",
        "Verified",
        "Assigned",
        "In Progress",
        "Resolved",
        "Closed",
        "Escalated",
        "Rejected"
    )

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            fetchNearbyLocationAndLoad()
        } else {
            if (_binding != null) {
                Snackbar.make(
                    binding.root,
                    "Location permission is needed to sort Nearby issues by distance.",
                    Snackbar.LENGTH_LONG
                ).show()
            }
            viewModel.selectSort("nearby")
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCivicFeedBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerCivicFeed, applyTop = true, applyBottom = false)

        adapter = FeedIssueAdapter(
            onIssueClick = { item ->
                startActivity(FeedIssueDetailActivity.createIntent(requireContext(), item.id))
            },
            onSupportClick = { item -> viewModel.toggleSupport(item) },
            onShareClick = { item -> shareIssue(item) }
        )

        val lm = LinearLayoutManager(requireContext())
        binding.rvCivicFeed.layoutManager = lm
        binding.rvCivicFeed.adapter = adapter
        binding.rvCivicFeed.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && lm.findLastVisibleItemPosition() >= adapter.itemCount - 3) {
                    viewModel.loadMore()
                }
            }
        })

        binding.swipeRefreshFeed.setOnRefreshListener { viewModel.refresh() }
        binding.btnFeedRetry.setOnClickListener { viewModel.refresh() }
        binding.btnFeedOpenSharedLink.setOnClickListener { showOpenSharedLinkDialog() }

        binding.etFeedSearch.doAfterTextChanged {
            viewModel.updateSearch(it?.toString())
        }

        binding.chipGroupFeedSort.setOnCheckedStateChangeListener { _, checkedIds ->
            val sort = when (checkedIds.firstOrNull()) {
                R.id.chipFeedNearby -> "nearby"
                R.id.chipFeedTrending -> "trending"
                R.id.chipFeedMostSupported -> "most_supported"
                else -> "latest"
            }
            if (sort == "nearby") {
                requestNearbyLocation()
            } else {
                viewModel.selectSort(sort)
            }
        }

        binding.chipFeedFilterCategory.setOnClickListener {
            renderFilterChips(viewModel.filterState.value)
            showCategoryFilterDialog()
        }
        binding.chipFeedFilterStatus.setOnClickListener {
            renderFilterChips(viewModel.filterState.value)
            showStatusFilterDialog()
        }
        binding.chipFeedFilterLocality.setOnClickListener {
            renderFilterChips(viewModel.filterState.value)
            showLocalityFilterDialog()
        }
        binding.chipFeedClearFilters.setOnClickListener { clearAllFilters() }
        binding.btnFeedClearFilters.setOnClickListener { clearAllFilters() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { render(it) }
                }
                launch {
                    viewModel.filterState.collect { renderFilterChips(it) }
                }
            }
        }
    }

    private fun clearAllFilters() {
        if (!binding.etFeedSearch.text.isNullOrEmpty()) {
            binding.etFeedSearch.setText("")
        }
        viewModel.clearFilters()
    }

    private fun renderFilterChips(filters: CivicFeedFilterState) {
        val catSelected = filters.categoryId != null
        binding.chipFeedFilterCategory.isChecked = catSelected
        binding.chipFeedFilterCategory.text = filters.categoryName
            ?: getString(R.string.feed_filter_category)

        val statusSelected = !filters.status.isNullOrBlank()
        binding.chipFeedFilterStatus.isChecked = statusSelected
        binding.chipFeedFilterStatus.text = filters.status
            ?: getString(R.string.feed_filter_status)

        val localitySelected = !filters.locality.isNullOrBlank()
        binding.chipFeedFilterLocality.isChecked = localitySelected
        binding.chipFeedFilterLocality.text = filters.locality
            ?: getString(R.string.feed_filter_locality)

        binding.chipFeedClearFilters.isVisible = filters.hasActiveFilters
        binding.btnFeedClearFilters.isVisible = filters.hasActiveFilters
    }

    private fun showCategoryFilterDialog() {
        val categories = viewModel.filterState.value.categories
        if (categories.isEmpty()) {
            viewModel.loadFilterOptions()
            Snackbar.make(binding.root, R.string.report_loading_categories, Snackbar.LENGTH_SHORT).show()
            return
        }
        val labels = listOf(getString(R.string.feed_filter_all_categories)) + categories.map { it.categoryName }
        val currentId = viewModel.filterState.value.categoryId
        val selectedIndex = if (currentId == null) {
            0
        } else {
            val idx = categories.indexOfFirst { it.id == currentId }
            if (idx >= 0) idx + 1 else 0
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.feed_filter_category)
            .setSingleChoiceItems(labels.toTypedArray(), selectedIndex) { dialog, which ->
                if (which == 0) {
                    viewModel.setCategoryFilter(null, null)
                } else {
                    val chosen = categories[which - 1]
                    viewModel.setCategoryFilter(chosen.id, chosen.categoryName)
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showStatusFilterDialog() {
        val labels = listOf(getString(R.string.feed_filter_all_statuses)) + statusFilterOptions
        val currentStatus = viewModel.filterState.value.status
        val selectedIndex = if (currentStatus.isNullOrBlank()) {
            0
        } else {
            val idx = statusFilterOptions.indexOfFirst { it.equals(currentStatus, ignoreCase = true) }
            if (idx >= 0) idx + 1 else 0
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.feed_filter_status)
            .setSingleChoiceItems(labels.toTypedArray(), selectedIndex) { dialog, which ->
                if (which == 0) {
                    viewModel.setStatusFilter(null)
                } else {
                    viewModel.setStatusFilter(statusFilterOptions[which - 1])
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showLocalityFilterDialog() {
        val localities = viewModel.filterState.value.localities
            .map { it.locality.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val til = TextInputLayout(
            requireContext(),
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        ).apply {
            hint = getString(R.string.feed_filter_locality_hint)
        }
        val editText = TextInputEditText(til.context).apply {
            setText(viewModel.filterState.value.locality.orEmpty())
            setSingleLine(true)
        }
        til.addView(editText)
        container.addView(til)

        val dialogBuilder = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.feed_filter_locality_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.feed_filter_apply) { _, _ ->
                viewModel.setLocalityFilter(editText.text?.toString())
            }
            .setNeutralButton(R.string.feed_filter_all_localities) { _, _ ->
                viewModel.setLocalityFilter(null)
            }
            .setNegativeButton(R.string.action_cancel, null)

        if (localities.isNotEmpty()) {
            val chipGroup = com.google.android.material.chip.ChipGroup(requireContext()).apply {
                setPadding(0, 16, 0, 0)
            }
            localities.take(12).forEach { loc ->
                val chip = com.google.android.material.chip.Chip(requireContext()).apply {
                    text = loc
                    isClickable = true
                    setOnClickListener {
                        editText.setText(loc)
                        editText.setSelection(loc.length)
                    }
                }
                chipGroup.addView(chip)
            }
            container.addView(chipGroup)
        }

        dialogBuilder.show()
    }

    private fun showOpenSharedLinkDialog() {
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val til = TextInputLayout(
            requireContext(),
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        ).apply {
            hint = getString(R.string.feed_shared_link_hint)
        }
        val input = TextInputEditText(til.context).apply {
            maxLines = 3
        }
        til.addView(input)
        container.addView(til)

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.feed_shared_link_dialog_title)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.feed_shared_link_open, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.setOnClickListener {
                val token = ShareLinkHelper.extractShareToken(input.text?.toString())
                if (token == null) {
                    til.error = getString(R.string.feed_shared_link_invalid)
                } else {
                    til.error = null
                    dialog.dismiss()
                    startActivity(SharedIssueRouterActivity.createIntent(requireContext(), token))
                }
            }
        }
        dialog.show()
    }

    private fun requestNearbyLocation() {
        val ctx = context ?: return
        val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (hasFine || hasCoarse) {
            fetchNearbyLocationAndLoad()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun fetchNearbyLocationAndLoad() {
        val ctx = context ?: return
        val client = LocationServices.getFusedLocationProviderClient(ctx)
        client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
            .addOnSuccessListener { location ->
                if (!isAdded) return@addOnSuccessListener
                if (location != null && ValidationUtils.isValidCoordinates(location.latitude, location.longitude)) {
                    viewModel.selectSort("nearby", location.latitude, location.longitude)
                } else {
                    client.lastLocation.addOnSuccessListener { last ->
                        if (!isAdded) return@addOnSuccessListener
                        if (last != null && ValidationUtils.isValidCoordinates(last.latitude, last.longitude)) {
                            viewModel.selectSort("nearby", last.latitude, last.longitude)
                        } else {
                            viewModel.selectSort("nearby")
                        }
                    }.addOnFailureListener {
                        if (isAdded) viewModel.selectSort("nearby")
                    }
                }
            }
            .addOnFailureListener {
                if (isAdded) viewModel.selectSort("nearby")
            }
    }

    private fun render(state: CivicFeedUiState) {
        binding.swipeRefreshFeed.isRefreshing = false
        val hasFilters = viewModel.filterState.value.hasActiveFilters
        when (state) {
            is CivicFeedUiState.Loading -> {
                binding.layoutFeedLoading.isVisible = true
                binding.layoutFeedEmpty.isVisible = false
                binding.rvCivicFeed.isVisible = false
            }
            is CivicFeedUiState.Error -> {
                binding.layoutFeedLoading.isVisible = false
                binding.layoutFeedEmpty.isVisible = true
                binding.rvCivicFeed.isVisible = false
                binding.tvFeedEmptyTitle.setText(R.string.complaints_error_title)
                binding.tvFeedEmptyMessage.text = state.message
                binding.btnFeedClearFilters.isVisible = hasFilters
            }
            is CivicFeedUiState.Success -> {
                binding.layoutFeedLoading.isVisible = false
                if (state.items.isEmpty()) {
                    binding.layoutFeedEmpty.isVisible = true
                    binding.rvCivicFeed.isVisible = false
                    binding.tvFeedEmptyTitle.setText(R.string.feed_empty_title)
                    binding.tvFeedEmptyMessage.setText(
                        if (hasFilters) R.string.complaints_empty_filtered_message
                        else R.string.feed_empty_message
                    )
                    binding.btnFeedClearFilters.isVisible = hasFilters
                } else {
                    binding.layoutFeedEmpty.isVisible = false
                    binding.rvCivicFeed.isVisible = true
                    adapter.submitList(state.items)
                }
            }
        }
    }

    private fun shareIssue(item: Issue) {
        val shareText = buildString {
            append("${item.title} (${item.complaintReference})\n")
            append("Status: ${item.status} • Supporters: ${item.supporterCount}\n")
            item.locality?.takeIf { it.isNotBlank() }?.let { append("Locality: $it\n") }
            item.shareToken?.takeIf { it.isNotBlank() }?.let {
                append(MediaUrlHelper.sharedIssueUrl(it))
            }
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, item.title)
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.feed_share_chooser_title)))
    }

    fun refreshFeed() {
        if (isAdded) viewModel.refresh()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
