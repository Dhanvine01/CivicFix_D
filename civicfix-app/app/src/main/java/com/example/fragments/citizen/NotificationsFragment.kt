package com.example.fragments.citizen

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.adapters.NotificationAdapter
import com.example.databinding.FragmentNotificationsBinding
import com.example.models.CreateSubscriptionRequest
import com.example.models.Department
import com.example.models.JurisdictionItem
import com.example.models.SubscriptionItem
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.repositories.V3CivicRepository
import com.example.utils.EdgeToEdgeHelper
import com.example.viewmodels.NotificationsUiState
import com.example.viewmodels.NotificationsViewModel
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Phase 7 + V3 Feature 18 Notifications & Subscriptions screen.
 * Connects to GET /api/notifications, PUT /api/notifications/:id/read, PUT /api/notifications/read-all,
 * and GET / POST / DELETE /api/subscriptions.
 */
class NotificationsFragment : Fragment() {

    private var _binding: FragmentNotificationsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: NotificationsViewModel by viewModels()
    private val v3Repo = V3CivicRepository()

    private val navHost: CitizenNavigationHost?
        get() = activity as? CitizenNavigationHost

    private lateinit var adapter: NotificationAdapter
    private var showingSubscriptions: Boolean = false
    private var cachedDepartments: List<Department> = emptyList()
    private var cachedJurisdictions: List<JurisdictionItem> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentNotificationsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerNotifications,
            applyTop = true,
            applyBottom = false
        )

        setupRecyclerView()
        setupControls()
        observeUiState()

        if (savedInstanceState == null) {
            viewModel.loadFirstPage(isPullToRefresh = false)
        }
    }

    override fun onResume() {
        super.onResume()
        if (showingSubscriptions) {
            loadSubscriptions()
        } else {
            viewModel.loadFirstPage(isPullToRefresh = false)
        }
    }

    private fun setupRecyclerView() {
        adapter = NotificationAdapter { notification ->
            if (!notification.isRead) {
                viewModel.markAsRead(notification)
            }
            val issueId = notification.issueId
            if (issueId != null && issueId > 0) {
                navHost?.openComplaintDetailById(issueId, notification.complaintReference)
            }
        }
        val layoutManager = LinearLayoutManager(requireContext())
        binding.rvNotifications.layoutManager = layoutManager
        binding.rvNotifications.adapter = adapter

        binding.rvNotifications.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                if (dy <= 0) return
                val total = layoutManager.itemCount
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                if (total > 0 && lastVisible >= total - 3) {
                    viewModel.loadNextPage()
                }
            }
        })
    }

    private fun setupControls() {
        binding.chipGroupNotificationFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            when (checkedIds.firstOrNull()) {
                R.id.chipFilterSubscriptions -> {
                    showingSubscriptions = true
                    renderSubscriptionsVisibility()
                    loadSubscriptions()
                }
                R.id.chipNotifUnread -> {
                    showingSubscriptions = false
                    renderSubscriptionsVisibility()
                    viewModel.setFilter(unreadOnly = true)
                    renderState(viewModel.uiState.value)
                }
                else -> {
                    showingSubscriptions = false
                    renderSubscriptionsVisibility()
                    viewModel.setFilter(unreadOnly = false)
                    renderState(viewModel.uiState.value)
                }
            }
        }

        binding.btnAddSubscription.setOnClickListener {
            showAddSubscriptionDialog()
        }

        binding.btnMarkAllRead.setOnClickListener {
            viewModel.markAllAsRead()
        }

        binding.swipeRefreshNotifications.setColorSchemeResources(R.color.civic_navy, R.color.civic_teal)
        binding.swipeRefreshNotifications.setOnRefreshListener {
            if (showingSubscriptions) {
                loadSubscriptions()
            } else {
                viewModel.loadFirstPage(isPullToRefresh = true)
            }
        }

        binding.btnNotifLoadMore.setOnClickListener {
            viewModel.loadNextPage()
        }

        binding.btnNotificationsRetry.setOnClickListener {
            viewModel.loadFirstPage(isPullToRefresh = false)
        }
    }

    private fun renderSubscriptionsVisibility() {
        binding.layoutSubscriptionsContainer.isVisible = showingSubscriptions
        if (showingSubscriptions) {
            binding.layoutNotificationsLoading.isVisible = false
            binding.layoutNotificationsError.isVisible = false
            binding.layoutNotificationsEmpty.isVisible = false
            binding.layoutNotificationsList.isVisible = false
            binding.btnMarkAllRead.isVisible = false
        }
    }

    private fun loadSubscriptions() {
        val currentBinding = _binding ?: return
        currentBinding.progressSubscriptions.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            val res = v3Repo.getSubscriptions()
            val b = _binding ?: return@launch
            b.progressSubscriptions.isVisible = false
            b.swipeRefreshNotifications.isRefreshing = false
            b.layoutSubscriptionsList.removeAllViews()

            when (res) {
                is ApiResult.Success -> {
                    val items = res.data
                    if (items.isEmpty()) {
                        b.layoutSubscriptionsList.addView(
                            buildEmptySubscriptionsCard(
                                getString(R.string.v3_sub_empty_title),
                                getString(R.string.v3_sub_empty_body)
                            )
                        )
                    } else {
                        items.forEach { item ->
                            b.layoutSubscriptionsList.addView(buildSubscriptionCard(item))
                        }
                    }
                }
                is ApiResult.Error -> {
                    b.layoutSubscriptionsList.addView(
                        buildEmptySubscriptionsCard("Unable to load subscriptions", res.message)
                    )
                }
            }
        }
    }

    private fun buildSubscriptionCard(item: SubscriptionItem): MaterialCardView {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        val pad = (14 * d).toInt()
        return MaterialCardView(ctx).apply {
            radius = 12f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.civic_surface))
            strokeColor = ContextCompat.getColor(ctx, R.color.civic_outline)
            strokeWidth = (1 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(pad, pad, pad, pad)
            }
            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(ctx).apply {
                text = item.effectiveType.uppercase()
                textSize = 11f
                setTextColor(ContextCompat.getColor(ctx, R.color.civic_teal_dark))
            })
            textCol.addView(TextView(ctx).apply {
                text = item.effectiveLabel
                textSize = 14f
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            })
            if (item.issueId != null && item.issueId > 0) {
                textCol.setOnClickListener {
                    navHost?.openComplaintDetailById(item.issueId, item.complaintReference)
                }
            }

            val btnRemove = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.v3_sub_unsubscribe)
                textSize = 12f
                minHeight = (48 * d).toInt()
                setOnClickListener { deleteSubscription(item.id) }
            }

            row.addView(textCol)
            row.addView(btnRemove)
            addView(row)
        }
    }

    private fun buildEmptySubscriptionsCard(title: String, body: String): MaterialCardView {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        return MaterialCardView(ctx).apply {
            radius = 12f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.civic_surface))
            strokeColor = ContextCompat.getColor(ctx, R.color.civic_outline)
            strokeWidth = (1 * d).toInt()
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                addView(TextView(ctx).apply {
                    text = title
                    textSize = 15f
                    setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                })
                addView(TextView(ctx).apply {
                    text = body
                    textSize = 13f
                    setPadding(0, (6 * d).toInt(), 0, 0)
                    setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                })
            })
        }
    }

    private fun deleteSubscription(subscriptionId: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            when (val res = v3Repo.deleteSubscription(subscriptionId)) {
                is ApiResult.Success -> {
                    _binding?.let {
                        Snackbar.make(it.rootNotifications, R.string.v3_sub_removed_toast, Snackbar.LENGTH_SHORT).show()
                    }
                    loadSubscriptions()
                }
                is ApiResult.Error -> {
                    _binding?.let {
                        Snackbar.make(it.rootNotifications, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun showAddSubscriptionDialog() {
        viewLifecycleOwner.lifecycleScope.launch {
            if (cachedDepartments.isEmpty() || cachedJurisdictions.isEmpty()) {
                coroutineScope {
                    val baseUrl = ApiClient.getSessionManager().getBaseUrl()
                    val deptDef = async {
                        safeApiCall(baseUrl) {
                            ApiClient.getService().getDepartments(includeInactive = false)
                        }
                    }
                    val jurDef = async { v3Repo.getJurisdictions() }
                    (deptDef.await() as? ApiResult.Success)?.data?.let { cachedDepartments = it }
                    (jurDef.await() as? ApiResult.Success)?.data?.effectiveItems?.let { cachedJurisdictions = it }
                }
            }
            if (!isAdded) return@launch
            val ctx = requireContext()
            val d = resources.displayMetrics.density
            val pad = (18 * d).toInt()

            val container = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, (8 * d).toInt(), pad, 0)
            }

            val types = listOf("Locality", "Department", "Ward / Jurisdiction")
            val spinnerType = Spinner(ctx).apply {
                adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, types)
            }

            val tilLocality = TextInputLayout(ctx).apply {
                hint = "Locality name (e.g., Indiranagar, MG Road)"
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            }
            val etLocality = TextInputEditText(ctx)
            tilLocality.addView(etLocality)

            val spinnerDept = Spinner(ctx).apply {
                val labels = if (cachedDepartments.isEmpty()) listOf("No departments loaded")
                else cachedDepartments.map { it.name }
                adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, labels)
                isVisible = false
            }

            val spinnerWard = Spinner(ctx).apply {
                val labels = if (cachedJurisdictions.isEmpty()) listOf("No wards configured yet")
                else cachedJurisdictions.map { it.displayLabel }
                adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, labels)
                isVisible = false
            }

            spinnerType.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    tilLocality.isVisible = pos == 0
                    spinnerDept.isVisible = pos == 1
                    spinnerWard.isVisible = pos == 2
                }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }

            container.addView(spinnerType)
            container.addView(tilLocality, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (12 * d).toInt() })
            container.addView(spinnerDept, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (12 * d).toInt() })
            container.addView(spinnerWard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (12 * d).toInt() })

            val dialog = MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.v3_sub_dialog_title)
                .setView(container)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton("Subscribe", null)
                .create()

            dialog.setOnShowListener {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val req = when (spinnerType.selectedItemPosition) {
                        0 -> {
                            val loc = etLocality.text?.toString()?.trim().orEmpty()
                            if (loc.length < 2) {
                                tilLocality.error = "Enter a valid locality name"
                                return@setOnClickListener
                            }
                            tilLocality.error = null
                            CreateSubscriptionRequest(subscriptionType = "locality", locality = loc)
                        }
                        1 -> {
                            val dept = cachedDepartments.getOrNull(spinnerDept.selectedItemPosition)
                            if (dept == null) {
                                Snackbar.make(binding.rootNotifications, "No department available", Snackbar.LENGTH_SHORT).show()
                                return@setOnClickListener
                            }
                            CreateSubscriptionRequest(subscriptionType = "department", departmentId = dept.id)
                        }
                        else -> {
                            val ward = cachedJurisdictions.getOrNull(spinnerWard.selectedItemPosition)
                            if (ward == null) {
                                Snackbar.make(binding.rootNotifications, "No ward boundaries configured on server yet", Snackbar.LENGTH_SHORT).show()
                                return@setOnClickListener
                            }
                            CreateSubscriptionRequest(subscriptionType = "jurisdiction", jurisdictionId = ward.id)
                        }
                    }
                    dialog.dismiss()
                    createSubscription(req)
                }
            }
            dialog.show()
        }
    }

    private fun createSubscription(request: CreateSubscriptionRequest) {
        viewLifecycleOwner.lifecycleScope.launch {
            when (val res = v3Repo.createSubscription(request)) {
                is ApiResult.Success -> {
                    _binding?.let {
                        Snackbar.make(it.rootNotifications, R.string.v3_sub_added_toast, Snackbar.LENGTH_SHORT).show()
                    }
                    loadSubscriptions()
                }
                is ApiResult.Error -> {
                    _binding?.let {
                        Snackbar.make(it.rootNotifications, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun observeUiState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: NotificationsUiState) {
        navHost?.updateUnreadBadge(state.unreadCount)
        binding.tvNotificationsUnreadSummary.text =
            getString(R.string.notifications_unread_count_format, state.unreadCount)

        if (showingSubscriptions) {
            renderSubscriptionsVisibility()
            return
        }

        binding.swipeRefreshNotifications.isRefreshing = state.isRefreshing
        binding.btnMarkAllRead.isVisible = state.unreadCount > 0
        binding.btnMarkAllRead.isEnabled = !state.isMarkingAll

        state.toastMessage?.let { msg ->
            Snackbar.make(binding.rootNotifications, msg, Snackbar.LENGTH_SHORT).show()
            viewModel.consumeToast()
        }

        val showLoading = state.isLoading && state.items.isEmpty()
        val showError = !showLoading && state.errorMessage != null && state.items.isEmpty()
        val showEmpty = !showLoading && !showError && state.items.isEmpty()
        val showList = !showLoading && !showError && state.items.isNotEmpty()

        binding.layoutNotificationsLoading.isVisible = showLoading
        binding.layoutNotificationsError.isVisible = showError
        binding.layoutNotificationsEmpty.isVisible = showEmpty
        binding.layoutNotificationsList.isVisible = showList

        if (showError) {
            binding.tvNotificationsErrorMessage.text = state.errorMessage
        }

        if (showEmpty) {
            binding.tvNotificationsEmptyMessage.setText(
                if (state.unreadOnly) R.string.notifications_empty_unread_message
                else R.string.notifications_empty_message
            )
        }

        if (showList) {
            adapter.submitList(state.items)
            binding.layoutNotifLoadMore.isVisible = state.hasNextPage || state.isLoadingMore
            binding.progressNotifLoadMore.isVisible = state.isLoadingMore
            binding.btnNotifLoadMore.isVisible = state.hasNextPage && !state.isLoadingMore
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
